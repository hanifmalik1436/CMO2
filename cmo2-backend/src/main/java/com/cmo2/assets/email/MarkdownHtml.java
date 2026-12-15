package com.cmo2.assets.email;

import com.cmo2.assets.email.MarkdownBlocks.Block;
import com.cmo2.assets.email.MarkdownBlocks.Span;
import org.springframework.web.util.HtmlUtils;

/**
 * The small Markdown subset CMO² drafts use (headings, paragraphs, lists, rules, bold, italics and
 * http(s) links), as HTML. Every piece of text is escaped, so nothing in a draft can add markup.
 */
public final class MarkdownHtml {

    /** How the HTML is used: placeholders and styling differ. */
    public enum Style {
        /** An email: inline styles; placeholders become GHL merge fields ({{contact.first_name}}). */
        EMAIL,
        /** A web page anyone can open: inline styles; placeholders are dropped, because there's no contact. */
        PAGE,
        /** A GHL blog post: plain tags for the blog's own theme; placeholders are dropped. */
        BLOG
    }

    private MarkdownHtml() {}

    public static String render(String markdown, Style style) {
        boolean styled = style != Style.BLOG;
        StringBuilder out = new StringBuilder();
        for (Block block : MarkdownBlocks.parse(markdown == null ? "" : markdown)) {
            switch (block.kind()) {
                case HEADING -> {
                    // A draft's own "# " heading sits under the page's title, so it is at most an h2.
                    int level = Math.min(Math.max(block.level(), 2), 4);
                    int size = level == 2 ? 21 : level == 3 ? 18 : 16;
                    out.append("<h").append(level);
                    if (styled) out.append(" style=\"margin:26px 0 8px;font-size:").append(size)
                            .append("px;line-height:1.3;color:#111827;\"");
                    out.append('>').append(inline(block.lines().get(0), style)).append("</h").append(level).append('>');
                }
                case PARAGRAPH -> {
                    out.append(styled ? "<p style=\"margin:0 0 14px;\">" : "<p>");
                    for (int i = 0; i < block.lines().size(); i++) {
                        if (i > 0) out.append("<br>");
                        out.append(inline(block.lines().get(i), style));
                    }
                    out.append("</p>");
                }
                case BULLETS, NUMBERED -> {
                    String tag = block.kind() == MarkdownBlocks.Kind.BULLETS ? "ul" : "ol";
                    out.append('<').append(tag).append(styled ? " style=\"margin:0 0 14px;padding-left:22px;\">" : ">");
                    block.lines().forEach(item -> out.append(styled ? "<li style=\"margin:0 0 6px;\">" : "<li>")
                            .append(String.join("<br>", java.util.Arrays.stream(item.split("\n")).map(l -> inline(l, style)).toList()))
                            .append("</li>"));
                    out.append("</").append(tag).append('>');
                }
                case RULE -> out.append(styled ? "<hr style=\"border:0;border-top:1px solid #e5e7eb;margin:22px 0;\">" : "<hr>");
            }
        }
        return out.toString();
    }

    /** One line as escaped HTML. */
    public static String inline(String text, Style style) {
        StringBuilder sb = new StringBuilder();
        for (Span s : MarkdownBlocks.spans(text)) {
            String t = HtmlUtils.htmlEscape(text(s.text(), style));
            if (s.link() != null) {
                sb.append("<a href=\"").append(HtmlUtils.htmlEscape(s.link())).append('"')
                        .append(style == Style.BLOG ? "" : " style=\"color:#4f46e5;\"").append('>').append(t).append("</a>");
            } else if (s.bold()) {
                sb.append("<strong>").append(t).append("</strong>");
            } else if (s.italic()) {
                sb.append("<em>").append(t).append("</em>");
            } else {
                sb.append(t);
            }
        }
        return sb.toString();
    }

    /** Plain text for {@code style}: merge fields for emails; no placeholders elsewhere. */
    public static String text(String text, Style style) {
        return style == Style.EMAIL ? MergeFields.toGhl(text) : MergeFields.strip(text);
    }
}
