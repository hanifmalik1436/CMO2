package com.cmo2.assets.landing;

import com.cmo2.assets.email.EbookPdf;
import com.cmo2.assets.landing.LandingPage.Brand;
import com.lowagie.text.Anchor;
import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * A landing page as a PDF, for GoHighLevel's media library (which refuses .html files): the
 * company's name and website, a hero band with the headline, subheadline and a clickable button,
 * the sections, a second button and a contact footer. No logo: it would have to be fetched.
 */
public final class LandingPdf {

    private LandingPdf() {}

    private static final Color INK = new Color(17, 24, 39);
    private static final Color BODY = new Color(55, 65, 81);
    private static final Color BRAND = new Color(79, 70, 229);
    private static final Color HERO = new Color(238, 242, 255);
    private static final Color MUTED = new Color(107, 114, 128);

    /** {@code buttonUrl} is where the buttons go (the website); without one they are plain text. */
    public static byte[] render(LandingContent c, Brand b, String buttonUrl) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 56, 56, 48, 56);
        PdfWriter.getInstance(doc, out);
        doc.addTitle(c.headline());
        if (b.companyName() != null) doc.addAuthor(b.companyName());
        doc.open();

        PdfPTable top = new PdfPTable(2);
        top.setWidthPercentage(100);
        top.addCell(cell(new Phrase(nz(b.companyName()), font(14, Font.BOLD, INK)), Element.ALIGN_LEFT, null, 0));
        String site = b.websiteUrl();
        top.addCell(cell(site == null ? new Phrase("") : link(b.website().strip(), site, font(10, Font.NORMAL, BRAND)),
                Element.ALIGN_RIGHT, null, 0));
        doc.add(top);

        PdfPTable hero = new PdfPTable(1);
        hero.setWidthPercentage(100);
        hero.setSpacingBefore(14);
        hero.setSpacingAfter(18);
        PdfPCell band = cell(null, Element.ALIGN_CENTER, HERO, 28);
        Paragraph h = new Paragraph(c.headline(), font(24, Font.BOLD, INK));
        h.setAlignment(Element.ALIGN_CENTER);
        h.setLeading(30);
        band.addElement(h);
        if (c.subheadline() != null) {
            Paragraph sub = new Paragraph(c.subheadline(), font(12, Font.NORMAL, BODY));
            sub.setAlignment(Element.ALIGN_CENTER);
            sub.setLeading(18);
            sub.setSpacingBefore(10);
            band.addElement(sub);
        }
        band.addElement(button(c, buttonUrl));
        hero.addCell(band);
        doc.add(hero);

        EbookPdf.addMarkdown(doc, c.markdown(), c.headline());

        PdfPTable end = new PdfPTable(1);
        end.setWidthPercentage(100);
        end.setSpacingBefore(10);
        PdfPCell endCell = cell(null, Element.ALIGN_CENTER, null, 4);
        endCell.addElement(button(c, buttonUrl));
        end.addCell(endCell);
        doc.add(end);

        List<String> contact = new ArrayList<>();
        for (String s : new String[] {b.companyName(), b.city(), b.phone(), b.email(), b.website()}) {
            if (s != null && !s.isBlank()) contact.add(s.strip());
        }
        if (!contact.isEmpty()) {
            Paragraph foot = new Paragraph(String.join("  ·  ", contact), font(9, Font.NORMAL, MUTED));
            foot.setAlignment(Element.ALIGN_CENTER);
            foot.setSpacingBefore(22);
            doc.add(foot);
        }
        doc.close();
        return out.toByteArray();
    }

    private static PdfPTable button(LandingContent c, String url) {
        String text = c.buttonText() == null || c.buttonText().isBlank() ? "Get in touch" : c.buttonText().strip();
        Font f = font(12, Font.BOLD, Color.WHITE);
        PdfPTable t = new PdfPTable(1);
        t.setWidthPercentage(55);
        t.setHorizontalAlignment(Element.ALIGN_CENTER);
        t.setSpacingBefore(16);
        t.addCell(cell(url == null ? new Phrase(text, f) : link(text, url, f), Element.ALIGN_CENTER, BRAND, 10));
        return t;
    }

    private static Phrase link(String text, String url, Font f) {
        Anchor a = new Anchor(new Chunk(text, f));
        a.setReference(url);
        return a;
    }

    private static PdfPCell cell(Phrase content, int align, Color background, float padding) {
        PdfPCell cell = content == null ? new PdfPCell() : new PdfPCell(content);
        cell.setBorder(Rectangle.NO_BORDER);
        cell.setHorizontalAlignment(align);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setPadding(padding);
        if (background != null) cell.setBackgroundColor(background);
        return cell;
    }

    private static Font font(float size, int style, Color color) {
        return new Font(Font.HELVETICA, size, style, color);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
