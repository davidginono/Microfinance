package com.sacco.mvp.accounting.management.controller;

import com.sacco.mvp.accounting.management.dto.ManagementReports.*;
import com.sacco.mvp.accounting.management.service.*;
import com.sacco.mvp.accounting.reports.AccountingPdfDocument;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.ApplicationClock;
import com.sacco.mvp.service.AuditService;
import lombok.*;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Controller;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.ui.Model;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;
import org.springframework.web.server.ResponseStatusException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.*;
import java.util.*;
import java.util.function.Function;

@Controller @RequiredArgsConstructor @RequestMapping(value="/reports/financial/operations/{reportName}",params="!registeredByStaffId")
public class ManagementReportController {
    private final ManagementReportService service;
    private final ManagementReportPdf pdf;
    private final ManagementReportExcel excel;
    private final ApplicationClock clock;
    private final AuditService audit;
    private final MessageSource messages;
    @ModelAttribute void headers(HttpServletResponse response){response.setHeader("Cache-Control","no-store");}
    @Data public static class Filter {
        private String from,through,cutoff;
        private UUID startAccount,endAccount,clientId,productId,officerId;
        private DisbursementBreakdown breakdown=DisbursementBreakdown.AGE;
        private String product="";
        private int page;
        private boolean run;
    }
    @InitBinder("filter") void bind(WebDataBinder binder){binder.setAllowedFields("from","through","cutoff","startAccount","endAccount","clientId","product","productId","officerId","breakdown","page","run");}
    @GetMapping public String screen(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable String reportName,@ModelAttribute("filter") Filter f,org.springframework.validation.BindingResult binding,@RequestParam(defaultValue="") String previewSearch,Model m,Locale locale,HttpServletResponse response){
        Kind kind=kind(reportName);var grants=service.authorize(a,kind,false);defaults(f,kind);
        boolean ownOfficer=kind.supportsStaffFilter() && !grants.contains(com.sacco.mvp.domain.UserClaim.OTHER_OFFICER_PORTFOLIOS_VIEW);
        m.addAttribute("ownOfficer",ownOfficer);
        if(ownOfficer && f.getOfficerId()==null)f.setOfficerId(a.getMemberId());response.setHeader("Cache-Control","no-store");
        try{
            context(a,kind,reportName,f,m);
            if(binding.hasFieldErrors("officerId"))throw new IllegalArgumentException("management.error.staff");
            if(binding.hasErrors())throw new IllegalArgumentException("management.error.parameters");
            if(f.isRun()){
                var report=previewSearch.isBlank()?service.report(a,kind,parameters(f),false):
                    service.preview(a,kind,parameters(f),previewSearch);
                m.addAttribute("previewSearch",previewSearch);
                m.addAttribute("searchEmpty",!previewSearch.isBlank() && report.rows().isEmpty());
                if(report.isReferenceLayout()) referenceContext(report,locale,m);
                m.addAttribute("report",report);
                record(a,report,"PREVIEW");
            }
        }
        catch(IllegalArgumentException|DateTimeException e){
            response.setStatus(400);
            String error=e instanceof IllegalArgumentException i?BudgetController.safeKey(i):"management.error.parameters";
            m.addAttribute("formError",error);
            if(f.getOfficerId()!=null && kind.supportsStaffFilter() && !error.equals("management.error.staff")) {
                try {
                    m.addAttribute("staffChoice",service.selectedStaff(a,kind,f.getOfficerId()));
                }catch(IllegalArgumentException invalidStaff){
                    // The report error takes priority when the staff selection cannot be restored.
                }
            }
        }
        return "accounting/management/report";
    }
    private void referenceContext(Result report,Locale locale,Model model){
        Function<String,String> label=key->messages.getMessage("management."+key,null,key,locale);
        var headings=new LinkedHashMap<String,String>();
        for(var column:report.getDocumentColumns())
            headings.put(column.key(),LoanReportReferenceText.documentHeading(report.kind(),column.key(),label));
        var edges=AccountingPdfDocument.sourceEdges(LoanReportReferenceText.style(report.kind()));
        var widths=new ArrayList<Integer>();
        for(int n=1;n<edges.length;n++)widths.add(Math.round(edges[n]-edges[n-1]));
        model.addAttribute("referenceHeadings",headings);
        model.addAttribute("referenceWidths",widths);
        model.addAttribute("referencePeriod",LoanReportReferenceText.documentPeriod(report.kind(),report.parameters(),locale,label));
        model.addAttribute("referenceStamp",LoanReportReferenceText.printed(report.kind(),clock.now(),locale,label));
        model.addAttribute("referenceDetails",LoanReportReferenceText.headerDetails(report,locale,label));
        model.addAttribute("referenceLocale",locale);
    }
    @GetMapping("/pdf") @ResponseBody public ResponseEntity<byte[]> pdf(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable String reportName,@ModelAttribute("filter") Filter f,Locale locale){
        Kind kind=kind(reportName);defaults(f,kind);var report=service.report(a,kind,parameters(f),true);
        byte[] bytes=pdf.build(report,locale);record(a,report,"PDF");return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header("Cache-Control","no-store").header("Content-Disposition","attachment; filename=\""+reportName+".pdf\"").body(bytes);
    }
    @GetMapping("/excel") @ResponseBody public ResponseEntity<byte[]> excel(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable String reportName,@ModelAttribute("filter") Filter f,Locale locale){
        Kind kind=kind(reportName);if(!ManagementReportExcel.supports(kind))throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        defaults(f,kind);var report=service.report(a,kind,parameters(f),true);byte[] bytes=excel.build(report,locale);record(a,report,"EXCEL");
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).header("Cache-Control","no-store").header("Content-Disposition","attachment; filename=\""+reportName+".xlsx\"").body(bytes);
    }
    @GetMapping("/print") public String print(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable String reportName,@ModelAttribute("filter") Filter f,Model m,Locale locale,HttpServletResponse response)throws IOException {
        Kind kind=kind(reportName);defaults(f,kind);var report=service.report(a,kind,parameters(f),true);
        response.setHeader("Cache-Control","no-store");
        if(report.isReferenceLayout()){
            byte[] bytes=pdf.build(report,locale);
            record(a,report,"PRINT");
            response.setContentType(MediaType.APPLICATION_PDF_VALUE);
            response.setContentLength(bytes.length);
            response.getOutputStream().write(bytes);
            return null;
        }
        record(a,report,"PRINT");
        m.addAttribute("report",report);m.addAttribute("kind",kind);
        return "accounting/management/print";
    }
    @GetMapping("/choices/{category}") @ResponseBody public List<Choice> choices(@AuthenticationPrincipal AppUserPrincipal a,@PathVariable String reportName,@PathVariable String category,@RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page){return service.choices(a,kind(reportName),category,search,page);}
    private void defaults(Filter f,Kind kind){if(f.getThrough()==null)f.setThrough((kind==Kind.EXPECTED_REPAYMENTS?clock.today().withDayOfMonth(clock.today().lengthOfMonth()):clock.today()).toString());if(f.getFrom()==null){java.time.LocalDate end;try{end=LocalDate.parse(f.getThrough());}catch(DateTimeException e){end=clock.today();}f.setFrom(end.withDayOfMonth(1).toString());}if(f.getCutoff()==null)f.setCutoff(clock.now().toString());}
    private Parameters parameters(Filter f){return new Parameters(LocalDate.parse(f.getFrom()),LocalDate.parse(f.getThrough()),OffsetDateTime.parse(f.getCutoff()),f.getStartAccount(),f.getEndAccount(),f.getClientId(),f.getProduct(),f.getPage(),f.getProductId(),f.getOfficerId(),f.getBreakdown());}
    private void context(AppUserPrincipal a,Kind kind,String name,Filter f,Model m){
        m.addAttribute("kind",kind);m.addAttribute("reportName",name);m.addAttribute("today",clock.today());
        if(f.getOfficerId()!=null)m.addAttribute("staffChoice",service.selectedStaff(a,kind,f.getOfficerId()));
        var selected=service.selectedRange(a,kind,f.getStartAccount(),f.getEndAccount());
        if(f.getStartAccount()!=null)m.addAttribute("startChoice",selected.get(f.getStartAccount()));
        if(f.getEndAccount()!=null)m.addAttribute("endChoice",selected.get(f.getEndAccount()));
        m.addAttribute("clientChoice",service.selectedClient(a,kind,f.getClientId()));
        if(f.getProductId()!=null)m.addAttribute("productChoice",service.selectedProduct(a,kind,f.getProductId()));
    }
    private void record(AppUserPrincipal a,Result r,String action){
        var parameters=r.parameters();
        var details=new LinkedHashMap<String,Object>(Map.of("saccoId",a.getSaccoId(),"stationId",a.getStationId(),
                "from",parameters.from(),"through",parameters.through(),"recordedThrough",parameters.cutoff(),"rows",r.count()));
        if(parameters.officerId()!=null)details.put("officerId",parameters.officerId());
        if(r.kind().isMonthlyDisbursement())details.put("breakdown",parameters.breakdown().name());
        audit.log("MANAGEMENT_REPORT",null,action+"_"+r.kind(),a.getMemberId(),null,details);
    }
    public static Kind kind(String name){return switch(name){case "disbursed-loans-audit"->Kind.DISBURSED_LOANS_AUDIT;case "monthly-disbursement-by-age-gender"->Kind.MONTHLY_DISBURSEMENT_BY_AGE_GENDER;case "expected-repayments"->Kind.EXPECTED_REPAYMENTS;case "loan-repayment-transactions"->Kind.LOAN_REPAYMENT_TRANSACTIONS;case "daily-collections"->Kind.DAILY_COLLECTIONS;case "cashbook"->Kind.CASHBOOK;case "loan-portfolio"->Kind.LOAN_PORTFOLIO;case "portfolio-risk"->Kind.PORTFOLIO_RISK;case "portfolio-analysis"->Kind.PORTFOLIO_ANALYSIS;default->throw new ResponseStatusException(HttpStatus.NOT_FOUND);};}
    @ExceptionHandler({IllegalArgumentException.class,DateTimeException.class}) String invalid(Exception e,Model m,HttpServletResponse response){response.setStatus(400);m.addAttribute("managementError",e instanceof IllegalArgumentException i?BudgetController.safeKey(i):"management.error.parameters");return "accounting/management/error";}
}
