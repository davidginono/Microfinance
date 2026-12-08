package com.sacco.mvp.web;

import com.sacco.mvp.accounting.approval.controller.VoucherWorkflowController;
import com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.*;
import com.sacco.mvp.accounting.approval.service.VoucherWorkflowService;
import com.sacco.mvp.accounting.dto.VoucherDtos.Account;
import com.sacco.mvp.accounting.dto.VoucherDtos.Client;
import com.sacco.mvp.accounting.dto.VoucherDtos.EntryForm;
import com.sacco.mvp.accounting.dto.VoucherDtos.Filter;
import com.sacco.mvp.accounting.dto.VoucherDtos.Form;
import com.sacco.mvp.accounting.dto.VoucherDtos.ReviewLines;
import com.sacco.mvp.accounting.dto.VoucherDtos.Type;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.security.AuthzService;
import com.sacco.mvp.service.AccessControlService;
import com.sacco.mvp.web.view.CurrentUserView;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import org.apache.catalina.startup.Tomcat;
import org.apache.jasper.servlet.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.expression.DefaultHttpSecurityExpressionHandler;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.context.support.GenericWebApplicationContext;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class VoucherApprovalRenderingTest {
    @TempDir Path temporary;

    @Test void scopedStaffCanReadRulesAndReviewCurrentAndHistoricalGroupsInBothLanguages() throws Exception {
        var admin = actor(Position.ICT_MANAGER, UserClaim.VOUCHER_RULE_VIEW);
        var maker = actor(Position.ACCOUNTS_CLERK, UserClaim.ACCOUNTING_JOURNALS_VIEW, UserClaim.ACCOUNTING_JOURNALS_CREATE,
            UserClaim.FINANCIAL_REPORTS_EXPORT);
        var reviewer = actor(Position.FINANCE_MANAGER, UserClaim.VOUCHER_WORKSPACE_VIEW,
            UserClaim.VOUCHER_APPROVAL_APPROVE, UserClaim.ACCOUNTING_JOURNALS_VIEW);
        var stages = List.of(new Stage("VOUCHER_APPROVAL_APPROVE", null, Position.FINANCE_MANAGER, 1),
            new Stage("VOUCHER_APPROVAL_APPROVE", null, Position.CHAIRPERSON, 1));
        var amount = new BigDecimal("2000000.00");
        var voucher = new Workflow(UUID.randomUUID(), "JV-TEST", Type.JOURNAL, "SINGLE", "", admin.getMemberId(),
            1, Approval.INITIATED, "VALIDATED", "NOT_POSTED", amount, amount,
            1, 0, 1, 1, stages, false, "", null, null, false, 2, "Rule 1");
        var approved = new Workflow(UUID.randomUUID(), "AW-TEST", Type.JOURNAL, "SINGLE", "", maker.getMemberId(),
            2, Approval.WORKFLOW_APPROVED, "VALIDATED", "NOT_POSTED", amount, amount,
            1, 1, 1, 1, stages, false, "", null, null, false, 2, "Rule 1");
        var bank = new Account(UUID.randomUUID(), "111001", "NMB", "BANK");
        var capital = new Account(UUID.randomUUID(), "311001", "Running Capital", "EQUITY");
        var income = new Account(UUID.randomUUID(), "411001", "Other Income", "INCOME");
        var clientRecord = new Client(UUID.randomUUID(), "C001", "Fixture Client");
        var form = new Form();
        form.setEffectiveDate(LocalDate.of(2026, 11, 30));
        form.setClientId(clientRecord.id());
        form.setDescription("Saved header narration");
        var row = form.getRows().getFirst();
        row.setDescription("Capital injection");
        row.setAmount(amount);
        row.setEntries(List.of(entry("DEBIT", bank, "2000000.00"), entry("CREDIT", capital, "1500000.25"),
            entry("CREDIT", income, "499999.75")));
        var item = new Item(UUID.randomUUID(), voucher.id(), 1, 1, form, List.of(), "validated-plan", null);
        var workflows = mock(VoucherWorkflowService.class);
        when(workflows.configuration(admin, Type.JOURNAL)).thenReturn(new Configuration(Type.JOURNAL, 0, false, false, false, List.of()));
        when(workflows.register(reviewer, null, "", "", "updated_desc", 0, 0, 30))
            .thenReturn(new Page(List.of(voucher), 0, 30, false, Map.of()));
        when(workflows.reviewActions(reviewer, List.of(voucher))).thenReturn(Map.of(voucher.id(), Set.of("APPROVE")));
        when(workflows.details(reviewer, voucher.id())).thenReturn(new Details(voucher, List.of(item), List.of(),
            Set.of("APPROVE", "REJECT"), Map.of(), true));
        when(workflows.details(maker, approved.id())).thenReturn(new Details(approved, List.of(), List.of(), Set.of("POST"), Map.of(), false));
        when(workflows.reviewLines(reviewer, Type.JOURNAL, form)).thenReturn(new ReviewLines(Map.of(
            "rows[0].entries[0].accountId", bank, "rows[0].entries[1].accountId", capital,
            "rows[0].entries[2].accountId", income), Map.of()));
        when(workflows.selectedClient(reviewer, voucher.id(), form)).thenReturn(clientRecord);
        var controller = new VoucherWorkflowController(workflows, null, null, null);

        var tomcat = new Tomcat();
        tomcat.setBaseDir(temporary.toString());
        tomcat.setPort(0);
        tomcat.getConnector().setProperty("address", "127.0.0.1");
        var context = tomcat.addContext("", Path.of("src/main/webapp").toAbsolutePath().toString());
        context.setParentClassLoader(getClass().getClassLoader());
        context.addServletContainerInitializer(new JasperInitializer(), null);
        var spring = new GenericWebApplicationContext();
        var messages = new ResourceBundleMessageSource();
        messages.setBasename("messages");
        messages.setDefaultEncoding("UTF-8");
        spring.getBeanFactory().registerSingleton("messageSource", messages);
        spring.getBeanFactory().registerSingleton("access", new AccessControlService());
        spring.getBeanFactory().registerSingleton("authz", mock(AuthzService.class));
        var expressions = new DefaultHttpSecurityExpressionHandler();
        expressions.setApplicationContext(spring);
        spring.getBeanFactory().registerSingleton("webSecurityExpressionHandler", new StaffNavigationRenderingTest.JspExpressions(expressions));
        context.addServletContainerInitializer((unused, servletContext) -> {
            spring.setServletContext(servletContext);
            spring.refresh();
            servletContext.setAttribute(WebApplicationContext.ROOT_WEB_APPLICATION_CONTEXT_ATTRIBUTE, spring);
        }, null);
        Tomcat.addServlet(context, "jsp", new JspServlet());
        context.addServletMappingDecoded("*.jsp", "jsp");
        Tomcat.addServlet(context, "approval", new HttpServlet() {
            @Override protected void doGet(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
                String path = request.getRequestURI();
                boolean rules = path.endsWith("/configuration");
                boolean makerRegister = path.endsWith("/maker-register");
                boolean makerDetails = path.endsWith("/" + approved.id());
                var actor = rules ? admin : makerRegister || makerDetails ? maker : reviewer;
                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null, actor.getAuthorities()));
                try {
                    var model = new ExtendedModelMap();
                    String view;
                    if (makerRegister) {
                        model.addAttribute("base", "/finance/vouchers/journals");
                        model.addAttribute("voucherType", "JOURNAL");
                        model.addAttribute("createClaim", "ACCOUNTING_JOURNALS_CREATE");
                        model.addAttribute("filter", new Filter("", null, null, "", "newest", 0));
                        var rowModel = new com.sacco.mvp.accounting.dto.VoucherDtos.RegisterRow(approved.id(), approved.number(),
                            form.getEffectiveDate(), "", "", 1, amount, "APPROVED_NOT_POSTED", true, true);
                        model.addAttribute("vouchers", new com.sacco.mvp.accounting.dto.VoucherDtos.Page(List.of(rowModel), 0, false));
                        view = "accounting/vouchers/register";
                    } else {
                        view = rules ? controller.configuration(actor, Type.JOURNAL, model) :
                            path.endsWith("/approval") ? controller.list(actor, null, "", "", 0, 30, "updated_desc", 0, model) :
                            path.contains("/vouchers/") ? controller.edit(actor, voucher.id(), item.id(), model) :
                            controller.details(actor, makerDetails ? approved.id() : voucher.id(), model);
                    }
                    model.forEach(request::setAttribute);
                    if (request.getParameter("sent") != null) request.setAttribute("successMessageCode", "approval.sentForApproval");
                    if (request.getParameter("approved") != null) request.setAttribute("successMessageCode", "approval.approvalRecorded");
                    request.setAttribute("currentMember", CurrentUserView.builder().fullName(actor.getFullName())
                        .position(actor.getPosition()).staffSession(true).build());
                    response.setLocale(request.getLocale());
                    request.getRequestDispatcher("/WEB-INF/jsp/" + view + ".jsp").forward(request, response);
                } finally {
                    SecurityContextHolder.clearContext();
                }
            }
        });
        context.addServletMappingDecoded("/finance/approval/*", "approval");
        try {
            tomcat.start();
            var client = HttpClient.newHttpClient();
            String base = "http://127.0.0.1:" + tomcat.getConnector().getLocalPort() + "/finance/approval";
            for (String language : List.of("en", "sw")) {
                var locale = Locale.forLanguageTag(language);
                String rules = get(client, base + "/configuration", language);
                for (var group : Position.staffAssignableRoles())
                    assertThat(rules).contains(messages.getMessage("userGroup." + group, null, locale));
                assertThat(rules).contains("<fieldset disabled>").doesNotContain("data-rule-add");
                String register = get(client, base, language);
                assertThat(register).contains("JV-TEST", "data-can-approve=\"true\"", "data-register-action=\"APPROVE\"", "value=\"JOURNAL\"")
                    .doesNotContain("value=\"PAYMENT\"", "value=\"RECEIPT\"", "data-register-action=\"REJECT\"");
                String details = get(client, base + "/" + voucher.id(), language);
                assertThat(details).contains("data-workflow-action=\"APPROVE\"", "data-workflow-action=\"REJECT\"",
                    messages.getMessage("userGroup.FINANCE_MANAGER", null, locale), messages.getMessage("admin.role.CHAIRPERSON", null, locale))
                    .doesNotContain(messages.getMessage("approval.sentForApproval", null, locale));
                assertThat(get(client, base + "/maker-register", language)).contains(approved.number(),
                    "data-selection-action=\"post\" disabled", "data-record-postable=\"true\"", "data-selection-action=\"pdf\"")
                    .doesNotContain("data-voucher-paper");
                String makerDetails = get(client, base + "/" + approved.id(), language);
                assertThat(makerDetails).contains("data-action-dialog")
                    .contains("<h1 class=\"erp-page-title\">" + approved.number() + "</h1>",
                        "aria-current=\"page\">" + approved.number() + "</span>")
                    .containsPattern("<nav class=\"erp-page-path\"><a href=\"/finance/vouchers/journals(?:;jsessionid=[^\"]+)?\"")
                    .doesNotContain("data-workflow-action=\"APPROVE\"", "data-workflow-action=\"REJECT\"");
                int makerFooter = makerDetails.indexOf("<footer class=\"accounting-actions approval-footer\"");
                assertThat(makerFooter).isGreaterThan(makerDetails.indexOf("class=\"approval-history\""));
                assertThat(makerDetails.substring(makerFooter, makerDetails.indexOf("</footer>", makerFooter)))
                    .contains("data-workflow-action=\"POST\"");
                assertThat(makerDetails.substring(0, makerFooter)).doesNotContain("data-workflow-action=");
                assertThat(details.substring(details.indexOf("<footer class=\"accounting-actions approval-footer\""),
                    details.indexOf("<dialog class=\"approval-dialog\"")))
                    .contains("data-workflow-action=\"APPROVE\"", "data-workflow-action=\"REJECT\"");
                assertThat(details.substring(0, details.indexOf("class=\"approval-history")))
                    .doesNotContain("data-workflow-action=\"APPROVE\"", "data-workflow-action=\"REJECT\"");

                String review = get(client, base + "/" + voucher.id() + "/vouchers/" + item.id(), language);
                String voucherTitle=messages.getMessage("voucher.title.JOURNAL", null, locale);
                assertThat(review).contains("<h1>" + voucherTitle + "</h1>", "aria-current=\"page\">" + voucherTitle + "</span>",
                    messages.getMessage("approval.voucherPosition", new Object[]{1, 1}, locale));
                assertThat(review).contains("id=\"field-clientId\" data-native-select=\"true\" disabled", "Fixture Client · C001",
                    "111001 NMB", "311001 Running Capital", "411001 Other Income", "1,500,000.25", "499,999.75",
                    messages.getMessage("voucher.print.totalDebit", null, locale),
                    messages.getMessage("voucher.print.totalCredit", null, locale))
                    .doesNotContain("Saved header narration", "name=\"description\"", "data-editor-lines", "data-line-add");
                assertThat(review.split("<tr data-review-posting", -1)).hasSize(4);
                assertThat(review.substring(review.indexOf("<dl class=\"approval-review-totals\">"))
                    .split("2,000,000\\.00", -1)).hasSize(3);
                assertThat(get(client, base + "/" + voucher.id() + "?sent=1", language)).contains(
                    "data-toast-message=\"" + messages.getMessage("approval.sentForApproval", null, locale) + "\"",
                    "data-toast-type=\"success\" data-toast-placement=\"workspace\"");
                assertThat(get(client, base + "/" + voucher.id() + "?approved=1", language)).contains(
                    "data-toast-message=\"" + messages.getMessage("approval.approvalRecorded", null, locale) + "\"",
                    "data-toast-type=\"success\" data-toast-placement=\"workspace\"");
            }
        } finally {
            tomcat.stop();
            tomcat.destroy();
            spring.close();
        }
    }

    private static EntryForm entry(String side, Account account, String amount) {
        var entry = new EntryForm();
        entry.setSide(side);
        entry.setAccountId(account.id());
        entry.setAmount(new BigDecimal(amount));
        return entry;
    }

    private static String get(HttpClient client, String url, String language) throws Exception {
        var response = client.send(HttpRequest.newBuilder(URI.create(url)).header("Accept-Language", language)
            .timeout(Duration.ofSeconds(90)).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s", url, response.body()).isEqualTo(200);
        return response.body();
    }

    private static AppUserPrincipal actor(Position group, UserClaim... claims) {
        var staff = Member.builder().id(UUID.randomUUID()).memberNo("TEST-" + group).fullName("Synthetic staff")
            .position(group).saccoId("I1").stationId("B1").staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build();
        return new AppUserPrincipal(staff, Set.of(claims));
    }
}
