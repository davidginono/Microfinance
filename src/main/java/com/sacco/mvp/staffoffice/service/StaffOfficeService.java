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
import com.sacco.mvp.staffoffice.dto.OfficeWork;
import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.QueueReview;
import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.QueueReviewEvidence;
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

    public record View(StaffOffice office,Page work,boolean canApprove,boolean canReject,boolean canVerify) {}
    public record ReviewPreview(QueueReview target,QueueReviewEvidence evidence,boolean canExportAgreement) {}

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
        var permissions = source == null ? null : ACTIVITY_PERMISSIONS.get(source);
        if (permissions == null) throw new AccessDeniedException("Activity unavailable");
        access.requirePermissionOptions(actor, permissions);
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
        return queue(principal,slug,search,sort,page,null);
    }

    @Transactional(readOnly=true)
    public View queue(AppUserPrincipal principal,String slug,String search,String sort,int page,ReviewFilter filter) {
        var actor=authorize(principal);
        var office=assignedOffice(actor,slug);
        String order=sort.isBlank()?"number":sort;
        if(search==null || search.length()>100
            || page<0 || page>10000 || !OfficeWork.REVIEW_SORTS.contains(order))
            throw new IllegalArgumentException("office.invalidFilter");
        access.requirePermissionOptions(actor, LOAN_REVIEW_PERMISSIONS);
        var work=filter==null?reviews.officeReviews(actor,office.getGroup(),search,order,page):
            reviews.officeReviews(actor,office.getGroup(),search,order,page,filter);
        var navigation=new Navigation(office,search,order,page,filter==null?ReviewFilter.EMPTY:filter);
        var rows=work.rows().stream().map(t->new Task(t.number(),t.name(),t.stateKey(),t.amount(),
            t.href()==null?null:navigation.attach(t.href()),t.reviewGroup(),t.review())).toList();
        return new View(office,new Page(rows,page,work.hasNext()),has(actor,"LOAN_RECORDING_APPROVE"),has(actor,"LOAN_RECORDING_REJECT"),has(actor,"LOAN_RECORDING_VERIFY"));
    }

    private static StaffOffice assignedOffice(AppUserPrincipal actor,String slug) {
        return StaffOffice.fromSlug(slug).filter(StaffOffice.assigned(actor.getStaffRoles())::contains)
            .orElseThrow(()->new AccessDeniedException("Office unavailable"));
    }

    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public ReviewPreview reviewPreview(AppUserPrincipal principal,String slug,UUID loan,String decision) {
        var actor=authorize(principal);
        var office = assignedOffice(actor, slug);
        access.requirePermissionOptions(actor, LOAN_REVIEW_PERMISSIONS);
        var target=reviews.queueReview(actor,office.getGroup(),loan);
        if(decision!=null && !target.review().canDecide(decision)) {
            switch (decision) {
                case "APPROVE" -> actor.requireClaims(UserClaim.LOAN_RECORDING_APPROVE);
                case "REJECT" -> actor.requireClaims(UserClaim.LOAN_RECORDING_REJECT);
                case "VERIFY", "RETURN" -> actor.requireClaims(UserClaim.LOAN_RECORDING_VERIFY);
            }
            throw new AccessDeniedException("Loan decision unavailable");
        }
        return new ReviewPreview(target,loans.queueReviewEvidence(actor,loan),
            actor.getClaims().containsAll(Set.of("LOAN_DOCUMENTS_VIEW","LOAN_DOCUMENTS_EXPORT")));
    }

    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public LoanAttachmentService.AttachmentResource reviewAttachment(AppUserPrincipal principal,String slug,UUID loan,String file) {
        var actor=authorize(principal);
        var office=assignedOffice(actor,slug);
        access.requirePermissionOptions(actor,LOAN_REVIEW_PERMISSIONS);
        return loans.reviewAttachment(actor,reviews.queueReview(actor,office.getGroup(),loan),file);
    }

    @Transactional(timeout=60)
    public String decide(AppUserPrincipal principal,String slug,UUID loan,UUID request,int step,UUID key,String decision,String reason) {
        var actor=authorize(principal);
        var office = assignedOffice(actor, slug);
        access.requirePermissionOptions(actor, LOAN_REVIEW_PERMISSIONS);
        return reviews.decideFromQueue(actor,office.getGroup(),loan,request,step,key,decision,reason);
    }

    private static final List<List<String>> LOAN_REVIEW_PERMISSIONS = List.of(
        List.of("LOAN_RECORDING_VIEW", "LOAN_RECORDING_APPROVE"),
        List.of("LOAN_RECORDING_VIEW", "LOAN_RECORDING_REJECT"),
        List.of("LOAN_RECORDING_VIEW", "LOAN_RECORDING_VERIFY"));

    private static final List<List<String>> VOUCHER_PERMISSIONS = List.of(
        List.of("VOUCHER_WORKSPACE_VIEW", "ACCOUNTING_BUSINESS_VIEW"),
        List.of("VOUCHER_WORKSPACE_VIEW", "ACCOUNTING_JOURNALS_VIEW"));
    private static final Map<String,List<List<String>>> ACTIVITY_PERMISSIONS = Map.ofEntries(
        Map.entry("loan-reviews", LOAN_REVIEW_PERMISSIONS),
        Map.entry("voucher-reviews", VOUCHER_PERMISSIONS),
        Map.entry("vouchers", VOUCHER_PERMISSIONS),
        Map.entry("account-reviews", List.of(
            List.of("ACCOUNTING_ACCOUNTS_VIEW", "ACCOUNTING_ACCOUNT_APPROVAL_VIEW", "ACCOUNTING_ACCOUNT_APPROVAL_APPROVE"),
            List.of("ACCOUNTING_ACCOUNTS_VIEW", "ACCOUNTING_ACCOUNT_APPROVAL_VIEW", "ACCOUNTING_ACCOUNT_APPROVAL_REJECT"))),
        Map.entry("accounts", List.of(List.of("ACCOUNTING_ACCOUNTS_VIEW"))),
        Map.entry("clients", List.of(List.of("CLIENT_ONBOARDING_VIEW"))),
        Map.entry("funding", List.of(List.of("DISBURSEMENT_QUEUE_VIEW"), List.of("DISBURSEMENT_QUEUE_DISBURSE"))),
        Map.entry("collections", List.of(List.of("COLLECTIONS_VIEW"))),
        Map.entry("collateral", List.of(List.of("COLLATERAL_VIEW"))),
        Map.entry("staff", List.of(List.of("USER_ACCESS_VIEW"))),
        Map.entry("support", List.of(List.of("SUPPORT_VIEW"))));

    private Map<String,String> activityLinks(AppUserPrincipal a,StaffOffice office) {
        var links=new LinkedHashMap<String,String>();
        links.put("loan-reviews",office.getBase()+"/queue");
        links.put("voucher-reviews","/finance/approval?category=INITIATED");
        links.put("vouchers","/finance/approval");
        links.put("account-reviews","/finance/accounts/versions?state=PENDING");
        links.put("accounts","/finance/accounts/versions?state=DRAFT");
        links.put("clients","/finance/clients/onboarding");
        links.put("funding","/disbursement/loan-applications");
        links.put("collections","/finance/credit/collections");
        links.put("collateral","/finance/credit/collateral");
        links.put("staff","/admin/users");
        links.put("support","/admin/incidents");
        links.keySet().removeIf(source -> ACTIVITY_PERMISSIONS.get(source).stream().noneMatch(a.getClaims()::containsAll));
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
