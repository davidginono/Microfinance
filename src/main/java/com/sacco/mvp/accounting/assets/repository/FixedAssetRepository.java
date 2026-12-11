package com.sacco.mvp.accounting.assets.repository;

import com.sacco.mvp.accounting.assets.dto.FixedAssets.*;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.support.ResourceTableSort;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class FixedAssetRepository {
    private static final String SCOPE = "a.sacco_id=:institution AND a.station_id=:branch";
    private static final String AT_DATE = """
        SELECT a.*, a.opening_depreciation+coalesce(m.depreciation,0) accumulated,
            CASE WHEN a.basis_on IS NULL OR a.basis_on>:through THEN 'PENDING'
                 WHEN a.basis_reversed_on<=:through THEN 'REVERSED'
                 WHEN m.disposed THEN 'DISPOSED'
                 WHEN a.ready_on>:through THEN 'NOT_READY'
                 ELSE 'ACTIVE' END asset_state,
            CASE WHEN a.basis_on IS NULL OR a.basis_on>:through THEN NULL
                 WHEN m.disposed OR a.basis_reversed_on<=:through THEN 0
                 ELSE a.cost-a.opening_depreciation-coalesce(m.depreciation,0) END book_value,
            greatest(a.ready_on,a.opening_on+1) schedule_start,
            m.latest, w.id workflow_id
        FROM fixed_asset_basis a
        LEFT JOIN LATERAL (
            SELECT sum(depreciation) depreciation, bool_or(kind='DISPOSAL') disposed, max(effective_date) latest
            FROM fixed_asset_posted_event p WHERE p.asset_id=a.id AND p.effective_date<=:through
                AND (p.reversed_on IS NULL OR p.reversed_on>:through)
        ) m ON true
        LEFT JOIN voucher_workflow w ON (w.request_key,w.sacco_id,w.station_id)=(a.purchase_request,a.sacco_id,a.station_id)
        WHERE
        """;
    private final JdbcClient jdbc;

    public List<Asset> assets(AppUserPrincipal actor, LocalDate through, String search, int offset, int limit) {
        String order = ResourceTableSort.order("fixed-assets",Map.of("tag","a.tag","name","a.name","category","a.category",
            "cost","a.cost","accumulated","accumulated","bookValue","book_value","state","asset_state"),"a.id","a.tag,a.id");
        return scoped(AT_DATE + SCOPE + """
              AND (a.basis_on IS NULL AND a.acquired_on<=:through OR a.basis_on<=:through)
              AND (lower(a.tag) LIKE :search OR lower(a.name) LIKE :search)
            ORDER BY
            """+order+" OFFSET :offset LIMIT :limit",actor).param("through",through).param("search",search).param("offset",offset).param("limit",limit)
            .query(FixedAssetRepository::asset).list();
    }

    public Optional<Asset> asset(AppUserPrincipal actor, UUID id, LocalDate through) {
        return scoped(AT_DATE + SCOPE + " AND a.id=:id",actor).param("through",through).param("id",id)
            .query(FixedAssetRepository::asset).optional();
    }

    public boolean sameAssetRequest(AppUserPrincipal actor, UUID id, String fingerprint) {
        return scoped("SELECT EXISTS(SELECT 1 FROM fixed_asset a WHERE "+SCOPE+
            " AND id=:id AND maker_id=:maker AND fingerprint=:fingerprint)",actor)
            .param("id",id).param("maker",actor.getMemberId()).param("fingerprint",fingerprint).query(Boolean.class).single();
    }

    public void requestLock(AppUserPrincipal actor, UUID key) {
        commandLock(actor,key.toString());
    }

    public void commandLock(AppUserPrincipal actor, String key) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key,0))")
            .param("key","FIXED_ASSET_REQUEST/"+actor.getSaccoId()+"/"+actor.getStationId()+"/"+key)
            .query((r,n)->1).single();
    }

    public boolean pending(AppUserPrincipal actor, List<Due> dues) {
        return scoped("""
            SELECT EXISTS(SELECT 1 FROM fixed_asset_event a JOIN voucher_workflow w USING(request_key,sacco_id,station_id)
                WHERE
            """+SCOPE+"""
                AND a.asset_id IN (:ids) AND w.approval IN ('INITIATED','HELD_FROM_APPROVAL','WORKFLOW_APPROVED',
                    'MANUALLY_APPROVED','NOT_REQUIRED') AND w.posting NOT IN ('POSTED','FAILED'))
            """,actor).param("ids",dues.stream().map(d->d.asset().id()).toList()).query(Boolean.class).single();
    }

    public List<Movement> movements(AppUserPrincipal actor, UUID id, int offset, int limit) {
        return scoped("""
            SELECT kind,effective_date,depreciation,voucher_id,voucher_number,reversed_on
            FROM fixed_asset_posted_event a WHERE
            """+SCOPE+" AND asset_id=:id ORDER BY effective_date DESC,request_key OFFSET :offset LIMIT :limit",actor)
            .param("id",id).param("offset",offset).param("limit",limit).query((r,n)->new Movement(
                Kind.valueOf(r.getString("kind")),r.getObject("effective_date",LocalDate.class),r.getBigDecimal("depreciation"),
                id(r,"voucher_id"),r.getString("voucher_number"),r.getObject("reversed_on",LocalDate.class))).list();
    }

    public Optional<AssetSource> source(AppUserPrincipal actor, Basis basis, String number) {
        String sql = basis==Basis.OPENING
            ? "SELECT journal_id,opening_date,NULL FROM verified_branch_opening a WHERE "+SCOPE
            : "SELECT journal_id,effective_date,type FROM accounting_voucher a WHERE "+SCOPE+" AND number=:number AND type IN ('JOURNAL','PAYMENT')";
        var query = scoped(sql,actor);
        if (basis==Basis.VOUCHER) query.param("number",number);
        return query.query((r,n)->new AssetSource(r.getObject(1,UUID.class),r.getObject(2,LocalDate.class),r.getString(3))).optional();
    }

    public List<Choice> accounts(AppUserPrincipal actor, AccountRole role, String search, UUID selected, int offset, int limit) {
        String condition = switch (role) {
            case COST -> "type='ASSET' AND normal_balance='DEBIT' AND purpose='FIXED_ASSET'";
            case ACCUMULATED -> "type='ASSET' AND normal_balance='CREDIT' AND purpose='FIXED_ASSET'";
            case EXPENSE, LOSS -> "type='EXPENSE' AND normal_balance='DEBIT'";
            case GAIN -> "type='INCOME' AND normal_balance='CREDIT'";
            case PROCEEDS -> "type='ASSET' AND normal_balance='DEBIT' AND purpose IN ('CASH','BANK','MOBILE_MONEY')";
            case PAYMENT -> "(type='ASSET' AND normal_balance='DEBIT' AND purpose IN ('CASH','BANK','MOBILE_MONEY')) "+
                "OR (type='LIABILITY' AND normal_balance='CREDIT' AND purpose='PAYABLE')";
        };
        return jdbc.sql("SELECT id,code,name FROM gl_account WHERE sacco_id=:institution AND active AND kind='POSTING' "+
                "AND NOT gl_account_requires_loan_source(id) AND ("+condition+") AND "+
                (selected==null ? "(lower(code) LIKE :choice OR lower(name) LIKE :choice)" : "id=:choice")+
                " ORDER BY code,id OFFSET :offset LIMIT :limit")
            .param("institution",actor.getSaccoId()).param("choice",selected==null?search:selected)
            .param("offset",offset).param("limit",limit).query((r,n)->new Choice(id(r,"id"),r.getString("code"),r.getString("name"))).list();
    }

    public void insertAsset(AppUserPrincipal actor, AssetForm f, LocalDate openingOn, AssetSource source,
                            String fingerprint, OffsetDateTime now) {
        scoped("""
            INSERT INTO fixed_asset(id,sacco_id,station_id,tag,name,category,acquired_on,ready_on,cost,residual,life_months,
                opening_on,opening_depreciation,cost_account,accumulated_account,expense_account,evidence,fingerprint,
                maker_id,recorded_at,source_journal,purchase_request)
            VALUES(:id,:institution,:branch,:tag,:name,:category,:acquired,:ready,:cost,:residual,:life,:opening,
                :openingDep,:costAccount,:accumulatedAccount,:expenseAccount,:evidence,:fingerprint,:maker,:now,:source,:purchase)
            """,actor).param("id",f.getRequestKey()).param("tag",f.getTag()).param("name",f.getName())
            .param("category",f.getCategory()).param("acquired",f.getAcquiredOn()).param("ready",f.getReadyOn())
            .param("cost",f.getCost()).param("residual",f.getResidual()).param("life",f.getLifeMonths())
            .param("opening",openingOn).param("openingDep",f.getOpeningDepreciation()).param("costAccount",f.getCostAccount())
            .param("accumulatedAccount",f.getAccumulatedAccount()).param("expenseAccount",f.getExpenseAccount())
            .param("evidence",f.getEvidence()).param("fingerprint",fingerprint).param("maker",actor.getMemberId()).param("now",now)
            .param("source",source==null?null:source.journal()).param("purchase",source==null?f.getRequestKey():null).update();
    }

    public List<Due> monthly(AppUserPrincipal actor, LocalDate end, int limit) {
        return scoped("""
            SELECT * FROM (SELECT candidates.*,
                fixed_asset_expected(cost,residual,opening_depreciation,schedule_start,life_months,:through)-accumulated charge,
                fixed_asset_expected(cost,residual,opening_depreciation,schedule_start,life_months,:earlier)-accumulated earlier_charge
            FROM (
            """+AT_DATE+SCOPE+"""
                AND a.ready_on<=:through AND a.basis_on<=:through AND a.basis_reversed_on IS NULL
            ) candidates WHERE asset_state='ACTIVE' AND (latest IS NULL OR latest<:through)
            ) calculated WHERE charge>0
            ORDER BY (earlier_charge>0) DESC,tag,id LIMIT :limit
            """,actor).param("through",end).param("earlier",end.withDayOfMonth(1).minusDays(1)).param("limit",limit)
            .query((r,n)->new Due(asset(r,n),r.getBigDecimal("charge"),r.getBigDecimal("earlier_charge"))).list();
    }

    public Optional<Due> disposal(AppUserPrincipal actor, UUID id, LocalDate date) {
        return scoped("""
            SELECT a.*,
                greatest(0,fixed_asset_expected(cost,residual,opening_depreciation,schedule_start,life_months,:through-1)-accumulated) charge,
                fixed_asset_expected(cost,residual,opening_depreciation,schedule_start,life_months,:earlier)-accumulated earlier_charge
            FROM (
            """+AT_DATE+SCOPE+" AND a.id=:id AND a.basis_reversed_on IS NULL) a "+
            "WHERE asset_state IN ('NOT_READY','ACTIVE') AND (latest IS NULL OR latest<:through) "+
            "AND NOT EXISTS(SELECT 1 FROM fixed_asset_posted_event p WHERE p.asset_id=a.id AND p.reversed_on IS NULL AND p.effective_date>:through)",actor)
            .param("through",date).param("earlier",date.withDayOfMonth(1).minusDays(1)).param("id",id)
            .query((r,n)->new Due(asset(r,n),r.getBigDecimal("charge"),r.getBigDecimal("earlier_charge"))).optional();
    }

    public void saveCommand(AppUserPrincipal actor, UUID key, Kind kind, LocalDate date, String expected, String fingerprint) {
        scoped("""
            INSERT INTO fixed_asset_command(request_key,sacco_id,station_id,kind,effective_date,maker_id,expected_lines,fingerprint)
            VALUES(:key,:institution,:branch,:kind,:date,:maker,CAST(:expected AS jsonb),:fingerprint)
            """,actor).param("key",key).param("kind",kind.name()).param("date",date)
            .param("maker",actor.getMemberId()).param("expected",expected).param("fingerprint",fingerprint).update();
    }

    public void addEvents(AppUserPrincipal actor, UUID key, List<Due> dues) {
        var ids = dues.stream().map(d->d.asset().id().toString()).collect(java.util.stream.Collectors.joining(","));
        var prior = dues.stream().map(d->d.asset().accumulated().toPlainString()).collect(java.util.stream.Collectors.joining(","));
        var charges = dues.stream().map(d->d.charge().toPlainString()).collect(java.util.stream.Collectors.joining(","));
        scoped("""
            INSERT INTO fixed_asset_event(request_key,sacco_id,station_id,asset_id,prior_depreciation,depreciation)
            SELECT :key,:institution,:branch,id,prior,charge FROM unnest(
                string_to_array(:ids,',')::uuid[],string_to_array(:prior,',')::numeric[],string_to_array(:charges,',')::numeric[]
            ) AS v(id,prior,charge)
            """,actor).param("key",key).param("ids",ids).param("prior",prior).param("charges",charges).update();
    }

    public Optional<Command> command(AppUserPrincipal actor, UUID key) {
        return scoped("""
            SELECT a.maker_id,a.fingerprint,w.id workflow_id,v.id voucher_id
            FROM fixed_asset_command a
            LEFT JOIN voucher_workflow w USING(request_key,sacco_id,station_id)
            LEFT JOIN accounting_voucher v USING(request_key,sacco_id,station_id)
            WHERE
            """+SCOPE+" AND a.request_key=:key",actor).param("key",key).query((r,n)->
            new Command(id(r,"maker_id"),r.getString("fingerprint"),new Posting(id(r,"workflow_id"),id(r,"voucher_id")))).optional();
    }

    public List<Reconciliation> reconcile(AppUserPrincipal actor, LocalDate through, int offset, int limit) {
        String difference = "coalesce(l.amount,0)-coalesce(r.amount,0)";
        String order = ResourceTableSort.order("fixed-asset-reconciliation",Map.of("account","g.code","register","register_balance",
            "ledger","ledger_balance","difference",difference,"state","("+difference+"<>0)"),"g.code","("+difference+"<>0) DESC,g.code");
        return reconciliation(actor,through,offset,limit,order);
    }

    public boolean reconciled(AppUserPrincipal actor, LocalDate through) {
        return reconciliation(actor,through,0,1,"(coalesce(l.amount,0)<>coalesce(r.amount,0)) DESC,g.code")
            .stream().noneMatch(row->row.difference().signum()!=0);
    }

    private List<Reconciliation> reconciliation(AppUserPrincipal actor, LocalDate through, int offset, int limit, String order) {
        return scoped("""
            WITH assets AS (
            """+AT_DATE+SCOPE+"""
                AND a.basis_on<=:through AND (a.basis_reversed_on IS NULL OR a.basis_reversed_on>:through)
            ), registered AS (
                SELECT account,sum(amount) amount FROM (
                    SELECT cost_account account,cost amount FROM assets WHERE asset_state<>'DISPOSED'
                    UNION ALL SELECT accumulated_account,-accumulated FROM assets WHERE asset_state<>'DISPOSED'
                ) amounts GROUP BY account
            ), ledger AS (
                SELECT l.account_id account,sum(l.debit-l.credit) amount
                FROM gl_journal j JOIN gl_journal_line l ON l.journal_id=j.id
                JOIN gl_account g ON g.id=l.account_id
                WHERE j.sacco_id=:institution AND j.station_id=:branch AND j.state='POSTED' AND j.effective_date<=:through
                    AND g.type='ASSET' AND g.purpose='FIXED_ASSET'
                GROUP BY l.account_id
            )
            SELECT g.code,g.name,coalesce(r.amount,0) register_balance,coalesce(l.amount,0) ledger_balance
            FROM registered r FULL JOIN ledger l USING(account) JOIN gl_account g ON g.id=coalesce(r.account,l.account)
            ORDER BY
            """+order+" OFFSET :offset LIMIT :limit",actor).param("through",through).param("offset",offset).param("limit",limit).query((r,n)->new Reconciliation(
                r.getString("code"),r.getString("name"),r.getBigDecimal("register_balance"),r.getBigDecimal("ledger_balance"))).list();
    }

    private JdbcClient.StatementSpec scoped(String sql, AppUserPrincipal actor) {
        return jdbc.sql(sql).param("institution",actor.getSaccoId()).param("branch",actor.getStationId());
    }

    private static Asset asset(ResultSet r, int row) throws SQLException {
        return new Asset(id(r,"id"),r.getString("tag"),r.getString("name"),r.getString("category"),
            r.getObject("acquired_on",LocalDate.class),r.getObject("ready_on",LocalDate.class),r.getBigDecimal("cost"),
            r.getBigDecimal("residual"),r.getInt("life_months"),r.getObject("opening_on",LocalDate.class),
            r.getBigDecimal("opening_depreciation"),id(r,"cost_account"),id(r,"accumulated_account"),id(r,"expense_account"),
            r.getString("evidence"),r.getString("asset_state"),r.getBigDecimal("accumulated"),r.getBigDecimal("book_value"),
            id(r,"acquisition_voucher"),r.getString("acquisition_number"),id(r,"workflow_id"));
    }

    private static UUID id(ResultSet row,String name) throws SQLException { return row.getObject(name,UUID.class); }
}
