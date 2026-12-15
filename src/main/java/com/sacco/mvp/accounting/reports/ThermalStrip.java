package com.sacco.mvp.accounting.reports;

import com.sacco.mvp.accounting.dto.VoucherDtos.PaperSize;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.*;

import java.io.IOException;
import java.util.*;

/** Measures the printed lines before cutting each PDF page to its content. */
final class ThermalStrip {
    private static final float MM = 72f / 25.4f, MARGIN = 4 * MM, BODY = 7.6f;
    private static final float MAX_CONTENT = 450 * MM;
    private final float width, usable;
    private final boolean narrow, payment;
    private final PDFont regular, bold, fallback;
    private record Run(String text, PDFont font, float size, float x) {}
    private record Line(float height, List<Run> runs, boolean rule) {
        Line(float height, List<Run> runs) { this(height, runs, false); }
    }
    private final List<Line> lines = new ArrayList<>();
    private final BitSet keepWithNext = new BitSet();
    private int tableStart = -1, tableEnd = -1;
    private String debitLabel, creditLabel;
    private float amountWidth;

    ThermalStrip(PaperSize size, PDFont fallback, boolean payment) {
        this.payment = payment;
        regular = new PDType1Font(payment ? Standard14Fonts.FontName.HELVETICA : Standard14Fonts.FontName.COURIER);
        bold = new PDType1Font(payment ? Standard14Fonts.FontName.HELVETICA_BOLD : Standard14Fonts.FontName.COURIER_BOLD);
        narrow = size == PaperSize.THERMAL_58;
        width = switch (size) {
            case THERMAL_58 -> 58 * MM;
            case THERMAL_80 -> 80 * MM;
            case A4 -> throw new IllegalArgumentException("A strip requires thermal paper");
        };
        usable = width - 2 * MARGIN;
        this.fallback = fallback;
    }

    void heading(String text, boolean prominent) throws IOException {
        paragraph(text, prominent ? 10 : BODY, prominent, true, 0, usable);
    }

    void text(String value) throws IOException {
        paragraph(value, BODY, false, false, 0, usable);
    }

    void field(String label, String value) throws IOException {
        if (value == null || value.isBlank()) return;
        if (narrow || payment) {
            // Keep a reference together when it doesn't fit beside its label.
            String pair = label + ": " + value;
            if (fits(pair, BODY, false, usable)) text(pair);
            else { text(label + ":"); text(value); }
        } else {
            float column = usable * .40f;
            if (!fits(label, BODY, false, column - 6)) { text(label + ":"); text(value); return; }
            int first = lines.size();
            paragraph(value, BODY, false, false, column + 7, usable - column - 7);
            var row = lines.get(first);
            var runs = new ArrayList<Run>();
            runs.add(run(label, BODY, false, 0));
            runs.add(run(":", BODY, false, column));
            runs.addAll(row.runs());
            lines.set(first, new Line(row.height(), runs));
        }
    }

    void amount(String label, String value, boolean total) throws IOException {
        float size = total ? 8.4f : BODY;
        float valueWidth = measure(value, size, total);
        if (!(total && narrow) && fits(label, size, total, usable - valueWidth - 9)) {
            var runs = new ArrayList<Run>();
            runs.add(run(label, size, total, 0));
            if (!narrow) {
                float colon = Math.max(usable * .54f, measure(label, size, total) + 3);
                if (colon + 7 < usable - valueWidth) runs.add(run(":", size, total, colon));
            }
            runs.add(run(value, size, total, usable - valueWidth));
            lines.add(new Line(size + 3, runs));
        } else {
            paragraph(label, size, total, false, 0, usable);
            paragraph(value, size, total, total, 0, usable);
        }
    }

    void gap(float height) { lines.add(new Line(height, List.of())); }

    void pair(String left, String right, boolean strong) throws IOException {
        float size = strong ? (narrow ? 8.4f : 9.5f) : BODY;
        float x = usable - measure(right, size, strong);
        if (fits(left, size, strong, x - 5)) {
            lines.add(new Line(size + 3, List.of(run(left, size, strong, 0), run(right, size, strong, x))));
        } else {
            paragraph(left, size, strong, false, 0, usable);
            keepWithNext.set(lines.size() - 1);
            lines.add(new Line(size + 3, List.of(run(right, size, strong, x))));
        }
    }

    void paymentHeader(String account, String debit, String credit, String debitTotal, String creditTotal) throws IOException {
        float size = narrow ? 7.5f : 8.3f;
        float widest = Math.max(measure(debitTotal, size, true), measure(creditTotal, size, true));
        amountWidth = Math.clamp(widest, narrow ? 40f : 46f, narrow ? 44f : 55f);
        tableStart = lines.size();
        debitLabel = debit;
        creditLabel = credit;
        paymentRow(account, debit, credit, true);
        rule();
        keepWithNext.set(tableStart, lines.size());
    }

