package com.sacco.mvp.accounting.controller;

import com.sacco.mvp.accounting.dto.AccountOnboardingForm;
import com.sacco.mvp.accounting.dto.GeneralLedgerDtos.AccountFilter;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.security.AppUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;
import java.util.UUID;

@Controller
@RequiredArgsConstructor
@RequestMapping("/finance/accounts")
public class ChartOfAccountsPageController {
    private final GeneralLedgerService ledger;
    @InitBinder("accountForm") void bind(WebDataBinder binder) {
        binder.setAllowedFields("parentId","code","name","nameSw","normalBalance","kind","purpose","description","requestKey","reason","cashSection","equityComponent","incomeTaxExpense");
    }
    @GetMapping
    String chart(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="") String type,
            @RequestParam(defaultValue="") String kind,@RequestParam(defaultValue="") String state,
            @RequestParam(required=false) UUID parentId,@RequestParam(defaultValue="30") int size,
            @RequestParam(defaultValue="code") String sort,@RequestParam(defaultValue="asc") String direction,Model model,jakarta.servlet.http.HttpServletRequest request) {
        if(ledger.chartDefaultsMissing(actor))return defaultsPage(request,model);
        var filter=new AccountFilter(search.strip(),type,kind,state,parentId);
        if(parentId!=null) {
            var path=ledger.chartPath(actor,parentId);
            model.addAttribute("groupPath",path);model.addAttribute("selectedGroup",path.getLast());
        }
        model.addAttribute("accounts",ledger.chart(actor,filter,page,size,sort,direction));model.addAttribute("filter",filter);model.addAttribute("tablePageSize",size);
        model.addAttribute("sort",sort);model.addAttribute("direction",direction);
        model.addAttribute("accountTypes",List.of("ASSET","LIABILITY","EQUITY","EXPENSE","INCOME"));
        model.addAttribute("accountKinds",List.of("HEADING","POSTING"));
        return "accounting/accounts";
    }
    @GetMapping({"/groups/new","/posting/new"})
    @PreAuthorize("@access.requirePermissions(principal, 'ACCOUNTING_ACCOUNTS_CREATE')")
    String form(@AuthenticationPrincipal AppUserPrincipal actor,@ModelAttribute("accountForm") AccountOnboardingForm form,
            BindingResult errors,@RequestParam(defaultValue="") String parentSearch,@RequestParam(defaultValue="0") int parentPage,
            jakarta.servlet.http.HttpServletRequest request,Model model) {
        boolean group=request.getRequestURI().endsWith("/groups/new");
        if(ledger.chartDefaultsMissing(actor))return defaultsPage(request,model);
        if(form.getParentId()!=null && !errors.hasErrors()) {
            var parent=ledger.chartParent(actor,form.getParentId(),group);
            if(form.getCode()==null || form.getCode().isBlank())form.setCode(ledger.suggestChartCode(actor,parent.id(),group));
            if(form.getNormalBalance()==null || form.getNormalBalance().isBlank())form.setNormalBalance(
                List.of("ASSET","EXPENSE").contains(parent.type())?"DEBIT":"CREDIT");
        }
        return populateForm(actor,form,group,parentSearch,parentPage,model);
    }
    private String defaultsPage(jakarta.servlet.http.HttpServletRequest request,Model model) {
        String path=request.getRequestURI().substring(request.getContextPath().length());
        model.addAttribute("setupReturnTo",path+(request.getQueryString()==null?"":"?"+request.getQueryString()));
        return "accounting/account-defaults";
    }
    @PostMapping("/defaults")
    @PreAuthorize("@access.requirePermissions(principal, 'ACCOUNTING_ACCOUNTS_VIEW')")
    String defaults(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam String returnTo) {
        var destination=java.net.URI.create(returnTo);
        if(destination.isAbsolute() || destination.getRawAuthority()!=null || returnTo.contains("\\") || returnTo.contains("\r") || returnTo.contains("\n") ||
                !List.of("/finance/accounts","/finance/accounts/groups/new","/finance/accounts/posting/new").contains(destination.getRawPath()))
            throw new IllegalArgumentException("accounting.error.validation");
        ledger.provisionChartDefaults(actor);return "redirect:"+returnTo;
    }
    @GetMapping("/children")
    @PreAuthorize("@access.requirePermissions(principal, 'ACCOUNTING_ACCOUNTS_VIEW')")
    String children(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam UUID parentId,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="") String search,
            @RequestParam(defaultValue="") String type,@RequestParam(defaultValue="") String kind,
            @RequestParam(defaultValue="") String state,@RequestParam(defaultValue="code") String sort,
            @RequestParam(defaultValue="asc") String direction,jakarta.servlet.http.HttpServletResponse response,Model model) {
        model.addAttribute("accounts",ledger.chart(actor,new AccountFilter(search.strip(),type,kind,state,parentId),page,25,sort,direction));
        model.addAttribute("childFragment",true);
        response.setHeader("X-COA-Children","true");response.setHeader("Cache-Control","no-store");
        return "accounting/account-rows";
    }
    @PostMapping({"/groups","/posting"})
    @PreAuthorize("@access.requirePermissions(principal, 'ACCOUNTING_ACCOUNTS_CREATE')")
    String save(@AuthenticationPrincipal AppUserPrincipal actor,@ModelAttribute("accountForm") AccountOnboardingForm form,
            BindingResult errors,jakarta.servlet.http.HttpServletRequest request,Model model,RedirectAttributes flash,@RequestParam(defaultValue="SAVE") String command) {
        boolean group=request.getRequestURI().endsWith("/groups");
        if(!errors.hasErrors()) {
            try {
                if(!List.of("SAVE","DRAFT").contains(command))throw new IllegalArgumentException("accounting.error.versionInput");
                UUID version=ledger.onboardVersion(actor,form,group,command.equals("SAVE"));
                return "redirect:/finance/accounts/versions/"+version;
            } catch(IllegalArgumentException failure) {
                String key=errorKey(failure);
                String field=switch(key) {
                    case "accounting.error.chartCode","accounting.error.duplicate","accounting.error.accountCode" -> "code";
                    case "accounting.error.name" -> "name";
                    case "accounting.error.nameSw" -> "nameSw";
                    case "accounting.error.description" -> "description";
                    case "accounting.error.parent","accounting.error.chartParent" -> "parentId";
                    case "accounting.error.loanControl" -> "kind";
                    default -> null;
                };
                if(field==null)errors.reject(key);else errors.rejectValue(field,key);
            } catch(DataIntegrityViolationException failure) {errors.rejectValue("code","accounting.error.duplicate");}
        }
        return populateForm(actor,form,group,"",0,model);
    }
    private String populateForm(AppUserPrincipal actor,AccountOnboardingForm form,boolean group,String search,int page,Model model) {
        model.addAttribute("groupMode",group);model.addAttribute("parentSearch",search);
        model.addAttribute("parents",ledger.chartParents(actor,group,search,page));
        if(form.getParentId()!=null) {
            try {model.addAttribute("selectedParent",ledger.chartParent(actor,form.getParentId(),group));}
            catch(IllegalArgumentException failure) {model.addAttribute("parentError",errorKey(failure));}
        }
        model.addAttribute("accountPurposes",List.of("CASH","BANK","MOBILE_MONEY","CLEARING","SUSPENSE","LOAN_PRINCIPAL","INTEREST_RECEIVABLE","FEE_RECEIVABLE","ALLOWANCE","PAYABLE","FUNDING","CAPITAL","INCOME","EXPENSE","FIXED_ASSET","PREPAYMENT","TAX","INTERNAL_TRANSFER","OTHER"));
        return "accounting/account-form";
    }
    @ExceptionHandler(IllegalArgumentException.class)
    String error(IllegalArgumentException failure,RedirectAttributes flash,jakarta.servlet.http.HttpServletRequest request,
            jakarta.servlet.http.HttpServletResponse response,Model model) {
        if(request.getRequestURI().endsWith("/children")) {response.setStatus(400);return "accounting/account-rows";}
        if("accounting.error.mainGroupConflict".equals(errorKey(failure))) {
            response.setStatus(409);model.addAttribute("accountingError",errorKey(failure));return "accounting/error";
        }
        flash.addFlashAttribute("accountingError",errorKey(failure));return "redirect:/finance/accounts";
    }
    @ExceptionHandler(DataIntegrityViolationException.class)
    String conflict(RedirectAttributes flash) {
        flash.addFlashAttribute("accountingError","accounting.error.duplicate");return "redirect:/finance/accounts";
    }
    private static String errorKey(IllegalArgumentException failure) {
        return failure.getMessage()!=null && failure.getMessage().startsWith("accounting.error.")?failure.getMessage():"accounting.error.validation";
    }
}
