package com.sacco.mvp.clients.onboarding.dto;

import java.util.List;
import java.util.UUID;

public final class ClientImport {
    private ClientImport() {}

    // Column order is the format of both the workbook and its frozen rows.
    public enum Column {
        FIRST("kyc.field.firstName"), MIDDLE("kyc.field.middleName"), LAST("kyc.field.lastName"),
        PHONE("kyc.field.phone"), EMAIL("kyc.field.email"), EMPLOYEE("payroll.employeeNumber");

        private final String label;
        Column(String label) { this.label = label; }
        public String getLabel() { return label; }
    }

    public record Issue(Column column, String message, Integer otherRow) {}
    public record Row(int number, List<String> cells, List<Issue> issues, boolean created) {
        public String value(Column column) { return cells.get(column.ordinal()); }
        public boolean pending() { return !created && issues.isEmpty(); }
    }
    public record Batch(UUID id, List<Row> rows) {
        public long getCreated() { return rows.stream().filter(Row::created).count(); }
        public long getProblems() { return rows.stream().filter(row -> !row.issues().isEmpty()).count(); }
        public long getReady() { return rows.stream().filter(Row::pending).count(); }
    }
}
