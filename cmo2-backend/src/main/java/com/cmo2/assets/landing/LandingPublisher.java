package com.cmo2.assets.landing;

import com.cmo2.assets.domain.Asset;
import com.cmo2.assets.domain.AssetStatus;
import com.cmo2.assets.domain.AssetType;
import com.cmo2.assets.dto.AssetDtos.EmailInfo;
import com.cmo2.assets.email.EmailRenderer;
import com.cmo2.assets.repository.AssetRepository;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlMedia;
import com.cmo2.integrations.gohighlevel.GhlPostUnconfirmedException;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.tenancy.TenantGuard;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Stage 1 (Innovation), publishing: an approved landing page as a web page. The owner downloads it,
 * pastes it into a GHL funnel page (then gives CMO² that page's link), or puts it in the customer's
 * GHL media. Emailing it goes through the email panel ({@code EmailPublisher}), whose button links
 * to the page.
 */
@Service
public class LandingPublisher {

    public static final String GHL_MEDIA = "GHL_MEDIA";
    public static final String FUNNEL = "FUNNEL";
    private static final Pattern HTTPS_URL = Pattern.compile("^https://[A-Za-z0-9.-]+(:\\d+)?(/[^\\s\"<>]*)?$");

    private final AssetRepository assets;
    private final EmailRenderer renderer;
    private final GhlMedia media;
    private final AuditService audit;

    public LandingPublisher(AssetRepository assets, EmailRenderer renderer, GhlMedia media, AuditService audit) {
        this.assets = assets;
        this.renderer = renderer;
        this.media = media;
        this.audit = audit;
    }

    public record PageFile(String fileName, String html) {}

    /** The page as a complete HTML document, to download or preview. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public PageFile html(Long assetId) {
        Asset page = approved(assetId);
        LandingContent c = usable(page);
        return new PageFile(slug(c.headline()) + ".html", LandingPage.webPage(c, renderer.brand(page)));
    }

    /** The page as one block for a GHL funnel page's custom-code element. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public String fragment(Long assetId) {
        Asset page = approved(assetId);
        return LandingPage.funnelFragment(usable(page), renderer.brand(page));
    }

    /**
     * Puts the page in the customer's GHL media as a PDF (GHL's media library refuses .html files);
     * its link becomes the page link. The PDF's buttons go to the customer's website.
     */
    @Transactional(noRollbackFor = GhlApiException.class)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public EmailInfo uploadToMedia(Long assetId) {
        Asset page = approved(assetId);
        LandingContent c = usable(page);
        var brand = renderer.brand(page);
        byte[] bytes = LandingPdf.render(c, brand, brand.websiteUrl());
        String name = slug(c.headline()) + ".pdf";
        String url;
        try {
            url = media.upload(page.getCompanyId(), name, GhlMedia.PDF, bytes);
        } catch (GhlPostUnconfirmedException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "GoHighLevel didn't answer: " + e.getMessage());
        } catch (GhlApiException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "GoHighLevel: " + e.getMessage());
        }
        page.setPageUrl(url);
        page.setPageSource(GHL_MEDIA);
        assets.save(page);
        audit.record("LANDING_PAGE_UPLOADED", "Asset", String.valueOf(assetId), name);
        return renderer.info(page);
    }

    /** The GHL funnel page the owner pasted it into (https only); blank clears the link. */
    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public EmailInfo setPageLink(Long assetId, String url) {
        Asset page = approved(assetId);
        String link = url == null ? "" : url.strip();
        if (link.isEmpty()) {
            page.setPageUrl(null);
            page.setPageSource(null);
        } else {
            if (link.length() > 2048 || !HTTPS_URL.matcher(link).matches()) {
                throw ApiException.badRequest("Enter the page's full https:// link");
            }
            page.setPageUrl(link);
            page.setPageSource(FUNNEL);
        }
        assets.save(page);
        audit.record("LANDING_PAGE_LINKED", "Asset", String.valueOf(assetId), link.isEmpty() ? "cleared" : link);
        return renderer.info(page);
    }

    private Asset approved(Long assetId) {
        Asset a = TenantGuard.owned(assets.findById(assetId)).orElseThrow(() -> ApiException.notFound("Asset not found"));
        if (a.getType() != AssetType.LANDING_PAGE) throw ApiException.badRequest("This isn't a landing page");
        if (a.getStatus() != AssetStatus.APPROVED && a.getStatus() != AssetStatus.DEPLOYED) {
            throw ApiException.conflict("Approve this landing page first (it's " + a.getStatus() + ")");
        }
        return a;
    }

    private LandingContent usable(Asset page) {
        LandingContent c = renderer.landing(page);
        if (c.headline() == null) throw ApiException.badRequest("The landing page has no headline: start it with 'Headline: …'");
        return c;
    }

    static String slug(String title) {
        String s = title == null ? "" : title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        if (s.isEmpty()) s = "landing-page";
        return s.length() <= 80 ? s : s.substring(0, 80);
    }
}
