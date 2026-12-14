package com.sacco.mvp.accounting.repository;

import com.sacco.mvp.accounting.dto.VoucherDtos.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import java.sql.*;
import java.time.*;
import java.util.*;

@Repository @RequiredArgsConstructor
public class VoucherRepository {
    private final JdbcTemplate jdbc;
    public void validatePettyCash(String institution,String branch,java.time.LocalDate day,Type type,String entries){
        var issue=jdbc.queryForObject("select petty_cash_plan_issue(?,?,?,?,?::jsonb)",String.class,institution,branch,day,type.name(),entries);
        if(issue!=null)throw pettyIssue(issue);
    }
    private static RuntimeException pettyError(org.springframework.dao.DataAccessException e){
        String message=e.getMostSpecificCause().getMessage();
        return message!=null && message.contains("petty.error.")?pettyIssue(message):e;
    }
    private static Invalid pettyIssue(String message){
        for(String code:List.of("expense","topup","scope","coverage","funds","reversal"))
            if(message!=null && message.contains("petty.error."+code))return new Invalid("","petty"+Character.toUpperCase(code.charAt(0))+code.substring(1));
        return new Invalid("","request");
    }
    private static final String ORDINARY_ACCOUNT=" and not gl_account_requires_loan_source(gl_account.id)";
    private static final String HEAD="""
        select v.id,v.sacco_id,v.station_id,v.type,v.number,v.effective_date,v.party,v.reference,v.description,v.evidence,
        v.money_account_id,v.total,v.transaction_count,v.journal_id,v.posted_by,v.posted_at,v.reverses_id,v.client_id,v.client_number,
        m.full_name posted_by_name,i.sacco_name institution_name,
        (select c.category from statement_equity_classification c where c.sacco_id=v.sacco_id and c.station_id=v.station_id and c.journal_id=v.journal_id order by c.version desc limit 1) equity_movement,
        coalesce((select nullif(s.address_location,'') from sacco_stations s where s.sacco_id=v.sacco_id and s.station_id=v.station_id),v.station_id) branch_name,
        r.id reversed_by,r.number reversed_by_number,null::text source_type,null::text source_reference
        from accounting_voucher v join members m on m.id=v.posted_by join registered_saccos i on i.sacco_id=v.sacco_id
        left join accounting_voucher r on r.reverses_id=v.id
        """;
    private static final String SYSTEM_HEAD="""
        select v.journal_id id,v.sacco_id,v.station_id,v.type,v.number,v.effective_date,coalesce(b.full_name,'') party,
        coalesce(original.number,'') reference,coalesce(nullif(p.notes,''),j.reason) description,j.evidence_reference evidence,
        v.money_account_id,case when v.type='RECEIPT' and payoff.id is not null then payoff.cash else v.total end total,
        1 transaction_count,v.journal_id,j.maker_id posted_by,j.posted_at,original.journal_id reverses_id,
        null::uuid client_id,b.member_no client_number,m.full_name posted_by_name,i.sacco_name institution_name,null::text equity_movement,
        coalesce(nullif(s.address_location,''),v.station_id) branch_name,
        correction.journal_id reversed_by,correction.number reversed_by_number,j.source_type,j.source_reference
        from accounting_system_voucher v join gl_journal j on j.id=v.journal_id
        join members m on m.id=j.maker_id join registered_saccos i on i.sacco_id=v.sacco_id
        join sacco_stations s on s.sacco_id=v.sacco_id and s.station_id=v.station_id
        left join accountant_loan_post p on p.journal_id=j.id and p.sacco_id=v.sacco_id and p.station_id=v.station_id
        left join loan_charge_command c on c.journal_id=j.id and c.sacco_id=v.sacco_id and c.station_id=v.station_id
        left join loan_payoff_post payoff on payoff.journal_id=j.id and payoff.sacco_id=v.sacco_id and payoff.station_id=v.station_id
        left join loan_applications a on a.id=coalesce(p.loan_id,c.loan_id,payoff.loan_id) and a.sacco_id=v.sacco_id and a.station_id=v.station_id
        left join loan_borrower_directory b on b.party_id=a.borrower_party_id and b.sacco_id=a.sacco_id
        left join accounting_system_voucher original on original.journal_id=j.reverses_id
        left join gl_journal undo on undo.reverses_id=j.id and undo.state='POSTED'
        left join accounting_system_voucher correction on correction.journal_id=undo.id
        """;
    public void lockRequest(String institution,String branch,UUID key){jdbc.queryForList("select pg_advisory_xact_lock(hashtextextended(?,0))","CORE/"+institution+"/"+branch+"/"+key);}
    public Optional<Voucher> byRequest(String institution,String branch,UUID key){return jdbc.query(HEAD+" where v.sacco_id=? and v.station_id=? and v.request_key=?",this::voucher,institution,branch,key).stream().findFirst();}
    public boolean isFixedAssetRequest(String institution,String branch,UUID key) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from fixed_asset_command where sacco_id=? and station_id=? and request_key=?)
            """,Boolean.class,institution,branch,key));
    }
    public String fixedAssetSource(String institution,String branch,UUID journal) {
        return jdbc.queryForObject("""
            select case when exists(select 1 from fixed_asset where sacco_id=j.sacco_id and station_id=j.station_id
                and source_journal=j.id) then 'LINKED'
                when exists(select 1 from fixed_asset_command c where c.sacco_id=j.sacco_id and c.station_id=j.station_id
                and c.request_key=j.request_key) then 'OWNED' else '' end
            from gl_journal j where j.sacco_id=? and j.station_id=? and j.id=?
            """,String.class,institution,branch,journal);
    }
    public boolean sameRequest(UUID id,String hash,UUID actor){return Boolean.TRUE.equals(jdbc.queryForObject("select payload_hash=? and posted_by=? from accounting_voucher where id=?",Boolean.class,hash,actor,id));}
    public boolean loanRequestExists(String institution,String branch,UUID key){return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from accountant_loan_receipt where sacco_id=? and station_id=? and request_key=?)",Boolean.class,institution,branch,key));}
    public Optional<Voucher> find(String institution,String branch,Type type,UUID id,boolean lock){return jdbc.query(HEAD+" where v.sacco_id=? and v.station_id=? and v.type=? and v.id=?"+(lock?" for update of v":""),this::voucher,institution,branch,type.name(),id).stream().findFirst();}
    public boolean isPayoffVoucher(UUID journal) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from loan_payoff_post where journal_id=?)",Boolean.class,journal));
    }
    public Optional<Voucher> findSystem(String institution,String branch,Type type,UUID id){
        return jdbc.query(SYSTEM_HEAD+" where v.sacco_id=? and v.station_id=? and v.type=? and v.journal_id=?",this::voucher,institution,branch,type.name(),id).stream().findFirst();
    }
    public record PayoffRefund(UUID loan,String loanNumber,String client,UUID payable,java.math.BigDecimal amount,LocalDate payoffDate) {}
    public Optional<PayoffRefund> payoffRefund(String institution,String branch,UUID id,boolean lock) {
        return jdbc.query("""
            select p.loan_id,a.loan_id loan_number,b.full_name,p.payable_account_id,p.refund,p.effective_date
            from loan_payoff_post p join loan_applications a on a.id=p.loan_id
            join loan_borrower_directory b on b.party_id=a.borrower_party_id and b.sacco_id=p.sacco_id
            where p.sacco_id=? and p.station_id=? and p.id=? and p.refund>0 and p.reverses_id is null
              and not exists (select 1 from loan_payoff_post u where u.reverses_id=p.id)
              and not exists (select 1 from loan_payoff_refund r where r.payoff_id=p.id
                  and not exists (select 1 from accounting_voucher u where u.reverses_id=r.voucher_id))
            """+(lock?" for update of p":""),(r,n)->new PayoffRefund(r.getObject("loan_id",UUID.class),r.getString("loan_number"),
                r.getString("full_name"),r.getObject("payable_account_id",UUID.class),r.getBigDecimal("refund"),r.getObject("effective_date",LocalDate.class)),
            institution,branch,id).stream().findFirst();
    }
    public void linkPayoffRefund(UUID payoff,UUID voucher) {
        jdbc.update("insert into loan_payoff_refund(payoff_id,voucher_id) values (?,?)",payoff,voucher);
    }
    public List<Entry> systemEntries(String institution,String branch,UUID journal){
        return jdbc.query("""
            select l.account_id,coalesce(av.snapshot->>'code',a.code) code,coalesce(av.snapshot->>'name',a.name) name,
                   a.purpose,l.debit,l.credit
            from gl_journal_line l join gl_account a on a.id=l.account_id and a.sacco_id=l.sacco_id
            left join gl_account_version av on av.id=l.account_version_id and av.sacco_id=l.sacco_id and av.account_id=l.account_id
            where l.sacco_id=? and l.station_id=? and l.journal_id=?
            order by (l.debit=0),a.code,l.id
            """,(r,n)->{
                var account=new Account(r.getObject("account_id",UUID.class),r.getString("code"),r.getString("name"),r.getString("purpose"));
                boolean debit=r.getBigDecimal("debit").signum()>0;
                return new Entry(debit?"DEBIT":"CREDIT",account,r.getBigDecimal(debit?"debit":"credit"));
            },institution,branch,journal);
    }
    public record ImportedDocument(Voucher voucher,boolean loan,boolean group){}
    public Optional<ImportedDocument> imported(String institution,String branch,Type type,UUID id,UUID officer){
        return jdbc.query("""
            select v.id,v.number,v.type,v.effective_date,v.party,v.number reference,v.description,'' evidence,
                   v.money_account money_account_id,v.total,jsonb_array_length(v.lines) transaction_count,
                   null::uuid journal_id,v.maker posted_by,m.full_name posted_by_name,v.import_time posted_at,
                   null::uuid reverses_id,null::uuid reversed_by,null::text reversed_by_number,i.sacco_name institution_name,
                   coalesce(nullif(s.address_location,''),v.station_id) branch_name,v.client_id,v.client_number,
                   null::text equity_movement,'BRANCH_MIGRATION' source_type,null::text source_reference,v.has_loan,v.has_group
            from branch_migration_document v join members m on m.id=v.maker
            join registered_saccos i on i.sacco_id=v.sacco_id
            join sacco_stations s on (s.sacco_id,s.station_id)=(v.sacco_id,v.station_id)
            where v.id=? and v.sacco_id=? and v.station_id=? and v.type=?
              and (v.client_id is null or portfolio_client_visible(v.sacco_id,v.station_id,v.client_id,?))
            """,(r,n)->new ImportedDocument(voucher(r,n),r.getBoolean("has_loan"),r.getBoolean("has_group")),
            id,institution,branch,type.name(),officer).stream().findFirst();
    }
    public List<Transaction> importedTransactions(String institution,String branch,UUID id){
        return jdbc.query("""
            select l.ord,(l.item->>'amount')::numeric line_amount,
                coalesce(a.loan_id,v.description) description,coalesce(l.item->>'charge','') charge,
                e.side,e.amount,g.id,g.code,g.name,g.purpose
            from branch_migration_document v cross join lateral jsonb_array_elements(v.lines) with ordinality l(item,ord)
            left join branch_migration_loan ml on (ml.id,ml.sacco_id,ml.station_id)=((l.item->>'loanId')::uuid,v.sacco_id,v.station_id)
            left join loan_applications a on a.id=ml.id
            cross join lateral (values
                (case when v.type='RECEIPT' then 'DEBIT' else 'CREDIT' end,v.money_account,(l.item->>'amount')::numeric),
                (case when v.type='PAYMENT' or l.item->>'kind'='Debit' then 'DEBIT' else 'CREDIT' end,
                    (l.item->>'account')::uuid,(l.item->>'amount')::numeric),
                ('CREDIT',ml.principal_account,(l.item->>'principal')::numeric),
                ('CREDIT',ml.interest_account,(l.item->>'interest')::numeric),
                ('CREDIT',(l.item->>'chargeAccount')::uuid,(l.item->>'amount')::numeric)
            ) e(side,account_id,amount)
            join gl_account g on g.id=e.account_id and g.sacco_id=v.sacco_id and e.amount>0
            where v.id=? and v.sacco_id=? and v.station_id=? order by l.ord,e.side desc,g.code
            """,r->{
                var rows=new ArrayList<Transaction>();List<Entry> entries=null;int previous=0;
                while(r.next()){
                    int n=r.getInt("ord");
                    if(n!=previous){
                        entries=new ArrayList<>();
                        rows.add(new Transaction(id,n,null,null,r.getString("charge"),"TOTAL",r.getString("description"),
                            r.getBigDecimal("line_amount"),null,null,entries));
                        previous=n;
                    }
                    entries.add(new Entry(r.getString("side"),new Account(r.getObject("id",UUID.class),r.getString("code"),
                        r.getString("name"),r.getString("purpose")),r.getBigDecimal("amount")));
                }
                return rows;
            },id,institution,branch);
    }
    public List<RegisterRow> list(RegisterScope scope,Filter filter,boolean includeSystem){
        String headers=includeSystem?HEAD+" union all "+SYSTEM_HEAD:HEAD;
        String posted="select v.* from ("+headers+") v where v.sacco_id=? and v.station_id=? and v.type=?";
        return VoucherRegisterQuery.list(jdbc,scope,filter,posted,List.of(scope.institution(),scope.branch(),scope.type().name()));
    }
    public List<Account> accounts(String institution,String search,int offset){return accounts(institution,search,offset,"");}
    public List<Account> accounts(String institution,String search,int offset,String purpose){
        String filter="EXPENSE".equals(purpose)?" and type='EXPENSE'":"MONEY".equals(purpose)?" and gl_loan_disbursement_account(id,sacco_id)":"OTHER".equals(purpose)?" and not gl_loan_disbursement_account(id,sacco_id)":"";
        return jdbc.query("select id,code,name,purpose,type,gl_loan_disbursement_account(id,sacco_id) money_eligible from gl_account where sacco_id=? and active and kind='POSTING'"+ORDINARY_ACCOUNT+filter+" and (strpos(lower(code||' '||name),?)>0) order by code,id limit 26 offset ?",this::account,institution,search.toLowerCase(Locale.ROOT),offset);}
    public List<Client> clients(String institution,String branch,String search,int offset){return jdbc.query("select id,member_no,full_name from members where sacco_id=? and station_id=? and is_member and status='ACTIVE' and strpos(lower(member_no||' '||full_name),?)>0 order by member_no,id limit 26 offset ?",(r,n)->new Client(r.getObject("id",UUID.class),r.getString("member_no"),r.getString("full_name")),institution,branch,search.toLowerCase(Locale.ROOT),offset);}
    public Optional<Client> client(String institution,String branch,UUID id,boolean lock){return jdbc.query("select id,member_no,full_name from members where id=? and sacco_id=? and station_id=? and is_member and status='ACTIVE'"+(lock?" for share":""),(r,n)->new Client(r.getObject("id",UUID.class),r.getString("member_no"),r.getString("full_name")),id,institution,branch).stream().findFirst();}
    public boolean yearCloseJournal(String institution,String branch,UUID journal) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from gl_journal j join financial_year_transfer t
              on (t.request_key,t.sacco_id,t.station_id)=(j.request_key,j.sacco_id,j.station_id)
              where j.id=? and j.sacco_id=? and j.station_id=?)
            """,Boolean.class,journal,institution,branch));
    }

    public Optional<String> yearCloseFormHash(String institution,String branch,UUID key) {
        return jdbc.query("select form_hash from financial_year_transfer where sacco_id=? and station_id=? and request_key=?",
            (r,n)->r.getString(1),institution,branch,key).stream().findFirst();
    }

    public void lockTransferYear(String institution,String branch,UUID key) {
        jdbc.query("select financial_year_lock(sacco_id,year,true) from financial_year_transfer where sacco_id=? and station_id=? and request_key=?",
            r->{},institution,branch,key);
    }

    public List<Account> closeAccounts(String institution,List<UUID> ids) {
        if(ids.isEmpty())return List.of();
        var args=new ArrayList<Object>();args.add(institution);args.addAll(ids);
        return jdbc.query("select id,code,name,purpose,type,false money_eligible from gl_account where sacco_id=? and active "+
            "and kind='POSTING' and type in ('INCOME','EXPENSE','EQUITY') and id in ("+String.join(",",Collections.nCopies(ids.size(),"?"))+
            ") order by id for share",this::account,args.toArray());
    }

    public List<Account> lockAccounts(String institution,List<UUID> ids){
        return selectedAccounts(institution,ids,true);
    }
    public List<Account> selectedAccounts(String institution,List<UUID> ids,boolean lock){
        if(ids.isEmpty())return List.of();
        var args=new ArrayList<Object>();args.add(institution);args.addAll(ids);
        return jdbc.query("select id,code,name,purpose,type,gl_loan_disbursement_account(id,sacco_id) money_eligible from gl_account where sacco_id=? and active and kind='POSTING' and (purpose not in ('CASH','BANK','MOBILE_MONEY') or type='ASSET')"+ORDINARY_ACCOUNT+" and id in ("+String.join(",",Collections.nCopies(ids.size(),"?"))+") order by id"+(lock?" for share":""),this::account,args.toArray());
    }
    public List<Mapping> mappings(String institution,String search,int offset){return mappingQuery(institution,null,search,offset,false);}
    public List<Activity> activities(String institution,String search,int offset,List<UUID> excluded) {
        return jdbc.query("""
            select id,name,name_sw from gl_activity
            where sacco_id=? and active and code<>'SYSTEM.LOAN_REPAYMENT'
              and not (id = any(?))
              and strpos(lower(code||' '||name||' '||coalesce(name_sw,'')),?)>0
            order by code,id limit 26 offset ?
            """,(r,n)->new Activity(r.getObject("id",UUID.class),r.getString("name"),r.getString("name_sw")),
            institution,new SqlArrayValue("uuid",excluded.toArray()),
            search.toLowerCase(Locale.ROOT),offset);
    }
    public List<Activity> selectedActivities(String institution,List<UUID> ids){
        if(ids.isEmpty())return List.of();
        var args=new ArrayList<Object>();args.add(institution);args.addAll(ids);
        return jdbc.query("select id,name,name_sw from gl_activity where sacco_id=? and code<>'SYSTEM.LOAN_REPAYMENT' and id in ("
            +String.join(",",Collections.nCopies(ids.size(),"?"))+")",
            (r,n)->new Activity(r.getObject("id",UUID.class),r.getString("name"),r.getString("name_sw")),args.toArray());
    }
    public List<Mapping> mappings(String institution,UUID activity,String search,int offset){
        return mappingQuery(institution,null,activity==null?List.of():List.of(activity),search,offset,false);
    }
    public List<Mapping> mappingsForActivities(String institution,List<UUID> activities,String search,int offset){
        return activities.isEmpty()?List.of():mappingQuery(institution,null,activities,search,offset,false);
    }
    public List<Mapping> lockMappings(String institution,List<UUID> ids,List<UUID> activities){
        return mappingQuery(institution,ids,activities,"",0,true);
    }
    public List<Mapping> selectedMappings(String institution,List<UUID> ids){return ids.isEmpty()?List.of():mappingQuery(institution,ids,"",0,false);}
    public List<Mapping> lockMappings(String institution,List<UUID> ids){return mappingQuery(institution,ids,"",0,true);}
    private List<Mapping> mappingQuery(String institution,List<UUID> ids,String search,int offset,boolean lock){
        return mappingQuery(institution,ids,List.of(),search,offset,lock);
    }
    private List<Mapping> mappingQuery(String institution,List<UUID> ids,List<UUID> activities,String search,int offset,boolean lock){
        var args=new ArrayList<Object>();args.add(institution);
        String filter;
        if(ids==null){filter=" and strpos(lower(concat_ws(' ',t.code,t.name,t.name_sw,a.code,a.name,a.name_sw,d.component,da.code,da.name,ca.code,ca.name)),?)>0";args.add(search.toLowerCase(Locale.ROOT));}
        else {filter=" and t.id in ("+String.join(",",Collections.nCopies(ids.size(),"?"))+")";args.addAll(ids);}
        if(!activities.isEmpty()){
            filter+=" and a.code<>'SYSTEM.LOAN_REPAYMENT' and a.id in ("+String.join(",",Collections.nCopies(activities.size(),"?"))+")";
            args.addAll(activities);
        }
        if(!lock && ids==null)args.add(offset);
        return jdbc.query("""
            select t.id,t.code||' - '||t.name transaction_name,p.request_key,d.component,
            a.id activity_id,a.name activity_name,a.name_sw activity_name_sw,
            da.id debit_id,da.code debit_code,da.name debit_name,da.purpose debit_purpose,gl_loan_disbursement_account(da.id,da.sacco_id) debit_money,
            ca.id credit_id,ca.code credit_code,ca.name credit_name,ca.purpose credit_purpose,gl_loan_disbursement_account(ca.id,ca.sacco_id) credit_money
            from gl_transaction_code t join gl_activity a on a.id=t.activity_id and a.sacco_id=t.sacco_id
            join gl_transaction_template p on p.transaction_id=t.id and p.sacco_id=t.sacco_id
            join gl_transaction_template_line d on d.transaction_id=t.id and d.sacco_id=t.sacco_id and d.side='DEBIT'
            join gl_transaction_template_line c on c.transaction_id=t.id and c.sacco_id=t.sacco_id and c.component=d.component and c.side='CREDIT'
            join gl_account da on da.id=d.account_id and da.sacco_id=t.sacco_id and da.active and da.kind='POSTING'
            join gl_account ca on ca.id=c.account_id and ca.sacco_id=t.sacco_id and ca.active and ca.kind='POSTING'
            where t.sacco_id=? and t.active and a.active
            and not exists(select 1 from loan_product_account_provision g where g.sacco_id=t.sacco_id
                and (g.principal_account_id in (da.id,ca.id) or g.interest_account_id in (da.id,ca.id)))
            """+filter+" order by t.id,d.component"+(lock?" for share of a,t,p,d,c,da,ca":ids==null?" limit 26 offset ?":" limit 250"),
            (r,n)->new Mapping(r.getObject("id",UUID.class),r.getObject("request_key",UUID.class),r.getString("transaction_name"),r.getString("component"),
                new Account(r.getObject("debit_id",UUID.class),r.getString("debit_code"),r.getString("debit_name"),r.getString("debit_purpose"),r.getBoolean("debit_money")),
                new Account(r.getObject("credit_id",UUID.class),r.getString("credit_code"),r.getString("credit_name"),r.getString("credit_purpose"),r.getBoolean("credit_money")),
                new Activity(r.getObject("activity_id",UUID.class),r.getString("activity_name"),r.getString("activity_name_sw"))),args.toArray());
    }
    public UUID period(String institution,LocalDate date,UUID actor,OffsetDateTime now){
        if(!Boolean.TRUE.equals(jdbc.queryForObject("select require_financial_year_posting(?,?)",Boolean.class,institution,date)))
            throw new Invalid("effectiveDate","period");
        var existing=jdbc.queryForList("select id,state from accounting_period where sacco_id=? and starts_on<=? and ends_on>=? for share",institution,date,date);
        if(!existing.isEmpty()){
            if(existing.size()!=1 || !"OPEN".equals(existing.getFirst().get("state")))throw new Invalid("effectiveDate","period");
            return (UUID)existing.getFirst().get("id");
        }
        jdbc.queryForList("select pg_advisory_xact_lock(hashtextextended(?,0))","GL_SETUP/"+institution);
        var rows=jdbc.queryForList("select id,state from accounting_period where sacco_id=? and starts_on<=? and ends_on>=? for share",institution,date,date);
        if(!rows.isEmpty()){
            if(rows.size()!=1 || !"OPEN".equals(rows.getFirst().get("state")))throw new Invalid("effectiveDate","period");
            return (UUID)rows.getFirst().get("id");
        }
        if(Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from accounting_period where sacco_id=? and state in ('CLOSED','CLOSING') and ends_on>=?)",Boolean.class,institution,date)))throw new Invalid("effectiveDate","period");
        // A one-day initial period never overlaps an existing institution period.
        UUID id=UUID.randomUUID();jdbc.update("insert into accounting_period(id,sacco_id,starts_on,ends_on,state,created_by,created_at) values(?,?,?,?,'OPEN',?,?)",id,institution,date,date,actor,now);return id;
    }
    public String number(Type type,LocalDate date){
        return jdbc.queryForObject("select accounting_next_voucher_number(?,?)",String.class,type.name(),date);
    }
    public NumberReservation reserveNumber(String institution,String branch,Type type,LocalDate date,UUID requestKey,OffsetDateTime now){
        var existing=jdbc.query("select sacco_id,station_id,voucher_type,effective_date,voucher_number,consumed_at from accounting_voucher_number_reservation where request_key=? for update",(r,n)->new ReservationRow(r.getString("sacco_id"),r.getString("station_id"),r.getString("voucher_type"),r.getObject("effective_date",LocalDate.class),r.getString("voucher_number"),r.getObject("consumed_at",OffsetDateTime.class)),requestKey).stream().findFirst();
        if(existing.isPresent()){
            var row=existing.get();
            if(!row.institution().equals(institution)||!row.branch().equals(branch)||!row.type().equals(type.name()))throw new Invalid("","request");
            if(!row.date().equals(date)){
                if(row.consumedAt()!=null)throw new Invalid("effectiveDate","retry");
                String next=number(type,date);
                jdbc.update("update accounting_voucher_number_reservation set effective_date=?,voucher_number=?,reserved_at=? where request_key=? and consumed_at is null",date,next,now,requestKey);
                return new NumberReservation(next);
            }
            return new NumberReservation(row.number());
        }
        String next=number(type,date);
        jdbc.update("insert into accounting_voucher_number_reservation(request_key,sacco_id,station_id,voucher_type,effective_date,voucher_number,reserved_at) values(?,?,?,?,?,?,?)",requestKey,institution,branch,type.name(),date,next,now);
        return new NumberReservation(next);
    }
    public void consumeNumber(String institution,String branch,UUID requestKey,OffsetDateTime now){
        int updated=jdbc.update("update accounting_voucher_number_reservation set consumed_at=? where request_key=? and sacco_id=? and station_id=? and consumed_at is null",now,requestKey,institution,branch);
        if(updated!=1)throw new Invalid("","request");
    }
    public void insert(Voucher v,String institution,String branch,Form f,String hash,UUID period,UUID originalJournal){
        jdbc.update("""
            insert into gl_journal(id,sacco_id,station_id,policy_version,period_id,source_type,source_reference,request_key,payload_hash,currency,state,evidence_reference,reason,effective_date,maker_id,recorded_at,reverses_id,direct_post)
            values(?,?,?,1,?,?,?,?,?,'TZS','DRAFT',?,?,?,?,?,?,true)
            """,v.journalId(),institution,branch,period,v.reversesId()==null?"CORE_"+v.type().name():"CORE_REVERSAL",v.number(),f.getRequestKey(),hash,v.evidence(),v.description(),v.effectiveDate(),v.postedBy(),v.postedAt(),originalJournal);
        jdbc.update("""
            insert into accounting_voucher(id,sacco_id,station_id,number,type,request_key,payload_hash,effective_date,party,reference,description,evidence,money_account_id,total,transaction_count,journal_id,posted_by,posted_at,reverses_id,client_id,client_number)
            values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,v.id(),institution,branch,v.number(),v.type().name(),f.getRequestKey(),hash,v.effectiveDate(),v.party(),v.reference(),v.description(),v.evidence(),v.moneyAccountId(),v.total(),v.transactionCount(),v.journalId(),v.postedBy(),v.postedAt(),v.reversesId(),v.clientId(),v.clientNumber());
        var transactions=new ArrayList<Object[]>();var lines=new ArrayList<Object[]>();var entries=new ArrayList<Object[]>();
        var moneyIds=new TreeSet<UUID>();
        for(var t:v.transactions()){
            transactions.add(new Object[]{t.id(),v.id(),institution,branch,t.lineNo(),t.transactionId(),t.templateKey(),t.component(),t.description(),t.amount(),t.debit()==null?null:t.debit().id(),t.credit()==null?null:t.credit().id(),t.debit()==null?null:t.debit().code(),t.debit()==null?null:t.debit().name(),t.credit()==null?null:t.credit().code(),t.credit()==null?null:t.credit().name(),t.transactionName(),t.split()?2:1});
            int n=0;for(var entry:t.postings()){
                boolean debit="DEBIT".equals(entry.side());var account=entry.account();
                lines.add(new Object[]{UUID.randomUUID(),v.journalId(),institution,branch,account.id(),debit?entry.amount():java.math.BigDecimal.ZERO,debit?java.math.BigDecimal.ZERO:entry.amount()});
                if(t.split())entries.add(new Object[]{t.id(),institution,branch,++n,entry.side(),account.id(),account.code(),account.name(),entry.amount()});
                if(v.type()!=Type.JOURNAL && (v.type()==Type.RECEIPT?debit:!debit))moneyIds.add(account.id());
            }
        }
        jdbc.batchUpdate("insert into accounting_voucher_transaction(id,voucher_id,sacco_id,station_id,line_no,transaction_id,template_key,component,description,amount,debit_account_id,credit_account_id,debit_code,debit_name,credit_code,credit_name,transaction_name,entry_format) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",transactions);
        if(!entries.isEmpty())jdbc.batchUpdate("insert into accounting_voucher_entry(transaction_id,sacco_id,station_id,entry_no,side,account_id,account_code,account_name,amount) values(?,?,?,?,?,?,?,?,?)",entries);
        if(v.reversesId()==null && !moneyIds.isEmpty())jdbc.batchUpdate("insert into accounting_voucher_money_reference(voucher_id,sacco_id,station_id,account_id,reference) values(?,?,?,?,?)",moneyIds.stream().map(id->new Object[]{v.id(),institution,branch,id,v.reference()}).toList());
        jdbc.batchUpdate("insert into gl_journal_line(id,journal_id,sacco_id,station_id,account_id,debit,credit) values(?,?,?,?,?,?,?)",lines);
        jdbc.update("insert into accounting_outbox(id,journal_id,sacco_id,station_id,event_type,created_at) values(?,?,?,?,?,?)",UUID.randomUUID(),v.journalId(),institution,branch,"CORE_"+v.type(),v.postedAt());
        jdbc.update("update gl_journal set state='POSTED',posted_at=? where id=?",v.postedAt(),v.journalId());
        try{jdbc.execute("set constraints petty_cash_post immediate");jdbc.execute("set constraints petty_cash_post deferred");}
        catch(org.springframework.dao.DataAccessException e){throw pettyError(e);}
    }
    public List<Transaction> transactions(UUID id){
        var entries=new HashMap<UUID,List<Entry>>();
        jdbc.query("select e.*,a.purpose from accounting_voucher_entry e join accounting_voucher_transaction t on t.id=e.transaction_id join gl_account a on a.id=e.account_id where t.voucher_id=? order by t.line_no,e.entry_no limit 500",r->{
            entries.computeIfAbsent(r.getObject("transaction_id",UUID.class),key->new ArrayList<>()).add(new Entry(r.getString("side"),new Account(r.getObject("account_id",UUID.class),r.getString("account_code"),r.getString("account_name"),r.getString("purpose")),r.getBigDecimal("amount")));
        },id);
        return jdbc.query("select * from accounting_voucher_transaction where voucher_id=? order by line_no limit 50",(r,n)->new Transaction(r.getObject("id",UUID.class),r.getInt("line_no"),r.getObject("transaction_id",UUID.class),r.getObject("template_key",UUID.class),r.getString("transaction_name"),r.getString("component"),r.getString("description"),r.getBigDecimal("amount"),r.getObject("debit_account_id")==null?null:new Account(r.getObject("debit_account_id",UUID.class),r.getString("debit_code"),r.getString("debit_name"),""),r.getObject("credit_account_id")==null?null:new Account(r.getObject("credit_account_id",UUID.class),r.getString("credit_code"),r.getString("credit_name"),""),List.copyOf(entries.getOrDefault(r.getObject("id",UUID.class),List.of()))),id);
    }
    private Account account(ResultSet r,int n)throws SQLException{return new Account(r.getObject("id",UUID.class),r.getString("code"),r.getString("name"),r.getString("purpose"),r.getBoolean("money_eligible"),r.getString("type"));}
    private Voucher voucher(ResultSet r,int n)throws SQLException{
        String source=r.getString("source_type");
        String description=r.getString("description");
        if(source!=null)description=com.sacco.mvp.accounting.reports.PostingDescription.resolve(source,r.getString("source_reference"),r.getString("number"),description);
        return new Voucher(r.getObject("id",UUID.class),r.getString("number"),Type.valueOf(r.getString("type")),r.getObject("effective_date",LocalDate.class),r.getString("party"),r.getString("reference"),description,r.getString("evidence"),r.getObject("money_account_id",UUID.class),r.getBigDecimal("total"),r.getInt("transaction_count"),r.getObject("journal_id",UUID.class),r.getObject("posted_by",UUID.class),r.getString("posted_by_name"),r.getObject("posted_at",OffsetDateTime.class),r.getObject("reverses_id",UUID.class),r.getObject("reversed_by",UUID.class),r.getString("institution_name"),r.getString("branch_name"),List.of(),r.getObject("client_id",UUID.class),r.getString("client_number"),r.getString("equity_movement")==null?null:com.sacco.mvp.accounting.statements.dto.StatementSetupModels.Category.valueOf(r.getString("equity_movement")),source!=null,r.getString("reversed_by_number"));}
    private record ReservationRow(String institution,String branch,String type,LocalDate date,String number,OffsetDateTime consumedAt){}
}
