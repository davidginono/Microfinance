package com.sacco.mvp.accounting.assets.controller;

import com.sacco.mvp.accounting.assets.dto.FixedAssets.*;
import com.sacco.mvp.accounting.assets.service.FixedAssetService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.ApplicationClock;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

@Controller
@RequiredArgsConstructor
@RequestMapping("/finance/fixed-assets")
public class FixedAssetController {
    private static final String ROOT = "/finance/fixed-assets";
    private static final String JSP = "accounting/assets/";
    private final FixedAssetService service;
    private final ApplicationClock clock;

    @InitBinder("assetForm")
    public void assetBinder(WebDataBinder binder) {
        binder.setAllowedFields("requestKey","tag","name","category","basis","acquiredOn","readyOn","cost","residual",
            "lifeMonths","openingDepreciation","costAccount","accumulatedAccount","expenseAccount","paymentAccount",
            "voucherNumber","evidence","confirmed");
    }

    @InitBinder("disposalForm")
    public void disposalBinder(WebDataBinder binder) {
        binder.setAllowedFields("requestKey","date","proceeds","proceedsAccount","gainAccount","lossAccount","preview","evidence");
    }

    @GetMapping
    public String register(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam(defaultValue="") String search,
                           @RequestParam(defaultValue="0") int page,
                           @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate through,Model model) {
        LocalDate date = through==null?clock.today():through;
        model.addAttribute("result",service.register(actor,date,search,page));
        model.addAttribute("through",date);
        model.addAttribute("search",search);
        model.addAttribute("today",clock.today());
        return JSP+"register";
    }

    @GetMapping("/new")
    public String create(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam(defaultValue="PURCHASE") Basis basis,Model model) {
        service.authorize(actor,"FIXED_ASSETS_CREATE");
        var form = new AssetForm();
        form.setBasis(basis);
        form.setAcquiredOn(clock.today());
        form.setReadyOn(clock.today());
        model.addAttribute("assetForm",form);
        return assetForm(actor,form,model);
    }

    @PostMapping
    public String save(@AuthenticationPrincipal AppUserPrincipal actor,@ModelAttribute("assetForm") AssetForm form,
                       BindingResult errors,Model model,RedirectAttributes flash) {
        service.authorize(actor,"FIXED_ASSETS_CREATE");
        if (!errors.hasErrors()) {
            try {
                return posted(service.record(actor,form),ROOT+"/"+form.getRequestKey(),"asset.saved",flash);
            } catch (IllegalArgumentException | DataIntegrityViolationException failure) {
                errors.reject(FixedAssetService.validationMessage(failure));
            }
        }
        return assetForm(actor,form,model);
    }

