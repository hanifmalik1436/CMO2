package com.cmo2.assets.email;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The small Markdown subset AI drafts use (headings, bullet and numbered lists, rules, paragraphs,
 * **bold**, *italics* and [links](https://…)), split into blocks for the email HTML and the eBook PDF.
 */
public final class MarkdownBlocks {

    private MarkdownBlocks() {}

    public enum Kind { HEADING, PARAGRAPH, BULLETS, NUMBERED, RULE }

    /** {@code level} is 1-6 for headings; {@code lines} holds a paragraph's lines or a list's items (an item's continuation lines are joined with line breaks). */
    public record Block(Kind kind, int level, List<String> lines) {}

    /** A run of inline text: {@code link} is an https/http URL for a link, otherwise null. */
    public record Span(String text, boolean bold, boolean italic, String link) {}

    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.*)$");
    private static final Pattern BULLET = Pattern.compile("^\\s*[-*•]\\s+(.*)$");
    private static final Pattern NUMBERED = Pattern.compile("^\\s*\\d{1,3}[.)]\\s+(.*)$");
    private static final Pattern RULE = Pattern.compile("^\\s*([-*_])\\s*\\1\\s*\\1[\\s\\-*_]*$");
    private static final Pattern INLINE = Pattern.compile("\\*\\*(.+?)\\*\\*|\\[([^\\]]+)]\\((https?://[^\\s)]+)\\)|(?<![*\\w])\\*(?!\\s)(.+?)(?<!\\s)\\*(?![*\\w])");

    public static List<Block> parse(String markdown) {
        List<Block> blocks = new ArrayList<>();
        if (markdown == null) return blocks;
        List<String> paragraph = new ArrayList<>();
        List<String> items = new ArrayList<>();
        Kind listKind = null;
        for (String raw : markdown.replace("\r\n", "\n").split("\n")) {
            String line = raw.stripTrailing();
            Matcher h = HEADING.matcher(line.strip());
            Matcher b = BULLET.matcher(line);
            Matcher n = NUMBERED.matcher(line);
            Kind itemKind = RULE.matcher(line).matches() ? null : b.matches() ? Kind.BULLETS : n.matches() ? Kind.NUMBERED : null;
            // An indented line under a list item continues that item (e.g. a question with its answer below it).
            if (listKind != null && itemKind == null && !line.isBlank() && Character.isWhitespace(line.charAt(0)) && !h.matches()) {
                items.set(items.size() - 1, items.get(items.size() - 1) + "\n" + line.strip());
                continue;
            }
            if (itemKind == null || itemKind != listKind) {
                if (listKind != null) blocks.add(new Block(listKind, 0, List.copyOf(items)));
                items.clear();
                listKind = null;
            }
            if (line.isBlank() || h.matches() || RULE.matcher(line).matches() || itemKind != null) {
                if (!paragraph.isEmpty()) blocks.add(new Block(Kind.PARAGRAPH, 0, List.copyOf(paragraph)));
                paragraph.clear();
            }
            if (line.isBlank()) continue;
            if (RULE.matcher(line).matches()) {
                blocks.add(new Block(Kind.RULE, 0, List.of()));
            } else if (h.matches()) {
                blocks.add(new Block(Kind.HEADING, h.group(1).length(), List.of(h.group(2).strip())));
            } else if (itemKind != null) {
                listKind = itemKind;
                items.add((itemKind == Kind.BULLETS ? b.group(1) : n.group(1)).strip());
            } else {
                paragraph.add(line.strip());
            }
        }
        if (listKind != null) blocks.add(new Block(listKind, 0, List.copyOf(items)));
        if (!paragraph.isEmpty()) blocks.add(new Block(Kind.PARAGRAPH, 0, List.copyOf(paragraph)));
        return blocks;
    }

    /** Splits one line into plain, bold, italic and link runs. Text is returned unescaped. */
    public static List<Span> spans(String text) {
        List<Span> out = new ArrayList<>();
        Matcher m = INLINE.matcher(text);
        int at = 0;
        while (m.find()) {
            if (m.start() > at) out.add(new Span(text.substring(at, m.start()), false, false, null));
            if (m.group(1) != null) out.add(new Span(m.group(1), true, false, null));
            else if (m.group(2) != null) out.add(new Span(m.group(2), false, false, m.group(3)));
            else out.add(new Span(m.group(4), false, true, null));
            at = m.end();
        }
        if (at < text.length()) out.add(new Span(text.substring(at), false, false, null));
        return out;
    }

    /** The text without Markdown marks, for titles. */
    public static String plain(String text) {
        StringBuilder sb = new StringBuilder();
        for (Span s : spans(text)) sb.append(s.text());
        return sb.toString().strip();
    }
}
