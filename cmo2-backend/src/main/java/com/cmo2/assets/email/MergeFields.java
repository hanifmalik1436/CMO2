package com.cmo2.assets.email;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Personalisation placeholders in an email draft. The AI and the owner write them in many ways
 * ({FirstName}, {{first_name}}, {First Name}); GoHighLevel only understands its own merge fields
 * ({{contact.first_name}}). Known names are converted; anything else is reported, because GHL would
 * send it to the contact as literal text.
 */
public final class MergeFields {

    /** {{anything}} or {Word Word}: a double-brace field first, so its inner braces aren't matched alone. */
    private static final Pattern FIELD = Pattern.compile(
            "\\{\\{\\s*([^{}]{1,80}?)\\s*}}|\\{\\s*([A-Za-z][A-Za-z0-9 _.\\-]{0,40}?)\\s*}");

    /** GHL merge-field namespaces that are passed through untouched (e.g. a custom field {{contact.property_address}}). */
    private static final List<String> GHL_NAMESPACES = List.of(
            "contact.", "location.", "user.", "custom_values.", "message.", "campaign.", "appointment.", "right_now.");

    /** Common names (lower case, letters and digits only) → GHL's contact field. */
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("firstname", "contact.first_name"),
            Map.entry("first", "contact.first_name"),
            Map.entry("nombre", "contact.first_name"),
            Map.entry("lastname", "contact.last_name"),
            Map.entry("surname", "contact.last_name"),
            Map.entry("apellido", "contact.last_name"),
            Map.entry("name", "contact.name"),
            Map.entry("fullname", "contact.name"),
            Map.entry("contactname", "contact.name"),
            Map.entry("email", "contact.email"),
            Map.entry("emailaddress", "contact.email"),
            Map.entry("phone", "contact.phone"),
            Map.entry("phonenumber", "contact.phone"),
            Map.entry("companyname", "contact.company_name"),
            Map.entry("businessname", "contact.company_name"),
            Map.entry("city", "contact.city"),
            Map.entry("state", "contact.state"));

    private MergeFields() {}

    /** {@code text} with every known placeholder written as a GHL merge field; unknown ones are left as they are. */
    public static String toGhl(String text) {
        if (text == null || text.indexOf('{') < 0) return text;
        Matcher m = FIELD.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String ghl = ghlField(m);
            m.appendReplacement(out, Matcher.quoteReplacement(ghl == null ? m.group() : "{{" + ghl + "}}"));
        }
        m.appendTail(out);
        return out.toString();
    }

    /**
     * {@code text} without any placeholder, for pages with no contact to fill them in:
     * "Hi {FirstName}, welcome" becomes "Hi, welcome".
     */
    public static String strip(String text) {
        if (text == null || text.indexOf('{') < 0) return text;
        String out = FIELD.matcher(text).replaceAll("");
        return out.replaceAll("[ \\t]+([,.!?;:])", "$1").replaceAll("[ \\t]{2,}", " ");
    }

    /** Every placeholder in {@code texts}, known or not, as written. */
    public static Set<String> all(String... texts) {
        Set<String> found = new LinkedHashSet<>();
        for (String text : texts) {
            if (text == null || text.indexOf('{') < 0) continue;
            Matcher m = FIELD.matcher(text);
            while (m.find()) found.add(m.group());
        }
        return found;
    }

    /** The placeholders in {@code texts} that GHL has no field for, as written, in order of appearance. */
    public static Set<String> unknown(String... texts) {
        Set<String> found = new LinkedHashSet<>();
        for (String text : texts) {
            if (text == null || text.indexOf('{') < 0) continue;
            Matcher m = FIELD.matcher(text);
            while (m.find()) {
                if (ghlField(m) == null) found.add(m.group());
            }
        }
        return found;
    }

    private static String ghlField(Matcher m) {
        String name = (m.group(1) != null ? m.group(1) : m.group(2)).strip();
        String lower = name.toLowerCase(Locale.ROOT);
        if (m.group(1) != null && GHL_NAMESPACES.stream().anyMatch(lower::startsWith)) return name;
        return ALIASES.get(lower.replaceAll("[^a-z0-9ñ]", ""));
    }
}
