package com.sacco.mvp.dashboard.service;

import com.sacco.mvp.dashboard.dto.StaffBoard.*;
import com.sacco.mvp.dashboard.repository.StaffPortfolioRepository;
import com.sacco.mvp.dashboard.repository.StaffQueueRepository;
import com.sacco.mvp.dashboard.repository.StaffQueueRepository.Source;
import com.sacco.mvp.domain.UserClaim;
import com.sacco.mvp.security.*;
import com.sacco.mvp.service.ApplicationClock;
import com.sacco.mvp.staffoffice.model.StaffOffice;
import com.sacco.mvp.staffoffice.service.StaffOfficeService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static com.sacco.mvp.domain.UserClaim.*;

@Service @RequiredArgsConstructor @Transactional(readOnly=true)
public class StaffBoardService {
    private final StaffOfficeService offices;
    private final StaffQueueRepository queues;
    private final StaffPortfolioRepository portfolio;
    private final ApplicationClock clock;

    private record Scope(AppUserPrincipal actor,String branch,boolean all) {
        boolean has(UserClaim claim){return actor.getClaims().contains(claim.name());}
        boolean home(){return !all && actor.getStationId().equals(branch);}
        UUID officer(){return has(OTHER_OFFICER_PORTFOLIOS_VIEW)?null:actor.getMemberId();}
        boolean financial(){return has(FINANCIAL_REPORTS_VIEW) && has(LOAN_REPORTS_VIEW);}
        boolean balances(){return all?financial() && has(FINANCIAL_REPORTS_INSTITUTION):financial() || has(LOAN_RECORDING_VIEW);}
    }

    private Scope scope(AppUserPrincipal principal,String branch,boolean all){
        var actor=offices.authorize(principal);
        if(all && branch!=null)throw new AccessDeniedException("Ambiguous branch");
        var scope=new Scope(actor,branch==null?actor.getStationId():branch,all);
        if(!scope.home()){
            MissingPermissionException.requireAll(scope::has,OTHER_BRANCHES_VIEW);
            if(!all && (branch.isBlank() || branch.length()>255 || !queues.open(actor.getSaccoId(),branch)))
                throw new AccessDeniedException("Branch unavailable");
        }
        return scope;
    }

    public Page page(AppUserPrincipal principal,String branch,boolean all){
        var s=scope(principal,branch,all);
        var a=s.actor();
        var choices=s.has(OTHER_BRANCHES_VIEW)?queues.branches(a.getSaccoId()):List.<String>of();
        return new Page(a.getStationId(),s.branch(),all,!s.home(),choices,
            s.financial() || s.has(LOAN_RECORDING_VIEW),
            s.has(OTHER_BRANCHES_VIEW) && s.financial() && s.has(FINANCIAL_REPORTS_INSTITUTION), shortcuts(s));
    }

    private List<Shortcut> shortcuts(Scope s){
        var links=new ArrayList<Shortcut>();
        if(s.home()){
            if(s.has(ACCOUNTING_BUSINESS_CREATE)){
                links.add(new Shortcut("receipt","/finance/vouchers/receipts/new"));
                links.add(new Shortcut("payment","/finance/vouchers/payments/new"));
            }
            if(s.has(ACCOUNTING_JOURNALS_CREATE))links.add(new Shortcut("journal","/finance/vouchers/journals/new"));
            if(s.has(LOAN_RECORDING_CREATE))links.add(new Shortcut("application","/finance/loan-records/new"));
            if(s.has(CLIENT_ONBOARDING_VIEW)&&s.has(CLIENT_ONBOARDING_CREATE))links.add(new Shortcut("client","/finance/clients/onboarding/new"));
            if(s.has(GROUP_LENDING_CREATE))links.add(new Shortcut("group","/finance/groups/new"));
            if(s.has(SUPPORT_CREATE)&&s.has(SUPPORT_VIEW))links.add(new Shortcut("request","/admin/support"));
        }
        return List.copyOf(links);
    }

