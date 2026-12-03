package com.sacco.mvp.accounting.loans.service;

import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.*;
import com.sacco.mvp.accounting.loans.repository.LoanRecordingRepository;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.*;
import com.sacco.mvp.staffoffice.dto.OfficeWork;
import com.sacco.mvp.staffoffice.model.StaffOffice;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import java.util.*;

@Service @RequiredArgsConstructor
public class LoanGroupApprovalService {
    private final LoanRecordingRepository records;
    private final GeneralLedgerService access;
    private final MemberDirectoryService members;
    private final AuditService audit;
    private final ApplicationClock clock;
    private final ObjectMapper json;
    private final LoanRecordingService recording;
    private final SaccoConfigurationService products;

    @Transactional(readOnly=true)
    public com.sacco.mvp.staffoffice.dto.OfficeWork.Page officeReviews(AppUserPrincipal a,Position group,String search,String sort,int page) {
        return officeReviews(a,group,search,sort,page,null);
    }

    @Transactional(readOnly=true)
    public OfficeWork.Page officeReviews(AppUserPrincipal a,Position group,String search,String sort,int page,OfficeWork.ReviewFilter filter) {
        requireOfficeReview(a,group);
        require(search!=null&&search.length()<=100&&page>=0&&page<=10000&&OfficeWork.REVIEW_SORTS.contains(sort),"filter");
        var rows=filter==null?records.officeReviews(a,group,search,sort,page):records.officeReviews(a,group,search,sort,page,filter);
        return new OfficeWork.Page(rows.stream().limit(25).toList(),page,rows.size()>25);
    }

    private void requireOfficeReview(AppUserPrincipal a,Position group) {
        access.requireActor(a,"LOAN_RECORDING_VIEW");
        try {
            access.requireActor(a,"LOAN_RECORDING_APPROVE");
        } catch(AccessDeniedException noApproval) {
            access.requireActor(a,"LOAN_RECORDING_REJECT");
        }
        if(StaffOffice.assigned(currentGroups(a)).stream().noneMatch(o->o.getGroup()==group))
            throw new AccessDeniedException("Current approval group required");
    }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.ReviewArchive archive(AppUserPrincipal actor, String search, String sort, int page) {
        access.requireActor(actor,"LOAN_RECORDING_VIEW");
        require(search!=null && search.length()<=100 && page>=0 && page<=10000 &&
            Set.of("newest","oldest","number","number_desc","client","client_desc","status","status_desc").contains(sort),"filter");
        String query=search.strip().toLowerCase(java.util.Locale.ROOT);
        var rows=records.reviewedLoans(actor,query,sort,page);
        return new com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.ReviewArchive(
            rows.stream().limit(25).toList(),records.reviewedLoanCount(actor,query),page,rows.size()>25);
    }

    @Transactional(readOnly=true)
    public GroupRuleForm customRule(AppUserPrincipal a) {
        access.requireActor(a,"APPROVAL_FLOW_VIEW");
        return rule(a,products.customApprovalReference(a.getSaccoId()));
    }
    @Transactional
    public void saveCustomRule(AppUserPrincipal a,GroupRuleForm form) {
        access.requireActor(a,"APPROVAL_FLOW_VIEW");access.requireActor(a,"APPROVAL_FLOW_CONFIGURE");
        form.setProductId(products.ensureCustomApprovalReference(a.getSaccoId()));
        saveRule(a,form);
    }
    @Transactional(readOnly=true)
    public GroupLoan loan(AppUserPrincipal a,UUID id){access.requireActor(a,"LOAN_RECORDING_VIEW");return records.groupLoan(a,id,false);}
    @Transactional(readOnly=true)
    public GroupRuleForm rule(AppUserPrincipal a,UUID product) {
        access.requireActor(a,"APPROVAL_FLOW_VIEW");
        var f=new GroupRuleForm();f.setProductId(product);
        if(product!=null) {
            records.filterProduct(a,product).orElseThrow(()->invalid("product"));
            records.groupRule(a,product).ifPresent(r->{f.setExpectedRevision(r.revision());for(var s:steps(r.steps())){f.getGroups().add(s.group());f.getApprovals().add(s.approvals());}});
            var direct=records.directRule(a,product).orElse(new DirectRule(null,0,false,null,null));
            f.setDirectEnabled(direct.enabled());
            f.setDirectRevision(direct.revision());
            f.setDirectMaker(direct.maker());
            f.setDirectFunder(direct.funder());
        }
        return f;
    }

