package com.sacco.mvp.accounting.penalties.repository;

import com.sacco.mvp.accounting.penalties.dto.Penalties.*;
import com.sacco.mvp.domain.Position;
import com.sacco.mvp.security.AppUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import static com.sacco.mvp.accounting.penalties.dto.Penalties.require;

@Repository
@RequiredArgsConstructor
public class PenaltyRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private static final String FROM = """
         from accountant_loan_record r join loan_applications a on a.id=r.loan_id and a.sacco_id=r.sacco_id and a.station_id=r.station_id
         join loan_borrower_directory b on b.party_id=a.borrower_party_id and b.sacco_id=a.sacco_id
         join loan_ledgers l on l.loan_application_id=a.id and l.sacco_id=r.sacco_id and l.station_id=r.station_id
         left join lateral (select kind,seq,effective_date from loan_penalty_event
             where loan_id=a.id and kind in ('STOP','RESUMED') order by seq desc limit 1) s on true
         """;
    private static final String WHERE = """
         where r.sacco_id=? and r.station_id=? and a.financial_snapshot#>>'{penalty,agreed}'='true'
         """;

    public Loan loan(AppUserPrincipal actor, UUID id, boolean lock) {
        if(lock) require(!jdbc.queryForList("""
            select loan_id from accountant_loan_record where sacco_id=? and station_id=? and loan_id=? for update
            """,actor.getSaccoId(),actor.getStationId(),id).isEmpty(),"loan");
        return jdbc.query("""
            select a.id,coalesce(a.loan_id,a.application_number::text),b.full_name,a.loan_product_setting_id,a.status,
                a.financial_snapshot->'penalty',l.next_sequence,c.sequence,s.seq,
                case when s.kind='STOP' then s.effective_date end,case when s.kind='RESUMED' then s.effective_date end,
                (select id from loan_penalty_pending where loan_id=a.id),
                coalesce(bal.assessed,0),coalesce(bal.paid,0)
            """ + FROM + """
            left join loan_charge_balance c on c.loan_id=a.id
            left join lateral (select sum(case e.kind when 'ASSESS' then e.amount when 'ASSESS_UNDO' then -e.amount else 0 end) assessed,
                sum(case e.kind when 'COLLECT' then e.amount when 'SETTLE' then e.amount when 'COLLECT_UNDO' then -e.amount
                    when 'SETTLE_UNDO' then -e.amount else 0 end) paid
                from loan_charge_event e join loan_charge_term t on t.id=e.term_id where e.loan_id=a.id and t.kind='PENALTY') bal on true
            """ + WHERE + " and a.id=?", (rs,n)->new Loan(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),
                rs.getObject(4,UUID.class),rs.getString(5),json.readValue(rs.getString(6),Agreement.class),rs.getLong(7),
                rs.getLong(8),rs.getLong(9),rs.getObject(10,LocalDate.class),rs.getObject(11,LocalDate.class),
                rs.getObject(12,UUID.class),rs.getBigDecimal(13),rs.getBigDecimal(14)),
            actor.getSaccoId(),actor.getStationId(),id).stream().findFirst().orElseThrow(()->new IllegalArgumentException("penalty.error.loan"));
    }

    public Page<Row> list(AppUserPrincipal actor,Tab tab,String search,int page,LocalDate today,UUID officer) {
        String projection=switch(tab) {
            case ELIGIBLE -> "i.due,null::numeric,null::uuid,'ELIGIBLE'";
            case REVIEW -> "q.recorded_at::date,q.amount,q.id,q.operation";
            case POSTED -> "e.effective_date,q.amount,q.id,case when exists(select 1 from loan_penalty_event u where u.request_id=q.id and u.kind='REVERSED') then 'REVERSED' else 'POSTED' end";
            case STOPPED -> "s.effective_date,null::numeric,(select id from loan_penalty_pending where loan_id=a.id),'STOP'";
        };
        var args=new ArrayList<Object>();
        if(tab==Tab.ELIGIBLE)Collections.addAll(args,today,today);
        String joins=switch(tab) {
            case ELIGIBLE -> """
                cross join lateral (select a.financial_snapshot#>'{penalty,terms}' terms) policy
                join lateral (
                    select min(due) due from (
                        select case when policy.terms->>'scope'='LOAN' then 0 else installment_number end part,
                               min(due_date) due,min(due_date)+1+(policy.terms->>'graceDays')::int starts
                        from (select ?::date as_of) cutoff cross join lateral loan_obligations_on(a.id,cutoff.as_of)
                        where due_date+(policy.terms->>'graceDays')::int < cutoff.as_of
                          and (principal>principal_paid or (policy.terms->>'basis' is distinct from 'PRINCIPAL'
                            and interest>interest_paid+interest_excluded+interest_waived))
                        group by 1
                    ) overdue
                    left join lateral (select max(charge_date) last_date from loan_penalty_period
                        where loan_id=a.id and instalment=overdue.part) posted on true
                    where (posted.last_date is null or posted.last_date<overdue.starts
                        or ((policy.terms->>'repeat')::boolean and posted.last_date+
                            case a.financial_snapshot#>>'{penalty,frequency}' when 'WEEKLY' then 7 when 'BIWEEKLY' then 14 else 28 end<=?))
                    and (s.effective_date is null or overdue.starts>=s.effective_date or (policy.terms->>'repeat')::boolean)
                ) i on i.due is not null and a.status in ('DISBURSED','PAR','DEFAULTED') and s.kind is distinct from 'STOP'
                  and not exists(select 1 from loan_penalty_pending where loan_id=a.id)
                  and (policy.terms->>'cap' is null or (policy.terms->>'cap')::numeric >
                    (select coalesce(sum(case e.kind when 'POSTED' then q.amount else -q.amount end),0)
                       from loan_penalty_event e join loan_penalty_request q on q.id=e.request_id
                       where e.loan_id=a.id and e.kind in ('POSTED','REVERSED')))
                """;
            case REVIEW -> " join loan_penalty_pending q on q.loan_id=a.id ";
            case POSTED -> " join loan_penalty_event e on e.loan_id=a.id and e.kind='POSTED' join loan_penalty_request q on q.id=e.request_id ";
            case STOPPED -> " join loan_penalty_event e on e.seq=s.seq and s.kind='STOP' ";
        };
        Collections.addAll(args,actor.getSaccoId(),actor.getStationId(),officer,search,page*25);
        String order=com.sacco.mvp.support.ResourceTableSort.order("penalty-register",
            Map.of("loan","2","client","3","product","4","date","5","amount","6","state","8"),
            "a.id","5 desc,1");
        return Page.of(jdbc.query("select a.id,coalesce(a.loan_id,a.application_number::text),b.full_name,r.product_name,"+
            projection+" "+FROM+joins+WHERE+"""
             and portfolio_client_visible(a.sacco_id,a.station_id,a.borrower_party_id,?)
             and strpos(lower(concat_ws(' ',a.loan_id,a.application_number,b.full_name,r.product_name)),lower(?))>0
             order by
            """+order+",7 limit 26 offset ?",(rs,n)->new Row(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getString(4),
                rs.getObject(5,LocalDate.class),rs.getBigDecimal(6),rs.getObject(7,UUID.class),rs.getString(8)),args.toArray()),page);
    }

    public List<Instalment> schedule(UUID id,LocalDate through) {
        return jdbc.query("""
            select installment_number,due_date,principal,interest from loan_obligations_on(?,?) order by installment_number limit 601
            """,(rs,n)->new Instalment(rs.getInt(1),rs.getObject(2,LocalDate.class),rs.getBigDecimal(3),rs.getBigDecimal(4)),id,through);
    }
    public List<Change> changes(UUID id,LocalDate through) {
        return jdbc.query("""
            select i.installment_number,m.d,sum(m.principal),sum(m.interest) from (
             select p.installment_id,t.payment_date d,
                case when t.reverses_transaction_id is null then 1 else -1 end * p.principal_amount principal,
                case when t.reverses_transaction_id is null then 1 else -1 end * (p.interest_amount+p.interest_excluded-p.interest_returned) interest
             from loan_repayment_transactions t join loan_payoff_allocation_evidence p on p.transaction_id=t.id
             where t.loan_application_id=?
             union all select p.installment_id,w.effective_date,0,case when w.reverses_id is null then p.amount else -p.amount end
             from loan_interest_waiver w join loan_interest_waiver_part p on p.waiver_id=w.id where w.loan_id=?
            ) m join loan_obligations_on(?,?) i on i.id=m.installment_id group by 1,2 limit 20001
            """,(rs,n)->new Change(rs.getInt(1),rs.getObject(2,LocalDate.class),rs.getBigDecimal(3),rs.getBigDecimal(4)),id,id,id,through);
    }
    public Set<Period> charged(UUID loan) {
        return new HashSet<>(jdbc.query("select instalment,charge_date from loan_penalty_period where loan_id=? limit 20001",
            (rs,n)->new Period(rs.getInt(1),rs.getObject(2,LocalDate.class)),loan));
    }
    public Page<Event> history(UUID loan,int page) {
        return Page.of(jdbc.query("""
            select e.id,e.kind,m.full_name,e.reason,e.evidence,e.recorded_at,q.amount,e.request_id
            from loan_penalty_event e join members m on m.id=e.actor_id left join loan_penalty_request q on q.id=e.request_id
            where e.loan_id=? order by e.seq desc limit 26 offset ?
            """,(rs,n)->new Event(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),
                rs.getObject(6,OffsetDateTime.class),rs.getBigDecimal(7),rs.getObject(8,UUID.class)),loan,page*25),page);
    }
    public Request request(UUID loan, UUID request) {
        return jdbc.query("""
            select q.operation,q.maker_id,m.full_name,q.reason,q.recorded_at,w.steps,q.proposal,
                (select kind from loan_penalty_event where request_id=q.id order by seq desc limit 1),
                (select count(*) from loan_penalty_event where request_id=q.id and kind='VERIFY'),
                (select journal_id from loan_penalty_event where request_id=q.id and kind='POSTED'),
                exists(select 1 from loan_penalty_event where request_id=q.id and kind='REVERSED')
            from loan_penalty_request q join members m on m.id=q.maker_id join loan_penalty_workflow w on w.id=q.workflow_id
            where q.loan_id=? and q.id=?
            """,(rs,n)->{
                var op=Operation.valueOf(rs.getString(1));
                return new Request(request,loan,op,rs.getObject(2,UUID.class),rs.getString(3),rs.getString(4),
                    rs.getObject(5,OffsetDateTime.class),json.readValue(rs.getString(6),Workflow.class).forOperation(op),
                    json.readValue(rs.getString(7),Proposal.class),rs.getString(8),rs.getInt(9),rs.getObject(10,UUID.class),rs.getBoolean(11));
            },loan,request).stream().findFirst().orElseThrow(()->new IllegalArgumentException("penalty.error.stale"));
    }

    public Map<Position,List<UUID>> candidates(AppUserPrincipal a,UUID loan,UUID maker,UUID request,List<Step> steps,String claim,UUID staff) {
        var groups=steps.stream().map(s->s.group().name()).distinct().toList();
        Map<Position,List<UUID>> result=new EnumMap<>(Position.class);
        jdbc.query("""
            select g.value,m.id from jsonb_array_elements_text(?::jsonb) g cross join lateral(
              select u.id from members u where u.sacco_id=? and u.station_id=? and u.status='ACTIVE'
              and u.id<>? and (?::uuid is null or u.id=?) and not coalesce(loan_group_related(?,u.id),false)
              and not exists(select 1 from loan_penalty_event e where e.request_id=? and e.actor_id=u.id)
              and (u.staff_access_status='ACTIVE' or (u.staff_access_status='NONE' and coalesce(u.staff_no,'')='' and u.staff_access_assigned_at is null and u.staff_access_activated_at is null))
              and (u.position=g.value or exists(select 1 from member_staff_roles r where r.member_id=u.id and r.role_name=g.value))
              and exists(select 1 from member_access_claims c where c.member_id=u.id and c.claim_name='LOAN_PENALTIES_VIEW')
              and exists(select 1 from member_access_claims c where c.member_id=u.id and c.claim_name=?)
              and u.position<>'ADMIN' and not exists(select 1 from member_staff_roles r where r.member_id=u.id and r.role_name='ADMIN')
              order by u.id limit 51) m
            """,(RowCallbackHandler)rs->result.computeIfAbsent(Position.valueOf(rs.getString(1)),k->new ArrayList<>()).add(rs.getObject(2,UUID.class)),
            json.writeValueAsString(groups),a.getSaccoId(),a.getStationId(),maker,staff,staff,loan,request,claim);
        return result;
    }

    public boolean retry(AppUserPrincipal a,UUID loan,UUID key,String hash) {
        var existing=jdbc.queryForList("select payload_hash from loan_penalty_event where id=? and loan_id=? and actor_id=?",
            String.class,key,loan,a.getMemberId());
        require(existing.isEmpty() || hash.equals(existing.getFirst()),"stale");
        return !existing.isEmpty();
    }
    public void submit(AppUserPrincipal a,UUID loan,Operation operation,long workflow,Proposal proposal,Command c,OffsetDateTime now) {
        jdbc.update("""
            insert into loan_penalty_request(id,loan_id,sacco_id,station_id,operation,workflow_id,proposal,amount,maker_id,reason,recorded_at)
            values(?,?,?,?,?,?,?::jsonb,?,?,?,?)
            """,c.getKey(),loan,a.getSaccoId(),a.getStationId(),operation.name(),workflow,json.writeValueAsString(proposal),
            proposal.total(),a.getMemberId(),c.getReason(),now);
    }
    public void event(AppUserPrincipal a,UUID loan,UUID request,String kind,Command c,String hash,UUID journal,OffsetDateTime now) {
        jdbc.update("""
            insert into loan_penalty_event(id,loan_id,sacco_id,station_id,request_id,actor_id,kind,effective_date,recorded_at,
                reason,evidence,payload_hash,journal_id) values(?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,c.getKey(),loan,a.getSaccoId(),a.getStationId(),request,a.getMemberId(),kind,now.toLocalDate(),now,
            Objects.toString(c.getReason(),""),Objects.toString(c.getEvidence(),""),hash,journal);
    }
    public void periods(Request request) {
        jdbc.batchUpdate("""
            insert into loan_penalty_period(loan_id,instalment,charge_date,request_id,base,amount) values(?,?,?,?,?,?)
            """,request.proposal().lines(),250,(ps,line)->{
                ps.setObject(1,request.loan()); ps.setInt(2,line.number()); ps.setObject(3,line.date());
                ps.setObject(4,request.id()); ps.setBigDecimal(5,line.base()); ps.setBigDecimal(6,line.amount());
            });
    }
    public Report report(AppUserPrincipal actor,Filter f,boolean export,UUID officer) {
        // Clip durations to the requested interval. Only decisions known by the cutoff close an interval.
        return jdbc.query("""
            with intervals as (
                select a.id,coalesce(a.loan_id,a.application_number::text) number,b.full_name client,r.product_name,
                    e.seq,e.effective_date stopped,m.full_name stopped_by,e.reason,e.evidence,
                    u.effective_date resumed,u.requested_by,u.resume_reason,u.verified_by
                from loan_penalty_event e join accountant_loan_record r on r.loan_id=e.loan_id
                    and r.sacco_id=e.sacco_id and r.station_id=e.station_id
                join loan_applications a on a.id=e.loan_id and a.sacco_id=e.sacco_id and a.station_id=e.station_id
                join loan_borrower_directory b on b.party_id=a.borrower_party_id and b.sacco_id=a.sacco_id
                join members m on m.id=e.actor_id
                left join lateral (
                    select v.effective_date,x.full_name requested_by,q.reason resume_reason,y.full_name verified_by
                    from loan_penalty_event v join loan_penalty_request q on q.id=v.request_id
                    join members x on x.id=q.maker_id join members y on y.id=v.actor_id
                    where v.loan_id=e.loan_id and v.seq>e.seq and v.kind='RESUMED' and v.recorded_at<=?
                      and v.effective_date<=? order by v.seq limit 1
                ) u on true
                where e.sacco_id=? and e.station_id=? and portfolio_client_visible(a.sacco_id,a.station_id,a.borrower_party_id,?) and e.kind='STOP' and e.recorded_at<=? and e.effective_date<=?
                    and (u.effective_date is null or u.effective_date>=?)
                    and strpos(lower(concat_ws(' ',a.loan_id,b.full_name,b.member_no)),lower(?))>0
                    and strpos(lower(r.product_name),lower(?))>0 and strpos(lower(m.full_name),lower(?))>0
                    and (?='ALL' or (u.effective_date is null)=(?='STOPPED'))
            ), summary as (
                select count(distinct id) filter(where stopped>=?) stopped_count,
                       count(distinct id) filter(where resumed is not null) resumed_count,
                       count(distinct id) filter(where resumed is null) open_count from intervals
            )
            select i.sacco_name,coalesce(nullif(s.address_location,''),s.station_id),t.*,p.*,
                   greatest(0,coalesce(p.resumed,?::date+1)-greatest(?::date,p.stopped)) days
            from registered_saccos i join sacco_stations s on s.sacco_id=i.sacco_id cross join summary t
            left join (select * from intervals order by stopped desc,seq desc limit ? offset ?) p on true
            where i.sacco_id=? and s.station_id=? order by p.stopped desc,p.seq desc
            """,rs->{
                if(!rs.next())throw new IllegalArgumentException("penalty.error.input");
                String institution=rs.getString(1),branch=rs.getString(2);
                long stopped=rs.getLong(3),resumed=rs.getLong(4),open=rs.getLong(5);
                List<Stoppage> rows=new ArrayList<>();
                do {
                    if(rs.getObject("id")!=null)rows.add(new Stoppage(rs.getObject("id",UUID.class),rs.getString("number"),
                        rs.getString("client"),rs.getString("product_name"),rs.getObject("stopped",LocalDate.class),
                        rs.getString("stopped_by"),rs.getString("reason"),rs.getString("evidence"),
                        rs.getObject("resumed",LocalDate.class),rs.getString("requested_by"),rs.getString("resume_reason"),
                        rs.getString("verified_by"),rs.getInt("days")));
                } while(rs.next());
                require(rows.size()<=2000,"export");
                return new Report(institution,branch,export?rows:rows.stream().limit(25).toList(),stopped,resumed,open,!export && rows.size()>25);
            },f.getCutoff(),f.getThrough(),actor.getSaccoId(),actor.getStationId(),officer,f.getCutoff(),f.getThrough(),f.getFrom(),
            f.getClient().strip(),f.getProduct().strip(),f.getStaff().strip(),f.getState().name(),f.getState().name(),
            f.getFrom(),f.getThrough(),f.getFrom(),export?2001:26,export?0:f.getPage()*25,actor.getSaccoId(),actor.getStationId());
    }
    public boolean decided(UUID request,UUID actor) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from loan_penalty_event where request_id=? and actor_id=?)",Boolean.class,request,actor));
    }
    public boolean collected(UUID journal) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select coalesce(sum(p.amount),0)>0 from loan_penalty_allocation p join loan_charge_event e on e.id=p.assessment_id
            where e.journal_id=?
            """,Boolean.class,journal));
    }
}