    void paymentRow(String account, String debit, String credit, boolean strong) throws IOException {
        float size = narrow ? 7.5f : 8.3f;
        float gap = narrow ? 4 : 6;
        float debitEnd = usable - amountWidth - gap;
        float nameWidth = debitEnd - amountWidth - gap;
        int first = lines.size();
        float debitWidth = measure(debit, size, strong);
        float creditWidth = measure(credit, size, strong);
        if (Math.max(debitWidth, creditWidth) > amountWidth) {
            // Keep an unusually large amount intact and identify its side explicitly.
            paragraph(account, size, strong, false, 0, usable);
            if (!debit.isEmpty()) pair(debitLabel, debit, strong);
            if (!credit.isEmpty()) pair(creditLabel, credit, strong);
        } else {
            paragraph(account, size, strong, false, 0, nameWidth);
            var line = lines.get(first);
            var runs = new ArrayList<>(line.runs());
            if (!debit.isEmpty()) runs.add(run(debit, size, strong, debitEnd - debitWidth));
            if (!credit.isEmpty()) runs.add(run(credit, size, strong, usable - creditWidth));
            lines.set(first, new Line(line.height(), runs));
        }
        keepWithNext.set(first, lines.size() - 1);
    }

    void endPaymentTable() {
        tableEnd = lines.size();
        keepWithNext.set(tableEnd - 1);
        rule();
        keepWithNext.set(tableEnd);
    }

    void rule() { lines.add(new Line(7, List.of(), true)); }

    private Run run(String text, float size, boolean strong, float x) throws IOException {
        PDFont font = strong ? bold : regular;
        try { font.encode(text); } catch (IllegalArgumentException unsupported) { font = fallback; }
        return new Run(text, font, size, x);
    }

    private float measure(String text, float size, boolean strong) throws IOException {
        return run(text, size, strong, 0).font().getStringWidth(text) * size / 1000;
    }

    private boolean fits(String value, float size, boolean strong, float available) throws IOException {
        if (value.codePoints().anyMatch(Character::isISOControl)) return false;
        try { return measure(value, size, strong) <= available; }
        catch (IllegalArgumentException missingGlyph) { return false; }
    }

    private void paragraph(String value, float size, boolean strong, boolean center, float x, float available) throws IOException {
        for (String part : Objects.toString(value, "").split("\\R", -1)) {
            StringBuilder line = new StringBuilder();
            for (int cp : part.codePoints().toArray()) {
                String ch = Character.isISOControl(cp) ? " " : Character.toString(cp);
                try { measure(ch, size, strong); } catch (IllegalArgumentException missing) { ch = "?"; }
                if (!line.isEmpty() && measure(line + ch, size, strong) > available) {
                    int space = line.lastIndexOf(" ");
                    int end = space > 0 ? space : line.length();
                    addText(line.substring(0, end), size, strong, center, x, available);
                    line.delete(0, space > 0 ? space + 1 : end);
                }
                if (!line.isEmpty() || !ch.equals(" ")) line.append(ch);
            }
            addText(line.toString(), size, strong, center, x, available);
        }
    }

    private void addText(String text, float size, boolean strong, boolean center, float x, float available) throws IOException {
        if (center) x += (available - measure(text, size, strong)) / 2;
        lines.add(new Line(size + 3, List.of(run(text, size, strong, x))));
    }

    void write(PDDocument document, String number, String pageLabel) throws IOException {
        int start = 0;
        while (start < lines.size()) {
            int end = start;
            boolean repeat = start > tableStart && start < tableEnd;
            float height = repeat ? lines.get(tableStart).height() + lines.get(tableStart + 1).height() : 0;
            while (end < lines.size()) {
                int next = Math.min(lines.size(), keepWithNext.nextClearBit(end) + 1);
                float required = 0;
                for (int i = end; i < next; i++) required += lines.get(i).height();
                if (height + required > MAX_CONTENT) {
                    if (end > start) break;
                    // An unusually long account name must still make progress on a new page.
                    next = end + 1;
                    required = lines.get(end).height();
                }
                height += required;
                end = next;
            }
            boolean continued = end < lines.size() || start > 0;
            float footer = continued ? BODY + 5 : 0;
            var page = new PDPage(new PDRectangle(width, height + 2 * MARGIN + footer));
            document.addPage(page);
            try (var stream = new PDPageContentStream(document, page)) {
                float y = page.getMediaBox().getHeight() - MARGIN;
                if (repeat) y = drawLines(stream, tableStart, tableStart + 2, y);
                y = drawLines(stream, start, end, y);
                if (continued) {
                    String id = number + " / " + pageLabel + " " + document.getNumberOfPages();
                    float size = Math.min(BODY, usable * BODY / measure(id, BODY, false));
                    draw(stream, run(id, size, false, 0), y - size - 3);
                }
            }
            start = end;
        }
    }

    private float drawLines(PDPageContentStream stream, int start, int end, float y) throws IOException {
        for (var line : lines.subList(start, end)) {
            if (line.rule()) {
                stream.setLineDashPattern(new float[]{2, 1.6f}, 0);
                stream.setLineWidth(.45f);
                stream.moveTo(MARGIN, y - 3);
                stream.lineTo(width - MARGIN, y - 3);
                stream.stroke();
            }
            for (Run run : line.runs()) draw(stream, run, y - run.size());
            y -= line.height();
        }
        return y;
    }

    private static void draw(PDPageContentStream stream, Run run, float y) throws IOException {
        stream.beginText();
        stream.setFont(run.font(), run.size());
        stream.newLineAtOffset(MARGIN + run.x(), y);
        stream.showText(run.text());
        stream.endText();
    }
}
