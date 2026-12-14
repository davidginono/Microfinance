package com.sacco.mvp.accounting.batch.service;

import com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.*;
import com.sacco.mvp.accounting.management.dto.ManagementReports.*;
import com.sacco.mvp.accounting.management.service.ManagementReportExcel;
import com.sacco.mvp.accounting.reports.AccountingReportWorkbook;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbookType;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.*;
import java.util.*;

import static com.sacco.mvp.accounting.batch.service.ReceiptBatchWorkbook.*;
import static com.sacco.mvp.support.WorkbookArchive.checkArchive;

@Component @RequiredArgsConstructor
public class ExpectedRepaymentWorkbook {
    private static final String FORMAT = "EXPECTED_REPAYMENTS_V1";
    private static final int HEADER = 2, PAID = 10, PAYMENT_DATE = 11, PAYER = 12, INSTALMENT = 13, BORROWER = 14;
    public static final int MAX_INSTALMENTS = 5000;
    private final MessageSource messages;
    private final ManagementReportExcel excel;

    private List<String> headings(Locale locale) {
        var labels = new ArrayList<String>();
        for (var column : com.sacco.mvp.accounting.management.dto.ManagementReports.columns(Kind.EXPECTED_REPAYMENTS))
            labels.add(label("management.field." + column.key(),locale));
        for (var key : List.of("management.productSearch","batch.sheet.paid","batch.sheet.paymentDate","batch.sheet.payer"))
            labels.add(label(key,locale));
        labels.add("Instalment ID");
        labels.add("Borrower ID");
        return labels;
    }

    public byte[] write(UUID batch, Result report, Locale locale) {
        require(report.kind() == Kind.EXPECTED_REPAYMENTS && report.count() == report.rows().size()
            && report.count() <= MAX_INSTALMENTS, "expectedLimit");
        try (var book = new AccountingReportWorkbook("Courier New","Times New Roman")) {
            var sheet = book.sheet(label("batch.sheet.sheet",locale), BORROWER + 1, true, PrintSetup.A3_PAPERSIZE);
            sheet.setColumnWidth(2, 36 * 256);
            sheet.setColumnWidth(9, 30 * 256);
            book.caption(sheet.createRow(0),0,label("batch.sheet.expected",locale),true);
            var context = sheet.getRow(0);
            book.caption(context,2,report.branch() + " · " + report.parameters().from() + " – " + report.parameters().through(),false);
            book.caption(context,INSTALMENT,FORMAT,false);
            book.caption(context,BORROWER,batch.toString(),false);
            book.caption(sheet.createRow(1),0,label("batch.sheet.expectedInstructions",locale),false);
            sheet.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(1,1,0,9));
            book.headers(sheet, headings(locale));
            var workbook = sheet.getWorkbook();
            var entryStyle = workbook.createCellStyle();
            entryStyle.setDataFormat(workbook.createDataFormat().getFormat("@"));
            entryStyle.setFillForegroundColor(IndexedColors.LIGHT_YELLOW.getIndex());
            entryStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            for (var row : report.rows()) {
                var values = new ArrayList<Object>();
                for (var column : report.columns()) {
                    var value = row.get(column.key());
                    values.add(value instanceof java.sql.Date date ? date.toLocalDate() : value);
                }
                values.add(row.get("groupName"));
                book.row(sheet,values,Set.of(5,6,7,8),false);
                var entry = sheet.getRow(sheet.getLastRowNum());
                for (int col = PAID; col <= PAYER; col++) entry.createCell(col).setCellStyle(entryStyle);
                entry.createCell(INSTALMENT).setCellValue(row.get("instalmentId").toString());
                entry.createCell(BORROWER).setCellValue(Objects.toString(row.get("borrowerId"),""));
            }
            sheet.setColumnHidden(INSTALMENT,true);
            sheet.setColumnHidden(BORROWER,true);
            book.filter(sheet,HEADER,BORROWER + 1);
            sheet.createFreezePane(2,HEADER + 1);
            excel.reportSheet(book,report,locale);
            byte[] bytes = book.bytes();
            require(bytes.length <= MAX_BYTES,"expectedLimit");
            return bytes;
        }
    }

    public ExpectedEntries read(UUID batch, LocalDate sharedDate, byte[] content) {
        require(content.length > 0 && content.length <= MAX_BYTES, "importFile");
        require(sharedDate != null, "importDate");
        try {
            checkArchive(content, 12 * 1024 * 1024);
            try (var book = new XSSFWorkbook(new ByteArrayInputStream(content))) {
                require(book.getWorkbookType() == XSSFWorkbookType.XLSX && book.getNumberOfSheets() == 2
                    && book.getExternalLinksTable().isEmpty(), "importFile");
                var sheet = book.getSheetAt(0);
                var context = sheet.getRow(0);
                require(context != null && FORMAT.equals(text(context.getCell(INSTALMENT),40)), "importHeaders");
                require(batch.toString().equals(text(context.getCell(BORROWER),36)), "importBatch");
                var header = sheet.getRow(HEADER);
                require(header != null && header.getLastCellNum() == BORROWER + 1, "importHeaders");
                var titles = new ArrayList<String>();
                for (int col=0; col<=BORROWER; col++) titles.add(text(header.getCell(col),120));
                require(headings(Locale.ENGLISH).equals(titles) || headings(Locale.forLanguageTag("sw")).equals(titles),"importHeaders");
                require(sheet.getLastRowNum() <= HEADER + MAX_INSTALMENTS,"expectedLimit");
                var paid = new ArrayList<ImportRow>();
                int unpaid = 0, unreviewed = 0;
                for (int index=HEADER+1; index<=sheet.getLastRowNum(); index++) {
                    var row = sheet.getRow(index);
                    if (row == null) continue;
                    try {
                        if (blank(row.getCell(PAID))) {
                            if (!blank(row.getCell(INSTALMENT))) unreviewed++;
                            continue;
                        }
                        require(row.getLastCellNum() <= BORROWER + 1, "importRow");
                        var received = amount(row.getCell(PAID),true);
                        if (received.signum() == 0) {
                            require(!blank(row.getCell(INSTALMENT)), "importRow");
                            unpaid++;
                            continue;
                        }
                        paid.add(new ImportRow(index+1,text(row.getCell(1),80),received,
                            blank(row.getCell(PAYMENT_DATE)) ? sharedDate : date(row.getCell(PAYMENT_DATE)),
                            null,UUID.fromString(text(row.getCell(BORROWER),36)),text(row.getCell(PAYER),160),
                            UUID.fromString(text(row.getCell(INSTALMENT),36)),date(row.getCell(4))));
                    } catch (IllegalArgumentException | DateTimeException failure) {
                        throw new ImportRowError("batch.error.importRow",index+1);
                    }
                }
                return new ExpectedEntries(List.copyOf(paid),unpaid,unreviewed);
            }
        } catch (IllegalArgumentException failure) {
            throw failure;
        } catch (IOException | RuntimeException failure) {
            throw new IllegalArgumentException("batch.error.importFile",failure);
        }
    }

    private String label(String key, Locale locale) { return messages.getMessage(key,null,locale); }
}
