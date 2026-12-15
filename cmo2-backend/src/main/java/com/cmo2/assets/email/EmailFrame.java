package com.cmo2.assets.email;

import org.springframework.web.util.HtmlUtils;

/**
 * The outside of every email CMO² sends: a hidden preview line, the customer's logo, a white card
 * for the message and a plain footer. Table layout and inline styles, so it works in mail clients.
 */
public final class EmailFrame {

    private EmailFrame() {}

    /**
     * @param title      the subject (already in GHL merge-field form), for the document title
     * @param preview    the preview line, or null
     * @param logoUrl    an https link to the customer's logo, or null
     * @param body       the message, already escaped HTML
     */
    public static String wrap(String title, String preview, String logoUrl, String companyName, String body) {
        String who = companyName == null || companyName.isBlank() ? "us" : HtmlUtils.htmlEscape(companyName);
        String hidden = preview == null || preview.isBlank() ? ""
                : "<div style=\"display:none;max-height:0;overflow:hidden;\">" + HtmlUtils.htmlEscape(preview) + "</div>";
        String logo = !isHttps(logoUrl) ? ""
                : "<tr><td align=\"center\" style=\"padding:0 0 16px;\"><img src=\"" + HtmlUtils.htmlEscape(logoUrl)
                + "\" alt=\"" + (companyName == null ? "" : HtmlUtils.htmlEscape(companyName))
                + "\" style=\"display:block;max-width:180px;max-height:64px;height:auto;border:0;\"></td></tr>";
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\">"
                + "<title>" + HtmlUtils.htmlEscape(title == null ? "" : title) + "</title></head>"
                + "<body style=\"margin:0;padding:0;background:#f4f5f7;\">" + hidden
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"background:#f4f5f7;\"><tr>"
                + "<td align=\"center\" style=\"padding:24px 12px;\">"
                + "<table role=\"presentation\" width=\"600\" cellpadding=\"0\" cellspacing=\"0\" style=\"max-width:600px;width:100%;\">"
                + logo
                + "<tr><td style=\"background:#ffffff;border-radius:8px;padding:32px;font-family:Arial,Helvetica,sans-serif;"
                + "font-size:16px;line-height:1.55;color:#1f2937;\">" + body
                + "<p style=\"margin:28px 0 0;font-size:12px;color:#6b7280;\">You're getting this because you're in touch with "
                + who + ". Reply 'unsubscribe' and we'll stop emailing you.</p>"
                + "</td></tr></table></td></tr></table></body></html>";
    }

    /** A bold button linking to {@code url}. */
    public static String button(String url, String text) {
        return "<p style=\"margin:26px 0;\"><a href=\"" + HtmlUtils.htmlEscape(url)
                + "\" style=\"display:inline-block;background:#4f46e5;color:#ffffff;text-decoration:none;"
                + "font-weight:bold;padding:12px 22px;border-radius:6px;\">" + HtmlUtils.htmlEscape(text) + "</a></p>";
    }

    public static boolean isHttps(String url) {
        return url != null && url.startsWith("https://") && url.length() <= 2048;
    }
}
