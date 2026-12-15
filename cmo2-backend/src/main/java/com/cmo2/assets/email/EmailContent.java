package com.cmo2.assets.email;

import org.springframework.web.util.HtmlUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An email draft as the AI writes it ("Subject:", "Preview:", a Markdown body, "Button:"), and the
 * HTML that goes to GoHighLevel. The Spanish labels are accepted too, because drafts are translated.
 */
public record EmailContent(String subject, String preview, String markdown, String buttonText) {

    public static final int MAX_SUBJECT = 150;

    private static final Pattern SUBJECT = label("subject(?: line)?|asunto(?: del correo)?|línea de asunto");
    private static final Pattern PREVIEW = label("preview(?: line| text)?|preheader|vista previa|texto de vista previa|l[ií]nea de vista previa");
    private static final Pattern BUTTON = label("button(?: text)?|cta|call to action|bot[oó]n(?: de llamada a la acci[oó]n)?|texto del bot[oó]n");

    private static Pattern label(String names) {
        return Pattern.compile("^\\s*(?:[#>*_]+\\s*)*(?:" + names + ")\\s*:\\s*(?:\\*\\*|__)?\\s*(.*?)\\s*(?:\\*\\*|__)?\\s*$",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /** Takes the labelled lines out of {@code body}; what's left is the message. */
    public static EmailContent parse(String body) {
        String subject = null, preview = null, button = null;
        List<String> rest = new ArrayList<>();
        for (String line : (body == null ? "" : body).replace("\r\n", "\n").split("\n")) {
            Matcher m;
            if (subject == null && (m = SUBJECT.matcher(line)).matches()) subject = clean(m.group(1));
            else if (preview == null && (m = PREVIEW.matcher(line)).matches()) preview = clean(m.group(1));
            else if (button == null && (m = BUTTON.matcher(line)).matches()) button = clean(m.group(1));
            else rest.add(line);
        }
        return new EmailContent(subject, preview, String.join("\n", rest).strip(), button);
    }

    /** Why this draft can't be sent yet, or null when it can. */
    public String problem() {
        if (subject == null || subject.isBlank()) return "The email has no subject line: edit the draft to start with 'Subject: …'";
        if (subject.length() > MAX_SUBJECT) return "The subject line is longer than " + MAX_SUBJECT + " characters";
        if (markdown.isBlank()) return "The email has no message";
        var unknown = MergeFields.unknown(subject, preview, markdown, buttonText);
        if (!unknown.isEmpty()) {
            return "GoHighLevel has no field for " + String.join(", ", unknown) + ", so contacts would see it as written."
                    + " Replace it with real text, or with a GHL custom field written as {{contact.your_field_key}}";
        }
        return null;
    }

    /** The subject as GHL gets it: placeholders become GHL merge fields. */
    public String ghlSubject() {
        return MergeFields.toGhl(subject);
    }

    /** The preview line as GHL gets it. */
    public String ghlPreview() {
        return MergeFields.toGhl(preview);
    }

    /**
     * Email-safe HTML: inline styles, every piece of text escaped, links only to http(s). With an
     * attachment the button downloads it; otherwise the button text is a bold closing line.
     */
    public String html(String companyName, String attachmentUrl, String attachmentName) {
        return html(companyName, null, attachmentUrl, attachmentName);
    }

    /** As {@link #html(String, String, String)}, with the customer's logo above the message. */
    public String html(String companyName, String logoUrl, String attachmentUrl, String attachmentName) {
        StringBuilder body = new StringBuilder(MarkdownHtml.render(markdown, MarkdownHtml.Style.EMAIL));
        String label = buttonText == null || buttonText.isBlank() ? null : MergeFields.toGhl(buttonText);
        if (EmailFrame.isHttps(attachmentUrl)) {
            body.append(EmailFrame.button(attachmentUrl,
                    label != null ? label : "Download " + (attachmentName == null ? "the guide" : attachmentName)));
        } else if (label != null) {
            body.append("<p style=\"margin:22px 0;font-weight:bold;\">").append(HtmlUtils.htmlEscape(label)).append("</p>");
        }
        return EmailFrame.wrap(subject == null ? "" : ghlSubject(), ghlPreview(), logoUrl, companyName, body.toString());
    }

    private static String clean(String s) {
        String v = s == null ? "" : s.strip();
        if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"") || v.startsWith("“") && v.endsWith("”"))) {
            v = v.substring(1, v.length() - 1).strip();
        }
        return v.isEmpty() ? null : v;
    }
}
