package com.sacco.mvp.accounting.reports;

import com.sacco.mvp.accounting.loans.repository.LoanRepaymentReportingSql;

import com.sacco.mvp.accounting.management.dto.ManagementReports.*;
import com.sacco.mvp.security.AppUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;

import static com.sacco.mvp.accounting.batch.repository.ReceiptBatchReferenceSql.*;

/** Scoped posted sources; envelopes never add a second loan collection. */
@Repository @RequiredArgsConstructor
public class ManagementReportRepository {
    private final NamedParameterJdbcTemplate jdbc;
    private static final String LOAN_SELECTION = """
        (cast(:clientId as uuid) is null or a.borrower_party_id=:clientId)
        and (:product='' or strpos(lower(coalesce(r.product_name,a.loan_type)),:product)>0)
        and (cast(:productId as uuid) is null or a.loan_product_setting_id=:productId)
        """;
    private static final String FIRST_CLIENT_REGISTRATION = """
        select distinct on (c.client_id) c.client_id,c.actor_id
        from client_onboarding_creation c
        where c.sacco_id=:institution %s
        order by c.client_id,c.recorded_at,c.id
        """;
    private static final String STAFF_LOAN_SELECTION = """
        and a.sacco_id=:institution and a.station_id=:branch
        and exists (
          select 1 from loan_borrower_party b
          join first_client_registration c on c.client_id=b.client_id
          where b.id=a.borrower_party_id and b.sacco_id=a.sacco_id and b.kind='CLIENT'
            and c.actor_id=:registeredByStaffId
        )
        """;
    // Run the evidence checks on the selected loan cohort.
    private static final String LOAN_SOURCE_TEMPLATE="""
        WITH %scohort AS (
          SELECT l.loan_application_id,l.sacco_id,l.station_id,l.loan_id,l.applicant_member_id,l.disbursement_date,l.principal,l.monthly_principal_minimum, a.station_id application_branch,a.sacco_id application_institution,
            a.applicant_member_id application_client,a.top_up_source_loan_id,a.repayment_schedule_json contract
          FROM loan_ledgers l JOIN loan_applications a ON a.id=l.loan_application_id
          LEFT JOIN accountant_loan_record r ON r.loan_id=a.id AND r.sacco_id=l.sacco_id AND r.station_id=l.station_id
          WHERE l.sacco_id=:institution AND l.station_id=:branch
            AND l.created_at<=:cutoff AND l.disbursement_date<=:through
            AND (not :disbursementPeriod or l.disbursement_date>=:from)
            AND """+LOAN_SELECTION+"""
          %s
        ), origins AS (
          SELECT c.loan_application_id,count(*) lines,count(DISTINCT j.voucher_id) vouchers,
            sum(j.debit-j.credit) net,
            sum(CASE WHEN j.account_code='LOAN_PRINCIPAL' THEN j.debit-j.credit ELSE 0 END) principal,
            sum(CASE WHEN j.account_code='DISBURSEMENT_CLEARING' THEN j.credit-j.debit ELSE 0 END) cleared,
            bool_and(j.effective_date=c.disbursement_date) dates
          FROM cohort c JOIN loan_journal_entries j ON j.loan_application_id=c.loan_application_id
          WHERE j.transaction_id IS NULL AND j.posted_at<=:cutoff AND j.effective_date<=:through
          GROUP BY c.loan_application_id
        ), transactions AS (
          SELECT t.*,CASE WHEN t.kind IN ('PAYMENT','PAYOFF') THEN 1 ELSE -1 END sign
          FROM loan_repayment_transactions t JOIN cohort c ON c.loan_application_id=t.loan_application_id
          WHERE t.posted_at<=:cutoff AND t.payment_date<=:through
        ), transaction_allocations AS (
          SELECT t.id,sum(a.principal_amount) principal,sum(a.interest_amount) interest,sum(a.interest_excluded) excluded,
            bool_and(i.loan_application_id=t.loan_application_id OR EXISTS(SELECT 1 FROM loan_monthly_minimum_allocation m
              WHERE m.transaction_id=t.id AND m.cycle_id=a.installment_id)) owned
          FROM transactions t LEFT JOIN loan_payoff_allocation_evidence a ON a.transaction_id=t.id
          LEFT JOIN loan_ledger_installments i ON i.id=a.installment_id GROUP BY t.id
        ), transaction_journals AS (
          SELECT t.id,count(j.id) lines,sum(j.debit-j.credit) net,
            sum(CASE WHEN j.account_code='LOAN_PRINCIPAL' THEN j.debit-j.credit ELSE 0 END) principal,
            sum(CASE WHEN j.account_code='INTEREST_COLLECTIONS_CLEARING' THEN j.debit-j.credit ELSE 0 END) interest,
            sum(CASE WHEN j.account_code=CASE t.channel WHEN 'CASH' THEN 'CASH_CLEARING' WHEN 'BANK' THEN 'BANK_CLEARING'
              WHEN 'CASH_EQUIVALENTS' THEN 'CASH_EQUIVALENTS_CLEARING'
              ELSE 'MOBILE_MONEY_CLEARING' END THEN j.debit-j.credit ELSE 0 END) receiving,
            bool_and(j.loan_application_id=t.loan_application_id AND j.voucher_id=t.id
              AND j.effective_date=t.payment_date AND j.posted_at<=:cutoff) owned
          FROM transactions t LEFT JOIN loan_journal_entries j ON j.transaction_id=t.id AND j.posted_at<=:cutoff GROUP BY t.id
        ), payments AS (
          SELECT c.loan_application_id,coalesce(sum(t.sign*t.principal_amount),0) principal,
            coalesce(sum(t.sign*(t.interest_amount-t.interest_returned)),0) interest,
            coalesce(sum(CASE WHEN t.payment_date>=:from THEN t.sign*t.principal_amount ELSE 0 END),0) collected_principal,
            coalesce(sum(CASE WHEN t.payment_date>=:from THEN t.sign*(t.interest_amount-t.interest_returned) ELSE 0 END),0) collected_interest,
            coalesce(bool_and(t.sacco_id=c.sacco_id AND t.station_id=c.station_id AND t.payment_date>=c.disbursement_date
              AND a.owned IS TRUE AND a.principal=t.principal_amount AND a.interest=t.interest_amount AND a.excluded=t.future_interest_excluded
              AND j.owned IS TRUE AND ((t.kind IN ('PAYOFF','PAYOFF_UNDO') AND c.monthly_principal_minimum IS NOT NULL AND EXISTS(SELECT FROM loan_payoff_post p WHERE p.transaction_id=t.id AND p.loan_id=t.loan_application_id AND p.recorded_at<=:cutoff)) OR (j.lines=1+(CASE WHEN t.principal_amount>0 THEN 1 ELSE 0 END)+(CASE WHEN t.interest_amount>0 THEN 1 ELSE 0 END)
              AND j.net=0 AND j.principal=-t.sign*t.principal_amount AND j.receiving=t.sign*t.amount
              AND j.interest=-t.sign*t.interest_amount
              AND (t.kind='PAYMENT' OR (r.kind='PAYMENT' AND r.loan_application_id=t.loan_application_id
                AND r.sacco_id=t.sacco_id AND r.station_id=t.station_id AND r.posted_at<=t.posted_at
                AND r.principal_amount=t.principal_amount AND r.interest_amount=t.interest_amount AND r.future_interest_excluded=t.future_interest_excluded AND r.amount=t.amount))))) FILTER(WHERE t.id IS NOT NULL),true) valid
          FROM cohort c LEFT JOIN transactions t ON t.loan_application_id=c.loan_application_id
          LEFT JOIN transaction_allocations a ON a.id=t.id LEFT JOIN transaction_journals j ON j.id=t.id
          LEFT JOIN loan_repayment_transactions r ON r.id=t.reverses_transaction_id GROUP BY c.loan_application_id,c.monthly_principal_minimum
        ), installment_allocations AS (
          SELECT a.installment_id,sum(t.sign*a.principal_amount) principal,sum(t.sign*a.interest_amount) interest,sum(t.sign*a.interest_excluded) excluded
          FROM loan_repayment_allocations a JOIN transactions t ON t.id=a.transaction_id GROUP BY a.installment_id
        ), waiver_allocations AS (
          SELECT a.installment_id,sum(CASE WHEN w.kind='WAIVER' THEN a.amount ELSE -a.amount END) waived
          FROM loan_interest_waiver w JOIN cohort c ON c.loan_application_id=w.loan_id AND c.sacco_id=w.sacco_id AND c.station_id=w.station_id
          JOIN loan_interest_waiver_part a ON a.waiver_id=w.id
          WHERE w.created_at<=:cutoff AND w.effective_date<=:through GROUP BY a.installment_id
        ), contract_terms AS (
          SELECT c.loan_application_id,n.number,n.item->>'dueDate' due_date,
            CASE WHEN n.item->>'principalComponent' ~ '^[0-9]{1,16}([.][0-9]{1,8})?$' THEN (n.item->>'principalComponent')::numeric END principal,
            CASE WHEN n.item->>'interestComponent' ~ '^[0-9]{1,16}([.][0-9]{1,8})?$' THEN (n.item->>'interestComponent')::numeric END interest
          FROM cohort c CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN jsonb_typeof(c.contract->'schedule')='array'
            THEN CASE WHEN jsonb_array_length(c.contract->'schedule')<=600 THEN c.contract->'schedule' ELSE '[]'::jsonb END
            ELSE '[]'::jsonb END) WITH ORDINALITY n(item,number)
        ), contract_counts AS (
          SELECT loan_application_id,count(*) total FROM contract_terms GROUP BY loan_application_id
        ), recurring_cycles AS (
          SELECT c.loan_application_id,i.* FROM cohort c
          CROSS JOIN LATERAL loan_monthly_minimum_cycles(c.loan_application_id,:through,:cutoff) i
          WHERE c.monthly_principal_minimum IS NOT NULL
        ), terms AS (
          SELECT c.loan_application_id,count(i.id) installments,sum(i.principal) scheduled_principal,
            sum(i.interest) scheduled_interest,coalesce(sum(a.excluded),0) excluded_interest,coalesce(sum(w.waived),0) waived_interest,max(i.principal+i.interest) periodic_payment,max(i.due_date) maturity,
            coalesce(bool_and(coalesce(a.principal,0)>=0 AND coalesce(a.principal,0)<=i.principal
              AND coalesce(a.interest,0)>=0 AND coalesce(a.excluded,0)>=0 AND coalesce(a.interest,0)+coalesce(a.excluded,0)+coalesce(w.waived,0)<=i.interest
              AND ct.number IS NOT NULL AND ct.principal IS NOT NULL AND ct.interest IS NOT NULL
              AND ct.due_date=i.due_date::text AND ct.principal=i.principal AND ct.interest=i.interest),false) valid,
            coalesce(cc.total,0) contract_count,
            coalesce(sum(CASE WHEN i.due_date<:through THEN i.principal-coalesce(a.principal,0) ELSE 0 END),0) overdue_principal,
            coalesce(sum(CASE WHEN i.due_date<:through THEN i.interest-coalesce(a.interest,0)-coalesce(a.excluded,0)-coalesce(w.waived,0) ELSE 0 END),0) overdue_interest,
            min(i.due_date) FILTER(WHERE i.due_date<:through AND (i.principal>coalesce(a.principal,0) OR i.interest>coalesce(a.interest,0)+coalesce(a.excluded,0)+coalesce(w.waived,0))) oldest
          FROM cohort c LEFT JOIN loan_ledger_installments i ON i.loan_application_id=c.loan_application_id
          LEFT JOIN installment_allocations a ON a.installment_id=i.id
          LEFT JOIN waiver_allocations w ON w.installment_id=i.id
          LEFT JOIN contract_terms ct ON ct.loan_application_id=c.loan_application_id AND ct.number=i.installment_number
          LEFT JOIN contract_counts cc ON cc.loan_application_id=c.loan_application_id WHERE c.monthly_principal_minimum IS NULL GROUP BY c.loan_application_id,cc.total
          UNION ALL
          SELECT c.loan_application_id,NULL::bigint,NULL::numeric,sum(m.interest),sum(m.excluded),0::numeric,
              NULL::numeric,NULL::date,c.contract->>'calculationVersion'='MONTHLY_MINIMUM_V1',NULL::bigint,
              coalesce(sum(m.principal-m.principal_paid) FILTER(WHERE m.due_date<:through),0),
              coalesce(sum(m.interest-m.interest_paid-m.excluded) FILTER(WHERE m.due_date<:through),0),
              min(m.due_date) FILTER(WHERE m.due_date<:through AND m.principal+m.interest>m.principal_paid+m.interest_paid+m.excluded)
          FROM cohort c JOIN recurring_cycles m USING(loan_application_id)
          GROUP BY c.loan_application_id,c.contract
        ), lifecycle AS (
          SELECT c.loan_application_id,coalesce(sum(q.principal_change),0) principal_change,
            coalesce(-sum(q.principal_change) FILTER(WHERE q.kind IN ('WRITE_OFF','WRITE_BACK')),0) written_off,
            coalesce(sum(q.amount) FILTER(WHERE q.kind='DISBURSEMENT_REVERSAL'),0) cancelled
          FROM cohort c LEFT JOIN loan_adjustment_request q ON q.loan_id=c.loan_application_id
          JOIN loan_adjustment_decision d ON d.request_id=q.id JOIN gl_journal j ON j.id=d.journal_id
          WHERE j.state='POSTED' AND q.effective_date<=:through AND j.posted_at<=:cutoff
          GROUP BY c.loan_application_id
        ), exposure AS MATERIALIZED (
          SELECT c.loan_application_id,c.loan_id,c.station_id,c.disbursement_date,c.principal original_principal,c.monthly_principal_minimum,
            c.principal-p.principal+coalesce(x.principal_change,0) principal,
            greatest(0,t.overdue_principal-coalesce(x.written_off,0)-coalesce(x.cancelled,0)) overdue_principal,
            CASE WHEN coalesce(x.written_off,0)+coalesce(x.cancelled,0)>0 THEN 0 ELSE t.overdue_interest END overdue_interest,
            CASE WHEN coalesce(x.written_off,0)+coalesce(x.cancelled,0)>0 THEN null ELSE t.oldest END oldest,
            CASE WHEN coalesce(x.written_off,0)+coalesce(x.cancelled,0)>0 THEN 0 ELSE coalesce(:through-t.oldest,0) END dpd,p.collected_principal,p.collected_interest,
            p.principal paid_principal,p.interest paid_interest,t.scheduled_interest,t.excluded_interest,t.waived_interest,t.periodic_payment,t.maturity,t.installments,
            coalesce(c.application_branch=c.station_id AND c.application_institution=c.sacco_id
              AND c.application_client IS NOT DISTINCT FROM c.applicant_member_id AND c.top_up_source_loan_id IS NULL
              AND (c.application_client IS NOT NULL OR EXISTS(SELECT 1 FROM (SELECT loan_id,sacco_id,station_id,signed_at FROM lending_group_org_funding UNION ALL SELECT loan_id,sacco_id,station_id,signed_at FROM lending_group_shared_funding UNION ALL SELECT g.loan_id,g.sacco_id,g.station_id,f.recorded_at FROM staff_group_funding f JOIN staff_group_loan g ON g.loan_id=f.loan_id) f
                WHERE f.loan_id=c.loan_application_id AND f.sacco_id=c.sacco_id AND f.station_id=c.station_id AND f.signed_at<=:cutoff))
              AND o.lines=2 AND o.vouchers=1 AND o.net=0 AND o.principal=c.principal AND o.cleared=c.principal AND o.dates
              AND p.valid AND p.principal>=0 AND p.principal<=c.principal
              AND (c.monthly_principal_minimum IS NOT NULL OR (t.installments>0 AND t.installments<=600 AND t.contract_count=t.installments AND t.scheduled_principal=c.principal)) AND t.valid
              AND NOT EXISTS(SELECT 1 FROM accounting_archive.accounting_business_document b WHERE b.loan_id=c.loan_application_id
                AND b.state='POSTED' AND b.posted_at<=:cutoff AND b.effective_date<=:through
                AND (b.sacco_id<>c.sacco_id OR b.station_id<>c.station_id OR
                  (b.kind NOT IN('LOAN_DISBURSEMENT','LOAN_REPAYMENT','LOAN_REPAYMENT_REVERSAL','INTEREST_ACCRUAL')
                    AND NOT(b.kind IN('LOAN_ADVANCE','UNMATCHED_RECEIPT','REFUND') AND b.principal=0 AND b.interest=0 AND b.fees=0)))),false) complete
          FROM cohort c LEFT JOIN origins o USING(loan_application_id) JOIN payments p USING(loan_application_id)
            JOIN terms t USING(loan_application_id) LEFT JOIN lifecycle x USING(loan_application_id)
        ), missing AS (
          SELECT a.station_id,count(*) excluded FROM loan_applications a
          LEFT JOIN accountant_loan_record r ON r.loan_id=a.id AND r.sacco_id=a.sacco_id AND r.station_id=a.station_id
          WHERE a.sacco_id=:institution AND a.station_id=:branch AND a.created_at<=:cutoff
            AND a.disbursement_date<=:through AND (not :disbursementPeriod or a.disbursement_date>=:from)
            AND NOT EXISTS(SELECT 1 FROM cohort c WHERE c.loan_application_id=a.id
              AND c.sacco_id=a.sacco_id AND c.station_id=a.station_id)
            AND """+LOAN_SELECTION+"""
          %s
          GROUP BY a.station_id
        )
        """;
    private static final String LOAN_SOURCE = LOAN_SOURCE_TEMPLATE.formatted("", "", "");
    private static final String STAFF_LOAN_SOURCE = LOAN_SOURCE_TEMPLATE.formatted(
            "first_client_registration as (" + FIRST_CLIENT_REGISTRATION.formatted("and c.recorded_at<=:cutoff") + "), ",
            STAFF_LOAN_SELECTION, STAFF_LOAN_SELECTION);
    // The institution's Cash and Bank family defines the range, including older posting accounts with purpose OTHER.
    private static final String CASH_BANK_ACCOUNTS="""
        from gl_cash_bank_group g join gl_account a on a.parent_id=g.id and a.sacco_id=g.sacco_id
        where g.sacco_id=:institution and a.type='ASSET' and a.kind<>'HEADING'
        """;
    private static final String POSTING_ACCOUNTS="""
        from gl_account a where a.sacco_id=:institution and a.kind<>'HEADING'
        """;
    private static final String CASH_RANGE="with cash_accounts as (select a.id,a.code "+CASH_BANK_ACCOUNTS+"""
        ), cash_range as (
          select a.id from cash_accounts a
          left join cash_accounts first_account on first_account.id=:startAccount
          left join cash_accounts last_account on last_account.id=:endAccount
          where (cast(:startAccount as uuid) is null or a.code collate "C">=first_account.code)
            and (cast(:endAccount as uuid) is null or a.code collate "C"<=last_account.code)
        ),
        """;
    public List<Choice> accounts(AppUserPrincipal a,String search,int page,List<UUID> selected,boolean allPostingAccounts) {
        var p=parameters(a,null).addValue("search",search.toLowerCase(Locale.ROOT)).addValue("offset",page*25);
        String selection="";
        if(!selected.isEmpty()) {
            p.addValue("ids",selected);
            selection=" and a.id in (:ids) ";
        }
        return jdbc.query("select a.id,a.code,a.name "+(allPostingAccounts?POSTING_ACCOUNTS:CASH_BANK_ACCOUNTS)+selection+"""
            and strpos(lower(a.code||' '||a.name),:search)>0
            order by a.code collate "C",a.id limit 26 offset :offset
            """,p,this::choice);
    }
    public List<Choice> clients(AppUserPrincipal a,String search,int page,UUID selected,boolean includeScopedLoanBorrowers) {
        return jdbc.query("""
          select b.id,b.member_no,b.full_name from (
            select m.id,m.member_no,m.full_name from members m
            where m.sacco_id=:institution and m.is_member and (m.station_id=:branch
              or (:includeScopedLoanBorrowers and exists (
                select 1 from loan_applications a
                where a.sacco_id=:institution and a.station_id=:branch and a.borrower_party_id=m.id
                  and a.disbursement_date is not null
              )))
            union all
            select g.party_id,g.member_no,g.full_name from loan_borrower_directory g
            where g.sacco_id=:institution and g.group_station_id=:branch and g.kind<>'CLIENT'
          ) b
          where (cast(:id as uuid) is null or b.id=:id) and strpos(lower(b.member_no||' '||b.full_name),:search)>0
          order by b.member_no,b.id limit 26 offset :offset
          """,parameters(a,null).addValue("search",search.toLowerCase(Locale.ROOT)).addValue("offset",page*25).addValue("id",selected,java.sql.Types.OTHER)
              .addValue("includeScopedLoanBorrowers",includeScopedLoanBorrowers),
          this::choice);
    }
    public List<Choice> staff(AppUserPrincipal a, String search, int page, UUID selected) {
        var p = parameters(a, null).addValue("search", search.strip().toLowerCase(Locale.ROOT))
                .addValue("offset", selected == null ? page * 25 : 0).addValue("selected", selected, Types.OTHER);
        return jdbc.query("""
            with scoped_clients as (
              select m.id as client_id from members m
              where m.sacco_id=:institution and m.station_id=:branch and m.is_member
              union
              select b.client_id from loan_applications a
              join loan_borrower_party b on b.id=a.borrower_party_id and b.sacco_id=a.sacco_id and b.kind='CLIENT'
              where a.sacco_id=:institution and a.station_id=:branch and a.disbursement_date is not null
            ), first_client_registration as (
            """ + FIRST_CLIENT_REGISTRATION.formatted("and c.client_id in (select client_id from scoped_clients)") + """
            )
            select s.id,coalesce(nullif(trim(s.staff_no),''),'') as staff_number,s.full_name
            from members s
            where s.sacco_id=:institution and (cast(:selected as uuid) is null or s.id=:selected)
              and strpos(lower(concat_ws(' ',s.full_name,s.staff_no)),:search)>0
              and exists (select 1 from first_client_registration c where c.actor_id=s.id)
            order by lower(s.full_name),staff_number,s.id limit 26 offset :offset
            """, p, (r, n) -> {
                String number = r.getString("staff_number");
                String name = r.getString("full_name");
                return new Choice(r.getObject("id", UUID.class), number, name, number.isBlank() ? name : number + " — " + name);
            });
    }
    private Choice choice(ResultSet row,int index)throws SQLException {
        String code=row.getString(2),name=row.getString(3);
        return new Choice(row.getObject(1,UUID.class),code,name,code+" — "+name);
    }
    public List<Choice> products(AppUserPrincipal a,String search,int page,UUID selected,String customisedLabel) {
        var p=parameters(a,null).addValue("search",search.toLowerCase(Locale.ROOT))
            .addValue("selected",selected,Types.OTHER).addValue("offset",selected==null?page*25:0).addValue("customisedLabel",customisedLabel);
        return jdbc.query("""
            select id,nullif(product_code,'') code,case when custom_recording_configuration then :customisedLabel else coalesce(product_name,loan_type) end label from loan_product_settings
            where sacco_id=:institution and (cast(:selected as uuid) is null or id=:selected)
              and (cast(:selected as uuid) is not null or strpos(lower(case when custom_recording_configuration then :customisedLabel else coalesce(product_name,loan_type) end),:search)>0)
            order by custom_recording_configuration desc,coalesce(display_order,2147483647),id limit 26 offset :offset
            """,p,(r,n)->new Choice(r.getObject("id",UUID.class),Objects.toString(r.getString("code"),""),r.getString("label")));
    }
    public String[] identity(AppUserPrincipal a){return identity(a.getSaccoId(),a.getStationId());}
    public String[] identity(String institution,String branch){return jdbc.queryForObject("select i.sacco_name,coalesce(nullif(s.address_location,''),s.station_id) from registered_saccos i join sacco_stations s on s.sacco_id=i.sacco_id where s.sacco_id=:institution and s.station_id=:branch",parameters(institution,branch,null),(r,n)->new String[]{r.getString(1),r.getString(2)});}
    private MapSqlParameterSource parameters(AppUserPrincipal a,Parameters p){
        return parameters(a.getSaccoId(),a.getStationId(),p);
    }
    private MapSqlParameterSource parameters(String institution,String branch,Parameters p){
        var m=new MapSqlParameterSource("institution",institution).addValue("branch",branch);
        if(p!=null)m.addValue("from",p.from()).addValue("through",p.through()).addValue("cutoff",p.cutoff())
            .addValue("clientId",p.clientId(),Types.OTHER).addValue("productId",p.productId(),Types.OTHER)
            .addValue("registeredByStaffId",p.registeredByStaffId(),Types.OTHER)
            .addValue("product",p.productId()==null?p.product().toLowerCase(Locale.ROOT):"");
        return m;
    }
    public record Data(List<Map<String,Object>> rows,List<Group> groups,Map<String,BigDecimal> totals,long count,long excluded) {}
    public Data read(AppUserPrincipal a,Kind kind,Parameters p,boolean export){
        return read(a.getSaccoId(),a.getStationId(),kind,p,export);
    }
    public Data read(String institution,String branch,Kind kind,Parameters p,boolean export){
        return read(institution,branch,kind,p,export,"");
    }
    public Data read(AppUserPrincipal actor,Kind kind,Parameters p,String search){
        return read(actor.getSaccoId(),actor.getStationId(),kind,p,false,search);
    }
    private Data read(String institution,String branch,Kind kind,Parameters p,boolean export,String search){
        var m=parameters(institution,branch,p)
            .addValue("disbursementPeriod",kind==Kind.DISBURSED_LOANS_AUDIT || kind==Kind.LOAN_PORTFOLIO)
            .addValue("startAccount",p.startAccount(),Types.OTHER)
            .addValue("endAccount",p.endAccount(),Types.OTHER).addValue("bounded",p.startAccount()!=null || p.endAccount()!=null)
            .addValue("offset",export?0:p.page()*25).addValue("limit",export?5001:26);
        String loanSource=loanSource(p);
        String source = switch (kind) {
            case DAILY_COLLECTIONS -> DAILY;
            case CASHBOOK -> CASH;
            case DISBURSED_LOANS_AUDIT -> disbursements(loanSource);
            case MONTHLY_DISBURSEMENT_BY_AGE_GENDER -> MONTHLY_DISBURSEMENT
                +(p.breakdown()==DisbursementBreakdown.GENDER?DISBURSEMENT_BY_GENDER:DISBURSEMENT_BY_AGE);
            case EXPECTED_REPAYMENTS -> expected(loanSource);
            case LOAN_REPAYMENT_TRANSACTIONS -> repayments(loanSource);
            default -> loans(loanSource);
        };
        var money=com.sacco.mvp.accounting.management.dto.ManagementReports.totalFields(kind);
        boolean loan=kind!=Kind.CASHBOOK && kind!=Kind.DAILY_COLLECTIONS;
        String sums=money.stream().map(k->{
            String field="\""+k+"\"";
            String sum="sum("+field+")";
            boolean needsEveryRow=kind==Kind.MONTHLY_DISBURSEMENT_BY_AGE_GENDER || k.equals("netDisbursed") ||
                (kind==Kind.CASHBOOK && Set.of("expenseDr","otherIncomeCr","otherCreditorsCr").contains(k));
            String amount=needsEveryRow?"case when count(*)=count("+field+") then coalesce("+sum+",0) end":
                loan?"case when count(*)=0 then 0 else "+sum+" end":
                kind==Kind.CASHBOOK && !Set.of("moneyIn","moneyOut").contains(k)?sum:"coalesce("+sum+",0)";
            return amount+" as "+field;
        }).reduce((x,y)->x+","+y).orElseThrow();
        var total=jdbc.queryForMap(source+" select count(*) count,"+sums+" from report_rows",m);
        String searchFilter="";
        if(!search.isEmpty()){
            m.addValue("previewSearch",search);
            String account=kind==Kind.CASHBOOK?"r.\"groupName\",":"";
            searchFilter="""
                where strpos(lower(concat_ws(' ', %s
                    to_jsonb(r)->>'postingAccount',to_jsonb(r)->>'disbursementAccount',
                    to_jsonb(r)->>'clientNumber',to_jsonb(r)->>'loanId',to_jsonb(r)->>'reference',
                    to_jsonb(r)->>'documentReference',to_jsonb(r)->>'documentNumber',
                    to_jsonb(r)->>'reversesReference')), :previewSearch)>0
                """.formatted(account);
        }
        String selected=" select r.* from report_rows r "+searchFilter+" order by \"groupName\",\"rowOrder\" limit :limit offset :offset";
        String rowsSql=kind==Kind.LOAN_REPAYMENT_TRANSACTIONS
            ?source+", selected_rows as materialized ("+selected+") "
                +"select r.*,repayment_due.principal_due as \"principalDue\",repayment_due.interest_due as \"interestDue\" from selected_rows r "
                +LoanRepaymentReportingSql.dueBeforePayment()+" order by r.\"groupName\",r.\"rowOrder\""
            :source+selected;
        var rows=jdbc.query(rowsSql,m,(r,n)->reportRow(r,kind));
        var groups=jdbc.query(source+" select \"groupName\",count(*) count,"+sums+" from report_rows group by \"groupName\" order by \"groupName\" limit 1001",m,(r,n)->new Group(r.getString("groupName"),r.getLong("count"),totals(row(r),money)));
        long excluded=kind==Kind.DAILY_COLLECTIONS?jdbc.queryForObject("""
            select count(*) from loan_repayment_transactions t
            join loan_applications a on a.id=t.loan_application_id and a.sacco_id=t.sacco_id and a.station_id=t.station_id
            join loan_borrower_contact m on m.loan_id=a.id and m.sacco_id=a.sacco_id and m.station_id=a.station_id
            where t.sacco_id=:institution and t.station_id=:branch and t.posted_at<=:cutoff and t.payment_date between :from and :through
            and (cast(:clientId as uuid) is null or m.id=:clientId)
            and not exists(select 1 from accountant_loan_post p
                join gl_journal j on j.id=p.journal_id and j.sacco_id=p.sacco_id and j.station_id=p.station_id
                where p.transaction_id=t.id and p.sacco_id=t.sacco_id and p.station_id=t.station_id
                  and p.state='POSTED' and p.recorded_at<=:cutoff and j.state='POSTED' and j.posted_at<=:cutoff)
            and not :bounded
            """,m,Long.class):kind==Kind.CASHBOOK?0:kind==Kind.MONTHLY_DISBURSEMENT_BY_AGE_GENDER
            ?jdbc.queryForObject(source+" select count(*) from verified where not posted",m,Long.class)
            :jdbc.queryForObject(source+" select (select count(*) from exposure where not complete)+(select coalesce(sum(excluded),0) from missing)"+(Set.of(Kind.DISBURSED_LOANS_AUDIT,Kind.EXPECTED_REPAYMENTS,Kind.LOAN_REPAYMENT_TRANSACTIONS).contains(kind)?"+(select count(*) from exposure e join cohort c using(loan_application_id) left join lifecycle x using(loan_application_id) where e.complete and ((c.application_client is null and not exists(select 1 from loan_borrower_contact b where b.loan_id=c.loan_application_id and b.sacco_id=c.sacco_id and b.station_id=c.station_id))"+(kind==Kind.EXPECTED_REPAYMENTS?" or x.written_off<>0 or x.cancelled<>0":"")+"))":""),m,Long.class);
        if(loan && excluded>0 && ((Number)total.get("count")).longValue()==0)money.forEach(key->total.put(key,null));
        return new Data(rows,groups,totals(total,money),((Number)total.get("count")).longValue(),excluded);
    }
    private static Map<String,Object> row(ResultSet r)throws SQLException{var out=new LinkedHashMap<String,Object>();for(int n=1;n<=r.getMetaData().getColumnCount();n++)out.put(r.getMetaData().getColumnLabel(n),r.getObject(n));return out;}
    private static Map<String,Object> reportRow(ResultSet r,Kind kind)throws SQLException{
        var values=row(r);
        if(kind==Kind.DAILY_COLLECTIONS || kind==Kind.CASHBOOK){
            boolean daily=kind==Kind.DAILY_COLLECTIONS;
            String source=(String)values.remove("source_type"),reference=(String)values.remove("source_reference");
            String number=(String)values.get(daily?"documentNumber":"reference");
            java.sql.Array descriptions=(java.sql.Array)values.remove("descriptions");
            try {
                values.put(daily?"transaction":"particulars",PostingDescription.resolveWithActivity(source,reference,number,
                    (String)values.remove("activity_name"),(String)values.remove("activity_name_sw"),(String[])descriptions.getArray()));
            } finally { descriptions.free(); }
            if(daily)values.put("documentReference",PostingDescription.externalReference((String)values.get("documentReference"),reference,number));
        } else if(kind==Kind.LOAN_REPAYMENT_TRANSACTIONS){
            String activity=(String)values.remove("activity_name"),activitySw=(String)values.remove("activity_name_sw");
            if("PAYMENT".equals(values.get("entryKind")))values.put("entryDescription",PostingDescription.resolveWithActivity(
                "LOAN_REPAYMENT",null,(String)values.get("reference"),activity,activitySw));
            values.remove("transaction_id");
            values.remove("loan_application_id");
        }
        return values;
    }
    private static Map<String,BigDecimal> totals(Map<String,Object> row,List<String> fields){var out=new LinkedHashMap<String,BigDecimal>();for(var k:fields)out.put(k,(BigDecimal)row.get(k));return out;}
    private static final String DAILY="""
        with report_rows as (
          select j.effective_date::text as "groupName",j.posted_at::text||j.id::text||b.code||l.id::text as "rowOrder",
            coalesce(v.client_number,r.client_number,m.member_no) as "clientNumber",
            a.loan_id as "loanId",a.id as "loanApplicationId",
            case when exists(select 1 from accountant_loan_record rec
                where (rec.loan_id,rec.sacco_id,rec.station_id)=(a.id,a.sacco_id,a.station_id))
              then a.id end as "recordedLoanId",
            coalesce(nullif(v.party,''),r.party,m.full_name) as name,
            coalesce(nullif(v.reference,''),(%s),case when %s is null then p.reference end) as "documentReference",
            d.number as "documentNumber",j.effective_date as date,j.source_type,j.source_reference,
            b.code||' — '||b.name as "postingAccount",
            coalesce(repayment_activity.name,entry.name) activity_name,
            coalesce(repayment_activity.name_sw,entry.name_sw) activity_name_sw,
            array[entry.narration,v.description,case when j.reverses_id is not null then j.reason end,
                 %s,r.description,%s,%s]::text[] as descriptions,
            l.debit,l.credit,u.full_name as "recordedBy"
          from gl_journal j
          join gl_journal_line l on l.journal_id=j.id and l.sacco_id=j.sacco_id and l.station_id=j.station_id
          join gl_account b on b.id=l.account_id and b.sacco_id=j.sacco_id
          left join gl_account first_account on first_account.id=:startAccount and first_account.sacco_id=j.sacco_id
          left join gl_account last_account on last_account.id=:endAccount and last_account.sacco_id=j.sacco_id
          left join accounting_posted_voucher_document d on d.journal_id=j.id and d.sacco_id=j.sacco_id and d.station_id=j.station_id and d.issued_at<=:cutoff
          left join accounting_voucher v on v.journal_id=j.id and v.sacco_id=j.sacco_id and v.station_id=j.station_id and v.posted_at<=:cutoff
          left join lateral (
            select %s narration,%s name,%s name_sw
            from accounting_voucher_transaction t
            join accounting_voucher_posting e on e.transaction_id=t.id and e.voucher_id=t.voucher_id
                and e.sacco_id=t.sacco_id and e.station_id=t.station_id
            left join gl_transaction_code def on def.id=t.transaction_id and def.sacco_id=t.sacco_id
            where t.voucher_id=v.id and t.sacco_id=v.sacco_id and t.station_id=v.station_id and e.account_id=l.account_id
                and e.side=case when l.debit>0 then 'DEBIT' else 'CREDIT' end and e.amount=l.debit+l.credit
          ) entry on true
          left join accountant_loan_post p on p.journal_id=j.id and p.sacco_id=j.sacco_id and p.station_id=j.station_id
              and p.state='POSTED' and p.recorded_at<=:cutoff
          left join loan_adjustment_decision ad on ad.journal_id=j.id
          left join loan_adjustment_request q on q.id=ad.request_id and q.sacco_id=j.sacco_id and q.station_id=j.station_id
          left join loan_charge_command charge on charge.journal_id=j.id and charge.sacco_id=j.sacco_id and charge.station_id=j.station_id
          left join loan_applications a on a.id=coalesce(p.loan_id,q.loan_id,charge.loan_id) and a.sacco_id=j.sacco_id and a.station_id=j.station_id
          left join accountant_loan_record lr on lr.loan_id=p.loan_id and lr.sacco_id=p.sacco_id and lr.station_id=p.station_id
          %s
          left join loan_borrower_contact m on m.loan_id=a.id and m.sacco_id=a.sacco_id and m.station_id=a.station_id
          left join accountant_loan_receipt_row x on x.posting_id=p.id and x.sacco_id=p.sacco_id and x.station_id=p.station_id
          left join accountant_loan_receipt r on r.id=x.receipt_id and r.sacco_id=j.sacco_id and r.station_id=j.station_id and r.posted_at<=:cutoff
          left join members u on u.id=coalesce(v.posted_by,r.posted_by,p.actor_id,j.maker_id) and u.sacco_id=j.sacco_id
          %s
          where j.sacco_id=:institution and j.station_id=:branch and j.state='POSTED'
            and j.posted_at<=:cutoff and j.recorded_at<=:cutoff and j.effective_date between :from and :through
            and (cast(:startAccount as uuid) is null or b.code collate "C">=first_account.code)
            and (cast(:endAccount as uuid) is null or b.code collate "C"<=last_account.code)
            and (cast(:clientId as uuid) is null or coalesce(v.client_id,r.borrower_party_id,m.id)=:clientId)
        )
        """.formatted(RECEIPT_REFERENCE,POST_ITEM_ID,
            PostingDescriptionSql.withoutLoanPickerLabel("x.description","a.loan_id","lr.product_name"),
            PostingDescriptionSql.withoutLoanPickerLabel("p.notes","a.loan_id","lr.product_name"),
            PostingDescriptionSql.withoutLoanPickerLabel("j.reason","a.loan_id","lr.product_name"),
            PostingDescriptionSql.singleValue(PostingDescriptionSql.withoutTransactionPickerLabel("t")),
            PostingDescriptionSql.singleValue(PostingDescriptionSql.transactionName("t","def")),
            PostingDescriptionSql.singleValue(PostingDescriptionSql.transactionNameSw("t","def")),
            PostingDescriptionSql.repaymentActivity("j"),RECEIPT_JOINS);
    private static final String CASH=CASH_RANGE+"""
        report_rows as (
          select l.code||' | '||l.name as "groupName",j.effective_date::text||j.posted_at::text||l.line_key as "rowOrder",
            j.effective_date as date,
            coalesce(nullif(v.client_number,''),nullif(r.client_number,''),nullif(m.member_no,''),credited.codes) as "clientNumber",
            coalesce(v.party,r.party,m.full_name,'') as name,
            j.source_type,j.source_reference,
            coalesce(repayment_activity.name,%s) activity_name,
            coalesce(repayment_activity.name_sw,def.name_sw) activity_name_sw,
            array[%s,v.description,case when j.reverses_id is not null then j.reason end,
                 %s,r.description,%s,%s]::text[] as descriptions,
            d.number as reference,
            l.debit as "moneyIn",l.credit as "moneyOut",
            case when q.kind='DISBURSEMENT_REVERSAL' then q.amount when p.id is not null then case when l.debit>0 then p.principal_amount else 0 end else null end as "principalIn",
            case when p.id is not null then case when l.credit>0 then p.principal_amount else 0 end else null end as "principalOut",
            case when p.id is not null then case when l.debit>0 then p.interest_amount else 0 end else null end as "interestIn",
            case when p.id is not null then case when l.credit>0 then p.interest_amount else 0 end else null end as "interestOut",
            case when l.cash_count=1 or l.expense=0 then l.expense
                 when l.expense=l.total and l.cash_credit=l.total then l.credit end as "expenseDr",
            case when l.cash_count=1 or l.other_income=0 then l.other_income
                 when l.other_income=l.total and l.cash_debit=l.total then l.debit end as "otherIncomeCr",
            case when l.cash_count=1 or l.creditors=0 then l.creditors
                 when l.creditors=l.total and l.cash_debit=l.total then l.debit end as "otherCreditorsCr"
          from gl_journal j
          left join accounting_posted_voucher_document d on d.journal_id=j.id and d.sacco_id=j.sacco_id and d.station_id=j.station_id and d.issued_at<=:cutoff
          left join accounting_voucher v on v.journal_id=j.id and v.sacco_id=j.sacco_id and v.station_id=j.station_id
          left join accountant_loan_post p on p.journal_id=j.id and p.sacco_id=j.sacco_id and p.station_id=j.station_id and p.state='POSTED' and p.recorded_at<=:cutoff
          left join loan_adjustment_decision ad on ad.journal_id=j.id
          left join loan_adjustment_request q on q.id=ad.request_id and q.sacco_id=j.sacco_id and q.station_id=j.station_id
          left join accountant_loan_topup topup on topup.journal_id=j.id and topup.sacco_id=j.sacco_id and topup.station_id=j.station_id
            and topup.recorded_at<=:cutoff
          left join loan_product_account_binding source_binding on source_binding.loan_id=topup.source_id
            and source_binding.sacco_id=topup.sacco_id and source_binding.station_id=topup.station_id and source_binding.linked_at<=:cutoff
          cross join lateral (
            with entries as materialized (
              -- Posted vouchers preserve the transaction grouping of their validated journal lines.
              select x.transaction_id,x.transaction_id::text||'/'||x.entry_no::text as line_key,x.account_id,
                case x.side when 'DEBIT' then x.amount else 0 end as debit,case x.side when 'CREDIT' then x.amount else 0 end as credit
              from accounting_voucher_posting x where x.voucher_id=v.id and x.sacco_id=j.sacco_id and x.station_id=j.station_id
              union all
              select null::uuid,z.id::text,z.account_id,z.debit,z.credit from gl_journal_line z
              where v.id is null and z.journal_id=j.id and z.sacco_id=j.sacco_id and z.station_id=j.station_id
            )
            select e.*,b.code,b.name,b.purpose,
              count(*) filter(where is_cash) over movement as cash_count,
              sum(e.debit) over movement as total,
              sum(case when is_cash then e.debit else 0 end) over movement as cash_debit,
              sum(case when is_cash then e.credit else 0 end) over movement as cash_credit,
              sum(case when eligible and b.type='EXPENSE' then e.debit else 0 end) over movement as expense,
              sum(case when eligible and b.type='INCOME' and interest_heading.id is null then e.credit else 0 end) over movement as other_income,
              sum(case when eligible and b.type='LIABILITY' and b.purpose='PAYABLE' then e.credit else 0 end) over movement as creditors
            from entries e join gl_account b on b.id=e.account_id and b.sacco_id=:institution
            left join gl_account interest_heading on interest_heading.id=b.parent_id and interest_heading.sacco_id=b.sacco_id
              and interest_heading.type='INCOME' and interest_heading.kind='HEADING' and interest_heading.code='511000'
              and exists(select 1 from gl_account h where h.id=interest_heading.parent_id and h.sacco_id=b.sacco_id
                and h.type='INCOME' and h.kind='HEADING' and h.code='510000')
            cross join lateral (select b.id in(select id from cash_accounts) or b.purpose in ('CASH','BANK','MOBILE_MONEY') as is_cash) cash
            cross join lateral (select not is_cash and b.id is distinct from p.principal_account_id and b.id is distinct from p.interest_account_id
              and b.id is distinct from source_binding.principal_account_id and b.id is distinct from source_binding.interest_account_id
              and b.id is distinct from (case when q.kind='DISBURSEMENT_REVERSAL' then q.credit_account_id end) as eligible) component
            window movement as (partition by e.transaction_id)
          ) l
          left join loan_payoff_post payoff on payoff.journal_id=j.id and payoff.sacco_id=j.sacco_id and payoff.station_id=j.station_id
          left join loan_payoff_refund refund on refund.voucher_id=coalesce(v.reverses_id,v.id)
          left join loan_payoff_post refunded on refunded.id=refund.payoff_id and refunded.sacco_id=j.sacco_id and refunded.station_id=j.station_id
          left join loan_applications a on a.id=coalesce(p.loan_id,q.loan_id,payoff.loan_id,refunded.loan_id)
            and a.sacco_id=j.sacco_id and a.station_id=j.station_id
          left join accountant_loan_record lr on lr.loan_id=p.loan_id and lr.sacco_id=p.sacco_id and lr.station_id=p.station_id
          %s
          left join loan_borrower_contact m on m.loan_id=a.id and m.sacco_id=j.sacco_id and m.station_id=j.station_id
          left join accounting_voucher_transaction t on t.id=l.transaction_id and t.voucher_id=v.id and t.sacco_id=j.sacco_id and t.station_id=j.station_id
          left join gl_transaction_code def on def.id=t.transaction_id and def.sacco_id=t.sacco_id
          left join accountant_loan_receipt_row x on x.posting_id=p.id and x.sacco_id=p.sacco_id and x.station_id=p.station_id
          left join accountant_loan_receipt r on r.id=x.receipt_id and r.sacco_id=j.sacco_id and r.station_id=j.station_id and r.posted_at<=:cutoff
          left join lateral (
            select string_agg(g.code, ', ' order by g.code collate "C") as codes
            from (
              select e.account_id from accounting_voucher_posting e
              where l.transaction_id is not null and e.voucher_id=v.id and e.transaction_id=l.transaction_id
                and e.sacco_id=j.sacco_id and e.station_id=j.station_id and e.side='CREDIT' and e.amount>0
              union
              select e.account_id from gl_journal_line e
              where l.transaction_id is null and e.journal_id=j.id and e.sacco_id=j.sacco_id
                and e.station_id=j.station_id and e.credit>0
            ) credit join gl_account g on g.id=credit.account_id and g.sacco_id=j.sacco_id
            where coalesce(nullif(v.client_number,''),nullif(r.client_number,''),nullif(m.member_no,'')) is null
          ) credited on true
          where j.sacco_id=:institution and j.station_id=:branch and j.state='POSTED' and j.posted_at<=:cutoff and j.recorded_at<=:cutoff
            and j.effective_date between :from and :through
            and (l.account_id in(select id from cash_range) or (not :bounded and l.purpose in ('CASH','BANK','MOBILE_MONEY')))
            and (cast(:clientId as uuid) is null or coalesce(v.client_id,r.borrower_party_id,m.id)=:clientId)
        )
        """.formatted(PostingDescriptionSql.transactionName("t","def"),PostingDescriptionSql.withoutTransactionPickerLabel("t"),
            PostingDescriptionSql.withoutLoanPickerLabel("x.description","a.loan_id","lr.product_name"),
            PostingDescriptionSql.withoutLoanPickerLabel("p.notes","a.loan_id","lr.product_name"),
            PostingDescriptionSql.withoutLoanPickerLabel("j.reason","a.loan_id","lr.product_name"),
            PostingDescriptionSql.repaymentActivity("j"));
    private static final String CLIENT_JOINS="""
        join loan_applications a on a.id=e.loan_application_id and a.sacco_id=:institution and a.station_id=:branch
        join loan_borrower_contact m on m.loan_id=a.id and m.sacco_id=a.sacco_id and m.station_id=a.station_id
        left join accountant_loan_record r on r.loan_id=a.id and r.sacco_id=a.sacco_id and r.station_id=a.station_id
        """;
    private static String loanSource(Parameters parameters) {
        return parameters.registeredByStaffId() == null ? LOAN_SOURCE : STAFF_LOAN_SOURCE;
    }
    private static final String MONTHLY_DISBURSEMENT = """
        with candidates as (
          select a.id, nullif(a.loan_id,'') loan_id, r.loan_id recorded_loan_id, a.sacco_id, a.station_id,
            a.loan_product_setting_id product_id, a.loan_type,
            a.borrower_party_id, a.disbursement_date, a.repayment_schedule_json contract,
            coalesce(nullif(p.product_name,''),r.product_name,a.loan_type) product_name,
            l.principal, f.journal_id, f.money_account_id
          from loan_applications a
          left join accountant_loan_record r on r.loan_id=a.id and r.sacco_id=a.sacco_id and r.station_id=a.station_id
          left join loan_product_settings p on p.id=a.loan_product_setting_id and p.sacco_id=a.sacco_id
          left join loan_ledgers l on l.loan_application_id=a.id and l.sacco_id=a.sacco_id and l.station_id=a.station_id
            and l.created_at<=:cutoff and l.disbursement_date=a.disbursement_date and l.principal=a.amount
          left join accountant_loan_post f on f.loan_id=a.id and f.sacco_id=a.sacco_id and f.station_id=a.station_id
            and f.kind='DISBURSEMENT' and f.state='POSTED' and f.recorded_at<=:cutoff
            and f.effective_date=a.disbursement_date and f.principal_amount=l.principal
            and exists(select 1 from gl_journal j where j.id=f.journal_id and j.sacco_id=f.sacco_id and j.station_id=f.station_id
              and j.state='POSTED' and j.posted_at<=:cutoff and j.effective_date=f.effective_date)
          where a.sacco_id=:institution and a.station_id=:branch and a.created_at<=:cutoff
            and a.disbursement_date between :from and :through and """+LOAN_SELECTION+"""
            and not exists (
              select 1 from loan_adjustment_request q
              join loan_adjustment_decision d on d.request_id=q.id
              join gl_journal j on j.id=d.journal_id and j.sacco_id=q.sacco_id and j.station_id=q.station_id
              where q.loan_id=a.id and q.sacco_id=a.sacco_id and q.station_id=a.station_id
                and q.kind='DISBURSEMENT_REVERSAL' and q.effective_date<=:through
                and j.state='POSTED' and j.posted_at<=:cutoff)
            and not exists (
              select 1 from accountant_loan_topup t
              join accountant_loan_topup x on x.reverses_id=t.id and x.sacco_id=t.sacco_id and x.station_id=t.station_id
              join gl_journal j on j.id=x.journal_id and j.sacco_id=x.sacco_id and j.station_id=x.station_id
              where t.loan_id=a.id and t.sacco_id=a.sacco_id and t.station_id=a.station_id
                and t.reverses_id is null and x.effective_date<=:through and x.recorded_at<=:cutoff
                and j.state='POSTED' and j.posted_at<=:cutoff)
        ), verified as materialized (
          select c.*, coalesce(c.principal is not null and (c.journal_id is not null or origin.checked),false) posted
          from candidates c
          left join lateral (
            select count(*)=2 and count(distinct j.voucher_id)=1
              and sum(j.debit-j.credit)=0
              and sum(j.debit-j.credit) filter(where j.account_code='LOAN_PRINCIPAL')=c.principal
              and sum(j.credit-j.debit) filter(where j.account_code='DISBURSEMENT_CLEARING')=c.principal
              and bool_and(j.effective_date=c.disbursement_date) checked
            from loan_journal_entries j
            where c.journal_id is null and j.loan_application_id=c.id and j.transaction_id is null and j.posted_at<=:cutoff
          ) origin on true
        ), monthly_loans as (
          select c.id, c.loan_id, c.recorded_loan_id, c.disbursement_date, c.product_id, c.product_name,
            case when c.product_id is null then c.loan_type end legacy_loan_type,
            case when c.product_id is null then c.product_name end legacy_product_name,
            case when b.kind in ('JOINT_GROUP','ORGANIZATION') then 'NOT_APPLICABLE'
              when dates.birth is null or dates.birth>c.disbursement_date then 'UNKNOWN' end age_status,
            case when dates.birth<=c.disbursement_date then extract(year from age(c.disbursement_date,dates.birth))::int end age,
            case when b.kind in ('JOINT_GROUP','ORGANIZATION') then 'NOT_APPLICABLE'
              when profile.gender in ('MALE','FEMALE','OTHER','NOT_DISCLOSED') then profile.gender else 'UNKNOWN' end gender,
            cash.paid net_disbursed, c.principal,
            case when terms.checked then terms.interest end interest,
            case when terms.checked then c.principal+terms.interest end instalments
          from verified c
          left join loan_borrower_party b on b.id=c.borrower_party_id and b.sacco_id=c.sacco_id
            and (b.kind='CLIENT' or b.group_station_id=c.station_id)
          left join lateral (
            select r.profile->>'birthDate' birth, r.profile->>'gender' gender
            from client_onboarding_revision r
            where b.kind='CLIENT' and r.client_id=b.client_id and r.sacco_id=c.sacco_id and r.station_id=c.station_id
              and r.mode<>'DRAFT' and r.recorded_at<=:cutoff
            order by r.sequence desc limit 1
          ) profile on true
          cross join lateral (select case when profile.birth ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$'
            and pg_input_is_valid(profile.birth,'date') then profile.birth::date end birth) dates
          left join lateral (
            select sum(l.credit-l.debit) paid from gl_journal_line l
            where l.journal_id=c.journal_id and l.sacco_id=c.sacco_id and l.station_id=c.station_id and l.account_id=c.money_account_id
          ) cash on true
          left join lateral (
            select sum(i.interest) interest,
              count(*) between 1 and 600 and sum(i.principal)=c.principal
              and count(*)=case when jsonb_typeof(c.contract->'schedule')='array' then jsonb_array_length(c.contract->'schedule') end
              and bool_and((
                entry.item->>'dueDate'=i.due_date::text
                and i.principal=case when entry.item->>'principalComponent' ~ '^[0-9]{1,16}([.][0-9]{1,8})?$'
                  then (entry.item->>'principalComponent')::numeric end
                and i.interest=case when entry.item->>'interestComponent' ~ '^[0-9]{1,16}([.][0-9]{1,8})?$'
                  then (entry.item->>'interestComponent')::numeric end
              ) is true) checked
            from loan_ledger_installments i
            cross join lateral (select c.contract->'schedule'->(i.installment_number-1) item) entry
            where i.loan_application_id=c.id
          ) terms on true
          where c.posted
        )
        """;
    private static final String DISBURSEMENT_BY_AGE = """
        , report_rows as (
          select to_char(disbursement_date,'YYYY-MM') as "groupName",
            disbursement_date::text||'|'||id::text as "rowOrder",
            loan_id as "loanId", id as "loanApplicationId", recorded_loan_id as "recordedLoanId",
            product_name as "loanTypeName", age, age_status as "ageStatus", 1::numeric as "loanCount",
            net_disbursed as "netDisbursed", principal as "totalPrincipal", interest as "totalInterest",
            instalments as "scheduledPrincipalInterest"
          from monthly_loans
        )
        """;
    private static final String DISBURSEMENT_BY_GENDER = """
        , report_rows as (
          select to_char(disbursement_date,'YYYY-MM') as "groupName",
            jsonb_build_array(lower(max(product_name)),product_id,legacy_loan_type,legacy_product_name,gender)::text as "rowOrder",
            max(product_name) as "loanTypeName", gender, count(*)::numeric as "loanCount",
            case when count(*)=count(net_disbursed) then sum(net_disbursed) end as "netDisbursed",
            sum(principal) as "totalPrincipal",
            case when count(*)=count(interest) then sum(interest) end as "totalInterest",
            case when count(*)=count(instalments) then sum(instalments) end as "scheduledPrincipalInterest"
          from monthly_loans
          group by "groupName",product_id,legacy_loan_type,legacy_product_name,gender
        )
        """;

