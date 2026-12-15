package com.cmo2.assets.landing;

import com.cmo2.assets.email.EmailContent;
import com.cmo2.assets.email.MarkdownBlocks;
import com.cmo2.assets.email.MergeFields;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A landing page draft as the AI writes it: "Subject:" and "Preview:" for the email, "Headline:",
 * "Subheadline:", Markdown sections and "Button:". Spanish labels are accepted, because drafts are
 * translated. Without a "Headline:" line the first "# " heading is the headline; without a subject,
 * the headline is.
 */
public record LandingContent(String subject, String preview, String headline, String subheadline,
                             String markdown, String buttonText) {

    private static final Pattern HEADLINE = label("headline|title|titular|t[ií]tulo");
    private static final Pattern SUBHEADLINE = label("sub-?headline|subtitle|subt[ií]tulo");
    private static final Pattern H1 = Pattern.compile("^\\s*#\\s+(.+?)\\s*#*\\s*$");

    private static Pattern label(String names) {
        return Pattern.compile("^\\s*(?:[#>*_]+\\s*)*(?:" + names + ")\\s*:\\s*(?:\\*\\*|__)?\\s*(.*?)\\s*(?:\\*\\*|__)?\\s*$",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    public static LandingContent parse(String body) {
        EmailContent email = EmailContent.parse(fromBlockLayout(body));
        String headline = null, subheadline = null;
        List<String> rest = new ArrayList<>();
        for (String line : email.markdown().split("\n", -1)) {
            Matcher m;
            if (headline == null && (m = HEADLINE.matcher(line)).matches()) headline = blankToNull(m.group(1));
            else if (subheadline == null && (m = SUBHEADLINE.matcher(line)).matches()) subheadline = blankToNull(m.group(1));
            else if (headline == null && (m = H1.matcher(line)).matches()) headline = blankToNull(MarkdownBlocks.plain(m.group(1)));
            else rest.add(line);
        }
        String subject = email.subject() != null ? email.subject() : headline;
        return new LandingContent(subject, email.preview(), headline, subheadline,
                String.join("\n", rest).strip(), email.buttonText());
    }

    // Older drafts (and some models) write a page brief: each block starts with a bare label line
    // ("Headline", "Primary call to action", "Section: How it works") and the text follows on the next lines.
    private static final Pattern BARE_HEADLINE = Pattern.compile("^\\s*(?:headline|titular)\\s*:?\\s*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.MULTILINE);
    private static final Pattern SECTION = Pattern.compile("^\\s*(?:section|secci[oó]n)\\s*:\\s*(.+?)\\s*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern FIELD_LABEL = Pattern.compile(
            "(headline|titular|t[ií]tulo)|(sub-?headline|subt[ií]tulo)|(subject(?: line)?|asunto)|(preview(?: text)?|preheader|vista previa)"
                    + "|((?:primary )?call to action|cta|button(?: text)?|bot[oó]n|llamada a la acci[oó]n(?: principal)?)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /** Building notes, not page text: forms can't live in an email or a static page, the rest repeats the button. */
    private static final Pattern DROPPED = Pattern.compile(
            "^(?:form|formulario|secondary call to action|secondary cta|trust line|l[ií]nea de confianza).*",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /** Layout labels whose text is kept without the label as a heading. */
    private static final Pattern UNTITLED = Pattern.compile(
            "^(?:hero.*|.*reassurance.*|footer.*|.*disclaimer.*|direct contact|intro.*|body|pie de p[aá]gina.*|aviso.*)$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final String[] FIELD_NAMES = {"Headline", "Subheadline", "Subject", "Preview", "Button"};

    /** Rewrites the block layout into labelled lines and "## " sections; any other text is returned unchanged. */
    static String fromBlockLayout(String body) {
        if (body == null || !BARE_HEADLINE.matcher(body).find()) return body;
        List<String> out = new ArrayList<>();
        for (String block : body.strip().split("\\n\\s*\\n")) {
            String[] lines = block.strip().split("\n", 2);
            String first = lines[0].strip().replaceAll("^[#*_\\s]+|[*_\\s]+$", "");
            String text = lines.length > 1 ? lines[1].strip() : "";
            Matcher section = SECTION.matcher(first);
            if (section.matches()) {
                out.add("## " + section.group(1) + (text.isEmpty() ? "" : "\n" + text));
                continue;
            }
            String label = first.replaceAll("\\s*\\(.*\\)\\s*$", "").replaceAll(":$", "").strip();
            boolean labelLine = !text.isEmpty() && label.length() <= 60 && !label.matches(".*[.!?…]$");
            if (!labelLine) { out.add(block.strip()); continue; }
            Matcher field = FIELD_LABEL.matcher(label);
            if (field.matches()) {
                for (int g = 1; g <= FIELD_NAMES.length; g++) {
                    if (field.group(g) != null) { out.add(FIELD_NAMES[g - 1] + ": " + text.replaceAll("\\s*\\n\\s*", " ")); break; }
                }
            } else if (DROPPED.matcher(label).matches()) {
                // left out on purpose
            } else if (UNTITLED.matcher(label).matches()) {
                out.add(text);
            } else {
                out.add("## " + label + "\n" + text);
            }
        }
        return String.join("\n\n", out);
    }

    /** Why this page can't be used yet, or null. */
    public String problem() {
        if (headline == null) return "The landing page has no headline: start it with 'Headline: …'";
        if (subject == null || subject.length() > EmailContent.MAX_SUBJECT) {
            return "The email subject is missing or longer than " + EmailContent.MAX_SUBJECT + " characters";
        }
        if (markdown.isBlank()) return "The landing page has no content";
        var unknown = MergeFields.unknown(subject, preview, headline, subheadline, markdown, buttonText);
        if (!unknown.isEmpty()) {
            return "GoHighLevel has no field for " + String.join(", ", unknown) + ", so contacts would see it as written."
                    + " Replace it with real text";
        }
        return null;
    }

    /** The email subject in GHL merge-field form. */
    public String ghlSubject() {
        return MergeFields.toGhl(subject);
    }

    public String ghlPreview() {
        return MergeFields.toGhl(preview);
    }

    private static String blankToNull(String s) {
        if (s == null) return null;
        String v = s.strip();
        if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"") || v.startsWith("“") && v.endsWith("”"))) {
            v = v.substring(1, v.length() - 1).strip();
        }
        return v.isEmpty() ? null : v;
    }
}
