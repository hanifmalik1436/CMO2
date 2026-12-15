package com.cmo2.assets.email;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits an email sequence draft into single emails, each in the layout {@link EmailContent} reads
 * ("Subject: …", body, "Button: …"). An email starts at a line such as "Email 2", "## Email 2 (Day 3)",
 * "**Email 2 — Subject: …**" or "Correo 2"; text before the first one (an intro) is dropped.
 */
public final class EmailSequence {

    public static final int MAX_EMAILS = 20;

    /** "Email 3 …" / "Correo electrónico 3 …", optionally as a heading or in bold; group 2 is the rest of the line. */
    private static final Pattern START = Pattern.compile(
            "^\\s*(?:#{1,6}\\s*)?(?:\\*\\*|__)?\\s*(?:e-?mail|correo(?:\\s+electr[oó]nico)?)\\s*#?\\s*(\\d{1,2})\\b(.*)$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /** What may follow the number on a heading line, so a sentence like "Email 2 will arrive…" isn't one. */
    private static final Pattern HEADING_REST = Pattern.compile(
            "\\s*(?:$|[-–—:|(.)*_\\[]|(?:of|de)\\s+\\d)", Pattern.CASE_INSENSITIVE);
    /** A subject written on the heading line: "Email 5 — Subject: Quick check-in". */
    private static final Pattern INLINE_SUBJECT = Pattern.compile(
            "(?:subject(?:\\s+line)?|asunto)\\s*:\\s*(.+)$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /** Planning notes that aren't part of the message ("Send: Day 3", "Timing: 2 days after"). */
    private static final Pattern NOTE = Pattern.compile(
            "^\\s*(?:\\*\\*|__)?\\s*(?:send(?:ing)?(?:\\s+(?:time|day|on|after))?|timing|delay|wait|goal|purpose|env[ií]o|momento)"
                    + "\\s*(?:\\*\\*|__)?\\s*:.*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SEPARATOR = Pattern.compile("^\\s*([-*_=])\\s*\\1\\s*\\1[\\s\\-*_=]*$");

    private EmailSequence() {}

    /** The single emails in {@code body}, in order; empty when no "Email 1"-style lines are found. */
    public static List<String> split(String body) {
        List<String> emails = new ArrayList<>();
        StringBuilder current = null;
        for (String line : (body == null ? "" : body).replace("\r\n", "\n").split("\n")) {
            Matcher start = START.matcher(line);
            if (start.matches() && HEADING_REST.matcher(start.group(2)).lookingAt()) {
                if (current != null) emails.add(finish(current));
                current = new StringBuilder();
                Matcher subject = INLINE_SUBJECT.matcher(start.group(2));
                if (subject.find()) {
                    current.append("Subject: ").append(unwrap(subject.group(1))).append('\n');
                }
                continue;
            }
            if (current == null || NOTE.matcher(line).matches()) continue;
            current.append(line).append('\n');
        }
        if (current != null) emails.add(finish(current));
        return emails.stream().filter(e -> !e.isBlank()).toList();
    }

    /** Trims blank lines and trailing "---" separators between emails. */
    private static String finish(StringBuilder email) {
        List<String> lines = new ArrayList<>(List.of(email.toString().split("\n", -1)));
        while (!lines.isEmpty() && (lines.get(lines.size() - 1).isBlank()
                || SEPARATOR.matcher(lines.get(lines.size() - 1)).matches())) {
            lines.remove(lines.size() - 1);
        }
        while (!lines.isEmpty() && lines.get(0).isBlank()) lines.remove(0);
        return String.join("\n", lines);
    }

    /** Drops closing bold markers and quotes around an inline subject. */
    private static String unwrap(String s) {
        String v = s.strip().replaceAll("(?:\\*\\*|__)+$", "").strip();
        if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"") || v.startsWith("“") && v.endsWith("”"))) {
            v = v.substring(1, v.length() - 1).strip();
        }
        return v;
    }
}
