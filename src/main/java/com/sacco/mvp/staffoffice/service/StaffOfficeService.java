package com.sacco.mvp.staffoffice.service;

import com.sacco.mvp.accounting.approval.service.VoucherWorkflowService;
import com.sacco.mvp.accounting.loans.service.LoanGroupApprovalService;
import com.sacco.mvp.accounting.loans.service.LoanRecordingService;
import com.sacco.mvp.accounting.service.AccountOfficeWorkService;
import com.sacco.mvp.clients.onboarding.service.OnboardingService;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.lending.controls.service.CreditControlService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.*;
import com.sacco.mvp.staffoffice.dto.OfficeWork.*;
import com.sacco.mvp.staffoffice.model.StaffOffice;
import com.sacco.mvp.staffoffice.dto.PersonalDashboard;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service @RequiredArgsConstructor
public class StaffOfficeService {
    private final MemberDirectoryService members;
    private final UserClaimService claims;
    private final SaccoRegistryService institutions;
    private final AccessControlService access;
    private final LoanGroupApprovalService reviews;
    private final LoanRecordingService loans;
    private final VoucherWorkflowService vouchers;
    private final AccountOfficeWorkService accounts;
    private final OnboardingService clients;
    private final CreditControlService credit;
    private final AdminOfficeWorkService administration;
    private final AdminService admin;

    public record View(StaffOffice office,boolean canReview,Page work) {}

    /** Validate the live assignment even for staff with an explicitly empty permission set. */
    private AppUserPrincipal authorize(AppUserPrincipal actor) {
        if(!access.staffDashboardAccess(actor))
            throw new AccessDeniedException("Office unavailable");
        var current=members.find(actor.getMemberId()).filter(Member::isStaffAccessActive)
            .filter(m->m.getStatus()==MemberStatus.ACTIVE && Objects.equals(m.getSaccoId(),actor.getSaccoId())
                && Objects.equals(m.getStationId(),actor.getStationId())
                && StaffOffice.assigned(m.getActiveStaffRolesResolved()).equals(StaffOffice.assigned(actor.getStaffRoles())))
            .orElseThrow(()->new AccessDeniedException("Staff assignment changed; sign in again"));
        if(institutions.findActiveSacco(actor.getSaccoId()).isEmpty()
            || institutions.findStation(actor.getSaccoId(),actor.getStationId()).filter(SaccoStation::isActive)
                .filter(s->s.getAccessStatus()==SaccoAccessStatus.ACTIVE).isEmpty())
            throw new AccessDeniedException("Assigned office unavailable");
        var live=EnumSet.noneOf(UserClaim.class);
        claims.effectiveClaims(current.getId(),current.getActiveStaffRolesResolved(),false).stream()
            .filter(c->actor.getClaims().contains(c.name())).forEach(live::add);
        return new AppUserPrincipal(current,live);
    }

    @Transactional(readOnly=true)
    public void requireOffice(AppUserPrincipal principal,String slug) {
        var actor=authorize(principal);
        if(StaffOffice.fromSlug(slug).filter(o->StaffOffice.assigned(actor.getStaffRoles()).contains(o)).isEmpty())
            throw new AccessDeniedException("Office unavailable");
    }

    @Transactional(readOnly=true)
    public PersonalDashboard.View dashboard(AppUserPrincipal principal) {
        var actor=authorize(principal);
        var overview=access.canAccessAdminArea(actor)&&has(actor,"ADMIN_DASHBOARD_VIEW")
            ?admin.dashboard(actor.getSaccoId(),actor.getStationId(),actor.getMemberId()):null;
        return new PersonalDashboard.View(activities(actor),overview,
            actor.getMemberId()+"|"+actor.getSaccoId()+"|"+actor.getStationId()+"|personal");
    }

    /** Role-specific review counts remain separate; shared work is read only once. */
    @Transactional(readOnly=true)
    public PersonalDashboard.Summary activity(AppUserPrincipal principal,String source) {
        var actor=authorize(principal);
        var definition=activities(actor).stream().filter(s->s.key().equals(source)).findFirst()
            .orElseThrow(()->new AccessDeniedException("Activity unavailable"));
        var counts=new ArrayList<PersonalDashboard.Count>();
        for(var destination:definition.destinations()) {
            var office=StaffOffice.fromSlug(destination.office()).orElseThrow();
            var first=activityWork(actor,office,source);
            counts.add(new PersonalDashboard.Count(destination.office(),first.rows().size(),first.hasNext()));
        }
        return new PersonalDashboard.Summary(source,List.copyOf(counts));
    }

    private List<PersonalDashboard.Activity> activities(AppUserPrincipal actor) {
        var definitions=new LinkedHashMap<String,List<PersonalDashboard.Destination>>();
        for(var office:StaffOffice.assigned(actor.getStaffRoles()))for(var activity:activityLinks(actor,office).entrySet()) {
            String source=activity.getKey();
            var destinations=definitions.computeIfAbsent(source,key->new ArrayList<>());
            if(destinations.isEmpty()||Set.of("loan-reviews","voucher-reviews").contains(source))
                destinations.add(new PersonalDashboard.Destination(office.getSlug(),office.getLabelKey(),activity.getValue()));
        }
        var priority=List.of("loan-reviews","voucher-reviews","account-reviews");
        return definitions.entrySet().stream()
            .sorted(Comparator.comparingInt(e->{int n=priority.indexOf(e.getKey());return n<0?priority.size():n;}))
            .map(e->new PersonalDashboard.Activity(e.getKey(),"office.source."+e.getKey(),List.copyOf(e.getValue()))).toList();
    }

