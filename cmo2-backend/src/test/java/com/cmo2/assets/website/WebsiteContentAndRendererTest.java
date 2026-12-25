package com.cmo2.assets.website;

import com.cmo2.assets.landing.LandingPage.Brand;
import com.cmo2.assets.website.WebsiteRenderer.Look;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListForms;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Website drafts: page markers and labels, the checks, and the HTML (escaped, scoped, no running scripts). */
class WebsiteContentAndRendererTest {

    private static final String SITE = """
            === PAGE: Home | / ===
            Title: Acme | Strong and steady
            Description: Coaching for busy people.
            Headline: Get **stronger**
            Subheadline: Friendly coaching.

            ## Why us
            We listen. <script>alert(1)</script>

            Button: Book a visit

            === PAGE: Services | /services ===
            Title: Services
            ## Training
            One to one.

            === PAGE: Contact Us | /contact ===
            Headline: Talk to us
            We reply quickly.
            """ + WebsiteContent.fixedPages("Acme Fitness");

    private static final Brand BRAND = new Brand("Acme <Fitness>", "https://cdn.example/logo.png", "acme.example",
            "+1 555 0100", "hi@acme.example", "Austin");

    private final WebsiteRenderer renderer = new WebsiteRenderer("https://forms.example/widget/form/");

    @Test
    void pagesAreReadFromTheirMarkersAndLabels() {
        WebsiteContent c = WebsiteContent.parse("Ignored intro\n" + SITE);
        assertThat(c.pages()).extracting(WebsiteContent.Page::path)
                .containsExactly("/", "/services", "/contact", "/thank-you", "/privacy-policy");
        WebsiteContent.Page home = c.pages().get(0);
        assertThat(home.seoTitle()).isEqualTo("Acme | Strong and steady");
        assertThat(home.description()).isEqualTo("Coaching for busy people.");
        assertThat(home.headline()).isEqualTo("Get **stronger**");
        assertThat(home.buttonText()).isEqualTo("Book a visit");
        assertThat(home.markdown()).startsWith("## Why us").doesNotContain("Button:");
        assertThat(home.fileName()).isEqualTo("index.html");
        assertThat(c.pages().get(1).fileName()).isEqualTo("services.html");
        // The owner's note on the privacy template is never part of the page.
        assertThat(c.byPath("/privacy-policy").markdown()).doesNotContainIgnoringCase("owner note").contains("Acme Fitness");
        assertThat(c.problem()).isNull();
        // Bold labels and wholly bold values are read too.
        WebsiteContent.Page bold = WebsiteContent.parse("=== PAGE: Home | / ===\n**Headline:** Hello\nSubheadline: **Hi there**\nText").pages().get(0);
        assertThat(bold.headline()).isEqualTo("Hello");
        assertThat(bold.subheadline()).isEqualTo("Hi there");
    }

    @Test
    void unusableSitesSayWhy() {
        assertThat(WebsiteContent.parse("Just text").problem()).contains("no pages");
        assertThat(WebsiteContent.parse("=== PAGE: Home | / ===\nHi\n=== PAGE: Again | / ===\nHi").problem()).contains("Two pages");
        assertThat(WebsiteContent.parse("=== PAGE: Home | / ===\nHi\n=== PAGE: Bad | /a b ===\nHi").problem()).contains("path");
        assertThat(WebsiteContent.parse("=== PAGE: Home | / ===\nHi\n=== PAGE: Bad | services ===\nHi").problem()).contains("path");
        assertThat(WebsiteContent.parse("=== PAGE: About | /about ===\nHi").problem()).contains("path /");
        assertThat(WebsiteContent.parse("=== PAGE: Home | / ===\n").problem()).contains("empty");
        assertThat(WebsiteContent.parse("=== PAGE: Home | / ===\nHi {{first_name}}").problem()).contains("{{first_name}}");
    }

