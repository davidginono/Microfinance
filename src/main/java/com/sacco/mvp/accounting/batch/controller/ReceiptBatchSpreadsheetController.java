package com.sacco.mvp.accounting.batch.controller;

import com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.*;
import com.sacco.mvp.accounting.batch.service.ExpectedRepaymentWorkbook;
import com.sacco.mvp.accounting.management.dto.ManagementReports.*;
import com.sacco.mvp.accounting.management.service.ManagementReportService;
import com.sacco.mvp.service.ApplicationClock;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import com.sacco.mvp.accounting.batch.service.ReceiptBatchService;
import com.sacco.mvp.accounting.batch.service.ReceiptBatchWorkbook;
import com.sacco.mvp.accounting.batch.service.ReceiptBatchWorkerService;
import com.sacco.mvp.accounting.loans.service.LoanRecordingService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.ReportExportLimiter;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.Locale;
import java.util.UUID;

@Controller
@RequiredArgsConstructor
@RequestMapping("/finance/batches/receipts/{id}/spreadsheet")
@PreAuthorize("@access.requirePermissions(principal, 'ACCOUNTING_BUSINESS_VIEW', 'LOAN_RECORDING_VIEW', "
    + "'ACCOUNTING_BUSINESS_CREATE', 'LOAN_RECORDING_POST')")
public class ReceiptBatchSpreadsheetController {
    private static final String VIEW = "accounting/batches/spreadsheet";
    private final ReceiptBatchService batches;
    private final ReceiptBatchWorkbook workbook;
    private final LoanRecordingService loans;
    private final ReportExportLimiter limiter;
    private final MessageSource messages;
    private final ExpectedRepaymentWorkbook expectedWorkbook;
    private final ManagementReportService reports;
    private final ApplicationClock clock;

    @ModelAttribute("today")
    public LocalDate today() { return clock.today(); }

    public enum DuePeriod {
        DAY,WEEK,MONTH,YEAR;
        public Parameters parameters(LocalDate day, OffsetDateTime cutoff, UUID client, UUID product, UUID staff) {
            LocalDate start = switch (this) {
                case DAY -> day;
                case WEEK -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                case MONTH -> day.withDayOfMonth(1);
                case YEAR -> day.withDayOfYear(1);
            };
            LocalDate end = switch (this) {
                case DAY -> start;
                case WEEK -> start.plusDays(6);
                case MONTH -> start.with(TemporalAdjusters.lastDayOfMonth());
                case YEAR -> start.with(TemporalAdjusters.lastDayOfYear());
            };
            return new Parameters(start,end,cutoff,null,null,client,"",0,product,staff);
        }
    }

    @ModelAttribute
    void cache(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
    }

    @GetMapping
    public String page(@AuthenticationPrincipal AppUserPrincipal actor, @PathVariable UUID id, Model model) {
        model.addAttribute("batch", batches.spreadsheetBatch(actor, id));
        return VIEW;
    }

    @GetMapping("/expected")
    public String expectedPage(@AuthenticationPrincipal AppUserPrincipal actor, @PathVariable UUID id, Model model) {
        reports.authorize(actor,Kind.EXPECTED_REPAYMENTS,true);
        model.addAttribute("expectedMode",true);
        model.addAttribute("defaultOfficer", reports.selectedStaff(actor, Kind.EXPECTED_REPAYMENTS, null));
        return page(actor,id,model);
    }

    @GetMapping(value="/expected.xlsx",params="!registeredByStaffId")
    public ModelAndView expectedTemplate(@AuthenticationPrincipal AppUserPrincipal actor, @PathVariable UUID id,
            @RequestParam DuePeriod period, @RequestParam LocalDate day, @RequestParam(required=false) UUID clientId,
            @RequestParam(required=false) UUID productId, @RequestParam(required=false) UUID officerId,
            HttpServletResponse response, Model model, Locale locale) throws IOException {
        expectedPage(actor,id,model);
        model.addAttribute("day",day);
        model.addAttribute("period",period);
        try {
            var filter = period.parameters(day,clock.now(),clientId,productId,officerId);
            var report = reports.report(actor,Kind.EXPECTED_REPAYMENTS,filter,true);
            byte[] bytes = limiter.run(() -> expectedWorkbook.write(id,report,locale));
            batches.logExpectedTemplate(actor,id,report);
            return download(response,bytes,"expected-repayments-entry.xlsx");
        } catch (IllegalArgumentException failure) {
            response.setStatus(400);
            String key = failure.getMessage();
            model.addAttribute("spreadsheetError","management.error.large".equals(key) ? "batch.error.expectedLimit" :
                key != null && key.matches("management\\.error\\.[A-Za-z]+") ? key : ReceiptBatchWorkerService.safeError(failure));
        } catch (ResponseStatusException busy) {
            response.setStatus(busy.getStatusCode().value());
            model.addAttribute("spreadsheetError","batch.error.importBusy");
        }
        return new ModelAndView(VIEW,model.asMap());
    }

