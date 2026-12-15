package com.sacco.mvp.accounting.penalties;

import com.sacco.mvp.accounting.penalties.controller.PenaltyController;
import com.sacco.mvp.accounting.penalties.dto.Penalties.*;
import com.sacco.mvp.accounting.penalties.repository.PenaltyRepository;
import com.sacco.mvp.accounting.penalties.service.PenaltyReportDocument;
import com.sacco.mvp.accounting.penalties.service.PenaltyService;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.security.MissingPermissionException;
import com.sacco.mvp.service.ApplicationClock;
import com.sacco.mvp.service.AuditService;
import com.sacco.mvp.service.ReportExportLimiter;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static com.sacco.mvp.domain.UserClaim.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PenaltyReportTest {
    private static final String PATH = "/reports/financial/operations/penalty-stoppage";
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-11T12:00:00+03:00");
    private final PenaltyRepository records = mock(PenaltyRepository.class);
    private final AppUserPrincipal actor = mock(AppUserPrincipal.class);
    private final GeneralLedgerService access = mock(GeneralLedgerService.class);
    private MockMvc mvc;

    @BeforeEach void setup() {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(actor, ""));
        var clock = mock(ApplicationClock.class);
        when(clock.today()).thenReturn(NOW.toLocalDate());
        when(clock.now()).thenReturn(NOW);
        when(access.actorClaims(actor)).thenReturn(Set.of(FINANCIAL_REPORTS_VIEW, LOAN_REPORTS_VIEW, FINANCIAL_REPORTS_EXPORT));
        when(records.report(eq(actor), any(), anyBoolean(), isNull()))
            .thenReturn(new Report("Institution", "Branch", List.of(), 0, 0, 0, true));
        var messages = new ResourceBundleMessageSource();
        messages.setBasename("messages");
        messages.setDefaultEncoding("UTF-8");
        var service = new PenaltyService(records, null, null, access, clock, mock(AuditService.class));
        mvc = MockMvcBuilders.standaloneSetup(new PenaltyController(service,
            new PenaltyReportDocument(messages, new ReportExportLimiter(1))))
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void parametersOpenWithoutQueryingTheReport() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isOk())
            .andExpect(view().name("accounting/penalties/report-parameters"))
            .andExpect(model().attributeDoesNotExist("report"))
            .andExpect(result -> {
                var filter = (Filter) result.getModelAndView().getModel().get("filter");
                assertThat(filter.getThrough()).isEqualTo(NOW.toLocalDate());
                assertThat(filter.getFrom()).isEqualTo(LocalDate.of(2026, 12, 1));
                assertThat(filter.getCutoff()).isNull();
            });
        verifyNoInteractions(records);
    }

    @Test void previewPagingAndOutputsUseTheSameFiltersAndCutoff() throws Exception {
        var generated = mvc.perform(get(PATH).param("run", "true").param("from", "2026-12-01")
                .param("through", "2026-12-10").param("client", "A&B").param("product", "P+1")
                .param("staff", "J. Doe").param("state", "STOPPED"))
            .andExpect(view().name("accounting/penalties/report-preview"))
            .andExpect(model().attributeExists("report")).andReturn().getModelAndView().getModel();
        String snapshot = generated.get("snapshotQuery").toString();
        assertThat(snapshot).contains("from=2026-12-01", "through=2026-12-10", "client=A%26B",
            "product=P%2B1", "staff=J.%20Doe", "state=STOPPED", "cutoff=");
        assertThat(URLDecoder.decode(snapshot, StandardCharsets.UTF_8)).contains(NOW.toString());
        String parameters = generated.get("parametersQuery").toString();
        assertThat(parameters).contains("client=A%26B", "state=STOPPED").doesNotContain("cutoff=", "run=", "page=");
        mvc.perform(get(URI.create(PATH + snapshot + "&run=true&page=1")))
            .andExpect(view().name("accounting/penalties/report-preview"));
        byte[] pdf = mvc.perform(get(URI.create(PATH + "/pdf" + snapshot)).locale(Locale.ENGLISH))
            .andExpect(content().contentType("application/pdf"))
            .andExpect(header().string("Content-Disposition", "attachment; filename=penalty-stoppage.pdf"))
            .andReturn().getResponse().getContentAsByteArray();
        try (var file = Loader.loadPDF(pdf)) {
            assertThat(file.getNumberOfPages()).isEqualTo(1);
            assertThat(new PDFTextStripper().getText(file)).contains("Penalty Stoppage Report", "No matching report rows");
        }
        mvc.perform(get(URI.create(PATH + "/print" + snapshot)))
            .andExpect(view().name("accounting/penalties/report-print"))
            .andExpect(model().attribute("stoppageDocument", generated.get("stoppageDocument")));
        verify(records).report(eq(actor), argThat(f -> NOW.equals(f.getCutoff()) && f.getPage() == 1), eq(false), isNull());
        verify(records, times(2)).report(eq(actor), argThat(f -> NOW.equals(f.getCutoff())
            && "A&B".equals(f.getClient()) && "P+1".equals(f.getProduct()) && f.getState() == State.STOPPED), eq(true), isNull());
    }

    @Test void invalidDatesReturnToParameters() throws Exception {
        for (String from : List.of("bad-date", "2026-12-12")) {
            mvc.perform(get(PATH).param("run", "true").param("from", from).param("through", "2026-12-11").param("client", "C1"))
                .andExpect(status().isBadRequest()).andExpect(view().name("accounting/penalties/report-parameters"))
                .andExpect(model().attribute("problem", "penalty.error.filter")).andExpect(model().attributeDoesNotExist("report"));
        }
        mvc.perform(get(PATH).header("X-Workspace-Request", "1").param("run", "true")
                .param("from", "2026-12-12").param("through", "2026-12-11").param("client", "C1"))
            .andExpect(status().isOk()).andExpect(view().name("accounting/penalties/report-parameters"))
            .andExpect(model().attribute("problem", "penalty.error.filter"))
            .andExpect(result -> assertThat(((Filter) result.getModelAndView().getModel().get("filter")).getClient()).isEqualTo("C1"));
        verifyNoInteractions(records);
    }

    @Test void printAndPdfKeepAllAuditColumnsAndTheCompleteFilteredResult() throws Exception {
        var date = LocalDate.of(2026, 12, 5);
        var entries = IntStream.rangeClosed(1, 51).mapToObj(index -> new Stoppage(UUID.randomUUID(),
            "LN-" + index + "-END", "A&B Client", "Business Loan", date, "Staff One",
            "Reviewed payment evidence and documented the authorized reason for this stoppage. ".repeat(3),
            "REF-" + index, date.plusDays(2), "Staff Two", "Resumption was approved", "Staff Three", 2)).toList();
        when(records.report(eq(actor), any(), eq(true), isNull()))
            .thenReturn(new Report("Institution", "Branch", entries, 51, 51, 0, false));

        var printed = (PenaltyReportDocument.Document) mvc.perform(get(PATH + "/print").locale(Locale.ENGLISH))
            .andExpect(view().name("accounting/penalties/report-print"))
            .andReturn().getModelAndView().getModel().get("stoppageDocument");
        assertThat(printed.columns()).hasSize(12);
        assertThat(printed.rows()).hasSize(51);
        assertThat(printed.rows().getFirst().cells()).contains("A&B Client", "05/12/2026", "Staff One",
            "REF-1", "07/12/2026", "Staff Two", "Resumption was approved", "Staff Three", "2");

        byte[] bytes = mvc.perform(get(PATH + "/pdf").locale(Locale.ENGLISH)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsByteArray();
        try (var file = Loader.loadPDF(bytes)) {
            assertThat(file.getNumberOfPages()).isGreaterThan(1);
            assertThat(file.getPage(0).getMediaBox().getWidth()).isEqualTo(PDRectangle.A3.getHeight());
            String text = new PDFTextStripper().getText(file);
            assertThat(text).contains("LN-51-END", "Staff Three", "REF-51", "05/12/2026", "Recorded through");
            assertThat(text.split("Loan ID", -1)).hasSize(file.getNumberOfPages() + 1);
        }
    }

    @Test void revokedViewAndMissingExportPermissionsPreventQueries() {
        when(access.actorClaims(actor)).thenReturn(Set.of(FINANCIAL_REPORTS_VIEW));
        for (String target : List.of(PATH, PATH + "?run=true")) {
            assertThatThrownBy(() -> mvc.perform(get(target))).hasCauseInstanceOf(MissingPermissionException.class)
                .cause().isInstanceOfSatisfying(MissingPermissionException.class, e ->
                    assertThat(e.options()).containsExactly(List.of(LOAN_REPORTS_VIEW)));
        }
        assertThatThrownBy(() -> mvc.perform(get(PATH + "/pdf"))).hasCauseInstanceOf(MissingPermissionException.class)
            .cause().isInstanceOfSatisfying(MissingPermissionException.class, e ->
                assertThat(e.options()).containsExactly(List.of(LOAN_REPORTS_VIEW, FINANCIAL_REPORTS_EXPORT)));
        assertThatThrownBy(() -> mvc.perform(get(PATH + "/print"))).hasCauseInstanceOf(MissingPermissionException.class);
        verifyNoInteractions(records);
    }
}
