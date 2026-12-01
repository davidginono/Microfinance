package com.sacco.mvp.accounting.approval.service;

import com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.*;
import com.sacco.mvp.accounting.approval.repository.VoucherWorkflowRepository;
import com.sacco.mvp.accounting.service.VoucherService;
import com.sacco.mvp.domain.AuditEventStatus;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.ApplicationClock;
import com.sacco.mvp.service.AuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;
import static com.sacco.mvp.accounting.approval.service.VoucherApprovalGate.require;

/** All vouchers in a submitted batch commit together, including the approval envelope and audit. */
@Service @RequiredArgsConstructor
public class VoucherWorkflowPostingService {
    private final VoucherWorkflowRepository repository;
    private final VoucherApprovalGate gate;
    private final VoucherService vouchers;
    private final ApplicationClock clock;
    private final AuditService audit;
    @Transactional(timeout=60)
    public void post(AppUserPrincipal a,UUID id,int version) {
        post(a,id,version,false);
    }
    @Transactional(timeout=60)
    public void postAutomatically(AppUserPrincipal a,UUID id,int version) {
        post(a,id,version,true);
    }
    private void post(AppUserPrincipal a,UUID id,int version,boolean automatic) {
        requirePostingCandidate(a);
        repository.policyLock(a,false);
        var w=repository.findOwned(a,id,true,false).orElseThrow(()->new AccessDeniedException("Voucher workspace unavailable"));
        gate.authorizeWorkflowPosting(a,w);
        if(w.posting().equals("POSTED"))return;
        require(w.version()==version && w.approval().approved() && w.validation().equals("VALIDATED"),"validate");
        require(!automatic || w.autoPost(),"assignment");
        var items=repository.items(id);require(!items.isEmpty() && items.size()==w.itemCount() && items.stream().allMatch(i->i.voucherId()==null),"changed");
        repository.update(w,w.approval(),w.validation(),"POSTING",w.total(),w.assessmentAmount(),w.itemCount(),w.stage(),w.configVersion(),w.stages(),w.forceAllowed(),null,clock.now());
        for(var item:items) {
            var posted=vouchers.post(a,w.type(),item.form());repository.link(id,item.id(),posted.id());
        }
        repository.update(w,w.approval(),w.validation(),"POSTED",w.total(),w.assessmentAmount(),w.itemCount(),w.stage(),w.configVersion(),w.stages(),w.forceAllowed(),null,clock.now());
        repository.history(a,id,"POSTED",automatic?"Automatic":"",clock.now());
        audit.logEvent("ACCOUNTING",id,"VOUCHER_WORKFLOW_POSTED",a.getMemberId(),AuditEventStatus.SUCCESS,"Voucher workflow posted","VOUCHER_WORKFLOW",w.number(),a.getSaccoId(),a.getStationId(),java.util.Map.of("vouchers",items.size(),"automatic",automatic));
    }
    @Transactional
    public void failed(AppUserPrincipal a,UUID id,int version,RuntimeException failure) {
        requirePostingCandidate(a);
        var found=repository.findOwned(a,id,true,false);
        if(found.isEmpty())return;var w=found.get();
        gate.authorizeWorkflowPosting(a,w);
        if(w.version()!=version || w.posting().equals("POSTED") || !w.approval().approved())return;
        repository.update(w,w.approval(),w.validation(),"FAILED",w.total(),w.assessmentAmount(),w.itemCount(),w.stage(),w.configVersion(),w.stages(),w.forceAllowed(),VoucherWorkflowService.safeError(failure),clock.now());
        repository.history(a,id,"POSTING_FAILED","",clock.now());
    }
    private static void requirePostingCandidate(AppUserPrincipal actor) {
        if(!VoucherApprovalGate.canSendAnyIndividual(actor))
            throw new AccessDeniedException("Voucher posting unavailable");
    }
}
