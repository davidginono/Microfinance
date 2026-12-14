package com.sacco.mvp.accounting.penalties.service;

import com.sacco.mvp.accounting.charges.service.LoanChargeService;
import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.RecordForm;
import com.sacco.mvp.accounting.penalties.dto.Penalties.*;
import com.sacco.mvp.accounting.penalties.repository.PenaltyPolicyRepository;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.math.BigDecimal;
import java.util.*;
import static com.sacco.mvp.accounting.penalties.dto.Penalties.require;

@Service
@RequiredArgsConstructor
public class PenaltyPolicyService {
    private final PenaltyPolicyRepository policies;
    private final LoanChargeService charges;
    private final GeneralLedgerService access;
    private final ApplicationClock clock;
    private final AuditService audit;

    @Transactional(readOnly=true)
    public Setup editor(AppUserPrincipal actor,UUID product) {
        access.requireActor(actor,"LOAN_PRODUCTS_VIEW");
        Setup form = new Setup();
        Settings current = policies.settings(actor,product,false);
        form.setPolicy(current.policy());
        form.setRevision(current.revision());
        Terms terms = current.terms();
        if (terms != null) {
            form.setEnabled(true);
            form.setScope(terms.scope());
            form.setMethod(terms.method());
            if (terms.method()==Method.FIXED) form.setAmount(terms.value());
            else form.setRate(terms.value());
            form.setBasis(terms.basis());
            form.setGrace(terms.graceDays()>0);
            form.setGraceDays(terms.graceDays());
            form.setLimit(terms.cap()!=null);
            form.setCap(terms.cap());
            form.setRepeat(terms.repeat());
            form.setIncome(terms.income());
            form.setReceivable(terms.receivable());
        }
        if (current.workflow()!=null) {
            form.setPosting(rows(current.workflow().posting()));
            form.setResume(rows(current.workflow().resume()));
        }
        return form;
    }

    @Transactional(readOnly=true)
    public Setup workflowEditor(AppUserPrincipal actor,UUID product) {
        access.requireActor(actor,"APPROVAL_WORKFLOWS_VIEW");
        Settings current=policies.settings(actor,product,false);
        Setup form=new Setup();
        form.setRevision(current.revision());
        if(current.workflow()!=null) {
            form.setPosting(rows(current.workflow().posting()));
            form.setResume(rows(current.workflow().resume()));
        }
        return form;
    }

