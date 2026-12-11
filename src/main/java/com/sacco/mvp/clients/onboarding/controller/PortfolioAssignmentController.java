package com.sacco.mvp.clients.onboarding.controller;

import com.sacco.mvp.clients.onboarding.dto.OnboardingDtos.OfficerChoice;
import com.sacco.mvp.clients.onboarding.service.OnboardingService;
import com.sacco.mvp.security.AppUserPrincipal;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;
import java.util.UUID;

@Controller
@RequiredArgsConstructor
@RequestMapping("/finance/clients/onboarding/assign-officer")
public class PortfolioAssignmentController {
    private final OnboardingService onboarding;

    @ModelAttribute void headers(HttpServletResponse response) { response.setHeader("Cache-Control","no-store"); }

    @GetMapping
    public String review(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam List<UUID> clientId,Model model) {
        var clients=onboarding.previewAssignment(actor,clientId);
        model.addAttribute("clients",clients);
        model.addAttribute("officerRoles",OnboardingService.OFFICER_ROLES);
        model.addAttribute("requestKey",UUID.randomUUID());
        return "onboarding/assign-officer";
    }

    @GetMapping("/officers/{role}") @ResponseBody
    public List<OfficerChoice> choices(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable String role,
            @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page,
            @RequestParam(required=false) UUID selected) {
        return onboarding.assignmentOfficers(actor,role,search,page,selected);
    }

    @PostMapping
    public String assign(@AuthenticationPrincipal AppUserPrincipal actor,@RequestParam List<UUID> clientId,
            @RequestParam List<Integer> revision,@RequestParam UUID requestKey,@RequestParam String role,
            @RequestParam(required=false) UUID officerId,Model model,HttpServletResponse response,RedirectAttributes flash) {
        try {
            onboarding.assignClients(actor,clientId,revision,officerId,role,requestKey);
            flash.addFlashAttribute("successMessageCode","officer.batch.saved");
            return "redirect:/finance/clients/onboarding";
        } catch(IllegalArgumentException invalid) {
            String view=review(actor,clientId,model);
            model.addAttribute("assignmentError",invalid.getMessage());
            model.addAttribute("selectedRole",role);
            if(officerId!=null && OnboardingService.OFFICER_ROLES.stream().anyMatch(p->p.name().equals(role)))
                onboarding.assignmentOfficers(actor,role,"",0,officerId).stream().findFirst()
                    .ifPresent(officer->model.addAttribute("selectedOfficer",officer));
            response.setStatus("officer.batch.changed".equals(invalid.getMessage())?409:400);
            return view;
        }
    }

    @ExceptionHandler(IllegalArgumentException.class) @ResponseStatus(HttpStatus.BAD_REQUEST)
    public String invalid(Model model) {
        model.addAttribute("onboardingError","officer.batch.selection");
        return "onboarding/error";
    }
}
