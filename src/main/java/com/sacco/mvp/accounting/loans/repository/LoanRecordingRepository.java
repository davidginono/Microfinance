package com.sacco.mvp.accounting.loans.repository;

import com.sacco.mvp.support.ResourceTableSort;

import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.*;
import com.sacco.mvp.accounting.dto.RegisterSort;
import com.sacco.mvp.accounting.reports.PostingDescription;
import com.sacco.mvp.accounting.reports.PostingDescriptionSql;
import com.sacco.mvp.domain.Position;
import com.sacco.mvp.security.AppUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;

import static com.sacco.mvp.accounting.batch.repository.ReceiptBatchReferenceSql.POST_ITEM_ID;

@Repository @RequiredArgsConstructor
public class LoanRecordingRepository {
    public boolean editable(AppUserPrincipal a,UUID id){return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from accountant_loan_record r where r.loan_id=? and r.sacco_id=? and r.station_id=? and r.actor_id=? and loan_record_editable(r.loan_id))",Boolean.class,id,a.getSaccoId(),a.getStationId(),a.getMemberId()));}
    public Optional<UUID> editRetry(AppUserPrincipal a,UUID id,UUID key,String hash){
        var rows=jdbc.queryForList("select loan_id,actor_id,payload_hash from loan_record_edit where sacco_id=? and station_id=? and request_key=?",a.getSaccoId(),a.getStationId(),key);
        if(rows.isEmpty())return Optional.empty();var row=rows.getFirst();
        if(!id.equals(row.get("loan_id"))||!a.getMemberId().equals(row.get("actor_id"))||!hash.equals(row.get("payload_hash")))throw new IllegalArgumentException("recording.error.retry");
        return Optional.of(id);
    }
    public void beginEdit(AppUserPrincipal a,UUID id,RecordForm f,String hash){
        jdbc.update("insert into loan_record_edit(loan_id,sacco_id,station_id,actor_id,request_key,payload_hash,expected_version) values(?,?,?,?,?,?,?)",id,a.getSaccoId(),a.getStationId(),a.getMemberId(),f.getRequestKey(),hash,f.getExpectedVersion());
    }
    public void updateRecord(AppUserPrincipal a,UUID id,RecordForm f,String product,String metadata){
        jdbc.update("update accountant_loan_record set application_date=?,requested_principal=?,first_payment_date=?,product_name=?,metadata=?::jsonb where loan_id=? and sacco_id=? and station_id=?",f.getApplicationDate(),f.getRequestedPrincipal(),f.getFirstPaymentDate(),product,metadata,id,a.getSaccoId(),a.getStationId());
    }
    public Map<com.sacco.mvp.domain.Position,List<UUID>> groupCandidates(AppUserPrincipal a,GroupLoan loan,String groups) {
        return groupCandidates(a,loan,groups,"LOAN_RECORDING_APPROVE");
    }
    public Map<com.sacco.mvp.domain.Position,List<UUID>> groupCandidates(AppUserPrincipal a,GroupLoan loan,String groups,String claim) {
        var candidates=new LinkedHashMap<com.sacco.mvp.domain.Position,List<UUID>>();
        jdbc.query("""
            select g.value,m.id from jsonb_array_elements_text(?::jsonb) g cross join lateral(
              select u.id from members u where u.sacco_id=? and u.station_id=? and u.status='ACTIVE'
              and u.id is distinct from ?::uuid and u.id is distinct from ?::uuid and u.id is distinct from ?::uuid
               and not coalesce(loan_group_related(?::uuid,u.id),false)
              and (u.staff_access_status='ACTIVE' or (u.staff_access_status='NONE' and coalesce(u.staff_no,'')='' and u.staff_access_assigned_at is null and u.staff_access_activated_at is null))
              and (u.position=g.value or exists(select 1 from member_staff_roles r where r.member_id=u.id and r.role_name=g.value))
              and exists(select 1 from member_access_claims c where c.member_id=u.id and c.claim_name='LOAN_RECORDING_VIEW')
              and exists(select 1 from member_access_claims c where c.member_id=u.id and c.claim_name=?)
              and u.position<>'ADMIN' and not exists(select 1 from member_staff_roles r where r.member_id=u.id and r.role_name='ADMIN')
              order by u.id limit 51) m
            """,(org.springframework.jdbc.core.RowCallbackHandler) r->candidates.computeIfAbsent(com.sacco.mvp.domain.Position.valueOf(r.getString(1)),k->new ArrayList<>()).add(r.getObject(2,UUID.class)),
            groups,a.getSaccoId(),a.getStationId(),loan==null?null:a.getMemberId(),loan==null?null:loan.client(),loan==null?null:loan.recorder(),loan==null?null:loan.id(),claim);
        return candidates;
    }
    public int draftVersion(AppUserPrincipal a,UUID id){return jdbc.queryForObject("select coalesce(max(version),0) from client_application_command where application_id=? and sacco_id=? and station_id=?",Integer.class,id,a.getSaccoId(),a.getStationId());}
    public boolean retiredGroup(AppUserPrincipal a,UUID id){return Boolean.TRUE.equals(jdbc.queryForObject("select retired_group_application(id) from loan_applications where id=? and sacco_id=? and station_id=?",Boolean.class,id,a.getSaccoId(),a.getStationId()));}
    public boolean groupWithdrawalAvailable(AppUserPrincipal a,UUID id){return Boolean.TRUE.equals(jdbc.queryForObject("select (l.applicant_member_id is null or exists(select 1 from lending_group_participant where loan_id=l.id)) and l.status not in('DISBURSED','PAR','DEFAULTED','PAID','WRITTEN_OFF','DISBURSEMENT_REVERSED','WITHDRAWN') and not exists(select 1 from loan_ledgers where loan_application_id=l.id) from loan_applications l where l.id=? and l.sacco_id=? and l.station_id=?",Boolean.class,id,a.getSaccoId(),a.getStationId()));}
    public void withdrawGroup(AppUserPrincipal a,GroupLoan loan,UUID key,String reason,java.time.OffsetDateTime at){
        var previous=jdbc.queryForList("select * from staff_group_withdrawal where loan_id=? and sacco_id=? and station_id=?",loan.id(),a.getSaccoId(),a.getStationId());
        if(!previous.isEmpty()){var p=previous.getFirst();if(!key.equals(p.get("request_key"))||!a.getMemberId().equals(p.get("actor_id"))||!reason.strip().equals(p.get("reason")))throw new IllegalArgumentException("simpleGroup.error.changed");return;}
        jdbc.update("insert into staff_group_withdrawal(loan_id,request_key,sacco_id,station_id,actor_id,previous_status,terms_hash,reason,recorded_at) values(?,?,?,?,?,?,?,?,?)",loan.id(),key,a.getSaccoId(),a.getStationId(),a.getMemberId(),loan.status(),loan.termsHash(),reason.strip(),at);
        jdbc.update("update loan_applications set status='WITHDRAWN',updated_at=?,version=version+1 where id=? and sacco_id=? and station_id=?",at,loan.id(),a.getSaccoId(),a.getStationId());
    }
    public GroupLoan groupLoan(AppUserPrincipal a,UUID id,boolean lock) {
        return jdbc.query("""
            select l.id,l.loan_product_setting_id,l.applicant_member_id,r.actor_id,l.status,
            loan_group_terms(l),
            coalesce(l.loan_id,l.application_number::text),b.full_name,l.amount,loan_group_related(l.id,?::uuid)
            from loan_applications l left join accountant_loan_record r on r.loan_id=l.id
            join loan_borrower_directory b on b.party_id=l.borrower_party_id and b.sacco_id=l.sacco_id
            where l.id=? and l.sacco_id=? and l.station_id=?
            """+(lock?" for update of l":""),(r,n)->new GroupLoan(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getObject(4,UUID.class),r.getString(5),r.getString(6),r.getString(7),r.getString(8),r.getBigDecimal(9),r.getBoolean(10)),
            a.getMemberId(),id,a.getSaccoId(),a.getStationId()).stream().findFirst().orElseThrow(()->new org.springframework.security.access.AccessDeniedException("Loan unavailable"));
    }

