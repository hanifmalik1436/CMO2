package com.cmo2.assets.website;

import com.cmo2.assets.domain.Asset;
import com.cmo2.assets.domain.AssetDeployment;
import com.cmo2.assets.domain.AssetStatus;
import com.cmo2.assets.domain.AssetType;
import com.cmo2.assets.domain.DeploymentStatus;
import com.cmo2.assets.dto.AssetDtos.WebsiteForm;
import com.cmo2.assets.dto.AssetDtos.WebsiteOptionsResponse;
import com.cmo2.assets.dto.AssetDtos.WebsitePageInfo;
import com.cmo2.assets.dto.AssetDtos.WebsitePageMarkRequest;
import com.cmo2.assets.dto.AssetDtos.WebsiteSettingsRequest;
import com.cmo2.assets.email.EmailRenderer;
import com.cmo2.assets.events.AssetPublishedEvent;
import com.cmo2.assets.landing.LandingPage.Brand;
import com.cmo2.assets.repository.AssetDeploymentRepository;
import com.cmo2.assets.repository.AssetRepository;
import com.cmo2.assets.service.ApprovalService;
import com.cmo2.assets.website.WebsiteContent.Page;
import com.cmo2.assets.website.WebsiteRenderer.Look;
import com.cmo2.integrations.core.Platform;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlForms;
import com.cmo2.integrations.gohighlevel.GhlMedia;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.tenancy.TenantGuard;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Stage 1 (Innovation), publishing: an approved website. GoHighLevel has no API to create website
 * or funnel pages, so the owner downloads the site as a ZIP or pastes each page into a GHL website
 * page's custom-code element, ticking pages off as they go. When every page is pasted the website
 * counts as published. The look, the Contact page's form and the checklist are kept in one
 * {@code asset_deployments} row per website ({@code settings_json}).
 */
@Service
public class WebsitePublisher {

    private static final List<WebsiteForm> DEMO_FORMS = List.of(
            new WebsiteForm("demo-form-contact", "Contact us (demo)"), new WebsiteForm("demo-form-free-visit", "Free first visit (demo)"));

    private final AssetRepository assets;
    private final AssetDeploymentRepository deployments;
    private final EmailRenderer brands;
    private final WebsiteRenderer renderer;
    private final GhlForms forms;
    private final GhlMedia media;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final ObjectMapper json;

    public WebsitePublisher(AssetRepository assets, AssetDeploymentRepository deployments, EmailRenderer brands,
                            WebsiteRenderer renderer, GhlForms forms, GhlMedia media, AuditService audit,
                            ApplicationEventPublisher events, ObjectMapper json) {
        this.assets = assets;
        this.deployments = deployments;
        this.brands = brands;
        this.renderer = renderer;
        this.forms = forms;
        this.media = media;
        this.audit = audit;
        this.events = events;
        this.json = json;
    }

    public record SiteFile(String fileName, String html) {}

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public WebsiteOptionsResponse options(Long assetId) {
        Asset site = website(assetId);
        WebsiteContent c = content(site);
        boolean live = media.live(site.getCompanyId());
        List<WebsiteForm> list = List.of();
        String formsProblem = null;
        try {
            list = formList(site.getCompanyId(), live);
        } catch (GhlApiException e) {
            formsProblem = "GHL forms: " + e.getMessage();
        }
        ObjectNode s = state(assetId).map(this::settings).orElseGet(json::createObjectNode);
        Look look = look(s);
        List<WebsitePageInfo> pages = new ArrayList<>();
        int pasted = 0;
        for (int i = 0; i < c.pages().size(); i++) {
            Page p = c.pages().get(i);
            JsonNode mark = s.path("pages").path(p.path());
            boolean done = mark.path("pasted").asBoolean(false);
            if (done) pasted++;
            pages.add(new WebsitePageInfo(i, p.title(), p.path(), p.fileName(), done, text(mark, "liveUrl")));
        }
        return new WebsiteOptionsResponse(live, pages, pasted, look.safeAccent(), look.formId(), look.formName(), look.formUrl(),
                renderer.formSrc(look), list, formsProblem, c.problem(), c.byPath(WebsiteContent.PRIVACY) != null,
                site.getStatus() == AssetStatus.DEPLOYED);
    }

