package com.sacco.mvp.config;

import com.sacco.mvp.accounting.bankdisbursement.controller.BankDisbursementController;
import com.sacco.mvp.accounting.bankdisbursement.dto.BankDisbursements.*;
import com.sacco.mvp.accounting.bankdisbursement.service.*;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.AccessControlService;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitWebConfig({MvcSecurityTestConfiguration.class,BankDisbursementMvcTest.Config.class})
class BankDisbursementMvcTest {
    static final String BASE=BankDisbursementController.BASE;
    final UUID id=UUID.randomUUID();
    @Autowired WebApplicationContext context;
    @Autowired BankDisbursementService service;
    MockMvc mvc;AppUserPrincipal actor;
    @BeforeEach void setup(){
        reset(service);mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        actor=new AppUserPrincipal(Member.builder().id(UUID.randomUUID()).saccoId("I1").stationId("B1").memberNo("TEST")
            .position(Position.ACCOUNTANT).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build(),EnumSet.allOf(UserClaim.class));
    }
    @Test void detailsRetainsSummaryPageSearchAndRecordedCutoff()throws Exception{
        var day=LocalDate.of(2026,12,1);var cutoff=day.atTime(12,0).atOffset(ZoneOffset.ofHours(3));
        var f=new Filter(day,day,"NMB & Co",cutoff,3);
        when(service.filter(day,day,f.search(),cutoff,3)).thenReturn(f);
        var r=mvc.perform(get(BASE+"/"+id).with(user(actor)).param("from",day.toString()).param("through",day.toString())
            .param("page","3").param("search",f.search()).param("cutoff",cutoff.toString()))
            .andExpect(status().isOk()).andExpect(view().name("accounting/bank-disbursements/details")).andReturn();
        assertThat(r.getModelAndView().getModel().get("query").toString()).contains("page=3","NMB%20%26%20Co","%2B03");
        verify(service).transfer(actor,id,cutoff);
    }
    @Test void evidenceWriteRequiresCsrfAndPreservesEnteredDataOnConflict()throws Exception{
        mvc.perform(post(BASE+"/save").with(user(actor))).andExpect(status().isForbidden());verifyNoInteractions(service);
        doThrow(new IllegalArgumentException("bankRecon.conflict")).when(service).save(eq(actor),any());
        mvc.perform(post(BASE+"/save").with(user(actor)).with(csrf()).param("reference","NMB-57").param("numbers","PV-2026-00000001"))
            .andExpect(status().isBadRequest()).andExpect(model().attributeHasErrors("form")).andExpect(view().name("accounting/bank-disbursements/form"));
        verify(service).save(eq(actor),argThat(f->f.getReference().equals("NMB-57") && f.getNumbers().endsWith("00000001")));
    }
    @Test void jasperCanReadTheBankDifferenceAndStatusFromTheReportRow(){
        var t=new Summary(id,1,id,"NMB","NMB-48",LocalDate.of(2026,12,1),new java.math.BigDecimal("100.00"),
            "Statement 1",1,new java.math.BigDecimal("97.00"),false);
        var el=new jakarta.el.ELProcessor();el.defineBean("transfer",t);
        assertThat((String)el.eval("transfer.status()")).isEqualTo("different");
        assertThat((java.math.BigDecimal)el.eval("transfer.difference()")).isEqualByComparingTo("3.00");
    }
    @Configuration @EnableWebMvc static class Config {
        @Bean("access") @Primary AccessControlService access(){return new AccessControlService();}
        @Bean BankDisbursementService service(){return mock(BankDisbursementService.class);}
        @Bean BankDisbursementController controller(BankDisbursementService service){return new BankDisbursementController(service,mock(BankDisbursementPdf.class));}
    }
}