    @Transactional
    public void saveProductRule(AppUserPrincipal a,GroupRuleForm form) {
        if(form.getExpectedRevision()>0 || form.getGroups().stream().anyMatch(Objects::nonNull)
            || !form.isDirectEnabled() && form.getDirectRevision()==0)saveRule(a,form);
        recording.configureDirect(a,form.getProductId(),form.getDirectRevision(),form.isDirectEnabled(),
            form.getDirectMaker(),form.getDirectFunder());
    }
    @Transactional(readOnly=true)
    public ReviewStaffing staffing(AppUserPrincipal actor,GroupRuleForm saved) {
        access.requireActor(actor,"APPROVAL_FLOW_VIEW");
        if(saved.getExpectedRevision()==0)return null;
        var plan=new ArrayList<GroupStep>();
        for(int i=0;i<saved.getGroups().size();i++)plan.add(new GroupStep(saved.getGroups().get(i),saved.getApprovals().get(i)));
        var candidates=records.groupCandidates(actor,null,json.writeValueAsString(plan.stream().map(GroupStep::group).distinct().toList()));
        return staffing(plan,candidates);
    }

    private static ReviewStaffing staffing(List<GroupStep> plan, Map<Position,List<UUID>> candidates) {
        var slots=new ArrayList<Position>();
        for(var step:plan)for(int i=0;i<step.approvals();i++)slots.add(step.group());
        var assigned=new HashMap<UUID,Integer>();
        for(int i=0;i<slots.size();i++)assign(i,slots,candidates,assigned,new HashSet<>());
        return new ReviewStaffing(slots.size(),assigned.size());
    }

    @Transactional
    public void saveRule(AppUserPrincipal a,GroupRuleForm f) {
        access.requireActor(a,"APPROVAL_FLOW_CONFIGURE");
        require(f.getProductId()!=null,"product");records.filterProduct(a,f.getProductId()).orElseThrow(()->invalid("product"));
        require(f.getGroups()!=null&&f.getApprovals()!=null&&f.getGroups().size()==f.getApprovals().size()&&f.getGroups().size()<=10,"steps");
        var plan=new ArrayList<GroupStep>();
        for(int i=0;i<f.getGroups().size();i++) {
            var group=f.getGroups().get(i);var count=f.getApprovals().get(i);
            if(group==null){require(count==null||count==1,"steps");continue;}
            require(group!=Position.ADMIN&&Position.staffAssignableRoles().contains(group)&&count!=null&&count>=1&&count<=10,"steps");
            plan.add(new GroupStep(group,count));
        }
        require(!plan.isEmpty()&&plan.stream().mapToInt(GroupStep::approvals).sum()<=50,"steps");
        records.lockGroupRule(a,f.getProductId());
        var previous=records.groupRule(a,f.getProductId());
        require(previous.map(GroupRule::revision).orElse(0)==f.getExpectedRevision(),"changed");
        if(previous.isPresent()&&steps(previous.get().steps()).equals(plan))return;
        var rule=new GroupRule(UUID.randomUUID(),f.getProductId(),f.getExpectedRevision()+1,json.writeValueAsString(plan));
        records.groupRule(a,rule,clock.now());event(a,rule.id(),"LOAN_GROUP_RULE_SAVED",Map.of("product",f.getProductId(),"revision",rule.revision()));
    }
    @Transactional(readOnly=true)
    public GroupReview progress(AppUserPrincipal actor,UserClaim permission,UUID loan) {
        if(permission==null||!Set.of(UserClaim.LOAN_RECORDING_VIEW,UserClaim.DISBURSEMENT_QUEUE_VIEW,
            UserClaim.DISBURSEMENT_QUEUE_DISBURSE).contains(permission))throw new AccessDeniedException("Loan workspace permission required");
        access.requireActor(actor,permission.name());
        records.groupLoan(actor,loan,false);
        var request=records.groupRequest(actor,loan).orElse(null);
        if(request==null)return new GroupReview(null,List.of(),List.of(),0,false,false,false);
        var plan=steps(records.groupSteps(actor,request.rule()));
        var decisions=records.groupDecisions(request);
        return new GroupReview(request,plan,decisions,next(plan,decisions),false,false,false);
    }
    @Transactional(readOnly=true)
    public GroupReview review(AppUserPrincipal a,UUID loan) {
        access.requireActor(a,"LOAN_RECORDING_VIEW");var l=records.groupLoan(a,loan,false);
        var r=records.groupRequest(a,loan).orElse(null);
        boolean canSubmit=a.getClaims().contains("LOAN_RECORDING_CREATE")&&Objects.equals(a.getMemberId(),l.recorder())
            &&Set.of("RECORDED","REJECTED").contains(l.status())&&!records.retiredGroup(a,loan);
        if(r==null)return new GroupReview(null,List.of(),List.of(),0,false,false,canSubmit);
        var plan=steps(records.groupSteps(a,r.rule()));var decisions=records.groupDecisions(r);int step=next(plan,decisions);
        boolean eligible=!records.retiredGroup(a,loan)&&"SUBMITTED".equals(l.status())&&r.termsHash().equals(l.termsHash())&&step<plan.size()
            &&independent(a,l,r,decisions)&&currentGroups(a).contains(plan.get(step).group());
        return new GroupReview(r,plan,decisions,step,eligible&&a.getClaims().contains("LOAN_RECORDING_APPROVE"),eligible&&a.getClaims().contains("LOAN_RECORDING_REJECT"),canSubmit);
    }

