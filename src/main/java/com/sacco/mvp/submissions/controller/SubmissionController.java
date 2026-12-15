package com.sacco.mvp.submissions.controller;

import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.submissions.service.SubmissionService;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class SubmissionController {
    private final SubmissionService submissions;

    public record Result(SubmissionService.State state) {}

    @PostMapping("/workspace/submissions/check")
    @PreAuthorize("principal.staffSession")
    public ResponseEntity<Result> check(@AuthenticationPrincipal AppUserPrincipal actor, HttpSession session,
                                        @RequestParam UUID submissionId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(new Result(submissions.check(actor, session.getId(), submissionId)));
    }
}
