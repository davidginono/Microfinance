package com.sacco.mvp.accounting.service;

import com.sacco.mvp.accounting.dto.AccountOnboardingForm;
import com.sacco.mvp.accounting.dto.AccountVersionDtos.*;
import com.sacco.mvp.accounting.dto.GeneralLedgerDtos.*;
import com.sacco.mvp.accounting.repository.GeneralLedgerRepository;
import com.sacco.mvp.accounting.workflows.dto.WorkflowSettings.*;
import com.sacco.mvp.accounting.workflows.repository.WorkflowSettingsRepository;
import com.sacco.mvp.accounting.workflows.service.WorkflowSettingsService;
import com.sacco.mvp.accounting.year.repository.FinancialYearRepository;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.*;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="MICROFINANCE_ACCOUNT_VERSION_TEST_URL",matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/microfinance_account_versions_test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AccountVersionPostgresTest {
    HikariDataSource ds; JdbcTemplate jdbc; GeneralLedgerService ledger; GeneralLedgerRepository books;
    AuditService audit; UserClaimService claims; MemberDirectoryService directory; SaccoRegistryService institutions;
    AppUserPrincipal maker; String institution; UUID family; DataSourceTransactionManager manager;
    final OffsetDateTime now=OffsetDateTime.parse("2026-10-18T10:00:00+03:00");
    @BeforeAll void start() {
        ds=new HikariDataSource();ds.setJdbcUrl(System.getenv("MICROFINANCE_ACCOUNT_VERSION_TEST_URL"));ds.setUsername("microfinance_test");ds.setPassword("");ds.setMaximumPoolSize(4);ds.addDataSourceProperty("sslmode","disable");
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();jdbc=new JdbcTemplate(ds);manager=new DataSourceTransactionManager(ds);
        audit=mock(AuditService.class);claims=mock(UserClaimService.class);directory=mock(MemberDirectoryService.class);institutions=mock(SaccoRegistryService.class);
        var clock=mock(ApplicationClock.class);when(clock.now()).thenReturn(now);when(clock.today()).thenReturn(now.toLocalDate());books=new GeneralLedgerRepository(jdbc);
        var proxy=new ProxyFactory(new GeneralLedgerService(books,new AccessControlService(),audit,clock,claims,directory,institutions));proxy.setProxyTargetClass(true);proxy.addAdvice(new TransactionInterceptor(manager,new AnnotationTransactionAttributeSource()));ledger=(GeneralLedgerService)proxy.getProxy();
    }
    @AfterAll void stop(){if(ds!=null)ds.close();}
    private AppUserPrincipal emptyChartReader() {
        institution="COA-DEFAULTS-"+UUID.randomUUID();
        jdbc.update("insert into registered_saccos(sacco_id,sacco_name,active,created_at,updated_at) values(?,'Synthetic defaults institution',true,now(),now())",institution);
        when(institutions.findActiveSacco(institution)).thenReturn(Optional.of(RegisteredSacco.builder().saccoId(institution).active(true).build()));
        when(institutions.findStation(eq(institution),anyString())).thenAnswer(i->Optional.of(SaccoStation.builder().saccoId(institution).stationId(i.getArgument(1)).active(true).accessStatus(SaccoAccessStatus.ACTIVE).build()));
        return operator("B1",Set.of(UserClaim.ACCOUNTING_ACCOUNTS_VIEW));
    }
    @Test void firstChartVisitProvisionsScopedDefaultsAndRepeatedVisitsPreserveThem() {
        String original=institution;var reader=emptyChartReader();
        var filter=new AccountFilter("","","","");
        assertThat(ledger.chartDefaultsMissing(reader)).isTrue();
        assertThat(ledger.chart(reader,filter,0).rows()).isEmpty();
        assertThat(ledger.chartParents(reader,true,"",0).rows()).isEmpty();
        verifyNoInteractions(audit);
        ledger.provisionChartDefaults(reader);
        var first=ledger.chart(reader,filter,0);
        assertThat(first.rows()).extracting(row->row.account().code()).containsExactly("100000","200000","300000","400000","500000");
        assertThat(first.rows()).extracting(row->row.account().name()).containsExactly("Assets","Liabilities","Equity","Expenses","Income");
        assertThat(books.chartRoots(institution)).allSatisfy(a->{assertThat(a.kind()).isEqualTo("HEADING");assertThat(a.parentId()).isNull();assertThat(a.active()).isTrue();});
        clearInvocations(audit);
        ledger.provisionChartDefaults(reader);
        assertThat(ledger.chartDefaultsMissing(reader)).isFalse();
        assertThat(ledger.chart(reader,filter,0).rows()).isEqualTo(first.rows());
        assertThat(ledger.chartParents(reader,true,"",0).rows()).hasSize(9);
        verifyNoInteractions(audit);
        assertThat(books.accounts(original,0,20)).hasSize(10);
        assertThat(jdbc.queryForObject("select count(*) from gl_account_version where sacco_id=? and state<>'BASELINE'",Integer.class,institution)).isZero();
        assertThat(reader.getClaims()).containsExactly("ACCOUNTING_ACCOUNTS_VIEW");
        assertThatThrownBy(()->ledger.onboardAccount(reader,form(first.rows().getFirst().account().id(),"110000","Unauthorized"),true))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
    @Test void concurrentFirstVisitsAndDirectParentPickerProvisionEachDefaultOnce() throws Exception {
        var reader=emptyChartReader();var start=new CountDownLatch(1);
        try(var executor=Executors.newFixedThreadPool(2)) {
            var chart=executor.submit(()->{start.await();ledger.provisionChartDefaults(reader);return ledger.chart(reader,new AccountFilter("","","",""),0);});
            var parents=executor.submit(()->{start.await();ledger.provisionChartDefaults(reader);return ledger.chartParents(reader,true,"",0);});
            start.countDown();assertThat(chart.get(15,TimeUnit.SECONDS).rows()).hasSize(5);assertThat(parents.get(15,TimeUnit.SECONDS).rows()).hasSize(9);
        }
        assertThat(books.accounts(institution,0,20)).hasSize(10);
    }
    @Test void defaultProvisioningPreservesExistingMetadataAndRejectsConflictingCodes() {
        var reader=emptyChartReader();UUID existing=UUID.randomUUID();
        books.createAccount(institution,existing,new AccountCommand("100000","Institution assets","ASSET","DEBIT","HEADING","OTHER",null,"Mali",null),reader.getMemberId(),now);
        UUID current=UUID.randomUUID(),customBank=UUID.randomUUID();
        books.createAccount(institution,current,new AccountCommand("110000","Current assets","ASSET","DEBIT","HEADING","OTHER",existing),reader.getMemberId(),now);
        books.createAccount(institution,customBank,new AccountCommand("111000","Existing bank group","ASSET","DEBIT","HEADING","OTHER",current),reader.getMemberId(),now);
        ledger.provisionChartDefaults(reader);
        assertThat(books.accountCode(institution,"111000")).get().satisfies(a->{assertThat(a.id()).isEqualTo(customBank);assertThat(a.name()).isEqualTo("Existing bank group");});
        assertThat(ledger.chartParents(reader,true,"",0).rows()).hasSize(9);
        assertThat(books.accountCode(institution,"100000").orElseThrow().name()).isEqualTo("Institution assets");
        var conflicting=emptyChartReader();
        books.createAccount(institution,UUID.randomUUID(),new AccountCommand("100000","Conflicting account","ASSET","DEBIT","POSTING","OTHER",null,null,null),conflicting.getMemberId(),now);
        assertThatThrownBy(()->ledger.provisionChartDefaults(conflicting)).hasMessage("accounting.error.mainGroupConflict");
        assertThat(books.accounts(institution,0,10)).hasSize(1);
        var noView=operator("B1",Set.of(UserClaim.ACCOUNTANT_QUEUE_VIEW));
        assertThatThrownBy(()->ledger.provisionChartDefaults(noView)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThat(books.accounts(institution,0,10)).hasSize(1);
    }
    @Test void loanPurposesUsePostingAccountsAndNewControlClassificationsAreRejected(){
        var command=form(family,"111099","Loan principal");command.setPurpose("LOAN_PRINCIPAL");command.setKind("CONTROL");
        assertThatThrownBy(()->ledger.onboardAccount(maker,command,false)).hasMessage("accounting.error.accountClassification");
        command.setKind("POSTING");UUID account=ledger.onboardAccount(maker,command,false);
        assertThat(books.account(institution,account).orElseThrow().kind()).isEqualTo("POSTING");
        assertThat(jdbc.queryForObject("select gl_account_requires_loan_source(?)",Boolean.class,account)).isTrue();
    }
    @Test void reportingSettingsStayFrozenUntilIndependentApprovalAndRemainInHistory() {
        var policy=new PolicyForm();policy.setVersion(0);policy.setCreateAutomatic(true);policy.setUpdateAutomatic(false);policy.setDeactivateAutomatic(true);policy.setReactivateAutomatic(true);policy.setReason("Synthetic independent updates");ledger.configureAccountApproval(maker,policy);
        var current=ledger.accountCurrent(maker,family);var edit=GeneralLedgerService.metadataForm(current.proposed());edit.setCashSection("INVESTING");edit.setNote(6);edit.setNoteText("Synthetic note");edit.setReason("Classify group cash flows");
        UUID pending=ledger.proposeAccountVersion(maker,family,current.id(),"UPDATE",UUID.randomUUID(),edit,true);
        assertThat(books.account(institution,family).orElseThrow().reporting()).isNull();
        UUID posting=ledger.onboardAccount(maker,form(family,"111051","Reporting inheritance test"),false);
        var reports=new com.sacco.mvp.accounting.statements.repository.StatementRepository(jdbc);
        var period=new com.sacco.mvp.accounting.statements.dto.StatementModels.Parameters(now.toLocalDate().withDayOfMonth(1),now.toLocalDate(),false);
        UUID run=UUID.randomUUID();reports.create(run,maker,period,now,UUID.randomUUID());
        assertThat(reports.balances(run,institution,period)).filteredOn(b->b.id().equals(posting)).singleElement().satisfies(b->assertThat(b.mapping().cashSection()).isEqualTo("UNCLASSIFIED"));
        var reviewer=operator("B1",EnumSet.allOf(UserClaim.class));var proposal=ledger.accountVersionDetails(reviewer,pending,0,0).version();
        ledger.accountVersionAction(reviewer,pending,proposal.revision(),"APPROVE","Reviewed synthetic classification");
        assertThat(books.account(institution,family).orElseThrow().reporting()).isEqualTo(new Reporting("INVESTING","",6,"Synthetic note",null));
        assertThat(reports.balances(run,institution,period)).filteredOn(b->b.id().equals(posting)).singleElement().satisfies(b->{assertThat(b.mapping().cashSection()).isEqualTo("INVESTING");assertThat(b.mapping().note()).isEqualTo(6);assertThat(b.mapping().groupId()).isEqualTo(family);});
        assertThat(ledger.accountVersionDetails(maker,current.id(),0,0).version().proposed().reporting()).isNull();
        assertThatThrownBy(()->jdbc.update("update gl_account_version set snapshot=jsonb_set(snapshot,'{reporting,cashSection}','\"OPERATING\"') where id=?",pending)).hasMessageContaining("immutable");
        var categoryChange=new EditForm();categoryChange.setName(proposal.proposed().name());
        categoryChange.setCashSection(Reporting.CASH_EQUIVALENTS);categoryChange.setReason("Classify the family as cash equivalents");
        UUID cashVersion=ledger.proposeAccountVersion(maker,family,pending,"UPDATE",UUID.randomUUID(),categoryChange,true);
        ledger.accountVersionAction(reviewer,cashVersion,version(cashVersion).revision(),"APPROVE","Reviewed cash-equivalent category");
        assertThat(reports.balances(run,institution,period)).filteredOn(b->b.id().equals(posting)).singleElement().satisfies(b->{
            assertThat(b.money()).isTrue();
            assertThat(b.mapping().cashSection()).isEqualTo(Reporting.CASH_EQUIVALENTS);
            assertThat(b.mapping().note()).isEqualTo(6);
            assertThat(b.mapping().noteText()).isEqualTo("Synthetic note");
        });
    }
    @Test void reportsUseOnlyApprovedIncomeTaxExpenseClassifications() {
        UUID root=books.accountCode(institution,"400000").orElseThrow().id();
        UUID expenses=ledger.onboardAccount(maker,form(root,"410000","Expenses"),true);
        UUID taxGroup=ledger.onboardAccount(maker,form(expenses,"411000","Tax and other expenses"),true);
        var bad=form(family,"111051","Bank account");bad.setIncomeTaxExpense(true);
        assertThatThrownBy(()->ledger.onboardAccount(maker,bad,false)).hasMessage("accounting.error.incomeTaxExpense");
        var badGroup=form(expenses,"412000","Tax group");badGroup.setIncomeTaxExpense(true);
        assertThatThrownBy(()->ledger.onboardAccount(maker,badGroup,true)).hasMessage("accounting.error.incomeTaxExpense");

        var create=form(taxGroup,"411001","Current income tax");create.setIncomeTaxExpense(true);
        UUID tax=ledger.onboardAccount(maker,create,false);
        UUID deferred=ledger.onboardAccount(maker,form(taxGroup,"411002","Deferred income tax"),false);
        ledger.configureAccountApproval(maker,policy(true,false,true,true));
        var base=ledger.accountCurrent(maker,deferred);
        var change=GeneralLedgerService.metadataForm(base.proposed());change.setIncomeTaxExpense(true);change.setReason("Deferred tax classification");
        UUID key=UUID.randomUUID();
        UUID pending=ledger.proposeAccountVersion(maker,deferred,base.id(),"UPDATE",key,change,true);
        assertThat(ledger.proposeAccountVersion(maker,deferred,base.id(),"UPDATE",key,change,true)).isEqualTo(pending);
        change.setIncomeTaxExpense(false);
        assertThatThrownBy(()->ledger.proposeAccountVersion(maker,deferred,base.id(),"UPDATE",key,change,true))
            .hasMessage("accounting.error.versionRetry");
        var reports=new com.sacco.mvp.accounting.statements.repository.StatementRepository(jdbc);
        var period=new com.sacco.mvp.accounting.statements.dto.StatementModels.Parameters(now.toLocalDate().withDayOfMonth(1),now.toLocalDate(),false);
        UUID run=UUID.randomUUID();reports.create(run,maker,period,now,UUID.randomUUID());
        assertThat(reports.balances(run,institution,period)).filteredOn(b->Boolean.TRUE.equals(b.mapping().incomeTaxExpense()))
            .extracting(com.sacco.mvp.accounting.statements.dto.StatementModels.Balance::id).containsExactly(tax);

        var reviewer=operator("B1",EnumSet.allOf(UserClaim.class));
        ledger.accountVersionAction(reviewer,pending,version(pending).revision(),"APPROVE","Reviewed tax account");
        assertThat(reports.balances(run,institution,period)).filteredOn(b->Boolean.TRUE.equals(b.mapping().incomeTaxExpense()))
            .extracting(com.sacco.mvp.accounting.statements.dto.StatementModels.Balance::id).containsExactly(tax,deferred);
        assertThat(version(base.id()).proposed().reporting()).isNull();

        change.setIncomeTaxExpense(false);change.setReason("Clear classification");
        UUID cleared=ledger.proposeAccountVersion(maker,deferred,pending,"UPDATE",UUID.randomUUID(),change,true);
        ledger.accountVersionAction(reviewer,cleared,version(cleared).revision(),"APPROVE","Reviewed removal");
        assertThat(ledger.accountCurrent(maker,deferred).proposed().reporting()).isNull();
        assertThat(version(pending).proposed().reporting().incomeTaxExpense()).isTrue();
    }
    @Test void defaultSectionsAreStableAndProtectedWithoutGrantingAccountCreation() {
        var reader=emptyChartReader();var admin=operator("B1",EnumSet.allOf(UserClaim.class));
        ledger.configureAccountApproval(admin,policy(false,true,true,true));
        ledger.provisionChartDefaults(reader);
        var cashBank=books.accountCode(institution,"111000").orElseThrow();
        assertThat(cashBank.name()).isEqualTo("Cash and Bank");
        assertThat(cashBank.parentId()).isEqualTo(books.accountCode(institution,"110000").orElseThrow().id());
        assertThat(books.currentVersion(institution,cashBank.id()).orElseThrow().state()).isEqualTo("BASELINE");
        assertThatThrownBy(()->ledger.deactivateAccount(admin,cashBank.id())).hasMessage("accounting.error.mainGroupProtected");
        assertThat(jdbc.queryForList("select section from gl_account_reporting_section where sacco_id=? order by section",String.class,institution)).containsExactly("CURRENT_ASSETS","CURRENT_LIABILITIES","NON_CURRENT_ASSETS","NON_CURRENT_LIABILITIES");
        assertThat(jdbc.queryForObject("select count(*) from gl_account where sacco_id=? and kind='POSTING'",Integer.class,institution)).isZero();
        assertThatThrownBy(()->jdbc.update("delete from gl_account_reporting_section where sacco_id=?",institution)).hasMessageContaining("append-only");
    }
    @BeforeEach void setup(){
        reset(audit,claims,directory,institutions);institution="COA-"+UUID.randomUUID();
        jdbc.update("insert into registered_saccos(sacco_id,sacco_name,active,created_at,updated_at) values(?,'Synthetic account version institution',true,now(),now())",institution);
        when(institutions.findActiveSacco(institution)).thenReturn(Optional.of(RegisteredSacco.builder().saccoId(institution).active(true).build()));
        when(institutions.findStation(eq(institution),anyString())).thenAnswer(i->Optional.of(SaccoStation.builder().saccoId(institution).stationId(i.getArgument(1)).active(true).accessStatus(SaccoAccessStatus.ACTIVE).build()));
        when(claims.effectiveClaims(any(),anyCollection(),anyBoolean())).thenReturn(EnumSet.allOf(UserClaim.class));maker=operator("B1",EnumSet.allOf(UserClaim.class));
        ledger.initializeChart(maker);family=books.accountCode(institution,"111000").orElseThrow().id();clearInvocations(audit);
    }
    AppUserPrincipal operator(String branch,Set<UserClaim> permissions){
        UUID id=UUID.randomUUID();String number="COA-"+id;
        jdbc.update("insert into sacco_stations(id,sacco_id,station_id,active,created_at,updated_at) values(?,?,?,true,now(),now()) on conflict(sacco_id,station_id) do nothing",UUID.randomUUID(),institution,branch);
        jdbc.update("insert into members(id,sacco_id,station_id,member_no,full_name,status,position,created_at,is_member,password_hash) values(?,?,?,?,?,'ACTIVE','ACCOUNTANT',now(),false,'test-only')",id,institution,branch,number,"Synthetic "+number);
        var m=Member.builder().id(id).memberNo(number).fullName("Synthetic "+number).saccoId(institution).stationId(branch).position(Position.ACCOUNTANT).status(MemberStatus.ACTIVE).staffAccessStatus(StaffAccessStatus.ACTIVE).build();
        when(directory.find(id)).thenReturn(Optional.of(m));return new AppUserPrincipal(m,permissions);
    }
    AccountOnboardingForm form(UUID parent,String code,String name){var f=new AccountOnboardingForm();f.setParentId(parent);f.setCode(code);f.setName(name);f.setNormalBalance("DEBIT");f.setReason("Documented account setup");return f;}
    Version version(UUID id){return books.version(institution,id).orElseThrow();}
    PolicyForm policy(boolean create,boolean update,boolean deactivate,boolean reactivate){var f=new PolicyForm();f.setVersion(books.accountPolicy(institution).version());f.setCreateAutomatic(create);f.setUpdateAutomatic(update);f.setDeactivateAutomatic(deactivate);f.setReactivateAutomatic(reactivate);f.setReason("Institution approved configuration");return f;}
    EditForm change(Account a,String name){var f=GeneralLedgerService.metadataForm(a);f.setName(name);f.setReason("Correct account description");return f;}
    LoanProductSetting product(){
        UUID id=UUID.randomUUID();jdbc.update("insert into loan_product_settings(id,sacco_id,loan_type,active,product_status,product_code,product_name,form_schema,guarantors_required,interest_rate,interest_method,repayment_frequency,min_repayment_months,max_repayment_months,created_at,updated_at) values(?,?,'DEVELOPMENT_LOAN',true,'ACTIVE',?,'Business growth','{}',0,0.24,'FLAT_RATE','MONTHLY',1,12,now(),now())",id,institution,"PRODUCT-"+id);
        return LoanProductSetting.builder().id(id).saccoId(institution).productName("Business growth").productCode("PRODUCT-"+id).build();
    }
    com.sacco.mvp.accounting.loans.service.LoanProductAccountService productAccounts(){return new com.sacco.mvp.accounting.loans.service.LoanProductAccountService(new com.sacco.mvp.accounting.loans.repository.LoanProductAccountRepository(jdbc),new ApplicationClock("Africa/Nairobi"),audit,ledger);}
    @Test void newProductsGenerateFourApprovedPostingAccountsWithoutGrantingChartPermissions(){
        var creator=operator("B1",Set.of(UserClaim.LOAN_PRODUCTS_CREATE));
        when(claims.effectiveClaims(eq(creator.getMemberId()),anyCollection(),anyBoolean())).thenReturn(Set.of(UserClaim.LOAN_PRODUCTS_CREATE));
        var product=product();var tx=new org.springframework.transaction.support.TransactionTemplate(manager);
        tx.executeWithoutResult(t->productAccounts().provision(product,creator.getMemberId()));
        assertThat(product.getPrincipalGlAccountId()).isNotNull();assertThat(product.getInterestGlAccountId()).isNotNull();
        assertThat(books.account(institution,product.getPrincipalGlAccountId()).orElseThrow()).satisfies(a->{assertThat(a.code()).isEqualTo("112001");assertThat(a.parentId()).isEqualTo(books.accountCode(institution,"112000").orElseThrow().id());assertThat(a.kind()).isEqualTo("POSTING");assertThat(a.type()).isEqualTo("ASSET");assertThat(a.name()).isEqualTo("Business growth - Principal");});
        assertThat(books.account(institution,product.getInterestGlAccountId()).orElseThrow()).satisfies(a->{assertThat(a.code()).isEqualTo("511001");assertThat(a.parentId()).isEqualTo(books.accountCode(institution,"511000").orElseThrow().id());assertThat(a.kind()).isEqualTo("POSTING");assertThat(a.type()).isEqualTo("INCOME");assertThat(a.name()).isEqualTo("Business growth - Interest");});
        tx.executeWithoutResult(t->productAccounts().provision(product,creator.getMemberId()));
        assertThat(jdbc.queryForObject("select count(*) from gl_account where sacco_id=? and kind='POSTING'",Integer.class,institution)).isEqualTo(4);
        assertThat(jdbc.queryForMap("select principal_gl_account_id,interest_gl_account_id from loan_product_settings where id=?",product.getId())).containsEntry("principal_gl_account_id",product.getPrincipalGlAccountId()).containsEntry("interest_gl_account_id",product.getInterestGlAccountId());
        assertThat(creator.getClaims()).containsExactly("LOAN_PRODUCTS_CREATE");
        var vouchers=new com.sacco.mvp.accounting.repository.VoucherRepository(jdbc);
        assertThat(vouchers.accounts(institution,"112001",0)).isEmpty();
        assertThat(vouchers.selectedAccounts(institution,List.of(product.getPrincipalGlAccountId(),product.getInterestGlAccountId()),false)).isEmpty();
    }
    @Test void independentlyApprovedProductAccountsLinkOnlyWhenBothAreEffective(){
        ledger.configureAccountApproval(maker,policy(false,true,true,true));var creator=operator("B1",Set.of(UserClaim.LOAN_PRODUCTS_CREATE));
        when(claims.effectiveClaims(eq(creator.getMemberId()),anyCollection(),anyBoolean())).thenReturn(Set.of(UserClaim.LOAN_PRODUCTS_CREATE));
        var product=product();var tx=new org.springframework.transaction.support.TransactionTemplate(manager);
        tx.executeWithoutResult(t->productAccounts().provision(product,creator.getMemberId()));
        var ids=jdbc.queryForMap("select principal_version_id,interest_version_id from loan_product_account_provision where product_id=?",product.getId());
        var principal=version((UUID)ids.get("principal_version_id"));var interest=version((UUID)ids.get("interest_version_id"));
        assertThat(principal.state()).isEqualTo("PENDING");assertThat(interest.state()).isEqualTo("PENDING");assertThat(product.getPrincipalGlAccountId()).isNull();
        assertThat(books.account(institution,principal.accountId())).isEmpty();
        assertThatThrownBy(()->ledger.accountVersionAction(creator,principal.id(),principal.revision(),"APPROVE","Self approval")).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        ledger.accountVersionAction(maker,principal.id(),principal.revision(),"APPROVE","Principal account reviewed");
        assertThat(jdbc.queryForObject("select principal_gl_account_id is null and interest_gl_account_id is null from loan_product_settings where id=?",Boolean.class,product.getId())).isTrue();
        ledger.accountVersionAction(maker,interest.id(),interest.revision(),"APPROVE","Interest account reviewed");
        assertThat(jdbc.queryForMap("select principal_gl_account_id,interest_gl_account_id from loan_product_settings where id=?",product.getId())).containsEntry("principal_gl_account_id",principal.accountId()).containsEntry("interest_gl_account_id",interest.accountId());
        assertThat(jdbc.queryForObject("select count(*) from audit_log where entity_id=? and action='LOAN_PRODUCT_GENERATED_ACCOUNTS_LINKED'",Integer.class,product.getId())).isEqualTo(1);
    }
    @Test void generatedAccountsRollbackWithTheProductCommandAndRejectForeignScope(){
        var product=product();var tx=new org.springframework.transaction.support.TransactionTemplate(manager);
        assertThatThrownBy(()->tx.executeWithoutResult(t->ledger.provisionLoanProductAccounts("FOREIGN",maker.getMemberId(),product.getId(),product.getDisplayName()))).hasMessage("accounting.error.account");
        assertThatThrownBy(()->tx.executeWithoutResult(t->{productAccounts().provision(product,maker.getMemberId());throw new IllegalStateException("Rollback whole command");})).hasMessage("Rollback whole command");
        assertThat(jdbc.queryForObject("select count(*) from loan_product_account_provision where product_id=?",Integer.class,product.getId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from gl_account where sacco_id=? and code in ('130000','112000','510000','511000','112001','511001')",Integer.class,institution)).isZero();
    }
    @Test void generatedNumbersReservePendingCodesAndRemainDistinctForConcurrentProducts() throws Exception {
        ledger.configureAccountApproval(maker,policy(false,true,true,true));
        var first=product();var second=product();var tx=new org.springframework.transaction.support.TransactionTemplate(manager);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var ready=new CountDownLatch(1);
            var one=pool.submit(()->{ready.await();tx.executeWithoutResult(t->productAccounts().provision(first,maker.getMemberId()));return true;});
            var two=pool.submit(()->{ready.await();tx.executeWithoutResult(t->productAccounts().provision(second,maker.getMemberId()));return true;});
            ready.countDown();assertThat(one.get(30,TimeUnit.SECONDS)).isTrue();assertThat(two.get(30,TimeUnit.SECONDS)).isTrue();
        }
        assertThat(jdbc.queryForList("select snapshot->>'code' from gl_account_version where sacco_id=? and state='PENDING' order by snapshot->>'code'",String.class,institution)).containsExactly("112001","112002","511001","511002","512001","512002","513001","513002");
        tx.executeWithoutResult(t->productAccounts().provision(first,maker.getMemberId()));
        assertThat(jdbc.queryForObject("select count(*) from loan_product_account_provision where sacco_id=?",Integer.class,institution)).isEqualTo(2);
    }
    @Test void generatedGroupsRejectIncompatibleChartSlotsWithoutLeavingPartialAccounts() {
        ledger.createAccount(maker,new AccountCommand("112000","Existing heading","ASSET","CREDIT","HEADING","OTHER",books.accountCode(institution,"110000").orElseThrow().id(),null,null));
        var product=product();var tx=new org.springframework.transaction.support.TransactionTemplate(manager);
        assertThatThrownBy(()->tx.executeWithoutResult(t->productAccounts().provision(product,maker.getMemberId()))).hasMessage("accounting.error.mainGroupConflict");
        assertThat(books.accountCode(institution,"512000")).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from loan_product_account_provision where product_id=?",Integer.class,product.getId())).isZero();
    }
    private ProductAccountVersions legacyProductAccounts(LoanProductSetting product) {
        String stem="LP-"+product.getId().toString().replace("-","").toUpperCase(Locale.ROOT);
        UUID principal=ledger.createAccount(maker,new AccountCommand(stem+"-P","Legacy principal","ASSET","DEBIT","POSTING","OTHER",books.accountCode(institution,"100000").orElseThrow().id(),null,null));
        UUID interest=ledger.createAccount(maker,new AccountCommand(stem+"-I","Legacy interest","INCOME","CREDIT","POSTING","INCOME",books.accountCode(institution,"500000").orElseThrow().id(),null,null));
        var pair=new ProductAccountVersions(books.generatedAccountVersion(institution,principal).orElseThrow(),books.generatedAccountVersion(institution,interest).orElseThrow());
        new org.springframework.transaction.support.TransactionTemplate(manager).executeWithoutResult(t->new com.sacco.mvp.accounting.loans.repository.LoanProductAccountRepository(jdbc).provision(institution,maker.getStationId(),product.getId(),maker.getMemberId(),pair,now));
        return pair;
    }
    private void correctLegacyNumbers() throws Exception {
        String sql=new org.springframework.core.io.ClassPathResource("db/migration/V150__generated_loan_account_coa_numbers.sql").getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        String baseline=new org.springframework.core.io.ClassPathResource("db/migration/V156__loan_product_current_assets_and_fee_income.sql").getContentAsString(java.nio.charset.StandardCharsets.UTF_8).split("CREATE OR REPLACE FUNCTION pg_temp.loan_number_group",2)[0];
        new org.springframework.transaction.support.TransactionTemplate(manager).executeWithoutResult(t->{jdbc.execute(sql);jdbc.execute(baseline);});
    }
    @Test void numberingMigrationKeepsAccountIdsOriginalApprovalsAndGuards() throws Exception {
        var product=product();var original=legacyProductAccounts(product);
        correctLegacyNumbers();
        for(var old:List.of(original.principal(),original.interest())) {
            var current=books.currentVersion(institution,old.accountId()).orElseThrow();
            assertThat(current.state()).isEqualTo("BASELINE");assertThat(current.reviewer()).isNull();assertThat(current.before()).isEqualTo(old.proposed());
            assertThat(current.proposed().code()).matches("(131|511)001");assertThat(version(old.id())).isEqualTo(old);
            assertThatThrownBy(()->jdbc.update("update gl_account set code='999999' where id=?",old.accountId())).hasStackTraceContaining("classification and hierarchy are immutable");
            assertThatThrownBy(()->jdbc.update("update gl_account_version set reason='Changed' where id=?",old.id())).hasStackTraceContaining("version evidence is immutable");
        }
        assertThat(jdbc.queryForMap("select principal_gl_account_id,interest_gl_account_id from loan_product_settings where id=?",product.getId())).containsEntry("principal_gl_account_id",original.principal().accountId()).containsEntry("interest_gl_account_id",original.interest().accountId());
        assertThat(jdbc.queryForObject("select count(*) from audit_log where sacco_id=? and action='LOAN_ACCOUNT_NUMBER_CORRECTED'",Integer.class,institution)).isEqualTo(2);
        var choices=new com.sacco.mvp.accounting.loans.repository.LoanProductAccountRepository(jdbc);
        assertThat(choices.selected(institution,original.principal().accountId()).orElseThrow().label()).startsWith("131001 - ");
        assertThat(choices.choices(institution,"131001",0,null)).extracting(c->c.id()).containsExactly(original.principal().accountId());
        correctLegacyNumbers();
        assertThat(jdbc.queryForObject("select count(*) from audit_log where sacco_id=? and action='LOAN_ACCOUNT_NUMBER_CORRECTED'",Integer.class,institution)).isEqualTo(2);
    }
    @Test void numberingMigrationRetainsPendingApprovalAndLinksAfterBothDecisions() throws Exception {
        ledger.configureAccountApproval(maker,policy(false,true,true,true));var product=product();var original=legacyProductAccounts(product);
        correctLegacyNumbers();var reviewer=operator("B2",EnumSet.allOf(UserClaim.class));
        for(var old:List.of(original.principal(),original.interest())) {
            var replacement=books.generatedAccountVersion(institution,old.accountId()).orElseThrow();
            assertThat(version(old.id()).state()).isEqualTo("WITHDRAWN");assertThat(version(old.id()).proposed()).isEqualTo(old.proposed());
            assertThat(replacement.state()).isEqualTo("PENDING");assertThat(replacement.reviewer()).isNull();assertThat(books.account(institution,old.accountId())).isEmpty();
            ledger.accountVersionAction(reviewer,replacement.id(),replacement.revision(),"APPROVE","Reviewed corrected COA number");
        }
        assertThat(jdbc.queryForMap("select principal_gl_account_id,interest_gl_account_id from loan_product_settings where id=?",product.getId())).containsEntry("principal_gl_account_id",original.principal().accountId()).containsEntry("interest_gl_account_id",original.interest().accountId());
    }
    @Test void numberingMigrationSupportsPartlyApprovedPairsAndRejectedRevisions() throws Exception {
        ledger.configureAccountApproval(maker,policy(false,true,true,true));var product=product();var original=legacyProductAccounts(product);var reviewer=operator("B2",EnumSet.allOf(UserClaim.class));
        ledger.accountVersionAction(reviewer,original.principal().id(),original.principal().revision(),"APPROVE","Principal reviewed");
        ledger.accountVersionAction(reviewer,original.interest().id(),original.interest().revision(),"REJECT","Interest name needs correction");
        correctLegacyNumbers();
        var id=ledger.reviseAccountVersion(maker,original.interest().id(),UUID.randomUUID(),change(original.interest().proposed(),"Corrected loan interest"),true);
        assertThat(version(id).proposed().code()).isEqualTo("511001");
        ledger.accountVersionAction(reviewer,id,version(id).revision(),"APPROVE","Interest reviewed");
        assertThat(jdbc.queryForObject("select principal_gl_account_id is not null and interest_gl_account_id is not null from loan_product_settings where id=?",Boolean.class,product.getId())).isTrue();
    }
    @Test void numberingMigrationRebasesPendingMetadataWithoutApprovingIt() throws Exception {
        var original=legacyProductAccounts(product());ledger.configureAccountApproval(maker,policy(true,false,true,true));
        var proposed=change(original.principal().proposed(),"Renamed loan principal");
        UUID pending=ledger.proposeAccountVersion(maker,original.principal().accountId(),original.principal().id(),"UPDATE",UUID.randomUUID(),proposed,true);
        var old=version(pending);correctLegacyNumbers();
        assertThat(version(pending).state()).isEqualTo("WITHDRAWN");assertThat(version(pending).proposed()).isEqualTo(old.proposed());
        UUID replacement=jdbc.queryForObject("select id from gl_account_version where sacco_id=? and account_id=? and state='PENDING'",UUID.class,institution,old.accountId());
        var next=version(replacement);assertThat(next.baseId()).isEqualTo(books.currentVersion(institution,old.accountId()).orElseThrow().id());
        assertThat(next.proposed().name()).isEqualTo("Renamed loan principal");assertThat(next.proposed().code()).isEqualTo("131001");assertThat(next.reviewer()).isNull();
        var reviewer=operator("B2",EnumSet.allOf(UserClaim.class));ledger.accountVersionAction(reviewer,replacement,next.revision(),"APPROVE","Metadata reviewed after numbering correction");
        assertThat(books.account(institution,old.accountId()).orElseThrow().name()).isEqualTo("Renamed loan principal");
    }
    @Test void completeCreationAutomaticallyApprovesOnceAndKeepsSystemEvidence(){
        var f=form(family,"111001","Office cash");UUID id=ledger.onboardVersion(maker,f,false,true);var v=version(id);
        assertThat(v.state()).isEqualTo("APPROVED");assertThat(v.mode()).isEqualTo("AUTOMATIC");assertThat(v.reviewer()).isNull();assertThat(v.policyVersion()).isZero();assertThat(books.account(institution,v.accountId())).isPresent();
        assertThat(ledger.onboardVersion(maker,f,false,true)).isEqualTo(id);
        assertThat(jdbc.queryForObject("select count(*) from gl_account_version_event where version_id=?",Integer.class,id)).isEqualTo(2);
        f.setName("Different payload");assertThatThrownBy(()->ledger.onboardVersion(maker,f,false,true)).hasMessage("accounting.error.versionRetry");
    }
    @Test void incompleteDraftNeverBecomesAnAccountAndCanBeCompletedWithoutSecondApproval(){
        var f=form(family,"111002","");f.setReason("");UUID id=ledger.onboardVersion(maker,f,false,false);var v=version(id);
        assertThat(v.state()).isEqualTo("DRAFT");assertThat(books.account(institution,v.accountId())).isEmpty();
        var edit=change(v.proposed(),"Completed cash account");edit.setRevision(v.revision());ledger.saveAccountVersion(maker,id,edit,true);
        assertThat(version(id).state()).isEqualTo("APPROVED");assertThat(books.account(institution,v.accountId())).isPresent();
    }
    @Test void independentCreationIsUnavailableUntilAnotherInstitutionReviewerApproves(){
        ledger.configureAccountApproval(maker,policy(false,false,false,false));UUID id=ledger.onboardVersion(maker,form(family,"111003","Pending cash"),false,true);var v=version(id);
        assertThat(v.state()).isEqualTo("PENDING");assertThat(books.account(institution,v.accountId())).isEmpty();
        assertThatThrownBy(()->ledger.accountVersionAction(maker,id,v.revision(),"APPROVE","Checked")).hasMessage("accounting.error.versionSelfApproval");
        var reviewer=operator("B2",EnumSet.allOf(UserClaim.class));ledger.accountVersionAction(reviewer,id,v.revision(),"APPROVE","Checked against institution chart");
        assertThat(version(id).reviewer()).isEqualTo(reviewer.getMemberId());assertThat(books.account(institution,v.accountId())).isPresent();
        ledger.accountVersionAction(reviewer,id,v.revision(),"APPROVE","Checked against institution chart");
        assertThat(jdbc.queryForObject("select count(*) from gl_account_version_event where version_id=? and action='APPROVE'",Integer.class,id)).isEqualTo(1);
    }
    @Test void centralAccountRulePinsTheInstitutionReviewerAtSubmission() {
        var reviewer=operator("B2",EnumSet.allOf(UserClaim.class));
        var replacement=operator("B1",EnumSet.allOf(UserClaim.class));
        for(var person:List.of(reviewer,replacement))
            for(var claim:List.of("ACCOUNTING_ACCOUNT_APPROVAL_APPROVE","ACCOUNTING_ACCOUNTS_VIEW","ACCOUNTING_ACCOUNT_APPROVAL_VIEW"))
                jdbc.update("insert into member_access_claims(member_id,claim_name) values(?,?)",person.getMemberId(),claim);
        var rules=new WorkflowSettingsRepository(jdbc,books,new FinancialYearRepository(jdbc));
        var settings=new WorkflowSettingsService(ledger,rules,null,null,null,null);
        var tx=new org.springframework.transaction.support.TransactionTemplate(manager);
        var original=settings.settings(maker,Operation.ACCOUNT_CREATE,null);
        tx.executeWithoutResult(status->settings.save(maker,new Update(Operation.ACCOUNT_CREATE,null,0,original.sourceRevision(),
            Mode.STAFF,reviewer.getMemberId(),null,"Institution account reviewer")));
        var version=ledger.onboardVersion(maker,form(family,"111054","Review account"),false,true);
        var saved=settings.settings(reviewer,Operation.ACCOUNT_CREATE,null);
        tx.executeWithoutResult(status->settings.save(maker,new Update(Operation.ACCOUNT_CREATE,null,saved.rule().revision(),saved.sourceRevision(),
            Mode.STAFF,replacement.getMemberId(),null,"Next reviewer")));
        int revision=version(version).revision();
        assertThatThrownBy(()->ledger.accountVersionAction(replacement,version,revision,"APPROVE","Late assignment"))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        ledger.accountVersionAction(reviewer,version,revision,"APPROVE","Verified");
        assertThat(version(version).state()).isEqualTo("APPROVED");
    }

    @Test void metadataReviewKeepsTheOldLiveVersionAndFreezesSubmittedContent(){
        UUID account=ledger.onboardAccount(maker,form(family,"111004","Old name"),false);var current=ledger.accountCurrent(maker,account);ledger.configureAccountApproval(maker,policy(true,false,true,true));
        UUID id=ledger.proposeAccountVersion(maker,account,current.id(),"UPDATE",UUID.randomUUID(),change(current.proposed(),"New name"),true);
        assertThat(books.account(institution,account).orElseThrow().name()).isEqualTo("Old name");
        assertThatThrownBy(()->jdbc.update("update gl_account_version set snapshot=jsonb_set(snapshot,'{name}','\"Tampered\"') where id=?",id)).hasStackTraceContaining("Submitted account versions are frozen");
        var reviewer=operator("B2",EnumSet.allOf(UserClaim.class));ledger.accountVersionAction(reviewer,id,version(id).revision(),"APPROVE","Verified");
        assertThat(books.account(institution,account).orElseThrow().name()).isEqualTo("New name");assertThat(version(current.id()).proposed().name()).isEqualTo("Old name");
        assertThatThrownBy(()->jdbc.update("update gl_account set name='Bypass' where id=?",account)).hasStackTraceContaining("approved matching version");
    }
    @Test void singleNameEditsPreserveStoredTranslationsAcrossDraftsAndRevisions(){
        var setup=form(family,"111051","Office cash");setup.setNameSw("Fedha za ofisi");UUID account=ledger.onboardAccount(maker,setup,false);var current=ledger.accountCurrent(maker,account);
        var edit=new EditForm();edit.setName("Branch cash");edit.setReason("Correct account name");
        UUID id=ledger.proposeAccountVersion(maker,account,current.id(),"UPDATE",UUID.randomUUID(),edit,false);
        assertThat(version(id).proposed().nameSw()).isEqualTo("Fedha za ofisi");
        edit.setRevision(version(id).revision());edit.setNameSw("Uneditable name");ledger.saveAccountVersion(maker,id,edit,true);
        assertThat(books.account(institution,account).orElseThrow().nameSw()).isEqualTo("Fedha za ofisi");
        current=ledger.accountCurrent(maker,account);edit.setName("Counter cash");
        UUID withdrawn=ledger.proposeAccountVersion(maker,account,current.id(),"UPDATE",UUID.randomUUID(),edit,false);
        ledger.accountVersionAction(maker,withdrawn,version(withdrawn).revision(),"WITHDRAW","Revise wording");
        edit.setNameSw("");edit.setName("Counter cash revised");UUID revised=ledger.reviseAccountVersion(maker,withdrawn,UUID.randomUUID(),edit,true);
        assertThat(version(revised).proposed().nameSw()).isEqualTo("Fedha za ofisi");
        assertThat(books.account(institution,account).orElseThrow().name()).isEqualTo("Counter cash revised");
        assertThat(books.account(institution,account).orElseThrow().nameSw()).isEqualTo("Fedha za ofisi");
    }
    @Test void rejectionAndWithdrawalPreserveEvidenceAndPermitANewNumberedVersion(){
        ledger.configureAccountApproval(maker,policy(false,true,true,true));UUID id=ledger.onboardVersion(maker,form(family,"111005","Rejected cash"),false,true);var reviewer=operator("B2",EnumSet.allOf(UserClaim.class));
        ledger.accountVersionAction(reviewer,id,version(id).revision(),"REJECT","Wrong wording");var old=version(id);
        UUID next=ledger.reviseAccountVersion(maker,id,UUID.randomUUID(),change(old.proposed(),"Correct wording"),true);
        assertThat(version(next).accountId()).isEqualTo(old.accountId());assertThat(version(next).number()).isEqualTo(2);assertThat(version(id).state()).isEqualTo("REJECTED");
        ledger.accountVersionAction(maker,next,version(next).revision(),"WITHDRAW","More changes needed");assertThat(version(next).state()).isEqualTo("WITHDRAWN");
        assertThatThrownBy(()->jdbc.update("delete from gl_account_version where id=?",id)).hasStackTraceContaining("immutable");
        assertThatThrownBy(()->jdbc.update("delete from gl_account_version_event where version_id=?",id)).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void policyChangesInvalidatePendingApprovalWithoutApplyingIt(){
        ledger.configureAccountApproval(maker,policy(false,true,true,true));UUID id=ledger.onboardVersion(maker,form(family,"111006","Pending"),false,true);
        ledger.configureAccountApproval(maker,policy(true,true,true,true));var reviewer=operator("B2",EnumSet.allOf(UserClaim.class));
        assertThatThrownBy(()->ledger.accountVersionAction(reviewer,id,version(id).revision(),"APPROVE","Verified")).hasMessage("accounting.error.versionPolicyChanged");
        assertThat(books.account(institution,version(id).accountId())).isEmpty();assertThat(version(id).policyVersion()).isEqualTo(1);
        assertThatThrownBy(()->jdbc.update("update gl_account_approval_policy set create_automatic=true where sacco_id=? and version=1",institution)).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void lifecycleApprovalsRecheckChildrenAndParentAvailability(){
        UUID currentAssets=books.accountCode(institution,"110000").orElseThrow().id();
        UUID customFamily=ledger.onboardAccount(maker,form(currentAssets,"112000","Other current assets"),true);
        UUID account=ledger.onboardAccount(maker,form(customFamily,"112007","Current asset"),false);var current=ledger.accountCurrent(maker,account);ledger.configureAccountApproval(maker,policy(true,true,false,false));
        UUID id=ledger.proposeAccountVersion(maker,account,current.id(),"DEACTIVATE",UUID.randomUUID(),change(current.proposed(),current.proposed().name()),true);assertThat(books.account(institution,account).orElseThrow().active()).isTrue();
        var reviewer=operator("B2",EnumSet.allOf(UserClaim.class));ledger.accountVersionAction(reviewer,id,version(id).revision(),"APPROVE","Close account");assertThat(books.account(institution,account).orElseThrow().active()).isFalse();
        ledger.configureAccountApproval(maker,policy(true,true,true,true));ledger.reactivateAccount(maker,account);assertThat(books.account(institution,account).orElseThrow().active()).isTrue();
        assertThatThrownBy(()->ledger.deactivateAccount(maker,customFamily)).hasMessage("accounting.error.activeChildren");
        UUID root=books.accountCode(institution,"100000").orElseThrow().id();assertThatThrownBy(()->ledger.deactivateAccount(maker,root)).hasMessage("accounting.error.mainGroupProtected");
    }
    @Test void staleBasesDraftRevisionsAndParallelOpenVersionsFail(){
        UUID account=ledger.onboardAccount(maker,form(family,"111008","Cash"),false);var current=ledger.accountCurrent(maker,account);var edit=change(current.proposed(),"New cash");
        UUID id=ledger.proposeAccountVersion(maker,account,current.id(),"UPDATE",UUID.randomUUID(),edit,false);
        assertThatThrownBy(()->ledger.saveAccountVersion(maker,id,edit,true)).hasMessage("accounting.error.versionStale");
        assertThatThrownBy(()->ledger.proposeAccountVersion(maker,account,current.id(),"UPDATE",UUID.randomUUID(),edit,true)).hasMessage("accounting.error.versionOpen");
        edit.setRevision(version(id).revision());ledger.saveAccountVersion(maker,id,edit,true);
        assertThatThrownBy(()->ledger.proposeAccountVersion(maker,account,current.id(),"UPDATE",UUID.randomUUID(),edit,true)).hasMessage("accounting.error.versionStale");
    }
    @Test void auditFailureRollsBackApprovalAccountAndVersionEvents(){
        var f=form(family,"111009","Cash");doThrow(new IllegalStateException("Audit unavailable")).when(audit).log(anyString(),any(),anyString(),any(),any(),any());
        assertThatThrownBy(()->ledger.onboardVersion(maker,f,false,true)).hasMessage("Audit unavailable");
        assertThat(books.accountCode(institution,"111009")).isEmpty();assertThat(books.versionRequest(institution,f.getRequestKey())).isEmpty();
    }
    @Test void failedApprovalAuditRestoresPendingStateAndKeepsTheAccountUnavailable(){
        ledger.configureAccountApproval(maker,policy(false,true,true,true));UUID id=ledger.onboardVersion(maker,form(family,"111013","Pending cash"),false,true);var pending=version(id);var reviewer=operator("B2",EnumSet.allOf(UserClaim.class));
        doThrow(new IllegalStateException("Approval audit unavailable")).when(audit).log(eq("ACCOUNT"),eq(pending.accountId()),eq("ACCOUNT_VERSION_APPROVE"),any(),any(),any());
        assertThatThrownBy(()->ledger.accountVersionAction(reviewer,id,pending.revision(),"APPROVE","Verified")).hasMessage("Approval audit unavailable");
        assertThat(version(id).state()).isEqualTo("PENDING");assertThat(books.account(institution,pending.accountId())).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from gl_account_version_event where version_id=? and action='APPROVE'",Integer.class,id)).isZero();
    }
    @Test void explicitInstitutionReviewDoesNotCrossTenantBoundariesAndIsNotSeeded(){
        UUID id=ledger.onboardVersion(maker,form(family,"111014","Private draft"),false,false);String original=institution;institution="COA-OTHER-"+UUID.randomUUID();
        jdbc.update("insert into registered_saccos(sacco_id,sacco_name,active,created_at,updated_at) values(?,'Other synthetic institution',true,now(),now())",institution);
        when(institutions.findActiveSacco(institution)).thenReturn(Optional.of(RegisteredSacco.builder().saccoId(institution).active(true).build()));when(institutions.findStation(eq(institution),anyString())).thenAnswer(i->Optional.of(SaccoStation.builder().saccoId(i.getArgument(0)).stationId(i.getArgument(1)).active(true).accessStatus(SaccoAccessStatus.ACTIVE).build()));
        var other=operator("B1",EnumSet.allOf(UserClaim.class));institution=original;
        assertThatThrownBy(()->ledger.accountVersionDetails(other,id,0,0)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThat(UserClaim.defaultClaims(List.of(Position.ACCOUNTANT),false)).doesNotContain(UserClaim.ACCOUNTING_ACCOUNT_APPROVAL_VIEW,UserClaim.ACCOUNTING_ACCOUNT_APPROVAL_APPROVE,UserClaim.ACCOUNTING_ACCOUNT_APPROVAL_REJECT,UserClaim.ACCOUNTING_ACCOUNT_RULES_VIEW,UserClaim.ACCOUNTING_ACCOUNT_RULES_CONFIGURE);
    }
    @Test void currentClaimsInstitutionAndBranchOwnershipAreEnforced(){
        UUID id=ledger.onboardVersion(maker,form(family,"111010","Draft"),false,false);
        var reader=operator("B2",Set.of(UserClaim.ACCOUNTING_ACCOUNTS_VIEW,UserClaim.ACCOUNTING_ACCOUNT_APPROVAL_APPROVE));
        assertThatThrownBy(()->ledger.accountVersionDetails(reader,id,0,0)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThat(ledger.accountVersionRegister(reader,"","","created","desc",0,30).rows()).isEmpty();
        when(claims.effectiveClaims(eq(maker.getMemberId()),anyCollection(),anyBoolean())).thenReturn(Set.of(UserClaim.ACCOUNTING_ACCOUNTS_VIEW));
        assertThatThrownBy(()->ledger.configureAccountApproval(maker,policy(true,true,true,true))).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThatThrownBy(()->ledger.accountVersionDetails(maker,UUID.randomUUID(),0,0)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
    @Test void concurrentCreationRetriesUseOneVersionAndOneLiveAccount()throws Exception{
        var f=form(family,"111011","Concurrent cash");var pool=Executors.newFixedThreadPool(2);
        try{var first=pool.submit(()->ledger.onboardVersion(maker,f,false,true));var second=pool.submit(()->ledger.onboardVersion(maker,f,false,true));assertThat(first.get(30,TimeUnit.SECONDS)).isEqualTo(second.get(30,TimeUnit.SECONDS));}finally{pool.shutdownNow();}
        assertThat(jdbc.queryForObject("select count(*) from gl_account where sacco_id=? and code='111011'",Integer.class,institution)).isEqualTo(1);
    }
    @Test void concurrentReviewDecisionsApplyOnlyOnce()throws Exception{
        ledger.configureAccountApproval(maker,policy(false,true,true,true));UUID id=ledger.onboardVersion(maker,form(family,"111012","Concurrent review"),false,true);int revision=version(id).revision();
        var one=operator("B2",EnumSet.allOf(UserClaim.class));var two=operator("B3",EnumSet.allOf(UserClaim.class));var pool=Executors.newFixedThreadPool(2);
        try{var tasks=List.of(pool.submit(()->{try{ledger.accountVersionAction(one,id,revision,"APPROVE","Checked");return true;}catch(IllegalArgumentException e){return false;}}),pool.submit(()->{try{ledger.accountVersionAction(two,id,revision,"APPROVE","Checked");return true;}catch(IllegalArgumentException e){return false;}}));assertThat(List.of(tasks.get(0).get(30,TimeUnit.SECONDS),tasks.get(1).get(30,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);}finally{pool.shutdownNow();}
    }
    @Test void queuePaginationAndSortAreBoundedAndBadInputRejected(){
        for(int n=1;n<=31;n++)ledger.onboardVersion(maker,form(family,String.format("111%03d",n),"Cash "+n),false,false);
        assertThat(ledger.accountVersionRegister(maker,"DRAFT","","code","asc",0,30).rows()).hasSize(30);assertThat(ledger.accountVersionRegister(maker,"DRAFT","","code","asc",0,30).hasNext()).isTrue();
        assertThat(ledger.accountVersionRegister(maker,"DRAFT","","code","asc",1,30).rows()).hasSize(1);
        assertThatThrownBy(()->ledger.accountVersionRegister(maker,"","","code;drop table gl_account","asc",0,30)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->ledger.accountVersionRegister(maker,"","","code","asc",0,10000)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void newJournalLinesRetainTheApprovedAccountVersionAcrossRenames(){
        var cashForm=form(family,"111050","Original cash name");cashForm.setCashSection(Reporting.CASH_EQUIVALENTS);
        UUID account=ledger.onboardAccount(maker,cashForm,false);
        UUID capital=ledger.createAccount(maker,new AccountCommand("CAPITAL","Capital","EQUITY","CREDIT","POSTING","CAPITAL",null));
        var clock=mock(ApplicationClock.class);when(clock.now()).thenReturn(now);when(clock.today()).thenReturn(now.toLocalDate());
        var repo=new com.sacco.mvp.accounting.approval.repository.VoucherWorkflowRepository(jdbc,tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build());
        var raw=new VoucherService(new com.sacco.mvp.accounting.repository.VoucherRepository(jdbc),ledger,clock,audit,tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build(),new com.sacco.mvp.accounting.approval.service.VoucherApprovalGate(repo,ledger),new com.sacco.mvp.accounting.statements.service.EquityMovementService(new com.sacco.mvp.accounting.statements.repository.StatementSetupRepository(jdbc),ledger,audit,tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build()));
        var proxy=new ProxyFactory(raw);proxy.setProxyTargetClass(true);proxy.addAdvice(new TransactionInterceptor(manager,new AnnotationTransactionAttributeSource()));var vouchers=(VoucherService)proxy.getProxy();
        var f=new com.sacco.mvp.accounting.dto.VoucherDtos.Form();f.setEffectiveDate(now.toLocalDate());f.setParty("Synthetic counterparty");f.setReference("VERSION-"+UUID.randomUUID());f.setDescription("Synthetic journal");f.setEvidence("Verified synthetic test evidence");
        var row=f.getRows().getFirst();row.setDebitAccountId(account);row.setCreditAccountId(capital);row.setAmount(new java.math.BigDecimal("10.00"));row.setDescription("Synthetic entry");
        var posted=vouchers.post(maker,com.sacco.mvp.accounting.dto.VoucherDtos.Type.JOURNAL,f);var old=ledger.accountCurrent(maker,account);
        ledger.proposeAccountVersion(maker,account,old.id(),"UPDATE",UUID.randomUUID(),change(old.proposed(),"New cash name"),true);
        assertThat(jdbc.queryForObject("select v.snapshot->>'name' from gl_journal_line l join gl_account_version v on v.id=l.account_version_id where l.journal_id=? and l.account_id=?",String.class,posted.journalId(),account)).isEqualTo("Original cash name");
        assertThat(vouchers.view(maker,com.sacco.mvp.accounting.dto.VoucherDtos.Type.JOURNAL,posted.id()).transactions().getFirst().debit().name()).isEqualTo("Original cash name");
        assertThat(ledger.accountCurrent(maker,account).proposed().name()).isEqualTo("New cash name");
        var reports=new com.sacco.mvp.accounting.statements.repository.StatementRepository(jdbc);
        var period=new com.sacco.mvp.accounting.statements.dto.StatementModels.Parameters(now.toLocalDate().withDayOfMonth(1),now.toLocalDate(),false);
        UUID run=UUID.randomUUID();reports.create(run,maker,period,now,UUID.randomUUID());
        assertThat(reports.capture(run,maker,period,now)).isEqualTo(1);
        var balances=reports.balances(run,institution,period);
        assertThat(reports.cash(run,period,balances)).hasSize(2).allSatisfy(line->assertThat(line.journalId()).isEqualTo(posted.journalId()));
    }
    @Test void generatedFeeAccountsUseIncomeAndRequireTheirOwnIndependentApprovals() {
        ledger.configureAccountApproval(maker,policy(false,true,true,true));var product=product();
        var tx=new org.springframework.transaction.support.TransactionTemplate(manager);
        tx.executeWithoutResult(t->productAccounts().provision(product,maker.getMemberId()));
        var rows=jdbc.queryForList("select component,account_id,version_id from loan_product_fee_account_provision where product_id=? order by component",product.getId());
        assertThat(rows).hasSize(2);var reviewer=operator("B2",EnumSet.allOf(UserClaim.class));
        for(var row:rows){
            var proposal=version((UUID)row.get("version_id"));assertThat(proposal.state()).isEqualTo("PENDING");
            assertThat(books.account(institution,proposal.accountId())).isEmpty();
            assertThat(proposal.proposed().type()).isEqualTo("INCOME");assertThat(proposal.proposed().normalBalance()).isEqualTo("CREDIT");
            ledger.accountVersionAction(reviewer,proposal.id(),proposal.revision(),"APPROVE","Fee account reviewed");
            assertThat(books.account(institution,proposal.accountId())).isPresent();
            assertThat(new com.sacco.mvp.accounting.repository.VoucherRepository(jdbc).selectedAccounts(institution,List.of(proposal.accountId()),false)).isEmpty();
        }
        assertThat(jdbc.queryForObject("select count(*) from loan_charge_policy where product_id=?",Integer.class,product.getId())).isZero();
        assertThat(books.accountCode(institution,"512000").orElseThrow().parentId()).isEqualTo(books.accountCode(institution,"510000").orElseThrow().id());
    }
    @Test void generatedPrincipalInheritsCurrentAssetsAndFeeProvisioningRetriesDoNotDuplicate() {
        var product=product();var tx=new org.springframework.transaction.support.TransactionTemplate(manager);
        tx.executeWithoutResult(t->productAccounts().provision(product,maker.getMemberId()));
        var parent=books.account(institution,books.account(institution,product.getPrincipalGlAccountId()).orElseThrow().parentId()).orElseThrow();
        assertThat(parent.code()).isEqualTo("112000");assertThat(parent.parentId()).isEqualTo(books.accountCode(institution,"110000").orElseThrow().id());
        var fees=jdbc.queryForList("select * from loan_product_fee_account_provision where product_id=? order by component",product.getId());
        tx.executeWithoutResult(t->ledger.provisionLoanProductFeeAccounts(institution,maker.getMemberId(),product.getId(),"Renamed product"));
        assertThat(jdbc.queryForList("select * from loan_product_fee_account_provision where product_id=? order by component",product.getId())).isEqualTo(fees);
    }

}
