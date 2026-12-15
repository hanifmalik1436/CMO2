package com.cmo2.assets.email;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EmailContentTest {

    private static final String DRAFT = """
            **Subject:** "Your free guide"
            Preview: Five steps, no pressure.

            Hi {{first_name}},

            Read **this** and [our site](https://acme.test/about).
            <script>alert('x')</script>

            - One
            - Two

            Button: Get the guide
            """;

    @Test
    void labelsAreTakenOutAndTheRestIsTheMessage() {
        EmailContent c = EmailContent.parse(DRAFT);
        assertThat(c.subject()).isEqualTo("Your free guide");
        assertThat(c.preview()).isEqualTo("Five steps, no pressure.");
        assertThat(c.buttonText()).isEqualTo("Get the guide");
        assertThat(c.markdown()).startsWith("Hi {{first_name}},").doesNotContain("Subject").doesNotContain("Button");
        assertThat(c.problem()).isNull();
    }

    @Test
    void translatedLabelsAreUnderstood() {
        EmailContent c = EmailContent.parse("Asunto: Tu guía gratis\nVista previa: Cinco pasos\n\nHola\n\nBotón: Descargar");
        assertThat(c.subject()).isEqualTo("Tu guía gratis");
        assertThat(c.preview()).isEqualTo("Cinco pasos");
        assertThat(c.buttonText()).isEqualTo("Descargar");
    }

    @Test
    void aDraftWithoutASubjectCantBeSent() {
        assertThat(EmailContent.parse("Just a message").problem()).contains("no subject line");
        assertThat(EmailContent.parse("Subject: " + "x".repeat(151) + "\n\nHi").problem()).contains("150");
    }

    @Test
    void theHtmlEscapesTextAndOnlyLinksWhereItShould() {
        String html = EmailContent.parse(DRAFT).html("Acme & Sons", "https://media.test/g.pdf", "g.pdf");
        assertThat(html).doesNotContain("<script>").contains("&lt;script&gt;");
        assertThat(html).contains("<strong>this</strong>");
        assertThat(html).contains("<a href=\"https://acme.test/about\"");
        assertThat(html).contains("{{contact.first_name}}");
        assertThat(html).contains("<li style=\"margin:0 0 6px;\">One</li>");
        assertThat(html).contains("href=\"https://media.test/g.pdf\"").contains(">Get the guide</a>");
        assertThat(html).contains("Acme &amp; Sons").contains("unsubscribe");
        assertThat(html).contains("display:none").contains("Five steps, no pressure.");

        String noFile = EmailContent.parse(DRAFT).html("Acme", null, null);
        assertThat(noFile).doesNotContain("media.test").contains("font-weight:bold;\">Get the guide</p>");
        // A javascript: link is left as text.
        assertThat(EmailContent.parse("Subject: s\n\n[x](javascript:alert(1))").html("A", null, null)).doesNotContain("href=\"javascript");
    }

    @Test
    void theEbookPdfHasACoverAndTheContent() throws Exception {
        String md = "# Three Paths\n\nIntro line.\n\n## Path one\n- **Sell** directly\n1. First\n\n---\n\nEnd.";
        byte[] pdf = EbookPdf.render(md, "Fallback", "Acme Homes");
        try (var doc = Loader.loadPDF(pdf)) {
            assertThat(doc.getNumberOfPages()).isGreaterThanOrEqualTo(2);
            String text = new PDFTextStripper().getText(doc);
            assertThat(text).contains("Three Paths").contains("ACME HOMES").contains("Path one").contains("Sell directly").contains("End.");
        }
        assertThat(EbookPdf.title("No heading here", "Fallback")).isEqualTo("Fallback");
    }

    @Test
    void filesAreRecognisedByTheirContentNotTheirName() {
        assertThat(EmailPublisher.sniff("%PDF-1.7 rest".getBytes())).isEqualTo("application/pdf");
        assertThat(EmailPublisher.sniff(new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10})).isEqualTo("image/png");
        assertThat(EmailPublisher.sniff(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0})).isEqualTo("image/jpeg");
        assertThat(EmailPublisher.sniff("MZ fake exe".getBytes())).isNull();
        assertThat(EmailPublisher.fileName("../../etc/My Guide!.exe", "application/pdf")).isEqualTo("My Guide.pdf");
        assertThat(EmailPublisher.slug("Your Three Paths Forward!")).isEqualTo("your-three-paths-forward");
    }
}
