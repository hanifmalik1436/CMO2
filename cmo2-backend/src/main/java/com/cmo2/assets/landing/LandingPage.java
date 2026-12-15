package com.cmo2.assets.landing;

import com.cmo2.assets.email.EmailFrame;
import com.cmo2.assets.email.MarkdownHtml;
import com.cmo2.assets.email.MarkdownHtml.Style;
import com.cmo2.assets.email.MergeFields;
import org.springframework.web.util.HtmlUtils;

/**
 * A landing page as HTML: a web page (a whole document, or a fragment to paste into a GHL funnel's
 * custom-code element) and an email. No scripts; every piece of text is escaped; links are only
 * http(s), mailto and tel.
 */
public final class LandingPage {

    /** What the page says about the business, from the company and its profile. */
    public record Brand(String companyName, String logoUrl, String website, String phone, String email, String city) {
        /** The website as a link, or null when there is none usable. */
        public String websiteUrl() {
            if (website == null || website.isBlank()) return null;
            String w = website.strip();
            if (!w.matches("(?i)^https?://.*")) w = "https://" + w;
            return w.matches("(?i)^https?://[A-Za-z0-9.-]+(:\\d+)?(/[^\\s\"<>]*)?$") ? w : null;
        }
    }

    private LandingPage() {}

    private static final String CSS = """
            .cmo2-lp{font-family:Arial,Helvetica,sans-serif;color:#1f2937;line-height:1.6;background:#ffffff;margin:0 auto;max-width:860px}
            .cmo2-lp *{box-sizing:border-box}
            .cmo2-lp .lp-top{padding:20px 24px;display:flex;align-items:center;justify-content:space-between;gap:16px;flex-wrap:wrap}
            .cmo2-lp .lp-logo{max-height:56px;max-width:200px;height:auto}
            .cmo2-lp .lp-name{font-weight:bold;font-size:18px;color:#111827}
            .cmo2-lp .lp-site{color:#4f46e5;text-decoration:none;font-size:14px}
            .cmo2-lp .lp-hero{padding:48px 24px;background:#eef2ff;border-radius:12px;text-align:center}
            .cmo2-lp .lp-hero h1{margin:0 0 12px;font-size:34px;line-height:1.2;color:#111827}
            .cmo2-lp .lp-hero p{margin:0 auto;max-width:620px;font-size:18px;color:#374151}
            .cmo2-lp .lp-body{padding:32px 24px;font-size:17px}
            .cmo2-lp .lp-cta{display:inline-block;margin-top:24px;background:#4f46e5;color:#ffffff;text-decoration:none;font-weight:bold;padding:14px 26px;border-radius:8px}
            .cmo2-lp .lp-center{text-align:center;padding:0 24px 32px}
            .cmo2-lp .lp-foot{border-top:1px solid #e5e7eb;padding:20px 24px;font-size:14px;color:#6b7280;text-align:center}
            .cmo2-lp .lp-foot a{color:#4f46e5;text-decoration:none}
            @media (max-width:600px){.cmo2-lp .lp-hero h1{font-size:26px}.cmo2-lp .lp-hero{padding:32px 18px}}
            """;

    /** A complete HTML document, to download or put in GHL media. */
    public static String webPage(LandingContent c, Brand b) {
        String title = MergeFields.strip(c.headline() == null ? "" : c.headline());
        String description = c.subheadline() == null ? "" : MergeFields.strip(c.subheadline());
        return "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>" + HtmlUtils.htmlEscape(title) + "</title>"
                + (description.isEmpty() ? "" : "<meta name=\"description\" content=\"" + HtmlUtils.htmlEscape(description) + "\">")
                + "<style>body{margin:0;background:#f9fafb}" + CSS.replace("\n", "") + "</style></head><body>"
                + content(c, b) + "</body></html>";
    }

    /** The page as one block with its own styles, for a GHL funnel page's custom-code element. */
    public static String funnelFragment(LandingContent c, Brand b) {
        return "<style>" + CSS.replace("\n", "") + "</style>" + content(c, b);
    }