    @Transactional(readOnly=true)
    public QueueReview queueReview(AppUserPrincipal a,Position group,UUID loan) {
        requireOfficeReview(a,group);
        var selected=records.groupLoan(a,loan,false);
        var review=review(a,loan);
        requireQueueReview(review,group);
        var id=records.memberGroupForLoan(a,loan);
        if(id.isEmpty())return new QueueReview(selected,review,null,List.of());
        var affected=memberGroup(a,id.get(),false);
        var primary=affected.getFirst().loanId().equals(loan)?review:review(a,affected.getFirst().loanId());
        requireQueueReview(primary,group);
        require(primary.step()==review.step() && primary.request().round()==review.request().round()
            && primary.request().rule().equals(review.request().rule()),"changed");
        return new QueueReview(selected,primary,records.memberGroup(a,id.get(),false).orElseThrow(),affected);
    }

    private static void requireQueueReview(GroupReview review,Position group) {
        require((review.canApprove() || review.canReject()) && review.steps().get(review.step()).group()==group,"changed");
    }
    @Transactional
    public void submit(AppUserPrincipal a,UUID loan,UUID key) {
        require(records.memberGroupForLoan(a,loan).isEmpty(),"memberGroup");
        submit(a,loan,key,null);
    }

    private void submit(AppUserPrincipal a,UUID loan,UUID key,GroupRule groupRule) {
        access.requireActor(a,"LOAN_RECORDING_CREATE");require(key!=null,"request");
        var l=records.groupLoan(a,loan,true);
        if(!Objects.equals(l.recorder(),a.getMemberId()))throw new AccessDeniedException("Only the recorder may send this loan for review");
        var previous=records.groupRequest(a,loan);
        require(!records.retiredGroup(a,loan),"retired");
        if(previous.isPresent()&&previous.get().id().equals(key)) {
            require(previous.get().maker().equals(a.getMemberId())&&previous.get().termsHash().equals(l.termsHash()),"retry");return;
        }
        require(Set.of("RECORDED","REJECTED").contains(l.status()),"state");
        String documents=recording.validateStaffReview(a,loan);
        var rule=groupRule==null?records.groupRule(a,l.product()).orElseThrow(()->invalid("rule")):groupRule;
        var plan=steps(rule.steps());
        var candidates=records.groupCandidates(a,l,json.writeValueAsString(plan.stream().map(GroupStep::group).distinct().toList()));
        var staffing=staffing(plan,candidates);
        require(staffing.available()==staffing.needed(),"staff");
        var r=new GroupRequest(key,loan,rule.id(),a.getMemberId(),previous.map(GroupRequest::round).orElse(0)+1,l.termsHash(),l.status());
        records.groupRequest(a,r,clock.now(),documents);records.groupStatus(a,loan,"SUBMITTED",clock.now());
        event(a,loan,"LOAN_GROUP_REVIEW_STARTED",Map.of("request",key,"rule",rule.id(),"previousStatus",l.status()));
    }
    @Transactional
    public void decide(AppUserPrincipal a,UUID loan,UUID request,UUID key,String decision,String reason) {
        require(records.memberGroupForLoan(a,loan).isEmpty(),"memberGroup");
        decideMember(a,loan,request,key,decision,reason,null);
    }

