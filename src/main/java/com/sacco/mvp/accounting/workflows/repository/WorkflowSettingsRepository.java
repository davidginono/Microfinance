package com.sacco.mvp.accounting.workflows.repository;

import com.sacco.mvp.accounting.workflows.dto.WorkflowSettings.*;
import com.sacco.mvp.security.AppUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class WorkflowSettingsRepository {
    private final JdbcTemplate jdbc;
    private final com.sacco.mvp.accounting.repository.GeneralLedgerRepository ledger;
    private final com.sacco.mvp.accounting.year.repository.FinancialYearRepository books;

    public Optional<Rule> rule(AppUserPrincipal a,Operation op,String context) {
        return jdbc.query("""
            select r.id,r.direct,r.staff_id,m.full_name,r.group_name from workflow_reviewer_rule r
            left join members m on m.id=r.staff_id and m.sacco_id=r.sacco_id
            where r.sacco_id=? and r.station_id is not distinct from ?::text and r.workflow=?
              and r.context_key=? order by r.id desc limit 1
            """,(r,n)->new Rule(r.getLong(1),r.getBoolean(2),r.getObject(3,UUID.class),r.getString(4),r.getString(5)),
            a.getSaccoId(),op.institutionWide()?null:a.getStationId(),op.name(),context).stream().findFirst();
    }

    public void lock(AppUserPrincipal a,Operation op,String context) {
        String key=String.join("/",a.getSaccoId(),op.institutionWide()?"":a.getStationId(),op.name(),context);
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,27823))",r->{},key);
    }

    public void save(AppUserPrincipal a,Update update,String context) {
        jdbc.update("""
            insert into workflow_reviewer_rule(sacco_id,station_id,workflow,context_key,staff_id,group_name,direct,reason,changed_by)
            values(?,?,?,?,?,?,?,?,?)
            """,a.getSaccoId(),update.operation().institutionWide()?null:a.getStationId(),update.operation().name(),context,
            update.mode()==Mode.STAFF?update.staff():null,update.mode()==Mode.GROUP?update.group().name():null,
            update.mode()==Mode.DIRECT,update.reason().strip(),a.getMemberId());
    }

    public List<Choice> staff(AppUserPrincipal actor,Operation op,String query,UUID selected,String group) {
        return ledger.eligibleReviewers(actor,op,query,selected,group,null);
    }

    public List<Choice> products(AppUserPrincipal a,String query,UUID selected) {
        return jdbc.query("""
            select id,coalesce(nullif(product_name,''),loan_type) as label from loan_product_settings where sacco_id=? and not custom_recording_configuration
            and ((?::uuid is not null and id=?) or (?::uuid is null and strpos(lower(coalesce(nullif(product_name,''),loan_type)),lower(?))>0))
            order by label,id limit 50
            """,(r,n)->new Choice(r.getObject(1,UUID.class),r.getString(2)),a.getSaccoId(),selected,selected,selected,query);
    }

    public boolean isCustomProduct(AppUserPrincipal actor,UUID product) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from loan_product_settings
                where sacco_id=? and id=? and custom_recording_configuration)
            """,Boolean.class,actor.getSaccoId(),product));
    }

    public boolean openingReview(AppUserPrincipal a) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select opening_balance_approval_required from sacco_stations where sacco_id=? and station_id=?",
            Boolean.class,a.getSaccoId(),a.getStationId()));
    }

    public com.sacco.mvp.accounting.dto.AccountVersionDtos.Policy accountPolicy(AppUserPrincipal a) {
        return ledger.accountPolicy(a.getSaccoId());
    }

    public com.sacco.mvp.accounting.year.dto.FinancialYearModels.Year year(AppUserPrincipal a,int year) {
        var value=books.year(a.getSaccoId(),year);
        if(value==null || !value.state().equals("OPEN")) throw new IllegalArgumentException("workflows.error.year");
        return value;
    }

    public List<Integer> years(AppUserPrincipal a) {
        return jdbc.queryForList("select year from financial_year where sacco_id=? and state='OPEN' order by year desc limit 200",
            Integer.class,a.getSaccoId());
    }
}
