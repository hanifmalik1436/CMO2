package com.cmo2.studio.service;

import com.cmo2.ai.AiCallScope;
import com.cmo2.ai.AiService;
import com.cmo2.shared.exceptions.ApiException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.jsoup.Connection;
import org.jsoup.HttpStatusException;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Turns what the owner brings into the Content Studio into plain text: uploaded text, PDF and Word
 * files, web pages, and audio (transcribed through {@link AiService}; the audio itself is never
 * stored). Nothing here touches the database.
 */
@Component
public class SourceIntake {

    /** Same limit as pasted text. */
    static final int MAX_CHARS = 100_000;
    static final int MAX_UPLOAD_BYTES = 25 * 1024 * 1024;
    static final int MAX_PAGE_BYTES = 5 * 1024 * 1024;
    static final int MAX_REDIRECTS = 5;
    static final int TIMEOUT_MS = 10_000;

    static final Set<String> TEXT = Set.of("txt", "md", "markdown");
    static final Set<String> AUDIO = Set.of("webm", "m4a", "mp3", "mp4", "mpeg", "mpga", "wav", "ogg", "oga", "flac");

    /** What came out of a file, link or recording. */
    public record Extracted(String title, String kind, String text, String originUrl, String originFile, String note) {}

    private final AiService ai;
    private final boolean allowPrivateLinks;

    public SourceIntake(AiService ai, @Value("${cmo2.studio.allow-private-links:false}") boolean allowPrivateLinks) {
        this.ai = ai;
        this.allowPrivateLinks = allowPrivateLinks;
    }

    // ---- files ---------------------------------------------------------------------------

    /** Internal: reads an uploaded file. Audio is transcribed for {@code companyId}. */
    public Extracted fromFile(Long companyId, String filename, String mimeType, byte[] bytes, String title) {
        if (bytes == null || bytes.length == 0) throw ApiException.badRequest("The file is empty");
        if (bytes.length > MAX_UPLOAD_BYTES) throw ApiException.badRequest("Files can be at most 25 MB");
        String name = filename == null || filename.isBlank() ? "upload" : filename.strip();
        String ext = extension(name);
        String defaultTitle = title == null || title.isBlank() ? stripExtension(name) : title.strip();

        if (AUDIO.contains(ext) || (mimeType != null && mimeType.startsWith("audio/"))) {
            return transcribed(companyId, bytes, name, mimeType, defaultTitle, "RECORDING");
        }
        String text = switch (ext) {
            case "pdf" -> pdfText(bytes);
            case "docx" -> docxText(bytes);
            default -> {
                if (!TEXT.contains(ext)) {
                    throw ApiException.badRequest("CMO² can read .txt, .md, .pdf, .docx and audio files ("
                            + String.join(", ", AUDIO.stream().sorted().toList()) + "), not ." + ext);
                }
                yield new String(bytes, StandardCharsets.UTF_8);
            }
        };
        return clipped(defaultTitle, "UPLOAD", text, null, clip(name, 255),
                "No text found in that file. Scanned PDFs are images and can't be read; paste the text instead.");
    }

    /** Internal: transcribes a recording made in the studio; the audio is dropped afterwards. */
    public Extracted fromRecording(Long companyId, String filename, String mimeType, byte[] bytes, String title) {
        if (bytes == null || bytes.length == 0) throw ApiException.badRequest("The recording is empty");
        if (bytes.length > MAX_UPLOAD_BYTES) {
            throw ApiException.badRequest("Recordings can be at most 25 MB (about an hour of speech)");
        }
        String name = filename == null || filename.isBlank() ? "recording.webm" : filename.strip();
        String t = title == null || title.isBlank() ? "Recording" : title.strip();
        return transcribed(companyId, bytes, name, mimeType, t, "RECORDING");
    }

    private Extracted transcribed(Long companyId, byte[] bytes, String name, String mimeType, String title, String kind) {
        String text;
        try (AiCallScope scope = AiCallScope.forCompany(companyId)) {
            text = ai.transcribe(bytes, name, mimeType == null ? "application/octet-stream" : mimeType).text();
        }
        return clipped(title, kind, text, null, clip(name, 255), "No speech was found in the recording");
    }

