package com.cmo2.assets.sms;

import com.cmo2.assets.email.MergeFields;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An SMS Campaign draft read from the layout {@code PromptRegistry} asks for: a campaign name, then
 * one block per text ({@code ## SMS 1}, {@code Send: day 0}, {@code Text: …}). Spanish labels are
 * accepted too, since a Spanish copy may translate them. Lengths and segments are counted here, in
 * Java, never by the model.
 */
public record SmsContent(String campaign, List<Sms> texts) {

    /** CMO² keeps this many GHL custom value slots, so no campaign may have more texts. */
    public static final int MAX_TEXTS = 10;
    /** Longer texts are refused: they would go out as three or more billed parts. */
    public static final int MAX_LENGTH = 320;
    public static final int MAX_CAMPAIGN = 40;
    /** {@code {{first_name}}} is counted as a name of this many letters. */
    static final int NAME_LENGTH = 9;

    /** One text: its number, the day after joining it goes out, and the message as written. */
    public record Sms(int index, Integer day, String text) {}

    private static final Pattern HEADING = Pattern.compile(
            "^#{1,4}\\s*(?:sms|texto|text|mensaje|message)\\s*#?\\s*(\\d+)\\b.*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern CAMPAIGN = Pattern.compile("^(?:campaign|campaña|campana|nombre)\\s*:\\s*(.*)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SEND = Pattern.compile("^(?:send|enviar|envío|envio|día|dia)\\s*:\\s*(.*)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TEXT = Pattern.compile("^(?:text|texto|mensaje|message)\\s*:\\s*(.*)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBER = Pattern.compile("(\\d{1,3})");
    private static final Pattern FIRST_NAME = Pattern.compile(
            "\\{\\{\\s*(?:contact\\.)?first_?name\\s*}}", Pattern.CASE_INSENSITIVE);
    /** Where the customer's lead capture link goes; CMO² puts the real link in on push. */
    private static final Pattern CAPTURE_LINK = Pattern.compile("\\{\\{\\s*capture_link\\s*}}", Pattern.CASE_INSENSITIVE);
    /** Counted in place of {@code {{capture_link}}} when the real link isn't known yet. */
    static final String LINK_STAND_IN = "https://example.com/xxxxxxxxxxxxxxxxxxxx";
    private static final Pattern OPT_OUT = Pattern.compile("(?i:\\bstop\\b)|\\bPARA\\b|\\bBAJA\\b");

    /** GSM-7's basic characters (one unit each) and its extension characters (two units each). */
    private static final String GSM_BASIC = "@£$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?"
            + "¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà";
    private static final String GSM_EXTENDED = "^{}\\[~]|€\f";

    public static SmsContent parse(String body) {
        String campaign = null;
        List<Sms> texts = new ArrayList<>();
        Integer index = null, day = null;
        StringBuilder text = null;
        boolean inText = false;
        for (String raw : (body == null ? "" : body).split("\\R")) {
            String line = raw.replace("**", "").replace("__", "").strip();
            Matcher h = HEADING.matcher(line);
            if (h.matches()) {
                if (index != null) texts.add(sms(index, day, text));
                index = Integer.parseInt(h.group(1));
                day = null;
                text = null;
                inText = false;
                continue;
            }
            if (line.isEmpty()) {
                inText = false;
                continue;
            }
            Matcher c = CAMPAIGN.matcher(line);
            if (index == null) {
                if (c.matches() && campaign == null) campaign = oneLine(c.group(1));
                continue;
            }
            Matcher s = SEND.matcher(line);
            Matcher t = TEXT.matcher(line);
            if (s.matches()) {
                Matcher n = NUMBER.matcher(s.group(1));
                day = n.find() ? Integer.parseInt(n.group(1)) : null;
                inText = false;
            } else if (t.matches()) {
                text = new StringBuilder(t.group(1).strip());
                inText = true;
            } else if (inText) {
                text.append(' ').append(line);
            }
        }
        if (index != null) texts.add(sms(index, day, text));
        if (campaign != null && campaign.length() > MAX_CAMPAIGN) campaign = campaign.substring(0, MAX_CAMPAIGN).strip();
        return new SmsContent(campaign, List.copyOf(texts));
    }

    private static Sms sms(int index, Integer day, StringBuilder text) {
        String t = text == null ? "" : unquote(text.toString().replaceAll("\\s+", " ").strip());
        return new Sms(index, day, t);
    }

    /** The campaign's name, or a plain one when the draft has none. */
    public String name() {
        return campaign == null || campaign.isBlank() ? "SMS campaign" : campaign;
    }

    /** Days from the first text to the last one, plus one: how long a contact is in the drip. */
    public int dripDays() {
        int last = 0;
        for (Sms s : texts) if (s.day() != null) last = Math.max(last, s.day());
        return last + 1;
    }

    /** What stops this draft from being pushed, or null, when the customer has no capture link. */
    public String problem() {
        return problem(null);
    }

    /** Whether any text asks people to tap the lead capture link. */
    public boolean usesLink() {
        return texts.stream().anyMatch(t -> CAPTURE_LINK.matcher(t.text()).find());
    }

    /**
     * What stops this draft from being pushed, or null. {@code link} is the customer's lead
     * capture link (null when none is set): lengths are counted with it in place.
     */
    public String problem(String link) {
        if (texts.isEmpty()) {
            return "This draft isn't in the SMS layout (## SMS 1, Send: day 0, Text: …). Generate it again.";
        }
        if (texts.size() > MAX_TEXTS) return "This campaign has " + texts.size() + " texts; keep it to " + MAX_TEXTS + " or fewer.";
        int previous = -1;
        for (int i = 0; i < texts.size(); i++) {
            Sms s = texts.get(i);
            String label = "SMS " + (i + 1);
            if (s.text().isBlank()) return label + " has no text.";
            int length = length(s.text(), link);
            if (length > MAX_LENGTH) {
                return label + " is " + length + " characters long; keep each text to " + MAX_LENGTH + " or fewer.";
            }
            if (s.day() == null) return label + " has no send day (Send: day 0).";
            if (s.day() < previous) return label + " is sent on day " + s.day() + ", before the text above it (day " + previous + ").";
            previous = s.day();
            Set<String> other = new LinkedHashSet<>(MergeFields.all(s.text()));
            other.removeIf(p -> FIRST_NAME.matcher(p).matches() || CAPTURE_LINK.matcher(p).matches());
            if (!other.isEmpty()) {
                return label + " uses " + String.join(", ", other) + ": only {{first_name}} and {{capture_link}} can be filled in. "
                        + "Edit the text or generate it again.";
            }
        }
        long links = texts.stream().mapToLong(t -> CAPTURE_LINK.matcher(t.text()).results().count()).sum();
        if (links > 1) return "{{capture_link}} appears " + links + " times; keep the lead capture link to one text.";
        if (links == 1 && (link == null || link.isBlank())) {
            return "This campaign uses the lead capture link, but the customer has none: set it on the customer's page first.";
        }
        if (!OPT_OUT.matcher(texts.get(0).text()).find()) {
            return "SMS 1 must tell people how to opt out (e.g. 'Reply STOP to opt out').";
        }
        return null;
    }

    /** Things worth knowing before sending: texts billed as more than one part, Unicode characters. */
    public List<String> warnings() {
        return warnings(null);
    }

    /** As {@link #warnings()}, counting each text with the lead capture link in place. */
    public List<String> warnings(String link) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < texts.size(); i++) {
            String t = withLink(texts.get(i).text(), link);
            if (t.isBlank()) continue;
            String label = "SMS " + (i + 1);
            Character odd = firstNonGsm(t);
            if (odd != null) {
                out.add(label + " has '" + odd + "', so it goes out as a Unicode text (70 characters per part instead of 160).");
            }
            int parts = segments(t);
            if (parts > 1) out.add(label + " goes out as " + parts + " parts, and each part is billed.");
        }
        return out;
    }

    /** The text as GHL gets it: {@code {{first_name}}} becomes {@code {{contact.first_name}}}. */
    public static String forGhl(String text) {
        return MergeFields.toGhl(text);
    }

    /**
     * The text as ManyChat gets it. A bot field is one value for every subscriber, so a name can't
     * be filled in: "Hi {{first_name}}, …" becomes "Hi, …".
     */
    public static String forManyChat(String text) {
        return MergeFields.strip(text).strip();
    }

    /** The text as GHL gets it, with the lead capture link in place. */
    public static String forGhl(String text, String link) {
        return forGhl(withLink(text, link));
    }

    /** The text as ManyChat gets it, with the lead capture link in place. */
    public static String forManyChat(String text, String link) {
        return forManyChat(withLink(text, link));
    }

    public static int length(String text, String link) {
        return length(withLink(text, link));
    }

    public static int segments(String text, String link) {
        return segments(withLink(text, link));
    }

    public static boolean plain(String text, String link) {
        return plain(withLink(text, link));
    }

    /** {@code text} with {@code {{capture_link}}} replaced by the link, or by a stand-in of typical length when it's unknown. */
    static String withLink(String text, String link) {
        if (text == null) return null;
        String with = link == null || link.isBlank() ? LINK_STAND_IN : link.strip();
        return CAPTURE_LINK.matcher(text).replaceAll(Matcher.quoteReplacement(with));
    }

    /** The text's length with {@code {{first_name}}} counted as a {@value #NAME_LENGTH}-letter name. */
    public static int length(String text) {
        return withName(text).codePointCount(0, withName(text).length());
    }

    /**
     * How many billed parts the text goes out as: GSM-7 texts fit 160 units in one part or 153 per
     * part when split; anything with another character is Unicode, at 70 or 67 per part.
     */
    public static int segments(String text) {
        String t = withName(text);
        if (t.isEmpty()) return 0;
        if (firstNonGsm(t) == null) {
            int units = 0;
            for (char ch : t.toCharArray()) units += GSM_EXTENDED.indexOf(ch) >= 0 ? 2 : 1;
            return units <= 160 ? 1 : (units + 152) / 153;
        }
        int units = t.length(); // UTF-16 code units, as carriers count them
        return units <= 70 ? 1 : (units + 66) / 67;
    }

    /** Whether the text is GSM-7 (plain) rather than Unicode. */
    public static boolean plain(String text) {
        return firstNonGsm(withName(text)) == null;
    }

    private static Character firstNonGsm(String text) {
        for (char ch : withName(text).toCharArray()) {
            if (GSM_BASIC.indexOf(ch) < 0 && GSM_EXTENDED.indexOf(ch) < 0) return ch;
        }
        return null;
    }

    private static String withName(String text) {
        return text == null ? "" : FIRST_NAME.matcher(text).replaceAll("N".repeat(NAME_LENGTH));
    }

    private static String unquote(String s) {
        if (s.length() >= 2 && (s.startsWith("\"") && s.endsWith("\"") || s.startsWith("“") && s.endsWith("”"))) {
            return s.substring(1, s.length() - 1).strip();
        }
        return s;
    }

    private static String oneLine(String s) {
        String v = s == null ? "" : s.replaceAll("\\s+", " ").strip();
        return v.isEmpty() ? null : v.toLowerCase(Locale.ROOT).equals("none") ? null : v;
    }
}
