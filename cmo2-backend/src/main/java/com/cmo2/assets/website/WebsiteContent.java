package com.cmo2.assets.website;

import com.cmo2.assets.email.MergeFields;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A website draft: pages, each starting with a marker line {@code === PAGE: <title> | <path> ===},
 * then "Title:" and "Description:" (for search results), optional "Headline:", "Subheadline:" and
 * "Button:", and the page in Markdown. Lines starting "Owner note:" are for the owner and never
 * shown on the site. The owner can edit all of it as text in Approvals.
 */
public record WebsiteContent(List<Page> pages) {

    /** At most this many pages. */
    public static final int MAX_PAGES = 12;
    public static final String THANK_YOU = "/thank-you";
    public static final String PRIVACY = "/privacy-policy";
    public static final String CONTACT = "/contact";
    public static final String GET_STARTED = "/get-started";

    public record Page(String title, String path, String seoTitle, String description, String headline,
                       String subheadline, String markdown, String buttonText) {

        /** The page's file in the ZIP: index.html for the home page. */
        public String fileName() {
            return "/".equals(path) ? "index.html" : path.substring(1) + ".html";
        }

        /** The page's anchor in the preview. */
        public String anchor() {
            return "/".equals(path) ? "p-home" : "p-" + path.substring(1);
        }

        /** Shown in the menu: not the Thank you and Privacy Policy pages (the footer links the policy). */
        public boolean inMenu() {
            return !THANK_YOU.equals(path) && !PRIVACY.equals(path) && !GET_STARTED.equals(path);
        }
    }

    public static String marker(String title, String path) {
        return "=== PAGE: " + title + " | " + path + " ===";
    }

