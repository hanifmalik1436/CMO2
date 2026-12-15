package com.cmo2.assets.blog;

import com.cmo2.assets.email.MarkdownBlocks;
import com.cmo2.assets.email.MarkdownBlocks.Block;
import com.cmo2.assets.email.MarkdownHtml;
import com.cmo2.assets.email.MergeFields;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A blog post draft: its title ("Title:"/"SEO title:" or the first "# " heading), its meta
 * description ("Description:"/"Meta description:", or the first paragraph), and the article. Reads
 * the Asset Generator's layout and the Content Studio's website article; Spanish labels too.
 */
public record BlogContent(String title, String description, String markdown) {

    public static final int MAX_TITLE = 200;
    public static final int MAX_DESCRIPTION = 160;

    private static final Pattern TITLE = label("(?:seo\\s+)?title|t[ií]tulo(?:\\s+seo)?");
    private static final Pattern DESCRIPTION = label("(?:meta\\s+)?description|meta|(?:meta\\s+)?descripci[oó]n");
    private static final Pattern H1 = Pattern.compile("^\\s*#\\s+(.+?)\\s*#*\\s*$");

    private static Pattern label(String names) {
        return Pattern.compile("^\\s*(?:[#>*_]+\\s*)*(?:" + names + ")\\s*(?:\\(.*?\\))?\\s*:\\s*(?:\\*\\*|__)?\\s*(.*?)\\s*(?:\\*\\*|__)?\\s*$",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    public static BlogContent parse(String body) {
        String title = null, description = null, h1 = null;
        List<String> rest = new ArrayList<>();
        for (String line : (body == null ? "" : body).replace("\r\n", "\n").split("\n", -1)) {
            Matcher m;
            if (title == null && (m = TITLE.matcher(line)).matches()) title = clean(m.group(1));
            else if (description == null && (m = DESCRIPTION.matcher(line)).matches()) description = clean(m.group(1));
            else if (h1 == null && (m = H1.matcher(line)).matches()) h1 = clean(MarkdownBlocks.plain(m.group(1)));
            else rest.add(line);
        }
        String markdown = String.join("\n", rest).strip();
        if (title == null) title = h1;
        else if (h1 != null && !h1.equalsIgnoreCase(title)) markdown = "## " + h1 + "\n\n" + markdown;
        if (description == null) description = firstParagraph(markdown);
        return new BlogContent(title, shorten(description, MAX_DESCRIPTION), markdown);
    }

    /** Why this post can't be published yet, or null. */
    public String problem() {
        if (title == null) return "The post has no title: start it with '# ' and the title";
        if (title.length() > MAX_TITLE) return "The title is longer than " + MAX_TITLE + " characters";
        if (description == null) return "The post has no description: add 'Description: …'";
        if (markdown.isBlank()) return "The post has no article";
        var placeholders = MergeFields.all(title, description, markdown);
        if (!placeholders.isEmpty()) {
            return "A blog post is the same for every reader, so " + String.join(", ", placeholders)
                    + " can't be filled in. Replace it with real text";
        }
        return null;
    }

    /** The article as plain HTML for the blog's theme. */
    public String html() {
        return MarkdownHtml.render(markdown, MarkdownHtml.Style.BLOG);
    }

    /** A URL slug from the title: lower case, ASCII letters, digits and dashes. */
    public String slug() {
        return slug(title);
    }

    public static String slug(String text) {
        String ascii = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        String s = ascii.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        if (s.length() > 80) s = s.substring(0, 80).replaceAll("-[^-]*$", "");
        return s.isEmpty() ? "post" : s;
    }

    private static String firstParagraph(String markdown) {
        for (Block b : MarkdownBlocks.parse(markdown)) {
            if (b.kind() == MarkdownBlocks.Kind.PARAGRAPH) {
                String text = MarkdownBlocks.plain(String.join(" ", b.lines()));
                if (!text.isBlank()) return text;
            }
        }
        return null;
    }

    /** At most {@code max} characters, cut at a word with "…". */
    static String shorten(String s, int max) {
        if (s == null) return null;
        String v = s.strip().replaceAll("\\s+", " ");
        if (v.length() <= max) return v.isEmpty() ? null : v;
        String cut = v.substring(0, max - 1);
        int space = cut.lastIndexOf(' ');
        if (space > max / 2) cut = cut.substring(0, space);
        return cut.replaceAll("[\\s,;:.-]+$", "") + "…";
    }

    private static String clean(String s) {
        if (s == null) return null;
        String v = s.strip();
        if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"") || v.startsWith("“") && v.endsWith("”"))) {
            v = v.substring(1, v.length() - 1).strip();
        }
        return v.isEmpty() ? null : v;
    }
}
