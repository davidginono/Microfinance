package com.sacco.mvp.clients.exit.controller;

import com.sacco.mvp.clients.exit.dto.ClientExitModels.*;
import com.sacco.mvp.clients.exit.service.ClientExitService;
import com.sacco.mvp.clients.onboarding.service.OnboardingService;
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
@RequestMapping("/finance/clients/onboarding/{id}/exit")
public class ClientExitController {
    private final ClientExitService exits;
    private final OnboardingService clients;

    @GetMapping
    public String details(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID id,
                          @RequestParam(defaultValue="0") int page,Model model) {
        model.addAttribute("client",clients.client(actor,id));
        model.addAttribute("exit",exits.view(actor,id,page));
        model.addAttribute("page",page);
        model.addAttribute("requestKey",UUID.randomUUID());
        return "onboarding/exit";
    }

    @PostMapping
    public String change(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID id,
                         @RequestParam UUID requestKey,@RequestParam(required=false) UUID expected,
                         @RequestParam Action action,@RequestParam String reason,
                         @RequestParam(defaultValue="") String evidence,Model model,RedirectAttributes flash) {
        try {
            exits.change(actor,id,new Command(requestKey,expected,action,reason,evidence));
        } catch (IllegalArgumentException failure) {
            model.addAttribute("exitError",failure.getMessage());
            model.addAttribute("reason",reason);
            model.addAttribute("evidence",evidence);
            return details(actor,id,0,model);
        }
        flash.addFlashAttribute("successMessageCode","clientExit.saved");
        return "redirect:/finance/clients/onboarding/"+id+"/exit";
    }
}
