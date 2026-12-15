package com.sacco.mvp.accounting.loans;

import com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.*;
import com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.ImportRow;
import com.sacco.mvp.accounting.loans.repository.LoanRecordingRepository;
import com.sacco.mvp.accounting.loans.service.LoanRecordingService;
import com.sacco.mvp.accounting.loans.repository.LoanPostingAuthorizationRepository;
import com.sacco.mvp.accounting.loans.service.LoanPostingGuard;
import com.sacco.mvp.accounting.management.dto.ManagementReports.Kind;
import com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters;
import com.sacco.mvp.accounting.reports.ManagementReportRepository;
import com.sacco.mvp.accounting.repository.*;
import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.repository.*;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.orm.jpa.*;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import tools.jackson.databind.ObjectMapper;
import com.sacco.mvp.accounting.penalties.dto.Penalties;
import com.sacco.mvp.accounting.penalties.service.PenaltyPolicyService;
import com.sacco.mvp.accounting.penalties.service.PenaltyService;
import com.sacco.mvp.accounting.penalties.service.PenaltyService.Action;
import tools.jackson.databind.json.JsonMapper;
import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="MICROFINANCE_RECORDING_TEST_URL",matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/microfinance_(recording|flexible_repayment_[a-f0-9]{8})_test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LoanRecordingPostgresTest {
    static final LocalDate TODAY=LocalDate.of(2026,10,8);
    AnnotationConfigApplicationContext context;JdbcTemplate jdbc;LoanRecordingService service;LoanRepaymentLedgerService ledger;
    String institution;AppUserPrincipal actor;UUID client,product,cash,principal,interest;
    UUID statementLoanFamily;
    com.sacco.mvp.accounting.service.LoanReceiptService receiptService(){return context.getBean(com.sacco.mvp.accounting.service.LoanReceiptService.class);}
    com.sacco.mvp.accounting.dto.VoucherDtos.Form receiptForm(UUID... ids){var f=new com.sacco.mvp.accounting.dto.VoucherDtos.Form();f.setReceiptPurpose("LOAN_REPAYMENT");f.setEffectiveDate(TODAY);f.setClientId(client);f.setMoneyAccountId(cash);f.setInterestAccountId(interest);f.setReference("GROUP-"+UUID.randomUUID());var rows=new ArrayList<com.sacco.mvp.accounting.dto.VoucherDtos.RowForm>();for(var id:ids){var r=new com.sacco.mvp.accounting.dto.VoucherDtos.RowForm();r.setLoanId(id);r.setAmount(new BigDecimal("120.00"));r.setDescription("Loan collection");rows.add(r);}f.setRows(rows);return f;}
    UUID disbursed(String reference){var id=service.save(actor,form());service.disburse(actor,post(id,"1000.00",reference));return id;}
    UUID topUpSource(){var f=form();f.setMonths(2);var id=service.save(actor,f);service.disburse(actor,post(id,"1000.00","D-TOPUP-"+UUID.randomUUID()));return id;}
    UUID recordTopUp(UUID source){var f=form();f.setTopUpSourceLoanId(source);f.setApplicationDate(TODAY);f.setFirstPaymentDate(null);f.setPrincipal(new BigDecimal("1500.00"));f.setEvidence("Synthetic signed top-up agreement");return service.save(actor,f);}
    PostForm topUpPost(UUID loan){var f=post(loan,"1500.00","TOPUP-"+UUID.randomUUID());f.setFirstPaymentDate(TODAY.plusMonths(1));f.setInterestAccountId(interest);f.setEvidence("Synthetic signed top-up and verified bank transfer");var q=service.disbursementTopUp(actor,loan,TODAY).orElseThrow();f.setSettlementSequence(q.sequence());f.setSettlementPrincipal(q.principal());f.setSettlementInterest(q.interest());return f;}
    com.sacco.mvp.accounting.charges.service.LoanChargeService chargeService(){return context.getBean(com.sacco.mvp.accounting.charges.service.LoanChargeService.class);}
    UUID chargeAccount; UUID managementAccount; UUID processingAccount; UUID insuranceAccount;
    void chargePolicy(String timing){chargePolicy(timing,false,null);}
    void chargePolicy(String timing,boolean allowCustom,BigDecimal limit){
        chargeAccount=account("CHARGES","ASSET","DEBIT","POSTING","FEE_RECEIVABLE");
        managementAccount=account("APPLICATION-INCOME","INCOME","CREDIT","POSTING","INCOME");
        processingAccount=account("PROCESSING-INCOME","INCOME","CREDIT","POSTING","INCOME");
        insuranceAccount=account("INSURER","LIABILITY","CREDIT","POSTING","PAYABLE");
        var f=new com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.PolicyForm();f.setProductId(product);f.setEffectiveFrom(LocalDate.of(2026,1,1));f.setPolicyReference("Synthetic approved policy reference");f.setAgreementReference("Synthetic approved bilingual agreement");f.setInsurer("Synthetic licensed insurer");f.setInsurerVerification("Synthetic licence and premium evidence");f.setEnabled(true);f.setAllowCustom(allowCustom);f.setCustomManagementLimit(limit);
        f.setReceivableAccountId(chargeAccount);f.setApplicationAccountId(managementAccount);f.setProcessingAccountId(processingAccount);f.setInsuranceAccountId(insuranceAccount);f.setManagementTiming(com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Timing.valueOf(timing));f.setInsuranceTiming(com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Timing.valueOf(timing));chargeService().savePolicy(actor,f);
        jdbc.update("update loan_product_settings set application_fee=10,processing_fee_rate=0.01,insurance_rate=0.01 where id=?",product);
    }
    UUID chargedLoan(String... deductedKinds){
        var f=form();f.setInsurancePremium(new BigDecimal("10.00"));
        f.setInsuranceEvidence("Synthetic actual insurer premium 10.00 / "+UUID.randomUUID());f.setEvidence("Synthetic signed agreement");
        for(String kind:deductedKinds) f.getChargeMethods().put(kind,"DEDUCT");
        return service.save(actor,f);
    }
    PostForm chargedFunding(UUID id){var f=post(id,"1000.00","D-CHARGED-"+UUID.randomUUID());f.setEvidence("Synthetic signed agreement and bank transfer");return f;}
    List<com.sacco.mvp.accounting.statements.dto.StatementModels.Activity> statementActivity(UUID account){
        return statementActivity(account,EnumSet.allOf(UserClaim.class));
    }
    List<com.sacco.mvp.accounting.statements.dto.StatementModels.Activity> statementActivity(UUID account,Set<UserClaim> grants){
        var repository=new com.sacco.mvp.accounting.statements.repository.StatementRepository(jdbc);
        var period=new com.sacco.mvp.accounting.statements.dto.StatementModels.Parameters(LocalDate.of(2026,9,1),TODAY,false);
        var run=UUID.randomUUID();var cutoff=OffsetDateTime.now();repository.create(run,actor,period,cutoff,UUID.randomUUID());repository.capture(run,actor,period,cutoff);
        return repository.activity(run,account,period,0,5001,grants);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"WEEKS,WEEKLY,7,weeklyDate","BIWEEKS,BIWEEKLY,14,biweeklyDate"})
    void configuredInstallmentsUseExactDueDatesAndTheExistingRepaymentLedger(String unit, String frequency, int days, String dateError){
        jdbc.update("update loan_product_settings set tenure_unit=?,min_tenure=1,max_tenure=12 where id=?",unit,product);
        var record=form();
        record.setTenureValue(3);
        record.setTenureUnit("MONTHS");
        assertThatThrownBy(()->service.interestQuote(actor,record)).hasMessage("recording.error.tenureChanged");
        record.setTenureUnit(null);
        assertThat(service.interestQuote(actor,record).frequency()).isEqualTo(frequency);
        UUID loan=service.save(actor,record);
        var funding=post(loan,"1000.00","D-WEEKLY");
        var date=funding.getEffectiveDate();
        funding.setFirstPaymentDate(date.plusDays(8));
        assertThatThrownBy(()->service.disburse(actor,funding)).hasMessage("recording.error."+dateError);
        funding.setFirstPaymentDate(null);
        service.disburse(actor,funding);
        assertThat(jdbc.query("""
            select due_date from loan_ledger_installments where loan_application_id=? order by installment_number
            """,(rs,n)->rs.getObject(1,LocalDate.class),loan)).containsExactly(date.plusDays(days), date.plusDays(2L * days), date.plusDays(3L * days));
        assertThat(jdbc.queryForObject("select sum(principal) from loan_ledger_installments where loan_application_id=?",BigDecimal.class,loan))
            .isEqualByComparingTo("1000.00");
        var receipt=post(loan,"120.00","WEEKLY-RECEIPT");
        receipt.setInterestAccountId(interest);
        var posted=service.repay(actor,receipt);
        assertThat(service.reverse(operator("B1"),posted.id(),UUID.randomUUID(),TODAY,"Weekly receipt correction").id()).isNotNull();
        assertThat(jdbc.queryForObject("""
            select loan_contract_interest_fraction('PERIODIC',?,?,date '2026-09-01',date '2026-09-08',
              date '2026-09-15',date '2026-09-08',false)
            """,BigDecimal.class,unit,frequency)).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("""
            select loan_contract_interest_fraction('PERIODIC',?,?,date '2026-09-01',date '2026-09-08',
              date '2026-09-15',date '2026-09-09',false)
            """,BigDecimal.class,unit,frequency)).isEqualByComparingTo("1");
    }

    @Test void monthlyDisbursementUsesPostedCashAndContractTotalsWithoutReturningClientDetails(){
        chargePolicy("DEDUCT");
        var loan=chargedLoan();
        service.disburse(actor,chargedFunding(loan));
        var kind=com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.MONTHLY_DISBURSEMENT_BY_AGE_GENDER;
        var filters=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            LocalDate.of(2026,9,1),TODAY,OffsetDateTime.now(),null,null,null,"",0,product);
        var reports=new com.sacco.mvp.accounting.reports.ManagementReportRepository(
            new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        String loanId=service.detail(actor,loan).loan().number();
        var report=reports.read(actor,kind,filters,false);
        assertThat(report.rows()).singleElement().satisfies(row->{
            assertThat(row).containsEntry("groupName","2026-09").containsEntry("loanId",loanId)
                .containsEntry("loanApplicationId",loan).containsEntry("recordedLoanId",loan)
                .containsEntry("ageStatus","UNKNOWN").doesNotContainKeys("name","clientNumber","birthDate","gender","loanTypeCode");
            assertThat((BigDecimal)row.get("loanCount")).isEqualByComparingTo("1");
            assertThat((BigDecimal)row.get("netDisbursed")).isEqualByComparingTo("970.00");
            assertThat((BigDecimal)row.get("totalPrincipal")).isEqualByComparingTo("1000.00");
            assertThat((BigDecimal)row.get("scheduledPrincipalInterest"))
                .isEqualByComparingTo(new BigDecimal("1000.00").add((BigDecimal)row.get("totalInterest")));
        });
        assertThat(report.excluded()).isZero();
        assertThat(report.groups()).singleElement().satisfies(month->
            assertThat(month.totals().get("loanCount")).isEqualByComparingTo("1"));
        assertThat(reports.read(actor,kind,filters,true).totals()).isEqualTo(report.totals());
        assertThat(reports.read(institution,"B2",kind,filters,false).rows()).isEmpty();

        var revisionTime=filters.cutoff().plusSeconds(1);
        jdbc.update("""
            insert into client_onboarding_revision(id,client_id,sacco_id,station_id,sequence,mode,profile,request_key,payload_hash,actor_id,recorded_at)
            values (?,?,?,'B1',1,'RECORDED','{"birthDate":"2000-09-01","gender":"FEMALE"}'::jsonb,?,'fixture',?,?)
            """,UUID.randomUUID(),client,institution,UUID.randomUUID(),actor.getMemberId(),revisionTime);
        var gender=com.sacco.mvp.accounting.management.dto.ManagementReports.DisbursementBreakdown.GENDER;
        assertThat(reports.read(actor,kind,filters.withBreakdown(gender),false).rows()).singleElement()
            .satisfies(row->assertThat(row).containsEntry("gender","UNKNOWN")
                .doesNotContainKeys("loanId","loanApplicationId","recordedLoanId","name","clientNumber","birthDate","age","ageStatus"));
        var later=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            filters.from(),filters.through(),revisionTime.plusSeconds(1),null,null,null,"",0,product);
        assertThat(reports.read(actor,kind,later,false).rows().getFirst()).containsEntry("age",26);
        assertThat(reports.read(actor,kind,later.withBreakdown(gender),false).rows().getFirst()).containsEntry("gender","FEMALE");

        var request=adjustments().request(actor,adjustment(loan,"DISBURSEMENT_REVERSAL"));
        adjustments().decide(operator("B1"),request,UUID.randomUUID(),true,"Synthetic funding correction");
        assertThat(reports.read(actor,kind,later,false).rows()).isEmpty();
        assertThat(reports.read(actor,kind,later.withBreakdown(gender),false).rows()).isEmpty();
        var september=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            filters.from(),LocalDate.of(2026,9,30),later.cutoff(),null,null,null,"",0,product);
        assertThat(reports.read(actor,kind,september,false).rows()).hasSize(1);

        var secondLoan=chargedLoan();
        service.disburse(actor,chargedFunding(secondLoan));
        var bothLoans=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            september.from(),september.through(),OffsetDateTime.now(),null,null,null,"",0,product);
        var monthlyLoans=reports.read(actor,kind,bothLoans,false);
        assertThat(monthlyLoans.rows()).extracting(row->row.get("loanId"))
            .containsExactlyInAnyOrder(loanId,service.detail(actor,secondLoan).loan().number());
        assertThat(monthlyLoans.groups()).singleElement().satisfies(month->{
            assertThat(month.totals().get("loanCount")).isEqualByComparingTo("2");
            assertThat(month.totals().get("netDisbursed")).isEqualByComparingTo("1940.00");
        });
        var summaryFilters=bothLoans.withBreakdown(gender);
        var summary=reports.read(actor,kind,summaryFilters,false);
        assertThat(summary.rows()).singleElement().satisfies(row->{
            assertThat((BigDecimal)row.get("loanCount")).isEqualByComparingTo("2");
            assertThat((BigDecimal)row.get("netDisbursed")).isEqualByComparingTo("1940.00");
        });
        assertThat(summary.totals()).isEqualTo(monthlyLoans.totals());
        assertThat(reports.read(actor,kind,summaryFilters,true).rows()).isEqualTo(summary.rows());
        assertThat(reports.read(institution,"B2",kind,summaryFilters,false).rows()).isEmpty();
    }

    @Test void automaticVouchersUseThePostingSourceAndShareOneNumberAcrossReceiptRows(){
        chargePolicy("DEDUCT");
        UUID loan=chargedLoan();
        var funding=chargedFunding(loan);
        var funded=service.disburse(actor,funding);
        assertThat(service.disburse(actor,funding).id()).isEqualTo(funded.id());
        var assessment=jdbc.queryForObject("select journal_id from loan_charge_command where loan_id=? and kind='ASSESS'",UUID.class,loan);
        assertSystemVoucher(assessment,"JV","30.00");
        assertSystemVoucher(funded.journalId(),"PV","970.00");

        var repayment=post(loan,"120.00","DIRECT-RECEIPT");
        repayment.setInterestAccountId(interest);
        var paid=service.repay(actor,repayment);
        var correction=service.reverse(operator("B1"),paid.id(),UUID.randomUUID(),TODAY,"Cash correction");
        assertSystemVoucher(paid.journalId(),"RV","120.00");
        assertSystemVoucher(correction.journalId(),"RV","120.00");
        var receipt=receiptService().find(actor,paid.id()).orElseThrow();
        var corrected=receiptService().find(actor,correction.id()).orElseThrow();
        assertThat(receipt.linkedReceiptNumber()).isEqualTo(corrected.header().number());
        assertThat(corrected.linkedReceiptNumber()).isEqualTo(receipt.header().number());
        assertThatThrownBy(()->jdbc.update("update accounting_system_voucher set total=1 where journal_id=?",funded.journalId()))
            .isInstanceOf(org.springframework.dao.DataAccessException.class);

        var envelope=receiptService().post(actor,receiptForm(loan));
        assertThat(envelope.header().number()).matches("RV-2026-[0-9]{8,}");
        assertThat(jdbc.queryForObject("""
            select count(*) from accountant_loan_receipt_row r join accountant_loan_post p on p.id=r.posting_id
            join accounting_system_voucher v on v.journal_id=p.journal_id where r.receipt_id=?
            """,Integer.class,envelope.header().id())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from accounting_system_voucher where sacco_id=?",Integer.class,institution)).isEqualTo(4);
    }

    @Test void issuedPaymentAndJournalOpenFromTheirRegistersWithTheOriginalPostings() throws Exception {
        chargePolicy("DEDUCT");
        var loan=chargedLoan();
        var funding=service.disburse(actor,chargedFunding(loan));
        var documents=context.getBean(com.sacco.mvp.accounting.service.VoucherService.class);
        var paymentType=com.sacco.mvp.accounting.dto.VoucherDtos.Type.PAYMENT;
        var journalType=com.sacco.mvp.accounting.dto.VoucherDtos.Type.JOURNAL;
        var payment=documents.view(actor,paymentType,funding.journalId());
        assertThat(payment.systemIssued()).isTrue();
        assertThat(payment.number()).matches("PV-2026-[0-9]{8,}");
        assertThat(payment.total()).isEqualByComparingTo("970");
        assertThat(payment.transactions()).singleElement().satisfies(t -> {
            assertThat(t.postings().stream().filter(e->"DEBIT".equals(e.side())).map(e->e.amount()).reduce(BigDecimal.ZERO,BigDecimal::add)).isEqualByComparingTo("1000");
        });
        var filter=new com.sacco.mvp.accounting.dto.VoucherDtos.Filter(payment.number(),null,null,"POSTED","newest",0);
        assertThat(documents.list(actor,paymentType,filter).rows()).extracting(v->v.id()).containsExactly(payment.id());
        var journals=documents.list(actor,journalType,new com.sacco.mvp.accounting.dto.VoucherDtos.Filter("",null,null,"POSTED","newest",0));
        var journal=documents.export(actor,journalType,journals.rows().getFirst().id());
        assertThat(journal.number()).startsWith("JV-");
        assertThat(journal.description()).isNotBlank().doesNotContain(journal.journalId().toString());
        assertThat(service.posting(actor,funding.id()).reference()).isEqualTo(payment.number());
        assertThatThrownBy(()->documents.view(operator("B2"),paymentType,payment.id())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->documents.reverse(actor,paymentType,payment.id(),UUID.randomUUID(),TODAY,"Correction")).isInstanceOf(AccessDeniedException.class);
        var messages=new org.springframework.context.support.ResourceBundleMessageSource();
        messages.setBasename("messages");
        var pdf=new com.sacco.mvp.accounting.service.VoucherPdfService(messages,new ReportExportLimiter(1)).render(payment,Locale.ENGLISH);
        try(var document=org.apache.pdfbox.Loader.loadPDF(pdf.bytes())){
            assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(document)).contains(payment.number(),"970.00","1,000.00");
        }
    }

    private void assertSystemVoucher(UUID journal,String prefix,String amount){
        var document=jdbc.queryForMap("select number,total from accounting_system_voucher where journal_id=? and sacco_id=? and station_id='B1'",journal,institution);
        assertThat((String)document.get("number")).matches(prefix+"-2026-[0-9]{8,}");
        assertThat((BigDecimal)document.get("total")).isEqualByComparingTo(amount);
    }

    @Test void frozenLegacyFeesStayDeferredAfterAnApprovedPolicyRevision(){
        chargePolicy("SEPARATE");var deferred=account("LEGACY-DEFERRED","LIABILITY","CREDIT","POSTING","CLEARING");
        var legacyPolicy=UUID.randomUUID();
        jdbc.update("insert into loan_charge_policy(id,sacco_id,product_id,effective_from,enabled,management_timing,insurance_timing,receivable_account_id,management_account_id,insurance_account_id,policy_reference,agreement_reference,insurer,insurer_verification,allow_custom,request_key,payload_hash,actor_id,recorded_at) values(?,?,?,'2026-08-01',true,'SEPARATE','SEPARATE',?,?,?,'Frozen legacy policy','Legacy signed agreement','Synthetic insurer','Synthetic insurance evidence',false,?,repeat('0',64),?,now())",legacyPolicy,institution,product,chargeAccount,deferred,insuranceAccount,UUID.randomUUID(),actor.getMemberId());
        var loan=chargedLoan();var terms=chargeService().frozen(actor,loan);
        assertThat(terms.policyId()).isEqualTo(legacyPolicy);assertThat(terms.terms().getFirst().liabilityAccountId()).isEqualTo(deferred);
        var upgrade=approvedChargeRevision();upgrade.setEffectiveFrom(TODAY);
        chargeService().savePolicy(actor,upgrade);
        service.disburse(actor,chargedFunding(loan));
        assertThat(jdbc.queryForObject("select sum(credit-debit) from gl_journal_line where account_id=?",BigDecimal.class,deferred)).isEqualByComparingTo("20.00");
        assertThat(chargeService().frozen(actor,loan)).isEqualTo(terms);
        assertThat(jdbc.queryForObject("select accounting_version from loan_charge_policy where id=?",Integer.class,legacyPolicy)).isEqualTo(1);
    }
    @Test void feesCreditSeparateIncomeAtAssessmentAndCollectionsNeverRecognizeThemTwice(){
        chargePolicy("SEPARATE");var loan=chargedLoan();service.disburse(actor,chargedFunding(loan));
        for(var account:List.of(managementAccount,processingAccount))
            assertThat(jdbc.queryForObject("select sum(credit-debit) from gl_journal_line where account_id=?",BigDecimal.class,account)).isEqualByComparingTo("10.00");
        assertThat(jdbc.queryForObject("select sum(credit-debit) from gl_journal_line where account_id=?",BigDecimal.class,insuranceAccount)).isEqualByComparingTo("10.00");
        var originalLines=jdbc.queryForList("select id,account_id,account_version_id,debit,credit from gl_journal_line where account_id in (?,?) order by id",managementAccount,processingAccount);
        var policy=chargeService().policy(actor,product).orElseThrow();assertThat(policy.accountingVersion()).isEqualTo(2);assertThat(policy.managementAccountId()).isNull();
        assertThat(chargeService().savePolicy(actor,approvedChargeRevision())).isNotNull();
        receiptService().post(actor,receiptForm(loan));
        assertThat(jdbc.queryForList("select id,account_id,account_version_id,debit,credit from gl_journal_line where account_id in (?,?) order by id",managementAccount,processingAccount)).isEqualTo(originalLines);
        assertThat(jdbc.queryForObject("select count(*) from gl_journal_line where journal_id in (select journal_id from loan_charge_command where loan_id=?)",Integer.class,loan)).isEqualTo(6);
    }
    @Test void ledgerLinksToFundingReceiptReversalAndAdjustmentVouchers(){
        chargePolicy("SEPARATE");var loan=chargedLoan();var funding=chargedFunding(loan);
        funding.setNotes(UUID.randomUUID().toString());
        var disbursement=service.disburse(actor,funding);
        var payment=post(loan,"120.00","STATEMENT-PAYMENT");payment.setInterestAccountId(interest);
        var paid=service.repay(actor,payment);var reversal=service.reverse(operator("B1"),paid.id(),UUID.randomUUID(),TODAY,"Synthetic receipt correction");
        var adjustment=provide(loan,"100.00");
        var cashActivity=statementActivity(cash);
        String paymentNumber=jdbc.queryForObject("select number from accounting_system_voucher where journal_id=?",String.class,disbursement.journalId());
        var reports=new com.sacco.mvp.accounting.reports.ManagementReportRepository(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var filters=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(LocalDate.of(2026,9,1),TODAY,OffsetDateTime.now(),null,null,client,"",0);
        var daily=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.DAILY_COLLECTIONS,filters,true);
        var cashbook=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.CASHBOOK,filters,true);
        assertThat(cashActivity).filteredOn(a->a.journalId().equals(disbursement.journalId())).singleElement().satisfies(a->{
            assertThat(a.sourceUrl()).isEqualTo("/finance/vouchers/payments/"+disbursement.journalId());
            assertThat(a.voucherNumber()).isEqualTo(paymentNumber).matches("PV-2026-[0-9]{8,}");
            assertThat(a.description()).isEqualTo("Loan disbursement");
        });
        assertThat(statementActivity(cash,EnumSet.of(UserClaim.ACCOUNTING_BUSINESS_VIEW)))
            .filteredOn(a->paymentNumber.equals(a.voucherNumber())).singleElement()
            .satisfies(a->assertThat(a.sourceUrl()).isNull());
        assertThat(daily.rows()).filteredOn(row->paymentNumber.equals(row.get("documentNumber"))).isNotEmpty()
            .allSatisfy(row->assertThat(row).containsEntry("transaction","Loan disbursement").doesNotContainKeys("moneyIn","moneyOut"));
        assertThat(cashbook.rows()).anySatisfy(row->assertThat(row).containsEntry("reference",paymentNumber).containsEntry("particulars","Loan disbursement"));
        assertThat(daily.rows()).anySatisfy(row->{
            assertThat((String)row.get("documentNumber")).matches("JV-2026-[0-9]{8,}");
            assertThat(row).containsEntry("transaction","Loan charges assessed").containsEntry("documentReference",null);
        });
        for(var posting:List.of(paid,reversal)){
            String receipt=jdbc.queryForObject("select number from accounting_system_voucher where journal_id=?",String.class,posting.journalId());
            assertThat(receipt).matches("RV-2026-[0-9]{8,}");
            assertThat(cashActivity).filteredOn(a->a.journalId().equals(posting.journalId())).singleElement()
                .satisfies(a->{
                    assertThat(a.voucherNumber()).isEqualTo(receipt);
                    assertThat(a.sourceUrl()).isEqualTo("/finance/vouchers/receipts/"+posting.id());
                });
        }
        var repayments=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.LOAN_REPAYMENT_TRANSACTIONS,filters,true);
        String original=jdbc.queryForObject("select number from accounting_system_voucher where journal_id=?",String.class,paid.journalId());
        String correction=jdbc.queryForObject("select number from accounting_system_voucher where journal_id=?",String.class,reversal.journalId());
        assertThat(repayments.rows()).anySatisfy(row->assertThat(row).containsEntry("reference",correction).containsEntry("reversesReference",original));
        for(var account:List.of(cash,principal,chargeAccount)){
            var activity=statementActivity(account);assertThat(activity).isNotEmpty();
            assertThat(activity).extracting(com.sacco.mvp.accounting.statements.dto.StatementModels.Activity::journalId).doesNotHaveDuplicates();
            assertThat(activity.stream().map(r->r.debit().subtract(r.credit())).reduce(BigDecimal.ZERO,BigDecimal::add))
                .isEqualByComparingTo(jdbc.queryForObject("select sum(debit-credit) from gl_journal_line where sacco_id=? and station_id='B1' and account_id=?",BigDecimal.class,institution,account));
        }
        var provisionJournal=jdbc.queryForObject("select journal_id from loan_adjustment_decision where request_id=?",UUID.class,adjustment);
        var provisionAccount=jdbc.queryForObject("select debit_account_id from loan_adjustment_request where id=?",UUID.class,adjustment);
        assertThat(statementActivity(provisionAccount)).anySatisfy(r->{assertThat(r.journalId()).isEqualTo(provisionJournal);assertThat(r.sourceUrl()).isEqualTo("/finance/vouchers/journals/"+provisionJournal);assertThat(r.voucherNumber()).matches("JV-2026-[0-9]{8,}");});
    }
    @Test void outstandingLoansDrillDownShowsProductAndProvisionAccountCodes(){
        UUID root=account("100000","ASSET","DEBIT","HEADING","OTHER");
        UUID subgroup=statementGroup(root,"110000","Current assets");statementLoanFamily=statementGroup(subgroup,"112000","Outstanding clients' loans");
        jdbc.update("insert into gl_account_reporting_section values(?,?,'CURRENT_ASSETS')",subgroup,institution);
        principal=account("112001","ASSET","DEBIT","POSTING","LOAN_PRINCIPAL");
        jdbc.update("update loan_product_settings set principal_gl_account_id=? where id=?",principal,product);

        UUID otherProduct=UUID.randomUUID();
        jdbc.update("""
            insert into loan_product_settings(id,sacco_id,loan_type,active,product_status,product_code,product_name,form_schema,
            guarantors_required,interest_rate,interest_method,repayment_frequency,min_repayment_months,max_repayment_months,created_at,updated_at)
            select ?,sacco_id,loan_type,active,product_status,'SECOND','Second business loan',form_schema,
            guarantors_required,interest_rate,interest_method,repayment_frequency,min_repayment_months,max_repayment_months,now(),now()
            from loan_product_settings where id=?
            """,otherProduct,product);
        jdbc.update("update loan_product_settings set manager_review_required=false,loan_officer_review_required=false,chairperson_review_required=false,board_review_required=false,committee_review_required=false,accountant_review_required=false,disbursement_officer_required=true,disbursement_proof_required=false where id=?",otherProduct);
        UUID secondPrincipal=account("SECOND-LOANS","ASSET","DEBIT","POSTING","LOAN_PRINCIPAL");
        jdbc.update("update loan_product_settings set principal_gl_account_id=?,interest_gl_account_id=? where id=?",secondPrincipal,interest,otherProduct);
        var first=disbursed("D-FIRST-PRODUCT");var secondForm=form();secondForm.setProductId(otherProduct);var second=service.save(actor,secondForm);
        var funding=post(second,"1000.00","D-SECOND-PRODUCT");funding.setPrincipalAccountId(secondPrincipal);service.disburse(actor,funding);
        for(var id:List.of(first,second)){var payment=post(id,"120.00","PRODUCT-COLLECTION-"+id);payment.setPrincipalAccountId(id.equals(first)?principal:secondPrincipal);payment.setInterestAccountId(interest);service.repay(actor,payment);}
        UUID adjustment=provide(first,"100.00");UUID allowance=jdbc.queryForObject("select credit_account_id from loan_adjustment_request where id=?",UUID.class,adjustment);
        var repository=new com.sacco.mvp.accounting.statements.repository.StatementRepository(jdbc);
        var period=new com.sacco.mvp.accounting.statements.dto.StatementModels.Parameters(LocalDate.of(2026,9,1),TODAY,false);
        var now=OffsetDateTime.now();String group="Outstanding clients' loans";
        UUID run=UUID.randomUUID();repository.create(run,actor,period,now,UUID.randomUUID());repository.capture(run,actor,period,now);
        var balances=repository.balances(run,institution,period);var calculated=com.sacco.mvp.accounting.statements.service.StatementCalculator.calculate(balances,repository.cash(run,period,balances),period);
        var snapshot=new com.sacco.mvp.accounting.statements.dto.StatementModels.Snapshot(1,run,period,now,institution,"B1","Synthetic institution","Branch",balances,calculated.position(),calculated.income(),calculated.cash(),calculated.equityColumns(),calculated.equity(),calculated.checks());
        var selectedLine=snapshot.position().stream().filter(r->r.label().equals(group)).findFirst().orElseThrow();
        var statements=new com.sacco.mvp.accounting.statements.service.StatementService(null,null,null,null,null,null,null,null);
        var selected=statements.selected(snapshot,com.sacco.mvp.accounting.statements.dto.StatementModels.Kind.POSITION,selectedLine.key());
        assertThat(selected).extracting(com.sacco.mvp.accounting.statements.dto.StatementModels.Balance::id).containsExactlyInAnyOrder(principal,secondPrincipal,allowance);
        assertThat(selected.stream().map(com.sacco.mvp.accounting.statements.dto.StatementModels.Balance::closing).reduce(BigDecimal.ZERO,BigDecimal::add)).isEqualByComparingTo(selectedLine.current());
        var messages=new org.springframework.context.support.ResourceBundleMessageSource();messages.setBasename("messages");
        var presentation=new com.sacco.mvp.accounting.statements.service.StatementPresentation(messages);
        var trial=presentation.document(snapshot,com.sacco.mvp.accounting.statements.dto.StatementModels.Kind.TRIAL,selected,Locale.ENGLISH);
        assertThat(trial.rows()).filteredOn(r->r.details()!=null).hasSize(3);
        for(var balance:selected){
            var activity=repository.activity(run,balance.id(),period,0,5001,EnumSet.allOf(UserClaim.class));
            var ledgerRows=presentation.ledger(snapshot,balance,activity,Locale.ENGLISH).rows();
            assertThat(ledgerRows).filteredOn(row->!row.total()).isNotEmpty()
                .allSatisfy(row->assertThat(row.cells().get(1).text()).isEqualTo(balance.code()));
            assertThat(activity.stream().map(com.sacco.mvp.accounting.statements.dto.StatementModels.Activity::debit).reduce(BigDecimal.ZERO,BigDecimal::add)).isEqualByComparingTo(balance.debit());
            assertThat(activity.stream().map(com.sacco.mvp.accounting.statements.dto.StatementModels.Activity::credit).reduce(BigDecimal.ZERO,BigDecimal::add)).isEqualByComparingTo(balance.credit());
            assertThat(trial.rows()).anySatisfy(row->assertThat(row.details()).isEqualTo("/reports/financial/statements/"+run+"/ledger/"+balance.id()));
        }
    }
    @Test void statementTopUpHasOneLedgerRowForTheAccount(){
        var source=topUpSource();var loan=recordTopUp(source);var posting=service.disburse(actor,topUpPost(loan));
        var rows=statementActivity(principal).stream().filter(r->r.journalId().equals(posting.journalId())).toList();
        assertThat(rows).hasSize(1);assertThat(rows.getFirst().sourceUrl()).isEqualTo("/finance/vouchers/payments/"+posting.journalId());
        assertThat(rows.getFirst().debit()).isEqualByComparingTo("1500.00");assertThat(rows.getFirst().credit()).isEqualByComparingTo("1000.00");
    }
    @Test void customisedFeesAreRecordedWithoutMoneyAndCollectedOnlyAtDisbursement(){
        product=jdbc.queryForObject("select id from loan_product_settings where sacco_id=? and custom_recording_configuration",UUID.class,institution);
        chargePolicy("DEDUCT",true,new BigDecimal("20.00"));
        var f=form();f.setLoanMode("CUSTOM");f.setProductId(null);f.setInterestPercent(new BigDecimal("12"));
        f.setCustomApplicationCharge(new BigDecimal("3.21"));f.setCustomProcessingCharge(new BigDecimal("6.78"));f.setInsurancePremium(new BigDecimal("7.65"));
        f.setInsuranceEvidence("Synthetic actual insurer premium / "+UUID.randomUUID());f.setEvidence("Synthetic signed customised agreement");
        var permissions=EnumSet.allOf(UserClaim.class);permissions.remove(UserClaim.LOAN_CHARGES_CUSTOM);
        var restricted=new AppUserPrincipal(context.getBean(MemberDirectoryService.class).find(actor.getMemberId()).orElseThrow(),permissions);
        assertThatThrownBy(()->service.save(restricted,f)).isInstanceOf(AccessDeniedException.class);
        f.setInsurancePremium(new BigDecimal("10.01"));
        assertThatThrownBy(()->service.save(actor,f)).hasMessage("charges.error.insuranceLimit");
        f.setInsurancePremium(new BigDecimal("7.65"));
        var id=service.save(actor,f);assertThat(service.save(actor,f)).isEqualTo(id);
        var saved=service.chargeSummary(actor,id);
        assertThat(saved.plan().terms()).extracting(com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Term::amount)
            .containsExactly(new BigDecimal("3.21"),new BigDecimal("6.78"),new BigDecimal("7.65"));
        assertThat(saved.balance().assessed()).isZero();assertThat(saved.balance().collected()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from accountant_loan_post where loan_id=?",Integer.class,id)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from loan_ledgers where loan_application_id=?",Integer.class,id)).isZero();
        jdbc.update("update loan_product_settings set application_fee=999,processing_fee_rate=0.5,insurance_rate=0.5 where id=?",product);
        assertThat(service.chargeSummary(actor,id).plan().total()).isEqualByComparingTo("17.64");
        var funding=chargedFunding(id);var posting=service.disburse(actor,funding);assertThat(service.disburse(actor,funding).id()).isEqualTo(posting.id());
        var funded=service.chargeSummary(actor,id);assertThat(funded.balance().collected()).isEqualByComparingTo("17.64");
        assertThat(funded.balance().outstanding()).isZero();
        assertThat(jdbc.queryForObject("select sum(credit-debit) from gl_journal_line where account_id=?",BigDecimal.class,cash)).isEqualByComparingTo("982.36");
    }
    @Test void penaltyWorkflow() throws Exception {
        var config=context.getBean(PenaltyPolicyService.class);
        var penalties=context.getBean(PenaltyService.class);
        var tx=new org.springframework.transaction.support.TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        var setup=new Penalties.Setup();
        setup.setPresent(true);setup.setEnabled(true);setup.setScope(Penalties.Scope.LOAN);
        setup.setMethod(Penalties.Method.FIXED);setup.setAmount(new BigDecimal("15.00"));
        setup.setReceivable(account("LATE-DUE","ASSET","DEBIT","POSTING","FEE_RECEIVABLE"));
        setup.setIncome(account("LATE-INCOME","INCOME","CREDIT","POSTING","INCOME"));
        var step=new Penalties.Reviewer();step.setGroup(Position.ACCOUNTANT);step.setCount(1);
        setup.setPosting(List.of(step,step));setup.setResume(List.of(step));
        config.saveWorkflow(actor,product,setup);
        tx.executeWithoutResult(status->config.save(actor,product,setup));
        var f=form();
        f.setPenaltyPolicy(config.editor(actor,product).getPolicy());
        assertThatThrownBy(()->service.save(actor,f)).hasMessage("penalty.error.confirm");
        f.setPenaltyAgreed(true);f.setPenaltyReference("Signed file 1");f.setPenaltyClause("Clause 3");
        var id=service.save(actor,f);
        service.disburse(actor,post(id,"1000.00","D-LATE"));
        var reviewer=operator("B1");var second=operator("B1");var correction=operator("B1");
        for(var user:List.of(reviewer,second))for(var claim:List.of("LOAN_PENALTIES_VIEW","LOAN_PENALTIES_VERIFY","LOAN_PENALTIES_RESUME_VERIFY"))
            jdbc.update("insert into member_access_claims(member_id,claim_name) values(?,?)",user.getMemberId(),claim);
        assertThat(penalties.list(actor,Penalties.Tab.ELIGIBLE,"",0).rows()).hasSize(1);
        assertThatThrownBy(()->penalties.detail(operator("B2"),id,null,0)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        var page=penalties.detail(actor,id,null,0);
        assertThat(page.preview().total()).isEqualByComparingTo("15.00");
        var declined=new Penalties.Command();declined.setReason("Confirm the clause");declined.setChecked(true);
        declined.setFingerprint(page.fingerprint());
        penalties.act(actor,id,null,Action.POST,declined);
        var reject=new Penalties.Command();reject.setReason("Please check the clause");
        penalties.act(reviewer,id,declined.getKey(),Action.REJECT,reject);
        assertThat(penalties.detail(actor,id,null,0).loan().posted()).isZero();
        var invalidated=new Penalties.Command();invalidated.setReason("Waiting for review");invalidated.setChecked(true);
        invalidated.setFingerprint(page.fingerprint());
        penalties.act(actor,id,null,Action.POST,invalidated);
        var partial=post(id,"1.00","LATE-PARTIAL");partial.setInterestAccountId(interest);
        var firstPayment=service.repay(actor,partial);
        assertThat(penalties.detail(actor,id,invalidated.getKey(),0).request().state()).isEqualTo("CANCELLED");
        service.reverse(correction,firstPayment.id(),UUID.randomUUID(),TODAY,"Incorrect partial receipt");
        page=penalties.detail(actor,id,null,0);
        var submit=new Penalties.Command();submit.setReason("Outstanding instalment");submit.setChecked(true);submit.setFingerprint(page.fingerprint());
        penalties.act(actor,id,null,Action.POST,submit);
        penalties.act(actor,id,null,Action.POST,submit);
        var key=submit.getKey();
        var changed=config.editor(actor,product);
        var changedRoute=config.workflowEditor(actor,product);
        changedRoute.setPosting(List.of(step));
        config.saveWorkflow(actor,product,changedRoute);
        changed.setAmount(new BigDecimal("30.00"));
        tx.executeWithoutResult(status->config.save(actor,product,changed));
        assertThat(penalties.detail(actor,id,key,0).request().steps()).hasSize(2);
        assertThat(penalties.list(actor,Penalties.Tab.REVIEW,"",0).rows()).hasSize(1);
        var decision=new Penalties.Command();decision.setChecked(true);
        assertThatThrownBy(()->penalties.act(actor,id,key,Action.VERIFY,decision)).hasMessage("penalty.error.independent");
        penalties.act(reviewer,id,key,Action.VERIFY,decision);
        var last=new Penalties.Command();last.setChecked(true);
        assertThatThrownBy(()->penalties.act(reviewer,id,key,Action.VERIFY,last)).hasMessage("penalty.error.independent");
        jdbc.update("delete from member_access_claims where member_id=? and claim_name='LOAN_PENALTIES_VERIFY'",second.getMemberId());
        assertThatThrownBy(()->penalties.act(second,id,key,Action.VERIFY,last)).hasMessage("penalty.error.independent");
        jdbc.update("insert into member_access_claims(member_id,claim_name) values(?,'LOAN_PENALTIES_VERIFY')",second.getMemberId());
        try(var pool=Executors.newFixedThreadPool(2)) {
            var start=new CountDownLatch(1);
            Callable<Void> verify=()->{start.await();penalties.act(second,id,key,Action.VERIFY,last);return null;};
            var one=pool.submit(verify);var two=pool.submit(verify);start.countDown();one.get();two.get();
        }
        assertThat(penalties.list(actor,Penalties.Tab.POSTED,"",0).rows()).hasSize(1);
        assertThat(penalties.list(actor,Penalties.Tab.ELIGIBLE,"",0).rows()).isEmpty();
        assertThat(ledger.settlementQuote(id,actor,TODAY).penalties()).isEqualByComparingTo("15.00");
        var preview=receiptForm(id);preview.getRows().getFirst().setAmount(new BigDecimal("25.00"));
        assertThat(service.receiptPreview(actor,preview).getFirst().penalties()).isEqualByComparingTo("5.00");
        assertThat(penalties.detail(actor,id,null,0).loan().outstanding()).isEqualByComparingTo("15.00");
        assertThat(penalties.detail(actor,id,null,0).preview().lines()).isEmpty();
        var receipt=post(id,"25.00","LATE-1");receipt.setInterestAccountId(interest);
        var paid=service.repay(actor,receipt);
        assertThat(paid.charges()).isEqualByComparingTo("5.00");
        assertThat(paid.penalties()).isEqualByComparingTo("5.00");
        assertThat(service.detail(actor,id).loan().penalties()).isEqualByComparingTo("10.00");
        assertThat(paid.interest()).isEqualByComparingTo("20.00");
        var change=new Penalties.Command();change.setReason("Documented correction");
        assertThatThrownBy(()->penalties.act(correction,id,key,Action.REVERSE,change)).hasMessage("penalty.error.dependent");
        service.reverse(correction,paid.id(),UUID.randomUUID(),TODAY,"Incorrect receipt");
        penalties.act(correction,id,key,Action.REVERSE,change);
        assertThat(penalties.detail(actor,id,null,0).loan().outstanding()).isZero();
        var stop=new Penalties.Command();stop.setReason("Hardship");penalties.act(actor,id,null,Action.STOP,stop);
        assertThat(penalties.list(actor,Penalties.Tab.STOPPED,"",0).rows()).hasSize(1);
        assertThat(penalties.report(actor,new Penalties.Filter(),"pdf").open()).isOne();
        var resume=new Penalties.Command();resume.setReason("Resolved");resume.setFingerprint(penalties.detail(actor,id,null,0).fingerprint());
        penalties.act(actor,id,null,Action.RESUME,resume);
        assertThat(penalties.detail(actor,id,null,0).loan().stopped()).isEqualTo(TODAY);
        penalties.act(reviewer,id,resume.getKey(),Action.VERIFY,new Penalties.Command());
        assertThat(penalties.detail(actor,id,null,0).loan().resumed()).isEqualTo(TODAY);
        var report=penalties.report(actor,new Penalties.Filter(),null);
        assertThat(report.stopped()).isOne();
        assertThat(report.resumed()).isOne();
        assertThat(report.open()).isZero();
        assertThat(report.rows().getFirst().days()).isZero();
        assertThat(penalties.report(operator("B2"),new Penalties.Filter(),null).rows()).isEmpty();
    }

    @Test void chargesAreFrozenAssessedAndCollectedInterestThenFeesThenPrincipal(){
        chargePolicy("SEPARATE");var id=chargedLoan();assertThat(service.chargeSummary(actor,id).balance().assessed()).isZero();
        jdbc.update("update loan_product_settings set application_fee=999 where id=?",product);
        service.disburse(actor,chargedFunding(id));assertThat(service.chargeSummary(actor,id).balance().outstanding()).isEqualByComparingTo("30.00");
        assertThat(jdbc.queryForObject("select sum(credit-debit) from gl_journal_line where account_id=?",BigDecimal.class,insuranceAccount)).isEqualByComparingTo("10.00");
        var f=post(id,"25.00","CHARGE-R1");f.setInterestAccountId(interest);var first=service.repay(actor,f);assertThat(first.interest()).isEqualByComparingTo("20.00");assertThat(first.charges()).isEqualByComparingTo("5.00");assertThat(first.principal()).isZero();
        assertThat(service.repay(actor,f).id()).isEqualTo(first.id());
        var next=post(id,"30.00","CHARGE-R2");next.setInterestAccountId(interest);var second=service.repay(actor,next);assertThat(second.charges()).isEqualByComparingTo("25.00");assertThat(second.principal()).isEqualByComparingTo("5.00");
        var other=operator("B1");service.reverse(other,second.id(),UUID.randomUUID(),TODAY,"Synthetic incorrect cash receipt");assertThat(service.chargeSummary(actor,id).balance().outstanding()).isEqualByComparingTo("25.00");
        assertThat(jdbc.queryForObject("select sum(debit-credit) from gl_journal_line where account_id=?",BigDecimal.class,chargeAccount)).isEqualByComparingTo("25.00");
    }
    @Test void deductionsReduceCashWithoutIncreasingContractPrincipal(){
        chargePolicy("DEDUCT");var id=chargedLoan();var p=service.disburse(actor,chargedFunding(id));
        assertThat(service.detail(actor,id).loan().principal()).isEqualByComparingTo("1000.00");assertThat(service.fundingCash(actor,id,TODAY)).isEqualByComparingTo("970.00");assertThat(service.chargeSummary(actor,id).balance().outstanding()).isZero();
        assertThat(jdbc.queryForObject("select sum(credit-debit) from gl_journal_line where journal_id=? and account_id=?",BigDecimal.class,p.journalId(),cash)).isEqualByComparingTo("970.00");
        assertThat(jdbc.queryForObject("select sum(debit-credit) from gl_journal_line where account_id=?",BigDecimal.class,chargeAccount)).isZero();
    }
    com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.PolicyForm approvedChargeRevision(){
        var current=chargeService().policy(actor,product).orElseThrow();
        var policy=new com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.PolicyForm();
        policy.setProductId(product);policy.setExpectedVersion(current.id());policy.setEffectiveFrom(current.effectiveFrom());
        policy.setEnabled(true);policy.setManagementTiming(current.managementTiming());policy.setInsuranceTiming(current.insuranceTiming());
        policy.setReceivableAccountId(current.receivableAccountId());policy.setApplicationAccountId(managementAccount);
        policy.setProcessingAccountId(processingAccount);policy.setInsuranceAccountId(current.insuranceAccountId());
        policy.setPolicyReference(current.policyReference());policy.setAgreementReference(current.agreementReference());
        policy.setInsurer(current.insurer());policy.setInsurerVerification(current.insurerVerification());
        return policy;
    }

    UUID enableWithheldFeeRecovery(){
        var holding=account("FEE-HOLDING","LIABILITY","CREDIT","POSTING","CLEARING");
        var policy=approvedChargeRevision();policy.setFeeRecoveryAccountId(holding);
        var saved=chargeService().savePolicy(actor,policy);
        assertThat(chargeService().savePolicy(actor,policy)).isEqualTo(saved);
        return holding;
    }

    @Test void reducedFundingRecoversFeesInsidePrincipalAndReversesTheSameAllocation(){
        seedHistoricalPolicy();
        chargePolicy("SEPARATE");
        UUID holding=enableWithheldFeeRecovery();
        UUID loan=chargedLoan();
        var funding=chargedFunding(loan);
        var terms=chargeService().frozen(actor,loan);
        BigDecimal fees=terms.managementTotal();
        funding.setActualCashPaid(new BigDecimal("999.00"));
        assertThatThrownBy(()->service.disburse(actor,funding)).hasMessage("recording.error.disbursementAmount");
        funding.setActualCashPaid(new BigDecimal("1000.00").subtract(fees));
        var funded=service.disburse(actor,funding);
        assertThat(service.disburse(actor,funding).id()).isEqualTo(funded.id());
        assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("1000.00");
        assertThat(jdbc.queryForObject("select sum(credit-debit) from gl_journal_line where account_id=?",BigDecimal.class,holding)).isEqualByComparingTo(fees);

        UUID batch=batches().create(actor,"Withheld fees");
        var receipt=receiptForm(loan);receipt.getRows().getFirst().setAmount(new BigDecimal("38.00"));
        batchItem(batch,receipt);processBatch(batch,false);
        var plan=batches().items(actor,batch,0,"").rows().getFirst().preview().lines().getFirst();
        assertThat(plan.feesRecovered()).isEqualByComparingTo("8.00");
        processBatch(batch,true);
        var posted=batches().items(actor,batch,0,"POSTED").rows().getFirst();
        assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("992.00");
        assertThat(jdbc.queryForObject("select sum(credit-debit) from gl_journal_line where account_id=?",BigDecimal.class,holding)).isEqualByComparingTo(fees.subtract(new BigDecimal("8.00")));
        assertThat(jdbc.queryForObject("select count(*) from accountant_loan_receipt where sacco_id=?",Integer.class,institution)).isEqualTo(1);
        receiptService().reverse(operator("B1"),posted.receiptId(),UUID.randomUUID(),TODAY,"Reverse synthetic receipt");
        assertThat(jdbc.queryForObject("select sum(credit-debit) from gl_journal_line where account_id=?",BigDecimal.class,holding)).isEqualByComparingTo(fees);
        assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("1000.00");

        UUID earlyLoan=chargedLoan();
        var earlyFunding=chargedFunding(earlyLoan);
        earlyFunding.setActualCashPaid(funding.getActualCashPaid());
        service.disburse(actor,earlyFunding);
        var earlyPayment=receiptForm(earlyLoan);
        earlyPayment.setEffectiveDate(earlyFunding.getEffectiveDate());
        earlyPayment.getRows().getFirst().setAmount(new BigDecimal("1010.00"));
        var settled=receiptService().post(actor,earlyPayment).rows().getFirst();
        assertThat(settled.principal()).isEqualByComparingTo("1000.00");
        assertThat(settled.feesRecovered()).isEqualByComparingTo(fees);
        assertThat(chargeService().recoveryBalances(actor,earlyLoan,TODAY)).allSatisfy(balance->
            assertThat(balance.outstanding()).isZero());
        assertThat(status(earlyLoan)).isEqualTo("PAID");
    }

    @Test void fullFundingRequiresAndLinksRealFeeCash(){
        chargePolicy("SEPARATE");enableWithheldFeeRecovery();UUID loan=chargedLoan();
        var funding=chargedFunding(loan);funding.setActualCashPaid(new BigDecimal("1000.00"));
        assertThatThrownBy(()->service.disburse(actor,funding)).isInstanceOf(IllegalArgumentException.class);
        funding.setFeeReceivingAccountId(cash);funding.setFeePaymentReference("Verified separate fee cash");
        var funded=service.disburse(actor,funding);assertThat(service.disburse(actor,funding).id()).isEqualTo(funded.id());
        assertThat(jdbc.queryForObject("select sum(credit) from gl_journal_line where journal_id=? and account_id=?",BigDecimal.class,funded.journalId(),cash)).isEqualByComparingTo("1000.00");
        assertThat(jdbc.queryForObject("select r.charge_amount from loan_fee_funding_receipt f join accountant_loan_post r on r.id=f.receipt_id where f.funding_id=?",BigDecimal.class,funded.id()))
            .isEqualByComparingTo(chargeService().frozen(actor,loan).managementTotal());
        assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("1000.00");
        assertThat(chargeService().balance(actor,loan,TODAY).outstanding()).isEqualByComparingTo("10.00");
    }

    @Test void existingWithheldFeesRequireIndependentCurrentCutoverEvidence(){
        chargePolicy("DEDUCT");UUID loan=chargedLoan();service.disburse(actor,chargedFunding(loan));
        UUID holding=account("OLD-FEE-HOLD","LIABILITY","CREDIT","POSTING","CLEARING");
        var form=new com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.RecoveryReviewForm();
        form.setHoldingAccountId(holding);form.setApplication(new BigDecimal("5.00"));
        assertThatThrownBy(()->chargeService().submitRecoveryReview(actor,loan,form)).hasMessage("charges.error.evidence");
        form.setEvidence("Verified funding, repayment and GL records");
        UUID review=chargeService().submitRecoveryReview(actor,loan,form);
        assertThat(chargeService().submitRecoveryReview(actor,loan,form)).isEqualTo(review);
        assertThatThrownBy(()->chargeService().approveRecoveryReview(actor,loan,review,TODAY,"Independent review")).hasMessage("charges.error.independent");
        var payment=post(loan,"21.00","BEFORE-FEE-CUTOVER");
        payment.setInterestAccountId(interest);service.repay(actor,payment);
        var reviewer=operator("B1");
        assertThatThrownBy(()->chargeService().approveRecoveryReview(reviewer,loan,review,TODAY,"Reviewed accounts")).hasMessage("charges.error.stale");
        form.setRequestKey(UUID.randomUUID());
        UUID current=chargeService().submitRecoveryReview(actor,loan,form);
        UUID journal=chargeService().approveRecoveryReview(reviewer,loan,current,TODAY,"Reconciled accounts");
        assertThat(jdbc.queryForObject("select credit from gl_journal_line where journal_id=? and account_id=?",BigDecimal.class,journal,holding)).isEqualByComparingTo("5.00");
        assertThatThrownBy(()->chargeService().approveRecoveryReview(reviewer,loan,current,TODAY,"Apply again")).hasMessage("charges.error.stale");
        var after=post(loan,"5.00","AFTER-FEE-CUTOVER");after.setInterestAccountId(interest);service.repay(actor,after);
        assertThat(chargeService().recoveryBalances(actor,loan,TODAY).getFirst().outstanding()).isZero();
    }
    @Test void standaloneChargeOnlyReceiptsAndTheirCorrectionsHaveIssuedNumbers(){
        chargePolicy("SEPARATE");
        var loan=chargedLoan();
        service.disburse(actor,chargedFunding(loan));
        var fee=post(loan,"7.00","FEE-ONLY-RECEIPT");
        fee.setEffectiveDate(LocalDate.of(2026,9,1));
        var posting=service.repay(actor,fee);
        assertThat(jdbc.queryForObject("select transaction_id is null from accountant_loan_post where id=?",Boolean.class,posting.id())).isTrue();
        var original=receiptService().find(actor,posting.id()).orElseThrow();
        assertThat(original.header().number()).matches("RV-2026-[0-9]{8,}");
        var corrector=operator("B1");
        var key=UUID.randomUUID();
        String reason="Correct fee collection";
        var transaction=new org.springframework.transaction.support.TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        String cancelledNumber=transaction.execute(status->{
            var cancelled=receiptService().reverse(corrector,posting.id(),key,TODAY,reason);
            status.setRollbackOnly();
            return cancelled.header().number();
        });
        assertThat(jdbc.queryForObject("select count(*) from accounting_system_voucher where number=?",Integer.class,cancelledNumber)).isZero();
        assertThat(receiptService().find(actor,posting.id()).orElseThrow().header().reversedBy()).isNull();
        var correction=receiptService().reverse(corrector,posting.id(),key,TODAY,reason);
        assertThat(correction.header().number()).matches("RV-2026-[0-9]{8,}").isNotEqualTo(original.header().number());
        assertThat(correction.linkedReceiptNumber()).isEqualTo(original.header().number());
        assertThat(receiptService().find(actor,posting.id()).orElseThrow().linkedReceiptNumber()).isEqualTo(correction.header().number());
        assertThat(receiptService().reverse(corrector,posting.id(),key,TODAY,reason).header().number()).isEqualTo(correction.header().number());
        for(var receipt:List.of(original,correction)){
            var filter=new com.sacco.mvp.accounting.dto.VoucherDtos.Filter(receipt.header().number(),null,null,"","newest",0);
            assertThat(receiptService().list(actor,filter).rows()).extracting(v->v.id()).containsExactly(receipt.header().id());
        }
    }
    @Test void chargeOnlyReceiptsAreAtomicConcurrentAndDoNotInventPrincipalPayments()throws Exception{
        chargePolicy("SEPARATE");var id=chargedLoan();service.disburse(actor,chargedFunding(id));var f=receiptForm(id);f.setEffectiveDate(LocalDate.of(2026,9,1));f.getRows().getFirst().setAmount(new BigDecimal("7.00"));
        try(var pool=Executors.newFixedThreadPool(2)){var start=new CountDownLatch(1);Callable<UUID> work=()->{start.await();return receiptService().post(actor,f).header().id();};var one=pool.submit(work);var two=pool.submit(work);start.countDown();assertThat(one.get()).isEqualTo(two.get());}
        var saved=receiptService().post(actor,f);assertThat(saved.rows().getFirst().charges()).isEqualByComparingTo("7.00");assertThat(saved.rows().getFirst().chargeAccount()).contains("CHARGES");
        assertThat(jdbc.queryForObject("select count(*) from loan_repayment_transactions where loan_application_id=?",Integer.class,id)).isZero();
        assertThat(service.chargeSummary(actor,id).balance().outstanding()).isEqualByComparingTo("23.00");
        var daily=new com.sacco.mvp.accounting.reports.ManagementReportRepository(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var parameters=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            f.getEffectiveDate(),TODAY,context.getBean(ApplicationClock.class).now(),null,null,client,"",0);
        var kind=com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.DAILY_COLLECTIONS;
        var collected=daily.read(actor,kind,parameters,false);
        assertThat(collected.rows()).filteredOn(row->saved.header().number().equals(row.get("documentNumber")))
            .hasSize(2).anySatisfy(row->assertThat((BigDecimal)row.get("debit")).isEqualByComparingTo("7.00"));
        assertThat(daily.read(actor,kind,parameters,true).totals()).isEqualTo(collected.totals());
        assertThat(daily.read(operator("B2"),kind,parameters,false).count()).isZero();
        var emptyDate=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            TODAY,TODAY,parameters.cutoff(),null,null,client,"",0);
        assertThat(daily.read(actor,kind,emptyDate,false).totals().get("debit")).isZero();
        var other=operator("B1");receiptService().reverse(other,saved.header().id(),UUID.randomUUID(),TODAY,"Synthetic returned collection");assertThat(service.chargeSummary(actor,id).balance().outstanding()).isEqualByComparingTo("30.00");
        var corrected=daily.read(actor,kind,parameters,false);
        assertThat(corrected.count()).isEqualTo(collected.count()+2);
        assertThat(corrected.totals().get("debit")).isEqualByComparingTo(collected.totals().get("debit").add(new BigDecimal("7.00")));
        assertThat(corrected.totals().get("credit")).isEqualByComparingTo(corrected.totals().get("debit"));
    }
    @Test void chargedFundingCorrectionReversesDeductionsAndAssessmentsTogether(){
        chargePolicy("DEDUCT");var id=chargedLoan();service.disburse(actor,chargedFunding(id));var request=adjustments().request(actor,adjustment(id,"DISBURSEMENT_REVERSAL"));var other=operator("B1");adjustments().decide(other,request,UUID.randomUUID(),true,"Synthetic verified cash return");
        assertThat(status(id)).isEqualTo("DISBURSEMENT_REVERSED");var balance=service.chargeSummary(actor,id).balance();assertThat(balance.assessed()).isZero();assertThat(balance.collected()).isZero();assertThat(balance.outstanding()).isZero();
        for(var account:List.of(cash,principal,chargeAccount,managementAccount,processingAccount,insuranceAccount))assertThat(jdbc.queryForObject("select coalesce(sum(debit-credit),0) from gl_journal_line where account_id=?",BigDecimal.class,account)).isZero();
        assertThatThrownBy(()->jdbc.update("delete from loan_charge_event where loan_id=?",id)).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "ADDITIONAL_AMOUNT,TOPUP_ADDITIONAL_RATE,10.00,5.00,460.00",
        "COMBINED_NEW_PRINCIPAL,TOPUP_COMBINED_RATE,31.00,15.50,428.50"
    })
    void topUpFeesUseTheSelectedBasisAndFundingUsesFrozenTerms(String basis,String termBasis,
                                                              String processing,String insurance,String cashPaid){
        chargePolicy("DEDUCT");var source=chargedLoan();service.disburse(actor,chargedFunding(source));
        // Use an unpaid source for settlement, preserving the first loan's original terms.
        var p=chargeService().policy(actor,product).orElseThrow();var policy=new com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.PolicyForm();policy.setExpectedVersion(p.id());policy.setProductId(product);policy.setEffectiveFrom(LocalDate.of(2026,8,1));policy.setEnabled(true);policy.setPolicyReference("Synthetic separate collection policy");policy.setAgreementReference("Synthetic bilingual agreement");policy.setReceivableAccountId(chargeAccount);policy.setApplicationAccountId(managementAccount);policy.setProcessingAccountId(processingAccount);policy.setInsuranceAccountId(insuranceAccount);policy.setInsurer("Synthetic insurer");policy.setInsurerVerification("Synthetic licensed insurance evidence");chargeService().savePolicy(actor,policy);
        var original=chargedLoan();service.disburse(actor,chargedFunding(original));
        jdbc.update("""
            update loan_product_settings set application_fee=25,processing_fee_rate=0.02,insurance_rate=0.01,
                top_up_fees_enabled=true,top_up_application_fee=true,top_up_processing_fee=true,
                top_up_insurance_fee=true,top_up_percentage_basis=? where id=?
            """,basis,product);
        var latest=chargeService().policy(actor,product).orElseThrow();
        policy.setRequestKey(UUID.randomUUID());policy.setExpectedVersion(latest.id());policy.setEffectiveFrom(LocalDate.of(2026,10,1));
        policy.setInsuranceTiming(com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Timing.DEDUCT);
        chargeService().savePolicy(actor,policy);
        var f=form();f.setTopUpSourceLoanId(original);f.setTopUpAdditionalAmount(new BigDecimal("500.00"));
        f.setApplicationDate(TODAY);f.setFirstPaymentDate(null);
        f.setInsuranceEvidence("Synthetic actual new insurer premium");f.setEvidence("Synthetic signed replacement agreement");
        var preview=service.topUpPricing(actor,f);
        assertThat(f.getPrincipal()).isEqualByComparingTo("1550.00");
        assertThat(preview.charges().plan().terms()).extracting(t->t.basis()).containsExactly("FIXED",termBasis,termBasis);
        assertThat(preview.charges().plan().terms()).extracting(t->t.amount())
            .containsExactly(new BigDecimal("25.00"),new BigDecimal(processing),new BigDecimal(insurance));
        var id=service.save(actor,f);
        assertThat(service.save(actor,f)).isEqualTo(id);
        jdbc.update("""
            update loan_product_settings set top_up_allowed=false,top_up_fees_enabled=false,top_up_application_fee=false,
                top_up_processing_fee=false,top_up_insurance_fee=false,top_up_percentage_basis=null where id=?
            """,product);
        var funding=topUpPost(id);funding.setAmount(new BigDecimal("1550.00"));
        var quote=service.disbursementTopUp(actor,id,TODAY).orElseThrow();
        funding.setSettlementCharges(quote.charges());funding.setSettlementChargeSequence(quote.chargeSequence());
        var frozen=service.chargeSummary(actor,id).plan();
        assertThat(frozen.terms()).extracting(t->t.basis()).containsExactly("FIXED",termBasis,termBasis);
        assertThat(frozen.terms()).extracting(t->t.amount())
            .containsExactly(new BigDecimal("25.00"),new BigDecimal(processing),new BigDecimal(insurance));
        funding.setDeductChargeIds(frozen.terms().stream().filter(t->!t.kind().equals("INSURANCE")).map(t->t.id()).toList());
        var posting=service.disburse(actor,funding);
        assertThat(service.disburse(actor,funding).id()).isEqualTo(posting.id());
        var topup=service.topUp(actor,id).orElseThrow();
        assertThat(topup.sourceCharges()).isEqualByComparingTo("30.00");
        assertThat(topup.newDeductions()).isEqualByComparingTo(new BigDecimal("500.00").subtract(new BigDecimal(cashPaid)));
        assertThat(topup.cash()).isEqualByComparingTo(cashPaid);
        assertThat(service.chargeSummary(actor,original).balance().outstanding()).isZero();
        assertThat(service.chargeSummary(actor,id).balance().outstanding()).isZero();
        service.reverseTopUp(operator("B1"),id,UUID.randomUUID(),TODAY,"Synthetic returned transfer","Synthetic correction evidence");assertThat(service.chargeSummary(actor,original).balance().outstanding()).isEqualByComparingTo("30.00");assertThat(service.chargeSummary(actor,id).balance().assessed()).isZero();
    }
    @Test void assessmentRequiresEvidenceAndCorrectionsAreIndependentWithScopeAndClosedPeriodProtection(){
        chargePolicy("SEPARATE");var id=chargedLoan();approve(id);jdbc.update("insert into accounting_period(id,sacco_id,starts_on,ends_on,state,created_by,created_at) values(?,?,'2026-09-01','2026-09-30','OPEN',?,now()),(?,?,'2026-10-01','2026-10-31','CLOSED',?,now())",UUID.randomUUID(),institution,actor.getMemberId(),UUID.randomUUID(),institution,actor.getMemberId());var f=new com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.AssessmentForm();f.setDate(LocalDate.of(2026,9,1));
        assertThatThrownBy(()->chargeService().assess(actor,id,f)).hasMessage("charges.error.evidence");f.setEvidence("Synthetic signed agreement");var command=chargeService().assess(actor,id,f);assertThat(chargeService().assess(actor,id,f)).isEqualTo(command);var summary=service.chargeSummary(actor,id);
        assertThatThrownBy(()->chargeService().reverseAssessment(actor,id,summary.assessmentJournal(),UUID.randomUUID(),TODAY,"Synthetic evidence","Correct terms")).hasMessage("charges.error.independent");
        assertThatThrownBy(()->service.chargeSummary(operator("B2"),id)).isInstanceOf(AccessDeniedException.class);
        var borrower=Member.builder().id(client).saccoId(institution).stationId("B1").memberAccount(true).build();var owner=com.sacco.mvp.config.MvcSecurityTestConfiguration.formerClient(borrower,Set.of(UserClaim.MEMBER_LOANS_VIEW));assertThatThrownBy(()->service.chargeSummary(owner,id)).isInstanceOf(AccessDeniedException.class);
        var stranger=com.sacco.mvp.config.MvcSecurityTestConfiguration.formerClient(Member.builder().id(UUID.randomUUID()).saccoId(institution).stationId("B1").memberAccount(true).build(),Set.of(UserClaim.MEMBER_LOANS_VIEW));assertThatThrownBy(()->chargeService().summary(stranger,id)).isInstanceOf(AccessDeniedException.class);
        var other=operator("B1");chargeService().reverseAssessment(other,id,summary.assessmentJournal(),UUID.randomUUID(),LocalDate.of(2026,9,1),"Synthetic replacement evidence","Correct assessment");assertThat(service.chargeSummary(actor,id).balance().assessed()).isZero();
        f.setDate(TODAY);f.setRequestKey(UUID.randomUUID());assertThatThrownBy(()->chargeService().assess(actor,id,f)).hasMessage("voucher.error.period");
    }
    @Test void chargeOnlyCollectionInvalidatesTopUpEvenWhenDebtSequenceDoesNotChange(){
        chargePolicy("SEPARATE");var source=chargedLoan();service.disburse(actor,chargedFunding(source));jdbc.update("update loan_product_settings set application_fee=0,processing_fee_rate=0,insurance_rate=0 where id=?",product);var id=recordTopUp(source);var funding=topUpPost(id);var quote=service.disbursementTopUp(actor,id,TODAY).orElseThrow();funding.setSettlementCharges(quote.charges());funding.setSettlementChargeSequence(quote.chargeSequence());
        var receipt=post(source,"7.00","FEE-ONLY");receipt.setEffectiveDate(LocalDate.of(2026,9,1));service.repay(actor,receipt);assertThat(service.disbursementTopUp(actor,id,TODAY).orElseThrow().sequence()).isEqualTo(quote.sequence());assertThatThrownBy(()->service.disburse(actor,funding)).hasMessage("recording.error.topUpChanged");assertThat(status(source)).isEqualTo("DISBURSED");
    }
    @Test void chargeAuditFailureAndInvalidMixedReceiptsLeaveNoPartialPostings(){
        chargePolicy("DEDUCT");var id=chargedLoan();doThrow(new IllegalStateException("Synthetic charge audit failure")).when(context.getBean(AuditService.class)).logEvent(eq("LOAN_RECORDING"),any(),eq("LOAN_DISBURSEMENT_POSTED"),any(),any(),any(),any(),any(),any(),any(),any());
        assertThatThrownBy(()->service.disburse(actor,chargedFunding(id))).hasMessage("Synthetic charge audit failure");assertThat(status(id)).isEqualTo("READY_FOR_DISBURSEMENT");assertThat(service.chargeSummary(actor,id).balance().assessed()).isZero();assertThat(jdbc.queryForObject("select count(*) from gl_journal where sacco_id=?",Integer.class,institution)).isZero();reset(context.getBean(AuditService.class));
        service.disburse(actor,chargedFunding(id));var second=chargedLoan();service.disburse(actor,chargedFunding(second));var f=receiptForm(id,second);f.getRows().getLast().setAmount(new BigDecimal("99999.00"));assertThatThrownBy(()->receiptService().post(actor,f)).hasMessage("repayment.error.advance");assertThat(jdbc.queryForObject("select count(*) from accountant_loan_post where sacco_id=? and kind='PAYMENT'",Integer.class,institution)).isZero();
    }
    @Test void chargeOverridesRequirePermissionApprovedLimitAndDistinctInsuranceEvidence(){
        product=jdbc.queryForObject("select id from loan_product_settings where sacco_id=? and custom_recording_configuration",UUID.class,institution);
        chargePolicy("SEPARATE");var latest=chargeService().policy(actor,product).orElseThrow();var p=new com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.PolicyForm();p.setProductId(product);p.setExpectedVersion(latest.id());p.setEffectiveFrom(LocalDate.of(2026,8,1));p.setEnabled(true);p.setPolicyReference("Synthetic approved custom charge limit");p.setAgreementReference("Synthetic approved agreement");p.setReceivableAccountId(chargeAccount);p.setApplicationAccountId(managementAccount);p.setProcessingAccountId(processingAccount);p.setInsuranceAccountId(insuranceAccount);p.setInsurer(latest.insurer());p.setInsurerVerification(latest.insurerVerification());p.setAllowCustom(true);p.setCustomManagementLimit(new BigDecimal("10.00"));chargeService().savePolicy(actor,p);assertThat(chargeService().savePolicy(actor,p)).isNotNull();
        var f=form();f.setLoanMode("CUSTOM");f.setProductId(null);f.setInterestPercent(new BigDecimal("12"));f.setEvidence("Synthetic approved custom terms");f.setInsurancePremium(new BigDecimal("10.00"));f.setInsuranceEvidence("Synthetic unique premium "+UUID.randomUUID());f.setCustomApplicationCharge(new BigDecimal("5.00"));f.setCustomProcessingCharge(new BigDecimal("6.00"));assertThatThrownBy(()->service.save(actor,f)).hasMessage("charges.error.custom");f.setCustomProcessingCharge(new BigDecimal("5.00"));
        var permissions=EnumSet.allOf(UserClaim.class);permissions.remove(UserClaim.LOAN_CHARGES_CUSTOM);var member=context.getBean(MemberDirectoryService.class).find(actor.getMemberId()).orElseThrow();var restricted=new AppUserPrincipal(member,permissions);assertThatThrownBy(()->service.save(restricted,f)).isInstanceOf(AccessDeniedException.class);
        var id=service.save(actor,f);assertThat(service.chargeSummary(actor,id).plan().total()).isEqualByComparingTo("20.00");var duplicate=form();duplicate.setLoanMode("CUSTOM");duplicate.setProductId(null);duplicate.setInterestPercent(new BigDecimal("12"));duplicate.setCustomApplicationCharge(new BigDecimal("5.00"));duplicate.setCustomProcessingCharge(new BigDecimal("5.00"));duplicate.setInsurancePremium(f.getInsurancePremium());duplicate.setInsuranceEvidence(f.getInsuranceEvidence());assertThatThrownBy(()->service.save(actor,duplicate)).hasMessage("charges.error.insuranceDuplicate");
        p.setRequestKey(UUID.randomUUID());p.setExpectedVersion(chargeService().policy(actor,product).orElseThrow().id());p.setEffectiveFrom(LocalDate.of(2026,10,1));p.setManagementTiming(com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Timing.FINANCED);assertThatThrownBy(()->chargeService().savePolicy(actor,p)).hasMessage("charges.error.financed");
    }
    @Test void percentageAndAmountChargeEntriesFreezeServerAmountsAndPostExactlyOnce(){
        product=jdbc.queryForObject("select id from loan_product_settings where sacco_id=? and custom_recording_configuration",UUID.class,institution);
        chargePolicy("DEDUCT",true,new BigDecimal("20.00"));
        var f=form();f.setLoanMode("CUSTOM");f.setProductId(null);f.setInterestPercent(new BigDecimal("12"));
        f.setCustomApplicationCharge(new BigDecimal("3.21"));f.setCustomProcessingBasis("PERCENTAGE");f.setCustomProcessingPercent(new BigDecimal("0.75"));f.setCustomProcessingCharge(new BigDecimal("999"));
        f.setCustomInsuranceBasis("PERCENTAGE");f.setInsurancePremium(new BigDecimal("999"));f.setCustomInsurancePercent(new BigDecimal("0.50"));
        var id=service.save(actor,f);assertThat(service.save(actor,f)).isEqualTo(id);
        var plan=service.chargeSummary(actor,id).plan();
        assertThat(plan.terms()).extracting(com.sacco.mvp.accounting.charges.dto.LoanChargeDtos.Term::amount).containsExactly(new BigDecimal("3.21"),new BigDecimal("7.50"),new BigDecimal("5.00"));
        assertThat(jdbc.queryForObject("select (form_data->>'insurancePremium')::numeric from loan_applications where id=?",BigDecimal.class,id)).isEqualByComparingTo("5.00");
        assertThat(f.getInsurancePremium()).isEqualByComparingTo("999");
        assertThat(plan.terms()).allSatisfy(t->assertThat(t.evidence()).startsWith("Loan charge entry / "));
        var funding=chargedFunding(id);var posted=service.disburse(actor,funding);assertThat(service.disburse(actor,funding).id()).isEqualTo(posted.id());
        assertThat(service.chargeSummary(actor,id).balance().collected()).isEqualByComparingTo("15.71");
        assertThat(service.chargeSummary(actor,id).balance().outstanding()).isZero();
        assertThat(jdbc.queryForObject("select sum(debit-credit) from gl_journal_line where journal_id=?",BigDecimal.class,posted.journalId())).isZero();
    }
    @Test void configuredChargesSaveWithoutRemovedInputsAndKeepDistinctRecordedProvenance(){
        chargePolicy("SEPARATE");var first=service.save(actor,form());var second=service.save(actor,form());
        var one=service.chargeSummary(actor,first).plan();var two=service.chargeSummary(actor,second).plan();
        assertThat(one.total()).isEqualByComparingTo("30.00");assertThat(two.total()).isEqualByComparingTo("30.00");
        assertThat(one.terms().getLast().evidence()).startsWith("Loan charge entry / ").isNotEqualTo(two.terms().getLast().evidence());
        assertThat(service.chargeSummary(actor,first).balance().assessed()).isZero();
    }
    @Test void chargeTermsAndOutstandingAmountsAppearInEnglishAndKiswahiliPdfDocuments()throws Exception{
        chargePolicy("SEPARATE");var id=chargedLoan();service.disburse(actor,chargedFunding(id));var payment=post(id,"25.00","PDF-CHARGES");payment.setInterestAccountId(interest);service.repay(actor,payment);
        var messages=new org.springframework.context.support.ResourceBundleMessageSource();messages.setBasename("messages");messages.setDefaultEncoding("UTF-8");var renderer=new com.sacco.mvp.accounting.loans.service.LoanRecordingPdfService(new ReportExportLimiter(1));var controller=new com.sacco.mvp.accounting.loans.controller.LoanRecordingController(context.getBean(com.sacco.mvp.grouplending.service.SimpleGroupLoanService.class),service,org.mockito.Mockito.mock(com.sacco.mvp.accounting.loans.service.LoanGroupApprovalService.class),renderer,context.getBean(ApplicationClock.class),messages,mock(SaccoLogoStorageService.class),mock(com.sacco.mvp.accounting.loans.service.LoanRecordingEvidenceService.class));
        for(var language:List.of("en","sw")){
            var locale=Locale.forLanguageTag(language);var loanPdf=(org.springframework.http.ResponseEntity<?>)controller.loanExport(actor,id,new org.springframework.mock.web.MockHttpServletRequest("GET","/finance/loan-records/"+id+"/pdf"),locale,new org.springframework.ui.ExtendedModelMap());
            try(var document=org.apache.pdfbox.Loader.loadPDF((byte[])loanPdf.getBody())){var text=new org.apache.pdfbox.text.PDFTextStripper().getText(document);assertThat(text.toUpperCase(Locale.ROOT).replaceAll("\\s+"," ")).contains("25.00","10.00",language.equals("en")?"APPLICATION COMPONENT":"SEHEMU YA MAOMBI");if(language.equals("en"))javax.imageio.ImageIO.write(new org.apache.pdfbox.rendering.PDFRenderer(document).renderImageWithDPI(0,100),"png",java.nio.file.Path.of("target/loan-charges-verified.png").toFile());}
            var statement=(org.springframework.http.ResponseEntity<?>)controller.statementExport(actor,client,new org.springframework.mock.web.MockHttpServletRequest("GET","/finance/client-ledgers/"+client+"/pdf"),locale,new org.springframework.ui.ExtendedModelMap());try(var document=org.apache.pdfbox.Loader.loadPDF((byte[])statement.getBody())){assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(document).toUpperCase(Locale.ROOT).replaceAll("\\s+"," ")).contains("25",language.equals("en")?"OUTSTANDING CHARGES":"TOZO AMBAZO HAZIJALIPWA");}
        }
    }
    @Test void topUpRecordsAdditionalAmountWithServerDerivedPrincipalAndNoAgreementReference(){
        var source=topUpSource();
        var form=form();
        form.setTopUpSourceLoanId(source);form.setApplicationDate(TODAY);form.setFirstPaymentDate(null);
        form.setTopUpAdditionalAmount(new BigDecimal("475.48"));form.setPrincipal(new BigDecimal("8000.00"));form.setEvidence("");
        var quote=service.interestQuote(actor,form);
        assertThat(quote.schedule().stream().map(ScheduleRow::principal).reduce(BigDecimal.ZERO,BigDecimal::add))
            .isEqualByComparingTo("1500.00");
        UUID replacement=service.save(actor,form);
        assertThat(service.save(actor,form)).isEqualTo(replacement);
        assertThat(service.detail(actor,replacement).loan().principal()).isEqualByComparingTo("1500.00");
        service.disburse(actor,topUpPost(replacement));
        assertThat(service.topUp(actor,replacement).orElseThrow().cash()).isEqualByComparingTo("475.48");
    }
    @Test void productSwitchBlocksNewTopUpsInChoicesPreviewAndRecording(){
        var source=topUpSource();
        var f=form();f.setTopUpSourceLoanId(source);f.setApplicationDate(TODAY);
        f.setTopUpAdditionalAmount(new BigDecimal("500.00"));f.setFirstPaymentDate(null);
        f.setLoanMode("CUSTOM");
        assertThatThrownBy(()->service.topUpPricing(actor,f)).hasMessage("recording.error.topUpReplacementProduct");
        f.setLoanMode("CONFIGURED");
        var replacement=UUID.randomUUID();
        jdbc.update("""
            insert into loan_product_settings
            select (jsonb_populate_record(null::loan_product_settings,to_jsonb(p)||jsonb_build_object(
                'id',?::text,'product_code','TOP-UP-OFF','product_name','Top-up off','top_up_allowed',false))).*
            from loan_product_settings p where id=?
            """,replacement,product);
        f.setProductId(replacement);
        assertThat(service.choices(actor,"products","",0)).anyMatch(candidate->candidate.id().equals(replacement));
        assertThat(service.choices(actor,"top-up-products","",0)).noneMatch(candidate->candidate.id().equals(replacement));
        assertThatThrownBy(()->service.topUpPricing(actor,f)).hasMessage("recording.error.topUpReplacementProduct");
        assertThatThrownBy(()->service.save(actor,f)).hasMessage("recording.error.topUpReplacementProduct");
        f.setProductId(product);
        jdbc.update("update loan_product_settings set top_up_allowed=false where id=?",product);
        assertThat(service.choices(actor,"products","",0)).anyMatch(candidate->candidate.id().equals(product));
        assertThat(service.choices(actor,"top-up-products","",0)).noneMatch(candidate->candidate.id().equals(product));
        assertThat(service.detail(actor,source).loan().topUpEligible()).isFalse();
        assertThatThrownBy(()->service.topUpPricing(actor,f)).hasMessage("recording.error.topUpSourceProduct");
        assertThatThrownBy(()->service.save(actor,f)).hasMessage("recording.error.topUpSourceProduct");
    }
    @Test void topUpSeparatesInternalSettlementFromCashAndExcludesFutureInterest(){
        var source=topUpSource();assertThat(service.detail(actor,source).loan().topUpEligible()).isTrue();
        var originalSchedule=service.detailPage(actor,source,0,0).repaymentSchedule().rows();
        var loan=recordTopUp(source);assertThat(service.detail(actor,source).loan().topUpEligible()).isFalse();var f=topUpPost(loan);var q=service.disbursementTopUp(actor,loan,TODAY).orElseThrow();
        assertThat(q.principal()).isEqualByComparingTo("1000.00");assertThat(q.interest()).isEqualByComparingTo("24.52");assertThat(q.excludedInterest()).isEqualByComparingTo("15.48");
        var p=service.disburse(actor,f);assertThat(service.disburse(actor,f).id()).isEqualTo(p.id());
        var topup=service.topUp(actor,loan).orElseThrow();assertThat(topup.cash()).isEqualByComparingTo("475.48");assertThat(status(source)).isEqualTo("PAID");
        assertThat(service.detail(actor,loan).loan().topUpEligible()).isFalse();
        var reports=new com.sacco.mvp.accounting.reports.ManagementReportRepository(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var parameters=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            TODAY,TODAY,context.getBean(ApplicationClock.class).now(),null,null,client,"",0);
        var audit=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.DISBURSED_LOANS_AUDIT,parameters,false);
        String voucher=jdbc.queryForObject("select number from accounting_system_voucher where journal_id=?",String.class,p.journalId());
        assertThat(audit.rows()).filteredOn(row->voucher.equals(row.get("reference"))).singleElement().satisfies(row->{
            assertThat((BigDecimal)row.get("disbursed")).isEqualByComparingTo("1500.00");
            assertThat((BigDecimal)row.get("netDisbursed")).isEqualByComparingTo("475.48");
        });
        var monthly=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.MONTHLY_DISBURSEMENT_BY_AGE_GENDER,
            new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(TODAY,TODAY,parameters.cutoff(),null,null,null,"",0),false);
        assertThat(monthly.rows()).singleElement().satisfies(row->{
            assertThat((BigDecimal)row.get("netDisbursed")).isEqualByComparingTo("475.48");
            assertThat((BigDecimal)row.get("totalPrincipal")).isEqualByComparingTo("1500.00");
            assertThat((BigDecimal)row.get("scheduledPrincipalInterest")).isGreaterThan(new BigDecimal("1500.00"));
        });
        assertThat(ledger.riskBalance(source,TODAY).orElseThrow().currentOutstanding()).isZero();assertThat(ledger.view(source,actor,0,0).futureInterest()).isZero();
        assertThat(service.detail(actor,source).loan().futureInterest()).isZero();assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("1500.00");
        var sourceDetail=service.detailPage(actor,source,0,0);
        assertThat(sourceDetail.repaymentSchedule().rows()).isNotEmpty().isEqualTo(originalSchedule);
        assertThat(jdbc.queryForObject("select sum(credit-debit) from gl_journal_line where journal_id=? and account_id=?",BigDecimal.class,p.journalId(),cash)).isEqualByComparingTo("475.48");
        assertThat(jdbc.queryForObject("select count(*) from loan_repayment_transactions where loan_application_id=? and kind='PAYMENT'",Integer.class,source)).isZero();
        assertThat(sourceDetail.repaymentHistory().rows())
            .filteredOn(row->row.kind().equals("SETTLEMENT")).singleElement()
            .satisfies(row->assertThat(row.remainingTotal()).isZero());
        assertThat(service.loanStatement(actor,client,source,0,true).source().movements())
            .filteredOn(row->row.posting().kind().equals("SETTLEMENT")).singleElement()
            .satisfies(row->assertThat(row.outstandingInterest()).isZero());
        assertThatThrownBy(()->service.topUpQuote(operator("B2"),source,TODAY,null)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
    @Test void topUpRequiresFreshPreviewAndKeepsRecordedTermsFrozen(){
        var source=topUpSource();var loan=recordTopUp(source);var f=topUpPost(loan);
        var received=post(source,"120.00","SOURCE-PARTIAL");received.setInterestAccountId(interest);service.repay(actor,received);
        assertThatThrownBy(()->service.disburse(actor,f)).hasMessage("recording.error.topUpChanged");
        assertThat(status(source)).isEqualTo("DISBURSED");assertThat(service.topUp(actor,loan)).isEmpty();
        var refreshed=topUpPost(loan);service.disburse(actor,refreshed);assertThat(service.topUp(actor,loan).orElseThrow().cash()).isEqualByComparingTo("595.48");
        assertThat(service.detail(actor,loan).loan().principal()).isEqualByComparingTo("1500.00");
        var duplicate=form();duplicate.setTopUpSourceLoanId(source);duplicate.setApplicationDate(TODAY);duplicate.setPrincipal(new BigDecimal("2000.00"));duplicate.setEvidence("Synthetic agreement");
        assertThatThrownBy(()->service.save(actor,duplicate)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void topUpCorrectionIsIndependentLinkedIdempotentAndRestoresSource(){
        var source=topUpSource();var loan=recordTopUp(source);service.disburse(actor,topUpPost(loan));var original=service.topUp(actor,loan).orElseThrow();
        var originalSchedule=service.detailPage(actor,loan,0,0).repaymentSchedule().rows();
        assertThatThrownBy(()->service.reverseTopUp(actor,loan,UUID.randomUUID(),TODAY,"Correct transfer","Synthetic cash return proof")).hasMessage("recording.error.checker");
        var other=operator("B1");var key=UUID.randomUUID();var reversal=service.reverseTopUp(other,loan,key,TODAY,"Correct transfer","Synthetic cash return proof");
        assertThat(service.reverseTopUp(other,loan,key,TODAY,"Correct transfer","Synthetic cash return proof").id()).isEqualTo(reversal.id());
        assertThat(status(source)).isEqualTo("DISBURSED");assertThat(status(loan)).isEqualTo("DISBURSEMENT_REVERSED");
        assertThat(service.detail(actor,source).loan().outstandingPrincipal()).isEqualByComparingTo("1000.00");assertThat(service.detail(actor,source).loan().futureInterest()).isEqualByComparingTo("15.48");
        assertThat(service.detailPage(actor,source,0,0).repaymentHistory().rows())
            .filteredOn(row->row.kind().equals("SETTLEMENT_UNDO")).singleElement()
            .satisfies(row->assertThat(row.remainingTotal()).isEqualByComparingTo("1040.00"));
        assertThat(service.detailPage(actor,loan,0,0).repaymentSchedule().rows()).isNotEmpty().isEqualTo(originalSchedule);
        assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isZero();assertThat(service.topUp(actor,loan).orElseThrow().reversedBy()).isEqualTo(reversal.id());
        assertThat(jdbc.queryForObject("select (financial_snapshot->>'paymentSummaryTotalOutstanding')::numeric from loan_applications where id=?",BigDecimal.class,loan)).isZero();
        assertThat(jdbc.queryForObject("select sum(debit-credit) from gl_journal_line where journal_id in (?,?)",BigDecimal.class,original.journalId(),reversal.journalId())).isZero();
        var reversals=new Filter("",null,null,"REVERSAL","newest",0,null);
        assertThat(service.register(actor,"DISBURSEMENT",reversals).rows()).anySatisfy(row->assertThat(row.kind()).isEqualTo("FUNDING_UNDO"));
        assertThat(service.loanStatement(actor,client,source,0,true).source().movements())
            .filteredOn(row->row.posting().kind().equals("SETTLEMENT_UNDO")).singleElement()
            .satisfies(row->assertThat(row.outstandingInterest()).isEqualByComparingTo("40.00"));
        assertThat(service.loanStatement(actor,client,loan,0,true).source().movements())
            .filteredOn(row->row.posting().kind().equals("FUNDING_UNDO")).singleElement()
            .satisfies(row->assertThat(row.outstandingInterest()).isZero());
        assertThat(service.totals(actor,"DISBURSEMENT",reversals).amount()).isEqualByComparingTo(original.cash().negate());
    }
    @Test void concurrentTopUpRetriesPostOnce()throws Exception{
        var source=topUpSource();var loan=recordTopUp(source);var f=topUpPost(loan);var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)){
            var first=pool.submit(()->{start.await();return service.disburse(actor,f).id();});var second=pool.submit(()->{start.await();return service.disburse(actor,f).id();});start.countDown();
            assertThat(first.get(60,TimeUnit.SECONDS)).isEqualTo(second.get(60,TimeUnit.SECONDS));
        }
        assertThat(jdbc.queryForObject("select count(*) from accountant_loan_topup where loan_id=?",Integer.class,loan)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from loan_repayment_transactions where loan_application_id=? and kind='SETTLEMENT'",Integer.class,source)).isEqualTo(1);
    }
    @Test void topUpClosedPeriodCannotSettleSource(){
        var source=topUpSource();var loan=recordTopUp(source);var f=topUpPost(loan);
        jdbc.update("insert into accounting_period(id,sacco_id,starts_on,ends_on,state,created_by,created_at) values(?,?,'2026-10-01','2026-10-31','CLOSED',?,now())",UUID.randomUUID(),institution,actor.getMemberId());
        assertThatThrownBy(()->service.disburse(actor,f)).hasMessage("voucher.error.period");assertThat(status(source)).isEqualTo("DISBURSED");assertThat(service.topUp(actor,loan)).isEmpty();
    }
    @Test void topUpCorrectionRefusesDependentPaymentsAndAuditFailureRollsEverythingBack(){
        var source=topUpSource();var loan=recordTopUp(source);var f=topUpPost(loan);var audit=context.getBean(AuditService.class);
        doThrow(new IllegalStateException("Synthetic audit failure")).when(audit).logEvent(eq("LOAN_REPAYMENT"),any(),eq("LOAN_REPAYMENT_SETTLEMENT"),any(),any(),any(),any(),any(),any(),any(),any());
        assertThatThrownBy(()->service.disburse(actor,f)).isInstanceOf(IllegalStateException.class);reset(audit);
        assertThat(status(source)).isEqualTo("DISBURSED");assertThat(service.topUp(actor,loan)).isEmpty();
        service.disburse(actor,f);
        // A zero-principal financial adjustment is still a dependency requiring its own resolution.
        var dependent=form();dependent.setTopUpSourceLoanId(loan);dependent.setApplicationDate(TODAY);dependent.setFirstPaymentDate(null);dependent.setPrincipal(new BigDecimal("2500.00"));dependent.setEvidence("Synthetic dependent signed agreement");service.save(actor,dependent);assertThatThrownBy(()->service.reverseTopUp(operator("B1"),loan,UUID.randomUUID(),TODAY,"Correct transfer","Synthetic proof")).hasMessage("recording.error.topUpDependencies");
    }
    com.sacco.mvp.accounting.adjustments.service.LoanAdjustmentService adjustments(){return context.getBean(com.sacco.mvp.accounting.adjustments.service.LoanAdjustmentService.class);}
    com.sacco.mvp.accounting.adjustments.dto.LoanAdjustmentDtos.Form adjustment(UUID loan,String kind){
        var f=new com.sacco.mvp.accounting.adjustments.dto.LoanAdjustmentDtos.Form();f.setLoanId(loan);f.setKind(com.sacco.mvp.accounting.adjustments.dto.LoanAdjustmentDtos.Kind.valueOf(kind));f.setDate(TODAY);f.setReason("Synthetic accounting review");f.setEvidence("Synthetic approved policy evidence");return f;
    }
    UUID provide(UUID loan,String amount){var f=adjustment(loan,"PROVISION");f.setTargetAllowance(new BigDecimal(amount));f.setAllowanceAccountId(account("ALLOW-"+UUID.randomUUID().toString().substring(0,8),"ASSET","CREDIT","POSTING","ALLOWANCE"));f.setExpenseAccountId(account("LOSS-"+UUID.randomUUID().toString().substring(0,8),"EXPENSE","DEBIT","POSTING","EXPENSE"));var id=adjustments().request(actor,f);adjustments().decide(operator("B1"),id,UUID.randomUUID(),true,"Synthetic independent review");return id;}
    @Test void loanAdjustmentsPostProvisionsWriteOffAndLinkedWriteBackWithoutInventingPayments(){
        var loan=disbursed("D-ADJ-LIFECYCLE");provide(loan,"1000.00");
        assertThat(adjustments().context(actor,loan).allowance()).isEqualByComparingTo("1000.00");
        var request=adjustments().request(actor,adjustment(loan,"WRITE_OFF"));var reviewer=operator("B1");var key=UUID.randomUUID();
        adjustments().decide(reviewer,request,key,true,"Approved synthetic write-off");
        assertThat(adjustments().decide(reviewer,request,key,true,"Approved synthetic write-off")).isEqualTo(request);
        assertThat(status(loan)).isEqualTo("WRITTEN_OFF");assertThat(adjustments().context(actor,loan).bookPrincipal()).isZero();
        assertThat(adjustments().context(actor,loan).outstanding()).isEqualByComparingTo("1000.00");
        assertThat(adjustments().context(actor,loan).allowance()).isZero();
        var reports=new com.sacco.mvp.accounting.reports.ManagementReportRepository(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var range=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(LocalDate.of(2026,9,1),TODAY,OffsetDateTime.parse("2026-10-08T12:00:01+03:00"),null,null,null,"",0);
        assertThat(reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.PORTFOLIO_ANALYSIS,range,false).totals().get("principalBalance")).isZero();assertThat(reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.PORTFOLIO_ANALYSIS,range,false).excluded()).isZero();
        assertThat(jdbc.queryForObject("select principal_paid from loan_ledgers where loan_application_id=?",BigDecimal.class,loan)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from loan_repayment_transactions where loan_application_id=?",Integer.class,loan)).isZero();
        assertThatThrownBy(()->service.repay(actor,post(loan,"10.00","NO-ORDINARY-PAYMENT"))).hasMessage("repayment.error.state");
        var back=adjustments().request(reviewer,adjustment(loan,"WRITE_BACK"));adjustments().decide(actor,back,UUID.randomUUID(),true,"Reinstate before actual recovery");
        assertThat(status(loan)).isEqualTo("DEFAULTED");assertThat(adjustments().context(actor,loan).bookPrincipal()).isEqualByComparingTo("1000.00");
        assertThat(adjustments().view(actor,back).reversesJournalId()).isEqualTo(adjustments().view(actor,request).journalId());
        var receipt=post(loan,"120.00","ACTUAL-RECOVERY");receipt.setInterestAccountId(interest);service.repay(actor,receipt);
        assertThat(adjustments().context(actor,loan).outstanding()).isEqualByComparingTo("900.00");
        assertThat(reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.PORTFOLIO_ANALYSIS,range,false).totals().get("principalBalance")).isEqualByComparingTo("900.00");
    }
    @Test void provisionTargetsUseDeltasAndCannotMoveAllowanceToAnotherAccount(){
        var loan=disbursed("D-ADJ-TARGET");var original=provide(loan,"100.00");var q=adjustments().view(actor,original);
        var backdated=post(loan,"10.00","ADJ-BEFORE-ASSESSMENT");backdated.setInterestAccountId(interest);backdated.setEffectiveDate(LocalDate.of(2026,10,1));
        assertThatThrownBy(()->service.repay(actor,backdated)).isInstanceOf(IllegalArgumentException.class).hasMessage("repayment.error.adjustmentDate");
        var release=adjustment(loan,"PROVISION");release.setTargetAllowance(BigDecimal.ZERO);release.setAllowanceAccountId(q.creditId());release.setExpenseAccountId(q.debitId());
        var id=adjustments().request(actor,release);assertThat(adjustments().view(actor,id).allowanceChange()).isEqualByComparingTo("-100.00");
        adjustments().decide(operator("B1"),id,UUID.randomUUID(),true,"Release assessed allowance");assertThat(adjustments().context(actor,loan).allowance()).isZero();
        var invalid=adjustment(loan,"WRITE_OFF");assertThatThrownBy(()->adjustments().request(actor,invalid)).hasMessage("adjustment.error.fullyProvided");
    }
    @Test void adjustmentDecisionsCheckIndependentReviewScopeFreshClaimsAndChangedBalances(){
        var loan=disbursed("D-ADJ-SECURITY");provide(loan,"1000.00");var f=adjustment(loan,"WRITE_OFF");var id=adjustments().request(actor,f);
        assertThat(adjustments().request(actor,f)).isEqualTo(id);f.setReason("Changed payload");assertThatThrownBy(()->adjustments().request(actor,f)).hasMessage("adjustment.error.retry");
        assertThatThrownBy(()->adjustments().decide(actor,id,UUID.randomUUID(),true,"Self review")).hasMessage("adjustment.error.independent");
        var otherBranch=operator("B2");assertThatThrownBy(()->adjustments().view(otherBranch,id)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->adjustments().decide(otherBranch,id,UUID.randomUUID(),true,"Foreign review")).isInstanceOf(AccessDeniedException.class);
        var receipt=post(loan,"120.00","ADJ-CHANGED");receipt.setInterestAccountId(interest);service.repay(actor,receipt);
        var reviewer=operator("B1");assertThatThrownBy(()->adjustments().decide(reviewer,id,UUID.randomUUID(),true,"Stale review")).hasMessage("adjustment.error.changed");
        adjustments().decide(reviewer,id,UUID.randomUUID(),false,"Reject stale assessment");assertThat(status(loan)).isEqualTo("DISBURSED");
        when(context.getBean(UserClaimService.class).effectiveClaims(eq(reviewer.getMemberId()),anyCollection(),anyBoolean())).thenReturn(Set.of());
        assertThatThrownBy(()->adjustments().view(reviewer,id)).isInstanceOf(AccessDeniedException.class);
    }
    @Test void disbursementReversalOffsetsOriginalAccountsAndRetainsContractHistory(){
        var loan=disbursed("D-ADJ-DISBURSEMENT");var f=adjustment(loan,"DISBURSEMENT_REVERSAL");
        var reviewer=operator("B1");var id=adjustments().request(actor,f);
        assertThatThrownBy(()->adjustments().decide(actor,id,UUID.randomUUID(),true,"Original teller review")).hasMessage("adjustment.error.independent");
        adjustments().decide(reviewer,id,UUID.randomUUID(),true,"Confirmed no client funds remain");
        assertThat(status(loan)).isEqualTo("DISBURSEMENT_REVERSED");assertThat(adjustments().context(actor,loan).bookPrincipal()).isZero();
        assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isZero();assertThat(ledger.view(loan,actor,0,0).outstandingPrincipal()).isZero();
        assertThat(ledger.riskBalance(loan,TODAY)).get().satisfies(balance->assertThat(balance.currentOutstanding()).isZero());
        assertThat(jdbc.queryForObject("select count(*) from loan_ledger_installments where loan_application_id=?",Integer.class,loan)).isPositive();
        assertThat(jdbc.queryForObject("select sum(z.debit-z.credit) from gl_journal_line z join gl_journal j on j.id=z.journal_id where j.sacco_id=? and z.account_id=?",BigDecimal.class,institution,principal)).isZero();
        assertThatThrownBy(()->service.disburse(actor,post(loan,"1000.00","REDISBURSE"))).hasMessage("recording.error.state");
    }
    @Test void adjustmentsRejectRepaymentHistoryTamperingAndRollbackAuditFailures(){
        var loan=disbursed("D-ADJ-GUARDS");var receipt=post(loan,"120.00","ADJ-RECEIPT");receipt.setInterestAccountId(interest);var paid=service.repay(actor,receipt);
        var requester=operator("B1");service.reverse(requester,paid.id(),UUID.randomUUID(),TODAY,"Correction");
        assertThatThrownBy(()->adjustments().request(requester,adjustment(loan,"DISBURSEMENT_REVERSAL"))).hasMessage("adjustment.error.repayments");
        provide(loan,"1000.00");var request=adjustments().request(actor,adjustment(loan,"WRITE_OFF"));
        assertThatThrownBy(()->jdbc.update("update loan_adjustment_request set amount=1 where id=?",request)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(()->jdbc.update("update loan_applications set status='WRITTEN_OFF' where id=?",loan)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        doThrow(new IllegalStateException("Synthetic adjustment audit failure")).when(context.getBean(AuditService.class)).logEvent(eq("ACCOUNTING_LOAN_ADJUSTMENT"),eq(request),eq("LOAN_ADJUSTMENT_APPROVED"),any(),any(),any(),any(),any(),any(),any(),any());
        assertThatThrownBy(()->adjustments().decide(requester,request,UUID.randomUUID(),true,"Audit rollback")).hasMessage("Synthetic adjustment audit failure");
        assertThat(status(loan)).isEqualTo("DISBURSED");assertThat(adjustments().view(actor,request).state()).isEqualTo("PENDING");
        reset(context.getBean(AuditService.class));
    }
    @Test void adjustmentsRejectPostingIntoAnExistingClosedPeriod(){
        jdbc.update("insert into accounting_period(id,sacco_id,starts_on,ends_on,state,created_by,created_at) values(?,?,'2026-09-01','2026-09-30','OPEN',?,now()),(?,?,'2026-10-01','2026-10-31','CLOSED',?,now())",UUID.randomUUID(),institution,actor.getMemberId(),UUID.randomUUID(),institution,actor.getMemberId());
        var loan=disbursed("D-ADJ-CLOSED");var request=adjustments().request(actor,adjustment(loan,"DISBURSEMENT_REVERSAL"));
        assertThatThrownBy(()->adjustments().decide(operator("B1"),request,UUID.randomUUID(),true,"Closed period")).isInstanceOf(IllegalArgumentException.class).hasMessage("voucher.error.period");
        assertThat(adjustments().view(actor,request).state()).isEqualTo("PENDING");assertThat(status(loan)).isEqualTo("DISBURSED");
    }
    @Test void concurrentAdjustmentApprovalPostsExactlyOneJournal()throws Exception{
        var loan=disbursed("D-ADJ-RACE");provide(loan,"1000.00");var id=adjustments().request(actor,adjustment(loan,"WRITE_OFF"));var reviewer=operator("B1");var key=UUID.randomUUID();var pool=Executors.newFixedThreadPool(2);
        try{var first=pool.submit(()->adjustments().decide(reviewer,id,key,true,"Concurrent identical review"));var second=pool.submit(()->adjustments().decide(reviewer,id,key,true,"Concurrent identical review"));assertThat(first.get(60,TimeUnit.SECONDS)).isEqualTo(second.get(60,TimeUnit.SECONDS));}finally{pool.shutdownNow();}
        assertThat(jdbc.queryForObject("select count(*) from gl_journal where source_type='LOAN_ADJUSTMENT' and source_reference=?",Integer.class,id.toString())).isEqualTo(1);
    }
    @Test void writeOffUsesRemainingPrincipalAfterPartialCollectionAndBackdatingCannotInvalidateAssessment(){
        var loan=disbursed("D-ADJ-PARTIAL");var payment=post(loan,"120.00","ADJ-PARTIAL");payment.setInterestAccountId(interest);service.repay(actor,payment);
        provide(loan,"900.00");var id=adjustments().request(actor,adjustment(loan,"WRITE_OFF"));adjustments().decide(operator("B1"),id,UUID.randomUUID(),true,"Reviewed remaining principal");
        assertThat(adjustments().view(actor,id).amount()).isEqualByComparingTo("900.00");
        assertThat(jdbc.queryForObject("select principal_paid from loan_ledgers where loan_application_id=?",BigDecimal.class,loan)).isEqualByComparingTo("100.00");
        var lastPoster=adjustments().view(actor,id).decidedBy();
        var originalReviewer=new AppUserPrincipal(context.getBean(MemberDirectoryService.class).find(lastPoster).orElseThrow(),EnumSet.allOf(UserClaim.class));
        var back=adjustments().request(originalReviewer,adjustment(loan,"WRITE_BACK"));adjustments().decide(actor,back,UUID.randomUUID(),true,"Reinstate remaining debt");
        var dated=post(loan,"10.00","ADJ-BACKDATED");dated.setInterestAccountId(interest);dated.setEffectiveDate(TODAY.minusDays(1));
        assertThatThrownBy(()->service.repay(actor,dated)).isInstanceOfAny(IllegalArgumentException.class,org.springframework.dao.DataAccessException.class);
        assertThat(adjustments().context(actor,loan).outstanding()).isEqualByComparingTo("900.00");
    }
    @Test void configuredProductChoicesIncludeExactAmountLimitsAndResolvedTenureLimits(){
        jdbc.update("update loan_product_settings set tenure_unit='DAYS',minimum_amount=1000,maximum_amount=9007199254740991.01,min_tenure=7,max_tenure=30 where id=?",product);
        var choice=service.choices(actor,"products","",0).stream().filter(c->c.id().equals(product)).findFirst().orElseThrow();
        assertThat(choice.tenureUnit()).isEqualTo("DAYS");
        assertThat(choice.minimumAmount()).isEqualTo("1000.00");assertThat(choice.maximumAmount()).isEqualTo("9007199254740991.01");
        assertThat(choice.minimumTenure()).isEqualTo(7);assertThat(choice.maximumTenure()).isEqualTo(30);
        assertThat(service.filterProduct(actor,product)).isEqualTo(choice);
        assertThat(service.recordProduct(actor,product)).isEqualTo(choice);
        jdbc.update("update loan_product_settings set tenure_unit=null,min_tenure=null,max_tenure=null,min_repayment_months=2,max_repayment_months=18 where id=?",product);
        var legacy=service.choices(actor,"products","",0).stream().filter(c->c.id().equals(product)).findFirst().orElseThrow();
        assertThat(legacy.tenureUnit()).isEqualTo("MONTHS");assertThat(legacy.minimumTenure()).isEqualTo(2);assertThat(legacy.maximumTenure()).isEqualTo(18);
        jdbc.update("update loan_product_settings set min_repayment_months=0,max_repayment_months=null,minimum_amount=null,maximum_amount=null where id=?",product);
        var defaults=service.filterProduct(actor,product);
        assertThat(defaults.minimumTenure()).isEqualTo(1);assertThat(defaults.maximumTenure()).isEqualTo(600);
        assertThat(defaults.minimumAmount()).isNull();assertThat(defaults.maximumAmount()).isNull();
    }
    @Test void pagedScheduleBalancesCarryForwardPrincipalAndInterestAcrossPages(){
        var f=form();f.setLoanMode("CUSTOM");f.setCustomApplicationCharge(BigDecimal.ZERO);f.setCustomProcessingCharge(BigDecimal.ZERO);f.setInsurancePremium(BigDecimal.ZERO);f.setProductId(null);f.setTenureUnit("MONTHS");f.setTenureValue(12);
        f.setCustomFrequency(RepaymentFrequency.WEEKLY);f.setInterestPercent(new BigDecimal("12"));
        var id=service.save(actor,f);service.disburse(actor,post(id,"1000.00","D-SCHEDULE-BALANCES"));
        var complete=service.detail(actor,id).schedule();
        var expectedTotal=complete.stream().map(row->row.principal().add(row.interest())).reduce(BigDecimal.ZERO,BigDecimal::add);
        assertThat(expectedTotal).isGreaterThan(new BigDecimal("1000.00"));
        assertThat(complete.getFirst().beginningBalance()).isEqualByComparingTo(expectedTotal);
        assertThat(complete).allSatisfy(row->assertThat(row.endingBalance()).isEqualByComparingTo(row.beginningBalance().subtract(row.principal()).subtract(row.interest())));
        var page=service.actualRepaymentSchedule(actor,id,1).orElseThrow();
        assertThat(page.rows()).hasSize(25);assertThat(page.hasNext()).isTrue();
        assertThat(page.rows().getFirst().number()).isEqualTo(26);
        assertThat(page.rows().getFirst().beginningBalance()).isEqualByComparingTo(complete.get(25).beginningBalance());
        assertThat(page.rows().getFirst().endingBalance()).isEqualByComparingTo(complete.get(25).endingBalance());
        var repaymentPage=ledger.view(id,actor,0,1).installments().getContent();
        assertThat(repaymentPage.getFirst().beginningBalance()).isEqualByComparingTo(page.rows().getFirst().beginningBalance());
        assertThat(repaymentPage.getFirst().getScheduledPayment()).isEqualByComparingTo(page.rows().getFirst().amount());
        assertThat(repaymentPage.getFirst().endingBalance()).isEqualByComparingTo(page.rows().getFirst().endingBalance());
        assertThat(service.actualRepaymentSchedule(actor,id,2).orElseThrow().rows().getLast().endingBalance()).isZero();
        assertThatThrownBy(()->service.actualRepaymentSchedule(operator("B2"),id,0)).isInstanceOf(AccessDeniedException.class);

        var collection=post(id,"100.00","R-SCHEDULE-BALANCES");
        collection.setPrincipalAccountId(null);
        var payment=service.repay(actor,collection);
        for(int number=1;number<=25;number++){
            var extra=post(id,"1.00","R-SCHEDULE-BALANCES-"+number);
            extra.setPrincipalAccountId(null);
            service.repay(actor,extra);
        }
        var firstPage=service.detailPage(actor,id,0,0);
        var secondPage=service.detailPage(actor,id,1,1);
        var first=firstPage.repaymentSchedule();
        var second=secondPage.repaymentSchedule();
        var third=service.detailPage(actor,id,2,0).repaymentSchedule();
        assertThat(first.rows()).hasSize(25);
        assertThat(second.rows()).hasSize(25);
        assertThat(first.hasNext() && second.hasNext()).isTrue();
        assertThat(third.hasNext()).isFalse();
        assertThat(java.util.stream.Stream.of(first,second,third).flatMap(p->p.rows().stream())
            .map(ScheduleRow::number))
            .containsExactlyElementsOf(complete.stream().map(ScheduleRow::number).toList());
        var firstHistory=firstPage.repaymentHistory();
        var secondHistory=secondPage.repaymentHistory();
        assertThat(firstHistory.rows()).hasSize(25).anySatisfy(row->assertThat(row.postingId()).isEqualTo(payment.id()));
        assertThat(secondHistory.rows()).hasSize(2);
        assertThat(firstHistory.hasNext()).isTrue();
        assertThat(secondHistory.hasNext()).isFalse();
        assertThat(firstHistory.rows()).doesNotContainAnyElementsOf(secondHistory.rows());
        assertThat(service.detailPage(actor,id,1,0).repaymentSchedule()).isEqualTo(second);
        assertThat(service.detailPage(actor,id,2,0).repaymentHistory()).isEqualTo(firstHistory);
    }
    @Test void repaymentFactsDescribeTheSelectedLoanBeforeAnyTransactions(){
        disbursed("D-REPORT-PARAMETERS");
        var reports=new com.sacco.mvp.accounting.reports.ManagementReportRepository(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var p=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(TODAY,TODAY,OffsetDateTime.now().plusSeconds(1),null,null,client,"",0,product);
        var kind=com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.LOAN_REPAYMENT_TRANSACTIONS;
        assertThat(reports.read(actor,kind,p,false).count()).isZero();
        var facts=reports.soleRepaymentLoan(actor,p);
        assertThat(facts).containsKey("loanId");
        assertThat((BigDecimal)facts.get("principalBalance")).isEqualByComparingTo("1000.00");
        assertThat(reports.soleRepaymentLoan(operator("B2"),p)).isEmpty();
        disbursed("D-REPORT-PARAMETERS-SECOND");
        assertThat(reports.soleRepaymentLoan(actor,p)).isEmpty();
    }
    @Test void expectedRepaymentsSelectsOneBorrowerAndRetainsBranchLoansAfterClientMoves() {
        var other = UUID.randomUUID();
        jdbc.update("""
            insert into members(id,sacco_id,station_id,member_no,full_name,status,position,is_member,password_hash,created_at)
            values (?,?,'B1',?,'Synthetic other borrower','ACTIVE','MEMBER',true,'test-only',now())
            """,other,institution,other.toString());
        var due = TODAY.plusDays(7);
        var first = form();
        first.setFirstPaymentDate(due);
        var firstId = service.save(actor,first);
        var firstFunding = post(firstId,"1000.00","D-EXPECTED-SELECTED");
        firstFunding.setFirstPaymentDate(due);
        var selectedLoan = service.disburse(actor,firstFunding).loanNumber();
        var second = form();
        second.setClientId(other);
        second.setFirstPaymentDate(due);
        var secondId = service.save(actor,second);
        var secondFunding = post(secondId,"1000.00","D-EXPECTED-OTHER");
        secondFunding.setFirstPaymentDate(due);
        var otherLoan = service.disburse(actor,secondFunding).loanNumber();

        var reports = new com.sacco.mvp.accounting.reports.ManagementReportRepository(
            new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var kind = com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.EXPECTED_REPAYMENTS;
        var cutoff = context.getBean(ApplicationClock.class).now();
        var filtered = new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            due,due,cutoff,null,null,client,"",0,product);
        var all = new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            due,due,cutoff,null,null,null,"",0,product);
        assertThat(reports.read(actor,kind,all,false).rows()).extracting(row->row.get("loanId"))
            .containsExactlyInAnyOrder(selectedLoan,otherLoan);

        jdbc.update("update members set station_id='B2',status='INACTIVE' where id=?",client);
        var preview = reports.read(actor,kind,filtered,false);
        assertThat(preview.rows()).extracting(row->row.get("loanId")).containsExactly(selectedLoan);
        assertThat(preview.excluded()).isZero();
        assertThat(reports.read(actor,kind,filtered,true).rows()).isEqualTo(preview.rows());
        assertThat(reports.read(operator("B2"),kind,filtered,false).rows()).isEmpty();
        assertThat(reports.clients(actor,client.toString(),0,null,true,null))
            .extracting(com.sacco.mvp.accounting.management.dto.ManagementReports.Choice::id).containsExactly(client);
        assertThat(reports.clients(actor,"",0,client,true,null))
            .extracting(com.sacco.mvp.accounting.management.dto.ManagementReports.Choice::id).containsExactly(client);
        var beforeDue = new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            due.minusDays(1),due.minusDays(1),cutoff,null,null,client,"",0,product);
        assertThat(reports.read(actor,kind,beforeDue,false).rows()).isEmpty();
    }

    @Test void referenceReportsReconcileGroupedReceiptsCorrectionsAndPortfolioBalances(){
        var first=disbursed("D-REFERENCE-1");var second=disbursed("D-REFERENCE-2");
        var receipt=receiptService().post(actor,receiptForm(first,second));
        var reports=new com.sacco.mvp.accounting.reports.ManagementReportRepository(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var p=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(TODAY.minusMonths(1).withDayOfMonth(1),TODAY,OffsetDateTime.now().plusSeconds(1),null,null,null,"",0);
        var filtered=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            p.from(),p.through(),p.cutoff(),null,null,client,"",0,product);
        var otherProduct=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            p.from(),p.through(),p.cutoff(),null,null,client,"",0,UUID.randomUUID());
        for(var kind:com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.values()){
            if(kind==com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.DAILY_COLLECTIONS ||
                kind==com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.CASHBOOK)continue;
            var preview=reports.read(actor,kind,filtered,false);
            var export=reports.read(actor,kind,filtered,true);
            assertThat(preview.count()).as(kind.name()).isEqualTo(2);
            assertThat(export.rows()).as(kind.name()).isEqualTo(preview.rows());
            assertThat(export.totals()).isEqualTo(preview.totals());
            assertThat(reports.read(actor,kind,otherProduct,false).count()).as(kind.name()).isZero();
        }
        var daily=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.DAILY_COLLECTIONS,p,false);
        assertThat(daily.totals().get("debit")).isEqualByComparingTo("2240.00");assertThat(daily.totals().get("credit")).isEqualByComparingTo("2240.00");assertThat(daily.excluded()).isZero();
        assertThat(daily.rows()).filteredOn(row->receipt.header().number().equals(row.get("documentNumber"))).isNotEmpty();
        var portfolio=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.LOAN_PORTFOLIO,p,false);
        assertThat(portfolio.count()).isEqualTo(2);assertThat(portfolio.excluded()).isZero();assertThat(portfolio.totals().get("principalBalance")).isEqualByComparingTo("1800.00");
        var risk=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.PORTFOLIO_RISK,p,false);assertThat(risk.totals().get("band0")).isEqualByComparingTo("1800.00");
        var analysis=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.PORTFOLIO_ANALYSIS,p,false);assertThat(analysis.totals().get("principalPaid")).isEqualByComparingTo("200.00");assertThat(analysis.totals().get("interestPaid")).isEqualByComparingTo("40.00");
        var cashbook=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.CASHBOOK,p,false);assertThat(cashbook.totals().get("moneyIn")).isEqualByComparingTo("240.00");assertThat(cashbook.totals().get("moneyOut")).isEqualByComparingTo("2000.00");
        assertThat(reports.read(operator("B2"),com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.DAILY_COLLECTIONS,p,false).count()).isZero();
        receiptService().reverse(operator("B1"),receipt.header().id(),UUID.randomUUID(),TODAY,"Reference report correction");
        var corrected=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.DAILY_COLLECTIONS,p,false);assertThat(corrected.count()).isGreaterThan(daily.count());assertThat(corrected.totals().get("debit")).isEqualByComparingTo("2480.00");assertThat(corrected.totals().get("credit")).isEqualByComparingTo("2480.00");
        assertThat(reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.PORTFOLIO_ANALYSIS,p,false).totals().get("principalBalance")).isEqualByComparingTo("2000.00");
        for(int n=0;n<26;n++){var extra=receiptForm(first);extra.getRows().getFirst().setAmount(BigDecimal.ONE);receiptService().post(actor,extra);}
        var all=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.DAILY_COLLECTIONS,p,false);assertThat(all.count()).isGreaterThanOrEqualTo(34);assertThat(all.rows()).hasSize(26);assertThat(all.totals().get("debit")).isEqualByComparingTo("2506.00");
        var secondPage=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(p.from(),p.through(),p.cutoff(),null,null,null,"",1);
        assertThat(reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.DAILY_COLLECTIONS,secondPage,false).rows()).hasSize((int)Math.min(26,all.count()-25));
        var noAccounts=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(p.from(),p.through(),p.cutoff(),UUID.randomUUID(),null,null,"",0);
        assertThat(reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.CASHBOOK,noAccounts,false).count()).isZero();
    }

    static com.sacco.mvp.clients.onboarding.dto.OnboardingDtos.OfficerChange officerChange(UUID client,UUID officer,int revision) {
        var change=new com.sacco.mvp.clients.onboarding.dto.OnboardingDtos.OfficerChange();
        change.setClientId(client);change.setOfficerId(officer);change.setRevision(revision);change.setRole("ACCOUNTANT");
        return change;
    }

    @Test void concurrentAssignmentsKeepOneOwnerAndFailedHandoversRollBackTheLoan() throws Exception {
        var first=operator("B1");var second=operator("B1");
        var owners=context.getBean(com.sacco.mvp.clients.onboarding.service.OnboardingService.class);
        var start=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var attempts=List.of(first,second).stream().map(officer->pool.submit(()->{
                start.await();
                try {
                    owners.assignOfficer(actor,client,UUID.randomUUID(),officerChange(client,officer.getMemberId(),0));
                    return "assigned";
                } catch(IllegalArgumentException ex) {return ex.getMessage();}
            })).toList();
            start.countDown();
            assertThat(List.of(attempts.getFirst().get(),attempts.getLast().get()))
                .containsExactlyInAnyOrder("assigned","recording.error.officerChanged");
        }
        var form=form();var transfer=officerChange(client,operator("B2").getMemberId(),1);
        transfer.setConfirmed(true);form.setOfficerChange(transfer);
        assertThatThrownBy(()->service.save(actor,form)).hasMessage("recording.error.officer");
        assertThat(jdbc.queryForObject("select count(*) from loan_applications where applicant_member_id=?",Integer.class,client)).isZero();
        transfer.setOfficerId(first.getMemberId());
        when(context.getBean(UserClaimService.class).effectiveClaims(eq(actor.getMemberId()),anyCollection(),anyBoolean()))
            .thenReturn(Set.of(UserClaim.LOAN_RECORDING_CREATE));
        assertThatThrownBy(()->owners.assignOfficer(actor,client,UUID.randomUUID(),transfer))
            .isInstanceOf(com.sacco.mvp.security.MissingPermissionException.class);
        assertThatThrownBy(()->owners.officerState(actor,client)).isInstanceOf(com.sacco.mvp.security.MissingPermissionException.class);
        assertThat(owners.officerState(first,client).revision()).isOne();
    }

    @Test void bulkAssignmentMovesExistingLoansAtomicallyAndOnlyOnce() {
        var owners=context.getBean(com.sacco.mvp.clients.onboarding.service.OnboardingService.class);
        var officer=operator("B1");
        UUID other=UUID.randomUUID();
        jdbc.update("""
            insert into members(id,sacco_id,station_id,member_no,full_name,status,position,is_member,password_hash,created_at)
            values (?,?,'B1',?,'Second client','ACTIVE','MEMBER',true,'test-only',now())
            """,other,institution,other.toString());
        var clients=List.of(client,other);
        UUID loan=service.save(actor,form());
        assertThat(owners.previewAssignment(actor,clients)).hasSize(2);
        UUID key=UUID.randomUUID();
        String role=officerChange(client,officer.getMemberId(),0).getRole();
        assertThatThrownBy(()->owners.assignClients(actor,clients,List.of(1,0),officer.getMemberId(),role,key))
            .hasMessage("officer.batch.changed");
        assertThat(owners.officerState(actor,other).revision()).isZero();
        assertThatThrownBy(()->owners.assignClients(actor,clients,List.of(0,0),operator("B2").getMemberId(),role,key))
            .hasMessage("recording.error.officer");
        owners.assignClients(actor,clients,List.of(0,0),officer.getMemberId(),role,key);
        owners.assignClients(actor,clients,List.of(0,0),officer.getMemberId(),role,key);
        assertThat(owners.officerState(actor,client).revision()).isOne();
        assertThat(owners.officerState(actor,other).revision()).isOne();
        assertThatThrownBy(()->owners.assignClients(actor,List.of(client),List.of(0),officer.getMemberId(),role,key))
            .hasMessage("officer.batch.changed");
        var personal=EnumSet.allOf(UserClaim.class);
        personal.remove(UserClaim.OTHER_OFFICER_PORTFOLIOS_VIEW);
        var claims=context.getBean(UserClaimService.class);
        when(claims.effectiveClaims(eq(officer.getMemberId()),anyCollection(),anyBoolean())).thenReturn(personal);
        assertThat(owners.previewAssignment(officer,clients)).hasSize(2);
        assertThat(service.list(officer,new Filter("",null,null,"","newest",0,null)).rows()).extracting(LoanRow::id).contains(loan);
        var reader=EnumSet.copyOf(personal);
        reader.remove(UserClaim.CLIENT_ONBOARDING_ASSIGN);
        when(claims.effectiveClaims(eq(officer.getMemberId()),anyCollection(),anyBoolean())).thenReturn(reader);
        assertThatThrownBy(()->owners.assignClients(officer,clients,List.of(1,1),actor.getMemberId(),role,UUID.randomUUID()))
            .isInstanceOfSatisfying(com.sacco.mvp.security.MissingPermissionException.class,
                e->assertThat(e.options()).containsExactly(List.of(UserClaim.CLIENT_ONBOARDING_ASSIGN)));
    }

    @Test void currentOfficerControlsRegistryLoanReadsAndReportParametersAfterRevocationAndHandover() {
        var owners=context.getBean(com.sacco.mvp.clients.onboarding.service.OnboardingService.class);
        var officer=operator("B1");
        var otherBranch=operator("B2");
        var clock=context.getBean(ApplicationClock.class);
        var guard=context.getBean(GeneralLedgerService.class);
        var repository=new ManagementReportRepository(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var reports=new com.sacco.mvp.accounting.management.service.ManagementReportService(repository,guard,clock,
            new ReportExportLimiter(1),new org.springframework.context.support.StaticMessageSource());
        var filter=new Filter("",null,null,"","newest",0,null);
        var loanForm=form();
        loanForm.setOfficerChange(officerChange(client,officer.getMemberId(),0));
        UUID loan=service.save(actor,loanForm);
        var cutoff=OffsetDateTime.now().plusSeconds(5);
        when(clock.now()).thenReturn(cutoff);
        service.disburse(actor,post(loan,"1000.00","D-PORTFOLIO"));
        var query=new Parameters(TODAY.minusMonths(1).withDayOfMonth(1),TODAY,cutoff,null,null,null,"",0);
        var foreign=new Parameters(query.from(),TODAY,cutoff,null,null,null,"",0,null,actor.getMemberId());

        assertThat(service.list(actor,filter).rows()).extracting(LoanRow::id).contains(loan);
        assertThat(reports.report(actor,Kind.LOAN_PORTFOLIO,query,true).count()).isOne();
        var restricted=EnumSet.allOf(UserClaim.class);
        restricted.remove(UserClaim.OTHER_OFFICER_PORTFOLIOS_VIEW);
        var grants=context.getBean(UserClaimService.class);
        for(var staff:List.of(actor,officer))
            when(grants.effectiveClaims(eq(staff.getMemberId()),anyCollection(),anyBoolean())).thenReturn(restricted);

        assertThat(owners.registry(actor,"","",null,0,"number_asc").records().rows()).isEmpty();
        assertThat(service.list(actor,filter).rows()).isEmpty();
        assertThatThrownBy(()->service.detail(actor,loan)).isInstanceOf(com.sacco.mvp.security.MissingPermissionException.class);
        assertThatThrownBy(()->owners.client(actor,client)).isInstanceOf(com.sacco.mvp.security.MissingPermissionException.class);
        assertThat(service.list(officer,filter).rows()).extracting(LoanRow::id).containsExactly(loan);
        assertThat(owners.client(officer,client).id()).isEqualTo(client);
        assertThat(service.list(otherBranch,filter).rows()).isEmpty();
        assertThatThrownBy(()->owners.client(otherBranch,client)).isInstanceOf(AccessDeniedException.class)
            .isNotInstanceOf(com.sacco.mvp.security.MissingPermissionException.class);
        assertThat(reports.choices(officer,Kind.LOAN_PORTFOLIO,"staff","",0)).extracting(c->c.id()).containsExactly(officer.getMemberId());
        assertThat(reports.choices(actor,Kind.LOAN_PORTFOLIO,"clients","",0)).isEmpty();
        assertThat(reports.report(actor,Kind.LOAN_PORTFOLIO,query,true).count()).isZero();
        assertThat(reports.preview(officer,Kind.LOAN_PORTFOLIO,query,"").count()).isOne();
        assertThat(reports.report(officer,Kind.LOAN_PORTFOLIO,query,true).parameters().officerId()).isEqualTo(officer.getMemberId());
        assertThatThrownBy(()->reports.report(officer,Kind.LOAN_PORTFOLIO,foreign,true))
            .isInstanceOfSatisfying(com.sacco.mvp.security.MissingPermissionException.class,
                denied->assertThat(denied.options()).containsExactly(List.of(UserClaim.OTHER_OFFICER_PORTFOLIOS_VIEW)));

        var transfer=officerChange(client,actor.getMemberId(),1);
        transfer.setConfirmed(true);
        when(clock.now()).thenReturn(cutoff.plusSeconds(1));
        owners.assignOfficer(officer,client,UUID.randomUUID(),transfer);
        assertThat(service.list(officer,filter).rows()).isEmpty();
        assertThat(service.list(actor,filter).rows()).extracting(LoanRow::id).containsExactly(loan);
        assertThat(reports.report(officer,Kind.LOAN_PORTFOLIO,query,true).count()).isZero();
    }

    @Test void loanReportsFollowClientOfficerHistoryWithinTheRecordedBranch() {
        var officer=operator("B1");
        var editor=operator("B1");
        var otherBranch=operator("B2");
        String staffNumber=officer.getMemberId().toString();
        jdbc.update("update members set staff_no=?,full_name='Synthetic officer' where id=?",staffNumber,officer.getMemberId());
        UUID otherClient=UUID.randomUUID();
        jdbc.update("""
            insert into members(id,sacco_id,station_id,member_no,full_name,status,position,is_member,password_hash,created_at)
            values (?,?,'B1',?,'Synthetic second client','ACTIVE','MEMBER',true,'test-only',now())
            """,otherClient,institution,otherClient.toString());
        var clock=context.getBean(ApplicationClock.class);
        var onboarding=new com.sacco.mvp.clients.onboarding.repository.OnboardingRepository(jdbc,context.getBean(ObjectMapper.class));
        onboarding.creation(actor,client,UUID.randomUUID(),UUID.randomUUID(),"fixture",clock.now());
        jdbc.update("""
            insert into client_onboarding_revision(id,client_id,sacco_id,station_id,sequence,mode,profile,request_key,payload_hash,actor_id,recorded_at)
            values(?,?,?,'B1',1,'RECORDED','{}'::jsonb,?,'fixture',?,?)
            """,UUID.randomUUID(),client,institution,UUID.randomUUID(),editor.getMemberId(),clock.now());

        var firstForm=form();
        firstForm.setOfficerChange(officerChange(client,officer.getMemberId(),0));
        var firstId=service.save(actor,firstForm);
        assertThat(service.save(actor,firstForm)).isEqualTo(firstId);
        assertThat(onboarding.officerState(actor,client).revision()).isOne();
        assertThat(onboarding.registry(actor,"","",null,0,"officer_name",TODAY,null)).filteredOn(r->r.id().equals(client))
            .extracting(r->r.officer()).containsExactly("Synthetic officer");
        var secondForm=form();
        secondForm.setClientId(otherClient);
        var secondId=service.save(actor,secondForm);
        var beforeFunding=OffsetDateTime.now();
        var fixtureTime=clock.now();
        String firstNumber;
        String secondNumber;
        try {
            when(clock.now()).thenReturn(beforeFunding.plusSeconds(1));
            firstNumber=service.disburse(actor,post(firstId,"1000.00","D-OFFICER-1")).loanNumber();
            secondNumber=service.disburse(actor,post(secondId,"1000.00","D-OFFICER-2")).loanNumber();
            receiptService().post(actor,receiptForm(firstId));
            var secondReceipt=receiptForm(secondId);
            secondReceipt.setClientId(otherClient);
            receiptService().post(actor,secondReceipt);
        } finally {
            when(clock.now()).thenReturn(fixtureTime);
        }
        var beforeOtherAssignment=beforeFunding.plusSeconds(2);
        var laterAssignment=beforeOtherAssignment.plusSeconds(1);
        var owners=context.getBean(com.sacco.mvp.clients.onboarding.service.OnboardingService.class);
        when(clock.now()).thenReturn(laterAssignment);
        owners.assignOfficer(actor,otherClient,UUID.randomUUID(),officerChange(otherClient,editor.getMemberId(),0));
        var transfer=officerChange(client,editor.getMemberId(),1);
        assertThatThrownBy(()->owners.assignOfficer(actor,client,UUID.randomUUID(),transfer)).hasMessage("recording.error.handover");
        transfer.setConfirmed(true);
        when(clock.today()).thenReturn(TODAY.plusDays(1));
        when(clock.now()).thenReturn(laterAssignment.plusSeconds(1));
        owners.assignOfficer(actor,client,UUID.randomUUID(),transfer);
        assertThat(onboarding.officerState(actor,client).name()).isEqualTo("Synthetic accountant");
        assertThatThrownBy(()->owners.assignOfficer(actor,client,UUID.randomUUID(),transfer)).hasMessage("recording.error.officerChanged");
        assertThat(owners.officerChoices(actor,"ACCOUNTANT","",0,otherBranch.getMemberId())).isEmpty();
        assertThat(owners.officerChoices(actor,"LOAN_OFFICER","",0,editor.getMemberId())).isEmpty();
        assertThatThrownBy(()->owners.officerState(otherBranch,client)).isInstanceOf(AccessDeniedException.class);
        when(clock.today()).thenReturn(TODAY);
        when(clock.now()).thenReturn(fixtureTime);

        var reports=new ManagementReportRepository(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        assertThat(reports.staff(actor,staffNumber,0,null)).extracting(choice->choice.id()).containsExactly(officer.getMemberId());
        assertThat(reports.staff(otherBranch,"",0,officer.getMemberId())).isEmpty();
        jdbc.update("update members set station_id='B2',status='INACTIVE' where id in (?,?)",officer.getMemberId(),client);
        assertThat(reports.staff(actor,"synthetic officer",0,null)).extracting(choice->choice.id()).containsExactly(officer.getMemberId());
        var foreign=mock(AppUserPrincipal.class);
        when(foreign.getSaccoId()).thenReturn("FOREIGN-"+institution);
        when(foreign.getStationId()).thenReturn("B1");
        assertThat(reports.staff(foreign,"",0,officer.getMemberId())).isEmpty();

        var from=TODAY.minusMonths(1).withDayOfMonth(1);
        var cutoff=laterAssignment.plusSeconds(1);
        var selected=new Parameters(from,TODAY,cutoff,null,null,null,"",0,product,officer.getMemberId());
        var other=new Parameters(from,TODAY,cutoff,null,null,null,"",0,product,editor.getMemberId());
        var afterTransfer=new Parameters(from,TODAY.plusDays(1),cutoff,null,null,null,"",0,product,officer.getMemberId());
        var otherBeforeAssignment=new Parameters(from,TODAY,beforeOtherAssignment,null,null,null,"",0,product,editor.getMemberId());
        var all=new Parameters(from,TODAY,cutoff,null,null,null,"",0,product);
        var differentClient=new Parameters(from,TODAY,cutoff,null,null,otherClient,"",0,product,officer.getMemberId());
        for(var kind:List.of(Kind.DISBURSED_LOANS_AUDIT,Kind.EXPECTED_REPAYMENTS,Kind.LOAN_REPAYMENT_TRANSACTIONS,
                Kind.LOAN_PORTFOLIO,Kind.PORTFOLIO_RISK,Kind.PORTFOLIO_ANALYSIS)){
            var preview=reports.read(actor,kind,selected,false);
            assertThat(preview.rows()).as(kind.name()).extracting(row->row.get("loanId")).containsExactly(firstNumber);
            assertThat(reports.read(actor,kind,selected,true)).isEqualTo(preview);
            assertThat(reports.read(actor,kind,other,false).rows()).as(kind.name())
                .extracting(row->row.get("loanId")).containsExactly(secondNumber);
            assertThat(reports.read(actor,kind,all,false).count()).as(kind.name()).isEqualTo(2);
            assertThat(reports.read(actor,kind,afterTransfer,false).count()).as(kind.name()).isZero();
            assertThat(reports.read(actor,kind,otherBeforeAssignment,false).count()).as(kind.name()).isZero();
            assertThat(reports.read(actor,kind,differentClient,false).count()).as(kind.name()).isZero();
            assertThat(reports.read(otherBranch,kind,selected,false).count()).as(kind.name()).isZero();
        }
        var selectedBeforeFunding=new Parameters(from,TODAY,beforeFunding,null,null,null,"",0,product,officer.getMemberId());
        var allBeforeFunding=new Parameters(from,TODAY,beforeFunding,null,null,null,"",0,product);
        assertThat(reports.read(actor,Kind.DISBURSED_LOANS_AUDIT,selectedBeforeFunding,false).excluded()).isEqualTo(1);
        assertThat(reports.read(actor,Kind.DISBURSED_LOANS_AUDIT,allBeforeFunding,false).excluded()).isEqualTo(2);
    }
    @Test void accountBudgetsPreserveRevisionsScopeRetriesAndConcurrentCreation()throws Exception{
        var repo=new com.sacco.mvp.accounting.management.repository.BudgetRepository(jdbc);
        var budget=new com.sacco.mvp.accounting.management.service.BudgetService(repo,context.getBean(GeneralLedgerService.class),context.getBean(ApplicationClock.class),context.getBean(AuditService.class));
        var tx=new org.springframework.transaction.support.TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        var f=new com.sacco.mvp.accounting.management.dto.ManagementReports.BudgetForm();f.setAccountId(cash);f.setYear(2027);f.setDate(TODAY);f.setAmounts(new ArrayList<>(Collections.nCopies(12,new BigDecimal("100.01"))));
        UUID id=tx.execute(s->budget.save(actor,f));UUID retry=tx.execute(s->budget.save(actor,f));assertThat(retry).isEqualTo(id);assertThat(budget.view(actor,id).total()).isEqualByComparingTo("1200.12");
        assertThatThrownBy(()->budget.view(operator("B2"),id)).hasMessage("management.error.budget");
        f.setRequestKey(UUID.randomUUID());f.setReplacesId(id);f.getAmounts().set(0,new BigDecimal("100.02"));UUID revised=tx.execute(s->budget.save(actor,f));
        assertThat(budget.view(actor,revised).revision()).isEqualTo(2);assertThat(budget.view(actor,id).total()).isEqualByComparingTo("1200.12");assertThat(budget.list(actor,2027,0,"code","asc").rows()).extracting(com.sacco.mvp.accounting.management.dto.ManagementReports.Budget::id).containsExactly(revised);
        f.setRequestKey(UUID.randomUUID());assertThatThrownBy(()->tx.execute(s->budget.save(actor,f))).hasMessage("management.error.revision");
        assertThatThrownBy(()->jdbc.update("update account_budget set budget_year=2028 where id=?",id)).hasMessageContaining("append-only");
        f.setReplacesId(null);f.setYear(2028);f.setRequestKey(UUID.randomUUID());try(var pool=Executors.newFixedThreadPool(2)){var calls=List.<Callable<UUID>>of(()->tx.execute(s->budget.save(actor,f)),()->tx.execute(s->budget.save(actor,f)));var results=pool.invokeAll(calls);assertThat(results.getFirst().get()).isEqualTo(results.getLast().get());}
        f.setAccountId(principal);assertThatThrownBy(()->tx.execute(s->budget.save(actor,f))).hasMessage("management.error.retry");
    }
    @Test void combinedReceiptColumnSortsExecuteOnPostedScopedSources(){
        var id=disbursed("D-SORT");
        var larger=receiptForm(id);larger.setReference("Z-SORT");var largeReceipt=receiptService().post(actor,larger);
        var smaller=receiptForm(id);smaller.setReference("A-SORT");smaller.getRows().getFirst().setAmount(new BigDecimal("40.00"));var smallReceipt=receiptService().post(actor,smaller);
        for(var column:List.of("number","date","party","reference","transactions","amount","status"))for(var direction:List.of("asc","desc")){
            var rows=receiptService().list(actor,new com.sacco.mvp.accounting.dto.VoucherDtos.Filter("SORT",null,null,"",column+"_"+direction,0,10)).rows();
            assertThat(rows).hasSize(2);
            if(column.equals("amount") || column.equals("reference"))assertThat(rows.getFirst().id()).isEqualTo(direction.equals("asc")?smallReceipt.header().id():largeReceipt.header().id());
        }
        assertThat(receiptService().list(operator("B2"),new com.sacco.mvp.accounting.dto.VoucherDtos.Filter("SORT",null,null,"","amount_asc",0,10)).rows()).isEmpty();
        var repository=new LoanRecordingRepository(jdbc);
        for(var sort:List.of("number_asc","number_desc","balance_asc","balance_desc"))assertThat(repository.loans(actor,new Filter("",null,null,"",sort,0,null,null),TODAY,10,0,null)).hasSize(1);
    }
    @Test void receiptBatchAccountLinkingIsScopedVersionedAndKeepsFrozenAccounts(){
        var loan=disbursed("D-BATCH-LINK");var batch=batches().create(actor,"Synthetic account linking");var item=UUID.randomUUID();
        var saved=batches().save(actor,batch,item,new com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.SaveItem(0,receiptForm(loan)));
        var command=new com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.LinkAccounts(saved.version());
        int journals=jdbc.queryForObject("select count(*) from gl_journal where sacco_id=?",Integer.class,institution);
        var nextInterest=account("NEXT-BATCH-INTEREST","INCOME","CREDIT","POSTING","INCOME");
        jdbc.update("update loan_product_settings set interest_gl_account_id=? where id=?",nextInterest,product);
        batches().linkAccounts(actor,batch,item,command);batches().linkAccounts(actor,batch,item,command);
        assertThat(service.linkedAccounts(actor,loan).orElseThrow().interestId()).isEqualTo(interest);
        assertThat(jdbc.queryForObject("select count(*) from gl_journal where sacco_id=?",Integer.class,institution)).isEqualTo(journals);
        assertThatThrownBy(()->batches().linkAccounts(operator("B2"),batch,item,command)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->batches().linkAccounts(operator("B1"),batch,item,command)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->batches().linkAccounts(actor,batch,item,new com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.LinkAccounts(saved.version()+1))).hasMessage("batch.error.stale");
        assertThat(batches().estimate(actor,batch,item).lines().getFirst().interestAccountId()).isEqualTo(interest);
    }
    @Test void unifiedReceiptPostsAllLoansOnceAndRetainsHistoricalReceipts(){
        var first=disbursed("D-GROUP-1");var second=disbursed("D-GROUP-2");var f=receiptForm(first,second);f.setReference("");
        f.getRows().getFirst().setDescription("X".repeat(501));
        assertThatThrownBy(()->receiptService().preview(actor,f)).hasMessage("voucher.error.text");
        f.getRows().getFirst().setDescription("");
        assertThat(receiptService().selected(actor,f).payerRequired()).isFalse();
        var preview=receiptService().preview(actor,f);assertThat(preview).hasSize(2);assertThat(preview.getFirst().principal()).isEqualByComparingTo("100.00");
        assertThat(preview.getFirst().description()).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from loan_repayment_transactions where sacco_id=?",Integer.class,institution)).isZero();
        var reserved=context.getBean(com.sacco.mvp.accounting.service.VoucherService.class).reserveNumber(actor,com.sacco.mvp.accounting.dto.VoucherDtos.Type.RECEIPT,TODAY,f.getRequestKey());
        var saved=receiptService().post(actor,f);assertThat(saved.header().total()).isEqualByComparingTo("240.00");assertThat(saved.rows()).hasSize(2);
        assertThat(saved.rows().getFirst().description()).isEmpty();
        assertThat(saved.header().number()).isEqualTo(reserved.number());
        assertThat(saved.header().reference()).isEqualTo(reserved.number());
        assertThat(saved.rows()).extracting(row->row.reference()).containsExactly(reserved.number()+"/1",reserved.number()+"/2");
        assertThat(jdbc.queryForObject("select consumed_at is not null from accounting_voucher_number_reservation where request_key=?",Boolean.class,f.getRequestKey())).isTrue();
        assertThat(receiptService().post(actor,f).header().id()).isEqualTo(saved.header().id());
        assertThat(jdbc.queryForObject("select count(*) from gl_journal where sacco_id=?",Integer.class,institution)).isEqualTo(4);
        assertThat(jdbc.queryForObject("select count(*) from accounting_voucher where sacco_id=?",Integer.class,institution)).isZero();
        assertThat(service.detail(actor,first).loan().outstandingPrincipal()).isEqualByComparingTo("900.00");
        f.getRows().getFirst().setAmount(new BigDecimal("121.00"));assertThatThrownBy(()->receiptService().post(actor,f)).hasMessage("voucher.error.retry");
        var historical=post(first,"10.00","HISTORICAL");historical.setInterestAccountId(interest);var old=service.repay(actor,historical);
        assertThat(receiptService().find(actor,old.id()).orElseThrow().rows()).hasSize(1);
        assertThat(receiptService().list(actor,new com.sacco.mvp.accounting.dto.VoucherDtos.Filter("",null,null,"","newest",0)).rows()).hasSize(2);
        assertThat(service.receiptForPosting(actor,saved.rows().getFirst().postingId())).contains(saved.header().id());
    }
    @Test void unifiedReceiptRollsBackEveryLoanWhenAnyRowFailsAndRejectsForeignClients(){
        var first=disbursed("D-ROLLBACK-1");var second=disbursed("D-ROLLBACK-2");var f=receiptForm(first,second);f.getRows().get(1).setAmount(new BigDecimal("9999.00"));
        assertThatThrownBy(()->receiptService().post(actor,f)).hasMessage("repayment.error.advance");
        assertThat(service.detail(actor,first).loan().outstandingPrincipal()).isEqualByComparingTo("1000.00");
        assertThat(jdbc.queryForObject("select count(*) from accountant_loan_receipt where sacco_id=?",Integer.class,institution)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from loan_repayment_transactions where sacco_id=?",Integer.class,institution)).isZero();
        var repeated=receiptForm(first,first);assertThatThrownBy(()->receiptService().post(actor,repeated)).hasMessage("voucher.error.loanRow");
        var foreign=receiptForm(first);foreign.setClientId(UUID.randomUUID());assertThatThrownBy(()->receiptService().post(actor,foreign)).hasMessage("recording.error.client");
        assertThatThrownBy(()->receiptService().choices(operator("B2"),"loans",client,"",0))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
    @Test void unifiedReceiptRequiresCompleteIndependentCorrectionAndPreservesAllocations(){
        var first=disbursed("D-REVERSE-1");var second=disbursed("D-REVERSE-2");var saved=receiptService().post(actor,receiptForm(first,second));
        assertThatThrownBy(()->receiptService().reverse(actor,saved.header().id(),UUID.randomUUID(),TODAY,"Correction")).hasMessage("voucher.error.independentCorrection");
        var correctionStaff=operator("B1");var correctionClaims=EnumSet.allOf(UserClaim.class);correctionClaims.remove(UserClaim.ACCOUNTING_BUSINESS_CREATE);
        var corrector=new AppUserPrincipal(context.getBean(MemberDirectoryService.class).find(correctionStaff.getMemberId()).orElseThrow(),correctionClaims);
        assertThatThrownBy(()->service.reverse(corrector,saved.rows().getFirst().postingId(),UUID.randomUUID(),TODAY,"Partial correction")).hasMessage("recording.error.receiptCorrection");
        var key=UUID.randomUUID();var reversed=receiptService().reverse(corrector,saved.header().id(),key,TODAY,"Correction");assertThat(reversed.header().reversesId()).isEqualTo(saved.header().id());assertThat(reversed.rows()).hasSize(2);
        assertThat(reversed.linkedReceiptNumber()).isEqualTo(saved.header().number());
        assertThat(receiptService().find(actor,saved.header().id()).orElseThrow().linkedReceiptNumber()).isEqualTo(reversed.header().number());
        var activity=statementActivity(cash);
        for(var receipt:List.of(saved,reversed)){
            assertThat(activity).filteredOn(a->receipt.header().number().equals(a.voucherNumber())).hasSize(2)
                .extracting(com.sacco.mvp.accounting.statements.dto.StatementModels.Activity::sourceUrl)
                .containsOnly("/finance/vouchers/receipts/"+receipt.header().id());
        }
        assertThat(receiptService().reverse(corrector,saved.header().id(),key,TODAY,"Correction").header().id()).isEqualTo(reversed.header().id());
        assertThat(service.detail(actor,first).loan().outstandingPrincipal()).isEqualByComparingTo("1000.00");assertThat(service.detail(actor,second).loan().outstandingPrincipal()).isEqualByComparingTo("1000.00");
        assertThat(receiptService().find(actor,saved.header().id()).orElseThrow().header().status()).isEqualTo("REVERSED");
    }
    @Test void unifiedReceiptConcurrentRetriesAndAuditFailureAreAtomic()throws Exception{
        var id=disbursed("D-CONCURRENT");var f=receiptForm(id);var pool=Executors.newFixedThreadPool(2);
        try{var a=pool.submit(()->receiptService().post(actor,f));var b=pool.submit(()->receiptService().post(actor,f));assertThat(a.get(60,TimeUnit.SECONDS).header().id()).isEqualTo(b.get(60,TimeUnit.SECONDS).header().id());}finally{pool.shutdownNow();}
        var failed=receiptForm(id);failed.setReference("AUDIT-FAIL");doThrow(new IllegalStateException("Synthetic audit failure")).when(context.getBean(AuditService.class)).logEvent(eq("ACCOUNTING"),any(),eq("LOAN_RECEIPT_POSTED"),any(),any(),any(),any(),any(),any(),any(),any());
        assertThatThrownBy(()->receiptService().post(actor,failed)).hasMessage("Synthetic audit failure");assertThat(service.detail(actor,id).loan().outstandingPrincipal()).isEqualByComparingTo("900.00");
        assertThat(jdbc.queryForObject("select count(*) from accountant_loan_receipt where sacco_id=?",Integer.class,institution)).isEqualTo(1);
    }
    @Test void unifiedReceiptScopeRevocationClosedPeriodsAndDuplicateReferencesFailClosed(){
        var id=disbursed("D-SECURITY");var f=receiptForm(id);var saved=receiptService().post(actor,f);
        assertThat(receiptService().find(operator("B2"),saved.header().id())).isEmpty();
        var duplicate=receiptForm(id);duplicate.setReference(f.getReference());
        assertThatThrownBy(()->receiptService().post(actor,duplicate)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(service.detail(actor,id).loan().outstandingPrincipal()).isEqualByComparingTo("900.00");
        var closedDate=LocalDate.of(2026,9,15);
        jdbc.update("insert into accounting_period(id,sacco_id,starts_on,ends_on,state,created_by,created_at) values(?,?,?,?,'CLOSED',?,now())",UUID.randomUUID(),institution,closedDate,closedDate,actor.getMemberId());
        var closedForm=receiptForm(id);closedForm.setEffectiveDate(closedDate);
        assertThatThrownBy(()->receiptService().post(actor,closedForm)).hasMessage("voucher.error.period");
        when(context.getBean(UserClaimService.class).effectiveClaims(eq(actor.getMemberId()),anyCollection(),anyBoolean())).thenReturn(Set.of());
        assertThatThrownBy(()->receiptService().find(actor,saved.header().id())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->receiptService().export(actor,saved.header().id())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->receiptService().post(actor,receiptForm(id))).isInstanceOf(AccessDeniedException.class);
    }
    com.sacco.mvp.accounting.batch.service.ReceiptBatchService batches(){return context.getBean(com.sacco.mvp.accounting.batch.service.ReceiptBatchService.class);}
    void seedHistoricalPolicy(){jdbc.update("insert into repayment_accounting_policy(id,sacco_id,version,effective_from,allocation_order,interest_account_id,reason,request_key,created_by,created_at) values(?,?,1,?,'INTEREST_FIRST',?,'Historical test policy',?,?,?)",UUID.randomUUID(),institution,LocalDate.of(2026,9,1),interest,UUID.randomUUID(),actor.getMemberId(),context.getBean(ApplicationClock.class).now());}
    UUID batchItem(UUID batch,com.sacco.mvp.accounting.dto.VoucherDtos.Form form){UUID id=UUID.randomUUID();batches().save(actor,batch,id,new com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.SaveItem(0,form));return id;}
    void processBatch(UUID id,boolean post){var summary=batches().get(actor,id);batches().start(actor,id,summary.batch().version(),post);var runner=new com.sacco.mvp.accounting.batch.service.ReceiptBatchWorker(context.getBean(com.sacco.mvp.accounting.batch.service.ReceiptBatchWorkerService.class),new io.micrometer.core.instrument.simple.SimpleMeterRegistry());for(int n=0;n<30 && Set.of("VALIDATING","POSTING").contains(batches().get(actor,id).batch().state());n++)runner.tick();}
    @Test void batchWithoutSettingsRoutesMixedProductPrincipalAndInterestToTheirFrozenAccounts(){
        UUID first=disbursed("D-MAPPED-FIRST");
        UUID secondPrincipal=account("PRODUCT2-PRINCIPAL","ASSET","DEBIT","POSTING","LOAN_PRINCIPAL");
        UUID secondInterest=account("PRODUCT2-INTEREST","INCOME","CREDIT","POSTING","INCOME");
        UUID secondProduct=UUID.randomUUID();
        jdbc.update("insert into loan_product_settings select (jsonb_populate_record(null::loan_product_settings,to_jsonb(p)||jsonb_build_object('id',?::text,'product_code','SECOND-MAPPED','product_name','Second mapped product','principal_gl_account_id',?::text,'interest_gl_account_id',?::text))).* from loan_product_settings p where id=?",secondProduct,secondPrincipal,secondInterest,product);
        var secondForm=form();secondForm.setProductId(secondProduct);UUID second=service.save(actor,secondForm);var funding=post(second,"1000.00","D-MAPPED-SECOND");funding.setPrincipalAccountId(null);service.disburse(actor,funding);
        var batch=batches().create(actor,"Mixed product collections");var input=receiptForm(first,second);input.setInterestAccountId(null);batchItem(batch,input);processBatch(batch,false);
        var preview=batches().items(actor,batch,0,"").rows().getFirst().preview();
        assertThat(preview.lines()).extracting(com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.PlanLine::interestAccountId).containsExactly(interest,secondInterest);
        assertThat(preview.lines()).extracting(com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.PlanLine::principalAccountId).containsExactly(principal,secondPrincipal);
        assertThat(preview.lines()).extracting(com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.PlanLine::product).containsExactly("Synthetic business loan","Second mapped product");
        processBatch(batch,true);assertThat(batches().get(actor,batch).posted()).isEqualTo(1);
        var saved=batches().items(actor,batch,0,"").rows().getFirst();var receipt=receiptService().find(actor,saved.receiptId()).orElseThrow();
        for(int n=0;n<2;n++){var row=receipt.rows().get(n);UUID expectedPrincipal=n==0?principal:secondPrincipal,expectedInterest=n==0?interest:secondInterest;
            var posting=service.posting(actor,row.postingId());assertThat(jdbc.queryForObject("select credit from gl_journal_line where journal_id=? and account_id=?",BigDecimal.class,posting.journalId(),expectedPrincipal)).isEqualByComparingTo("100.00");
            assertThat(jdbc.queryForObject("select credit from gl_journal_line where journal_id=? and account_id=?",BigDecimal.class,posting.journalId(),expectedInterest)).isEqualByComparingTo("20.00");}
        var corrected=receiptService().reverse(operator("B1"),receipt.header().id(),UUID.randomUUID(),TODAY,"Correct mixed product receipt");
        assertThat(corrected.rows()).hasSize(2);assertThat(service.detail(actor,first).loan().outstandingPrincipal()).isEqualByComparingTo("1000.00");assertThat(service.detail(actor,second).loan().outstandingPrincipal()).isEqualByComparingTo("1000.00");
    }
    com.sacco.mvp.accounting.loans.service.LoanProductAccountService productAccountService(){
        return new com.sacco.mvp.accounting.loans.service.LoanProductAccountService(new com.sacco.mvp.accounting.loans.repository.LoanProductAccountRepository(jdbc),context.getBean(ApplicationClock.class),context.getBean(AuditService.class),context.getBean(GeneralLedgerService.class));
    }
    void configureProductAccounts(UUID principalAccount,UUID interestAccount){
        new org.springframework.transaction.support.TransactionTemplate(context.getBean(PlatformTransactionManager.class)).executeWithoutResult(tx->{
            var selected=context.getBean(LoanProductSettingRepository.class).findById(product).orElseThrow();
            productAccountService().configure(selected,actor.getMemberId(),principalAccount,interestAccount);
        });
    }
    @Test void productAccountSearchIncludesOnlyPostingAccountsAcrossClassificationsWithScopedPagination(){
        var expected=new ArrayList<UUID>();
        String[] types={"ASSET","LIABILITY","EQUITY","EXPENSE","INCOME"};
        for(int n=0;n<28;n++)expected.add(account("MAPPING-"+String.format("%03d",n),types[n%5],"DEBIT","POSTING","OTHER"));
        UUID heading=account("MAPPING-GROUP","ASSET","DEBIT","HEADING","OTHER");
        UUID control=account("MAPPING-PRINCIPAL","ASSET","DEBIT","POSTING","LOAN_PRINCIPAL");expected.add(control);
        var service=productAccountService();
        for(String category:List.of("PRINCIPAL","INTEREST")){
            var first=service.choices(institution,category,"mapping",0,null);var last=service.choices(institution,category,"mapping",1,null);
            assertThat(first).extracting(Choice::id).containsExactlyElementsOf(expected.subList(0,26));
            assertThat(last).extracting(Choice::id).containsExactlyElementsOf(expected.subList(25,29));
            assertThat(service.choices(institution,category,"",0,heading)).isEmpty();
            assertThat(service.choices(institution,category,"",0,control)).extracting(Choice::id).containsExactly(control);
            assertThat(service.choices(institution,category,"mapping-001",0,expected.get(1))).extracting(Choice::id).containsExactly(expected.get(1));
            assertThat(service.choices(institution+"-foreign",category,"mapping",0,expected.get(1))).isEmpty();
            assertThat(service.choices(institution,category,"%' OR '1'='1",0,null)).isEmpty();
        }
    }
    @Test void productMappingsSaveAnyClassificationButRejectHeadingsInactiveAndForeignAccounts(){
        var repository=new com.sacco.mvp.accounting.loans.repository.LoanProductAccountRepository(jdbc);
        for(String type:List.of("ASSET","LIABILITY","EQUITY","EXPENSE","INCOME")){
            UUID first=account("ANY-"+type,type,"CREDIT","POSTING","OTHER"),second=account("OTHER-"+type,type,"DEBIT","POSTING","OTHER");
            configureProductAccounts(first,second);
            assertThat(jdbc.queryForMap("select principal_gl_account_id,interest_gl_account_id from loan_product_settings where id=?",product))
                .containsEntry("principal_gl_account_id",first).containsEntry("interest_gl_account_id",second);
            assertThat(repository.valid(institution+"-foreign",first)).isFalse();
        }
        UUID heading=account("HEADING","ASSET","DEBIT","HEADING","OTHER"),inactive=account("INACTIVE","EXPENSE","DEBIT","POSTING","OTHER");
        context.getBean(GeneralLedgerService.class).deactivateAccount(actor,inactive);
        UUID control=account("PRODUCT-PRINCIPAL","ASSET","DEBIT","POSTING","LOAN_PRINCIPAL");
        configureProductAccounts(control,interest);
        configureProductAccounts(interest,control);
        assertThatThrownBy(()->configureProductAccounts(heading,interest)).hasMessage("recording.error.productAccountsInvalid");
        assertThatThrownBy(()->configureProductAccounts(principal,inactive)).hasMessage("recording.error.productAccountsInvalid");
    }
    @Test void arbitraryProductAccountTypesSupportFundingReceiptsAndIndependentReversal(){
        principal=account("CUSTOM-PRINCIPAL","LIABILITY","CREDIT","POSTING","OTHER");interest=account("CUSTOM-INTEREST","EXPENSE","DEBIT","POSTING","OTHER");
        configureProductAccounts(principal,interest);
        UUID loan=disbursed("D-CUSTOM-ACCOUNTS");var input=receiptForm(loan);var receipt=receiptService().post(actor,input);
        assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("900.00");
        var posting=service.posting(actor,receipt.rows().getFirst().postingId());
        assertThat(jdbc.queryForObject("select credit from gl_journal_line where journal_id=? and account_id=?",BigDecimal.class,posting.journalId(),interest)).isEqualByComparingTo("20.00");
        assertThat(receiptService().post(actor,input).header().id()).isEqualTo(receipt.header().id());
        receiptService().reverse(operator("B1"),receipt.header().id(),UUID.randomUUID(),TODAY,"Correct custom-account receipt");
        assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("1000.00");
        assertThatThrownBy(()->service.receiptPreview(operator("B2"),receiptForm(loan))).isInstanceOf(AccessDeniedException.class);
    }
    @Test void generatedAccountRenumberingPreservesPostedLoansAndContinuesRepayment() throws Exception {
        var accounting=context.getBean(GeneralLedgerService.class);accounting.initializeChart(actor);
        var books=new GeneralLedgerRepository(jdbc);
        String stem="LP-"+product.toString().replace("-","").toUpperCase(Locale.ROOT);
        principal=accounting.createAccount(actor,new com.sacco.mvp.accounting.dto.GeneralLedgerDtos.AccountCommand(stem+"-P","Legacy product principal","ASSET","DEBIT","POSTING","OTHER",books.accountCode(institution,"100000").orElseThrow().id(),null,null));
        interest=accounting.createAccount(actor,new com.sacco.mvp.accounting.dto.GeneralLedgerDtos.AccountCommand(stem+"-I","Legacy product interest","INCOME","CREDIT","POSTING","INCOME",books.accountCode(institution,"500000").orElseThrow().id(),null,null));
        configureProductAccounts(principal,interest);
        var pair=new com.sacco.mvp.accounting.dto.GeneralLedgerDtos.ProductAccountVersions(books.currentVersion(institution,principal).orElseThrow(),books.currentVersion(institution,interest).orElseThrow());
        var tx=new org.springframework.transaction.support.TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        tx.executeWithoutResult(t->new com.sacco.mvp.accounting.loans.repository.LoanProductAccountRepository(jdbc).provision(institution,actor.getStationId(),product,actor.getMemberId(),pair,OffsetDateTime.now()));
        UUID loan=disbursed("D-NUMBER-CORRECTION");receiptService().post(actor,receiptForm(loan));
        var lines=jdbc.queryForList("select id,account_id,account_version_id,debit,credit from gl_journal_line where sacco_id=? order by id",institution);
        var binding=jdbc.queryForMap("select * from loan_product_account_binding where loan_id=?",loan);
        var balance=service.detail(actor,loan).loan().outstandingPrincipal();
        String sql=new org.springframework.core.io.ClassPathResource("db/migration/V150__generated_loan_account_coa_numbers.sql").getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        tx.executeWithoutResult(t->jdbc.execute(sql));
        assertThat(jdbc.queryForList("select id,account_id,account_version_id,debit,credit from gl_journal_line where sacco_id=? order by id",institution)).isEqualTo(lines);
        assertThat(jdbc.queryForMap("select * from loan_product_account_binding where loan_id=?",loan)).isEqualTo(binding);
        assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo(balance);
        assertThat(books.account(institution,principal).orElseThrow().code()).isEqualTo("131001");
        assertThat(books.account(institution,interest).orElseThrow().code()).isEqualTo("511001");
        String placement=new org.springframework.core.io.ClassPathResource("db/migration/V156__loan_product_current_assets_and_fee_income.sql").getContentAsString(java.nio.charset.StandardCharsets.UTF_8).split("ALTER TABLE loan_charge_policy",2)[0];
        tx.executeWithoutResult(t->jdbc.execute(placement));
        assertThat(books.account(institution,principal).orElseThrow().code()).isEqualTo("112001");
        assertThat(jdbc.queryForList("select id,account_id,account_version_id,debit,credit from gl_journal_line where sacco_id=? order by id",institution)).isEqualTo(lines);
        assertThat(jdbc.queryForMap("select * from loan_product_account_binding where loan_id=?",loan)).isEqualTo(binding);
        var input=receiptForm(loan);var collected=receiptService().post(actor,input);
        assertThat(receiptService().post(actor,input).header().id()).isEqualTo(collected.header().id());
        receiptService().reverse(operator("B1"),collected.header().id(),UUID.randomUUID(),TODAY,"Correct post-numbering receipt");
        assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo(balance);
    }
    @Test void arbitraryProductAccountTypesSupportChargedLoansAndBatchReceipts(){
        principal=account("CUSTOM-PRINCIPAL","EQUITY","CREDIT","POSTING","OTHER");interest=account("CUSTOM-INTEREST","ASSET","DEBIT","POSTING","INTEREST_RECEIVABLE");
        configureProductAccounts(principal,interest);chargePolicy("SEPARATE");
        UUID loan=chargedLoan();service.disburse(actor,chargedFunding(loan));
        var collected=receiptService().post(actor,receiptForm(loan));
        receiptService().reverse(operator("B1"),collected.header().id(),UUID.randomUUID(),TODAY,"Correct charged receipt");
        assertThat(service.chargeSummary(actor,loan).balance().outstanding()).isEqualByComparingTo("30.00");
        receiptService().post(actor,receiptForm(loan));
        assertThat(service.chargeSummary(actor,loan).balance().outstanding()).isZero();
        UUID batch=batches().create(actor,"Configured account types");batchItem(batch,receiptForm(loan));processBatch(batch,false);processBatch(batch,true);
        assertThat(batches().get(actor,batch).posted()).isEqualTo(1);
        assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("810.00");
        assertThat(service.chargeSummary(actor,loan).balance().outstanding()).isZero();
    }
    @Test void arbitraryTopUpAccountsRetainSourceInterestAndReverseExactly(){
        principal=account("SOURCE-PRINCIPAL","LIABILITY","CREDIT","POSTING","OTHER");interest=account("SOURCE-INTEREST","EXPENSE","DEBIT","POSTING","OTHER");
        configureProductAccounts(principal,interest);UUID source=topUpSource(),sourceInterest=interest;
        principal=account("NEXT-PRINCIPAL","EQUITY","CREDIT","POSTING","OTHER");interest=account("NEXT-INTEREST","ASSET","DEBIT","POSTING","OTHER");
        configureProductAccounts(principal,interest);UUID loan=recordTopUp(source);var input=topUpPost(loan);input.setInterestAccountId(sourceInterest);
        var posting=service.disburse(actor,input);var topUp=service.topUp(actor,loan).orElseThrow();
        assertThat(jdbc.queryForObject("select credit from gl_journal_line where journal_id=? and account_id=?",BigDecimal.class,posting.journalId(),sourceInterest)).isEqualByComparingTo(topUp.interest());
        var correction=service.reverseTopUp(operator("B1"),loan,UUID.randomUUID(),TODAY,"Correct configured-account transfer","Synthetic returned funds evidence");
        assertThat(jdbc.queryForObject("select sum(debit-credit) from gl_journal_line where journal_id in (?,?)",BigDecimal.class,posting.journalId(),correction.journalId())).isZero();
        assertThat(status(source)).isEqualTo("DISBURSED");assertThat(status(loan)).isEqualTo("DISBURSEMENT_REVERSED");
    }
    @Test void productEditsApplyToLaterDisbursementsAndCannotRedirectExistingLoanPayments(){
        UUID loan=disbursed("D-FROZEN-ACCOUNTS");UUID nextPrincipal=account("NEXT-PRINCIPAL","ASSET","DEBIT","POSTING","LOAN_PRINCIPAL"),nextInterest=account("NEXT-INTEREST","INCOME","CREDIT","POSTING","INCOME");
        jdbc.update("update loan_product_settings set principal_gl_account_id=?,interest_gl_account_id=? where id=?",nextPrincipal,nextInterest,product);
        var input=post(loan,"120.00","FROZEN-PAYMENT");input.setPrincipalAccountId(null);input.setInterestAccountId(null);var paid=service.repay(actor,input);
        assertThat(jdbc.queryForObject("select interest_account_id from accountant_loan_post where id=?",UUID.class,paid.id())).isEqualTo(interest);
        assertThat(service.repay(actor,input).id()).isEqualTo(paid.id());
        var second=service.save(actor,form());var funding=post(second,"1000.00","D-NEXT-FUNDING");funding.setPrincipalAccountId(null);var funded=service.disburse(actor,funding);
        assertThat(jdbc.queryForObject("select principal_account_id from accountant_loan_post where id=?",UUID.class,funded.id())).isEqualTo(nextPrincipal);
        service.linkExistingProductAccounts(actor,loan);assertThat(service.linkedAccounts(actor,loan).orElseThrow().interestId()).isEqualTo(interest);
        assertThatThrownBy(()->jdbc.update("update loan_product_account_binding set interest_account_id=? where loan_id=?",nextInterest,loan)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(()->jdbc.update("delete from loan_product_account_binding where loan_id=?",loan)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(()->service.linkExistingProductAccounts(operator("B2"),loan)).isInstanceOf(AccessDeniedException.class);
    }
    @Test void missingProductMappingBlocksFundingAndForgedAccountOverridesCannotPost(){
        UUID loan=service.save(actor,form());jdbc.update("update loan_product_settings set principal_gl_account_id=null,interest_gl_account_id=null where id=?",product);
        assertThatThrownBy(()->service.disburse(actor,post(loan,"1000.00","D-UNMAPPED"))).hasMessage("recording.error.productAccountsMissing");
        assertThat(jdbc.queryForObject("select count(*) from accountant_loan_post where loan_id=?",Integer.class,loan)).isZero();
        jdbc.update("update loan_product_settings set principal_gl_account_id=?,interest_gl_account_id=? where id=?",principal,interest,product);service.disburse(actor,post(loan,"1000.00","D-MAPPED"));
        var payment=post(loan,"120.00","FORGED");payment.setInterestAccountId(cash);assertThatThrownBy(()->service.repay(actor,payment)).hasMessage("recording.error.account");
        assertThat(jdbc.queryForObject("select count(*) from accountant_loan_post where loan_id=? and kind='PAYMENT'",Integer.class,loan)).isZero();
    }
    @Test void inactiveFrozenAccountsFailBatchRevalidationWithoutReceivingMoney(){
        seedHistoricalPolicy();UUID loan=disbursed("D-INACTIVE-MAPPING");UUID batch=batches().create(actor,"Inactive account guard");batchItem(batch,receiptForm(loan));processBatch(batch,false);
        context.getBean(GeneralLedgerService.class).deactivateAccount(actor,interest);
        assertThat(jdbc.queryForObject("select active from gl_account where id=?",Boolean.class,interest)).isFalse();processBatch(batch,true);
        assertThat(batches().get(actor,batch).posted()).isZero();assertThat(batches().get(actor,batch).failed()).isEqualTo(1);
        assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("1000.00");
    }
    @Test void receiptBatchCreationAssignsDistinctNamesAndReusesTheDraftOnConcurrentRetry() throws Exception {
        UUID requestKey = UUID.randomUUID();
        UUID first;
        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            Callable<UUID> create = () -> {
                start.await();
                return batches().create(actor, requestKey);
            };
            var original = pool.submit(create);
            var retry = pool.submit(create);
            start.countDown();
            first = original.get(15, TimeUnit.SECONDS);
            assertThat(retry.get(15, TimeUnit.SECONDS)).isEqualTo(first);
        }
        UUID second = batches().create(actor, UUID.randomUUID());
        var draft = batches().get(actor, first);
        assertThat(draft.batch().title()).matches("BP-[0-9A-F]{6}");
        assertThat(draft.batch().state()).isEqualTo("DRAFT");
        assertThat(draft.receipts()).isZero();
        assertThat(batches().get(actor, second).batch().title()).matches("BP-[0-9A-F]{6}")
            .isNotEqualTo(draft.batch().title());
        assertThat(batches().list(actor, "", 0).rows()).hasSize(2);
        verify(context.getBean(AuditService.class)).logEvent("ACCOUNTING", first, "RECEIPT_BATCH_CREATED",
            actor.getMemberId(), AuditEventStatus.SUCCESS, "Receipt batch", "RECEIPT_BATCH", first.toString(),
            institution, "B1", Map.of());
        assertThat(batches().list(operator("B2"), "", 0).rows()).isEmpty();
    }

    @Test void receiptBatchStagesRepeatedLoansAndPostsEachReceiptExactlyOnce(){
        seedHistoricalPolicy();var first=disbursed("D-BATCH-1");var second=disbursed("D-BATCH-2");var batch=batches().create(actor,"Daily collections");
        var form=receiptForm(first,second);
        var firstLoan=service.detail(actor,first).loan();
        String oldPickerLabel=firstLoan.number()+" - "+firstLoan.product();
        form.getRows().getFirst().setDescription(oldPickerLabel);
        form.getRows().getLast().setDescription("");
        batchItem(batch,form);batchItem(batch,receiptForm(first));processBatch(batch,false);
        var validated=batches().items(actor,batch,0,"").rows();assertThat(validated).allMatch(i->i.state().equals("READY"));
        assertThat(validated.getFirst().form().getRows().getLast().getDescription()).isEmpty();
        assertThat(validated.getFirst().preview().interest()).isEqualByComparingTo("40.00");assertThat(validated.getLast().preview().interest()).isZero();assertThat(validated.getLast().preview().principal()).isEqualByComparingTo("120.00");
        assertThat(jdbc.queryForObject("select count(*) from accountant_loan_receipt where sacco_id=?",Integer.class,institution)).isZero();
        processBatch(batch,true);var result=batches().get(actor,batch);assertThat(result.batch().state()).isEqualTo("COMPLETED");assertThat(result.posted()).isEqualTo(2);assertThat(result.postedTotal()).isEqualByComparingTo("360.00");
        var worker=context.getBean(com.sacco.mvp.accounting.batch.service.ReceiptBatchWorkerService.class);assertThat(worker.claim()).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from loan_repayment_transactions where sacco_id=? and allocation_policy_id is not null",Integer.class,institution)).isEqualTo(3);
        var saved=batches().items(actor,batch,0,"").rows().getFirst();
        var receipt=receiptService().find(actor,saved.receiptId()).orElseThrow();
        assertThat(receipt.header().reference()).isEqualTo("Daily collections / 1");
        assertThat(receipt.rows()).extracting(row->row.reference()).containsExactly("Daily collections / 1 / 1","Daily collections / 1 / 2");
        var fromRegister=receiptService().list(actor,new com.sacco.mvp.accounting.dto.VoucherDtos.Filter(
            "Daily collections",null,null,"","reference_asc",0,25)).rows();
        assertThat(fromRegister).extracting(row->row.reference()).containsExactlyInAnyOrder("Daily collections / 1","Daily collections / 2");
        assertThat(service.posting(actor,receipt.rows().getFirst().postingId()).reference()).isEqualTo(receipt.header().number()+" · Daily collections / 1 / 1");
        var reports=new com.sacco.mvp.accounting.reports.ManagementReportRepository(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var reportFilter=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            TODAY.minusMonths(1),TODAY,context.getBean(ApplicationClock.class).now(),null,null,client,"",0);
        var daily=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.DAILY_COLLECTIONS,reportFilter,false);
        assertThat(daily.rows()).extracting(row->row.get("documentReference")).contains("Daily collections / 1","Daily collections / 2");
        var cashbook=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.CASHBOOK,reportFilter,false);
        String number=receipt.header().number();
        assertThat(daily.rows()).filteredOn(row->number.equals(row.get("documentNumber"))).isNotEmpty()
            .allSatisfy(row->assertThat(row).containsEntry("transaction","Loan repayment"));
        assertThat(daily.rows()).anySatisfy(row->assertThat(row).containsEntry("transaction","Loan collection"));
        assertThat(cashbook.rows()).filteredOn(row->number.equals(row.get("reference"))).isNotEmpty()
            .allSatisfy(row->assertThat(row).containsEntry("particulars","Loan repayment"));
        assertThat(statementActivity(cash)).filteredOn(row->number.equals(row.voucherNumber())).hasSize(2)
            .allSatisfy(row->{
                assertThat(row.description()).isEqualTo("Loan repayment");
                assertThat(row.sourceUrl()).isEqualTo("/finance/vouchers/receipts/"+receipt.header().id());
            });
        assertThat(service.posting(actor,receipt.rows().getFirst().postingId()).notes()).isEqualTo("Loan repayment");
        assertThat(jdbc.queryForObject("select description from accountant_loan_receipt_row where receipt_id=? and line_no=1",String.class,receipt.header().id()))
            .isEqualTo(oldPickerLabel);
        var priorLocale=org.springframework.context.i18n.LocaleContextHolder.getLocaleContext();
        try {
            org.springframework.context.i18n.LocaleContextHolder.setLocale(Locale.forLanguageTag("sw"));
            var repayments=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.LOAN_REPAYMENT_TRANSACTIONS,reportFilter,false);
            assertThat(repayments.rows()).filteredOn(row->number.equals(row.get("reference"))).isNotEmpty()
                .allSatisfy(row->assertThat(row).containsEntry("entryDescription","Marejesho ya mkopo"));
            assertThat(statementActivity(cash)).filteredOn(row->number.equals(row.voucherNumber())).isNotEmpty()
                .allSatisfy(row->assertThat(row.description()).isEqualTo("Marejesho ya mkopo"));
        } finally {
            org.springframework.context.i18n.LocaleContextHolder.setLocaleContext(priorLocale);
        }
        assertThat(jdbc.queryForObject("select reference from accountant_loan_receipt where id=?",String.class,saved.receiptId())).isEqualTo("BATCH/"+saved.id());
        assertThatThrownBy(()->jdbc.update("update receipt_batch_item set receipt_id=null where id=?",saved.id())).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void receiptBatchStagesOutstandingFeesAndPostsChargeOnlyRows(){
        seedHistoricalPolicy();
        chargePolicy("SEPARATE");
        UUID loan=chargedLoan();
        service.disburse(actor,chargedFunding(loan));
        UUID batch=batches().create(actor,"Fees and principal");
        var expected=receiptForm(loan);
        expected.getRows().getFirst().setAmount(new BigDecimal("25.00"));
        var individual=receiptService().preview(actor,expected).getFirst();
        assertThat(individual.charges()).isEqualByComparingTo("5.00");
        batchItem(batch,expected);
        var chargeOnly=receiptForm(loan);
        chargeOnly.getRows().getFirst().setAmount(new BigDecimal("25.00"));
        batchItem(batch,chargeOnly);
        var principal=receiptForm(loan);
        principal.getRows().getFirst().setAmount(new BigDecimal("10.00"));
        batchItem(batch,principal);
        processBatch(batch,false);
        var rows=batches().items(actor,batch,0,"").rows();
        assertThat(rows).allMatch(row->row.state().equals("READY"));
        assertThat(rows).extracting(row->row.preview().charges()).containsExactly(
            new BigDecimal("5.00"),new BigDecimal("25.00"),new BigDecimal("0.00"));
        assertThat(rows.getLast().preview().principal()).isEqualByComparingTo("10.00");
        processBatch(batch,true);
        var posted=batches().get(actor,batch);
        assertThat(posted.posted()).isEqualTo(3);
        assertThat(posted.postedTotal()).isEqualByComparingTo("60.00");
        assertThat(service.chargeSummary(actor,loan).balance().outstanding()).isZero();
        assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("990.00");
        assertThat(jdbc.queryForObject("select count(*) from loan_repayment_transactions where loan_application_id=?",Integer.class,loan)).isEqualTo(2);
        var last=batches().items(actor,batch,0,"").rows().getLast();
        var reversal=receiptService().reverse(operator("B1"),last.receiptId(),UUID.randomUUID(),TODAY,"Correct batch receipt");
        assertThat(reversal.header().reference()).isEqualTo("Fees and principal / 3");
        assertThat(reversal.rows().getFirst().reference()).isEqualTo("Fees and principal / 3 / 1");
        assertThat(jdbc.queryForObject("select reference from accountant_loan_receipt where id=?",String.class,reversal.header().id())).isEqualTo("BATCH/"+last.id());
    }
    @Test void expectedInstalmentCreatesOneDraftAndOnlyPostingIssuesItsRv() {
        seedHistoricalPolicy();
        var loan = disbursed("D-EXPECTED-IMPORT");
        var batch = batches().create(actor,"Expected collections");
        var reports = new com.sacco.mvp.accounting.reports.ManagementReportRepository(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var parameters = new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            TODAY.minusMonths(2),TODAY.plusMonths(6),context.getBean(ApplicationClock.class).now(),null,null,client,"",0);
        var report = reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.EXPECTED_REPAYMENTS,parameters,true);
        assertThat(report.rows()).isNotEmpty();
        var row = report.rows().getFirst();
        assertThat((BigDecimal)row.get("expectedTotal")).isPositive();
        var instalment = (UUID)row.get("instalmentId");
        var due = ((java.sql.Date)row.get("dueDate")).toLocalDate();
        var entry = new ImportRow(4,(String)row.get("loanId"),new BigDecimal("35.25"),TODAY,null,(UUID)row.get("borrowerId"),"",instalment,due);
        var wrong = new ImportRow(5,entry.loanNumber(),entry.amount(),TODAY,null,entry.clientId(),"",UUID.randomUUID(),due);
        assertThatThrownBy(()->batches().importDrafts(actor,batch,cash,List.of(entry,wrong))).hasMessage("batch.error.importLoan");
        assertThat(batches().get(actor,batch).receipts()).isZero();
        assertThat(batches().importDrafts(actor,batch,cash,List.of(entry))).isOne();
        var draft = batches().items(actor,batch,0,"").rows().getFirst();
        assertThat(draft.rvNumber()).isNull();
        assertThat(draft.form().getRows().getFirst().getLoanId()).isEqualTo(loan);
        assertThatThrownBy(()->batches().importDrafts(actor,batch,cash,List.of(entry))).hasMessage("batch.error.importRepeated");
        processBatch(batch,false);
        assertThat(batches().items(actor,batch,0,"READY").rows().getFirst().rvNumber()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from accounting_voucher_number_reservation where request_key=?",Integer.class,draft.id())).isZero();
        processBatch(batch,true);
        var posted = batches().items(actor,batch,0,"POSTED").rows().getFirst();
        assertThat(posted.rvNumber()).startsWith("RV-").isEqualTo(receiptService().find(actor,posted.receiptId()).orElseThrow().header().number());
        assertThat(batches().get(actor,batch).postedTotal()).isEqualByComparingTo("35.25");
    }

    @Test void spreadsheetImportIsScopedAtomicAndUsesTheExistingBatchWorker() {
        seedHistoricalPolicy();
        var loan = disbursed("D-SHEET");
        var batch = batches().create(actor, "Spreadsheet collections");
        var eligible = batches().templateLoans(actor, batch, "");
        assertThat(eligible).singleElement().satisfies(entry -> {
            assertThat(entry.id()).isEqualTo(loan);
            assertThat(entry.instalmentAmount()).isEqualByComparingTo("1020.00");
        });
        assertThatThrownBy(() -> batches().templateLoans(operator("B2"), batch, "")).isInstanceOf(AccessDeniedException.class);
        var entry = new ImportRow(3, eligible.getFirst().number(), new BigDecimal("119.99"), TODAY, "BANK-0001", eligible.getFirst().clientId());
        assertThat(batches().templateLoans(actor, batch, entry.loanNumber())).isEqualTo(eligible);
        var wrongClient = new ImportRow(4, entry.loanNumber(), new BigDecimal("30.00"), TODAY, "BANK-0002", UUID.randomUUID());
        assertThatThrownBy(() -> batches().importDrafts(actor, batch, cash, List.of(entry, wrongClient)))
            .hasMessage("batch.error.importClient");
        var unknown = new ImportRow(4, "FOREIGN", new BigDecimal("30.00"), TODAY, "BANK-0002", null);
        assertThatThrownBy(() -> batches().importDrafts(actor, batch, cash, List.of(entry, unknown)))
            .hasMessage("batch.error.importLoan");
        assertThat(batches().get(actor, batch).receipts()).isZero();
        assertThat(batches().importDrafts(actor, batch, cash, List.of(entry))).isEqualTo(1);
        var imported = batches().items(actor, batch, 0, "").rows().getFirst();
        imported.form().setReference("DO-NOT-REPLACE");
        var edited = batches().save(actor, batch, imported.id(),
            new com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.SaveItem(imported.version(), imported.form()));
        assertThat(edited.form().getReference()).isEqualTo(entry.reference());
        assertThatThrownBy(() -> batches().importDrafts(actor, batch, cash, List.of(entry)))
            .hasMessage("batch.error.importReference");
        assertThat(batches().get(actor, batch).posted()).isZero();
        assertThat(service.detail(actor, loan).loan().outstandingPrincipal()).isEqualByComparingTo("1000.00");
        processBatch(batch, false);
        assertThat(batches().get(actor, batch).ready()).isEqualTo(1);
        processBatch(batch, true);
        assertThat(batches().get(actor, batch).postedTotal()).isEqualByComparingTo("119.99");
    }
    @Test void statutoryPolicyIsAppliedByPreviewAndLedgerAndRetainedOnCorrection(){
        seedHistoricalPolicy();var loan=disbursed("D-PFIRST");var f=receiptForm(loan);var preview=receiptService().preview(actor,f).getFirst();assertThat(preview.principal()).isEqualByComparingTo("100.00");assertThat(preview.interest()).isEqualByComparingTo("20.00");
        assertThatThrownBy(()->jdbc.update("insert into repayment_accounting_policy(id,sacco_id,version,effective_from,allocation_order,interest_account_id,reason,request_key,created_by,created_at) select ?,sacco_id,version+1,effective_from+1,'PRINCIPAL_FIRST',interest_account_id,reason,?,created_by,created_at from repayment_accounting_policy where sacco_id=?",UUID.randomUUID(),UUID.randomUUID(),institution)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        var receipt=receiptService().post(actor,f);assertThat(receipt.rows().getFirst().principal()).isEqualByComparingTo("100.00");assertThat(receipt.rows().getFirst().interest()).isEqualByComparingTo("20.00");
        var correction=receiptService().reverse(operator("B1"),receipt.header().id(),UUID.randomUUID(),TODAY,"Synthetic correction");
        assertThat(correction.rows().getFirst().principal()).isEqualByComparingTo("100.00");
        assertThat(jdbc.queryForObject("select count(distinct allocation_policy_id) from loan_repayment_transactions where loan_application_id=?",Integer.class,loan)).isEqualTo(1);
    }
    @Test void staleBatchPreviewFailsWithoutPostingAndCanBeRevalidated(){
        seedHistoricalPolicy();var loan=disbursed("D-STALE-BATCH");var batch=batches().create(actor,"Stale preview");batchItem(batch,receiptForm(loan));processBatch(batch,false);
        receiptService().post(actor,receiptForm(loan));processBatch(batch,true);assertThat(batches().get(actor,batch).batch().state()).isEqualTo("PARTIAL");assertThat(batches().get(actor,batch).posted()).isZero();
        assertThat(batches().items(actor,batch,0,"").rows().getFirst().failureKey()).isEqualTo("batch.error.changed");processBatch(batch,false);processBatch(batch,true);assertThat(batches().get(actor,batch).posted()).isEqualTo(1);
    }
    UUID futureLoan(String reference){
        var form=form();form.setApplicationDate(TODAY);form.setFirstPaymentDate(null);var id=service.save(actor,form);
        var funding=post(id,"1000.00",reference);funding.setEffectiveDate(TODAY);funding.setFirstPaymentDate(TODAY.plusMonths(1));service.disburse(actor,funding);return id;
    }
    @Test void batchReceiptsUseCashFamilyAccountsAndShowOutstandingPrincipalBeforeTheFirstDueDate(){
        var root=account("100000","ASSET","DEBIT","HEADING","OTHER");
        var current=statementGroup(root,"110000","Current assets");
        jdbc.update("insert into gl_account_reporting_section values(?,?,'CURRENT_ASSETS')",current,institution);
        var heading=statementGroup(current,"111000","Cash and cash equivalents");
        var receiving=UUID.randomUUID();
        jdbc.update("""
            insert into gl_account(id,sacco_id,code,name,type,normal_balance,kind,purpose,parent_id,maker_id,created_at)
            values(?,?,'111001','Synthetic cash equivalent','ASSET','DEBIT','POSTING','OTHER',?,?,now())
            """,receiving,institution,heading,actor.getMemberId());
        var outside=account("OTHER-ASSET","ASSET","DEBIT","POSTING","OTHER");
        assertThat(service.choices(actor,"money","",0)).extracting(com.sacco.mvp.accounting.loans.dto.LoanRecordingDtos.Choice::id)
            .containsExactlyInAnyOrder(cash,receiving);
        assertThatThrownBy(()->service.receiptMoneyAccount(actor,outside)).hasMessage("recording.error.account");

        var loan=futureLoan("D-BATCH-CASH-EQUIVALENTS");
        var balances=batches().balances(actor,loan,TODAY).getFirst();
        assertThat(balances.outstandingPrincipal()).isEqualByComparingTo("1000.00");
        assertThat(balances.duePrincipal()).isZero();
        assertThat(balances.dueInterest()).isZero();
        assertThat(batches().balances(actor,loan,TODAY.minusDays(1)).getFirst().totalLoanOutstanding()).isNull();
        assertThatThrownBy(()->batches().balances(operator("B2"),loan,TODAY)).isInstanceOf(AccessDeniedException.class);

        var batch=batches().create(actor,"Cash-family collections");
        var form=receiptForm(loan);
        form.setReference(null);
        form.setMoneyAccountId(receiving);
        var item=batchItem(batch,form);
        processBatch(batch,false);
        assertThat(batches().get(actor,batch).ready()).isEqualTo(1);
        processBatch(batch,true);
        var saved=batches().items(actor,batch,0,"").rows().getFirst();
        assertThat(saved.state()).isEqualTo("POSTED");
        assertThat(saved.form().getReference()).isEqualTo("BATCH/"+item);
        var receipt=receiptService().find(actor,saved.receiptId()).orElseThrow();
        assertThat(receipt.header().moneyAccountId()).isEqualTo(receiving);
        assertThat(receipt.header().reference()).isEqualTo("Cash-family collections / 1");
        assertThat(jdbc.queryForObject("select reference from accountant_loan_receipt where id=?",String.class,saved.receiptId())).isEqualTo("BATCH/"+item);
        assertThat(jdbc.queryForObject("select channel from loan_repayment_transactions where loan_application_id=? and kind='PAYMENT'",String.class,loan)).isEqualTo("CASH_EQUIVALENTS");
        receiptService().reverse(operator("B1"),saved.receiptId(),UUID.randomUUID(),TODAY,"Synthetic account correction");
        assertThat(batches().balances(actor,loan,TODAY).getFirst().outstandingPrincipal()).isEqualByComparingTo("1000.00");
    }
    @Test void arbitraryEarlyReceiptAllocatesPrincipalAndReversalRestoresFutureInstalments(){
        var loan=futureLoan("D-FUTURE-RECEIPT");var form=receiptForm(loan);form.getRows().getFirst().setAmount(new BigDecimal("237.19"));
        var preview=receiptService().preview(actor,form).getFirst();assertThat(preview.principal()).isEqualByComparingTo("237.19");assertThat(preview.interest()).isZero();
        var receipt=receiptService().post(actor,form);assertThat(receipt.rows().getFirst().principalBalance()).isEqualByComparingTo("762.81");
        assertThat(receiptService().post(actor,form).header().id()).isEqualTo(receipt.header().id());
        assertThat(jdbc.queryForObject("select sum(interest_paid) from loan_ledger_installments where loan_application_id=?",BigDecimal.class,loan)).isZero();
        assertThat(jdbc.queryForObject("select sum(principal_paid) from loan_ledger_installments where loan_application_id=?",BigDecimal.class,loan)).isEqualByComparingTo("237.19");
        receiptService().reverse(operator("B1"),receipt.header().id(),UUID.randomUUID(),TODAY,"Synthetic correction of early principal");
        assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("1000.00");
        assertThat(jdbc.queryForObject("select sum(principal_paid) from loan_ledger_installments where loan_application_id=?",BigDecimal.class,loan)).isZero();
    }
    @Test void successiveBatchReceiptsCanPayFuturePrincipalWithoutNegativeDueBalances(){
        seedHistoricalPolicy();var loan=futureLoan("D-FUTURE-BATCH");var batch=batches().create(actor,"Synthetic early principal collections");
        for(String amount:List.of("237.19","400.00")){var form=receiptForm(loan);form.getRows().getFirst().setAmount(new BigDecimal(amount));batchItem(batch,form);}
        processBatch(batch,false);var items=batches().items(actor,batch,0,"").rows();assertThat(items).allMatch(i->i.state().equals("READY"));
        assertThat(items.getLast().preview().lines().getFirst().duePrincipal()).isZero();assertThat(items.getLast().preview().lines().getFirst().principalBalance()).isEqualByComparingTo("362.81");
        processBatch(batch,true);assertThat(batches().get(actor,batch).posted()).isEqualTo(2);
        assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("362.81");
        assertThat(jdbc.queryForObject("select sum(interest_amount) from loan_repayment_transactions where loan_application_id=?",BigDecimal.class,loan)).isZero();
        assertThat(jdbc.queryForObject("select sum(credit) from gl_journal_line where sacco_id=? and account_id=?",BigDecimal.class,institution,principal)).isEqualByComparingTo("637.19");
    }
    @Test void batchValidationRejectsCombinedReceiptsAboveRemainingDebtBeforePosting(){
        seedHistoricalPolicy();var loan=futureLoan("D-FUTURE-OVERPAY");var batch=batches().create(actor,"Synthetic overpayment guard");
        for(String amount:List.of("600.00","400.01")){var form=receiptForm(loan);form.getRows().getFirst().setAmount(new BigDecimal(amount));batchItem(batch,form);}
        processBatch(batch,false);assertThat(batches().get(actor,batch).ready()).isEqualTo(1);assertThat(batches().get(actor,batch).failed()).isEqualTo(1);
        assertThat(batches().items(actor,batch,0,"").rows().getLast().failureKey()).isEqualTo("repayment.error.advance");
        assertThat(service.detail(actor,loan).loan().outstandingPrincipal()).isEqualByComparingTo("1000.00");
        assertThat(jdbc.queryForObject("select count(*) from loan_repayment_transactions where loan_application_id=?",Integer.class,loan)).isZero();
    }
    @Test void fullEarlyReceiptExcludesFutureInterestAndIndependentReversalRestoresIt(){
        var loan=futureLoan("D-EARLY-FULL");var form=receiptForm(loan);form.getRows().getFirst().setAmount(new BigDecimal("1000.00"));
        var receipt=receiptService().post(actor,form);var detail=service.detail(actor,loan).loan();
        assertThat(detail.status()).isEqualTo("PAID");assertThat(detail.futureInterest()).isZero();assertThat(detail.interestPaid()).isZero();
        assertThat(jdbc.queryForObject("select sum(interest) from loan_ledger_installments where loan_application_id=?",BigDecimal.class,loan)).isEqualByComparingTo("20.00");
        assertThat(jdbc.queryForObject("select sum(interest_excluded) from loan_ledger_installments where loan_application_id=?",BigDecimal.class,loan)).isEqualByComparingTo("20.00");
        assertThat(jdbc.queryForObject("select future_interest_excluded from loan_repayment_transactions where loan_application_id=?",BigDecimal.class,loan)).isEqualByComparingTo("20.00");
        assertThat(ledger.riskBalance(loan,TODAY.plusYears(1)).orElseThrow().currentOutstanding()).isZero();
        var reports=new com.sacco.mvp.accounting.reports.ManagementReportRepository(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var later=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(TODAY,TODAY.plusYears(1),OffsetDateTime.now(),null,null,null,"",0);
        assertThat(reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.PORTFOLIO_ANALYSIS,later,false).rows()).singleElement().satisfies(row->{assertThat(row.get("complete")).isEqualTo(true);assertThat((BigDecimal)row.get("interestArrears")).isZero();});
        assertThatThrownBy(()->jdbc.update("update loan_ledger_installments set interest_excluded=0 where loan_application_id=?",loan)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        receiptService().reverse(operator("B1"),receipt.header().id(),UUID.randomUUID(),TODAY,"Synthetic full early repayment correction");
        detail=service.detail(actor,loan).loan();assertThat(detail.status()).isEqualTo("DISBURSED");assertThat(detail.outstandingPrincipal()).isEqualByComparingTo("1000.00");
        assertThat(detail.futureInterest()).isEqualByComparingTo("20.00");assertThat(jdbc.queryForObject("select sum(interest_excluded) from loan_ledger_installments where loan_application_id=?",BigDecimal.class,loan)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from loan_repayment_transactions where loan_application_id=? and future_interest_excluded=20",Integer.class,loan)).isEqualTo(2);
        assertThat(reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.PORTFOLIO_ANALYSIS,later,false).rows()).singleElement().satisfies(row->assertThat((BigDecimal)row.get("interestArrears")).isEqualByComparingTo("20.00"));
    }
    @Test void batchDoesNotPlanASecondCollectionOfInterestExcludedByAnEarlierFullRepayment(){
        seedHistoricalPolicy();var loan=disbursed("D-BATCH-FULL-EARLY");var batch=batches().create(actor,"Synthetic settlement cutoff");
        var early=receiptForm(loan);early.setEffectiveDate(LocalDate.of(2026,9,15));early.getRows().getFirst().setAmount(new BigDecimal("1000.00"));batchItem(batch,early);
        var later=receiptForm(loan);later.getRows().getFirst().setAmount(new BigDecimal("20.00"));batchItem(batch,later);
        processBatch(batch,false);assertThat(batches().get(actor,batch).ready()).isEqualTo(1);assertThat(batches().get(actor,batch).failed()).isEqualTo(1);
        assertThat(batches().items(actor,batch,0,"").rows().getLast().failureKey()).isEqualTo("repayment.error.advance");
    }
    @Test void batchReceiptAuditFailureRollsBackEveryTransactionAndRetryKeepsSuccessfulReceipts(){
        seedHistoricalPolicy();var first=disbursed("D-ATOMIC-1");var second=disbursed("D-ATOMIC-2");var batch=batches().create(actor,"Atomic receipts");batchItem(batch,receiptForm(first,second));processBatch(batch,false);
        doThrow(new IllegalStateException("Synthetic failure")).when(context.getBean(AuditService.class)).logEvent(eq("ACCOUNTING"),any(),eq("LOAN_RECEIPT_POSTED"),any(),any(),any(),any(),any(),any(),any(),any());processBatch(batch,true);
        assertThat(batches().get(actor,batch).posted()).isZero();assertThat(jdbc.queryForObject("select count(*) from loan_repayment_transactions where sacco_id=?",Integer.class,institution)).isZero();
        reset(context.getBean(AuditService.class));processBatch(batch,false);processBatch(batch,true);assertThat(batches().get(actor,batch).posted()).isEqualTo(1);
    }
    @Test void batchScopeOwnershipAndCurrentPermissionAreRechecked(){
        seedHistoricalPolicy();var loan=disbursed("D-BATCH-SCOPE");var batch=batches().create(actor,"Scoped batch");var item=batchItem(batch,receiptForm(loan));
        assertThatThrownBy(()->batches().get(operator("B2"),batch)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->batches().save(operator("B1"),batch,item,new com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.SaveItem(0,receiptForm(loan)))).isInstanceOf(AccessDeniedException.class);
        processBatch(batch,false);batches().start(actor,batch,batches().get(actor,batch).batch().version(),true);
        when(context.getBean(UserClaimService.class).effectiveClaims(eq(actor.getMemberId()),anyCollection(),anyBoolean())).thenReturn(Set.of());new com.sacco.mvp.accounting.batch.service.ReceiptBatchWorker(context.getBean(com.sacco.mvp.accounting.batch.service.ReceiptBatchWorkerService.class),new io.micrometer.core.instrument.simple.SimpleMeterRegistry()).tick();
        assertThat(jdbc.queryForObject("select state from receipt_batch where id=?",String.class,batch)).isEqualTo("PARTIAL");assertThat(jdbc.queryForObject("select count(*) from accountant_loan_receipt where sacco_id=?",Integer.class,institution)).isZero();
    }
    @Test void expiredWorkerIsFencedAndStopPreservesPostedReceiptsForResume(){
        seedHistoricalPolicy();var loan=disbursed("D-FENCING");var batch=batches().create(actor,"Worker recovery");batchItem(batch,receiptForm(loan));batchItem(batch,receiptForm(loan));processBatch(batch,false);
        batches().start(actor,batch,batches().get(actor,batch).batch().version(),true);var worker=context.getBean(com.sacco.mvp.accounting.batch.service.ReceiptBatchWorkerService.class);var expired=worker.claim().orElseThrow();assertThat(expired.id()).isEqualTo(batch);
        jdbc.update("update receipt_batch set lease_until=? where id=?",OffsetDateTime.of(TODAY.minusDays(1),LocalTime.MIDNIGHT,ZoneOffset.UTC),batch);
        var recovered=worker.claim().orElseThrow();assertThat(recovered.workerToken()).isNotEqualTo(expired.workerToken());worker.step(expired);assertThat(batches().get(actor,batch).posted()).isZero();worker.step(recovered);assertThat(batches().get(actor,batch).posted()).isEqualTo(1);
        batches().cancel(actor,batch);worker.step(worker.claim().orElseThrow());assertThat(batches().get(actor,batch).batch().state()).isEqualTo("CANCELLED");assertThat(batches().get(actor,batch).posted()).isEqualTo(1);
        processBatch(batch,false);processBatch(batch,true);assertThat(batches().get(actor,batch).posted()).isEqualTo(2);assertThat(jdbc.queryForObject("select count(*) from accountant_loan_receipt where sacco_id=?",Integer.class,institution)).isEqualTo(2);
    }
    @Test void duplicateCollectionReferencesFailBatchValidationBeforeMoneyIsPosted(){
        seedHistoricalPolicy();var loan=disbursed("D-BATCH-DUP");var batch=batches().create(actor,"Duplicate reference");
        batchItem(batch,receiptForm(loan));batchItem(batch,receiptForm(loan));
        jdbc.update("update receipt_batch_item set form_json=jsonb_set(form_json,'{reference}',to_jsonb('LEGACY-REFERENCE'::text)) where batch_id=?",batch);
        processBatch(batch,false);
        assertThat(batches().get(actor,batch).failed()).isEqualTo(2);assertThat(batches().items(actor,batch,0,"").rows()).allMatch(i->i.failureKey().equals("batch.error.duplicate"));assertThat(batches().get(actor,batch).posted()).isZero();
    }
    @Test void systemActivityAndTransactionsCannotBeModifiedOrUsedAsOrdinaryTemplates(){
        var activity=jdbc.queryForObject("select id from gl_activity where sacco_id=? and system_key='LOAN_REPAYMENT'",UUID.class,institution);var transaction=jdbc.queryForObject("select id from gl_transaction_code where sacco_id=? and system_key='REPAYMENT_PRINCIPAL'",UUID.class,institution);
        assertThatThrownBy(()->jdbc.update("update gl_activity set active=false where id=?",activity)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(()->jdbc.update("update gl_transaction_code set name='Edited' where id=?",transaction)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(jdbc.queryForObject("select count(*) from gl_transaction_code where sacco_id=? and system_key is not null",Integer.class,institution)).isEqualTo(2);
    }
    @BeforeAll void start(){context=new AnnotationConfigApplicationContext(Config.class);jdbc=context.getBean(JdbcTemplate.class);service=context.getBean(LoanRecordingService.class);ledger=context.getBean(LoanRepaymentLedgerService.class);}
    @Test void firstPaymentAfterMigrationUsesTheVerifiedOpeningOnce() {
        var cutoff=TODAY.minusDays(2);
        var clock=context.getBean(ApplicationClock.class);
        var json=context.getBean(ObjectMapper.class);
        var access=context.getBean(GeneralLedgerService.class);
        var repo=new com.sacco.mvp.accounting.migration.repository.BranchMigrationRepository(jdbc);
        var openings=new com.sacco.mvp.accounting.service.OpeningBalanceService(
            new com.sacco.mvp.accounting.repository.OpeningBalanceRepository(jdbc),new VoucherRepository(jdbc),access,context.getBean(AuditService.class),clock,json);
        var migration=new com.sacco.mvp.accounting.migration.service.BranchMigrationService(repo,
            new com.sacco.mvp.accounting.migration.service.BranchMigrationReader(),access,openings,clock,json);
        account("CAPITAL","EQUITY","CREDIT","POSTING","CAPITAL");
        var tx=new org.springframework.transaction.support.TransactionTemplate(context.getBean(org.springframework.transaction.PlatformTransactionManager.class));
        UUID loan=tx.execute(s->{
            var download=migration.issue(actor,cutoff);
            var amount=new BigDecimal("120.00");var outstanding=new BigDecimal("100.00");var zero=BigDecimal.ZERO;
            var schedule=new com.sacco.mvp.accounting.migration.dto.MigrationData.Instalment(1,cutoff,amount,zero,outstanding,zero);
            var old=new com.sacco.mvp.accounting.migration.dto.MigrationData.Loan(6,client,null,product,"Client","Business",principal,interest,
                cutoff.minusMonths(1),cutoff,amount,zero,"Month","Flat","Monthly","Active","Cutoff only",outstanding,zero,zero,List.of(schedule),List.of());
            var preview=new com.sacco.mvp.accounting.migration.dto.MigrationData.Preview(cutoff,List.of(old),List.of(),
                List.of(new com.sacco.mvp.accounting.dto.OpeningBalanceDtos.RowForm("LOANS","100","0"),
                    new com.sacco.mvp.accounting.dto.OpeningBalanceDtos.RowForm("CAPITAL","0","100")));
            repo.stage(actor,download.ticket(),0,json.writeValueAsString(preview));
            migration.confirm(actor,download.ticket(),1,false);
            return jdbc.queryForObject("select id from branch_migration_loan where batch=?",UUID.class,download.ticket());
        });
        var form=new PostForm();form.setLoanId(loan);form.setEffectiveDate(TODAY);form.setMoneyAccountId(cash);
        form.setAmount(new BigDecimal("10.00"));form.setReference("FIRST-LIVE-RECEIPT");form.setInterestAccountId(interest);
        var payment=service.repay(actor,form);
        assertThat(service.repay(actor,form).id()).isEqualTo(payment.id());
        assertThat(jdbc.queryForObject("select principal-principal_paid from loan_ledgers where loan_application_id=?",BigDecimal.class,loan))
            .isEqualByComparingTo("90.00");
        assertThat(jdbc.queryForObject("select count(*) from loan_repayment_transactions where loan_application_id=?",Integer.class,loan)).isOne();
    }
    @AfterAll void stop(){if(context!=null)context.close();}
    @BeforeEach void fixture(){
        when(context.getBean(ApplicationClock.class).now()).thenReturn(OffsetDateTime.parse("2026-10-08T12:00:00+03:00"));
        statementLoanFamily=null;
        reset(context.getBean(AuditService.class),context.getBean(MemberDirectoryService.class),context.getBean(UserClaimService.class),context.getBean(SaccoRegistryService.class));
        institution="LR-"+UUID.randomUUID().toString().toUpperCase(java.util.Locale.ROOT);jdbc.update("insert into registered_saccos(sacco_id,sacco_name,active,created_at,updated_at) values(?,'Synthetic loan institution',true,now(),now())",institution);
        for(String branch:List.of("B1","B2"))jdbc.update("insert into sacco_stations(id,sacco_id,station_id,active,access_status,created_at,updated_at) values(?,?,?,true,'ACTIVE',now(),now())",UUID.randomUUID(),institution,branch);
        actor=operator("B1");client=UUID.randomUUID();jdbc.update("insert into members(id,sacco_id,station_id,member_no,full_name,status,position,is_member,password_hash,created_at) values(?,?, 'B1',?,'Synthetic client','ACTIVE','MEMBER',true,'test-only',now())",client,institution,client.toString());
        product=UUID.randomUUID();jdbc.update("insert into loan_product_settings(id,sacco_id,loan_type,active,product_status,product_code,product_name,form_schema,guarantors_required,interest_rate,interest_method,repayment_frequency,min_repayment_months,max_repayment_months,created_at,updated_at) values(?,?,'DEVELOPMENT_LOAN',true,'ACTIVE','BUSINESS','Synthetic business loan','{}',0,0.2400,'FLAT_RATE','MONTHLY',1,24,now(),now())",product,institution);
        jdbc.update("update loan_product_settings set manager_review_required=false,loan_officer_review_required=false,chairperson_review_required=false,board_review_required=false,committee_review_required=false,accountant_review_required=false,disbursement_officer_required=true,disbursement_proof_required=false where id=?",product);
        UUID customConfiguration=UUID.randomUUID();jdbc.update("insert into loan_product_settings(id,sacco_id,loan_type,active,product_status,product_code,product_name,form_schema,guarantors_required,interest_rate,interest_method,repayment_frequency,min_repayment_months,max_repayment_months,manager_review_required,loan_officer_review_required,chairperson_review_required,board_review_required,committee_review_required,accountant_review_required,disbursement_officer_required,disbursement_proof_required,custom_recording_configuration,created_at,updated_at) values(?,?,'CUSTOMIZED_LOAN',true,'ACTIVE','CUSTOM','Customised loan','{}',0,0,'FLAT_RATE','MONTHLY',1,600,false,false,false,false,false,false,true,false,true,now(),now())",customConfiguration,institution);
        jdbc.update("insert into loan_product_board_reviewers(id,loan_product_setting_id,sacco_id,review_stage,board_member_id,created_at) values(?,?,?,'DISBURSEMENT_OFFICER',?,now())",UUID.randomUUID(),customConfiguration,institution,actor.getMemberId());

        cash=account("CASH","ASSET","DEBIT","POSTING","CASH");principal=account("LOANS","ASSET","DEBIT","POSTING","LOAN_PRINCIPAL");interest=account("INTEREST","LIABILITY","CREDIT","POSTING","CLEARING");
        jdbc.update("update loan_product_settings set principal_gl_account_id=?,interest_gl_account_id=? where sacco_id=?",principal,interest,institution);
        var institutions=context.getBean(SaccoRegistryService.class);when(institutions.findActiveSacco(institution)).thenReturn(Optional.of(RegisteredSacco.builder().saccoId(institution).active(true).build()));when(institutions.findStation(eq(institution),anyString())).thenAnswer(i->Optional.of(SaccoStation.builder().active(true).accessStatus(SaccoAccessStatus.ACTIVE).saccoId(institution).stationId(i.getArgument(1)).build()));
        when(context.getBean(UserClaimService.class).effectiveClaims(any(),anyCollection(),anyBoolean())).thenReturn(EnumSet.allOf(UserClaim.class));
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"DAILY","PERIODIC"})
    void monthlyMinimumSurvivesFundingAdvanceAndReversal(String mode) {
        jdbc.update("update loan_product_settings set interest_method='REDUCING_BALANCE',monthly_minimum=true,interest_accrual_mode=? where id=?",mode,product);
        var application=form();
        application.setMonths(null);
        application.setMonthlyPrincipalMinimum(new BigDecimal("100.00"));
        UUID loan=service.save(actor,application);
        assertThat(jdbc.queryForMap("select tenor_months,final_due_date from loan_applications where id=?",loan))
            .containsEntry("tenor_months",null).containsEntry("final_due_date",null);
        var funding=post(loan,"1000.00","D-minimum");
        funding.setFirstPaymentDate(LocalDate.of(2026,10,1));
        service.disburse(actor,funding);
        var reports=new ManagementReportRepository(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var cutoff=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            LocalDate.of(2026,9,1),TODAY,OffsetDateTime.now().plusSeconds(1),null,null,client,"",0,product);
        var expected=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.EXPECTED_REPAYMENTS,cutoff,false);
        assertThat(expected.excluded()).isZero();
        assertThat(expected.count()).isEqualTo(1);
        assertThat((BigDecimal)expected.rows().getFirst().get("principalDue")).isEqualByComparingTo("100");
        assertThat(service.detail(actor,loan).loan().arrears()).isEqualByComparingTo(mode.equals("DAILY")?"119.73":"120.00");
        var payment=post(loan,"250.00","R-minimum");
        payment.setEffectiveDate(LocalDate.of(2026,10,1));
        payment.setInterestAccountId(interest);
        var paid=service.repay(actor,payment);
        assertThat(paid.interest()).isEqualByComparingTo(mode.equals("DAILY")?"19.73":"20.00");
        assertThat(service.repay(actor,payment).id()).isEqualTo(paid.id());
        assertThat(jdbc.queryForObject("select principal-principal_paid from loan_monthly_minimum_cycles(?,date '2026-11-01') where number=2",BigDecimal.class,loan)).isEqualByComparingTo("100");
        var correction=service.reverse(operator("B1"),paid.id(),UUID.randomUUID(),payment.getEffectiveDate(),"Wrong collection");
        assertThat(correction.principalBalance()).isEqualByComparingTo("1000.00");
        assertThat(jdbc.queryForObject("select sum(principal-principal_paid) from loan_monthly_minimum_cycles(?,date '2026-11-01')",BigDecimal.class,loan)).isEqualByComparingTo("200");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "WEEKLY,DAILY,7,4.60", "WEEKLY,PERIODIC,7,4.62",
        "BIWEEKLY,DAILY,14,9.21", "BIWEEKLY,PERIODIC,14,9.23"
    })
    void openEndedPaymentsFollowFrozenFrequency(String frequency, String mode, int days, String interestDue) {
        jdbc.update("update loan_product_settings set interest_method='REDUCING_BALANCE',monthly_minimum=true,repayment_frequency=?,interest_accrual_mode=? where id=?",
            frequency,mode,product);
        var application=form();
        application.setMonthlyPrincipalMinimum(new BigDecimal("100.00"));
        application.setFirstPaymentDate(null);
        var quote=service.interestQuote(actor,application);
        assertThat(quote.frequency()).isEqualTo(frequency);
        var due=new BigDecimal(interestDue).add(new BigDecimal("100.00"));
        assertThat(quote.installment()).isEqualByComparingTo(due);

        UUID loan=service.save(actor,application);
        jdbc.update("update loan_product_settings set repayment_frequency='MONTHLY' where id=?",product);
        var funding=post(loan,"1000.00","D-open-ended");
        var first=funding.getEffectiveDate().plusDays(days);
        funding.setFirstPaymentDate(first.plusDays(1));
        assertThatThrownBy(()->service.disburse(actor,funding)).hasMessage("recording.error.date");
        funding.setFirstPaymentDate(first);
        service.disburse(actor,funding);
        assertThat(jdbc.queryForMap("select final_due_date,repayment_frequency from loan_applications where id=?",loan))
            .containsEntry("final_due_date",null).containsEntry("repayment_frequency",frequency);
        assertThat(jdbc.query("select due_date from loan_monthly_minimum_cycles(?,?) order by number",
            (rs,n)->rs.getObject(1,LocalDate.class),loan,first.plusDays(2L*days)))
            .containsExactly(first,first.plusDays(days),first.plusDays(2L*days));
        var next = first.plusDays(days);
        var cycleId = jdbc.queryForObject("select id from loan_monthly_minimum_cycles(?,?) where number=2",UUID.class,loan,next);
        var imported = new ReceiptInstalment(loan,next);
        var repository = new LoanRecordingRepository(jdbc);
        assertThat(repository.receiptInstalments(actor,List.of(cycleId),Map.of(cycleId,imported),null)).containsEntry(cycleId,imported);
        assertThat(repository.receiptInstalments(actor,List.of(cycleId),Map.of(cycleId,new ReceiptInstalment(loan,next.plusDays(1))),null)).isEmpty();

        var payment=post(loan,due.toPlainString(),"R-open-ended");
        payment.setEffectiveDate(first);
        payment.setInterestAccountId(interest);
        var paid=service.repay(actor,payment);
        assertThat(paid.principal()).isEqualByComparingTo("100");
        assertThat(paid.interest()).isEqualByComparingTo(interestDue);
        assertThat(service.repay(actor,payment).id()).isEqualTo(paid.id());
        assertThat(service.reverse(operator("B1"),paid.id(),UUID.randomUUID(),first,"Collection correction").principalBalance())
            .isEqualByComparingTo("1000");
    }

    @Test void dailyMinimumUsesTheActualMidCycleBalanceAndCarriesUnpaidDues() {
        jdbc.update("update loan_product_settings set interest_method='REDUCING_BALANCE',monthly_minimum=true,interest_accrual_mode='DAILY' where id=?",product);
        var application=form();
        application.setMonthlyPrincipalMinimum(new BigDecimal("100.00"));
        var loan=service.save(actor,application);
        service.disburse(actor,post(loan,"1000.00","D-daily"));
        var payment=post(loan,"209.21","R-daily");
        payment.setEffectiveDate(LocalDate.of(2026,9,15));
        var paid=service.repay(actor,payment);
        assertThat(paid.interest()).isEqualByComparingTo("9.21");
        assertThat(paid.principal()).isEqualByComparingTo("200");
        var due=ledger.paymentBalance(loan,actor,LocalDate.of(2026,10,1));
        assertThat(due.duePrincipal()).isEqualByComparingTo("100");
        assertThat(due.dueInterest()).isEqualByComparingTo("8.41");
        var aged=jdbc.queryForMap("select sum(principal-principal_paid) due,max(number) cycles from loan_monthly_minimum_cycles(?,date '2029-10-01')",loan);
        assertThat((BigDecimal)aged.get("due")).isEqualByComparingTo("800");
        assertThat(aged.get("cycles")).isEqualTo(37);
        assertThat(service.detail(actor,loan).loan().status()).isEqualTo("DISBURSED");
    }

    @Test void recurringPayoffCreditsOpenPeriodInterestAndCanBeCorrected() {
        jdbc.update("update loan_product_settings set interest_method='REDUCING_BALANCE',monthly_minimum=true,interest_accrual_mode='PERIODIC',early_payoff_interest='EXCLUDE_OPEN_PERIOD' where id=?",product);
        var application=form();
        application.setMonthlyPrincipalMinimum(new BigDecimal("100.00"));
        var loan=service.save(actor,application);
        service.disburse(actor,post(loan,"1000.00","D-open"));
        var date=LocalDate.of(2026,9,15);
        var payment=post(loan,"220.00","R-open");
        payment.setEffectiveDate(date);
        var paid=service.repay(actor,payment);
        assertThat(paid.interest()).isEqualByComparingTo("20");
        var quote=ledger.settlementQuote(loan,actor,date);
        assertThat(quote.interestCredit()).isEqualByComparingTo("20");
        assertThat(quote.total()).isEqualByComparingTo("780");
        var payoff=service.postMonthlyPayoff(actor,loan,UUID.randomUUID(),date,quote.sequence(),quote.total(),quote.refundDue(),cash,null,"Payoff receipt");
        assertThat(ledger.paymentBalance(loan,actor,date).outstandingPrincipal()).isZero();
        service.reverseMonthlyPayoff(operator("B1"),loan,payoff.id(),UUID.randomUUID(),date,"Incorrect collection");
        assertThat(ledger.paymentBalance(loan,actor,date).outstandingPrincipal()).isEqualByComparingTo("800");
    }

    @Test void recordingDoesNotMoveMoneyAndFrozenProductTermsSurviveProductChanges(){
        var f=form();var id=service.save(actor,f);assertThat(service.save(actor,f)).isEqualTo(id);assertThat(service.detail(actor,id).loan().outstandingPrincipal()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from gl_journal where sacco_id=?",Integer.class,institution)).isZero();
        jdbc.update("update loan_product_settings set interest_rate=0.5000 where id=?",product);
        var disbursement=service.disburse(actor,post(id,"1000.00","D1"));assertThat(service.detail(actor,id).contractualInterest()).isEqualByComparingTo("20.00");assertThat(disbursement.principalBalance()).isEqualByComparingTo("1000.00");
        assertThatThrownBy(()->jdbc.update("update loan_applications set amount=1 where id=?",id)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(jdbc.queryForMap("select direct_post,checker_id,policy_id,state from gl_journal where id=?",disbursement.journalId())).containsEntry("direct_post",true).containsEntry("checker_id",null).containsEntry("policy_id",null).containsEntry("state","POSTED");
    }
    @Test void databaseRejectsFundingWithoutPostedAccountingAndSnapshotTampering(){
        var f=form();f.setFirstPaymentDate(null);var id=service.save(actor,f);
        assertThatThrownBy(()->jdbc.update("update loan_applications set status='DISBURSED',disbursement_date=?,first_repayment_date=? where id=?",TODAY,TODAY.plusMonths(1),id)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(status(id)).isEqualTo("RECORDED");
        assertThatThrownBy(()->jdbc.update("update loan_applications set policy_snapshot='{}' where id=?",id)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(service.detail(actor,id).loan().outstandingPrincipal()).isZero();
    }
    private String status(UUID id){return jdbc.queryForObject("select status from loan_applications where id=?",String.class,id);}
    @Test void productFiltersUseCreatedProductIdentityAcrossLoansPostingsReportsAndTotals(){
        var other=UUID.randomUUID();
        jdbc.update("""
            insert into loan_product_settings(id,sacco_id,loan_type,active,product_status,product_code,product_name,form_schema,
            guarantors_required,interest_rate,interest_method,repayment_frequency,min_repayment_months,max_repayment_months,created_at,updated_at)
            select ?,sacco_id,loan_type,active,product_status,'OTHER','Other business loan',form_schema,
            guarantors_required,interest_rate,interest_method,repayment_frequency,min_repayment_months,max_repayment_months,now(),now()
            from loan_product_settings where id=?
            """,other,product);
        jdbc.update("update loan_product_settings set manager_review_required=false,loan_officer_review_required=false,chairperson_review_required=false,board_review_required=false,committee_review_required=false,accountant_review_required=false,disbursement_officer_required=true,disbursement_proof_required=false where id=?",other);
        jdbc.update("update loan_product_settings set principal_gl_account_id=?,interest_gl_account_id=? where sacco_id=?",principal,interest,institution);
        var first=service.save(actor,form());var secondForm=form();secondForm.setProductId(other);var second=service.save(actor,secondForm);
        var firstFunding=service.disburse(actor,post(first,"1000.00","D-PRODUCT-1"));service.disburse(actor,post(second,"1000.00","D-PRODUCT-2"));
        var payment=post(first,"120.00","PRODUCT-R1");payment.setInterestAccountId(interest);var firstPaid=service.repay(actor,payment);
        var secondPayment=post(second,"120.00","PRODUCT-R2");secondPayment.setInterestAccountId(interest);var secondPaid=service.repay(actor,secondPayment);
        var firstPaymentNumber=service.posting(actor,firstPaid.id()).reference();
        var secondPaymentNumber=service.posting(actor,secondPaid.id()).reference();
        var fundingNumber=service.posting(actor,firstFunding.id()).reference();
        assertThat(firstPaymentNumber).startsWith("RV-");
        assertThat(secondPaymentNumber).startsWith("RV-").isNotEqualTo(firstPaymentNumber);
        assertThat(fundingNumber).startsWith("PV-");
        var filter=new Filter("",null,null,"","newest",0,null,product);
        assertThat(service.list(actor,filter).rows()).extracting(LoanRow::id).containsExactly(first);
        for(var kind:List.of("DISBURSEMENT","PAYMENT")){
            assertThat(service.register(actor,kind,filter).rows()).extracting(Posting::loanId).containsExactly(first);
            assertThat(service.report(actor,kind,filter)).extracting(Posting::loanId).containsExactly(first);
            assertThat(service.totals(actor,kind,filter).count()).isEqualTo(1);
        }
        assertThat(service.totals(actor,"PAYMENT",filter).amount()).isEqualByComparingTo("120.00");
        jdbc.update("update loan_product_settings set active=false,product_name='Renamed business loan' where id=?",product);
        assertThat(service.list(actor,filter).rows()).extracting(LoanRow::id).containsExactly(first);
        assertThat(service.choices(actor,"filter-products","",0)).extracting(Choice::id).contains(product,other);
        assertThat(service.filterProduct(actor,product).label()).isEqualTo("Renamed business loan");
        assertThat(service.register(actor,"PAYMENT",filter).rows()).extracting(Posting::product).containsExactly("Synthetic business loan");
        assertThat(service.movements(actor,client,new MovementFilter(null,null,null,null),0).page().rows())
            .extracting(Posting::product).contains("Synthetic business loan","Other business loan");
        assertThat(service.movementChoices(actor,client,"products","",0)).extracting(Choice::id).containsExactlyInAnyOrder(product,other);
        assertThat(service.movementChoices(actor,client,"loans","",0)).extracting(Choice::id).containsExactlyInAnyOrder(first,second);
        assertThat(service.movements(actor,client,new MovementFilter(TODAY,TODAY,first,product),0).page().rows())
            .extracting(Posting::reference).containsExactly(firstPaymentNumber);
        assertThat(service.movements(actor,client,new MovementFilter(TODAY,TODAY,null,other),0).page().rows())
            .extracting(Posting::reference).containsExactly(secondPaymentNumber);
        assertThat(service.movements(actor,client,new MovementFilter(null,TODAY.minusDays(1),first,null),0).page().rows())
            .extracting(Posting::reference).containsExactly(fundingNumber);
        assertThat(service.movements(actor,client,new MovementFilter(null,null,first,other),0).page().rows()).isEmpty();
        assertThat(service.loanStatement(actor,client,first,0,true).source().movements())
            .extracting(row->row.posting().reference()).containsExactlyInAnyOrder(fundingNumber,firstPaymentNumber);
        assertThat(service.exportStatement(actor,client).loans())
            .extracting(balance->balance.loan().id()).containsExactlyInAnyOrder(first,second);
        assertThatThrownBy(()->service.movements(actor,client,new MovementFilter(TODAY,TODAY.minusDays(1),null,null),0))
            .hasMessage("recording.error.filter");
        assertThatThrownBy(()->service.movements(actor,client,new MovementFilter(null,null,UUID.randomUUID(),null),0))
            .isInstanceOf(AccessDeniedException.class);
        assertThat(service.list(operator("B2"),filter).rows()).isEmpty();
        assertThat(service.report(operator("B2"),"PAYMENT",filter)).isEmpty();
        assertThat(service.list(actor,new Filter("",null,null,"","newest",1,null,product)).rows()).isEmpty();
        assertThatThrownBy(()->service.filterProduct(actor,UUID.randomUUID())).hasMessage("recording.error.filter");
        jdbc.update("update loan_product_settings set product_name='Renamed business loan' where id=?",other);
        var repository=new com.sacco.mvp.accounting.reports.ManagementReportRepository(
            new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var monthly=com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.MONTHLY_DISBURSEMENT_BY_AGE_GENDER;
        var summary=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            LocalDate.of(2026,9,1),TODAY,OffsetDateTime.now(),null,null,null,"",0)
            .withBreakdown(com.sacco.mvp.accounting.management.dto.ManagementReports.DisbursementBreakdown.GENDER);
        assertThat(repository.read(actor,monthly,summary,false).rows()).hasSize(2).allSatisfy(row->{
            assertThat(row).containsEntry("loanTypeName","Renamed business loan").containsEntry("gender","UNKNOWN");
            assertThat((BigDecimal)row.get("loanCount")).isEqualByComparingTo("1");
        });
    }
    @Test void directPaymentRetryIndependentReversalAndClientBalanceAgree(){
        var id=service.save(actor,form());service.disburse(actor,post(id,"1000.00","D1"));var f=post(id,"120.00","R1");f.setPrincipalAccountId(null);f.setInterestAccountId(interest);
        var paid=service.repay(actor,f);assertThat(paid.principal()).isEqualByComparingTo("100.00");assertThat(paid.interest()).isEqualByComparingTo("20.00");assertThat(paid.principalBalance()).isEqualByComparingTo("900.00");
        assertThat(service.repay(actor,f).id()).isEqualTo(paid.id());assertThat(service.statement(actor,client,0).principal()).isEqualByComparingTo("900.00");
        var postedFilter=new Filter("R1",TODAY,TODAY,"POSTED","newest",0,null);
        var postedTotals=service.totals(actor,"PAYMENT",postedFilter);
        assertThat(postedTotals.count()).isEqualTo(1);assertThat(postedTotals.amount()).isEqualByComparingTo("120.00");
        assertThat(postedTotals.principal()).isEqualByComparingTo("100.00");assertThat(postedTotals.interest()).isEqualByComparingTo("20.00");
        assertThat(jdbc.queryForObject("select sum(debit-credit) from gl_journal_line where sacco_id=? and account_id=?",BigDecimal.class,institution,cash)).isEqualByComparingTo("-880.00");
        assertThat(jdbc.queryForObject("select sum(debit-credit) from gl_journal_line where sacco_id=? and account_id=?",BigDecimal.class,institution,principal)).isEqualByComparingTo("900.00");
        assertThat(jdbc.queryForObject("select sum(debit-credit) from gl_journal_line where sacco_id=? and account_id=?",BigDecimal.class,institution,interest)).isEqualByComparingTo("-20.00");
        assertThatThrownBy(()->service.reverse(actor,paid.id(),UUID.randomUUID(),TODAY,"Wrong collection")).hasMessage("recording.error.independentCorrection");
        assertThatThrownBy(()->jdbc.update("""
            insert into accountant_loan_post(id,loan_id,sacco_id,station_id,kind,state,request_key,payload_hash,
            effective_date,reference,amount,money_account_id,principal_account_id,interest_account_id,
            money_account_name,principal_account_name,interest_account_name,evidence,notes,actor_id,recorded_at,journal_id,reverses_id)
            select gen_random_uuid(),loan_id,sacco_id,station_id,'REVERSAL','POSTING',gen_random_uuid(),payload_hash,
            effective_date,reference,amount,money_account_id,principal_account_id,interest_account_id,
            money_account_name,principal_account_name,interest_account_name,evidence,notes,actor_id,recorded_at,journal_id,id
            from accountant_loan_post where id=?
            """,paid.id())).isInstanceOf(org.springframework.dao.DataAccessException.class).hasStackTraceContaining("A different accountant must record the repayment correction");
        var corrector=operator("B1");var key=UUID.randomUUID();var reversed=service.reverse(corrector,paid.id(),key,TODAY,"Wrong collection");assertThat(reversed.principalBalance()).isEqualByComparingTo("1000.00");assertThat(service.reverse(corrector,paid.id(),key,TODAY,"Wrong collection").id()).isEqualTo(reversed.id());
        assertThat(service.posting(actor,paid.id()).reversedBy()).isEqualTo(reversed.id());assertThatThrownBy(()->service.reverse(corrector,paid.id(),UUID.randomUUID(),TODAY,"Again")).hasMessage("recording.error.reversal");
        var statement=service.loanStatement(actor,client,id,0,false).source().movements();
        assertThat(statement).extracting(row->row.posting().kind()).containsExactly("DISBURSEMENT","PAYMENT","REVERSAL");
        assertThat(statement).extracting(StatementMovement::outstandingInterest)
            .containsExactly(new BigDecimal("20.00"),new BigDecimal("0.00"),new BigDecimal("20.00"));
        var history=service.detailPage(actor,id,0,0).repaymentHistory().rows();
        assertThat(history)
            .extracting(RepaymentHistoryRow::kind,RepaymentHistoryRow::remainingInterest)
            .containsExactlyInAnyOrder(tuple("DISBURSEMENT",new BigDecimal("20.00")),
                tuple("PAYMENT",new BigDecimal("0.00")),tuple("REVERSAL",new BigDecimal("20.00")));
        assertThat(history).filteredOn(row->row.kind().equals("PAYMENT")).singleElement()
            .satisfies(row->assertThat(row.reversed()).isTrue());
        var filter=new Filter("R1",TODAY,TODAY,"","newest",0,null);
        assertThat(service.report(actor,"PAYMENT",filter)).hasSize(2);
        var totals=service.totals(actor,"PAYMENT",filter);
        assertThat(totals.count()).isEqualTo(2);assertThat(totals.amount()).isZero();assertThat(totals.principal()).isZero();assertThat(totals.interest()).isZero();
        assertThat(jdbc.queryForObject("select sum(debit-credit) from gl_journal_line where sacco_id=?",BigDecimal.class,institution)).isZero();
        assertThat(jdbc.queryForObject("select sum(debit-credit) from gl_journal_line where sacco_id=? and account_id=?",BigDecimal.class,institution,principal)).isEqualByComparingTo("1000.00");
        assertThat(jdbc.queryForObject("select sum(debit-credit) from gl_journal_line where sacco_id=? and account_id=?",BigDecimal.class,institution,cash)).isEqualByComparingTo("-1000.00");
        assertThat(jdbc.queryForObject("select sum(debit-credit) from gl_journal_line where sacco_id=? and account_id=?",BigDecimal.class,institution,interest)).isZero();
        var owner=com.sacco.mvp.config.MvcSecurityTestConfiguration.formerClient(Member.builder().id(client).saccoId(institution).stationId("B1").memberAccount(true).status(MemberStatus.ACTIVE).build(),Set.of(UserClaim.MEMBER_LOANS_VIEW));
        assertThatThrownBy(()->ledger.view(id,owner,0,0)).isInstanceOf(AccessDeniedException.class);
    }
    @Test void rejectedAdvanceAndAuditFailureLeaveNoPartialFinancialRecords(){
        var id=service.save(actor,form());service.disburse(actor,post(id,"1000.00","D1"));var f=post(id,"1020.01","OVER");f.setPrincipalAccountId(null);f.setInterestAccountId(interest);
        assertThatThrownBy(()->service.repay(actor,f)).hasMessage("repayment.error.advance");
        f.setAmount(new BigDecimal("120.00"));f.setReference("R1");
        doThrow(new IllegalStateException("Audit unavailable")).when(context.getBean(AuditService.class)).logEvent(anyString(),any(),anyString(),any(),any(),anyString(),anyString(),anyString(),anyString(),anyString(),anyMap());
        assertThatThrownBy(()->service.repay(actor,f)).hasMessage("Audit unavailable");assertThat(service.detail(actor,id).loan().outstandingPrincipal()).isEqualByComparingTo("1000.00");
        assertThat(jdbc.queryForObject("select count(*) from loan_repayment_transactions where loan_application_id=?",Integer.class,id)).isZero();assertThat(jdbc.queryForObject("select count(*) from accountant_loan_post where loan_id=?",Integer.class,id)).isEqualTo(1);
    }
    @Test void scopeRevocationClosedPeriodAndChangedRetryAreRejected(){
        var f=form();var id=service.save(actor,f);var foreign=operator("B2");assertThatThrownBy(()->service.detail(foreign,id)).isInstanceOf(AccessDeniedException.class);
        f.setPrincipal(new BigDecimal("2000.00"));assertThatThrownBy(()->service.save(actor,f)).hasMessage("recording.error.retry");
        jdbc.update("insert into accounting_period(id,sacco_id,starts_on,ends_on,state,created_by,created_at) values(?,?,?,?,'CLOSED',?,now())",UUID.randomUUID(),institution,LocalDate.of(2026,9,1),LocalDate.of(2026,9,1),actor.getMemberId());
        assertThatThrownBy(()->service.disburse(actor,post(id,"1000.00","D1"))).hasMessage("voucher.error.period");
        when(context.getBean(UserClaimService.class).effectiveClaims(eq(actor.getMemberId()),anyCollection(),anyBoolean())).thenReturn(Set.of());assertThatThrownBy(()->service.detail(actor,id)).isInstanceOf(AccessDeniedException.class);
    }
    @Test void concurrentPaymentRetriesPostOnceAndSettlementIsBalanceBased()throws Exception{
        var id=service.save(actor,form());service.disburse(actor,post(id,"1000.00","D1"));var f=post(id,"1020.00","R1");f.setPrincipalAccountId(null);f.setInterestAccountId(interest);
        var pool=Executors.newFixedThreadPool(2);try{var first=pool.submit(()->service.repay(actor,f));var second=pool.submit(()->service.repay(actor,f));assertThat(first.get(30,TimeUnit.SECONDS).id()).isEqualTo(second.get(30,TimeUnit.SECONDS).id());}finally{pool.shutdownNow();}
        assertThat(service.detail(actor,id).loan().status()).isEqualTo("PAID");assertThat(service.detail(actor,id).loan().outstandingPrincipal()).isZero();assertThat(jdbc.queryForObject("select count(*) from loan_repayment_transactions where loan_application_id=?",Integer.class,id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from accounting_system_voucher where sacco_id=? and type='RECEIPT'",Integer.class,institution)).isEqualTo(1);
    }
    @Test void ordinaryRepaymentRouteCannotBypassDirectGlAndReferenceUniqueness(){
        var id=service.save(actor,form());service.disburse(actor,post(id,"1000.00","D1"));
        var transaction=new org.springframework.transaction.support.TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        assertThatThrownBy(()->transaction.execute(s->ledger.postRecorded(id,actor,new LoanRepaymentLedgerService.PaymentCommand(new BigDecimal("120.00"),TODAY,LoanRepaymentTransaction.Channel.CASH,"R1",UUID.randomUUID())))).hasMessage("recording.error.directPath");
        var f=post(id,"120.00","R1");f.setPrincipalAccountId(null);f.setInterestAccountId(interest);service.repay(actor,f);f.setRequestKey(UUID.randomUUID());assertThatThrownBy(()->service.repay(actor,f)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
    @Test void recordingKeepsQuotedChargesUntilAccountingCanPostThem(){
        jdbc.update("update loan_product_settings set application_fee=10 where id=?",product);
        var request=form();
        var quote=service.chargeQuote(actor,request).plan();
        assertThat(quote.error()).isEmpty();
        assertThat(quote.total()).isEqualByComparingTo("10.00");
        var id=service.save(actor,request);
        assertThat(service.save(actor,request)).isEqualTo(id);
        assertThat(service.chargeSummary(actor,id).plan().total()).isEqualByComparingTo("10.00");
        var funding=chargedFunding(id);
        assertThatThrownBy(()->service.disburse(actor,funding)).hasMessage("charges.error.fundingSetup");
        assertThat(chargeService().balance(actor,id,TODAY).assessed()).isEqualByComparingTo("0.00");
        chargePolicy("SEPARATE");
        jdbc.update("update loan_product_settings set application_fee=30 where id=?",product);
        service.disburse(actor,funding);
        var funded=service.chargeSummary(actor,id);
        assertThat(funded.plan().supported()).isTrue();
        assertThat(funded.balance().assessed()).isEqualByComparingTo("10.00");
        assertThat(service.detailPage(actor,id,0,0).repaymentHistory().rows())
            .filteredOn(row->row.kind().equals("CHARGE_ASSESS")).singleElement()
            .satisfies(row->assertThat(row.remainingInterest()).isNull());
    }

    @Test void previewsDoNotPost(){
        assertThat(service.preview(actor,form()).interest()).isEqualByComparingTo("20.00");
        assertThat(jdbc.queryForObject("select count(*) from accountant_loan_record where sacco_id=?",Integer.class,institution)).isZero();
        var id=service.save(actor,form());service.disburse(actor,post(id,"1000.00","D1"));
        var preview=service.receiptPreview(actor,receiptForm(id)).getFirst();
        assertThat(preview.principal()).isEqualByComparingTo("100.00");
        assertThat(preview.interest()).isEqualByComparingTo("20.00");
        assertThat(preview.principalBalance()).isEqualByComparingTo("900.00");
        assertThat(jdbc.queryForObject("select count(*) from loan_repayment_transactions where loan_application_id=?",Integer.class,id)).isZero();
    }
    @Test void earlierStaffSessionCannotKeepRecordingAfterCurrentPermissionRevocation(){
        when(context.getBean(UserClaimService.class).effectiveClaims(eq(actor.getMemberId()),anyCollection(),anyBoolean())).thenReturn(Set.of(UserClaim.LOAN_RECORDING_VIEW));
        assertThatThrownBy(()->service.save(actor,form())).isInstanceOf(AccessDeniedException.class);
    }
    @Test void loanStatementUsesRecordedWaiversInInterestAfterPayment() {
        var id=disbursed("D-STATEMENT-WAIVER");
        ledger.waiveInterest(id,actor,UUID.randomUUID(),TODAY,new BigDecimal("2.00"),"Synthetic interest waiver",null);
        var payment=post(id,"38.00","STATEMENT-WAIVER-PAYMENT");
        payment.setInterestAccountId(interest);
        var paid=service.repay(actor,payment);
        assertThat(paid.interest()).isEqualByComparingTo("18.00");
        var rows=service.loanStatement(actor,client,id,0,true).source().movements();
        assertThat(rows).extracting(StatementMovement::outstandingInterest)
            .containsExactly(new BigDecimal("20.00"),new BigDecimal("0.00"));

        var request=new org.springframework.mock.web.MockHttpServletRequest("GET","/finance/loan-records/"+id);
        request.addParameter("tableSort[loan-repayment-history]","remainingInterest");
        request.addParameter("tableDirection[loan-repayment-history]","asc");
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
            new org.springframework.web.context.request.ServletRequestAttributes(request));
        try {
            assertThat(service.detailPage(actor,id,0,0).repaymentHistory().rows())
                .extracting(RepaymentHistoryRow::remainingInterest)
                .containsExactly(new BigDecimal("0.00"),new BigDecimal("20.00"));
            assertThat(service.detailPage(actor,id,0,1).repaymentHistory().rows()).isEmpty();
            assertThatThrownBy(()->service.detailPage(operator("B2"),id,0,0)).isInstanceOf(AccessDeniedException.class);
            assertThat(service.loanStatement(actor,client,id,0,true).source().movements())
                .extracting(StatementMovement::outstandingInterest)
                .containsExactly(new BigDecimal("20.00"),new BigDecimal("0.00"));
        } finally {
            org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        }
    }
    @Test void individualLoanStatementKeepsOpeningOnLaterPagesAndChecksOwnership(){
        var id=service.save(actor,form());service.disburse(actor,post(id,"1000.00","D1"));
        var page=service.loanStatement(actor,client,id,1,false);
        assertThat(page.source().loans()).extracting(LoanRow::id).containsExactly(id);
        assertThat(page.source().terms()).extracting(StatementTerms::loanId).containsExactly(id);
        assertThat(page.source().movements()).isEmpty();assertThat(page.hasNext()).isFalse();
        assertThat(page.opening().principalBalance()).isEqualByComparingTo("1000.00");
        assertThat(service.loanStatement(actor,client,id,1,true).source().movements()).hasSize(1);
        assertThatThrownBy(()->service.loanStatement(operator("B2"),client,id,0,false)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->service.loanStatement(actor,UUID.randomUUID(),id,0,false)).isInstanceOf(AccessDeniedException.class);
    }
    @Test void historicalBranchRetainsItsLedgerWhenClientMoves(){
        var id=service.save(actor,form());service.disburse(actor,post(id,"1000.00","D1"));
        jdbc.update("update members set station_id='B2',status='INACTIVE' where id=?",client);
        assertThat(service.statement(actor,client,0).principal()).isEqualByComparingTo("1000.00");
        assertThat(service.exportStatement(actor,client).loans()).hasSize(1);
        assertThat(service.choices(actor,"ledger-clients","",0)).extracting(Choice::id).contains(client);
        assertThatThrownBy(()->service.save(actor,form())).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
    @Test void clientLedgerStatusUsesScopedRecordedLoansAndPostedInstallments(){
        String number=client.toString();
        assertThat(service.clientLedgers(actor,number,0).rows()).containsExactly(
            new LedgerClient(client,number,"Synthetic client","NO_ACTIVE_LOANS"));
        var loan=service.save(actor,form());
        assertThat(service.clientLedgers(actor,number,0).rows()).extracting(LedgerClient::portfolioStatus)
            .containsExactly("NOT_FUNDED");
        service.disburse(actor,post(loan,"1000.00","D-LEDGER-STATUS"));
        var clock=context.getBean(ApplicationClock.class);
        when(clock.today()).thenReturn(form().getFirstPaymentDate());
        assertThat(service.clientLedgers(actor,number,0).rows()).extracting(LedgerClient::portfolioStatus)
            .containsExactly("ACTIVE");
        when(clock.today()).thenReturn(TODAY);
        assertThat(service.clientLedgers(actor,number,0).rows()).extracting(LedgerClient::portfolioStatus)
            .containsExactly("OVERDUE");
        jdbc.update("update members set station_id='B2' where id=?",client);
        assertThat(service.clientLedgers(operator("B2"),number,0).rows()).extracting(LedgerClient::portfolioStatus)
            .containsExactly("NO_ACTIVE_LOANS");
        assertThat(service.clientLedgers(actor,number,0).rows()).extracting(LedgerClient::portfolioStatus)
            .containsExactly("OVERDUE");
    }
    @Test void clientLedgerStatusSortPrecedesPagination(){
        String numberPrefix=client.toString().replace("-","")+"-";
        jdbc.update("update members set member_no=? where id=?",numberPrefix+"ZZZ",client);
        disbursed("D-LEDGER-SORT");
        jdbc.update("""
            insert into members(id,sacco_id,station_id,member_no,full_name,status,position,is_member,password_hash,created_at)
            select gen_random_uuid(),?,'B1',?||s,'Synthetic client','ACTIVE','MEMBER',true,'test-only',now()
            from generate_series(10,34) s
            """,institution,numberPrefix);
        assertThat(service.clientLedgers(actor,numberPrefix,0).rows()).extracting(LedgerClient::id).doesNotContain(client);
        var request=new org.springframework.mock.web.MockHttpServletRequest("GET","/finance/client-ledgers");
        request.addParameter("tableSort[accounting-loans-clients-1]","status");
        request.addParameter("tableDirection[accounting-loans-clients-1]","desc");
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
            new org.springframework.web.context.request.ServletRequestAttributes(request));
        try {
            var result=service.clientLedgers(actor,numberPrefix,0);
            assertThat(result.hasNext()).isTrue();
            assertThat(result.rows()).hasSize(25);
            assertThat(result.rows().getFirst().id()).isEqualTo(client);
            assertThat(result.rows().getFirst().portfolioStatus()).isEqualTo("OVERDUE");
        } finally {
            org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        }
    }
    @Test void fractionalPrincipalSettlesExactlyAfterMultipleRoundedInstalments(){
        var f=form();f.setPrincipal(new BigDecimal("1000.01"));f.setRequestedPrincipal(new BigDecimal("1000.01"));
        f.setMonths(3);f.setApplicationDate(LocalDate.of(2026,7,1));f.setFirstPaymentDate(LocalDate.of(2026,8,1));
        var id=service.save(actor,f);var disb=post(id,"1000.01","D1");disb.setEffectiveDate(LocalDate.of(2026,7,1));service.disburse(actor,disb);
        var payment=post(id,"1060.01","R1");payment.setInterestAccountId(interest);payment.setPrincipalAccountId(null);
        var posted=service.repay(actor,payment);
        assertThat(posted.principal()).isEqualByComparingTo("1000.01");assertThat(posted.interest()).isEqualByComparingTo("60.00");
        assertThat(posted.principalBalance()).isZero();assertThat(service.detail(actor,id).loan().status()).isEqualTo("PAID");
    }
    @Test void newRecordingDefersFirstDateAndAssignsUniqueNumbersOnAtomicDisbursement(){
        jdbc.update("update loan_product_settings set tenure_unit='YEARS',min_tenure=1,max_tenure=1 where id=?",product);
        var f=form();f.setFirstPaymentDate(null);f.setRequestedPrincipal(null);f.setTenureUnit("YEARS");f.setTenureValue(1);f.setMonths(null);
        var id=service.save(actor,f);assertThat(service.detail(actor,id).firstPaymentDate()).isNull();assertThat(service.detail(actor,id).tenureUnit()).isEqualTo("YEARS");
        var post=post(id,"1000.00","D-NEW-1");post.setFirstPaymentDate(LocalDate.of(2026,10,1));var saved=service.disburse(actor,post);
        long firstNumber=Long.parseLong(saved.loanNumber());assertThat(firstNumber).isPositive();assertThat(service.disburse(actor,post).id()).isEqualTo(saved.id());
        jdbc.update("update loan_product_settings set tenure_unit='MONTHS',min_tenure=null,max_tenure=null where id=?",product);
        var second=disbursed("D-NEW-2");assertThat(Long.parseLong(service.detail(actor,second).loan().number())).isGreaterThan(firstNumber);
        var pending=service.save(actor,form());
        assertThatThrownBy(()->jdbc.update("update loan_applications set loan_id=? where id=?",saved.loanNumber(),pending)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update("update loan_applications set loan_id='99' where id=?",id)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(()->jdbc.update("update loan_applications set first_repayment_date=first_repayment_date+1 where id=?",id)).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void customInterestModesAndExactDayMaturitySurvivePosting(){
        var f=form();f.setLoanMode("CUSTOM");f.setCustomApplicationCharge(BigDecimal.ZERO);f.setCustomProcessingCharge(BigDecimal.ZERO);f.setInsurancePremium(BigDecimal.ZERO);f.setProductId(null);f.setFirstPaymentDate(null);f.setTenureUnit("DAYS");f.setTenureValue(10);f.setInterestPercent(new BigDecimal("12"));f.setInterestBasis("WHOLE_LOAN");
        var id=service.save(actor,f);assertThat(service.detail(actor,id).contractualInterest()).isEqualByComparingTo("120.00");
        var p=post(id,"1000.00","D-CUSTOM");p.setFirstPaymentDate(p.getEffectiveDate().plusDays(10));service.disburse(actor,p);
        assertThat(service.detail(actor,id).schedule().getLast().date()).isEqualTo(p.getEffectiveDate().plusDays(10));
        var annual=form();annual.setLoanMode("CUSTOM");annual.setCustomApplicationCharge(BigDecimal.ZERO);annual.setCustomProcessingCharge(BigDecimal.ZERO);annual.setInsurancePremium(BigDecimal.ZERO);annual.setInterestBasis("ANNUAL");annual.setInterestPercent(new BigDecimal("12"));annual.setMonths(6);annual.setFirstPaymentDate(null);var annualId=service.save(actor,annual);assertThat(service.detail(actor,annualId).contractualInterest()).isEqualByComparingTo("60.00");
        var amount=form();amount.setLoanMode("CUSTOM");amount.setCustomApplicationCharge(BigDecimal.ZERO);amount.setCustomProcessingCharge(BigDecimal.ZERO);amount.setInsurancePremium(BigDecimal.ZERO);amount.setInterestEntry("AMOUNT");amount.setInterestAmount(new BigDecimal("17.03"));var amountId=service.save(actor,amount);assertThat(service.detail(actor,amountId).contractualInterest()).isEqualByComparingTo("17.03");
        assertThat(service.loanStatement(actor,client,amountId,0,false).source().terms()).singleElement()
            .satisfies(t->assertThat(t.fixedInterest()).isEqualByComparingTo("17.03"));
    }
    @Test void uploadedEvidenceIsScopedFingerprintProtectedAndRollsBackWithTheLoan() throws Exception {
        var f=form();var file=new org.springframework.mock.web.MockMultipartFile("attachments","evidence.pdf","application/pdf","%PDF-1.4 synthetic evidence".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var id=service.save(actor,f,List.of(file));var files=service.attachments(actor,id);assertThat(files).hasSize(1);String attachment=files.getFirst().get("id").toString();assertThat(service.attachment(actor,id,attachment).getContent()).containsExactly(file.getBytes());
        assertThat(service.save(actor,f,List.of(file))).isEqualTo(id);
        var changed=new org.springframework.mock.web.MockMultipartFile("attachments","evidence.pdf","application/pdf","%PDF-1.4 changed".getBytes(java.nio.charset.StandardCharsets.UTF_8));assertThatThrownBy(()->service.save(actor,f,List.of(changed))).hasMessage("recording.error.retry");
        assertThatThrownBy(()->service.attachment(operator("B2"),id,attachment)).isInstanceOf(AccessDeniedException.class);
        var invalid=new org.springframework.mock.web.MockMultipartFile("attachments","evidence.pdf","application/pdf","not a PDF".getBytes());assertThatThrownBy(()->service.save(actor,form(),List.of(invalid))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void globalNumbersDoNotRestartAcrossPeriodsAndConcurrentAssignmentsNeverReuseValues() throws Exception {
        var repo=new com.sacco.mvp.accounting.loans.repository.LoanNumberRepository(jdbc);var transactions=new org.springframework.transaction.support.TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        UUID first=UUID.randomUUID(),second=UUID.randomUUID();for(var period:List.of(first,second))jdbc.update("insert into accounting_period(id,sacco_id,starts_on,ends_on,state,created_by,created_at) values(?,?,?,?,'OPEN',?,now())",period,institution,period.equals(first)?LocalDate.of(2030,1,1):LocalDate.of(2031,1,1),period.equals(first)?LocalDate.of(2030,12,31):LocalDate.of(2031,12,31),actor.getMemberId());
        var numbering=new com.sacco.mvp.accounting.loans.service.LoanDisbursementNumberService(repo,new VoucherRepository(jdbc),context.getBean(ApplicationClock.class));
        var firstLoan=LoanApplication.builder().saccoId(institution).build();var secondLoan=LoanApplication.builder().saccoId(institution).build();
        transactions.executeWithoutResult(t->numbering.assign(firstLoan,actor.getMemberId(),LocalDate.of(2030,6,1)));
        transactions.executeWithoutResult(t->numbering.assign(secondLoan,actor.getMemberId(),LocalDate.of(2031,6,1)));
        assertThat(firstLoan.getLoanAccountingPeriodId()).isEqualTo(first);assertThat(secondLoan.getLoanAccountingPeriodId()).isEqualTo(second);
        assertThat(Long.parseLong(secondLoan.getLoanId())).isGreaterThan(Long.parseLong(firstLoan.getLoanId()));
        try(var pool=Executors.newFixedThreadPool(4)){var work=new ArrayList<Callable<Long>>();for(int i=0;i<8;i++)work.add(()->transactions.execute(t->repo.next()));var results=pool.invokeAll(work);var values=new ArrayList<Long>();for(var result:results)values.add(result.get());assertThat(values).hasSize(8).doesNotHaveDuplicates().allMatch(value->value>Long.parseLong(secondLoan.getLoanId()));}
        Long rolledBack=transactions.execute(t->{long value=repo.next();t.setRollbackOnly();return value;});assertThat(transactions.<Long>execute(t->repo.next())).isGreaterThan(rolledBack);
    }
    @Test void concurrentIdenticalSignaturesRegisterOnceAndLaterEditsAreAudited() throws Exception {
        var password="synthetic-signature-password";
        jdbc.update("update members set password_hash=? where id=?",new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode(password),actor.getMemberId());
        var signatures=context.getBean(StaffSignatureService.class);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var work=List.<Callable<Void>>of(()->{signatures.register(actor,"Test Accountant",password,true);return null;},()->{signatures.register(actor,"Test Accountant",password,true);return null;});
            for(var result:pool.invokeAll(work))result.get();
        }
        var saved=context.getBean(MemberRepository.class).findById(actor.getMemberId()).orElseThrow();
        assertThat(saved.getSignatureText()).isEqualTo("Test A");assertThat(saved.getSignatureRegisteredAt()).isNotNull();
        signatures.register(actor,"Different Name",password,true);
        assertThat(context.getBean(MemberRepository.class).findById(actor.getMemberId()).orElseThrow().getSignatureText()).isEqualTo("Different N");
        verify(context.getBean(AuditService.class)).log(eq("STAFF_USER"),eq(actor.getMemberId()),eq("STAFF_UPDATE_OWN_SIGNATURE"),eq(actor.getMemberId()),any(),any());
        verify(context.getBean(AuditService.class),times(1)).log(eq("STAFF_USER"),eq(actor.getMemberId()),eq("STAFF_REGISTER_OWN_SIGNATURE"),eq(actor.getMemberId()),any(),any());
    }
    RecordForm form(){var f=new RecordForm();f.setClientId(client);f.setProductId(product);f.setApplicationDate(LocalDate.of(2026,9,1));f.setFirstPaymentDate(LocalDate.of(2026,10,1));f.setMonths(1);f.setRequestedPrincipal(new BigDecimal("1000.00"));f.setPrincipal(new BigDecimal("1000.00"));f.setPurpose("Business stock");f.setIncome(new BigDecimal("10000.00"));return f;}
    // Financial-engine cases start with a fully evidenced approval round. Workflow tests submit through the approval service.
    void approve(UUID loan){
        if(!"RECORDED".equals(jdbc.queryForObject("select status from loan_applications where id=?",String.class,loan)))return;
        var reviewer=operator("B1");var records=new com.sacco.mvp.accounting.loans.repository.LoanRecordingRepository(jdbc);
        for(var claim:List.of("LOAN_RECORDING_VIEW","LOAN_RECORDING_APPROVE"))jdbc.update("insert into member_access_claims(member_id,claim_name) values(?,?) on conflict do nothing",reviewer.getMemberId(),claim);
        new org.springframework.transaction.support.TransactionTemplate(context.getBean(PlatformTransactionManager.class)).executeWithoutResult(tx->{
            var l=records.groupLoan(actor,loan,true);var at=context.getBean(ApplicationClock.class).now();
            var rule=records.groupRule(actor,l.product()).orElseGet(()->{var r=new GroupRule(UUID.randomUUID(),l.product(),1,"[{\"group\":\"ACCOUNTANT\",\"approvals\":1}]");records.groupRule(actor,r,at);return r;});
            var request=new GroupRequest(UUID.randomUUID(),loan,rule.id(),actor.getMemberId(),1,l.termsHash(),l.status());records.groupRequest(actor,request,at);records.groupStatus(actor,loan,"SUBMITTED",at);
            records.groupDecision(request,new GroupDecision(UUID.randomUUID(),0,reviewer.getMemberId(),reviewer.getFullName(),"APPROVE","Synthetic independent approval","Synthetic retained contract",at));records.groupStatus(actor,loan,"READY_FOR_DISBURSEMENT",at);
        });
    }
    PostForm post(UUID loan,String amount,String reference){approve(loan);var f=new PostForm();f.setLoanId(loan);f.setAmount(new BigDecimal(amount));f.setEffectiveDate(reference.startsWith("D")?LocalDate.of(2026,9,1):TODAY);f.setMoneyAccountId(cash);f.setPrincipalAccountId(principal);f.setReference(reference);return f;}
    UUID statementGroup(UUID parent,String code,String name){UUID id=UUID.randomUUID();jdbc.update("insert into gl_account(id,sacco_id,code,name,type,normal_balance,kind,purpose,parent_id,maker_id,created_at) values(?,?,?,?,'ASSET','DEBIT','HEADING','OTHER',?,?,now())",id,institution,code,name,parent,actor.getMemberId());return id;}
    UUID account(String code,String type,String normal,String kind,String purpose){var id=UUID.randomUUID();UUID parent=statementLoanFamily!=null && Set.of("LOAN_PRINCIPAL","ALLOWANCE").contains(purpose)?statementLoanFamily:null;jdbc.update("insert into gl_account(id,sacco_id,code,name,type,normal_balance,kind,purpose,parent_id,maker_id,created_at) values(?,?,?,?,?,?,?,?,?,?,now())",id,institution,code,code,type,normal,kind,purpose,parent,actor.getMemberId());return id;}
    AppUserPrincipal operator(String branch){var id=UUID.randomUUID();jdbc.update("insert into members(id,sacco_id,station_id,member_no,full_name,status,position,is_member,staff_access_status,password_hash,created_at) values(?,?,?,?, 'Synthetic accountant','ACTIVE','ACCOUNTANT',false,'ACTIVE','test-only',now())",id,institution,branch,id.toString());var member=Member.builder().id(id).saccoId(institution).stationId(branch).memberNo(id.toString()).fullName("Synthetic accountant").status(MemberStatus.ACTIVE).position(Position.ACCOUNTANT).staffAccessStatus(StaffAccessStatus.ACTIVE).build();when(context.getBean(MemberDirectoryService.class).find(id)).thenReturn(Optional.of(member));jdbc.update("insert into member_access_claims(member_id,claim_name) values(?,'DISBURSEMENT_QUEUE_DISBURSE') on conflict do nothing",id);
        return new AppUserPrincipal(member,EnumSet.allOf(UserClaim.class));}
    @Configuration(proxyBeanMethods=false) @EnableTransactionManagement @EnableJpaRepositories(basePackages="com.sacco.mvp.repository")
    @org.springframework.context.annotation.Import({com.sacco.mvp.accounting.penalties.repository.PenaltyPolicyRepository.class,
        com.sacco.mvp.accounting.penalties.service.PenaltyPolicyService.class,
        com.sacco.mvp.accounting.penalties.repository.PenaltyRepository.class,
        com.sacco.mvp.accounting.penalties.service.PenaltyService.class})
    static class Config {
        @Bean EmailOtpService kycCodes(EmailOtpTokenRepository tokens,MemberRepository members){return new EmailOtpService(tokens,new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(),members,mock(StationOtpDeliveryService.class));}
        @Bean MemberRegistrationService kycRegistration(MemberRepository m,RegisteredSaccoRepository r,SaccoStationRepository b,UserSettingsRepository u,AuditService audit,EmailOtpService codes){return new MemberRegistrationService(audit,m,r,b,new NameSignatureService());}
        @Bean com.sacco.mvp.clients.onboarding.repository.OnboardingRepository onboardingRecords(JdbcTemplate jdbc,ObjectMapper json){return new com.sacco.mvp.clients.onboarding.repository.OnboardingRepository(jdbc,json);}
        @Bean com.sacco.mvp.clients.onboarding.service.OnboardingService onboarding(com.sacco.mvp.clients.onboarding.repository.OnboardingRepository records,JdbcTemplate groupJdbc,GeneralLedgerService access,MemberRegistrationService registration,MemberDirectoryService directory,StoredUploadRepository repository,ApplicationClock clock,AuditService audit,ObjectMapper json,PlatformTransactionManager tx){var storage=new StoredUploadStorageService(repository);org.springframework.test.util.ReflectionTestUtils.setField(storage,"uploadsRoot","target/kyc-upload-fixture");return new com.sacco.mvp.clients.onboarding.service.OnboardingService(records, groupRegistry(groupJdbc, access, clock, audit, json), access, registration, storage, clock, audit, json, tx);}
        @Bean com.sacco.mvp.lending.controls.repository.CreditControlRepository creditRecords(JdbcTemplate jdbc){return new com.sacco.mvp.lending.controls.repository.CreditControlRepository(jdbc);}
        @Bean com.sacco.mvp.lending.controls.service.CreditControlService creditControls(com.sacco.mvp.lending.controls.repository.CreditControlRepository records,GeneralLedgerService access,ApplicationClock clock,AuditService audit,ObjectMapper json){return new com.sacco.mvp.lending.controls.service.CreditControlService(records,access,clock,audit,json);}
        @Bean com.sacco.mvp.lending.controls.service.InstalmentReminderService creditReminders(com.sacco.mvp.lending.controls.repository.CreditControlRepository records,ApplicationClock clock,ObjectMapper json){var messages=new org.springframework.context.support.ResourceBundleMessageSource();messages.setBasename("messages");messages.setDefaultEncoding("UTF-8");return new com.sacco.mvp.lending.controls.service.InstalmentReminderService(records,clock,messages,json);}
        @Bean(destroyMethod="close") DataSource dataSource(){var ds=new HikariDataSource();ds.setJdbcUrl(System.getenv("MICROFINANCE_RECORDING_TEST_URL"));ds.setUsername("microfinance_test");ds.setPassword("");ds.addDataSourceProperty("sslmode","disable");ds.setMinimumIdle(1);ds.setMaximumPoolSize(4);ds.setConnectionTimeout(60000);return ds;}
        @Bean(initMethod="migrate") Flyway flyway(DataSource ds){return Flyway.configure().dataSource(ds).locations("classpath:db/migration").load();}
        @Bean @DependsOn("flyway") LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource ds){var f=new LocalContainerEntityManagerFactoryBean();f.setDataSource(ds);f.setPackagesToScan("com.sacco.mvp.domain");f.setJpaVendorAdapter(new HibernateJpaVendorAdapter());f.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto","validate","hibernate.physical_naming_strategy","org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));return f;}
        @Bean PlatformTransactionManager transactionManager(jakarta.persistence.EntityManagerFactory f){return new JpaTransactionManager(f);}
        @Bean JdbcTemplate jdbc(DataSource ds){return new JdbcTemplate(ds);}
        @Bean ObjectMapper json(){return JsonMapper.builder().findAndAddModules().build();}
        @Bean ApplicationClock clock(){var c=mock(ApplicationClock.class);when(c.today()).thenReturn(TODAY);when(c.now()).thenReturn(OffsetDateTime.parse("2026-10-08T12:00:00+03:00"));return c;}
        @Bean AuditService audit(){return mock(AuditService.class);}
        @Bean com.sacco.mvp.accounting.adjustments.service.LoanAdjustmentService adjustments(JdbcTemplate jdbc,GeneralLedgerService accounting,ApplicationClock clock,AuditService audit,com.sacco.mvp.grouplending.service.GroupSharedLoanService shared){return new com.sacco.mvp.accounting.adjustments.service.LoanAdjustmentService(new com.sacco.mvp.accounting.adjustments.repository.LoanAdjustmentRepository(jdbc),accounting,new VoucherRepository(jdbc),clock,audit,chargeService(jdbc,accounting,clock,audit,JsonMapper.builder().findAndAddModules().build()),shared);}
        @Bean StaffSignatureService signatures(MemberRepository members,AuditService audit){return new StaffSignatureService(members,new NameSignatureService(),new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(),audit);}
        @Bean MemberDirectoryService directory(){return mock(MemberDirectoryService.class);}
        @Bean UserClaimService claims(){return mock(UserClaimService.class);}
        @Bean SaccoRegistryService institutions(){return mock(SaccoRegistryService.class);}
        @Bean GeneralLedgerService accounting(JdbcTemplate j,AuditService audit,ApplicationClock clock,UserClaimService claims,MemberDirectoryService directory,SaccoRegistryService institutions){return new GeneralLedgerService(new GeneralLedgerRepository(j),new AccessControlService(),audit,clock,claims,directory,institutions);}
        @Bean com.sacco.mvp.accounting.charges.service.LoanChargeService chargeService(JdbcTemplate j,GeneralLedgerService accounting,ApplicationClock clock,AuditService audit,ObjectMapper mapper){return new com.sacco.mvp.accounting.charges.service.LoanChargeService(new com.sacco.mvp.accounting.charges.repository.LoanChargeRepository(j),accounting,new VoucherRepository(j),clock,audit,mapper);}
        @Bean LoanPostingGuard guard(JdbcTemplate j,ObjectMapper mapper){return new LoanPostingGuard(new LoanPostingAuthorizationRepository(j));}
        @Bean com.sacco.mvp.accounting.repayment.service.RepaymentPolicyService repaymentPolicy(JdbcTemplate j,GeneralLedgerService accounting,ApplicationClock clock,AuditService audit){return new com.sacco.mvp.accounting.repayment.service.RepaymentPolicyService(new com.sacco.mvp.accounting.repayment.repository.RepaymentPolicyRepository(j));}
        @Bean com.sacco.mvp.accounting.batch.repository.ReceiptBatchRepository batchRepository(JdbcTemplate j,ObjectMapper mapper){return new com.sacco.mvp.accounting.batch.repository.ReceiptBatchRepository(j,mapper);}
        @Bean com.sacco.mvp.accounting.batch.service.ReceiptBatchService batches(com.sacco.mvp.accounting.batch.repository.ReceiptBatchRepository repository,com.sacco.mvp.accounting.service.LoanReceiptService receipts,LoanRecordingService loans,com.sacco.mvp.accounting.service.VoucherService vouchers,com.sacco.mvp.accounting.repayment.service.RepaymentPolicyService policies,AuditService audit,ApplicationClock clock){return new com.sacco.mvp.accounting.batch.service.ReceiptBatchService(repository,receipts,loans,vouchers,policies,audit,clock);}
        @Bean com.sacco.mvp.accounting.batch.service.ReceiptBatchWorkerService batchWorker(com.sacco.mvp.accounting.batch.repository.ReceiptBatchRepository repository,com.sacco.mvp.accounting.batch.service.ReceiptBatchService batches,com.sacco.mvp.accounting.service.LoanReceiptService receipts,LoanRecordingService loans,MemberDirectoryService members,UserClaimService claims,ApplicationClock clock){return new com.sacco.mvp.accounting.batch.service.ReceiptBatchWorkerService(repository,batches,receipts,loans,members,claims,clock);}
        @Bean com.sacco.mvp.accounting.repayment.service.LoanPrepaymentService prepayments(JdbcTemplate j,ApplicationClock clock,AuditService audit,com.sacco.mvp.accounting.service.VoucherService vouchers,com.sacco.mvp.grouplending.service.GroupSharedLoanService shared){return new com.sacco.mvp.accounting.repayment.service.LoanPrepaymentService(new com.sacco.mvp.accounting.repayment.repository.LoanPrepaymentRepository(j),clock,audit,vouchers,shared);}
        @Bean LoanRepaymentLedgerService repayments(LoanLedgerRepository ledgers,LoanLedgerInstallmentRepository installments,LoanRepaymentTransactionRepository transactions,LoanRepaymentAllocationRepository allocations,LoanJournalEntryRepository journal,LoanApplicationRepository loans,ObjectMapper mapper,ApplicationClock clock,AuditService audit,LoanPostingGuard guard,com.sacco.mvp.accounting.repayment.service.LoanPrepaymentService prepayments){return new LoanRepaymentLedgerService(ledgers,installments,transactions,allocations,journal,loans,mapper,clock,new AccessControlService(),audit,guard,prepayments);}
        LoanProductWorkflowService contextWorkflows(ObjectMapper mapper,LoanProductSettingRepository products){return new LoanProductWorkflowService(mapper,products,mock(com.sacco.mvp.repository.SaccoSettingsRepository.class));}
        @Bean WorkflowRoutingService routing(ObjectMapper mapper,LoanProductSettingRepository products,com.sacco.mvp.repository.SaccoSettingsRepository settings,com.sacco.mvp.repository.BoardReviewRepository board,com.sacco.mvp.repository.LoanProductBoardReviewerRepository assigned){return new WorkflowRoutingService(mock(OutboxService.class));}
        @Bean com.sacco.mvp.grouplending.service.GroupSharedLoanService sharedLoans(JdbcTemplate j,GeneralLedgerService accounting,ApplicationClock clock,AuditService audit){return new com.sacco.mvp.grouplending.service.GroupSharedLoanService(new com.sacco.mvp.grouplending.repository.GroupSharedLoanRepository(j),accounting,clock,audit);}
        @Bean com.sacco.mvp.grouplending.service.SharedCreditExposureService sharedCredit(JdbcTemplate jdbc){var messages=new org.springframework.context.support.ResourceBundleMessageSource();messages.setBasename("messages");messages.setDefaultEncoding("UTF-8");return new com.sacco.mvp.grouplending.service.SharedCreditExposureService(new com.sacco.mvp.grouplending.repository.SharedCreditExposureRepository(jdbc),messages);}
        @Bean com.sacco.mvp.grouplending.service.GroupLendingService groupRegistry(JdbcTemplate jdbc,GeneralLedgerService access,ApplicationClock clock,AuditService audit,ObjectMapper json){return new com.sacco.mvp.grouplending.service.GroupLendingService(new com.sacco.mvp.grouplending.repository.GroupLendingRepository(jdbc),access,audit,clock,json);}
        @Bean com.sacco.mvp.grouplending.service.SimpleGroupLoanService simpleGroups(JdbcTemplate jdbc,GeneralLedgerService access,ApplicationClock clock,AuditService audit,ObjectMapper json){var qualification=mock(LoanQualificationPolicyService.class);when(qualification.groupPolicy(anyString(),anyString())).thenReturn(new LoanQualificationPolicyService.GroupQualificationPolicy(null,null,null));return new com.sacco.mvp.grouplending.service.SimpleGroupLoanService(new com.sacco.mvp.grouplending.repository.SimpleGroupLoanRepository(jdbc),access,clock,audit,json,qualification);}
        @Bean com.sacco.mvp.accounting.loans.service.LoanRecordingEvidenceService recordingEvidence(com.sacco.mvp.clients.onboarding.service.OnboardingService onboarding) {
            var evidence=mock(com.sacco.mvp.accounting.loans.service.LoanRecordingEvidenceService.class,
                withSettings().useConstructor(null,null,null,null,null,onboarding));
            doCallRealMethod().when(evidence).assignOfficer(any(),any());
            return evidence;
        }
        @Bean LoanRecordingService recording(JdbcTemplate j,LoanApplicationRepository loans,LoanProductSettingRepository products,LoanRepaymentLedgerService repayments,GeneralLedgerService accounting,ObjectMapper mapper,ApplicationClock clock,AuditService audit,com.sacco.mvp.repository.StoredUploadRepository uploadRepository,WorkflowRoutingService routing,com.sacco.mvp.repository.LoanProductBoardReviewerRepository contextReviewers,com.sacco.mvp.repository.ManagerReviewRepository contextReviews,MemberDirectoryService contextDirectory,com.sacco.mvp.grouplending.service.GroupSharedLoanService sharedLoans,com.sacco.mvp.grouplending.service.SharedCreditExposureService sharedCredit,com.sacco.mvp.grouplending.service.SimpleGroupLoanService simpleGroups,com.sacco.mvp.accounting.loans.service.LoanRecordingEvidenceService evidence,PlatformTransactionManager tx,com.sacco.mvp.repository.SaccoStationPolicyRepository stationPolicies,com.sacco.mvp.accounting.penalties.service.PenaltyPolicyService penalties){var storage=new StoredUploadStorageService(uploadRepository);org.springframework.test.util.ReflectionTestUtils.setField(storage,"uploadsRoot","target/request-upload-fixture");var numbers=mock(ApplicationNumberService.class);var next=new AtomicLong(1000000000);when(numbers.nextFor(anyString())).thenAnswer(i->next.incrementAndGet());return new LoanRecordingService(new LoanRecordingRepository(j),loans,products,numbers,new RepaymentScheduleService(mapper,products),repayments,accounting,new VoucherRepository(j),mapper,clock,audit,new LoanAttachmentService(mapper,mock(AdminAlertService.class),storage),new com.sacco.mvp.accounting.loans.service.LoanDisbursementNumberService(new com.sacco.mvp.accounting.loans.repository.LoanNumberRepository(j),new VoucherRepository(j),clock),routing,contextReviews,repaymentPolicy(j,accounting,clock,audit),chargeService(j,accounting,clock,audit,mapper),new com.sacco.mvp.accounting.loans.service.LoanProductAccountService(new com.sacco.mvp.accounting.loans.repository.LoanProductAccountRepository(j),clock,audit,accounting),sharedLoans,sharedCredit,simpleGroups,evidence,new LoanQualificationPolicyService(null,stationPolicies),tx,null,penalties);}
        @Bean com.sacco.mvp.accounting.service.VoucherService vouchers(JdbcTemplate j,GeneralLedgerService accounting,ApplicationClock clock,AuditService audit,ObjectMapper json){return new com.sacco.mvp.accounting.service.VoucherService(new VoucherRepository(j),accounting,clock,audit,(JsonMapper)json,new com.sacco.mvp.accounting.approval.service.VoucherApprovalGate(new com.sacco.mvp.accounting.approval.repository.VoucherWorkflowRepository(j,json),accounting),new com.sacco.mvp.accounting.statements.service.EquityMovementService(new com.sacco.mvp.accounting.statements.repository.StatementSetupRepository(j),accounting,audit,json));}
        @Bean com.sacco.mvp.accounting.loans.service.LoanGroupApprovalService groupApproval(JdbcTemplate jdbc,GeneralLedgerService accounting,MemberDirectoryService members,AuditService audit,ApplicationClock clock,ObjectMapper mapper,LoanRecordingService loans){return new com.sacco.mvp.accounting.loans.service.LoanGroupApprovalService(new LoanRecordingRepository(jdbc),accounting,members,audit,clock,mapper,loans,mock(SaccoConfigurationService.class),mock(OutboxService.class));}
        @Bean com.sacco.mvp.grouplending.repository.GroupCollectionRepository groupCollections(JdbcTemplate jdbc){return new com.sacco.mvp.grouplending.repository.GroupCollectionRepository(jdbc);}
        @Bean com.sacco.mvp.grouplending.service.GroupCollectionService groupCollectionService(com.sacco.mvp.grouplending.repository.GroupCollectionRepository r,GeneralLedgerService access,LoanRecordingService loans,com.sacco.mvp.grouplending.service.GroupSharedLoanService shared,com.sacco.mvp.accounting.service.VoucherService vouchers,ApplicationClock clock,AuditService audit,ObjectMapper json){return new com.sacco.mvp.grouplending.service.GroupCollectionService(r,access,loans,shared,vouchers,clock,audit,json);}
        @Bean com.sacco.mvp.accounting.service.LoanReceiptService receipts(JdbcTemplate j,com.sacco.mvp.accounting.service.VoucherService ordinary,LoanRecordingService loans,ApplicationClock clock,AuditService audit,ObjectMapper json,com.sacco.mvp.grouplending.service.GroupCollectionService groups){return new com.sacco.mvp.accounting.service.LoanReceiptService(new LoanReceiptRepository(j),new VoucherRepository(j),ordinary,loans,clock,audit,json,groups);}
    }
}