    @Test
    void pagesAreEscapedScopedAndLinkedForWhereTheyGo() {
        WebsiteContent c = WebsiteContent.parse(SITE);
        String file = renderer.file(c, 0, BRAND, Look.DEFAULT);
        assertThat(file).startsWith("<!DOCTYPE html>").contains("<title>Acme | Strong and steady</title>",
                "<meta name=\"description\" content=\"Coaching for busy people.\">", "href=\"services.html\"",
                "<strong>stronger</strong>", "&lt;script&gt;alert(1)&lt;/script&gt;", "alt=\"Acme &lt;Fitness&gt;\"",
                "href=\"tel:+15550100\"", "href=\"mailto:hi@acme.example\"", "href=\"privacy-policy.html\"");
        // The only script element is the JSON-LD data block, with "<" escaped inside it.
        assertThat(file.split("<script", -1)).hasSize(2);
        assertThat(file).contains("<script type=\"application/ld+json\">").contains("Acme \\u003cFitness\\u003e");
        // Only the home page carries the business facts.
        assertThat(renderer.file(c, 1, BRAND, Look.DEFAULT)).doesNotContain("ld+json");

        String ghl = renderer.ghl(c, 1, BRAND, new Look("#123abc", null, null, null));
        assertThat(ghl).startsWith("<style>.cmo2-site{--accent:#123abc").contains("href=\"/contact\"", "href=\"/\"",
                "class=\"s-on\" aria-current=\"page\">Services").doesNotContain("<html", "<body");
        // Every rule is scoped, so the block can't restyle the rest of the GHL page.
        String css = ghl.substring("<style>".length(), ghl.indexOf("</style>"));
        for (String rule : css.replaceAll("@media[^{]*\\{", "").split("}")) {
            if (!rule.isBlank()) assertThat(rule.strip()).startsWith(".cmo2-site");
        }
        // A colour that isn't #rrggbb falls back to the default.
        assertThat(renderer.ghl(c, 1, BRAND, new Look("red;}body{x", null, null, null))).contains("--accent:#4f46e5");

        String preview = renderer.preview(c, 2, BRAND, Look.DEFAULT);
        assertThat(preview).contains("id=\"p-home\"", "id=\"p-services\"", "href=\"#p-services\"",
                "body:not(:has(.s-pg:target)) #p-contact{display:block}");
    }

    @Test
    void theContactFormIsOnlyThereWhenChosenAndTheZipHoldsEveryPage() throws Exception {
        WebsiteContent c = WebsiteContent.parse(SITE);
        assertThat(renderer.ghl(c, 2, BRAND, Look.DEFAULT)).doesNotContain("<iframe");
        assertThat(renderer.ghl(c, 2, BRAND, new Look(null, "abc123", "Contact", null)))
                .contains("<iframe class=\"s-form\" src=\"https://forms.example/widget/form/abc123\"");
        assertThat(renderer.ghl(c, 2, BRAND, new Look(null, null, null, "https://link.agency.example/widget/form/xyz")))
                .contains("src=\"https://link.agency.example/widget/form/xyz\"");
        assertThat(renderer.ghl(c, 0, BRAND, new Look(null, "abc123", "Contact", null))).doesNotContain("<iframe");
        assertThat(renderer.ghl(c, 2, BRAND, new Look(null, "bad id\"", null, null))).doesNotContain("<iframe");
        assertThat(renderer.preview(c, 2, BRAND, new Look(null, "abc123", "Contact", null))).doesNotContain("<iframe")
                .contains("“Contact”");

        List<String> names = new ArrayList<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(renderer.zip(c, BRAND, Look.DEFAULT)))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) names.add(e.getName());
        }
        assertThat(names).containsExactly("index.html", "services.html", "contact.html", "thank-you.html",
                "privacy-policy.html", "README.txt");
    }

    @Test
    void formListingIsPagedWithinGhlLimits() {
        assertThat(new ListForms(0).skip()).isZero();
        assertThatThrownBy(() -> new ListForms(-1)).isInstanceOf(IllegalArgumentException.class);
    }
}