    public Portfolio portfolio(AppUserPrincipal principal,String branch,boolean all){
        var s=scope(principal,branch,all);
        if(all)MissingPermissionException.requireAll(s::has,FINANCIAL_REPORTS_VIEW,LOAN_REPORTS_VIEW,FINANCIAL_REPORTS_INSTITUTION);
        if(!s.balances())throw new MissingPermissionException(List.of(List.of(LOAN_RECORDING_VIEW),
            List.of(FINANCIAL_REPORTS_VIEW,LOAN_REPORTS_VIEW).stream().filter(c->!s.has(c)).toList()));
        var now=clock.now();
        return portfolio.read(s.actor().getSaccoId(),s.branch(),all,s.officer(),now.toLocalDate(),now.toString());
    }

    private static final Map<String,String> LINKS=Map.ofEntries(
        Map.entry("profiles","/finance/clients/onboarding?status=DRAFT"),
        Map.entry("drafts","/finance/loan-records?state=DRAFT"),
        Map.entry("adjustments","/finance/loan-adjustments?state=PENDING"),
        Map.entry("loans","/finance/loan-records?state=SUBMITTED"),
        Map.entry("funding","/disbursement/loan-applications"),
        Map.entry("accounts","/finance/accounts/versions?state=PENDING"),
        Map.entry("vouchers","/finance/approval?category=INITIATED"),
        Map.entry("posting","/finance/approval?category=READY"),
        Map.entry("errors","/finance/approval?category=ERROR"),
        Map.entry("penalties","/finance/overdue-penalties?tab=REVIEW"),
        Map.entry("collections","/finance/credit/collections"),
        Map.entry("support","/admin/incidents"));