    public Optional<GroupRule> groupRule(AppUserPrincipal a,UUID product) {
        return jdbc.query("select id,product_id,revision,steps::text,route,sender_group,payout_group from loan_group_rule where sacco_id=? and station_id=? and product_id=? order by revision desc limit 1",
            (r,n)->new GroupRule(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getInt(3),r.getString(4),
                r.getString(5)==null?null:WorkflowRoute.valueOf(r.getString(5)),
                r.getString(6)==null?null:com.sacco.mvp.domain.Position.valueOf(r.getString(6)),
                r.getString(7)==null?null:com.sacco.mvp.domain.Position.valueOf(r.getString(7))),a.getSaccoId(),a.getStationId(),product).stream().findFirst();
    }
    public void groupRule(AppUserPrincipal a,GroupRule rule,OffsetDateTime at) {
        jdbc.update("insert into loan_group_rule(id,sacco_id,station_id,product_id,revision,steps,actor_id,recorded_at,route,sender_group,payout_group) values(?,?,?,?,?,?::jsonb,?,?,?,?,?)",
            rule.id(),a.getSaccoId(),a.getStationId(),rule.product(),rule.revision(),rule.steps(),a.getMemberId(),at,name(rule.route()),name(rule.senderGroup()),name(rule.payoutGroup()));
    }
    public void lockGroupRule(AppUserPrincipal a,UUID product) {
        jdbc.queryForList("select pg_advisory_xact_lock(hashtextextended(?,0))","LOAN_GROUP_RULE/"+a.getSaccoId()+"/"+a.getStationId()+"/"+product);
    }
    public boolean inFundingGroup(AppUserPrincipal a, Position group) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from members u where u.id=? and u.sacco_id=? and u.station_id=? and u.status='ACTIVE'
                and (u.position=? or exists(select 1 from member_staff_roles r where r.member_id=u.id and r.role_name=?)))
            """,Boolean.class,a.getMemberId(),a.getSaccoId(),a.getStationId(),group.name(),group.name()));
    }
    private static String name(Enum<?> value) { return value==null?null:value.name(); }

    public boolean workflowPayoutAllowed(AppUserPrincipal a,UUID loan) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select loan_workflow_payout_allowed(?,?)",
            Boolean.class,loan,a.getMemberId()));
    }
    public boolean waitForWorkflow(AppUserPrincipal a,UUID product) {
        return jdbc.update("""
            insert into loan_workflow_setup_wait(sacco_id,station_id,product_id,maker_id)
            values(?,?,?,?) on conflict do nothing
            """,a.getSaccoId(),a.getStationId(),product,a.getMemberId())==1;
    }
    public List<UUID> takeWorkflowWaiters(AppUserPrincipal a,UUID product) {
        return jdbc.query("""
            delete from loan_workflow_setup_wait w where w.sacco_id=? and w.station_id=? and w.product_id=?
            returning w.maker_id
            """,(r,n)->r.getObject(1,UUID.class),a.getSaccoId(),a.getStationId(),product);
    }
    public List<UUID> workflowRecipients(AppUserPrincipal a,com.sacco.mvp.domain.Position group,String... claims) {
        return jdbc.query("""
            select m.id from members m where m.sacco_id=? and m.station_id=? and m.status='ACTIVE'
              and (m.staff_access_status='ACTIVE' or (m.staff_access_status='NONE' and coalesce(m.staff_no,'')=''))
              and (?::text is null or m.position=? or exists(select 1 from member_staff_roles s where s.member_id=m.id and s.role_name=?))
              and not exists(select 1 from unnest(string_to_array(?,',')) required
                  where not exists(select 1 from member_access_claims c where c.member_id=m.id and c.claim_name=required))
              and exists(select 1 from member_access_claims c where c.member_id=m.id and c.claim_name='NOTIFICATIONS_VIEW')
            """,(r,n)->r.getObject(1,UUID.class),a.getSaccoId(),a.getStationId(),name(group),name(group),name(group),String.join(",",claims));
    }
    public Optional<GroupRule> frozenRule(AppUserPrincipal a,UUID loan) {
        return jdbc.query("""
            select r.id,r.product_id,r.revision,r.steps::text,r.route,r.sender_group,r.payout_group
            from loan_group_request q join loan_group_rule r on r.id=q.rule_id
            where q.loan_id=? and q.sacco_id=? and q.station_id=? order by q.round desc limit 1
            """,(r,n)->new GroupRule(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getInt(3),r.getString(4),
                r.getString(5)==null?null:WorkflowRoute.valueOf(r.getString(5)),
                r.getString(6)==null?null:com.sacco.mvp.domain.Position.valueOf(r.getString(6)),
                r.getString(7)==null?null:com.sacco.mvp.domain.Position.valueOf(r.getString(7))),loan,a.getSaccoId(),a.getStationId()).stream().findFirst();
    }
    public boolean directFunder(AppUserPrincipal a, UUID loan) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from loan_direct_funding_request q
            join loan_direct_funding_rule r on r.id=q.rule_id
            join members u on u.id=? and u.sacco_id=q.sacco_id and u.station_id=q.station_id and u.status='ACTIVE'
            where q.loan_id=? and q.sacco_id=? and q.station_id=?
              and (u.position=r.funder_group or exists(select 1 from member_staff_roles s
                where s.member_id=u.id and s.role_name=r.funder_group)))
            """,Boolean.class,a.getMemberId(),loan,a.getSaccoId(),a.getStationId()));
    }
    public Optional<FundingBatch> fundingBatch(AppUserPrincipal a, UUID id) {
        return jdbc.query("select id,actor_id,payload_hash from loan_disbursement_batch where id=? and sacco_id=? and station_id=?",
            (r,n)->new FundingBatch(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3)),
            id,a.getSaccoId(),a.getStationId()).stream().findFirst();
    }
    public boolean historicalFundingReference(AppUserPrincipal a,UUID account,String reference) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from bank_disbursement_transfer where sacco_id=? and account_id=?
              and lower(reference)=lower(?) and superseded_at is null)
            """,Boolean.class,a.getSaccoId(),account,reference));
    }
    public void insertFundingBatch(AppUserPrincipal a, UUID id, FundingPreview preview, String reference, String hash, OffsetDateTime at) {
        jdbc.update("""
            insert into loan_disbursement_batch(id,sacco_id,station_id,account_id,external_reference,effective_date,actor_id,payload_hash,recorded_at)
            values(?,?,?,?,?,?,?,?,?)
            """,id,a.getSaccoId(),a.getStationId(),preview.account(),reference,preview.date(),a.getMemberId(),hash,at);
    }
    public void linkFundingBatch(AppUserPrincipal a, UUID batch, UUID posting) {
        jdbc.update("insert into loan_disbursement_batch_voucher(batch_id,posting_id,sacco_id,station_id) values(?,?,?,?)",
            batch,posting,a.getSaccoId(),a.getStationId());
    }
    public List<BatchVoucher> fundingVouchers(AppUserPrincipal a,UUID batch) {
        return jdbc.query("""
            select p.journal_id,p.number,p.loan_number,p.amount from loan_disbursement_batch_voucher l
            join bank_disbursement_pv p on (p.posting_id,p.sacco_id,p.station_id)=(l.posting_id,l.sacco_id,l.station_id)
            where l.batch_id=? and l.sacco_id=? and l.station_id=? order by p.number limit 25
            """,(r,n)->new BatchVoucher(r.getObject(1,UUID.class),r.getString(2),r.getString(3),r.getBigDecimal(4)),
            batch,a.getSaccoId(),a.getStationId());
    }
    public List<FundingQueueRow> fundingQueue(AppUserPrincipal a,String search,String sort,boolean descending,int page) {
        String order=switch(sort){
            case "number" -> "l.application_number";
            case "applicant" -> "client";
            case "product" -> "product";
            case "amount" -> "l.amount";
            case "deductions" -> "deductions";
            case "payout" -> "payout";
            case "status" -> "l.status";
            default -> "l.created_at";
        };
        return jdbc.query("""
            select l.id,l.application_number,case when mg.id is null then l.loan_id else 'GL-'||mg.id end loan_id,
              coalesce(mg.principal,l.amount) amount,l.status,
              coalesce(mg.group_name,b.full_name,m.full_name) client,
              coalesce(nullif(l.policy_snapshot::jsonb->>'product',''),p.product_name,l.loan_type) product,
              (l.financial_snapshot::jsonb->>'recordedChargeDeductions')::numeric deductions,
              l.amount-(l.financial_snapshot::jsonb->>'recordedChargeDeductions')::numeric payout
            from loan_applications l
            left join loan_borrower_contact b on (b.loan_id,b.sacco_id,b.station_id)=(l.id,l.sacco_id,l.station_id)
            left join members m on m.id=l.applicant_member_id and m.sacco_id=l.sacco_id
            left join member_group_loan g on g.loan_id=l.id
            left join member_group_application mg on mg.id=g.application_id
            left join loan_product_settings p on p.id=l.loan_product_setting_id and p.sacco_id=l.sacco_id
            where l.sacco_id=? and l.station_id=? and l.status='READY_FOR_DISBURSEMENT'
              and (g.loan_id is null or (g.line_no=1 and ?))
              and (strpos(lower(coalesce('GL-'||mg.id, l.loan_id,'')),?)>0 or strpos(l.application_number::text,?)>0)
            order by """+" "+order+(descending?" desc":" asc")+" nulls last,l.id limit 26 offset ?",
            (r,n)->new FundingQueueRow(r.getObject(1,UUID.class),r.getLong(2),r.getString(3),r.getString("client"),
                r.getString("product"),r.getBigDecimal(4),r.getString(5)),a.getSaccoId(),a.getStationId(),
            a.getClaims().contains("GROUP_LENDING_VIEW"),search,search,page*25);
    }
    public Map<UUID,QueueFunding> queueFunding(AppUserPrincipal a,List<UUID> ids) {
        if(ids.isEmpty())return Map.of();
        return jdbc.query("""
            select l.id,l.amount,coalesce((l.financial_snapshot::jsonb->>'recordedChargeDeductions')::numeric,0) deductions,
              (q.loan_id is not null or coalesce(workflow.route='DIRECT',false)) direct,
              exists(select 1 from jsonb_each_text(coalesce(l.financial_snapshot::jsonb->'chargeCollection','{}'::jsonb)) c
                     where c.value='UPFRONT') upfront,
              loan_upfront_fees_paid(l.id) fee_paid,
              (select string_agg(c.key,',' order by c.key)
                 from jsonb_each_text(coalesce(l.financial_snapshot::jsonb->'chargeCollection','{}'::jsonb)) c
                where c.value='UPFRONT' and not exists(select 1 from loan_charge_term t
                  join loan_upfront_fee_post u on u.term_id=t.id and u.reverses_id is null
                  where t.loan_id=l.id and t.kind=c.key and not exists(select 1 from loan_upfront_fee_post v where v.reverses_id=u.posting_id))) unpaid_fees,
              (select string_agg(t.kind,',' order by t.kind) from loan_charge_term t where t.loan_id=l.id
                 and (t.timing='DEDUCT' or l.financial_snapshot::jsonb->'chargeCollection'->>t.kind='DEDUCT')) deducted_fees,
              (select string_agg(p.reference,', ' order by p.reference) from loan_upfront_fee_post u join accountant_loan_post p on p.id=u.posting_id
                where u.loan_id=l.id and u.reverses_id is null and p.state='POSTED'
                  and not exists(select 1 from loan_upfront_fee_post v where v.reverses_id=u.posting_id)) fee_references,
              coalesce((l.policy_snapshot::jsonb->>'disbursementProofRequired')::boolean,false) proof,
              l.applicant_member_id is not null and l.top_up_source_loan_id is null
                and l.status='READY_FOR_DISBURSEMENT' and not retired_group_application(l.id)
                and not exists(select 1 from member_group_loan m where m.loan_id=l.id)
                and loan_workflow_payout_allowed(l.id,u.id)
                and (q.loan_id is null or (u.position=r.funder_group or exists
                    (select 1 from member_staff_roles s where s.member_id=u.id and s.role_name=r.funder_group))) eligible
            from loan_applications l join accountant_loan_record o on (o.loan_id,o.sacco_id,o.station_id)=(l.id,l.sacco_id,l.station_id)
            join members u on u.id=? and u.sacco_id=l.sacco_id and u.station_id=l.station_id
            left join loan_direct_funding_request q on q.loan_id=l.id left join loan_direct_funding_rule r on r.id=q.rule_id
            left join lateral (select gr.route from loan_group_request gq join loan_group_rule gr on gr.id=gq.rule_id
                where gq.loan_id=l.id order by gq.round desc limit 1) workflow on true
            where l.sacco_id=? and l.station_id=? and l.id=any(string_to_array(?,',')::uuid[])
            """,rs->{
                var result=new HashMap<UUID,QueueFunding>();
                while(rs.next()){
                    var deductions=rs.getBigDecimal("deductions");
                    result.put(rs.getObject("id",UUID.class),new QueueFunding(deductions,rs.getBigDecimal("amount").subtract(deductions),
                        rs.getBoolean("eligible"),rs.getBoolean("direct"),rs.getBoolean("upfront"),rs.getBoolean("fee_paid"),rs.getBoolean("proof"),
                        rs.getString("unpaid_fees"),rs.getString("deducted_fees"),rs.getString("fee_references")));
                }
                return result;
            },a.getMemberId(),a.getSaccoId(),a.getStationId(),ids.stream().map(UUID::toString).collect(java.util.stream.Collectors.joining(",")));
    }
    public boolean upfrontFeesPaid(AppUserPrincipal a,UUID loan) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select loan_upfront_fees_paid(l.id) from loan_applications l where l.id=? and l.sacco_id=? and l.station_id=?
            """,Boolean.class,loan,a.getSaccoId(),a.getStationId()));
    }
    public Optional<String> fundingReturn(AppUserPrincipal a,UUID loan) {
        return jdbc.query("""
            select reason from loan_funding_return where loan_id=? and sacco_id=? and station_id=?
            """,(r,n)->r.getString(1),loan,a.getSaccoId(),a.getStationId()).stream().findFirst();
    }
    public void insertFundingReturn(AppUserPrincipal a,UUID loan,String reason,OffsetDateTime at) {
        jdbc.update("insert into loan_funding_return(loan_id,sacco_id,station_id,actor_id,reason,recorded_at) values(?,?,?,?,?,?)",
            loan,a.getSaccoId(),a.getStationId(),a.getMemberId(),reason,at);
    }
    public boolean activeFundingAssessment(AppUserPrincipal a,UUID loan) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from loan_charge_command c where c.loan_id=? and c.sacco_id=? and c.station_id=? and c.kind='ASSESS'
                and not exists(select 1 from loan_charge_command u where u.reverses_id=c.id))
            """,Boolean.class,loan,a.getSaccoId(),a.getStationId()));
    }
    public void linkFundingReplacement(AppUserPrincipal a,UUID old,UUID replacement) {
        jdbc.update("insert into loan_funding_replacement(returned_id,replacement_id,sacco_id,station_id) values(?,?,?,?)",
            old,replacement,a.getSaccoId(),a.getStationId());
    }
    public boolean fundingReplacementExists(AppUserPrincipal a,UUID loan) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from loan_funding_replacement where returned_id=? and sacco_id=? and station_id=?)
            """,Boolean.class,loan,a.getSaccoId(),a.getStationId()));
    }
    public void linkUpfrontFee(AppUserPrincipal a,UUID loan,UUID posting,UUID term,UUID reverses) {
        jdbc.update("""
            insert into loan_upfront_fee_post(posting_id,loan_id,term_id,sacco_id,station_id,reverses_id) values(?,?,?,?,?,?)
            """,posting,loan,term,a.getSaccoId(),a.getStationId(),reverses);
    }
    public Optional<Map.Entry<UUID,UUID>> upfrontPosting(AppUserPrincipal a,UUID posting) {
        return jdbc.query("""
            select u.term_id,p.principal_account_id from loan_upfront_fee_post u
            join accountant_loan_post p on (p.id,p.sacco_id,p.station_id)=(u.posting_id,u.sacco_id,u.station_id)
            where u.posting_id=? and u.sacco_id=? and u.station_id=? and u.reverses_id is null
            """,(r,n)->Map.entry(r.getObject(1,UUID.class),r.getObject(2,UUID.class)),
            posting,a.getSaccoId(),a.getStationId()).stream().findFirst();
    }
    public Optional<GroupRequest> groupRequest(AppUserPrincipal a,UUID loan) {
        return jdbc.query("""
            select r.id,r.loan_id,r.rule_id,r.maker_id,r.round,r.terms_hash,r.previous_status,r.recorded_at,m.full_name
            from loan_group_request r left join members m on m.id=r.maker_id and m.sacco_id=r.sacco_id
            where r.loan_id=? and r.sacco_id=? and r.station_id=? order by r.round desc limit 1
            """,(r,n)->new GroupRequest(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getObject(4,UUID.class),
                r.getInt(5),r.getString(6),r.getString(7),r.getObject(8,OffsetDateTime.class),r.getString(9)),loan,a.getSaccoId(),a.getStationId()).stream().findFirst();
    }
    public String groupSteps(AppUserPrincipal a,UUID rule) {
        return jdbc.queryForObject("select steps::text from loan_group_rule where id=? and sacco_id=? and station_id=?",String.class,rule,a.getSaccoId(),a.getStationId());
    }
    public List<GroupDecision> groupDecisions(GroupRequest request) {
        return jdbc.query("""
            select d.id,d.step,d.actor_id,m.full_name,d.decision,d.reason,d.evidence,d.recorded_at
            from loan_group_decision d join members m on m.id=d.actor_id where d.request_id=? order by d.recorded_at,d.id limit 101
            """,(r,n)->new GroupDecision(r.getObject(1,UUID.class),r.getInt(2),r.getObject(3,UUID.class),r.getString(4),r.getString(5),r.getString(6),r.getString(7),r.getObject(8,OffsetDateTime.class)),request.id());
    }
    public void groupRequest(AppUserPrincipal a,GroupRequest r,OffsetDateTime at) {
        groupRequest(a,r,at,"{}");
    }
    public void groupRequest(AppUserPrincipal a,GroupRequest r,OffsetDateTime at,String documents) {
        jdbc.update("insert into loan_group_request(id,loan_id,sacco_id,station_id,round,rule_id,terms_hash,previous_status,maker_id,recorded_at,document_policy) values(?,?,?,?,?,?,?,?,?,?,coalesce(?::jsonb,'{}'::jsonb))",
            r.id(),r.loan(),a.getSaccoId(),a.getStationId(),r.round(),r.rule(),r.termsHash(),r.previousStatus(),r.maker(),at,documents);
    }
    public Optional<String> reviewDocumentPolicy(AppUserPrincipal a,UUID loan){
        return jdbc.query("select document_policy::text from loan_group_request where loan_id=? and sacco_id=? and station_id=? order by round desc limit 1",(r,n)->r.getString(1),loan,a.getSaccoId(),a.getStationId()).stream().findFirst();
    }
    public List<com.sacco.mvp.clients.applications.dto.ClientApplicationDtos.Requirement> reviewDocumentDefinitions(AppUserPrincipal a,UUID product){
        return jdbc.query("select d.id,d.attachment_name,coalesce(d.max_size_mb,5.00) from loan_product_required_attachments d join loan_product_settings p on p.id=d.loan_product_setting_id where p.id=? and p.sacco_id=? and d.active=true order by d.display_order,d.created_at limit 11",(r,n)->new com.sacco.mvp.clients.applications.dto.ClientApplicationDtos.Requirement(r.getObject(1,UUID.class),r.getString(2),r.getBigDecimal(3)),product,a.getSaccoId());
    }
    public void groupDecision(GroupRequest r,GroupDecision d) {
        jdbc.update("insert into loan_group_decision(id,request_id,step,actor_id,decision,reason,evidence,recorded_at) values(?,?,?,?,?,?,?,?)",
            d.id(),r.id(),d.step(),d.actor(),d.decision(),d.reason(),d.evidence(),d.at());
    }
    public void groupStatus(AppUserPrincipal a,UUID loan,String status,OffsetDateTime at) {
        jdbc.update("update loan_applications set status=?,updated_at=?,version=version+1 where id=? and sacco_id=? and station_id=?",status,at,loan,a.getSaccoId(),a.getStationId());
    }
    public boolean signedGroupApplication(AppUserPrincipal a,UUID loan){return Boolean.TRUE.equals(jdbc.queryForObject("""
        select exists(select 1 from lending_group_org_agreement p join lending_group_authority h on h.id=p.authority_id
          where p.loan_id=? and p.sacco_id=? and p.station_id=? and (select count(*) from lending_group_org_signature s where s.cycle_id=p.cycle_id)>=h.required_signatures)
        or exists(select 1 from lending_group_cycle c where c.sacco_id=? and c.station_id=?
          and (exists(select 1 from lending_group_participant x where x.cycle_id=c.id and x.loan_id=?)
            or exists(select 1 from lending_group_shared_facility x where x.cycle_id=c.id and x.loan_id=?))
          and exists(select 1 from lending_group_participant x where x.cycle_id=c.id)
          and not exists(select 1 from lending_group_participant x where x.cycle_id=c.id and not exists(select 1 from lending_group_consent_evidence e where e.cycle_id=c.id and e.client_id=x.client_id)))
        """,Boolean.class,loan,a.getSaccoId(),a.getStationId(),a.getSaccoId(),a.getStationId(),loan,loan));}
    public boolean personalGuaranteesReady(AppUserPrincipal a,UUID id){return Boolean.TRUE.equals(jdbc.queryForObject("select coalesce(lending_personal_guarantees_ready(id),false) from loan_applications where id=? and sacco_id=? and station_id=?",Boolean.class,id,a.getSaccoId(),a.getStationId()));}
    public boolean recordedGuarantees(AppUserPrincipal a,UUID id,int required){return Boolean.TRUE.equals(jdbc.queryForObject("select count(distinct g.guarantor_member_id)>=? from guarantor_requests g join loan_applications l on l.id=g.loan_application_id where l.id=? and l.sacco_id=? and l.station_id=? and g.status='APPROVED'",Boolean.class,required,id,a.getSaccoId(),a.getStationId()));}

    public String clientKycError(AppUserPrincipal actor,UUID client,LocalDate day) {
        return jdbc.queryForObject("""
            select case when (select kyc_required from lending_credit_policy where sacco_id=? and station_id=?
                order by revision desc limit 1) then client_kyc_error(?,?,?,?) end
            """,String.class,actor.getSaccoId(),actor.getStationId(),client,actor.getSaccoId(),actor.getStationId(),day);
    }
    public String collateralPreviewError(AppUserPrincipal actor,UUID loan,LocalDate day) {
        return jdbc.queryForObject("select lending_collateral_error(?,?,?,?)",String.class,
            loan,actor.getSaccoId(),actor.getStationId(),day);
    }
    private final JdbcTemplate jdbc;

    public Optional<UUID> memberGroupForLoan(AppUserPrincipal a,UUID loan) {
        return jdbc.query("select application_id from member_group_loan where loan_id=? and sacco_id=? and station_id=?",
            (row,n)->row.getObject(1,UUID.class),loan,a.getSaccoId(),a.getStationId()).stream().findFirst();
    }

    public Optional<MemberGroupApplication> memberGroup(AppUserPrincipal a,UUID id,boolean lock) {
        return jdbc.query("""
            select g.*,d.batch_id from member_group_application g
            left join member_group_disbursement d on d.application_id=g.id
            where g.id=? and g.sacco_id=? and g.station_id=?
            """+(lock?" for update of g":""),(row,n)->new MemberGroupApplication(id,row.getObject("group_id",UUID.class),
            row.getInt("group_version"),row.getString("group_name"),row.getObject("recorder_id",UUID.class),row.getString("payload_hash"),
            row.getBigDecimal("principal"),row.getObject("batch_id",UUID.class)),id,a.getSaccoId(),a.getStationId()).stream().findFirst();
    }

    public List<MemberGroupLoan> memberGroupLoans(AppUserPrincipal a,UUID id,LocalDate today) {
        return jdbc.query("""
            select m.*,coalesce(l.loan_id,l.application_number::text) loan_number,l.status,l.installment_amount,
                b.principal-b.principal_paid outstanding,
                case when b.loan_application_id is null then null when l.status in ('DISBURSEMENT_REVERSED','WRITTEN_OFF') then 0
                    else coalesce(d.arrears,0) end arrears
            from member_group_loan m
            join loan_applications l on (l.id,l.sacco_id,l.station_id)=(m.loan_id,m.sacco_id,m.station_id)
            left join loan_ledgers b on b.loan_application_id=l.id
            cross join (select ?::date today) cutoff
            left join lateral (
                select sum(amount) arrears from (
                  select i.principal-i.principal_paid+i.interest-i.interest_paid-i.interest_excluded-i.interest_waived amount
                  from loan_ledger_installments i where i.loan_application_id=l.id and i.due_date<cutoff.today
                  union all select principal-principal_paid+interest-interest_paid-excluded from loan_monthly_minimum_cycles(l.id,cutoff.today)
                  where due_date<cutoff.today and b.monthly_principal_minimum is not null) obligations
            ) d on b.loan_application_id is not null
            where m.application_id=? and m.sacco_id=? and m.station_id=? order by m.line_no limit 50
            """,(row,n)->new MemberGroupLoan(row.getObject("loan_id",UUID.class),row.getObject("client_id",UUID.class),
            row.getString("client_number"),row.getString("client_name"),row.getString("loan_number"),row.getBigDecimal("principal"),
            row.getBigDecimal("installment_amount"),row.getBigDecimal("outstanding"),row.getBigDecimal("arrears"),row.getString("status")),
            today,id,a.getSaccoId(),a.getStationId());
    }

    public void insertMemberGroup(AppUserPrincipal a,RecordForm form,String groupName,int count,BigDecimal total,String payload,OffsetDateTime at) {
        var group=form.getGroupApplication();
        jdbc.update("""
            insert into member_group_application(id,sacco_id,station_id,group_id,group_version,group_name,
                product_id,recorder_id,payload_hash,member_count,principal,recorded_at) values (?,?,?,?,?,?,?,?,?,?,?,?)
            """,form.getRequestKey(),a.getSaccoId(),a.getStationId(),group.getGroupId(),group.getExpectedVersion(),groupName,
            form.getProductId(),a.getMemberId(),payload,count,total,at);
    }

    public void insertMemberGroupLoans(AppUserPrincipal a,UUID group,List<Object[]> rows) {
        jdbc.batchUpdate("""
            insert into member_group_loan(application_id,sacco_id,station_id,line_no,client_id,client_number,
                client_name,principal,loan_id) values (?,?,?,?,?,?,?,?,?)
            """,rows.stream().map(row->new Object[]{group,a.getSaccoId(),a.getStationId(),
                row[0],row[1],row[2],row[3],row[4],row[5]}).toList());
    }

    public void linkMemberGroupDisbursement(AppUserPrincipal a,UUID id,UUID batch) {
        jdbc.update("insert into member_group_disbursement(application_id,sacco_id,station_id,batch_id) values (?,?,?,?)",
            id,a.getSaccoId(),a.getStationId(),batch);
    }

    private static final String CURRENT_REVIEW_STEP = """
        select step.value,step.n from jsonb_array_elements(rule.steps) with ordinality step(value,n)
        where (select count(*) from loan_group_decision d where d.request_id=request.id and d.step=step.n-1
            and d.decision=loan_stage_completion(step.value)) < (step.value->>'approvals')::int
        order by step.n limit 1
        """;

    private static String currentReviewJoin(String loanAlias) {
        return ("""
            left join lateral (
              select current_step.value->>'group' as review_group
              from lateral (select * from loan_group_request r where r.loan_id=%1$s.id and r.sacco_id=%1$s.sacco_id
                  and r.station_id=%1$s.station_id order by r.round desc limit 1) request
              join loan_group_rule rule on rule.id=request.rule_id and rule.sacco_id=request.sacco_id and rule.station_id=request.station_id
              cross join lateral (%2$s) current_step
              where %1$s.status='SUBMITTED' and request.terms_hash=loan_group_terms(%1$s) and not retired_group_application(%1$s.id)
                and not exists(select 1 from loan_group_decision d where d.request_id=request.id and d.decision='REJECT')
            ) review on %1$s.status='SUBMITTED'
            """).formatted(loanAlias,CURRENT_REVIEW_STEP);
    }

    public List<com.sacco.mvp.staffoffice.dto.OfficeWork.Task> officeReviews(AppUserPrincipal a,com.sacco.mvp.domain.Position group,String search,String sort,int page) {
        return officeReviews(a,group,search,sort,page,null);
    }

    public List<com.sacco.mvp.staffoffice.dto.OfficeWork.Task> officeReviews(AppUserPrincipal a,com.sacco.mvp.domain.Position group,
            String search,String sort,int page,com.sacco.mvp.staffoffice.dto.OfficeWork.ReviewFilter filter) {
        boolean expanded=filter!=null;
        String number=expanded?"coalesce(l.loan_id,l.application_number::text)":"coalesce('GL-'||mg.id,l.loan_id,l.application_number::text)";
        String name=expanded?"coalesce(mgl.client_name,b.full_name)":"coalesce(mg.group_name,b.full_name)";
        String date=expanded?"applied":"l.created_at";
        var officeColumns=Map.of("number","number","name","full_name","product","product","amount","amount",
            "date","applied","recorder","lower(recorder.full_name)","recorded","recorded.recorded_at");
        String tie=(expanded ? ResourceTableSort.secondary("staff-office-queue",officeColumns) : "")+",l.id";
        String order=switch(sort) {
            case "oldest"->date+" asc nulls last"+tie;
            case "number"->"number"+tie;
            case "number_desc"->"number desc"+tie+" desc";
            case "name_asc"->"full_name"+tie;
            case "name_desc"->"full_name desc"+tie;
            case "product_asc"->"product"+tie;
            case "product_desc"->"product desc"+tie;
            case "amount_asc"->"amount"+tie;
            case "amount_desc"->"amount desc"+tie;
            case "recorder_asc"->"lower(recorder.full_name) asc nulls last"+tie;
            case "recorder_desc"->"lower(recorder.full_name) desc nulls last"+tie;
            case "recorded_asc"->"recorded.recorded_at nulls last"+tie;
            case "recorded_desc"->"recorded.recorded_at desc nulls last"+tie;
            default->date+" desc nulls last"+tie+" desc";
        };
        String reviewFields=expanded?"""
            ,mg.group_name,coalesce(recorded.product_name,l.loan_type) product,recorded.requested_principal,
             coalesce((l.financial_snapshot->>'tenureValue')::int,l.tenor_months) tenure,
             coalesce(l.financial_snapshot->>'tenureUnit','MONTHS') tenure_unit,l.repayment_frequency,l.installment_amount,
             recorded.application_date applied,recorded.recorded_at,recorder.full_name recorder,
             (select count(*) from loan_group_decision d where d.request_id=request.id
               and d.step=current_step.n-1 and d.decision=loan_stage_completion(current_step.value)) approved,
             (current_step.value->>'approvals')::int required,
             loan_stage_completion(current_step.value)='VERIFY' verification
            """:"";
        String q=search.strip().toLowerCase(Locale.ROOT);
        var params=new ArrayList<Object>(List.of(a.getSaccoId(),a.getStationId(),a.getClaims().contains("GROUP_LENDING_VIEW"),
            expanded,group.name(),a.getClaims().contains("LOAN_RECORDING_VERIFY"),
            a.getClaims().contains("LOAN_RECORDING_APPROVE")||a.getClaims().contains("LOAN_RECORDING_REJECT"),a.getMemberId(),a.getMemberId(),a.getMemberId(),a.getMemberId(),a.getMemberId(),q,q,q,q));
        if(expanded) {
            params.add(filter.product().strip().toLowerCase(Locale.ROOT));
            params.add(filter.recorder().strip().toLowerCase(Locale.ROOT));
            params.add(filter.from());params.add(filter.from());params.add(filter.to());params.add(filter.to());
        }
        params.add(page*25);
        return jdbc.query("""
            select l.id,mg.id group_id,%1$s number,%2$s full_name,%3$s amount %4$s
            from loan_applications l
            join loan_borrower_directory b on b.party_id=l.borrower_party_id and b.sacco_id=l.sacco_id
            left join member_group_loan mgl on mgl.loan_id=l.id and mgl.sacco_id=l.sacco_id and mgl.station_id=l.station_id
            left join member_group_application mg on mg.id=mgl.application_id and mg.sacco_id=l.sacco_id and mg.station_id=l.station_id
            left join accountant_loan_record recorded on recorded.loan_id=l.id and recorded.sacco_id=l.sacco_id and recorded.station_id=l.station_id
            left join members recorder on recorder.id=recorded.actor_id and recorder.sacco_id=l.sacco_id
            join lateral(select * from loan_group_request r where r.loan_id=l.id and r.sacco_id=l.sacco_id
                and r.station_id=l.station_id order by r.round desc limit 1) request on true
            join loan_group_rule rule on rule.id=request.rule_id and rule.sacco_id=l.sacco_id and rule.station_id=l.station_id
            join lateral(%5$s) current_step on true
            where l.sacco_id=? and l.station_id=? and l.status='SUBMITTED'
                and request.terms_hash=loan_group_terms(l) and not retired_group_application(l.id)
                and (mgl.loan_id is null or (? and (? or mgl.line_no=1)))
                and current_step.value->>'group'=?
                and (case when loan_stage_completion(current_step.value)='VERIFY' then ?
                          else ? end)
                and l.applicant_member_id is distinct from ?::uuid and recorded.actor_id is distinct from ?::uuid
                and request.maker_id<>?::uuid and not loan_group_related(l.id,?::uuid)
                and not exists(select 1 from loan_group_decision d where d.request_id=request.id
                    and (d.decision in ('REJECT','RETURN') or d.actor_id=?::uuid))
                and (strpos(lower(%1$s),?)>0 or strpos(lower(%2$s),?)>0
                  or strpos(lower(mg.group_name),?)>0 or strpos('gl-'||mg.id,?)>0)
            """.formatted(number,name,expanded?"l.amount":"coalesce(mg.principal,l.amount)",reviewFields,CURRENT_REVIEW_STEP)+
            (expanded?"""
                and strpos(lower(coalesce(recorded.product_name,l.loan_type)),?)>0
                and strpos(lower(coalesce(recorder.full_name,'')),?)>0
                and (?::date is null or recorded.application_date>=?::date)
                and (?::date is null or recorded.application_date<=?::date)
                """:"")+" order by "+order+" limit 26 offset ?",
            (r,n)-> {
                UUID loan=r.getObject("id",UUID.class), memberGroup=r.getObject("group_id",UUID.class);
                var fields=expanded?new com.sacco.mvp.staffoffice.dto.OfficeWork.ReviewFields(loan,r.getString("group_name"),
                    r.getString("product"),r.getBigDecimal("requested_principal"),r.getObject("tenure",Integer.class),
                    r.getString("tenure_unit"),r.getString("repayment_frequency"),r.getBigDecimal("installment_amount"),
                    r.getObject("applied",LocalDate.class),r.getObject("recorded_at",OffsetDateTime.class),r.getString("recorder"),
                    r.getInt("approved"),r.getInt("required"),r.getBoolean("verification")):null;
                return new com.sacco.mvp.staffoffice.dto.OfficeWork.Task(r.getString("number"),r.getString("full_name"),
                    "office.readyReview",r.getBigDecimal("amount"),expanded||memberGroup==null?"/finance/loan-records/"+loan:
                    "/finance/member-group-loans/"+memberGroup,group.name(),fields);
            },params.toArray());
    }

    private static final String BRANCH_LOANS = """
        select l.id,coalesce(l.loan_id,l.application_number::text) number,b.full_name,
          coalesce(r.product_name,l.loan_type) product,l.status,l.amount,l.disbursement_date,review.review_group
        from loan_applications l
        join loan_borrower_directory b on b.party_id=l.borrower_party_id and b.sacco_id=l.sacco_id
        left join accountant_loan_record r on r.loan_id=l.id and r.sacco_id=l.sacco_id and r.station_id=l.station_id
        """+currentReviewJoin("l")+" where l.sacco_id=? and l.station_id=? ";

    private final org.springframework.jdbc.core.RowMapper<BranchLoan> branchLoanMapper=(row,n) -> new BranchLoan(
        row.getObject("id",UUID.class),row.getString("number"),row.getString("full_name"),row.getString("product"),
        row.getString("status"),row.getBigDecimal("amount"),row.getObject("disbursement_date",LocalDate.class),row.getString("review_group"));

    public List<BranchLoan> branchLoans(String institution,String branch,String search,String sort,int page,UUID officer) {
        String order=switch(sort) {
            case "number_desc" -> "number desc";
            case "name_asc" -> "b.full_name";
            case "name_desc" -> "b.full_name desc";
            case "status_asc" -> "l.status";
            case "status_desc" -> "l.status desc";
            case "amount_asc" -> "l.amount";
            case "amount_desc" -> "l.amount desc";
            case "number_asc" -> "number";
            default -> throw new IllegalArgumentException("branches.error.filter");
        };
        return jdbc.query(BRANCH_LOANS + """
            and portfolio_client_visible(l.sacco_id,l.station_id,l.borrower_party_id,?)
            and (strpos(lower(coalesce(l.loan_id,l.application_number::text)),?)>0 or strpos(lower(b.full_name),?)>0)
            """ + " order by " + order + ResourceTableSort.secondary("other-branch-records",Map.of("number","number","name","b.full_name","status","l.status","amount","l.amount")) + ", l.id limit 26 offset ?",branchLoanMapper,institution,branch,officer,search,search,page*25);
    }

    public Optional<BranchLoan> branchLoan(String institution,String branch,UUID id) {
        return jdbc.query(BRANCH_LOANS+" and l.id=?",branchLoanMapper,institution,branch,id).stream().findFirst();
    }

    public List<ReviewedLoan> reviewedLoans(AppUserPrincipal actor, String search, String sort, int page,UUID officer) {
        String order = switch(sort) {
            case "oldest" -> "l.disbursement_date";
            case "number" -> "number";
            case "number_desc" -> "number desc";
            case "client" -> "b.full_name";
            case "client_desc" -> "b.full_name desc";
            case "status" -> "l.status";
            case "status_desc" -> "l.status desc";
            default -> "l.disbursement_date desc";
        };
        return jdbc.query("""
            select l.id, coalesce(l.loan_id,l.application_number::text) number, b.full_name, l.status, l.disbursement_date
            """ + REVIEW_ARCHIVE + " order by " + order + ResourceTableSort.secondary("staff-loan-review-archive",
                Map.of("date","l.disbursement_date","number","number","client","b.full_name","status","l.status")) + ("newest".equals(sort) ? ", l.id desc" : ", l.id") + " limit 26 offset ?",
            (r,n) -> new ReviewedLoan(r.getObject("id",UUID.class),r.getString("number"),r.getString("full_name"),
                r.getString("status"),r.getObject("disbursement_date",java.time.LocalDate.class)),
            actor.getMemberId(),actor.getSaccoId(),actor.getStationId(),officer,search,search,page*25);
    }

    public long reviewedLoanCount(AppUserPrincipal actor, String search,UUID officer) {
        return jdbc.queryForObject("select count(*) " + REVIEW_ARCHIVE,Long.class,
            actor.getMemberId(),actor.getSaccoId(),actor.getStationId(),officer,search,search);
    }

    private static final String REVIEW_ARCHIVE = """
        from (select distinct r.loan_id,r.sacco_id,r.station_id
            from loan_group_decision d join loan_group_request r on r.id=d.request_id
            where d.actor_id=? and r.sacco_id=? and r.station_id=?) reviewed
        join loan_applications l on l.id=reviewed.loan_id and l.sacco_id=reviewed.sacco_id and l.station_id=reviewed.station_id
        join loan_borrower_directory b on b.party_id=l.borrower_party_id and b.sacco_id=l.sacco_id
        where portfolio_client_visible(l.sacco_id,l.station_id,l.borrower_party_id,?) and l.disbursement_date is not null and l.status in ('DISBURSED','PAID','PAR','DEFAULTED','WRITTEN_OFF')
          and exists(select 1 from accountant_loan_post p where p.loan_id=l.id and p.sacco_id=l.sacco_id
            and p.station_id=l.station_id and p.kind='DISBURSEMENT' and p.state='POSTED')
          and (strpos(lower(coalesce(l.loan_id,l.application_number::text)),?)>0 or strpos(lower(b.full_name),?)>0)
        """;

    private static final String LOANS="""
        select (l.loan_application_id is not null) has_ledger,coalesce(c.outstanding,0) charges,coalesce((select outstanding from loan_penalty_balance where loan_id=a.id),0) penalties,(loan_cancellation_error(a.id) is null) cancel_eligible,a.id,coalesce(a.loan_id,a.application_number::text) loan_id,m.party_id client_id,m.full_name,m.member_no,case when m.kind='CLIENT' then 'INDIVIDUAL' else 'GROUP' end loan_for,r.product_name,r.application_date,r.requested_principal,
        a.amount,a.status,review.review_group,case when a.status in ('DISBURSEMENT_REVERSED','PAID') then 0 else coalesce(d.accrued,0) end accrued_interest,
        (m.kind='CLIENT' and l.monthly_principal_minimum is null and coalesce(product.top_up_allowed and not product.custom_recording_configuration,false)
         and a.top_up_source_loan_id is null and a.status='DISBURSED' and coalesce(l.principal-l.principal_paid,0)>0 and coalesce((select loan_top_up_enabled from sacco_settings where sacco_id=a.sacco_id),true) and not exists(select 1 from loan_applications child where child.top_up_source_loan_id=a.id and child.status not in ('WITHDRAWN','MANAGER_REJECTED','LOAN_OFFICER_REJECTED','CHAIRPERSON_REJECTED','BOARD_REJECTED','CREDIT_COMMITTEE_REJECTED','ACCOUNTANT_REJECTED','REJECTED','DISBURSEMENT_REVERSED','PAID'))) topup_eligible,case when a.status='DISBURSEMENT_REVERSED' then 0 else coalesce(l.principal-l.principal_paid,0) end outstanding,coalesce(l.principal_paid,0) principal_paid,
        coalesce(l.interest_paid,0) interest_paid,case when a.status='DISBURSEMENT_REVERSED' or exists(select 1 from accountant_loan_topup ts where ts.source_id=a.id and ts.reverses_id is null and not exists(select 1 from accountant_loan_topup tr where tr.reverses_id=ts.id)) then 0 else coalesce(d.interest,0) end due_interest,case when a.status='DISBURSEMENT_REVERSED' or exists(select 1 from accountant_loan_topup ts where ts.source_id=a.id and ts.reverses_id is null and not exists(select 1 from accountant_loan_topup tr where tr.reverses_id=ts.id)) then 0 else coalesce(d.arrears,0) end arrears,case when a.status='DISBURSEMENT_REVERSED' or exists(select 1 from accountant_loan_topup ts where ts.source_id=a.id and ts.reverses_id is null and not exists(select 1 from accountant_loan_topup tr where tr.reverses_id=ts.id)) then 0 else coalesce(d.future,0) end future_interest
        from accountant_loan_record r join loan_applications a on a.id=r.loan_id join loan_borrower_directory m on m.party_id=a.borrower_party_id and m.sacco_id=a.sacco_id
        left join loan_product_settings product on product.id=a.loan_product_setting_id and product.sacco_id=a.sacco_id
        left join loan_charge_balance c on c.loan_id=a.id and c.sacco_id=r.sacco_id and c.station_id=r.station_id
        left join loan_ledgers l on l.loan_application_id=a.id
        cross join (select ?::date collect_on,?::date arrears_on,?::date accrue_on) cutoff
        left join lateral (
          select sum(v.collectible) interest,sum(v.earned) accrued,
                 sum(case when v.due_date<cutoff.arrears_on then v.overdue else 0 end) arrears,sum(v.future) future
          from (
            select i.due_date,loan_interest_due(i.id,cutoff.collect_on) collectible,accrual.unpaid earned,
              principal-principal_paid+interest-interest_paid-interest_excluded-interest_waived overdue,
              greatest(0,interest-interest_paid-interest_excluded-interest_waived-accrual.unpaid) future
            from loan_ledger_installments i
            cross join lateral (select loan_interest_unpaid(i.id,cutoff.accrue_on,false) unpaid) accrual
            where i.loan_application_id=a.id
            union all
            select m.due_date,m.interest-m.interest_paid-m.excluded,m.interest-m.interest_paid-m.excluded,
                m.principal-m.principal_paid+m.interest-m.interest_paid-m.excluded,0
            from loan_monthly_minimum_cycles(a.id,cutoff.accrue_on) m where l.monthly_principal_minimum is not null
          ) v) d on true
        """+currentReviewJoin("a");
    private static final String APPLICATION_LOANS=LOANS.replace("from accountant_loan_record r join loan_applications a", """
        from (select loan_id,sacco_id,station_id,product_name,application_date,requested_principal from accountant_loan_record
          union all
          select a.id,a.sacco_id,a.station_id,coalesce(nullif(p.product_name,''),p.loan_type),
            coalesce(nullif(a.form_data->'recordingDetails'->>'applicationDate','')::date,a.created_at::date),a.amount
          from loan_applications a join members borrower on borrower.id=a.applicant_member_id
          left join loan_product_settings p on p.id=a.loan_product_setting_id and p.sacco_id=a.sacco_id
          where true
            and not exists(select 1 from accountant_loan_record recorded where recorded.loan_id=a.id)
        ) r join loan_applications a
        """);
    public Set<UUID> intakeIds(AppUserPrincipal actor,List<UUID> ids) {
        if(ids.isEmpty())return Set.of();
        if(ids.size()>26)throw new IllegalArgumentException("recording.error.filter");
        var found=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc).query("""
            select a.id from loan_applications a where a.id in(:ids) and a.sacco_id=:institution and a.station_id=:branch
            and not exists(select 1 from accountant_loan_record r where r.loan_id=a.id)
            """,Map.of("ids",ids,"institution",actor.getSaccoId(),"branch",actor.getStationId()),(row,n)->row.getObject(1,UUID.class));
        return new HashSet<>(found);
    }
    public boolean intakeRequest(AppUserPrincipal actor,UUID key) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from client_application_command where sacco_id=? and station_id=? and request_key=?)",
            Boolean.class,actor.getSaccoId(),actor.getStationId(),key));
    }
    public boolean directRequest(AppUserPrincipal actor,UUID key) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from accountant_loan_record where sacco_id=? and station_id=? and request_key=?)",
            Boolean.class,actor.getSaccoId(),actor.getStationId(),key));
    }
    private static final String POST_REFERENCE = """
        case when %s is null then coalesce(doc.number,p.reference)
             else concat_ws(' · ',doc.number,batch.title||' / '||item.line_no||' / '||receipt_row.line_no) end
        """.formatted(POST_ITEM_ID);
    private static final String POST_FROM="""
        from accountant_loan_movement p join loan_applications a on a.id=p.loan_id
        join accountant_loan_record r on r.loan_id=p.loan_id and r.sacco_id=p.sacco_id and r.station_id=p.station_id
        join loan_borrower_directory m on m.party_id=a.borrower_party_id and m.sacco_id=a.sacco_id join members u on u.id=p.actor_id
        left join gl_journal j on j.id=p.journal_id and j.sacco_id=p.sacco_id and j.station_id=p.station_id
        left join accounting_posted_voucher_document doc on doc.journal_id=p.journal_id and doc.sacco_id=p.sacco_id and doc.station_id=p.station_id
        left join accountant_loan_receipt_row receipt_row on receipt_row.posting_id=p.id
            and receipt_row.sacco_id=p.sacco_id and receipt_row.station_id=p.station_id and %s is not null
        left join accountant_loan_receipt receipt on receipt.id=receipt_row.receipt_id
            and receipt.sacco_id=p.sacco_id and receipt.station_id=p.station_id
        left join receipt_batch_item item on item.id=%s and item.receipt_id=coalesce(receipt.reverses_id,receipt.id)
            and item.sacco_id=p.sacco_id and item.station_id=p.station_id
        left join receipt_batch batch on batch.id=item.batch_id and batch.sacco_id=p.sacco_id and batch.station_id=p.station_id
        """.formatted(POST_ITEM_ID,POST_ITEM_ID);
    private static final String POSTS="""
        select p.*,(select coalesce(sum(amount),0) from loan_penalty_collection where posting_id=p.id) penalties,j.source_type,j.source_reference,doc.number voucher_number,%s display_reference,
        repayment_activity.name activity_name,repayment_activity.name_sw activity_name_sw,%s display_notes,
        coalesce((select cash from accountant_loan_topup where id=p.id),p.amount-case when p.kind in ('DISBURSEMENT','FUNDING_UNDO') then coalesce((select sum(amount) from loan_charge_event where journal_id=p.journal_id and kind in ('DEDUCT','DEDUCT_UNDO')),0) else 0 end) cash_amount,a.loan_id loan_number,m.full_name,m.member_no,case when m.kind='CLIENT' then 'INDIVIDUAL' else 'GROUP' end loan_for,u.full_name actor_name,r.product_name,
        coalesce((select x.id from accountant_loan_movement x where x.reverses_id=p.id),(select x.id from accountant_loan_topup x where x.reverses_id=p.id)) reversed_by
        """.formatted(POST_REFERENCE,PostingDescriptionSql.withoutLoanPickerLabel("p.notes","a.loan_id","r.product_name"))
        +POST_FROM+PostingDescriptionSql.repaymentActivity("j");
    private static final String STATEMENT_POSTS=POSTS.replace("from accountant_loan_movement p","from branch_migration_statement_movement p");
    public void lockRequest(AppUserPrincipal a,UUID key){jdbc.queryForList("select pg_advisory_xact_lock(hashtextextended(?,0))","LOAN_RECORD/"+a.getSaccoId()+"/"+a.getStationId()+"/"+key);}

    public Optional<String> completedGroupLoanType(AppUserPrincipal actor, UUID key) {
        return jdbc.query("""
            select 'MEMBER' from member_group_application
            where id=? and sacco_id=? and station_id=?
            union all
            select coalesce(r.metadata #>> '{groupApplication,loanType}', '')
            from accountant_loan_record r join staff_group_loan g on g.loan_id=r.loan_id
            where r.request_key=? and r.sacco_id=? and r.station_id=?
            limit 1
            """, (rs, row) -> rs.getString(1), key, actor.getSaccoId(), actor.getStationId(),
            key, actor.getSaccoId(), actor.getStationId()).stream().findFirst();
    }
    public UUID disbursementCorrection(AppUserPrincipal a,UUID posting){return jdbc.query("select q.id from loan_adjustment_request q join loan_adjustment_decision d on d.request_id=q.id join gl_journal j on j.id=d.journal_id and j.state='POSTED' join accountant_loan_post p on p.journal_id=q.reverses_journal_id where p.id=? and q.sacco_id=? and q.station_id=? and q.kind='DISBURSEMENT_REVERSAL'",(r,n)->r.getObject(1,UUID.class),posting,a.getSaccoId(),a.getStationId()).stream().findFirst().orElse(null);}
    public Optional<UUID> receiptForPosting(AppUserPrincipal a,UUID id){
        return jdbc.query("""
            select receipt_id from accountant_loan_receipt_row where posting_id=? and sacco_id=? and station_id=?
            union all select receipt_id from lending_group_receipt_loan where posting_id=? and sacco_id=? and station_id=?
            union all select h.voucher_id from branch_migration_receipt h join branch_migration_loan l on l.id=h.loan_id
              where h.id=? and l.sacco_id=? and l.station_id=?
            """,(r,n)->r.getObject(1,UUID.class),id,a.getSaccoId(),a.getStationId(),id,a.getSaccoId(),a.getStationId(),
            id,a.getSaccoId(),a.getStationId()).stream().findFirst();
    }
    public List<LoanRow> repaymentLoans(AppUserPrincipal a,UUID client,String search,int page,LocalDate today){
        return jdbc.query(LOANS+" where r.sacco_id=? and r.station_id=? and m.party_id=? and a.status in ('DISBURSED','PAR','DEFAULTED') and l.loan_application_id is not null and strpos(lower(a.loan_id),?)>0 order by a.loan_id,a.id limit 26 offset ?",(org.springframework.jdbc.core.RowMapper<LoanRow>)this::loan,today,today,today,a.getSaccoId(),a.getStationId(),client,search.toLowerCase(Locale.ROOT),page*25);
    }
    public List<UUID> lockReceiptLoans(AppUserPrincipal a,List<UUID> ids,UUID client){
        var args=new ArrayList<Object>();args.add(a.getSaccoId());args.add(a.getStationId());args.add(client);args.add(client);args.addAll(ids);
        return jdbc.query("select r.loan_id from accountant_loan_record r join loan_applications l on l.id=r.loan_id where r.sacco_id=? and r.station_id=? and (?::uuid is null or l.borrower_party_id=?::uuid) and r.loan_id in ("+String.join(",",Collections.nCopies(ids.size(),"?"))+") order by r.loan_id for update of r",(r,n)->r.getObject(1,UUID.class),args.toArray());
    }
    public Map<UUID,ReceiptInstalment> receiptInstalments(AppUserPrincipal actor, List<UUID> ids,Map<UUID,ReceiptInstalment> expected,UUID officer) {
        var args = new ArrayList<Object>(List.of(actor.getSaccoId(), actor.getStationId()));
        args.add(officer);
        args.addAll(ids);
        String sql = """
            select i.id,i.loan_application_id,i.due_date from loan_ledger_installments i
            join loan_applications a on a.id=i.loan_application_id
            where a.sacco_id=? and a.station_id=? and portfolio_client_visible(a.sacco_id,a.station_id,a.borrower_party_id,?) and i.id in (%s)
            """.formatted(String.join(",", Collections.nCopies(ids.size(), "?")));
        var result = new HashMap<UUID,ReceiptInstalment>();
        jdbc.query(sql, row -> { result.put(row.getObject(1,UUID.class),
            new ReceiptInstalment(row.getObject(2,UUID.class),row.getObject(3,LocalDate.class))); }, args.toArray());
        if(!expected.isEmpty() && result.size()<ids.size()) {
            var values=new ArrayList<String>();
            var parameters=new ArrayList<Object>();
            expected.forEach((id,item)->{
                values.add("(?::uuid,?::uuid,?::date)");
                Collections.addAll(parameters,id,item.loanId(),item.dueDate());
            });
            Collections.addAll(parameters,actor.getSaccoId(),actor.getStationId(),officer);
            jdbc.query("""
                with imported(id,loan,due) as (values %s)
                select v.id,l.loan_application_id,v.due from imported v join loan_ledgers l on l.loan_application_id=v.loan
                join loan_applications a on a.id=v.loan
                cross join lateral (select case a.repayment_frequency
                    when 'WEEKLY' then (v.due-a.first_repayment_date)/7
                    when 'BIWEEKLY' then (v.due-a.first_repayment_date)/14
                    when 'MONTHLY' then (extract(year from v.due)::int-extract(year from a.first_repayment_date)::int)*12
                        +extract(month from v.due)::int-extract(month from a.first_repayment_date)::int
                    end periods) n
                where l.sacco_id=? and l.station_id=? and l.sacco_id=a.sacco_id and l.station_id=a.station_id
                and portfolio_client_visible(a.sacco_id,a.station_id,a.borrower_party_id,?)
                and l.monthly_principal_minimum is not null and n.periods>=0
                and v.due=loan_installment_due_date(a.first_repayment_date,a.repayment_frequency,n.periods)
                and v.id=md5(v.loan::text||'/'||(n.periods+1))::uuid
                """.formatted(String.join(",",values)),row->{result.put(row.getObject(1,UUID.class),
                    new ReceiptInstalment(row.getObject(2,UUID.class),row.getObject(3,LocalDate.class)));},parameters.toArray());
        }
        return result;
    }
    public List<ReceiptEntryLoan> receiptEntryLoans(AppUserPrincipal actor, String search, List<String> numbers, LocalDate today,UUID officer) {
        var parameters = new ArrayList<Object>();
        parameters.add(actor.getSaccoId());
        parameters.add(actor.getStationId());
        parameters.add(officer);
        parameters.add(actor.getClaims().contains("GROUP_LENDING_POST"));
        String filter = "true";
        if (!numbers.isEmpty()) {
            filter = "loan_id in (" + String.join(",", Collections.nCopies(numbers.size(), "?")) + ")";
            parameters.addAll(numbers);
        } else if (!search.isEmpty()) {
            filter = """
                party_id in (
                    select party_id from scoped_loans
                    where strpos(lower(concat_ws(' ',loan_id,full_name,member_no)), ?) > 0
                )
                """;
            parameters.add(search.toLowerCase(Locale.ROOT));
        }
        parameters.add(today);
        return jdbc.query("""
            with scoped_loans as (
                select l.id, m.party_id, l.loan_id, m.full_name, m.member_no, r.product_name, b.disbursement_date, m.kind
                from accountant_loan_record r
                join loan_applications l on l.id=r.loan_id and l.sacco_id=r.sacco_id and l.station_id=r.station_id
                join loan_borrower_directory m on m.party_id=l.borrower_party_id and m.sacco_id=l.sacco_id and (m.kind='CLIENT' or (m.kind='JOINT_GROUP' and m.group_station_id=l.station_id))
                join loan_ledgers b on b.loan_application_id=l.id and b.sacco_id=r.sacco_id and b.station_id=r.station_id
                where r.sacco_id=? and r.station_id=? and l.sacco_id=r.sacco_id and l.station_id=r.station_id
                  and portfolio_client_visible(l.sacco_id,l.station_id,l.borrower_party_id,?) and l.status in ('DISBURSED','PAR','DEFAULTED')
                  and (m.kind='CLIENT' or (? and exists(select 1 from staff_group_funding f
                        where f.loan_id=l.id)))
                  and b.disbursement_date is not null and l.loan_id is not null
            )
            select eligible.*, i.due_date, i.amount
            from (
                select * from scoped_loans where
            """ + filter + """
                order by loan_id,id limit 1001
            ) eligible
            left join lateral (
                select * from (select due_date, principal-principal_paid+interest-interest_paid-interest_excluded-interest_waived amount
                from loan_ledger_installments
                where loan_application_id=eligible.id
                  and (principal>principal_paid or interest>interest_paid+interest_excluded+interest_waived)
                union all select due_date,principal-principal_paid+interest-interest_paid-excluded from loan_monthly_minimum_cycles(eligible.id,?)
                where principal>principal_paid or interest>interest_paid+excluded) obligations order by due_date limit 1
            ) i on true
            order by eligible.loan_id,eligible.id
            """, (row, index) -> new ReceiptEntryLoan(row.getObject("id", UUID.class),
                row.getObject("party_id", UUID.class), row.getString("loan_id"), row.getString("full_name"),
                row.getString("member_no"), row.getString("product_name"), row.getObject("disbursement_date", LocalDate.class),
                row.getObject("due_date", LocalDate.class), row.getBigDecimal("amount"), "JOINT_GROUP".equals(row.getString("kind"))), parameters.toArray());
    }

    public List<ReceiptLoan> receiptLoans(AppUserPrincipal a,List<UUID> ids,LocalDate date,UUID officer){
        var args=new ArrayList<Object>();args.add(date);args.add(date);args.add(a.getSaccoId());args.add(a.getStationId());args.add(officer);args.addAll(ids);
        return jdbc.query("""
            select l.id,l.borrower_party_id applicant_member_id,l.loan_id,m.full_name,m.member_no,l.status,b.disbursement_date,greatest(b.last_payment_date,c.last_date,(select max(effective_date) from loan_interest_waiver where loan_id=l.id)) last_payment_date,
            b.principal-b.principal_paid outstanding,coalesce(d.principal,0) due_principal,coalesce(d.interest,0) due_interest,coalesce(c.outstanding,0) charges,
            coalesce((select outstanding from loan_penalty_balance where loan_id=l.id),0) penalties,r.product_name,ab.principal_account_id,ab.interest_account_id,pa.code||' - '||pa.name principal_account,ia.code||' - '||ia.name interest_account
            from accountant_loan_record r join loan_applications l on l.id=r.loan_id join loan_borrower_directory m on m.party_id=l.borrower_party_id and m.sacco_id=l.sacco_id
            left join loan_ledgers b on b.loan_application_id=l.id
            left join loan_charge_balance c on c.loan_id=l.id
            left join loan_product_account_binding ab on ab.loan_id=l.id and ab.sacco_id=r.sacco_id and ab.station_id=r.station_id
            left join gl_account pa on pa.id=ab.principal_account_id and pa.sacco_id=r.sacco_id and pa.active and pa.kind in ('POSTING','CONTROL')
            left join gl_account ia on ia.id=ab.interest_account_id and ia.sacco_id=r.sacco_id and ia.active and ia.kind in ('POSTING','CONTROL')
            cross join (select ?::date principal_on,?::date interest_on) cutoff
            left join lateral(select sum(case when due_date<=cutoff.principal_on then unpaid else 0 end) principal,sum(collectible) interest from (
              select i.due_date,i.principal-i.principal_paid unpaid,loan_interest_due(i.id,cutoff.interest_on) collectible
              from loan_ledger_installments i where i.loan_application_id=l.id
              union all select due_date,principal-principal_paid,interest-interest_paid-excluded
              from loan_monthly_minimum_cycles(l.id,cutoff.interest_on) where b.monthly_principal_minimum is not null
            ) obligations) d on true
            where r.sacco_id=? and r.station_id=? and portfolio_client_visible(l.sacco_id,l.station_id,l.borrower_party_id,?) and l.sacco_id=r.sacco_id and l.station_id=r.station_id and l.id in (
            """+String.join(",",Collections.nCopies(ids.size(),"?"))+") order by l.id",(r,n)->new ReceiptLoan(r.getObject("id",UUID.class),r.getObject("applicant_member_id",UUID.class),r.getString("loan_id"),r.getString("full_name"),r.getString("member_no"),r.getBigDecimal("due_principal"),r.getBigDecimal("due_interest"),r.getBigDecimal("outstanding"),r.getObject("disbursement_date",LocalDate.class),r.getObject("last_payment_date",LocalDate.class),r.getString("status"),r.getBigDecimal("charges"),r.getString("product_name"),r.getObject("principal_account_id",UUID.class),r.getString("principal_account"),r.getObject("interest_account_id",UUID.class),r.getString("interest_account"),r.getBigDecimal("penalties")),args.toArray());
    }
    public Optional<UUID> recordRequest(AppUserPrincipal a,UUID key,String hash){
        var rows=jdbc.queryForList("select loan_id,payload_hash,actor_id from accountant_loan_record where sacco_id=? and station_id=? and request_key=?",a.getSaccoId(),a.getStationId(),key);
        if(rows.isEmpty())return Optional.empty();var row=rows.getFirst();
        if(!hash.equals(row.get("payload_hash")) || !a.getMemberId().equals(row.get("actor_id")))throw new IllegalArgumentException("recording.error.retry");
        return Optional.of((UUID)row.get("loan_id"));
    }
    public void insertRecord(AppUserPrincipal a,UUID id,RecordForm f,String hash,String product,String metadata,OffsetDateTime now){
        jdbc.update("""
            insert into accountant_loan_record(loan_id,sacco_id,station_id,request_key,payload_hash,actor_id,recorded_at,application_date,
            requested_principal,first_payment_date,product_name,metadata) values(?,?,?,?,?,?,?,?,?,?,?,?::jsonb)
            """,id,a.getSaccoId(),a.getStationId(),f.getRequestKey(),hash,a.getMemberId(),now,f.getApplicationDate(),f.getRequestedPrincipal(),f.getFirstPaymentDate(),product,metadata);
    }
    public Map<String,Object> record(AppUserPrincipal a,UUID id,boolean lock){
        var rows=jdbc.queryForList("""
            select r.*,i.sacco_name,coalesce(nullif(s.address_location,''),r.station_id) branch_name,m.full_name actor_name
            from accountant_loan_record r join registered_saccos i on i.sacco_id=r.sacco_id
            join sacco_stations s on s.sacco_id=r.sacco_id and s.station_id=r.station_id join members m on m.id=r.actor_id
            where r.loan_id=? and r.sacco_id=? and r.station_id=?
            """+(lock?" for update of r":""),id,a.getSaccoId(),a.getStationId());
        if(rows.isEmpty())throw new org.springframework.security.access.AccessDeniedException("Loan unavailable");return rows.getFirst();
    }
    public LoanRow loan(AppUserPrincipal a,UUID id,LocalDate today){return jdbc.query(LOANS+" where a.id=? and r.sacco_id=? and r.station_id=?",(org.springframework.jdbc.core.RowMapper<LoanRow>) this::loan,today,today,today,id,a.getSaccoId(),a.getStationId()).stream().findFirst().orElseThrow(()->new org.springframework.security.access.AccessDeniedException("Loan unavailable"));}
    private String loanWhere(){return """
        where r.sacco_id=? and r.station_id=? and a.sacco_id=r.sacco_id and a.station_id=r.station_id and portfolio_client_visible(a.sacco_id,a.station_id,a.borrower_party_id,?) and (?='' or strpos(lower(coalesce(a.loan_id,a.application_number::text)||' '||m.full_name||' '||m.member_no),?)>0)
        and (?::date is null or r.application_date>=?::date) and (?::date is null or r.application_date<=?::date)
        and (?='' or a.status=?) and (?::uuid is null or m.party_id=?::uuid)
        and (?::uuid is null or a.loan_product_setting_id=?::uuid)
        """;}
    private Object[] loanArgs(AppUserPrincipal a,Filter f,LocalDate today,UUID officer){return new Object[]{today,today,today,a.getSaccoId(),a.getStationId(),officer,f.search().toLowerCase(Locale.ROOT),f.search().toLowerCase(Locale.ROOT),f.from(),f.from(),f.through(),f.through(),f.status(),f.status(),f.clientId(),f.clientId(),f.productId(),f.productId()};}
    public List<LoanRow> loans(AppUserPrincipal a,Filter f,LocalDate today,int limit,int offset,UUID officer){
        return queryLoans(a,f,today,limit,offset,LOANS,false,officer);
    }
    public List<LoanRow> registerLoans(AppUserPrincipal a,Filter f,LocalDate today,int limit,int offset,UUID officer) {
        return queryLoans(a,f,today,limit,offset,a.getClaims().contains("CLIENT_ONBOARDING_VIEW")?APPLICATION_LOANS:LOANS,true,officer);
    }
    private List<LoanRow> queryLoans(AppUserPrincipal a,Filter f,LocalDate today,int limit,int offset,String source,boolean working,UUID officer) {
        var args=new ArrayList<>(Arrays.asList(loanArgs(a,f,today,officer)));
        args.add(limit);args.add(offset);
        String order=RegisterSort.order(f.sort(),Map.of("number","coalesce(a.loan_id,a.application_number::text)","product","r.product_name","client","m.full_name","loanFor","loan_for","date","r.application_date","amount","a.amount","balance","coalesce(l.principal-l.principal_paid,0)","status","a.status"),"a.id","accounting-loans-register-1");
        order=ResourceTableSort.order("client-statement-loans",Map.of("loan","coalesce(a.loan_id,a.application_number::text)","loanFor","loan_for","product","r.product_name","status","a.status","principal","outstanding","interest","due_interest","charges","charges","arrears","arrears"),"a.id",order);
        String lifecycle=working && f.status().isBlank()?" and a.status not in ('WITHDRAWN','DISBURSEMENT_REVERSED')":"";
        return jdbc.query(source+loanWhere()+lifecycle+" order by "+order+" limit ? offset ?",(org.springframework.jdbc.core.RowMapper<LoanRow>) this::loan,args.toArray());
    }
    public List<Choice> clients(AppUserPrincipal a,String search,int page,UUID officer){return jdbc.query("""
        select id,member_no||' - '||full_name label,case when client_portal_enabled then 'BORROWER' else 'PROVISIONAL' end client_kind from members where sacco_id=? and station_id=? and status='ACTIVE' and is_member
        and portfolio_client_visible(sacco_id,station_id,id,?)
        and not exists(select 1 from client_exit_current x where x.client_id=members.id and x.sacco_id=members.sacco_id and x.state in ('EXIT_REQUESTED','CLOSED'))
        and strpos(lower(member_no||' '||full_name),?)>0 order by member_no,id limit 26 offset ?
        """,(r,n)->new Choice(r.getObject("id",UUID.class),r.getString("label"),r.getString("client_kind")),a.getSaccoId(),a.getStationId(),officer,search.toLowerCase(Locale.ROOT),page*25);}
    public Map<UUID,String> evidenceClients(AppUserPrincipal actor, Collection<UUID> ids) {
        if(ids.isEmpty())return Map.of();
        if(ids.size()>20)throw new IllegalArgumentException("applications.error.guarantors");
        var found=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc).query("""
            select id,member_no||' - '||full_name from members where id in(:ids) and sacco_id=:institution
            and station_id=:branch and status='ACTIVE' and is_member=true
            """,Map.of("ids",ids,"institution",actor.getSaccoId(),"branch",actor.getStationId()),
            (r,n)->Map.entry(r.getObject(1,UUID.class),r.getString(2)));
        var labels=new LinkedHashMap<UUID,String>();found.forEach(e->labels.put(e.getKey(),e.getValue()));return labels;
    }
    public Optional<Choice> client(AppUserPrincipal a,UUID id){return jdbc.query("select id,member_no||' - '||full_name label,case when client_portal_enabled then 'BORROWER' else 'PROVISIONAL' end client_kind from members where id=? and sacco_id=? and station_id=? and status='ACTIVE' and is_member",(r,n)->new Choice(r.getObject("id",UUID.class),r.getString("label"),r.getString("client_kind")),id,a.getSaccoId(),a.getStationId()).stream().findFirst();}
    // clientId is the retained UI parameter; an organization selection carries its typed borrower party ID.
    private static final String GROUP_LEDGER_ROSTER="""
        select b.client_id,g.loan_id,g.sacco_id,g.station_id
        from staff_group_borrower b join staff_group_loan g on g.loan_id=b.loan_id
        union all
        select b.client_id,g.loan_id,g.sacco_id,g.station_id
        from lending_group_shared_allocation b join lending_group_shared_facility g on g.cycle_id=b.cycle_id
        """;

    private static final String LEDGER_BORROWERS="""
        select m.id,m.member_no,m.full_name,'CLIENT' kind from members m where m.sacco_id=?
          and ((m.station_id=? and m.is_member) or exists(select 1 from accountant_loan_record r
            join loan_applications l on l.id=r.loan_id where l.applicant_member_id=m.id and r.sacco_id=? and r.station_id=?))
        union all
        select b.party_id,b.member_no,b.full_name,b.kind from loan_borrower_directory b where b.sacco_id=? and b.group_station_id=? and b.kind in ('ORGANIZATION','JOINT_GROUP')
          and exists(select 1 from accountant_loan_record r join loan_applications l on l.id=r.loan_id
            where l.borrower_party_id=b.party_id and r.sacco_id=b.sacco_id and r.station_id=b.group_station_id)
        """;
    public List<Choice> ledgerClients(AppUserPrincipal a,String search,int page,UUID officer){return jdbc.query("select m.id,m.member_no||' - '||m.full_name label,m.kind from ("+LEDGER_BORROWERS+") m where portfolio_client_visible(?,?,m.id,?) and strpos(lower(m.member_no||' '||m.full_name),?)>0 order by "+ResourceTableSort.order("accounting-loans-clients-1",Map.of("client","m.member_no||' - '||m.full_name"),"m.id","m.member_no,m.id")+" limit 26 offset ?",(r,n)->new Choice(r.getObject("id",UUID.class),r.getString("label"),r.getString("kind")),a.getSaccoId(),a.getStationId(),a.getSaccoId(),a.getStationId(),a.getSaccoId(),a.getStationId(),a.getSaccoId(),a.getStationId(),officer,search.toLowerCase(Locale.ROOT),page*25);}
    public List<LedgerClient> clientLedgers(AppUserPrincipal actor,String search,int page,LocalDate today,UUID officer){
        String order=ResourceTableSort.order("accounting-loans-clients-1",
            Map.of("client","m.member_no","name","m.full_name","status","portfolio.status"),"m.id","m.member_no,m.id");
        boolean sortByStatus=order.startsWith("portfolio.status ");
        String orderedPage=" order by "+order+" limit 26 offset ?";
        String institution=actor.getSaccoId(), branch=actor.getStationId();
        var args=new ArrayList<Object>(Arrays.asList(institution,branch,institution,branch,institution,branch,institution,branch,officer,search.toLowerCase(Locale.ROOT)));
        if(!sortByStatus)args.add(page*25);
        args.add(today);args.add(today);args.add(institution);args.add(branch);args.add(institution);args.add(branch);
        if(sortByStatus)args.add(page*25);
        return jdbc.query("""
            with borrowers as materialized (
                select m.id,m.member_no,m.full_name from (%s) m
                where portfolio_client_visible(?,?,m.id,?) and strpos(lower(m.member_no||' '||m.full_name),?)>0%s
            )
            select m.id,m.member_no,m.full_name,portfolio.status
            from borrowers m
            cross join lateral (
                select case
                    when bool_or(l.loan_application_id is not null and (
                        a.status in ('PAR','DEFAULTED') or (a.status='DISBURSED' and exists(
                            select 1 from loan_ledger_installments i where i.loan_application_id=l.loan_application_id
                              and i.due_date<? and i.principal-i.principal_paid+i.interest-i.interest_paid-i.interest_excluded-i.interest_waived>0
                            union all select 1 from (select ?::date today) cutoff cross join lateral loan_monthly_minimum_cycles(l.loan_application_id,cutoff.today) m
                            where l.monthly_principal_minimum is not null and m.due_date<cutoff.today and m.principal+m.interest>m.principal_paid+m.interest_paid+m.excluded
                        )))) then 'OVERDUE'
                    when bool_or(l.loan_application_id is null and a.status in ('DISBURSED','PAR','DEFAULTED','PAID','WRITTEN_OFF'))
                        then 'CHECK_RECORDS'
                    when bool_or(a.status='DISBURSED') then 'ACTIVE'
                    when bool_or(a.status='WRITTEN_OFF') then 'WRITTEN_OFF'
                    when bool_or(a.status not in ('DISBURSED','PAR','DEFAULTED','PAID','WRITTEN_OFF','DISBURSEMENT_REVERSED','WITHDRAWN','REJECTED')
                        and right(a.status,9)<>'_REJECTED') then 'NOT_FUNDED'
                    when bool_or(a.status='PAID') then 'PAID_OFF'
                    else 'NO_ACTIVE_LOANS'
                end status
                from (
                    select a.id,a.sacco_id,a.station_id,a.status from loan_applications a
                    where a.borrower_party_id=m.id and a.sacco_id=? and a.station_id=?
                    union all
                    select a.id,a.sacco_id,a.station_id,a.status from (%s) g
                    join loan_applications a on a.id=g.loan_id and a.sacco_id=g.sacco_id and a.station_id=g.station_id
                    where g.client_id=m.id and g.sacco_id=? and g.station_id=?
                ) a
                join accountant_loan_record r on r.loan_id=a.id and r.sacco_id=a.sacco_id and r.station_id=a.station_id
                left join loan_ledgers l on l.loan_application_id=a.id and l.sacco_id=a.sacco_id and l.station_id=a.station_id
            ) portfolio
            """.formatted(LEDGER_BORROWERS,sortByStatus?"":orderedPage,GROUP_LEDGER_ROSTER)+(sortByStatus?orderedPage:" order by "+order),
            (row,n)->new LedgerClient(row.getObject("id",UUID.class),row.getString("member_no"),row.getString("full_name"),row.getString("status")),
            args.toArray());
    }
    public record LedgerClientAccess(StatementClient client, boolean visible) {}
    public Optional<LedgerClientAccess> statementClient(AppUserPrincipal a, UUID id, UUID officer) {
        return jdbc.query("select m.member_no,m.full_name,m.kind,portfolio_client_visible(?,?,m.id,?) from ("+LEDGER_BORROWERS+") m where m.id=?",
            (row,n) -> new LedgerClientAccess(new StatementClient(row.getString(1),row.getString(2),row.getString(3)),row.getBoolean(4)),
            a.getSaccoId(),a.getStationId(),officer,a.getSaccoId(),a.getStationId(),a.getSaccoId(),a.getStationId(),
            a.getSaccoId(),a.getStationId(),id).stream().findFirst();
    }

    public List<StatementGroupLoan> statementGroupLoans(AppUserPrincipal actor, UUID client, int limit, int offset) {
        String order=ResourceTableSort.order("client-statement-group-loans",
            Map.of("loan","loan_number","group","g.full_name","product","r.product_name","status","a.status"),"a.id","r.application_date desc,a.id");
        return jdbc.query("""
            select a.id,coalesce(a.loan_id,a.application_number::text) loan_number,
                   g.party_id,g.full_name,r.product_name,a.status
            from (%s) roster
            join loan_applications a on a.id=roster.loan_id and a.sacco_id=roster.sacco_id and a.station_id=roster.station_id
            join accountant_loan_record r on r.loan_id=a.id and r.sacco_id=a.sacco_id and r.station_id=a.station_id
            join loan_borrower_directory g on g.party_id=a.borrower_party_id and g.sacco_id=a.sacco_id
                and g.group_station_id=a.station_id and g.kind='JOINT_GROUP'
            where roster.client_id=? and roster.sacco_id=? and roster.station_id=?
            order by %s limit ? offset ?
            """.formatted(GROUP_LEDGER_ROSTER,order), (row,n)->new StatementGroupLoan(
                row.getObject("id",UUID.class),row.getString("loan_number"),row.getObject("party_id",UUID.class),
                row.getString("full_name"),row.getString("product_name"),row.getString("status")),
            client,actor.getSaccoId(),actor.getStationId(),limit,offset);
    }

    public List<StatementBalance> statementBalances(AppUserPrincipal a, UUID client, LocalDate today, int limit) {
        return jdbc.query(LOANS+"""
            where a.sacco_id=? and a.station_id=? and r.sacco_id=a.sacco_id and r.station_id=a.station_id
              and a.borrower_party_id=?
            order by r.application_date,a.id limit ?
            """, (row,n) -> new StatementBalance(loan(row,n),row.getBoolean("has_ledger")),
            today,today,today,a.getSaccoId(),a.getStationId(),client,limit);
    }

    public List<Choice> statementMovementChoices(AppUserPrincipal a, UUID client, boolean products, String search, int limit, int offset, UUID selected) {
        String source = products
            ? "select a.loan_product_setting_id id,min(r.product_name) label"
            : "select a.id,coalesce(a.loan_id,a.application_number::text) label";
        String group = products ? "group by a.loan_product_setting_id" : "";
        return jdbc.query("""
            select choices.id,choices.label from (
            """+source+"""
              from loan_applications a join accountant_loan_record r on r.loan_id=a.id
                and r.sacco_id=a.sacco_id and r.station_id=a.station_id
              where a.sacco_id=? and a.station_id=? and a.borrower_party_id=?
            """+group+"""
            ) choices
            where choices.id is not null and (?::uuid is null or choices.id=?)
              and strpos(lower(choices.label),?)>0
            order by choices.label,choices.id limit ? offset ?
            """, (row,n) -> new Choice(row.getObject(1,UUID.class),row.getString(2),""),
            a.getSaccoId(),a.getStationId(),client,selected,selected,search,limit,offset);
    }
    public List<StatementTerms> statementTerms(AppUserPrincipal a,UUID client,UUID loan){return jdbc.query("""
        select coalesce((a.financial_snapshot->'recordedCharges')::text,'') charge_snapshot,a.id,a.tenor_months,coalesce(a.first_repayment_date,r.first_payment_date) first_payment_date,a.final_due_date,
        case when a.financial_snapshot->>'calculationVersion' in ('MONTHLY_MINIMUM_V1','OPEN_ENDED_V2') then 'OPEN' else coalesce(a.financial_snapshot->>'tenureUnit','MONTHS') end tenure_unit,
        coalesce((a.financial_snapshot->>'tenureValue')::integer,a.tenor_months) tenure_value,
        case when r.metadata->>'migration' is not null then a.financial_snapshot->>'migrationRateBasis'
             when a.financial_snapshot->>'loanMode'='CUSTOM' then case when a.financial_snapshot->>'interestEntry'='AMOUNT' then 'AMOUNT' else coalesce(a.financial_snapshot->>'interestBasis','WHOLE_LOAN') end else 'ANNUAL' end rate_basis,
        (a.financial_snapshot::jsonb->>'interestRate')::numeric rate,
        case when a.financial_snapshot->>'loanMode'='CUSTOM' and a.financial_snapshot->>'interestEntry'='AMOUNT'
            then (a.financial_snapshot->>'interestAmount')::numeric end fixed_interest,
        a.financial_snapshot::jsonb->>'repaymentFrequency' frequency,
        (a.financial_snapshot::jsonb->>'numberOfPayments')::integer installments,
        (a.financial_snapshot::jsonb->>'periodicRepaymentAmount')::numeric installment,
        i.sacco_name,coalesce(nullif(s.address_location,''),r.station_id) branch_name,
        a.disbursement_date,mb.cutoff,ml.cutoff_principal,r.metadata->>'coverage' migration_coverage
        from accountant_loan_record r join loan_applications a on a.id=r.loan_id
        left join branch_migration_loan ml on ml.id=a.id and ml.sacco_id=r.sacco_id and ml.station_id=r.station_id
        left join branch_migration mb on mb.id=ml.batch and mb.state='POSTED'
        join registered_saccos i on i.sacco_id=r.sacco_id
        join sacco_stations s on s.sacco_id=r.sacco_id and s.station_id=r.station_id
        where a.borrower_party_id=? and r.sacco_id=? and r.station_id=? and (?::uuid is null or a.id=?)
        order by r.application_date,a.id limit 501
        """,(r,n)->new StatementTerms(r.getObject("id",UUID.class),r.getBigDecimal("rate"),r.getString("frequency"),
            r.getInt("tenor_months"),r.getInt("installments"),r.getObject("first_payment_date",LocalDate.class),
            r.getBigDecimal("installment"),r.getString("sacco_name"),r.getString("branch_name"),r.getString("rate_basis"),r.getString("tenure_unit"),r.getInt("tenure_value"),r.getObject("final_due_date",LocalDate.class),r.getString("charge_snapshot"),r.getBigDecimal("fixed_interest"),
            r.getDate("cutoff")==null?null:new MigrationTerms(r.getObject("disbursement_date",LocalDate.class),r.getObject("cutoff",LocalDate.class),
                r.getBigDecimal("cutoff_principal"),r.getString("migration_coverage"))),client,a.getSaccoId(),a.getStationId(),loan,loan);}
    public List<Choice> products(AppUserPrincipal a,String search,int page,boolean topUp){return jdbc.query("""
        select id,coalesce(product_name,loan_type) label,coalesce(tenure_unit,'MONTHS') tenure_unit,minimum_amount,maximum_amount,monthly_minimum,
             case tenure_unit when 'WEEKS' then 'WEEKLY' when 'BIWEEKS' then 'BIWEEKLY' else repayment_frequency end repayment_frequency,
        coalesce(min_tenure,case when min_repayment_months>0 then min_repayment_months else 1 end) minimum_tenure,
        coalesce(max_tenure,max_repayment_months,600) maximum_tenure from loan_product_settings where sacco_id=? and active and not custom_recording_configuration
        and coalesce(product_status,'ACTIVE')='ACTIVE' and (not ? or top_up_allowed) and strpos(lower(coalesce(product_name,loan_type)),?)>0
        order by coalesce(display_order,2147483647),id limit 26 offset ?
        """,(r,n)->new Choice(r.getObject("id",UUID.class),r.getString("label"),"",r.getString("tenure_unit"),r.getString("minimum_amount"),r.getString("maximum_amount"),r.getInt("minimum_tenure"),r.getInt("maximum_tenure"),r.getBoolean("monthly_minimum"),r.getString("repayment_frequency")),a.getSaccoId(),topUp,search.toLowerCase(Locale.ROOT),page*25);}
    public List<Choice> filterProducts(AppUserPrincipal a,String search,int page){return jdbc.query("""
        select id,coalesce(product_name,loan_type) label from loan_product_settings where sacco_id=?
        and strpos(lower(coalesce(product_name,loan_type)),?)>0
        order by coalesce(display_order,2147483647),id limit 26 offset ?
        """,(r,n)->new Choice(r.getObject("id",UUID.class),r.getString("label"),""),a.getSaccoId(),search.toLowerCase(Locale.ROOT),page*25);}

    public Optional<Choice> filterProduct(AppUserPrincipal a,UUID id){return jdbc.query("""
        select id,coalesce(product_name,loan_type) label,coalesce(tenure_unit,'MONTHS') tenure_unit,minimum_amount,maximum_amount,monthly_minimum,
             case tenure_unit when 'WEEKS' then 'WEEKLY' when 'BIWEEKS' then 'BIWEEKLY' else repayment_frequency end repayment_frequency,
        coalesce(min_tenure,case when min_repayment_months>0 then min_repayment_months else 1 end) minimum_tenure,
        coalesce(max_tenure,max_repayment_months,600) maximum_tenure from loan_product_settings where sacco_id=? and id=? and not custom_recording_configuration
        """,(r,n)->new Choice(r.getObject("id",UUID.class),r.getString("label"),"",r.getString("tenure_unit"),r.getString("minimum_amount"),r.getString("maximum_amount"),r.getInt("minimum_tenure"),r.getInt("maximum_tenure"),r.getBoolean("monthly_minimum"),r.getString("repayment_frequency")),a.getSaccoId(),id).stream().findFirst();}
    public List<Choice> accounts(AppUserPrincipal a,String purpose,String search,int page){return jdbc.query("""
        select id,code||' - '||name label,purpose from gl_account where sacco_id=? and active and
        ((? in ('FUNDING_MONEY','MONEY') and gl_loan_disbursement_account(id,sacco_id))
        or (?='FEE_MONEY' and type='ASSET' and kind='POSTING' and purpose in ('CASH','BANK'))
        or (?='PRINCIPAL' and kind in ('POSTING','CONTROL'))
        or (?='INTEREST' and kind in ('POSTING','CONTROL'))
        or (?='PAYOFF_MONEY' and type='ASSET' and kind='POSTING' and purpose in ('CASH','BANK','MOBILE_MONEY'))
        or (?='PAYOFF_PAYABLE' and type='LIABILITY' and kind='POSTING' and purpose='PAYABLE'))
        and strpos(lower(code||' '||name),?)>0 order by code,id limit 26 offset ?
        """,(r,n)->new Choice(r.getObject("id",UUID.class),r.getString("label"),r.getString("purpose")),a.getSaccoId(),purpose,purpose,purpose,purpose,purpose,purpose,search.toLowerCase(Locale.ROOT),page*25);}
    public Choice account(AppUserPrincipal a,UUID id,String category){
        return account(a,id,category,true);
    }
    public Choice account(AppUserPrincipal a,UUID id,String category,boolean lock){
        var rows=jdbc.queryForList("select code,name,purpose,kind,type,case when ? in ('FUNDING_MONEY','MONEY') then gl_loan_disbursement_account(id,sacco_id) else false end money_eligible from gl_account where sacco_id=? and id=? and active"+(lock?" for share":""),category,a.getSaccoId(),id);
        if(rows.isEmpty())throw new IllegalArgumentException("recording.error.account");var r=rows.getFirst();String purpose=(String)r.get("purpose");
        boolean valid=switch(category){case "FUNDING_MONEY","MONEY"->Boolean.TRUE.equals(r.get("money_eligible"));
            case "PRINCIPAL","INTEREST"->Set.of("POSTING","CONTROL").contains(r.get("kind"));
            case "PAYOFF_MONEY"->"ASSET".equals(r.get("type")) && "POSTING".equals(r.get("kind")) && Set.of("CASH","BANK","MOBILE_MONEY").contains(purpose);
            case "PAYOFF_PAYABLE"->"LIABILITY".equals(r.get("type")) && "POSTING".equals(r.get("kind")) && "PAYABLE".equals(purpose);
            default->false;};
        if(!valid)throw new IllegalArgumentException("recording.error.account");return new Choice(id,r.get("code")+" - "+r.get("name"),purpose);
    }
    public Optional<Posting> postRequest(AppUserPrincipal a,UUID key,String hash){
        var row=jdbc.queryForList("select id,payload_hash,actor_id from accountant_loan_post where sacco_id=? and station_id=? and request_key=?",a.getSaccoId(),a.getStationId(),key);
        if(row.isEmpty())return Optional.empty();var r=row.getFirst();if(!hash.equals(r.get("payload_hash")) || !a.getMemberId().equals(r.get("actor_id")))throw new IllegalArgumentException("recording.error.retry");
        return Optional.of(posting(a,(UUID)r.get("id")));
    }
    public void ticket(AppUserPrincipal a,UUID id,String kind,PostForm f,String hash,UUID journal,UUID reverses,Choice money,Choice principal,Choice interest,OffsetDateTime now){
        jdbc.update("""
            insert into accountant_loan_post(id,loan_id,sacco_id,station_id,kind,state,request_key,payload_hash,effective_date,reference,amount,
            money_account_id,principal_account_id,interest_account_id,money_account_name,principal_account_name,interest_account_name,evidence,notes,actor_id,recorded_at,journal_id,reverses_id)
            values(?,?,?,?,?,'POSTING',?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,id,f.getLoanId(),a.getSaccoId(),a.getStationId(),kind,f.getRequestKey(),hash,f.getEffectiveDate(),f.getReference().strip(),f.getAmount(),
            money.id(),principal.id(),interest==null?null:interest.id(),money.label(),principal.label(),interest==null?"":interest.label(),f.getEvidence().strip(),f.getNotes().strip(),a.getMemberId(),now,journal,reverses);
    }
    public void finish(UUID id,UUID transaction,BigDecimal principal,BigDecimal interest,BigDecimal balance){finish(id,transaction,principal,interest,balance,BigDecimal.ZERO);}
    public void finish(UUID id,UUID transaction,BigDecimal principal,BigDecimal interest,BigDecimal balance,BigDecimal charges){jdbc.update("update accountant_loan_post set transaction_id=?,principal_amount=?,interest_amount=?,principal_balance=?,charge_amount=?,state='POSTED' where id=? and state='POSTING'",transaction,principal,interest,balance,charges,id);}
    public Posting posting(AppUserPrincipal a,UUID id){return posting(a,id,"reference");}
    public Posting displayedPosting(AppUserPrincipal a,UUID id){return posting(a,id,"display_reference");}
    private Posting posting(AppUserPrincipal a,UUID id,String referenceColumn){
        return jdbc.query(POSTS+" where p.id=? and p.sacco_id=? and p.station_id=?",
            (r,n)->posting(r,referenceColumn),id,a.getSaccoId(),a.getStationId()).stream().findFirst()
            .orElseThrow(()->new org.springframework.security.access.AccessDeniedException("Posting unavailable"));
    }
    public Optional<Posting> loanOpening(AppUserPrincipal a,UUID loan){return jdbc.query(POSTS+" where p.loan_id=? and p.sacco_id=? and p.station_id=? and p.kind='DISBURSEMENT' and p.state='POSTED' order by p.recorded_at,p.id limit 1",(org.springframework.jdbc.core.RowMapper<Posting>) this::posting,loan,a.getSaccoId(),a.getStationId()).stream().findFirst();}
    public List<Posting> loanPosts(AppUserPrincipal a,UUID loan,int limit,int offset){return jdbc.query(POSTS+" where p.loan_id=? and p.sacco_id=? and p.station_id=? and p.state='POSTED' order by "+historyOrder()+" limit ? offset ?",(org.springframework.jdbc.core.RowMapper<Posting>) this::posting,loan,a.getSaccoId(),a.getStationId(),limit,offset);}
    private static final String POSTED_LOAN_MOVEMENTS = """
            with scoped_ledger as (
                select loan_application_id,sacco_id,station_id from loan_ledgers
                where loan_application_id=:loan and sacco_id=:institution and station_id=:branch
            ), contract as (
                select sum(i.interest)-coalesce((select sum((s->>'interest')::numeric-(s->>'unpaidInterest')::numeric)
                    from branch_migration_loan o join branch_migration m on m.id=o.batch
                    cross join lateral jsonb_array_elements(m.draft->'loans') c
                    cross join lateral jsonb_array_elements(c->'instalments') s
                    where o.id=:loan and o.sacco_id=:institution and o.station_id=:branch and (c->>'row')::int=o.source_row),0)
                    as opening_interest from scoped_ledger l
                join loan_ledger_installments i on i.loan_application_id=l.loan_application_id
            ), interest_movements as (
                select t.id as transaction_id,t.sequence,
                    (case when t.kind in ('PAYMENT','SETTLEMENT','PAYOFF') then 1 else -1 end)
                      *(t.interest_amount-t.interest_returned+t.future_interest_excluded+coalesce(u.excluded_interest,0)) as reduction
                from scoped_ledger l join loan_repayment_transactions t on t.loan_application_id=l.loan_application_id
                    and t.sacco_id=l.sacco_id and t.station_id=l.station_id
                left join accountant_loan_topup u on u.transaction_id=t.id and u.source_id=t.loan_application_id
                    and u.sacco_id=t.sacco_id and u.station_id=t.station_id
                union all
                select null::uuid,w.sequence,case when w.kind='WAIVER' then w.amount else -w.amount end
                from scoped_ledger l join loan_interest_waiver w on w.loan_id=l.loan_application_id
                    and w.sacco_id=l.sacco_id and w.station_id=l.station_id
            ), running as (
                select transaction_id,sequence,sum(reduction) over (order by sequence rows unbounded preceding) as interest_reduced
                from interest_movements
            ), posted as (
            select p.*, coalesce(b.sequence,case when p.kind='IMPORTED_RECEIPT' then
                (select v.source_row from branch_migration_receipt h join branch_migration_voucher v on v.id=h.voucher_id
                 where h.id=p.id) end) as movement_sequence, balance.outstanding_interest
            from (
            """+STATEMENT_POSTS+"""
                where p.loan_id=:loan and p.sacco_id=:institution and p.station_id=:branch and p.state='POSTED'
                    and a.sacco_id=p.sacco_id and a.station_id=p.station_id
            ) p cross join contract c left join running b on b.transaction_id=p.transaction_id
            cross join lateral (
                select case
                    when exists(select from loan_ledgers l where l.loan_application_id=p.loan_id and l.monthly_principal_minimum is not null)
                      then (select sum(interest-interest_paid-excluded) from loan_monthly_minimum_cycles(p.loan_id,p.effective_date,p.recorded_at,'[]',case when p.kind='DISBURSEMENT' then 1 else b.sequence+1 end))
                    when p.kind='IMPORTED_RECEIPT' then (select h.remaining_interest from branch_migration_receipt h where h.id=p.id)
                    when c.opening_interest is null then null
                    when p.kind='DISBURSEMENT' then c.opening_interest
                    when p.kind='FUNDING_UNDO' then 0
                    when b.interest_reduced between 0 and c.opening_interest then c.opening_interest-b.interest_reduced
                end as outstanding_interest
            ) balance
            )
            """;

    public List<StatementMovement> statementPosts(AppUserPrincipal actor, UUID loan, int limit, int offset,
                                                   boolean viewReceipts, boolean viewGroups, UUID officer) {
        var parameters = new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
            .addValue("loan",loan).addValue("institution",actor.getSaccoId()).addValue("branch",actor.getStationId())
            .addValue("limit",limit).addValue("offset",offset).addValue("viewReceipts",viewReceipts)
            .addValue("viewGroups",viewGroups).addValue("officer",officer);
        return new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc).query(POSTED_LOAN_MOVEMENTS+"""
            select p.*,v.id as receipt_id from posted p
            left join branch_migration_receipt h on :viewReceipts and p.kind='IMPORTED_RECEIPT' and h.id=p.id
            left join branch_migration_document v on v.id=h.voucher_id and v.sacco_id=:institution and v.station_id=:branch
                and (not v.has_group or :viewGroups)
                and (v.client_id is null or portfolio_client_visible(v.sacco_id,v.station_id,v.client_id,:officer))
            order by p.recorded_at,case p.kind when 'CHARGE_ASSESS' then 0 when 'DISBURSEMENT' then 1 else 2 end,
                p.movement_sequence nulls last,p.id
            limit :limit offset :offset
            """,parameters,
            (row,n)->new StatementMovement(posting(row,n),row.getBigDecimal("outstanding_interest"),row.getObject("receipt_id",UUID.class)));
    }

    public List<RepaymentHistoryRow> repaymentHistory(AppUserPrincipal actor, UUID loan, int limit, int offset) {
        var columns=Map.of("date","effective_date","kind","kind","reference","display_reference","payment","cash_amount",
            "principal","principal_amount","interest","interest_amount","remainingPrincipal","principal_balance",
            "remainingInterest","outstanding_interest","remainingTotal","remaining_total");
        String order=ResourceTableSort.order("loan-repayment-history",columns,"id",
            "effective_date,recorded_at,case kind when 'CHARGE_ASSESS' then 0 when 'DISBURSEMENT' then 1 else 2 end,movement_sequence nulls last,id");
        var parameters=Map.of("loan",loan,"institution",actor.getSaccoId(),"branch",actor.getStationId(),
            "limit",limit,"offset",offset);
        return new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc).query(POSTED_LOAN_MOVEMENTS+"""
            , history_page as materialized (
            select id,effective_date,kind,display_reference,reversed_by is not null as reversed,
                loan_id as loan_application_id,transaction_id,recorded_at,movement_sequence,
                cash_amount,principal_amount,interest_amount,principal_balance,outstanding_interest,
                principal_balance+outstanding_interest as remaining_total
            from posted
            order by
            """+order+" limit :limit offset :offset) select r.*,repayment_due.principal_due,repayment_due.interest_due from history_page r "
            +LoanRepaymentReportingSql.dueBeforePayment()+" order by "+order,parameters,(row,n)->new RepaymentHistoryRow(
                row.getObject("id",UUID.class),row.getObject("effective_date",LocalDate.class),row.getString("kind"),
                row.getString("display_reference"),row.getBoolean("reversed"),row.getBigDecimal("cash_amount"),
                row.getBigDecimal("principal_amount"),row.getBigDecimal("interest_amount"),row.getBigDecimal("principal_balance"),
                row.getBigDecimal("outstanding_interest"),row.getBigDecimal("remaining_total"),row.getBigDecimal("principal_due"),
                row.getBigDecimal("interest_due")));
    }
    public List<Posting> clientPosts(AppUserPrincipal a, UUID client, MovementFilter filter, int limit, int offset) {
        return jdbc.query(STATEMENT_POSTS+"""
            where a.borrower_party_id=? and p.sacco_id=? and p.station_id=? and p.state='POSTED'
              and a.sacco_id=p.sacco_id and a.station_id=p.station_id
              and (?::date is null or p.effective_date>=?) and (?::date is null or p.effective_date<=?)
              and (?::uuid is null or a.id=?) and (?::uuid is null or a.loan_product_setting_id=?)
            order by """+" "+historyOrder()+" limit ? offset ?", this::posting,
            client,a.getSaccoId(),a.getStationId(),filter.from(),filter.from(),filter.through(),filter.through(),
            filter.loanId(),filter.loanId(),filter.productId(),filter.productId(),limit,offset);
    }
    private String historyOrder() {
        var columns=Map.of("date","p.effective_date","loan","a.loan_id","product","r.product_name","reference","display_reference","kind","p.kind","amount","cash_amount","principal","p.principal_amount","interest","p.interest_amount","balance","p.principal_balance");
        return ResourceTableSort.order("client-statement-movements",columns,"p.id",
            "p.recorded_at,case when p.kind='IMPORTED_RECEIPT' then (select v.source_row from branch_migration_receipt h join branch_migration_voucher v on v.id=h.voucher_id where h.id=p.id) end,p.id");
    }
    private String postWhere(){return """
        where p.sacco_id=? and p.station_id=? and a.sacco_id=p.sacco_id and a.station_id=p.station_id and portfolio_client_visible(a.sacco_id,a.station_id,a.borrower_party_id,?) and (p.kind=? or (?='PAYMENT' and p.kind='REVERSAL') or (?='DISBURSEMENT' and p.kind='FUNDING_UNDO')) and p.state='POSTED'
        and (?='' or strpos(lower(concat_ws(' ',coalesce(a.loan_id,a.application_number::text),m.full_name,m.member_no,(%s),
                case when %s is null then p.reference end)),?)>0)
        and (?::date is null or p.effective_date>=?::date) and (?::date is null or p.effective_date<=?::date)
        and (?='' or (case when p.reverses_id is not null then 'REVERSAL' when (exists(select 1 from accountant_loan_post x where x.reverses_id=p.id) or exists(select 1 from accountant_loan_topup x where x.reverses_id=p.id)) then 'REVERSED' else 'POSTED' end)=?)
        and (?::uuid is null or a.loan_product_setting_id=?::uuid)
        """.formatted(POST_REFERENCE,POST_ITEM_ID);}
    private Object[] postArgs(AppUserPrincipal a,String kind,Filter f,UUID officer){return new Object[]{a.getSaccoId(),a.getStationId(),officer,kind,kind,kind,f.search().toLowerCase(Locale.ROOT),f.search().toLowerCase(Locale.ROOT),f.from(),f.from(),f.through(),f.through(),f.status(),f.status(),f.productId(),f.productId()};}
    public List<Posting> posts(AppUserPrincipal a,String kind,Filter f,int limit,int offset,UUID officer){
        var args=new ArrayList<>(Arrays.asList(postArgs(a,kind,f,officer)));args.add(limit);args.add(offset);
        String order=RegisterSort.order(f.sort(),Map.of("number","a.loan_id","product","r.product_name","client","m.full_name","loanFor","loan_for","date","p.effective_date","amount","case when p.kind in ('REVERSAL','FUNDING_UNDO') then -p.amount else coalesce((select cash from accountant_loan_topup where id=p.id),p.amount-case when p.kind in ('DISBURSEMENT','FUNDING_UNDO') then coalesce((select sum(amount) from loan_charge_event where journal_id=p.journal_id and kind in ('DEDUCT','DEDUCT_UNDO')),0) else 0 end) end","reference","display_reference","status","case when p.reverses_id is not null then 'REVERSAL' when (exists(select 1 from accountant_loan_post x where x.reverses_id=p.id) or exists(select 1 from accountant_loan_topup x where x.reverses_id=p.id)) then 'REVERSED' else 'POSTED' end"),"p.id","accounting-loans-register-1");
        return jdbc.query(POSTS+postWhere()+" order by "+order+" limit ? offset ?",(org.springframework.jdbc.core.RowMapper<Posting>) this::posting,args.toArray());
    }
    public Totals totals(AppUserPrincipal a,String kind,Filter f,UUID officer){return jdbc.query( "select count(*) n,coalesce(sum(case when p.kind in ('REVERSAL','FUNDING_UNDO') then -p.amount else coalesce((select cash from accountant_loan_topup where id=p.id),p.amount-case when p.kind in ('DISBURSEMENT','FUNDING_UNDO') then coalesce((select sum(amount) from loan_charge_event where journal_id=p.journal_id and kind in ('DEDUCT','DEDUCT_UNDO')),0) else 0 end) end),0) amount,coalesce(sum(case when p.kind in ('REVERSAL','FUNDING_UNDO') then -p.principal_amount else p.principal_amount end),0) principal,coalesce(sum(case when p.kind in ('REVERSAL','FUNDING_UNDO') then -p.interest_amount else p.interest_amount end),0) interest "+POST_FROM+postWhere(),(r,n)->new Totals(r.getLong("n"),r.getBigDecimal("amount"),r.getBigDecimal("principal"),r.getBigDecimal("interest")),postArgs(a,kind,f,officer)).getFirst();}
    public Map<String,Object> clientTotals(AppUserPrincipal a,Filter f,LocalDate today,UUID officer){return jdbc.queryForMap("select count(*) loans,coalesce(sum(outstanding),0) principal,coalesce(sum(due_interest),0) interest,coalesce(sum(arrears),0) arrears,coalesce(sum(future_interest),0) future_interest,coalesce(sum(charges),0) charges from ("+LOANS+loanWhere()+") q",loanArgs(a,f,today,officer));}
    public void journal(AppUserPrincipal a,UUID journal,UUID source,PostForm f,String hash,UUID period,String kind,UUID reverses,OffsetDateTime now){
        jdbc.update("""
            insert into gl_journal(id,sacco_id,station_id,policy_version,period_id,source_type,source_reference,request_key,payload_hash,currency,state,evidence_reference,reason,effective_date,maker_id,recorded_at,reverses_id,direct_post)
            values(?,?,?,1,?,?,?,?,?,'TZS','DRAFT',?,?,?,?,?,?,true)
            """,journal,a.getSaccoId(),a.getStationId(),period,kind.startsWith("LOAN_CHARGE_")?kind:"LOAN_RECORD_"+kind,source.toString(),f.getRequestKey(),hash,f.getEvidence().strip(),f.getNotes().strip(),f.getEffectiveDate(),a.getMemberId(),now,reverses);
    }
    public void lines(AppUserPrincipal a,UUID journal,List<Object[]> amounts){var rows=new ArrayList<Object[]>();for(var line:amounts)rows.add(new Object[]{UUID.randomUUID(),journal,a.getSaccoId(),a.getStationId(),line[0],line[1],line[2]});jdbc.batchUpdate("insert into gl_journal_line(id,journal_id,sacco_id,station_id,account_id,debit,credit) values(?,?,?,?,?,?,?)",rows);}
    public void postJournal(AppUserPrincipal a,UUID journal,OffsetDateTime now){jdbc.update("insert into accounting_outbox(id,journal_id,sacco_id,station_id,event_type,created_at) values(?,?,?,?,?,?)",UUID.randomUUID(),journal,a.getSaccoId(),a.getStationId(),"LOAN_RECORD_POSTED",now);jdbc.update("update gl_journal set state='POSTED',posted_at=? where id=?",now,journal);}

    public record PayoffPosting(UUID id,UUID loan,UUID transaction,UUID journal,UUID actor,UUID reverses,UUID reversedBy,
                                LocalDate date,BigDecimal cash,BigDecimal charges,BigDecimal refund,BigDecimal returned,
                                UUID principalAccount,UUID interestAccount,UUID moneyAccount,UUID payableAccount,
                                UUID refundVoucher,LocalDate lastRefundDate,String hash) {}

    private static final String PAYOFF="""
        select p.*, t.interest_returned,
            (select x.id from loan_payoff_post x where x.reverses_id=p.id) reversed_by,
            (select r.voucher_id from loan_payoff_refund r where r.payoff_id=p.id and not exists
               (select 1 from accounting_voucher u where u.reverses_id=r.voucher_id) limit 1) refund_voucher,
            (select max(u.effective_date) from loan_payoff_refund r join accounting_voucher u on u.reverses_id=r.voucher_id
               where r.payoff_id=p.id) last_refund_date
        from loan_payoff_post p join loan_repayment_transactions t on t.id=p.transaction_id
        where p.sacco_id=? and p.station_id=?
        """;

    private PayoffPosting payoffRow(ResultSet r,int n)throws SQLException {
        return new PayoffPosting(r.getObject("id",UUID.class),r.getObject("loan_id",UUID.class),r.getObject("transaction_id",UUID.class),
            r.getObject("journal_id",UUID.class),r.getObject("actor_id",UUID.class),r.getObject("reverses_id",UUID.class),
            r.getObject("reversed_by",UUID.class),r.getObject("effective_date",LocalDate.class),r.getBigDecimal("cash"),
            r.getBigDecimal("charges"),r.getBigDecimal("refund"),r.getBigDecimal("interest_returned"),
            r.getObject("principal_account_id",UUID.class),r.getObject("interest_account_id",UUID.class),r.getObject("money_account_id",UUID.class),
            r.getObject("payable_account_id",UUID.class),r.getObject("refund_voucher",UUID.class),
            r.getObject("last_refund_date",LocalDate.class),r.getString("payload_hash"));
    }
    public Optional<PayoffPosting> payoffRequest(AppUserPrincipal a,UUID key) {
        return jdbc.query(PAYOFF+" and p.request_key=?",this::payoffRow,a.getSaccoId(),a.getStationId(),key).stream().findFirst();
    }
    public Optional<PayoffPosting> latestPayoff(AppUserPrincipal a,UUID loan) {
        return jdbc.query(PAYOFF+" and p.loan_id=? and p.reverses_id is null order by p.recorded_at desc,p.id limit 1",
            this::payoffRow,a.getSaccoId(),a.getStationId(),loan).stream().findFirst();
    }
    public PayoffPosting lockPayoff(AppUserPrincipal a,UUID loan,UUID id) {
        return jdbc.query(PAYOFF+" and p.loan_id=? and p.id=? for update of p",this::payoffRow,a.getSaccoId(),a.getStationId(),loan,id)
            .stream().findFirst().orElseThrow(() -> new org.springframework.security.access.AccessDeniedException("Payoff unavailable"));
    }
    public void insertPayoff(AppUserPrincipal a,UUID id,UUID loan,UUID movement,UUID journal,LocalDate date,UUID key,String hash,
            OffsetDateTime now,UUID reverses,UUID principal,UUID interest,UUID money,UUID payable,BigDecimal cash,BigDecimal charges,BigDecimal refund) {
        jdbc.update("""
            insert into loan_payoff_post(id,loan_id,sacco_id,station_id,transaction_id,journal_id,effective_date,request_key,payload_hash,
               actor_id,recorded_at,reverses_id,principal_account_id,interest_account_id,money_account_id,payable_account_id,cash,charges,refund)
            values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,id,loan,a.getSaccoId(),a.getStationId(),movement,journal,date,key,hash,a.getMemberId(),now,reverses,principal,interest,money,payable,cash,charges,refund);
    }
    public void payoffJournal(AppUserPrincipal a,UUID journal,UUID source,UUID key,LocalDate date,String hash,UUID period,
                             String evidence,String reason,UUID original,OffsetDateTime now) {
        jdbc.update("""
            insert into gl_journal(id,sacco_id,station_id,policy_version,period_id,source_type,source_reference,request_key,payload_hash,
                currency,state,evidence_reference,reason,effective_date,maker_id,recorded_at,reverses_id,direct_post)
            values(?,?,?,1,?,?,?,?,?,'TZS','DRAFT',?,?,?,?,?,?,true)
            """,journal,a.getSaccoId(),a.getStationId(),period,original==null?"MONTHLY_PAYOFF":"MONTHLY_PAYOFF_UNDO",source.toString(),key,
            hash,evidence,reason,date,a.getMemberId(),now,original);
    }
    public List<JournalLine> journalLines(AppUserPrincipal a,UUID journal){return jdbc.query("select g.code,g.name,z.debit,z.credit from gl_journal_line z join gl_account g on g.id=z.account_id where z.journal_id=? and z.sacco_id=? and z.station_id=? order by z.debit desc,z.id limit 10",(r,n)->new JournalLine(r.getString(1),r.getString(2),r.getBigDecimal(3),r.getBigDecimal(4)),journal,a.getSaccoId(),a.getStationId());}
    public List<Object[]> reversedLines(UUID journal){return jdbc.query("select account_id,credit,debit from loan_base_journal_line where journal_id=? order by account_id",(r,n)->new Object[]{r.getObject(1,UUID.class),r.getBigDecimal(2),r.getBigDecimal(3)},journal);}
    public UUID postingInterestAccount(UUID id){return jdbc.queryForObject("select interest_account_id from accountant_loan_post where id=?",UUID.class,id);}
    public UUID principalAccount(UUID loan){return jdbc.queryForObject("""
        select principal_account_id from accountant_loan_post where loan_id=? and kind='DISBURSEMENT'
        union all select principal_account from branch_migration_loan where id=? and branch_migration_origin(id,sacco_id,station_id)
        """,UUID.class,loan,loan);}
    private LoanRow loan(ResultSet r,int n)throws SQLException{return new LoanRow(r.getObject("id",UUID.class),r.getString("loan_id"),r.getObject("client_id",UUID.class),r.getString("full_name"),r.getString("member_no"),r.getString("product_name"),r.getObject("application_date",LocalDate.class),r.getBigDecimal("requested_principal"),r.getBigDecimal("amount"),r.getString("status"),r.getBigDecimal("outstanding"),r.getBigDecimal("due_interest"),r.getBigDecimal("arrears"),r.getBigDecimal("future_interest"),r.getBigDecimal("principal_paid"),r.getBigDecimal("interest_paid"),r.getBoolean("topup_eligible"),r.getBigDecimal("charges"),r.getBoolean("cancel_eligible"),r.getString("loan_for"),r.getString("review_group"),r.getBigDecimal("accrued_interest"),r.getBigDecimal("penalties"));}
    private Posting posting(ResultSet r,int n)throws SQLException{return posting(r,"display_reference");}
    private Posting posting(ResultSet r,String referenceColumn)throws SQLException{
        String notes=r.getString("notes");
        if("display_reference".equals(referenceColumn) && r.getString("source_type")!=null)
            notes=PostingDescription.resolveWithActivity(r.getString("source_type"),r.getString("source_reference"),r.getString("voucher_number"),
                r.getString("activity_name"),r.getString("activity_name_sw"),r.getString("display_notes"));
        return new Posting(r.getObject("id",UUID.class),r.getObject("loan_id",UUID.class),r.getString("loan_number"),r.getString("full_name"),r.getString("member_no"),r.getString("kind"),r.getObject("effective_date",LocalDate.class),r.getString(referenceColumn),r.getBigDecimal("cash_amount"),r.getBigDecimal("principal_amount"),r.getBigDecimal("interest_amount"),r.getString("money_account_name"),r.getString("principal_account_name"),r.getString("interest_account_name"),r.getString("evidence"),notes,r.getObject("actor_id",UUID.class),r.getString("actor_name"),r.getObject("recorded_at",OffsetDateTime.class),r.getObject("journal_id",UUID.class),r.getObject("transaction_id",UUID.class),r.getObject("reverses_id",UUID.class),r.getObject("reversed_by",UUID.class),r.getBigDecimal("principal_balance"),r.getString("product_name"),r.getString("loan_for"),r.getBigDecimal("penalties"));}

    public boolean recorded(AppUserPrincipal actor,UUID loan) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from accountant_loan_record where loan_id=? and sacco_id=? and station_id=?)",Boolean.class,loan,actor.getSaccoId(),actor.getStationId()));
    }
    public boolean availableTeller(AppUserPrincipal actor,List<UUID> ids) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from members where id=any(string_to_array(?,',')::uuid[]) and sacco_id=? and station_id=? and status='ACTIVE' and coalesce(staff_access_status,'ACTIVE')='ACTIVE')",Boolean.class,ids.stream().map(UUID::toString).collect(java.util.stream.Collectors.joining(",")),actor.getSaccoId(),actor.getStationId()));
    }

    public TopUpQuote topUpQuote(AppUserPrincipal a,UUID source,LocalDate date,boolean requireEnabledProduct) {
        return jdbc.query("""
            select l.loan_application_id,l.loan_id,l.applicant_member_id,m.full_name,l.principal-l.principal_paid principal,l.next_sequence,
              coalesce(sum(loan_interest_due(i.id,?)),0) interest,
              coalesce(sum(greatest(0,i.interest-i.interest_paid-i.interest_excluded-i.interest_waived-loan_interest_due(i.id,?))),0) excluded,
              coalesce(bool_and(product.top_up_allowed and not product.custom_recording_configuration),false) allows_top_up
            from accountant_loan_record r join loan_applications b on b.id=r.loan_id
            left join loan_product_settings product on product.id=b.loan_product_setting_id and product.sacco_id=b.sacco_id
            join loan_ledgers l on l.loan_application_id=b.id join members m on m.id=b.applicant_member_id
            join loan_ledger_installments i on i.loan_application_id=b.id
            join accountant_loan_post p on p.loan_id=b.id and p.kind='DISBURSEMENT' and p.state='POSTED'
            join gl_journal j on j.id=p.journal_id and j.state='POSTED'
            join loan_adjustment_balance ab on ab.loan_id=b.id
            where b.id=? and r.sacco_id=? and r.station_id=? and b.sacco_id=r.sacco_id and b.station_id=r.station_id
             and l.sacco_id=r.sacco_id and l.station_id=r.station_id and b.status='DISBURSED'
             and l.disbursement_date<=? and (l.last_payment_date is null or l.last_payment_date<=?)
             and ab.allowance=0 and ab.written_off=0 and (ab.last_date is null or ab.last_date<=?)
             and (coalesce((b.policy_snapshot->>'applicationFee')::numeric,0)=0 or exists(select 1 from loan_charge_contract where loan_id=b.id))
            group by l.loan_application_id,m.full_name
            """,(r,n)->{
                if(requireEnabledProduct && !r.getBoolean("allows_top_up"))
                    throw new IllegalArgumentException("recording.error.topUpSourceProduct");
                return new TopUpQuote(source,r.getString("loan_id"),r.getObject("applicant_member_id",UUID.class),r.getString("full_name"),date,
                    r.getBigDecimal("principal"),r.getBigDecimal("interest"),r.getBigDecimal("excluded"),r.getLong("next_sequence"));
            },
            date,date,source,a.getSaccoId(),a.getStationId(),date,date,date).stream().findFirst().orElseThrow(()->new IllegalArgumentException("recording.error.topUpUnavailable"));
    }
    public boolean topUpEnabled(String institution){return !Boolean.FALSE.equals(jdbc.query("select loan_top_up_enabled from sacco_settings where sacco_id=?",(r,n)->r.getBoolean(1),institution).stream().findFirst().orElse(true));}
    public boolean pendingTopUp(UUID source,UUID excluded){return Boolean.TRUE.equals(jdbc.queryForObject("""
        select exists(select 1 from loan_applications where top_up_source_loan_id=? and (?::uuid is null or id<>?)
        and status not in ('WITHDRAWN','MANAGER_REJECTED','LOAN_OFFICER_REJECTED','CHAIRPERSON_REJECTED','BOARD_REJECTED','CREDIT_COMMITTEE_REJECTED','ACCOUNTANT_REJECTED','REJECTED','DISBURSEMENT_REVERSED','PAID'))
        """,Boolean.class,source,excluded,excluded));}
    public void lockTopUpPair(AppUserPrincipal a,UUID source,UUID loan){
        var ids=List.of(source,loan).stream().sorted().toList();
        if(lockReceiptLoans(a,ids,null).size()!=2)throw new org.springframework.security.access.AccessDeniedException("Loan unavailable");
        jdbc.queryForList("select loan_application_id from loan_ledgers where loan_application_id in (?,?) order by loan_application_id for update",ids.get(0),ids.get(1));
    }
    public Optional<UUID> topUpSource(AppUserPrincipal a,UUID loan){return jdbc.query("select a.top_up_source_loan_id from accountant_loan_record r join loan_applications a on a.id=r.loan_id where r.loan_id=? and r.sacco_id=? and r.station_id=? and a.top_up_source_loan_id is not null",(r,n)->r.getObject(1,UUID.class),loan,a.getSaccoId(),a.getStationId()).stream().findFirst();}
    public Optional<TopUpPosting> topUp(AppUserPrincipal a,UUID loan){return topUpRows(a,"t.loan_id=? and t.reverses_id is null",loan).stream().findFirst();}
    public Optional<TopUpPosting> sourceTopUp(AppUserPrincipal a,UUID loan){return topUpRows(a,"t.source_id=? and t.reverses_id is null and not exists(select 1 from accountant_loan_topup z where z.reverses_id=t.id)",loan).stream().findFirst();}
    public Optional<TopUpPosting> transactionTopUp(AppUserPrincipal a,UUID transaction){return topUpRows(a,"t.id=(select coalesce(e.reverses_id,e.id) from accountant_loan_topup e where e.transaction_id=?)",transaction).stream().findFirst();}
    public Optional<TopUpPosting> topUpRequest(AppUserPrincipal a,UUID key,String hash){
        var rows=jdbc.queryForList("select loan_id,payload_hash,actor_id from accountant_loan_topup where sacco_id=? and station_id=? and request_key=?",a.getSaccoId(),a.getStationId(),key);
        if(rows.isEmpty())return Optional.empty();var r=rows.getFirst();if(!hash.equals(r.get("payload_hash")) || !a.getMemberId().equals(r.get("actor_id")))throw new IllegalArgumentException("recording.error.retry");
        return topUpRows(a,"t.request_key=?",key).stream().findFirst();
    }
    private List<TopUpPosting> topUpRows(AppUserPrincipal a,String condition,UUID id){return jdbc.query("""
        select t.*,n.loan_id new_number,o.loan_id source_number,(select z.id from accountant_loan_topup z where z.reverses_id=t.id) reversed_by
        from accountant_loan_topup t join loan_applications n on n.id=t.loan_id join loan_applications o on o.id=t.source_id
        where t.sacco_id=? and t.station_id=? and
        """+condition+" order by t.recorded_at,t.id limit 1",(r,n)->new TopUpPosting(r.getObject("id",UUID.class),r.getObject("loan_id",UUID.class),r.getObject("source_id",UUID.class),r.getString("new_number"),r.getString("source_number"),r.getObject("effective_date",LocalDate.class),r.getBigDecimal("principal"),r.getBigDecimal("interest"),r.getBigDecimal("excluded_interest"),r.getBigDecimal("cash"),r.getObject("journal_id",UUID.class),r.getObject("transaction_id",UUID.class),r.getObject("reverses_id",UUID.class),r.getObject("reversed_by",UUID.class),r.getObject("actor_id",UUID.class),r.getString("evidence"),r.getString("reason"),r.getBigDecimal("settled_charges"),r.getBigDecimal("deducted_charges")),a.getSaccoId(),a.getStationId(),id);}
    public void insertTopUp(AppUserPrincipal a,UUID id,UUID source,UUID posting,UUID transaction,UUID journal,PostForm f,String hash,TopUpQuote q,UUID reverses,OffsetDateTime now){
        insertTopUp(a,id,source,posting,transaction,journal,f,hash,q,reverses,now,new BigDecimal("0.00"));
    }
    public void insertTopUp(AppUserPrincipal a,UUID id,UUID source,UUID posting,UUID transaction,UUID journal,PostForm f,String hash,TopUpQuote q,UUID reverses,OffsetDateTime now,BigDecimal deductions){
        jdbc.update("""
            insert into accountant_loan_topup(id,loan_id,source_id,posting_id,sacco_id,station_id,request_key,payload_hash,effective_date,
             principal,interest,excluded_interest,cash,source_sequence,transaction_id,journal_id,reverses_id,actor_id,evidence,reason,recorded_at,settled_charges,deducted_charges)
            values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,id,f.getLoanId(),source,posting,a.getSaccoId(),a.getStationId(),f.getRequestKey(),hash,f.getEffectiveDate(),q.principal(),q.interest(),q.excludedInterest(),f.getAmount().subtract(q.total()).subtract(deductions),q.sequence(),transaction,journal,reverses,a.getMemberId(),f.getEvidence(),f.getNotes(),now,q.charges(),deductions);
    }
    public void topUpJournal(AppUserPrincipal a,UUID id,UUID journal,PostForm f,String hash,UUID period,UUID reverses,OffsetDateTime now){
        jdbc.update("""
            insert into gl_journal(id,sacco_id,station_id,policy_version,period_id,source_type,source_reference,request_key,payload_hash,currency,state,evidence_reference,reason,effective_date,maker_id,recorded_at,reverses_id,direct_post)
            values(?,?,?,1,?,?,?,?,?,'TZS','DRAFT',?,?,?,?,?,?,true)
            """,journal,a.getSaccoId(),a.getStationId(),period,reverses==null?"LOAN_TOPUP":"LOAN_TOPUP_UNDO",id.toString(),f.getRequestKey(),hash,f.getEvidence(),f.getNotes(),f.getEffectiveDate(),a.getMemberId(),now,reverses);
    }
    public long topUpCorrectionSequence(AppUserPrincipal a,TopUpPosting original){
        var rows=jdbc.queryForList("""
            select s.next_sequence from loan_ledgers s join loan_ledgers n on n.loan_application_id=?
            join loan_repayment_transactions t on t.id=?
            join loan_applications l on l.id=n.loan_application_id
            where s.loan_application_id=? and s.sacco_id=? and s.station_id=? and s.next_sequence=t.sequence+1
             and n.next_sequence=1 and n.principal_paid=0 and n.interest_paid=0 and l.status='DISBURSED'
             and not exists(select 1 from loan_adjustment_request where loan_id in (?,?))
            """,original.loanId(),original.transactionId(),original.sourceId(),a.getSaccoId(),a.getStationId(),original.loanId(),original.sourceId());
        if(rows.isEmpty() || pendingTopUp(original.loanId(),null))throw new IllegalArgumentException("recording.error.topUpDependencies");
        return ((Number)rows.getFirst().get("next_sequence")).longValue();
    }
}
