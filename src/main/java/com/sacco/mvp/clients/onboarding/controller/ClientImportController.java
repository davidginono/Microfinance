package com.sacco.mvp.clients.onboarding.controller;

import com.sacco.mvp.clients.onboarding.dto.ClientImport.Column;
import com.sacco.mvp.clients.onboarding.service.ClientImportService;
import com.sacco.mvp.security.AppUserPrincipal;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.TransactionException;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.*;

@Controller
@RequiredArgsConstructor
@RequestMapping(ClientImportController.ROOT)
public class ClientImportController {
    static final String ROOT = "/finance/clients/onboarding/import";
    private static final String PAGE = "onboarding/import";
    private final ClientImportService imports;

    @ModelAttribute
    void prepare(HttpServletResponse response, Model model) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        model.addAttribute("columns", Column.values());
    }

    @GetMapping
    public String upload(@AuthenticationPrincipal AppUserPrincipal actor, Model model) {
        imports.latest(actor).ifPresent(id -> model.addAttribute("latest", id));
        return PAGE;
    }

    @GetMapping("/template.xlsx")
    @ResponseBody
    public ResponseEntity<byte[]> template(@AuthenticationPrincipal AppUserPrincipal actor, Locale locale) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"clients.xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(imports.template(actor, locale));
    }

    @PostMapping
    public String preview(@AuthenticationPrincipal AppUserPrincipal actor, @RequestParam(required=false) MultipartFile file,
                          Model model) {
        try {
            var batch = imports.preview(actor, file);
            if (batch.id() != null) return "redirect:" + ROOT + "/" + batch.id();
            model.addAttribute("batch", batch);
            model.addAttribute("importError", "clientImport.correct");
        } catch (IllegalArgumentException invalid) {
            if (!"clientImport.invalidFile".equals(invalid.getMessage())) throw invalid;
            model.addAttribute("importError", "clientImport.invalidFile");
        }
        return PAGE;
    }

    @GetMapping("/{id}")
    public String review(@AuthenticationPrincipal AppUserPrincipal actor, @PathVariable UUID id, Model model) {
        model.addAttribute("batch", imports.batch(actor, id));
        return PAGE;
    }

    @PostMapping("/{id}")
    public String confirm(@AuthenticationPrincipal AppUserPrincipal actor, @PathVariable UUID id, Model model,
                          HttpServletResponse response) {
        try {
            imports.confirm(actor, id);
            return "redirect:" + ROOT + "/" + id;
        } catch (DataAccessException | TransactionException failure) {
            response.setStatus(503);
            model.addAttribute("importError", "clientImport.interrupted");
            return review(actor, id, model);
        }
    }

    @ExceptionHandler(ClientImportService.BatchUnavailable.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public String unavailable(Model model) {
        model.addAttribute("importError", "clientImport.unavailable");
        return PAGE;
    }
}