    private static String content(LandingContent c, Brand b) {
        String site = b.websiteUrl();
        StringBuilder out = new StringBuilder("<div class=\"cmo2-lp\"><div class=\"lp-top\">");
        if (EmailFrame.isHttps(b.logoUrl())) {
            out.append("<img class=\"lp-logo\" src=\"").append(esc(b.logoUrl())).append("\" alt=\"").append(esc(b.companyName())).append("\">");
        } else {
            out.append("<span class=\"lp-name\">").append(esc(b.companyName())).append("</span>");
        }
        if (site != null) {
            out.append("<a class=\"lp-site\" href=\"").append(esc(site)).append("\">").append(esc(display(site))).append("</a>");
        }
        out.append("</div><div class=\"lp-hero\"><h1>").append(MarkdownHtml.inline(nz(c.headline()), Style.PAGE)).append("</h1>");
        if (c.subheadline() != null) out.append("<p>").append(MarkdownHtml.inline(c.subheadline(), Style.PAGE)).append("</p>");
        if (site != null) out.append("<a class=\"lp-cta\" href=\"").append(esc(site)).append("\">").append(esc(MergeFields.strip(button(c)))).append("</a>");
        out.append("</div><div class=\"lp-body\">").append(MarkdownHtml.render(c.markdown(), Style.PAGE)).append("</div>");
        if (site != null) {
            out.append("<div class=\"lp-center\"><a class=\"lp-cta\" href=\"").append(esc(site)).append("\">")
                    .append(esc(MergeFields.strip(button(c)))).append("</a></div>");
        }
        out.append("<div class=\"lp-foot\">").append(footer(b, true)).append("</div></div>");
        return out.toString();
    }

    /**
     * The page as an email: logo, headline, sections, and a button to the page's link when it has
     * one (otherwise to the website). Placeholders become GHL merge fields.
     */
    public static String email(LandingContent c, Brand b, String pageUrl) {
        String target = EmailFrame.isHttps(pageUrl) ? pageUrl : b.websiteUrl();
        StringBuilder body = new StringBuilder();
        body.append("<h1 style=\"margin:0 0 10px;font-size:26px;line-height:1.25;color:#111827;\">")
                .append(MarkdownHtml.inline(nz(c.headline()), Style.EMAIL)).append("</h1>");
        if (c.subheadline() != null) {
            body.append("<p style=\"margin:0 0 18px;font-size:18px;color:#374151;\">")
                    .append(MarkdownHtml.inline(c.subheadline(), Style.EMAIL)).append("</p>");
        }
        body.append(MarkdownHtml.render(c.markdown(), Style.EMAIL));
        String label = MarkdownHtml.text(button(c), Style.EMAIL);
        if (target != null) body.append(EmailFrame.button(target, label));
        else body.append("<p style=\"margin:22px 0;font-weight:bold;\">").append(esc(label)).append("</p>");
        if (EmailFrame.isHttps(pageUrl)) {
            body.append("<p style=\"margin:0 0 8px;font-size:13px;\"><a href=\"").append(esc(pageUrl))
                    .append("\" style=\"color:#4f46e5;\">View this page online</a></p>");
        }
        String contact = footer(b, false);
        if (!contact.isEmpty()) body.append("<p style=\"margin:18px 0 0;font-size:13px;color:#6b7280;\">").append(contact).append("</p>");
        return EmailFrame.wrap(c.ghlSubject(), c.ghlPreview(), b.logoUrl(), b.companyName(), body.toString());
    }

    private static String footer(Brand b, boolean withName) {
        StringBuilder f = new StringBuilder();
        if (withName && b.companyName() != null) f.append("<strong>").append(esc(b.companyName())).append("</strong>");
        if (b.city() != null && !b.city().isBlank()) sep(f).append(esc(b.city()));
        String phone = b.phone() == null ? null : b.phone().replaceAll("[^0-9+]", "");
        if (phone != null && phone.length() >= 6) {
            sep(f).append("<a href=\"tel:").append(esc(phone)).append("\">").append(esc(b.phone())).append("</a>");
        }
        if (b.email() != null && b.email().matches("^[^\\s@<>\"]+@[^\\s@<>\"]+\\.[^\\s@<>\"]+$")) {
            sep(f).append("<a href=\"mailto:").append(esc(b.email())).append("\">").append(esc(b.email())).append("</a>");
        }
        String site = b.websiteUrl();
        if (site != null) sep(f).append("<a href=\"").append(esc(site)).append("\">").append(esc(display(site))).append("</a>");
        return f.toString();
    }

    private static StringBuilder sep(StringBuilder f) {
        return f.isEmpty() ? f : f.append(" · ");
    }

    private static String button(LandingContent c) {
        return c.buttonText() == null || c.buttonText().isBlank() ? "Get in touch" : c.buttonText();
    }

    private static String display(String url) {
        return url.replaceFirst("(?i)^https?://(www\\.)?", "").replaceFirst("/$", "");
    }

    private static String esc(String s) {
        return s == null ? "" : HtmlUtils.htmlEscape(s);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
