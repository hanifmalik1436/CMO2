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
import com.cmo2.customers.service.CustomerIdentityService;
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
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * The Phase 4 pipeline: generate (EN) → translate (ES) → versioned, deployable asset. A failed
 * translation keeps the English draft; {@link #translate} makes the Spanish copy later.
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
    private final ObjectMapper objectMapper;
    private static final Logger log = LoggerFactory.getLogger(GenerationService.class);

    public GenerationService(AiService aiService, PromptRegistry prompts, Translator translator,
                             AssetRepository assetRepository, CompanyRepository companyRepository,
                             AuditService audit, ApplicationEventPublisher events,
                             CustomerIdentityService identity, ObjectMapper objectMapper) {
        this.aiService = aiService;
        this.prompts = prompts;
        this.translator = translator;
        this.assetRepository = assetRepository;
        this.companyRepository = companyRepository;
        this.audit = audit;
        this.events = events;
        this.identity = identity;
        this.objectMapper = objectMapper;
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
     * draft from a format agent's prompt, optionally with a Spanish copy. The caller holds the AI
     * scope. The draft waits for approval like any other.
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
        draft.setContentJson(translator.toContentJson(draft.getTitle(), Language.EN, result.text(), result.model()));
        draft = assetRepository.save(draft);
        if (translate) {
            translateOrExplain(draft, result.text());
        }
        // No AssetGeneratedEvent per piece: a batch can make dozens, so it announces itself once.
        return AssetResponse.of(draft);
    }

    private GenerateResponse generateInScope(Long companyId, String typeName, String brief) {
        AssetType type = parseType(typeName);
        Company company = TenantGuard.owned(companyRepository.findById(companyId))
                .orElseThrow(() -> ApiException.notFound("Company not found"));

        AiResult enResult = aiService.generate(
                prompts.forGeneration(type.name(), type.displayName, company.getName(),
                        identity.identityBlock(company.getTenantId(), companyId), brief));

        String title = type.displayName + " — " + company.getName();
        Asset english = new Asset();
        english.setCompanyId(companyId);
        english.setType(type);
        english.setLanguage(Language.EN);
        english.setStatus(AssetStatus.PENDING_APPROVAL);
        english.setTitle(title);
        english.setVersion(1);
        english.setTokensUsed((int) Math.min(Integer.MAX_VALUE, enResult.totalTokens()));
        english.setContentJson(translator.toContentJson(title, Language.EN, enResult.text(), enResult.model()));
        english = assetRepository.save(english);

        Translated es = translateOrExplain(english, enResult.text());

        events.publishEvent(new AssetGeneratedEvent(
                TenantContext.getTenantId(), companyId, english.getId(), type.name()));
        audit.record("ASSET_GENERATED", "Asset", String.valueOf(english.getId()),
                type.displayName + (es.asset() != null ? " (EN+ES)" : " (EN; Spanish failed)") + " for company " + companyId);

        return new GenerateResponse(AssetResponse.of(english),
                es.asset() == null ? null : AssetResponse.of(es.asset()), es.error());
    }

    /** The Spanish copy, or why it couldn't be made. */
    private record Translated(Asset asset, String error) {}

    /**
     * Translates without losing the English draft: an AI failure (provider error, budget) is
     * recorded and returned instead of thrown, so the draft can be translated again later.
     */
    private Translated translateOrExplain(Asset english, String body) {
        try {
            return new Translated(translator.translateToSpanish(english, body), null);
        } catch (ApiException e) {
            log.warn("Spanish translation of asset {} failed: {}", english.getId(), e.getMessage());
            audit.record("ASSET_TRANSLATION_FAILED", "Asset", String.valueOf(english.getId()), e.getMessage());
            return new Translated(null, e.getMessage());
        }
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
        if (english.getStatus() == AssetStatus.REJECTED) {
            throw ApiException.conflict("This draft was rejected");
        }
        boolean hasSpanish = assetRepository.findByParentAssetId(english.getId()).stream()
                .anyMatch(a -> a.getLanguage() == Language.ES);
        if (hasSpanish) {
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
