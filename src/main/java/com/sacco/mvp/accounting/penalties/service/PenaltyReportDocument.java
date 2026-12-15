package com.sacco.mvp.accounting.penalties.service;

import com.sacco.mvp.accounting.penalties.dto.Penalties.Filter;
import com.sacco.mvp.accounting.penalties.dto.Penalties.Report;
import com.sacco.mvp.accounting.reports.AccountingPdfDocument;
import com.sacco.mvp.service.ApplicationTimestamps;
import com.sacco.mvp.service.ReportExportLimiter;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.context.MessageSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class PenaltyReportDocument {
    private static final List<Column> FIELDS = List.of(
        new Column("loan", 7), new Column("client", 10), new Column("product", 9),
        new Column("stoppedOn", 7), new Column("stoppedBy", 8), new Column("reason", 11),
        new Column("evidence", 8), new Column("resumedOn", 7), new Column("requestedBy", 8),
        new Column("resumeReason", 10), new Column("verifiedBy", 8), new Column("duration", 7));

    private final MessageSource messages;
    private final ReportExportLimiter limiter;

    public Document prepare(Report report, Filter filter, Locale locale) {
        var header = new ArrayList<>(List.of(
            report.institution() + " · " + report.branch(),
            message("management.period", locale) + " · " + ApplicationTimestamps.date(filter.getFrom())
                + " — " + ApplicationTimestamps.date(filter.getThrough())));
        if (!filter.getClient().isBlank()) header.add(label("client", locale) + " · " + filter.getClient());
        if (!filter.getProduct().isBlank()) header.add(label("product", locale) + " · " + filter.getProduct());
        if (!filter.getStaff().isBlank()) header.add(label("stoppedBy", locale) + " · " + filter.getStaff());
        header.add(label("state", locale) + " · " + label("state." + filter.getState(), locale));
        String cutoff = label("cutoff", locale) + " · " + ApplicationTimestamps.format(filter.getCutoff());
        var summary = List.of(new Metric(label("stopped", locale), report.stopped()),
            new Metric(label("resumed", locale), report.resumed()), new Metric(label("open", locale), report.open()));
        var columns = FIELDS.stream().map(field -> new Column(label(field.label(), locale), field.width())).toList();
        String open = label("open", locale);
        var rows = report.rows().stream().map(row -> new Row(row.loan(), List.of(
            text(row.number()), text(row.client()), text(row.product()), ApplicationTimestamps.date(row.stopped()),
            text(row.stoppedBy()), text(row.reason()), text(row.reference()),
            row.resumed() == null ? open : ApplicationTimestamps.date(row.resumed()), text(row.requestedBy()),
            text(row.resumeReason()), text(row.verifiedBy()), Integer.toString(row.days())))).toList();
        return new Document(label("report", locale), List.copyOf(header), cutoff, summary, columns, rows,
            message("report.noMatches", locale));
    }

    public byte[] pdf(Document report) {
        return limiter.run(() -> render(report));
    }

    private byte[] render(Document report) {
        try (var pdf = new PDDocument(); var output = new ByteArrayOutputStream();
             var input = new ClassPathResource("report-fonts/NotoSans-Regular.ttf").getInputStream()) {
            var header = new ArrayList<>(report.header());
            header.add(report.cutoff());
            var font = PDType0Font.load(pdf, input);
            try (var page = new AccountingPdfDocument(pdf, font, true, report.title(), header,
                null, AccountingPdfDocument.Style.REFERENCE)) {
                page.columns(report.summary().stream().map(Metric::label).toList(),
                    new float[]{.333f, .333f, .334f}, new boolean[3]);
                page.row(report.summary().stream().map(metric -> Long.toString(metric.value())).toList(), false);
                page.endTable();
                float[] widths = new float[report.columns().size()];
                for (int index = 0; index < widths.length; index++) {
                    widths[index] = report.columns().get(index).width() / 100f;
                }
                page.columns(report.columns().stream().map(Column::label).toList(), widths, new boolean[widths.length]);
                for (var row : report.rows()) page.row(row.cells(), false);
                if (report.rows().isEmpty()) page.text(report.empty());
            }
            pdf.save(output);
            return output.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Could not render penalty stoppage report", ex);
        }
    }

    private String label(String key, Locale locale) {
        return message("penalty." + key, locale);
    }

    private String message(String key, Locale locale) {
        return messages.getMessage(key, null, locale);
    }

    private static String text(Object value) {
        return Objects.toString(value, "");
    }

    public record Column(String label, int width) {}
    public record Metric(String label, long value) {}
    public record Row(UUID loan, List<String> cells) {}
    public record Document(String title, List<String> header, String cutoff, List<Metric> summary,
                           List<Column> columns, List<Row> rows, String empty) {}
}
