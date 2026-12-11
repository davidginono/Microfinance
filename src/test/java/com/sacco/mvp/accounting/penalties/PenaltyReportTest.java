package com.sacco.mvp.accounting.penalties;

import com.sacco.mvp.accounting.loans.service.LoanRecordingPdfService;
import com.sacco.mvp.accounting.penalties.controller.PenaltyController;
import com.sacco.mvp.accounting.penalties.dto.Penalties.*;
import com.sacco.mvp.accounting.penalties.repository.PenaltyRepository;
import com.sacco.mvp.accounting.penalties.service.PenaltyService;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.security.MissingPermissionException;
import com.sacco.mvp.service.ApplicationClock;
import com.sacco.mvp.service.AuditService;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;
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
    private final LoanRecordingPdfService pdf = mock(LoanRecordingPdfService.class);
    private MockMvc mvc;

    @BeforeEach void setup() {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(actor, ""));
        var clock = mock(ApplicationClock.class);
        when(clock.today()).thenReturn(NOW.toLocalDate());
        when(clock.now()).thenReturn(NOW);
        when(access.actorClaims(actor)).thenReturn(Set.of(FINANCIAL_REPORTS_VIEW, LOAN_REPORTS_VIEW, FINANCIAL_REPORTS_EXPORT));
        when(records.report(eq(actor), any(), anyBoolean(), isNull()))
            .thenReturn(new Report("Institution", "Branch", List.of(), 0, 0, 0, true));
        when(pdf.render(any())).thenReturn(new byte[]{1});
        var messages = new StaticMessageSource();
        messages.setUseCodeAsDefaultMessage(true);
        var service = new PenaltyService(records, null, null, access, clock, mock(AuditService.class));
        mvc = MockMvcBuilders.standaloneSetup(new PenaltyController(service, pdf, messages))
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
        mvc.perform(get(URI.create(PATH + "/pdf" + snapshot))).andExpect(content().contentType("application/pdf"))
            .andExpect(header().string("Content-Disposition", "attachment; filename=penalty-stoppage.pdf"));
        mvc.perform(get(URI.create(PATH + "/print" + snapshot))).andExpect(content().contentType("application/pdf"))
            .andExpect(header().string("Content-Disposition", "inline; filename=penalty-stoppage.pdf"));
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
        verifyNoInteractions(records, pdf);
    }
}
