package com.sacco.mvp.accounting.dto;

import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class OpeningBalanceDtos {
    public static final int MAX_ROWS = 2000;

    private OpeningBalanceDtos() {}

    @Data
    public static class Form {
        private UUID requestKey=UUID.randomUUID();
        private UUID replaces;
        @DateTimeFormat(iso=DateTimeFormat.ISO.DATE)
        private LocalDate date;
        private String description;
        private List<RowForm> rows = new ArrayList<>();
        private Boolean approvalRequired;
        private String correctionReason;
    }

    public record RowForm(String code, String debit, String credit) {}
    public record AccountChoice(String code, String label) {}
    public record Line(String code, BigDecimal debit, BigDecimal credit) {}
    public record Entry(UUID account, String code, String name, BigDecimal debit, BigDecimal credit) {}
    public record Proposal(UUID id, LocalDate date, String reference, UUID maker, UUID reviewer, String state,
                           String reason, UUID replaces, UUID journal, OffsetDateTime submittedAt,
                           boolean approvalRequired, boolean hasEvidence) {}
    public record Evidence(byte[] bytes, String checksum) {}
    public record Baseline(UUID id, UUID journal, LocalDate date, boolean archived) {}
}
