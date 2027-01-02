package com.cmo2.customers.service;

import com.cmo2.customers.domain.CustomerProfile;
import com.cmo2.customers.dto.CustomerDtos.ProfileResponse;
import com.cmo2.customers.dto.CustomerDtos.UpdateProfileRequest;
import com.cmo2.customers.repository.CustomerProfileRepository;
import com.cmo2.integrations.core.SyncModels.CustomerFacts;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlMedia;
import com.cmo2.integrations.gohighlevel.GhlPostUnconfirmedException;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.tenancy.TenantGuard;
import com.cmo2.tenancy.domain.Company;
import com.cmo2.tenancy.dto.CompanyDtos.UpdateCompanyRequest;
import com.cmo2.tenancy.repository.CompanyRepository;
import com.cmo2.tenancy.service.CompanyService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/**
 * A customer's profile: the owner's notes on the business plus the details GHL reports about it.
 * Company fields (name, industry, voice, website, timezone) stay in the tenancy module and are
 * changed through {@link CompanyService}.
 */
@Service
public class CustomerProfileService {

    private final CustomerProfileRepository profiles;
    private final CompanyRepository companies;
    private final CompanyService companyService;
    private final AuditService audit;
    private final GhlMedia media;

    /** A logo is small: it goes in every landing page and email. */
    public static final int MAX_LOGO_BYTES = 2 * 1024 * 1024;