    private static String disbursements(String loanSource){
        return loanSource+"""
            , report_rows as (
              select to_char(e.disbursement_date,'YYYY-MM')||' | '||coalesce(r.product_name,a.loan_type)||' | '||coalesce(p.money_account_name,'@unknown') as "groupName",
                to_char(e.disbursement_date,'YYYY-MM') as month,coalesce(r.product_name,a.loan_type) as product,
                a.sacco_id as "institutionCode",a.station_id as "branchCode",
                e.disbursement_date::text||e.loan_id||a.id::text as "rowOrder",m.member_no as "clientNumber",m.full_name as name,e.loan_id as "loanId",
                a.id as "loanApplicationId",r.loan_id as "recordedLoanId",
                coalesce(case when e.complete then e.original_principal end,p.principal_amount) as disbursed,
                (select sum(l.credit-l.debit) from gl_journal_line l
                  where l.journal_id=p.journal_id and l.sacco_id=p.sacco_id and l.station_id=p.station_id
                    and l.account_id=p.money_account_id) as "netDisbursed",
                case when jsonb_typeof(a.financial_snapshot->'interestRate')='number'
                     then round((a.financial_snapshot->>'interestRate')::numeric*100,2) end as "loanRate",
                case when e.complete and e.monthly_principal_minimum is null then e.scheduled_interest end as "totalInterest",
                case when e.complete then e.periodic_payment end as instalment,
                a.repayment_frequency as frequency,e.disbursement_date as "disbursementDate",
                case when e.complete then e.maturity end as maturity,case when e.complete then e.installments end as periods,
                d.number as reference,p.money_account_name as "disbursementAccount"
              from exposure e
            """+CLIENT_JOINS+"""
              left join accountant_loan_post p on p.loan_id=a.id and p.sacco_id=a.sacco_id and p.station_id=a.station_id
                and p.kind='DISBURSEMENT' and p.state='POSTED' and p.recorded_at<=:cutoff
                and exists(select 1 from gl_journal j where j.id=p.journal_id and j.state='POSTED' and j.posted_at<=:cutoff)
              left join accounting_posted_voucher_document d on d.journal_id=p.journal_id and d.sacco_id=p.sacco_id and d.station_id=p.station_id and d.issued_at<=:cutoff
            ) """;
    }
    private static String expected(String loanSource){
        String known=loanSource.replace(":through","least(:through,cast(:cutoff at time zone 'Africa/Dar_es_Salaam' as date))");
        return known+"""
            , report_rows as (
              select coalesce(r.product_name,a.loan_type) as "groupName",i.due_date::text||e.loan_id||i.id::text as "rowOrder",
                i.id as "instalmentId",a.borrower_party_id as "borrowerId",
                m.member_no as "clientNumber",m.full_name as name,m.phone,e.loan_id as "loanId",i.due_date as "dueDate",
                a.id as "loanApplicationId",r.loan_id as "recordedLoanId",
                e.principal as "principalBalance",i.principal-coalesce(pa.principal,0) as "principalDue",
                i.interest-coalesce(pa.interest,0)-coalesce(pa.excluded,0)-coalesce(w.waived,0) as "interestDue",
                i.principal-coalesce(pa.principal,0)+i.interest-coalesce(pa.interest,0)-coalesce(pa.excluded,0)-coalesce(w.waived,0) as "expectedTotal"
              from exposure e
            """+CLIENT_JOINS+"""
              join lateral (
                select id,due_date,principal,interest from loan_ledger_installments where loan_application_id=e.loan_application_id
                union all
                select id,due_date,principal-principal_paid,interest-interest_paid-excluded from recurring_cycles
                  where loan_application_id=e.loan_application_id
              ) i on true
              left join installment_allocations pa on pa.installment_id=i.id
              left join waiver_allocations w on w.installment_id=i.id
              where e.complete and not exists(select 1 from lifecycle x where x.loan_application_id=e.loan_application_id and (x.written_off<>0 or x.cancelled<>0))
                and i.due_date between :from and :through
                and (i.principal>coalesce(pa.principal,0) or i.interest>coalesce(pa.interest,0)+coalesce(pa.excluded,0)+coalesce(w.waived,0))
            ) """;
    }
    public Map<String,Object> soleRepaymentLoan(AppUserPrincipal actor,Parameters parameters) {
        // Two candidates are enough to tell whether the filter identifies one loan.
        var candidates=jdbc.query(loanSource(parameters)+"""
            select m.member_no as "clientNumber",m.full_name as name,e.loan_id as "loanId",
              a.id as "loanApplicationId",r.loan_id as "recordedLoanId",
              coalesce(r.product_name,a.loan_type) product,coalesce(initial.due_date,a.first_repayment_date) as "startDate",
              case when e.complete then e.original_principal end disbursed,case when e.complete then e.principal end as "principalBalance",
              case when e.complete then e.scheduled_interest-e.paid_interest-e.excluded_interest-e.waived_interest end as "interestBalance"
            from exposure e
            """+CLIENT_JOINS+"""
            left join loan_ledger_installments initial on initial.loan_application_id=e.loan_application_id
              and initial.installment_number=1
            where not exists(select 1 from missing)
            order by e.loan_application_id limit 2
            """,parameters(actor,parameters).addValue("disbursementPeriod",false),(r,n)->row(r));
        return candidates.size()==1?candidates.getFirst():Map.of();
    }
    private static String repayments(String loanSource){
        return loanSource+"""
            , principal_events as (
              select t.loan_application_id,t.id,t.id transaction_id,t.payment_date date,t.posted_at,t.sequence,-t.sign*t.principal_amount change
              from transactions t join exposure e on e.loan_application_id=t.loan_application_id where e.complete
              union all
              select q.loan_id,q.id,null::uuid,q.effective_date,j.posted_at,0,q.principal_change
              from loan_adjustment_request q join loan_adjustment_decision d on d.request_id=q.id
              join gl_journal j on j.id=d.journal_id and j.state='POSTED'
              join exposure e on e.loan_application_id=q.loan_id and e.complete
              where q.sacco_id=:institution and q.station_id=:branch and q.effective_date<=:through and j.posted_at<=:cutoff
            ), receipt_numbers as (
              select t.id,coalesce(d.number,t.receipt_reference) as number
              from transactions t
              left join accountant_loan_post p on p.transaction_id=t.id and p.loan_id=t.loan_application_id
                and p.sacco_id=t.sacco_id and p.station_id=t.station_id and p.state='POSTED' and p.recorded_at<=:cutoff
              left join accounting_archive.gl_operational_bridge bridge on p.id is null and bridge.voucher_id=t.id
                and bridge.sacco_id=t.sacco_id and bridge.station_id=t.station_id
              left join accounting_posted_voucher_document d on d.journal_id=coalesce(p.journal_id,bridge.journal_id)
                and d.sacco_id=t.sacco_id and d.station_id=t.station_id and d.issued_at<=:cutoff
            ), running_principal as (
              select v.*,e.original_principal+sum(v.change) over(partition by v.loan_application_id order by v.date,v.posted_at,v.sequence,v.id rows unbounded preceding) balance
              from principal_events v join exposure e on e.loan_application_id=v.loan_application_id
            ), interest_events as (
              select t.loan_application_id,t.id transaction_id,t.sequence,
                t.sign*(t.interest_amount-t.interest_returned+t.future_interest_excluded) reduction
              from transactions t join exposure e on e.loan_application_id=t.loan_application_id and e.complete
              union all
              select w.loan_id,null::uuid,w.sequence,(case when w.kind='WAIVER' then 1 else -1 end)*w.amount
              from loan_interest_waiver w join exposure e on e.loan_application_id=w.loan_id and e.complete
              where w.sacco_id=:institution and w.station_id=:branch and w.created_at<=:cutoff and w.effective_date<=:through
            ), running_interest as (
              select transaction_id,sum(reduction) over(partition by loan_application_id order by sequence rows unbounded preceding) reduced
              from interest_events
            ), report_rows as (
              select m.member_no||' | '||m.full_name||' | '||e.loan_id||' | '||coalesce(r.product_name,a.loan_type) as "groupName",
                t.payment_date::text||t.posted_at::text||lpad(t.sequence::text,20,'0')||t.id::text as "rowOrder",
                t.id transaction_id,t.loan_application_id,a.id as "loanApplicationId",r.loan_id as "recordedLoanId",
                t.payment_date date,receipt.number reference,t.kind as "entryKind",original.number as "reversesReference",
                repayment_activity.name activity_name,repayment_activity.name_sw activity_name_sw,
                v.balance-v.change as "openingPrincipal",t.sign*t.principal_amount as "principalPaid",t.sign*t.interest_amount as "interestPaid",
                t.sign*t.amount as payment,v.balance as "closingPrincipal",
                e.scheduled_interest-b.reduced as "closingInterest",e.original_principal disbursed,e.principal as "principalBalance",
                e.scheduled_interest-e.paid_interest-e.excluded_interest-e.waived_interest as "interestBalance",
                m.member_no as "clientNumber",m.full_name name,e.loan_id as "loanId",coalesce(r.product_name,a.loan_type) product,coalesce(initial.due_date,a.first_repayment_date) as "startDate"
              from exposure e
            """+CLIENT_JOINS+"""
              join transactions t on t.loan_application_id=e.loan_application_id
              left join gl_activity repayment_activity on repayment_activity.sacco_id=t.sacco_id
                and repayment_activity.system_key='LOAN_REPAYMENT' and t.kind='PAYMENT'
              join running_principal v on v.transaction_id=t.id
              join running_interest b on b.transaction_id=t.id
              left join loan_ledger_installments initial on initial.loan_application_id=e.loan_application_id and initial.installment_number=1
              join receipt_numbers receipt on receipt.id=t.id
              left join receipt_numbers original on original.id=t.reverses_transaction_id
              where e.complete and t.payment_date>=:from
            ) """;
    }
    private static String loans(String loanSource){
        String band="case when e.dpd<=30 then 0 when e.dpd<=90 then 1 when e.dpd<=180 then 2 when e.dpd<=365 then 3 else 4 end";
        var values=new LinkedHashMap<String,String>();
        values.put("disbursed","e.original_principal");values.put("contractTotal","case when e.monthly_principal_minimum is null then e.original_principal+e.scheduled_interest end");values.put("instalment","e.periodic_payment");
        values.put("principalBalance","e.principal");values.put("interestBalance","e.scheduled_interest-e.paid_interest-e.excluded_interest-e.waived_interest");values.put("totalPrincipal","e.original_principal");
        values.put("principalPaid","e.paid_principal");values.put("principalArrears","e.overdue_principal");values.put("totalInterest","case when e.monthly_principal_minimum is null then e.scheduled_interest end");values.put("interestPaid","e.paid_interest");values.put("interestArrears","e.overdue_interest");
        for(int i=0;i<5;i++)values.put("band"+i,"case when "+band+"="+i+" then e.principal else 0 end");
        values.put("overdue","e.overdue_principal+e.overdue_interest");
        values.put("referenceProvision","round(e.principal*(case when e.dpd<=30 then 0 when e.dpd<=90 then .10 when e.dpd<=180 then .30 when e.dpd<=365 then .50 else 1 end),2)");
        String money=values.entrySet().stream().map(v->"case when e.complete then "+v.getValue()+" else null end as \""+v.getKey()+"\"").reduce((x,y)->x+","+y).orElseThrow();
        return loanSource+"""
            , report_rows as (
              select e.complete,coalesce(r.product_name,a.loan_type) as "groupName",e.loan_id||e.loan_application_id::text as "rowOrder",
                m.member_no as "clientNumber",m.full_name as name,m.phone,e.loan_id as "loanId",
                a.id as "loanApplicationId",r.loan_id as "recordedLoanId",null::text gender,null::text as "defaultRate",
                e.disbursement_date as "disbursementDate",case when e.complete then e.maturity end as maturity,
                case when e.complete then e.installments end as periods,a.financial_snapshot->>'repaymentFrequency' frequency,
            """+money+" from exposure e "+CLIENT_JOINS+") ";
    }
}
