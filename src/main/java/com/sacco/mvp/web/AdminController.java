package com.sacco.mvp.web;

import com.sacco.mvp.domain.MemberStatus;
import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.GroupRuleForm;
import com.sacco.mvp.accounting.loans.service.LoanGroupApprovalService;
import com.sacco.mvp.domain.IncidentStatus;
import com.sacco.mvp.domain.GroupLoanModel;
import com.sacco.mvp.domain.InterestMethod;
import com.sacco.mvp.domain.LoanProductSetting;
import com.sacco.mvp.domain.LoanProductStatus;
import com.sacco.mvp.domain.LoanStatus;
import com.sacco.mvp.domain.OtpDeliveryChannel;
import com.sacco.mvp.domain.OtpSelectionPolicy;
import com.sacco.mvp.domain.Position;
import com.sacco.mvp.domain.SmsUnitStatus;
import com.sacco.mvp.domain.UserClaim;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.AdminScopeService;
import com.sacco.mvp.service.AdminService;
import com.sacco.mvp.service.ApplicationClock;
import com.sacco.mvp.service.ArchiveDateRange;
import com.sacco.mvp.service.AppUsageAnalyticsService;
import com.sacco.mvp.service.DatabaseUtilizationService;
import com.sacco.mvp.service.NotificationInboxService;
import com.sacco.mvp.service.LoanProductRequiredAttachmentService;
import com.sacco.mvp.service.PlatformAdminService;
import com.sacco.mvp.service.PlatformEmailSettingsService;
import com.sacco.mvp.service.PlatformBrandingSettingsService;
import com.sacco.mvp.service.PlatformSessionSettingsService;
import com.sacco.mvp.service.PlatformSmsGatewaySettingsService;
import com.sacco.mvp.service.PlatformSupportContactSettingsService;
import com.sacco.mvp.service.SaccoDataDeletionService;
import com.sacco.mvp.service.SaccoRegistryService;
import com.sacco.mvp.service.SmsUsageManagementService;
import com.sacco.mvp.service.StationOtpSettingsService;
import com.sacco.mvp.web.form.MinorAdminRegistrationForm;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriUtils;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Controller
@RequiredArgsConstructor
@RequestMapping("/admin")
@PreAuthorize("@access.requireAdminArea(principal)")
public class AdminController {
    private static final List<String> LOAN_PRODUCT_BOOLEAN_FIELDS = List.of("collateralRequired",
        "allowApplicationWithActiveLoan",
        "disbursementOfficerRequired",
        "disbursementProofRequired",
        "applicantAttachmentRequired",
        "topUpAllowed", "topUpFeesEnabled", "topUpApplicationFee", "topUpInsuranceFee", "topUpProcessingFee"
    );

    private final com.sacco.mvp.accounting.charges.service.LoanChargeService loanCharges;
    private final AdminService adminService;
    private final ApplicationClock applicationClock;
    private final AdminScopeService adminScopeService;
    private final SaccoRegistryService saccoRegistryService;
    private final PlatformAdminService platformAdminService;
    private final DatabaseUtilizationService databaseUtilizationService;
    private final AppUsageAnalyticsService appUsageAnalyticsService;
    private final NotificationInboxService notificationInboxService;
    private final LoanProductRequiredAttachmentService requiredAttachmentService;
    private final com.sacco.mvp.accounting.loans.service.LoanProductAccountService productAccounts;
    private final SmsUsageManagementService smsUsageManagementService;
    private final StationOtpSettingsService stationOtpSettingsService;
    private final SaccoDataDeletionService saccoDataDeletionService;
    private final PlatformBrandingSettingsService platformBrandingSettingsService;
    private final PlatformSessionSettingsService platformSessionSettingsService;
    private final PlatformSupportContactSettingsService platformSupportContactSettingsService;
    private final PlatformEmailSettingsService platformEmailSettingsService;
    private final PlatformSmsGatewaySettingsService platformSmsGatewaySettingsService;
    private final org.springframework.context.MessageSource messages;
    private final LoanGroupApprovalService groupApprovals;

    @InitBinder("loanProductRepaymentForm")
    public void bindLoanProductRepaymentForm(org.springframework.web.bind.WebDataBinder binder,HttpServletRequest request) {
        var hidden=new java.util.ArrayList<String>();
        if(!"true".equals(request.getParameter("penalty.enabled"))) {
            for(String key:java.util.List.of("method","amount","rate","basis","scope","grace","graceDays","repeat","limit","cap",
                "receivable","income","posting*","resume*"))hidden.add("penalty."+key);
        } else {
            if(!"true".equals(request.getParameter("penalty.limit")))hidden.add("penalty.cap");
            if(!"true".equals(request.getParameter("penalty.grace")))hidden.add("penalty.graceDays");
            if("FIXED".equals(request.getParameter("penalty.method"))) {
                hidden.add("penalty.rate");hidden.add("penalty.basis");
            } else hidden.add("penalty.amount");
        }
        binder.setDisallowedFields(hidden.toArray(String[]::new));
        binder.setAutoGrowCollectionLimit(10);
        binder.setAllowedFields("penalty.present","penalty.enabled","penalty.policy","penalty.revision","penalty.scope",
            "penalty.method","penalty.amount","penalty.rate","penalty.basis","penalty.grace","penalty.graceDays",
            "penalty.limit","penalty.cap","penalty.repeat","penalty.income","penalty.receivable",
            "topUpSettingsPresent", "topUpAllowed", "topUpFeesEnabled", "topUpApplicationFee",
            "topUpInsuranceFee", "topUpProcessingFee", "topUpPercentageBasis", "earlyPayoffInterest", "interestAccrualMode", "monthlyMinimum", "openEndedFrequency");
    }

    @InitBinder("groupRuleForm")
    public void approvalBinder(org.springframework.web.bind.WebDataBinder binder) {
        binder.setAutoGrowCollectionLimit(10);
        binder.setAllowedFields("expectedRevision", "groups[*]", "approvals[*]", "route", "senderGroup", "payoutGroup", "actions[*]");
    }

    private void productCharges(AppUserPrincipal actor,UUID product,Model model) {
        if(!actor.getClaims().contains(UserClaim.LOAN_PRODUCTS_VIEW.name()))return;
        if(actor.getClaims().contains("LOAN_PENALTIES_CONFIGURE") && !model.containsAttribute("penaltySetup"))
            model.addAttribute("penaltySetup",adminService.penaltySetup(actor,product));
        var summary=loanCharges.accountSummary(actor,product);
        model.addAttribute("generatedChargeAccounts",summary.generated());
        model.addAttribute("currentChargeMappings",summary.currentMappings());
    }
    private void productApproval(AppUserPrincipal actor, UUID product, Model model) {
        if (!actor.getClaims().contains(UserClaim.APPROVAL_FLOW_VIEW.name())) return;
        var saved=groupApprovals.rule(actor,product);
        if (!model.containsAttribute("groupRuleForm")) model.addAttribute("groupRuleForm",saved);
        if(saved!=null)model.addAttribute("reviewStaffing",groupApprovals.staffing(actor,saved));
        model.addAttribute("userGroups", Position.staffAssignableRoles().stream().filter(g -> g != Position.ADMIN).toList());
    }

