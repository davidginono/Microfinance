package com.sacco.mvp.accounting.workflows.service;

import com.sacco.mvp.accounting.dto.AccountVersionDtos.PolicyForm;
import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.GroupRuleForm;
import com.sacco.mvp.accounting.loans.service.LoanGroupApprovalService;
import com.sacco.mvp.accounting.penalties.dto.Penalties.Setup;
import com.sacco.mvp.accounting.penalties.service.PenaltyPolicyService;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.accounting.service.OpeningBalanceService;
import com.sacco.mvp.accounting.workflows.dto.WorkflowSettings.*;
import com.sacco.mvp.accounting.workflows.repository.WorkflowSettingsRepository;
import com.sacco.mvp.accounting.year.dto.FinancialYearModels.*;
import com.sacco.mvp.accounting.year.service.FinancialYearService;
import com.sacco.mvp.domain.Position;
import com.sacco.mvp.domain.UserClaim;
import com.sacco.mvp.security.MissingPermissionException;
import com.sacco.mvp.security.AppUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(readOnly=true)
public class WorkflowSettingsService {
    private final GeneralLedgerService access;
    private final WorkflowSettingsRepository rules;
    private final OpeningBalanceService openings;
    private final FinancialYearService years;
    private final LoanGroupApprovalService loans;
    private final PenaltyPolicyService penalties;

    public void view(AppUserPrincipal actor) {access.requireActor(actor,"APPROVAL_WORKFLOWS_VIEW");}

    public List<Integer> years(AppUserPrincipal actor) {
        view(actor); return rules.years(actor);
    }
    public List<Choice> products(AppUserPrincipal actor,String query) {
        view(actor); return rules.products(actor,search(query),null);
    }
    public boolean isCustomProduct(AppUserPrincipal actor,UUID product) {
        view(actor);
        return rules.isCustomProduct(actor,product);
    }
    public Choice product(AppUserPrincipal actor,UUID id) {
        view(actor);
        if (id==null) throw error("product");
        return rules.products(actor,"",id).stream().findFirst().orElseThrow(()->error("product"));
    }
    public boolean canEdit(AppUserPrincipal actor,Area area,Operation op) {
        return missingEditClaims(actor,area,op).isEmpty();
    }
    private List<UserClaim> missingEditClaims(AppUserPrincipal actor,Area area,Operation op) {
        var claims=access.actorClaims(actor);
        var required=new ArrayList<>(List.of("APPROVAL_WORKFLOWS_VIEW","APPROVAL_WORKFLOWS_CONFIGURE"));
        if(op!=null && op.configureClaim!=null) required.add(op.configureClaim);
        switch(area) {
            case OPENING -> required.add("ACCOUNTING_OPENING_BALANCES_VIEW");
            case ACCOUNTS -> required.add("ACCOUNTING_ACCOUNT_RULES_VIEW");
            case YEAR_CLOSE -> required.add("FINANCIAL_YEARS_VIEW");
            case LOANS,PENALTIES -> required.addAll(List.of("APPROVAL_FLOW_VIEW","APPROVAL_FLOW_CONFIGURE"));
            default -> { }
        }
        if(area==Area.PENALTIES) required.add("LOAN_PENALTIES_CONFIGURE");
        return required.stream().map(UserClaim::valueOf).filter(claim->!claims.contains(claim)).toList();
    }

    public List<Choice> staff(AppUserPrincipal actor,Operation op,String query,UUID selected) {
        requireEdit(actor,op.area,op);
        var choices=new ArrayList<>(rules.staff(actor,op,search(query),null,null));
        if(selected!=null && choices.stream().noneMatch(c->c.id().equals(selected)))
            choices.addAll(rules.staff(actor,op,"",selected,null));
        return choices;
    }

    public record Settings(Rule rule,int sourceRevision) {}
    public Settings settings(AppUserPrincipal actor,Operation op,Integer year) {
        view(actor);
        String context=context(op,year);
        boolean direct=false;
        int version=0;
        if(op.area==Area.OPENING) direct=!rules.openingReview(actor);
        if(op.area==Area.ACCOUNTS) {
            var policy=rules.accountPolicy(actor);
            version=policy.version();
            direct=policy.automatic(op.name().substring(8));
        }
        if(op==Operation.YEAR_CLOSE) {
            var value=rules.year(actor,year);
            version=value.revision();
            direct=!value.reviewRequired();
        }
        var rule=rules.rule(actor,op,context).orElse(null);
        return new Settings(rule==null?new Rule(0,direct,null,null,null):
            new Rule(rule.revision(),direct,rule.staff(),rule.staffName(),rule.group()),version);
    }

