package com.sacco.mvp.clients.onboarding.repository;

import com.sacco.mvp.clients.onboarding.dto.OnboardingDtos.*;
import com.sacco.mvp.security.AppUserPrincipal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;

@Repository
public class OnboardingRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final NamedParameterJdbcTemplate namedJdbc;

    public OnboardingRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    public List<GroupChoice> groups(AppUserPrincipal a,String search,int page) {
        return jdbc.query("select id,code||' - '||name from lending_group where sacco_id=? and station_id=? and status='ACTIVE' and strpos(lower(code||' '||name),?)>0 order by name,id limit 26 offset ?",
            (r,n)->new GroupChoice(r.getObject(1,UUID.class),r.getString(2)),a.getSaccoId(),a.getStationId(),search.toLowerCase(Locale.ROOT),page*25);
    }
    public Optional<GroupChoice> group(AppUserPrincipal a,UUID id) {
        return jdbc.query("select id,code||' - '||name from lending_group where id=? and sacco_id=? and station_id=? and status='ACTIVE'",(r,n)->new GroupChoice(r.getObject(1,UUID.class),r.getString(2)),id,a.getSaccoId(),a.getStationId()).stream().findFirst();
    }
    public boolean photo(AppUserPrincipal a,UUID client,UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from client_onboarding_document where id=? and client_id=? and sacco_id=? and station_id=? and category in('PROFILE_PHOTO','SPOUSE_PHOTO'))",Boolean.class,id,client,a.getSaccoId(),a.getStationId()));
    }
    public List<GroupChoice> registryGroups(AppUserPrincipal actor,String search,int page) {
        return jdbc.query("""
            select id,name from lending_group where sacco_id=? and station_id=? and strpos(lower(name),?)>0
            order by name,id limit 26 offset ?
            """,(r,n)->new GroupChoice(r.getObject(1,UUID.class),r.getString(2)),
            actor.getSaccoId(),actor.getStationId(),search,page*25);
    }
    public Optional<GroupChoice> registryGroup(AppUserPrincipal actor,UUID groupId) {
        return jdbc.query("select id,name from lending_group where id=? and sacco_id=? and station_id=?",
            (r,n)->new GroupChoice(r.getObject(1,UUID.class),r.getString(2)),groupId,actor.getSaccoId(),actor.getStationId())
            .stream().findFirst();
    }
    public List<RegistryClient> registry(AppUserPrincipal actor,String search,String status,UUID groupId,int page,String order,LocalDate day,UUID officer) {
        boolean groupSort = order.contains("group_names");
        boolean officerSort = order.contains("officer_name");
        boolean needState = !status.isEmpty() || order.contains("client_status");
        String state = "coalesce(nullif(e.state,'CANCELLED'), case when m.status='ACTIVE' then 'ACTIVE' else 'INACTIVE' end)";
        String exits = " left join client_exit_current e on e.client_id=m.id and e.sacco_id=m.sacco_id ";
        String groups = """
            select gm.client_id,string_agg(g.name, ', ' order by g.name,g.id) group_names
            from lending_group_member gm join lending_group g
              on g.id=gm.group_id and g.sacco_id=gm.sacco_id and g.station_id=gm.station_id
            where gm.sacco_id=:institution and gm.station_id=:branch and gm.ends_on is null and gm.starts_on<=:day
            """;
        String assignments = """
            select h.officer_id from client_officer_assignment h
            where h.sacco_id=:institution and h.station_id=:branch and h.client_id=m.id
            order by h.revision desc limit 1
            """;
        String officerName = " left join members officer on officer.id=assignment.officer_id and officer.sacco_id=m.sacco_id ";
        // Resolve display-only values for the visible page. Derived sort keys must be known before pagination.
        var pageSql = new StringBuilder("select m.id,m.sacco_id,m.member_no,m.full_name,m.status");
        if (needState) pageSql.append(",").append(state).append(" client_status");
        if (groupSort) pageSql.append(",groups.group_names");
        if (officerSort) pageSql.append(",officer.full_name officer_name");
        pageSql.append(" from members m ");
        if (needState) pageSql.append(exits);
        if (groupSort) pageSql.append(" left join (").append(groups).append(" group by gm.client_id) groups on groups.client_id=m.id ");
        if (officerSort) pageSql.append("""
            left join (select distinct on (h.client_id) h.client_id,h.officer_id from client_officer_assignment h
                       where h.sacco_id=:institution and h.station_id=:branch order by h.client_id,h.revision desc)
                       assignment on assignment.client_id=m.id
            """).append(officerName);
        pageSql.append("""
             where m.sacco_id=:institution and m.station_id=:branch and (m.is_member or (m.is_member is null and m.position='MEMBER'))
            """);
        if (officer != null) pageSql.append(officerSort ? " and assignment.officer_id=:officer" : " and :officer=("+assignments+")");
        if (!search.isEmpty()) pageSql.append(" and (m.member_no ilike :match escape '!' or m.full_name ilike :match escape '!')");
        if (!status.isEmpty()) pageSql.append(" and ").append(state).append("=:status");
        if (groupId != null) pageSql.append("""
             and exists (select 1 from lending_group_member gm where gm.sacco_id=:institution and gm.station_id=:branch
                         and gm.group_id=:groupId and gm.client_id=m.id and gm.ends_on is null and gm.starts_on<=:day)
            """);
        String ordering = " order by "+order+",m.id";
        pageSql.append(ordering).append(" limit 26 offset :offset");
        String sql = "with client_page as ("+pageSql+") select m.id,m.member_no,m.full_name,"
            +(needState ? "m.client_status" : state+" client_status")+","
            +(groupSort ? "m.group_names" : "groups.group_names")+","
            +(officerSort ? "m.officer_name" : "officer.full_name officer_name")+" from client_page m "
            +(needState ? "" : exits)
            +(groupSort ? "" : " left join lateral ("+groups+" and gm.client_id=m.id group by gm.client_id) groups on true ")
            +(officerSort ? "" : " left join lateral ("+assignments+") assignment on true "+officerName)
            +ordering;
        var parameters = new MapSqlParameterSource("institution",actor.getSaccoId()).addValue("branch",actor.getStationId())
            .addValue("day",day).addValue("officer",officer).addValue("match",pattern(search)).addValue("status",status)
            .addValue("groupId",groupId).addValue("offset",page*25);
        return namedJdbc.query(sql,parameters,(r,n)->new RegistryClient(r.getObject("id",UUID.class),
            r.getString("member_no"),r.getString("full_name"),r.getString("client_status"),r.getString("group_names"),r.getString("officer_name")));
    }
    public OfficerState officerState(AppUserPrincipal a, UUID client) {
        return jdbc.query("""
            select coalesce(h.revision,0),o.full_name,
                (select count(*) from loan_applications l where l.sacco_id=m.sacco_id and l.station_id=m.station_id
                 and l.applicant_member_id=m.id and l.status in ('DISBURSED','PAR','DEFAULTED')) active_loans
            from members m left join lateral (
                select revision,officer_id from client_officer_assignment
                where sacco_id=m.sacco_id and station_id=m.station_id and client_id=m.id
                order by revision desc limit 1
            ) h on true left join members o on o.id=h.officer_id and o.sacco_id=m.sacco_id
            where m.id=? and m.sacco_id=? and m.station_id=? and m.is_member and m.status='ACTIVE'
            """,(r,n)->new OfficerState(r.getInt(1),r.getString(2),r.getLong(3)),client,a.getSaccoId(),a.getStationId())
            .stream().findFirst().orElseThrow(()->new AccessDeniedException("Client unavailable"));
    }

    public void lockOfficerClient(AppUserPrincipal a, UUID client) {
        if(jdbc.queryForList("select id from members where id=? and sacco_id=? and station_id=? and is_member and status='ACTIVE' for no key update",
                UUID.class,client,a.getSaccoId(),a.getStationId()).isEmpty())throw new AccessDeniedException("Client unavailable");
    }

    public void lockAssignmentClients(AppUserPrincipal actor, UUID[] clients) {
        jdbc.queryForList("""
            select id from members where sacco_id=? and station_id=? and id=any(?)
            order by id for no key update
            """,UUID.class,actor.getSaccoId(),actor.getStationId(),clients);
    }

    public List<AssignmentClient> assignmentClients(AppUserPrincipal actor, UUID[] clients) {
        return jdbc.query("""
            select m.id,m.member_no,m.full_name,h.officer_id,o.full_name officer_name,coalesce(h.revision,0) revision,
                (select count(*) from loan_applications l where l.sacco_id=m.sacco_id and l.station_id=m.station_id
                    and l.applicant_member_id=m.id and l.status in ('DISBURSED','PAR','DEFAULTED')) active_loans
            from members m left join lateral (
                select officer_id,revision from client_officer_assignment where sacco_id=m.sacco_id and station_id=m.station_id
                    and client_id=m.id order by revision desc limit 1
            ) h on true left join members o on o.id=h.officer_id and o.sacco_id=m.sacco_id
            where m.sacco_id=? and m.station_id=? and m.id=any(?) and m.is_member and m.status='ACTIVE'
              and not exists(select 1 from client_exit_current e where e.sacco_id=m.sacco_id and e.client_id=m.id
                    and e.state in ('EXIT_REQUESTED','CLOSED'))
            order by m.member_no,m.id
            """,(r,n)->new AssignmentClient(r.getObject("id",UUID.class),r.getString("member_no"),r.getString("full_name"),
                r.getObject("officer_id",UUID.class),r.getString("officer_name"),r.getInt("revision"),r.getLong("active_loans")),
            actor.getSaccoId(),actor.getStationId(),clients);
    }

    public boolean startOfficerBatch(AppUserPrincipal a, UUID key, UUID officer, String role, Map<UUID,Integer> revisions) {
        String selection=json.writeValueAsString(revisions);
        int inserted=jdbc.update("""
            insert into client_officer_batch(sacco_id,station_id,request_key,officer_id,staff_role,actor_id,selection)
            values (?,?,?,?,?,?,?::jsonb) on conflict (sacco_id,station_id,request_key) do nothing
            """,a.getSaccoId(),a.getStationId(),key,officer,role,a.getMemberId(),selection);
        if(inserted==1)return true;
        boolean replay=Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from client_officer_batch where sacco_id=? and station_id=? and request_key=?
                and officer_id=? and staff_role=? and actor_id=? and selection=?::jsonb)
            """,Boolean.class,a.getSaccoId(),a.getStationId(),key,officer,role,a.getMemberId(),selection));
        if(!replay)throw new IllegalArgumentException("officer.batch.changed");
        return false;
    }

    public void applyOfficerBatch(AppUserPrincipal a, UUID key, LocalDate day, OffsetDateTime now) {
        jdbc.queryForObject("select record_client_officer_batch(?,?,?,?,?,?)",Long.class,
            a.getSaccoId(),a.getStationId(),key,a.getMemberId(),day,now);
    }

    public List<OfficerChoice> officerChoices(AppUserPrincipal a,String role,String search,int page,UUID selected,boolean lock) {
        return jdbc.query("""
            select s.id,s.full_name from members s where s.sacco_id=? and s.station_id=? and s.status='ACTIVE'
              and not coalesce(s.is_member,s.position='MEMBER') and s.position is distinct from 'ADMIN'
              and (s.staff_access_status='ACTIVE' or (s.staff_access_status='NONE' and coalesce(s.staff_no,'')=''
                   and s.staff_access_assigned_at is null and s.staff_access_activated_at is null))
              and not exists(select 1 from member_staff_roles r where r.member_id=s.id and r.role_name='ADMIN')
              and (s.position=? or exists(select 1 from member_staff_roles r where r.member_id=s.id and r.role_name=?))
              and (?::uuid is null or s.id=?) and strpos(lower(concat_ws(' ',s.full_name,s.staff_no)),?)>0
            order by lower(s.full_name),s.id limit 26 offset ?
            """+(lock?" for share of s":""),(r,n)->new OfficerChoice(r.getObject(1,UUID.class),r.getString(2)),
            a.getSaccoId(),a.getStationId(),role,role,selected,selected,search.toLowerCase(Locale.ROOT),page*25);
    }

    public boolean assignedByRequest(AppUserPrincipal a, UUID key, OfficerChange change) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from client_officer_assignment where sacco_id=? and station_id=? and request_key=?
                and actor_id=? and client_id=? and officer_id=? and staff_role=? and revision=?)
            """,Boolean.class,a.getSaccoId(),a.getStationId(),key,a.getMemberId(),change.getClientId(),
            change.getOfficerId(),change.getRole(),change.getRevision()+1));
    }

    public void assignOfficer(AppUserPrincipal a, UUID key, OfficerChange change, LocalDate day, OffsetDateTime now) {
        jdbc.update("""
            insert into client_officer_assignment(sacco_id,station_id,client_id,revision,officer_id,staff_role,
                actor_id,request_key,effective_on,recorded_at) values(?,?,?,?,?,?,?,?,?,?)
            """,a.getSaccoId(),a.getStationId(),change.getClientId(),change.getRevision()+1,change.getOfficerId(),
            change.getRole(),a.getMemberId(),key,day,now);
    }

    public String exitState(AppUserPrincipal actor,UUID client) {
        return jdbc.query("""
            select nullif(e.state,'CANCELLED') from client_exit_current e join members m on m.id=e.client_id
            where e.client_id=? and m.sacco_id=? and m.station_id=? and m.sacco_id=e.sacco_id and m.is_member
            """, (r,n)->r.getString(1),client,actor.getSaccoId(),actor.getStationId()).stream()
            .filter(Objects::nonNull).findFirst().orElse(null);
    }
    private static final String CLIENT_SELECT="""
        select m.id,m.member_no,m.full_name,m.phone,m.email,(m.position<>'MEMBER' or exists(select 1 from member_staff_roles sr where sr.member_id=m.id)) staff_user,c.id revision_id,coalesce((select max(sequence) from client_onboarding_revision r where r.client_id=m.id),0) sequence,c.review_due,
          case when c.state='VERIFY' and (m.full_name is distinct from c.profile->>'fullName' or m.phone is distinct from c.profile->>'phone' or m.email is distinct from c.profile->>'email') then 'STALE' when c.state='VERIFY' and ((c.profile->>'identityExpiresOn')::date<? or (c.profile->>'retentionReviewOn')::date<?
            or exists(select 1 from client_onboarding_document_link x join client_onboarding_document d on d.id=x.document_id where x.revision_id=c.id and d.expires_on<?))
            then 'EXPIRED' else coalesce(c.state,'NOT_STARTED') end state
        from members m left join lateral(select * from client_onboarding_current where client_id=m.id limit 1) c on c.sacco_id=m.sacco_id and c.station_id=m.station_id
        where m.sacco_id=? and m.station_id=? and (m.is_member or (m.is_member is null and m.position='MEMBER'))
        """;
    private final RowMapper<Client> clientMapper=(r,n)->new Client(r.getObject("id",UUID.class),r.getString("member_no"),r.getString("full_name"),r.getString("phone"),r.getString("email"),r.getString("state"),r.getObject("revision_id",UUID.class),r.getInt("sequence"),r.getObject("review_due",LocalDate.class),r.getBoolean("staff_user"));
    public List<Client> clients(String institution,String branch,String search,String state,int page,String order,LocalDate day,UUID officer) {
        return jdbc.query("select * from ("+CLIENT_SELECT+" and portfolio_client_visible(m.sacco_id,m.station_id,m.id,?) and (m.member_no ilike ? escape '!' or m.full_name ilike ? escape '!')) q where (?='' or state=?) order by "+order+",id limit 26 offset ?",
            clientMapper,day,day,day,institution,branch,officer,pattern(search),pattern(search),state,state,page*25);
    }
    public Client client(AppUserPrincipal a,UUID id,LocalDate day) {
        return client(a.getSaccoId(),a.getStationId(),id,day);
    }
    public Client client(String institution,String branch,UUID id,LocalDate day) {
        return jdbc.query(CLIENT_SELECT+" and m.id=?",clientMapper,day,day,day,institution,branch,id).stream().findFirst().orElseThrow(()->new AccessDeniedException("Client unavailable"));
    }
    public Optional<Revision> latest(AppUserPrincipal a,UUID client) {
        return jdbc.query("select r.*,m.full_name maker from client_onboarding_revision r join members m on m.id=r.actor_id where r.client_id=? and r.sacco_id=? and r.station_id=? order by r.sequence desc limit 1",
            (r,n)->new Revision(r.getObject("id",UUID.class),client,r.getInt("sequence"),r.getString("mode"),json.readValue(r.getString("profile"),Profile.class),r.getObject("actor_id",UUID.class),r.getString("maker"),r.getObject("recorded_at",OffsetDateTime.class)),client,a.getSaccoId(),a.getStationId()).stream().findFirst();
    }
    public Optional<LoanProfile> loanProfile(AppUserPrincipal actor,UUID client) {
        return jdbc.query("""
            select r.id,r.profile from client_onboarding_revision r
            join members m on m.id=r.client_id and m.sacco_id=r.sacco_id and m.station_id=r.station_id
            where r.client_id=? and r.sacco_id=? and r.station_id=? and r.mode<>'DRAFT'
            order by r.sequence desc limit 1
            """,(r,n)->{
                var saved=json.readTree(r.getString("profile"));
                var p=json.treeToValue(saved,Profile.class);
                var expenses=saved.path("monthlyExpenses");
                var outsideDebt=saved.path("monthlyDebtRepayments");
                return new LoanProfile(r.getObject("id",UUID.class),p.getMonthlyIncome(),expenses.isNumber()?expenses.decimalValue():null,outsideDebt.isNumber()?outsideDebt.decimalValue():null,
                    p.getBusinessName(),p.getBusinessType(),p.getActivity(),p.getSourceOfFunds(),p.getEmployerName());
            },client,actor.getSaccoId(),actor.getStationId()).stream().findFirst();
    }
    public Optional<DecisionState> lastDecisionState(UUID revision) {
        return jdbc.query("""
            select kind,review_due from client_onboarding_decision where revision_id=?
            order by recorded_at desc,(kind='REVOKE') desc limit 1
            """, (r,n)->new DecisionState(r.getString(1),r.getObject(2,LocalDate.class)),revision).stream().findFirst();
    }
    public List<Decision> decisions(UUID revision) {
        return jdbc.query("select d.*,m.full_name actor from client_onboarding_decision d join members m on m.id=d.actor_id where revision_id=? order by d.recorded_at desc,(d.kind='REVOKE') desc limit 2",
            (r,n)->new Decision(r.getObject("id",UUID.class),r.getString("kind"),r.getString("reason"),r.getString("client_message"),r.getString("screening"),r.getString("screening_reference"),r.getObject("checked_on",LocalDate.class),r.getObject("review_due",LocalDate.class),r.getString("policy_reference"),r.getObject("actor_id",UUID.class),r.getString("actor"),r.getObject("recorded_at",OffsetDateTime.class)),revision);
    }
    public Revision version(AppUserPrincipal a,UUID client,int sequence) {
        return jdbc.query("select r.*,m.full_name maker from client_onboarding_revision r join members m on m.id=r.actor_id where r.client_id=? and r.sacco_id=? and r.station_id=? and r.sequence=?",
            (r,n)->new Revision(r.getObject("id",UUID.class),client,r.getInt("sequence"),r.getString("mode"),json.readValue(r.getString("profile"),Profile.class),r.getObject("actor_id",UUID.class),r.getString("maker"),r.getObject("recorded_at",OffsetDateTime.class)),client,a.getSaccoId(),a.getStationId(),sequence).stream().findFirst().orElseThrow(()->new AccessDeniedException("Version unavailable"));
    }
    public List<History> history(AppUserPrincipal a,UUID client,int page) {
        return jdbc.query("""
            select r.sequence,r.mode,coalesce(d.kind,r.mode) result,m.full_name,r.recorded_at from client_onboarding_revision r
            join members m on m.id=r.actor_id left join lateral(select kind from client_onboarding_decision where revision_id=r.id order by recorded_at desc,(kind='REVOKE') desc limit 1)d on true
            where r.client_id=? and r.sacco_id=? and r.station_id=? order by r.sequence desc limit 26 offset ?
            """,(r,n)->new History(r.getInt(1),r.getString(2),r.getString(3),r.getString(4),r.getObject(5,OffsetDateTime.class)),client,a.getSaccoId(),a.getStationId(),page*25);
    }
    public void lock(UUID client) {lock("CLIENT_KYC/"+client);}
    public void lock(String key) {jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?,0))",Object.class,key);}
    public Optional<UUID> retry(AppUserPrincipal a,String table,UUID request,String hash) {
        var rows=jdbc.query("select id,case when actor_id=? then payload_hash else '' end from "+table+" where sacco_id=? and station_id=? and request_key=?",(r,n)->Map.entry(r.getObject(1,UUID.class),r.getString(2)),a.getMemberId(),a.getSaccoId(),a.getStationId(),request);
        if(rows.isEmpty())return Optional.empty();
        if(!rows.getFirst().getValue().equals(hash))throw new IllegalArgumentException("kyc.error.retry");
        return Optional.of(rows.getFirst().getKey());
    }
    public UUID created(UUID request) {return jdbc.queryForObject("select client_id from client_onboarding_creation where id=?",UUID.class,request);}
    public void creation(AppUserPrincipal a,UUID client,UUID id,UUID key,String hash,OffsetDateTime now) {
        jdbc.update("insert into client_onboarding_creation values(?,?,?,?,?,?,?,?)",id,client,a.getSaccoId(),a.getStationId(),key,hash,a.getMemberId(),now);
    }
    public void revision(AppUserPrincipal a,UUID client,UUID id,int sequence,String mode,Profile profile,String identity,UUID key,String hash,OffsetDateTime now) {
        jdbc.update("insert into client_onboarding_revision values(?,?,?,?,?,?,?::jsonb,?,?,?,?,?)",id,client,a.getSaccoId(),a.getStationId(),sequence,mode,json.writeValueAsString(profile),identity,key,hash,a.getMemberId(),now);
    }
    public void copyDocuments(AppUserPrincipal a,UUID client,UUID from,UUID to) {
        if(from==null)return;
        jdbc.update("""
            insert into client_onboarding_document_link
            select distinct on (d.category) ?,d.id,d.client_id,d.sacco_id,d.station_id
            """+EVIDENCE_FROM+"""
            where r.id=? and r.client_id=? and r.sacco_id=? and r.station_id=?
            order by d.category,d.sequence desc
            """,to,from,client,a.getSaccoId(),a.getStationId());
    }
    private static final String VISIBLE_ATTACHMENTS = """
        d.sequence <= (select max(h.sequence) from client_onboarding_document_link x
            join client_onboarding_document h on h.id=x.document_id where x.revision_id=r.id)
        and not exists(select 1 from client_onboarding_document_removal m
            join client_onboarding_revision removed_at on removed_at.id=m.revision_id
            where m.document_id=d.id and removed_at.sequence<=r.sequence)
        """;
    private static final String EVIDENCE_FROM = """
        from client_onboarding_revision r join client_onboarding_document d
          on d.client_id=r.client_id and d.sacco_id=r.sacco_id and d.station_id=r.station_id
          and ((r.mode in ('DRAFT','RECORDED') and (
        """+VISIBLE_ATTACHMENTS+"""
          )) or (r.mode='SUBMITTED' and exists(select 1 from client_onboarding_document_link x
              where x.revision_id=r.id and x.document_id=d.id)))
        """;
    public List<Document> attachments(UUID revision) {
        return jdbc.query("""
            select d.id,d.category,u.original_name,d.expires_on,u.sha256,m.full_name,d.recorded_at,u.size_bytes,u.content_type
            from client_onboarding_revision r join client_onboarding_document d on d.client_id=r.client_id and d.sacco_id=r.sacco_id and d.station_id=r.station_id
            join stored_uploads u on u.id=d.upload_id join members m on m.id=d.actor_id
            where r.id=? and
            """+VISIBLE_ATTACHMENTS+"""
            order by d.sequence desc limit 100
            """,(r,n)->new Document(r.getObject(1,UUID.class),r.getString(2),r.getString(3),r.getObject(4,LocalDate.class),r.getString(5),r.getString(6),r.getObject(7,OffsetDateTime.class),r.getLong(8),r.getString(9)),revision);
    }
    public UploadUsage uploadUsage(AppUserPrincipal a,UUID client) {
        return jdbc.queryForObject("select count(*),coalesce(sum(u.size_bytes),0) from client_onboarding_document d join stored_uploads u on u.id=d.upload_id where d.client_id=? and d.sacco_id=?",
            (r,n)->new UploadUsage(r.getLong(1),r.getLong(2)),client,a.getSaccoId());
    }
    public List<Document> documents(UUID revision) {
        return jdbc.query("""
            select distinct on(d.category) d.id,d.category,u.original_name,d.expires_on,u.sha256,m.full_name,d.recorded_at,u.size_bytes,u.content_type
            """+EVIDENCE_FROM+"""
            join stored_uploads u on u.id=d.upload_id join members m on m.id=d.actor_id
            where r.id=? order by d.category,d.sequence desc
            """,(r,n)->new Document(r.getObject(1,UUID.class),r.getString(2),r.getString(3),r.getObject(4,LocalDate.class),r.getString(5),r.getString(6),r.getObject(7,OffsetDateTime.class),r.getLong(8),r.getString(9)),revision);
    }
    public boolean removeAttachment(AppUserPrincipal actor,UUID revision,UUID document,OffsetDateTime now) {
        return jdbc.update("""
            insert into client_onboarding_document_removal
                (document_id,revision_id,client_id,sacco_id,station_id,recorded_at)
            select d.id,r.id,d.client_id,d.sacco_id,d.station_id,?
            """+EVIDENCE_FROM+"""
            where r.id=? and r.mode='DRAFT' and r.client_id=? and r.sacco_id=? and r.station_id=? and d.id=?
            on conflict (document_id) do nothing
            """,now,revision,actor.getMemberId(),actor.getSaccoId(),actor.getStationId(),document)==1;
    }

    public boolean removedFromDraft(UUID revision,UUID document) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from client_onboarding_document_removal
                where document_id=? and revision_id=?)
            """,Boolean.class,document,revision));
    }
    public void document(AppUserPrincipal a,UUID client,UUID revision,UUID id,UUID upload,DocumentForm f,String hash,OffsetDateTime now) {
        jdbc.update("insert into client_onboarding_document values(?,?,?,?,?,?,?,?,?,?,?, (select coalesce(max(sequence),0)+1 from client_onboarding_document where client_id=?))",
            id,client,a.getSaccoId(),a.getStationId(),upload,f.getCategory(),f.getExpiresOn(),f.getRequestKey(),hash,a.getMemberId(),now,client);
        jdbc.update("insert into client_onboarding_document_link values(?,?,?,?,?)",revision,id,client,a.getSaccoId(),a.getStationId());
    }
    public UUID upload(AppUserPrincipal a,UUID client,UUID document) {
        return jdbc.query("select upload_id from client_onboarding_document where id=? and client_id=? and sacco_id=? and station_id=?",(r,n)->r.getObject(1,UUID.class),document,client,a.getSaccoId(),a.getStationId()).stream().findFirst().orElseThrow(()->new AccessDeniedException("Document unavailable"));
    }
    public boolean duplicate(String institution,String identity,UUID client) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from client_onboarding_identity where sacco_id=? and identity_key=? and client_id<>?)
              or exists(select 1 from client_onboarding_revision r where r.sacco_id=? and r.identity_key=? and r.client_id<>? and r.mode='SUBMITTED'
                and not exists(select 1 from client_onboarding_revision newer where newer.client_id=r.client_id and newer.sequence>r.sequence)
                and not exists(select 1 from client_onboarding_decision d where d.revision_id=r.id and d.kind in('RETURN','REJECT','REVOKE')))
            """,Boolean.class,institution,identity,client,institution,identity,client));
    }
    public Notice notice() {
        return jdbc.queryForObject("select * from client_onboarding_data_notice()",
            (r,n)->new Notice(r.getObject("id",UUID.class),r.getString("version"),r.getString("english"),r.getString("kiswahili")));
    }

    private static String pattern(String s) {return "%"+s.replace("!","!!").replace("%","!%").replace("_","!_")+"%";}
}
