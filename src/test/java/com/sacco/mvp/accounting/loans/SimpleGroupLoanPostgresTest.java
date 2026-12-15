package com.sacco.mvp.accounting.loans;

import com.sacco.mvp.domain.GroupLoanModel;

import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.*;
import com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Term;
import com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Timing;
import com.sacco.mvp.clients.onboarding.dto.OnboardingDtos.CreateForm;
import com.sacco.mvp.clients.onboarding.service.OnboardingService;
import com.sacco.mvp.domain.Position;
import com.sacco.mvp.grouplending.dto.GroupLendingDtos.*;
import com.sacco.mvp.grouplending.dto.SimpleGroupLoanDtos.*;
import com.sacco.mvp.grouplending.service.*;
import com.sacco.mvp.service.ApplicationClock;
import com.sacco.mvp.service.UserClaimService;
import org.apache.pdfbox.pdmodel.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockMultipartFile;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="MICROFINANCE_RECORDING_TEST_URL",matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/microfinance_(recording|flexible_repayment_[a-f0-9]{8})_test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SimpleGroupLoanPostgresTest {
    final LoanRecordingPostgresTest f=new LoanRecordingPostgresTest();
    GroupLendingService groups;SimpleGroupLoanService service;UUID group;List<UUID> clients;int phone;
    static final LocalDate DAY=LoanRecordingPostgresTest.TODAY;
    @BeforeAll void start(){f.start();groups=f.context.getBean(GroupLendingService.class);service=f.context.getBean(SimpleGroupLoanService.class);}
    @AfterAll void stop(){f.stop();}
    @BeforeEach void fixture(){
        f.fixture();phone=f.jdbc.queryForObject("select coalesce(max(right(phone,6)::int),0) from members where phone ~ '^255712[0-9]{6}$'",Integer.class);var clock=f.context.getBean(ApplicationClock.class);when(clock.today()).thenReturn(DAY);when(clock.now()).thenReturn(DAY.atTime(12,0).atOffset(ZoneOffset.ofHours(3)));
        f.jdbc.update("update loan_product_settings set interest_rate=0 where id=?",f.product);
        var form=new GroupForm();form.setName("Five borrowers");form.setEvidence("Synthetic signed membership list");group=groups.create(f.actor,form);clients=new ArrayList<>();
        for(var name:List.of("Asha","Juma","Neema","Peter","Rehema"))clients.add(client(name,true));
        configure("GROUP-ACCOUNT-1");
        branchModel(GroupLoanModel.SHARED);
    }
    void branchModel(GroupLoanModel model) {
        f.jdbc.update("""
            insert into sacco_station_policies(id,sacco_id,station_id,group_loan_model,created_at,updated_at)
            values(?,?,'B1',?,now(),now()) on conflict(sacco_id,station_id)
            do update set group_loan_model=excluded.group_loan_model
            """,UUID.randomUUID(),f.institution,model.name());
    }
    UUID client(String name,boolean incomeRecorded){
        var c=new CreateForm();c.getProfile().setFirstName(name);c.getProfile().setLastName("Test");c.getProfile().setPhone("+255712"+String.format("%06d",++phone));
        if(incomeRecorded)c.getProfile().setMonthlyIncome(new BigDecimal("2000000.00"));
        c.getProfile().setActivity("Business");c.getProfile().setBusinessName(name+" shop");c.getProfile().setSourceOfFunds("Business");c.setEnrollGroupId(group);
        return f.context.getBean(OnboardingService.class).create(f.actor,c);
    }
    void configure(String account){var current=service.setup(f.actor,group);var setup=new SetupForm();setup.setExpectedVersion(current.version());setup.setLeaderId(current.people().getFirst().id());setup.setDestinationType("BANK_ACCOUNT");setup.setProvider("Synthetic bank");setup.setHolder("Five borrowers group");setup.setIdentifier(account);setup.setEvidence("Checked signed group bank instruction");setup.setChecked(true);service.configure(f.actor,group,setup);}
    RecordForm application(){
        var form=f.form();form.setLoanFor("GROUP");form.setClientId(null);form.setApplicationDate(DAY);form.setPrincipal(new BigDecimal("5000000.00"));form.setTenureValue(10);
        var application=form.getGroupApplication();var setup=service.setup(f.actor,group);application.setGroupId(group);application.setExpectedVersion(setup.version());application.setChecked(true);application.setSignedOn(DAY);
        form.setExpectedGroupLoanModel(GroupLoanModel.SHARED);
        return form;
    }
    MockMultipartFile paper(){try(var pdf=new PDDocument();var out=new ByteArrayOutputStream()){pdf.addPage(new PDPage());pdf.save(out);return new MockMultipartFile("groupAgreement","synthetic-signed-group.pdf","application/pdf",out.toByteArray());}catch(Exception e){throw new AssertionError(e);}}
    MockMultipartFile activityImage(){try(var out=new ByteArrayOutputStream()){javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2,2,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",out);return new MockMultipartFile("file","synthetic-income.png","image/png",out.toByteArray());}catch(Exception e){throw new AssertionError(e);}}
    UUID activityDocument(UUID client,LocalDate expires,MockMultipartFile file){
        var onboarding=f.context.getBean(OnboardingService.class);var document=new com.sacco.mvp.clients.onboarding.dto.OnboardingDtos.DocumentForm();
        document.setRevisionId(onboarding.client(f.actor,client).revisionId());document.setCategory("ACTIVITY");document.setExpiresOn(expires);
        return onboarding.attach(f.actor,client,document,file);
    }
    UUID record(){return f.service.saveGroup(f.actor,application(),List.of(),paper());}

    @Test void policyChangesAffectNewApplicationsAndKeepSharedDraftsAndRetries() {
        var stale = application();
        var draft = application();
        var signed = paper();
        var draftId = f.service.saveGroupDraft(f.actor,draft,List.of(),signed);
        var legacyDraftId = service.saveDraft(f.actor,application(),List.of(),signed);

        branchModel(GroupLoanModel.MEMBER);
        assertThat(f.service.branchGroupLoanModel(f.actor)).isEqualTo(GroupLoanModel.MEMBER);
        assertThatThrownBy(()->f.service.saveGroup(f.actor,stale,List.of(),signed))
            .hasMessage("recording.error.groupModelChanged");
        assertThatThrownBy(()->f.service.saveGroupDraft(f.actor,stale,List.of(),signed))
            .hasMessage("recording.error.groupModelChanged");
        assertThat(f.service.saveGroupDraft(f.actor,draft,List.of(),signed)).isEqualTo(draftId);

        for(UUID id:List.of(draftId,legacyDraftId)) {
            var resumed=service.draft(f.actor,id);
            assertThat(f.service.groupModelForRecording(f.actor,resumed)).isEqualTo(GroupLoanModel.SHARED);
            assertThat(resumed.getPrincipal()).isEqualByComparingTo("5000000.00");
            assertThat(service.draftDocuments(f.actor,id)).extracting(file->file.get("originalName"))
                .containsExactly("synthetic-signed-group.pdf");
        }
        var resumed=service.draft(f.actor,draftId);
        resumed.getGroupApplication().setChecked(true);
        var loan=f.service.saveGroup(f.actor,resumed,List.of(),null);
        assertThat(f.service.saveGroup(f.actor,resumed,List.of(),null)).isEqualTo(loan);
    }

    @Test void retiredGroupDraftRequiresAProductAndKeepsItsRecordedEvidence() {
        var form=application();
        var id=service.saveDraft(f.actor,form,List.of(),paper());
        f.jdbc.update("""
            update staff_group_draft set form_data=form_data ||
                '{"loanMode":"CUSTOM","interestPercent":17,"interestBasis":"WHOLE_LOAN","tenureValue":9}'::jsonb
            where id=?
            """,id);

        var resumed=service.draft(f.actor,id);
        assertThat(resumed.getLoanMode()).isEqualTo("CONFIGURED");
        assertThat(resumed.getProductId()).isNull();
        assertThat(resumed.getInterestPercent()).isNull();
        assertThat(resumed.getTenureValue()).isNull();
        assertThat(resumed.getPrincipal()).isEqualByComparingTo(form.getPrincipal());
        assertThat(resumed.getGroupApplication().getGroupId()).isEqualTo(group);
        assertThat(service.draftDocuments(f.actor,id)).hasSize(1);
        resumed.setLoanMode("CUSTOM");
        assertThatThrownBy(()->service.saveDraft(f.actor,resumed,List.of(),null)).hasMessage("recording.error.product");
        assertThat(f.jdbc.queryForObject("select form_data->>'loanMode' from staff_group_draft where id=?",String.class,id))
            .isEqualTo("CUSTOM");
    }

    @Test void memberDraftKeepsItsModelAndAmountsAfterSwitchingToSharedLoans() {
        branchModel(GroupLoanModel.MEMBER);
        var form = application();
        form.setExpectedGroupLoanModel(GroupLoanModel.MEMBER);
        var first = new MemberAmount();
        first.setClientId(clients.getFirst());
        first.setPrincipal(new BigDecimal("184000.25"));
        first.getFiles().add(paper());
        first.getDetails().getDocumentNames().add("Member consent");
        first.getDetails().getDocumentTypes().add("OTHER");
        form.getGroupApplication().getMembers().add(first);
        var id = f.service.saveGroupDraft(f.actor,form,List.of(),null);

        branchModel(GroupLoanModel.SHARED);
        assertThat(f.service.branchGroupLoanModel(f.operator("B2"))).isEqualTo(GroupLoanModel.MEMBER);
        var resumed=service.draft(f.actor,id);
        assertThat(f.service.groupModelForRecording(f.actor,resumed)).isEqualTo(GroupLoanModel.MEMBER);
        assertThat(resumed.getGroupApplication().getMembers()).singleElement()
            .satisfies(member->assertThat(member.getPrincipal()).isEqualByComparingTo("184000.25"));
        assertThat(service.draftDocuments(f.actor,id)).extracting(file->file.get("displayName"))
            .containsExactly("Member consent");
        assertThatThrownBy(()->f.service.groupModelForRecording(f.operator("B2"),resumed))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(GroupLoanModel.class)
    void biweeklyMinimumIsRetainedForEachGroupContract(GroupLoanModel model) {
        f.jdbc.update("update loan_product_settings set interest_method='REDUCING_BALANCE',monthly_minimum=true,repayment_frequency='BIWEEKLY',interest_accrual_mode='DAILY' where id=?",f.product);
        branchModel(model);
        var form=application();
        form.setExpectedGroupLoanModel(model);
        form.setMonths(null);
        form.setTenureValue(null);
        if(model==GroupLoanModel.SHARED) {
            form.setMonthlyPrincipalMinimum(new BigDecimal("100000.00"));
            var id=f.service.saveGroup(f.actor,form,List.of(),paper());
            var detail = f.service.detail(f.actor,id);
            assertThat(detail.tenureUnit()).isEqualTo("OPEN");
            assertThat(detail.frequency()).isEqualTo("BIWEEKLY");
            assertThat(detail.monthlyPrincipalMinimum()).isEqualByComparingTo("100000");
        } else {
            for (var client:clients) {
                var member=new MemberAmount();
                member.setClientId(client);
                member.setPrincipal(new BigDecimal("200000.00"));
                member.setMonthlyPrincipalMinimum(new BigDecimal("10000.00"));
                member.getDetails().setDeclarationAccepted(true);
                form.getGroupApplication().getMembers().add(member);
            }
            var groupLoan=f.service.saveMemberGroup(f.actor,form);
            assertThat(f.service.memberLoans(f.actor,groupLoan)).hasSize(clients.size()).allSatisfy(member -> {
                var detail = f.service.detail(f.actor,member.loanId());
                assertThat(detail.frequency()).isEqualTo("BIWEEKLY");
                assertThat(detail.monthlyPrincipalMinimum()).isEqualByComparingTo("10000");
            });
        }
    }

    @Test void memberAmountsPostAsSeparateLoansAndReconcileGroupRepayment() {
        branchModel(GroupLoanModel.MEMBER);
        var form=application();
        form.setFirstPaymentDate(null);
        form.setExpectedGroupLoanModel(GroupLoanModel.MEMBER);
        var amounts=List.of("500000.00","300000.00","200000.00","200000.00","200000.00");
        for(int i=0;i<clients.size();i++){
            var member=new MemberAmount();
            member.setClientId(clients.get(i));member.setPrincipal(new BigDecimal(amounts.get(i)));
            member.getDetails().setDeclarationAccepted(true);
            form.getGroupApplication().getMembers().add(member);
        }
        var groupLoan=f.service.saveMemberGroup(f.actor,form);
        branchModel(GroupLoanModel.SHARED);
        assertThat(f.service.saveMemberGroup(f.actor,form)).isEqualTo(groupLoan);
        assertThatThrownBy(()->f.service.memberGroupApplication(f.operator("B2"),groupLoan))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        var members=f.service.memberLoans(f.actor,groupLoan);
        assertThat(members).hasSize(5);
        assertThat(members.stream().map(m->m.principal()).reduce(BigDecimal.ZERO,BigDecimal::add)).isEqualByComparingTo("1400000.00");
        assertThat(members).allSatisfy(member->assertThat(member.outstanding()).isNull());

        var reviewer=f.operator("B1");
        for(var claim:List.of("LOAN_RECORDING_VIEW","LOAN_RECORDING_APPROVE"))f.jdbc.update(
            "insert into member_access_claims(member_id,claim_name) values(?,?) on conflict do nothing",reviewer.getMemberId(),claim);
        var review=f.context.getBean(com.sacco.mvp.accounting.loans.service.LoanGroupApprovalService.class);
        var rule=new GroupRuleForm();
        rule.setProductId(f.product);
        rule.setRoute(WorkflowRoute.REVIEW);
        rule.setPayoutGroup(Position.ACCOUNTANT);
        rule.setGroups(List.of(Position.ACCOUNTANT));
        rule.setApprovals(List.of(1));
        rule.setActions(List.of(StageAction.APPROVAL));
        review.saveRule(f.actor,rule);
        assertThatThrownBy(()->review.submit(f.actor,members.getFirst().loanId(),UUID.randomUUID())).hasMessage("loanGroups.error.memberGroup");
        review.submitMemberGroup(f.actor,groupLoan,UUID.randomUUID());
        var queue=review.officeReviews(reviewer,Position.ACCOUNTANT,"","number",0,com.sacco.mvp.staffoffice.dto.OfficeWork.ReviewFilter.EMPTY);
        assertThat(queue.rows()).extracting(row->row.review().loanId()).containsExactlyInAnyOrderElementsOf(members.stream().map(m->m.loanId()).toList());
        assertThat(review.officeReviews(reviewer,Position.ACCOUNTANT,"","number",0).rows()).hasSize(1);
        var selected=members.get(1).loanId();
        var preview=review.queueReview(reviewer,Position.ACCOUNTANT,selected);
        assertThat(preview.loan().id()).isEqualTo(selected);
        assertThat(preview.affected()).extracting(MemberGroupLoan::loanId).containsExactlyElementsOf(members.stream().map(MemberGroupLoan::loanId).toList());
        assertThat(preview.affected()).allSatisfy(member->assertThat(member.status()).isEqualTo("SUBMITTED"));
        var reviewId=preview.review().request().id();
        var reviewKey=UUID.randomUUID();
        var audit=f.context.getBean(com.sacco.mvp.service.AuditService.class);
        doThrow(new IllegalStateException("Synthetic last member review failure")).when(audit).logEvent(
            eq("LOAN"),eq(members.getLast().loanId()),eq("LOAN_GROUP_APPROVE"),any(),any(),any(),any(),any(),any(),any(),any());
        assertThatThrownBy(()->review.decideFromQueue(reviewer,Position.ACCOUNTANT,selected,reviewId,0,reviewKey,"APPROVE","Reviewed member amounts"))
            .hasMessage("Synthetic last member review failure");
        assertThat(f.service.memberLoans(f.actor,groupLoan)).allSatisfy(member->assertThat(member.status()).isEqualTo("SUBMITTED"));
        reset(audit);
        assertThat(review.decideFromQueue(reviewer,Position.ACCOUNTANT,selected,reviewId,0,reviewKey,"APPROVE","Reviewed member amounts"))
            .isEqualTo("READY_FOR_DISBURSEMENT");
        assertThat(review.decideFromQueue(reviewer,Position.ACCOUNTANT,selected,reviewId,0,reviewKey,"APPROVE","Reviewed member amounts"))
            .isEqualTo("READY_FOR_DISBURSEMENT");
        assertThat(f.service.memberLoans(f.actor,groupLoan)).allSatisfy(member->assertThat(member.status()).isEqualTo("READY_FOR_DISBURSEMENT"));
        var quote=f.service.previewMemberGroupFunding(f.actor,groupLoan,f.cash,"MEMBER-DISBURSEMENT");
        assertThat(quote.rows()).allSatisfy(row->assertThat(row.issue()).isNull());
        var key=UUID.randomUUID();
        doThrow(new IllegalStateException("Synthetic last member failure")).when(audit).logEvent(
            eq("LOAN_RECORDING"),any(),eq("LOAN_DISBURSEMENT_POSTED"),
            any(),any(),any(),any(),any(),any(),any(),
            argThat(detail->detail instanceof Map<?,?> values && quote.rows().getLast().loan().equals(values.get("loan"))));
        assertThatThrownBy(()->f.service.confirmMemberGroupFunding(f.actor,groupLoan,key,f.cash,
            "MEMBER-DISBURSEMENT",quote.fingerprint(),Map.of())).hasMessage("Synthetic last member failure");
        assertThat(f.service.memberGroupApplication(f.actor,groupLoan).batchId()).isNull();
        assertThat(f.service.memberLoans(f.actor,groupLoan)).allSatisfy(member->assertThat(member.outstanding()).isNull());
        reset(audit);
        assertThat(f.service.confirmMemberGroupFunding(f.actor,groupLoan,key,f.cash,"MEMBER-DISBURSEMENT",quote.fingerprint(),Map.of())).isEqualTo(key);
        assertThat(f.service.confirmMemberGroupFunding(f.actor,groupLoan,key,f.cash,"MEMBER-DISBURSEMENT",quote.fingerprint(),Map.of())).isEqualTo(key);
        assertThat(f.service.memberLoans(f.actor,groupLoan)).allSatisfy(member->assertThat(member.outstanding()).isEqualByComparingTo(member.principal()));

        var clock=f.context.getBean(ApplicationClock.class);
        var firstDue=quote.rows().getFirst().firstDate();
        when(clock.today()).thenReturn(firstDue);
        var collection=f.context.getBean(com.sacco.mvp.grouplending.service.GroupCollectionService.class);
        var receipt=new com.sacco.mvp.grouplending.dto.GroupCollectionDtos.Form();
        receipt.setEffectiveDate(firstDue);receipt.setPayerId(clients.getFirst());receipt.setMoneyAccountId(f.cash);
        receipt.setReference("MEMBER-COLLECTION");receipt.setEvidence("Synthetic deposit slip");receipt.getRows().clear();
        for(var member:members)if(!member.clientId().equals(clients.getFirst())){
            var line=new com.sacco.mvp.grouplending.dto.GroupCollectionDtos.Row();
            line.setLoanId(member.loanId());line.setAmount(member.installment());receipt.getRows().add(line);
        }
        receipt.setReceived(receipt.getRows().stream().map(row->row.getAmount()).reduce(BigDecimal.ZERO,BigDecimal::add));
        receipt.setPreviewHash(collection.preview(f.actor,groupLoan,receipt).hash());
        var posted=collection.post(f.actor,groupLoan,receipt);
        assertThat(posted.rows()).hasSize(4);
        assertThat(collection.post(f.actor,groupLoan,receipt).header().id()).isEqualTo(posted.header().id());
        when(clock.today()).thenReturn(firstDue.plusDays(1));
        var overdue=f.service.memberLoans(f.actor,groupLoan).stream().filter(member->member.arrears().signum()>0).toList();
        assertThat(overdue).singleElement().satisfies(member->{
            assertThat(member.clientId()).isEqualTo(clients.getFirst());
            assertThat(member.arrears()).isEqualByComparingTo("50000.00");
        });
        var correction=collection.reverse(reviewer,posted.header().id(),UUID.randomUUID(),firstDue.plusDays(1),"Synthetic refund correction");
        assertThat(correction.rows()).hasSize(4);
    }
    @Test void recordedGroupCorrectionKeepsTheLoanAndCanBeSentForReview(){
        var original=application();
        UUID loan=f.service.saveGroup(f.actor,original,List.of(),null);
        var stale=f.service.editForm(f.actor,loan);
        var correction=f.service.editForm(f.actor,loan);
        assertThat(correction.getGroupApplication().isChecked()).isFalse();
        correction.setPrincipal(new BigDecimal("4500000.00"));
        correction.getGroupApplication().setChecked(true);
        f.service.validateStep(f.actor,correction,"loan",List.of(),null,loan);
        assertThat(f.service.editGroup(f.actor,loan,correction,List.of(),null)).isEqualTo(loan);
        assertThat(f.service.editGroup(f.actor,loan,correction,List.of(),null)).isEqualTo(loan);
        assertThat(f.service.saveGroup(f.actor,original,List.of(),null)).isEqualTo(loan);
        assertThat(f.service.editForm(f.actor,loan).getPrincipal()).isEqualByComparingTo("4500000.00");
        assertThat(f.jdbc.queryForObject("select count(*) from loan_record_edit where loan_id=?",Integer.class,loan)).isEqualTo(1);
        assertThat(f.jdbc.queryForObject("select before_snapshot#>>'{loan,amount}' from loan_record_edit where loan_id=?",BigDecimal.class,loan))
            .isEqualByComparingTo("5000000.00");
        stale.getGroupApplication().setChecked(true);
        assertThatThrownBy(()->f.service.editGroup(f.actor,loan,stale,List.of(),null)).hasMessage("loanGroups.error.changed");
        f.approve(loan);
        assertThat(f.service.editable(f.actor,loan)).isFalse();
        assertThatThrownBy(()->f.service.editForm(f.actor,loan)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
    @Test void originalSignedAgreementSurvivesCorrectionsAndMustMatchChangedTerms() throws Exception {
        var signed=paper();
        UUID loan=f.service.saveGroup(f.actor,application(),List.of(),signed);
        var notes=f.service.editForm(f.actor,loan);
        notes.setNotes("Corrected internal note");
        notes.getGroupApplication().setChecked(true);
        f.service.editGroup(f.actor,loan,notes,List.of(),null);
        assertThat(service.document(f.actor,loan)).isEqualTo(signed.getBytes());

        var changes=f.service.editForm(f.actor,loan);
        changes.setPrincipal(new BigDecimal("4800000.00"));
        changes.getGroupApplication().setChecked(true);
        assertThatThrownBy(()->f.service.editGroup(f.actor,loan,changes,List.of(),null)).hasMessage("simpleGroup.error.freshAgreement");
        assertThat(f.service.editForm(f.actor,loan).getPrincipal()).isEqualByComparingTo("5000000.00");
        changes.getGroupApplication().setRemoveAgreement(true);
        f.service.editGroup(f.actor,loan,changes,List.of(),null);
        assertThat(service.contract(f.actor,loan).orElseThrow().agreementAvailable()).isFalse();
        assertThat(f.jdbc.queryForObject("select before_group_agreement from loan_record_edit where loan_id=? order by expected_version desc limit 1",byte[].class,loan))
            .isEqualTo(signed.getBytes());
    }
    @Test void openApplicationBlocksTheGroupLoanStep(){
        record();
        assertThatThrownBy(()->f.service.validateStep(f.actor,application(),"loan",List.of(),null))
            .isInstanceOfSatisfying(SimpleGroupLoanService.GroupCreditHistoryException.class,error->{
                assertThat(error.hasOpenApplication()).isTrue();
                assertThat(error.missingHistory()).isEmpty();
                assertThat(error.restrictedHistory()).isEmpty();
            });
    }
    UUID fund(){UUID loan=record();var post=f.post(loan,"5000000.00","D-SIMPLE-"+UUID.randomUUID());post.setEffectiveDate(DAY);post.setFirstPaymentDate(DAY.plusDays(1));f.service.disburse(f.actor,post);return loan;}
    void nextDay(){var day=DAY.plusDays(2);var clock=f.context.getBean(ApplicationClock.class);when(clock.today()).thenReturn(day);when(clock.now()).thenReturn(day.atTime(12,0).atOffset(ZoneOffset.ofHours(3)));}
    Posting pay(UUID loan,String amount,String payer){var post=f.post(loan,amount,"P-SIMPLE-"+UUID.randomUUID());post.setEffectiveDate(DAY.plusDays(2));post.setSharedPayer(payer);return f.service.repay(f.actor,post);}

    @ParameterizedTest
    @CsvSource({
        "SEPARATE, true, 2940000, 0",
        "SEPARATE, false, 2955000, 15000",
        "DEDUCT, false, 2940000, 0"
    })
    void groupFundingDeductsChargesOnceAndRepaysApprovedPrincipal(Timing applicationTiming, boolean selectApplication,
                                                                  BigDecimal netCash, BigDecimal separateCharge) {
        f.chargePolicy("SEPARATE");
        if (applicationTiming == Timing.DEDUCT) {
            var revision = f.approvedChargeRevision();
            revision.setManagementTiming(Timing.DEDUCT);
            f.chargeService().savePolicy(f.actor, revision);
        } else if (selectApplication) {
            f.enableWithheldFeeRecovery();
        }
        f.jdbc.update("update loan_product_settings set application_fee=15000, processing_fee_rate=0, insurance_rate=0.015 where id=?", f.product);
        var approvedPrincipal = new BigDecimal("3000000.00");
        var application = application();
        application.setPrincipal(approvedPrincipal);
        application.setInsurancePremium(new BigDecimal("45000.00"));
        application.setInsuranceEvidence("Synthetic verified group premium");
        UUID loan = f.service.saveGroup(f.actor, application, List.of(), paper());
        var funding = f.post(loan, approvedPrincipal.toPlainString(), "D-GROUP-CHARGES");
        funding.setEffectiveDate(DAY);
        funding.setFirstPaymentDate(DAY.plusDays(1));
        var selected = f.chargeService().frozen(f.actor, loan).terms().stream()
            .filter(term -> term.kind().equals("INSURANCE") || (selectApplication && term.kind().equals("APPLICATION")))
            .map(Term::id).toList();
        funding.setDeductChargeIds(selected);

        var quote = f.service.fundingQuote(f.actor, loan, DAY, selected);
        assertThat(quote.recoveryFees()).isZero();
        assertThat(quote.reducedCash()).isNull();
        assertThat(quote.cash()).isEqualByComparingTo(netCash);
        assertThat(quote.separate()).isEqualByComparingTo(separateCharge);
        var posted = f.service.disburse(f.actor, funding);
        assertThat(f.service.disburse(f.actor, funding).id()).isEqualTo(posted.id());
        assertThat(posted.amount()).isEqualByComparingTo(netCash);
        assertThat(f.jdbc.queryForObject("select sum(credit-debit) from gl_journal_line where journal_id=? and account_id=?",
            BigDecimal.class, posted.journalId(), f.cash)).isEqualByComparingTo(netCash);
        assertThat(f.jdbc.queryForObject("select sum(principal) from loan_ledger_installments where loan_application_id=?",
            BigDecimal.class, loan)).isEqualByComparingTo(approvedPrincipal);
        assertThat(f.service.chargeSummary(f.actor, loan).balance().outstanding()).isEqualByComparingTo(separateCharge);
        assertThat(f.service.detail(f.actor, loan).loan().outstandingPrincipal()).isEqualByComparingTo(approvedPrincipal);

        nextDay();
        var first = pay(loan, "300000.00", "Group treasurer");
        assertThat(first.charges()).isEqualByComparingTo(separateCharge);
        assertThat(first.principal()).isEqualByComparingTo(first.amount().subtract(separateCharge));
        var remaining = approvedPrincipal.subtract(first.principal());
        assertThat(f.service.detail(f.actor, loan).loan().outstandingPrincipal()).isEqualByComparingTo(remaining);
        var finalPayment = pay(loan, remaining.toPlainString(), "Group treasurer");
        assertThat(finalPayment.principal()).isEqualByComparingTo(remaining);
        assertThat(finalPayment.charges()).isZero();
        assertThat(f.service.detail(f.actor, loan).loan().status()).isEqualTo("PAID");
    }

    @Test void signedBorrowersSeeTheGroupLoanInTheirOwnLedgers() {
        UUID loan=record();
        var groupLoan=f.service.detail(f.actor,loan).loan();
        UUID laterMember=client("Baraka",true);
        for (UUID client : clients) {
            var statement=f.service.statement(f.actor,client,0);
            assertThat(statement.groupLoans().rows()).containsExactly(new StatementGroupLoan(
                loan,groupLoan.number(),groupLoan.clientId(),groupLoan.client(),groupLoan.product(),"RECORDED"));
            assertThat(statement.page().rows()).isEmpty();
            assertThat(statement.principal()).isZero();
            assertThat(f.service.clientLedgers(f.actor,statement.client().number(),0).rows())
                .singleElement().satisfies(row->assertThat(row.portfolioStatus()).isEqualTo("NOT_FUNDED"));
        }
        assertThat(f.service.statement(f.actor,laterMember,0).groupLoans().rows()).isEmpty();
        assertThat(f.service.statement(f.actor,clients.getFirst(),0,1).groupLoans().rows()).isEmpty();
        assertThatThrownBy(()->f.service.statement(f.operator("B2"),clients.getFirst(),0))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThat(f.service.loanStatement(f.actor,groupLoan.clientId(),loan,0,false).source().loans())
            .extracting(LoanRow::id).containsExactly(loan);

        var disbursement=f.post(loan,"5000000.00","D-SIMPLE-"+UUID.randomUUID());
        disbursement.setEffectiveDate(DAY);disbursement.setFirstPaymentDate(DAY.plusDays(1));
        f.service.disburse(f.actor,disbursement);
        var personal=f.service.statement(f.actor,clients.getFirst(),0);
        assertThat(personal.groupLoans().rows()).extracting(StatementGroupLoan::status).containsExactly("DISBURSED");
        assertThat(personal.principal()).isZero();
        assertThat(f.service.statement(f.actor,groupLoan.clientId(),0).principal()).isEqualByComparingTo("5000000.00");
        assertThat(f.service.clientLedgers(f.actor,personal.client().number(),0).rows())
            .singleElement().satisfies(row->assertThat(row.portfolioStatus()).isEqualTo("ACTIVE"));
        nextDay();
        assertThat(f.service.clientLedgers(f.actor,personal.client().number(),0).rows())
            .singleElement().satisfies(row->assertThat(row.portfolioStatus()).isEqualTo("OVERDUE"));
        pay(loan,"5000000.00","Asha");
        assertThat(f.service.statement(f.actor,clients.getFirst(),0).groupLoans().rows())
            .extracting(StatementGroupLoan::status).containsExactly("PAID");
    }

    @Test void fivePeopleCreateOneLoanWithoutRulesAuthoritiesOrPersonalShares(){
        assertThat(service.choices(f.actor,"Five borrowers",0)).singleElement().satisfies(choice->assertThat(choice.label()).isEqualTo("Five borrowers"));
        UUID loan=record();
        assertThat(f.service.clientLedgers(f.actor,"Five borrowers",0).rows()).singleElement().satisfies(row->{
            assertThat(row.number()).startsWith("GRP-");
            assertThat(row.name()).isEqualTo("Five borrowers");
            assertThat(row.portfolioStatus()).isEqualTo("NOT_FUNDED");
        });
        var agreement=f.jdbc.queryForMap("select reference,language,filename from staff_group_loan where loan_id=?",loan);
        assertThat(agreement.get("reference")).isNull();assertThat(agreement.get("language")).isNull();assertThat(agreement.get("filename")).isEqualTo("synthetic-signed-group.pdf");
        assertThat(f.jdbc.queryForObject("select count(*) from staff_group_borrower where loan_id=?",Integer.class,loan)).isEqualTo(5);
        assertThat(f.jdbc.queryForObject("select amount from loan_applications where id=?",BigDecimal.class,loan)).isEqualByComparingTo("5000000.00");
        assertThat(f.jdbc.queryForObject("select count(*) from lending_group_authority where sacco_id=?",Integer.class,f.institution)).isZero();
        assertThat(f.jdbc.queryForObject("select count(*) from lending_group_policy where sacco_id=?",Integer.class,f.institution)).isZero();
        assertThat(f.jdbc.queryForObject("select count(*) from lending_group_shared_allocation where cycle_id in(select cycle_id from lending_group_shared_facility where loan_id=?)",Integer.class,loan)).isZero();
        assertThat(f.jdbc.queryForObject("select count(*) from gl_journal where sacco_id=?",Integer.class,f.institution)).isZero();assertThat(service.contract(f.actor,loan).orElseThrow().borrowers()).hasSize(5);
    }
    @Test void aSignedGroupCanBeRecordedReviewedAndFundedWithoutAPdf(){
        var form=application();var loan=f.service.saveGroup(f.actor,form,List.of(),null);
        assertThat(f.service.saveGroup(f.actor,form,List.of(),null)).isEqualTo(loan);
        assertThat(service.contract(f.actor,loan).orElseThrow().agreementAvailable()).isFalse();
        assertThatThrownBy(()->service.document(f.actor,loan)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThat(f.jdbc.queryForObject("select filename is null and body is null from staff_group_loan where loan_id=?",Boolean.class,loan)).isTrue();
        var post=f.post(loan,"5000000.00","D-WITHOUT-PDF");post.setEffectiveDate(DAY);post.setFirstPaymentDate(DAY.plusDays(1));
        f.service.disburse(f.actor,post);
        assertThat(f.jdbc.queryForObject("select status from loan_applications where id=?",String.class,loan)).isEqualTo("DISBURSED");
    }
    @Test void anInvalidSuppliedPdfCannotBeRecorded(){
        var invalid=new MockMultipartFile("groupAgreement","invalid.pdf","application/pdf","%PDF-broken".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThatThrownBy(()->f.service.saveGroup(f.actor,application(),List.of(),invalid)).hasMessage("simpleGroup.error.document");
    }
    @Test void firstPaymentDateIsEnteredAtFundingAndCannotBeChangedLater(){
        var form=application();form.setFirstPaymentDate(DAY.plusDays(9));
        UUID loan=f.service.saveGroup(f.actor,form,List.of(),paper());
        assertThat(f.jdbc.queryForObject("select first_repayment_date from loan_applications where id=?",LocalDate.class,loan)).isNull();
        var post=f.post(loan,"5000000.00","D-DATE");post.setEffectiveDate(DAY);
        assertThatThrownBy(()->f.service.disburse(f.actor,post)).hasMessage("recording.error.date");
        post.setFirstPaymentDate(DAY);assertThatThrownBy(()->f.service.disburse(f.actor,post)).hasMessage("recording.error.date");
        post.setFirstPaymentDate(DAY.plusDays(3));f.service.disburse(f.actor,post);
        assertThat(f.jdbc.queryForObject("select first_repayment_date from loan_applications where id=?",LocalDate.class,loan)).isEqualTo(DAY.plusDays(3));
        assertThatThrownBy(()->f.jdbc.update("update loan_applications set first_repayment_date=? where id=?",DAY.plusDays(4),loan)).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void firstPaymentDateCannotBeSetDuringReview(){
        UUID loan=record();f.approve(loan);
        assertThatThrownBy(()->f.jdbc.update("update loan_applications set first_repayment_date=? where id=?",DAY.plusDays(3),loan)).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void exactRetriesReuseTheLoanAndChangedRetriesAreRejected(){var form=application();var paper=paper();UUID first=f.service.saveGroup(f.actor,form,List.of(),paper);assertThat(f.service.saveGroup(f.actor,form,List.of(),paper)).isEqualTo(first);form.setPrincipal(new BigDecimal("4000000.00"));assertThatThrownBy(()->f.service.saveGroup(f.actor,form,List.of(),paper)).hasMessage("simpleGroup.error.changed");}
    @Test void missingAgreementConfirmationCannotCreateAContract(){var form=application();form.getGroupApplication().setChecked(false);assertThatThrownBy(()->f.service.saveGroup(f.actor,form,List.of(),paper())).hasMessage("simpleGroup.error.signatures");assertThat(f.jdbc.queryForObject("select count(*) from staff_group_loan where sacco_id=?",Integer.class,f.institution)).isZero();}
    @Test void changedRosterRequiresFreshEvidence(){var form=application();client("Extra",true);assertThatThrownBy(()->f.service.saveGroup(f.actor,form,List.of(),paper())).hasMessage("simpleGroup.error.changed");}
    @Test void groupCanBeRecordedWithMissingIncome(){
        client("Unrecorded",false);client("Missing",false);
        UUID loan=f.service.saveGroup(f.actor,application(),List.of(),null);
        assertThat(f.jdbc.queryForObject("select count(*) from staff_group_borrower where loan_id=? and income is null",Integer.class,loan)).isEqualTo(2);
    }
    @Test void newGroupAssessmentsStoreOnlyLedgerObligations(){
        UUID loan=f.service.saveGroup(f.actor,application(),List.of(),null);
        assertThat(f.jdbc.queryForObject("select count(*) from staff_group_borrower where loan_id=? and expenses is null",Integer.class,loan)).isEqualTo(5);
        assertThat(f.jdbc.queryForObject("select snapshot->>'debtBasis' from staff_group_loan where loan_id=?",String.class,loan))
            .isEqualTo("MANUAL_REVIEW");
        assertThat(f.jdbc.queryForObject("select jsonb_exists(snapshot,'outsideDebts') from staff_group_loan where loan_id=?",Boolean.class,loan)).isFalse();
    }
    @Test void oneBatchPostsIndividualAndJointReceiptsWithTheActualPayer() throws Exception {
        f.seedHistoricalPolicy();
        UUID individual=f.disbursed("D-BATCH-INDIVIDUAL");
        UUID joint=fund();
        nextDay();
        var batch=f.batches().create(f.actor,UUID.randomUUID());
        var choices=f.batches().templateLoans(f.actor,batch,"");
        var personal=choices.stream().filter(loan->loan.id().equals(individual)).findFirst().orElseThrow();
        var groupLoan=choices.stream().filter(loan->loan.id().equals(joint)).findFirst().orElseThrow();
        assertThat(personal.payerRequired()).isFalse();
        assertThat(groupLoan.payerRequired()).isTrue();
        var date=DAY.plusDays(2);
        var amount=new BigDecimal("100.00");
        var one=new com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.ImportRow(3,personal.number(),amount,date,
            "PERSONAL-001",personal.clientId());
        var missing=new com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.ImportRow(4,groupLoan.number(),amount,date,
            "GROUP-001",groupLoan.clientId());
        assertThatThrownBy(()->f.batches().importDrafts(f.actor,batch,f.cash,List.of(one,missing)))
            .hasMessage("batch.error.importPayer");
        assertThat(f.batches().get(f.actor,batch).receipts()).isZero();
        var both=new com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.ImportRow(4,groupLoan.number(),amount,date,
            "GROUP-001",groupLoan.clientId(),"Asha, treasurer");
        assertThat(f.batches().importDrafts(f.actor,batch,f.cash,List.of(one,both))).isEqualTo(2);
        f.processBatch(batch,false);
        assertThat(f.batches().get(f.actor,batch).ready()).isEqualTo(2);
        f.processBatch(batch,true);
        assertThat(f.batches().get(f.actor,batch).posted()).isEqualTo(2);
        var row=f.batches().items(f.actor,batch,0,"POSTED").rows().stream()
            .filter(item->groupLoan.clientId().equals(item.form().getClientId())).findFirst().orElseThrow();
        assertThat(f.receiptService().find(f.actor,row.receiptId()).orElseThrow().payer()).isEqualTo("Asha, treasurer");
    }

    @Test void oneGroupInstalmentReceivesFourHundredThousandThenAnotherHundredThousand(){
        UUID loan=fund();nextDay();assertThat(f.service.detail(f.actor,loan).loan().arrears()).isEqualByComparingTo("500000.00");
        pay(loan,"400000.00","Asha and three group borrowers");assertThat(f.service.detail(f.actor,loan).loan().arrears()).isEqualByComparingTo("100000.00");
        pay(loan,"100000.00","Rehema covering the group shortfall");assertThat(f.service.detail(f.actor,loan).loan().arrears()).isZero();assertThat(f.service.detail(f.actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("4500000.00");
        assertThat(f.jdbc.queryForObject("select count(*) from loan_ledgers where loan_application_id=?",Integer.class,loan)).isEqualTo(1);
        var exposure=f.context.getBean(SharedCreditExposureService.class).summary(f.institution,clients.getFirst(),"B1");assertThat(exposure.active()).isEqualTo(1);assertThat(exposure.liability()).isEqualByComparingTo("4500000.00");
        assertThat(new com.sacco.mvp.grouplending.repository.SimpleGroupLoanRepository(f.jdbc).monthlyDebt(f.actor,group)).isEqualByComparingTo("500000.00");
    }
    @Test void oneSigningDateAndProfileReferencesAreFrozenForEveryBorrower(){
        UUID loan=record();assertThat(service.contract(f.actor,loan).orElseThrow().borrowers()).allSatisfy(b->{assertThat(b.signedOn()).isEqualTo(DAY);assertThat(b.evidence()).startsWith("CLIENT_PROFILE:");});
        assertThat(f.jdbc.queryForObject("select count(*) from staff_group_borrower b join client_onboarding_revision r on r.id=b.profile_revision where b.loan_id=? and b.evidence='CLIENT_PROFILE:'||r.id::text",Integer.class,loan)).isEqualTo(5);
    }
    @Test void missingFutureOrEarlierCommonSigningDatesCannotRecordTheLoan(){
        for(var date:Arrays.asList(null,DAY.plusDays(1),DAY.minusDays(1))){var form=application();form.getGroupApplication().setSignedOn(date);assertThatThrownBy(()->f.service.saveGroup(f.actor,form,List.of(),paper())).hasMessage("simpleGroup.error.signatures");}
    }
    @Test void clientDocumentsAndProfileProvenanceAreReusedWithoutStaffIncomeReferences(){
        UUID client=clients.getFirst();UUID document=activityDocument(client,null,activityImage());
        UUID loan=record();String checksum=f.jdbc.queryForObject("select u.sha256 from client_onboarding_document d join stored_uploads u on u.id=d.upload_id where d.id=?",String.class,document);
        assertThat(f.jdbc.queryForMap("select income_source,evidence from staff_group_borrower where loan_id=? and client_id=?",loan,client))
            .containsEntry("income_source","CLIENT:"+client).containsEntry("evidence","CLIENT_DOCUMENT:"+checksum);
        assertThat(f.jdbc.queryForObject("select evidence from staff_group_borrower where loan_id=? and client_id=?",String.class,loan,clients.get(1))).startsWith("CLIENT_PROFILE:");
        assertThat(f.jdbc.queryForObject("select form_data::text from loan_applications where id=?",String.class,loan)).contains("DECLARED");
        assertThatThrownBy(()->service.setup(f.operator("B2"),group)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
    @Test void expiredDocumentsUseRecordedProfileProvenanceWithoutClaimingVerification(){
        UUID client=clients.getFirst();activityDocument(client,DAY,activityImage());
        var clock=f.context.getBean(ApplicationClock.class);when(clock.today()).thenReturn(DAY.plusDays(1));
        UUID loan=record();assertThat(f.jdbc.queryForObject("select evidence from staff_group_borrower where loan_id=? and client_id=?",String.class,loan,client)).startsWith("CLIENT_PROFILE:");
    }
    @Test void duplicateSavedIncomeDocumentsCannotMultiplyTheSameIncome(){
        var shared=activityImage();activityDocument(clients.get(0),null,shared);activityDocument(clients.get(1),null,shared);
        assertThat(record()).isNotNull();
    }
    @Test void olderDraftDatesAreReusedOnlyWhenAllSignersAgree(){
        var json=f.context.getBean(tools.jackson.databind.ObjectMapper.class);UUID id=service.saveDraft(f.actor,application(),List.of(),paper());
        var tree=(tools.jackson.databind.node.ObjectNode)json.readTree(f.jdbc.queryForObject("select form_data::text from staff_group_draft where id=?",String.class,id));
        ((tools.jackson.databind.node.ObjectNode)tree.get("groupApplication")).remove("signedOn");var signers=((tools.jackson.databind.node.ObjectNode)tree.get("groupApplication")).putArray("signers");
        for(var client:clients)signers.addObject().put("clientId",client.toString());
        for(var signer:signers)((tools.jackson.databind.node.ObjectNode)signer).put("signedOn",DAY.toString());
        f.jdbc.update("update staff_group_draft set form_data=?::jsonb where id=?",json.writeValueAsString(tree),id);assertThat(service.draft(f.actor,id).getGroupApplication().getSignedOn()).isEqualTo(DAY);
        ((tools.jackson.databind.node.ObjectNode)signers.get(0)).put("signedOn",DAY.minusDays(1).toString());
        f.jdbc.update("update staff_group_draft set form_data=?::jsonb where id=?",json.writeValueAsString(tree),id);assertThat(service.draft(f.actor,id).getGroupApplication().getSignedOn()).isNull();
    }
    @Test void independentReversalRestoresTheGroupShortfall(){UUID loan=fund();nextDay();pay(loan,"400000.00","Asha");var covered=pay(loan,"100000.00","Rehema");assertThatThrownBy(()->f.service.reverse(f.actor,covered.id(),UUID.randomUUID(),DAY.plusDays(2),"Wrong payment")).isInstanceOf(IllegalArgumentException.class);f.service.reverse(f.operator("B1"),covered.id(),UUID.randomUUID(),DAY.plusDays(2),"Synthetic independent correction");assertThat(f.service.detail(f.actor,loan).loan().arrears()).isEqualByComparingTo("100000.00");}
    @Test void accountChangesDoNotRewriteTheSignedLoan(){UUID loan=record();String before=service.contract(f.actor,loan).orElseThrow().destination();configure("GROUP-ACCOUNT-2");assertThat(service.contract(f.actor,loan).orElseThrow().destination()).isEqualTo(before);assertThat(service.setup(f.actor,group).identifier()).isEqualTo("GROUP-ACCOUNT-2");}
    @Test void foreignBranchesCannotReadTheGroupOrItsContract(){UUID loan=record();var foreign=f.operator("B2");assertThatThrownBy(()->service.setup(foreign,group)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);assertThat(service.contract(foreign,loan)).isEmpty();assertThatThrownBy(()->service.document(foreign,loan)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);}
    @Test void recordedEvidenceIsAppendOnly(){UUID loan=record();assertThatThrownBy(()->f.jdbc.update("update staff_group_borrower set debt=0 where loan_id=?",loan)).isInstanceOf(org.springframework.dao.DataAccessException.class);assertThatThrownBy(()->f.jdbc.update("delete from staff_group_loan where loan_id=?",loan)).isInstanceOf(org.springframework.dao.DataAccessException.class);}
    @Test void withdrawalPreservesTheUnfundedContractAndReleasesThePendingObligation(){UUID loan=record();var records=new com.sacco.mvp.accounting.loans.repository.LoanRecordingRepository(f.jdbc);var current=records.groupLoan(f.actor,loan,false);UUID key=UUID.randomUUID();f.service.withdrawGroup(f.actor,loan,key,current.status(),current.termsHash(),"Replace the application");f.service.withdrawGroup(f.actor,loan,key,current.status(),current.termsHash(),"Replace the application");assertThat(f.jdbc.queryForObject("select status from loan_applications where id=?",String.class,loan)).isEqualTo("WITHDRAWN");assertThat(service.contract(f.actor,loan)).isPresent();assertThat(f.context.getBean(SharedCreditExposureService.class).summary(f.institution,clients.getFirst(),"B1").pending()).isZero();}
    @Test void fundedLoansCannotBeWithdrawn(){UUID loan=fund();var current=new com.sacco.mvp.accounting.loans.repository.LoanRecordingRepository(f.jdbc).groupLoan(f.actor,loan,false);assertThatThrownBy(()->f.service.withdrawGroup(f.actor,loan,UUID.randomUUID(),current.status(),current.termsHash(),"Not allowed")).isInstanceOf(org.springframework.dao.DataAccessException.class);}
    @Test void removingARetainedAgreementCannotSilentlyRestoreItOnRecording(){
        UUID id=service.saveDraft(f.actor,application(),List.of(),paper());var edit=service.draft(f.actor,id);edit.getGroupApplication().setRemoveAgreement(true);edit.getGroupApplication().setChecked(true);
        assertThat(service.draftFiles(f.actor,edit,List.of(),null).agreement()).isNull();
        service.saveDraft(f.actor,edit,List.of(),null);assertThat(service.draftDocuments(f.actor,id)).isEmpty();
        var restored=service.draft(f.actor,id);assertThat(restored.getGroupApplication().isRemoveAgreement()).isFalse();
        restored.getGroupApplication().setChecked(true);
        var loan=f.service.saveGroup(f.actor,restored,List.of(),null);
        assertThat(service.contract(f.actor,loan).orElseThrow().agreementAvailable()).isFalse();
    }
    @Test void groupDraftsKeepUploadedEvidenceAndNeedFreshConfirmation()throws Exception{var form=application();var pdf=paper();UUID id=service.saveDraft(f.actor,form,List.of(),pdf);var restored=service.draft(f.actor,id);assertThat(restored.getGroupApplication().isChecked()).isFalse();assertThat(service.draftDocuments(f.actor,id)).hasSize(1);assertThat(service.draftDocument(f.actor,id,0).bytes()).isEqualTo(pdf.getBytes());}
    @Test void everyJointBorrowerIsExcludedFromIndependentApproval(){UUID loan=record();for(UUID client:clients)assertThat(f.jdbc.queryForObject("select loan_group_related(?,?)",Boolean.class,loan,client)).isTrue();assertThat(f.jdbc.queryForObject("select loan_group_related(?,?)",Boolean.class,loan,f.actor.getMemberId())).isFalse();}
    @Test void staffRegistrationAndMembershipRetriesCreateOneClientAndOneMembership(){
        var c=new CreateForm();c.getProfile().setFirstName("Repeat");c.getProfile().setLastName("Test");c.getProfile().setPhone("+255712"+String.format("%06d",++phone));c.setEnrollGroupId(group);var onboarding=f.context.getBean(OnboardingService.class);UUID id=onboarding.create(f.actor,c);assertThat(onboarding.create(f.actor,c)).isEqualTo(id);assertThat(f.jdbc.queryForObject("select count(*) from lending_group_member where group_id=? and client_id=?",Integer.class,group,id)).isEqualTo(1);
    }
    @Test void aLeaderMustBeAnActiveClientInThisGroup(){var setup=service.setup(f.actor,group);var change=new SetupForm();change.setExpectedVersion(setup.version());change.setLeaderId(f.client);change.setChecked(true);assertThatThrownBy(()->service.configure(f.actor,group,change)).hasMessage("simpleGroup.error.leader");}
    @Test void concurrentApplicationRetriesReturnOneContract()throws Exception{
        var form=application();var pdf=paper();try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)){var gate=new java.util.concurrent.CountDownLatch(1);var first=pool.submit(()->{gate.await();return f.service.saveGroup(f.actor,form,List.of(),pdf);});var second=pool.submit(()->{gate.await();return f.service.saveGroup(f.actor,form,List.of(),pdf);});gate.countDown();assertThat(first.get(90,java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(second.get(90,java.util.concurrent.TimeUnit.SECONDS));}
        assertThat(f.jdbc.queryForObject("select count(*) from staff_group_loan where sacco_id=?",Integer.class,f.institution)).isEqualTo(1);
    }
    @Test void duplicateMemberPaymentPostsOnce(){UUID loan=fund();nextDay();var payment=f.post(loan,"400000.00","P-DUPLICATE");payment.setEffectiveDate(DAY.plusDays(2));payment.setSharedPayer("Asha");var first=f.service.repay(f.actor,payment);assertThat(f.service.repay(f.actor,payment).id()).isEqualTo(first.id());assertThat(f.service.detail(f.actor,loan).loan().arrears()).isEqualByComparingTo("100000.00");}
    @Test void fullEarlyPaymentAndIndependentReversalKeepOneContract(){UUID loan=fund();nextDay();var paid=pay(loan,"5000000.00","Group treasurer");assertThat(f.service.detail(f.actor,loan).loan().outstandingPrincipal()).isZero();f.service.reverse(f.operator("B1"),paid.id(),UUID.randomUUID(),DAY.plusDays(2),"Wrong settlement");assertThat(f.service.detail(f.actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("5000000.00");assertThat(f.jdbc.queryForObject("select count(*) from staff_group_loan where loan_id=?",Integer.class,loan)).isEqualTo(1);}
    @Test void allPostingRowsReconcileToOneGroupLedger(){UUID loan=fund();nextDay();pay(loan,"400000.00","Asha");pay(loan,"100000.00","Rehema");assertThat(f.jdbc.queryForObject("select sum(debit-credit) from gl_journal_line where sacco_id=?",BigDecimal.class,f.institution)).isZero();assertThat(f.jdbc.queryForObject("select count(*) from staff_group_funding where loan_id=?",Integer.class,loan)).isEqualTo(1);}
    @Test void materialDraftChangesCannotReuseOldSignedEvidence(){var form=application();UUID id=service.saveDraft(f.actor,form,List.of(),paper());var restored=service.draft(f.actor,id);restored.getGroupApplication().setChecked(true);restored.setPrincipal(new BigDecimal("4000000.00"));assertThatThrownBy(()->f.service.saveGroup(f.actor,restored,List.of(),null)).hasMessage("simpleGroup.error.freshAgreement");service.saveDraft(f.actor,restored,List.of(),null);assertThat(service.draftDocuments(f.actor,id)).isEmpty();}
    @Test void draftCreationRetriesReuseTheDraft(){var form=application();var pdf=paper();UUID id=service.saveDraft(f.actor,form,List.of(),pdf);assertThat(service.saveDraft(f.actor,form,List.of(),pdf)).isEqualTo(id);assertThat(service.draftDocuments(f.actor,id)).hasSize(1);}
    @Test void anUnidentifiedPayerCannotReduceTheBalance(){UUID loan=fund();nextDay();assertThatThrownBy(()->pay(loan,"100000.00","")).isInstanceOf(IllegalArgumentException.class);assertThat(f.service.detail(f.actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("5000000.00");}
    @Test void reportsCountTheGroupOnceAndRecognizeItsPostedOrigin(){
        UUID loan=fund();nextDay();pay(loan,"400000.00","Asha");var named=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(f.jdbc);
        var clock=f.context.getBean(ApplicationClock.class);
        var owners=f.context.getBean(com.sacco.mvp.clients.onboarding.service.OnboardingService.class);
        for(UUID member:clients){
            var change=LoanRecordingPostgresTest.officerChange(member,f.actor.getMemberId(),0);
            owners.assignOfficer(f.actor,member,UUID.randomUUID(),change);
        }
        var reports=new com.sacco.mvp.accounting.reports.ManagementReportRepository(named);var reportParameters=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(DAY,DAY.plusDays(2),clock.now(),null,null,null,"",0);
        var byOfficer=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(DAY,DAY.plusDays(2),reportParameters.cutoff(),null,null,null,"",0,null,f.actor.getMemberId());
        var monthlyKind=com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.MONTHLY_DISBURSEMENT_BY_AGE_GENDER;
        var monthly=reports.read(f.actor,monthlyKind,reportParameters,false);
        assertThat(monthly.rows()).singleElement().satisfies(row->{
            assertThat(row).containsEntry("loanId",f.service.detail(f.actor,loan).loan().number())
                .containsEntry("ageStatus","NOT_APPLICABLE").doesNotContainKey("gender");
            assertThat((BigDecimal)row.get("loanCount")).isEqualByComparingTo("1");
            assertThat((BigDecimal)row.get("totalPrincipal")).isEqualByComparingTo("5000000.00");
        });
        var genders=reports.read(f.actor,monthlyKind,reportParameters.withBreakdown(
            com.sacco.mvp.accounting.management.dto.ManagementReports.DisbursementBreakdown.GENDER),false);
        assertThat(genders.rows()).singleElement().satisfies(row->assertThat(row)
            .containsEntry("gender","NOT_APPLICABLE").doesNotContainKey("loanId"));
        assertThat(genders.totals()).isEqualTo(monthly.totals());
        for(var kind:List.of(com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.DISBURSED_LOANS_AUDIT,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.LOAN_PORTFOLIO,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.LOAN_REPAYMENT_TRANSACTIONS)){
            assertThat(reports.read(f.actor,kind,byOfficer,false).count()).as(kind.name()).isZero();
            var data=reports.read(f.actor,kind,reportParameters,false);assertThat(data.excluded()).isZero();
            if(kind==com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.LOAN_PORTFOLIO)assertThat(data.totals().get("principalBalance")).isEqualByComparingTo("4600000.00");
            assertThat(data.rows()).singleElement().satisfies(row->assertThat(row)
                .containsEntry("loanId",f.service.detail(f.actor,loan).loan().number())
                .containsEntry("loanApplicationId",loan).containsEntry("recordedLoanId",loan));
        }
    }
    @Test void aRecordedJointLoanIsNotCountedFiveTimesInTheNextGroupBudget(){fund();f.jdbc.update("update loan_product_settings set allow_application_with_active_loan=true,maximum_active_loans=3 where id=?",f.product);UUID next=record();assertThat(f.jdbc.queryForObject("select (form_data->>'otherDebt')::numeric from loan_applications where id=?",BigDecimal.class,next)).isEqualByComparingTo("500000.00");}
    @Test void paymentCorrectionDoesNotReassessAnAlreadyFundedContractAfterAClientMoves(){UUID loan=fund();nextDay();var paid=pay(loan,"5000000.00","Group treasurer");f.jdbc.update("update members set station_id='B2' where id=?",clients.getFirst());f.service.reverse(f.operator("B1"),paid.id(),UUID.randomUUID(),DAY.plusDays(2),"Independent correction of funded history");assertThat(f.service.detail(f.actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("5000000.00");}
    @Test void theOrdinaryReceiptUsesOneJointBorrowerAndTheActualPayer(){
        UUID loan=fund();nextDay();UUID party=f.service.detail(f.actor,loan).loan().clientId();var form=f.receiptForm(loan);form.setClientId(party);form.setEffectiveDate(DAY.plusDays(2));form.setLoanPayer("Rehema / group payment");form.getRows().getFirst().setAmount(new BigDecimal("400000.00"));
        var receipt=f.receiptService().post(f.actor,form);assertThat(receipt.payer()).isEqualTo(form.getLoanPayer());assertThat(receipt.rows()).hasSize(1);assertThat(receipt.rows().getFirst().sharedBenefits()).isEmpty();assertThat(f.receiptService().post(f.actor,form).header().id()).isEqualTo(receipt.header().id());assertThat(f.service.statement(f.actor,party,0).principal()).isEqualByComparingTo("4600000.00");
        var checker=f.operator("B1");var claims=EnumSet.allOf(com.sacco.mvp.domain.UserClaim.class);claims.remove(com.sacco.mvp.domain.UserClaim.GROUP_LENDING_REVERSE);when(f.context.getBean(UserClaimService.class).effectiveClaims(eq(checker.getMemberId()),anyCollection(),anyBoolean())).thenReturn(claims);assertThat(f.receiptService().canReverse(checker,receipt)).isFalse();
    }
    @Test void aPaymentCannotBeBackdatedBeforeAnAlreadyPostedPayment(){UUID loan=fund();nextDay();pay(loan,"400000.00","Asha");var backdated=f.post(loan,"100000.00","P-BACKDATED");backdated.setEffectiveDate(DAY.plusDays(1));backdated.setSharedPayer("Rehema");assertThatThrownBy(()->f.service.repay(f.actor,backdated)).isInstanceOf(IllegalArgumentException.class);assertThat(f.service.detail(f.actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("4600000.00");}
    @Test void concurrentPaymentRetriesPostOneJournal()throws Exception{
        UUID loan=fund();nextDay();var payment=f.post(loan,"400000.00","P-CONCURRENT");payment.setEffectiveDate(DAY.plusDays(2));payment.setSharedPayer("Asha");try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)){var gate=new java.util.concurrent.CountDownLatch(1);var first=pool.submit(()->{gate.await();return f.service.repay(f.actor,payment).id();});var second=pool.submit(()->{gate.await();return f.service.repay(f.actor,payment).id();});gate.countDown();assertThat(first.get(90,java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(second.get(90,java.util.concurrent.TimeUnit.SECONDS));}assertThat(f.jdbc.queryForObject("select count(*) from gl_journal where sacco_id=?",Integer.class,f.institution)).isEqualTo(2);
    }
    @Test void changedPaymentAccountInvalidatesAnUnsubmittedRosterRevision(){var form=application();configure("CHANGED-ACCOUNT");assertThatThrownBy(()->f.service.saveGroup(f.actor,form,List.of(),paper())).hasMessage("simpleGroup.error.changed");}
    @Test void endingMembershipKeepsTheSignedRosterAndJointObligation(){UUID loan=record();var frozen=service.contract(f.actor,loan).orElseThrow();var setup=service.setup(f.actor,group);var membership=groups.members(f.actor,group,0,"startsOn_desc").rows().stream().filter(x->x.clientId().equals(setup.leaderId())).findFirst().orElseThrow();groups.endMember(f.actor,group,membership.id(),DAY,"Left after signing");assertThat(service.setup(f.actor,group).leaderId()).isNull();assertThat(service.contract(f.actor,loan).orElseThrow().leader()).isEqualTo(frozen.leader());assertThat(service.contract(f.actor,loan).orElseThrow().borrowers()).hasSize(5);assertThat(f.context.getBean(SharedCreditExposureService.class).summary(f.institution,setup.leaderId(),"B1").pending()).isEqualTo(1);}
    @Test void extraGuarantorsAreOptionalWithAnIndividualProductMinimum(){
        f.jdbc.update("update loan_product_settings set guarantors_required=1 where id=?",f.product);
        UUID loan=record();
        assertThat(f.jdbc.queryForObject("select required_guarantors from loan_applications where id=?",Integer.class,loan)).isZero();
        assertThat(f.jdbc.queryForObject("select staff_group_guarantees_ready(?)",Boolean.class,loan)).isTrue();
    }
    @Test void requiredIdentityVerificationCannotBeSkippedForAGroup(){f.jdbc.update("insert into lending_credit_policy(id,sacco_id,station_id,revision,capacity_required,collateral_required,reference,request_key,payload_hash,actor_id,recorded_at,reminders_enabled,kyc_required) values(?,?,?,1,false,false,'Synthetic identity policy',?,?,?,?,false,true)",UUID.randomUUID(),f.institution,"B1",UUID.randomUUID(),"0".repeat(64),f.actor.getMemberId(),f.context.getBean(ApplicationClock.class).now());assertThatThrownBy(()->record()).isInstanceOf(IllegalArgumentException.class).hasMessageStartingWith("kyc.error.");}
    @Test void jointCreditRiskTracksOnlyTheUncoveredDuePayment(){
        var today=LocalDate.now(ZoneId.of("Africa/Dar_es_Salaam"));var clock=f.context.getBean(ApplicationClock.class);when(clock.today()).thenReturn(today);when(clock.now()).thenReturn(today.atTime(12,0).atOffset(ZoneOffset.ofHours(3)));var form=application();UUID loan=f.service.saveGroup(f.actor,form,List.of(),paper());var funding=f.post(loan,"5000000.00","D-RISK");funding.setEffectiveDate(DAY);funding.setFirstPaymentDate(today.minusDays(1));f.service.disburse(f.actor,funding);var credit=f.context.getBean(SharedCreditExposureService.class);assertThat(credit.summary(f.institution,clients.getFirst(),"B1").risk()).isEqualTo(1);
        for(var amount:List.of("400000.00","100000.00")){var payment=f.post(loan,amount,"P-RISK-"+amount);payment.setEffectiveDate(today);payment.setSharedPayer("Group treasurer");f.service.repay(f.actor,payment);}assertThat(credit.summary(f.institution,clients.getFirst(),"B1").risk()).isZero();assertThat(f.jdbc.queryForObject("select status from loan_applications where id=?",String.class,loan)).isEqualTo("DISBURSED");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void aSeparateSignedGuarantorKeepsItsOwnCapacityAndNoBorrowerShare(boolean openEnded){
        var registration=new CreateForm();registration.getProfile().setFirstName("External");registration.getProfile().setLastName("Guarantor");registration.getProfile().setPhone("+255712"+String.format("%06d",++phone));UUID guarantor=f.context.getBean(OnboardingService.class).create(f.actor,registration);
        f.jdbc.update("update loan_product_settings set guarantors_required=1 where id=?",f.product);var form=application();if(form.getApplicationDetails()==null)form.setApplicationDetails(new ApplicationDetails());
        var person=new com.sacco.mvp.clients.applications.dto.ClientApplicationDtos.Guarantor();person.setFullName("External Guarantor");person.setClientNumber(f.jdbc.queryForObject("select member_no from members where id=?",String.class,guarantor));person.setGuaranteeBudget(new BigDecimal("10000000.00"));person.setGuaranteeEvidence("Synthetic checked independent guarantee capacity");person.setSignedOn(DAY);form.getApplicationDetails().getGuarantors().add(person);form.getApplicationDetails().setDocumentTypes(List.of("GUARANTOR_CONSENT"));form.getApplicationDetails().setDocumentNames(List.of("Synthetic signed external guarantee"));
        var evidence=new com.sacco.mvp.accounting.loans.service.LoanRecordingEvidenceService(new com.sacco.mvp.accounting.loans.repository.LoanRecordingRepository(f.jdbc),f.context.getBean(com.sacco.mvp.accounting.service.GeneralLedgerService.class),new com.sacco.mvp.service.FormSchemaService(f.context.getBean(com.sacco.mvp.repository.LoanProductSettingRepository.class),f.context.getBean(tools.jackson.databind.ObjectMapper.class)),new com.sacco.mvp.service.LoanProductRequiredAttachmentService(f.context.getBean(com.sacco.mvp.repository.LoanProductRequiredAttachmentRepository.class)),mock(com.sacco.mvp.clients.applications.service.ClientApplicationService.class),f.context.getBean(OnboardingService.class));
        if(openEnded){
            f.jdbc.update("update loan_product_settings set interest_method='REDUCING_BALANCE',monthly_minimum=true,interest_accrual_mode='DAILY' where id=?",f.product);
            form.setMonthlyPrincipalMinimum(new BigDecimal("100000.00"));
            person.setSignedAmountCap(new BigDecimal("500000.00"));
        }
        Object target=org.springframework.test.util.AopTestUtils.getUltimateTargetObject(f.service);Object previous=org.springframework.test.util.ReflectionTestUtils.getField(target,"evidence");org.springframework.test.util.ReflectionTestUtils.setField(target,"evidence",evidence);
        try{
            f.service.validateStep(f.actor,application(),"guarantors",List.of(),null);
            f.service.validateStep(f.actor,form,"loan",List.of(),null);
            var consent=paper();
            person.setGuaranteeBudget(new BigDecimal("1.00"));
            assertThatThrownBy(()->f.service.validateStep(f.actor,form,"attachments",List.of(consent),null))
                .isInstanceOfSatisfying(com.sacco.mvp.accounting.loans.service.LoanRecordingEvidenceService.FieldValidation.class,
                    error->assertThat(error.field()).isEqualTo("applicationDetails.guarantors[0].guaranteeBudget"));
            person.setGuaranteeBudget(new BigDecimal("10000000.00"));
            f.service.validateStep(f.actor,form,"guarantors",List.of(),null);
            f.service.validateStep(f.actor,form,"collateral",List.of(),null);
            assertThatThrownBy(()->f.service.validateStep(f.actor,form,"attachments",List.of(),null))
                .hasMessage("recording.error.guarantorConsentAttachment");
            f.service.validateStep(f.actor,form,"attachments",List.of(consent),null);
            assertThat(f.jdbc.queryForObject("select count(*) from staff_group_loan where sacco_id=?",Integer.class,f.institution)).isZero();
            UUID loan=f.service.saveGroup(f.actor,form,List.of(consent),null);
            assertThat(f.jdbc.queryForObject("select count(*) from staff_group_guarantor where loan_id=? and client_id=?",Integer.class,loan,guarantor)).isEqualTo(1);
            if(openEnded)assertThat(f.jdbc.queryForObject("select amount_cap from staff_group_guarantor where loan_id=?",BigDecimal.class,loan)).isEqualByComparingTo("500000");
            assertThat(service.contract(f.actor,loan).orElseThrow().borrowers()).hasSize(5);
            assertThat(f.jdbc.queryForObject("select loan_group_related(?,?)",Boolean.class,loan,guarantor)).isTrue();
            assertThat(service.guaranteesReady(f.actor,loan)).isTrue();
        }finally{org.springframework.test.util.ReflectionTestUtils.setField(target,"evidence",previous);}
    }

    @Test void draftRetriesCannotReplaceEvidenceWithDifferentBytes()throws Exception{
        var form=application();var pdf=paper();UUID id=service.saveDraft(f.actor,form,List.of(),pdf);var bytes=java.util.Arrays.copyOf(pdf.getBytes(),pdf.getBytes().length+1);bytes[bytes.length-1]='\n';var changed=new MockMultipartFile("groupAgreement",pdf.getOriginalFilename(),"application/pdf",bytes);
        assertThatThrownBy(()->service.saveDraft(f.actor,form,List.of(),changed)).hasMessage("simpleGroup.error.changed");assertThat(service.draftDocument(f.actor,id,0).bytes()).isEqualTo(pdf.getBytes());
        var edit=service.draft(f.actor,id);service.saveDraft(f.actor,edit,List.of(),pdf);assertThatThrownBy(()->service.saveDraft(f.actor,edit,List.of(),changed)).hasMessage("simpleGroup.error.changed");assertThat(service.draftDocument(f.actor,id,0).bytes()).isEqualTo(pdf.getBytes());
    }
}
