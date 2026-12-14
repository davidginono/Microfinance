package com.sacco.mvp.clients.onboarding;

import com.sacco.mvp.clients.onboarding.dto.ClientImport.*;
import com.sacco.mvp.clients.onboarding.service.ClientImportWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.mock.web.MockMultipartFile;
import java.io.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class ClientImportWorkbookTest {
    final ClientImportWorkbook workbook;
    ClientImportWorkbookTest() {
        var messages = new ResourceBundleMessageSource();
        messages.setBasename("messages");
        messages.setDefaultEncoding("UTF-8");
        workbook = new ClientImportWorkbook(messages);
    }
    @Test void bilingualTemplateKeepsIdentifiersAsTextAndChecksEachField() throws IOException {
        for (var locale : List.of(Locale.ENGLISH, Locale.forLanguageTag("sw"))) {
            try (var book = new XSSFWorkbook(new ByteArrayInputStream(workbook.template(locale)))) {
                var sheet = book.getSheetAt(0);
                assertThat(sheet.getColumnStyle(3).getDataFormatString()).isEqualTo("@");
                assertThat(sheet.getColumnStyle(5).getDataFormatString()).isEqualTo("@");
                var row = sheet.createRow(1);
                row.createCell(0).setCellFormula("1+1");
                row.createCell(2).setCellValue("Example");
                row.createCell(3).setCellValue(712345678);
                row.createCell(4).setCellValue("invalid");
                row.createCell(5).setCellValue("0014");
                var parsed = workbook.read(upload(book)).getFirst();
                assertThat(parsed.number()).isEqualTo(2);
                assertThat(parsed.value(Column.EMPLOYEE)).isEqualTo("0014");
                assertThat(parsed.issues()).extracting(Issue::column).containsExactly(Column.FIRST, Column.PHONE, Column.EMAIL);
                sheet.createRow(101).createCell(0).setCellValue("Overflow");
                assertThatThrownBy(() -> workbook.read(upload(book))).hasMessage("clientImport.invalidFile");
            }
        }
    }

    private MockMultipartFile upload(XSSFWorkbook book) throws IOException {
        var bytes = new ByteArrayOutputStream();
        book.write(bytes);
        return new MockMultipartFile("file",bytes.toByteArray());
    }
}
