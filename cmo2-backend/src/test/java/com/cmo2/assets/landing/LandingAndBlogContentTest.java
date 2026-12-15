package com.cmo2.assets.landing;

import com.cmo2.assets.blog.BlogContent;
import com.cmo2.assets.landing.LandingPage.Brand;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LandingAndBlogContentTest {

    private static final String PAGE = """
            Subject: A clear answer, {FirstName}
            Preview: What we do and what happens next.
            Headline: Know your options <script>alert(1)</script>
            Subheadline: Plain-English help for owners.

            ## What we do
            We explain **every option** side by side. [Learn more](https://acme.test/about) [bad](javascript:alert(1))

            - One
            - Two

            Button: Book a free call
            """;

    private static final Brand BRAND = new Brand("Acme & Sons", "https://media.test/logo.png", "acme.test",
            "+1 (844) 937-2982", "hello@acme.test", "Austin");

    @Test
    void aLandingPageReadsItsLabels() {
        LandingContent c = LandingContent.parse(PAGE);
        assertThat(c.subject()).isEqualTo("A clear answer, {FirstName}");
        assertThat(c.ghlSubject()).isEqualTo("A clear answer, {{contact.first_name}}");
        assertThat(c.headline()).startsWith("Know your options");
        assertThat(c.subheadline()).isEqualTo("Plain-English help for owners.");
        assertThat(c.buttonText()).isEqualTo("Book a free call");
        assertThat(c.markdown()).startsWith("## What we do").doesNotContain("Headline").doesNotContain("Button");
        assertThat(c.problem()).isNull();

        // Without labels: the first "# " heading is the headline and the subject.
        LandingContent plain = LandingContent.parse("# Sell without stress\n\nWe buy houses.\n\nTitular ignorado");
        assertThat(plain.headline()).isEqualTo("Sell without stress");
        assertThat(plain.subject()).isEqualTo("Sell without stress");
        assertThat(LandingContent.parse("Just text").problem()).contains("no headline");
        assertThat(LandingContent.parse("Headline: Hi\n\nAbout {PropertyAddress}").problem()).contains("{PropertyAddress}");
        // Spanish labels, from the translated copy.
        LandingContent es = LandingContent.parse("Asunto: Hola\nTitular: Conozca sus opciones\nSubtítulo: Ayuda clara\n\nTexto");
        assertThat(es.headline()).isEqualTo("Conozca sus opciones");
        assertThat(es.subheadline()).isEqualTo("Ayuda clara");
    }

    @Test
    void theWebPageIsEscapedBrandedAndScriptFree() {
        LandingContent c = LandingContent.parse(PAGE);
        String html = LandingPage.webPage(c, BRAND);
        assertThat(html).startsWith("<!DOCTYPE html>")
                .contains("src=\"https://media.test/logo.png\"")
                .contains("href=\"https://acme.test\"")
                .contains("Acme &amp; Sons")
                .contains("href=\"tel:+18449372982\"")
                .contains("mailto:hello@acme.test")
                .contains("&lt;script&gt;")
                .contains("<strong>every option</strong>")
                .contains("Book a free call")
                .doesNotContain("<script")
                .doesNotContain("href=\"javascript")
                // No contact on a web page: placeholders are dropped, not shown.
                .doesNotContain("{FirstName}").doesNotContain("{{contact");

        String fragment = LandingPage.funnelFragment(c, BRAND);
        assertThat(fragment).startsWith("<style>.cmo2-lp{").contains("<div class=\"cmo2-lp\">").doesNotContain("<html").doesNotContain("<body");

        // Without a logo the company name is shown; a website that isn't a link is left out.
        String noLogo = LandingPage.webPage(c, new Brand("Acme", null, "not a site", null, null, null));
        assertThat(noLogo).contains("<span class=\"lp-name\">Acme</span>").doesNotContain("class=\"lp-cta\"");
    }

    @Test
    void theEmailLinksToThePageOrTheWebsite() {
        LandingContent c = LandingContent.parse(PAGE);
        String withPage = LandingPage.email(c, BRAND, "https://funnel.acme.test/offer");
        assertThat(withPage).contains("href=\"https://funnel.acme.test/offer\"").contains("View this page online")
                .contains("src=\"https://media.test/logo.png\"").contains("<title>A clear answer, {{contact.first_name}}</title>")
                .doesNotContain("<script").contains("unsubscribe");
        String noPage = LandingPage.email(c, BRAND, null);
        assertThat(noPage).contains("href=\"https://acme.test\"").doesNotContain("View this page online");
    }

    @Test
    void aBlogPostReadsBothLayouts() {
        BlogContent generator = BlogContent.parse("""
                # Three questions before you sell
                Description: What to check first.

                Intro paragraph.

                ## 1. Who is on the title?
                Check the **records**.
                """);
        assertThat(generator.title()).isEqualTo("Three questions before you sell");
        assertThat(generator.description()).isEqualTo("What to check first.");
        assertThat(generator.slug()).isEqualTo("three-questions-before-you-sell");
        assertThat(generator.problem()).isNull();
        assertThat(generator.html()).contains("<h2>1. Who is on the title?</h2>").contains("<strong>records</strong>")
                .doesNotContain("style=").doesNotContain("Description");

        // The Content Studio's website article: labelled SEO title and meta description, then an H1.
        BlogContent studio = BlogContent.parse("""
                **SEO title:** Selling an inherited home in Texas
                **Meta description (max 155 characters):** A plain guide to the first three steps.

                # Selling an inherited home: where to start
                Most owners start in the wrong place.
                """);
        assertThat(studio.title()).isEqualTo("Selling an inherited home in Texas");
        assertThat(studio.description()).isEqualTo("A plain guide to the first three steps.");
        assertThat(studio.markdown()).startsWith("## Selling an inherited home: where to start");

        // No description: the first paragraph, cut at a word.
        BlogContent noDesc = BlogContent.parse("# Título con acentos\n\n" + "word ".repeat(60));
        assertThat(noDesc.description()).hasSizeLessThanOrEqualTo(160).endsWith("…");
        assertThat(noDesc.slug()).isEqualTo("titulo-con-acentos");

        assertThat(BlogContent.parse("# Hi {FirstName}\n\nText").problem()).contains("{FirstName}");
        assertThat(BlogContent.parse("No title here").problem()).contains("no title");
    }

    @Test
    void readsTheBlockLayoutOfOlderDrafts() {
        LandingContent c = LandingContent.parse("""
                Headline
                Behind on property taxes? Would you consider an offer?

                Subheadline
                If you'd rather keep it, we can review a relief option.

                Primary call to action
                Start my confidential review

                Hero support (short reassurance)
                - Private company, not the county

                Form (5 fields; do not collapse)
                - First Name
                - Email

                Form button
                Start my confidential review

                Section: How it works
                - A quiet call
                  We confirm your real timeline.

                Secondary call to action (same as primary)
                Start my confidential review

                Standard disclaimer
                We are not a law firm.
                """);
        assertThat(c.problem()).isNull();
        assertThat(c.headline()).isEqualTo("Behind on property taxes? Would you consider an offer?");
        assertThat(c.subject()).isEqualTo(c.headline());
        assertThat(c.subheadline()).isEqualTo("If you'd rather keep it, we can review a relief option.");
        assertThat(c.buttonText()).isEqualTo("Start my confidential review");
        assertThat(c.markdown())
                .contains("- Private company, not the county", "## How it works", "We confirm your real timeline.", "We are not a law firm.")
                .doesNotContain("Hero support", "First Name", "Form", "Secondary", "Standard disclaimer", "Start my confidential review");
        // The labelled layout is left as it is.
        assertThat(LandingContent.fromBlockLayout(PAGE)).isEqualTo(PAGE);
    }

    @Test
    void anIndentedLineStaysInsideItsListItem() {
        String html = com.cmo2.assets.email.MarkdownHtml.render("""
                - Can I keep it?
                  Often, yes.
                - Next

                After the list.
                """, com.cmo2.assets.email.MarkdownHtml.Style.BLOG);
        assertThat(html).contains("<li>Can I keep it?<br>Often, yes.</li>", "<li>Next</li>", "<p>After the list.</p>");
    }
}
