package com.sacco.mvp.accounting.batch;

import com.sacco.mvp.accounting.batch.controller.ReceiptBatchSpreadsheetController.DuePeriod;
import com.sacco.mvp.accounting.batch.dto.ReceiptBatchDtos.ImportRowError;
import com.sacco.mvp.accounting.batch.service.ExpectedRepaymentWorkbook;
import com.sacco.mvp.accounting.management.dto.ManagementReports;
import com.sacco.mvp.accounting.management.dto.ManagementReports.*;
import com.sacco.mvp.accounting.management.service.ManagementReportExcel;
import com.sacco.mvp.service.ApplicationClock;
import com.sacco.mvp.service.ReportExportLimiter;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.support.ResourceBundleMessageSource;

import java.io.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExpectedRepaymentWorkbookTest {
    private final UUID batch = UUID.randomUUID(), client = UUID.randomUUID();
    private final LocalDate day = LocalDate.of(2024,2,29);
    private final OffsetDateTime cutoff = day.atStartOfDay().atOffset(ZoneOffset.ofHours(3));
    private final ExpectedRepaymentWorkbook workbook;

    ExpectedRepaymentWorkbookTest() {
        var messages = new ResourceBundleMessageSource();
        messages.setBasename("messages");
        messages.setDefaultEncoding("UTF-8");
        var clock = mock(ApplicationClock.class);
        when(clock.now()).thenReturn(cutoff);
        workbook = new ExpectedRepaymentWorkbook(messages,new ManagementReportExcel(messages,new ReportExportLimiter(1),clock));
    }

    @Test void calendarPeriodsUseInclusiveBoundaries() {
        var sunday = LocalDate.of(2023,1,1);
        var week = DuePeriod.WEEK.parameters(sunday,cutoff,null,null,null);
        assertThat(week.from()).isEqualTo("2022-12-26");
        assertThat(week.through()).isEqualTo(sunday);
        assertThat(DuePeriod.MONTH.parameters(day,cutoff,null,null,null).through()).isEqualTo(day);
        assertThat(DuePeriod.YEAR.parameters(day,cutoff,null,null,null).through()).isEqualTo("2024-12-31");
        assertThat(DuePeriod.DAY.parameters(day,cutoff,null,null,null).from()).isEqualTo(day);
    }

    private Result report(int count) {
        var kind = Kind.EXPECTED_REPAYMENTS;
        var rows = new ArrayList<Map<String,Object>>();
        for(int index=0;index<count;index++) {
            var row = new HashMap<String,Object>();
            row.put("groupName","Business");row.put("clientNumber","001");row.put("loanId","00042");
            row.put("name","Test client");row.put("phone","0750000000");row.put("borrowerId",client);
            row.put("instalmentId",UUID.randomUUID());row.put("dueDate",day.plusDays(index%31));
            row.put("principalBalance",new BigDecimal("9007199254740993.23"));
            row.put("principalDue",new BigDecimal("90"));row.put("interestDue",BigDecimal.TEN);row.put("expectedTotal",new BigDecimal("100"));
            rows.add(row);
        }
        var totals=Map.of("principalDue",BigDecimal.valueOf(90L*count),"interestDue",BigDecimal.valueOf(10L*count),"expectedTotal",BigDecimal.valueOf(100L*count));
        return new Result(kind,DuePeriod.MONTH.parameters(day,cutoff,null,null,null),"Institution","Branch",
            ManagementReports.columns(kind),rows,List.of(new Group("Business",count,totals)),totals,count,1,false,"","");
    }

    @ParameterizedTest @ValueSource(strings={"en","sw"})
    void importsOnlyActualAmountsAndKeepsReportFacts(String language) throws Exception {
        var source=report(4);
        byte[] bytes=workbook.write(batch,source,Locale.forLanguageTag(language));
        var untouched=workbook.read(batch,day,bytes);
        assertThat(untouched.paid()).isEmpty();
        assertThat(untouched.unreviewed()).isEqualTo(4);
        assertThatThrownBy(()->workbook.read(UUID.randomUUID(),day,bytes)).hasMessage("batch.error.importBatch");
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(bytes));var output=new ByteArrayOutputStream()){
            var sheet=book.getSheetAt(0);
            assertThat(book.getNumberOfSheets()).isEqualTo(2);
            assertThat((Iterable<org.apache.poi.ss.usermodel.Cell>)sheet.getRow(2)).noneMatch(cell->cell.toString().toLowerCase(Locale.ROOT).matches(".*(reference|rejea).*"));
            assertThat(sheet.getRow(3).getCell(5).getStringCellValue()).isEqualTo("9007199254740993.23");
            sheet.getRow(3).getCell(10).setCellValue("35.05");
            sheet.getRow(4).getCell(10).setCellValue(0);
            sheet.getRow(5).getCell(10).setCellValue(10.25);
            sheet.getRow(5).getCell(11).setCellValue(day.minusDays(1).toString());
            sheet.getRow(5).getCell(12).setCellValue("Group payer");
            book.write(output);
            var entries=workbook.read(batch,day,output.toByteArray());
            assertThat(entries.unpaid()).isEqualTo(1);
            assertThat(entries.unreviewed()).isEqualTo(1);
            assertThat(entries.paid()).hasSize(2);
            var first=entries.paid().getFirst();
            assertThat(first.amount()).isEqualByComparingTo("35.05");
            assertThat(first.reference()).isNull();
            assertThat(first.loanNumber()).isEqualTo("00042");
            assertThat(first.clientId()).isEqualTo(client);
            assertThat(first.instalmentId()).isEqualTo(source.rows().getFirst().get("instalmentId"));
            assertThat(first.date()).isEqualTo(day);
            assertThat(entries.paid().getLast().date()).isEqualTo(day.minusDays(1));
            assertThat(entries.paid().getLast().payer()).isEqualTo("Group payer");
            sheet.getRow(3).getCell(10).setCellFormula("10+20");
            output.reset();book.write(output);
            assertThatThrownBy(()->workbook.read(batch,day,output.toByteArray())).isInstanceOfSatisfying(ImportRowError.class,e->assertThat(e.line()).isEqualTo(4));
        }
    }

    @Test void fullYearCanContainFiveThousandUnreviewedInstalments() {
        var file=workbook.write(batch,report(5000),Locale.ENGLISH);
        assertThat(workbook.read(batch,day,file).unreviewed()).isEqualTo(5000);
    }
}
