package com.sacco.mvp.accounting.reports;

import com.sacco.mvp.accounting.dto.VoucherDtos.*;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.context.MessageSource;
import org.springframework.core.io.ClassPathResource;

import java.io.*;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class ThermalVoucherPdf {
    private final ThermalStrip strip;
    private final MessageSource messages;
    private final Locale locale;
    private final NumberFormat money;

    private ThermalVoucherPdf(ThermalStrip strip, MessageSource messages, Locale locale) {
        this.strip = strip;
        this.messages = messages;
        this.locale = locale;
        money = NumberFormat.getNumberInstance(locale);
        money.setMinimumFractionDigits(2);
        money.setMaximumFractionDigits(2);
    }

    public static byte[] render(Voucher voucher, LoanReceipt loan, PaperSize size, MessageSource messages, Locale locale) {
        try (var doc = new PDDocument(); var out = new ByteArrayOutputStream();
             var font = new ClassPathResource("report-fonts/NotoSans-Regular.ttf").getInputStream()) {
            var strip = new ThermalStrip(size, PDType0Font.load(doc, font));
            var layout = new ThermalVoucherPdf(strip, messages, locale);
            layout.voucher(voucher, loan);
            strip.write(doc, voucher.number(), layout.label("voucher.page"));
            doc.getDocumentInformation().setTitle(layout.label("voucher.title." + voucher.type()) + " " + voucher.number());
            doc.save(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Thermal voucher PDF generation failed", ex);
        }
    }

    private void voucher(Voucher v, LoanReceipt loan) throws IOException {
        strip.heading(v.institutionName(), true);
        strip.heading(v.branchName(), false);
        strip.heading(label("voucher.title." + v.type()), true);
        strip.rule();
        field("voucher.number", v.number());
        field("voucher.status", label("voucher.status." + v.status()));
        field("loan.date", v.effectiveDate().format(DateTimeFormatter.ofPattern("dd/MM/uuuu")));
        if (loan == null) {
            field(switch (v.type()) {
                case RECEIPT -> "voucher.receivedFrom";
                case PAYMENT -> "voucher.paidTo";
                case JOURNAL -> "voucher.party";
            }, v.party());
            field("recording.statement.clientNumber", v.clientNumber());
            if (v.reversesId() != null) field("voucher.reversal", v.reference());
            else if (!v.number().equals(v.reference())) field("voucher.print.reference", v.reference());
            if (v.reversedBy() != null) field("voucher.status.REVERSAL", v.reversedByNumber());
        } else {
            field(loan.group() != null || loan.hasSharedBenefits() ? "voucher.print.name" : "recording.client", v.party());
            if (loan.group() != null) field("group.group", loan.group().code() + " - " + loan.group().name());
            else field(loan.hasSharedBenefits() ? "group.code" : "recording.statement.clientNumber", loan.clientNumber());
            if (!v.party().equals(loan.payer())) field("voucher.receivedFrom", loan.payer());
            if (loan.hasSeparateReference()) field("voucher.print.reference", v.reference());
            field(v.reversesId() == null ? "voucher.status.REVERSAL" : "voucher.reversal", loan.linkedReceiptNumber());
        }
        if (v.equityMovement() != null) field("fs.setup.category", label("fs.movement." + v.equityMovement()));
        strip.rule();
        if (loan == null) ordinary(v);
        else repayment(loan);
        field("voucher.evidence", v.evidence());
        strip.rule();
        String totalKey = v.type() == Type.RECEIPT && v.reversesId() == null ? "batch.total" : "voucher.print.totalAmount";
        strip.amount(label(totalKey), money.format(v.total()), true);
        strip.rule();
        strip.text(label(v.imported()?"migration.importedBy":"voucher.postedBy") + " " + v.postedByName());
        strip.text(v.postedAt().atZoneSameInstant(ZoneId.of("Africa/Dar_es_Salaam"))
                .format(DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm z", Locale.ENGLISH)));
    }

    private void ordinary(Voucher v) throws IOException {
        field("voucher.description", v.description());
        if (v.type() == Type.PAYMENT) strip.payment(new PaymentPdfTable(v.paymentTable(), messages, locale));
        BigDecimal debits = BigDecimal.ZERO, credits = BigDecimal.ZERO;
        for (var t : v.transactions()) {
            if (v.type() == Type.PAYMENT) {
                if (!t.transactionName().isBlank() && !t.description().isBlank() && !t.transactionName().equalsIgnoreCase(t.description()))
                    strip.text(t.lineNo() + ". " + t.transactionName());
                if (!"TOTAL".equals(t.component())) strip.text(label("library.component." + t.component()));
                continue;
            }
            if (v.transactions().size() > 1) strip.text("#" + t.lineNo());
            if (!t.description().equals(v.description())) field("voucher.description", t.description());
            if (!t.transactionName().isBlank() && !t.transactionName().equalsIgnoreCase(t.description()))
                strip.text(t.transactionName());
            if (!"TOTAL".equals(t.component())) strip.text(label("library.component." + t.component()));
            if (v.type() == Type.RECEIPT) {
                amount("voucher.amount", t.amount());
            } else {
                for (var entry : t.postings()) {
                    strip.text(entry.account().code() + " - " + entry.account().name());
                    boolean debit = "DEBIT".equals(entry.side());
                    amount(debit ? "accounting.debit" : "accounting.credit", entry.amount());
                    if (debit) debits = debits.add(entry.amount()); else credits = credits.add(entry.amount());
                }
            }
        }
        if (v.type() == Type.JOURNAL) {
            strip.rule();
            amount("voucher.print.totalDebit", debits);
            amount("voucher.print.totalCredit", credits);
        }
    }

    private void repayment(LoanReceipt loan) throws IOException {
        if (loan.group() != null) {
            field("voucher.description", loan.displayDescription(loan.header().description(), locale));
            for (var c : loan.group().contributions()) {
                strip.rule();
                field("group.contribution", String.valueOf(c.sourceLineNo() == null ? c.lineNo() : c.sourceLineNo()));
                field("group.payer", c.payerNumber() + " - " + c.payer());
                field("group.paidFor", c.beneficiaryNumber() + " - " + c.beneficiary());
                field("loan.single", c.loanNumber());
                field("voucher.description", loan.displayDescription(c.description(), locale));
                allocation(c.principal(), c.interest(), c.charges());
                amount("voucher.amount", c.amount());
            }
            return;
        }
        String narration = loan.displayDescription(loan.header().description(), locale);
        field("voucher.description", narration);
        for (var row : loan.rows()) {
            String description = loan.displayDescription(row.description(), locale);
            if (!description.equals(narration)) field("voucher.description", description);
            field("loan.single", row.loanNumber());
            String reference = loan.lineReference(row);
            if (!reference.equals(loan.header().reference())) field("voucher.print.reference", reference);
            strip.rule();
            if (row.sharedBenefits().isEmpty()) {
                allocation(row.principal(), row.interest(), row.getOrdinaryFees());
                if (row.penalties().signum()!=0) amount("penalty.title",row.penalties());
            } else for (var b : row.sharedBenefits()) {
                field("group.paidFor", b.clientNumber() + " - " + b.clientName());
                allocation(b.principal(), b.interest(), b.charges());
                if (b.excludedInterest() != null && b.excludedInterest().signum() > 0)
                    amount(loan.header().reversesId() == null ? "sharedReceipt.excluded" : "sharedReceipt.restored", b.excludedInterest());
            }
            if (row.feesRecovered() != null && row.feesRecovered().signum() != 0) amount("batch.feesRecovered", row.feesRecovered());
            if (loan.rows().size() > 1) amount("voucher.amount", row.amount());
        }
    }

    private void allocation(BigDecimal principal, BigDecimal interest, BigDecimal fees) throws IOException {
        amount("recording.principal", principal);
        amount("recording.interest", interest);
        amount("library.component.FEES", fees);
    }

    private String label(String key) { return messages.getMessage(key, null, locale); }
    private void field(String key, String value) throws IOException { strip.field(label(key), value); }
    private void amount(String key, BigDecimal value) throws IOException { strip.amount(label(key), money.format(value), false); }
}
