package com.sacco.mvp.config;
import com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.Approval;
import com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.CaptureResult;
import com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.Details;
import com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.Workflow;
import com.sacco.mvp.accounting.controller.VoucherController;
import com.sacco.mvp.accounting.controller.VoucherLaunchController;
import com.sacco.mvp.accounting.dto.VoucherDtos.*;
import com.sacco.mvp.accounting.service.*;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.ApplicationClock;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
@SpringJUnitWebConfig({MvcSecurityTestConfiguration.class,VoucherMvcTest.Config.class})
class VoucherMvcTest {
 @Autowired WebApplicationContext context;@Autowired VoucherService service;@Autowired VoucherPdfService pdf;@Autowired LoanReceiptService receipts;@Autowired LoanReceiptPdfService loanPdf;
 @Autowired com.sacco.mvp.accounting.approval.service.VoucherApprovalGate gate;
 @Autowired com.sacco.mvp.accounting.approval.service.VoucherWorkflowService workflows;
 @Autowired com.sacco.mvp.accounting.approval.service.VoucherWorkflowPostingService workflowPosting;
 @Autowired com.sacco.mvp.accounting.approval.service.VoucherDocumentService documents;
 MockMvc mvc;AppUserPrincipal actor;UUID id=UUID.randomUUID();
 @BeforeEach void setup(){
  reset(service,pdf,receipts,loanPdf,gate,workflows,workflowPosting,documents);mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
  var m=Member.builder().id(UUID.randomUUID()).saccoId("I1").stationId("B1").memberNo("SYNTHETIC").position(Position.ACCOUNTANT).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build();actor=new AppUserPrincipal(m,EnumSet.allOf(UserClaim.class));
  lenient().when(service.selectedAccounts(any(),any(),any())).thenReturn(Map.of());
  lenient().when(workflows.reviewLines(any(),any(),any())).thenReturn(new ReviewLines(Map.of(),Map.of()));
 }
 @Test void multipleRowsBindAndTenantAndPostedTotalsAreNotAccepted()throws Exception{
  when(service.post(any(),eq(Type.RECEIPT),any())).thenReturn(voucher());
  mvc.perform(post("/finance/vouchers/receipts").with(user(actor)).with(csrf()).param("effectiveDate","2026-10-08").param("party","Payer").param("reference","REF")
   .param("rows[0].description","First").param("rows[0].amount","1.01").param("rows[1].description","Second").param("rows[1].amount","2.02").param("saccoId","FOREIGN").param("total","999"))
   .andExpect(redirectedUrl("/finance/vouchers/receipts")).andExpect(flash().attribute("successMessageCode","voucher.posted"));
  verify(service).post(eq(actor),eq(Type.RECEIPT),argThat(f->f.getReference().isEmpty() && f.getRows().size()==2 && f.getRows().get(1).getAmount().compareTo(new BigDecimal("2.02"))==0));
 }
 @Test void postedJournalReturnsToJournalRegisterAndExistingDetailsStillOpen()throws Exception{
  when(service.post(eq(actor),eq(Type.JOURNAL),any())).thenReturn(voucher());
  var result=mvc.perform(post("/finance/vouchers/journals").with(user(actor)).with(csrf()).param("party","Journal"))
   .andExpect(redirectedUrl("/finance/vouchers/journals")).andExpect(flash().attribute("successMessageCode","voucher.posted")).andReturn();
  when(service.list(eq(actor),eq(Type.JOURNAL),any())).thenReturn(new Page(List.of(),0,false));
  mvc.perform(get("/finance/vouchers/journals").with(user(actor)).flashAttrs(result.getFlashMap()))
   .andExpect(view().name("accounting/vouchers/register")).andExpect(model().attribute("successMessageCode","voucher.posted"));
  when(service.view(actor,Type.JOURNAL,id)).thenReturn(voucher());
  mvc.perform(get("/finance/vouchers/journals/"+id).with(user(actor))).andExpect(view().name("accounting/vouchers/details"));
  verify(service).post(eq(actor),eq(Type.JOURNAL),any());
 }
 @Test void configuredTypesAndTransactionLookupsUseTheAuthorizedVoucherContext()throws Exception{
  UUID activity=UUID.randomUUID(),second=UUID.randomUUID();
  var activities=List.of(activity,second);
  var parameters=activities.stream().map(UUID::toString).toArray(String[]::new);
  mvc.perform(get("/finance/vouchers/receipts/activities").with(user(actor)).param("search","Income").param("page","2")).andExpect(status().isOk());
  verify(service).activities(actor,Type.RECEIPT,"Income",2,List.of());
  mvc.perform(get("/finance/vouchers/receipts/activities").with(user(actor)).param("excludeActivityIds",parameters))
   .andExpect(status().isOk());
  verify(service).activities(actor,Type.RECEIPT,"",0,activities);
  for(String kind:List.of("receipts","payments","journals")){
   Type type=VoucherController.type(kind);
   mvc.perform(get("/finance/vouchers/"+kind+"/transactions").with(user(actor)).param("activityId",activity.toString())).andExpect(status().isOk());
   verify(service).mappings(actor,type,activity,"",0);
   when(service.post(eq(actor),eq(type),any())).thenReturn(voucher());
   mvc.perform(post("/finance/vouchers/"+kind).with(user(actor)).with(csrf()).param("activityId",activity.toString()).param("action","post")).andExpect(status().is3xxRedirection());
   verify(service).post(eq(actor),eq(type),argThat(f->activity.equals(f.getActivityId())));
   mvc.perform(get("/finance/vouchers/"+kind+"/transactions").with(user(actor))
    .param("activityIds",parameters).param("search","income").param("page","1")).andExpect(status().isOk());
   verify(service).mappingsForActivities(actor,type,activities,"income",1);
   mvc.perform(get("/finance/vouchers/"+kind+"/transactions").with(user(actor))
    .param("activityId",activity.toString()).param("activityIds",parameters)).andExpect(status().isBadRequest());
   mvc.perform(post("/finance/vouchers/"+kind).with(user(actor)).with(csrf()).param("activityIds",parameters)
    .param("action","preview")).andExpect(view().name("accounting/vouchers/form")).andExpect(model().attribute("voucherActivityIds",activities));
   verify(service).preview(eq(actor),eq(type),argThat(f->f.getActivityId()==null&&f.getActivityIds().equals(activities)));
  }
 }
 @Test void approvalTransactionLookupUsesTheSavedItemAndExistingScope()throws Exception{
  UUID item=UUID.randomUUID();
  mvc.perform(get("/finance/approval/"+id+"/vouchers/"+item+"/transactions").with(user(actor))
   .param("search","fees").param("page","1")).andExpect(status().isOk());
  verify(workflows).transactions(actor,id,item,"fees",1);
 }
 @Test void numberReservationRequiresCreatePermissionAndReturnsAnUncachedVoucherNumber()throws Exception{
  mvc.perform(post("/finance/vouchers/receipts/number").with(user(actor)).with(csrf())
      .param("requestKey",UUID.randomUUID().toString()).param("effectiveDate","2026-10-08"))
      .andExpect(status().isNotFound());
  UUID key=UUID.randomUUID();when(service.reserveNumber(actor,Type.PAYMENT,LocalDate.of(2026,10,8),key)).thenReturn(new NumberReservation("PV-2026-00000017"));
  mvc.perform(post("/finance/vouchers/payments/number").with(user(actor)).with(csrf()).param("requestKey",key.toString()).param("effectiveDate","2026-10-08"))
   .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.number").value("PV-2026-00000017"));
  verify(service).reserveNumber(actor,Type.PAYMENT,LocalDate.of(2026,10,8),key);
 }
 @Test void obsoleteVoucherHubRedirectsToDashboardShortcuts()throws Exception{
  var types=List.of(Type.RECEIPT,Type.JOURNAL);when(service.creatableTypes(actor)).thenReturn(types);
  mvc.perform(get("/finance/vouchers/new").with(user(actor))).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/staff/dashboard"));
  verify(service).creatableTypes(actor);
 }
 @Test void clientLookupAndVoucherBindingUseTheAuthenticatedWorkspace()throws Exception{
  UUID client=UUID.randomUUID();when(service.clients(actor,Type.PAYMENT,"CL-",1)).thenReturn(List.of(new Client(client,"CL-012","Synthetic client")));
  mvc.perform(get("/finance/vouchers/payments/clients").with(user(actor)).param("search","CL-").param("page","1").param("stationId","FOREIGN"))
   .andExpect(status().isOk()).andExpect(jsonPath("$[0].number").value("CL-012"));verify(service).clients(actor,Type.PAYMENT,"CL-",1);
  when(service.post(any(),eq(Type.PAYMENT),any())).thenReturn(voucher());
  mvc.perform(post("/finance/vouchers/payments").with(user(actor)).with(csrf()).param("clientId",client.toString()).param("clientNumber","FORGED").param("party","Payee"))
   .andExpect(redirectedUrl("/finance/vouchers/payments")).andExpect(flash().attribute("successMessageCode","voucher.posted"));verify(service).post(eq(actor),eq(Type.PAYMENT),argThat(f->client.equals(f.getClientId())));
  when(workflows.clients(actor,id,"CL-",0)).thenReturn(List.of(new Client(client,"CL-012","Synthetic client")));
  mvc.perform(get("/finance/approval/"+id+"/clients").with(user(actor)).param("search","CL-"))
   .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(client.toString()));
 }
 @Test void retiredReportGrantsCannotOpenVoucherRoutesAndRevokedCreateCannotPost()throws Exception{
  var member=Member.builder().id(UUID.randomUUID()).saccoId("I1").stationId("B1").memberNo("SYNTHETIC")
   .position(Position.ACCOUNTANT).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build();
  var retired=new AppUserPrincipal(member,Set.of(UserClaim.REPORT_RUN,UserClaim.FINANCIAL_REPORTS_FINALIZE));
  var repository=mock(com.sacco.mvp.accounting.repository.VoucherRepository.class);
  var directory=mock(com.sacco.mvp.service.MemberDirectoryService.class);
  var ledger=new GeneralLedgerService(mock(com.sacco.mvp.accounting.repository.GeneralLedgerRepository.class),
   new com.sacco.mvp.service.AccessControlService(),mock(com.sacco.mvp.service.AuditService.class),context.getBean(ApplicationClock.class),
   mock(com.sacco.mvp.service.UserClaimService.class),directory,mock(com.sacco.mvp.service.SaccoRegistryService.class));
  var realService=new VoucherService(repository,ledger,context.getBean(ApplicationClock.class),mock(com.sacco.mvp.service.AuditService.class),tools.jackson.databind.json.JsonMapper.builder().build(),gate,mock(com.sacco.mvp.accounting.statements.service.EquityMovementService.class));
  var controller=context.getBean(VoucherController.class);
  org.springframework.test.util.ReflectionTestUtils.setField(controller,"vouchers",realService);
  try{
   mvc.perform(get("/finance/vouchers/journals").with(user(retired))).andExpect(status().isForbidden());
   var readOnly=new AppUserPrincipal(member,Set.of(UserClaim.ACCOUNTING_JOURNALS_VIEW));
   mvc.perform(post("/finance/vouchers/journals").with(user(readOnly)).with(csrf())).andExpect(status().isForbidden());
   verifyNoInteractions(repository,directory,receipts,gate,workflows,workflowPosting);
  }finally{org.springframework.test.util.ReflectionTestUtils.setField(controller,"vouchers",service);}
 }
 @Test void previewDoesNotPostAndBindingErrorsKeepUserValues()throws Exception{
  when(service.preview(any(),any(),any())).thenReturn(new Preview(List.of(),BigDecimal.ZERO));
  mvc.perform(post("/finance/vouchers/journals").with(user(actor)).with(csrf()).param("action","preview").param("party","Context").param("rows[0].amount","2.02"))
   .andExpect(view().name("accounting/vouchers/form")).andExpect(model().attributeExists("preview"));verify(service,never()).post(any(),any(),any());
  var response=mvc.perform(post("/finance/vouchers/payments").with(user(actor)).with(csrf()).param("party","Supplier name").param("rows[0].amount","invalid"))
   .andExpect(model().attributeHasFieldErrors("voucherForm","rows[0].amount")).andReturn();
  assertThat(((Form)response.getModelAndView().getModel().get("voucherForm")).getParty()).isEqualTo("Supplier name");
 }
 @Test void equityActivityBindsOnlyItsTypeAndReasonForEveryVoucherRoute()throws Exception{
  for(var kind:List.of("receipts","payments","journals")){
   mvc.perform(post("/finance/vouchers/"+kind).with(user(actor)).with(csrf()).param("equity","true").param("equityMovement","CONTRIBUTION").param("equityReason","Owner adds capital").param("saccoId","FOREIGN").param("stationId","FOREIGN"))
    .andExpect(redirectedUrl("/finance/vouchers/"+kind));
   verify(service).post(eq(actor),eq(VoucherController.type(kind)),argThat(f->f.isEquity() && f.getActivityId()==null && f.getEquityMovement()==com.sacco.mvp.accounting.statements.dto.StatementSetupModels.Category.CONTRIBUTION && f.getEquityReason().equals("Owner adds capital")));
  }
 }
 @Test void unknownEquityTypeKeepsEnteredValuesAndCannotPost()throws Exception{
  var result=mvc.perform(post("/finance/vouchers/journals").with(user(actor)).with(csrf()).param("equity","true").param("equityMovement","ARBITRARY").param("equityReason","Keep this reason").param("reference","EQUITY-REF"))
   .andExpect(view().name("accounting/vouchers/form")).andExpect(model().attributeHasFieldErrors("voucherForm","equityMovement")).andReturn();
  var form=(Form)result.getModelAndView().getModel().get("voucherForm");assertThat(form.isEquity()).isTrue();assertThat(form.getEquityReason()).isEqualTo("Keep this reason");assertThat(form.getReference()).isEmpty();verify(service,never()).post(any(),any(),any());
 }
 @Test void csrfClientsAndOversizedRowsCannotPost()throws Exception{
  mvc.perform(post("/finance/vouchers/receipts").with(user(actor))).andExpect(status().isForbidden());
  mvc.perform(get("/documents/reports/loans.xlsx").with(user(actor))).andExpect(status().isForbidden());
  mvc.perform(get("/documents/reports/loans.csv").with(user(actor))).andExpect(status().isForbidden());
  var client=com.sacco.mvp.config.MvcSecurityTestConfiguration.formerClient(Member.builder().id(UUID.randomUUID()).saccoId("I1").stationId("B1").status(MemberStatus.ACTIVE).build(),Set.of());
  mvc.perform(get("/finance/vouchers/receipts").with(user(client))).andExpect(status().isForbidden());
  mvc.perform(post("/finance/vouchers/receipts").with(user(actor)).with(csrf()).param("rows[999].amount","1.01")).andExpect(status().isBadRequest());verify(service,never()).post(any(),any(),any());
 }
 @Test void pdfAndPrintReauthorizeTheExactResource()throws Exception{
  var v=voucher();when(service.export(actor,Type.RECEIPT,id)).thenReturn(v);when(pdf.render(eq(v),any(),isNull())).thenReturn(new VoucherPdfService.Output(new byte[]{1,2,3},"RV-2026-00000001.pdf"));
  mvc.perform(get("/finance/vouchers/receipts/"+id+"/pdf").with(user(actor))).andExpect(status().isOk()).andExpect(content().contentType("application/pdf")).andExpect(header().string("Cache-Control","no-store"));
  mvc.perform(get("/finance/vouchers/receipts/"+id+"/print").with(user(actor))).andExpect(status().isOk()).andExpect(content().contentType("application/pdf")).andExpect(header().string("Content-Disposition","inline; filename=RV-2026-00000001.pdf")).andExpect(header().string("Cache-Control","no-store"));verify(service,times(2)).export(actor,Type.RECEIPT,id);verify(pdf,times(2)).render(eq(v),any(),isNull());
 }
 @Test void thermalDownloadAndPrintUseTheScopedVoucherAndRequestedWidth()throws Exception{
  var v=voucher();when(service.export(actor,Type.RECEIPT,id)).thenReturn(v);
  for(var size:List.of(PaperSize.THERMAL_80,PaperSize.THERMAL_58)){
   when(pdf.renderThermal(eq(v),isNull(),any(),eq(size))).thenReturn(new byte[]{1,2,3});
   for(var action:List.of("pdf","print"))mvc.perform(get("/finance/vouchers/receipts/"+id+"/"+action)
     .param("paperSize",size.name()).with(user(actor))).andExpect(status().isOk())
     .andExpect(header().string("Content-Disposition",(action.equals("print")?"inline":"attachment")+"; filename="+size.filename(v.number())))
     .andExpect(content().bytes(new byte[]{1,2,3}));
  }
  verify(service,times(4)).export(actor,Type.RECEIPT,id);
  mvc.perform(get("/finance/vouchers/receipts/"+id+"/pdf").param("paperSize","25mm").with(user(actor))).andExpect(status().isBadRequest());
 }
 @Test void thermalLoanReceiptsRequireTheSpecializedExportGuard()throws Exception{
  var receipt=new LoanReceipt(voucher(),"C100",List.of());
  when(receipts.find(actor,id)).thenReturn(Optional.of(receipt));
  when(receipts.export(actor,id)).thenReturn(receipt);
  when(pdf.renderThermal(eq(receipt.header()),eq(receipt),any(),eq(PaperSize.THERMAL_58))).thenReturn(new byte[]{2});
  var path="/finance/vouchers/receipts/"+id+"/print";
  mvc.perform(get(path).param("paperSize","THERMAL_58").with(user(actor))).andExpect(content().bytes(new byte[]{2}));
  when(receipts.export(actor,id)).thenThrow(new org.springframework.security.access.AccessDeniedException("Outside branch"));
  mvc.perform(get(path).param("paperSize","THERMAL_58").with(user(actor))).andExpect(status().isForbidden());
  verify(pdf,times(1)).renderThermal(any(),any(),any(),any());verify(service,never()).export(any(),any(),any());
 }
 Voucher voucher(){return new Voucher(id,"RV-2026-00000001",Type.RECEIPT,LocalDate.of(2026,10,8),"Payer","REF","","",UUID.randomUUID(),new BigDecimal("3.03"),2,UUID.randomUUID(),actor.getMemberId(),"Accountant",OffsetDateTime.now(),null,null,"Institution","Branch",List.of());}
 @Test void loanReceiptUsesRepaymentUseCaseAndNotGenericJournalPosting()throws Exception{
  var receipt=new LoanReceipt(voucher(),"C100",List.of());when(receipts.post(eq(actor),any())).thenReturn(receipt);
  mvc.perform(post("/finance/vouchers/receipts").with(user(actor)).with(csrf()).param("receiptPurpose","LOAN_REPAYMENT").param("clientId",UUID.randomUUID().toString()).param("rows[0].loanId",UUID.randomUUID().toString()).param("rows[0].amount","120.00")).andExpect(redirectedUrl("/finance/vouchers/receipts")).andExpect(flash().attribute("successMessageCode","voucher.posted"));
  verify(receipts).post(eq(actor),argThat(f->f.getClientId()!=null && f.getRows().getFirst().getLoanId()!=null
      && f.getRows().getFirst().getDescription().isEmpty()));verify(service,never()).post(any(),any(),any());
 }
 @Test void loanPreviewAndErrorsPreserveTheConditionalForm()throws Exception{
  when(receipts.preview(eq(actor),any())).thenThrow(new IllegalArgumentException("repayment.error.advance"));when(receipts.selected(eq(actor),any())).thenReturn(new LoanReceiptService.Selected(Map.of(),true));
  mvc.perform(post("/finance/vouchers/receipts").with(user(actor)).with(csrf()).param("receiptPurpose","LOAN_REPAYMENT").param("action","preview").param("rows[0].amount","9999.00")).andExpect(view().name("accounting/vouchers/form"))
   .andExpect(model().attributeHasErrors("voucherForm")).andExpect(model().attribute("loanPayerRequired",true));
  verify(receipts,never()).post(any(),any());verify(service,never()).preview(any(),any(),any());
 }
 @Test void loanPdfAndPrintUseProtectedCombinedDocument()throws Exception{
  var receipt=new LoanReceipt(voucher(),"C100",List.of());when(receipts.find(actor,id)).thenReturn(Optional.of(receipt));when(receipts.export(actor,id)).thenReturn(receipt);when(loanPdf.render(eq(receipt),any(),isNull())).thenReturn(new byte[]{1,2,3});
  mvc.perform(get("/finance/vouchers/receipts/"+id+"/print").with(user(actor))).andExpect(content().contentType("application/pdf")).andExpect(header().string("Content-Disposition","inline; filename=RV-2026-00000001.pdf"));verify(receipts).export(actor,id);verifyNoInteractions(pdf);
  when(receipts.export(actor,id)).thenThrow(new org.springframework.security.access.AccessDeniedException("Export revoked"));mvc.perform(get("/finance/vouchers/receipts/"+id+"/pdf").with(user(actor))).andExpect(status().isForbidden());
 }
 @Test void printCannotBypassResourceExportAuthorization()throws Exception {when(service.export(actor,Type.RECEIPT,id)).thenThrow(new org.springframework.security.access.AccessDeniedException("Outside branch"));mvc.perform(get("/finance/vouchers/receipts/"+id+"/print").with(user(actor))).andExpect(status().isForbidden());verifyNoInteractions(pdf);}
 @Test void groupCorrectionErrorsRetainTheReasonAndCurrentReceipt()throws Exception {
  var receipt=new LoanReceipt(voucher(),"",List.of(),new GroupReceipt(UUID.randomUUID(),"GRP-1","Synthetic group",List.of()));when(receipts.find(actor,id)).thenReturn(Optional.of(receipt));
  when(receipts.reverse(eq(actor),eq(id),any(),any(),any())).thenThrow(new IllegalArgumentException("group.error.correction"));
  mvc.perform(post("/finance/vouchers/receipts/"+id+"/reverse").with(user(actor)).with(csrf()).param("requestKey",UUID.randomUUID().toString()).param("effectiveDate","2026-10-25").param("reason","Retained correction reason"))
   .andExpect(status().isOk()).andExpect(view().name("accounting/vouchers/loan-details")).andExpect(model().attribute("reverseError","group.error.correction")).andExpect(model().attribute("reason","Retained correction reason"));
 }
 @Test void configuredJournalSendsForApprovalWithoutPosting()throws Exception{
  UUID workflow=UUID.randomUUID();when(gate.required(actor,Type.JOURNAL)).thenReturn(true);
  when(workflows.captureForApproval(eq(actor),eq(Type.JOURNAL),any()))
   .thenReturn(new CaptureResult(workflow,true),new CaptureResult(workflow,false));
  mvc.perform(post("/finance/vouchers/journals").with(user(actor)).with(csrf()).param("party","Prepared voucher").param("rows[0].amount","1.00"))
   .andExpect(redirectedUrl("/finance/approval/"+workflow)).andExpect(flash().attribute("successMessageCode","approval.sentForApproval"));
  mvc.perform(post("/finance/vouchers/journals").with(user(actor)).with(csrf()).param("action","send").param("party","Prepared voucher").param("rows[0].amount","1.00"))
   .andExpect(redirectedUrl("/finance/approval/"+workflow)).andExpect(flash().attributeCount(0));
  verify(service,never()).post(any(),any(),any());
 }
 @Test void journalMakerCanSendWithOnlyVoucherViewAndCreate()throws Exception{
  var member=Member.builder().id(UUID.randomUUID()).saccoId("I1").stationId("B1").memberNo("MAKER").fullName("Journal maker")
   .position(Position.ACCOUNTANT).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build();
  var maker=new AppUserPrincipal(member,EnumSet.of(UserClaim.ACCOUNTING_JOURNALS_CREATE,UserClaim.ACCOUNTING_JOURNALS_VIEW));
  when(gate.required(maker,Type.JOURNAL)).thenReturn(true);
  mvc.perform(get("/finance/vouchers/journals/new").with(user(maker)))
   .andExpect(model().attribute("canSaveApprovalDraft",false)).andExpect(model().attribute("canSendForApproval",true));
  when(workflows.captureForApproval(eq(maker),eq(Type.JOURNAL),any())).thenReturn(new CaptureResult(id,true));
  mvc.perform(post("/finance/vouchers/journals").with(user(maker)).with(csrf()).param("action","send"))
   .andExpect(redirectedUrl("/finance/approval/"+id));
  var pending=new Workflow(id,"AW-TEST",Type.JOURNAL,"SINGLE","",maker.getMemberId(),1,
   Approval.INITIATED,"VALIDATED","NOT_POSTED",BigDecimal.ONE,BigDecimal.ONE,1,0,1,1,List.of(),false,"",null,null,false,2,"Rule 1");
  var details=new Details(pending,List.of(),List.of(),Set.of(),Map.of(),false);
  when(workflows.details(maker,id)).thenReturn(details);
  mvc.perform(get("/finance/approval/"+id).with(user(maker))).andExpect(status().isOk())
   .andExpect(model().attribute("ownerNames",Map.of(maker.getMemberId(),"Journal maker")))
   .andExpect(model().attribute("canBrowseApprovals",false));
  verify(workflows,never()).ownerNames(eq(maker),any());
  verify(service,never()).post(any(),any(),any());
 }
 @Test void explicitSendNeverFallsBackToDirectPostingWhenApprovalIsOff()throws Exception{
  mvc.perform(post("/finance/vouchers/journals").with(user(actor)).with(csrf()).param("action","send"))
   .andExpect(status().isOk()).andExpect(view().name("accounting/vouchers/form")).andExpect(model().attributeHasErrors("voucherForm"));
  verify(service,never()).post(any(),any(),any());verifyNoInteractions(workflows);
 }
 @Test void journalMakerCanStillSaveADraftWhenGrantedWorkspaceAccess()throws Exception{
  var maker=new AppUserPrincipal(Member.builder().id(UUID.randomUUID()).saccoId("I1").stationId("B1").memberNo("DRAFT-MAKER")
   .position(Position.ACCOUNTANT).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build(),
   EnumSet.of(UserClaim.ACCOUNTING_JOURNALS_CREATE,UserClaim.ACCOUNTING_JOURNALS_VIEW,UserClaim.VOUCHER_WORKSPACE_CREATE,UserClaim.VOUCHER_WORKSPACE_VIEW));
  when(gate.required(maker,Type.JOURNAL)).thenReturn(true);
  mvc.perform(get("/finance/vouchers/journals/new").with(user(maker)))
   .andExpect(model().attribute("canSaveApprovalDraft",true)).andExpect(model().attribute("canSendForApproval",true));
  when(workflows.capture(eq(maker),eq(Type.JOURNAL),any(),eq(false))).thenReturn(id);
  mvc.perform(post("/finance/vouchers/journals").with(user(maker)).with(csrf()).param("action","draft"))
   .andExpect(redirectedUrl("/finance/approval/"+id)).andExpect(flash().attributeCount(0));
  verify(service,never()).post(any(),any(),any());
 }
 @Test void deniedJournalSendKeepsTheEnteredVoucherAndTheForbiddenStatus()throws Exception{
  when(gate.required(actor,Type.JOURNAL)).thenReturn(true);
  when(workflows.captureForApproval(eq(actor),eq(Type.JOURNAL),any()))
   .thenThrow(new org.springframework.security.access.AccessDeniedException("Voucher approval posting permission revoked"));
  var result=mvc.perform(post("/finance/vouchers/journals").with(user(actor)).with(csrf())
    .param("action","send").param("rows[0].description","Retained journal line").param("rows[0].amount","2.00"))
   .andExpect(status().isForbidden()).andExpect(view().name("accounting/vouchers/form")).andExpect(flash().attributeCount(0))
   .andExpect(model().attribute("canSendForApproval",false)).andExpect(model().attributeHasErrors("voucherForm")).andReturn();
  var form=(Form)result.getModelAndView().getModel().get("voucherForm");
  assertThat(form.getRows().getFirst().getDescription()).isEqualTo("Retained journal line");
  var errors=(org.springframework.validation.BindingResult)result.getModelAndView().getModel().get(org.springframework.validation.BindingResult.MODEL_KEY_PREFIX+"voucherForm");
  assertThat(errors.getGlobalError().getCode()).isEqualTo("approval.error.sendDenied");
  verify(service,never()).post(any(),any(),any());
 }
 @Test void savedVoucherOnlyConfirmsWhenTheApprovalWorkflowStarts()throws Exception{
  when(workflows.action(actor,id,2,"SEND","")).thenReturn(true,false);
  mvc.perform(post("/finance/approval/"+id+"/actions").with(user(actor)).with(csrf()).param("version","2").param("action","SEND"))
   .andExpect(redirectedUrl("/finance/approval/"+id)).andExpect(flash().attribute("successMessageCode","approval.sentForApproval"));
  mvc.perform(post("/finance/approval/"+id+"/actions").with(user(actor)).with(csrf()).param("version","2").param("action","SEND"))
   .andExpect(redirectedUrl("/finance/approval/"+id)).andExpect(flash().attributeCount(0));
 }
 @Test void sendingAnEditedVoucherConfirmsOnItsDetailsPage()throws Exception{
  var details=mock(com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.Details.class);
  var workflow=mock(com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.Workflow.class);
  var item=mock(com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.Item.class);
  var itemId=UUID.randomUUID();
  when(item.id()).thenReturn(itemId);when(details.items()).thenReturn(List.of(item));
  when(details.canBrowseApprovals()).thenReturn(true);
  when(details.workflow()).thenReturn(workflow);when(workflow.scope()).thenReturn("SINGLE");when(workflow.version()).thenReturn(2);
  when(details.actions()).thenReturn(Set.of("EDIT","SEND"));when(workflows.details(actor,id)).thenReturn(details);
  when(workflows.action(actor,id,2,"SEND","")).thenReturn(true);
  mvc.perform(post("/finance/approval/"+id+"/vouchers/"+itemId).with(user(actor)).with(csrf())
    .param("version","1").param("itemVersion","1").param("command","SUBMIT"))
   .andExpect(redirectedUrl("/finance/approval/"+id)).andExpect(flash().attribute("successMessageCode","approval.sentForApproval"));
 }
 @Test void approvingAVoucherConfirmsOnlyWhenTheDecisionIsRecorded()throws Exception {
  when(workflows.action(actor,id,2,"APPROVE","")).thenReturn(false).thenThrow(
      new com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.Invalid("stale"));
  mvc.perform(post("/finance/approval/"+id+"/actions").with(user(actor)).with(csrf()).param("version","2").param("action","APPROVE"))
   .andExpect(redirectedUrl("/finance/approval/"+id)).andExpect(flash().attribute("successMessageCode","approval.approvalRecorded"));
  mvc.perform(post("/finance/approval/"+id+"/actions").with(user(actor)).with(csrf()).param("version","2").param("action","APPROVE"))
   .andExpect(redirectedUrl("/finance/approval/"+id)).andExpect(flash().attribute("workflowError","approval.error.stale"))
   .andExpect(flash().attributeCount(1));
 }
 @Test void postingAnApprovedVoucherConfirmsAfterThePostingServiceCompletes()throws Exception {
  var member=Member.builder().id(UUID.randomUUID()).saccoId("I1").stationId("B1").memberNo("POST-MAKER")
   .position(Position.ACCOUNTANT).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build();
  var maker=new AppUserPrincipal(member,Set.of(UserClaim.ACCOUNTING_JOURNALS_VIEW,UserClaim.ACCOUNTING_JOURNALS_CREATE));
  mvc.perform(post("/finance/approval/"+id+"/actions").with(user(maker)).param("version","2").param("action","POST"))
   .andExpect(status().isForbidden());
  mvc.perform(post("/finance/approval/"+id+"/actions").with(user(maker)).with(csrf()).param("version","2").param("action","POST"))
   .andExpect(redirectedUrl("/finance/approval/"+id)).andExpect(flash().attribute("successMessageCode","voucher.posted"));
  verify(workflowPosting).post(maker,id,2);
 }
 @Test void approvalCommandsRequireCsrfAndPassOnlyTheirScopedRecordContext()throws Exception{
  mvc.perform(post("/finance/approval/"+id+"/actions").with(user(actor)).param("version","2").param("action","APPROVE")).andExpect(status().isForbidden());
  mvc.perform(post("/finance/approval/"+id+"/actions").with(user(actor)).with(csrf()).param("version","2").param("action","REJECT").param("comments","Wrong reference").param("saccoId","FOREIGN"))
   .andExpect(redirectedUrl("/finance/approval/"+id));verify(workflows).action(actor,id,2,"REJECT","Wrong reference");
  doThrow(new org.springframework.security.access.AccessDeniedException("Outside branch")).when(workflows).details(actor,id);
  mvc.perform(get("/finance/approval/"+id).with(user(actor))).andExpect(status().isForbidden());
 }
 @Test void ruleBindingIsBoundedAndDoesNotAcceptApprovalEvidence()throws Exception{
  mvc.perform(post("/finance/approval/configuration").with(user(actor)).with(csrf()).param("type","PAYMENT").param("rules[0].scope","SINGLE").param("rules[0].stages[0].role","MANAGER").param("rules[0].stages[0].approvals","2").param("rules[0].autoPost","true").param("rules[0].minimum","0").param("individuals","true").param("approvedBy",UUID.randomUUID().toString()))
   .andExpect(redirectedUrl("/finance/approval/configuration?type=PAYMENT"));
  verify(workflows).configure(eq(actor),argThat(f->f.getRules().size()==1 && f.getType()==Type.PAYMENT && f.getRules().getFirst().isAutoPost() && f.getRules().getFirst().getStages().getFirst().getApprovals()==2));
  mvc.perform(post("/finance/approval/configuration").with(user(actor)).with(csrf()).param("rules[999].scope","Overflow")).andExpect(status().isBadRequest());
 }
 @Test void anIndividualEditorCannotSubmitItsParentBatch()throws Exception{
  var details=mock(com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.Details.class);var workflow=mock(com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.Workflow.class);
  when(details.canBrowseApprovals()).thenReturn(true);
  when(details.workflow()).thenReturn(workflow);when(workflow.scope()).thenReturn("BATCH");UUID itemId=UUID.randomUUID();var item=mock(com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.Item.class);when(item.id()).thenReturn(itemId);when(item.form()).thenReturn(new Form());when(details.items()).thenReturn(List.of(item));when(details.actions()).thenReturn(Set.of("EDIT"));when(workflows.details(actor,id)).thenReturn(details);
  mvc.perform(post("/finance/approval/"+id+"/vouchers/"+itemId).with(user(actor)).with(csrf()).param("version","1").param("itemVersion","1").param("command","SUBMIT"))
   .andExpect(status().isOk()).andExpect(view().name("accounting/approval/editor"));
  verify(workflows,never()).save(any(),any(),any(),anyInt(),anyInt(),any());verify(workflows,never()).action(any(),any(),anyInt(),any(),any());
 }
 @Test void ruleStepsAreBoundedAndClientApprovalEvidenceIsIgnored()throws Exception{
  mvc.perform(post("/finance/approval/configuration").with(user(actor)).with(csrf()).param("rules[0].stages[999].role","MANAGER")).andExpect(status().isBadRequest());
  mvc.perform(post("/finance/approval/configuration").with(user(actor)).with(csrf()).param("rules[0].stages[0].role","ACCOUNTANT").param("rules[0].stages[0].approvals","1").param("rules[0].automatic","true").param("forceAllowed","true"))
   .andExpect(redirectedUrl("/finance/approval/configuration?type=JOURNAL"));
  verify(workflows).configure(eq(actor),argThat(f->!f.getRules().getFirst().isAutoPost() && f.getRules().getFirst().getStages().size()==1));
 }
 @Test void batchCreationAndAddRequireCsrfAndUseServerScope()throws Exception{
  UUID key=UUID.randomUUID();mvc.perform(post("/finance/vouchers/journals/batches").with(user(actor)).param("requestKey",key.toString())).andExpect(status().isForbidden());
  UUID itemId=UUID.randomUUID();var details=mock(com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.Details.class);var item=mock(com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.Item.class);when(item.id()).thenReturn(itemId);when(details.items()).thenReturn(List.of(item));when(workflows.batch(actor,Type.JOURNAL,key)).thenReturn(id);when(workflows.details(actor,id)).thenReturn(details);
  mvc.perform(post("/finance/vouchers/journals/batches").with(user(actor)).with(csrf()).param("requestKey",key.toString()).param("stationId","FOREIGN")).andExpect(redirectedUrl("/finance/approval/"+id+"/vouchers/"+itemId));
  when(workflows.add(actor,id,7)).thenReturn(itemId);mvc.perform(post("/finance/approval/"+id+"/vouchers").with(user(actor)).with(csrf()).param("version","7")).andExpect(redirectedUrl("/finance/approval/"+id+"/vouchers/"+itemId));
 }
 @Test void standaloneApprovalCreationAndItemRemovalEndpointsAreUnavailable()throws Exception{
  mvc.perform(get("/finance/approval/new").with(user(actor))).andExpect(status().is4xxClientError());
  mvc.perform(post("/finance/approval").with(user(actor)).with(csrf()).param("type","JOURNAL").param("scope","BATCH").param("title","Removed creation flow")).andExpect(status().isMethodNotAllowed());
  mvc.perform(post("/finance/approval/"+id+"/vouchers/"+UUID.randomUUID()+"/delete").with(user(actor)).with(csrf()).param("version","1")).andExpect(status().isNotFound());
  verifyNoInteractions(workflows,workflowPosting);
 }
 @Test void correctionRoutesCannotCreateAnUnknownVoucher()throws Exception{
  when(workflows.details(actor,id)).thenReturn(new Details(null,List.of(),List.of(),Set.of("EDIT"),Map.of(),true));
  UUID item=UUID.randomUUID();
  mvc.perform(get("/finance/approval/"+id+"/vouchers/"+item).with(user(actor))).andExpect(status().isNotFound());
  mvc.perform(post("/finance/approval/"+id+"/vouchers/"+item).with(user(actor)).with(csrf()).param("version","1").param("itemVersion","0").param("party","Forged creation")).andExpect(status().isNotFound());
  verify(workflows,never()).save(any(),any(),any(),anyInt(),anyInt(),any());verifyNoInteractions(workflowPosting);
 }
 @Test void supportingDocumentUsesRecordAuthorizationAndRestrictiveHeaders()throws Exception{
  UUID document=UUID.randomUUID();when(documents.get(actor,id,document)).thenReturn(new com.sacco.mvp.accounting.approval.dto.VoucherWorkflowDtos.Document(document,"evidence.pdf","application/pdf",new byte[]{1,2,3}));
  mvc.perform(get("/finance/approval/"+id+"/documents/"+document).with(user(actor))).andExpect(status().isOk()).andExpect(content().contentType("application/pdf"))
   .andExpect(header().string("Cache-Control","no-store")).andExpect(header().string("X-Content-Type-Options","nosniff"))
   .andExpect(header().string("Content-Security-Policy","sandbox; default-src 'none'; frame-ancestors 'self'"));
  doThrow(new org.springframework.security.access.AccessDeniedException("Claim revoked")).when(documents).get(actor,id,document);
  mvc.perform(get("/finance/approval/"+id+"/documents/"+document).with(user(actor))).andExpect(status().isForbidden());
 }
 @Configuration @EnableWebMvc static class Config {
  @Bean("access") @Primary com.sacco.mvp.service.AccessControlService access(){return new com.sacco.mvp.service.AccessControlService();}
  @Bean VoucherService service(){return mock(VoucherService.class);}
  @Bean VoucherPdfService pdf(){return mock(VoucherPdfService.class);}
  @Bean ApplicationClock voucherClock(){var clock=mock(ApplicationClock.class);when(clock.today()).thenReturn(LocalDate.of(2026,10,8));return clock;}
  @Bean LoanReceiptService receipts(){return mock(LoanReceiptService.class);}
  @Bean LoanReceiptPdfService loanPdf(){return mock(LoanReceiptPdfService.class);}
  @Bean com.sacco.mvp.accounting.approval.service.VoucherApprovalGate gate(){return mock(com.sacco.mvp.accounting.approval.service.VoucherApprovalGate.class);}
  @Bean com.sacco.mvp.accounting.approval.service.VoucherWorkflowService workflows(){return mock(com.sacco.mvp.accounting.approval.service.VoucherWorkflowService.class);}
  @Bean com.sacco.mvp.accounting.approval.service.VoucherWorkflowPostingService workflowPosting(){return mock(com.sacco.mvp.accounting.approval.service.VoucherWorkflowPostingService.class);}
  @Bean com.sacco.mvp.accounting.approval.service.VoucherDocumentService documents(){return mock(com.sacco.mvp.accounting.approval.service.VoucherDocumentService.class);}
  @Bean com.sacco.mvp.accounting.approval.controller.VoucherWorkflowController workflowController(com.sacco.mvp.accounting.approval.service.VoucherWorkflowService workflows,com.sacco.mvp.accounting.approval.service.VoucherWorkflowPostingService posting,com.sacco.mvp.accounting.approval.service.VoucherDocumentService documents){return new com.sacco.mvp.accounting.approval.controller.VoucherWorkflowController(workflows,posting,documents,mock(com.sacco.mvp.accounting.approval.service.VoucherAutomaticPostingService.class));}
  @Bean VoucherController controller(VoucherService service,VoucherPdfService pdf,ApplicationClock voucherClock,LoanReceiptService receipts,LoanReceiptPdfService loanPdf,com.sacco.mvp.accounting.approval.service.VoucherApprovalGate gate,com.sacco.mvp.accounting.approval.service.VoucherWorkflowService workflows){return new VoucherController(service,pdf,voucherClock,mock(com.sacco.mvp.service.SaccoLogoStorageService.class),receipts,loanPdf,gate,workflows,mock(com.sacco.mvp.accounting.pettycash.service.PettyCashService.class));}
  @Bean VoucherLaunchController voucherLaunchController(VoucherService service){return new VoucherLaunchController(service);}
 }
}