    @Transactional
    public void save(AppUserPrincipal actor,Update u) {
        Operation op=Objects.requireNonNull(u.operation());
        requireEdit(actor,op.area,op);
        String context=context(op,u.year());
        rules.lock(actor,op,context);
        var current=settings(actor,op,u.year());
        if(current.rule().revision()!=u.expected() || current.sourceRevision()!=u.sourceRevision()) throw error("stale");
        if(u.mode()==null || u.reason()==null || u.reason().isBlank() || u.reason().strip().length()>500) throw error("input");
        if(u.mode()==Mode.DIRECT && !op.permitsDirect()) throw error("required");
        if(u.mode()==Mode.STAFF && (u.staff()==null || rules.staff(actor,op,"",u.staff(),null).isEmpty())) throw error("staff");
        if(u.mode()==Mode.GROUP && (u.group()==null || !Position.staffAssignableRoles().contains(u.group()) || u.group()==Position.ADMIN)) throw error("group");
        if(u.mode()==Mode.GROUP && rules.staff(actor,op,"",null,u.group().name()).isEmpty()) throw error("emptyGroup");
        boolean direct=u.mode()==Mode.DIRECT;
        if(op==Operation.OPENING) openings.configureApproval(actor,!direct);
        if(op.area==Area.ACCOUNTS && direct!=current.rule().direct()) {
            var policy=access.accountApprovalPolicy(actor);
            var f=new PolicyForm();
            f.setVersion(current.sourceRevision());
            f.setReason(u.reason());
            f.setCreateAutomatic(op==Operation.ACCOUNT_CREATE?direct:policy.createAutomatic());
            f.setUpdateAutomatic(op==Operation.ACCOUNT_UPDATE?direct:policy.updateAutomatic());
            f.setDeactivateAutomatic(op==Operation.ACCOUNT_DEACTIVATE?direct:policy.deactivateAutomatic());
            f.setReactivateAutomatic(op==Operation.ACCOUNT_REACTIVATE?direct:policy.reactivateAutomatic());
            access.configureAccountApproval(actor,f);
        }
        if(op==Operation.YEAR_CLOSE) {
            var y=rules.year(actor,u.year());
            years.change(actor,u.year(),new Command(UUID.randomUUID(),u.sourceRevision(),Action.CONFIGURE,u.reason(),
                y.earningsAccount(),!direct,y.bankPdfRequired()));
        }
        rules.save(actor,u,context);
    }

    public GroupRuleForm loan(AppUserPrincipal actor,UUID product,boolean custom) {
        view(actor);
        return loans.workspaceRule(actor,custom?null:product(actor,product).id(),custom);
    }
    public com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.ReviewStaffing staffing(AppUserPrincipal actor,GroupRuleForm rule) {
        view(actor);
        return loans.workspaceStaffing(actor,rule);
    }
    @Transactional
    public void saveLoan(AppUserPrincipal actor,UUID product,boolean custom,GroupRuleForm form) {
        requireEdit(actor,Area.LOANS,null);
        if(custom) loans.saveCustomRule(actor,form);
        else {
            form.setProductId(product(actor,product).id());
            loans.saveRule(actor,form);
        }
    }
    public Setup penalty(AppUserPrincipal actor,UUID product) {
        view(actor); return penalties.workflowEditor(actor,product(actor,product).id());
    }
    @Transactional
    public void savePenalty(AppUserPrincipal actor,UUID product,Setup form) {
        requireEdit(actor,Area.PENALTIES,null);
        penalties.saveWorkflow(actor,product(actor,product).id(),form);
    }
    private void requireEdit(AppUserPrincipal actor,Area area,Operation op) {
        var missing=missingEditClaims(actor,area,op);
        if(!missing.isEmpty()) throw new MissingPermissionException(missing,false);
    }
    private static String context(Operation op,Integer year) {
        if(op!=Operation.YEAR_CLOSE) return "";
        if(year==null || year<1900 || year>9999) throw error("year");
        return year.toString();
    }
    private static String search(String query) {
        if(query==null || query.length()>100) throw error("input");
        return query.strip();
    }
    private static IllegalArgumentException error(String key) {
        return new IllegalArgumentException("workflows.error."+key);
    }
}
