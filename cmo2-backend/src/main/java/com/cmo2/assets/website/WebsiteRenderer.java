package com.cmo2.assets.website;

import com.cmo2.assets.email.EmailFrame;
import com.cmo2.assets.email.MarkdownHtml;
import com.cmo2.assets.email.MarkdownHtml.Style;
import com.cmo2.assets.email.MergeFields;
import com.cmo2.assets.landing.LandingPage.Brand;
import com.cmo2.assets.website.WebsiteContent.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * A website draft as HTML, in one responsive design scoped under {@code .cmo2-site}: header with the
 * logo and a menu (a {@code <details>} element on phones, so no scripts), a hero, the page's
 * Markdown, the contact details and an optional GHL form, and a footer. Every piece of text is
 * escaped; the only script element is the home page's JSON-LD data block, which never runs.
 */
@Component
public class WebsiteRenderer {

    public static final String DEFAULT_ACCENT = "#4f46e5";
    public static final Pattern HEX = Pattern.compile("^#[0-9a-fA-F]{6}$");
    public static final Pattern FORM_ID = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    public static final Pattern HTTPS_URL = Pattern.compile("^https://[A-Za-z0-9.-]+(:\\d+)?(/[^\\s\"<>]*)?$");
    private static final ObjectMapper JSON = new ObjectMapper();

    /** How the pages are used. */
    public enum Mode {
        /** A whole HTML file; menu links go to the other files (index.html, services.html…). */
        FILE,
        /** One block for a GHL website page's custom-code element; menu links use the GHL page paths. */
        GHL,
        /** Every page in one document for CMO²'s preview; menu links jump between them. */
        PREVIEW
    }

    /** The owner's choices: accent colour and the GHL form on the Contact page (by id, or a pasted link). */
    public record Look(String accent, String formId, String formName, String formUrl) {
        public static final Look DEFAULT = new Look(DEFAULT_ACCENT, null, null, null);

        public String safeAccent() {
            return accent != null && HEX.matcher(accent).matches() ? accent.toLowerCase() : DEFAULT_ACCENT;
        }
    }

    private final String formBase;

    public WebsiteRenderer(@Value("${cmo2.ghl.form-embed-base:${CMO2_GHL_FORM_EMBED_BASE:https://api.leadconnectorhq.com/widget/form/}}") String formBase) {
        this.formBase = formBase == null || formBase.isBlank() ? "https://api.leadconnectorhq.com/widget/form/" : formBase.strip();
    }

    /** Where the Contact page's form is loaded from, or null when there's no form. */
    public String formSrc(Look look) {
        if (look.formUrl() != null && HTTPS_URL.matcher(look.formUrl()).matches()) return look.formUrl();
        if (look.formId() != null && FORM_ID.matcher(look.formId()).matches() && HTTPS_URL.matcher(formBase).matches()) {
            return formBase + URLEncoder.encode(look.formId(), StandardCharsets.UTF_8);
        }
        return null;
    }