    @Transactional(readOnly=true)
    public View queue(AppUserPrincipal principal,String slug,String search,String sort,int page) {
        var office=StaffOffice.fromSlug(slug).orElseThrow(()->new AccessDeniedException("Office unavailable"));
        var actor=authorize(principal);
        if(!StaffOffice.assigned(actor.getStaffRoles()).contains(office))throw new AccessDeniedException("Office unavailable");
        if(search==null || search.length()>100
            || page<0 || page>10000 || !Set.of("","number","number_desc","newest","oldest").contains(sort))
            throw new IllegalArgumentException("office.invalidFilter");
        if(!canReviewLoans(actor))return new View(office,false,Page.empty(0));
        String order=sort.isBlank()?"number":sort;
        var work=reviews.officeReviews(actor,office.getGroup(),search,order,page);
        var navigation=new Navigation(office,search,order,page);
        var rows=work.rows().stream().map(t->new Task(t.number(),t.name(),t.stateKey(),t.amount(),
            t.href()==null?null:navigation.attach(t.href()),t.reviewGroup())).toList();
        return new View(office,true,new Page(rows,page,work.hasNext()));
    }

    private static boolean canReviewLoans(AppUserPrincipal a) {
        return has(a,"LOAN_RECORDING_VIEW") && hasAny(a,"LOAN_RECORDING_APPROVE","LOAN_RECORDING_REJECT");
    }
    private Map<String,String> activityLinks(AppUserPrincipal a,StaffOffice office) {
        var links=new LinkedHashMap<String,String>();
        if(canReviewLoans(a))links.put("loan-reviews",office.getBase()+"/queue");
        if(has(a,"VOUCHER_WORKSPACE_VIEW") && hasAny(a,"ACCOUNTING_BUSINESS_VIEW","ACCOUNTING_JOURNALS_VIEW")) {
            links.put("voucher-reviews","/finance/approval?category=INITIATED");
            links.put("vouchers","/finance/approval");
        }
        if(has(a,"ACCOUNTING_ACCOUNTS_VIEW")) {
            if(has(a,"ACCOUNTING_ACCOUNT_APPROVAL_VIEW")&&hasAny(a,"ACCOUNTING_ACCOUNT_APPROVAL_APPROVE","ACCOUNTING_ACCOUNT_APPROVAL_REJECT"))
                links.put("account-reviews","/finance/accounts/versions?state=PENDING");
            links.put("accounts","/finance/accounts/versions?state=DRAFT");
        }
        if(has(a,"CLIENT_ONBOARDING_VIEW"))links.put("clients","/finance/clients/onboarding");
        if(hasAny(a,"DISBURSEMENT_QUEUE_VIEW","DISBURSEMENT_QUEUE_DISBURSE"))links.put("funding","/disbursement/loan-applications");
        if(has(a,"COLLECTIONS_VIEW"))links.put("collections","/finance/credit/collections");
        if(has(a,"COLLATERAL_VIEW"))links.put("collateral","/finance/credit/collateral");
        if(has(a,"USER_ACCESS_VIEW"))links.put("staff","/admin/users");
        if(has(a,"SUPPORT_VIEW"))links.put("support","/admin/incidents");
        var priority=switch(office) {
            case ICT_MANAGER->List.of("staff","support");
            case CUSTOMER_CARE->List.of("clients","support");
            case CHIEF_ACCOUNTANT,FINANCE_MANAGER,ACCOUNTS_CLERK,ACCOUNTS_CLERK_2->List.of("voucher-reviews","account-reviews","vouchers","accounts","funding");
            default->List.of("loan-reviews","collections");
        };
        var ordered=new LinkedHashMap<String,String>();
        for(var source:priority)if(links.containsKey(source))ordered.put(source,links.get(source));
        links.forEach(ordered::putIfAbsent);
        return ordered;
    }
    private static boolean has(AppUserPrincipal a,String claim) {return a.getClaims().contains(claim);}
    private static boolean hasAny(AppUserPrincipal a,String... values) {return Arrays.stream(values).anyMatch(c->has(a,c));}

    private Page activityWork(AppUserPrincipal a,StaffOffice office,String source) {
        String search="",sort="number";
        int page=0;
        return switch(source) {
            case "loan-reviews"->reviews.officeReviews(a,office.getGroup(),search,sort,page);
            case "voucher-reviews","vouchers"->vouchers.officeWork(a,office,source.equals("voucher-reviews"),search,sort,page);
            case "account-reviews","accounts"->accounts.read(a,source.equals("account-reviews"),search,sort,page);
            case "staff","support"->administration.read(a,source.equals("staff"),search,sort,page);
            case "clients"->{var p=clients.clients(a,search,"",page,"number_asc");yield new Page(p.rows().stream().map(r->new Task(r.number(),r.name(),"kyc.state."+r.state(),null,"/finance/clients/onboarding/"+r.id())).toList(),page,p.hasNext());}
            case "funding"->loans.officeFunding(a,search,sort,page);
            case "collections"->{var p=credit.cases(a,search,page,"loan_asc");yield new Page(p.rows().stream().map(r->new Task(r.loanNumber(),r.borrower(),"credit.state."+r.state(),r.arrears(),"/finance/credit/collections/"+r.id())).toList(),page,p.hasNext());}
            case "collateral"->{var p=credit.assets(a,search,page,"code_asc");yield new Page(p.rows().stream().map(r->new Task(r.code(),r.description(),"office.recorded",r.value(),"/finance/credit/collateral/"+r.id())).toList(),page,p.hasNext());}
            default->throw new AccessDeniedException("Queue unavailable");
        };
    }

}
