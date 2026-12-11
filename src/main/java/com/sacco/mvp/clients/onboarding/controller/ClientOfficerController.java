package com.sacco.mvp.clients.onboarding.controller;

import com.sacco.mvp.clients.onboarding.dto.OnboardingDtos.OfficerChoice;
import com.sacco.mvp.clients.onboarding.dto.OnboardingDtos.OfficerState;
import com.sacco.mvp.clients.onboarding.service.OnboardingService;
import com.sacco.mvp.security.AppUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/finance/loan-recording")
public class ClientOfficerController {
    private final OnboardingService onboarding;

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Void> invalidSelection() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping("/clients/{client}/primary-officer")
    public ResponseEntity<OfficerState> current(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID client) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(onboarding.officerState(actor,client));
    }

    @GetMapping("/officers/{role}")
    public ResponseEntity<List<OfficerChoice>> choices(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable String role,
            @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page,
            @RequestParam(required=false) UUID selected) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(onboarding.officerChoices(actor,role,search,page,selected));
    }
}