    @PostMapping("/settings-controls/custom-loan/approval")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'APPROVAL_FLOW_VIEW', 'APPROVAL_FLOW_CONFIGURE')")
    public String saveCustomApproval(@AuthenticationPrincipal AppUserPrincipal actor,
            @ModelAttribute("groupRuleForm") GroupRuleForm form, org.springframework.validation.BindingResult errors,
            RedirectAttributes flash) {
        try {
            if (errors.hasErrors()) throw new IllegalArgumentException("loanGroups.error.steps");
            groupApprovals.saveCustomRule(actor,form);
            flash.addFlashAttribute("message", messages.getMessage("recording.saved", null, org.springframework.context.i18n.LocaleContextHolder.getLocale()));
        } catch (IllegalArgumentException ex) {
            flash.addFlashAttribute("groupRuleForm",form);
            flash.addFlashAttribute("groupError",ex.getMessage().startsWith("loanGroups.error.") ? ex.getMessage() : "loanGroups.error.steps");
        }
        return "redirect:/admin/settings-controls?section=loan&custom=true";
    }

    @PostMapping("/settings-controls/loan-products/{id}/approval")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'APPROVAL_FLOW_VIEW', 'APPROVAL_FLOW_CONFIGURE')")
    public String saveProductApproval(@AuthenticationPrincipal AppUserPrincipal actor, @PathVariable UUID id,
            @ModelAttribute("groupRuleForm") GroupRuleForm form, org.springframework.validation.BindingResult errors,
            RedirectAttributes flash) {
        form.setProductId(id);
        try {
            if (errors.hasErrors()) throw new IllegalArgumentException("loanGroups.error.steps");
            groupApprovals.saveRule(actor, form);
            flash.addFlashAttribute("message", messages.getMessage("recording.saved", null, org.springframework.context.i18n.LocaleContextHolder.getLocale()));
        } catch (IllegalArgumentException ex) {
            flash.addFlashAttribute("groupRuleForm", form);
            flash.addFlashAttribute("groupError", ex.getMessage().startsWith("loanGroups.error.") || ex.getMessage().startsWith("recording.error.") ? ex.getMessage() : "loanGroups.error.steps");
        }
        return "redirect:/admin/settings-controls/loan-products/" + id + "/edit?tab=workflow";
    }

    @GetMapping("/dashboard")
    @PreAuthorize("@access.hasAdminAreaIdentity(principal) and @access.requirePermissions(principal, 'ADMIN_DASHBOARD_VIEW')")
    public String dashboard(@AuthenticationPrincipal AppUserPrincipal principal, Model model) {
        if (principal != null && principal.isPlatformIdentity()) {
            model.addAttribute("platformDashboard", platformAdminService.dashboard());
            return "admin/platform-dashboard";
        }
        return "redirect:/staff/dashboard";
    }

    @GetMapping("/sms-usage")
    @PreAuthorize("@access.hasAdminAreaIdentity(principal) and @access.requirePermissions(principal, 'SMS_USAGE_VIEW')")
    public String smsUsage(@AuthenticationPrincipal AppUserPrincipal principal,
                           @RequestParam(required = false) String saccoId,
                           @RequestParam(required = false) String stationId,
                           @RequestParam(required = false) SmsUnitStatus status,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
                           @RequestParam(required = false) LoanStatus loanStatus,
                           @RequestParam(required = false) List<UUID> applicantIds,
                           @RequestParam(defaultValue = "0") int page,
                           @RequestParam(defaultValue = "0") int loanUsagePage,
                           Model model) {
        boolean superAdmin = principal != null && principal.isPlatformIdentity();
        int safePage = Math.max(0, page);
        int safeLoanUsagePage = Math.max(0, loanUsagePage);
        model.addAttribute("superAdmin", superAdmin);
        model.addAttribute("smsStatuses", SmsUnitStatus.values());
        model.addAttribute("smsSettings", smsUsageManagementService.settings());

        if (superAdmin) {
            var registeredSaccos = saccoRegistryService.listRegisteredSaccos();
            String selectedSaccoId = normalizeTextParam(saccoId);
            String selectedStationId = normalizeTextParam(stationId);
            if (!selectedSaccoId.isBlank()) {
                String requestedSaccoId = selectedSaccoId;
                var selectedSacco = registeredSaccos.stream()
                    .filter(sacco -> sacco.getSaccoId().equals(requestedSaccoId))
                    .findFirst()
                    .orElse(null);
                if (selectedSacco == null) {
                    selectedSaccoId = "";
                    selectedStationId = "";
                } else if (!selectedSacco.getStationIds().contains(selectedStationId)) {
                    selectedStationId = "";
                }
            }
            var loanUsageCriteria = smsUsageManagementService.loanUsageCriteria(
                selectedSaccoId.isBlank() ? null : selectedSaccoId,
                selectedStationId.isBlank() ? null : selectedStationId,
                fromDate,
                toDate,
                loanStatus,
                applicantIds
            );
            var accounts = smsUsageManagementService.accounts(
                selectedSaccoId.isBlank() ? null : selectedSaccoId,
                selectedStationId.isBlank() ? null : selectedStationId,
                status,
                PageRequest.of(safePage, 25)
            );
            model.addAttribute("accounts", accounts);
            model.addAttribute("loanSmsUsage", smsUsageManagementService.loanUsageRows(
                loanUsageCriteria,
                PageRequest.of(safeLoanUsagePage, 25)
            ));
            populateLoanSmsUsageFilters(model, loanUsageCriteria);
            model.addAttribute("registeredSaccos", sortInstitutions(registeredSaccos));
            model.addAttribute("selectedSaccoId", selectedSaccoId);
            model.addAttribute("selectedStationId", selectedStationId);
            model.addAttribute("selectedSmsStatus", status == null ? "" : status.name());
        } else {
            String scopedSaccoId = adminScopeService.currentSaccoId(principal);
            String scopedStationId = adminScopeService.currentStationId(principal);
            var loanUsageCriteria = smsUsageManagementService.loanUsageCriteria(
                scopedSaccoId,
                scopedStationId,
                fromDate,
                toDate,
                loanStatus,
                applicantIds
            );
            var selectedAccount = smsUsageManagementService.account(scopedSaccoId, scopedStationId);
            model.addAttribute("accounts", Page.empty(PageRequest.of(0, 25)));
            model.addAttribute("selectedAccount", selectedAccount);
            model.addAttribute("selectedOtpDeliveryChannel", stationOtpSettingsService.channel(scopedSaccoId, scopedStationId));
            model.addAttribute("loanSmsUsage", smsUsageManagementService.loanUsageRows(
                loanUsageCriteria,
                PageRequest.of(safeLoanUsagePage, 25)
            ));
            populateLoanSmsUsageFilters(model, loanUsageCriteria);
            model.addAttribute("selectedSaccoId", scopedSaccoId);
            model.addAttribute("selectedStationId", scopedStationId);
            model.addAttribute("selectedSmsStatus", "");
        }
        return "admin/sms-usage";
    }

    @GetMapping("/sms-usage/applicants/search")
    @ResponseBody
    @PreAuthorize("@access.hasAdminAreaIdentity(principal) and @access.requirePermissions(principal, 'SMS_USAGE_VIEW')")
    public List<SmsUsageManagementService.ApplicantFilterOption> searchSmsUsageApplicants(@AuthenticationPrincipal AppUserPrincipal principal,
                                                                                          @RequestParam(required = false) String q,
                                                                                          @RequestParam(required = false) String saccoId,
                                                                                          @RequestParam(required = false) String stationId) {
        boolean superAdmin = principal != null && principal.isPlatformIdentity();
        String scopedSaccoId;
        String scopedStationId;
        if (superAdmin) {
            SmsUsageScope scope = normalizePlatformSmsUsageScope(saccoId, stationId, saccoRegistryService.listRegisteredSaccos());
            scopedSaccoId = scope.saccoId();
            scopedStationId = scope.stationId();
        } else {
            scopedSaccoId = adminScopeService.currentSaccoId(principal);
            scopedStationId = adminScopeService.currentStationId(principal);
        }
        return smsUsageManagementService.searchLoanUsageApplicants(scopedSaccoId, scopedStationId, q);
    }

    @PostMapping("/sms-usage/allocations")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'SMS_USAGE_ADD')")
    public String allocateSmsUnits(@AuthenticationPrincipal AppUserPrincipal principal,
                                   @RequestParam String saccoId,
                                   @RequestParam String stationId,
                                   @RequestParam long units,
                                   @RequestParam String note,
                                   RedirectAttributes ra) {
        try {
            smsUsageManagementService.allocate(saccoId, stationId, units, principal.getMemberId(), note);
            ra.addFlashAttribute("message", units + " SMS unit(s) added to " + saccoId + " / " + stationId + ".");
        } catch (IllegalArgumentException | IllegalStateException | ArithmeticException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/sms-usage?saccoId=" + UriUtils.encode(saccoId, StandardCharsets.UTF_8)
            + "&stationId=" + UriUtils.encode(stationId, StandardCharsets.UTF_8);
    }

    @PostMapping("/sms-usage/thresholds")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'SMS_USAGE_CONFIGURE')")
    public String updateSmsThresholds(@AuthenticationPrincipal AppUserPrincipal principal,
                                      @RequestParam int lowPercent,
                                      @RequestParam int criticalPercent,
                                      RedirectAttributes ra) {
        try {
            smsUsageManagementService.updateThresholds(lowPercent, criticalPercent, principal.getMemberId());
            ra.addFlashAttribute("message", "SMS usage warning thresholds updated.");
        } catch (IllegalArgumentException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/sms-usage";
    }

    @GetMapping("/platform-settings")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'PLATFORM_SETTINGS_VIEW')")
    public String platformSettings(@RequestParam(required = false) String unchanged, Model model) {
        model.addAttribute("brandingSettings", platformBrandingSettingsService.settings());
        model.addAttribute("platformSessionSettings", platformSessionSettingsService.settings());
        model.addAttribute("supportContactSettings", platformSupportContactSettingsService.settings());
        model.addAttribute("emailDeliveryStatus", platformEmailSettingsService.resolvedConfig());
        model.addAttribute("smsGatewayStatus", platformSmsGatewaySettingsService.resolvedConfig());
        if (List.of("session-timeout", "support-contact", "email", "sms-gateway", "logo-policy", "loan-top-up").contains(unchanged == null ? "" : unchanged)) {
            model.addAttribute("infoMessage", messages.getMessage("platform.settings.unchanged", null, org.springframework.context.i18n.LocaleContextHolder.getLocale()));
        }
        return "admin/platform-settings";
    }

    @GetMapping("/platform-settings/{section:session-timeout|support-contact|email|sms-gateway|logo-policy}/edit")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'PLATFORM_SETTINGS_VIEW', 'PLATFORM_SETTINGS_UPDATE')")
    public String editPlatformSettings(@PathVariable String section, Model model) {
        model.addAttribute("settingsSection", section);
        switch (section) {
            case "session-timeout" -> model.addAttribute("platformSessionSettings", platformSessionSettingsService.settings());
            case "support-contact" -> model.addAttribute("supportContactSettings", platformSupportContactSettingsService.settings());
            case "email" -> {
                model.addAttribute("platformEmailSettings", platformEmailSettingsService.settings());
            }
            case "sms-gateway" -> {
                model.addAttribute("platformSmsGatewaySettings", platformSmsGatewaySettingsService.settings());
            }
            case "logo-policy" -> model.addAttribute("brandingSettings", platformBrandingSettingsService.settings());
            default -> throw new IllegalArgumentException("Unknown settings section");
        }
        return "admin/platform-settings-edit";
    }

    @GetMapping("/platform-settings/{section:email|sms-gateway}/test")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'PLATFORM_SETTINGS_VIEW', 'PLATFORM_SETTINGS_UPDATE')")
    public String platformDeliveryTest(@PathVariable String section, Model model) {
        model.addAttribute("settingsSection", section);
        return "admin/platform-settings-test";
    }

    @GetMapping("/platform-settings/loan-top-up")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'PLATFORM_SETTINGS_VIEW')")
    public String platformLoanTopUp(@AuthenticationPrincipal AppUserPrincipal principal,
                                   @RequestParam(defaultValue = "") String q,
                                   @RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "25") int size,
                                   @RequestParam(defaultValue = "false") boolean unchanged, Model model) {
        model.addAttribute("topUpAccess", saccoRegistryService.loanTopUpAccessPage(principal, q, page, size));
        model.addAttribute("query", q.length() > 120 ? q.substring(0, 120) : q);
        if (unchanged) model.addAttribute("infoMessage", messages.getMessage("platform.settings.unchanged", null, org.springframework.context.i18n.LocaleContextHolder.getLocale()));
        return "admin/platform-settings-top-up";
    }

    @GetMapping("/platform-settings/loan-top-up/{saccoId}/edit")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'PLATFORM_SETTINGS_VIEW', 'PLATFORM_SETTINGS_UPDATE')")
    public String editPlatformLoanTopUp(@AuthenticationPrincipal AppUserPrincipal principal, @PathVariable String saccoId, Model model) {
        model.addAttribute("topUpInstitution", saccoRegistryService.loanTopUpAccess(principal, saccoId)
            .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND)));
        model.addAttribute("settingsSection", "loan-top-up");
        return "admin/platform-settings-edit";
    }

    @PostMapping("/platform-settings/session-timeout")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'PLATFORM_SETTINGS_UPDATE')")
    public String updateSessionTimeout(@AuthenticationPrincipal AppUserPrincipal principal,
                                       @RequestParam int timeoutMinutes,
                                       @RequestParam(defaultValue = "false") boolean warningEnabled,
                                       HttpServletRequest request, RedirectAttributes ra) {
        try {
            platformSessionSettingsService.updateTimeout(timeoutMinutes, warningEnabled, principal.getMemberId());
            ra.addFlashAttribute("message", "Session timeout settings updated.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return platformSettingsFailure(request, ra, "session-timeout", ex.getMessage());
        }
        return "redirect:/admin/platform-settings#session-timeout";
    }

    @PostMapping("/platform-settings/logo-policy")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'PLATFORM_SETTINGS_UPDATE')")
    public String updateLogoPolicy(@AuthenticationPrincipal AppUserPrincipal principal,
                                   @RequestParam int minWidthPx,
                                   @RequestParam int minHeightPx,
                                   @RequestParam int maxWidthPx,
                                   @RequestParam int maxHeightPx,
                                   @RequestParam int maxFileSizeKb,
                                   HttpServletRequest request, RedirectAttributes ra) {
        try {
            platformBrandingSettingsService.updateLogoPolicy(
                minWidthPx,
                minHeightPx,
                maxWidthPx,
                maxHeightPx,
                maxFileSizeKb,
                principal.getMemberId()
            );
            ra.addFlashAttribute("message", "Logo upload rules updated.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return platformSettingsFailure(request, ra, "logo-policy", ex.getMessage());
        }
        return "redirect:/admin/platform-settings#logo-policy";
    }

    @PostMapping("/platform-settings/support-contact")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'PLATFORM_SETTINGS_UPDATE')")
    public String updateSupportContact(@AuthenticationPrincipal AppUserPrincipal principal,
                                       @RequestParam(required = false) String displayName,
                                       @RequestParam(required = false) String displayRole,
                                       @RequestParam(required = false) String phone,
                                       @RequestParam(required = false) String email,
                                       @RequestParam(required = false) String officeHours,
                                       @RequestParam(required = false) String supportNote,
                                       HttpServletRequest request, RedirectAttributes ra) {
        try {
            platformSupportContactSettingsService.updateContact(
                displayName,
                displayRole,
                phone,
                email,
                officeHours,
                supportNote,
                principal.getMemberId()
            );
            ra.addFlashAttribute("message", "Platform support contact updated.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return platformSettingsFailure(request, ra, "support-contact", ex.getMessage());
        }
        return "redirect:/admin/platform-settings#support-contact";
    }

    @PostMapping("/platform-settings/email")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'PLATFORM_SETTINGS_UPDATE')")
    public String updateEmailSettings(@AuthenticationPrincipal AppUserPrincipal principal,
                                      @RequestParam(defaultValue = "false") boolean enabled,
                                      @RequestParam(required = false) String host,
                                      @RequestParam int port,
                                      @RequestParam(required = false) String username,
                                      @RequestParam(required = false) String password,
                                      @RequestParam(required = false) String fromAddress,
                                      @RequestParam(required = false) String overrideRecipient,
                                      @RequestParam(defaultValue = "false") boolean sslEnabled,
                                      @RequestParam(defaultValue = "false") boolean starttlsEnabled,
                                      @RequestParam int connectionTimeoutMs,
                                      @RequestParam int readTimeoutMs,
                                      @RequestParam int writeTimeoutMs,
                                      HttpServletRequest request, RedirectAttributes ra) {
        try {
            platformEmailSettingsService.updateSettings(
                enabled,
                host,
                port,
                username,
                password,
                fromAddress,
                overrideRecipient,
                sslEnabled,
                starttlsEnabled,
                connectionTimeoutMs,
                readTimeoutMs,
                writeTimeoutMs,
                principal.getMemberId()
            );
            ra.addFlashAttribute("message", "Email delivery settings updated.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return platformSettingsFailure(request, ra, "email", ex.getMessage());
        }
        return "redirect:/admin/platform-settings#email";
    }

    @PostMapping("/platform-settings/email/test")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'PLATFORM_SETTINGS_UPDATE')")
    public String sendTestEmail(@AuthenticationPrincipal AppUserPrincipal principal,
                                @RequestParam String testRecipient,
                                HttpServletRequest request, RedirectAttributes ra) {
        try {
            platformEmailSettingsService.sendTestEmail(testRecipient, principal.getMemberId());
            ra.addFlashAttribute("message", "Test email sent.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return platformSettingsFailure(request, ra, "email/test", ex.getMessage());
        } catch (Exception ex) {
            return platformSettingsFailure(request, ra, "email/test", PlatformEmailSettingsService.describeTestSendFailure(ex));
        }
        return "redirect:/admin/platform-settings#email";
    }

    @PostMapping("/platform-settings/sms-gateway")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'PLATFORM_SETTINGS_UPDATE')")
    public String updateSmsGatewaySettings(@AuthenticationPrincipal AppUserPrincipal principal,
                                           @RequestParam(defaultValue = "false") boolean enabled,
                                           @RequestParam(required = false) String baseUrl,
                                           @RequestParam(required = false) String sendPath,
                                           @RequestParam(required = false) String clientId,
                                           @RequestParam(required = false) String apiKey,
                                           @RequestParam(required = false) String senderId,
                                           @RequestParam int connectTimeoutSeconds,
                                           @RequestParam int readTimeoutSeconds,
                                           HttpServletRequest request, RedirectAttributes ra) {
        try {
            platformSmsGatewaySettingsService.updateSettings(
                enabled,
                baseUrl,
                sendPath,
                clientId,
                apiKey,
                senderId,
                connectTimeoutSeconds,
                readTimeoutSeconds,
                principal.getMemberId()
            );
            ra.addFlashAttribute("message", "SMS gateway settings updated.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return platformSettingsFailure(request, ra, "sms-gateway", ex.getMessage());
        }
        return "redirect:/admin/platform-settings#sms-gateway";
    }

    @PostMapping("/platform-settings/sms-gateway/test")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'PLATFORM_SETTINGS_UPDATE')")
    public String sendTestSms(@AuthenticationPrincipal AppUserPrincipal principal,
                              @RequestParam String testPhone,
                              HttpServletRequest request, RedirectAttributes ra) {
        try {
            platformSmsGatewaySettingsService.sendTestSms(testPhone, principal.getMemberId());
            ra.addFlashAttribute("message", "Test SMS sent.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return platformSettingsFailure(request, ra, "sms-gateway/test", ex.getMessage());
        } catch (Exception ex) {
            return platformSettingsFailure(request, ra, "sms-gateway/test", PlatformSmsGatewaySettingsService.describeTestSendFailure(ex));
        }
        return "redirect:/admin/platform-settings#sms-gateway";
    }

    @PostMapping("/platform-settings/sacco-loan-top-up")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'PLATFORM_SETTINGS_UPDATE')")
    public String updateSaccoLoanTopUp(@AuthenticationPrincipal AppUserPrincipal principal,
                                       @RequestParam String saccoId,
                                       @RequestParam(defaultValue = "false") boolean loanTopUpEnabled,
                                       HttpServletRequest request, RedirectAttributes ra) {
        if (request.getParameter("returnQuery") != null) {
            String query = request.getParameter("returnQuery").strip();
            ra.addAttribute("q", query.substring(0, Math.min(query.length(), 120)));
            ra.addAttribute("page", boundedPlatformReturnNumber(request.getParameter("returnPage"), 0, 0, 100000));
            ra.addAttribute("size", boundedPlatformReturnNumber(request.getParameter("returnSize"), 25, 1, 100));
        }
        try {
            saccoRegistryService.updateLoanTopUpFeature(saccoId, loanTopUpEnabled, principal.getMemberId());
            ra.addFlashAttribute("message", "Loan top-up access updated for " + saccoId + ".");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return platformSettingsFailure(request, ra, "loan-top-up", ex.getMessage());
        }
        return "redirect:/admin/platform-settings/loan-top-up";
    }

    private int boundedPlatformReturnNumber(String value, int fallback, int minimum, int maximum) {
        try { return Math.max(minimum, Math.min(Integer.parseInt(value), maximum)); }
        catch (NumberFormatException ex) { return fallback; }
    }

    private String platformSettingsFailure(HttpServletRequest request, RedirectAttributes attributes, String section, String error) {
        List<String> fields = switch (section) {
            case "session-timeout" -> List.of("timeoutMinutes", "warningEnabled");
            case "logo-policy" -> List.of("minWidthPx", "minHeightPx", "maxWidthPx", "maxHeightPx", "maxFileSizeKb");
            case "support-contact" -> List.of("displayName", "displayRole", "phone", "email", "officeHours", "supportNote");
            case "email" -> List.of("enabled", "host", "port", "username", "fromAddress", "overrideRecipient", "sslEnabled", "starttlsEnabled", "connectionTimeoutMs", "readTimeoutMs", "writeTimeoutMs");
            case "sms-gateway" -> List.of("enabled", "baseUrl", "sendPath", "clientId", "senderId", "connectTimeoutSeconds", "readTimeoutSeconds");
            case "email/test" -> List.of("testRecipient");
            case "sms-gateway/test" -> List.of("testPhone");
            case "loan-top-up" -> List.of("saccoId", "loanTopUpEnabled");
            default -> List.of();
        };
        Map<String, String> draft = new LinkedHashMap<>();
        for (String field : fields) {
            String value = request.getParameter(field);
            draft.put(field, value == null ? "" : value.substring(0, Math.min(value.length(), 1024)));
        }
        attributes.addFlashAttribute("platformSettingsDraft", draft);
        attributes.addFlashAttribute("error", error);
        if (section.equals("loan-top-up")) {
            return "redirect:/admin/platform-settings/loan-top-up/" + UriUtils.encodePathSegment(draft.get("saccoId"), StandardCharsets.UTF_8) + "/edit";
        }
        return "redirect:/admin/platform-settings/" + section + (section.endsWith("/test") ? "" : "/edit");
    }

    @GetMapping(value = "/dashboard/database-utilization", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'ADMIN_DASHBOARD_VIEW')")
    @ResponseBody
    public DatabaseUtilizationService.DatabaseUtilizationPayload databaseUtilization(@AuthenticationPrincipal AppUserPrincipal principal) {
        return databaseUtilizationService.snapshot();
    }

    @GetMapping(value = "/dashboard/usage-activity", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("@access.hasAdminAreaIdentity(principal) and @access.requirePermissions(principal, 'ADMIN_DASHBOARD_VIEW')")
    @ResponseBody
    public AppUsageAnalyticsService.UsageDashboardPayload usageActivity(@AuthenticationPrincipal AppUserPrincipal principal,
                                                                        @RequestParam(defaultValue = "today") String range) {
        boolean superAdmin = principal != null && principal.isPlatformIdentity();
        return appUsageAnalyticsService.dashboard(
            range,
            superAdmin ? null : adminScopeService.currentSaccoId(principal),
            superAdmin ? null : adminScopeService.currentStationId(principal)
        );
    }

    @GetMapping("/messages")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'SUPPORT_VIEW')")
    public String messages(@AuthenticationPrincipal AppUserPrincipal principal,
                            @RequestParam(required = false) IncidentStatus status,
                            @RequestParam(required = false) UUID highlight,
                            Model model) {
        String stationId = adminScopeService.currentStationId(principal);
        java.util.List<com.sacco.mvp.service.NotificationViewService.NotificationView> allMessages =
            adminService.adminMessages(principal.getMemberId());
        Map<UUID, com.sacco.mvp.domain.AdminIncident> messageIncidents = adminService.adminMessageIncidentMap(allMessages, stationId);
        java.util.List<com.sacco.mvp.service.NotificationViewService.NotificationView> filteredMessages = allMessages.stream()
            .filter(item -> {
                com.sacco.mvp.domain.AdminIncident incident = item.getIncidentId() == null ? null : messageIncidents.get(item.getIncidentId());
                if (incident == null) {
                    return false;
                }
                return status == null || incident.getStatus() == status;
            })
            .toList();
        model.addAttribute("messages", filteredMessages);
        model.addAttribute("messageIncidents", messageIncidents);
        model.addAttribute("members", adminService.activeMembers(adminScopeService.currentSaccoId(principal), stationId));
        model.addAttribute("highlightNotificationId", highlight);
        model.addAttribute("incidentStatuses", IncidentStatus.values());
        model.addAttribute("selectedStatus", status == null ? "" : status.name());
        return "admin/messages";
    }

    @GetMapping("/messages/{id}/open")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'SUPPORT_VIEW')")
    public String openMessage(@PathVariable UUID id,
                              @AuthenticationPrincipal AppUserPrincipal principal,
                              RedirectAttributes ra) {
        try {
            return "redirect:" + notificationInboxService.openForMember(id, principal, "/admin/messages");
        } catch (IllegalArgumentException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
            return "redirect:/admin/messages";
        }
    }

    @GetMapping("/notifications")
    @PreAuthorize("@access.hasAdminAreaIdentity(principal) and @access.requirePermissions(principal, 'NOTIFICATIONS_VIEW')")
    public String notifications(@AuthenticationPrincipal AppUserPrincipal principal,
                                @RequestParam(required = false) UUID highlight,
                                Model model) {
        model.addAttribute("notifications", notificationInboxService.allViews(principal));
        model.addAttribute("highlightNotificationId", highlight);
        return "admin/notifications";
    }

    @GetMapping("/notifications/{id}/open")
    @PreAuthorize("@access.hasAdminAreaIdentity(principal) and @access.requirePermissions(principal, 'NOTIFICATIONS_VIEW')")
    public String openAdminNotification(@PathVariable UUID id,
                                        @AuthenticationPrincipal AppUserPrincipal principal,
                                        RedirectAttributes ra) {
        try {
            return "redirect:" + notificationInboxService.openForMember(id, principal, principal.isPlatformIdentity() ? "/admin/incidents" : "/admin/notifications");
        } catch (IllegalArgumentException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
            return principal != null && principal.isPlatformIdentity()
                ? "redirect:/admin/incidents"
                : "redirect:/admin/notifications";
        }
    }

    @PostMapping("/messages/mark-all-read")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'NOTIFICATIONS_UPDATE', 'SUPPORT_VIEW')")
    public String markAllMessagesRead(@AuthenticationPrincipal AppUserPrincipal principal,
                                      RedirectAttributes ra) {
        int updated = notificationInboxService.markAllAsRead(principal.getMemberId());
        if (updated > 0) {
            ra.addFlashAttribute("message", "All admin messages have been marked as read.");
        } else {
            ra.addFlashAttribute("message", "There were no unread admin messages.");
        }
        return "redirect:/admin/incidents";
    }

    @PostMapping("/notifications/mark-all-read")
    @PreAuthorize("@access.hasAdminAreaIdentity(principal) and @access.requirePermissions(principal, 'NOTIFICATIONS_UPDATE')")
    public String markAllAdminNotificationsRead(@AuthenticationPrincipal AppUserPrincipal principal,
                                                RedirectAttributes ra) {
        int updated = notificationInboxService.markAllAsRead(principal.getMemberId());
        ra.addFlashAttribute("message", updated > 0
            ? "All notifications have been marked as read."
            : "There were no unread notifications.");
        return principal != null && principal.isPlatformIdentity()
            ? "redirect:/admin/incidents"
            : "redirect:/admin/notifications";
    }

    @GetMapping("/incidents")
    @PreAuthorize("@access.hasAdminAreaIdentity(principal) and @access.requirePermissions(principal, 'SUPPORT_VIEW')")
    public String incidents(@AuthenticationPrincipal AppUserPrincipal principal,
                             @RequestParam(required = false) IncidentStatus status,
                             @RequestParam(required = false) String saccoId,
                             @RequestParam(required = false) String stationId,
                            Model model) {
        boolean superAdmin = principal != null && principal.isPlatformIdentity();
        String scopedSaccoId = superAdmin ? normalizeTextParam(saccoId) : adminScopeService.currentSaccoId(principal);
        String scopedStationId = superAdmin ? normalizeTextParam(stationId) : adminScopeService.currentStationId(principal);
        model.addAttribute("incidents", superAdmin
            ? adminService.platformSupportIncidents(
                scopedSaccoId.isBlank() ? null : scopedSaccoId,
                scopedStationId.isBlank() ? null : scopedStationId,
                status,
                null
            )
            : adminService.incidents(
                scopedSaccoId.isBlank() ? null : scopedSaccoId,
                scopedStationId.isBlank() ? null : scopedStationId,
                status,
                null
            ));
        addAdminScopeFilters(model, scopedSaccoId, scopedStationId, superAdmin);
        if (superAdmin) {
            model.addAttribute("minorAdmins", adminService.minorAdmins());
        }
        model.addAttribute("incidentStatuses", IncidentStatus.values());
        model.addAttribute("selectedStatus", status == null ? "" : status.name());
        return "admin/incidents";
    }

    @GetMapping("/incidents/{id}")
    @PreAuthorize("@access.hasAdminAreaIdentity(principal) and @access.requirePermissions(principal, 'SUPPORT_VIEW')")
    public String incidentDetail(@PathVariable UUID id,
                                 @AuthenticationPrincipal AppUserPrincipal principal,
                                 @RequestParam(required = false) String saccoId,
                                 @RequestParam(required = false) String stationId,
                                 Model model) {
        boolean superAdmin = principal != null && principal.isPlatformIdentity();
        com.sacco.mvp.domain.AdminIncident incident = superAdmin
            ? adminService.platformSupportIncident(
                normalizeTextParam(saccoId).isBlank() ? null : normalizeTextParam(saccoId),
                normalizeTextParam(stationId).isBlank() ? null : normalizeTextParam(stationId),
                id
            )
            : adminService.incident(
                adminScopeService.currentSaccoId(principal),
                adminScopeService.currentStationId(principal),
                id
            );
        if (superAdmin) {
            adminService.markPlatformSupportIncidentRead(id, principal.getMemberId());
        } else {
            adminService.markMemberSupportIncidentRead(
                adminScopeService.currentSaccoId(principal),
                adminScopeService.currentStationId(principal),
                id,
                principal.getMemberId()
            );
        }
        model.addAttribute("incident", incident);
        model.addAttribute("selectedSaccoId", superAdmin ? normalizeTextParam(saccoId) : "");
        model.addAttribute("selectedStationId", superAdmin ? normalizeTextParam(stationId) : "");
        model.addAttribute("reporterMembers", superAdmin ? java.util.List.of() : java.util.List.of());
        model.addAttribute("incidentStatuses", IncidentStatus.values());
        return "admin/incident-detail";
    }

    @PostMapping("/incidents/{id}")
    @PreAuthorize("@access.hasAdminAreaIdentity(principal) and @access.requirePermissions(principal, 'SUPPORT_UPDATE')")
    public String updateIncident(@PathVariable UUID id,
                                  @AuthenticationPrincipal AppUserPrincipal principal,
                                  @RequestParam IncidentStatus status,
                                  @RequestParam(required = false) String resolutionNote,
                                  RedirectAttributes ra) {
        boolean superAdmin = principal != null && principal.isPlatformIdentity();
        if (superAdmin) {
            adminService.platformSupportIncident(null, null, id);
        }
        adminService.updateIncident(
            superAdmin ? null : adminScopeService.currentSaccoId(principal),
            superAdmin ? null : adminScopeService.currentStationId(principal),
            principal.getMemberId(),
            id,
            status,
            resolutionNote
        );
        ra.addFlashAttribute("message", "Incident updated.");
        return "redirect:/admin/incidents/" + id;
    }

    @PostMapping("/incidents/{id}/reply")
    @PreAuthorize("@access.hasAdminAreaIdentity(principal) and @access.requirePermissions(principal, 'SUPPORT_UPDATE')")
    public String replyToSupportReporter(@PathVariable UUID id,
                                         @AuthenticationPrincipal AppUserPrincipal principal,
                                         @RequestParam String subject,
                                         @RequestParam String message,
                                         RedirectAttributes ra) {
        boolean superAdmin = principal != null && principal.isPlatformIdentity();
        if (superAdmin) {
            adminService.replyToPlatformSupportReporter(id, principal.getMemberId(), subject, message);
            ra.addFlashAttribute("message", "Reply sent to the SACCO admin.");
        } else {
            adminService.replyToMemberSupportReporter(
                adminScopeService.currentSaccoId(principal),
                adminScopeService.currentStationId(principal),
                id,
                principal.getMemberId(),
                subject,
                message
            );
            ra.addFlashAttribute("message", "Reply sent to the member.");
        }
        return "redirect:/admin/incidents/" + id;
    }

    @PostMapping("/incidents/broadcast-minor-admins")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'SUPPORT_UPDATE')")
    public String broadcastToMinorAdmins(@AuthenticationPrincipal AppUserPrincipal principal,
                                         @RequestParam String subject,
                                         @RequestParam String message,
                                         RedirectAttributes ra) {
        adminService.broadcastToMinorAdmins(principal.getMemberId(), subject, message);
        ra.addFlashAttribute("message", "Broadcast sent to SACCOS admins.");
        return "redirect:/admin/incidents";
    }

    @PostMapping("/incidents/reply-minor-admin")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'SUPPORT_UPDATE')")
    public String replyToMinorAdmin(@AuthenticationPrincipal AppUserPrincipal principal,
                                    @RequestParam UUID memberId,
                                    @RequestParam String subject,
                                    @RequestParam String message,
                                    RedirectAttributes ra) {
        adminService.replyToMinorAdmin(principal.getMemberId(), memberId, subject, message);
        ra.addFlashAttribute("message", "Reply sent to the SACCOS admin.");
        return "redirect:/admin/incidents";
    }

    @GetMapping("/support")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'SUPPORT_VIEW')")
    public String adminSupport() {
        return "admin/support";
    }

    @GetMapping("/support/archive")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'SUPPORT_VIEW')")
    public String adminSupportArchive(@AuthenticationPrincipal AppUserPrincipal principal,
                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
                                      @RequestParam(defaultValue = "0") int page,
                                      Model model) {
        ArchiveDateRange dateRange = ArchiveDateRange.inclusive(fromDate, toDate, applicationClock);
        var archivePage = adminService.platformSupportArchive(
            principal.getMemberId(), dateRange.fromDate(), dateRange.toDate(), page);
        model.addAttribute("supportArchive", archivePage.getContent());
        model.addAttribute("archivePage", archivePage);
        model.addAttribute("fromDate", dateRange.fromDate());
        model.addAttribute("toDate", dateRange.toDate());
        return "admin/support-archive";
    }

    @GetMapping("/support/replies")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'SUPPORT_VIEW')")
    public String adminSupportReplies(@AuthenticationPrincipal AppUserPrincipal principal,
                                      @RequestParam(required = false) UUID highlight,
                                      Model model) {
        model.addAttribute("replies", notificationInboxService.allViewsByType(principal.getMemberId(), "ADMIN_REPLY"));
        model.addAttribute("broadcasts", notificationInboxService.allViewsByType(principal.getMemberId(), "ADMIN_BROADCAST"));
        model.addAttribute("highlightNotificationId", highlight);
        return "admin/support-replies";
    }

    @GetMapping("/support/replies/{id}/open")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'SUPPORT_VIEW')")
    public String openAdminSupportReply(@PathVariable UUID id,
                                        @AuthenticationPrincipal AppUserPrincipal principal,
                                        RedirectAttributes ra) {
        try {
            return "redirect:" + notificationInboxService.openForMember(id, principal, "/admin/support/replies");
        } catch (IllegalArgumentException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
            return "redirect:/admin/support/replies";
        }
    }

    @PostMapping("/support/replies/mark-all-read")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'NOTIFICATIONS_UPDATE', 'SUPPORT_VIEW')")
    public String markAllAdminSupportRepliesRead(@AuthenticationPrincipal AppUserPrincipal principal,
                                                 RedirectAttributes ra) {
        int updated = notificationInboxService.markAllAsReadByTypes(
            principal.getMemberId(),
            List.of("ADMIN_REPLY", "ADMIN_BROADCAST")
        );
        ra.addFlashAttribute("message", updated > 0
            ? "All support replies have been marked as read."
            : "There were no unread support replies.");
        return "redirect:/admin/support/replies";
    }

    @PostMapping("/support")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'SUPPORT_CREATE')")
    public String sendAdminSupport(@AuthenticationPrincipal AppUserPrincipal principal,
                                   @RequestParam String subject,
                                   @RequestParam String message,
                                   RedirectAttributes ra) {
        adminService.submitPlatformSupport(
            adminScopeService.currentSaccoId(principal),
            adminScopeService.currentStationId(principal),
            principal.getMemberId(),
            subject,
            message
        );
        ra.addFlashAttribute("message", "Your message has been sent to the platform admin.");
        return "redirect:/admin/support";
    }

    @PostMapping("/messages/reply")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'SUPPORT_UPDATE')")
    public String reply(@AuthenticationPrincipal AppUserPrincipal principal,
                        @RequestParam UUID memberId,
                        @RequestParam String subject,
                        @RequestParam String message,
                        RedirectAttributes ra) {
        adminService.replyToMember(
            adminScopeService.currentSaccoId(principal),
            adminScopeService.currentStationId(principal),
            principal.getMemberId(),
            memberId,
            subject,
            message
        );
        ra.addFlashAttribute("message", "Reply sent to member notifications.");
        return "redirect:/admin/messages";
    }

    @PostMapping("/messages/broadcast")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'SUPPORT_UPDATE')")
    public String broadcast(@AuthenticationPrincipal AppUserPrincipal principal,
                            @RequestParam String subject,
                            @RequestParam String message,
                            RedirectAttributes ra) {
        adminService.broadcast(
            adminScopeService.currentSaccoId(principal),
            adminScopeService.currentStationId(principal),
            principal.getMemberId(),
            subject,
            message
        );
        ra.addFlashAttribute("message", "Broadcast sent to active SACCO members.");
        return "redirect:/admin/messages";
    }

    @GetMapping("/users")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'USER_ACCESS_VIEW')")
    public String users(@AuthenticationPrincipal AppUserPrincipal principal,
                        @RequestParam(required = false) String query,
                        @RequestParam(required = false) String branch,
                        @RequestParam(required = false, defaultValue = "userId") String searchBy,
                        @RequestParam(defaultValue = "0") int page,
                        @RequestParam(defaultValue = "25") int size,
                        Model model) {
        String selectedSearchBy = normalizeUsersSearchBy(searchBy);
        var live=adminService.workspaceClaims(principal);
        String selectedBranch=adminService.staffBranch(principal,live,branch);
        model.addAttribute("staffBranches",adminService.staffBranches(principal,live));
        model.addAttribute("selectedStaffBranch",selectedBranch);
        Page<AdminService.UserAccessView> usersPage = adminService.usersPage(
            adminScopeService.currentSaccoId(principal),
            selectedBranch,
            selectedSearchBy,
            query,
            page,
            size
        );
        model.addAttribute("users", usersPage.getContent());
        model.addAttribute("usersPage", usersPage);
        model.addAttribute("selectedUserQuery", query == null ? "" : query.trim());
        model.addAttribute("selectedUserSearchBy", selectedSearchBy);
        model.addAttribute("selectedPageSize", usersPage.getSize());
        model.addAttribute("usersPaginationQuery", buildUsersPaginationQuery(query, selectedSearchBy, usersPage.getSize())
            + "&branch=" + UriUtils.encode(java.util.Objects.toString(selectedBranch,""),StandardCharsets.UTF_8));
        model.addAttribute("staffPositions", staffPositionsFor(principal));
        model.addAttribute("canEditUsers", principal != null && principal.getClaims().contains(UserClaim.USER_ACCESS_UPDATE.name()));
        return "admin/users";
    }

    @GetMapping("/users/{id}/edit")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'USER_ACCESS_UPDATE') and @access.requireAdminArea(principal)")
    public String editUser(@PathVariable UUID id,
                           @AuthenticationPrincipal AppUserPrincipal principal,
                           @RequestParam(required=false) String branch,
                           Model model,
                           RedirectAttributes ra) {
        try {
            var live=adminService.workspaceClaims(principal);
            String selectedBranch=adminService.staffBranch(principal,live,branch);
            model.addAttribute("staffBranches",adminService.staffBranches(principal,live));
            model.addAttribute("selectedStaffBranch",selectedBranch);
            model.addAttribute("canGrantBranchView",adminService.hasBranchDelegation(live));
            AdminService.UserAccessView user = adminService.userAccess(
                adminScopeService.currentSaccoId(principal),
                selectedBranch,
                id
            );
            List<Position> staffPositions = staffPositionsFor(principal);
            model.addAttribute("user", user);
            model.addAttribute("staffPositions", staffPositions);
            var adminRole = user.getStaffRoles().contains(Position.MINOR_ADMIN) ? Position.MINOR_ADMIN : Position.ICT_MANAGER;
            model.addAttribute("lockedAdminClaims", UserClaim.lockedClaims(List.of(adminRole)));
            model.addAttribute("accessMatrixRows", UserClaim.matrixRows());
            model.addAttribute("statuses", MemberStatus.values());
            model.addAttribute("roleDefaultClaimsJson", roleDefaultClaimsJson(staffPositions));
            model.addAttribute("memberDefaultClaimsJson", claimsJson(UserClaim.defaultClaims(List.of(), true)));
            model.addAttribute("canDeleteUsers", principal != null && principal.getClaims().contains(UserClaim.USER_ACCESS_DELETE.name()));
            return "admin/user-edit";
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
            return "redirect:/admin/users";
        }
    }

    @PostMapping("/users")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'USER_ACCESS_CREATE') and @access.requireAdminArea(principal)")
    public String createUser(@AuthenticationPrincipal AppUserPrincipal principal,
                             @RequestParam(required=false) String branch,
                             @RequestParam String fullName,
                             @RequestParam String email,
                             @RequestParam(required = false) String phone,
                             @RequestParam(name = "positions", required = false) java.util.List<Position> positions,
                             RedirectAttributes ra) {
        try {
            var createdUser = adminService.createBranchUser(principal,branch,fullName,email,phone,positions);
            String createdUserId = adminService.userIdLabel(createdUser.getId());
            ra.addFlashAttribute("createdStaffUserId", createdUserId);
            ra.addFlashAttribute("createdStaffMemberNumber", createdUser.getStaffNo());
            ra.addFlashAttribute("message", messages.getMessage("staffOnboarding.invited",new Object[]{createdUser.getStaffNo()},
                org.springframework.context.i18n.LocaleContextHolder.getLocale()));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", messages.getMessage(ex.getMessage(), null, ex.getMessage(),
                org.springframework.context.i18n.LocaleContextHolder.getLocale()));
            ra.addFlashAttribute("staffRegistrationValues", Map.of("fullName", fullName, "email", email,
                "phone", phone == null ? "" : phone, "positions", positions == null ? List.of() : positions,
                "branch",java.util.Objects.toString(branch,"")));
        }
        if(branch!=null && !branch.isBlank()) ra.addAttribute("branch",branch);
        return "redirect:/admin/users";
    }

    @PostMapping("/users/{id}")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'USER_ACCESS_UPDATE') and @access.requireAdminArea(principal)")
    public String updateUser(@PathVariable UUID id,
                             @AuthenticationPrincipal AppUserPrincipal principal,
                             @RequestParam(name = "positions", required = false) java.util.List<Position> positions,
                             @RequestParam(name = "claims", required = false) java.util.List<UserClaim> claims,
                             @RequestParam MemberStatus status,
                             @RequestParam(required=false) String sourceBranch,
                             @RequestParam(required=false) String branch,
                             RedirectAttributes ra) {
        try {
            String target=adminService.updateBranchUser(principal,id,sourceBranch,branch,positions,status,claims);
            if(target!=null && !target.equals(principal.getStationId())) ra.addAttribute("branch",target);
            ra.addFlashAttribute("message", "User updated.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            if(sourceBranch!=null) ra.addAttribute("branch",sourceBranch);
            ra.addFlashAttribute("error", messages.getMessage(ex.getMessage(), null, ex.getMessage(),
                org.springframework.context.i18n.LocaleContextHolder.getLocale()));
        }
        return "redirect:/admin/users/" + id + "/edit";
    }

    @PostMapping("/users/{id}/cancel-invite")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'USER_ACCESS_UPDATE') and @access.requireAdminArea(principal)")
    public String cancelStaffInvite(@PathVariable UUID id,
                                    @AuthenticationPrincipal AppUserPrincipal principal,
                                    RedirectAttributes ra) {
        try {
            adminService.cancelStaffInvitation(
                adminScopeService.currentSaccoId(principal),
                adminScopeService.currentStationId(principal),
                principal.getMemberId(),
                principal.getGrantedPositions(),
                id
            );
            ra.addFlashAttribute("message", "Invitation cancelled. The staff member record can now be deleted.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/users/" + id + "/edit";
    }

    @PostMapping("/users/{id}/resend-invite")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'USER_ACCESS_UPDATE') and @access.requireAdminArea(principal)")
    public String resendStaffInvite(@PathVariable UUID id,
                                    @AuthenticationPrincipal AppUserPrincipal principal,
                                    @RequestParam(defaultValue = "false") boolean returnToList,
                                    RedirectAttributes ra) {
        var locale = org.springframework.context.i18n.LocaleContextHolder.getLocale();
        try {
            adminService.resendStaffInvitation(adminScopeService.currentSaccoId(principal),
                adminScopeService.currentStationId(principal), principal.getMemberId(), principal.getGrantedPositions(), id);
            ra.addFlashAttribute("message", messages.getMessage("admin.users.invite.sent", null, locale));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", messages.getMessage(ex.getMessage(), null, ex.getMessage(), locale));
        }
        return returnToList ? "redirect:/admin/users" : "redirect:/admin/users/" + id + "/edit";
    }

    @PostMapping("/users/{id}/delete")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'USER_ACCESS_DELETE') and @access.requireAdminArea(principal)")
    public String deleteStaffUser(@PathVariable UUID id,
                                  @AuthenticationPrincipal AppUserPrincipal principal,
                                  @RequestParam String confirmation,
                                  RedirectAttributes ra) {
        try {
            saccoDataDeletionService.deleteInactiveStaffMember(
                adminScopeService.currentSaccoId(principal),
                adminScopeService.currentStationId(principal),
                principal.getGrantedPositions(),
                id,
                confirmation
            );
            ra.addFlashAttribute("message", "Staff member record deleted.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
            ra.addFlashAttribute("openUserModalKey", "delete-user-" + id);
            return "redirect:/admin/users/" + id + "/edit";
        }
        return "redirect:/admin/users";
    }

    @GetMapping({"/loan-products", "/settings-controls"})
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and (#custom "
        + "? @access.requirePermissions(principal, 'APPROVAL_FLOW_VIEW') "
        + ": (#section == 'loan' ? @access.requireAnyPermission(principal, 'WORKSPACE_SETTINGS_VIEW', 'LOAN_PRODUCTS_VIEW', 'APPROVAL_FLOW_VIEW') "
        + ": @access.requireAnyPermission(principal, 'WORKSPACE_SETTINGS_VIEW', 'LOAN_PRODUCTS_VIEW')))")
    public String loanProducts(@AuthenticationPrincipal AppUserPrincipal principal,
                               @RequestParam(required = false, defaultValue = "loan") String section,
                               @RequestParam(required = false) String modal,
                               @RequestParam(defaultValue = "false") boolean custom,
                               @RequestParam(defaultValue = "") String task,
                               Model model) {
        if (custom) {
            model.addAttribute("settingsSection","loan");
            var saved=groupApprovals.customRule(principal);
            if (!model.containsAttribute("groupRuleForm")) model.addAttribute("groupRuleForm",saved);
            if(saved!=null)model.addAttribute("reviewStaffing",groupApprovals.staffing(principal,saved));
            model.addAttribute("userGroups",Position.staffAssignableRoles().stream().filter(g -> g != Position.ADMIN).toList());
            return "admin/settings-controls";
        }
        String saccoId = adminScopeService.currentSaccoId(principal);
        List<LoanProductSetting> products = adminService.loanProducts(saccoId);
        model.addAttribute("products", products);
        model.addAttribute("requiredAttachmentsByProductId", requiredAttachmentService.activeByProduct(
            products.stream().map(LoanProductSetting::getId).toList()));
        model.addAttribute("products", products.stream().filter(p -> !p.isCustomRecordingConfiguration()).toList());
        var settings = adminService.settings(saccoId);
        var stationPolicy = adminService.stationQualificationPolicy(saccoId, adminScopeService.currentStationId(principal)).orElse(null);
        model.addAttribute("settings", settings);
        var stationOtpConfiguration = stationOtpSettingsService.configuration(
            saccoId,
            adminScopeService.currentStationId(principal)
        );
        model.addAttribute("stationOtpDeliveryChannel", stationOtpConfiguration.deliveryChannel());
        model.addAttribute("otpDeliveryChannels", OtpDeliveryChannel.values());
        model.addAttribute("stationOtpSelectionPolicy", stationOtpConfiguration.selectionPolicy());
        model.addAttribute("currentStationPolicy", stationPolicy);
        model.addAttribute("policyGroupLoanModel", stationPolicy == null ? GroupLoanModel.MEMBER.name() : stationPolicy.getGroupLoanModel().name());
        model.addAttribute("policyStationId", adminScopeService.currentStationId(principal));
        model.addAttribute("policyApplicantMaxDefaultedLoans", stationPolicy == null ? settings.getApplicantMaxDefaultedLoans() : stationPolicy.getApplicantMaxDefaultedLoans());
        Boolean guarantorWithActiveLoanAllowed = stationPolicy == null ? settings.getGuarantorWithActiveLoanAllowed() : stationPolicy.getGuarantorWithActiveLoanAllowed();
        model.addAttribute("policyGuarantorWithActiveLoanAllowed", guarantorWithActiveLoanAllowed == null || guarantorWithActiveLoanAllowed);
        model.addAttribute("policyGuarantorMaxGuaranteedLoanAmount", stationPolicy == null ? settings.getGuarantorMaxGuaranteedLoanAmount() : stationPolicy.getGuarantorMaxGuaranteedLoanAmount());
        model.addAttribute("policyGuarantorMaxDefaultedLoans", stationPolicy == null ? settings.getGuarantorMaxDefaultedLoans() : stationPolicy.getGuarantorMaxDefaultedLoans());
        Integer portfolioAtRiskDays = stationPolicy == null || stationPolicy.getPortfolioAtRiskDays() == null
            ? settings.getPortfolioAtRiskDays()
            : stationPolicy.getPortfolioAtRiskDays();
        model.addAttribute("policyPortfolioAtRiskDays", portfolioAtRiskDays == null ? 30 : portfolioAtRiskDays);
        model.addAttribute("settingsSection", normalizeSettingsSection(section));
        model.addAttribute("openProductModalKey", normalizeLoanSettingsModalKey(modal));
        model.addAttribute("suppressToastMessages", normalizeLoanSettingsModalKey(modal) != null);
        if ("loan".equals(model.getAttribute("settingsSection"))) {
            productApproval(principal, null, model);
        }
        return "admin/settings-controls";
    }

    @GetMapping("/settings-controls/loan-product-accounts/{category}")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requireAnyPermission(principal, 'LOAN_PRODUCTS_CREATE', 'LOAN_PRODUCTS_UPDATE')")
    @ResponseBody
    public Object loanProductAccounts(@AuthenticationPrincipal AppUserPrincipal principal,
        @PathVariable String category,@RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page,@RequestParam(required=false) UUID selected) {
        if("PENALTY_receivable".equals(category) || "PENALTY_income".equals(category))
            return loanCharges.penaltyAccounts(principal,category.endsWith("income")?"APPLICATION":"RECEIVABLE",search,page,selected);
        return productAccounts.choices(adminScopeService.currentSaccoId(principal),category,search,page,selected);
    }

    @PostMapping({"/loan-products/{id}", "/settings-controls/{id}"})
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'LOAN_PRODUCTS_UPDATE')")
    public String updateLoanProduct(@PathVariable UUID id,
                                    @AuthenticationPrincipal AppUserPrincipal principal,
                                    @RequestParam(required = false) String productCode,
                                    @RequestParam(required = false) String productName,
                                    @RequestParam(required = false) String productDescription,
                                    @RequestParam(required = false) Integer displayOrder,
                                    @RequestParam BigDecimal minimumAmount,
                                    @RequestParam(required = false) BigDecimal maximumAmount,
                                    @RequestParam Integer guarantorsRequired,
                                    @RequestParam(defaultValue = "false") boolean collateralRequired,
                                    @RequestParam(required = false) BigDecimal collateralCoveragePercent,
                                    @RequestParam BigDecimal applicationFee,
                                    @RequestParam BigDecimal insurancePercent,
                                    @RequestParam BigDecimal processingFeePercent,
                                    @RequestParam BigDecimal annualInterestPercent,
                                    @RequestParam(defaultValue = "FLAT_RATE") InterestMethod interestMethod,
                                    @RequestParam(defaultValue = "MONTHS") String tenureUnit,
                                    @RequestParam(required=false) Integer minRepaymentMonths,
                                    @RequestParam(required=false) Integer maxRepaymentMonths,
                                    @RequestParam(defaultValue = "false") boolean allowApplicationWithActiveLoan,
                                    @RequestParam(required = false) Integer maximumActiveLoans,

                                    @RequestParam(defaultValue = "true") boolean disbursementOfficerRequired,
                                    @RequestParam(defaultValue = "false") boolean disbursementProofRequired,
                                    @RequestParam(defaultValue = "false") boolean applicantAttachmentRequired,
                                    @ModelAttribute com.sacco.mvp.service.dto.LoanProductDocumentsForm productDocuments, org.springframework.validation.BindingResult documentErrors,

                                    @RequestParam(defaultValue = "ACTIVE") LoanProductStatus productStatus,
                                    @RequestParam(required = false) UUID principalGlAccountId,
                                    @RequestParam(required = false) UUID interestGlAccountId,
                                    @RequestParam(required = false) String modalKey,
                                    HttpServletRequest request,
                                    RedirectAttributes ra,
                                    @ModelAttribute("loanProductRepaymentForm") com.sacco.mvp.service.dto.LoanProductRepaymentForm loanProductRepaymentForm,
                                    org.springframework.validation.BindingResult repaymentErrors) {
        String resolvedModalKey = normalizeLoanSettingsModalKey(modalKey) == null ? "product-" + id : normalizeLoanSettingsModalKey(modalKey);
        try {
            if(documentErrors.hasErrors())throw new IllegalArgumentException("productDocuments.invalid");
            if(repaymentErrors.hasFieldErrors("earlyPayoffInterest"))throw new IllegalArgumentException("prepayment.error.payoffRule");
            if(repaymentErrors.hasFieldErrors("interestAccrualMode"))throw new IllegalArgumentException("prepayment.error.accrualMode");
            if(repaymentErrors.hasFieldErrors("penalty.*"))throw new IllegalArgumentException("penalty.error.terms");
            if (repaymentErrors.hasFieldErrors("openEndedFrequency")) throw new IllegalArgumentException("minimumLoan.error.frequency");
            if (repaymentErrors.hasFieldErrors("monthlyMinimum")) throw new IllegalArgumentException("minimumLoan.error.product");
            if(repaymentErrors.hasErrors())throw new IllegalArgumentException("loanTopUp.error.settings");
            BigDecimal processingFeeRate = percentToRatio(processingFeePercent);
            BigDecimal insuranceRate = percentToRatio(insurancePercent);
            BigDecimal annualRate = percentToRatio(annualInterestPercent);
                adminService.updateLoanProductTenure(adminScopeService.currentSaccoId(principal), principal, id,
                productCode, productName, productDescription, displayOrder, minimumAmount, maximumAmount, guarantorsRequired,
                applicationFee, insuranceRate, processingFeeRate, annualRate, interestMethod, minRepaymentMonths, maxRepaymentMonths,
                allowApplicationWithActiveLoan, disbursementOfficerRequired,
                disbursementProofRequired, applicantAttachmentRequired, productStatus, maximumActiveLoans, tenureUnit, principalGlAccountId, interestGlAccountId,collateralRequired,collateralCoveragePercent,productDocuments,loanProductRepaymentForm);
            ra.addFlashAttribute("message", "Loan product updated.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("penaltySetup", loanProductRepaymentForm.getPenalty());
            attachLoanSettingsValidationFeedback(ra, ex.getMessage());
            attachLoanProductFormDraft(ra, request);
        }
        return "redirect:/admin/settings-controls/loan-products/" + id + "/edit";
    }

    @GetMapping("/settings-controls/loan-products/{id}/edit")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissionOptions(principal, {{'LOAN_PRODUCTS_VIEW'}, {'APPROVAL_FLOW_VIEW'}, {'LOAN_PRODUCTS_CONFIGURE', 'ACCOUNTING_ACCOUNTS_UPDATE'}})")
    public String editLoanProduct(@PathVariable UUID id,
                                  @RequestParam(defaultValue = "") String tab,
                                  @AuthenticationPrincipal AppUserPrincipal principal,
                                  Model model) {
        String saccoId = adminScopeService.currentSaccoId(principal);
        if ("workflow".equals(tab) && principal.getClaims().contains(UserClaim.APPROVAL_FLOW_VIEW.name())
            && groupApprovals.isCustomRuleReference(principal, id)) {
            return "redirect:/admin/settings-controls?section=loan&custom=true";
        }
        LoanProductSetting product = adminService.loanProduct(saccoId, id);
        var settings = adminService.settings(saccoId);
        model.addAttribute("product", product);
        model.addAttribute("productAccountLabels",productAccounts.selectedLabels(saccoId,product.getPrincipalGlAccountId(),product.getInterestGlAccountId()));
        model.addAttribute("settings", settings);
        model.addAttribute("requiredAttachments", requiredAttachmentService.activeForProduct(id));
        model.addAttribute("requiredAttachmentsByProductId", Map.of(id, requiredAttachmentService.activeForProduct(id)));
        model.addAttribute("suppressToastMessages", true);
        productApproval(principal, id, model);
        productCharges(principal,id,model);
        return "admin/loan-product-edit";
    }

    @PostMapping("/settings-controls/loan-products/{id}/delete")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'LOAN_PRODUCTS_DELETE')")
    public String deleteLoanProduct(@PathVariable UUID id,
                                    @AuthenticationPrincipal AppUserPrincipal principal,
                                    RedirectAttributes ra) {
        try {
            adminService.archiveLoanProduct(adminScopeService.currentSaccoId(principal), principal.getMemberId(), id);
            ra.addFlashAttribute("message", "Loan product deleted from active settings. Historical loans remain preserved.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/settings-controls?section=loan";
    }

    @PostMapping({"/loan-products", "/settings-controls/loan-products"})
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'LOAN_PRODUCTS_CREATE')")
    public String createLoanProduct(@AuthenticationPrincipal AppUserPrincipal principal,
                                              @ModelAttribute("groupRuleForm") GroupRuleForm groupRuleForm,
                                              org.springframework.validation.BindingResult groupErrors,
                                              @RequestParam(required = false) String productCode,
                                              @RequestParam(required = false) String productName,
                                              @RequestParam(required = false) String productDescription,
                                              @RequestParam(defaultValue = "5") Integer displayOrder,
                                              @RequestParam BigDecimal minimumAmount,
                                              @RequestParam(required = false) BigDecimal maximumAmount,
                                              @RequestParam Integer guarantorsRequired,
                                              @RequestParam(defaultValue = "false") boolean collateralRequired,
                                              @RequestParam(required = false) BigDecimal collateralCoveragePercent,
                                              @RequestParam BigDecimal applicationFee,
                                              @RequestParam BigDecimal insurancePercent,
                                              @RequestParam BigDecimal processingFeePercent,
                                              @RequestParam BigDecimal annualInterestPercent,
                                              @RequestParam(defaultValue = "FLAT_RATE") InterestMethod interestMethod,
                                              @RequestParam(defaultValue = "MONTHS") String tenureUnit,
                                    @RequestParam(required=false) Integer minRepaymentMonths,
                                              @RequestParam(required=false) Integer maxRepaymentMonths,
                                              @RequestParam(defaultValue = "false") boolean allowApplicationWithActiveLoan,
                                              @RequestParam(required = false) Integer maximumActiveLoans,

                                              @RequestParam(defaultValue = "true") boolean disbursementOfficerRequired,
                                              @RequestParam(defaultValue = "false") boolean disbursementProofRequired,
                                              @RequestParam(defaultValue = "false") boolean applicantAttachmentRequired,
                                              @ModelAttribute com.sacco.mvp.service.dto.LoanProductDocumentsForm productDocuments, org.springframework.validation.BindingResult documentErrors,

                                              @RequestParam(defaultValue = "ACTIVE") LoanProductStatus productStatus,
                                    @RequestParam(required = false) UUID principalGlAccountId,
                                    @RequestParam(required = false) UUID interestGlAccountId,
                                              @RequestParam(required = false) String modalKey,
                                              HttpServletRequest request,
                                              RedirectAttributes ra,
                                              @ModelAttribute("loanProductRepaymentForm") com.sacco.mvp.service.dto.LoanProductRepaymentForm loanProductRepaymentForm,
                                              org.springframework.validation.BindingResult repaymentErrors) {
        String resolvedModalKey = normalizeLoanSettingsModalKey(modalKey) == null ? "create-product" : normalizeLoanSettingsModalKey(modalKey);
        try {
                if (documentErrors.hasErrors()) throw new IllegalArgumentException("productDocuments.invalid");
                if (groupErrors.hasErrors()) throw new IllegalArgumentException("loanGroups.error.steps");
                if (repaymentErrors.hasFieldErrors("earlyPayoffInterest")) throw new IllegalArgumentException("prepayment.error.payoffRule");
                if (repaymentErrors.hasFieldErrors("interestAccrualMode")) throw new IllegalArgumentException("prepayment.error.accrualMode");
                if (repaymentErrors.hasFieldErrors("penalty.*")) throw new IllegalArgumentException("penalty.error.terms");
                if (repaymentErrors.hasFieldErrors("openEndedFrequency")) throw new IllegalArgumentException("minimumLoan.error.frequency");
                if (repaymentErrors.hasFieldErrors("monthlyMinimum")) throw new IllegalArgumentException("minimumLoan.error.product");
                if (repaymentErrors.hasErrors()) throw new IllegalArgumentException("loanTopUp.error.settings");
                LoanProductSetting product = adminService.createLoanProductTenure(
                adminScopeService.currentSaccoId(principal),
                principal.getMemberId(),
                productCode,
                productName,
                productDescription,
                displayOrder,
                minimumAmount,
                maximumAmount,
                guarantorsRequired,
                applicationFee,
                percentToRatio(insurancePercent),
                percentToRatio(processingFeePercent),
                percentToRatio(annualInterestPercent),
                interestMethod,
                minRepaymentMonths,
                maxRepaymentMonths,
                allowApplicationWithActiveLoan,

                disbursementOfficerRequired,
                disbursementProofRequired,
                applicantAttachmentRequired,
                productStatus,
                maximumActiveLoans, tenureUnit, principalGlAccountId, interestGlAccountId, principal, groupRuleForm,collateralRequired,collateralCoveragePercent,productDocuments,loanProductRepaymentForm
            );
            ra.addFlashAttribute("message", "Loan product created successfully.");
            ra.addFlashAttribute("createdLoanProductId", product.getId());
            if(principal.getClaims().contains(UserClaim.APPROVAL_FLOW_VIEW.name())){
                var saved=groupApprovals.rule(principal,product.getId());
                if(saved!=null)ra.addFlashAttribute("reviewStaffing",groupApprovals.staffing(principal,saved));
            }
            return "redirect:/admin/settings-controls?section=loan";
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("penaltySetup", loanProductRepaymentForm.getPenalty());
            attachLoanSettingsValidationFeedback(ra, ex.getMessage());
            attachLoanProductFormDraft(ra, request);
            ra.addFlashAttribute("groupRuleForm", groupRuleForm);
            if (ex.getMessage().startsWith("loanGroups.error.")) ra.addFlashAttribute("groupError", ex.getMessage());
        }
        return loanSettingsRedirect(resolvedModalKey);
    }

    @PostMapping("/settings-controls/loan-rules")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'WORKSPACE_SETTINGS_UPDATE')")
    public String updateLoanRules(@AuthenticationPrincipal AppUserPrincipal principal,
                                  @RequestParam BigDecimal applicationFee,
                                  @RequestParam(required = false) String modalKey,
                                  RedirectAttributes ra) {
        String resolvedModalKey = normalizeLoanSettingsModalKey(modalKey) == null ? "application-fee" : normalizeLoanSettingsModalKey(modalKey);
        try {
            adminService.updateLoanApplicationFee(
                adminScopeService.currentSaccoId(principal),
                principal.getMemberId(),
                applicationFee
            );
            ra.addFlashAttribute("message", "Loan settings updated.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            attachLoanSettingsValidationFeedback(ra, ex.getMessage());
        }
        return loanSettingsRedirect(resolvedModalKey);
    }

    @PostMapping("/settings-controls/otp-delivery")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'WORKSPACE_SETTINGS_UPDATE')")
    public String updateOtpDelivery(@AuthenticationPrincipal AppUserPrincipal principal,
                                    @RequestParam OtpDeliveryChannel otpDeliveryChannel,
                                    @RequestParam(required = false) OtpSelectionPolicy otpSelectionPolicy,
                                    RedirectAttributes ra) {
        try {
            stationOtpSettingsService.update(
                adminScopeService.currentSaccoId(principal),
                adminScopeService.currentStationId(principal),
                otpDeliveryChannel,
                otpSelectionPolicy,
                principal.getMemberId()
            );
            ra.addFlashAttribute("message", "OTP settings updated for this station.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/settings-controls?section=otp";
    }

    @PostMapping("/settings-controls/qualification-policies")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'WORKSPACE_SETTINGS_UPDATE')")
    public String updateQualificationPolicies(@AuthenticationPrincipal AppUserPrincipal principal,
                                              @RequestParam(required = false) Integer applicantMaxDefaultedLoans,
                                              @RequestParam(defaultValue = "false") boolean guarantorWithActiveLoanAllowed,
                                              @RequestParam(required = false) BigDecimal guarantorMaxGuaranteedLoanAmount,
                                              @RequestParam(required = false) Integer guarantorMaxDefaultedLoans,
                                              @RequestParam(required = false) Integer portfolioAtRiskDays,
                                              @RequestParam(required = false) GroupLoanModel groupLoanModel,
                                              RedirectAttributes ra) {
        try {
            adminService.updateStationQualificationPolicies(
                adminScopeService.currentSaccoId(principal),
                adminScopeService.currentStationId(principal),
                principal.getMemberId(),
                applicantMaxDefaultedLoans,
                guarantorWithActiveLoanAllowed,
                guarantorMaxGuaranteedLoanAmount,
                guarantorMaxDefaultedLoans,
                portfolioAtRiskDays,
                groupLoanModel
            );
            ra.addFlashAttribute("message", "Station qualification policies updated.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/settings-controls?section=guarantor";
    }

    @PostMapping("/settings-controls/station-qualification-policies")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'WORKSPACE_SETTINGS_UPDATE')")
    public String updateStationQualificationPolicies(@AuthenticationPrincipal AppUserPrincipal principal,
                                                     @RequestParam String stationId,
                                                     @RequestParam(required = false) Integer applicantMaxDefaultedLoans,
                                                     @RequestParam(defaultValue = "false") boolean guarantorWithActiveLoanAllowed,
                                                     @RequestParam(required = false) BigDecimal guarantorMaxGuaranteedLoanAmount,
                                                     @RequestParam(required = false) Integer guarantorMaxDefaultedLoans,
                                                     @RequestParam(required = false) Integer portfolioAtRiskDays,
                                                     RedirectAttributes ra) {
        try {
            adminService.updateStationQualificationPolicies(
                adminScopeService.currentSaccoId(principal),
                stationId,
                principal.getMemberId(),
                applicantMaxDefaultedLoans,
                guarantorWithActiveLoanAllowed,
                guarantorMaxGuaranteedLoanAmount,
                guarantorMaxDefaultedLoans,
                portfolioAtRiskDays,
                null
            );
            ra.addFlashAttribute("message", "Station qualification policies updated.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/settings-controls?section=guarantor";
    }

    private String loanSettingsRedirect(String modalKey) {
        String normalizedModalKey = normalizeLoanSettingsModalKey(modalKey);
        if (normalizedModalKey == null) {
            return "redirect:/admin/settings-controls?section=loan";
        }
        return "redirect:/admin/settings-controls?section=loan&modal="
            + UriUtils.encode(normalizedModalKey, StandardCharsets.UTF_8);
    }

    private String normalizeSettingsSection(String section) {
        if ("board".equalsIgnoreCase(section)) {
            return "board";
        }
        if ("guarantor".equalsIgnoreCase(section)) {
            return "guarantor";
        }
        if ("otp".equalsIgnoreCase(section)) {
            return "otp";
        }
        return "loan";
    }

    private String normalizeLoanSettingsModalKey(String modalKey) {
        if (modalKey == null) {
            return null;
        }
        String normalized = modalKey.trim();
        return normalized.isBlank() ? null : normalized;
    }

    private void attachLoanSettingsValidationFeedback(RedirectAttributes ra, String message) {
        if (message!=null && (message.startsWith("penalty.error.") || "charges.error.account".equals(message))) {
            String tab=switch(message) {
                case "penalty.error.accounts","charges.error.account" -> "accounts";
                default -> "pricing";
            };
            ra.addFlashAttribute("productErrorTab",tab);
            ra.addFlashAttribute("penaltyError",message);
            return;
        }
        if ("minimumLoan.error.frequency".equals(message)) {
            ra.addFlashAttribute("productErrorTab", "eligibility");
            ra.addFlashAttribute("loanSettingsFieldErrors", Map.of("openEndedFrequency",
                messages.getMessage(message, null, org.springframework.context.i18n.LocaleContextHolder.getLocale())));
            return;
        }
        if ("prepayment.error.payoffRule".equals(message) || "prepayment.error.accrualMode".equals(message) || "minimumLoan.error.product".equals(message)) {
            ra.addFlashAttribute("productErrorTab", "minimumLoan.error.product".equals(message)?"eligibility":"pricing");
            ra.addFlashAttribute("loanSettingsFieldErrors", Map.of("minimumLoan.error.product".equals(message)?"monthlyMinimum":"prepayment.error.accrualMode".equals(message) ? "interestAccrualMode" : "earlyPayoffInterest",
                messages.getMessage(message, null, org.springframework.context.i18n.LocaleContextHolder.getLocale())));
            return;
        }
        if (message != null && message.startsWith("loanTopUp.error.")) {
            String field = "loanTopUp.error.selectFees".equals(message) ? "topUpFeesEnabled" : "topUpAllowed";
            ra.addFlashAttribute("productErrorTab", "pricing");
            ra.addFlashAttribute("loanSettingsFieldErrors", Map.of(field,
                messages.getMessage(message, null, org.springframework.context.i18n.LocaleContextHolder.getLocale())));
            return;
        }
        if(message!=null && (message.startsWith("productCollateral.") || message.startsWith("charges.error.") || message.startsWith("loanGroups.error."))){
            String tab=message.startsWith("productCollateral.")?"eligibility":message.startsWith("charges.")?"pricing":"workflow";
            ra.addFlashAttribute("productErrorTab",tab);
            ra.addFlashAttribute("error",messages.getMessage(message,null,message,org.springframework.context.i18n.LocaleContextHolder.getLocale()));
            return;
        }
        if(message!=null && message.startsWith("productDocuments.")){message=messages.getMessage(message,null,org.springframework.context.i18n.LocaleContextHolder.getLocale());ra.addFlashAttribute("documentSettingsError",message);}
        Map<String, String> fieldErrors = resolveLoanSettingsFieldErrors(message);
        if (fieldErrors.isEmpty()) {
            ra.addFlashAttribute("error",message!=null && message.startsWith("recording.error.") ? messages.getMessage(message,null,message,org.springframework.context.i18n.LocaleContextHolder.getLocale()) : message);
            return;
        }
        ra.addFlashAttribute("error", "Please correct the highlighted fields below.");
        ra.addFlashAttribute("loanSettingsFieldErrors", fieldErrors);
    }

    private void attachLoanProductFormDraft(RedirectAttributes ra, HttpServletRequest request) {
        if (request == null) {
            return;
        }
        Map<String, List<String>> draft = new LinkedHashMap<>();
        request.getParameterMap().forEach((name, values) -> {
            if (name == null || name.isBlank() || "_csrf".equals(name) || values == null || values.length == 0) {
                return;
            }
            List<String> submittedValues = new ArrayList<>(values.length);
            for (String value : values) {
                submittedValues.add(value == null ? "" : value);
            }
            draft.put(name, submittedValues);
        });
        LOAN_PRODUCT_BOOLEAN_FIELDS.forEach(name ->
            {
                if (!name.startsWith("topUp") || requestHasTruthyParameter(request, "topUpSettingsPresent"))
                    draft.put(name, List.of(Boolean.toString(requestHasTruthyParameter(request, name))));
            });
        ra.addFlashAttribute("loanProductFormDraft", draft);
    }

    private boolean requestHasTruthyParameter(HttpServletRequest request, String name) {
        String[] values = request.getParameterValues(name);
        if (values == null) {
            return false;
        }
        for (String value : values) {
            if ("true".equalsIgnoreCase(value) || "on".equalsIgnoreCase(value) || "1".equals(value)) {
                return true;
            }
        }
        return false;
    }

    private Map<String, String> resolveLoanSettingsFieldErrors(String message) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        if (message == null || message.isBlank()) {
            return fieldErrors;
        }
        if (message.startsWith("No eligible chairperson ")) {
            fieldErrors.put("chairpersonReviewRequired", message);
        } else if (message.startsWith("No eligible board member ")) {
            fieldErrors.put("boardReviewerIds", message);
        } else if (message.startsWith("No eligible credit committee member ")) {
            fieldErrors.put("creditCommitteeReviewerIds", message);
        } else if (message.startsWith("Manager review requires ")) {
            fieldErrors.put("managerReviewRequired", message);
        } else if (message.startsWith("Accountant review requires ")) {
            fieldErrors.put("accountantReviewRequired", message);
        }
        switch (message) {
            case "Enter the loan product name." ->
                fieldErrors.put("productName", "Enter a loan product name.");
            case "Loan product name must be 120 characters or fewer." ->
                fieldErrors.put("productName", "Loan product name must be 120 characters or fewer.");
            case "That loan product code already exists in this SACCO." ->
                fieldErrors.put("productName", "Use a more distinct loan product name. This one creates a duplicate product code.");
            case "Enter a loan product description." ->
                fieldErrors.put("productDescription", "Enter a product description.");
            case "Loan product description must be 500 characters or fewer." ->
                fieldErrors.put("productDescription", "Keep the description within 500 characters.");
            case "Display order must be at least 1." ->
                fieldErrors.put("displayOrder", "Display order must be 1 or higher.");
            case "Minimum amount cannot be negative." ->
                fieldErrors.put("minimumAmount", "Minimum amount cannot be negative.");
            case "Maximum amount must be greater than zero.",
                 "Maximum amount cannot be lower than the minimum amount." ->
                fieldErrors.put("maximumAmount", message);
            case "Attachment maximum size must be greater than zero.",
                 "Attachment maximum size cannot be more than 100 MB." ->
                fieldErrors.put("requiredAttachmentMaxSizeMb", message);
            case "Attachment name must be 120 characters or fewer." ->
                fieldErrors.put("requiredAttachmentName", message);
            case "Allowed active loans must be between 1 and 10." ->
                fieldErrors.put("maximumActiveLoans", message);
            case "Guarantors required cannot be negative." ->
                fieldErrors.put("guarantorsRequired", "Guarantors required cannot be negative.");
            case "Guarantors required must be between 0 and 15." ->
                fieldErrors.put("guarantorsRequired", "Guarantors required must be between 0 and 15.");
            case "Insurance rate cannot be negative." ->
                fieldErrors.put("insurancePercent", "Insurance percentage cannot be negative.");
            case "Loan processing fee percentage cannot be negative." ->
                fieldErrors.put("processingFeePercent", "Loan processing fee percentage cannot be negative.");
            case "Application fee cannot be negative." ->
                fieldErrors.put("applicationFee", "Application fee cannot be negative.");
            case "Annual interest rate cannot be negative." ->
                fieldErrors.put("annualInterestPercent", "Annual interest percentage cannot be negative.");
            case "Workflow start stage must be Manager or Loan Officer." -> {
                fieldErrors.put("workflowStartStage", "Choose whether Manager or Loan Officer starts the review.");
                fieldErrors.put("managerPriority", "Manager and Loan Officer priorities must match the selected start stage.");
                fieldErrors.put("loanOfficerPriority", "Manager and Loan Officer priorities must match the selected start stage.");
            }
            case "Loan Officer must be enabled before it can be selected as the start stage.",
                 "No active loan officers are configured for this SACCO yet." ->
                fieldErrors.put("loanOfficerReviewRequired", "Assign at least one active Loan Officer before using this stage.");
            case "Manager priority must be between 1 and 6." ->
                fieldErrors.put("managerPriority", "Manager priority must be between 1 and 6.");
            case "Loan Officer priority must be between 1 and 6." ->
                fieldErrors.put("loanOfficerPriority", "Loan Officer priority must be between 1 and 6.");
            case "Review priority must be between 1 and 6." -> {
                fieldErrors.put("managerPriority", "Review priority must be between 1 and 6.");
                fieldErrors.put("loanOfficerPriority", "Review priority must be between 1 and 6.");
            }
            case "Manager and Loan Officer cannot share the same priority slot." -> {
                fieldErrors.put("managerPriority", "Choose different priorities for Manager and Loan Officer.");
                fieldErrors.put("loanOfficerPriority", "Choose different priorities for Manager and Loan Officer.");
            }
            case "Stage priority must be between 1 and 6." -> {
                fieldErrors.put("boardPriority", "Stage priority must be between 1 and 6.");
                fieldErrors.put("committeePriority", "Stage priority must be between 1 and 6.");
                fieldErrors.put("accountantPriority", "Stage priority must be between 1 and 6.");
            }
            case "Board Member and Credit Committee cannot share the same priority slot." -> {
                fieldErrors.put("boardPriority", message);
                fieldErrors.put("committeePriority", message);
            }
            case "Board Member and Accountant cannot share the same priority slot." -> {
                fieldErrors.put("boardPriority", message);
                fieldErrors.put("accountantPriority", message);
            }
            case "Manager and Board Member cannot share the same priority slot." -> {
                fieldErrors.put("managerPriority", message);
                fieldErrors.put("boardPriority", message);
            }
            case "Loan Officer and Board Member cannot share the same priority slot." -> {
                fieldErrors.put("loanOfficerPriority", message);
                fieldErrors.put("boardPriority", message);
            }
            case "Committee and Accountant cannot share the same priority slot." -> {
                fieldErrors.put("committeePriority", "Committee and Accountant cannot share the same priority slot.");
                fieldErrors.put("accountantPriority", "Committee and Accountant cannot share the same priority slot.");
            }
            case "Manager and Committee cannot share the same priority slot." -> {
                fieldErrors.put("managerPriority", "Manager and Committee cannot share the same priority slot.");
                fieldErrors.put("committeePriority", "Manager and Committee cannot share the same priority slot.");
            }
            case "Manager and Accountant cannot share the same priority slot." -> {
                fieldErrors.put("managerPriority", "Manager and Accountant cannot share the same priority slot.");
                fieldErrors.put("accountantPriority", "Manager and Accountant cannot share the same priority slot.");
            }
            case "Loan Officer and Committee cannot share the same priority slot." -> {
                fieldErrors.put("loanOfficerPriority", "Loan Officer and Committee cannot share the same priority slot.");
                fieldErrors.put("committeePriority", "Loan Officer and Committee cannot share the same priority slot.");
            }
            case "Loan Officer and Accountant cannot share the same priority slot." -> {
                fieldErrors.put("loanOfficerPriority", "Loan Officer and Accountant cannot share the same priority slot.");
                fieldErrors.put("accountantPriority", "Loan Officer and Accountant cannot share the same priority slot.");
            }
            case "Chairperson and Board Member cannot share the same priority slot." -> {
                fieldErrors.put("chairpersonPriority", "Chairperson and Board Member cannot share the same priority slot.");
                fieldErrors.put("boardPriority", "Chairperson and Board Member cannot share the same priority slot.");
            }
            case "Chairperson and Credit Committee cannot share the same priority slot." -> {
                fieldErrors.put("chairpersonPriority", "Chairperson and Credit Committee cannot share the same priority slot.");
                fieldErrors.put("committeePriority", "Chairperson and Credit Committee cannot share the same priority slot.");
            }
            case "Chairperson and Accountant cannot share the same priority slot." -> {
                fieldErrors.put("chairpersonPriority", "Chairperson and Accountant cannot share the same priority slot.");
                fieldErrors.put("accountantPriority", "Chairperson and Accountant cannot share the same priority slot.");
            }
            case "Minimum repayment period must be at least 1 month." ->
                fieldErrors.put("minRepaymentMonths", "Minimum repayment period must be at least 1 month.");
            case "Maximum repayment period must be at least 1 month.",
                 "Maximum repayment period cannot be lower than the minimum repayment period." ->
                fieldErrors.put("maxRepaymentMonths", message);
            case "No active board members are configured for this SACCO yet.",
                 "Assign at least one active board member before using this stage." ->
                fieldErrors.put("boardReviewerIds", "Assign at least one active board member for this product.");
            case "No active chairpersons are configured for this SACCO yet.",
                 "Assign at least one active chairperson before using this stage." ->
                fieldErrors.put("chairpersonReviewRequired", "Assign one active Chairperson before using this stage.");
            case "Only one active Chairperson can be configured for this SACCO." ->
                fieldErrors.put("chairpersonReviewRequired", "Only one active Chairperson can be configured for this SACCO.");
            case "No active credit committee members are configured for this SACCO yet.",
                 "Assign at least one active credit committee member before using this stage." ->
                fieldErrors.put("creditCommitteeReviewerIds", "Assign at least one active credit committee member for this product.");
            case "Selected reviewer is not active in the required role for this SACCO.",
                 "Selected reviewer does not have the required access claim for this SACCO." -> {
                fieldErrors.put("chairpersonReviewerIds", "Only active reviewers in the selected role can be assigned.");
                fieldErrors.put("boardReviewerIds", "Only active reviewers in the selected role can be assigned.");
                fieldErrors.put("creditCommitteeReviewerIds", "Only active reviewers in the selected role can be assigned.");
            }
            case "Reviewers assigned must be between 1 and 15." -> {
                fieldErrors.put("chairpersonReviewerIds", "Reviewers assigned must be between 1 and 15.");
                fieldErrors.put("boardReviewerIds", "Reviewers assigned must be between 1 and 15.");
                fieldErrors.put("creditCommitteeReviewerIds", "Reviewers assigned must be between 1 and 15.");
            }
            case "Committee minimum votes must be at least 1 when committee review is required.",
                 "Committee minimum votes must be between 1 and 15.",
                 "Committee minimum votes cannot exceed the number of active board members.",
                 "Committee approval threshold must be at least 1 when committee review is required.",
                 "Committee approval threshold must be between 1 and 15.",
                 "Committee approval threshold cannot exceed the number of active board members.",
                 "Committee approval threshold cannot be greater than committee minimum votes." ->
                fieldErrors.put("creditCommitteeReviewerIds", "Assign at least one active credit committee member for this product.");
            case "Add at least one active Disbursement/Teller Officer before requiring that workflow role." ->
                fieldErrors.put("disbursementOfficerRequired", "Assign at least one active Disbursement/Teller Officer before requiring this role.");
            case "Grant disbursement queue and release claims to at least one active staff user before removing the Disbursement/Teller Officer requirement." ->
                fieldErrors.put("disbursementOfficerRequired", "Grant both disbursement claims to at least one active staff user before removing this role requirement.");
            default -> {
            }
        }
        return fieldErrors;
    }

    @GetMapping("/reports")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'LOAN_REPORTS_VIEW') and @access.requireAdminArea(principal)")
    public String reports() {
        return "admin/reports";
    }

    @GetMapping("/outbox")
    @PreAuthorize("@access.hasAdminAreaIdentity(principal) and @access.requirePermissions(principal, 'OUTBOX_VIEW')")
    public String outbox(@RequestParam(required = false) String dateFrom,
                         @RequestParam(required = false) String dateTo,
                         @RequestParam(required = false) String loanApplicationId,
                         @RequestParam(required = false) String loanId,
                         @RequestParam(required = false) String saccoId,
                         @RequestParam(required = false) String stationId,
                         @RequestParam(defaultValue = "0") int page,
                         @RequestParam(defaultValue = "50") int size,
                         @AuthenticationPrincipal AppUserPrincipal principal,
                         Model model) {
        boolean superAdmin = principal != null && principal.isPlatformIdentity();
        String scopedSaccoId = superAdmin ? normalizeTextParam(saccoId) : adminScopeService.currentSaccoId(principal);
        String scopedStationId = superAdmin ? normalizeTextParam(stationId) : adminScopeService.currentStationId(principal);
        String selectedLoanApplicationId = firstNonBlank(loanApplicationId, loanId);
        Map<String, String> dateErrors = validateDateRangeInputs(dateFrom, dateTo);
        if (!dateErrors.isEmpty()) {
            populateOutboxFilterModel(model, dateFrom, dateTo, selectedLoanApplicationId, scopedSaccoId, scopedStationId, superAdmin, Page.empty(PageRequest.of(0, normalizePageSize(size))));
            applyDateErrors(model, dateErrors);
            return "admin/outbox";
        }
        try {
            Page<com.sacco.mvp.domain.OutboxEvent> eventsPage = adminService.outboxEvents(
                page,
                size,
                null,
                dateFrom,
                dateTo,
                selectedLoanApplicationId,
                scopedSaccoId.isBlank() ? null : scopedSaccoId,
                scopedStationId.isBlank() ? null : scopedStationId
            );
            populateOutboxFilterModel(model, dateFrom, dateTo, selectedLoanApplicationId, scopedSaccoId, scopedStationId, superAdmin, eventsPage);
        } catch (IllegalArgumentException | DataAccessException ex) {
            populateOutboxFilterModel(model, dateFrom, dateTo, selectedLoanApplicationId, scopedSaccoId, scopedStationId, superAdmin, Page.empty(PageRequest.of(0, normalizePageSize(size))));
            model.addAttribute("error", resolveFilterErrorMessage(ex, "We couldn't apply that outbox filter. Adjust the values and try again."));
        }
        return "admin/outbox";
    }

    @PostMapping("/outbox/{id}/retry")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'OUTBOX_UPDATE')")
    public String retryOutbox(@PathVariable UUID id,
                              @RequestParam(required = false) String dateFrom,
                              @RequestParam(required = false) String dateTo,
                              @RequestParam(required = false) String loanApplicationId,
                              @RequestParam(required = false) String loanId,
                              @RequestParam(required = false) String saccoId,
                              @RequestParam(required = false) String stationId,
                              @RequestParam(defaultValue = "0") int page,
                              @RequestParam(defaultValue = "50") int size,
                              @AuthenticationPrincipal AppUserPrincipal principal,
                              RedirectAttributes ra) {
        adminService.retryOutbox(principal.getMemberId(), id);
        ra.addFlashAttribute("message", "Outbox event moved back to NEW for retry.");
        return "redirect:/admin/outbox?page=" + normalizePage(page)
            + buildOutboxPaginationQuery(dateFrom, dateTo, firstNonBlank(loanApplicationId, loanId), saccoId, stationId, normalizePageSize(size));
    }

    @GetMapping("/events")
    @PreAuthorize("@access.hasAdminAreaIdentity(principal) and @access.requirePermissions(principal, 'ADMIN_DASHBOARD_VIEW')")
    public String events(@RequestParam(required = false) String dateFrom,
                         @RequestParam(required = false) String dateTo,
                         @RequestParam(required = false) String actorId,
                         @RequestParam(required = false) String saccoId,
                         @RequestParam(required = false) String stationId,
                         @RequestParam(defaultValue = "0") int page,
                         @RequestParam(defaultValue = "50") int size,
                         @AuthenticationPrincipal AppUserPrincipal principal,
                         Model model) {
        boolean superAdmin = principal != null && principal.isPlatformIdentity();
        String scopedSaccoId = superAdmin ? normalizeTextParam(saccoId) : adminScopeService.currentSaccoId(principal);
        String scopedStationId = superAdmin ? normalizeTextParam(stationId) : adminScopeService.currentStationId(principal);
        Map<String, String> dateErrors = validateDateRangeInputs(dateFrom, dateTo);
        if (!dateErrors.isEmpty()) {
            populateEventsFilterModel(model, dateFrom, dateTo, actorId, scopedSaccoId, scopedStationId, superAdmin, Page.empty(PageRequest.of(0, normalizePageSize(size))));
            applyDateErrors(model, dateErrors);
            return "admin/events";
        }
        try {
            Page<com.sacco.mvp.domain.AuditLog> entriesPage = adminService.eventEntries(
                page,
                size,
                dateFrom,
                dateTo,
                actorId,
                scopedSaccoId.isBlank() ? null : scopedSaccoId,
                scopedStationId.isBlank() ? null : scopedStationId
            );
            populateEventsFilterModel(model, dateFrom, dateTo, actorId, scopedSaccoId, scopedStationId, superAdmin, entriesPage);
        } catch (IllegalArgumentException | DataAccessException ex) {
            populateEventsFilterModel(model, dateFrom, dateTo, actorId, scopedSaccoId, scopedStationId, superAdmin, Page.empty(PageRequest.of(0, normalizePageSize(size))));
            model.addAttribute("error", resolveFilterErrorMessage(ex, "We couldn't apply that event log filter. Adjust the values and try again."));
        }
        return "admin/events";
    }

    @GetMapping("/saccos")
    @PreAuthorize("@access.requirePermissions(principal, 'SACCO_REGISTRY_VIEW')")
    public String saccos(@AuthenticationPrincipal AppUserPrincipal principal,
                         Model model) {
        boolean superAdmin = principal != null && principal.isPlatformIdentity();
        if (superAdmin) {
            model.addAttribute("platformDashboard", platformAdminService.dashboard());
            return "admin/platform-saccos";
        }
        var registeredSaccos = saccoRegistryService.findRegisteredSaccoView(adminScopeService.currentSaccoId(principal)).stream().toList();
        model.addAttribute("superAdmin", false);
        model.addAttribute("registeredSaccos", sortInstitutions(registeredSaccos));
        model.addAttribute("logoUploadPolicy", platformBrandingSettingsService.logoUploadPolicy());
        return "admin/sacco-registry";
    }

    @GetMapping("/saccos/registry")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'SACCO_REGISTRY_VIEW')")
    public String saccoRegistry(Model model) {
        model.addAttribute("registeredSaccos", sortInstitutions(saccoRegistryService.listRegisteredSaccos()));
        model.addAttribute("superAdmin", true);
        model.addAttribute("logoUploadPolicy", platformBrandingSettingsService.logoUploadPolicy());
        return "admin/sacco-registry";
    }

    @GetMapping("/saccos/new")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'SACCO_REGISTRY_CREATE', 'SACCO_REGISTRY_VIEW')")
    public String newSacco(Model model) {
        model.addAttribute("superAdmin", true);
        model.addAttribute("createMode", true);
        model.addAttribute("logoUploadPolicy", platformBrandingSettingsService.logoUploadPolicy());
        return "admin/sacco-registry";
    }

    @GetMapping("/saccos/{saccoId}")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'SACCO_REGISTRY_VIEW')")
    public String saccoDetail(@PathVariable String saccoId,
                              @RequestParam(required = false) String section,
                              @RequestParam(required = false) String stationId,
                              @RequestParam(required = false) String memberQuery,
                              @RequestParam(defaultValue = "0") int memberPage,
                              @RequestParam(defaultValue = "25") int memberSize,
                              @RequestParam(defaultValue = "0") int smsPage,
                              @RequestParam(defaultValue = "0") int smsHistoryPage,
                              @AuthenticationPrincipal AppUserPrincipal principal,
                              Model model) {
        String selectedSection = platformAdminService.normalizeSection(section);
        var saccoDetail = platformAdminService.saccoDetail(saccoId, stationId);
        model.addAttribute("selectedSection", selectedSection);
        model.addAttribute("saccoDetail", saccoDetail);
        if ("sms".equals(selectedSection)) {
            int safeSmsPage = Math.max(0, smsPage);
            int safeSmsHistoryPage = Math.max(0, smsHistoryPage);
            if (saccoDetail.isStationScoped()) {
                var smsAccount = smsUsageManagementService.account(
                    saccoDetail.getSaccoId(),
                    saccoDetail.getSelectedStationId()
                );
                model.addAttribute("smsAccount", smsAccount);
                model.addAttribute("smsHistory", smsUsageManagementService.history(
                    smsAccount.getId(),
                    PageRequest.of(safeSmsHistoryPage, 25)
                ));
            } else {
                model.addAttribute("smsAccounts", smsUsageManagementService.accounts(
                    saccoDetail.getSaccoId(),
                    null,
                    null,
                    PageRequest.of(safeSmsPage, 25)
                ));
            }
        }
        if ("members".equals(selectedSection)) {
            Page<AdminService.UserAccessView> membersPage = adminService.saccoDetailMembersPage(
                saccoDetail.getSaccoId(),
                saccoDetail.getSelectedStationId(),
                memberQuery,
                memberPage,
                memberSize
            );
            model.addAttribute("saccoMembers", membersPage.getContent());
            model.addAttribute("saccoMembersPage", membersPage);
            model.addAttribute("selectedMemberQuery", normalizeTextParam(memberQuery));
            model.addAttribute("selectedMemberPageSize", membersPage.getSize());
            model.addAttribute("saccoMembersPaginationQuery", buildSaccoMembersPaginationQuery(
                saccoDetail.getSelectedStationId(),
                memberQuery,
                membersPage.getSize()
            ));
        }
        return "admin/sacco-detail";
    }

    @PostMapping("/saccos/{saccoId}/language")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'WORKSPACE_SETTINGS_UPDATE')")
    public String updatePlatformSaccoDefaultLanguage(@PathVariable String saccoId,
                                                     @RequestParam String defaultLanguage,
                                                     @RequestParam(required = false) String section,
                                                     @RequestParam(required = false) String stationId,
                                                     @AuthenticationPrincipal AppUserPrincipal principal,
                                                     RedirectAttributes ra) {
        try {
            adminService.updateDefaultLanguage(saccoId, principal.getMemberId(), defaultLanguage);
            ra.addFlashAttribute("message", "SACCO language settings updated.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        String normalizedSection = platformAdminService.normalizeSection(section);
        StringBuilder redirect = new StringBuilder("redirect:/admin/saccos/")
            .append(UriUtils.encode(saccoId, StandardCharsets.UTF_8))
            .append("?section=")
            .append(UriUtils.encode(normalizedSection, StandardCharsets.UTF_8));
        if (stationId != null && !stationId.isBlank()) {
            redirect.append("&stationId=").append(UriUtils.encode(stationId.trim(), StandardCharsets.UTF_8));
        }
        return redirect.toString();
    }

    @GetMapping("/saccos/minor-admins")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'USER_ACCESS_VIEW')")
    public String minorAdmins(Model model) {
        List<SaccoRegistryService.RegisteredSaccoView> registeredSaccos = saccoRegistryService.listRegisteredSaccosFresh();
        model.addAttribute("registeredSaccos", sortInstitutions(registeredSaccos));
        model.addAttribute("registeredSaccoNamesById", registeredSaccoNamesById(registeredSaccos));
        var names=registeredSaccoNamesById(registeredSaccos);
        var text=java.util.Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER);
        model.addAttribute("minorAdmins",com.sacco.mvp.support.ResourceTableSort.rows("admin-minor-admins-1",adminService.minorAdmins(),
            Map.<String,java.util.Comparator<AdminService.MinorAdminAccessView>>of(
                "name",java.util.Comparator.comparing(AdminService.MinorAdminAccessView::getFullName,text),
                "email",java.util.Comparator.comparing(AdminService.MinorAdminAccessView::getEmail,text),
                "phone",java.util.Comparator.comparing(AdminService.MinorAdminAccessView::getPhone,text),
                "institution",java.util.Comparator.comparing((AdminService.MinorAdminAccessView row)->names.getOrDefault(row.getSaccoId(),row.getSaccoId()),text),
                "branch",java.util.Comparator.comparing(AdminService.MinorAdminAccessView::getStationId,text),
                "activation",java.util.Comparator.comparing(AdminService.MinorAdminAccessView::getInvitationState,text)
            ),java.util.Comparator.comparing(AdminService.MinorAdminAccessView::getAccountId)));
        model.addAttribute("registrationForm", new MinorAdminRegistrationForm());
        model.addAttribute("superAdmin", true);
        return "admin/minor-admins";
    }

    @GetMapping("/saccos/minor-admins/new")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'USER_ACCESS_CREATE', 'USER_ACCESS_VIEW')")
    public String newMinorAdmin(Model model) {
        model.addAttribute("registeredSaccos", sortInstitutions(saccoRegistryService.listRegisteredSaccosFresh()));
        if (!model.containsAttribute("registrationForm")) model.addAttribute("registrationForm", new MinorAdminRegistrationForm());
        model.addAttribute("superAdmin", true);
        model.addAttribute("createMode", true);
        return "admin/minor-admins";
    }

    @GetMapping("/saccos/minor-admins/change")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'USER_ACCESS_VIEW', 'USER_ACCESS_CREATE', 'USER_ACCESS_UPDATE')")
    public String changeMinorAdminForm(Model model) {
        model.addAttribute("changeAdmin", true);
        return newMinorAdmin(model);
    }

    @PostMapping("/saccos")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'SACCO_REGISTRY_CREATE')")
    public String registerSacco(@RequestParam String saccoName,
                                @RequestParam String stationIds,
                                @RequestParam(name = "logoFile", required = false) MultipartFile logoFile,
                                @AuthenticationPrincipal AppUserPrincipal principal,
                                RedirectAttributes ra) {
        try {
            var sacco = saccoRegistryService.registerSacco(saccoName, stationIds, logoFile);
            ra.addFlashAttribute("message", messages.getMessage("admin.create.institutionSaved", new Object[]{sacco.getSaccoId()}, org.springframework.context.i18n.LocaleContextHolder.getLocale()));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
            ra.addFlashAttribute("saccoNameDraft", saccoName);
            ra.addFlashAttribute("stationIdsDraft", stationIds);
            return "redirect:/admin/saccos/new";
        }
        return "redirect:/admin/saccos/registry";
    }

    @PostMapping("/saccos/minor-admins")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'USER_ACCESS_CREATE') and @access.requireAdminArea(principal)")
    public String registerMinorAdmin(@AuthenticationPrincipal AppUserPrincipal principal,
                                     @ModelAttribute MinorAdminRegistrationForm registrationForm,
                                     RedirectAttributes ra) {
        try {
            var createdAdmin = adminService.registerMinorAdmin(
                principal.getMemberId(),
                registrationForm.getSaccoId(),
                registrationForm.getStationId(),
                registrationForm.getFullName(),
                registrationForm.getEmail(),
                registrationForm.getPhone()
            );
            ra.addFlashAttribute("createdMinorAdminStaffNumber", createdAdmin.getStaffNo());
            if (createdAdmin.isMemberAccess()) {
                ra.addFlashAttribute("message", "SACCOS Admin access assigned to the existing LMS member account with Staff Number " + createdAdmin.getStaffNo() + ".");
            } else {
                ra.addFlashAttribute("message", "SACCOS Admin invited with Staff Number " + createdAdmin.getStaffNo() + ". A password setup link has been emailed to them.");
            }
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
            ra.addFlashAttribute("registrationForm", registrationForm);
            return "redirect:/admin/saccos/minor-admins/new";
        }
        return "redirect:/admin/saccos/minor-admins";
    }

    @PostMapping("/saccos/minor-admins/change")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'USER_ACCESS_UPDATE', 'USER_ACCESS_CREATE') and @access.requireAdminArea(principal)")
    public String changeMinorAdmin(@AuthenticationPrincipal AppUserPrincipal principal,
                                   @ModelAttribute MinorAdminRegistrationForm registrationForm,
                                   RedirectAttributes ra) {
        try {
            var createdAdmin = adminService.changeMinorAdmin(
                principal.getMemberId(),
                registrationForm.getSaccoId(),
                registrationForm.getStationId(),
                registrationForm.getFullName(),
                registrationForm.getEmail(),
                registrationForm.getPhone()
            );
            ra.addFlashAttribute("createdMinorAdminStaffNumber", createdAdmin.getStaffNo());
            if (createdAdmin.isMemberAccess()) {
                ra.addFlashAttribute("message", "SACCOS Admin changed. Access assigned to the existing LMS member account with Staff Number " + createdAdmin.getStaffNo() + ".");
            } else {
                ra.addFlashAttribute("message", "SACCOS Admin changed. The new admin has been invited with Staff Number " + createdAdmin.getStaffNo() + ".");
            }
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
            ra.addFlashAttribute("registrationForm", registrationForm);
            return "redirect:/admin/saccos/minor-admins/change";
        }
        return "redirect:/admin/saccos/minor-admins";
    }

    @PostMapping("/saccos/minor-admins/{accountId}")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'USER_ACCESS_UPDATE') and @access.requireAdminArea(principal)")
    public String updateMinorAdmin(@AuthenticationPrincipal AppUserPrincipal principal,
                                   @PathVariable UUID accountId,
                                   @RequestParam String saccoId,
                                   @RequestParam String stationId,
                                   @RequestParam String fullName,
                                   @RequestParam String email,
                                   @RequestParam(required = false) String phone,
                                   RedirectAttributes ra) {
        try {
            adminService.updateMinorAdmin(
                principal.getMemberId(),
                accountId,
                saccoId,
                stationId,
                fullName,
                email,
                phone
            );
            ra.addFlashAttribute("message", "SACCOS Admin details updated.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/saccos/minor-admins";
    }

    @PostMapping("/saccos/minor-admins/{accountId}/resend-invite")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'USER_ACCESS_UPDATE') and @access.requireAdminArea(principal)")
    public String resendMinorAdminInvite(@AuthenticationPrincipal AppUserPrincipal principal,
                                         @PathVariable UUID accountId,
                                         RedirectAttributes ra) {
        try {
            adminService.resendMinorAdminInvitation(principal.getMemberId(), accountId);
            ra.addFlashAttribute("message", "A new activation link has been emailed.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/saccos/minor-admins";
    }

    @PostMapping("/saccos/minor-admins/{accountId}/revoke-invite")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'USER_ACCESS_UPDATE') and @access.requireAdminArea(principal)")
    public String revokeMinorAdminInvite(@AuthenticationPrincipal AppUserPrincipal principal,
                                         @PathVariable UUID accountId,
                                         RedirectAttributes ra) {
        try {
            adminService.revokeMinorAdminInvitation(principal.getMemberId(), accountId);
            ra.addFlashAttribute("message", "Invitation revoked. Account marked inactive.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/saccos/minor-admins";
    }

    @PostMapping("/saccos/minor-admins/{accountId}/deactivate")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'USER_ACCESS_UPDATE') and @access.requireAdminArea(principal)")
    public String deactivateMinorAdmin(@AuthenticationPrincipal AppUserPrincipal principal,
                                       @PathVariable UUID accountId,
                                       RedirectAttributes ra) {
        try {
            adminService.deactivateMinorAdmin(principal.getMemberId(), accountId);
            ra.addFlashAttribute("message", "SACCOS Admin deactivated.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/saccos/minor-admins";
    }

    @PostMapping("/saccos/minor-admins/{accountId}/reinvite")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'USER_ACCESS_UPDATE') and @access.requireAdminArea(principal)")
    public String reinviteMinorAdmin(@AuthenticationPrincipal AppUserPrincipal principal,
                                     @PathVariable UUID accountId,
                                     RedirectAttributes ra) {
        try {
            adminService.reinviteMinorAdmin(principal.getMemberId(), accountId);
            ra.addFlashAttribute("message", "A fresh activation link has been emailed.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/saccos/minor-admins";
    }

    @PostMapping("/saccos/minor-admins/{accountId}/delete")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'USER_ACCESS_DELETE') and @access.requireAdminArea(principal)")
    public String deleteMinorAdmin(@PathVariable UUID accountId,
                                   @RequestParam String confirmation,
                                   RedirectAttributes ra) {
        try {
            saccoDataDeletionService.deleteRevokedMinorAdmin(accountId, confirmation);
            ra.addFlashAttribute("message", "SACCOS Admin record deleted.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/saccos/minor-admins";
    }

    @PostMapping("/saccos/{saccoId}")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'SACCO_REGISTRY_UPDATE')")
    public String updateSacco(@PathVariable String saccoId,
                              @AuthenticationPrincipal AppUserPrincipal principal,
                              @RequestParam String saccoName,
                              @RequestParam String stationIds,
                              @RequestParam(name = "stationAddressIds", required = false) List<String> stationAddressIds,
                              @RequestParam(name = "stationAddressLocations", required = false) List<String> stationAddressLocations,
                              @RequestParam(name = "logoFile", required = false) MultipartFile logoFile,
                              RedirectAttributes ra) {
        try {
            if (principal != null && principal.isPlatformIdentity()) {
                saccoRegistryService.updateSacco(
                    saccoId,
                    saccoName,
                    stationIds,
                    stationAddressLocationMap(stationAddressIds, stationAddressLocations),
                    logoFile
                );
                ra.addFlashAttribute("message", "SACCO registration updated.");
            } else {
                throw new IllegalStateException("Only Super Admins can manage SACCO stations.");
            }
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
            return principal != null && principal.isPlatformIdentity()
                ? "redirect:/admin/saccos/registry"
                : "redirect:/admin/saccos";
        }
        return principal != null && principal.isPlatformIdentity()
            ? "redirect:/admin/saccos/registry"
            : "redirect:/admin/saccos";
    }

    @PostMapping("/saccos/{saccoId}/logo")
    @PreAuthorize("@authz.workspaceAdminOnly(principal) and @access.requirePermissions(principal, 'WORKSPACE_SETTINGS_UPDATE')")
    public String updateWorkspaceSaccoLogo(@PathVariable String saccoId,
                                           @AuthenticationPrincipal AppUserPrincipal principal,
                                           @RequestParam(name = "logoFile", required = false) MultipartFile logoFile,
                                           RedirectAttributes ra) {
        try {
            String currentSaccoId = adminScopeService.currentSaccoId(principal);
            if (currentSaccoId == null || !currentSaccoId.equalsIgnoreCase(saccoId == null ? "" : saccoId.trim())) {
                throw new IllegalStateException("You can only update the logo for your SACCO workspace.");
            }
            saccoRegistryService.updateLogoOnly(currentSaccoId, logoFile, principal.getMemberId());
            ra.addFlashAttribute("message", "SACCO logo updated.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/saccos";
    }

    @PostMapping("/saccos/{saccoId}/logo/delete")
    @PreAuthorize("(@authz.platformAdminIdentity(principal) or @authz.workspaceAdminOnly(principal)) and @access.requirePermissions(principal, 'WORKSPACE_SETTINGS_UPDATE')")
    public String deleteWorkspaceSaccoLogo(@PathVariable String saccoId,
                                           @AuthenticationPrincipal AppUserPrincipal principal,
                                           RedirectAttributes ra) {
        boolean superAdmin = principal != null && principal.isPlatformIdentity();
        try {
            String targetSaccoId = saccoId == null ? "" : saccoId.trim();
            if (!superAdmin) {
                String currentSaccoId = adminScopeService.currentSaccoId(principal);
                if (currentSaccoId == null || !currentSaccoId.equalsIgnoreCase(targetSaccoId)) {
                    throw new IllegalStateException("You can only remove the logo for your SACCO workspace.");
                }
                targetSaccoId = currentSaccoId;
            }
            saccoRegistryService.removeLogoOnly(targetSaccoId, principal == null ? null : principal.getMemberId());
            ra.addFlashAttribute("message", "SACCO logo removed.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return superAdmin ? "redirect:/admin/saccos/registry" : "redirect:/admin/saccos";
    }

    @PostMapping("/saccos/{saccoId}/delete")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'SACCO_REGISTRY_DELETE')")
    public String deleteSacco(@PathVariable String saccoId,
                              @RequestParam String confirmation,
                              RedirectAttributes ra) {
        try {
            saccoDataDeletionService.deleteSacco(saccoId, confirmation);
            ra.addFlashAttribute("message", "SACCO and all related data deleted.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/saccos/registry";
    }

    @PostMapping("/saccos/{saccoId}/access/suspend")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'SACCO_REGISTRY_UPDATE')")
    public String suspendStationAccess(@PathVariable String saccoId,
                                       @AuthenticationPrincipal AppUserPrincipal principal,
                                       @RequestParam String stationId,
                                       @RequestParam String reason,
                                       @RequestParam(required = false) LocalDate paymentDueDate,
                                       RedirectAttributes ra) {
        try {
            adminService.suspendStationAccess(saccoId, stationId, principal.getMemberId(), reason, paymentDueDate);
            ra.addFlashAttribute("message", "Station access suspended.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return stationAccessRedirect(saccoId, stationId);
    }

    @PostMapping("/saccos/{saccoId}/access/restore")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'SACCO_REGISTRY_UPDATE')")
    public String restoreStationAccess(@PathVariable String saccoId,
                                      @AuthenticationPrincipal AppUserPrincipal principal,
                                      @RequestParam String stationId,
                                      RedirectAttributes ra) {
        try {
            adminService.restoreStationAccess(saccoId, stationId, principal.getMemberId());
            ra.addFlashAttribute("message", "Station access restored.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
        }
        return stationAccessRedirect(saccoId, stationId);
    }

    @PostMapping("/saccos/{saccoId}/stations")
    @PreAuthorize("@authz.platformAdminIdentity(principal) and @access.requirePermissions(principal, 'SACCO_REGISTRY_UPDATE')")
    public String addStation(@PathVariable String saccoId,
                             @AuthenticationPrincipal AppUserPrincipal principal,
                             @RequestParam String stationId,
                             @RequestParam String addressLocation,
                             RedirectAttributes ra) {
        try {
            saccoRegistryService.addStation(saccoId, stationId, addressLocation);
            ra.addFlashAttribute("message", "Station added.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            ra.addFlashAttribute("error", ex.getMessage());
            return principal != null && principal.isPlatformIdentity()
                ? "redirect:/admin/saccos/registry"
                : "redirect:/admin/saccos";
        }
        return principal != null && principal.isPlatformIdentity()
            ? "redirect:/admin/saccos/registry"
            : "redirect:/admin/saccos";
    }

    private Map<String, String> stationAddressLocationMap(List<String> stationAddressIds, List<String> stationAddressLocations) {
        Map<String, String> addressLocations = new LinkedHashMap<>();
        if (stationAddressIds == null || stationAddressLocations == null) {
            return addressLocations;
        }
        int count = Math.min(stationAddressIds.size(), stationAddressLocations.size());
        for (int i = 0; i < count; i++) {
            String stationId = normalizeTextParam(stationAddressIds.get(i));
            if (!stationId.isBlank()) {
                addressLocations.put(stationId, stationAddressLocations.get(i));
            }
        }
        return addressLocations;
    }

    private String stationAccessRedirect(String saccoId, String stationId) {
        StringBuilder redirect = new StringBuilder("redirect:/admin/saccos/")
            .append(UriUtils.encode(saccoId, StandardCharsets.UTF_8))
            .append("?section=overview");
        String normalizedStationId = normalizeTextParam(stationId);
        if (!normalizedStationId.isBlank()) {
            redirect.append("&stationId=").append(UriUtils.encode(normalizedStationId, StandardCharsets.UTF_8));
        }
        return redirect.toString();
    }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
    public String handleError(RuntimeException ex,
                              HttpServletRequest request,
                              RedirectAttributes ra) {
        ra.addFlashAttribute("error", ex.getMessage());
        return "redirect:" + resolveAdminReturnPath(request);
    }

    private String normalizeDateParam(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private String normalizeTextParam(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private String firstNonBlank(String primary, String fallback) {
        String normalizedPrimary = normalizeTextParam(primary);
        return normalizedPrimary.isBlank() ? normalizeTextParam(fallback) : normalizedPrimary;
    }

    private int normalizePageSize(int size) {
        if (size <= 0) {
            return 50;
        }
        return Math.min(size, 100);
    }

    private int normalizePage(int page) {
        return Math.max(page, 0);
    }

    private void populateOutboxFilterModel(Model model,
                                           String dateFrom,
                                           String dateTo,
                                           String loanApplicationId,
                                           Page<com.sacco.mvp.domain.OutboxEvent> eventsPage) {
        populateOutboxFilterModel(model, dateFrom, dateTo, loanApplicationId, "", "", false, eventsPage);
    }

    private void populateOutboxFilterModel(Model model,
                                           String dateFrom,
                                           String dateTo,
                                           String loanApplicationId,
                                           String saccoId,
                                           String stationId,
                                           boolean superAdmin,
                                           Page<com.sacco.mvp.domain.OutboxEvent> eventsPage) {
        List<com.sacco.mvp.domain.OutboxEvent> events = eventsPage.getContent();
        model.addAttribute("events", events);
        model.addAttribute("outboxActorPrefixes", adminService.outboxActorPrefixes(events));
        model.addAttribute("outboxActorNames", adminService.outboxActorNames(events));
        model.addAttribute("eventsPage", eventsPage);
        model.addAttribute("selectedDateFrom", normalizeDateParam(dateFrom));
        model.addAttribute("selectedDateTo", normalizeDateParam(dateTo));
        model.addAttribute("selectedLoanApplicationId", normalizeTextParam(loanApplicationId));
        addAdminScopeFilters(model, saccoId, stationId, superAdmin);
        model.addAttribute("outboxPaginationQuery", buildOutboxPaginationQuery(dateFrom, dateTo, loanApplicationId, saccoId, stationId, eventsPage.getSize()));
        model.addAttribute("selectedPageSize", eventsPage.getSize());
    }

    private void populateEventsFilterModel(Model model,
                                           String dateFrom,
                                           String dateTo,
                                           String actorId,
                                           Page<com.sacco.mvp.domain.AuditLog> entriesPage) {
        populateEventsFilterModel(model, dateFrom, dateTo, actorId, "", "", false, entriesPage);
    }

    private void populateEventsFilterModel(Model model,
                                           String dateFrom,
                                           String dateTo,
                                           String actorId,
                                           String saccoId,
                                           String stationId,
                                           boolean superAdmin,
                                           Page<com.sacco.mvp.domain.AuditLog> entriesPage) {
        List<com.sacco.mvp.domain.AuditLog> entries = entriesPage.getContent();
        model.addAttribute("entries", entries);
        model.addAttribute("actorNamesById", adminService.actorNamesForEvents(entries));
        model.addAttribute("entriesPage", entriesPage);
        model.addAttribute("selectedDateFrom", normalizeDateParam(dateFrom));
        model.addAttribute("selectedDateTo", normalizeDateParam(dateTo));
        model.addAttribute("selectedActorId", normalizeTextParam(actorId));
        addAdminScopeFilters(model, saccoId, stationId, superAdmin);
        model.addAttribute("eventsPaginationQuery", buildEventsPaginationQuery(dateFrom, dateTo, actorId, saccoId, stationId, entriesPage.getSize()));
        model.addAttribute("selectedPageSize", entriesPage.getSize());
    }

    private void addAdminScopeFilters(Model model, String saccoId, String stationId, boolean superAdmin) {
        String selectedSaccoId = normalizeTextParam(saccoId);
        String selectedStationId = normalizeTextParam(stationId);
        java.util.List<SaccoRegistryService.RegisteredSaccoView> saccos = superAdmin
            ? saccoRegistryService.listRegisteredSaccos()
            : java.util.List.of();
        java.util.List<String> stationOptions = saccos.stream()
            .filter(sacco -> selectedSaccoId.equals(sacco.saccoId()))
            .findFirst()
            .map(SaccoRegistryService.RegisteredSaccoView::stationIds)
            .orElse(java.util.List.of());
        model.addAttribute("superAdminScopeFilters", superAdmin);
        model.addAttribute("registeredSaccos", saccos);
        model.addAttribute("registeredSaccoNamesById", registeredSaccoNamesById(saccos));
        model.addAttribute("selectedSaccoId", selectedSaccoId);
        model.addAttribute("selectedStationId", selectedStationId);
        model.addAttribute("selectedStationOptions", stationOptions);
    }

    private void populateLoanSmsUsageFilters(Model model, SmsUsageManagementService.LoanSmsUsageCriteria criteria) {
        var selectedApplicants = smsUsageManagementService.selectedLoanUsageApplicants(criteria);
        model.addAttribute("loanStatuses", smsUsageManagementService.loanStatusOptions());
        model.addAttribute("selectedLoanFromDate", criteria.fromDate() == null ? "" : criteria.fromDate().toString());
        model.addAttribute("selectedLoanToDate", criteria.toDate() == null ? "" : criteria.toDate().toString());
        model.addAttribute("selectedLoanStatus", criteria.loanStatus() == null ? "" : criteria.loanStatus().name());
        model.addAttribute("selectedApplicantIds", selectedApplicants.stream().map(SmsUsageManagementService.ApplicantFilterOption::id).toList());
        model.addAttribute("selectedApplicantFilters", selectedApplicants);
    }

    private SmsUsageScope normalizePlatformSmsUsageScope(String saccoId,
                                                         String stationId,
                                                         List<SaccoRegistryService.RegisteredSaccoView> registeredSaccos) {
        String selectedSaccoId = normalizeTextParam(saccoId);
        String selectedStationId = normalizeTextParam(stationId);
        if (selectedSaccoId.isBlank()) {
            return new SmsUsageScope("", "");
        }
        var selectedSacco = registeredSaccos.stream()
            .filter(sacco -> sacco.saccoId().equals(selectedSaccoId))
            .findFirst()
            .orElse(null);
        if (selectedSacco == null) {
            return new SmsUsageScope("", "");
        }
        if (!selectedSacco.stationIds().contains(selectedStationId)) {
            return new SmsUsageScope(selectedSaccoId, "");
        }
        return new SmsUsageScope(selectedSaccoId, selectedStationId);
    }

    private record SmsUsageScope(String saccoId, String stationId) {
    }

    private Map<String, String> registeredSaccoNamesById(List<SaccoRegistryService.RegisteredSaccoView> saccos) {
        Map<String, String> namesById = new LinkedHashMap<>();
        if (saccos == null || saccos.isEmpty()) {
            return namesById;
        }
        for (SaccoRegistryService.RegisteredSaccoView sacco : saccos) {
            if (sacco == null || sacco.saccoId() == null || sacco.saccoName() == null || sacco.saccoName().isBlank()) {
                continue;
            }
            namesById.put(sacco.saccoId(), sacco.saccoName());
        }
        return namesById;
    }

    private String resolveFilterErrorMessage(RuntimeException ex, String fallback) {
        if (ex instanceof DataAccessException) {
            return fallback;
        }
        String message = ex.getMessage();
        if (message == null || message.isBlank()) {
            return fallback;
        }
        return message;
    }

    private Map<String, String> validateDateRangeInputs(String dateFrom, String dateTo) {
        Map<String, String> errors = new LinkedHashMap<>();
        LocalDate from = parseFilterDate(dateFrom, "dateFromError", "Enter a valid Filter From date.", errors);
        LocalDate to = parseFilterDate(dateTo, "dateToError", "Enter a valid Filter To date.", errors);
        if (from != null && to != null && from.isAfter(to)) {
            errors.put("dateToError", "Filter To cannot be earlier than Filter From.");
        }
        return errors;
    }

    private LocalDate parseFilterDate(String raw, String key, String message, Map<String, String> errors) {
        String normalized = normalizeDateParam(raw);
        if (normalized.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(normalized);
        } catch (DateTimeParseException ex) {
            errors.put(key, message);
            return null;
        }
    }

    private void applyDateErrors(Model model, Map<String, String> dateErrors) {
        model.addAttribute("dateFromError", dateErrors.get("dateFromError"));
        model.addAttribute("dateToError", dateErrors.get("dateToError"));
    }

    private String buildOutboxPaginationQuery(String dateFrom, String dateTo, String loanApplicationId, int size) {
        return buildOutboxPaginationQuery(dateFrom, dateTo, loanApplicationId, null, null, size);
    }

    private String buildOutboxPaginationQuery(String dateFrom, String dateTo, String loanApplicationId, String saccoId, String stationId, int size) {
        StringBuilder query = new StringBuilder("&size=").append(size);
        if (dateFrom != null && !dateFrom.isBlank()) {
            query.append("&dateFrom=").append(UriUtils.encode(dateFrom.trim(), StandardCharsets.UTF_8));
        }
        if (dateTo != null && !dateTo.isBlank()) {
            query.append("&dateTo=").append(UriUtils.encode(dateTo.trim(), StandardCharsets.UTF_8));
        }
        if (loanApplicationId != null && !loanApplicationId.isBlank()) {
            query.append("&loanApplicationId=").append(UriUtils.encode(loanApplicationId.trim(), StandardCharsets.UTF_8));
        }
        if (saccoId != null && !saccoId.isBlank()) {
            query.append("&saccoId=").append(UriUtils.encode(saccoId.trim(), StandardCharsets.UTF_8));
        }
        if (stationId != null && !stationId.isBlank()) {
            query.append("&stationId=").append(UriUtils.encode(stationId.trim(), StandardCharsets.UTF_8));
        }
        return query.toString();
    }

    private String buildEventsPaginationQuery(String dateFrom, String dateTo, String actorId, int size) {
        return buildEventsPaginationQuery(dateFrom, dateTo, actorId, null, null, size);
    }

    private String buildEventsPaginationQuery(String dateFrom, String dateTo, String actorId, String saccoId, String stationId, int size) {
        StringBuilder query = new StringBuilder("&size=").append(size);
        if (dateFrom != null && !dateFrom.isBlank()) {
            query.append("&dateFrom=").append(UriUtils.encode(dateFrom.trim(), StandardCharsets.UTF_8));
        }
        if (dateTo != null && !dateTo.isBlank()) {
            query.append("&dateTo=").append(UriUtils.encode(dateTo.trim(), StandardCharsets.UTF_8));
        }
        if (actorId != null && !actorId.isBlank()) {
            query.append("&actorId=").append(UriUtils.encode(actorId.trim(), StandardCharsets.UTF_8));
        }
        if (saccoId != null && !saccoId.isBlank()) {
            query.append("&saccoId=").append(UriUtils.encode(saccoId.trim(), StandardCharsets.UTF_8));
        }
        if (stationId != null && !stationId.isBlank()) {
            query.append("&stationId=").append(UriUtils.encode(stationId.trim(), StandardCharsets.UTF_8));
        }
        return query.toString();
    }

    private String buildUsersPaginationQuery(String queryText, String searchBy, int size) {
        StringBuilder query = new StringBuilder("&size=").append(size);
        String normalizedSearchBy = normalizeUsersSearchBy(searchBy);
        query.append("&searchBy=").append(UriUtils.encode(normalizedSearchBy, StandardCharsets.UTF_8));
        if (queryText != null && !queryText.isBlank()) {
            query.append("&query=").append(UriUtils.encode(queryText.trim(), StandardCharsets.UTF_8));
        }
        return query.toString();
    }

    private List<Position> staffPositionsFor(AppUserPrincipal principal) {
        return principal != null && principal.isPlatformIdentity()
            ? Position.staffAssignableRoles()
            : Position.staffAssignableRoles().stream().filter(position -> position != Position.ADMIN).toList();
    }

    private String roleDefaultClaimsJson(List<Position> staffPositions) {
        StringBuilder json = new StringBuilder("{");
        boolean firstRole = true;
        for (Position position : staffPositions == null ? List.<Position>of() : staffPositions) {
            if (!firstRole) {
                json.append(',');
            }
            firstRole = false;
            json.append('"').append(position.name()).append('"').append(':')
                .append(claimsJson(UserClaim.defaultClaims(List.of(position), false)));
        }
        return json.append('}').toString();
    }

    private String claimsJson(Collection<UserClaim> claims) {
        StringBuilder json = new StringBuilder("[");
        boolean firstClaim = true;
        for (UserClaim claim : claims == null ? List.<UserClaim>of() : claims) {
            if (!firstClaim) {
                json.append(',');
            }
            firstClaim = false;
            json.append('"').append(claim.name()).append('"');
        }
        return json.append(']').toString();
    }

    private String buildSaccoMembersPaginationQuery(String stationId, String memberQuery, int size) {
        StringBuilder query = new StringBuilder("&section=members&memberSize=").append(size);
        if (stationId != null && !stationId.isBlank()) {
            query.append("&stationId=").append(UriUtils.encode(stationId.trim(), StandardCharsets.UTF_8));
        }
        if (memberQuery != null && !memberQuery.isBlank()) {
            query.append("&memberQuery=").append(UriUtils.encode(memberQuery.trim(), StandardCharsets.UTF_8));
        }
        return query.toString();
    }

    private String normalizeUsersSearchBy(String searchBy) {
        return "name".equalsIgnoreCase(searchBy == null ? "" : searchBy.trim()) ? "name" : "userId";
    }

    private BigDecimal percentToRatio(BigDecimal percent) {
        return percent.divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP);
    }

    private String resolveAdminReturnPath(HttpServletRequest request) {
        String referer = request.getHeader("Referer");
        if (referer == null || referer.isBlank()) {
            return "/admin/dashboard";
        }
        try {
            URI uri = URI.create(referer);
            String path = uri.getPath();
            if (path == null || !path.startsWith("/admin")) {
                return "/admin/dashboard";
            }
            String query = uri.getRawQuery();
            return query == null || query.isBlank() ? path : path + "?" + query;
        } catch (IllegalArgumentException ignored) {
            return "/admin/dashboard";
        }
    }

    private List<SaccoRegistryService.RegisteredSaccoView> sortInstitutions(List<SaccoRegistryService.RegisteredSaccoView> records) {
        var columns=Map.<String,java.util.Comparator<SaccoRegistryService.RegisteredSaccoView>>of(
            "logo",java.util.Comparator.comparing(SaccoRegistryService.RegisteredSaccoView::isHasLogo),
            "id",java.util.Comparator.comparing(SaccoRegistryService.RegisteredSaccoView::getSaccoId),
            "name",java.util.Comparator.comparing(SaccoRegistryService.RegisteredSaccoView::getSaccoName,String.CASE_INSENSITIVE_ORDER),
            "status",java.util.Comparator.comparing(SaccoRegistryService.RegisteredSaccoView::getAccessStatusLabel),
            "branches",java.util.Comparator.comparing(SaccoRegistryService.RegisteredSaccoView::getStationListLabel),
            "topup",java.util.Comparator.comparing(SaccoRegistryService.RegisteredSaccoView::isLoanTopUpEnabled));
        for(String table:List.of("admin-sacco-registry-1","admin-platform-settings-1"))
            records=com.sacco.mvp.support.ResourceTableSort.rows(table,records,columns,java.util.Comparator.comparing(SaccoRegistryService.RegisteredSaccoView::getSaccoId));
        return records;
    }
}