    private List<Reviewer> rows(List<Step> steps) {
        return steps.stream().map(step -> {
            Reviewer row = new Reviewer();
            row.setGroup(step.group());
            row.setCount(step.count());
            return row;
        }).toList();
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void save(AppUserPrincipal actor, UUID product, Setup form) {
        if (form==null || !form.isPresent()) return;
        access.requireActor(actor,"LOAN_PENALTIES_CONFIGURE");
        Settings current = policies.settings(actor,product,true);
        require(current.policy()==form.getPolicy(),"stale");
        Terms terms = form.isEnabled() ? terms(form) : null;
        if (Objects.equals(current.terms(),terms)) return;
        access.requireActor(actor,"LOAN_PRODUCTS_CONFIGURE");
        if (terms!=null) {
            access.requireActor(actor,"ACCOUNTING_ACCOUNTS_UPDATE");
            charges.checkPenaltyAccounts(actor,terms.receivable(),terms.income());
        }
        policies.price(actor,product,terms,clock.now());
        audit.logEvent("ACCOUNTING_LOAN_CHARGES",product,"PENALTY_SETTINGS_SAVED",actor.getMemberId(),
            AuditEventStatus.SUCCESS,"Penalty configuration","LOAN_PRODUCT",product.toString(),
            actor.getSaccoId(),actor.getStationId(),Map.of("enabled",terms!=null));
    }

    @Transactional
    public void saveWorkflow(AppUserPrincipal actor,UUID product,Setup input) {
        access.requireActor(actor,"LOAN_PENALTIES_CONFIGURE");
        access.requireActor(actor,"APPROVAL_FLOW_VIEW");
        access.requireActor(actor,"APPROVAL_FLOW_CONFIGURE");
        Settings current=policies.settings(actor,product,true);
        require(current.revision()==input.getRevision(),"stale");
        Workflow workflow=new Workflow(steps(input.getPosting()),steps(input.getResume()));
        if (!workflow.equals(current.workflow())) {
            policies.route(actor,product,workflow,clock.now());
            audit.logEvent("ACCOUNTING_LOAN_CHARGES",product,"PENALTY_WORKFLOW_CONFIGURED",actor.getMemberId(),
                AuditEventStatus.SUCCESS,"Penalty workflow","LOAN_PRODUCT",product.toString(),actor.getSaccoId(),actor.getStationId(),Map.of());
        }
    }

    private Terms terms(Setup f) {
        require(f.getMethod()!=null && f.getScope()!=null,"terms");
        boolean fixed = f.getMethod()==Method.FIXED;
        BigDecimal value = fixed ? f.getAmount() : f.getRate();
        require(value!=null && value.signum()>0 && value.scale()<=(fixed?2:4) && value.precision()-value.scale()<=16,"terms");
        require(fixed || f.getBasis()!=null && value.compareTo(BigDecimal.valueOf(100))<=0,"terms");
        require(!f.isGrace() || f.getGraceDays()!=null && f.getGraceDays()>0 && f.getGraceDays()<=36500,"grace");
        require(!f.isLimit() || f.getCap()!=null && f.getCap().signum()>0 && f.getCap().scale()<=2
            && f.getCap().precision()-f.getCap().scale()<=16,"cap");
        require(f.getReceivable()!=null && f.getIncome()!=null,"accounts");
        return new Terms(f.getScope(),f.getMethod(),value.setScale(fixed?2:4),fixed?null:f.getBasis(),
            f.isGrace()?f.getGraceDays():0,f.isRepeat(),f.isLimit()?f.getCap().setScale(2):null,
            f.getReceivable(),f.getIncome());
    }

    private List<Step> steps(List<Reviewer> rows) {
        require(rows!=null && !rows.isEmpty() && rows.size()<=10,"steps");
        List<Step> steps = new ArrayList<>();
        for (Reviewer row : rows) {
            if(row==null || (row.getGroup()==null && row.getCount()==null)) continue;
            require(row!=null && row.getGroup()!=null && row.getGroup()!=Position.ADMIN
                && Position.staffAssignableRoles().contains(row.getGroup()) && row.getCount()!=null
                && row.getCount()>=1 && row.getCount()<=10,"steps");
            steps.add(new Step(row.getGroup(),row.getCount()));
        }
        require(!steps.isEmpty() && steps.stream().mapToInt(Step::count).sum()<=50,"steps");
        return List.copyOf(steps);
    }

    public Settings forRecording(AppUserPrincipal actor,RecordForm form,boolean lock) {
        if (!"CONFIGURED".equals(form.getLoanMode()) || form.getProductId()==null) return null;
        access.requireActor(actor,"LOAN_RECORDING_CREATE");
        Settings current = policies.settings(actor,form.getProductId(),lock);
        return current.terms()==null ? null : current;
    }

    public Agreement agreement(AppUserPrincipal actor, RecordForm form, RepaymentFrequency frequency,boolean lock) {
        Settings current = forRecording(actor,form,lock);
        if (current==null) {
            require(!Boolean.TRUE.equals(form.getPenaltyAgreed()),"stale");
            return null;
        }
        require(Objects.equals(form.getPenaltyPolicy(),current.policy()),"stale");
        require(form.getPenaltyAgreed()!=null,"confirm");
        if (!form.getPenaltyAgreed()) return new Agreement(current.policy(),null,frequency,false,null,null);
        require(current.workflow()!=null,"steps");
        require(validText(form.getPenaltyReference()) && validText(form.getPenaltyClause()),"evidence");
        Terms terms = current.terms();
        if (lock) charges.checkPenaltyAccounts(actor,terms.receivable(),terms.income());
        return new Agreement(current.policy(),terms,frequency,true,form.getPenaltyReference().strip(),form.getPenaltyClause().strip());
    }

    private boolean validText(String text) {
        return text!=null && !text.isBlank() && text.length()<=500 && text.chars().noneMatch(Character::isISOControl);
    }
}
