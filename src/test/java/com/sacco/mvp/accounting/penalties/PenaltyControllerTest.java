package com.sacco.mvp.accounting.penalties;

import com.sacco.mvp.accounting.loans.service.LoanRecordingPdfService;
import com.sacco.mvp.accounting.penalties.controller.PenaltyController;
import com.sacco.mvp.accounting.penalties.dto.Penalties.*;
import com.sacco.mvp.accounting.penalties.service.PenaltyService;
import com.sacco.mvp.accounting.penalties.service.PenaltyService.Action;
import com.sacco.mvp.security.AppUserPrincipal;
import org.junit.jupiter.api.*;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.*;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.time.OffsetDateTime;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PenaltyControllerTest {
    private final PenaltyService service=mock(PenaltyService.class);
    private final AppUserPrincipal actor=mock(AppUserPrincipal.class);
    private final HttpSessionCsrfTokenRepository tokens=new HttpSessionCsrfTokenRepository();
    private MockMvc mvc;

    @BeforeEach void setup() {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(actor,"","LOAN_PENALTIES_VIEW"));
        var filter=new CsrfFilter(tokens);
        filter.setRequestHandler(new CsrfTokenRequestAttributeHandler());
        mvc=MockMvcBuilders.standaloneSetup(new PenaltyController(service,mock(LoanRecordingPdfService.class),new StaticMessageSource()))
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).addFilters(filter).build();
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void commandRequiresCsrfAndUsesTheSessionActor() throws Exception {
        var loan=UUID.randomUUID();
        var key=UUID.randomUUID();
        var path="/finance/overdue-penalties/"+loan;
        mvc.perform(post(path+"/STOP").param("key",key.toString())).andExpect(status().isForbidden());
        verifyNoInteractions(service);
        mvc.perform(post(path+"/STOP").with(req->{
            var token=tokens.generateToken(req);
            tokens.saveToken(token,req,new MockHttpServletResponse());
            req.addHeader(token.getHeaderName(),token.getToken());
            return req;
        }).param("key",key.toString()).param("reason","Hardship").param("stationId","OTHER").param("amount","1000"))
          .andExpect(redirectedUrl(path)).andExpect(flash().attribute("notice","penalty.saved"));
        verify(service).act(eq(actor),eq(loan),isNull(),eq(Action.STOP),
            argThat(c->key.equals(c.getKey()) && "Hardship".equals(c.getReason())));
    }
    @Test void registerAndReportBindTheirOwnFiltersAndKeepTheRecordedCutoff() throws Exception {
        when(service.list(actor,Tab.REVIEW,"A",2)).thenReturn(new Page<>(List.of(),2,false));
        mvc.perform(get("/finance/overdue-penalties").param("tab","REVIEW").param("search","A").param("page","2"))
            .andExpect(view().name("accounting/penalties/register")).andExpect(model().attributeExists("records"))
            .andExpect(header().string("Cache-Control","no-store"));
        var at=OffsetDateTime.parse("2026-10-08T12:00:00+03:00");
        mvc.perform(get("/reports/financial/operations/penalty-stoppage").param("cutoff",at.toString())
            .param("state","STOPPED").param("client","C1")).andExpect(view().name("accounting/penalties/report"));
        verify(service).report(eq(actor),argThat(f->at.isEqual(f.getCutoff()) && f.getState()==State.STOPPED
            && "C1".equals(f.getClient())),isNull());
    }

    @Test void eachTabCanLoadOnlyItsScopedRegister() throws Exception {
        for (Tab tab : Tab.values()) {
            var rows = new Page<Row>(List.of(), 1, false);
            when(service.list(actor, tab, "LN", 1)).thenReturn(rows);
            mvc.perform(get("/finance/overdue-penalties").header("X-Penalty-Fragment", "register")
                    .param("tab", tab.name()).param("search", "LN").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Vary", "X-Penalty-Fragment"))
                .andExpect(view().name("accounting/penalties/register-section"))
                .andExpect(model().attribute("tab", tab))
                .andExpect(model().attribute("records", rows));
            verify(service).list(actor, tab, "LN", 1);
        }
    }
}
