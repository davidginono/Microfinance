package com.sacco.mvp.clients.onboarding.service;

import com.sacco.mvp.clients.onboarding.dto.ClientImport.*;
import com.sacco.mvp.service.EmployeeNumber;
import com.sacco.mvp.service.TanzaniaPhoneNumber;
import com.sacco.mvp.support.WorkbookArchive;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbookType;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.util.*;

@Component
@RequiredArgsConstructor
public class ClientImportWorkbook {
    static final int MAX_ROWS = 100;
    static final int MAX_BYTES = 1024 * 1024;
    private final MessageSource messages;

    public byte[] template(Locale locale) {
        try (var book = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var sheet = book.createSheet(messages.getMessage("kyc.title", null, locale));
            var header = sheet.createRow(0);
            var text = book.createCellStyle();
            text.setDataFormat(book.createDataFormat().getFormat("@"));
            var bold = book.createFont();
            bold.setBold(true);
            var heading = book.createCellStyle();
            heading.setFont(bold);
            for (var column : Column.values()) {
                int index = column.ordinal();
                sheet.setDefaultColumnStyle(index, text);
                sheet.setColumnWidth(index, (column == Column.EMAIL ? 36 : 22) * 256);
                var cell = header.createCell(index);
                cell.setCellStyle(heading);
                cell.setCellValue(messages.getMessage(column.getLabel(), null, locale));
            }
            sheet.createFreezePane(0, 1);
            book.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public List<Row> read(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > MAX_BYTES) throw invalidFile();
        try (var stream = file.getInputStream()) {
            byte[] bytes = stream.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw invalidFile();
            WorkbookArchive.checkArchive(bytes, 2 * MAX_BYTES);
            try (var book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                if (book.getWorkbookType() != XSSFWorkbookType.XLSX || book.getNumberOfSheets() != 1
                        || !book.getExternalLinksTable().isEmpty()) throw invalidFile();
                var sheet = book.getSheetAt(0);
                if (sheet.getLastRowNum() > MAX_ROWS || !(headers(sheet.getRow(0), Locale.ENGLISH)
                        || headers(sheet.getRow(0), Locale.forLanguageTag("sw")))) throw invalidFile();
                var rows = new ArrayList<Row>();
                for (var source : sheet) {
                    if (source.getRowNum() == 0) continue;
                    if (source.getLastCellNum() > Column.values().length) throw invalidFile();
                    var values = new ArrayList<String>();
                    var issues = new ArrayList<Issue>();
                    boolean hasValue = false;
                    for (var column : Column.values()) {
                        Cell cell = source.getCell(column.ordinal());
                        String value = "";
                        if (cell != null && cell.getCellType() != CellType.BLANK) {
                            if (cell.getCellType() == CellType.STRING) value = cell.getStringCellValue().strip();
                            else {
                                hasValue = true;
                                issues.add(new Issue(column, "clientImport.textOnly", null));
                            }
                        }
                        hasValue |= !value.isEmpty();
                        values.add(value);
                    }
                    if (!hasValue) continue;
                    for (var column : Column.values()) {
                        if (issues.stream().anyMatch(issue -> issue.column() == column)) continue;
                        int i = column.ordinal();
                        try {
                            values.set(i, normalize(column, values.get(i)));
                        } catch (IllegalArgumentException e) {
                            issues.add(new Issue(column, e.getMessage(), null));
                        }
                    }
                    rows.add(new Row(source.getRowNum() + 1, List.copyOf(values), issues, false));
                }
                if (rows.isEmpty()) throw invalidFile();
                return rows;
            }
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("clientImport.invalidFile", e);
        }
    }

    private boolean headers(org.apache.poi.ss.usermodel.Row row, Locale locale) {
        if (row == null || row.getLastCellNum() != Column.values().length) return false;
        for (var column : Column.values()) {
            Cell cell = row.getCell(column.ordinal());
            if (cell == null || cell.getCellType() != CellType.STRING ||
                    !messages.getMessage(column.getLabel(), null, locale).equals(cell.getStringCellValue())) return false;
        }
        return true;
    }

    private static String normalize(Column column, String value) {
        if (value.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("clientImport.invalidValue");
        return switch (column) {
            case FIRST, MIDDLE, LAST -> {
                OnboardingService.validateNamePart(value, column.getLabel().substring("kyc.field.".length()), column != Column.MIDDLE);
                yield value;
            }
            case PHONE -> {
                String phone = TanzaniaPhoneNumber.normalizeOptional(value);
                if (phone == null || value.length() > 16 || !value.matches("[+()0-9 -]+"))
                    throw new IllegalArgumentException("kyc.error.phone");
                yield phone;
            }
            case EMAIL -> {
                OnboardingService.validateEmail(value);
                yield value.toLowerCase(Locale.ROOT);
            }
            case EMPLOYEE -> Objects.toString(EmployeeNumber.normalize(value), "");
        };
    }

    private static IllegalArgumentException invalidFile() { return new IllegalArgumentException("clientImport.invalidFile"); }
}