    public Work work(AppUserPrincipal principal,String branch,boolean all){
        var s=scope(principal,branch,all);
        var a=s.actor();
        var now=clock.now();
        var officesByGroup=new HashMap<String,StaffOffice>();
        StaffOffice.assigned(a.getStaffRoles()).forEach(o->officesByGroup.put(o.getGroup().name(),o));
        var sources=EnumSet.noneOf(Source.class);
        if(s.has(CLIENT_ONBOARDING_VIEW))sources.add(Source.PROFILES);
        if(s.has(LOAN_RECORDING_VIEW))sources.addAll(List.of(Source.REVIEW,Source.DRAFTS));
        if(s.has(LOAN_ADJUSTMENTS_VIEW))sources.add(Source.ADJUSTMENTS);
        if(s.has(DISBURSEMENT_QUEUE_VIEW)||s.has(DISBURSEMENT_QUEUE_DISBURSE))sources.add(Source.FUNDING);
        if(s.has(LOAN_PENALTIES_VIEW))sources.add(Source.PENALTIES);
        if(s.has(ACCOUNTING_ACCOUNTS_VIEW)&&s.has(ACCOUNTING_ACCOUNT_APPROVAL_VIEW))sources.add(Source.ACCOUNTS);
        if(s.has(SUPPORT_VIEW))sources.add(Source.SUPPORT);
        if(s.has(COLLECTIONS_VIEW))sources.add(Source.COLLECTIONS);
        var types=new ArrayList<String>();
        var createTypes=new ArrayList<String>();
        if(s.has(ACCOUNTING_BUSINESS_VIEW))types.addAll(List.of("RECEIPT","PAYMENT"));
        if(s.has(ACCOUNTING_JOURNALS_VIEW))types.add("JOURNAL");
        if(s.has(ACCOUNTING_BUSINESS_CREATE))createTypes.addAll(List.of("RECEIPT","PAYMENT"));
        if(s.has(ACCOUNTING_JOURNALS_CREATE))createTypes.add("JOURNAL");
        if(s.has(VOUCHER_WORKSPACE_VIEW)&&!types.isEmpty())sources.add(Source.VOUCHERS);
        var params=new HashMap<String,Object>();
        params.put("canEditClient",s.has(CLIENT_ONBOARDING_UPDATE));
        params.put("groupExecute",s.has(GROUP_LENDING_EXECUTE));
        params.put("canRecord",s.has(LOAN_RECORDING_CREATE));
        params.put("adjust",s.has(LOAN_ADJUSTMENTS_APPROVE));
        params.put("groupPost",s.has(GROUP_LENDING_POST));
        params.put("groupReverse",s.has(GROUP_LENDING_REVERSE));
        params.put("org",a.getSaccoId());
        params.put("branch",s.branch());
        params.put("all",all);
        params.put("home",s.home());
        params.put("officer",s.officer());
        params.put("zone",clock.zoneId().getId());
        params.put("user",a.getMemberId());
        params.put("actorText",a.getMemberId().toString());
        params.put("groups",officesByGroup.keySet());
        params.put("roles",a.getStaffRoles().stream().map(Enum::name).toList());
        params.put("groupView",s.has(GROUP_LENDING_VIEW));
        params.put("verify",s.has(LOAN_RECORDING_VERIFY));
        params.put("approve",s.has(LOAN_RECORDING_APPROVE)||s.has(LOAN_RECORDING_REJECT));
        params.put("fund",s.has(DISBURSEMENT_QUEUE_DISBURSE));
        params.put("penaltyVerify",s.has(LOAN_PENALTIES_VERIFY));
        params.put("resumeVerify",s.has(LOAN_PENALTIES_RESUME_VERIFY));
        params.put("support",s.has(SUPPORT_UPDATE));
        params.put("accountReview",s.has(ACCOUNTING_ACCOUNT_APPROVAL_APPROVE)||s.has(ACCOUNTING_ACCOUNT_APPROVAL_REJECT));
        params.put("claims",a.getClaims());
        params.put("types",types);
        params.put("today",now.toLocalDate());
        params.put("post",s.has(VOUCHER_WORKSPACE_POST));
        params.put("edit",s.has(VOUCHER_WORKSPACE_UPDATE));
        params.put("createTypes",createTypes.isEmpty()?List.of("NONE"):createTypes);
        var mine=new ArrayList<Item>();
        var team=new TreeMap<String,Item>();
        var byBranch=new TreeMap<String,Long>();
        if(all)queues.branches(a.getSaccoId()).forEach(id->byBranch.put(id,0L));
        for(var row:queues.read(sources,params)){
            String key=row.task(),href=LINKS.get(key);
            if(s.home()&&row.mine()>0){
                var office=officesByGroup.get(row.reviewGroup());
                if(office!=null)href=office.getBase()+"/queue";
                mine.add(new Item(key,office==null?null:office.getGroup().name(),row.mine(),days(row.personalOldest(),now),href));
            }
            if(all)byBranch.merge(row.station(),row.total(),Long::sum);
            team.merge(key,new Item(key,null,row.total(),days(row.oldest(),now),s.home()?LINKS.get(key):null),
                (x,y)->new Item(key,null,x.count()+y.count(),x.days()==null?y.days():y.days()==null?x.days():Long.valueOf(Math.max(x.days(),y.days())),x.href()));
        }
        var oldest=Comparator.comparing(Item::days,Comparator.nullsLast(Comparator.reverseOrder())).thenComparing(Item::key);
        return new Work(mine.stream().sorted(oldest).toList(),team.values().stream().sorted(oldest).toList(),
            byBranch.entrySet().stream().sorted(Map.Entry.<String,Long>comparingByValue().reversed()).map(e->new Branch(e.getKey(),e.getValue())).toList(),
            shortcuts(s),s.has(OTHER_BRANCHES_VIEW),now.toString());
    }

    private static Long days(LocalDate date,OffsetDateTime now){
        return date==null?null:Math.max(0,ChronoUnit.DAYS.between(date,now.toLocalDate()));
    }
}