    private record ExpectedStep(Position group,int step) {}

    @Transactional(timeout=60)
    public String decideFromQueue(AppUserPrincipal a,Position group,UUID loan,UUID request,int step,UUID key,String decision,String reason) {
        requireOfficeReview(a,group);
        require(step>=0 && request!=null && key!=null,"request");
        var expected=new ExpectedStep(group,step);
        var id=records.memberGroupForLoan(a,loan);
        if(id.isPresent())decideMemberGroup(a,id.get(),request,key,decision,reason,expected);
        else decideMember(a,loan,request,key,decision,reason,expected);
        return records.groupLoan(a,loan,false).status();
    }

    private void decideMember(AppUserPrincipal a,UUID loan,UUID request,UUID key,String decision,String reason,ExpectedStep expected) {
        require(Set.of("APPROVE","REJECT").contains(decision),"decision");access.requireActor(a,"LOAN_RECORDING_"+decision);
        access.requireActor(a,"LOAN_RECORDING_VIEW");text(reason,"reason");require(key!=null,"request");
        var l=records.groupLoan(a,loan,true);var r=records.groupRequest(a,loan).orElseThrow(()->invalid("state"));
        require(!records.retiredGroup(a,loan),"retired");
        require(r.id().equals(request),"changed");var decisions=records.groupDecisions(r);
        var retry=decisions.stream().filter(d->d.id().equals(key)).findFirst();
        if(retry.isPresent()) {
            var d=retry.get();
            require(d.actor().equals(a.getMemberId())&&d.decision().equals(decision)&&d.reason().equals(reason.strip())
                && (expected==null || (d.step()==expected.step() && steps(records.groupSteps(a,r.rule())).get(d.step()).group()==expected.group())),"retry");
            return;
        }
        require("SUBMITTED".equals(l.status())&&r.termsHash().equals(l.termsHash()),"changed");
        var plan=steps(records.groupSteps(a,r.rule()));int step=next(plan,decisions);
        if(expected!=null)require(step==expected.step() && step<plan.size() && plan.get(step).group()==expected.group(),"changed");
        require(step<plan.size()&&independent(a,l,r,decisions),"independent");
        if(!currentGroups(a).contains(plan.get(step).group()))throw new AccessDeniedException("Current approval group required");
        var d=new GroupDecision(key,step,a.getMemberId(),a.getFullName(),decision,reason.strip(),"",clock.now());
        records.groupDecision(r,d);var all=new ArrayList<>(decisions);all.add(d);
        if(decision.equals("REJECT"))records.groupStatus(a,loan,"REJECTED",clock.now());
        else if(next(plan,all)==plan.size())records.groupStatus(a,loan,"READY_FOR_DISBURSEMENT",clock.now());
        event(a,loan,"LOAN_GROUP_"+decision,Map.of("request",r.id(),"step",step,"group",plan.get(step).group().name(),"reason",reason.strip()));
    }
    @Transactional(readOnly=true)
    public GroupReview memberGroupReview(AppUserPrincipal actor,UUID id) {
        return review(actor,memberGroup(actor,id,false).getFirst().loanId());
    }

    @Transactional(timeout=60)
    public void submitMemberGroup(AppUserPrincipal actor,UUID id,UUID key) {
        access.requireActor(actor,"LOAN_RECORDING_CREATE");
        require(key!=null,"request");
        var members=memberGroup(actor,id,true);
        var first=records.groupLoan(actor,members.getFirst().loanId(),false);
        if(!actor.getMemberId().equals(first.recorder()))throw new AccessDeniedException("Only the recorder may send this group loan for review");
        var request=records.groupRequest(actor,first.id());
        if(request.isPresent() && request.get().id().equals(LoanRecordingService.memberCommandKey(key,first.id(),"SUBMIT")))return;
        recording.validateMemberGroupRoster(actor,records.memberGroup(actor,id,false).orElseThrow());
        var rule=records.groupRule(actor,first.product()).orElseThrow(()->invalid("rule"));
        for(var member:members)submit(actor,member.loanId(),LoanRecordingService.memberCommandKey(key,member.loanId(),"SUBMIT"),rule);
    }

