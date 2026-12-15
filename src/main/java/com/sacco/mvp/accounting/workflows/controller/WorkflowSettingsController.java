package com.sacco.mvp.accounting.workflows.controller;

import com.sacco.mvp.accounting.penalties.dto.Penalties.Setup;
import com.sacco.mvp.accounting.workflows.dto.WorkflowSettings.*;
import com.sacco.mvp.accounting.workflows.service.WorkflowSettingsService;
import com.sacco.mvp.domain.Position;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.security.MissingPermissionException;
import com.sacco.mvp.web.WorkspaceDenial;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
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
    private final MessageSource messages;
    private final HttpServletRequest request;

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
                          @RequestParam(required=false) UUID product,
                          @RequestParam(defaultValue="") String search,Model m) {
        workflows.view(a);
        m.addAttribute("area",area.name());
        m.addAttribute("branch",a.getStationId());
        m.addAttribute("userGroups",Position.staffAssignableRoles().stream().filter(g->g!=Position.ADMIN).toList());
        if (area==Area.PENALTIES) {
            editAccess(a,area,null,m);
            m.addAttribute("search",search);
            if (product==null) m.addAttribute("products",workflows.products(a,search));
            else {
                m.addAttribute("product",workflows.product(a,product));
                if (!m.containsAttribute("penaltySetup")) m.addAttribute("penaltySetup",workflows.penalty(a,product));
            }
        } else {
            var operations=Arrays.stream(Operation.values()).filter(op->op.area==area).toList();
            var op=operation==null?operations.getFirst():operation;
            if(op.area!=area) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST);
            m.addAttribute("operations",operations);
            m.addAttribute("op",op);
            boolean canEdit=editAccess(a,area,op,m);
            if(area==Area.YEAR_CLOSE) {
                var years=workflows.years(a);
                m.addAttribute("years",years);
                if(year==null && !years.isEmpty()) year=years.getFirst();
                m.addAttribute("year",year);
            }
            if(area!=Area.YEAR_CLOSE || year!=null) {
                var settings=workflows.settings(a,op,year);
                m.addAttribute("settings",settings);
                if(canEdit) {
                    var input=(Update)m.asMap().get("input");
                    m.addAttribute("search",search);
                    m.addAttribute("staffChoices",workflows.staff(a,op,search,input==null?settings.rule().staff():input.staff()));
                }
            }
        }
        return "accounting/workflows/section";
    }

    private boolean editAccess(AppUserPrincipal actor,Area area,Operation operation,Model model) {
        var missing=workflows.missingEditClaims(actor,area,operation);
        model.addAttribute("canEdit",missing.isEmpty());
        if(!missing.isEmpty()) {
            model.addAttribute("editNotice",WorkspaceDenial.describe(request,messages,
                new MissingPermissionException(missing,false),true));
        }
        return missing.isEmpty();
    }

    @GetMapping("/reviewers")
    public ResponseEntity<List<Choice>> reviewers(@AuthenticationPrincipal AppUserPrincipal actor,
            @RequestParam Operation operation,@RequestParam(defaultValue="") String search,
            @RequestParam(defaultValue="0") int page) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(workflows.reviewers(actor,operation,search,page));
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
            return section(a,operation.area,operation,year,null,"",m);
        }
        saved(flash);
        return "redirect:"+ROOT+"/"+operation.area+"?operation="+operation+(year==null?"":"&year="+year);
    }
    @PostMapping("/penalties")
    @PreAuthorize("@access.requirePermissions(principal,'APPROVAL_WORKFLOWS_VIEW','APPROVAL_WORKFLOWS_CONFIGURE')")
    public String penalty(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam UUID product,
                          @ModelAttribute("penaltySetup") Setup form,BindingResult errors,Model m,RedirectAttributes flash) {
        try {
            if(errors.hasErrors()) throw new IllegalArgumentException("penalty.error.steps");
            workflows.savePenalty(a,product,form);
        } catch(IllegalArgumentException e) {
            m.addAttribute("error",e.getMessage());return section(a,Area.PENALTIES,null,null,product,"",m);
        }
        saved(flash);
        return "redirect:"+ROOT+"/PENALTIES?product="+product;
    }

    private static void saved(RedirectAttributes flash) {flash.addFlashAttribute("successMessageCode","workflows.saved");}
}