    @GetMapping("/accounts/{role}")
    @ResponseBody
    public ResponseEntity<List<Choice>> accounts(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable AccountRole role,
        @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.accounts(actor,role,search,null,page));
    }

    @GetMapping("/depreciation")
    public String depreciation(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam(required=false) String month,Model model) {
        service.authorize(actor);
        String selected = month==null?YearMonth.from(clock.today()).minusMonths(1).toString():month;
        model.addAttribute("month",selected);
        model.addAttribute("requestKey",UUID.randomUUID());
        try { model.addAttribute("run",service.preview(actor,selected)); }
        catch (IllegalArgumentException invalid) { model.addAttribute("assetError",FixedAssetService.validationMessage(invalid)); }
        return JSP+"depreciation";
    }

    @PostMapping("/depreciation")
    public String depreciate(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam String month,
                             @RequestParam UUID requestKey,@RequestParam String preview,Model model,RedirectAttributes flash) {
        try {
            return posted(service.depreciate(actor,month,requestKey,preview),ROOT+"/depreciation?month="+month,"asset.posted",flash);
        } catch (IllegalArgumentException | DataIntegrityViolationException failure) {
            model.addAttribute("assetError",FixedAssetService.validationMessage(failure));
            return depreciation(actor,month,model);
        }
    }

    @GetMapping("/reconciliation")
    public String reconciliation(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam(defaultValue="0") int page,
        @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate through,Model model) {
        LocalDate date = through==null?clock.today():through;
        model.addAttribute("result",service.reconciliation(actor,date,page));
        model.addAttribute("through",date);
        model.addAttribute("today",clock.today());
        return JSP+"reconciliation";
    }

    @GetMapping("/{id}")
    public String detail(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID id,@RequestParam(defaultValue="0") int page,Model model) {
        model.addAttribute("asset",service.detail(actor,id));
        model.addAttribute("result",service.movements(actor,id,page));
        return JSP+"details";
    }

    @GetMapping("/{id}/dispose")
    public String disposalForm(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID id,Model model) {
        service.authorize(actor,"FIXED_ASSETS_POST","ACCOUNTING_JOURNALS_VIEW","ACCOUNTING_JOURNALS_CREATE");
        var form = new DisposalForm();
        form.setDate(clock.today());
        model.addAttribute("disposalForm",form);
        return disposalForm(actor,id,form,model);
    }

    @PostMapping("/{id}/dispose")
    public String dispose(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID id,
                          @ModelAttribute("disposalForm") DisposalForm form,BindingResult errors,
                          @RequestParam(defaultValue="preview") String action,Model model,RedirectAttributes flash) {
        service.authorize(actor,"FIXED_ASSETS_POST","ACCOUNTING_JOURNALS_VIEW","ACCOUNTING_JOURNALS_CREATE");
        if (!errors.hasErrors()) {
            try {
                if ("post".equals(action)) return posted(service.dispose(actor,id,form),ROOT+"/"+id,"asset.posted",flash);
                var preview = service.previewDisposal(actor,id,form);
                model.addAttribute("disposal",preview);
                form.setPreview(preview.fingerprint());
            } catch (IllegalArgumentException | DataIntegrityViolationException failure) {
                errors.reject(FixedAssetService.validationMessage(failure));
                if ("post".equals(action)) {
                    try {
                        var preview = service.previewDisposal(actor,id,form);
                        form.setPreview(preview.fingerprint());
                        model.addAttribute("disposal",preview);
                    } catch (IllegalArgumentException ignored) {
                        // The entered details remain in the form for correction.
                    }
                }
            }
        }
        return disposalForm(actor,id,form,model);
    }

    private String posted(Posting posting,String destination,String code,RedirectAttributes flash) {
        if (posting.workflow()!=null && posting.voucher()==null) {
            flash.addFlashAttribute("successMessageCode","asset.sent");
            return "redirect:/finance/approval/"+posting.workflow();
        }
        flash.addFlashAttribute("successMessageCode",code);
        if (posting.voucher()!=null) flash.addFlashAttribute("assetVoucher",posting.voucher());
        return "redirect:"+destination;
    }

    private String assetForm(AppUserPrincipal actor,AssetForm form,Model model) {
        model.addAttribute("today",clock.today());
        model.addAttribute("costChoice",choice(actor,AccountRole.COST,form.getCostAccount()));
        model.addAttribute("accumulatedChoice",choice(actor,AccountRole.ACCUMULATED,form.getAccumulatedAccount()));
        model.addAttribute("expenseChoice",choice(actor,AccountRole.EXPENSE,form.getExpenseAccount()));
        model.addAttribute("paymentChoice",choice(actor,AccountRole.PAYMENT,form.getPaymentAccount()));
        return JSP+"form";
    }

    private String disposalForm(AppUserPrincipal actor,UUID id,DisposalForm form,Model model) {
        model.addAttribute("asset",service.detail(actor,id));
        model.addAttribute("today",clock.today());
        model.addAttribute("proceedsChoice",choice(actor,AccountRole.PROCEEDS,form.getProceedsAccount()));
        model.addAttribute("gainChoice",choice(actor,AccountRole.GAIN,form.getGainAccount()));
        model.addAttribute("lossChoice",choice(actor,AccountRole.LOSS,form.getLossAccount()));
        return JSP+"disposal";
    }

    private Choice choice(AppUserPrincipal actor,AccountRole role,UUID id) {
        return id==null?null:service.accounts(actor,role,"",id,0).stream().findFirst().orElse(null);
    }
}
