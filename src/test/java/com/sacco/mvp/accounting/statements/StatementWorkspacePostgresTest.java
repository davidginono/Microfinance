package com.sacco.mvp.accounting.statements;

import com.sacco.mvp.accounting.workflows.dto.WorkflowSettings.Operation;
import com.sacco.mvp.accounting.workflows.dto.WorkflowSettings.Mode;
import com.sacco.mvp.accounting.workflows.dto.WorkflowSettings.Update;
import com.sacco.mvp.accounting.workflows.repository.WorkflowSettingsRepository;
import com.sacco.mvp.accounting.workflows.service.WorkflowSettingsService;
import com.sacco.mvp.accounting.statements.dto.StatementModels.*;
import com.sacco.mvp.accounting.statements.repository.StatementRepository;
import com.sacco.mvp.accounting.statements.service.*;
import com.sacco.mvp.accounting.dto.OpeningBalanceDtos;
import com.sacco.mvp.accounting.dto.VoucherDtos;
import com.sacco.mvp.accounting.migration.repository.BranchMigrationRepository;
import com.sacco.mvp.accounting.migration.service.*;
import com.sacco.mvp.accounting.repository.VoucherRepository;
import com.sacco.mvp.accounting.service.*;
import com.sacco.mvp.domain.*;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.service.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import com.sacco.mvp.accounting.year.dto.FinancialYearModels.*;
import com.sacco.mvp.accounting.year.repository.FinancialYearRepository;
import com.sacco.mvp.accounting.year.service.FinancialYearService;
import com.sacco.mvp.accounting.approval.service.VoucherApprovalGate;
import com.sacco.mvp.accounting.approval.service.VoucherWorkflowService;
import com.sacco.mvp.accounting.approval.repository.VoucherWorkflowRepository;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="MICROFINANCE_STATEMENTS_TEST_URL",matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/microfinance_statement_workspace_test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StatementWorkspacePostgresTest {
    @org.junit.jupiter.api.io.TempDir java.nio.file.Path recoveryFiles;
    JdbcTemplate jdbc;DataSourceTransactionManager manager;StatementService statements;VoucherService vouchers;GeneralLedgerService guard;ApplicationClock clock;
    AppUserPrincipal actor;String institution,staffNumber;UUID bank,capital,investments,income;
    final LocalDate from=LocalDate.of(2026,1,1),through=LocalDate.of(2026,1,31);
    @BeforeAll void migrate(){var ds=new DriverManagerDataSource(System.getenv("MICROFINANCE_STATEMENTS_TEST_URL"),"microfinance_test","");Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();jdbc=new JdbcTemplate(ds);manager=new DataSourceTransactionManager(ds);}
    LocalDate postingDay=LocalDate.of(2026,1,10);
    @BeforeEach void setup(TestInfo test) {
        postingDay=LocalDate.of(test.getTags().contains("year-close")?2025:2026,1,10);
        fixture();
    }
    void fixture(){
        institution="STATEMENT-"+UUID.randomUUID();UUID staff=UUID.randomUUID();staffNumber="FS"+staff.toString().substring(0,8).toUpperCase(Locale.ROOT);
        jdbc.update("insert into registered_saccos(sacco_id,sacco_name,active,created_at,updated_at) values(?,'Statement demonstration institution',true,now(),now())",institution);
        jdbc.update("insert into sacco_stations(id,sacco_id,station_id,active,access_status,address_location,created_at,updated_at) values(?,?,'B1',true,'ACTIVE','Main branch',now(),now()),(?,?,'B2',true,'ACTIVE','Other branch',now(),now())",UUID.randomUUID(),institution,UUID.randomUUID(),institution);
        jdbc.update("insert into members(id,sacco_id,station_id,member_no,staff_no,full_name,status,position,staff_access_status,created_at,is_member,password_hash) values(?,?,'B1',?,?,'Statement accountant','ACTIVE','ACCOUNTANT','ACTIVE',now(),false,?)",staff,institution,staffNumber,staffNumber,new BCryptPasswordEncoder().encode("StatementWorkspace-LocalOnly-2026!"));
        jdbc.batchUpdate("insert into member_access_claims(member_id,claim_name) values(?,?) on conflict do nothing",Arrays.stream(UserClaim.values()).filter(UserClaim::isAvailable).map(c->new Object[]{staff,c.name()}).toList());
        actor=new AppUserPrincipal(Member.builder().id(staff).saccoId(institution).stationId("B1").memberNo(staffNumber).staffNo(staffNumber).fullName("Statement accountant").position(Position.ACCOUNTANT).status(MemberStatus.ACTIVE).staffAccessStatus(StaffAccessStatus.ACTIVE).build(),EnumSet.allOf(UserClaim.class));
        guard=mock(GeneralLedgerService.class);when(guard.actorClaims(any())).thenAnswer(call -> EnumSet.allOf(UserClaim.class));clock=mock(ApplicationClock.class);when(clock.today()).thenReturn(LocalDate.of(2026,10,15));when(clock.now()).thenReturn(OffsetDateTime.parse("2026-10-15T12:00:00+03:00"));
        var audit=mock(AuditService.class);var json=JsonMapper.builder().findAndAddModules().build();statements=proxy(new StatementService(new StatementRepository(jdbc),new com.sacco.mvp.accounting.statements.repository.StatementSetupRepository(jdbc),guard,json,clock,audit,manager,new ReportExportLimiter(4)));vouchers=proxy(new VoucherService(new VoucherRepository(jdbc),guard,clock,audit,json,new com.sacco.mvp.accounting.approval.service.VoucherApprovalGate(new com.sacco.mvp.accounting.approval.repository.VoucherWorkflowRepository(jdbc,json),guard),new com.sacco.mvp.accounting.statements.service.EquityMovementService(new com.sacco.mvp.accounting.statements.repository.StatementSetupRepository(jdbc),guard,audit,json)));
        UUID asset=group("100000","Assets","ASSET",null),equity=group("300000","Equity","EQUITY",null),revenue=group("500000","Income","INCOME",null);
        UUID current=group("110000","Current assets","ASSET",asset),noncurrent=group("120000","Non-current assets","ASSET",asset);
        jdbc.update("insert into gl_account_reporting_section values(?,?,'CURRENT_ASSETS'),(?,?,'NON_CURRENT_ASSETS')",current,institution,noncurrent,institution);
        group("111000","Bank","ASSET",current);group("121000","Investments","ASSET",noncurrent);
        group("311000","Owner capital","EQUITY",group("310000","Equity groups","EQUITY",equity));
        group("511000","Interest income","INCOME",group("510000","Operating income","INCOME",revenue));
        bank=account("111001","Bank","ASSET","BANK");capital=account("311001","Owner capital","EQUITY","CAPITAL");investments=account("121001","Investments","ASSET","OTHER");income=account("511001","Interest income","INCOME","INCOME");
        map(bank,"Bank","CURRENT_ASSETS","OPERATING",0);map(capital,"Owner capital","EQUITY","FINANCING",1);map(investments,"Investments","NON_CURRENT_ASSETS","INVESTING",3);map(income,"Interest income","INCOME","OPERATING",2);
        post(bank,capital,"1000.00","Capital funding");post(investments,bank,"100.00","Investments");post(bank,income,"416.67","Interest receipt");
    }
    @SuppressWarnings("unchecked") <T>T proxy(T service){var factory=new ProxyFactory(service);factory.setProxyTargetClass(true);factory.addAdvice(new TransactionInterceptor(manager,new AnnotationTransactionAttributeSource()));return (T)factory.getProxy();}
    @Test void clientExitBlocksNewCommitmentsAndRetainsTheDecisionChain() {
        UUID client=UUID.randomUUID(),application=UUID.randomUUID();
        jdbc.update("""
            insert into members(id,sacco_id,station_id,member_no,full_name,status,position,created_at,is_member,password_hash)
            values(?,?,'B1',?,'Exit fixture','ACTIVE','MEMBER',now(),true,'test')
            """,client,institution,client.toString());
        String draft="""
            insert into loan_applications(id,sacco_id,station_id,applicant_member_id,amount,status,loan_type,tenor_months,
                required_guarantors,version,form_data,policy_snapshot,created_at,updated_at,application_number)
            values(?,?,'B1',?,100,'DRAFT','CUSTOMIZED_LOAN',1,0,0,'{}','{}',now(),now(),?)
            """;
        jdbc.update(draft,application,institution,client,Math.abs(application.getMostSignificantBits()));
        var guards=mock(com.sacco.mvp.clients.onboarding.service.OnboardingService.class);
        var repository=new com.sacco.mvp.clients.exit.repository.ClientExitRepository(jdbc);
        var exits=proxy(new com.sacco.mvp.clients.exit.service.ClientExitService(repository,guards,guard));
        var settings=workflowSettings(new com.sacco.mvp.accounting.repository.GeneralLedgerRepository(jdbc),null);
        var reviewer=branchActor("B1");
        for(var claim:List.of("CLIENT_EXIT_CONFIRM","CLIENT_ONBOARDING_VIEW"))
            jdbc.update("insert into member_access_claims(member_id,claim_name) values(?,?)",reviewer.getMemberId(),claim);
        settings.save(actor,new Update(Operation.CLIENT_EXIT,null,0,0,Mode.STAFF,reviewer.getMemberId(),null,"Exit reviewer"));

        var request=new com.sacco.mvp.clients.exit.dto.ClientExitModels.Command(UUID.randomUUID(),null,
            com.sacco.mvp.clients.exit.dto.ClientExitModels.Action.REQUEST,"Client requested exit","Client letter");
        exits.change(actor,client,request);
        exits.change(actor,client,request);
        assertThat(exits.view(actor,client,0).blockers()).singleElement()
            .extracting(com.sacco.mvp.clients.exit.dto.ClientExitModels.Blocker::kind).isEqualTo("APPLICATION");
        var confirm=new com.sacco.mvp.clients.exit.dto.ClientExitModels.Command(UUID.randomUUID(),request.requestKey(),
            com.sacco.mvp.clients.exit.dto.ClientExitModels.Action.CONFIRM,"Checked all obligations","");
        assertThatThrownBy(()->exits.change(actor,client,confirm)).hasMessage("clientExit.error.blocked");
        UUID newLoan=UUID.randomUUID();
        assertThatThrownBy(()->jdbc.update(draft,newLoan,institution,client,Math.abs(newLoan.getMostSignificantBits())))
            .hasMessageContaining("clientExit.error.lending");
        jdbc.update("update loan_applications set status='REJECTED' where id=?",application);
        assertThat(exits.view(actor,client,0).canConfirm()).isFalse();
        assertThat(exits.view(reviewer,client,0).canConfirm()).isTrue();
        assertThatThrownBy(()->exits.change(actor,client,confirm)).isInstanceOf(AccessDeniedException.class);
        exits.change(reviewer,client,confirm);
        assertThat(exits.view(actor,client,0).state()).isEqualTo("CLOSED");
        assertThat(exits.view(actor,client,0).history()).hasSize(2);
        UUID restored=UUID.randomUUID();
        jdbc.update("""
            insert into client_exit_event(id,sacco_id,station_id,client_id,previous_id,action,reason,evidence)
            values(?,?,'B1',?,?,'RETURN_TO_EXIT','OBLIGATION_RESTORED',?)
            """,restored,institution,client,confirm.requestKey(),application.toString());
        assertThat(exits.view(actor,client,0).canConfirm()).isFalse();
        var recheck=new com.sacco.mvp.clients.exit.dto.ClientExitModels.Command(UUID.randomUUID(),restored,
            com.sacco.mvp.clients.exit.dto.ClientExitModels.Action.CONFIRM,"Rechecked the cleared obligation","");
        assertThatThrownBy(()->exits.change(actor,client,recheck)).isInstanceOf(AccessDeniedException.class);
        exits.change(reviewer,client,recheck);
        assertThat(jdbc.queryForObject("select status from members where id=?",String.class,client)).isEqualTo("ACTIVE");
        assertThatThrownBy(()->jdbc.update(draft,newLoan,institution,client,Math.abs(newLoan.getMostSignificantBits())))
            .hasMessageContaining("clientExit.error.lending");
    }
    @Test
    @EnabledIfEnvironmentVariable(named="MICROFINANCE_RECOVERY_TEST_TARGET",matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/postgres\\?sslmode=disable")
    void encryptedRecoveryPreservesOneInstitutionsLedgerArchivedEvidenceAndFiles() throws Exception {
        UUID migration=UUID.randomUUID();
        new BranchMigrationRepository(jdbc).issue(actor,migration,from.minusDays(1),"a".repeat(64));
        String other="OTHER-"+UUID.randomUUID(),source=System.getenv("MICROFINANCE_STATEMENTS_TEST_URL");
        String target=System.getenv("MICROFINANCE_RECOVERY_TEST_TARGET");
        var pg=java.nio.file.Path.of(System.getenv("MICROFINANCE_RECOVERY_TEST_PG_BIN"));
        var local=recoveryFiles.resolve("live");
        java.nio.file.Files.createDirectories(local.resolve("MEMBER"));
        byte[] body="synthetic institution file".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String checksum=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(body));
        java.nio.file.Files.write(local.resolve("MEMBER/source.pdf"),body);
        jdbc.update("""
            insert into stored_uploads(id,owner_type,owner_id,category,original_name,content_type,size_bytes,sha256,created_at,
                 updated_at,storage_backend,storage_key) values(?,'MEMBER',?,'TEST','source.pdf','application/pdf',?,?,now(),now(),'LOCAL_FILE','MEMBER/source.pdf')
            """,UUID.randomUUID(),actor.getMemberId().toString(),body.length,checksum);
        jdbc.update("insert into registered_saccos(sacco_id,sacco_name,active,created_at,updated_at) values(?,'Other institution',true,now(),now())",other);
        UUID format=UUID.randomUUID(),outsideActor=UUID.randomUUID();
        jdbc.update("""
            insert into members(id,sacco_id,member_no,full_name,status,position,created_at,is_member,password_hash)
            values(?,?,?,'Private actor from another institution','INACTIVE','ACCOUNTANT',now(),false,'unusable fixture')
            """,outsideActor,other,outsideActor.toString());
        new org.springframework.transaction.support.TransactionTemplate(manager).executeWithoutResult(tx->{
            // This fixture represents rows already present when the archive migration moved their tables.
            jdbc.execute("alter table accounting_archive.reconciliation_format disable trigger user");
            jdbc.update("insert into accounting_archive.reconciliation_format(id,sacco_id,name,version,maker_id,checker_id,evidence) values(?,?,'Synthetic bank format','TZS_CSV_V1',?,?,'Approved file')",
                format,institution,actor.getMemberId(),outsideActor);
            jdbc.execute("alter table accounting_archive.reconciliation_format enable trigger user");
        });
        String version=jdbc.queryForObject("select version from flyway_schema_history where success order by installed_rank desc limit 1",String.class);
        var templateDir=java.nio.file.Files.createDirectory(recoveryFiles.resolve("schema"));
        String targetId=new JdbcTemplate(new DriverManagerDataSource(target,"microfinance_test",""))
            .queryForObject("select system_identifier::text from pg_control_system()",String.class);
        var dump=new ProcessBuilder(pg.resolve(System.getProperty("os.name").startsWith("Windows")?"pg_dump.exe":"pg_dump").toString(),"-Fc",
            "--schema-only","--no-owner","--no-privileges","--dbname="+source.substring(5)+"?user=microfinance_test",
            "--file="+templateDir.resolve(version+".dump")).redirectErrorStream(true).start();
        assertThat(dump.waitFor()).as(new String(dump.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)).isZero();
        var config=new org.springframework.mock.env.MockEnvironment()
            .withProperty("app.uploads.files-root",local.toString())
            .withProperty("app.saccos.files-root",recoveryFiles.resolve("logo-source").toString())
            .withProperty("app.recovery.work-root",java.nio.file.Files.createDirectory(recoveryFiles.resolve("work")).toString())
            .withProperty("app.recovery.stores.disk.type","filesystem")
            .withProperty("app.recovery.stores.disk.root",recoveryFiles.resolve("archive").toString())
            .withProperty("app.recovery.write-store","disk").withProperty("app.recovery.write-key","a")
            .withProperty("app.recovery.keys.a",Base64.getEncoder().encodeToString(new byte[32]))
            .withProperty("app.recovery.source.url",source).withProperty("app.recovery.source.user","microfinance_test")
            .withProperty("app.recovery.target.url",target).withProperty("app.recovery.target.user","microfinance_test")
            .withProperty("app.recovery.target.system-id",targetId)
            .withProperty("app.recovery.schema-root",templateDir.toString())
            .withProperty("app.recovery.target.files-root",java.nio.file.Files.createDirectory(recoveryFiles.resolve("recovered")).toString())
            .withProperty("app.recovery.pg-restore",pg.resolve(System.getProperty("os.name").startsWith("Windows")?"pg_restore.exe":"pg_restore").toString());
        var settings=new com.sacco.mvp.platform.recovery.service.RecoverySettings(config);
        var repository=new com.sacco.mvp.platform.recovery.repository.RecoveryOperationRepository(jdbc);
        var service=new com.sacco.mvp.platform.recovery.service.InstitutionTransferService(settings,
            new com.sacco.mvp.platform.recovery.service.RecoveryArchiveStore(settings),
            new com.sacco.mvp.platform.recovery.repository.RecoveryInventory(),
            new com.sacco.mvp.platform.recovery.repository.RecoveryTransferRepository(),config,JsonMapper.builder().findAndAddModules().build());
        UUID backup=UUID.randomUUID(),restore=UUID.randomUUID(),platform=UUID.randomUUID();
        jdbc.update("""
            insert into members(id,member_no,full_name,status,position,staff_access_status,created_at,is_member,password_hash)
            values(?,?,'Recovery platform administrator','ACTIVE','ADMIN','ACTIVE',now(),false,'unusable fixture')
            """,platform,platform.toString());
        for (String claim:List.of("INSTITUTION_RECOVERY_VIEW","INSTITUTION_RECOVERY_BACKUP","INSTITUTION_RECOVERY_RESTORE")) {
            jdbc.update("insert into member_access_claims(member_id,claim_name) values(?,?)",platform,claim);
        }
        var worker=new com.sacco.mvp.platform.recovery.service.RecoveryWorker(repository,service);
        var type=com.sacco.mvp.platform.recovery.dto.RecoveryModels.Kind.BACKUP;
        repository.enqueue(institution,backup,type,platform,null,"");
        assertThat(worker.runNext()).isTrue();
        var recoveredFrom=repository.find(institution,backup);
        assertThat(recoveredFrom.result()).isEqualTo("CHECKSUM");
        var encrypted=recoveryFiles.resolve("archive").resolve(recoveredFrom.archive());
        assertThat(java.nio.file.Files.readString(encrypted,java.nio.charset.StandardCharsets.ISO_8859_1)).doesNotContain("synthetic institution file");
        var restoreType=com.sacco.mvp.platform.recovery.dto.RecoveryModels.Kind.RESTORE;
        repository.enqueue(institution,restore,restoreType,platform,backup,"Synthetic recovery");
        assertThat(worker.runNext()).isTrue();
        var restored=repository.find(institution,restore);
        assertThat(restored.result()).isEqualTo("VERIFIED");
        String reference=restored.recoveryReference();
        var result=new JdbcTemplate(new DriverManagerDataSource(target.replace("/postgres?","/"+reference+"?"),"microfinance_test",""));
        assertThat(result.queryForList("select sacco_id from registered_saccos",String.class)).containsExactly(institution);
        assertThat(result.queryForList("select id from branch_migration",UUID.class)).containsExactly(migration);
        assertThat(result.queryForObject("select count(*) from gl_journal where state='POSTED'",Integer.class)).isEqualTo(3);
        assertThat(result.queryForObject("select count(*) from accounting_archive.reconciliation_format where id=?",Integer.class,format)).isEqualTo(1);
        assertThat(result.queryForList("select distinct password_hash from members",String.class)).containsExactly("RECOVERY_DISABLED");
        assertThat(result.queryForObject("select full_name from members where id=? and sacco_id is null",String.class,outsideActor)).isEqualTo("Historical actor");
        assertThat(java.nio.file.Files.readAllBytes(recoveryFiles.resolve("recovered").resolve(reference).resolve("uploads/MEMBER/source.pdf"))).isEqualTo(body);
        byte[] corrupted=java.nio.file.Files.readAllBytes(encrypted);
        corrupted[corrupted.length/2]^=1;
        java.nio.file.Files.write(encrypted,corrupted);
        UUID corruptAttempt=UUID.randomUUID();
        repository.enqueue(institution,corruptAttempt,restoreType,platform,backup,"Verify tampering failure");
        assertThat(worker.runNext()).isTrue();
        assertThat(repository.find(institution,corruptAttempt).state()).isEqualTo("FAILED");
        java.nio.file.Files.delete(local.resolve("MEMBER/source.pdf"));
        UUID missingFileAttempt=UUID.randomUUID();
        repository.enqueue(institution,missingFileAttempt,type,platform,null,"");
        assertThat(worker.runNext()).isTrue();
        assertThat(repository.find(institution,missingFileAttempt).state()).isEqualTo("FAILED");
        UUID revokedAttempt=UUID.randomUUID();
        repository.enqueue(institution,revokedAttempt,type,platform,null,"");
        jdbc.update("delete from member_access_claims where member_id=? and claim_name='INSTITUTION_RECOVERY_BACKUP'",platform);
        assertThat(worker.runNext()).isTrue();
        assertThat(repository.find(institution,revokedAttempt).result()).isEqualTo("PERMISSION");
    }
    @Test @Tag("year-close") void financialYearRequiresFreshIndependentReviewAndFencesPosting() throws Exception {
        var repository=new FinancialYearRepository(jdbc);
        var years=yearService();
        var reviewerId=UUID.randomUUID();
        jdbc.update("""
            insert into members(id,sacco_id,station_id,member_no,full_name,status,position,staff_access_status,created_at,is_member,password_hash)
            values(?,?,'B1',?,'Close reviewer','ACTIVE','ACCOUNTANT','ACTIVE',now(),false,'test')
            """,reviewerId,institution,reviewerId.toString());
        var reviewer=new AppUserPrincipal(Member.builder().id(reviewerId).saccoId(institution).stationId("B1")
            .position(Position.ACCOUNTANT).status(MemberStatus.ACTIVE).staffAccessStatus(StaffAccessStatus.ACTIVE).build(),EnumSet.allOf(UserClaim.class));
        years.change(actor,2025,new com.sacco.mvp.accounting.year.dto.FinancialYearModels.Command(UUID.randomUUID(),null,
            com.sacco.mvp.accounting.year.dto.FinancialYearModels.Action.OPEN,"Approved close policy",capital));
        years.change(actor,2026,new com.sacco.mvp.accounting.year.dto.FinancialYearModels.Command(UUID.randomUUID(),null,
            com.sacco.mvp.accounting.year.dto.FinancialYearModels.Action.OPEN,"Next year",null));
        var prepare=new com.sacco.mvp.accounting.year.dto.FinancialYearModels.Command(UUID.randomUUID(),0,
            com.sacco.mvp.accounting.year.dto.FinancialYearModels.Action.PREPARE,"Reviewed at year end",null);
        assertThatThrownBy(()->years.change(actor,2025,prepare)).hasMessage("financialYear.error.blocked");
        var b2=branchActor("B2");
        var otherProof=new Evidence(UUID.randomUUID(),0,"B2",0,true,"Paper B2",null);
        assertThatThrownBy(()->years.evidence(actor,2025,otherProof)).isInstanceOf(AccessDeniedException.class);
        confirmBank(years,actor);
        years.evidence(b2,2025,otherProof);
        var transfer=years.plan(actor,2025);
        assertThat(transfer.profit()).isEqualByComparingTo("416.67");
        UUID key=UUID.randomUUID();
        years.transfer(actor,2025,0,key,transfer.fingerprint());
        years.transfer(actor,2025,0,key,transfer.fingerprint());
        assertThat(years.plan(actor,2025).lines()).isEmpty();
        years.change(actor,2025,prepare);
        years.change(actor,2025,prepare);
        var close=new com.sacco.mvp.accounting.year.dto.FinancialYearModels.Command(UUID.randomUUID(),1,
            com.sacco.mvp.accounting.year.dto.FinancialYearModels.Action.CLOSE,"Close approval",null);
        assertThatThrownBy(()->years.change(actor,2025,close)).hasMessage("financialYear.error.independent");
        post(bank,capital,"1.00","Posted after close review");
        assertThatThrownBy(()->years.change(reviewer,2025,close)).hasMessage("financialYear.error.blocked");
        confirmBank(years,actor);
        assertThatThrownBy(()->years.change(reviewer,2025,close)).hasMessage("financialYear.error.stale");
        var refreshed=new com.sacco.mvp.accounting.year.dto.FinancialYearModels.Command(UUID.randomUUID(),1,
            com.sacco.mvp.accounting.year.dto.FinancialYearModels.Action.PREPARE,"Updated review",null);
        years.change(actor,2025,refreshed);
        var finalClose=new com.sacco.mvp.accounting.year.dto.FinancialYearModels.Command(UUID.randomUUID(),2,
            com.sacco.mvp.accounting.year.dto.FinancialYearModels.Action.CLOSE,"Close approval",null);
        var pool=java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            new org.springframework.transaction.support.TransactionTemplate(manager).executeWithoutResult(status->{
                repository.lock(institution,2025);
                var attempted=new java.util.concurrent.CountDownLatch(1);
                var posting=pool.submit(()->{attempted.countDown();return post(bank,capital,"1.00","Concurrent backdated posting");});
                try {
                    assertThat(attempted.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                    years.change(reviewer,2025,finalClose);
                    assertThat(posting).isNotDone();
                } catch (InterruptedException interrupted) {throw new AssertionError(interrupted);}
            });
            assertThat(pool.submit(()->repository.year(institution,2025).state()).get(10,java.util.concurrent.TimeUnit.SECONDS)).isEqualTo("CLOSED");
        } finally {pool.shutdownNow();}
        years.change(reviewer,2025,finalClose);
        assertThatThrownBy(()->post(bank,capital,"1.00","After close")).isInstanceOf(VoucherDtos.Invalid.class);
        assertThat(years.reviewed(actor,2025,refreshed.key()).trial()).hasSize(4);
        assertThat(repository.trial(institution,2026)).anySatisfy(row->{
            if (!row.code().equals("111001")) throw new AssertionError("Bank account");
            assertThat(row.opening()).isEqualByComparingTo("1317.67");
            assertThat(row.debit()).isZero();
        });
        years.change(reviewer,2025,new com.sacco.mvp.accounting.year.dto.FinancialYearModels.Command(UUID.randomUUID(),3,
            com.sacco.mvp.accounting.year.dto.FinancialYearModels.Action.REOPEN,"Late audit correction",null));
        assertThat(repository.year(institution,2025).state()).isEqualTo("OPEN");
        assertThat(years.reviewed(actor,2025,refreshed.key()).trial()).hasSize(4);
    }
    private FinancialYearService yearService() {
        var json=JsonMapper.builder().findAndAddModules().build();
        var gate=new VoucherApprovalGate(new VoucherWorkflowRepository(jdbc,json),guard);
        return proxy(new FinancialYearService(new FinancialYearRepository(jdbc),guard,clock,json,vouchers,gate,
            new VoucherWorkflowService(new VoucherWorkflowRepository(jdbc,json),gate,vouchers,mock(AuditService.class),
                clock,mock(MemberDirectoryService.class),mock(UserClaimService.class)),statements));
    }

    private AppUserPrincipal branchActor(String branch) {
        UUID id=UUID.randomUUID();
        jdbc.update("""
            insert into members(id,sacco_id,station_id,member_no,full_name,status,position,staff_access_status,created_at,is_member,password_hash)
            values(?,?,?,?,'Branch accountant','ACTIVE','ACCOUNTANT','ACTIVE',now(),false,'test')
            """,id,institution,branch,id.toString());
        return new AppUserPrincipal(Member.builder().id(id).saccoId(institution).stationId(branch).status(MemberStatus.ACTIVE)
            .position(Position.ACCOUNTANT).staffAccessStatus(StaffAccessStatus.ACTIVE).build(),EnumSet.allOf(UserClaim.class));
    }

    private void confirmBank(FinancialYearService years,AppUserPrincipal staff) {
        var detail=years.details(staff,2025,0);
        var branch=detail.branches().stream().filter(b->b.id().equals(staff.getStationId())).findFirst().orElseThrow();
        byte[] scan=detail.year().bankPdfRequired()?"%PDF-1.4 paper fixture".getBytes(java.nio.charset.StandardCharsets.US_ASCII):null;
        var evidence=new Evidence(UUID.randomUUID(),detail.year().revision(),branch.id(),branch.bankPostings(),true,"Signed paper file",scan);
        years.evidence(staff,2025,evidence);
        years.evidence(staff,2025,evidence);
    }

    @Test @Tag("year-close") void directYearCloseRequiresConfiguredPermissionAndCarriesThePostedLossOnce() {
        var years=yearService();
        years.change(actor,2025,new Command(UUID.randomUUID(),null,Action.OPEN,"Policy",null));
        var config=new Command(UUID.randomUUID(),0,Action.CONFIGURE,"Direct close approved",capital,false,true);
        doThrow(new AccessDeniedException("Configure")).when(guard).requireActor(actor,"FINANCIAL_YEARS_CONFIGURE");
        assertThatThrownBy(()->years.change(actor,2025,config)).isInstanceOf(AccessDeniedException.class);
        doNothing().when(guard).requireActor(actor,"FINANCIAL_YEARS_CONFIGURE");
        years.change(actor,2025,config);
        years.change(actor,2025,config);
        years.change(actor,2026,new Command(UUID.randomUUID(),null,Action.OPEN,"Next year",null));
        assertThat(years.details(actor,2026,0).year().reviewRequired()).isFalse();
        var expenseRoot=group("600000","Expenses","EXPENSE",null);
        group("611000","Costs","EXPENSE",group("610000","Operating costs","EXPENSE",expenseRoot));
        UUID expense=account("611001","Rent","EXPENSE","OTHER");
        post(expense,bank,"500.00","Rent");
        assertThatThrownBy(()->years.evidence(actor,2025,new Evidence(UUID.randomUUID(),1,"B1",0,true,"Signed paper",null)))
            .hasMessage("financialYear.error.paperRequired");
        confirmBank(years,actor);
        confirmBank(years,branchActor("B2"));
        var plan=years.plan(actor,2025);
        assertThat(plan.profit()).isEqualByComparingTo("-83.33");
        var close=new Command(UUID.randomUUID(),1,Action.CLOSE,"Signed closing papers",null);
        assertThatThrownBy(()->years.change(actor,2025,close)).hasMessage("financialYear.error.blocked");
        years.transfer(actor,2025,1,UUID.randomUUID(),plan.fingerprint());
        assertThatThrownBy(()->years.change(actor,2025,new Command(UUID.randomUUID(),1,Action.PREPARE,"Review",null)))
            .hasMessage("financialYear.error.changed");
        years.change(actor,2025,close);
        years.change(actor,2025,close);
        var snapshot=years.carried(actor,2025);
        assertThat(snapshot.statementId()).isNotNull();
        assertThat(snapshot.trial()).filteredOn(row->row.type().equals("INCOME") || row.type().equals("EXPENSE"))
            .allSatisfy(row->assertThat(row.end()).isZero());
        assertThat(snapshot.trial()).filteredOn(row->row.code().equals("311001")).singleElement()
            .satisfies(row->assertThat(row.end()).isEqualByComparingTo("-916.67"));
        assertThat(jdbc.queryForObject("select count(*) from financial_year_event where sacco_id=? and action='PREPARE'",Integer.class,institution)).isZero();
    }

    @Test @Tag("year-close") void breakEvenAndExistingManualTransfersNeedNoDuplicatePosting() {
        var years=yearService();
        years.change(actor,2025,new Command(UUID.randomUUID(),null,Action.OPEN,"Policy",capital));
        var expenses=group("600000","Expenses","EXPENSE",null);
        group("611000","Costs","EXPENSE",group("610000","Operating costs","EXPENSE",expenses));
        var expense=account("611001","Rent","EXPENSE","OTHER");
        post(expense,bank,"416.67","Rent");
        var plan=years.plan(actor,2025);
        assertThat(plan.profit()).isZero();
        assertThat(plan.lines()).hasSize(2);
        years.transfer(actor,2025,0,UUID.randomUUID(),plan.fingerprint());
        assertThat(years.plan(actor,2025).lines()).isEmpty();

        post(bank,income,"415.00","Late receipt");
        var before=years.plan(actor,2025);
        var manual=post(income,capital,"415.00","Accountant closing journal");
        assertThat(years.details(actor,2025,0).branches().getFirst().earningsReady()).isFalse();
        var movements=new com.sacco.mvp.accounting.statements.service.EquityMovementService(
            new com.sacco.mvp.accounting.statements.repository.StatementSetupRepository(jdbc),guard,mock(AuditService.class),
            JsonMapper.builder().findAndAddModules().build());
        proxy(movements).classify(actor,manual.journalId(),0,
            com.sacco.mvp.accounting.statements.dto.StatementSetupModels.Category.EARNINGS_TRANSFER,"Closing journal");
        assertThatThrownBy(()->years.transfer(actor,2025,0,UUID.randomUUID(),before.fingerprint())).hasMessage("financialYear.error.transferStale");
        assertThat(years.plan(actor,2025).lines()).isEmpty();
        assertThat(years.details(actor,2025,0).branches().getFirst().earningsReady()).isTrue();
    }

    UUID group(String code,String name,String type,UUID parent) {UUID id=UUID.randomUUID();jdbc.update("insert into gl_account(id,sacco_id,code,name,type,normal_balance,kind,purpose,parent_id,maker_id,created_at) values(?,?,?,?,?,?,'HEADING','OTHER',?,?,now())",id,institution,code,name,type,Set.of("ASSET","EXPENSE").contains(type)?"DEBIT":"CREDIT",parent,actor.getMemberId());return id;}
    UUID account(String code,String name,String type,String purpose){UUID id=UUID.randomUUID();UUID parent=jdbc.queryForObject("select id from gl_account where sacco_id=? and code=?",UUID.class,institution,code.substring(0,3)+"000");jdbc.update("insert into gl_account(id,sacco_id,code,name,type,normal_balance,kind,purpose,parent_id,maker_id,created_at) values(?,?,?,?,?,?,'POSTING',?,?,?,now())",id,institution,code,name,type,Set.of("ASSET","EXPENSE").contains(type)?"DEBIT":"CREDIT",purpose,parent,actor.getMemberId());return id;}
    // Historical mappings remain read-only compatibility for cash-flow/notes; their line and section no longer govern reports.
    void map(UUID id,String line,String section,String cash,int note){jdbc.update("insert into statement_account_mapping(account_id,sacco_id,line_name,section,cash_section,equity_component,note_no,note_text,revision,updated_by,updated_at) values(?,?,?,?,?,'Owner capital',?,'Synthetic legacy note',?,?,now())",id,institution,line,section,cash,note,UUID.randomUUID(),actor.getMemberId());}
    VoucherDtos.Voucher post(UUID debit,UUID credit,String amount,String description){var f=new VoucherDtos.Form();f.setEffectiveDate(postingDay);f.setParty("Synthetic counterparty");f.setDescription(description);f.setReference(UUID.randomUUID().toString());f.setEvidence("Synthetic test evidence");var row=new VoucherDtos.RowForm();row.setDebitAccountId(debit);row.setCreditAccountId(credit);row.setAmount(new BigDecimal(amount));row.setDescription(description);f.setRows(List.of(row));return vouchers.post(actor,VoucherDtos.Type.JOURNAL,f);}
    @Test void directGeneralLedgerUsesTheScopedPostingAccountAndBranch(){
        var choices=statements.ledgerAccounts(actor,"111",0,null);
        assertThat(choices).containsExactly(new LedgerAccount(bank,"111001 — Bank"));
        UUID heading=jdbc.queryForObject("select parent_id from gl_account where id=?",UUID.class,bank);
        var outside=mock(AppUserPrincipal.class);
        when(outside.getSaccoId()).thenReturn("OTHER-"+institution);
        assertThat(statements.ledgerAccounts(outside,"",0,bank)).isEmpty();
        assertThatThrownBy(()->statements.generateLedger(outside,from,through,bank,UUID.randomUUID())).hasMessage("fs.error.selection");
        assertThatThrownBy(()->statements.generateLedger(actor,from,through,heading,UUID.randomUUID())).hasMessage("fs.error.selection");
        assertThat(jdbc.queryForObject("select count(*) from statement_run where sacco_id=?",Integer.class,institution)).isZero();

        UUID key=UUID.randomUUID(),run=statements.generateLedger(actor,from,through,bank,key);
        assertThat(statements.generateLedger(actor,from,through,bank,key)).isEqualTo(run);
        assertThat(run(run).institutionWide()).isFalse();
        assertThat(statements.activity(actor,run,bank,0)).hasSize(3);
        when(guard.actorClaims(actor)).thenReturn(EnumSet.complementOf(EnumSet.of(UserClaim.FINANCIAL_REPORTS_VIEW)));
        assertThatThrownBy(()->statements.ledgerAccounts(actor,"",0,null)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->statements.generateLedger(actor,from,through,bank,key)).isInstanceOf(AccessDeniedException.class);
    }
    @Test void allAccountsIncludeUnusedAccountsAndSearchFrozenActivityBeforePaging(){
        UUID unused=account("111002","Unused bank","ASSET","BANK");
        var voucher=post(bank,capital,"1.50","Voucher search fixture");
        var run=run(statements.generateLedger(actor,from,through,null,UUID.randomUUID()));
        assertThat(statements.ledgerRows(actor,run,null,0,"")).contains(new LedgerRow(unused,null));
        assertThat(statements.ledgerRows(actor,run,null,0,"Unused bank")).containsExactly(new LedgerRow(unused,null));
        var matches=statements.ledgerRows(actor,run,null,0,voucher.number());
        assertThat(matches).extracting(LedgerRow::accountId).containsExactly(bank,capital);
        assertThat(matches).allSatisfy(row->assertThat(row.activity().voucherNumber()).isEqualTo(voucher.number()));
        var reports=new com.sacco.mvp.accounting.reports.ManagementReportRepository(
            new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var params=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            from,through,run.snapshot().generatedAt(),bank,bank,null,"",0);
        var kind=com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.CASHBOOK;
        var complete=reports.read(actor,kind,params,false);
        var matching=reports.read(actor,kind,params,voucher.number().toLowerCase(Locale.ROOT));
        assertThat(matching.rows()).singleElement().satisfies(row->assertThat(row.get("reference")).isEqualTo(voucher.number()));
        assertThat(matching.totals()).isEqualTo(complete.totals());
        var after=post(bank,capital,"1.75","Posted after capture");
        assertThat(statements.ledgerRows(actor,run,null,0,after.number())).isEmpty();
    }
    private OpeningBalanceService openingService() {
        return proxy(new OpeningBalanceService(new com.sacco.mvp.accounting.repository.OpeningBalanceRepository(jdbc),
            new VoucherRepository(jdbc),guard,mock(AuditService.class),clock,JsonMapper.builder().findAndAddModules().build()));
    }

    private WorkflowSettingsService workflowSettings(com.sacco.mvp.accounting.repository.GeneralLedgerRepository books,OpeningBalanceService openings) {
        var rules=new WorkflowSettingsRepository(jdbc,books,new FinancialYearRepository(jdbc));
        doAnswer(call->{books.pinReviewer(call.getArgument(0),call.getArgument(1),call.getArgument(2),
            call.getArgument(3),call.getArgument(4));return null;}).when(guard).pinReviewer(any(),anyString(),any(),anyString(),any());
        doAnswer(call->books.reviewerAllowed(call.getArgument(0),call.getArgument(1),call.getArgument(2)))
            .when(guard).reviewerAllowed(any(),anyString(),any());
        doAnswer(call->{if(!books.reviewerAllowed(call.getArgument(0),call.getArgument(1),call.getArgument(2)))
            throw new AccessDeniedException("Assigned reviewer");return null;}).when(guard).requireReviewer(any(),anyString(),any());
        return proxy(new WorkflowSettingsService(guard,rules,openings,yearService(),null,null));
    }

    @Test @Tag("year-close") void yearCloseCanUseAnotherBranchReviewerAndTheNextYearInheritsTheRule() {
        var years=yearService();
        var settings=workflowSettings(new com.sacco.mvp.accounting.repository.GeneralLedgerRepository(jdbc),null);
        var reviewer=branchActor("B2");
        for(var claim:List.of("FINANCIAL_YEARS_CLOSE","FINANCIAL_YEARS_VIEW"))
            jdbc.update("insert into member_access_claims(member_id,claim_name) values(?,?)",reviewer.getMemberId(),claim);
        years.change(actor,2025,new Command(UUID.randomUUID(),null,Action.OPEN,"Opening year",capital));
        settings.save(actor,new Update(Operation.YEAR_CLOSE,2025,0,0,Mode.STAFF,reviewer.getMemberId(),null,"Closing reviewer"));
        years.change(actor,2026,new Command(UUID.randomUUID(),null,Action.OPEN,"Next year",null));
        assertThat(settings.settings(actor,Operation.YEAR_CLOSE,2026).rule().staff()).isEqualTo(reviewer.getMemberId());
        confirmBank(years,actor);
        confirmBank(years,reviewer);
        var revision=years.details(actor,2025,0).year().revision();
        years.transfer(actor,2025,revision,UUID.randomUUID(),years.plan(actor,2025).fingerprint());
        years.change(actor,2025,new Command(UUID.randomUUID(),revision,Action.PREPARE,"Balances checked",null));
        var pending=years.details(reviewer,2025,0);
        assertThat(pending.independentReviewer()).isTrue();
        var close=new Command(UUID.randomUUID(),pending.year().revision(),Action.CLOSE,"Approved",null);
        assertThatThrownBy(()->years.change(branchActor("B1"),2025,close)).isInstanceOf(AccessDeniedException.class);
        years.change(reviewer,2025,close);
        assertThat(years.details(actor,2025,0).year().state()).isEqualTo("CLOSED");
    }

    @Test void branchReviewRulesAreIndependentForEachAdjustmentAndForFeeRecovery() {
        var books=new com.sacco.mvp.accounting.repository.GeneralLedgerRepository(jdbc);
        var settings=workflowSettings(books,null);
        var reviewer=branchActor("B1");
        var otherBranch=branchActor("B2");
        for(var claim:List.of("LOAN_ADJUSTMENTS_APPROVE","LOAN_ADJUSTMENTS_VIEW","LOAN_FEE_RECOVERY_APPROVE","LOAN_RECORDING_VIEW"))
            jdbc.update("insert into member_access_claims(member_id,claim_name) values(?,?)",reviewer.getMemberId(),claim);
        for(var op:List.of(Operation.PROVISION,Operation.WRITE_OFF,Operation.WRITE_BACK,Operation.DISBURSEMENT_REVERSAL,Operation.FEE_RECOVERY)) {
            assertThatThrownBy(()->settings.save(actor,new Update(op,null,0,0,Mode.DIRECT,null,null,"No review")))
                .hasMessage("workflows.error.required");
            settings.save(actor,new Update(op,null,0,0,Mode.STAFF,reviewer.getMemberId(),null,"Review financial changes"));
            var request=UUID.randomUUID();
            books.pinReviewer(actor,op.name(),actor.getStationId(),"",request);
            assertThat(books.reviewerAllowed(reviewer,op.name(),request)).isTrue();
            assertThat(books.reviewerAllowed(otherBranch,op.name(),request)).isFalse();
            assertThat(settings.settings(otherBranch,op,null).rule().revision()).isZero();
        }
    }

    @Test void openingApproverIsFrozenAndDecisionsUseTheCurrentGroupAndBranch() {
        var books=new com.sacco.mvp.accounting.repository.GeneralLedgerRepository(jdbc);
        var openings=openingService();
        var settings=workflowSettings(books,openings);
        var named=branchActor("B1");var other=branchActor("B1");var outside=branchActor("B2");
        for(var person:List.of(named,other,outside)) {
            for(var claim:List.of("ACCOUNTING_OPENING_BALANCES_VIEW","ACCOUNTING_OPENING_BALANCES_APPROVE"))
                jdbc.update("insert into member_access_claims(member_id,claim_name) values(?,?)",person.getMemberId(),claim);
        }
        assertThatThrownBy(()->settings.save(actor,new Update(Operation.OPENING,null,0,0,Mode.STAFF,outside.getMemberId(),null,"Wrong branch")))
            .hasMessage("workflows.error.staff");
        settings.save(actor,new Update(Operation.OPENING,null,0,0,Mode.STAFF,named.getMemberId(),null,"Assigned accountant"));
        var form=new OpeningBalanceDtos.Form();form.setApprovalRequired(true);form.setDate(from.minusDays(1));
        form.setRows(openingRows("20000000"));
        assertThatThrownBy(()->openings.submit(named,form)).hasMessage("workflows.error.self");
        var id=openings.submit(actor,form);
        long revision=settings.settings(actor,Operation.OPENING,null).rule().revision();
        var next=new Update(Operation.OPENING,null,revision,0,Mode.GROUP,null,Position.FINANCE_MANAGER,"Finance review team");
        assertThatThrownBy(()->settings.save(actor,next)).hasMessage("workflows.error.emptyGroup");
        jdbc.update("insert into member_staff_roles(member_id,role_name) values(?,'FINANCE_MANAGER')",other.getMemberId());
        settings.save(actor,next);
        assertThatThrownBy(()->settings.save(actor,next)).hasMessage("workflows.error.stale");
        assertThat(openings.assignedReviewer(actor,id).staff()).isEqualTo(named.getMemberId());
        assertThatThrownBy(()->openings.review(other,id,true,"Wrong reviewer")).isInstanceOf(AccessDeniedException.class);
        openings.review(named,id,false,"Check supporting records");
        form.setRequestKey(UUID.randomUUID());var resubmitted=openings.submit(actor,form);
        assertThatThrownBy(()->openings.review(named,resubmitted,true,"Wrong group")).isInstanceOf(AccessDeniedException.class);
        assertThat(books.reviewerAllowed(other,"OPENING",resubmitted)).isTrue();
        jdbc.update("delete from member_staff_roles where member_id=?",other.getMemberId());
        assertThatThrownBy(()->openings.review(other,resubmitted,true,"Revoked group")).isInstanceOf(AccessDeniedException.class);
        jdbc.update("insert into member_staff_roles(member_id,role_name) values(?,'FINANCE_MANAGER')",other.getMemberId());
        openings.review(other,resubmitted,true,"Checked");
        assertThat(openings.proposal(actor,resubmitted).state()).isEqualTo("POSTED");
    }

    @Test void independentVerifiedOpeningIsCarriedOnceAndCorrectionsKeepEarlierSnapshots() {
        var openings=proxy(new OpeningBalanceService(
            new com.sacco.mvp.accounting.repository.OpeningBalanceRepository(jdbc),new VoucherRepository(jdbc),
            guard,mock(AuditService.class),clock,JsonMapper.builder().findAndAddModules().build()));
        UUID reviewerId=UUID.randomUUID();
        jdbc.update("""
            insert into members(id,sacco_id,station_id,member_no,staff_no,full_name,status,position,
                staff_access_status,created_at,is_member,password_hash)
            values(?,?,'B1',?,?,'Opening reviewer','ACTIVE','ACCOUNTANT','ACTIVE',now(),false,'test')
            """,reviewerId,institution,reviewerId.toString(),reviewerId.toString());
        var reviewer=new AppUserPrincipal(Member.builder().id(reviewerId).saccoId(institution)
            .stationId("B1").position(Position.ACCOUNTANT).status(MemberStatus.ACTIVE)
            .staffAccessStatus(StaffAccessStatus.ACTIVE).build(),EnumSet.allOf(UserClaim.class));
        openings.configureApproval(actor,true);
        var form=new OpeningBalanceDtos.Form();
        form.setApprovalRequired(true);
        form.setDate(from.minusDays(1));
        form.setDescription("Balances brought forward");
        form.setRows(openingRows("5000.00"));
        UUID id=openings.submit(actor,form);
        openings.configureApproval(actor,false);
        assertThat(openings.proposal(actor,id).approvalRequired()).isTrue();
        assertThat(openings.submit(actor,form)).isEqualTo(id);
        assertThatThrownBy(()->openings.review(actor,id,true,"Checked")).isInstanceOf(AccessDeniedException.class);
        assertThat(run(preview()).snapshot().openingCurrentVerified()).isFalse();
        openings.review(reviewer,id,true,"Checked the opening balances");
        openings.review(reviewer,id,true,"Checked the opening balances");
        UUID firstRun=preview();
        var frozen=run(firstRun).snapshot();
        assertThat(frozen.openingCurrentVerified()).isTrue();
        assertThat(frozen.openingPreviousVerified()).isFalse();
        assertThat(frozen.balances().stream().filter(b->b.id().equals(bank)).findFirst().orElseThrow().opening())
            .isEqualByComparingTo("5000");
        form.setRequestKey(UUID.randomUUID());
        form.setReplaces(id);
        form.setRows(openingRows("6000.00"));
        openings.configureApproval(actor,true);
        openings.review(reviewer,openings.submit(actor,form),true,"Verified correction");
        assertThat(jdbc.queryForObject("select count(*) from gl_journal where sacco_id=? and source_type='VERIFIED_OPENING_REVERSAL'",Integer.class,institution))
            .isEqualTo(1);
        assertThat(run(firstRun).snapshot()).isEqualTo(frozen);
        assertThat(run(preview()).snapshot().balances().stream()
            .filter(b->b.id().equals(bank)).findFirst().orElseThrow().opening()).isEqualByComparingTo("6000");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void migrationPublishesTheOpeningAndLinksEachReceiptOnce(boolean reviewGroup) throws Exception {
        UUID client=UUID.randomUUID(),product=UUID.randomUUID();
        jdbc.update("""
            insert into members(id,sacco_id,station_id,member_no,full_name,status,position,is_member,password_hash,created_at)
            values(?,?,'B1',?,'Asha','ACTIVE','MEMBER',true,'test-only',now())
            """,client,institution,client.toString());
        var principal=account("121002","Client principal","ASSET","LOAN_PRINCIPAL");
        jdbc.update("""
            insert into loan_product_settings(id,sacco_id,loan_type,active,product_status,product_code,product_name,form_schema,
              guarantors_required,interest_rate,interest_method,repayment_frequency,min_repayment_months,max_repayment_months,
              principal_gl_account_id,interest_gl_account_id,created_at,updated_at)
            values(?,?,'DEVELOPMENT_LOAN',true,'ACTIVE','BIZ','Business loan','{}',0,0,'FLAT_RATE','MONTHLY',1,24,?,?,now(),now())
            """,product,institution,principal,income);
        var json=JsonMapper.builder().findAndAddModules().build();
        var openings=proxy(new OpeningBalanceService(new com.sacco.mvp.accounting.repository.OpeningBalanceRepository(jdbc),
            new VoucherRepository(jdbc),guard,mock(AuditService.class),clock,json));
        var service=proxy(new BranchMigrationService(new BranchMigrationRepository(jdbc),new BranchMigrationReader(),guard,openings,clock,json));
        UUID groupId=UUID.randomUUID();
        if(reviewGroup){
            jdbc.update("""
                insert into lending_group(id,sacco_id,station_id,request_key,payload_hash,code,name,legal_form,identity_evidence,created_by,created_at)
                values(?,?,'B1',?,?,'GRP1','Umoja','INFORMAL','Test group agreement',?,now())
                """,groupId,institution,UUID.randomUUID(),"a".repeat(64),actor.getMemberId());
            openings.configureApproval(actor,true);
        }
        var cutoff=from.minusDays(1);
        var ticket=service.issue(actor,cutoff);
        var outsider=branchActor("B2");
        assertThatThrownBy(()->service.download(outsider,ticket.ticket())).isInstanceOf(AccessDeniedException.class);
        var catalog=ticket.catalog();
        String who=reviewGroup?catalog.groups().getFirst().label():catalog.clients().stream().filter(c->c.id().equals(client)).findFirst().orElseThrow().label();
        String bankName=catalog.accounts().stream().filter(a->a.choice().id().equals(bank)).findFirst().orElseThrow().choice().label();
        String expenseAccount=catalog.accounts().stream().filter(a->a.choice().id().equals(investments)).findFirst().orElseThrow().choice().label();
        String capitalAccount=catalog.accounts().stream().filter(a->a.choice().id().equals(capital)).findFirst().orElseThrow().choice().label();
        byte[] blank=new BranchMigrationWorkbook().write(catalog,cutoff,ticket.ticket(),false);
        byte[] submitted;
        try(var book=new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(blank));
            var out=new java.io.ByteArrayOutputStream()){
            var loans=book.getSheet("Loans");var row=loans.getRow(5);
            var input=row.getCell(2).getCellStyle();
            assertThat(input.getVerticalAlignment()).isEqualTo(org.apache.poi.ss.usermodel.VerticalAlignment.CENTER);
            assertThat(List.of(input.getBorderTop(),input.getBorderBottom(),input.getBorderLeft(),input.getBorderRight()))
                .containsOnly(org.apache.poi.ss.usermodel.BorderStyle.THIN);
            String ref=reviewGroup?"L-001":"0007";
            if(!reviewGroup){row.getCell(0).setBlank();row.getCell(0).setCellValue(ref);}
            row.getCell(reviewGroup?3:2).setCellValue(who);row.getCell(4).setCellValue(catalog.products().getFirst().choice().label());
            row.getCell(5).setCellValue(cutoff.minusMonths(1));row.getCell(7).setCellValue(120);row.getCell(8).setCellValue(0);
            row.getCell(9).setCellValue("Month");row.getCell(10).setCellValue("Flat");row.getCell(11).setCellValue("Monthly");
            row.getCell(12).setCellValue("Active");row.getCell(13).setCellValue("From disbursement");
            row.getCell(14).setCellValue(100);row.getCell(15).setCellValue(0);row.getCell(16).setCellValue(0);
            var due=book.getSheet("Instalments").getRow(5);due.getCell(0).setCellValue(ref);
            due.getCell(2).setCellValue(cutoff.plusDays(2));due.getCell(3).setCellValue(120);due.getCell(4).setCellValue(0);
            var vouchersSheet=book.getSheet("Transactions");
            for(int n:List.of(5,7)){
                var header=vouchersSheet.getRow(n);header.getCell(0).setCellValue("Voucher");
                header.getCell(1).setCellValue("Receipt");header.getCell(2).setCellValue(cutoff);
                header.getCell(3).setCellValue("Principal repayment");header.getCell(5).setCellValue(bankName);
                var line=vouchersSheet.getRow(n+1);line.getCell(0).setCellValue("Line");
                line.getCell(7).setCellValue("Loan allocation");line.getCell(9).setCellValue(ref);
                line.getCell(10).setCellValue(1);line.getCell(13).setCellValue(10);line.getCell(14).setCellValue(0);
            }
            var payment=vouchersSheet.getRow(9);
            payment.getCell(0).setCellValue("Voucher");
            payment.getCell(1).setCellValue("Payment");payment.getCell(2).setCellValue(cutoff);
            payment.getCell(3).setCellValue("Purchase");payment.getCell(5).setCellValue(bankName);
            var paymentLine=vouchersSheet.getRow(10);
            paymentLine.getCell(0).setCellValue("Line");
            paymentLine.getCell(7).setCellValue("Ordinary");paymentLine.getCell(8).setCellValue(expenseAccount);paymentLine.getCell(15).setCellValue(5);
            var journal=vouchersSheet.getRow(11);
            journal.getCell(0).setCellValue("Voucher");
            journal.getCell(1).setCellValue("Journal");journal.getCell(2).setCellValue(cutoff);journal.getCell(3).setCellValue("Capital contribution");
            for(int n:List.of(12,13)){
                var line=vouchersSheet.getRow(n);line.getCell(0).setCellValue("Line");
                line.getCell(7).setCellValue(n==12?"Debit":"Credit");
                line.getCell(8).setCellValue(n==12?expenseAccount:capitalAccount);line.getCell(15).setCellValue(5);
            }
            for(var opening:book.getSheet("Opening balances")){
                if(opening.getRowNum()<5)continue;
                switch(opening.getCell(0).getStringCellValue()){
                    case "121002"->opening.getCell(3).setCellValue(100);
                    case "311001"->opening.getCell(4).setCellValue(100);
                }
            }
            book.write(out);submitted=out.toByteArray();service.preview(actor,ticket.ticket(),0,submitted);
        }
        var preview=service.screen(actor,ticket.ticket());
        assertThat(preview.preview().vouchers()).hasSize(4);
        assertThat(preview.preview().possibleDuplicates()).containsExactlyInAnyOrder(6,8);
        assertThat(preview.preview().vouchers().stream().filter(v->v.type().equals("RECEIPT"))).allMatch(v->who.equals(v.partyName()));
        assertThatThrownBy(()->service.confirm(actor,ticket.ticket(),0,reviewGroup)).hasMessage("migration.changed");
        assertThat(preview.preview().loans().getFirst().instalments().getFirst().unpaidPrincipal()).isEqualByComparingTo("100");
        assertThat(jdbc.queryForObject("select count(*) from branch_migration_loan where batch=?",Integer.class,ticket.ticket())).isZero();
        assertThat(service.confirm(actor,ticket.ticket(),preview.revision(),reviewGroup)).isEqualTo(ticket.ticket());
        UUID accepted=ticket.ticket();
        if(reviewGroup){
            assertThat(openings.proposal(actor,ticket.ticket()).state()).isEqualTo("SUBMITTED");
            assertThat(jdbc.queryForObject("select count(*) from branch_migration_voucher where batch=?",Integer.class,ticket.ticket())).isZero();
            assertThatThrownBy(()->openings.review(actor,ticket.ticket(),true,"Checked")).isInstanceOf(AccessDeniedException.class);
            var reviewer=branchActor("B1");
            openings.review(reviewer,ticket.ticket(),false,"Recheck the two same-day receipts");
            accepted=service.revise(actor,ticket.ticket());
            assertThat(service.revise(actor,ticket.ticket())).isEqualTo(accepted);
            service.preview(actor,accepted,0,submitted);
            service.confirm(actor,accepted,1,true);
            openings.review(reviewer,accepted,true,"Verified group schedules and both receipts");
        }
        assertThat(service.confirm(actor,accepted,preview.revision(),reviewGroup)).isEqualTo(accepted);
        UUID loan=jdbc.queryForObject("select id from branch_migration_loan where batch=?",UUID.class,accepted);
        assertThat(jdbc.queryForObject("select principal-principal_paid from loan_ledgers where loan_application_id=?",BigDecimal.class,loan)).isEqualByComparingTo("100");
        assertThat(jdbc.queryForList("select number from branch_migration_document where batch=?",String.class,accepted)).hasSize(4).doesNotHaveDuplicates();
        var filter=new VoucherDtos.Filter("",null,null,"IMPORTED","newest",0);
        for(var type:List.of(VoucherDtos.Type.PAYMENT,VoucherDtos.Type.JOURNAL)){
            var header=vouchers.list(actor,type,filter).rows().getFirst();
            var document=vouchers.export(actor,type,header.id());
            assertThat(document.total()).isEqualByComparingTo("5");
            assertThat(document.transactions().stream().flatMap(t->t.postings().stream()).map(VoucherDtos.Entry::side)).containsExactlyInAnyOrder("DEBIT","CREDIT");
        }
        var receipts=vouchers.list(actor,VoucherDtos.Type.RECEIPT,filter).rows();
        assertThat(receipts).hasSize(2);
        for(var receipt:receipts){
            var detail=vouchers.view(actor,VoucherDtos.Type.RECEIPT,receipt.id());
            assertThat(detail.status()).isEqualTo("IMPORTED");assertThat(detail.transactions()).hasSize(1);
            assertThat(detail.total()).isEqualByComparingTo("10");assertThat(detail.journalId()).isNull();
        }
        var history=new com.sacco.mvp.accounting.loans.repository.LoanRecordingRepository(jdbc);
        var movements=history.statementPosts(actor,loan,25,0,true,true,null);
        assertThat(movements).hasSize(2);
        assertThat(movements).extracting(m->m.receiptId()).containsExactlyInAnyOrderElementsOf(receipts.stream().map(r->r.id()).toList());
        assertThat(history.statementPosts(actor,loan,25,0,false,true,null)).allMatch(m->m.receiptId()==null);
        if(reviewGroup)assertThat(history.statementPosts(actor,loan,25,0,true,false,null)).allMatch(m->m.receiptId()==null);
        for(var movement:movements)assertThat(history.receiptForPosting(actor,movement.posting().id()))
            .hasValueSatisfying(receiptId->assertThat(receipts).anyMatch(receipt->receipt.id().equals(receiptId)));
        var statementTerms=history.statementTerms(actor,reviewGroup?
            jdbc.queryForObject("select borrower_party_id from loan_applications where id=?",UUID.class,loan):client,loan).getFirst();
        assertThat(statementTerms.migration().principal()).isEqualByComparingTo("100");
        assertThat(jdbc.queryForList("select remaining_principal from branch_migration_receipt where loan_id=? order by remaining_principal",BigDecimal.class,loan))
            .usingElementComparator(BigDecimal::compareTo).containsExactly(new BigDecimal("100"),new BigDecimal("110"));
    }

    @Test void openingPostsDirectlyWithoutDescriptionOrUploadAndRetainsItsMode() {
        var openings=proxy(new OpeningBalanceService(
            new com.sacco.mvp.accounting.repository.OpeningBalanceRepository(jdbc),new VoucherRepository(jdbc),
            guard,mock(AuditService.class),clock,JsonMapper.builder().findAndAddModules().build()));
        var form=new OpeningBalanceDtos.Form();
        form.setDate(from.minusDays(1));
        form.setRows(openingRows("5000.00"));
        assertThat(openings.approvalRequired(actor)).isFalse();
        form.setApprovalRequired(true);
        assertThatThrownBy(()->openings.submit(actor,form)).hasMessage("openings.error.approvalChanged");
        form.setApprovalRequired(false);
        UUID id=openings.submit(actor,form);
        assertThat(openings.proposal(actor,id)).satisfies(request->{
            assertThat(request.state()).isEqualTo("POSTED");
            assertThat(request.approvalRequired()).isFalse();
            assertThat(request.reviewer()).isNull();
            assertThat(request.journal()).isNotNull();
            assertThat(request.reference()).isNull();
            assertThat(request.hasEvidence()).isFalse();
        });
        assertThat(openings.evidence(actor,id)).isEmpty();
        assertThat(run(preview()).snapshot().openingCurrentVerified()).isTrue();
        form.setRequestKey(UUID.randomUUID());
        form.setReplaces(id);
        form.setCorrectionReason("Corrected opening balance");
        form.setRows(openingRows("6000.00"));
        UUID corrected=openings.submit(actor,form);
        openings.configureApproval(actor,true);
        assertThat(openings.submit(actor,form)).isEqualTo(corrected);
        assertThat(openings.proposal(actor,corrected).reason()).isEqualTo("Corrected opening balance");
        assertThat(jdbc.queryForObject("select count(*) from gl_journal where sacco_id=? and source_type='VERIFIED_OPENING_REVERSAL'",
            Integer.class,institution)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select opening_balance_approval_required from sacco_stations where sacco_id=? and station_id='B2'",
            Boolean.class,institution)).isFalse();
    }

    @Test void openingAccountLookupAndPostingShareEligibilityAndScope() {
        var openings=proxy(new OpeningBalanceService(
            new com.sacco.mvp.accounting.repository.OpeningBalanceRepository(jdbc),new VoucherRepository(jdbc),
            guard,mock(AuditService.class),clock,JsonMapper.builder().findAndAddModules().build()));
        assertThat(openings.accounts(actor,"",0)).extracting(OpeningBalanceDtos.AccountChoice::code)
            .containsExactly("111001","121001","311001");
        assertThat(openings.accounts(actor,"BANK",0)).extracting(OpeningBalanceDtos.AccountChoice::code).containsExactly("111001");
        assertThat(openings.accounts(actor,"",1)).isEmpty();
        var form=new OpeningBalanceDtos.Form();
        form.setDate(from.minusDays(1));
        form.setApprovalRequired(false);
        form.setRows(List.of(new OpeningBalanceDtos.RowForm("111001","10",null),
            new OpeningBalanceDtos.RowForm("311001",null,"9.99")));
        assertThatThrownBy(()->openings.submit(actor,form)).hasMessage("openings.error.balance");
        form.setRows(List.of(form.getRows().getFirst(),new OpeningBalanceDtos.RowForm("511001",null,"10")));
        assertThatThrownBy(()->openings.submit(actor,form)).hasMessage("openings.error.account");
        assertThat(openings.proposals(actor,0)).isEmpty();
        doThrow(new AccessDeniedException("Revoked")).when(guard).requireActor(actor,"ACCOUNTING_OPENING_BALANCES_CREATE");
        assertThatThrownBy(()->openings.accounts(actor,"",0)).isInstanceOf(AccessDeniedException.class);
    }

    @Test void openingKeepsEarlierPdfEvidenceAvailableOnlyInItsBranch() {
        var openings=proxy(new OpeningBalanceService(
            new com.sacco.mvp.accounting.repository.OpeningBalanceRepository(jdbc),new VoucherRepository(jdbc),
            guard,mock(AuditService.class),clock,JsonMapper.builder().findAndAddModules().build()));
        byte[] evidence="%PDF-retained-fixture".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        String hash=StatementService.sha(evidence);
        UUID id=UUID.randomUUID();
        jdbc.update("""
            insert into branch_opening_request(id,sacco_id,station_id,opening_date,reference,maker,submitted_at,
                evidence,evidence_hash,payload_hash) values(?,?,'B1',?,'Archived reference',?,now(),?,?,?)
            """,id,institution,from.minusDays(1),actor.getMemberId(),evidence,hash,hash);
        assertThat(openings.proposal(actor,id).hasEvidence()).isTrue();
        assertThat(openings.evidence(actor,id)).hasValueSatisfying(bytes->assertThat(bytes).isEqualTo(evidence));
        var otherBranch=mock(AppUserPrincipal.class);
        when(otherBranch.getSaccoId()).thenReturn(institution);
        when(otherBranch.getStationId()).thenReturn("B2");
        assertThatThrownBy(()->openings.evidence(otherBranch,id)).isInstanceOf(AccessDeniedException.class);
    }

    private static List<OpeningBalanceDtos.RowForm> openingRows(String amount) {
        return List.of(new OpeningBalanceDtos.RowForm("111001",amount,null),
            new OpeningBalanceDtos.RowForm("311001",null,amount));
    }

    Run run(UUID id){return statements.get(actor,id,Kind.POSITION,null,false);}
    UUID preview(){return statements.generate(actor,new Parameters(from,through,false),UUID.randomUUID(),Kind.POSITION);}
    @Test void figuresReconcileAndFreezeMembershipAcrossLateBackdatedPostings(){UUID id=preview();var initial=run(id).snapshot();assertThat(initial.version()).isEqualTo(7);assertThat(initial.cashFlow().getFirst().key()).isEqualTo("cashSurplus");assertThat(initial.cashFlow().getFirst().current()).isEqualByComparingTo("416.67");assertThat(initial.position().getLast().current()).isEqualByComparingTo("1416.67");assertThat(initial.income().getLast().current()).isNull();assertThat(initial.equity().getLast().total()).isEqualByComparingTo("1416.67");assertThat(initial.checks()).extracting(Check::key).contains("coverage","equityMovements","notesSetup");
        post(bank,income,"10.00","Later backdated receipt");assertThat(run(id).snapshot()).isEqualTo(initial);assertThat(statements.activity(actor,id,income,0)).hasSize(1);assertThat(run(preview()).snapshot().cashFlow().getFirst().current()).isEqualByComparingTo("426.67");
    }
    @Test void exactInvestmentTrialAndLedgerUseTheFrozenMembership(){UUID id=preview();var s=run(id).snapshot();var row=s.position().stream().filter(r->r.label().equals("Investments")).findFirst().orElseThrow();assertThat(statements.selected(s,Kind.POSITION,row.key())).extracting(Balance::id).containsExactly(investments);assertThat(statements.activity(actor,id,investments,0)).hasSize(1);}
    @Test void approvedTaxPostingSeparatesIncomeStatementAndFreezesTheAccountMapping() {
        UUID family=group("411000","Other expenses","EXPENSE",
            group("410000","Expenses","EXPENSE",group("400000","Expenses","EXPENSE",null)));
        var claims=mock(UserClaimService.class);var directory=mock(MemberDirectoryService.class);var institutions=mock(SaccoRegistryService.class);
        when(directory.find(actor.getMemberId())).thenReturn(Optional.of(Member.builder().id(actor.getMemberId())
            .saccoId(institution).stationId("B1").position(Position.ACCOUNTANT).staffAccessStatus(StaffAccessStatus.ACTIVE).status(MemberStatus.ACTIVE).build()));
        when(institutions.findActiveSacco(institution)).thenReturn(Optional.of(RegisteredSacco.builder().saccoId(institution).active(true).build()));
        when(institutions.findStation(institution,"B1")).thenReturn(Optional.of(SaccoStation.builder().active(true).accessStatus(SaccoAccessStatus.ACTIVE).build()));
        when(claims.effectiveClaims(any(),anyCollection(),anyBoolean())).thenReturn(EnumSet.allOf(UserClaim.class));
        var ledger=proxy(new GeneralLedgerService(new com.sacco.mvp.accounting.repository.GeneralLedgerRepository(jdbc),
            new AccessControlService(),mock(AuditService.class),clock,claims,directory,institutions));
        var form=new com.sacco.mvp.accounting.dto.AccountOnboardingForm();
        form.setParentId(family);form.setCode("411001");form.setName("Current income tax expense");form.setNormalBalance("DEBIT");
        form.setReason("Classify income tax separately");form.setIncomeTaxExpense(true);
        UUID tax=ledger.onboardAccount(actor,form,false);
        UUID operating=account("411002","Operating expenses","EXPENSE","OTHER");
        post(operating,bank,"20.05","Ordinary expense");
        UUID beforeTaxPosting=preview();
        post(tax,bank,"39.66","Income tax expense");
        var captured=run(preview()).snapshot();
        assertThat(captured.income().stream().filter(Row::total).toList()).extracting(Row::current)
            .containsExactly(new BigDecimal("396.62"),new BigDecimal("39.66"),new BigDecimal("356.96"));
        assertThat(statements.selected(captured,Kind.INCOME,"incomeTaxExpense")).extracting(Balance::id).containsExactly(tax);
        assertThat(captured.cashFlow().getFirst().current()).isEqualByComparingTo("356.96");
        assertThat(run(beforeTaxPosting).snapshot().income().getLast().current()).isNull();
    }
    @Test void ledgerReferenceUsesLiveVoucherViewPermission(){
        var voucher=post(bank,capital,"1.50","Voucher permission fixture");
        var run=run(statements.generateLedger(actor,from,through,bank,UUID.randomUUID()));
        assertThat(statements.ledgerRows(actor,run,bank,0,voucher.number())).singleElement()
            .satisfies(row->assertThat(row.activity().sourceUrl()).isEqualTo("/finance/vouchers/journals/"+voucher.id()));
        when(guard.actorClaims(actor)).thenReturn(EnumSet.complementOf(EnumSet.of(UserClaim.ACCOUNTING_JOURNALS_VIEW)));
        assertThat(statements.ledgerRows(actor,run,bank,0,voucher.number())).singleElement().satisfies(row->{
            assertThat(row.activity().sourceUrl()).isNull();
            assertThat(row.activity().voucherNumber()).isEqualTo(voucher.number());
        });
    }
    @Test void clientLinkedVoucherKeepsItsOwnNumberOnBothLedgerAccounts(){
        UUID client=UUID.randomUUID();String clientNumber="CL-"+client; jdbc.update("insert into members(id,sacco_id,station_id,member_no,full_name,status,position,created_at,is_member,password_hash) values(?,?,'B1',?,'Synthetic client','ACTIVE','MEMBER',now(),true,'test-only')",client,institution,clientNumber);
        var f=new VoucherDtos.Form();f.setEffectiveDate(from);f.setParty("Synthetic counterparty");f.setReference("CLIENT-REF");f.setClientId(client);
        var line=new VoucherDtos.RowForm();line.setDescription("Synthetic client transaction");line.setAmount(new BigDecimal("3.00"));line.setDebitAccountId(bank);line.setCreditAccountId(capital);f.setRows(List.of(line));
        var posted=vouchers.post(actor,VoucherDtos.Type.JOURNAL,f);UUID run=preview();
        var reports=new com.sacco.mvp.accounting.reports.ManagementReportRepository(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        assertThat(reports.clients(actor,clientNumber,0,null,false,null)).extracting(c->c.id()).containsExactly(client);
        var selected=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(from,through,OffsetDateTime.now(),bank,bank,client,"",0);
        assertThat(reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.CASHBOOK,selected,false).rows())
            .singleElement().satisfies(row->assertThat(row.get("clientNumber")).isEqualTo(clientNumber));
        jdbc.update("update members set member_no=?,station_id='B2' where id=?","CHANGED-"+client,client);
        for(UUID account:List.of(bank,capital))assertThat(statements.activity(actor,run,account,0)).filteredOn(a->a.journalId().equals(posted.journalId())).singleElement().satisfies(a->{
            assertThat(a.sourceUrl()).isEqualTo("/finance/vouchers/journals/"+posted.id());
            assertThat(a.voucherNumber()).isEqualTo(posted.number());
        });
    }
    @Test void retriesMappingsSavingAndDatabaseEvidenceProtections(){UUID key=UUID.randomUUID();UUID id=statements.generate(actor,new Parameters(from,through,false),key,Kind.POSITION);assertThat(statements.generate(actor,new Parameters(from,through,false),key,Kind.POSITION)).isEqualTo(id);assertThatThrownBy(()->statements.generate(actor,new Parameters(from.plusDays(1),through,false),key,Kind.POSITION)).hasMessage("fs.error.retry");statements.save(actor,id,Kind.POSITION,null);assertThat(run(id).saved()).isTrue();
        jdbc.update("update statement_account_mapping set line_name='Ignored override',section='CURRENT_ASSETS' where account_id=?",investments);
        assertThat(run(id).snapshot().position()).extracting(Row::label).contains("Investments");
        assertThat(run(preview()).snapshot().position()).filteredOn(r->r.label().equals("Investments")).singleElement().satisfies(r->assertThat(r.section()).isEqualTo("NON_CURRENT_ASSETS"));
        assertThatThrownBy(()->jdbc.update("update statement_run set payload='{}' where id=?",id)).hasMessageContaining("immutable");assertThatThrownBy(()->jdbc.update("delete from statement_run_journal where run_id=?",id)).hasMessageContaining("immutable");assertThatThrownBy(()->jdbc.update("insert into statement_run_journal select run_id,journal_id from statement_run_journal where run_id=? limit 1",id)).hasMessageContaining("frozen");
    }
    @Test void individualGrantsProtectSavedRunsDrilldownsAndRetainedExports() {
        UUID id = preview();
        statements.save(actor,id,Kind.POSITION,null);
        statements.retain(actor,id,Kind.POSITION,"PDF","en",new byte[]{1,2,3});
        for (Kind selected : Kind.values()) {
            var grants = EnumSet.of(UserClaim.FINANCIAL_REPORTS_VIEW,selected.viewClaim);
            when(guard.actorClaims(actor)).thenReturn(grants);
            assertThat(statements.availableKinds(actor,List.of(Kind.values()))).containsExactly(selected);
            assertThat(statements.get(actor,id,selected,null,false).saved()).isTrue();
            assertThatThrownBy(() -> statements.get(actor,id,selected,null,true))
                .isInstanceOf(com.sacco.mvp.security.MissingPermissionException.class);
            grants.add(UserClaim.FINANCIAL_REPORTS_EXPORT);
            assertThat(statements.get(actor,id,selected,null,true).saved()).isTrue();
            for (Kind other : Kind.values()) {
                if (other == selected) continue;
                assertThatThrownBy(() -> statements.get(actor,id,other,null,false))
                    .isInstanceOf(com.sacco.mvp.security.MissingPermissionException.class);
                assertThatThrownBy(() -> statements.artifact(actor,id,other,"PDF","en"))
                    .isInstanceOf(com.sacco.mvp.security.MissingPermissionException.class);
            }
        }
        when(guard.actorClaims(actor)).thenReturn(EnumSet.of(UserClaim.FINANCIAL_REPORTS_VIEW,UserClaim.TRIAL_BALANCE_VIEW));
        assertThatThrownBy(() -> statements.get(actor,id,Kind.TRIAL,Kind.INCOME,false))
            .isInstanceOfSatisfying(com.sacco.mvp.security.MissingPermissionException.class,
                error -> assertThat(error.options()).containsExactly(List.of(UserClaim.INCOME_STATEMENT_VIEW)));
        when(guard.actorClaims(actor)).thenReturn(Set.of(UserClaim.FINANCIAL_REPORTS_VIEW,UserClaim.FINANCIAL_REPORTS_EXPORT));
        assertThatThrownBy(() -> statements.history(actor,0,"newest")).isInstanceOf(com.sacco.mvp.security.MissingPermissionException.class);
        assertThatThrownBy(() -> statements.retain(actor,id,Kind.INCOME,"PDF","en",new byte[]{1}))
            .isInstanceOf(com.sacco.mvp.security.MissingPermissionException.class);
    }

    @Test void branchTenantAndRevokedExportChecksApplyToSavedRuns(){UUID id=preview();var foreign=new AppUserPrincipal(Member.builder().id(actor.getMemberId()).saccoId(institution).stationId("B2").position(Position.ACCOUNTANT).status(com.sacco.mvp.domain.MemberStatus.ACTIVE).staffAccessStatus(com.sacco.mvp.domain.StaffAccessStatus.ACTIVE).build(),EnumSet.allOf(UserClaim.class));assertThatThrownBy(()->statements.get(foreign,id,Kind.POSITION,null,false)).isInstanceOf(AccessDeniedException.class);when(guard.actorClaims(actor)).thenReturn(EnumSet.complementOf(EnumSet.of(UserClaim.FINANCIAL_REPORTS_EXPORT)));assertThatThrownBy(()->statements.artifact(actor,id,Kind.POSITION,"PDF","en")).isInstanceOf(AccessDeniedException.class);}
    @Test void institutionAggregationDoesNotGrantCrossBranchLedgerAccess(){UUID id=statements.generate(actor,new Parameters(from,through,true),UUID.randomUUID(),Kind.POSITION);assertThatThrownBy(()->statements.activity(actor,id,bank,0)).isInstanceOf(AccessDeniedException.class);when(guard.actorClaims(actor)).thenReturn(EnumSet.complementOf(EnumSet.of(UserClaim.FINANCIAL_REPORTS_INSTITUTION)));assertThat(statements.history(actor,0,"newest")).extracting(com.sacco.mvp.accounting.statements.repository.StatementRepository.Stored::id).doesNotContain(id);}
    @Test void concurrentIdenticalRequestsReturnOneFrozenSnapshot()throws Exception{UUID key=UUID.randomUUID();try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)){var tasks=List.<java.util.concurrent.Callable<UUID>>of(()->statements.generate(actor,new Parameters(from,through,false),key,Kind.POSITION),()->statements.generate(actor,new Parameters(from,through,false),key,Kind.POSITION));var results=pool.invokeAll(tasks);assertThat(results.getFirst().get()).isEqualTo(results.getLast().get());}}
    @Test void ledgerArtifactsPreservePreviouslyIssuedAccountNumbers(){
        UUID id=preview();var repository=new StatementRepository(jdbc);byte[] old="Previous ledger with loan numbers".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        jdbc.update("insert into statement_run_artifact(run_id,kind,format,language,bytes,checksum) values(?,'LEDGER_V7','PDF','en',?,?)",id,old,StatementService.sha(old));
        assertThat(repository.artifact(id,Kind.LEDGER,"PDF","en")).isEmpty();byte[] current="Ledger with COA codes".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        repository.artifact(id,Kind.LEDGER,"PDF","en",current,StatementService.sha(current));assertThat(repository.artifact(id,Kind.LEDGER,"PDF","en").orElseThrow().bytes()).isEqualTo(current);
        assertThat(jdbc.queryForObject("select bytes from statement_run_artifact where run_id=? and kind='LEDGER_V7'",byte[].class,id)).isEqualTo(old);
    }
    @Test void simplifiedLayoutKeepsEarlierArtifactsAndServesNewDocuments(){
        UUID id=preview();byte[] previous="previous layout".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        jdbc.update("insert into statement_run_artifact(run_id,kind,format,language,bytes,checksum) values(?,'POSITION','PDF','en',?,?)",id,previous,StatementService.sha(previous));
        assertThat(statements.artifact(actor,id,Kind.POSITION,"PDF","en")).isEmpty();
        byte[] current="simplified layout".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(statements.retain(actor,id,Kind.POSITION,"PDF","en",current)).isEqualTo(current);
        assertThat(jdbc.queryForObject("select count(*) from statement_run_artifact where run_id=?",Integer.class,id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select bytes from statement_run_artifact where run_id=? and kind='POSITION'",byte[].class,id)).isEqualTo(previous);
    }
    @Test void familyTotalsContainExactPostingMembershipAndZeroFamiliesDisappear() {
        UUID second=account("111002","Second bank","ASSET","BANK");post(second,capital,"50.00","Second bank funding");
        var snapshot=run(preview()).snapshot();var row=snapshot.position().stream().filter(r->r.code().equals("111000")).findFirst().orElseThrow();
        assertThat(row.accounts()).containsExactlyInAnyOrder(bank,second);assertThat(row.current()).isEqualByComparingTo("1366.67");
        assertThat(snapshot.position()).noneMatch(r->r.code().equals("111001")||r.code().equals("111002"));
        assertThat(statements.selected(snapshot,Kind.POSITION,row.key())).extracting(Balance::id).containsExactlyInAnyOrder(bank,second);
    }
    @Test void dailyCollectionsIncludesTransportationPaymentsAndNonCashJournals() {
        var daily=com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.DAILY_COLLECTIONS;
        var reports=new com.sacco.mvp.accounting.reports.ManagementReportRepository(
            new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        UUID expenseGroup=group("600000","Expenses","EXPENSE",null);
        group("610000","Operating expenses","EXPENSE",expenseGroup);
        UUID transportation=account("610101","Transportation","EXPENSE","OTHER");
        var form=new VoucherDtos.Form();
        form.setEffectiveDate(from);
        form.setMoneyAccountId(bank);
        form.setParty("Synthetic transport provider");
        form.setDescription("Staff costs");
        form.setReference("TRANSPORT-TEST");
        form.setEvidence("Synthetic invoice");
        var row=new VoucherDtos.RowForm();
        row.setDescription("Transportation expense");
        row.setAmount(new BigDecimal("25.00"));
        row.setDebitAccountId(transportation);
        form.setRows(List.of(row));
        var filters=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            from,through,OffsetDateTime.now().plusSeconds(1),null,null,null,"",0);
        var baseline=reports.read(actor,daily,filters,false);
        var payment=vouchers.post(actor,VoucherDtos.Type.PAYMENT,form);
        var journal=post(transportation,capital,"10.00","Non-cash adjustment");
        var all=reports.read(actor,daily,filters,false);
        assertThat(all.rows()).filteredOn(line->payment.number().equals(line.get("documentNumber"))).hasSize(2)
            .allSatisfy(line->assertThat(line).containsEntry("transaction","Transportation expense"))
            .anySatisfy(line->assertThat((BigDecimal)line.get("credit")).isEqualByComparingTo("25.00"));
        assertThat(all.rows()).filteredOn(line->journal.number().equals(line.get("documentNumber"))).hasSize(2)
            .allSatisfy(line->assertThat(line).doesNotContainKeys("moneyIn","moneyOut"));
        assertThat(all.totals()).containsOnlyKeys("debit","credit");
        assertThat(all.totals().get("debit")).isEqualByComparingTo(baseline.totals().get("debit").add(new BigDecimal("35.00")));
        assertThat(all.totals().get("credit")).isEqualByComparingTo(baseline.totals().get("credit").add(new BigDecimal("35.00")));
        var accountOnly=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            from,through,filters.cutoff(),transportation,transportation,null,"",0);
        assertThat(reports.read(actor,daily,accountOnly,true).rows()).hasSize(2);
    }

    @Test void cashbookClassifiesEachCashPostingAgainstItsOwnVoucherTransaction() throws Exception {
        UUID expenseRoot=group("600000","Expenses","EXPENSE",null);
        group("610000","Operating expenses","EXPENSE",expenseRoot);
        UUID transport=account("610101","Transport","EXPENSE","OTHER");
        UUID revenue=jdbc.queryForObject("select id from gl_account where sacco_id=? and code='510000'",UUID.class,institution);
        group("512000","Other income","INCOME",revenue);
        UUID fees=account("512001","Service fees","INCOME","INCOME");
        UUID liabilities=group("200000","Liabilities","LIABILITY",null);
        UUID current=group("210000","Current liabilities","LIABILITY",liabilities);
        group("211000","Payables","LIABILITY",current);
        UUID creditor=account("211001","Trade creditors","LIABILITY","PAYABLE");
        var form=new VoucherDtos.Form();
        form.setEffectiveDate(from);
        form.setParty("Synthetic counterparty");
        form.setReference("CASHBOOK-SPLIT");
        var partPayment=new VoucherDtos.RowForm();
        partPayment.setDescription("Part payment of transport invoice");
        partPayment.setAmount(new BigDecimal("100.00"));
        partPayment.setEntries(List.of(entry("DEBIT",transport,"100.00"),entry("CREDIT",bank,"40.00"),
            entry("CREDIT",creditor,"60.00")));
        form.setRows(List.of(
            partPayment,
            journalRow(transport,bank,"25.40"),
            journalRow(bank,fees,"16.27"),
            journalRow(bank,creditor,"31.56"),
            journalRow(bank,income,"7.18"),
            journalRow(transport,fees,"10.00"),
            journalRow(creditor,bank,"4.16")));
        var posted=vouchers.post(actor,VoucherDtos.Type.JOURNAL,form);

        var reports=new com.sacco.mvp.accounting.reports.ManagementReportRepository(
            new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var filters=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            from,from,OffsetDateTime.now(),bank,bank,null,"",0);
        var kind=com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.CASHBOOK;
        var cashbook=reports.read(actor,kind,filters,false);
        assertThat(cashbook.rows()).hasSize(6);
        String bankCode=jdbc.queryForObject("select code from gl_account where id=?",String.class,bank);
        assertThat(cashbook.rows()).filteredOn(row->new BigDecimal("40.00").equals(row.get("moneyOut")))
            .singleElement().satisfies(row->{
                assertThat(row.get("clientNumber")).isEqualTo(bankCode+", 211001");
                assertThat((BigDecimal)row.get("expenseDr")).isEqualByComparingTo("100.00");
                assertThat((BigDecimal)row.get("otherCreditorsCr")).isEqualByComparingTo("60.00");
            });
        assertThat(cashbook.rows()).filteredOn(row->new BigDecimal("25.40").equals(row.get("moneyOut")))
            .singleElement().satisfies(row->assertThat((BigDecimal)row.get("expenseDr")).isEqualByComparingTo("25.40"));
        assertThat(cashbook.rows()).filteredOn(row->new BigDecimal("16.27").equals(row.get("moneyIn")))
            .singleElement().satisfies(row->{
                assertThat(row.get("clientNumber")).isEqualTo("512001");
                assertThat((BigDecimal)row.get("otherIncomeCr")).isEqualByComparingTo("16.27");
            });
        assertThat(cashbook.rows()).filteredOn(row->new BigDecimal("31.56").equals(row.get("moneyIn")))
            .singleElement().satisfies(row->assertThat((BigDecimal)row.get("otherCreditorsCr")).isEqualByComparingTo("31.56"));
        assertThat(cashbook.totals().get("expenseDr")).isEqualByComparingTo("125.40");
        assertThat(cashbook.totals().get("otherIncomeCr")).isEqualByComparingTo("16.27");
        assertThat(cashbook.totals().get("otherCreditorsCr")).isEqualByComparingTo("91.56");
        assertThat(reports.read(actor,kind,filters,true).totals()).isEqualTo(cashbook.totals());
        assertThat(reports.read(actor,kind,filters,true).rows()).extracting(row->row.get("clientNumber"))
            .containsExactlyElementsOf(cashbook.rows().stream().map(row->row.get("clientNumber")).toList());

        var messages=new org.springframework.context.support.ResourceBundleMessageSource();
        messages.setBasename("messages");
        messages.setDefaultEncoding("UTF-8");
        var pdf=new com.sacco.mvp.accounting.management.service.ManagementReportPdf(messages,new ReportExportLimiter(1),clock);
        var result=new com.sacco.mvp.accounting.management.dto.ManagementReports.Result(kind,filters,institution,"Branch",
            com.sacco.mvp.accounting.management.dto.ManagementReports.columns(kind),cashbook.rows(),cashbook.groups(),
            cashbook.totals(),cashbook.count(),cashbook.excluded(),false,bankCode,"");
        try (var document=org.apache.pdfbox.Loader.loadPDF(pdf.build(result,Locale.ENGLISH))) {
            assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(document).replaceAll("\\s+"," "))
                .contains("Client No / Account",bankCode,"211001","512001");
        }

        var reversal=vouchers.reverse(actor,VoucherDtos.Type.JOURNAL,posted.id(),UUID.randomUUID(),from,"Correct the journal");
        var after=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(from,from,OffsetDateTime.now(),bank,bank,null,"",0);
        assertThat(reports.read(actor,kind,after,false).rows())
            .filteredOn(row->reversal.number().equals(row.get("reference")) && new BigDecimal("40.00").equals(row.get("moneyIn")))
            .singleElement().satisfies(row->assertThat(row.get("clientNumber")).isEqualTo("610101"));
    }

    @Test void splitCashReceiptsKeepAmbiguousIncomeUnknownEvenWhenFilteringToOneBank() {
        UUID secondBank=account("111002","Second bank","ASSET","BANK");
        UUID revenue=jdbc.queryForObject("select id from gl_account where sacco_id=? and code='510000'",UUID.class,institution);
        group("512000","Other income","INCOME",revenue);
        UUID fees=account("512001","Service fees","INCOME","INCOME");
        var line=new VoucherDtos.RowForm();
        line.setDescription("Mixed receipt");
        line.setAmount(new BigDecimal("100.00"));
        line.setEntries(List.of(entry("DEBIT",bank,"60.00"),entry("DEBIT",secondBank,"40.00"),
            entry("CREDIT",fees,"30.00"),entry("CREDIT",capital,"70.00")));
        var voucher=new VoucherDtos.Form();
        voucher.setEffectiveDate(from);
        voucher.setParty("Synthetic counterparty");
        voucher.setReference("MIXED-SPLIT");
        voucher.setRows(List.of(line,journalRow(bank,fees,"12.00")));
        vouchers.post(actor,VoucherDtos.Type.JOURNAL,voucher);

        var reports=new com.sacco.mvp.accounting.reports.ManagementReportRepository(
            new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var filters=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(
            from,from,OffsetDateTime.now(),bank,bank,null,"",0);
        var cashbook=reports.read(actor,com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.CASHBOOK,filters,false);
        assertThat(cashbook.rows()).hasSize(2);
        assertThat(cashbook.rows()).filteredOn(row->new BigDecimal("60.00").equals(row.get("moneyIn")))
            .singleElement().satisfies(row->assertThat(row).containsEntry("otherIncomeCr",null));
        assertThat(cashbook.rows()).filteredOn(row->new BigDecimal("12.00").equals(row.get("moneyIn")))
            .singleElement().satisfies(row->assertThat((BigDecimal)row.get("otherIncomeCr")).isEqualByComparingTo("12.00"));
        assertThat(cashbook.totals()).containsEntry("otherIncomeCr",null);
        assertThat(cashbook.groups()).singleElement().satisfies(group->assertThat(group.totals()).containsEntry("otherIncomeCr",null));
        assertThat(cashbook.totals().get("expenseDr")).isZero();
    }

    private VoucherDtos.EntryForm entry(String side,UUID account,String amount) {
        var entry=new VoucherDtos.EntryForm();
        entry.setSide(side);
        entry.setAccountId(account);
        entry.setAmount(new BigDecimal(amount));
        return entry;
    }

    private VoucherDtos.RowForm journalRow(UUID debit,UUID credit,String amount) {
        var line=new VoucherDtos.RowForm();
        line.setDebitAccountId(debit);
        line.setCreditAccountId(credit);
        line.setAmount(new BigDecimal(amount));
        line.setDescription("Cashbook classification");
        return line;
    }

    @Test void dailyCollectionsIncludesAllPostingAccountsAndCashbookUsesTheCashFamily() {
        var reports=new com.sacco.mvp.accounting.reports.ManagementReportRepository(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc));
        var cashbook=com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.CASHBOOK;
        var daily=com.sacco.mvp.accounting.management.dto.ManagementReports.Kind.DAILY_COLLECTIONS;
        UUID middle=account("111002","Cash", "ASSET","CASH");
        UUID end=account("111003","Mobile money","ASSET","MOBILE_MONEY");
        UUID olderBank=account("111004","Existing bank","ASSET","OTHER");
        post(olderBank,capital,"25.00","Existing bank funding");
        UUID other=account("121002","Legacy bank","ASSET","BANK");
        for(UUID id:List.of(bank,middle,end,other)) {
            var f=new VoucherDtos.Form();f.setEffectiveDate(from);f.setParty("Synthetic payer");
            f.setReference(UUID.randomUUID().toString());f.setMoneyAccountId(id);
            var row=new VoucherDtos.RowForm();row.setDescription("Synthetic collection");row.setAmount(BigDecimal.TEN);
            row.setCreditAccountId(capital);f.setRows(List.of(row));vouchers.post(actor,VoucherDtos.Type.RECEIPT,f);
        }
        var choices=reports.accounts(actor,"",0,List.of(),false);
        assertThat(choices).extracting(com.sacco.mvp.accounting.management.dto.ManagementReports.Choice::id).containsExactly(bank,middle,end,olderBank);
        assertThat(choices.getFirst().label()).isEqualTo("111001 — Bank");
        assertThat(reports.accounts(actor,"Mobile",0,List.of(),false)).extracting(com.sacco.mvp.accounting.management.dto.ManagementReports.Choice::id).containsExactly(end);
        assertThat(reports.accounts(actor,"",0,List.of(olderBank),false)).extracting(com.sacco.mvp.accounting.management.dto.ManagementReports.Choice::id).containsExactly(olderBank);
        assertThat(reports.accounts(actor,"",0,List.of(other),false)).isEmpty();
        var cutoff=OffsetDateTime.now();
        var range=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(from,through,cutoff,middle,end,null,"",0);
        assertThat(reports.read(actor,daily,range,false).count()).isEqualTo(2);
        assertThat(reports.read(actor,cashbook,range,true).count()).isEqualTo(2);
        var oneSided=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(from,through,cutoff,middle,null,null,"",0);
        assertThat(reports.read(actor,daily,oneSided,false).count()).isGreaterThan(3);
        assertThat(reports.read(actor,cashbook,oneSided,false).count()).isEqualTo(3);
        var upperOnly=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(from,through,cutoff,null,middle,null,"",0);
        assertThat(reports.read(actor,daily,upperOnly,false).count()).isEqualTo(5);
        var unfiltered=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(from,through,cutoff,null,null,null,"",0);
        var allPostings=reports.read(actor,daily,unfiltered,false);
        var ledgerCount=jdbc.queryForObject("""
            select count(*) from gl_journal_line l join gl_journal j on j.id=l.journal_id
             where j.sacco_id=? and j.station_id='B1' and j.state='POSTED' and j.effective_date between ? and ?
            """,Long.class,institution,from,through);
        assertThat(allPostings.count()).isEqualTo(ledgerCount);
        assertThat(allPostings.totals().get("debit")).isEqualByComparingTo(allPostings.totals().get("credit"));
        assertThat(reports.read(actor,daily,unfiltered,true).totals()).isEqualTo(allPostings.totals());
        assertThat(reports.accounts(actor,"",0,List.of(other),true)).hasSize(1);
        assertThat(reports.read(actor,cashbook,unfiltered,false).count()).isEqualTo(8);
        var existingBankOnly=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(from,through,cutoff,olderBank,olderBank,null,"",0);
        assertThat(reports.read(actor,cashbook,existingBankOnly,false).totals().get("moneyIn")).isEqualByComparingTo("25.00");
        var invalid=new com.sacco.mvp.accounting.management.dto.ManagementReports.Parameters(from,through,cutoff,other,null,null,"",0);
        assertThat(reports.read(actor,daily,invalid,false).count()).isPositive();
        var foreign=new AppUserPrincipal(Member.builder().id(actor.getMemberId()).saccoId("OTHER").stationId("B1").position(Position.ACCOUNTANT).status(com.sacco.mvp.domain.MemberStatus.ACTIVE).staffAccessStatus(StaffAccessStatus.ACTIVE).build(),Set.of());
        assertThat(reports.accounts(foreign,"",0,List.of(),false)).isEmpty();
        UUID client=UUID.randomUUID();jdbc.update("insert into members(id,sacco_id,station_id,member_no,full_name,status,position,created_at,is_member,password_hash) values(?,?,'B2',?,'Other branch client','ACTIVE','MEMBER',now(),true,'test-only')",client,institution,"CL-"+client);
        assertThat(reports.clients(actor,"",0,client,false,null)).isEmpty();
    }
    @Test void legacyIncomeIsFlaggedAndIncludedInIncomeTotals() {
        UUID legacy=UUID.randomUUID();
        jdbc.update("insert into gl_account(id,sacco_id,code,name,type,normal_balance,kind,purpose,maker_id,created_at) values(?,?,'LEGACY-INCOME','Legacy income account','INCOME','CREDIT','POSTING','INCOME',?,now())",legacy,institution,actor.getMemberId());
        post(bank,legacy,"25.00","Legacy income collection");
        var snapshot=run(preview()).snapshot();
        assertThat(snapshot.checks()).extracting(Check::key).contains("mappings");
        assertThat(snapshot.income()).filteredOn(row->row.label().equals("fs.unclassified.income")).singleElement().satisfies(row->{
            assertThat(row.section()).isEqualTo("INCOME");assertThat(row.accounts()).containsExactly(legacy);
        });
        var messages=new org.springframework.context.support.ResourceBundleMessageSource();messages.setBasename("messages");
        var document=new StatementPresentation(messages).document(snapshot,Kind.INCOME,snapshot.balances(),Locale.ENGLISH);
        assertThat(document.rows()).filteredOn(row->row.cells().get(1).text().equals("Total income")).singleElement()
            .satisfies(row->assertThat(row.cells().get(3).amount()).isEqualByComparingTo("441.67"));
        assertThat(snapshot.cashFlow().getFirst().current()).isEqualByComparingTo("441.67");
    }
    @Test void versionOnePayloadStillOpensWithItsCapturedLineLabelsAndAccounts() {
        var current=run(preview()).snapshot();
        UUID legacyId=UUID.randomUUID();var repository=new StatementRepository(jdbc);
        repository.create(legacyId,actor,current.parameters(),current.generatedAt(),UUID.randomUUID());
        repository.capture(legacyId,actor,current.parameters(),current.generatedAt());
        var mapper=JsonMapper.builder().findAndAddModules().build();
        tools.jackson.databind.node.ObjectNode legacy=mapper.valueToTree(current);
        legacy.put("version",1);legacy.put("id",legacyId.toString());
        var legacyIncome=(tools.jackson.databind.node.ArrayNode)legacy.get("income");
        for(int index=legacyIncome.size()-1;index>=0;index--)
            if(legacyIncome.get(index).get("total").asBoolean())legacyIncome.remove(index);
        legacyIncome.add(mapper.valueToTree(new Row("surplus","","fs.surplus",0,"TOTAL",List.of(),new BigDecimal("416.67"),BigDecimal.ZERO,true)));
        legacy.get("balances").forEach(balance->{
            if(balance.path("mapping") instanceof tools.jackson.databind.node.ObjectNode mapping) {
                mapping.remove("groupId");mapping.remove("groupCode");
            }
        });
        ((tools.jackson.databind.node.ObjectNode)legacy.get("position").get(0)).put("label","Original statement line");
        String payload=mapper.writeValueAsString(legacy);
        repository.payload(legacyId,payload,StatementService.sha(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var loaded=run(legacyId).snapshot();
        assertThat(loaded.version()).isEqualTo(1);
        assertThat(loaded.position().getFirst().label()).isEqualTo("Original statement line");
        assertThat(loaded.position().getFirst().accounts()).isEqualTo(current.position().getFirst().accounts());
        assertThat(loaded.income().getLast().key()).isEqualTo("surplus");
        assertThat(loaded.income().getLast().current()).isEqualByComparingTo("416.67");
    }
    @AfterAll void browserFixture()throws Exception{
        if(actor==null)return;var root=java.nio.file.Path.of("target/statement-workspace");java.nio.file.Files.createDirectories(root);UUID id=preview();
        java.nio.file.Files.writeString(root.resolve("fixture.txt"),"staff="+staffNumber+"\ninstitution="+institution+"\nrun="+id+"\n");
        var messages=new org.springframework.context.support.ReloadableResourceBundleMessageSource();messages.setBasename("classpath:messages");messages.setDefaultEncoding("UTF-8");var presentation=new StatementPresentation(messages);var exporter=new StatementExportService(presentation,new ReportExportLimiter(1),new com.sacco.mvp.service.ApplicationClock("Africa/Nairobi"));var snapshot=run(id).snapshot();
        for(var kind:List.of(Kind.POSITION,Kind.INCOME,Kind.CASH_FLOW,Kind.EQUITY,Kind.NOTES,Kind.TRIAL)){
            var document=presentation.document(snapshot,kind,snapshot.balances(),Locale.ENGLISH);byte[] pdf=exporter.export(snapshot,document,"PDF",Locale.ENGLISH);java.nio.file.Files.write(root.resolve(kind+".pdf"),pdf);java.nio.file.Files.write(root.resolve(kind+".xlsx"),exporter.export(snapshot,document,"XLSX",Locale.ENGLISH));
            try(var parsed=org.apache.pdfbox.Loader.loadPDF(pdf)){var image=new org.apache.pdfbox.rendering.PDFRenderer(parsed).renderImageWithDPI(0,110);javax.imageio.ImageIO.write(image,"png",root.resolve(kind+".png").toFile());}
        }
    }
}