    private static final Pattern MARKER = Pattern.compile("^\\s*={3,}\\s*PAGE\\s*:\\s*(.+?)\\s*\\|\\s*(.*?)\\s*={3,}\\s*$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern VALID_PATH = Pattern.compile("^/[a-z0-9-]{0,60}$");
    private static final Pattern SEO_TITLE = label("title|seo title");
    private static final Pattern DESCRIPTION = label("description|meta description");
    private static final Pattern HEADLINE = label("headline");
    private static final Pattern SUBHEADLINE = label("sub-?headline");
    private static final Pattern BUTTON = label("button|button text");
    private static final Pattern OWNER_NOTE = Pattern.compile("^\\s*owner note\\s*:.*$", Pattern.CASE_INSENSITIVE);

    private static Pattern label(String names) {
        return Pattern.compile("^\\s*(?:[#>*_]+\\s*)*(?:" + names + ")\\s*:\\s*(.*?)\\s*$",
                Pattern.CASE_INSENSITIVE);
    }

    public static WebsiteContent parse(String body) {
        List<Page> pages = new ArrayList<>();
        String title = null, path = null;
        List<String> lines = new ArrayList<>();
        for (String line : (body == null ? "" : body).split("\n", -1)) {
            Matcher m = MARKER.matcher(line);
            if (m.matches()) {
                if (title != null) pages.add(page(title, path, lines));
                title = m.group(1).strip();
                path = m.group(2).strip().toLowerCase(Locale.ROOT);
                lines = new ArrayList<>();
            } else if (title != null) {
                lines.add(line);
            }
        }
        if (title != null) pages.add(page(title, path, lines));
        return new WebsiteContent(List.copyOf(pages));
    }

    private static Page page(String title, String path, List<String> lines) {
        String seo = null, description = null, headline = null, sub = null, button = null;
        List<String> rest = new ArrayList<>();
        for (String line : lines) {
            Matcher m;
            if (OWNER_NOTE.matcher(line).matches()) continue;
            if (seo == null && (m = SEO_TITLE.matcher(line)).matches()) seo = blankToNull(m.group(1));
            else if (description == null && (m = DESCRIPTION.matcher(line)).matches()) description = blankToNull(m.group(1));
            else if (headline == null && (m = HEADLINE.matcher(line)).matches()) headline = blankToNull(m.group(1));
            else if (sub == null && (m = SUBHEADLINE.matcher(line)).matches()) sub = blankToNull(m.group(1));
            else if (button == null && (m = BUTTON.matcher(line)).matches()) button = blankToNull(m.group(1));
            else rest.add(line);
        }
        return new Page(title, path, seo, description, headline, sub, String.join("\n", rest).strip(), button);
    }

    /** Why this website can't be used yet, or null. */
    public String problem() {
        if (pages.isEmpty()) return "The website has no pages: start each page with a line like '" + marker("Home", "/") + "'";
        if (pages.size() > MAX_PAGES) return "A website can have at most " + MAX_PAGES + " pages";
        Set<String> paths = new HashSet<>();
        for (Page p : pages) {
            if (p.title().length() > 60) return "The page title '" + p.title().substring(0, 40) + "…' is longer than 60 characters";
            if (!VALID_PATH.matcher(p.path()).matches()) {
                return "The " + p.title() + " page has the path '" + p.path() + "': use / or a path like /services "
                        + "(lower-case letters, numbers and dashes)";
            }
            if (!paths.add(p.path())) return "Two pages have the path " + p.path();
            if (p.markdown().isBlank() && p.headline() == null) return "The " + p.title() + " page is empty";
            // A website has no contact to fill a placeholder in, so every placeholder is a mistake.
            var fields = MergeFields.all(p.seoTitle(), p.description(), p.headline(), p.subheadline(), p.markdown(), p.buttonText());
            if (!fields.isEmpty()) {
                return "The " + p.title() + " page has " + String.join(", ", fields) + ", but a website has no contact to fill it in."
                        + " Replace it with real text";
            }
        }
        if (!paths.contains("/")) return "One page needs the path / (the home page)";
        return null;
    }

    /** The page with this path, or null. */
    public Page byPath(String path) {
        return pages.stream().filter(p -> p.path().equals(path)).findFirst().orElse(null);
    }

    /**
     * The two pages CMO² writes itself: the page a form lands on after sending, and a plain privacy
     * policy template the owner must review (it isn't legal advice).
     */
    public static String fixedPages(String companyName) {
        String name = companyName == null || companyName.isBlank() ? "We" : companyName.replaceAll("\\s+", " ").strip();
        return marker("Thank you", THANK_YOU) + "\n"
                + "Title: Thank you\n"
                + "Description: Thanks for getting in touch with " + name + ". We'll reply soon.\n"
                + "Headline: Thank you!\n"
                + "Subheadline: We've received your message and will get back to you soon.\n\n"
                + "## What happens next\n"
                + "We read every message and usually reply within one working day. If your question is urgent, call us "
                + "using the number below.\n\n"
                + marker("Privacy Policy", PRIVACY) + "\n"
                + "Owner note: review before publishing. This is a template, not legal advice: make sure it matches how "
                + name + " collects and uses data, and the laws where it operates.\n"
                + "Title: Privacy Policy\n"
                + "Description: How " + name + " collects, uses and protects your personal information.\n"
                + "Headline: Privacy Policy\n\n"
                + "This policy explains how " + name + " (\"we\", \"us\") collects, uses and protects the personal "
                + "information you share with us through this website.\n\n"
                + "## Information we collect\n"
                + "- Details you give us, such as your name, email address, phone number and your message, when you fill in a "
                + "form or contact us.\n"
                + "- Basic technical information, such as the pages you visit, collected by our website platform.\n\n"
                + "## How we use it\n"
                + "- To reply to you and provide the services you ask for.\n"
                + "- To send you updates you agreed to receive. You can unsubscribe at any time.\n"
                + "- To improve our website and services.\n\n"
                + "## Sharing\n"
                + "We don't sell your information. We share it only with the service providers who help us run our business "
                + "(for example, our website, email and booking tools), and when the law requires it.\n\n"
                + "## Keeping it safe\n"
                + "We keep your information only as long as we need it and protect it with reasonable security measures.\n\n"
                + "## Your choices\n"
                + "You can ask us to see, correct or delete the information we hold about you. Contact us using the details "
                + "on this website.\n\n"
                + "## Changes\n"
                + "We may update this policy from time to time. The latest version is always on this page.\n";
    }

    private static String blankToNull(String s) {
        if (s == null) return null;
        String v = s.strip();
        // "**Headline:** text": the label's closing bold.
        if ((v.startsWith("**") || v.startsWith("__")) && !v.substring(2).contains(v.substring(0, 2))) v = v.substring(2).strip();
        // "Headline: **text**": the whole value in bold.
        if (v.length() >= 4 && (v.startsWith("**") && v.endsWith("**") || v.startsWith("__") && v.endsWith("__"))
                && !v.substring(2, v.length() - 2).contains(v.substring(0, 2))) {
            v = v.substring(2, v.length() - 2).strip();
        }
        if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"") || v.startsWith("“") && v.endsWith("”"))) {
            v = v.substring(1, v.length() - 1).strip();
        }
        return v.isEmpty() ? null : v;
    }
}