    static String pdfText(byte[] bytes) {
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            return new PDFTextStripper().getText(doc);
        } catch (InvalidPasswordException e) {
            throw ApiException.badRequest("That PDF is password-protected");
        } catch (IOException e) {
            throw ApiException.badRequest("That file isn't a readable PDF");
        }
    }

    static String docxText(byte[] bytes) {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes));
             XWPFWordExtractor extractor = new XWPFWordExtractor(doc)) {
            return extractor.getText();
        } catch (Exception e) {
            throw ApiException.badRequest("That file isn't a readable Word (.docx) document");
        }
    }

    // ---- links ---------------------------------------------------------------------------

    /**
     * Internal: reads a web page's main text. Only http(s), and never an address inside a private
     * network (checked for the link and every redirect), so a link can't be used to reach CMO²'s
     * own server or its network.
     */
    public Extracted fromLink(String url, String title) {
        return extract(fetch(url), title, null);
    }

    /** Words in a link's text or path that point to the pages saying most about a business and its customers. */
    static final Pattern SITE_PAGES = Pattern.compile(
            "(?i)\\b(about|about-us|our-story|services?|what-we-do|pricing|prices?|plans|reviews?|testimonials?)\\b");

    /**
     * The pages that say what a business sells and on what terms: about, services, pricing, FAQ, reviews, and the terms,
     * privacy, legal, refund and guarantee pages.
     */
    public static final Pattern OFFER_PAGES = Pattern.compile("(?i)\\b(about|about-us|our-story|services?|what-we-do|"
            + "how-it-works|pricing|prices?|plans|packages|offers?|faq|faqs|reviews?|testimonials?|terms|terms-of-service|"
            + "terms-and-conditions|privacy|privacy-policy|legal|legal-notice|disclaimer|refunds?|guarantee|warranty)\\b");

    /**
     * Internal: reads a site's page and then up to {@code maxPages - 1} pages it links to on the same site whose link
     * text or path mentions about, services, pricing, reviews or testimonials. Every page passes the same checks as
     * {@link #fromLink}. A linked page that can't be read is skipped; the text is cut to {@code maxChars}.
     */
    public Extracted fromSite(String url, String title, int maxPages, int maxChars) {
        return fromSite(url, title, maxPages, maxChars, SITE_PAGES);
    }

    /**
     * Internal: as {@link #fromSite(String, String, int, int)}, following the same-site links whose text or path matches
     * {@code pages}. The note lists the pages read and any that were skipped.
     */
    public Extracted fromSite(String url, String title, int maxPages, int maxChars, Pattern pages) {
        Fetched first = fetch(url);
        if (!isHtml(first.response())) return extract(first, title, null);
        Document doc;
        try {
            doc = first.response().parse();
        } catch (IOException e) {
            throw ApiException.badRequest("Couldn't read that page: " + e.getMessage());
        }
        List<String> more = siteLinks(doc, first.uri(), Math.max(0, maxPages - 1), pages);
        Extracted main = extract(first, title, doc);
        StringBuilder text = new StringBuilder(main.text());
        List<String> read = new java.util.ArrayList<>(List.of(pathOf(first.uri().toString())));
        List<String> skipped = new java.util.ArrayList<>();
        for (String link : more) {
            if (text.length() >= maxChars) break;
            try {
                Extracted page = fromLink(link, null);
                text.append("\n\n--- ").append(pathOf(link)).append(" ---\n").append(page.text());
                read.add(pathOf(link));
            } catch (ApiException | IllegalArgumentException e) {
                // A page that can't be read is left out; the main page is enough.
                skipped.add(pathOf(link));
            }
        }
        String all = text.length() <= maxChars ? text.toString() : text.substring(0, maxChars);
        String note = "Read " + String.join(", ", read) + (skipped.isEmpty() ? "" : "; couldn't read " + String.join(", ", skipped));
        return new Extracted(main.title(), "LINK", all.strip(), main.originUrl(), null, note);
    }

    private static String pathOf(String link) {
        try {
            String p = URI.create(link).getPath();
            return p == null || p.isEmpty() ? "/" : p;
        } catch (IllegalArgumentException e) {
            return link;
        }
    }

    /** Same-site links worth reading, in page order, without the page itself and without repeats. */
    static List<String> siteLinks(Document doc, URI base, int max) {
        return siteLinks(doc, base, max, SITE_PAGES);
    }

    static List<String> siteLinks(Document doc, URI base, int max, Pattern pages) {
        Set<String> seen = new LinkedHashSet<>();
        String host = bareHost(base.getHost());
        String basePath = base.getPath() == null || base.getPath().isEmpty() ? "/" : base.getPath();
        for (Element a : doc.select("a[href]")) {
            if (seen.size() >= max) break;
            String href = a.absUrl("href");
            if (href.isEmpty()) continue;
            URI uri;
            try {
                uri = new URI(href);
            } catch (Exception e) {
                continue;
            }
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) continue;
            if (uri.getHost() == null || !bareHost(uri.getHost()).equals(host)) continue;
            String path = uri.getPath() == null || uri.getPath().isEmpty() ? "/" : uri.getPath();
            if (path.equals(basePath) || path.equals("/")) continue;
            if (!pages.matcher(path.replace('_', '-')).find() && !pages.matcher(a.text()).find()) continue;
            String clean = scheme + "://" + uri.getRawAuthority() + uri.getRawPath();
            seen.add(clean);
        }
        return List.copyOf(seen);
    }

    private static String bareHost(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        return h.startsWith("www.") ? h.substring(4) : h;
    }

    private record Fetched(URI uri, Connection.Response response) {}

    /** Opens the link, following at most {@value #MAX_REDIRECTS} redirects, each checked to be public. */
    private Fetched fetch(String url) {
        URI current = parse(url);
        Connection.Response response = null;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            checkPublic(current);
            try {
                response = Jsoup.connect(current.toString())
                        .userAgent("Mozilla/5.0 (compatible; CMO2-ContentStudio/1.0)")
                        .timeout(TIMEOUT_MS)
                        .maxBodySize(MAX_PAGE_BYTES)
                        .followRedirects(false)
                        .ignoreHttpErrors(true)
                        .ignoreContentType(true)
                        .execute();
            } catch (IOException e) {
                throw ApiException.badRequest("Couldn't open that link: " + e.getMessage());
            }
            int status = response.statusCode();
            if (status >= 300 && status < 400 && response.header("Location") != null) {
                current = current.resolve(response.header("Location"));
                continue;
            }
            if (status >= 400) {
                if (botCheck(response)) {
                    throw ApiException.badRequest(current.getHost() + " blocks automated reading (a bot check such as Cloudflare's "
                            + "\"Just a moment…\" page), so CMO² can't read it. Paste the page text instead, or ask whoever runs "
                            + "the site to let CMO² read it.");
                }
                throw ApiException.badRequest("That page answered " + status + "; check the link or paste the text instead");
            }
            break;
        }
        if (response == null || (response.statusCode() >= 300 && response.statusCode() < 400)) {
            throw ApiException.badRequest("That link redirects too many times");
        }
        return new Fetched(current, response);
    }

    /** A bot check (Cloudflare and similar) that only lets browsers running JavaScript through. */
    static boolean botCheck(Connection.Response response) {
        if ("challenge".equalsIgnoreCase(response.header("cf-mitigated"))) return true;
        int status = response.statusCode();
        if (status != 403 && status != 429 && status != 503) return false;
        String body;
        try {
            body = response.body();
        } catch (Exception e) {
            return false;
        }
        if (body == null) return false;
        String b = body.length() > 20_000 ? body.substring(0, 20_000) : body;
        return b.contains("Just a moment") || b.contains("Enable JavaScript and cookies") || b.contains("cf-chl")
                || b.contains("challenge-platform") || b.contains("Attention Required!");
    }

    private static boolean isHtml(Connection.Response response) {
        String type = response.contentType() == null ? "" : response.contentType().toLowerCase(Locale.ROOT);
        return type.startsWith("text/html") || type.contains("xhtml") || type.isEmpty();
    }

    /** The fetched page's text; {@code parsed} is the page already parsed, when it is. */
    private Extracted extract(Fetched fetched, String title, Document parsed) {
        URI current = fetched.uri();
        Connection.Response response = fetched.response();
        String type = response.contentType() == null ? "" : response.contentType().toLowerCase(Locale.ROOT);
        String text;
        String pageTitle;
        try {
            if (type.startsWith("text/plain")) {
                text = response.body();
                pageTitle = current.getHost();
            } else if (isHtml(response)) {
                Document doc = parsed != null ? parsed : response.parse();
                pageTitle = doc.title();
                text = mainText(doc);
            } else {
                throw ApiException.badRequest("That link isn't a web page (" + type + "). Upload the file instead.");
            }
        } catch (HttpStatusException e) {
            throw ApiException.badRequest("Couldn't read that page");
        } catch (IOException e) {
            throw ApiException.badRequest("Couldn't read that page: " + e.getMessage());
        }
        String t = title != null && !title.isBlank() ? title.strip()
                : pageTitle == null || pageTitle.isBlank() ? current.getHost() : pageTitle.strip();
        return clipped(t, "LINK", text, clip(current.toString(), 2048), null,
                "No readable text on that page (it may need JavaScript). Paste the text instead.");
    }

    /** The page's readable text: headings, paragraphs, list items and quotes from the article, one per line. */
    static String mainText(Document doc) {
        doc.select("script, style, noscript, nav, header, footer, aside, form, iframe, svg, button").remove();
        Element root = doc.selectFirst("article");
        if (root == null) root = doc.selectFirst("main");
        if (root == null) root = doc.body();
        if (root == null) return "";
        StringBuilder out = new StringBuilder();
        for (Element e : root.select("h1, h2, h3, h4, p, li, blockquote, pre")) {
            if (e.parents().stream().anyMatch(p -> p.is("li, blockquote") && p != e)) continue;
            String line = e.text().strip();
            if (!line.isEmpty()) out.append(line).append('\n');
        }
        String text = out.toString().strip();
        return text.isEmpty() ? root.text() : text;
    }

    private URI parse(String url) {
        if (url == null || url.isBlank()) throw ApiException.badRequest("Paste a link");
        String u = url.strip();
        // A bare "example.com/page" gets https://; any other scheme is kept so it can be refused.
        if (!u.contains("://") && !u.matches("(?i)^(file|ftp|mailto|javascript|data|gopher):.*")) u = "https://" + u;
        try {
            URI uri = new URI(u);
            if (uri.getHost() == null) throw ApiException.badRequest("That doesn't look like a web link");
            return uri;
        } catch (Exception e) {
            throw ApiException.badRequest("That doesn't look like a web link");
        }
    }

    private void checkPublic(URI uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw ApiException.badRequest("Only http and https links can be added");
        }
        if (allowPrivateLinks) return;
        try {
            for (InetAddress a : InetAddress.getAllByName(uri.getHost())) {
                if (!isPublic(a)) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "That link points inside a private network");
                }
            }
        } catch (UnknownHostException e) {
            throw ApiException.badRequest("Couldn't find that website (" + uri.getHost() + ")");
        }
    }

    /** False for loopback, private, link-local (incl. cloud metadata), carrier-grade NAT and unique-local addresses. */
    static boolean isPublic(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
                || a.isMulticastAddress()) {
            return false;
        }
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int first = b[0] & 0xff, second = b[1] & 0xff;
            if (first == 100 && second >= 64 && second <= 127) return false;  // 100.64.0.0/10
            if (first == 0 || first >= 240) return false;
        }
        if (a instanceof Inet6Address) {
            if ((b[0] & 0xfe) == 0xfc) return false;                          // fc00::/7
            boolean mapped = true;                                              // ::ffff:a.b.c.d
            for (int i = 0; i < 10; i++) if (b[i] != 0) mapped = false;
            if (mapped && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) {
                try {
                    return isPublic(InetAddress.getByAddress(new byte[]{b[12], b[13], b[14], b[15]}));
                } catch (UnknownHostException e) {
                    return false;
                }
            }
        }
        return true;
    }

    // ---- helpers -------------------------------------------------------------------------

    private static Extracted clipped(String title, String kind, String text, String url, String file, String emptyMessage) {
        String clean = text == null ? "" : text.replace("\r\n", "\n").replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", "")
                .replaceAll("\n{3,}", "\n\n").strip();
        if (clean.isEmpty()) throw ApiException.badRequest(emptyMessage);
        String note = null;
        if (clean.length() > MAX_CHARS) {
            clean = clean.substring(0, MAX_CHARS);
            note = "Only the first " + String.format(Locale.ROOT, "%,d", MAX_CHARS) + " characters were kept.";
        }
        return new Extracted(clip(title, 200), kind, clean, url, file, note);
    }

    static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 ? name : name.substring(0, dot);
    }

    private static String clip(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
