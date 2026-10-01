package com.lankaautocare.api.util;

import com.lowagie.text.*;
import com.lowagie.text.pdf.*;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

// One look for every PDF the system produces (receipts, pay slips, fuel
// receipts, finance reports): the navy banner with a rose rule, card-style
// detail blocks, striped tables and a footer with page numbers.
//
// Everything is laid out with tables and paragraphs in normal document flow —
// nothing is placed at fixed coordinates except the footer, which sits inside
// the bottom margin — so content can't overlap however long it gets.
public final class PdfTheme {

    public static final Color NAVY = new Color(10, 20, 48);
    public static final Color ROSE = new Color(225, 29, 72);
    public static final Color INK = new Color(15, 23, 42);
    public static final Color BODY = new Color(51, 65, 85);
    public static final Color MUTED = new Color(100, 116, 139);
    public static final Color LINE = new Color(226, 232, 240);
    public static final Color SOFT = new Color(248, 250, 252);
    public static final Color STRIPE = new Color(241, 245, 249);
    public static final Color GREEN = new Color(21, 128, 61);
    public static final Color RED = new Color(185, 28, 28);
    public static final Color AMBER = new Color(180, 83, 9);

    public static final String COMPANY = "Lanka Auto Care (Pvt) Ltd";
    public static final String ADDRESS = "No 45, Kandy Road, Malabe, Sri Lanka";
    public static final String PHONE = "076 064 9784";
    public static final String EMAIL = "autolankamailserver@gmail.com";

    public static final int LEFT = Element.ALIGN_LEFT;
    public static final int RIGHT = Element.ALIGN_RIGHT;
    public static final int CENTER = Element.ALIGN_CENTER;

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a");
    private static final float MARGIN = 40;
    // Room for the footer, which is drawn inside this margin.
    private static final float BOTTOM_MARGIN = 64;

    private PdfTheme() {}

    @FunctionalInterface
    public interface Body {
        void write(Document doc) throws DocumentException;
    }

    // A heading with the lines shown under it (first line is emphasised).
    public record Block(String heading, String... lines) {}

    // Opens a themed A4 document, writes the banner, runs the body and returns the bytes.
    public static byte[] render(boolean landscape, String docType, String docNumber, Body body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(landscape ? PageSize.A4.rotate() : PageSize.A4, MARGIN, MARGIN, MARGIN, BOTTOM_MARGIN);
        try {
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            writer.setPageEvent(new Footer());
            doc.addTitle(docType + (docNumber == null ? "" : " " + docNumber));
            doc.addAuthor(COMPANY);
            doc.open();
            doc.add(banner(docType, docNumber));
            body.write(doc);
        } catch (DocumentException e) {
            throw new IllegalStateException("Couldn't generate the PDF document.", e);
        } finally {
            if (doc.isOpen()) doc.close();
        }
        return out.toByteArray();
    }

    // --- Text ---------------------------------------------------------------------

    public static Font font(float size, boolean bold, Color color) {
        return FontFactory.getFont(bold ? FontFactory.HELVETICA_BOLD : FontFactory.HELVETICA, size, color);
    }

    public static String money(Number value) {
        return "Rs. " + String.format("%,.2f", value == null ? 0.0 : value.doubleValue());
    }

