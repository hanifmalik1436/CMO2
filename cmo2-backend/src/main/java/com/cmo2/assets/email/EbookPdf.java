package com.cmo2.assets.email;

import com.cmo2.assets.email.MarkdownBlocks.Block;
import com.cmo2.assets.email.MarkdownBlocks.Span;
import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.ListItem;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.ColumnText;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;
import com.lowagie.text.pdf.draw.LineSeparator;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * An approved eBook as a branded PDF: a cover with its title and the company's name, then the
 * content from its Markdown, with the company and page number in the footer.
 */
public final class EbookPdf {

    private EbookPdf() {}

    private static final Color INK = new Color(17, 24, 39);
    private static final Color BODY = new Color(55, 65, 81);
    private static final Color BRAND = new Color(79, 70, 229);
    private static final Color MUTED = new Color(107, 114, 128);

    /** The title used on the cover: the first heading, else {@code fallbackTitle}. */
    public static String title(String markdown, String fallbackTitle) {
        for (Block b : MarkdownBlocks.parse(markdown)) {
            if (b.kind() == MarkdownBlocks.Kind.HEADING) return MarkdownBlocks.plain(b.lines().get(0));
        }
        return fallbackTitle == null || fallbackTitle.isBlank() ? "Guide" : fallbackTitle;
    }

    public static byte[] render(String markdown, String fallbackTitle, String companyName) {
        String title = title(markdown, fallbackTitle);
        String company = companyName == null || companyName.isBlank() ? "" : companyName;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 64, 64, 72, 72);
        PdfWriter writer = PdfWriter.getInstance(doc, out);
        writer.setPageEvent(new Footer(company));
        doc.addTitle(title);
        if (!company.isEmpty()) doc.addAuthor(company);
        doc.open();

        cover(writer, doc, title, company);
        doc.newPage();

        addMarkdown(doc, markdown, title);
        doc.close();
        return out.toByteArray();
    }

    /**
     * Adds {@code markdown}'s headings, paragraphs, lists and rules to {@code doc}, in the eBook's
     * style. The first heading equal to {@code skipHeading} is left out (it is already shown above).
     */
    public static void addMarkdown(Document doc, String markdown, String skipHeading) {
        boolean skippedTitle = false;
        for (Block block : MarkdownBlocks.parse(markdown)) {
            switch (block.kind()) {
                case HEADING -> {
                    String text = block.lines().get(0);
                    if (!skippedTitle && MarkdownBlocks.plain(text).equals(skipHeading)) { // already shown above
                        skippedTitle = true;
                        continue;
                    }
                    int size = block.level() <= 1 ? 20 : block.level() == 2 ? 16 : 13;
                    Paragraph p = line(text, size, Font.BOLD, block.level() <= 2 ? BRAND : INK);
                    p.setSpacingBefore(block.level() <= 2 ? 18 : 12);
                    p.setSpacingAfter(6);
                    p.setKeepTogether(true);
                    doc.add(p);
                }
                case PARAGRAPH -> {
                    Paragraph p = line(String.join(" ", block.lines()), 11, Font.NORMAL, BODY);
                    p.setLeading(16);
                    p.setSpacingAfter(9);
                    doc.add(p);
                }
                case BULLETS, NUMBERED -> {
                    com.lowagie.text.List list = new com.lowagie.text.List(block.kind() == MarkdownBlocks.Kind.NUMBERED, 16);
                    if (block.kind() == MarkdownBlocks.Kind.BULLETS) list.setListSymbol(new Chunk("•  ", font(11, Font.BOLD, BRAND)));
                    for (String item : block.lines()) {
                        ListItem li = new ListItem();
                        li.setLeading(16);
                        li.setSpacingAfter(4);
                        addSpans(li, item, 11, Font.NORMAL, BODY);
                        list.add(li);
                    }
                    doc.add(list);
                    doc.add(spacer(6));
                }
                case RULE -> doc.add(new Chunk(new LineSeparator(0.5f, 100, new Color(229, 231, 235), Element.ALIGN_CENTER, -4)));
            }
        }
    }

    /** The cover is drawn at fixed positions, so it is always exactly one page. */
    private static void cover(PdfWriter writer, Document doc, String title, String company) {
        Rectangle page = doc.getPageSize();
        float w = page.getWidth(), h = page.getHeight();
        float bandBottom = h * 0.52f;
        PdfContentByte under = writer.getDirectContentUnder();
        under.saveState();
        under.setColorFill(BRAND);
        under.rectangle(0, bandBottom, w, h - bandBottom);
        under.fill();
        under.restoreState();

        ColumnText ct = new ColumnText(writer.getDirectContent());
        ct.setSimpleColumn(doc.left(), bandBottom + 48, doc.right(), h - h * 0.16f);
        ct.setAlignment(Element.ALIGN_LEFT);
        if (!company.isEmpty()) {
            Paragraph by = new Paragraph(company.toUpperCase(), font(11, Font.BOLD, new Color(224, 231, 255)));
            by.setSpacingAfter(14);
            ct.addElement(by);
        }
        Paragraph t = new Paragraph(title, font(30, Font.BOLD, Color.WHITE));
        t.setLeading(36);
        ct.addElement(t);
        try {
            ct.go();
        } catch (com.lowagie.text.DocumentException e) {
            throw new IllegalStateException("Could not draw the eBook cover", e);
        }
        ColumnText.showTextAligned(writer.getDirectContent(), Element.ALIGN_LEFT,
                new com.lowagie.text.Phrase(company.isEmpty() ? "A practical guide" : "A practical guide from " + company,
                        font(12, Font.NORMAL, MUTED)), doc.left(), bandBottom - 36, 0);
        writer.setPageEmpty(false);
    }

    private static Paragraph line(String text, float size, int style, Color color) {
        Paragraph p = new Paragraph();
        addSpans(p, text, size, style, color);
        return p;
    }

    private static void addSpans(com.lowagie.text.Phrase target, String text, float size, int style, Color color) {
        List<Span> spans = MarkdownBlocks.spans(text);
        for (Span s : spans) {
            int st = style | (s.bold() ? Font.BOLD : 0) | (s.italic() ? Font.ITALIC : 0);
            Chunk c = new Chunk(s.text(), font(size, st, s.link() != null ? BRAND : color));
            if (s.link() != null) c.setAnchor(s.link());
            target.add(c);
        }
    }

    private static Paragraph spacer(float height) {
        Paragraph p = new Paragraph(" ");
        p.setLeading(height);
        return p;
    }

    private static Font font(float size, int style, Color color) {
        return new Font(Font.HELVETICA, size, style, color);
    }

    /** Company name and page number at the foot of every page after the cover. */
    private static final class Footer extends PdfPageEventHelper {
        private final String company;

        Footer(String company) {
            this.company = company;
        }

        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            int page = writer.getPageNumber();
            if (page == 1) return;
            PdfContentByte cb = writer.getDirectContent();
            Font f = font(8, Font.NORMAL, MUTED);
            float y = document.bottom() - 30;
            ColumnText.showTextAligned(cb, Element.ALIGN_LEFT, new com.lowagie.text.Phrase(company, f), document.left(), y, 0);
            ColumnText.showTextAligned(cb, Element.ALIGN_RIGHT, new com.lowagie.text.Phrase(String.valueOf(page - 1), f),
                    document.right(), y, 0);
        }
    }
}