    /** One page: a whole file, a block for GHL's custom-code element, or the preview of the whole site. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public SiteFile page(Long assetId, int index, String mode) {
        Asset site = website(assetId);
        WebsiteContent c = usable(site);
        if (index < 0 || index >= c.pages().size()) throw ApiException.notFound("No such page");
        Brand brand = brands.brand(site);
        Look look = look(state(assetId).map(this::settings).orElseGet(json::createObjectNode));
        Page p = c.pages().get(index);
        String m = mode == null ? "full" : mode.toLowerCase(Locale.ROOT);
        String html = switch (m) {
            case "full" -> renderer.file(c, index, brand, look);
            case "ghl" -> renderer.ghl(c, index, brand, look);
            case "preview" -> renderer.preview(c, index, brand, look);
            default -> throw ApiException.badRequest("mode is full, ghl or preview");
        };
        return new SiteFile(p.fileName(), html);
    }

    /** The whole site as a ZIP. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public ZipFile zip(Long assetId) {
        Asset site = website(assetId);
        WebsiteContent c = usable(site);
        Brand brand = brands.brand(site);
        byte[] bytes = renderer.zip(c, brand, look(state(assetId).map(this::settings).orElseGet(json::createObjectNode)));
        audit.record("WEBSITE_DOWNLOADED", "Asset", String.valueOf(assetId), c.pages().size() + " pages");
        return new ZipFile(zipName(brand.companyName()), bytes);
    }

    public record ZipFile(String fileName, byte[] bytes) {}

    static String zipName(String companyName) {
        String s = companyName == null ? "" : companyName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return (s.isEmpty() ? "website" : s.length() > 60 ? s.substring(0, 60) : s) + "-website.zip";
    }

    /** The accent colour and the Contact page's form: a form of the sub-account, a pasted https link, or none. */
    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public WebsiteOptionsResponse saveSettings(Long assetId, WebsiteSettingsRequest request) {
        Asset site = website(assetId);
        String accent = blankToNull(request.accent());
        if (accent != null && !WebsiteRenderer.HEX.matcher(accent).matches()) {
            throw ApiException.badRequest("The colour must look like #4f46e5");
        }
        String formId = blankToNull(request.formId());
        String formUrl = blankToNull(request.formUrl());
        if (formId != null && formUrl != null) throw ApiException.badRequest("Choose a form or paste a form link, not both");
        String formName = null;
        if (formUrl != null && !WebsiteRenderer.HTTPS_URL.matcher(formUrl).matches()) {
            throw ApiException.badRequest("Paste the form's full https:// link (from the form's Share menu in GHL)");
        }
        if (formId != null) {
            if (!WebsiteRenderer.FORM_ID.matcher(formId).matches()) throw ApiException.badRequest("That isn't a GHL form id");
            List<WebsiteForm> list;
            try {
                list = formList(site.getCompanyId(), media.live(site.getCompanyId()));
            } catch (GhlApiException e) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "GoHighLevel: " + e.getMessage() + ". You can paste the form's link instead.");
            }
            formName = list.stream().filter(f -> f.id().equals(formId)).map(WebsiteForm::name).findFirst()
                    .orElseThrow(() -> ApiException.badRequest("That form isn't in the customer's GHL sub-account"));
        }
        AssetDeployment d = stateRow(site);
        ObjectNode s = settings(d);
        s.put("accent", accent == null ? WebsiteRenderer.DEFAULT_ACCENT : accent.toLowerCase(Locale.ROOT));
        putOrRemove(s, "formId", formId);
        putOrRemove(s, "formName", formName);
        putOrRemove(s, "formUrl", formUrl);
        d.setSettingsJson(s.toString());
        deployments.save(d);
        audit.record("WEBSITE_SETTINGS_SAVED", "Asset", String.valueOf(assetId),
                "accent " + s.get("accent").asText() + ", form " + (formId != null ? formId : formUrl != null ? formUrl : "none"));
        return options(assetId);
    }

    /**
     * Ticks a page as pasted into GHL (or not), with its live link. When every page is pasted the
     * website is published: DEPLOYED, audited and announced (experiments measure from then).
     */
    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public WebsiteOptionsResponse markPage(Long assetId, int index, WebsitePageMarkRequest request) {
        Asset site = website(assetId);
        WebsiteContent c = usable(site);
        if (index < 0 || index >= c.pages().size()) throw ApiException.notFound("No such page");
        String link = blankToNull(request.liveUrl());
        if (link != null && !WebsiteRenderer.HTTPS_URL.matcher(link).matches()) {
            throw ApiException.badRequest("Enter the live page's full https:// link");
        }
        Page p = c.pages().get(index);
        AssetDeployment d = stateRow(site);
        ObjectNode s = settings(d);
        ObjectNode pages = s.has("pages") && s.get("pages").isObject() ? (ObjectNode) s.get("pages") : s.putObject("pages");
        ObjectNode mark = pages.putObject(p.path());
        mark.put("pasted", request.pasted());
        if (link != null) mark.put("liveUrl", link);

        boolean all = c.pages().stream().allMatch(x -> pages.path(x.path()).path("pasted").asBoolean(false));
        Instant now = Instant.now();
        if (all && d.getStatus() != DeploymentStatus.ACCEPTED) {
            d.setStatus(DeploymentStatus.ACCEPTED);
            d.setDeployedAt(now);
        }
        d.setSettingsJson(s.toString());
        deployments.save(d);
        audit.record("WEBSITE_PAGE_PASTED", "Asset", String.valueOf(assetId),
                p.title() + " (" + p.path() + ") " + (request.pasted() ? "pasted" : "not pasted") + (link == null ? "" : " at " + link));
        if (all && site.getStatus() != AssetStatus.DEPLOYED) {
            site.setStatus(AssetStatus.DEPLOYED);
            assets.save(site);
            events.publishEvent(new AssetPublishedEvent(site.getTenantId(), site.getCompanyId(), site.getId(), now));
            audit.record("ASSET_PUBLISHED", "Asset", String.valueOf(assetId), "Website: all " + c.pages().size() + " pages pasted into GHL");
        }
        return options(assetId);
    }

    // ------------------------------------------------------------------ helpers

    private List<WebsiteForm> formList(Long companyId, boolean live) {
        if (!live) return DEMO_FORMS;
        return forms.forms(companyId).stream().map(f -> new WebsiteForm(f.id(), f.name())).toList();
    }

    private java.util.Optional<AssetDeployment> state(Long assetId) {
        return deployments.findByAssetIdOrderByCreatedAtDesc(assetId).stream().filter(x -> x.getSettingsJson() != null).findFirst();
    }

    private AssetDeployment stateRow(Asset site) {
        return state(site.getId()).orElseGet(() -> {
            AssetDeployment d = new AssetDeployment();
            d.setAssetId(site.getId());
            d.setPlatform(Platform.GOHIGHLEVEL);
            d.setStatus(DeploymentStatus.PENDING);
            d.setSettingsJson("{}");
            return d;
        });
    }

    private ObjectNode settings(AssetDeployment d) {
        try {
            JsonNode n = json.readTree(d.getSettingsJson());
            return n instanceof ObjectNode o ? o : json.createObjectNode();
        } catch (Exception e) {
            return json.createObjectNode();
        }
    }

    private static Look look(ObjectNode s) {
        return new Look(text(s, "accent"), text(s, "formId"), text(s, "formName"), text(s, "formUrl"));
    }

    private static String text(JsonNode n, String field) {
        return n.hasNonNull(field) ? blankToNull(n.get(field).asText()) : null;
    }

    private static void putOrRemove(ObjectNode n, String field, String value) {
        if (value == null) n.remove(field);
        else n.put(field, value);
    }

    private Asset website(Long assetId) {
        Asset a = TenantGuard.owned(assets.findById(assetId)).orElseThrow(() -> ApiException.notFound("Asset not found"));
        if (a.getType() != AssetType.WEBSITE) throw ApiException.badRequest("This isn't a website");
        if (a.getStatus() != AssetStatus.APPROVED && a.getStatus() != AssetStatus.DEPLOYED) {
            throw ApiException.conflict("Approve this website first (it's " + a.getStatus() + ")");
        }
        return a;
    }

    private WebsiteContent content(Asset a) {
        return WebsiteContent.parse(ApprovalService.body(a, json));
    }

    private WebsiteContent usable(Asset a) {
        WebsiteContent c = content(a);
        String problem = c.problem();
        if (problem != null) throw ApiException.badRequest(problem);
        return c;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
