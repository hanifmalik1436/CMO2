package com.cmo2.integrations.gohighlevel;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Links to a GHL form's hosted page ({@code <embed base><form id>}), shared by the website's
 * Contact page and the lead capture link so both point at the same page.
 */
public final class GhlFormLinks {

    public static final String DEFAULT_BASE = "https://api.leadconnectorhq.com/widget/form/";
    public static final Pattern FORM_ID = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    public static final Pattern HTTPS_URL = Pattern.compile("^https://[A-Za-z0-9.-]+(:\\d+)?(/[^\\s\"<>]*)?$");

    private GhlFormLinks() {}

    /** The base, or the default when it's blank. */
    public static String base(String configured) {
        return configured == null || configured.isBlank() ? DEFAULT_BASE : configured.strip();
    }

    /** The hosted page of {@code formId}, or null when the id or base isn't usable. */
    public static String hosted(String base, String formId) {
        if (formId == null || !FORM_ID.matcher(formId).matches() || base == null || !HTTPS_URL.matcher(base).matches()) return null;
        return base + URLEncoder.encode(formId, StandardCharsets.UTF_8);
    }
}