    @Transactional(timeout=60)
    public void decideMemberGroup(AppUserPrincipal actor,UUID id,UUID request,UUID key,String decision,String reason) {
        decideMemberGroup(actor,id,request,key,decision,reason,null);
    }

    private void decideMemberGroup(AppUserPrincipal actor,UUID id,UUID request,UUID key,String decision,String reason,ExpectedStep expected) {
        require(Set.of("APPROVE","REJECT").contains(decision)&&key!=null&&request!=null,"request");
        access.requireActor(actor,"LOAN_RECORDING_"+decision);
        var members=memberGroup(actor,id,true);
        var first=records.groupRequest(actor,members.getFirst().loanId()).orElseThrow(()->invalid("state"));
        require(request.equals(first.id()),"changed");
        for(var member:members){
            var current=records.groupRequest(actor,member.loanId()).orElseThrow(()->invalid("state"));
            require(first.round()==current.round() && first.rule().equals(current.rule()),"changed");
            decideMember(actor,member.loanId(),current.id(),LoanRecordingService.memberCommandKey(key,member.loanId(),"DECIDE"),decision,reason,expected);
        }
    }

    private List<MemberGroupLoan> memberGroup(AppUserPrincipal a,UUID id,boolean lock) {
        access.requireActor(a,"GROUP_LENDING_VIEW");
        access.requireActor(a,"LOAN_RECORDING_VIEW");
        records.memberGroup(a,id,lock).orElseThrow(()->new AccessDeniedException("Group loan unavailable"));
        var members=records.memberGroupLoans(a,id,clock.today());
        require(members.size()>=2 && members.stream().noneMatch(m->m.clientId().equals(a.getMemberId())),"independent");
        return members;
    }

    private Set<Position> currentGroups(AppUserPrincipal a) {
        return members.find(a.getMemberId()).filter(Member::isStaffAccessActive).map(Member::getActiveStaffRolesResolved).orElse(Set.of());
    }
    private static boolean independent(AppUserPrincipal a,GroupLoan l,GroupRequest r,List<GroupDecision> decisions) {
        return !l.relatedActor()&&!a.getMemberId().equals(l.client())&&!a.getMemberId().equals(l.recorder())&&!a.getMemberId().equals(r.maker())
            &&decisions.stream().noneMatch(d->d.actor().equals(a.getMemberId()));
    }
    private static int next(List<GroupStep> plan,List<GroupDecision> decisions) {
        if(decisions.stream().anyMatch(d->d.decision().equals("REJECT")))return plan.size();
        for(int i=0;i<plan.size();i++){final int step=i;if(decisions.stream().filter(d->d.step()==step&&d.decision().equals("APPROVE")).count()<plan.get(i).approvals())return i;}
        return plan.size();
    }
    private List<GroupStep> steps(String data){return Arrays.asList(json.readValue(data,GroupStep[].class));}
    private static boolean assign(int slot,List<Position> slots,Map<Position,List<UUID>> candidates,Map<UUID,Integer> assigned,Set<UUID> visited) {
        for(var person:candidates.getOrDefault(slots.get(slot),List.of()))if(visited.add(person)){
            var previous=assigned.get(person);
            if(previous==null||assign(previous,slots,candidates,assigned,visited)){assigned.put(person,slot);return true;}
        }
        return false;
    }
    private void event(AppUserPrincipal a,UUID id,String action,Map<String,Object> details){audit.logEvent("LOAN",id,action,a.getMemberId(),AuditEventStatus.SUCCESS,action,"LOAN",id.toString(),a.getSaccoId(),a.getStationId(),details);}
    private static void text(String value,String key){require(value!=null&&!value.isBlank()&&value.length()<=500&&value.codePoints().noneMatch(Character::isISOControl),key);}
    private static void require(boolean valid,String key){if(!valid)throw invalid(key);}
    private static IllegalArgumentException invalid(String key){return new IllegalArgumentException("loanGroups.error."+key);}
}
