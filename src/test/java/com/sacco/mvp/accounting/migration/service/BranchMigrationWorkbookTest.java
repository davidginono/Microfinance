package com.sacco.mvp.accounting.migration.service;

import com.sacco.mvp.accounting.migration.dto.MigrationData.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.*;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class BranchMigrationWorkbookTest {
    private static final LocalDate CUTOFF = LocalDate.of(2026, 1, 31);
    private static final UUID TICKET = UUID.randomUUID();
    private static final Choice CLIENT = choice("C01", "Test client");
    private static final Choice CASH = choice("1001", "Cash");
    private static final Choice CAPITAL = choice("3001", "Capital");
    private static final Product PRODUCT = new Product(choice("P01", "Test product"),
        choice("1201", "Principal"), choice("4101", "Interest"), null, null, null);
    private static final Catalog CATALOG = new Catalog("I", "B", "Institution", "Branch", List.of(CLIENT),
        List.of(), List.of(PRODUCT), List.of(new Account(CASH, "ASSET", "CASH", true, true),
        new Account(CAPITAL, "EQUITY", "CAPITAL", true, true)));
    private static byte[] workbook;

    private static Choice choice(String code, String name) {
        return new Choice(UUID.randomUUID(), code, name);
    }

    @BeforeAll static void export() {
        workbook = new BranchMigrationWorkbook().write(CATALOG, CUTOFF, TICKET, false);
    }

    @Test void exportedDropdownsUseHiddenChoicesAndRowTypeUsesStopValidation() throws IOException {
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(workbook))) {
            assertThat(book.getSheetVisibility(book.getSheetIndex("Choices"))).isEqualTo(SheetVisibility.HIDDEN);
            var loans = book.getSheet("Loans");
            var transactions = book.getSheet("Transactions");
            assertThat(book.getSheet("Vouchers")).isNull();
            assertThat(transactions.getRow(4).getCell(0).getStringCellValue()).isEqualTo("Row type");
            assertThat(transactions.getRow(5).getCell(0).getCellType()).isEqualTo(CellType.BLANK);
            var picker = validation(transactions, 0);
            assertThat(picker.getRegions().getCellRangeAddress(0).formatAsString()).isEqualTo("A6:A4005");
            assertThat(picker.getValidationConstraint().getExplicitListValues()).containsExactly("Voucher", "Line");
            assertThat(picker.getShowErrorBox()).isTrue();
            assertThat(picker.getErrorStyle()).isEqualTo(DataValidation.ErrorStyle.STOP);
            assertChoice(book, loans, 2, CLIENT.label());
            assertChoice(book, loans, 4, PRODUCT.choice().label());
            assertChoice(book, transactions, 4, CLIENT.label());
            assertChoice(book, transactions, 5, CASH.label());
            assertChoice(book, transactions, 8, CASH.label());
            loans.getRow(5).getCell(4).setCellValue(PRODUCT.choice().label());
            var evaluator = book.getCreationHelper().createFormulaEvaluator();
            assertThat(evaluator.evaluate(loans.getRow(5).getCell(17)).getStringValue()).isEqualTo(PRODUCT.principal().label());
            assertThat(evaluator.evaluate(loans.getRow(5).getCell(18)).getStringValue()).isEqualTo(PRODUCT.interest().label());
        }
    }

    private static DataValidation validation(Sheet sheet, int column) {
        return sheet.getDataValidations().stream().filter(v -> v.getRegions().getCellRangeAddress(0)
            .isInRange(5, column)).findFirst().orElseThrow();
    }

    private static void assertChoice(XSSFWorkbook book, Sheet sheet, int column, String expected) {
        String name = validation(sheet, column).getValidationConstraint().getFormula1();
        var area = new org.apache.poi.ss.util.AreaReference(book.getName(name).getRefersToFormula(), book.getSpreadsheetVersion());
        var cell = area.getFirstCell();
        assertThat(cell.getSheetName()).isEqualTo("Choices");
        assertThat(book.getSheet(cell.getSheetName()).getRow(cell.getRow()).getCell(cell.getCol()).getStringCellValue()).isEqualTo(expected);
    }

    @Test void previewRejectsPastedTypesAndUsedRowsWithNoType() throws IOException {
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(workbook))) {
            // Trim unused template rows so repeated upload checks use a small workbook.
            for (Sheet sheet : book) {
                while (sheet.getLastRowNum() > 19) sheet.removeRow(sheet.getRow(sheet.getLastRowNum()));
            }
            var row = book.getSheet("Transactions").getRow(19);
            var type = row.getCell(0);
            type.setCellValue("yyyyy");
            assertInvalidType(book);
            type.setBlank();
            row.getCell(1).setCellValue("Receipt");
            assertInvalidType(book);
            type.setCellFormula("\"Voucher\"");
            assertInvalidType(book);
            type.setBlank();
            type.setCellValue("Line");
            assertThatThrownBy(() -> preview(book)).hasMessage("migration.error.block");
        }
    }

    private static void assertInvalidType(XSSFWorkbook book) {
        var issue = catchThrowableOfType(BranchMigrationReader.Invalid.class, () -> preview(book));
        assertThat(issue).hasMessage("migration.error.rowType");
        assertThat(issue.sheet).isEqualTo("Transactions");
        assertThat(issue.row).isEqualTo(20);
        assertThat(issue.field).isEqualTo("A20");
    }

    @Test void previouslyDownloadedWorkbooksStillReadTheDerivedRowColumn() throws IOException {
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(workbook))) {
            book.getSheet("Start").getRow(0).getCell(1).setCellValue("MF-BRANCH-2");
            book.setSheetName(book.getSheetIndex("Transactions"), "Vouchers");
            var transactions = book.getSheet("Vouchers");
            transactions.getRow(4).getCell(0).setCellValue("Row");
            var header = transactions.getRow(5);
            header.getCell(0).setCellFormula("IF(B6<>\"\",\"Voucher\",IF(H6<>\"\",\"Line\",\"\"))");
            header.getCell(1).setCellValue("Receipt");
            header.getCell(2).setCellValue(CUTOFF);
            header.getCell(3).setCellValue("Old receipt");
            header.getCell(5).setCellValue(CASH.label());
            var line = transactions.getRow(6);
            line.getCell(0).setCellFormula("IF(B7<>\"\",\"Voucher\",IF(H7<>\"\",\"Line\",\"\"))");
            line.getCell(7).setCellValue("Ordinary");
            line.getCell(8).setCellValue(CAPITAL.label());
            line.getCell(15).setCellValue(25);
            var openings = book.getSheet("Opening balances");
            openings.getRow(5).getCell(3).setCellValue(25);
            openings.getRow(6).getCell(4).setCellValue(25);
            assertThat(preview(book).vouchers()).singleElement()
                .satisfies(v -> assertThat(v.total()).isEqualByComparingTo("25"));
        }
    }

    private static Preview preview(XSSFWorkbook book) throws IOException {
        var output = new ByteArrayOutputStream();
        book.write(output);
        return new BranchMigrationReader().read(output.toByteArray(), CATALOG, TICKET, CUTOFF);
    }
}