    public CustomerProfileService(CustomerProfileRepository profiles, CompanyRepository companies,
                                  CompanyService companyService, AuditService audit, GhlMedia media) {
        this.profiles = profiles;
        this.companies = companies;
        this.companyService = companyService;
        this.audit = audit;
        this.media = media;
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST','ANALYST','VIEWER')")
    public ProfileResponse get(Long companyId) {
        Company company = owned(companyId);
        return toResponse(company, profiles.findByTenantIdAndCompanyId(company.getTenantId(), companyId).orElse(null));
    }

    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public ProfileResponse update(Long companyId, UpdateProfileRequest req) {
        owned(companyId);
        companyService.update(companyId, new UpdateCompanyRequest(req.name(), blankToNull(req.industry()),
                blankToNull(req.brandVoice()), blankToNull(req.website())));
        companyService.setTimezone(companyId, req.timezone());

        Company company = owned(companyId);
        CustomerProfile p = findOrNew(company.getTenantId(), companyId);
        p.setOffer(blankToNull(req.offer()));
        p.setAudience(blankToNull(req.audience()));
        p.setBannedTopics(blankToNull(req.bannedTopics()));
        p.setNotes(blankToNull(req.notes()));
        boolean spanishBefore = p.isSpanishCopies();
        if (req.spanishCopies() != null) p.setSpanishCopies(req.spanishCopies());
        p = profiles.save(p);

        audit.record("CUSTOMER_PROFILE_UPDATED", "Company", String.valueOf(companyId), company.getName());
        if (spanishBefore != p.isSpanishCopies()) {
            audit.record("CUSTOMER_SPANISH_COPIES_" + (p.isSpanishCopies() ? "ON" : "OFF"), "Company",
                    String.valueOf(companyId), company.getName());
        }
        return toResponse(company, p);
    }

    /** Replaces the customer's avatar, which every AI call for them gets. Blank clears it. */
    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public ProfileResponse saveAvatar(Long companyId, String content) {
        Company company = owned(companyId);
        CustomerProfile p = findOrNew(company.getTenantId(), companyId);
        p.setAvatar(blankToNull(content));
        p.setAvatarUpdatedAt(Instant.now());
        p = profiles.save(p);
        audit.record("CUSTOMER_AVATAR_UPDATED", "Company", String.valueOf(companyId), company.getName());
        return toResponse(company, p);
    }

    /** What Avatar OS reads from the profile: the saved avatar, the core offer and the chosen positioning and brand story. */
    public record AvatarOsProfile(String avatar, String offerDetails, String positioning, String brandStory, boolean offerSkipped) {
        public AvatarOsProfile(String avatar, String offerDetails, String positioning, String brandStory) {
            this(avatar, offerDetails, positioning, brandStory, false);
        }
    }

    /** Internal (Avatar OS, also on background threads): the caller names the tenant. All null if there's no profile. */
    @Transactional(readOnly = true)
    public AvatarOsProfile avatarOsProfile(Long tenantId, Long companyId) {
        return profiles.findByTenantIdAndCompanyId(tenantId, companyId)
                .map(p -> new AvatarOsProfile(p.getAvatar(), p.getOfferDetails(), p.getPositioning(), p.getBrandStory(),
                        p.isOfferSkipped() && (p.getOfferDetails() == null || p.getOfferDetails().isBlank())))
                .orElse(new AvatarOsProfile(null, null, null, null));
    }

    /** Stage 1 (Avatar OS): the customer's core offer in full, which every AI call gets. Blank clears it. */
    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public void saveOfferDetails(Long companyId, String text) {
        Company company = owned(companyId);
        CustomerProfile p = findOrNew(company.getTenantId(), companyId);
        p.setOfferDetails(blankToNull(text));
        if (p.getOfferDetails() != null) p.setOfferSkipped(false);
        profiles.save(p);
        audit.record("CUSTOMER_OFFER_UPDATED", "Company", String.valueOf(companyId), company.getName());
    }

    /**
     * Stage 1 (Avatar OS): the owner skips the core offer for now (or takes the skip back). Nothing else changes: AI
     * calls simply have no offer until one is saved, which also clears the skip.
     */
    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public void skipOffer(Long companyId, boolean skipped) {
        Company company = owned(companyId);
        CustomerProfile p = findOrNew(company.getTenantId(), companyId);
        p.setOfferSkipped(skipped);
        profiles.save(p);
        audit.record(skipped ? "CUSTOMER_OFFER_SKIPPED" : "CUSTOMER_OFFER_UNSKIPPED", "Company", String.valueOf(companyId), company.getName());
    }

    /**
     * Stage 1 (Avatar OS): the positioning or brand story chosen with "Use for this customer"; every
     * AI call for the customer gets it. Null leaves that part as it is; blank clears it.
     */
    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public void saveMessaging(Long companyId, String positioning, String brandStory) {
        Company company = owned(companyId);
        CustomerProfile p = findOrNew(company.getTenantId(), companyId);
        if (positioning != null) p.setPositioning(blankToNull(positioning));
        if (brandStory != null) p.setBrandStory(blankToNull(brandStory));
        profiles.save(p);
        audit.record("CUSTOMER_MESSAGING_UPDATED", "Company", String.valueOf(companyId),
                (positioning != null ? "positioning" : "brand story") + " for " + company.getName());
    }

    /**
     * Stage 1 (Innovation): the customer's logo, uploaded to their GHL media and reused in landing
     * pages, emails and blog posts. PNG, JPEG or WebP of at most 2 MB, checked by content.
     */
    @Transactional(noRollbackFor = GhlApiException.class)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public ProfileResponse uploadLogo(Long companyId, MultipartFile file) {
        Company company = owned(companyId);
        if (file == null || file.isEmpty()) throw ApiException.badRequest("Choose an image to upload");
        if (file.getSize() > MAX_LOGO_BYTES) throw ApiException.badRequest("The logo is larger than 2 MB");
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw ApiException.badRequest("Could not read the file");
        }
        String mime = GhlMedia.sniff(bytes);
        if (mime == null || GhlMedia.PDF.equals(mime)) throw ApiException.badRequest("The logo must be a PNG, JPEG or WebP image");
        String name = GhlMedia.fileName(file.getOriginalFilename(), mime, "logo");
        String url;
        try {
            url = media.upload(companyId, name, mime, bytes);
        } catch (GhlPostUnconfirmedException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "GoHighLevel didn't answer: " + e.getMessage());
        } catch (GhlApiException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "GoHighLevel: " + e.getMessage());
        }
        CustomerProfile p = findOrNew(company.getTenantId(), companyId);
        p.setLogoUrl(url);
        p.setLogoName(clip(name, 255));
        p = profiles.save(p);
        audit.record("CUSTOMER_LOGO_UPLOADED", "Company", String.valueOf(companyId), name);
        return toResponse(company, p);
    }

    /** Forgets the logo; the file stays in the customer's GHL media. */
    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public ProfileResponse removeLogo(Long companyId) {
        Company company = owned(companyId);
        CustomerProfile p = findOrNew(company.getTenantId(), companyId);
        p.setLogoUrl(null);
        p.setLogoName(null);
        p = profiles.save(p);
        audit.record("CUSTOMER_LOGO_REMOVED", "Company", String.valueOf(companyId), null);
        return toResponse(company, p);
    }

    /**
     * Internal (sync listener, no principal): stores what GHL just reported about the business.
     * Fields GHL left empty keep their previous value. Runs in its own transaction: it is called
     * after the sync has committed, when the sync's transaction can no longer be joined.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void applyFacts(Long tenantId, Long companyId, CustomerFacts facts) {
        if (companies.findById(companyId).filter(c -> tenantId.equals(c.getTenantId())).isEmpty()) {
            return;
        }
        companyService.applyPlatformDetails(tenantId, companyId, facts.timezone(), facts.website());

        CustomerProfile p = findOrNew(tenantId, companyId);
        p.setGhlBusinessName(keep(p.getGhlBusinessName(), facts.businessName(), 160));
        p.setCity(keep(p.getCity(), facts.city(), 120));
        p.setCountry(keep(p.getCountry(), facts.country(), 80));
        p.setPhone(keep(p.getPhone(), facts.phone(), 40));
        p.setEmail(keep(p.getEmail(), facts.email(), 160));
        if (facts.socialChannels() != null) {
            p.setSocialChannels(clip(String.join(",", facts.socialChannels()), 500));
        }
        p.setFactsSyncedAt(Instant.now());
        profiles.save(p);
    }

    private CustomerProfile findOrNew(Long tenantId, Long companyId) {
        return profiles.findByTenantIdAndCompanyId(tenantId, companyId).orElseGet(() -> {
            CustomerProfile p = new CustomerProfile();
            p.setTenantId(tenantId);
            p.setCompanyId(companyId);
            return p;
        });
    }

    private Company owned(Long companyId) {
        return TenantGuard.owned(companies.findById(companyId))
                .orElseThrow(() -> ApiException.notFound("Company not found"));
    }

    static List<String> channels(CustomerProfile p) {
        if (p == null || p.getSocialChannels() == null || p.getSocialChannels().isBlank()) {
            return List.of();
        }
        return Arrays.stream(p.getSocialChannels().split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private static ProfileResponse toResponse(Company c, CustomerProfile p) {
        return new ProfileResponse(c.getId(), c.getName(), c.getIndustry(), c.getBrandVoice(), c.getWebsite(),
                c.getTimezone(), c.getGhlLocationId(),
                p == null ? null : p.getOffer(),
                p == null ? null : p.getAudience(),
                p == null ? null : p.getBannedTopics(),
                p == null ? null : p.getNotes(),
                p == null ? null : p.getGhlBusinessName(),
                p == null ? null : p.getCity(),
                p == null ? null : p.getCountry(),
                p == null ? null : p.getPhone(),
                p == null ? null : p.getEmail(),
                channels(p),
                p == null ? null : p.getFactsSyncedAt(),
                p == null ? null : p.getAvatar(),
                p == null ? null : p.getAvatarUpdatedAt(),
                p == null ? null : p.getLogoUrl(),
                p == null ? null : p.getLogoName(),
                p == null || p.isSpanishCopies());
    }

    /**
     * Internal (asset generation, including Strange Loop and Content Studio threads): whether this
     * customer's approved drafts get a Spanish copy. True when the customer has no profile yet.
     */
    @Transactional(readOnly = true)
    public boolean spanishCopies(Long tenantId, Long companyId) {
        return profiles.findByTenantIdAndCompanyId(tenantId, companyId).map(CustomerProfile::isSpanishCopies).orElse(true);
    }

    private static String keep(String current, String incoming, int max) {
        return incoming == null || incoming.isBlank() ? current : clip(incoming.trim(), max);
    }

    private static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