    private static final String CSS = """
            .cmo2-site{--accent:#4f46e5;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Arial,sans-serif;color:#1f2937;line-height:1.6;background:#ffffff;margin:0}
            .cmo2-site *{box-sizing:border-box}
            .cmo2-site a{color:var(--accent)}
            .cmo2-site .s-wrap{max-width:1080px;margin:0 auto;padding:0 24px}
            .cmo2-site .s-head{border-bottom:1px solid #e5e7eb;background:#ffffff}
            .cmo2-site .s-head .s-wrap{display:flex;align-items:center;justify-content:space-between;gap:16px;min-height:72px;flex-wrap:wrap}
            .cmo2-site .s-brand{display:flex;align-items:center;gap:10px;font-weight:700;font-size:20px;color:#111827;text-decoration:none}
            .cmo2-site .s-logo{max-height:48px;max-width:180px;height:auto;display:block}
            .cmo2-site .s-nav{display:flex;align-items:center;gap:22px;flex-wrap:wrap}
            .cmo2-site .s-nav a{color:#374151;text-decoration:none;font-size:15px}
            .cmo2-site .s-nav a.s-on{color:var(--accent);font-weight:700}
            .cmo2-site a.s-btn,.cmo2-site .s-nav a.s-btn{display:inline-block;background:var(--accent);color:#ffffff;text-decoration:none;font-weight:700;padding:12px 22px;border-radius:8px}
            .cmo2-site .s-menu{display:none;width:100%}
            .cmo2-site .s-menu summary{cursor:pointer;list-style:none;display:inline-block;padding:8px 14px;border:1px solid #d1d5db;border-radius:8px;font-size:14px;color:#111827}
            .cmo2-site .s-menu summary::-webkit-details-marker{display:none}
            .cmo2-site .s-menu .s-nav{flex-direction:column;align-items:flex-start;gap:14px;padding:14px 0}
            .cmo2-site .s-hero{background:#eef2ff;background:color-mix(in srgb,var(--accent) 9%,#ffffff);padding:72px 0;text-align:center}
            .cmo2-site .s-hero h1{margin:0 0 14px;font-size:42px;line-height:1.15;color:#111827}
            .cmo2-site .s-hero p{margin:0 auto 26px;max-width:680px;font-size:19px;color:#374151}
            .cmo2-site .s-body{max-width:820px;margin:0 auto;padding:48px 24px 24px;font-size:17px}
            .cmo2-site .s-body h2{font-size:26px !important;margin:40px 0 10px !important}
            .cmo2-site .s-body h3{font-size:19px !important}
            .cmo2-site .s-body a{color:var(--accent) !important}
            .cmo2-site .s-cta{text-align:center;padding:16px 24px 64px}
            .cmo2-site .s-contact{max-width:820px;margin:0 auto;padding:0 24px 56px;display:grid;gap:20px}
            .cmo2-site .s-card{border:1px solid #e5e7eb;border-radius:12px;padding:20px 22px}
            .cmo2-site .s-card h2{margin:0 0 10px;font-size:20px;color:#111827}
            .cmo2-site .s-card p{margin:0 0 6px}
            .cmo2-site .s-form{width:100%;min-height:640px;border:0;display:block}
            .cmo2-site .s-form-demo{border:2px dashed #d1d5db;border-radius:12px;padding:40px 20px;text-align:center;color:#6b7280}
            .cmo2-site .s-foot{background:#111827;color:#d1d5db;padding:32px 0;font-size:14px}
            .cmo2-site .s-foot .s-wrap{display:flex;flex-wrap:wrap;justify-content:space-between;gap:16px}
            .cmo2-site .s-foot a{color:#ffffff;text-decoration:none}
            .cmo2-site .s-foot p{margin:0 0 6px}
            @media (max-width:720px){.cmo2-site .s-head .s-wide{display:none}.cmo2-site .s-menu{display:block}.cmo2-site .s-hero{padding:48px 0}.cmo2-site .s-hero h1{font-size:30px}.cmo2-site .s-hero p{font-size:17px}}
            """;

    private static String css(Look look) {
        return CSS.replace("\n", "").replace("--accent:#4f46e5", "--accent:" + look.safeAccent());
    }

    /** One page as a whole HTML document (for the ZIP and the download). */
    public String file(WebsiteContent site, int index, Brand brand, Look look) {
        Page page = site.pages().get(index);
        return "<!DOCTYPE html><html lang=\"en\"><head>" + head(page, brand)
                + "<style>body{margin:0}" + css(look) + "</style></head><body>"
                + "<div class=\"cmo2-site\">" + body(site, page, brand, look, Mode.FILE) + "</div>"
                + jsonLd(page, brand) + "</body></html>";
    }

    /** One page as a block for a GHL website page's custom-code element. */
    public String ghl(WebsiteContent site, int index, Brand brand, Look look) {
        Page page = site.pages().get(index);
        return "<style>" + css(look) + "</style><div class=\"cmo2-site\">" + body(site, page, brand, look, Mode.GHL) + "</div>"
                + jsonLd(page, brand);
    }

    /** Every page in one document, showing {@code index} first; the menu jumps between pages without scripts. */
    public String preview(WebsiteContent site, int index, Brand brand, Look look) {
        Page first = site.pages().get(index);
        // Shown in an iframe's srcdoc, whose links would otherwise resolve against CMO²'s own page URL.
        StringBuilder out = new StringBuilder("<!DOCTYPE html><html lang=\"en\"><head><base href=\"about:srcdoc\">").append(head(first, brand))
                .append("<style>body{margin:0}").append(css(look))
                .append(".s-pg{display:none}.s-pg:target{display:block}body:not(:has(.s-pg:target)) #")
                .append(first.anchor()).append("{display:block}</style></head><body>");
        for (Page p : site.pages()) {
            out.append("<section class=\"s-pg cmo2-site\" id=\"").append(p.anchor()).append("\">")
                    .append(body(site, p, brand, look, Mode.PREVIEW)).append("</section>");
        }
        return out.append("</body></html>").toString();
    }

