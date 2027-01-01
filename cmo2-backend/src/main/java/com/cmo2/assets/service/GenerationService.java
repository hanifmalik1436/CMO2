package com.cmo2.assets.service;

import com.cmo2.ai.AiCallScope;
import com.cmo2.ai.AiMessages.AiRequest;
import com.cmo2.ai.AiMessages.AiResult;
import com.cmo2.ai.AiService;
import com.cmo2.ai.PromptRegistry;
import com.cmo2.assets.domain.Asset;
import com.cmo2.assets.domain.AssetStatus;
import com.cmo2.assets.domain.AssetType;
import com.cmo2.assets.domain.Language;
import com.cmo2.assets.dto.AssetDtos.AssetResponse;
import com.cmo2.assets.dto.AssetDtos.GenerateResponse;
import com.cmo2.assets.events.AssetGeneratedEvent;
import com.cmo2.assets.repository.AssetRepository;
import com.cmo2.assets.website.WebsiteContent;
import com.cmo2.customers.service.CustomerIdentityService;
import com.cmo2.customers.service.CustomerProfileService;
import com.cmo2.customers.service.LeadCaptureService;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.security.TenantContext;
import com.cmo2.shared.tenancy.TenantGuard;
import com.cmo2.tenancy.domain.Company;
import com.cmo2.tenancy.repository.CompanyRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * The Phase 4 pipeline: generate (EN) → approve → translate (ES) → versioned, deployable asset.
 * The Spanish copy is written when the English draft is approved ({@link #translateApproved}), so
 * discarded drafts cost no translation and the copy includes the owner's edits; {@link #translate}
 * makes it earlier on request.
 * Every call is budget-checked and metered through {@link AiService}; authorization is
 * enforced here; all reads are tenant-scoped.
 */
@Service
public class GenerationService {

    private final AiService aiService;
    private final PromptRegistry prompts;
    private final Translator translator;
    private final AssetRepository assetRepository;
    private final CompanyRepository companyRepository;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final CustomerIdentityService identity;
    private final CustomerProfileService profiles;
    private final ObjectMapper objectMapper;
    private final LeadCaptureService capture;
    private static final Logger log = LoggerFactory.getLogger(GenerationService.class);

    public GenerationService(AiService aiService, PromptRegistry prompts, Translator translator,
                             AssetRepository assetRepository, CompanyRepository companyRepository,
                             AuditService audit, ApplicationEventPublisher events,
                             CustomerIdentityService identity, CustomerProfileService profiles, ObjectMapper objectMapper,
                             LeadCaptureService capture) {
        this.aiService = aiService;
        this.prompts = prompts;
        this.translator = translator;
        this.assetRepository = assetRepository;
        this.companyRepository = companyRepository;
        this.audit = audit;
        this.events = events;
        this.identity = identity;
        this.profiles = profiles;
        this.objectMapper = objectMapper;
        this.capture = capture;
    }

    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public GenerateResponse generate(Long companyId, String typeName, String brief) {
        try (AiCallScope scope = AiCallScope.forCompany(companyId)) {
            return generateInScope(companyId, typeName, brief);
        }
    }

    /**
     * Internal: a Strange Loop cycle drafting content for its customer. There's no signed-in user on
     * loop threads, so no method security; the cycle's own AI scope (customer, iteration, stage) is
     * kept, and the draft waits for approval like any other.
     */
    @Transactional
    public GenerateResponse generateForCycle(Long companyId, String typeName, String brief) {
        return generateInScope(companyId, typeName, brief);
    }

    /** Where a Content Studio draft came from: its platform and format, batch and idea. */
    /** Where a Content Studio draft came from; {@code suggestedPublishAt} is Smart Schedule's suggestion, or null. */
    public record StudioOrigin(String platform, String contentFormat, Long batchId, Long ideaId, Instant suggestedPublishAt) {
        public StudioOrigin(String platform, String contentFormat, Long batchId, Long ideaId) {
            this(platform, contentFormat, batchId, ideaId, null);
        }
    }

    /**
     * Internal (Content Studio batches run in the background with no signed-in user): writes one
     * draft from a format agent's prompt. With {@code translate}, its Spanish copy is written when it's
     * approved. The caller holds the AI scope. The draft waits for approval like any other.
     */
    @Transactional
    public AssetResponse draftFromPrompt(Long companyId, AssetType type, String title, AiRequest request,
                                         StudioOrigin origin, boolean translate) {
        TenantGuard.owned(companyRepository.findById(companyId))
                .orElseThrow(() -> ApiException.notFound("Company not found"));
        AiResult result = aiService.generate(request);

        Asset draft = new Asset();
        draft.setCompanyId(companyId);
        draft.setType(type);
        draft.setLanguage(Language.EN);
        draft.setStatus(AssetStatus.PENDING_APPROVAL);
        draft.setTitle(title.length() <= 255 ? title : title.substring(0, 255));
        draft.setVersion(1);
        draft.setPlatform(origin.platform());
        draft.setContentFormat(origin.contentFormat());
        draft.setBatchId(origin.batchId());
        draft.setIdeaId(origin.ideaId());
        draft.setSuggestedPublishAt(origin.suggestedPublishAt());
        draft.setTokensUsed((int) Math.min(Integer.MAX_VALUE, result.totalTokens()));
        draft.setContentJson(translator.toContentJson(draft.getTitle(), Language.EN, result.text(), result.model(), translate));
        draft = assetRepository.save(draft);
        // No AssetGeneratedEvent per piece: a batch can make dozens, so it announces itself once.
        return AssetResponse.of(draft);
    }

    /**
     * Stage 1 (Avatar OS hand-off): a draft of {@code type} that builds on {@code extraData} (a lead
     * magnet, the positioning, the brand story). It waits for approval like any other.
     */
    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public GenerateResponse generateWithData(Long companyId, AssetType type, String brief, String extraData) {
        if (type == AssetType.WEBSITE) throw ApiException.badRequest("A website can't be written from Avatar OS");
        try (AiCallScope scope = AiCallScope.forCompany(companyId)) {
            return generateInScope(companyId, type.name(), brief, extraData);
        }
    }

    /**
     * Stage 1 (Avatar OS hand-off): a draft whose text is already written, such as a lead magnet
     * becoming an eBook. No AI call; it waits for approval like any other, and gets a Spanish copy
     * on approval when the customer has those on.
     */
    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public AssetResponse draftFromText(Long companyId, AssetType type, String title, String body) {
        Company company = TenantGuard.owned(companyRepository.findById(companyId))
                .orElseThrow(() -> ApiException.notFound("Company not found"));
        String t = title == null || title.isBlank() ? type.displayName + " — " + company.getName() : title.strip();
        Asset draft = new Asset();
        draft.setCompanyId(companyId);
        draft.setType(type);
        draft.setLanguage(Language.EN);
        draft.setStatus(AssetStatus.PENDING_APPROVAL);
        draft.setTitle(t.length() <= 255 ? t : t.substring(0, 255));
        draft.setVersion(1);
        draft.setTokensUsed(0);
        boolean spanish = profiles.spanishCopies(company.getTenantId(), companyId);
        draft.setContentJson(translator.toContentJson(draft.getTitle(), Language.EN, body, "avatar-os", spanish));
        draft = assetRepository.save(draft);
        events.publishEvent(new AssetGeneratedEvent(TenantContext.getTenantId(), companyId, draft.getId(), type.name()));
        audit.record("ASSET_GENERATED", "Asset", String.valueOf(draft.getId()),
                type.displayName + " from Avatar OS for company " + companyId);
        return AssetResponse.of(draft);
    }

    private GenerateResponse generateInScope(Long companyId, String typeName, String brief) {
        return generateInScope(companyId, typeName, brief, null);
    }

    private GenerateResponse generateInScope(Long companyId, String typeName, String brief, String extraData) {
        AssetType type = parseType(typeName);
        Company company = TenantGuard.owned(companyRepository.findById(companyId))
                .orElseThrow(() -> ApiException.notFound("Company not found"));
        if (type == AssetType.WEBSITE) return generateWebsite(company, brief);

        AiResult enResult = aiService.generate(
                prompts.forGeneration(type.name(), type.displayName, company.getName(),
                        identity.identityBlock(company.getTenantId(), companyId), brief,
                        type == AssetType.SMS_CAMPAIGN && capture.hasLink(company.getTenantId(), companyId), extraData));

        String title = type.displayName + " — " + company.getName();
        Asset english = new Asset();
        english.setCompanyId(companyId);
        english.setType(type);
        english.setLanguage(Language.EN);
        english.setStatus(AssetStatus.PENDING_APPROVAL);
        english.setTitle(title);
        english.setVersion(1);
        english.setTokensUsed((int) Math.min(Integer.MAX_VALUE, enResult.totalTokens()));
        boolean spanish = profiles.spanishCopies(company.getTenantId(), companyId);
        english.setContentJson(translator.toContentJson(title, Language.EN, enResult.text(), enResult.model(), spanish));
        english = assetRepository.save(english);

        events.publishEvent(new AssetGeneratedEvent(
                TenantContext.getTenantId(), companyId, english.getId(), type.name()));
        audit.record("ASSET_GENERATED", "Asset", String.valueOf(english.getId()),
                type.displayName + (spanish ? " (EN; Spanish when approved)" : " (EN only)") + " for company " + companyId);

        return new GenerateResponse(AssetResponse.of(english), null, null);
    }

    /**
     * A website: one AI call per page (each metered and budget-checked, sharing a cached prefix),
     * then CMO²'s own Thank you and Privacy Policy pages, saved as one draft. If a page fails,
     * nothing is saved and the error names the page. Websites get no Spanish copy.
     */
    private GenerateResponse generateWebsite(Company company, String brief) {
        Long companyId = company.getId();
        String identityBlock = identity.identityBlock(company.getTenantId(), companyId);
        StringBuilder body = new StringBuilder();
        long tokens = 0;
        String model = null;
        for (PromptRegistry.WebsitePage page : PromptRegistry.WEBSITE_PAGES) {
            AiResult r;
            try {
                r = aiService.generate(prompts.forWebsitePage(page, company.getName(), identityBlock, brief));
            } catch (ApiException e) {
                throw new ApiException(e.getStatus(), "Writing the " + page.title() + " page failed, so no website was saved: "
                        + e.getMessage());
            }
            tokens += r.totalTokens();
            model = r.model();
            body.append(WebsiteContent.marker(page.title(), page.path())).append('\n').append(r.text().strip()).append("\n\n");
        }
        body.append(WebsiteContent.fixedPages(company.getName()));

        String title = AssetType.WEBSITE.displayName + " — " + company.getName();
        Asset site = new Asset();
        site.setCompanyId(companyId);
        site.setType(AssetType.WEBSITE);
        site.setLanguage(Language.EN);
        site.setStatus(AssetStatus.PENDING_APPROVAL);
        site.setTitle(title);
        site.setVersion(1);
        site.setTokensUsed((int) Math.min(Integer.MAX_VALUE, tokens));
        site.setContentJson(translator.toContentJson(title, Language.EN, body.toString(), model, false));
        site = assetRepository.save(site);

        events.publishEvent(new AssetGeneratedEvent(TenantContext.getTenantId(), companyId, site.getId(), AssetType.WEBSITE.name()));
        audit.record("ASSET_GENERATED", "Asset", String.valueOf(site.getId()),
                "Website (" + (PromptRegistry.WEBSITE_PAGES.size() + 2) + " pages, EN only) for company " + companyId);
        return new GenerateResponse(AssetResponse.of(site), null, null);
    }

    /**
     * Internal (runs after an approval, on a background thread with the tenant bound): writes the
     * Spanish copy of an approved English draft that asked for one, from its approved text. Does
     * nothing when the draft didn't ask, the customer's Spanish copies are now off, the draft isn't
     * approved, or it already has a Spanish copy. A failure
     * (provider error, budget) is logged and audited; the copy can still be made with {@link #translate}.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApiException.class)
    public void translateApproved(Long tenantId, Long assetId) {
        Asset english = assetRepository.findById(assetId).filter(a -> tenantId.equals(a.getTenantId())).orElse(null);
        if (english == null || !wantsSpanishOnApproval(english) || english.getStatus() != AssetStatus.APPROVED
                || hasSpanish(english) || !profiles.spanishCopies(tenantId, english.getCompanyId())) {
            return;
        }
        try (AiCallScope scope = AiCallScope.forCompany(english.getCompanyId())) {
            Asset spanish = translator.translateToSpanish(english, ApprovalService.body(english, objectMapper));
            audit.record("ASSET_TRANSLATED", "Asset", String.valueOf(english.getId()),
                    "Spanish copy " + spanish.getId() + " written on approval");
        } catch (ApiException e) {
            log.warn("Spanish translation of approved asset {} failed: {}", assetId, e.getMessage());
            audit.record("ASSET_TRANSLATION_FAILED", "Asset", String.valueOf(assetId), e.getMessage());
        }
    }

    /** True for an English original whose Spanish copy is written when it's approved. */
    boolean wantsSpanishOnApproval(Asset asset) {
        if (asset.getLanguage() != Language.EN || asset.getParentAssetId() != null || asset.getContentJson() == null) {
            return false;
        }
        try {
            return objectMapper.readTree(asset.getContentJson()).path(Translator.SPANISH_ON_APPROVAL).asBoolean(false);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean hasSpanish(Asset english) {
        return assetRepository.findByParentAssetId(english.getId()).stream().anyMatch(a -> a.getLanguage() == Language.ES);
    }

    /**
     * Makes the Spanish copy of an English draft that has none (e.g. its translation failed). The copy
     * waits for its own approval. 409 when a Spanish copy already exists or the asset isn't an
     * English original.
     */
    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public AssetResponse translate(Long assetId) {
        Asset english = TenantGuard.owned(assetRepository.findById(assetId))
                .orElseThrow(() -> ApiException.notFound("Asset not found"));
        if (english.getLanguage() != Language.EN || english.getParentAssetId() != null) {
            throw ApiException.conflict("Only an English original can be translated");
        }
        if (english.getType() == AssetType.WEBSITE) {
            throw ApiException.conflict("Websites aren't translated yet");
        }
        if (english.getStatus() == AssetStatus.REJECTED) {
            throw ApiException.conflict("This draft was rejected");
        }
        if (hasSpanish(english)) {
            throw ApiException.conflict("This draft already has a Spanish copy");
        }
        try (AiCallScope scope = AiCallScope.forCompany(english.getCompanyId())) {
            Asset spanish = translator.translateToSpanish(english, ApprovalService.body(english, objectMapper));
            audit.record("ASSET_TRANSLATED", "Asset", String.valueOf(english.getId()), "Spanish copy " + spanish.getId());
            return AssetResponse.of(spanish);
        }
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST','ANALYST','VIEWER')")
    public List<AssetResponse> list(Long companyId) {
        return assetRepository.findByCompanyIdOrderByCreatedAtDesc(companyId).stream()
                .map(AssetResponse::of)
                .toList();
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST','ANALYST','VIEWER')")
    public AssetResponse get(Long assetId) {
        return AssetResponse.of(TenantGuard.owned(assetRepository.findById(assetId))
                .orElseThrow(() -> ApiException.notFound("Asset not found")));
    }

    private AssetType parseType(String raw) {
        try {
            return AssetType.valueOf(raw.trim().toUpperCase());
        } catch (Exception e) {
            throw ApiException.badRequest("Unknown asset type: " + raw);
        }
    }
}
