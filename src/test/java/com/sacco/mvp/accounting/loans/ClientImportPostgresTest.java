package com.sacco.mvp.accounting.loans;

import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.clients.onboarding.dto.ClientImport.*;
import com.sacco.mvp.clients.onboarding.repository.ClientImportRepository;
import com.sacco.mvp.clients.onboarding.service.*;
import com.sacco.mvp.domain.UserClaim;
import com.sacco.mvp.security.MissingPermissionException;
import com.sacco.mvp.service.UserClaimService;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfEnvironmentVariable(named="MICROFINANCE_RECORDING_TEST_URL",matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/microfinance_recording_test")
class ClientImportPostgresTest {
    final LoanRecordingPostgresTest fixture = new LoanRecordingPostgresTest();
    ClientImportWorkbook workbook;
    ClientImportRepository records;
    ClientImportService imports;

    @BeforeAll void start() {
        fixture.start();
        var messages = new ResourceBundleMessageSource();
        messages.setBasename("messages");
        messages.setDefaultEncoding("UTF-8");
        workbook = new ClientImportWorkbook(messages);
    }

    @BeforeEach void setup() {
        fixture.fixture();
        var context = fixture.context;
        records = spy(new ClientImportRepository(fixture.jdbc, context.getBean(ObjectMapper.class)));
        imports = new ClientImportService(records, context.getBean(OnboardingService.class), context.getBean(GeneralLedgerService.class),
                workbook, context.getBean(PlatformTransactionManager.class));
    }

    @AfterAll void stop() { fixture.stop(); }

    @Test void twoStaffPreviewTheSamePhoneThenConfirmConcurrently() throws Exception {
        String phone = phone();
        var first = fixture.actor;
        var second = fixture.operator("B1");
        var a = imports.preview(first, file(Locale.ENGLISH, phone));
        var b = imports.preview(second, file(Locale.forLanguageTag("sw"), "0" + phone.substring(3)));
        assertThat(a.getReady()).isOne();
        assertThat(b.getReady()).isOne();
        assertThat(count(phone)).isZero();
        assertThatThrownBy(() -> imports.confirm(second, a.id())).isInstanceOf(ClientImportService.BatchUnavailable.class);
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(() -> { barrier.await(10, TimeUnit.SECONDS); imports.confirm(first, a.id()); return null; });
            var right = pool.submit(() -> { barrier.await(10, TimeUnit.SECONDS); imports.confirm(second, b.id()); return null; });
            left.get(30, TimeUnit.SECONDS);
            right.get(30, TimeUnit.SECONDS);
        }
        var resultA = imports.batch(first, a.id());
        var resultB = imports.batch(second, b.id());
        assertThat(resultA.getCreated() + resultB.getCreated()).isOne();
        var failed = resultA.getProblems() == 1 ? resultA : resultB;
        assertThat(failed.rows().getFirst().number()).isEqualTo(2);
        assertThat(failed.rows().getFirst().issues()).containsExactly(new Issue(Column.PHONE, "clientImport.inUse", null));
        imports.confirm(first, a.id());
        imports.confirm(second, b.id());
        assertThat(imports.batch(first, a.id())).isEqualTo(resultA);
        assertThat(imports.batch(second, b.id())).isEqualTo(resultB);
        assertThat(count(phone)).isOne();
        assertThat(fixture.jdbc.queryForObject("""
            select count(*) from members m join client_onboarding_revision r on r.client_id=m.id
            where m.phone=? and m.is_member and not m.client_portal_enabled and m.username is null
              and m.member_no like 'CL-%' and r.mode='RECORDED' and r.actor_id=?
            """, Integer.class, phone, resultA.getCreated() == 1 ? first.getMemberId() : second.getMemberId())).isOne();
    }

    @Test void interruptionRollsBackClientAndRetryResumesOnlyPendingRows() throws Exception {
        String first = phone(), next = phone();
        var actor = fixture.actor;
        var batch = imports.preview(actor, file(Locale.ENGLISH, first, next));
        doThrow(new TransientDataAccessResourceException("test interruption")).doCallRealMethod()
                .when(records).finish(eq(batch.id()), eq(3), any(UUID.class), isNull());
        assertThatThrownBy(() -> imports.confirm(actor, batch.id())).isInstanceOf(TransientDataAccessResourceException.class);
        assertThat(count(first)).isOne();
        assertThat(count(next)).isZero();
        assertThat(imports.batch(actor, batch.id()).getReady()).isOne();
        imports.confirm(actor, batch.id());
        imports.confirm(actor, batch.id());
        assertThat(count(first)).isOne();
        assertThat(count(next)).isOne();
        assertThat(imports.batch(actor, batch.id()).getCreated()).isEqualTo(2);
    }

    @Test void previewReportsBothFileAndDatabaseDuplicatesAndDoesNotStageInvalidRows() throws Exception {
        String phone = phone();
        var existing = imports.preview(fixture.actor, file(Locale.ENGLISH, phone));
        imports.confirm(fixture.actor, existing.id());
        var invalid = imports.preview(fixture.actor, file(Locale.ENGLISH, phone, "0" + phone.substring(3)));
        assertThat(invalid.id()).isNull();
        assertThat(invalid.getProblems()).isEqualTo(2);
        assertThat(invalid.rows().getLast().issues()).containsExactly(new Issue(Column.PHONE, "clientImport.sameRow", 2),
                new Issue(Column.PHONE, "clientImport.inUse", null));
        assertThat(imports.latest(fixture.actor)).contains(existing.id());
    }

    @Test void emailIsSystemWideAndEmployeeNumberIsBranchScoped() throws Exception {
        var otherBranch = fixture.operator("B2");
        String email = UUID.randomUUID() + "@example.invalid";
        String employee = "00Ab19";
        var registered = imports.preview(otherBranch, contactFile(email, employee));
        imports.confirm(otherBranch, registered.id());
        var sameEmail = imports.preview(fixture.actor, contactFile(email.toUpperCase(Locale.ROOT), employee));
        assertThat(sameEmail.rows().getFirst().issues()).containsExactly(new Issue(Column.EMAIL, "clientImport.inUse", null));
        var ownBranch = imports.preview(fixture.actor, contactFile("", employee));
        assertThat(ownBranch.getReady()).isOne();
        imports.confirm(fixture.actor, ownBranch.id());
        var sameEmployee = imports.preview(fixture.actor, contactFile("", employee.toLowerCase(Locale.ROOT)));
        assertThat(sameEmployee.rows().getFirst().issues()).containsExactly(new Issue(Column.EMPLOYEE, "clientImport.inUse", null));
    }

    private MockMultipartFile contactFile(String email, String employee) throws IOException {
        try (var book = new XSSFWorkbook(file(Locale.ENGLISH, phone()).getInputStream()); var out = new ByteArrayOutputStream()) {
            var row = book.getSheetAt(0).getRow(1);
            row.createCell(4).setCellValue(email);
            row.createCell(5).setCellValue(employee);
            book.write(out);
            return new MockMultipartFile("file", out.toByteArray());
        }
    }

    @Test void revokedImportAndExpiredBatchCannotRegisterClients() throws Exception {
        String phone = phone();
        var actor = fixture.actor;
        var batch = imports.preview(actor, file(Locale.ENGLISH, phone));
        var claims = fixture.context.getBean(UserClaimService.class);
        when(claims.effectiveClaims(eq(actor.getMemberId()), anyCollection(), anyBoolean()))
                .thenReturn(Set.of(UserClaim.CLIENT_ONBOARDING_VIEW, UserClaim.CLIENT_ONBOARDING_CREATE));
        assertThatThrownBy(() -> imports.confirm(actor, batch.id())).isInstanceOfSatisfying(MissingPermissionException.class,
                error -> assertThat(error.options()).containsExactly(List.of(UserClaim.CLIENT_ONBOARDING_IMPORT)));
        verify(records, never()).finish(any(), anyInt(), any(), any());
        when(claims.effectiveClaims(eq(actor.getMemberId()), anyCollection(), anyBoolean())).thenReturn(EnumSet.allOf(UserClaim.class));
        fixture.jdbc.update("update client_registration_import set expires_at=now() where id=?", batch.id());
        assertThatThrownBy(() -> imports.confirm(actor, batch.id())).isInstanceOf(ClientImportService.BatchUnavailable.class);
        imports.purgeExpired();
        assertThat(fixture.jdbc.queryForObject("select count(*) from client_registration_import_row where batch_id=?", Integer.class, batch.id())).isZero();
        assertThat(count(phone)).isZero();
    }

    private String phone() { return "2557" + String.format("%08d", Math.floorMod(UUID.randomUUID().getLeastSignificantBits(), 100000000)); }
    private int count(String phone) {
        return fixture.jdbc.queryForObject("select count(*) from members where phone=?", Integer.class, phone);
    }
    private MockMultipartFile file(Locale locale, String... phones) throws IOException {
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(workbook.template(locale))); var out = new ByteArrayOutputStream()) {
            var sheet = book.getSheetAt(0);
            for (int i=0; i<phones.length; i++) {
                var row = sheet.createRow(i+1);
                row.createCell(0).setCellValue("Test");
                row.createCell(2).setCellValue("Client");
                row.createCell(3).setCellValue(phones[i]);
            }
            book.write(out);
            return new MockMultipartFile("file", "clients.xlsx", "application/octet-stream", out.toByteArray());
        }
    }
}
