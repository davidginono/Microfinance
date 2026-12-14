package com.sacco.mvp.clients.onboarding.service;

import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.clients.onboarding.dto.ClientImport.*;
import com.sacco.mvp.clients.onboarding.dto.OnboardingDtos.CreateForm;
import com.sacco.mvp.clients.onboarding.repository.ClientImportRepository;
import com.sacco.mvp.security.AppUserPrincipal;
import com.sacco.mvp.security.MissingPermissionException;
import com.sacco.mvp.service.MemberRegistrationService.ContactInUse;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.*;
import static com.sacco.mvp.domain.UserClaim.*;

@Service
@RequiredArgsConstructor
public class ClientImportService {
    private final ClientImportRepository records;
    private final OnboardingService onboarding;
    private final GeneralLedgerService access;
    private final ClientImportWorkbook workbook;
    private final PlatformTransactionManager transactions;

    private void authorize(AppUserPrincipal actor) {
        var grants = access.actorClaims(actor);
        MissingPermissionException.requireAll(grants::contains, CLIENT_ONBOARDING_VIEW, CLIENT_ONBOARDING_CREATE, CLIENT_ONBOARDING_IMPORT);
    }

    public byte[] template(AppUserPrincipal actor, Locale locale) {
        authorize(actor);
        return workbook.template(locale);
    }

    public Optional<UUID> latest(AppUserPrincipal actor) {
        authorize(actor);
        return records.latest(actor);
    }

    public Batch preview(AppUserPrincipal actor, MultipartFile file) {
        authorize(actor);
        var rows = workbook.read(file);
        var tx = new TransactionTemplate(transactions);
        tx.setTimeout(15);
        return tx.execute(status -> {
            authorize(actor);
            for (var column : List.of(Column.PHONE, Column.EMAIL, Column.EMPLOYEE)) checkContacts(actor, rows, column);
            if (rows.stream().anyMatch(row -> !row.issues().isEmpty())) return new Batch(null, rows);
            UUID id = UUID.randomUUID();
            records.stage(actor, id, rows);
            return new Batch(id, rows);
        });
    }

    private void checkContacts(AppUserPrincipal actor, List<Row> rows, Column column) {
        var first = new HashMap<String, Integer>();
        var candidates = new LinkedHashMap<Integer, String>();
        for (Row row : rows) {
            String key = row.value(column).toUpperCase(Locale.ROOT);
            if (key.isEmpty() || row.issues().stream().anyMatch(issue -> issue.column() == column)) continue;
            Integer earlier = first.putIfAbsent(key, row.number());
            if (earlier != null) row.issues().add(new Issue(column, "clientImport.sameRow", earlier));
            candidates.put(row.number(), key);
        }
        var used = records.used(actor, column, first.keySet());
        for (Row row : rows) {
            String key = candidates.get(row.number());
            if (key != null && used.contains(key)) row.issues().add(new Issue(column, "clientImport.inUse", null));
        }
    }

    public Batch batch(AppUserPrincipal actor, UUID id) {
        authorize(actor);
        var rows = records.rows(actor, id);
        if (rows.isEmpty()) throw new BatchUnavailable();
        return new Batch(id, rows);
    }

    public void confirm(AppUserPrincipal actor, UUID id) {
        var batch = batch(actor, id);
        var tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setTimeout(30);
        for (Row checked : batch.rows()) {
            if (!checked.pending()) continue;
            int number = checked.number();
            try {
                tx.executeWithoutResult(status -> {
                    authorize(actor);
                    var row = records.lockRow(actor, id, number).orElseThrow(BatchUnavailable::new);
                    if (!row.pending()) return;
                    UUID client = onboarding.create(actor, form(id, row));
                    records.finish(id, number, client, null);
                });
            } catch (IllegalArgumentException e) {
                // A registration conflict rolls back the entire row, including any client changes.
                if (!(e.getCause() instanceof ContactInUse conflict)) throw e;
                tx.executeWithoutResult(status -> {
                    authorize(actor);
                    if (records.lockRow(actor, id, number).orElseThrow(BatchUnavailable::new).pending())
                        records.finish(id, number, null, conflict.field());
                });
            }
        }
    }

    private CreateForm form(UUID id, Row row) {
        var form = new CreateForm();
        form.setRequestKey(UUID.nameUUIDFromBytes(("client-import/" + id + "/" + row.number()).getBytes(StandardCharsets.UTF_8)));
        var profile = form.getProfile();
        profile.setFirstName(row.value(Column.FIRST));
        profile.setMiddleName(row.value(Column.MIDDLE));
        profile.setLastName(row.value(Column.LAST));
        profile.setPhone(row.value(Column.PHONE));
        profile.setEmail(row.value(Column.EMAIL));
        profile.setEmployeeNumber(row.value(Column.EMPLOYEE));
        return form;
    }

    @Scheduled(fixedDelay = 600_000)
    public void purgeExpired() { records.purgeExpired(); }

    public static final class BatchUnavailable extends RuntimeException {}
}