    @GetMapping("/template.xlsx")
    public ModelAndView template(@AuthenticationPrincipal AppUserPrincipal actor, @PathVariable UUID id,
                                 @RequestParam(defaultValue = "") String search, Locale locale,
                                 HttpServletResponse response, Model model) throws IOException {
        page(actor, id, model);
        byte[] file;
        try {
            file = limiter.run(() -> workbook.write(id, batches.templateLoans(actor, id, search), locale));
        } catch (IllegalArgumentException failure) {
            response.setStatus(400);
            model.addAttribute("spreadsheetError", ReceiptBatchWorkerService.safeError(failure));
            model.addAttribute("search", search.substring(0, Math.min(search.length(), 100)));
            return new ModelAndView(VIEW, model.asMap());
        } catch (ResponseStatusException busy) {
            response.setStatus(busy.getStatusCode().value());
            model.addAttribute("spreadsheetError", "batch.error.importBusy");
            return new ModelAndView(VIEW, model.asMap());
        }
        return download(response,file,"repayment-entry.xlsx");
    }

    private ModelAndView download(HttpServletResponse response, byte[] file, String filename) throws IOException {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
            .filename(filename).build().toString());
        response.setContentLength(file.length);
        response.getOutputStream().write(file);
        return null;
    }

    @PostMapping(consumes = "multipart/form-data")
    public String upload(@AuthenticationPrincipal AppUserPrincipal actor, @PathVariable UUID id,
                         @RequestParam(required = false) UUID moneyAccountId, @RequestParam MultipartFile file,
                         @RequestParam(defaultValue = "false") boolean expectedMode,
                         @RequestParam(required = false) LocalDate paymentDate,
                         HttpServletResponse response, Model model, RedirectAttributes redirect) {
        if (expectedMode) {
            expectedPage(actor,id,model);
            model.addAttribute("paymentDate",paymentDate);
        } else page(actor,id,model);
        try {
            if (moneyAccountId == null) throw new IllegalArgumentException("batch.error.importAccount");
            model.addAttribute("selectedAccount", loans.receiptMoneyAccount(actor, moneyAccountId));
            if (file.isEmpty() || file.getSize() > ReceiptBatchWorkbook.MAX_BYTES) {
                throw new IllegalArgumentException("batch.error.importFile");
            }
            if (expectedMode && (paymentDate == null || paymentDate.isAfter(clock.today())))
                throw new IllegalArgumentException("batch.error.importDate");
            var entries = limiter.run(() -> {
                try (var input = file.getInputStream()) {
                    byte[] content = input.readNBytes(ReceiptBatchWorkbook.MAX_BYTES + 1);
                    return expectedMode ? expectedWorkbook.read(id,paymentDate,content)
                        : new ExpectedEntries(workbook.read(id,content),0,0);
                } catch (IOException failure) {
                    throw new IllegalArgumentException("batch.error.importFile", failure);
                }
            });
            int imported = entries.paid().isEmpty() ? 0 : batches.importDrafts(actor,id,moneyAccountId,entries.paid());
            if (expectedMode) {
                redirect.addFlashAttribute("expectedImportCounts",new Object[]{imported,entries.unpaid(),entries.unreviewed()});
            } else redirect.addFlashAttribute("importedReceiptCount", imported);
            return "redirect:/finance/batches/receipts/" + id;
        } catch (IllegalArgumentException failure) {
            response.setStatus(400);
            model.addAttribute("spreadsheetError", ReceiptBatchWorkerService.safeError(failure));
            if (failure instanceof ImportCapacityError capacity) model.addAttribute("errorArgument",capacity.available());
            if (failure instanceof ImportRowError row) model.addAttribute("spreadsheetErrorLine", row.line());
            return VIEW;
        } catch (ResponseStatusException busy) {
            response.setStatus(busy.getStatusCode().value());
            model.addAttribute("spreadsheetError", "batch.error.importBusy");
            return VIEW;
        }
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<String> unavailable(IllegalArgumentException failure, Locale locale) {
        return ResponseEntity.status(409).body(messages.getMessage(ReceiptBatchWorkerService.safeError(failure), null, locale));
    }
}
