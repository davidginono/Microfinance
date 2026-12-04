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
        var f=new Filter(day,day,"NMB & Co",cutoff,3,id);
        when(service.filter(day,day,f.search(),cutoff,3,id)).thenReturn(f);
        var r=mvc.perform(get(BASE+"/"+id).with(user(actor)).param("from",day.toString()).param("through",day.toString())
            .param("page","3").param("accountId",id.toString()).param("search",f.search()).param("cutoff",cutoff.toString()))
            .andExpect(status().isOk()).andExpect(view().name("accounting/bank-disbursements/report")).andReturn();
        assertThat(r.getModelAndView().getModel().get("query").toString()).contains("run=true","page=3","accountId="+id,"NMB%20%26%20Co","%2B03");
        verify(service).transfer(actor,id,cutoff);
    }
    @Test void previewRequestsReturnOnlyTheRequestedReportSection()throws Exception{
        var day=LocalDate.of(2026,12,1);
        var filter=new Filter(day,day,"",day.atStartOfDay().atOffset(ZoneOffset.UTC),0,null);
        when(service.filter(null,null,"",null,0,null)).thenReturn(filter);
        mvc.perform(get(BASE).with(user(actor)).param("run","true").header("X-Statement-Fragment","report"))
            .andExpect(status().isOk()).andExpect(view().name("accounting/bank-disbursements/preview-fragment"))
            .andExpect(model().attributeExists("query","previous","next"));
        mvc.perform(get(BASE+"/"+id).with(user(actor)).param("detailPage","1").header("X-Statement-Fragment","report"))
            .andExpect(status().isOk()).andExpect(view().name("accounting/bank-disbursements/preview-fragment"))
            .andExpect(model().attribute("detailPage",1));
        verify(service).transfer(actor,id,filter.cutoff());
    }
    @Test void openingParametersDoesNotReadResults()throws Exception{
        var day=LocalDate.of(2026,12,1);
        when(service.filter(null,null,"",null,0,null)).thenReturn(new Filter(day,day,"",day.atStartOfDay().atOffset(ZoneOffset.UTC),0,null));
        mvc.perform(get(BASE).with(user(actor))).andExpect(status().isOk()).andExpect(model().attributeExists("filter"))
            .andExpect(model().attributeDoesNotExist("results","parametersQuery"));
        verify(service).authorize(actor);
        verify(service,never()).report(any(),any());
    }
    @Test void generateKeepsCutoffForOutputsAndDropsItWhenEditingParameters()throws Exception{
        var day=LocalDate.of(2026,12,1);
        var filter=new Filter(day,day,"A&B",day.atStartOfDay().atOffset(ZoneOffset.UTC),0,id);
        when(service.filter(null,null,"A&B",null,0,id)).thenReturn(filter);
        when(service.selectedAccount(actor,id)).thenReturn(new Account(id,"NMB"));
        when(service.report(actor,filter)).thenReturn(new Report(List.of(),false,Totals.of(List.of())));
        var model=mvc.perform(get(BASE).with(user(actor)).param("run","true").param("accountId",id.toString()).param("search","A&B"))
            .andExpect(status().isOk()).andExpect(model().attributeExists("results","account","parametersQuery")).andReturn().getModelAndView().getModel();
        assertThat(model.get("query").toString()).contains("run=true","page=0","cutoff=");
        assertThat(model.get("parametersQuery").toString()).contains("accountId="+id,"search=A%26B").doesNotContain("run=","cutoff=","page=");
    }
    @Test void invalidDatesReturnToParametersWithoutGenerating()throws Exception{
        mvc.perform(get(BASE).with(user(actor)).param("run","true").param("from","not-a-date"))
            .andExpect(status().isBadRequest()).andExpect(view().name("accounting/bank-disbursements/report"))
            .andExpect(model().attribute("formError","bankRecon.parameters")).andExpect(model().attributeDoesNotExist("results"));
        verify(service,never()).report(any(),any());
    }
    @Test void retiredTransferEditorHasNoRoutes()throws Exception{
        mvc.perform(post(BASE+"/save").with(user(actor)).with(csrf())).andExpect(status().is4xxClientError());
        mvc.perform(get(BASE+"/"+id+"/edit").with(user(actor))).andExpect(status().isNotFound());
        mvc.perform(get(BASE+"/vouchers").with(user(actor))).andExpect(status().is4xxClientError());
        verifyNoInteractions(service);
    }
    @Test void jasperCanReadBothReferences(){
        var t=new Summary(id,0,id,"NMB","NMB-48",LocalDate.of(2026,12,1),
            1,new java.math.BigDecimal("97.00"),false,"PV-2026-00000001");
        assertThat(new Summary(id,0,id,"Cash","",t.date(),1,t.total(),false,t.firstVoucherNumber()).paymentReference()).isEqualTo("—");
        var el=new jakarta.el.ELProcessor();el.defineBean("transfer",t);
        assertThat((String)el.eval("transfer.paymentReference()")).isEqualTo("NMB-48");
        assertThat((String)el.eval("transfer.batchReference()")).isEqualTo("BD-2026-00000001");
    }
    @Configuration @EnableWebMvc static class Config {
        @Bean("access") @Primary AccessControlService access(){return new AccessControlService();}
        @Bean BankDisbursementService service(){return mock(BankDisbursementService.class);}
        @Bean BankDisbursementController controller(BankDisbursementService service){return new BankDisbursementController(service,mock(BankDisbursementPdf.class));}
    }
}
