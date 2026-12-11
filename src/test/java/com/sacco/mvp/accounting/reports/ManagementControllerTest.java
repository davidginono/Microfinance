package com.sacco.mvp.accounting.reports;

import com.sacco.mvp.accounting.management.controller.*;
import com.sacco.mvp.accounting.management.dto.ManagementReports.*;
import com.sacco.mvp.accounting.management.service.*;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.*;
import org.junit.jupiter.api.*;
import org.springframework.core.MethodParameter;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.csrf.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.method.support.*;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.bind.support.WebDataBinderFactory;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ManagementControllerTest {
    BudgetService budgets;ManagementReportService reports;ManagementReportPdf pdf;ManagementReportExcel excel;AuditService audit;AppUserPrincipal actor;MockMvc mvc;
    final HttpSessionCsrfTokenRepository tokens=new HttpSessionCsrfTokenRepository();
    final UUID account=UUID.randomUUID(),id=UUID.randomUUID();
    @BeforeEach void setup(){
        budgets=mock(BudgetService.class);reports=mock(ManagementReportService.class);actor=mock(AppUserPrincipal.class);excel=mock(ManagementReportExcel.class);audit=mock(AuditService.class);when(actor.getSaccoId()).thenReturn("I1");when(actor.getStationId()).thenReturn("B1");when(actor.getMemberId()).thenReturn(UUID.randomUUID());
        when(reports.authorize(eq(actor),any(),eq(false))).thenReturn(EnumSet.allOf(com.sacco.mvp.domain.UserClaim.class));
        var clock=mock(ApplicationClock.class);when(clock.today()).thenReturn(ManagementReportTest.DAY);when(clock.now()).thenReturn(ManagementReportTest.NOW);
        var csrfFilter=new CsrfFilter(tokens);csrfFilter.setRequestHandler(new CsrfTokenRequestAttributeHandler());
        pdf=mock(ManagementReportPdf.class);
        var messages=new org.springframework.context.support.ResourceBundleMessageSource();
        messages.setBasename("messages");messages.setDefaultEncoding("UTF-8");
        mvc=MockMvcBuilders.standaloneSetup(new BudgetController(budgets,clock),new ManagementReportController(reports,pdf,excel,clock,audit,messages))
            .addFilters(csrfFilter).setCustomArgumentResolvers(new HandlerMethodArgumentResolver(){public boolean supportsParameter(MethodParameter p){return p.getParameterType()==AppUserPrincipal.class;}public Object resolveArgument(MethodParameter p,ModelAndViewContainer m,NativeWebRequest r,WebDataBinderFactory b){return actor;}}).build();
    }
    org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder form(){var request=post("/finance/budgets").param("requestKey",UUID.randomUUID().toString()).param("accountId",account.toString()).param("year","2027").param("date","2026-10-15");for(int n=0;n<12;n++)request.param("amounts["+n+"]","10.01");return request;}
    org.springframework.test.web.servlet.request.RequestPostProcessor validCsrf(){return request->{var token=tokens.generateToken(request);tokens.saveToken(token,request,new org.springframework.mock.web.MockHttpServletResponse());request.addHeader(token.getHeaderName(),token.getToken());return request;};}
    @Test void budgetPostRequiresCsrfAndBindsIsoDatesAndExactMonthlyAmounts()throws Exception{
        mvc.perform(form()).andExpect(status().isForbidden());verify(budgets,never()).save(any(),any());
        when(budgets.save(eq(actor),any())).thenAnswer(i->{BudgetForm f=i.getArgument(1);BudgetService.validate(f,ManagementReportTest.DAY);assertThat(f.getDate()).isEqualTo(ManagementReportTest.DAY);assertThat(f.getAmounts()).hasSize(12);return id;});
        mvc.perform(form().with(validCsrf())).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/finance/budgets/"+id));
    }
    @Test void invalidBudgetKeepsEnteredValuesAndReturnsAnError()throws Exception{
        when(budgets.save(any(),any())).thenThrow(new IllegalArgumentException("management.error.months"));
        var result=mvc.perform(form().with(validCsrf())).andExpect(status().isBadRequest()).andExpect(view().name("accounting/budgets/form")).andExpect(model().attribute("formError","management.error.months")).andReturn();
        var f=(BudgetForm)result.getModelAndView().getModel().get("budgetForm");assertThat(f.getAccountId()).isEqualTo(account);assertThat(f.getAmounts().getFirst()).isEqualByComparingTo("10.01");
    }
    @Test void reportParametersOpenWithoutRunningAndRejectMalformedDates()throws Exception{
        mvc.perform(get("/reports/financial/operations/cashbook")).andExpect(status().isOk()).andExpect(view().name("accounting/management/report"));verify(reports,never()).report(any(),any(),any(),anyBoolean());
        mvc.perform(get("/reports/financial/operations/cashbook").param("run","true").param("from","invalid")).andExpect(status().isBadRequest()).andExpect(model().attribute("formError","management.error.parameters"));
    }
    @Test void monthlyBreakdownDefaultsToAgeAndBindsGenderForPreviewPrintAndPdf()throws Exception{
        String url="/reports/financial/operations/monthly-disbursement-by-age-gender";
        var kind=Kind.MONTHLY_DISBURSEMENT_BY_AGE_GENDER;
        var defaults=ManagementReportTest.parameters(0);
        var gender=defaults.withBreakdown(DisbursementBreakdown.GENDER);
        var result=new Result(kind,gender,"Institution","Branch",com.sacco.mvp.accounting.management.dto.ManagementReports
            .columns(kind,gender.breakdown()),List.of(),List.of(),Map.of(),0,0,false,"","");
        var parameters=mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getModelAndView().getModel();
        assertThat(((ManagementReportController.Filter)parameters.get("filter")).getBreakdown()).isEqualTo(DisbursementBreakdown.AGE);
        when(reports.report(actor,kind,gender,false)).thenReturn(result);
        when(reports.report(actor,kind,gender,true)).thenReturn(result);
        when(pdf.build(result,Locale.ENGLISH)).thenReturn(new byte[]{1});
        mvc.perform(get(url).param("run","true").param("breakdown","GENDER"))
            .andExpect(status().isOk()).andExpect(model().attribute("report",result));
        mvc.perform(get(url+"/print").param("breakdown","GENDER"))
            .andExpect(status().isOk()).andExpect(model().attribute("report",result));
        mvc.perform(get(url+"/pdf").param("breakdown","GENDER").locale(Locale.ENGLISH))
            .andExpect(status().isOk()).andExpect(content().bytes(new byte[]{1}));
        verify(reports,times(2)).report(actor,kind,gender,true);
        mvc.perform(get(url).param("run","true").param("breakdown","BOTH"))
            .andExpect(status().isBadRequest()).andExpect(model().attribute("formError","management.error.parameters"));
        mvc.perform(get(url+"/pdf").param("breakdown","BOTH")).andExpect(status().isBadRequest());
    }
    @Test void newLoanReportsKeepParameterAndExportPaths()throws Exception{
        for(var slug:List.of("disbursed-loans-audit","expected-repayments","loan-repayment-transactions")){
            var kind=ManagementReportController.kind(slug);
            var result=mvc.perform(get("/reports/financial/operations/"+slug)).andExpect(status().isOk()).andExpect(model().attribute("kind",kind)).andReturn();
            if(kind==Kind.EXPECTED_REPAYMENTS)assertThat(((ManagementReportController.Filter)result.getModelAndView().getModel().get("filter")).getThrough()).isEqualTo("2026-10-31");
            verify(reports).authorize(actor,kind,false);
            when(reports.report(eq(actor),eq(kind),any(),eq(true))).thenThrow(new AccessDeniedException("Export revoked"));
            for(var output:List.of("pdf","print","excel"))assertThatThrownBy(()->mvc.perform(get("/reports/financial/operations/"+slug+"/"+output))).hasRootCauseInstanceOf(AccessDeniedException.class);
        }
    }
    @Test void printAndPdfRequireTheExportAuthorizationPath()throws Exception{
        when(reports.report(eq(actor),eq(Kind.CASHBOOK),any(),eq(true))).thenThrow(new AccessDeniedException("Export revoked"));
        assertThatThrownBy(()->mvc.perform(get("/reports/financial/operations/cashbook/pdf"))).hasRootCauseInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->mvc.perform(get("/reports/financial/operations/cashbook/print"))).hasRootCauseInstanceOf(AccessDeniedException.class);
    }
    @Test void referencePreviewRendersThePdfCaptionsInHtmlAndPrintUsesTheFullReport()throws Exception{
        var kind=Kind.LOAN_REPAYMENT_TRANSACTIONS;
        var report=new LoanReportExcelTest().result(kind,1);
        when(reports.report(eq(actor),eq(kind),any(),eq(false))).thenReturn(report);
        when(reports.report(eq(actor),eq(kind),any(),eq(true))).thenReturn(report);
        when(pdf.build(report,Locale.ENGLISH)).thenReturn(new byte[]{3,4});
        String url="/reports/financial/operations/loan-repayment-transactions";
        mvc.perform(get(url).param("run","true").locale(Locale.ENGLISH))
            .andExpect(status().isOk()).andExpect(view().name("accounting/management/report"))
            .andExpect(model().attribute("report",report))
            .andExpect(model().attribute("referenceHeadings",org.hamcrest.Matchers.hasEntry("date","Transaction\ndate")))
            .andExpect(model().attribute("referenceWidths",List.of(72,113,82,67,65,67,64,73,81,90)));
        verifyNoInteractions(pdf);
        mvc.perform(get(url+"/print").locale(Locale.ENGLISH))
            .andExpect(status().isOk()).andExpect(content().contentType("application/pdf")).andExpect(content().bytes(new byte[]{3,4}));
    }
    @Test void unrelatedOperationalReportsHaveNoSpreadsheetEndpoint()throws Exception{
        for(var slug:List.of("cashbook","daily-collections"))mvc.perform(get("/reports/financial/operations/"+slug+"/excel")).andExpect(status().isNotFound());
        verify(reports,never()).report(any(),any(),any(),anyBoolean());
    }
    @Test void everyLoanReportUsesTheProductSelectorForPreviewAndExports()throws Exception{
        var choice=new Choice(UUID.randomUUID(),"","Business loan");
        for(var slug:List.of("disbursed-loans-audit","expected-repayments","loan-repayment-transactions","loan-portfolio","portfolio-risk","portfolio-analysis")){
            var kind=ManagementReportController.kind(slug);
            var result=new LoanReportExcelTest().result(kind,1);
            var filter=new Parameters(ManagementReportTest.DAY.withDayOfMonth(1),ManagementReportTest.DAY,ManagementReportTest.NOW,null,null,null,"",0,choice.id());
            when(reports.choices(actor,kind,"products","Business",0)).thenReturn(List.of(choice));
            when(reports.selectedProduct(actor,kind,choice.id())).thenReturn(choice);
            when(reports.report(actor,kind,filter,false)).thenReturn(result);
            when(reports.report(actor,kind,filter,true)).thenReturn(result);
            when(pdf.build(result,Locale.ENGLISH)).thenReturn(new byte[]{1});
            when(excel.build(result,Locale.ENGLISH)).thenReturn(new byte[]{1});
            String url="/reports/financial/operations/"+slug;
            mvc.perform(get(url+"/choices/products").param("search","Business")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(choice.id().toString()));
            mvc.perform(get(url).param("productId",choice.id().toString())).andExpect(status().isOk())
                .andExpect(model().attribute("productChoice",choice));
            for(var output:List.of("","/pdf","/print","/excel"))
                mvc.perform(get(url+output).locale(Locale.ENGLISH).param("productId",choice.id().toString()).param("run","true")
                    .param("from",filter.from().toString()).param("through",filter.through().toString()).param("cutoff",filter.cutoff().toString()))
                    .andExpect(status().isOk());
        }
    }

    @Test void spreadsheetRoutesKeepFiltersScopeCutoffAndAuditTheDownload()throws Exception{
        UUID client=UUID.randomUUID(),actorId=actor.getMemberId();
        for(var slug:List.of("disbursed-loans-audit","expected-repayments","loan-repayment-transactions","loan-portfolio","portfolio-risk","portfolio-analysis")){
            var kind=ManagementReportController.kind(slug);var result=new LoanReportExcelTest().result(kind,1);
            var parameters=new Parameters(ManagementReportTest.DAY.withDayOfMonth(1),ManagementReportTest.DAY,ManagementReportTest.NOW,null,null,client,"Business",0);
            when(reports.report(actor,kind,parameters,true)).thenReturn(result);when(excel.build(result,Locale.ENGLISH)).thenReturn(new byte[]{1,2,3});
            mvc.perform(get("/reports/financial/operations/"+slug+"/excel").locale(Locale.ENGLISH).param("from","2026-10-01").param("through","2026-10-15").param("cutoff",ManagementReportTest.NOW.toString()).param("clientId",client.toString()).param("product","Business"))
                .andExpect(status().isOk()).andExpect(content().contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).andExpect(header().string("Cache-Control","no-store")).andExpect(header().string("Content-Disposition","attachment; filename=\""+slug+".xlsx\"")).andExpect(content().bytes(new byte[]{1,2,3}));
            verify(reports).report(actor,kind,parameters,true);verify(audit).log(eq("MANAGEMENT_REPORT"),isNull(),eq("EXCEL_"+kind),eq(actorId),isNull(),anyMap());
        }
    }

    @Test void reportOpensWithTheSignedInOfficerWhenBranchAccessIsMissing() throws Exception {
        var kind=Kind.LOAN_PORTFOLIO;
        when(reports.authorize(actor,kind,false)).thenReturn(Set.of(com.sacco.mvp.domain.UserClaim.LOAN_REPORTS_VIEW));
        var officer=new Choice(actor.getMemberId(),"O1","Assigned Officer");
        when(reports.selectedStaff(actor,kind,officer.id())).thenReturn(officer);
        mvc.perform(get("/reports/financial/operations/loan-portfolio"))
            .andExpect(status().isOk()).andExpect(model().attribute("ownOfficer",true))
            .andExpect(model().attribute("staffChoice",officer));
        verify(reports,never()).report(any(),any(),any(),anyBoolean());
    }

    @Test void staffSelectionSurvivesPreviewSearchAndAllExports()throws Exception {
        var staff=new Choice(UUID.randomUUID(),"10031","Synthetic officer","10031 — Synthetic officer");
        var actorId=actor.getMemberId();
        for(var slug:List.of("disbursed-loans-audit","expected-repayments","loan-repayment-transactions","loan-portfolio","portfolio-risk","portfolio-analysis")){
            var kind=ManagementReportController.kind(slug);
            var source=new LoanReportExcelTest().result(kind,1);
            var filter=new Parameters(ManagementReportTest.DAY.withDayOfMonth(1),ManagementReportTest.DAY,ManagementReportTest.NOW,
                null,null,null,"",0,null,staff.id());
            var result=new Result(kind,filter,source.institution(),source.branch(),source.columns(),source.rows(),source.groups(),
                source.totals(),source.count(),source.excluded(),false,"","",staff.label(),Map.of());
            when(reports.choices(actor,kind,"staff","10031",0)).thenReturn(List.of(staff));
            when(reports.selectedStaff(actor,kind,staff.id())).thenReturn(staff);
            when(reports.report(actor,kind,filter,false)).thenReturn(result);
            when(reports.report(actor,kind,filter,true)).thenReturn(result);
            when(reports.preview(actor,kind,filter,"000031")).thenReturn(result);
            when(pdf.build(result,Locale.ENGLISH)).thenReturn(new byte[]{1});
            when(excel.build(result,Locale.ENGLISH)).thenReturn(new byte[]{2});
            String url="/reports/financial/operations/"+slug;
            mvc.perform(get(url+"/choices/staff").param("search","10031")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(staff.id().toString()));
            mvc.perform(get(url).param("officerId",staff.id().toString()))
                .andExpect(status().isOk()).andExpect(model().attribute("staffChoice",staff));
            for(var output:List.of("","/pdf","/print","/excel"))
                mvc.perform(get(url+output).locale(Locale.ENGLISH).param("officerId",staff.id().toString())
                    .param("run","true").param("from",filter.from().toString()).param("through",filter.through().toString())
                    .param("cutoff",filter.cutoff().toString())).andExpect(status().isOk());
            mvc.perform(get(url).locale(Locale.ENGLISH).param("officerId",staff.id().toString())
                .param("run","true").param("from",filter.from().toString()).param("through",filter.through().toString())
                .param("cutoff",filter.cutoff().toString()).param("previewSearch","000031")).andExpect(status().isOk());
            verify(reports).preview(actor,kind,filter,"000031");
            verify(audit).log(eq("MANAGEMENT_REPORT"),isNull(),eq("EXCEL_"+kind),eq(actorId),isNull(),
                argThat(details->details instanceof Map<?,?> values && staff.id().equals(values.get("officerId"))));
        }
    }

    @Test void malformedStaffSelectionCannotGenerateAnUnfilteredReport()throws Exception {
        String url="/reports/financial/operations/disbursed-loans-audit";
        for(var output:List.of("","/pdf","/print","/excel"))
            mvc.perform(get(url+output).param("run","true").param("officerId","invalid"))
                .andExpect(status().isBadRequest());
        for(var output:List.of("","/pdf","/print","/excel"))
            mvc.perform(get(url+output).param("registeredByStaffId",UUID.randomUUID().toString()))
                .andExpect(status().is4xxClientError());
        verify(reports,never()).report(any(),any(),any(),anyBoolean());
    }

}
