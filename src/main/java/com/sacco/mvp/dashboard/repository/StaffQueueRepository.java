package com.sacco.mvp.dashboard.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Repository;
import java.time.LocalDate;
import java.sql.Types;
import java.util.*;

@Repository @RequiredArgsConstructor
public class StaffQueueRepository {
    private final NamedParameterJdbcTemplate jdbc;
    public record Count(String station,String task,String reviewGroup,long total,long mine,LocalDate oldest,LocalDate personalOldest) {}

    public List<String> branches(String org) {
        // Keep only the open branch identifiers. A single page can omit the assigned branch.
        var ids = new ArrayList<String>();
        var args = new MapSqlParameterSource("org", org).addValue("after", null, Types.VARCHAR);
        while (true) {
            var page = jdbc.queryForList("""
                select station_id from sacco_stations
                where sacco_id=:org and active and access_status='ACTIVE'
                  and (:after is null or station_id>:after)
                order by station_id limit 500
                """, args, String.class);
            ids.addAll(page);
            if (page.size() < 500) return List.copyOf(ids);
            args.addValue("after", page.getLast());
        }
    }

    // Only authorized projections participate. Each record appears in one current
    // stage. Eligibility is evaluated only in the signed-in branch.
    public boolean open(String org,String branch){
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from sacco_stations where sacco_id=:org and station_id=:branch
              and active and access_status='ACTIVE')
            """,Map.of("org",org,"branch",branch),Boolean.class));
    }

    public List<Count> read(Set<Source> sources,Map<String,Object> parameters) {
        if(sources.isEmpty())return List.of();
        var args=new MapSqlParameterSource(parameters);
        args.registerSqlType("officer",Types.OTHER);
        String union=String.join(" union all ",sources.stream().map(s->s.sql).toList());
        return jdbc.query("""
            with scope as (select station_id from sacco_stations where sacco_id=:org and active
              and access_status='ACTIVE' and (:all or station_id=:branch)),
            tasks(station,task,review_group,since,eligible) as (
            """+union+"""
            )
            select station,task,review_group,count(*),count(*) filter(where eligible and :home),
              min(since),min(since) filter(where eligible and :home)
            from tasks group by station,task,review_group order by station,task,review_group
            """,args,(r,n)->new Count(r.getString(1),r.getString(2),r.getString(3),r.getLong(4),r.getLong(5),
                r.getObject(6,LocalDate.class),r.getObject(7,LocalDate.class)));
    }

    public enum Source {
        PROFILES("""
            select c.station_id,'profiles',null,(c.recorded_at at time zone :zone)::date,
              :canEditClient and c.actor_id=:user
            from client_onboarding_current c join scope s on s.station_id=c.station_id
            join members m on m.id=c.client_id and m.sacco_id=c.sacco_id and m.station_id=c.station_id
            where c.sacco_id=:org and c.state='DRAFT' and (m.is_member or (m.is_member is null and m.position='MEMBER'))
              and portfolio_client_visible(c.sacco_id,c.station_id,c.client_id,:officer)
            """),
        DRAFTS("""
            select l.station_id,'drafts',null,(latest.recorded_at at time zone :zone)::date,
              :canRecord and latest.actor_id=:user
            from loan_applications l join scope s on s.station_id=l.station_id
            join lateral (select c.actor_id,c.recorded_at from client_application_command c
              where c.application_id=l.id and c.sacco_id=l.sacco_id and c.station_id=l.station_id
              order by c.version desc limit 1) latest on true
            where l.sacco_id=:org and l.status='DRAFT'
              and portfolio_client_visible(l.sacco_id,l.station_id,l.borrower_party_id,:officer)
            """),
        ADJUSTMENTS("""
            select q.station_id,'adjustments',null,(q.recorded_at at time zone :zone)::date,
              :adjust and q.actor_id<>:user and (f.loan_id is null or case
                when q.kind in ('WRITE_BACK','DISBURSEMENT_REVERSAL') then :groupReverse else :groupPost end)
              and not exists(select 1 from workflow_reviewer_assignment x join workflow_reviewer_rule r on r.id=x.rule_id
                where x.sacco_id=q.sacco_id and x.workflow=q.kind and x.request_id=q.id and
                  (x.maker=:user or not exists(select 1 from members m where m.id=:user and m.sacco_id=q.sacco_id
                    and (r.station_id is null or r.station_id=m.station_id) and (r.staff_id=m.id or r.group_name=m.position
                      or exists(select 1 from member_staff_roles g where g.member_id=m.id and g.role_name=r.group_name)))))
            from loan_adjustment_request q join scope s on s.station_id=q.station_id
            join loan_applications l on l.sacco_id=q.sacco_id and l.station_id=q.station_id and l.id=q.loan_id
            left join lending_group_shared_facility f on f.loan_id=l.id
            where q.sacco_id=:org and (:groupView or f.loan_id is null)
              and not exists(select 1 from loan_adjustment_decision d where d.request_id=q.id)
            """),
        REVIEW("""
            select l.station_id,'loans',step.value->>'group',
              (coalesce((select max(d.recorded_at) from loan_group_decision d where d.request_id=request.id
                  and d.step<step.n-1),request.recorded_at) at time zone :zone)::date,
              eligibility.mine
            from loan_applications l join scope s on s.station_id=l.station_id
            join loan_borrower_directory b on b.party_id=l.borrower_party_id and b.sacco_id=l.sacco_id
            left join accountant_loan_record recorded on recorded.loan_id=l.id and recorded.sacco_id=l.sacco_id and recorded.station_id=l.station_id
            join lateral(select * from loan_group_request r where r.loan_id=l.id and r.sacco_id=l.sacco_id
                and r.station_id=l.station_id order by r.round desc limit 1) request on true
            join loan_group_rule rule on rule.id=request.rule_id and rule.sacco_id=l.sacco_id and rule.station_id=l.station_id
            join lateral (
              select v.value,v.n from jsonb_array_elements(rule.steps) with ordinality v(value,n)
              where (select count(*) from loan_group_decision d where d.request_id=request.id and d.step=v.n-1
                and d.decision=loan_stage_completion(v.value)) < (v.value->>'approvals')::int order by v.n limit 1
            ) step on true
            cross join lateral (select :home and step.value->>'group' in (:groups)
                  and case when loan_stage_completion(step.value)='VERIFY' then :verify else :approve end
                  and l.applicant_member_id is distinct from :user and recorded.actor_id is distinct from :user
                  and request.maker_id<>:user and not loan_group_related(l.id,:user)
                  and not exists(select 1 from loan_group_decision d where d.request_id=request.id and d.actor_id=:user) mine) eligibility
            where l.sacco_id=:org and l.status='SUBMITTED' and request.terms_hash=loan_group_terms(l)
              and not retired_group_application(l.id)
              and (:groupView or not exists(select 1 from member_group_loan g where g.loan_id=l.id))
              and not exists(select 1 from loan_group_decision d where d.request_id=request.id and d.decision in ('RETURN','REJECT'))
              and (portfolio_client_visible(l.sacco_id,l.station_id,l.borrower_party_id,:officer) or eligibility.mine)
            """),
        FUNDING("""
            select l.station_id,'funding',null,
              (coalesce((select max(d.recorded_at) from loan_group_request rq join loan_group_decision d on d.request_id=rq.id
                 where rq.loan_id=l.id),o.recorded_at) at time zone :zone)::date,
              :fund and l.applicant_member_id is distinct from :user and (l.applicant_member_id is not null or :groupExecute)
              and (not exists(select 1 from jsonb_each_text(coalesce(l.financial_snapshot->'chargeCollection','{}'::jsonb)) fee
                where fee.value='UPFRONT') or loan_upfront_fees_paid(l.id)) and
              case when l.policy_snapshot->>'recordingWorkflowVersion'='DIRECT_FUNDING_V1' then r.funder_group in (:roles)
                else loan_workflow_payout_allowed(l.id,:user) and (
                  l.policy_snapshot->>'recordingWorkflowVersion'='GROUP_REVIEW_V1'
                  or l.policy_snapshot->'disbursementOfficerIds' @> jsonb_build_array(cast(:actorText as text))
                  or (l.financial_snapshot->>'loanMode' is distinct from 'CUSTOM' and
                      jsonb_typeof(l.policy_snapshot->'disbursementOfficerIds') is distinct from 'array')) end
            from loan_applications l join scope s on s.station_id=l.station_id
            join accountant_loan_record o on o.loan_id=l.id and o.sacco_id=l.sacco_id and o.station_id=l.station_id
            left join loan_direct_funding_request q on q.loan_id=l.id and q.sacco_id=l.sacco_id and q.station_id=l.station_id
            left join loan_direct_funding_rule r on r.id=q.rule_id left join member_group_loan g on g.loan_id=l.id
            where l.sacco_id=:org and l.status='READY_FOR_DISBURSEMENT' and not retired_group_application(l.id)
              and (g.loan_id is null or (g.line_no=1 and :groupView))
            """),
        VOUCHERS("""
            select w.station_id,k.task,null,(w.updated_at at time zone :zone)::date,
              case k.task when 'vouchers' then w.owner_id<>:user and w.stage<jsonb_array_length(w.stages)
                and w.stages->w.stage->>'claim' in (:claims)
                and (w.stages->w.stage->>'role' in (:roles) or (w.stages->w.stage->>'role' is null
                  and (w.stages->w.stage->>'memberId' is null or w.stages->w.stage->>'memberId'=:actorText)))
                and not exists(select 1 from voucher_workflow_history h where h.workflow_id=w.id and h.round=w.round
                  and h.actor_id=:user and h.action='APPROVE')
              when 'posting' then w.owner_id=:user and w.type in (:createTypes) and (w.scope='SINGLE' or :post)
              else w.owner_id=:user and :edit end
            from voucher_workflow w join scope s on s.station_id=w.station_id
            cross join lateral (select case when w.approval='INITIATED' then 'vouchers'
              when w.validation='ERROR' then 'errors'
              when w.validation='VALIDATED' and w.approval in ('NOT_REQUIRED','WORKFLOW_APPROVED','MANUALLY_APPROVED')
                and w.posting='NOT_POSTED' then 'posting' end task) k
            where w.sacco_id=:org and w.type in (:types) and w.posting not in ('POSTED','POSTING') and k.task is not null
            """),
        ACCOUNTS("""
            select v.station_id,'accounts',null,(v.submitted_at at time zone :zone)::date,
              :accountReview and v.creator_id<>:user
            from gl_account_version v join scope s on s.station_id=v.station_id
            where v.sacco_id=:org and v.state='PENDING'
            """),
        PENALTIES("""
            select l.station_id,'penalties',null,(q.recorded_at at time zone :zone)::date,
              q.maker_id<>:user and not coalesce(loan_group_related(l.id,:user),false)
              and case when q.operation='POST' then :penaltyVerify else :resumeVerify end
              and r.reviewer in (:roles)
              and not exists(select 1 from loan_penalty_event e where e.request_id=q.id and e.actor_id=:user)
            from loan_applications l join scope s on s.station_id=l.station_id
            join loan_penalty_pending q on q.loan_id=l.id join loan_penalty_workflow w on w.id=q.workflow_id
            left join lateral (
              select reviewer from (
                select step->>'group' reviewer,n,sum((step->>'count')::int) over(order by n) needed
                from jsonb_array_elements(w.steps->(case when q.operation='POST' then 'posting' else 'resume' end))
                  with ordinality v(step,n)
              ) plan where needed>(select count(*) from loan_penalty_event e where e.request_id=q.id and e.kind='VERIFY')
              order by n limit 1
            ) r on true
            where l.sacco_id=:org and portfolio_client_visible(l.sacco_id,l.station_id,l.borrower_party_id,:officer)
            """),
        COLLECTIONS("""
            select l.station_id,'collections',null,coalesce(last.next_action,c.next_action),
              coalesce(assignment.assigned_to,c.assigned_to)=:user
            from lending_collection_case c join scope s on s.station_id=c.station_id
            join loan_applications l on l.id=c.loan_id and l.station_id=c.station_id and l.sacco_id=c.sacco_id
            left join lateral(select next_action from lending_collection_event e where e.case_id=c.id order by sequence desc limit 1) last on true
            left join lateral(select kind from lending_collection_event e where e.case_id=c.id and kind in ('DISPUTE','RESOLVE','CLOSE','REOPEN') order by sequence desc limit 1) lifecycle on true
            left join lateral(select assigned_to from lending_collection_event e where e.case_id=c.id and kind='ASSIGN' order by sequence desc limit 1) assignment on true
            where c.sacco_id=:org and lifecycle.kind is distinct from 'CLOSE' and coalesce(last.next_action,c.next_action)<=:today
              and portfolio_client_visible(l.sacco_id,l.station_id,l.borrower_party_id,:officer)
            """),
        SUPPORT("""
            select m.station_id,'support',null,(i.created_at at time zone :zone)::date,:support
            from admin_incidents i join members m on m.id=i.reported_by_member_id and m.sacco_id=i.sacco_id
            join scope s on s.station_id=m.station_id where i.sacco_id=:org and i.status in ('OPEN','IN_PROGRESS')
            """);
        final String sql;
        Source(String sql){this.sql=sql;}
    }
}
