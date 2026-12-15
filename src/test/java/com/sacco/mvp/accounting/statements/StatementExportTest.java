package com.sacco.mvp.accounting.statements;

import com.sacco.mvp.accounting.statements.dto.StatementModels.*;
import com.sacco.mvp.accounting.statements.service.*;
import com.sacco.mvp.service.ReportExportLimiter;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.ss.usermodel.CellType;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ReloadableResourceBundleMessageSource;
import java.io.*;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static com.sacco.mvp.accounting.statements.StatementCalculatorTest.*;
import static com.sacco.mvp.accounting.statements.StatementCalculatorTest.PERIOD;
import com.sacco.mvp.accounting.statements.controller.StatementController;
import com.sacco.mvp.security.AppUserPrincipal;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import static org.mockito.Mockito.*;

class StatementExportTest {
    final ReloadableResourceBundleMessageSource messages=new ReloadableResourceBundleMessageSource();
    StatementExportTest(){messages.setBasename("classpath:messages");messages.setDefaultEncoding("UTF-8");}
    final StatementPresentation presentation=new StatementPresentation(messages);
    final StatementExportService exporter=new StatementExportService(presentation,new ReportExportLimiter(1),new com.sacco.mvp.service.ApplicationClock("Africa/Nairobi"));
    Snapshot snapshot(){var bank=balance("ASSET","BANK","CURRENT_ASSETS","OPERATING","123.45","0","0");var capital=balance("EQUITY","CAPITAL","EQUITY","FINANCING","-123.45","0","0");var accounts=List.of(bank,capital);var c=StatementCalculator.calculate(accounts,List.of(),PERIOD);return new Snapshot(1,UUID.randomUUID(),PERIOD,OffsetDateTime.parse("2026-01-31T12:00:00+03:00"),"I","B","Synthetic institution","Test branch",accounts,c.position(),c.income(),c.cash(),c.equityColumns(),c.equity(),c.checks());}
    @Test void pdfUsesReferenceTypographyAndNeverExportsDetailsControls()throws Exception{
        var s=snapshot();for(var locale:List.of(Locale.ENGLISH,Locale.forLanguageTag("sw"))){var doc=presentation.document(s,Kind.POSITION,s.balances(),locale);byte[] bytes=exporter.export(s,doc,"PDF",locale);try(var pdf=Loader.loadPDF(bytes)){String text=new PDFTextStripper().getText(pdf);assertThat(text).contains("123.45",s.institutionName()).doesNotContain("Details");assertThat(pdf.getPage(0).getMediaBox().getHeight()).isGreaterThan(pdf.getPage(0).getMediaBox().getWidth());}}
    }
    @Test void excelHasNumericAmountsPrintSettingsAndNoDetailsOrFormulas()throws Exception{
        var s=snapshot();var doc=presentation.document(s,Kind.TRIAL,s.balances(),Locale.ENGLISH);try(var book=new XSSFWorkbook(new ByteArrayInputStream(exporter.export(s,doc,"XLSX",Locale.ENGLISH)))){
            var sheet=book.getSheetAt(0);assertThat(sheet.getPrintSetup().getLandscape()).isTrue();assertThat(sheet.getPaneInformation().isFreezePane()).isTrue();boolean found=false;
            for(var row:sheet)for(var cell:row){assertThat(cell.getCellType()).isNotEqualTo(CellType.FORMULA);if(cell.getCellType()==CellType.STRING)assertThat(cell.getStringCellValue()).doesNotContain("Details");if(cell.getCellType()==CellType.NUMERIC&&cell.getNumericCellValue()==123.45)found=true;}
            assertThat(found).isTrue();assertThat(book.getFontAt(0).getFontName()).isNotNull();assertThat(sheet.getRow(7).getLastCellNum()).isEqualTo((short)7);
        }
    }
    @Test void investmentDetailsSelectTheExactMappedAccounts(){var s=snapshot();var line=s.position().stream().filter(r->!r.accounts().isEmpty()).findFirst().orElseThrow();var service=new StatementService(null,null,null,null,null,null,null,null);assertThat(service.selected(s,Kind.POSITION,line.key())).extracting(Balance::id).containsExactlyElementsOf(line.accounts());assertThatThrownBy(()->service.selected(s,Kind.POSITION,"foreign-line")).hasMessage("fs.error.selection");}
    @Test void incomeTaxAndProfitFiguresMatchPreviewPrintPdfAndExcel()throws Exception {
        var income=balance("INCOME","INCOME","INCOME","OPERATING","0","0","210.33");
        var expense=balance("EXPENSE","OTHER","EXPENSE","OPERATING","0","20.22","0");
        var tax=taxBalance(expense,"30.05","0","0","0");
        var balances=List.of(income,expense,tax);
        var calculated=StatementCalculator.calculate(balances,List.of(),PERIOD);
        var base=snapshot();
        var s=new Snapshot(7,base.id(),PERIOD,base.generatedAt(),"I","B",base.institutionName(),base.branchName(),
            balances,calculated.position(),calculated.income(),calculated.cash(),List.of(),List.of(),calculated.checks());
        var service=mock(StatementService.class);var actor=mock(AppUserPrincipal.class);
        when(service.get(eq(actor),eq(s.id()),eq(Kind.INCOME),isNull(),anyBoolean())).thenReturn(new Run(s.id(),PERIOD.from(),PERIOD.through(),s.generatedAt(),false,false,s));
        when(service.artifact(eq(actor),eq(s.id()),eq(Kind.INCOME),anyString(),anyString())).thenReturn(Optional.empty());
        when(service.retain(eq(actor),eq(s.id()),eq(Kind.INCOME),anyString(),anyString(),any())).thenAnswer(i->i.getArgument(5));
        var controller=new StatementController(service,presentation,exporter,new com.sacco.mvp.service.ApplicationClock("Africa/Nairobi"));
        for(var locale:List.of(Locale.ENGLISH,Locale.forLanguageTag("sw"))) {
            var preview=new ExtendedModelMap();var print=new ExtendedModelMap();
            assertThat(controller.preview(actor,s.id(),Kind.INCOME,"",null,preview,locale)).endsWith("/preview");
            assertThat(controller.print(actor,s.id(),Kind.INCOME,Kind.POSITION,null,null,print,locale,new MockHttpServletResponse())).endsWith("/print");
            var document=(StatementPresentation.Document)preview.get("document");
            assertThat(print.get("document")).isEqualTo(document);
            var totals=document.rows().subList(document.rows().size()-3,document.rows().size());
            assertThat(totals).extracting(row->row.cells().get(3).amount()).containsExactly(n("190.11"),n("30.05"),n("160.06"));
            assertThat(totals).extracting(row->row.cells().get(4).text()).containsExactly("0.00",
                locale.getLanguage().equals("sw")?"Inasubiri":"Pending",presentation.label("fs.unavailable",locale));

            var pdfBytes=controller.export(actor,s.id(),Kind.INCOME,"PDF",false,Kind.POSITION,null,null,locale).getBody();
            try(var pdf=Loader.loadPDF(pdfBytes)) {
                var text=new PDFTextStripper().getText(pdf).replaceAll("\\s+"," ");
                for(var row:totals)assertThat(text).contains(row.cells().get(1).text()+" "+row.cells().get(3).text()+" "+row.cells().get(4).text());
            }
            var excel=controller.export(actor,s.id(),Kind.INCOME,"XLSX",false,Kind.POSITION,null,null,locale).getBody();
            try(var book=new XSSFWorkbook(new ByteArrayInputStream(excel))) {
                for(var expected:totals) {
                    var row=java.util.stream.StreamSupport.stream(book.getSheetAt(0).spliterator(),false)
                        .filter(r->r.getCell(1)!=null && r.getCell(1).getCellType()==CellType.STRING
                            && r.getCell(1).getStringCellValue().equals(expected.cells().get(1).text())).findFirst().orElseThrow();
                    assertThat(row.getCell(3).getNumericCellValue()).isEqualTo(expected.cells().get(3).amount().doubleValue());
                    assertThat(new org.apache.poi.ss.usermodel.DataFormatter(Locale.ENGLISH).formatCellValue(row.getCell(4)))
                        .isEqualTo(expected.cells().get(4).text());
                }
            }
        }
    }
    @Test void eachStatementExportsSeparatelyWithoutDetails()throws Exception {
        var s=snapshot();
        for(var kind:List.of(Kind.POSITION,Kind.INCOME,Kind.CASH_FLOW,Kind.EQUITY,Kind.NOTES,Kind.TRIAL)) {
            var document=presentation.document(s,kind,s.balances(),Locale.ENGLISH);
            try(var pdf=Loader.loadPDF(exporter.export(s,document,"PDF",Locale.ENGLISH))) {
                assertThat(pdf.getNumberOfPages()).isGreaterThanOrEqualTo(1);assertThat(new PDFTextStripper().getText(pdf)).doesNotContain("Details");
            }
            try(var book=new XSSFWorkbook(new ByteArrayInputStream(exporter.export(s,document,"XLSX",Locale.ENGLISH)))) {
                assertThat(book.getNumberOfSheets()).isEqualTo(1);assertThat(book.getPrintArea(0)).isNotBlank();
            }
        }
    }
    @Test void printUsesFullScopedLedgerAndRequiresExportPermission(){
        var s=snapshot();var account=s.balances().getFirst();var actor=mock(AppUserPrincipal.class);
        var service=mock(StatementService.class);var clock=new com.sacco.mvp.service.ApplicationClock("Africa/Nairobi");
        var controller=new StatementController(service,presentation,exporter,clock);
        var run=new Run(s.id(),s.parameters().from(),s.parameters().through(),s.generatedAt(),false,true,s);
        when(service.get(actor,s.id(),Kind.LEDGER,null,true)).thenReturn(run);
        var activity=java.util.stream.IntStream.range(0,35).mapToObj(i->new Activity(UUID.randomUUID(),PERIOD.from(),"JV-"+i,"Investment transaction",n("1"),n("0"),n(Integer.toString(i+1)),null)).toList();
        when(service.ledgerExport(actor,run,account.id())).thenReturn(activity.stream().map(a->new LedgerRow(account.id(),a)).toList());
        var model=new ExtendedModelMap();
        assertThat(controller.print(actor,s.id(),Kind.LEDGER,Kind.POSITION,null,account.id(),model,Locale.ENGLISH,new MockHttpServletResponse())).isEqualTo("accounting/statements/print");
        verify(service).get(actor,s.id(),Kind.LEDGER,null,true);verify(service).ledgerExport(actor,run,account.id());
        var document=(StatementPresentation.Document)model.get("document");
        assertThat(document.rows()).hasSize(37);
        assertThat(document.rows().get(35).cells().get(2).text()).isEqualTo("JV-34");
        doThrow(new AccessDeniedException("Export denied")).when(service).get(actor,s.id(),Kind.LEDGER,null,true);
        clearInvocations(service);
        assertThatThrownBy(()->controller.print(actor,s.id(),Kind.LEDGER,Kind.POSITION,null,account.id(),new ExtendedModelMap(),Locale.ENGLISH,new MockHttpServletResponse())).isInstanceOf(AccessDeniedException.class);
        verify(service,never()).activityExport(any(),any(),any());
    }
    @Test void individualPdfTextStaysInsideEveryPage()throws Exception{
        var s=snapshot();var documents=new ArrayList<StatementPresentation.Document>();
        for(var kind:List.of(Kind.POSITION,Kind.INCOME,Kind.CASH_FLOW,Kind.EQUITY,Kind.NOTES,Kind.TRIAL))documents.add(presentation.document(s,kind,s.balances(),Locale.ENGLISH));
        documents.add(presentation.ledger(s,s.balances().getFirst(),List.of(),Locale.ENGLISH));
        for(var document:documents)try(var pdf=Loader.loadPDF(exporter.export(s,document,"PDF",Locale.ENGLISH))){
            new PDFTextStripper(){
                float pageWidth;
                @Override protected void startPage(org.apache.pdfbox.pdmodel.PDPage page)throws IOException{pageWidth=page.getCropBox().getWidth();super.startPage(page);}
                @Override protected void processTextPosition(org.apache.pdfbox.text.TextPosition text){
                    assertThat(text.getXDirAdj()).isGreaterThanOrEqualTo(20);
                    assertThat(text.getXDirAdj()+text.getWidthDirAdj()).isLessThanOrEqualTo(pageWidth-20);
                    super.processTextPosition(text);
                }
            }.getText(pdf);
            if(document.style().equals("trial"))assertThat(pdf.getPage(0).getMediaBox().getWidth()).isGreaterThan(pdf.getPage(0).getMediaBox().getHeight());
        }
    }
    @Test void ledgerAccountAndVoucherNumbersMatchAcrossPreviewPdfAndExcelInBothLanguages()throws Exception{
        var s=snapshot();var account=s.balances().getFirst();
        String receiptUrl="/finance/vouchers/receipts/"+UUID.randomUUID();
        var activity=List.of(new Activity(UUID.randomUUID(),PERIOD.from(),"RV-2026-00000123","Loan transaction",n("10"),n("0"),n("10"),receiptUrl),
            new Activity(UUID.randomUUID(),PERIOD.from(),"PV-2026-00000045","Client transaction",n("0"),n("2"),n("8"),null),
            new Activity(UUID.randomUUID(),PERIOD.from(),null,"Unlinked transaction",n("1"),n("0"),n("9"),null));
        for(var locale:List.of(Locale.ENGLISH,Locale.forLanguageTag("sw"))){
            var document=presentation.ledger(s,account,activity,locale);String heading=presentation.label("fs.accountNumber",locale);
            String voucherHeading=locale.getLanguage().equals("sw")?"Namba ya vocha / risiti":"Voucher / receipt number";
            assertThat(document.columns().subList(1,3)).extracting(StatementPresentation.Column::label).containsExactly(heading,voucherHeading);
            assertThat(document.rows()).extracting(r->r.cells().get(1).text()).containsExactly("",account.code(),account.code(),account.code(),"");
            assertThat(document.rows()).extracting(r->r.cells().get(2).text()).containsExactly("","RV-2026-00000123","PV-2026-00000045","","");
            assertThat(document.rows().get(1).cells()).filteredOn(cell->cell.href()!=null).singleElement()
                .satisfies(cell->{assertThat(cell.text()).isEqualTo("RV-2026-00000123");assertThat(cell.href()).isEqualTo(receiptUrl);});
            assertThat(document.rows().get(2).cells()).allMatch(cell->cell.href()==null);
            assertThat(document.rows().get(3).cells().get(4).amount()).isEqualByComparingTo("1.00");
            assertThat(document.rows().get(3).cells().get(6).amount()).isEqualByComparingTo(account.opening().add(n("9")));
            try(var pdf=Loader.loadPDF(exporter.export(s,document,"PDF",locale))){
                String text=new PDFTextStripper().getText(pdf).replaceAll("\\s+"," ").toLowerCase(locale);
                assertThat(text).contains(heading.toLowerCase(locale),voucherHeading.toLowerCase(locale),"rv-2026-00000123","pv-2026-00000045",account.code().toLowerCase(locale)).doesNotContain(presentation.label("fs.reference",locale).toLowerCase(locale),presentation.label("fs.unavailable",locale).toLowerCase(locale));
            }
            try(var book=new XSSFWorkbook(new ByteArrayInputStream(exporter.export(s,document,"XLSX",locale)))){
                var numbers=new ArrayList<String>();for(var row:book.getSheetAt(0)){var cell=row.getCell(1);if(cell!=null&&cell.getCellType()==CellType.STRING)numbers.add(cell.getStringCellValue());}
                assertThat(numbers).contains(heading,account.code()).doesNotContain(presentation.label("fs.reference",locale),presentation.label("fs.unavailable",locale));
                var sheet=book.getSheetAt(0);int header=sheet.getPaneInformation().getHorizontalSplitPosition()-1;
                for(int row=header+2;row<=header+4;row++)assertThat(sheet.getRow(row).getCell(1).getStringCellValue()).isEqualTo(account.code());
                assertThat(sheet.getRow(header).getCell(2).getStringCellValue()).isEqualTo(voucherHeading);
                assertThat(sheet.getRow(header+2).getCell(2).getStringCellValue()).isEqualTo("RV-2026-00000123");
                assertThat(sheet.getRow(header+3).getCell(2).getStringCellValue()).isEqualTo("PV-2026-00000045");
                assertThat(sheet.getRow(header+4).getCell(2).getStringCellValue()).isEmpty();
            }
        }
    }
    @Test void asAtTitlesIncludeReportingDateAndExportsOmitTechnicalChecks()throws Exception{
        var s=snapshot();
        for(var locale:List.of(Locale.ENGLISH,Locale.forLanguageTag("sw")))for(var kind:List.of(Kind.POSITION,Kind.TRIAL)){
            var doc=presentation.document(s,kind,s.balances(),locale);
            assertThat(doc.asAt()).isTrue();
            assertThat(doc.title()).endsWith("31/01/2026");
            try(var pdf=Loader.loadPDF(exporter.export(s,doc,"PDF",locale))){
                assertThat(new PDFTextStripper().getText(pdf)).contains(doc.title().toUpperCase(locale),presentation.label("fs.outputNotice",locale),"31/01/2026","01/01/2025")
                        .doesNotContain(s.id().toString(),presentation.label("fs.check.coverage",locale));
            }
            try(var book=new XSSFWorkbook(new ByteArrayInputStream(exporter.export(s,doc,"XLSX",locale)))){
                var sheet=book.getSheetAt(0);assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo(doc.title().toUpperCase(locale));
                for(var row:sheet)for(var cell:row)if(cell.getCellType()==CellType.STRING)
                    assertThat(cell.getStringCellValue()).doesNotContain(s.id().toString(),presentation.label("fs.check.coverage",locale));
            }
        }
    }
    @Test void equityUsesDatedMovementRowsAndConsistentNumericExports()throws Exception{
        var base=snapshot();var components=List.of("account:Owner capital","fs.retainedEarnings");
        var movements=List.of(
            new EquityRow("fs.opening",Map.of(components.get(0),n("50"),components.get(1),n("20")),n("70"),true),
            new EquityRow("fs.surplus",Map.of(components.get(0),n("0"),components.get(1),n("15")),n("15"),false),
            new EquityRow("fs.movement.DISTRIBUTION",Map.of(components.get(0),n("0"),components.get(1),n("-5")),n("-5"),false),
            new EquityRow("fs.movement.CONTRIBUTION",Map.of(components.get(0),n("10"),components.get(1),n("0")),n("10"),false),
            new EquityRow("fs.closing",Map.of(components.get(0),n("60"),components.get(1),n("30")),n("90"),true));
        var s=new Snapshot(3,base.id(),base.parameters(),base.generatedAt(),"I","B",base.institutionName(),base.branchName(),base.balances(),base.position(),base.income(),base.cashFlow(),components,movements,base.checks(),null,movements,List.of());
        for(var locale:List.of(Locale.ENGLISH,Locale.forLanguageTag("sw"))){
            var doc=presentation.document(s,Kind.EQUITY,s.balances(),locale);
            assertThat(doc.title()).isEqualTo(presentation.label("fs.equity.referenceTitle",locale));
            assertThat(presentation.equityPeriod(s,locale)).contains("2026");
            assertThat(doc.columns().getFirst().label()).isEmpty();
            assertThat(doc.rows().getFirst().heading()).isFalse();assertThat(doc.rows().getFirst().total()).isFalse();
            assertThat(doc.rows().getFirst().cells().getFirst().text()).startsWith(presentation.label("fs.equity.balanceAt",locale));
            assertThat(doc.rows().get(1).cells().get(1).text()).isEmpty();
            assertThat(doc.rows().get(2).cells().get(2).text()).isEqualTo("(5.00)");
            assertThat(doc.rows().get(4).total()).isTrue();assertThat(doc.rows().get(4).cells().getLast().amount()).isEqualByComparingTo("90");
            assertThat(doc.rows()).hasSize(11);
            try(var pdf=Loader.loadPDF(exporter.export(s,doc,"PDF",locale))){
                assertThat(pdf.getNumberOfPages()).isEqualTo(1);var text=new PDFTextStripper().getText(pdf);
                assertThat(text).contains("Owner capital","(5.00)","90.00");assertThat(text).contains(doc.title(),presentation.equityPeriod(s,locale));assertThat(text.indexOf(s.institutionName())).isGreaterThan(text.indexOf(doc.title()));
            }
            try(var book=new XSSFWorkbook(new ByteArrayInputStream(exporter.export(s,doc,"XLSX",locale)))){
                var sheet=book.getSheetAt(0);assertThat(sheet.getNumMergedRegions()).isEqualTo(1);assertThat(sheet.getMergedRegion(0).getFirstRow()).isEqualTo(0);
                assertThat(sheet.getRow(7).getCell(2).getNumericCellValue()).isEqualTo(-5);
                int headerRow=sheet.getPaneInformation().getHorizontalSplitPosition()-1;
                for(int column=1;column<doc.columns().size();column++){
                    assertThat(sheet.getRow(headerRow).getCell(column).getCellStyle().getAlignment())
                        .isEqualTo(sheet.getRow(7).getCell(column).getCellStyle().getAlignment())
                        .isEqualTo(org.apache.poi.ss.usermodel.HorizontalAlignment.RIGHT);
                }
                assertThat(sheet.getRow(6).getCell(1).getCellStyle().getDataFormatString()).endsWith(";\"\"");
                assertThat(sheet.getRow(7).getCell(2).getCellStyle().getBorderBottom()).isEqualTo(org.apache.poi.ss.usermodel.BorderStyle.THIN);
                assertThat(book.getFontAt(sheet.getRow(0).getCell(0).getCellStyle().getFontIndex()).getColor()).isEqualTo(org.apache.poi.ss.usermodel.IndexedColors.RED.getIndex());
                assertThat(sheet.getRow(0).getCell(0).getCellStyle().getBorderBottom()).isEqualTo(org.apache.poi.ss.usermodel.BorderStyle.NONE);
            }
        }
    }

}