    /** The whole site as a ZIP: one file per page and a README with upload notes. */
    public byte[] zip(WebsiteContent site, Brand brand, Look look) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            for (int i = 0; i < site.pages().size(); i++) {
                zip.putNextEntry(new ZipEntry(site.pages().get(i).fileName()));
                zip.write(file(site, i, brand, look).getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            zip.putNextEntry(new ZipEntry("README.txt"));
            zip.write(readme(site, brand).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static String readme(WebsiteContent site, Brand brand) {
        StringBuilder r = new StringBuilder("Website for ").append(nz(brand.companyName())).append(", made with CMO2.\r\n\r\n")
                .append("Each page is a complete .html file; index.html is the home page. Upload the folder to any web host\r\n")
                .append("(the files link to each other by name), or paste each page into a GoHighLevel website page:\r\n")
                .append("in CMO2, open the website in Approvals and use \"Copy for GHL\", which gives the menu links GHL's page paths.\r\n\r\n")
                .append("Pages:\r\n");
        site.pages().forEach(p -> r.append("  ").append(p.fileName()).append("  ").append(p.title())
                .append("  (GHL path ").append(p.path()).append(")\r\n"));
        if (site.byPath(WebsiteContent.PRIVACY) != null) {
            r.append("\r\nThe Privacy Policy is a template, not legal advice: review it before publishing.\r\n");
        }
        return r.toString();
    }

    private static String head(Page page, Brand brand) {
        String title = page.seoTitle() != null ? page.seoTitle()
                : page.title() + (brand.companyName() == null ? "" : " | " + brand.companyName());
        title = MergeFields.strip(title);
        String description = page.description() == null ? null : MergeFields.strip(page.description());
        StringBuilder h = new StringBuilder("<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
                .append("<title>").append(esc(title)).append("</title>")
                .append("<meta property=\"og:type\" content=\"website\"><meta property=\"og:title\" content=\"").append(esc(title)).append("\">");
        if (description != null) {
            h.append("<meta name=\"description\" content=\"").append(esc(description)).append("\">")
                    .append("<meta property=\"og:description\" content=\"").append(esc(description)).append("\">");
        }
        if (brand.companyName() != null) h.append("<meta property=\"og:site_name\" content=\"").append(esc(brand.companyName())).append("\">");
        if (EmailFrame.isHttps(brand.logoUrl())) h.append("<meta property=\"og:image\" content=\"").append(esc(brand.logoUrl())).append("\">");
        return h.toString();
    }

    /** The home page's LocalBusiness facts for search engines, as data; "<" is escaped so the block can't be closed early. */
    static String jsonLd(Page page, Brand brand) {
        if (!"/".equals(page.path()) || brand.companyName() == null) return "";
        ObjectNode n = JSON.createObjectNode();
        n.put("@context", "https://schema.org");
        n.put("@type", "LocalBusiness");
        n.put("name", brand.companyName());
        if (brand.websiteUrl() != null) n.put("url", brand.websiteUrl());
        if (phone(brand) != null) n.put("telephone", brand.phone().strip());
        if (email(brand) != null) n.put("email", brand.email().strip());
        if (EmailFrame.isHttps(brand.logoUrl())) n.put("logo", brand.logoUrl());
        if (brand.city() != null && !brand.city().isBlank()) {
            n.putObject("address").put("@type", "PostalAddress").put("addressLocality", brand.city().strip());
        }
        String data = n.toString().replace("<", "\\u003c").replace(">", "\\u003e").replace("&", "\\u0026");
        return "<script type=\"application/ld+json\">" + data + "</script>";
    }

    private String body(WebsiteContent site, Page page, Brand brand, Look look, Mode mode) {
        Page contact = site.byPath(WebsiteContent.CONTACT);
        Page start = site.byPath(WebsiteContent.GET_STARTED);
        Page privacy = site.byPath(WebsiteContent.PRIVACY);
        StringBuilder out = new StringBuilder();

        // Header: logo or name, the menu, and the main button.
        out.append("<header class=\"s-head\"><div class=\"s-wrap\"><a class=\"s-brand\" href=\"").append(esc(href(site.byPath("/"), mode))).append("\">");
        if (EmailFrame.isHttps(brand.logoUrl())) {
            out.append("<img class=\"s-logo\" src=\"").append(esc(brand.logoUrl())).append("\" alt=\"").append(esc(brand.companyName())).append("\">");
        } else {
            out.append(esc(nz(brand.companyName())));
        }
        out.append("</a>");
        String nav = nav(site, page, start != null ? start : contact, mode);
        out.append("<nav class=\"s-nav s-wide\" aria-label=\"Main\">").append(nav).append("</nav>")
                .append("<details class=\"s-menu\"><summary>Menu</summary><nav class=\"s-nav\" aria-label=\"Main\">").append(nav)
                .append("</nav></details></div></header>");

        // Hero.
        boolean contactPage = page.path().equals(WebsiteContent.CONTACT);
        boolean quietPage = page.path().equals(WebsiteContent.PRIVACY) || page.path().equals(WebsiteContent.THANK_YOU);
        String buttonTarget = contact != null && !contactPage && !quietPage ? href(contact, mode) : null;
        String button = page.buttonText() == null ? "Get in touch" : MergeFields.strip(page.buttonText());
        out.append("<div class=\"s-hero\"><div class=\"s-wrap\"><h1>")
                .append(MarkdownHtml.inline(page.headline() != null ? page.headline() : page.title(), Style.PAGE)).append("</h1>");
        if (page.subheadline() != null) out.append("<p>").append(MarkdownHtml.inline(page.subheadline(), Style.PAGE)).append("</p>");
        if (buttonTarget != null) out.append("<a class=\"s-btn\" href=\"").append(esc(buttonTarget)).append("\">").append(esc(button)).append("</a>");
        out.append("</div></div>");

        // The page.
        if (!page.markdown().isBlank()) {
            out.append("<main class=\"s-body\">").append(MarkdownHtml.render(page.markdown(), Style.PAGE)).append("</main>");
        }
        if (contactPage || page.path().equals(WebsiteContent.THANK_YOU)) {
            out.append(contactBlock(brand, contactPage ? look : null, mode));
        }
        if (buttonTarget != null && page.buttonText() != null) {
            out.append("<div class=\"s-cta\"><a class=\"s-btn\" href=\"").append(esc(buttonTarget)).append("\">").append(esc(button)).append("</a></div>");
        }

        // Footer.
        out.append("<footer class=\"s-foot\"><div class=\"s-wrap\"><div><p><strong>").append(esc(nz(brand.companyName()))).append("</strong></p>");
        if (brand.city() != null && !brand.city().isBlank()) out.append("<p>").append(esc(brand.city().strip())).append("</p>");
        out.append(contactLines(brand)).append("</div><div>");
        if (contact != null) out.append("<p><a href=\"").append(esc(href(contact, mode))).append("\">").append(esc(contact.title())).append("</a></p>");
        if (privacy != null) out.append("<p><a href=\"").append(esc(href(privacy, mode))).append("\">").append(esc(privacy.title())).append("</a></p>");
        out.append("<p>© ").append(esc(nz(brand.companyName()))).append("</p></div></div></footer>");
        return out.toString();
    }

    private static String nav(WebsiteContent site, Page current, Page button, Mode mode) {
        StringBuilder n = new StringBuilder();
        for (Page p : site.pages()) {
            if (!p.inMenu() || p == button) continue;
            n.append("<a href=\"").append(esc(href(p, mode))).append('"').append(p == current ? " class=\"s-on\" aria-current=\"page\"" : "")
                    .append('>').append(esc(p.title())).append("</a>");
        }
        if (button != null) n.append("<a class=\"s-btn\" href=\"").append(esc(href(button, mode))).append("\">").append(esc(button.title())).append("</a>");
        return n.toString();
    }

    private String contactBlock(Brand brand, Look look, Mode mode) {
        StringBuilder c = new StringBuilder("<div class=\"s-contact\">");
        String src = look == null ? null : formSrc(look);
        if (src != null) {
            if (mode == Mode.PREVIEW) {
                // The preview is sandboxed, so GHL's form can't run in it.
                c.append("<div class=\"s-form-demo\">Your GHL form").append(look.formName() == null ? "" : " “" + esc(look.formName()) + "”")
                        .append(" appears here on the live page.</div>");
            } else {
                c.append("<iframe class=\"s-form\" src=\"").append(esc(src)).append("\" title=\"Contact form\" loading=\"lazy\"></iframe>");
            }
        }
        String lines = contactLines(brand);
        boolean city = brand.city() != null && !brand.city().isBlank();
        if (!lines.isEmpty() || city) {
            c.append("<div class=\"s-card\"><h2>Get in touch</h2>").append(lines);
            if (city) c.append("<p>").append(esc(brand.city().strip())).append("</p>");
            c.append("</div>");
        }
        return c.append("</div>").toString();
    }

    private static String contactLines(Brand brand) {
        StringBuilder s = new StringBuilder();
        String phone = phone(brand);
        if (phone != null) s.append("<p><a href=\"tel:").append(esc(phone)).append("\">").append(esc(brand.phone().strip())).append("</a></p>");
        if (email(brand) != null) {
            s.append("<p><a href=\"mailto:").append(esc(brand.email().strip())).append("\">").append(esc(brand.email().strip())).append("</a></p>");
        }
        return s.toString();
    }

    private static String phone(Brand b) {
        String p = b.phone() == null ? null : b.phone().replaceAll("[^0-9+]", "");
        return p != null && p.length() >= 6 ? p : null;
    }

    private static String email(Brand b) {
        return b.email() != null && b.email().strip().matches("^[^\\s@<>\"]+@[^\\s@<>\"]+\\.[^\\s@<>\"]+$") ? b.email() : null;
    }

    private static String href(Page p, Mode mode) {
        if (p == null) return "#";
        return switch (mode) {
            case FILE -> p.fileName();
            case GHL -> p.path();
            case PREVIEW -> "#" + p.anchor();
        };
    }

    private static String esc(String s) {
        return s == null ? "" : HtmlUtils.htmlEscape(s);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
