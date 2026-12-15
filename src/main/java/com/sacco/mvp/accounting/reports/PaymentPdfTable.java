package com.sacco.mvp.accounting.reports;

import com.sacco.mvp.accounting.dto.PaymentTable;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.*;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.springframework.context.MessageSource;

import java.awt.Color;
import java.io.IOException;
import java.text.NumberFormat;
import java.util.*;

/** Measure once in the reference table's 619 units, then scale to the printable width. */
public record PaymentPdfTable(PaymentTable table, MessageSource messages, Locale locale)
        implements VoucherPdfDocument.Table {
    private static final float[] EDGES = {0, 27, 196, 318, 441, 530, 619};
    private static final float WIDTH = 619;
    private enum Kind { HEADER, POSTING, LAST_POSTING, TOTAL }

    record Layout(List<Line> lines) {
        Line header() { return lines.getFirst(); }
    }
    private record Text(String value, PDFont font, float size, float x, float baseline) {}
    record Line(float width, float height, boolean header, boolean keepWithNext, List<Text> texts) {
        void draw(PDPageContentStream stream, float x, float top) throws IOException {
            stream.saveGraphicsState();
            stream.setRenderingMode(RenderingMode.FILL);
            if (header) {
                stream.setNonStrokingColor(new Color(229, 229, 229));
                stream.addRect(x, top - height, width, height);
                stream.fill();
            }
            stream.setNonStrokingColor(Color.BLACK);
            float scale = width / WIDTH;
            for (var text : texts) {
                stream.beginText();
                stream.setFont(text.font(), text.size() * scale);
                stream.newLineAtOffset(x + text.x() * scale, top - text.baseline() * scale);
                stream.showText(text.value());
                stream.endText();
            }
            stream.restoreGraphicsState();
        }
    }

    private String heading(String key) {
        return messages.getMessage(key, null, locale).toUpperCase(locale);
    }

    Layout layout(PDFont fallback, float width) throws IOException {
        var normal = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        var bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
        var money = NumberFormat.getNumberInstance(locale);
        money.setMinimumFractionDigits(2);
        money.setMaximumFractionDigits(2);
        var lines = new ArrayList<Line>();
        lines.add(line(width, bold, fallback, Kind.HEADER, "#", heading("voucher.print.paymentParticulars"),
                heading("voucher.print.accountNo"), heading("voucher.print.paymentLedger"),
                heading("accounting.debit") + "\n(TZS)", heading("accounting.credit") + "\n(TZS)"));
        for (var row : table.rows()) {
            lines.add(line(width, normal, fallback, lines.size() == table.rows().size() ? Kind.LAST_POSTING : Kind.POSTING,
                    Integer.toString(lines.size()),
                    row.particulars(), row.code(), row.account(), money.format(row.debit()), money.format(row.credit())));
        }
        lines.add(line(width, bold, fallback, Kind.TOTAL, "", "", "", heading("voucher.total"),
                money.format(table.debit()), money.format(table.credit())));
        return new Layout(lines);
    }

    private static Line line(float width, PDFont face, PDFont fallback, Kind kind, String... cells) throws IOException {
        boolean header = kind == Kind.HEADER, total = kind == Kind.TOTAL;
        var texts = new ArrayList<Text>();
        float height = header ? 44 : total ? 35 : 31;
        for (int col = 0; col < cells.length; col++) {
            if (cells[col].isEmpty()) continue;
            float available = EDGES[col + 1] - EDGES[col] - 11;
            float size = total ? 10.6f : 9.4f;
            String value = header ? cells[col] : cells[col].replaceAll("\\p{Cntrl}+", " ");
            PDFont font = face;
            try { face.encode(value.replace("\n", "")); }
            catch (IllegalArgumentException missing) {
                font = fallback;
                var safe = new StringBuilder();
                for (int cp : value.codePoints().toArray()) {
                    try {
                        if (cp != '\n') fallback.encode(Character.toString(cp));
                        safe.appendCodePoint(cp);
                    } catch (IllegalArgumentException unsupported) { safe.append('?'); }
                }
                value = safe.toString();
            }
            var parts = new ArrayList<String>();
            for (String part : value.split("\n", -1)) {
                if (header || col >= 4 || col == 2 || col == 0) {
                    size = Math.min(size, available * 1000 / Math.max(1, font.getStringWidth(part)));
                    parts.add(part);
                } else {
                    wrap(parts, part, font, available * 1000 / size);
                }
            }
            if (!header && !total) height = Math.max(height, 31 + (parts.size() - 1) * 13);
            float baseline = header ? (parts.size() == 1 ? 23 : 18) : total ? 21 : 14;
            for (String part : parts) {
                float length = font.getStringWidth(part) * size / 1000;
                float left = EDGES[col] + (col == 0 ? 4 : 5);
                if (total && col == 3) left = 388 - length;
                else if (!header && col >= 4) left = EDGES[col + 1] - 7 - length;
                else if ((header && col > 0) || col == 3) left = (EDGES[col] + EDGES[col + 1] - length) / 2;
                texts.add(new Text(part, font, size, left, baseline));
                baseline += header ? 15 : 13;
            }
        }
        return new Line(width, height * width / WIDTH, header, header || kind == Kind.LAST_POSTING, texts);
    }

    private static void wrap(List<String> lines, String text, PDFont font, float limit) throws IOException {
        var line = new StringBuilder();
        float used = 0;
        for (int cp : text.codePoints().toArray()) {
            String ch = Character.toString(cp);
            float advance = font.getStringWidth(ch);
            if (used + advance > limit) {
                int space = line.lastIndexOf(" ");
                int end = space > 0 ? space : line.length();
                lines.add(line.substring(0, end));
                line.delete(0, space > 0 ? end + 1 : end);
                used = font.getStringWidth(line.toString());
            }
            if (!line.isEmpty() || cp != ' ') {
                line.append(ch);
                used += advance;
            }
        }
        lines.add(line.toString());
    }
}
