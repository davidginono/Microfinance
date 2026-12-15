package com.sacco.mvp.accounting.service;

import com.sacco.mvp.accounting.dto.VoucherDtos.*;
import com.sacco.mvp.accounting.reports.ThermalVoucherPdf;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import java.math.BigDecimal;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class ThermalVoucherPdfTest {
    private final ResourceBundleMessageSource messages = new ResourceBundleMessageSource();
    private final BigDecimal total = new BigDecimal("180000.00");
    private final Account bank = new Account(UUID.randomUUID(),"11101","Bank","BANK");
    private final Account other = new Account(UUID.randomUUID(),"41101","Office rent","OTHER");

    ThermalVoucherPdfTest() { messages.setBasename("messages"); messages.setDefaultEncoding("UTF-8"); }

    private Voucher voucher(Type type, String number, List<Transaction> rows) {
        return new Voucher(UUID.randomUUID(), number, type, LocalDate.of(2026,12,1),"Amina Test",number,"","",
                bank.id(),total,rows.size(),UUID.randomUUID(),UUID.randomUUID(),"A. Staff",
                OffsetDateTime.parse("2026-12-01T07:42:00Z"),null,null,"Example Microfinance","Main branch",rows);
    }

    @Test void paymentUsesReadableReceiptRowsOnThermalPaperAndSixColumnsOnlyOnA4() throws Exception {
        var amount = new BigDecimal("317500.00");
        var cash = new Account(UUID.randomUUID(), "1000-00", "Cash and bank accounts", "BANK");
        var petty = new Account(UUID.randomUUID(), "1010-00", "Petty cash", "CASH");
        var row = new Transaction(UUID.randomUUID(), 1, null, null, "Cash transfer", "TOTAL",
                "Head Office petty cash", amount, petty, cash);
        var payment = new Voucher(UUID.randomUUID(), "PV-EXAMPLE", Type.PAYMENT, LocalDate.of(2026,12,1),
                "Example payee", "PV-EXAMPLE", "Voucher narration", "", cash.id(), amount, 1, UUID.randomUUID(), UUID.randomUUID(),
                "A. Staff", OffsetDateTime.parse("2026-12-01T07:42:00Z"), null, null, "Example Microfinance", "Main branch", List.of(row));
        var service = new VoucherPdfService(messages, new com.sacco.mvp.service.ReportExportLimiter(1));
        for (var size : PaperSize.values()) {
            byte[] bytes = size == PaperSize.A4 ? service.render(payment, Locale.ENGLISH).bytes()
                    : service.renderThermal(payment, null, Locale.ENGLISH, size);
            try (var doc = Loader.loadPDF(bytes)) {
                float margin = size == PaperSize.A4 ? 22 : 4 * 72f / 25.4f;
                float scale = (size == PaperSize.A4 ? 551 : doc.getPage(0).getMediaBox().getWidth() - 2 * margin) / 619;
                var amounts = new ArrayList<Integer>();
                var codes = new ArrayList<Integer>();
                String text = new PDFTextStripper() {
                    @Override protected void writeString(String value, List<TextPosition> glyphs) throws java.io.IOException {
                        if (size != PaperSize.A4 && !value.isBlank())
                            assertThat(glyphs.getFirst().getFontSizeInPt()).isGreaterThanOrEqualTo(7f);
                        if (value.equals("317,500.00") || value.equals("0.00")) {
                            var last = glyphs.getLast();
                            amounts.add(Math.round((last.getXDirAdj() + last.getWidthDirAdj() - margin) / scale));
                        }
                        if (value.equals("1000-00") || value.equals("1010-00")
                                || (size != PaperSize.A4 && (value.startsWith("1000-00 ") || value.startsWith("1010-00 "))))
                            codes.add(Math.round((glyphs.getFirst().getXDirAdj() - margin) / scale));
                        super.writeString(value, glyphs);
                    }
                }.getText(doc);
                assertThat(text).contains("Petty cash").doesNotContain("MEMBER");
                if (size == PaperSize.A4) {
                    assertThat(text).contains("PARTICULARS", "ACCOUNT NO", "GENERAL LEDGER", "TOTAL",
                            "Head Office petty cash", "Cash and bank accounts", "Voucher narration");
                    assertThat(codes).containsExactly(201, 201);
                    assertThat(amounts).startsWith(523, 612, 523, 612, 523, 612);
                } else {
                    assertThat(text).contains("Account", "Debit", "Credit", "Total (TZS)", "Cash and bank", "accounts")
                            .doesNotContain("Type", "Amount", "GENERAL LEDGER", "PARTICULARS", "Head Office petty cash",
                                    "Cash transfer", "Voucher narration", cash.code(), petty.code());
                    assertThat(codes).isEmpty();
                    int debitEdge = Math.round(619 - (size == PaperSize.THERMAL_58 ? 44 : 52) / scale);
                    assertThat(amounts).containsExactly(619, debitEdge, debitEdge, 619);
                }
            }
            Files.write(Path.of("target", "payment-" + size + ".pdf"), bytes);
        }
    }

    @Test void splitReversalKeepsExactLargeAmountsAndFullAccountNamesOnNarrowPaper() throws Exception {
        var amount = new BigDecimal("9999999999999999.99");
        var account = new Account(UUID.randomUUID(),"5100-10-1000-9000","Office equipment and stationery","OTHER");
        var transaction = new Transaction(UUID.randomUUID(),1,null,null,"","TOTAL","Correct office expenses",amount,
                null,null,List.of(new Entry("CREDIT",other,BigDecimal.ONE),new Entry("DEBIT",bank,amount),
                new Entry("CREDIT",account,amount.subtract(BigDecimal.ONE))));
        var payment = new Voucher(UUID.randomUUID(),"PV-CORRECTION",Type.PAYMENT,LocalDate.of(2026,12,1),
                "Example payee","PV-ORIGINAL","","",bank.id(),amount,1,UUID.randomUUID(),UUID.randomUUID(),
                "A. Staff",OffsetDateTime.parse("2026-12-01T07:42:00Z"),UUID.randomUUID(),null,
                "Example Microfinance","Main branch",List.of(transaction));
        for (var size : List.of(PaperSize.THERMAL_58, PaperSize.THERMAL_80)) {
            try (var doc = Loader.loadPDF(ThermalVoucherPdf.render(payment,null,size,messages,Locale.ENGLISH))) {
                String text = new PDFTextStripper() {
                    @Override protected void processTextPosition(TextPosition glyph) {
                        assertThat(glyph.getXDirAdj()).isGreaterThanOrEqualTo(11f);
                        assertThat(glyph.getXDirAdj()+glyph.getWidthDirAdj()).isLessThan(glyph.getPageWidth()-11);
                        super.processTextPosition(glyph);
                    }
                }.getText(doc);
                assertThat(text).contains("Reversal", "PV-ORIGINAL", "PV-CORRECTION", account.name(), "Debit", "Credit",
                        "9,999,999,999,999,999.99", "9,999,999,999,999,998.99", "Total (TZS)")
                        .doesNotContain(account.code(), "Correct office expenses");
            }
        }
    }

    @Test void repaymentMatchesBothPaperWidthsWithExactAllocationAndPostingTime() throws Exception {
        var v = voucher(Type.RECEIPT,"RV-2026-00000032",List.of());
        var row = new LoanReceiptRow(1,UUID.randomUUID(),UUID.randomUUID(),"Loan 000031","Loan repayment",
                total,new BigDecimal("150000.00"),new BigDecimal("25000.00"),BigDecimal.ZERO,
                "Private bank","Private principal","Private interest",v.number());
        var loan = new LoanReceipt(v,"CL-000045",List.of(row));
        for (var size : List.of(PaperSize.THERMAL_58,PaperSize.THERMAL_80)) {
            byte[] bytes = ThermalVoucherPdf.render(v, loan, size, messages, Locale.ENGLISH);
            try (var doc = Loader.loadPDF(bytes)) {
                assertThat(doc.getNumberOfPages()).isEqualTo(1);
                assertThat(doc.getPage(0).getMediaBox().getWidth()*25.4f/72)
                        .isCloseTo(size==PaperSize.THERMAL_58?58f:80f,within(.01f));
                assertThat(new PDFTextStripper().getText(doc)).contains(v.number(),"01/12/2026","Loan repayment",
                        "Loan 000031","CL-000045","150,000.00","25,000.00","5,000.00","180,000.00",
                        "Total received (TZS)","Posted by A. Staff","10:42 EAT").doesNotContain("Private");
            }
            Files.write(Path.of("target",size.filename("thermal-receipt")),bytes);
        }
    }

    @Test void longPaymentAndJournalRetainBothSidesOnEveryPaperSize() throws Exception {
        var rows = new ArrayList<Transaction>();
        var expense = new Account(UUID.randomUUID(), "51109", "Office rent and equipment maintenance", "OTHER");
        for (int n=1;n<=50;n++) rows.add(new Transaction(UUID.randomUUID(),n,null,null,"","TOTAL",
                "Repeated long description ".repeat(8)+"line-"+n,new BigDecimal("3600.00"),expense,bank));
        for (var type : List.of(Type.PAYMENT,Type.JOURNAL)) for (var size : List.of(PaperSize.THERMAL_58,PaperSize.THERMAL_80)) {
            var v = voucher(type,type+"-2026-00000003",rows);
            var sw = Locale.forLanguageTag("sw");
            try (var doc = Loader.loadPDF(ThermalVoucherPdf.render(v,null,size,messages,sw))) {
                assertThat(doc.getNumberOfPages()).isGreaterThan(1);
                String text = new PDFTextStripper() {
                    @Override protected void processTextPosition(TextPosition glyph) {
                        assertThat(glyph.getXDirAdj()).isGreaterThanOrEqualTo(0f);
                        assertThat(glyph.getXDirAdj() + glyph.getWidthDirAdj()).isLessThan(glyph.getPageWidth());
                        assertThat(glyph.getYDirAdj()).isBetween(0f, glyph.getPageHeight());
                        super.processTextPosition(glyph);
                    }
                }.getText(doc);
                assertThat(text).contains("180,000.00");
                if (type == Type.PAYMENT) {
                    assertThat(text).contains("Akaunti", "Debiti", "Krediti", "Jumla (TZS)", "Office rent", bank.name())
                            .doesNotContain("Aina", "Kiasi", "line-50", "Repeated long description", bank.code(), expense.code());
                    assertThat(text.split("Akaunti", -1).length - 1).isEqualTo(doc.getNumberOfPages());
                    assertThat(text.split("3,600.00", -1).length - 1).isEqualTo(100);
                } else {
                    assertThat(text).contains("line-50",bank.code(),expense.code(),
                            messages.getMessage("voucher.print.totalDebit",null,sw),
                            messages.getMessage("voucher.print.totalCredit",null,sw));
                }
                for (var page : doc.getPages()) assertThat(page.getMediaBox().getWidth()).isEqualTo(doc.getPage(0).getMediaBox().getWidth());
            }
        }
    }

    @Test void sharedAndGroupReceiptsKeepContributorAndBeneficiaryAttribution() throws Exception {
        var v = voucher(Type.RECEIPT,"RV-2026-00000033",List.of());
        var row = new LoanReceiptRow(1,UUID.randomUUID(),UUID.randomUUID(),"LN-1","Repayment",total,total,
                BigDecimal.ZERO,BigDecimal.ZERO,"Private bank","Private principal","Private interest",v.number());
        var benefit = new SharedReceiptBenefit(UUID.randomUUID(),"CL-001","Joint borrower","Payer",total,
                BigDecimal.ZERO,BigDecimal.ZERO,new BigDecimal("123.45"));
        var shared = new LoanReceipt(v,"GRP-1",List.of(row.withSharedBenefits(List.of(benefit))),null,"Actual payer");
        var c = new ReceiptContribution(UUID.randomUUID(),1,row.loanId(),row.loanNumber(),UUID.randomUUID(),
                "PAYER-1","Group payer",benefit.clientId(),"CL-001","Joint borrower","Repayment",total,
                total,BigDecimal.ZERO,BigDecimal.ZERO,null,2);
        var group = new LoanReceipt(v,"",List.of(row),new GroupReceipt(UUID.randomUUID(),"GRP-1","Group",List.of(c)));
        for (var receipt : List.of(shared, group)) {
            try (var doc = Loader.loadPDF(ThermalVoucherPdf.render(v,receipt,PaperSize.THERMAL_58,messages,Locale.ENGLISH))) {
                String text = new PDFTextStripper().getText(doc);
                assertThat(text).contains("CL-001","Joint borrower","GRP-1","LN-1","180,000.00").doesNotContain("Private");
                if (receipt.group()==null) assertThat(text).contains("Actual payer","123.45");
                else assertThat(text).contains("PAYER-1","Group payer");
            }
        }
    }
}
