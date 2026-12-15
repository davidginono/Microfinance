package com.sacco.mvp.web;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ErpTableAlignmentContractTest {
    private static final Path JSP_ROOT = Path.of("src/main/webapp/WEB-INF/jsp");
    private static final Pattern TABLE_TAG = Pattern.compile("<table\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern CLASS_ATTRIBUTE = Pattern.compile(
        "class\\s*=\\s*([\\\"'])(.*?)\\1",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    @Test
    void penaltyReportUsesTheScrollableReferenceDocument() throws Exception {
        assertThat(Files.readString(JSP_ROOT.resolve("accounting/penalties/report-preview.jsp")))
            .contains("management-canvas--reference", "file=\"report-document.jspf\"");
        assertThat(Files.readString(JSP_ROOT.resolve("accounting/penalties/report-print.jsp")))
            .contains("data-print-document", "print-footer.css", "file=\"report-document.jspf\"");
        assertThat(Files.readString(JSP_ROOT.resolve("accounting/penalties/report-document.jspf")))
            .contains("erp-table-scroll penalty-report-table-scroll", "role=\"region\"", "tabindex=\"0\"",
                "reference-document penalty-report-document", "class=\"reference-table\"", "data-table-sort-reason=\"document\"")
            .doesNotContain("erp-detail-facts");
    }

    @Test
    void sharedTableStylesAlignValuesWithHeadingsIncludingLegacyNumericClasses() throws Exception {
        String shellCss = normalizedCss();

        assertThat(shellCss)
            .containsPattern("\\.erp-table th \\{[^}]*text-align: left !important;")
            .contains(".erp-table th.text-left,")
            .contains(".erp-table th.text-center,")
            .contains(".erp-table th.text-right,")
            .containsPattern("(?s)body\\.aws-console table\\.erp-table :is\\(th, td\\) \\{\\s*text-align: left !important;")
            .containsPattern("(?s)body\\.aws-console table\\.erp-table :is\\(th, td\\)\\.text-center \\{\\s*text-align: center !important;")
            .contains("font-variant-numeric: tabular-nums;");
    }

    @Test
    void laptopTableColumnLabelsStayOnOneLineInsideScrollableTables() throws Exception {
        String shellCss = normalizedCss();

        assertThat(shellCss)
            .contains("""
                @media (min-width: 768px) {
                    .erp-table thead th {
                        white-space: nowrap !important;
                        overflow-wrap: normal !important;
                        word-break: normal !important;
                    }
                }
                """)
            .containsPattern("(?s)\\.erp-table-scroll \\{.*?overflow-x: auto;");
    }

    @Test
    void tableValuesWrapBetweenWordsButNeverInsideWords() throws Exception {
        String shellCss = normalizedCss();

        assertThat(shellCss)
            .contains("""
                .erp-table tbody td,
                .erp-table tbody td :where(*),
                .erp-table tfoot td,
                .erp-table tfoot td :where(*) {
                    overflow-wrap: normal !important;
                    word-break: normal !important;
                    hyphens: none !important;
                }
                """)
            .containsPattern("(?s)\\.erp-table-scroll \\{.*?overflow-x: auto;");
    }

    @Test
    void everyWorkspaceJspTableUsesTheSharedErpTableAndDedicatedScrollContract() throws Exception {
        try (Stream<Path> paths = Files.walk(JSP_ROOT)) {
            for (Path path : paths.filter(Files::isRegularFile)
                .filter(this::isJspView)
                // Standalone A4 stationery uses its own screen/print table layout.
                // ClientLoanStatementDocumentTest covers its document and PDF contract.
                .filter(path -> !path.equals(JSP_ROOT.resolve("accounting/loans/statement-print.jsp")))
                .filter(path -> !path.equals(JSP_ROOT.resolve("accounting/loans/statement-document.jspf")))
                // The user-supplied statement stationery has a document table, not a resource register.
                .filter(path -> !path.equals(JSP_ROOT.resolve("accounting/penalties/report-document.jspf")))
                .filter(path -> !path.equals(JSP_ROOT.resolve("accounting/statements/preview.jsp")))
                .filter(path -> !path.equals(JSP_ROOT.resolve("accounting/statements/preview-report.jspf")))
                .filter(path -> !path.equals(JSP_ROOT.resolve("accounting/statements/print.jsp")))
                .filter(path -> !path.equals(JSP_ROOT.resolve("accounting/management/document.jspf")))
                .filter(path -> !path.equals(JSP_ROOT.resolve("accounting/management/source-tables.jspf")))
                .filter(path -> !path.equals(JSP_ROOT.resolve("accounting/bank-disbursements/summary.jspf")))
                .filter(path -> !path.equals(JSP_ROOT.resolve("accounting/bank-disbursements/vouchers.jspf")))
                .toList()) {
                String view = Files.readString(path);
                Matcher tableMatcher = TABLE_TAG.matcher(view);
                boolean hasTable = false;
                while (tableMatcher.find()) {
                    // Chart source tables are converted into accessible chart data, not workspace registers.
                    if (tableMatcher.group().contains("data-chart-source")) continue;
                    hasTable = true;
                    Matcher classMatcher = CLASS_ATTRIBUTE.matcher(tableMatcher.group());
                    assertThat(classMatcher.find())
                        .as("Table in %s must have a class attribute", path)
                        .isTrue();
                    assertThat(classMatcher.group(2).split("\\s+"))
                        .as("Table in %s must use erp-table", path)
                        .contains("erp-table");
                }
                if (hasTable) {
                    assertThat(view)
                        .as("Tables in %s must have a dedicated erp-table-scroll viewport", path)
                        .contains("erp-table-scroll");
                }

                Matcher classMatcher = CLASS_ATTRIBUTE.matcher(view);
                while (classMatcher.find()) {
                    String[] classes = classMatcher.group(2).split("\\s+");
                    assertThat(!(contains(classes, "erp-table-wrap") && contains(classes, "erp-table-scroll")))
                        .as("Table surface and scroll viewport must be separate in %s", path)
                        .isTrue();
                }
            }
        }
    }

    private boolean isJspView(Path path) {
        String name = path.getFileName().toString();
        return name.endsWith(".jsp") || name.endsWith(".jspf");
    }

    private String normalizedCss() throws Exception {
        return Files.readString(Path.of("src/main/resources/static/css/shell.css"))
            .replace("\r\n", "\n");
    }

    private boolean contains(String[] values, String expected) {
        for (String value : values) {
            if (expected.equals(value)) {
                return true;
            }
        }
        return false;
    }
}
