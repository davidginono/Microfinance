package com.sacco.mvp.accounting.workflows.controller;

import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.GroupRuleForm;
import com.sacco.mvp.accounting.penalties.dto.Penalties.Setup;
import com.sacco.mvp.accounting.workflows.dto.WorkflowSettings.*;
import com.sacco.mvp.accounting.workflows.service.WorkflowSettingsService;
import com.sacco.mvp.domain.Position;
import com.sacco.mvp.security.AppUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.util.*;

@Controller
@RequestMapping("/finance/approval-workflows")
@PreAuthorize("@access.requirePermissions(principal,'APPROVAL_WORKFLOWS_VIEW')")
@RequiredArgsConstructor
public class WorkflowSettingsController {
    private static final String ROOT="/finance/approval-workflows";
    private final WorkflowSettingsService workflows;

    @InitBinder("groupRuleForm") void bindLoan(WebDataBinder b) {
        b.setAutoGrowCollectionLimit(10);
        b.setAllowedFields("expectedRevision","groups[*]","approvals[*]","actions[*]","route","senderGroup","payoutGroup");
    }
    @InitBinder("penaltySetup") void bindPenalty(WebDataBinder b) {
        b.setAutoGrowCollectionLimit(10);
        b.setAllowedFields("revision","posting[*].group","posting[*].count","resume[*].group","resume[*].count");
    }

    @GetMapping
    public String index(@AuthenticationPrincipal AppUserPrincipal a,Model m) {
        workflows.view(a);
        m.addAttribute("areas",Area.values());
        return "accounting/workflows/index";
    }

    @GetMapping("/{area}")
    public String section(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable Area area,
                          @RequestParam(required=false) Operation operation,@RequestParam(required=false) Integer year,
                          @RequestParam(required=false) UUID product,@RequestParam(defaultValue="false") boolean custom,
                          @RequestParam(defaultValue="") String search,Model m) {
        workflows.view(a);
        m.addAttribute("area",area.name());
        m.addAttribute("branch",a.getStationId());
        m.addAttribute("userGroups",Position.staffAssignableRoles().stream().filter(g->g!=Position.ADMIN).toList());
        if (area==Area.LOANS || area==Area.PENALTIES) {
            m.addAttribute("canEdit",workflows.canEdit(a,area,null));
            if(area==Area.LOANS && !custom && product!=null && workflows.isCustomProduct(a,product))
                return "redirect:"+ROOT+"/LOANS?custom=true";
            custom=custom && area==Area.LOANS;
            m.addAttribute("customWorkflow",custom);
            m.addAttribute("search",search);
            if(product==null && !custom) m.addAttribute("products",workflows.products(a,search));
            else {
                if(!custom) m.addAttribute("product",workflows.product(a,product));
                if(area==Area.LOANS) {
                    var saved=workflows.loan(a,product,custom);
                    if(!m.containsAttribute("groupRuleForm")) m.addAttribute("groupRuleForm",saved);
                    m.addAttribute("reviewStaffing",workflows.staffing(a,saved));
                }
                if(area==Area.PENALTIES && !m.containsAttribute("penaltySetup")) m.addAttribute("penaltySetup",workflows.penalty(a,product));
            }
        } else {
            var operations=Arrays.stream(Operation.values()).filter(op->op.area==area).toList();
            var op=operation==null?operations.getFirst():operation;
            if(op.area!=area) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST);
            m.addAttribute("operations",operations);
            m.addAttribute("op",op);
            if(area==Area.YEAR_CLOSE) {
                var years=workflows.years(a);
                m.addAttribute("years",years);
                if(year==null && !years.isEmpty()) year=years.getFirst();
                m.addAttribute("year",year);
            }
            if(area!=Area.YEAR_CLOSE || year!=null) {
                var settings=workflows.settings(a,op,year);
                m.addAttribute("settings",settings);
                boolean canEdit=workflows.canEdit(a,area,op);
                m.addAttribute("canEdit",canEdit);
                if(canEdit) {
                    var input=(Update)m.asMap().get("input");
                    m.addAttribute("search",search);
                    m.addAttribute("staffChoices",workflows.staff(a,op,search,input==null?settings.rule().staff():input.staff()));
                }
            }
        }
        return "accounting/workflows/section";
    }

    @PostMapping("/rule")
    @PreAuthorize("@access.requirePermissions(principal,'APPROVAL_WORKFLOWS_VIEW','APPROVAL_WORKFLOWS_CONFIGURE')")
    public String save(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam Operation operation,@RequestParam(required=false) Integer year,
                       @RequestParam long expected,@RequestParam int sourceRevision,@RequestParam Mode mode,@RequestParam(required=false) UUID staff,
                       @RequestParam(required=false) Position group,@RequestParam String reason,RedirectAttributes flash,Model m) {
        var u=new Update(operation,year,expected,sourceRevision,mode,staff,group,reason);
        try {workflows.save(a,u);}
        catch(IllegalArgumentException e) {
            m.addAttribute("input",u);m.addAttribute("error",e.getMessage());
            return section(a,operation.area,operation,year,null,false,"",m);
        }
        saved(flash);
        return "redirect:"+ROOT+"/"+operation.area+"?operation="+operation+(year==null?"":"&year="+year);
    }
    @PostMapping("/loan")
    @PreAuthorize("@access.requirePermissions(principal,'APPROVAL_WORKFLOWS_VIEW','APPROVAL_WORKFLOWS_CONFIGURE')")
    public String loan(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam(required=false) UUID product,@RequestParam(defaultValue="false") boolean custom,
                       @ModelAttribute("groupRuleForm") GroupRuleForm form,BindingResult errors,Model m,RedirectAttributes flash) {
        try {
            if(errors.hasErrors()) throw new IllegalArgumentException("loanGroups.error.steps");
            workflows.saveLoan(a,product,custom,form);
        } catch(IllegalArgumentException e) {
            m.addAttribute("error",e.getMessage());return section(a,Area.LOANS,null,null,product,custom,"",m);
        }
        saved(flash);
        return "redirect:"+ROOT+"/LOANS?"+(custom?"custom=true":"product="+product);
    }
    @PostMapping("/penalties")
    @PreAuthorize("@access.requirePermissions(principal,'APPROVAL_WORKFLOWS_VIEW','APPROVAL_WORKFLOWS_CONFIGURE')")
    public String penalty(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam UUID product,
                          @ModelAttribute("penaltySetup") Setup form,BindingResult errors,Model m,RedirectAttributes flash) {
        try {
            if(errors.hasErrors()) throw new IllegalArgumentException("penalty.error.steps");
            workflows.savePenalty(a,product,form);
        } catch(IllegalArgumentException e) {
            m.addAttribute("error",e.getMessage());return section(a,Area.PENALTIES,null,null,product,false,"",m);
        }
        saved(flash);
        return "redirect:"+ROOT+"/PENALTIES?product="+product;
    }

    private static void saved(RedirectAttributes flash) {flash.addFlashAttribute("successMessageCode","workflows.saved");}
}
