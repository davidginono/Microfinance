package com.sacco.mvp.platform.recovery.controller;

import com.sacco.mvp.platform.recovery.dto.RecoveryModels.Kind;
import com.sacco.mvp.platform.recovery.service.RecoveryOperationsService;
import com.sacco.mvp.security.AppUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.UUID;

@Controller
@RequiredArgsConstructor
@RequestMapping("/admin/institution-recovery")
public class RecoveryController {
    private final RecoveryOperationsService recovery;

    @GetMapping
    public String register(@AuthenticationPrincipal AppUserPrincipal actor,
                           @RequestParam(defaultValue="") String institution,@RequestParam(defaultValue="") String search,
                           @RequestParam(defaultValue="0") int page,Model model) {
        model.addAttribute("history",recovery.history(actor,institution,search,page));
        model.addAttribute("requestKey",UUID.randomUUID());
        model.addAttribute("page",page);
        model.addAttribute("search",search);
        model.addAttribute("recoveryEnabled",recovery.enabled());
        return "admin/institution-recovery";
    }

    @PostMapping
    public String queue(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam String institution,@RequestParam UUID requestKey,
                        @RequestParam Kind kind,@RequestParam(required=false) UUID source,@RequestParam(defaultValue="") String reason,
                        Model model,RedirectAttributes flash) {
        try { recovery.enqueue(actor,institution,requestKey,kind,source,reason); }
        catch (IllegalArgumentException failure) {
            model.addAttribute("recoveryError",failure.getMessage());
            model.addAttribute("reason",reason);
            model.addAttribute("source",source);
            return register(actor,institution,"",0,model);
        }
        flash.addFlashAttribute("successMessageCode","institutionRecovery.queued");
        flash.addAttribute("institution",institution);
        return "redirect:/admin/institution-recovery";
    }
}
