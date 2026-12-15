package com.sacco.mvp.accounting.reports;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.*;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Checks the account and numeric cells at the same rendered PDF baseline. */
public final class VoucherPdfRows {
    private VoucherPdfRows() {}
    public static void assertRow(PDDocument document, String code, String name, String description,
                                 int number, String debit, String credit) throws IOException {
        var baselines = new ArrayList<Float>();
        var finder = new PDFTextStripper() {
            @Override protected void writeString(String text, List<TextPosition> positions) {
                if (text.equals(code) && Math.abs(positions.getFirst().getXDirAdj() - 201) < 1)
                    baselines.add(positions.getFirst().getYDirAdj());
            }
        };
        finder.setStartPage(1);
        finder.setEndPage(1);
        finder.getText(document);
        assertThat(baselines).as("Rendered COA code %s", code).hasSize(1);
        var cells = new PDFTextStripperByArea();
        float top = baselines.getFirst() - 9;
        int[] edges = {22, 46, 196, 305, 415, 494, 573};
        String[] expected = {Integer.toString(number), description, code, name, debit, credit};
        for (int i = 0; i < expected.length; i++)
            cells.addRegion("cell" + i, new Rectangle2D.Float(edges[i], top, edges[i+1]-edges[i], 11));
        if (number == 1) cells.addRegion("header", new Rectangle2D.Float(22, top - 44, 551, 39));
        cells.extractRegions(document.getPage(0));
        for (int i = 0; i < expected.length; i++)
            assertThat(cells.getTextForRegion("cell" + i).strip()).as("column %s", i).isEqualTo(expected[i]);
        if (number == 1) assertThat(cells.getTextForRegion("header"))
                .contains("#", "PARTICULARS", "ACCOUNT NO", "GENERAL LEDGER", "DEBIT", "CREDIT", "(TZS)")
                .doesNotContain("MEMBER", "AMOUNT");
    }
}
