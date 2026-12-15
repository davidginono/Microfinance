package com.sacco.mvp.accounting.loans.service;

import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.*;
import com.sacco.mvp.accounting.loans.repository.LoanRecordingRepository;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.security.MissingPermissionException;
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
    private final OutboxService outbox;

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
        var alternatives = List.of(UserClaim.LOAN_RECORDING_APPROVE, UserClaim.LOAN_RECORDING_REJECT, UserClaim.LOAN_RECORDING_VERIFY);
        for (var claim : alternatives) {
            try {
                access.requireActor(a,claim.name());
            } catch (MissingPermissionException missing) {
                continue;
            }
            if(StaffOffice.assigned(currentGroups(a)).stream().noneMatch(o->o.getGroup()==group))
                throw new AccessDeniedException("Current approval group required");
            return;
        }
        throw new MissingPermissionException(alternatives, true);
    }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.ReviewArchive archive(AppUserPrincipal actor, String search, String sort, int page) {
        access.requireActor(actor,"LOAN_RECORDING_VIEW");
        require(search!=null && search.length()<=100 && page>=0 && page<=10000 &&
            Set.of("newest","oldest","number","number_desc","client","client_desc","status","status_desc").contains(sort),"filter");
        String query=search.strip().toLowerCase(java.util.Locale.ROOT);
        var officer=access.portfolioOfficer(actor);
        var rows=records.reviewedLoans(actor,query,sort,page,officer);
        return new com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.ReviewArchive(
            rows.stream().limit(25).toList(),records.reviewedLoanCount(actor,query,officer),page,rows.size()>25);
    }

    @Transactional(readOnly=true)
    public boolean isCustomRuleReference(AppUserPrincipal actor, UUID product) {
        access.requireActor(actor, "APPROVAL_FLOW_VIEW");
        return product != null && product.equals(products.customApprovalReference(actor.getSaccoId()));
    }

    @Transactional(readOnly=true)
    public GroupRuleForm customRule(AppUserPrincipal a) {
        access.requireActor(a,"APPROVAL_FLOW_VIEW");
        return rule(a,products.customApprovalReference(a.getSaccoId()));
    }
    @Transactional
    public void saveCustomRule(AppUserPrincipal a,GroupRuleForm form) {
        saveRule(a, form, true);
    }
    @Transactional(readOnly=true)
    public GroupLoan loan(AppUserPrincipal a,UUID id){access.requireActor(a,"LOAN_RECORDING_VIEW");return records.groupLoan(a,id,false);}
    @Transactional(readOnly=true)
    public GroupRuleForm rule(AppUserPrincipal a,UUID product) {
        access.requireActor(a,"APPROVAL_FLOW_VIEW");
        var f=new GroupRuleForm();f.setProductId(product);
        if(product!=null) {
            records.filterProduct(a,product).orElseThrow(()->invalid("product"));
            records.groupRule(a,product).ifPresent(r->{
                f.setExpectedRevision(r.revision());
                f.setRoute(r.route());
                f.setSenderGroup(r.senderGroup());
                f.setPayoutGroup(r.payoutGroup());
                for(var step:steps(r.steps())) {
                    f.getGroups().add(step.group());
                    f.getApprovals().add(step.approvals());
                    f.getActions().add(step.action());
                }
            });
        }
        return f;
    }

    @Transactional(readOnly=true)
    public WorkflowPreview workflow(AppUserPrincipal actor,UUID product) {
        access.requireActor(actor,"LOAN_RECORDING_CREATE");
        if(product==null)return null;
        return records.groupRule(actor,product).filter(r->r.route()!=null).map(r->{
            var first=steps(r.steps()).stream().findFirst().orElse(null);
            return new WorkflowPreview(r.id(),r.route(),first==null?null:first.action(),first==null?r.payoutGroup():first.group());
        }).orElse(null);
    }

    @Transactional
    public void waitForSetup(AppUserPrincipal a,UUID product) {
        access.requireActor(a,"LOAN_RECORDING_CREATE");
        if(product==null || records.filterProduct(a,product).isEmpty())return;
        records.lockGroupRule(a,product);
        if(records.groupRule(a,product).filter(r->r.route()!=null).isPresent() || !records.waitForWorkflow(a,product))return;
        for(var recipient:records.workflowRecipients(a,null,"APPROVAL_FLOW_CONFIGURE","APPROVAL_FLOW_VIEW"))
            notice(a,product,recipient,"SETUP_NEEDED",null,product);
    }

    @Transactional(readOnly=true)
    public ReviewStaffing staffing(AppUserPrincipal actor,GroupRuleForm saved) {
        access.requireActor(actor,"APPROVAL_FLOW_VIEW");
        if(saved.getExpectedRevision()==0 || saved.getGroups().isEmpty())return null;
        var plan=new ArrayList<GroupStep>();
        for(int i=0;i<saved.getGroups().size();i++)plan.add(new GroupStep(saved.getGroups().get(i),saved.getApprovals().get(i),
            saved.getActions().size()>i?saved.getActions().get(i):StageAction.APPROVAL));
        return staffing(plan,candidates(actor,null,plan));
    }

    private Map<StageAction,Map<Position,List<UUID>>> candidates(AppUserPrincipal a,GroupLoan loan,List<GroupStep> plan) {
        var result=new EnumMap<StageAction,Map<Position,List<UUID>>>(StageAction.class);
        for(var action:StageAction.values()){
            var groups=plan.stream().filter(step->step.action()==action).map(GroupStep::group).distinct().toList();
            if(groups.isEmpty())continue;
            String encoded=json.writeValueAsString(groups);
            result.put(action,action==StageAction.APPROVAL?records.groupCandidates(a,loan,encoded)
                :records.groupCandidates(a,loan,encoded,"LOAN_RECORDING_VERIFY"));
        }
        return result;
    }

    public static ReviewStaffing staffing(List<GroupStep> plan, Map<StageAction,Map<Position,List<UUID>>> candidates) {
        var slots=new ArrayList<GroupStep>();
        for(var step:plan)for(int i=0;i<step.approvals();i++)slots.add(step);
        var assigned=new HashMap<UUID,Integer>();
        for(int i=0;i<slots.size();i++)assign(i,slots,candidates,assigned,new HashSet<>());
        return new ReviewStaffing(slots.size(),assigned.size());
    }

    @Transactional
    public void saveRule(AppUserPrincipal a,GroupRuleForm f) {
        saveRule(a, f, false);
    }

    private void saveRule(AppUserPrincipal a, GroupRuleForm f, boolean customised) {
        access.requireActor(a,"APPROVAL_FLOW_VIEW");
        access.requireActor(a,"APPROVAL_FLOW_CONFIGURE");
        if (customised) {
            f.setProductId(products.ensureCustomApprovalReference(a.getSaccoId()));
            f.setRoute(WorkflowRoute.REVIEW);
        } else {
            require(f.getProductId() != null && !f.getProductId().equals(products.customApprovalReference(a.getSaccoId())), "product");
        }
        require(f.getRoute()!=null&&staffGroup(f.getPayoutGroup()),"configuration");
        if(f.getRoute()==WorkflowRoute.DIRECT) {
            require(staffGroup(f.getSenderGroup()),"configuration");
            recording.validateDirectProduct(a,f.getProductId());
        } else f.setSenderGroup(null);
        require(f.getProductId()!=null,"product");records.filterProduct(a,f.getProductId()).orElseThrow(()->invalid("product"));
        require(f.getGroups()!=null&&f.getApprovals()!=null&&f.getGroups().size()==f.getApprovals().size()&&f.getGroups().size()<=10,"steps");
        var plan=new ArrayList<GroupStep>();
        for(int i=0;i<f.getGroups().size();i++) {
            var group=f.getGroups().get(i);var count=f.getApprovals().get(i);
            if(group==null){require(count==null||count==1,"steps");continue;}
            require(group!=Position.ADMIN&&Position.staffAssignableRoles().contains(group)&&count!=null&&count>=1&&count<=10,"steps");
            require(i<f.getActions().size() && f.getActions().get(i)!=null,"steps");
            plan.add(new GroupStep(group,count,f.getActions().get(i)));
        }
        require(plan.stream().mapToInt(GroupStep::approvals).sum()<=50,"steps");
        require(f.getRoute()==WorkflowRoute.DIRECT || plan.stream().anyMatch(step->step.action()==StageAction.APPROVAL),"approvalRequired");
        records.lockGroupRule(a,f.getProductId());
        var previous=records.groupRule(a,f.getProductId());
        require(previous.map(GroupRule::revision).orElse(0)==f.getExpectedRevision(),"changed");
        if(previous.filter(r->r.route()==f.getRoute() && r.senderGroup()==f.getSenderGroup()
            && r.payoutGroup()==f.getPayoutGroup() && steps(r.steps()).equals(plan)).isPresent())return;
        var rule=new GroupRule(UUID.randomUUID(),f.getProductId(),f.getExpectedRevision()+1,json.writeValueAsString(plan),
            f.getRoute(),f.getSenderGroup(),f.getPayoutGroup());
        records.groupRule(a,rule,clock.now());
        event(a,rule.id(),"LOAN_GROUP_RULE_SAVED",Map.of("product",f.getProductId(),"revision",rule.revision()));
        for(var recipient:records.takeWorkflowWaiters(a,rule.product()))
            notice(a,rule.id(),recipient,"SETUP_READY",null,rule.product());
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
        boolean verification=step<plan.size()&&plan.get(step).action()==StageAction.VERIFICATION;
        return new GroupReview(r,plan,decisions,step,eligible&&!verification&&a.getClaims().contains("LOAN_RECORDING_APPROVE"),
            eligible&&!verification&&a.getClaims().contains("LOAN_RECORDING_REJECT"),canSubmit,
            eligible&&verification&&a.getClaims().contains("LOAN_RECORDING_VERIFY"));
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
        require((review.canApprove() || review.canReject() || review.canVerify()) && review.steps().get(review.step()).group()==group,"changed");
    }
    public record SentLoan(UUID id,boolean memberGroup) {}

    @Transactional(timeout=60)
    public SentLoan recordAndSend(AppUserPrincipal actor,RecordForm form,
            List<org.springframework.web.multipart.MultipartFile> files,
            org.springframework.web.multipart.MultipartFile agreement) {
        access.requireActor(actor,"LOAN_RECORDING_CREATE");
        require(form!=null && form.getRequestKey()!=null,"request");
        boolean groupLoan = "GROUP".equals(form.getLoanFor());
        boolean memberGroup = groupLoan && recording.groupModelForRecording(actor, form)==com.sacco.mvp.domain.GroupLoanModel.MEMBER;
        var product=workflowProduct(actor,form.getProductId(),"CUSTOM".equals(form.getLoanMode()));
        require(product!=null,"rule");
        var rule=currentRule(actor,product);
        require(rule.id().equals(form.getWorkflowRevision()),"changed");
        if(memberGroup) {
            require(rule.route()==WorkflowRoute.REVIEW,"directLoan");
            var group=recording.saveMemberGroup(actor,form);
            submitMemberGroup(actor,group,LoanRecordingService.memberCommandKey(form.getRequestKey(),group,"SEND"),rule.id());
            return new SentLoan(group,true);
        }
        if(rule.route()==WorkflowRoute.DIRECT)
            require(!groupLoan && form.getTopUpSourceLoanId()==null,"directLoan");
        var id=groupLoan?recording.saveGroup(actor,form,files,agreement):recording.save(actor,form,files);
        submit(actor,id,LoanRecordingService.memberCommandKey(form.getRequestKey(),id,"SEND"),null,rule.id());
        return new SentLoan(id,false);
    }

    @Transactional(readOnly=true)
    public WorkflowPreview workflow(AppUserPrincipal actor,UUID product,boolean custom) {
        access.requireActor(actor,"LOAN_RECORDING_CREATE");
        return workflow(actor,workflowProduct(actor,product,custom));
    }

    @Transactional
    public void waitForSetup(AppUserPrincipal actor,UUID product,boolean custom) {
        waitForSetup(actor,workflowProduct(actor,product,custom));
    }

    private UUID workflowProduct(AppUserPrincipal actor,UUID product,boolean custom) {
        return custom?products.customApprovalReference(actor.getSaccoId()):product;
    }

    @Transactional
    public void waitForLoanSetup(AppUserPrincipal actor,UUID id,boolean memberGroup) {
        access.requireActor(actor,"LOAN_RECORDING_CREATE");
        var loan=memberGroup?memberGroup(actor,id,false).getFirst().loanId():id;
        var record=records.groupLoan(actor,loan,false);
        if(actor.getMemberId().equals(record.recorder()))waitForSetup(actor,record.product());
    }

    @Transactional
    public void submit(AppUserPrincipal a,UUID loan,UUID key) {
        require(records.memberGroupForLoan(a,loan).isEmpty(),"memberGroup");
        submit(a,loan,key,null,null);
    }

    @Transactional
    public void submit(AppUserPrincipal a,UUID loan,UUID key,UUID expectedRevision) {
        require(records.memberGroupForLoan(a,loan).isEmpty(),"memberGroup");
        submit(a,loan,key,null,expectedRevision);
    }

    private void submit(AppUserPrincipal a,UUID loan,UUID key,GroupRule groupRule,UUID expectedRevision) {
        access.requireActor(a,"LOAN_RECORDING_CREATE");require(key!=null,"request");
        var l=records.groupLoan(a,loan,true);
        if(!Objects.equals(l.recorder(),a.getMemberId()))throw new AccessDeniedException("Only the recorder may send this loan for review");
        var previous=records.groupRequest(a,loan);
        require(!records.retiredGroup(a,loan),"retired");
        if(previous.isPresent()&&previous.get().id().equals(key)) {
            require(previous.get().maker().equals(a.getMemberId())&&previous.get().termsHash().equals(l.termsHash()),"retry");return;
        }
        require(Set.of("RECORDED","REJECTED").contains(l.status()),"state");
        records.lockGroupRule(a,l.product());
        var rule=groupRule==null?currentRule(a,l.product()):groupRule;
        require(expectedRevision==null || expectedRevision.equals(rule.id()),"changed");
        if(rule.route()==WorkflowRoute.DIRECT) {
            require(records.inFundingGroup(a,rule.senderGroup()),"sender");
            recording.validateDirectSubmission(a,loan,l.product());
        }
        String documents=recording.validateStaffReview(a,loan);
        var plan=steps(rule.steps());
        var staffing=staffing(plan,candidates(a,l,plan));
        require(staffing.available()==staffing.needed(),"staff");
        var r=new GroupRequest(key,loan,rule.id(),a.getMemberId(),previous.map(GroupRequest::round).orElse(0)+1,l.termsHash(),l.status());
        records.groupRequest(a,r,clock.now(),documents);
        records.groupStatus(a,loan,"SUBMITTED",clock.now());
        if(plan.isEmpty()) records.groupStatus(a,loan,"READY_FOR_DISBURSEMENT",clock.now());
        handoff(a,l,r.id(),rule,plan,0,List.of());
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
        require(Set.of("APPROVE","REJECT","VERIFY","RETURN").contains(decision),"decision");
        access.requireActor(a,decisionClaim(decision));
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
        require(plan.get(step).action()==StageAction.VERIFICATION
            ?Set.of("VERIFY","RETURN").contains(decision):Set.of("APPROVE","REJECT").contains(decision),"decision");
        if(!currentGroups(a).contains(plan.get(step).group()))throw new AccessDeniedException("Current approval group required");
        var d=new GroupDecision(key,step,a.getMemberId(),a.getFullName(),decision,reason.strip(),"",clock.now());
        records.groupDecision(r,d);var all=new ArrayList<>(decisions);all.add(d);
        if(decision.equals("REJECT") || decision.equals("RETURN")) {
            records.groupStatus(a,loan,decision.equals("RETURN")?"RECORDED":"REJECTED",clock.now());
            notice(a,r.id(),l.recorder(),decision.equals("RETURN")?"RETURNED":"REJECTED",loan,l.product());
        } else {
            int next=next(plan,all);
            if(next==plan.size())records.groupStatus(a,loan,"READY_FOR_DISBURSEMENT",clock.now());
            if(next!=step)handoff(a,l,r.id(),records.frozenRule(a,loan).orElse(null),plan,next,all);
        }
        event(a,loan,"LOAN_GROUP_"+decision,Map.of("request",r.id(),"step",step,"group",plan.get(step).group().name(),"reason",reason.strip()));
    }
    @Transactional(readOnly=true)
    public GroupReview memberGroupReview(AppUserPrincipal actor,UUID id) {
        return review(actor,memberGroup(actor,id,false).getFirst().loanId());
    }

    @Transactional(timeout=60)
    public void submitMemberGroup(AppUserPrincipal actor,UUID id,UUID key) {
        submitMemberGroup(actor,id,key,null);
    }

    private void submitMemberGroup(AppUserPrincipal actor,UUID id,UUID key,UUID expectedRevision) {
        access.requireActor(actor,"LOAN_RECORDING_CREATE");
        require(key!=null,"request");
        var members=memberGroup(actor,id,true);
        var first=records.groupLoan(actor,members.getFirst().loanId(),false);
        if(!actor.getMemberId().equals(first.recorder()))throw new AccessDeniedException("Only the recorder may send this group loan for review");
        var request=records.groupRequest(actor,first.id());
        if(request.isPresent() && request.get().id().equals(LoanRecordingService.memberCommandKey(key,first.id(),"SUBMIT")))return;
        recording.validateMemberGroupRoster(actor,records.memberGroup(actor,id,false).orElseThrow());
        records.lockGroupRule(actor,first.product());
        var rule=currentRule(actor,first.product());
        require(expectedRevision==null || expectedRevision.equals(rule.id()),"changed");
        require(rule.route()==WorkflowRoute.REVIEW,"directLoan");
        for(var member:members)submit(actor,member.loanId(),LoanRecordingService.memberCommandKey(key,member.loanId(),"SUBMIT"),rule,null);
    }

    @Transactional(timeout=60)
    public void decideMemberGroup(AppUserPrincipal actor,UUID id,UUID request,UUID key,String decision,String reason) {
        decideMemberGroup(actor,id,request,key,decision,reason,null);
    }

    private void decideMemberGroup(AppUserPrincipal actor,UUID id,UUID request,UUID key,String decision,String reason,ExpectedStep expected) {
        require(Set.of("APPROVE","REJECT","VERIFY","RETURN").contains(decision)&&key!=null&&request!=null,"request");
        access.requireActor(actor,decisionClaim(decision));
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
        if(decisions.stream().anyMatch(d->Set.of("REJECT","RETURN").contains(d.decision())))return plan.size();
        for(int i=0;i<plan.size();i++){final int step=i;if(decisions.stream().filter(d->d.step()==step&&d.decision().equals(plan.get(step).completion())).count()<plan.get(i).approvals())return i;}
        return plan.size();
    }
    private List<GroupStep> steps(String data){return Arrays.asList(json.readValue(data,GroupStep[].class));}
    private static boolean assign(int slot,List<GroupStep> slots,Map<StageAction,Map<Position,List<UUID>>> candidates,
                                  Map<UUID,Integer> assigned,Set<UUID> visited) {
        var step=slots.get(slot);
        for(var person:candidates.getOrDefault(step.action(),Map.of()).getOrDefault(step.group(),List.of()))if(visited.add(person)){
            var previous=assigned.get(person);
            if(previous==null||assign(previous,slots,candidates,assigned,visited)){assigned.put(person,slot);return true;}
        }
        return false;
    }
    private GroupRule currentRule(AppUserPrincipal a,UUID product) {
        return records.groupRule(a,product).filter(r->r.route()!=null).orElseThrow(()->invalid("rule"));
    }

    private static boolean staffGroup(Position group) {
        return group!=null&&group!=Position.ADMIN&&Position.staffAssignableRoles().contains(group);
    }

    private static String decisionClaim(String decision) {
        return "LOAN_RECORDING_"+("RETURN".equals(decision)?"VERIFY":decision);
    }

    private void handoff(AppUserPrincipal a,GroupLoan loan,UUID round,GroupRule rule,List<GroupStep> plan,
                         int next,List<GroupDecision> decisions) {
        if(outbox==null)return;
        if(next==plan.size()){
            notice(a,round,loan.recorder(),"READY",loan.id(),loan.product());
            if(rule!=null&&rule.payoutGroup()!=null)
                for(var recipient:records.workflowRecipients(a,rule.payoutGroup(),"DISBURSEMENT_QUEUE_DISBURSE","DISBURSEMENT_QUEUE_VIEW"))
                    if(!recipient.equals(loan.recorder()))notice(a,round,recipient,"READY",loan.id(),loan.product());
        } else {
            var stage=plan.get(next);
            UUID event=LoanRecordingService.memberCommandKey(round,loan.id(),"STAGE_"+next);
            var eligible=candidates(a,loan,List.of(stage)).getOrDefault(stage.action(),Map.of()).getOrDefault(stage.group(),List.of());
            for(var recipient:eligible) {
                if(decisions.stream().noneMatch(d->d.actor().equals(recipient)))
                    notice(a,event,recipient,stage.action().name(),loan.id(),loan.product());
            }
        }
    }

    void notice(AppUserPrincipal a,UUID event,UUID recipient,String type,UUID loan,UUID product) {
        if(recipient==null || outbox==null)return;
        Map<String,Object> details=new LinkedHashMap<>();
        if(loan!=null)details.put("loanId",loan);
        if(product!=null)details.put("productId",product);
        outbox.enqueue("LOAN_WORKFLOW",event,"LOAN_WORKFLOW_"+type,recipient,a.getMemberId(),a.getSaccoId(),a.getStationId(),details);
    }
    private void event(AppUserPrincipal a,UUID id,String action,Map<String,Object> details){audit.logEvent("LOAN",id,action,a.getMemberId(),AuditEventStatus.SUCCESS,action,"LOAN",id.toString(),a.getSaccoId(),a.getStationId(),details);}
    private static void text(String value,String key){require(value!=null&&!value.isBlank()&&value.length()<=500&&value.codePoints().noneMatch(Character::isISOControl),key);}
    private static void require(boolean valid,String key){if(!valid)throw invalid(key);}
    private static IllegalArgumentException invalid(String key){return new IllegalArgumentException("loanGroups.error."+key);}
}
