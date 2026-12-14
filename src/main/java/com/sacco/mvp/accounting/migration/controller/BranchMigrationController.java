package com.sacco.mvp.accounting.migration.controller;

import com.sacco.mvp.accounting.migration.service.*;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.ApplicationClock;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.io.IOException;
import java.time.LocalDate;
import java.util.*;

@Controller @RequiredArgsConstructor
@RequestMapping("/finance/opening-balances/migration")
public class BranchMigrationController {
    private static final String ROOT="/finance/opening-balances/migration";
    private final BranchMigrationService service;
    private final BranchMigrationWorkbook workbooks;
    private final ApplicationClock clock;

    @GetMapping
    public String start(@AuthenticationPrincipal AppUserPrincipal a,Model m){
        m.addAttribute("recentDrafts",service.recent(a));m.addAttribute("today",clock.today());return "accounting/openings/migration";
    }
    @PostMapping
    public String begin(@AuthenticationPrincipal AppUserPrincipal a,@RequestParam LocalDate cutoff,RedirectAttributes flash){
        try{return "redirect:"+ROOT+"/"+service.issue(a,cutoff).ticket();}
        catch(IllegalArgumentException ex){flash.addFlashAttribute("errorCode",ex.getMessage());return "redirect:"+ROOT;}
    }
    @GetMapping("/{id}")
    public String show(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,Model model){
        model.addAttribute("migration",service.screen(a,id));return "accounting/openings/migration";
    }
    @GetMapping("/{id}/workbook")
    public ResponseEntity<byte[]> download(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,Locale locale){
        var d=service.download(a,id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=branch-migration-"+d.cutoff()+".xlsx")
            .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .body(workbooks.write(d.catalog(),d.cutoff(),d.ticket(),"sw".equals(locale.getLanguage())));
    }
    @PostMapping("/{id}/revise")
    public String revise(@AuthenticationPrincipal AppUserPrincipal actor,@PathVariable UUID id,RedirectAttributes flash){
        try{return "redirect:"+ROOT+"/"+service.revise(actor,id);}
        catch(IllegalArgumentException ex){flash.addFlashAttribute("errorCode",ex.getMessage());return "redirect:"+ROOT+"/"+id;}
    }
    @PostMapping("/{id}/preview")
    public String preview(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@RequestParam int revision,
                          @RequestParam MultipartFile workbook,RedirectAttributes flash) throws IOException {
        service.authorize(a,false);
        try{
            if(workbook.isEmpty()||workbook.getSize()>5*1024*1024)throw new IllegalArgumentException("migration.error.size");
            service.preview(a,id,revision,workbook.getBytes());
        }catch(BranchMigrationReader.Invalid invalid){
            flash.addFlashAttribute("errorCode",invalid.getMessage());
            flash.addFlashAttribute("rowIssue",List.of(invalid.sheet,invalid.row,invalid.field));
            if(invalid.expected!=null)flash.addFlashAttribute("comparison",List.of(invalid.expected,invalid.entered));
        }catch(IllegalArgumentException e){flash.addFlashAttribute("errorCode",e.getMessage());}
        return "redirect:"+ROOT+"/"+id;
    }
    @PostMapping("/{id}/confirm")
    public String confirm(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable UUID id,@RequestParam int revision,
                          @RequestParam boolean approval,RedirectAttributes flash){
        try{return "redirect:/finance/opening-balances/"+service.confirm(a,id,revision,approval);}
        catch(IllegalArgumentException ex){flash.addFlashAttribute("errorCode",ex.getMessage());return "redirect:"+ROOT+"/"+id;}
    }
}
