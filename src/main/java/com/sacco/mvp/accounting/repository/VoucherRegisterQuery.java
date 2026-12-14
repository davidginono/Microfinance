package com.sacco.mvp.accounting.repository;

import com.sacco.mvp.accounting.dto.RegisterSort;
import com.sacco.mvp.accounting.dto.VoucherDtos.Filter;
import com.sacco.mvp.accounting.dto.VoucherDtos.RegisterRow;
import com.sacco.mvp.accounting.dto.VoucherDtos.RegisterScope;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Shared filters and page ordering for each posted register and its approved individual vouchers. */
final class VoucherRegisterQuery {
    private static final String POSTED = """
        select p.id,p.sacco_id,p.station_id,p.number,p.effective_date,p.party,p.reference,p.transaction_count,p.total,
               case when p.reverses_id is not null then 'REVERSAL' when p.reversed_by is not null then 'REVERSED' else 'POSTED' end status,
               false approval_record,false postable
        from (%s) p
        """;
    private static final String APPROVALS = """
        select w.id,w.sacco_id,w.station_id,w.number,nullif(i.form_json->>'effectiveDate','')::date,
               coalesce(i.form_json->>'party',''),coalesce(i.form_json->>'reference',''),
               jsonb_array_length(i.form_json->'rows'),w.total,
               case when w.posting='FAILED' then 'POSTING_FAILED' else 'APPROVED_NOT_POSTED' end,true,
               coalesce(w.owner_id=?::uuid,false)
        from voucher_workflow w
        join voucher_workflow_item i on (i.workflow_id,i.sacco_id,i.station_id)=(w.id,w.sacco_id,w.station_id)
           and i.line=1 and i.voucher_id is null
        where w.sacco_id=? and w.station_id=? and w.type=? and w.scope='SINGLE' and (? or w.owner_id=?)
          and w.approval in ('WORKFLOW_APPROVED','MANUALLY_APPROVED') and w.validation='VALIDATED'
          and w.posting in ('NOT_POSTED','FAILED')
        """;
    private static final String POSTED_APPROVAL_NUMBER = """
        or (not v.approval_record and exists(
            select 1 from voucher_workflow_item i
            join voucher_workflow w on (w.id,w.sacco_id,w.station_id)=(i.workflow_id,i.sacco_id,i.station_id)
            where i.voucher_id=v.id and i.sacco_id=v.sacco_id and i.station_id=v.station_id
              and w.scope='SINGLE' and (? or w.owner_id=?) and strpos(lower(w.number),?)>0
        ))
        """;
    private static final Map<String,String> SORT_COLUMNS = Map.of("number","v.number","date","v.effective_date",
        "party","v.party","reference","nullif(v.reference,v.number)","transactions","v.transaction_count",
        "amount","v.total","status","v.status");

    private VoucherRegisterQuery() {}

    static List<RegisterRow> list(JdbcTemplate jdbc, RegisterScope scope, Filter filter,
                                  String postedSql, List<?> postedArgs) {
        var args = new ArrayList<Object>(postedArgs);
        String sources = POSTED.formatted(postedSql) + """
             union all select v.id,v.sacco_id,v.station_id,v.number,v.effective_date,v.party,v.description,
                 jsonb_array_length(v.lines),v.total,'IMPORTED',false,false
             from branch_migration_document v
             where v.sacco_id=? and v.station_id=? and v.type=? and (not v.has_loan or ?) and (not v.has_group or ?)
               and (v.client_id is null or portfolio_client_visible(v.sacco_id,v.station_id,v.client_id,?))
            """;
        args.addAll(List.of(scope.institution(),scope.branch(),scope.type().name(),scope.viewLoans(),scope.viewGroups()));
        args.add(scope.officer());
        if (scope.canViewApprovals() && (filter.status().isEmpty() || isApprovalStatus(filter.status()))) {
            sources += " union all " + APPROVALS;
            args.add(scope.postingMaker());
            args.addAll(List.of(scope.institution(),scope.branch(),scope.type().name()));
            args.add(scope.allApprovals());
            args.add(scope.approvalOwner());
        }
        String search = filter.search().toLowerCase(Locale.ROOT);
        String searchAlias = "";
        args.add(search);
        args.add(search);
        if (scope.canViewApprovals() && !search.isBlank() && !isApprovalStatus(filter.status())) {
            searchAlias = POSTED_APPROVAL_NUMBER;
            args.add(scope.allApprovals());
            args.add(scope.approvalOwner());
            args.add(search);
        }
        args.add(filter.from());
        args.add(filter.from());
        args.add(filter.through());
        args.add(filter.through());
        args.add(filter.status());
        args.add(filter.status());
        args.add(filter.size()+1);
        args.add(filter.page()*filter.size());
        return jdbc.query("select v.* from ("+sources+") v "+"""
            where (?='' or strpos(lower(v.number||' '||v.party||' '||v.reference),?)>0 %s)
              and (?::date is null or v.effective_date>=?::date) and (?::date is null or v.effective_date<=?::date)
              and (?='' or v.status=?)
            """.formatted(searchAlias)+" order by "+RegisterSort.order(filter.sort(),SORT_COLUMNS,"v.id","accounting-vouchers-register-1")+" limit ? offset ?",
            (r,n)->new RegisterRow(r.getObject("id",UUID.class),r.getString("number"),
                r.getObject("effective_date",LocalDate.class),r.getString("party"),r.getString("reference"),
                r.getInt("transaction_count"),r.getBigDecimal("total"),r.getString("status"),
                r.getBoolean("approval_record"),r.getBoolean("postable")),
            args.toArray());
    }

    private static boolean isApprovalStatus(String status) {
        return "APPROVED_NOT_POSTED".equals(status) || "POSTING_FAILED".equals(status);
    }
}