    // The built-in PDF fonts only cover Western characters; anything else would
    // silently disappear, so it is replaced with a visible placeholder.
    public static String safe(String text) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            boolean ok = c == '\n' || (c >= 32 && c <= 126) || (c >= 160 && c <= 255)
                    || "–—‘’“”•…".indexOf(c) >= 0;
            sb.append(ok ? c : '?');
        }
        return sb.toString();
    }

    // Small spaced-out capitals in the accent colour, used above each part of a document.
    public static Paragraph section(String title) {
        Chunk chunk = new Chunk(title.toUpperCase(), font(8.5f, true, ROSE));
        chunk.setCharacterSpacing(1.2f);
        Paragraph p = new Paragraph(chunk);
        p.setSpacingBefore(14);
        p.setSpacingAfter(6);
        return p;
    }

    public static Paragraph note(String text) {
        Paragraph p = new Paragraph(safe(text), font(8.5f, false, MUTED));
        p.setLeading(12);
        p.setSpacingBefore(14);
        return p;
    }

    // --- Banner -------------------------------------------------------------------

    private static PdfPTable banner(String docType, String docNumber) throws DocumentException {
        PdfPTable t = new PdfPTable(new float[]{3, 2});
        t.setWidthPercentage(100);

        PdfPCell brand = new PdfPCell();
        fill(brand, NAVY);
        brand.setPadding(18);
        brand.setPaddingBottom(20);
        Paragraph name = new Paragraph();
        name.add(new Chunk("LANKA", font(20, true, Color.WHITE)));
        name.add(new Chunk("AUTO", font(20, true, new Color(251, 113, 133))));
        name.add(new Chunk(" CARE", font(20, true, Color.WHITE)));
        brand.addElement(name);
        Paragraph tagline = new Paragraph("Vehicle Service Centre & Fuel Station · Malabe", font(8.5f, false, new Color(203, 213, 225)));
        tagline.setSpacingBefore(3);
        brand.addElement(tagline);
        t.addCell(brand);

        PdfPCell kind = new PdfPCell();
        fill(kind, NAVY);
        kind.setPadding(18);
        kind.setPaddingBottom(20);
        Chunk typeChunk = new Chunk(safe(docType).toUpperCase(), font(15, true, Color.WHITE));
        typeChunk.setCharacterSpacing(1f);
        Paragraph type = new Paragraph(typeChunk);
        type.setAlignment(RIGHT);
        kind.addElement(type);
        if (docNumber != null && !docNumber.isBlank()) {
            Paragraph number = new Paragraph(safe(docNumber), font(9.5f, false, new Color(203, 213, 225)));
            number.setAlignment(RIGHT);
            number.setSpacingBefore(3);
            kind.addElement(number);
        }
        t.addCell(kind);

        PdfPCell rule = new PdfPCell(new Phrase(" ", font(1, false, ROSE)));
        rule.setColspan(2);
        rule.setFixedHeight(3);
        rule.setBackgroundColor(ROSE);
        rule.setBorder(Rectangle.NO_BORDER);
        t.addCell(rule);
        t.setSpacingAfter(16);
        return t;
    }

    // --- Detail cards -----------------------------------------------------------

    // Side-by-side cards, e.g. "Billed to" next to "Details".
    public static PdfPTable cards(Block... blocks) throws DocumentException {
        float[] widths = new float[blocks.length * 2 - 1];
        for (int i = 0; i < widths.length; i++) widths[i] = i % 2 == 0 ? 1f : 0.04f;
        PdfPTable t = new PdfPTable(widths);
        t.setWidthPercentage(100);
        t.setKeepTogether(true);
        for (int i = 0; i < blocks.length; i++) {
            if (i > 0) {
                PdfPCell gap = new PdfPCell(new Phrase(""));
                gap.setBorder(Rectangle.NO_BORDER);
                t.addCell(gap);
            }
            PdfPCell cell = new PdfPCell();
            cell.setBackgroundColor(SOFT);
            cell.setBorderColor(LINE);
            cell.setBorderWidth(0.6f);
            cell.setPadding(11);
            cell.setPaddingTop(8);
            Chunk heading = new Chunk(blocks[i].heading().toUpperCase(), font(7.5f, true, ROSE));
            heading.setCharacterSpacing(1f);
            cell.addElement(new Paragraph(heading));
            boolean first = true;
            for (String line : blocks[i].lines()) {
                if (line == null || line.isBlank()) continue;
                Paragraph p = new Paragraph(safe(line), first ? font(11, true, INK) : font(9.5f, false, BODY));
                p.setLeading(first ? 15 : 13);
                p.setSpacingBefore(first ? 2 : 0);
                cell.addElement(p);
                first = false;
            }
            t.addCell(cell);
        }
        t.setSpacingAfter(4);
        return t;
    }

    // A row of headline figures (label above a large value), used on reports.
    public static PdfPTable stats(String[][] labelValue) throws DocumentException {
        return cards(java.util.Arrays.stream(labelValue).map(s -> new Block(s[0], s[1])).toArray(Block[]::new));
    }

    // --- Tables -------------------------------------------------------------------

    // A full-width table whose navy header row repeats on every page.
    public static PdfPTable table(float[] widths, String[] headers, int[] aligns) throws DocumentException {
        PdfPTable t = new PdfPTable(widths);
        t.setWidthPercentage(100);
        t.setHeaderRows(1);
        t.setSplitLate(true);
        for (int i = 0; i < headers.length; i++) {
            Chunk chunk = new Chunk(headers[i].toUpperCase(), font(7.5f, true, Color.WHITE));
            chunk.setCharacterSpacing(0.6f);
            PdfPCell c = new PdfPCell(new Phrase(chunk));
            fill(c, NAVY);
            c.setPadding(7);
            c.setPaddingBottom(8);
            c.setHorizontalAlignment(aligns[i]);
            c.setVerticalAlignment(Element.ALIGN_MIDDLE);
            t.addCell(c);
        }
        return t;
    }

    // rowIndex drives the zebra striping; text wraps inside its cell.
    public static void row(PdfPTable t, int rowIndex, int[] aligns, String... values) {
        for (int i = 0; i < values.length; i++) {
            PdfPCell c = new PdfPCell(new Phrase(safe(values[i]), font(9, false, BODY)));
            c.setBackgroundColor(rowIndex % 2 == 1 ? STRIPE : Color.WHITE);
            c.setBorder(Rectangle.BOTTOM);
            c.setBorderColor(LINE);
            c.setBorderWidth(0.5f);
            c.setPadding(6.5f);
            c.setLeading(0, 1.25f);
            c.setHorizontalAlignment(aligns[i]);
            t.addCell(c);
        }
    }

    // Bold closing row of a table (totals). The label spreads over the empty
    // cells that follow it, so a long label never wraps inside a narrow column.
    public static void totalRow(PdfPTable t, int[] aligns, String... values) {
        for (int i = 0; i < values.length; i++) {
            int span = 1;
            if (i == 0) {
                while (span < values.length - 1 && values[span].isEmpty()) span++;
            }
            PdfPCell c = new PdfPCell(new Phrase(safe(values[i]), font(9.5f, true, INK)));
            c.setColspan(span);
            c.setBackgroundColor(new Color(226, 232, 240));
            c.setBorder(Rectangle.TOP);
            c.setBorderColor(NAVY);
            c.setBorderWidth(1f);
            c.setPadding(7.5f);
            c.setHorizontalAlignment(aligns[i]);
            t.addCell(c);
            i += span - 1;
        }
    }

    // A filled cell with a hairline border in its own colour, so neighbouring
    // filled cells meet without a visible seam.
    private static void fill(PdfPCell c, Color color) {
        c.setBackgroundColor(color);
        c.setBorder(Rectangle.BOX);
        c.setBorderColor(color);
        c.setBorderWidth(0.6f);
    }

    // Right-hand totals box: label/value rows, then the grand total on a navy bar.
    public static PdfPTable summary(String[][] rows, String grandLabel, String grandValue) throws DocumentException {
        PdfPTable t = new PdfPTable(new float[]{1.3f, 1});
        t.setWidthPercentage(46);
        t.setHorizontalAlignment(RIGHT);
        t.setKeepTogether(true);
        t.setSpacingBefore(10);
        for (String[] r : rows) {
            PdfPCell label = new PdfPCell(new Phrase(safe(r[0]), font(9.5f, false, BODY)));
            PdfPCell value = new PdfPCell(new Phrase(safe(r[1]), font(9.5f, false, INK)));
            for (PdfPCell c : new PdfPCell[]{label, value}) {
                c.setBorder(Rectangle.BOTTOM);
                c.setBorderColor(LINE);
                c.setBorderWidth(0.5f);
                c.setPadding(6);
            }
            value.setHorizontalAlignment(RIGHT);
            t.addCell(label);
            t.addCell(value);
        }
        PdfPCell label = new PdfPCell(new Phrase(safe(grandLabel).toUpperCase(), font(10, true, Color.WHITE)));
        PdfPCell value = new PdfPCell(new Phrase(safe(grandValue), font(12, true, Color.WHITE)));
        for (PdfPCell c : new PdfPCell[]{label, value}) {
            fill(c, NAVY);
            c.setPadding(9);
            c.setVerticalAlignment(Element.ALIGN_MIDDLE);
        }
        value.setHorizontalAlignment(RIGHT);
        t.addCell(label);
        t.addCell(value);
        return t;
    }

    // A highlighted status line, e.g. "PAID IN FULL" or "BALANCE DUE".
    public static PdfPTable stamp(String text, Color color) {
        PdfPTable t = new PdfPTable(1);
        t.setWidthPercentage(100);
        t.setKeepTogether(true);
        t.setSpacingBefore(14);
        PdfPCell c = new PdfPCell(new Phrase(safe(text), font(11, true, color)));
        c.setBackgroundColor(SOFT);
        c.setBorder(Rectangle.LEFT);
        c.setBorderColor(color);
        c.setBorderWidth(3.5f);
        c.setPadding(11);
        c.setPaddingLeft(14);
        t.addCell(c);
        return t;
    }

    // Signature lines with a caption under each, kept together on one page.
    public static PdfPTable signatures(String... captions) throws DocumentException {
        float[] widths = new float[captions.length * 2 - 1];
        for (int i = 0; i < widths.length; i++) widths[i] = i % 2 == 0 ? 1f : 0.35f;
        PdfPTable t = new PdfPTable(widths);
        t.setWidthPercentage(100);
        t.setKeepTogether(true);
        t.setSpacingBefore(54);
        for (int i = 0; i < captions.length; i++) {
            if (i > 0) {
                PdfPCell gap = new PdfPCell(new Phrase(""));
                gap.setBorder(Rectangle.NO_BORDER);
                t.addCell(gap);
            }
            PdfPCell c = new PdfPCell(new Phrase(safe(captions[i]), font(8.5f, false, MUTED)));
            c.setBorder(Rectangle.TOP);
            c.setBorderColor(BODY);
            c.setBorderWidth(0.8f);
            c.setPaddingTop(6);
            c.setHorizontalAlignment(CENTER);
            t.addCell(c);
        }
        return t;
    }

    // --- Footer (drawn inside the bottom margin of every page) ----------------------

    private static final class Footer extends PdfPageEventHelper {
        private static final float PAGE_TOTAL_WIDTH = 16;
        private final String generated = "Computer-generated document · " + LocalDateTime.now().format(STAMP);
        private PdfTemplate pageTotal;
        private BaseFont base;

        @Override
        public void onOpenDocument(PdfWriter writer, Document doc) {
            pageTotal = writer.getDirectContent().createTemplate(PAGE_TOTAL_WIDTH, 10);
            base = font(8, false, MUTED).getCalculatedBaseFont(false);
        }

        @Override
        public void onEndPage(PdfWriter writer, Document doc) {
            PdfContentByte cb = writer.getDirectContent();
            float left = doc.left(), right = doc.right(), top = doc.bottom() - 16;
            cb.saveState();
            cb.setColorStroke(LINE);
            cb.setLineWidth(0.8f);
            cb.moveTo(left, top);
            cb.lineTo(right, top);
            cb.stroke();
            cb.restoreState();

            Font muted = font(8, false, MUTED);
            ColumnText.showTextAligned(cb, LEFT, new Phrase(COMPANY + " · " + ADDRESS, font(8, true, BODY)), left, top - 13, 0);
            ColumnText.showTextAligned(cb, LEFT, new Phrase(PHONE + " · " + EMAIL + " · " + generated, muted), left, top - 24, 0);
            ColumnText.showTextAligned(cb, RIGHT, new Phrase("Page " + writer.getPageNumber() + " of", muted), right - PAGE_TOTAL_WIDTH - 2, top - 13, 0);
            cb.addTemplate(pageTotal, right - PAGE_TOTAL_WIDTH, top - 13);
        }

        @Override
        public void onCloseDocument(PdfWriter writer, Document doc) {
            pageTotal.beginText();
            pageTotal.setFontAndSize(base, 8);
            pageTotal.setColorFill(MUTED);
            pageTotal.setTextMatrix(0, 0);
            pageTotal.showText(String.valueOf(writer.getPageNumber() - 1));
            pageTotal.endText();
        }
    }
}
