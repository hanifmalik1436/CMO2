package com.cmo2.avatars.service;

import com.cmo2.ai.AiCallScope;
import com.cmo2.ai.AiService;
import com.cmo2.ai.PromptRegistry;
import com.cmo2.assets.domain.AssetType;
import com.cmo2.avatars.domain.AvatarRun;
import com.cmo2.avatars.domain.AvatarStep;
import com.cmo2.avatars.dto.AvatarDtos.CombineRequest;
import com.cmo2.avatars.dto.AvatarDtos.RunDetail;
import com.cmo2.avatars.dto.AvatarDtos.RunSummary;
import com.cmo2.avatars.dto.AvatarDtos.SourceRef;
import com.cmo2.avatars.dto.AvatarDtos.SourceSnapshot;
import com.cmo2.avatars.dto.AvatarDtos.StartRunRequest;
import com.cmo2.avatars.repository.AvatarRunRepository;
import com.cmo2.customers.service.CustomerIdentityService;
import com.cmo2.customers.service.CustomerProfileService;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.tenancy.TenantGuard;
import com.cmo2.tenancy.domain.Company;
import com.cmo2.tenancy.repository.CompanyRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * The Avatar Lab (Strange Loop stage 1, Innovation): reviews in, a customer avatar out, as many
 * attempts as the owner likes. Nothing here reaches the customer's marketing until an attempt is
 * saved to their profile. Methods aren't transactional: each makes one write, and an attempt must be
 * committed before the background runner looks for it.
 */
@Service
public class AvatarLabService {

    static final int MAX_LISTED = 50;
    static final int MAX_PROFILE_TEXT = 25_000;
    /** Everything a master avatar's sources hold together, so each merge fits comfortably in one AI call. */
    static final int MAX_SOURCE_TEXT = 100_000;
    static final String MASTER_TITLE = "Master avatar";

    private final AvatarRunRepository runs;
    private final AvatarRunner runner;
    private final CompanyRepository companies;
    private final CustomerProfileService profiles;
    private final CustomerIdentityService identity;
    private final AiService ai;
    private final PromptRegistry prompts;
    private final AuditService audit;
    private final ObjectMapper json;

    public AvatarLabService(AvatarRunRepository runs, AvatarRunner runner, CompanyRepository companies,
                            CustomerProfileService profiles, CustomerIdentityService identity, AiService ai,
                            PromptRegistry prompts, AuditService audit, ObjectMapper json) {
        this.runs = runs;
        this.runner = runner;
        this.companies = companies;
        this.profiles = profiles;
        this.identity = identity;
        this.ai = ai;
        this.prompts = prompts;
        this.audit = audit;
        this.json = json;
    }

    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST','ANALYST')")
    public List<RunSummary> list(Long companyId) {
        Company company = owned(companyId);
        String saved = profiles.get(companyId).avatar();
        return runs.findByTenantIdAndCompanyIdOrderByIdDesc(company.getTenantId(), companyId, PageRequest.of(0, MAX_LISTED))
                .stream().map(r -> summary(r, saved)).toList();
    }

    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST','ANALYST')")
    public RunDetail get(Long runId) {
        return detail(ownedRun(runId));
    }

    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public RunDetail start(Long companyId, StartRunRequest req) {
        Company company = owned(companyId);
        AvatarRun run = new AvatarRun();
        run.setCompanyId(companyId);
        run.setTitle(req.title().strip());
        run.setReviews(req.reviews().strip());
        return launch(company, run);
    }

    /**
     * A master avatar: each section merges that section of 2 to 5 finished attempts of this customer.
     * It keeps a copy of them, so later edits or deletes don't change it.
     */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public RunDetail combine(Long companyId, CombineRequest req) {
        Company company = owned(companyId);
        List<Long> ids = List.copyOf(new LinkedHashSet<>(req.runIds()));
        if (ids.size() != req.runIds().size()) {
            throw ApiException.badRequest("Choose each attempt only once");
        }
        List<SourceSnapshot> sources = new ArrayList<>();
        int chars = 0;
        for (Long id : ids) {
            AvatarRun source = ownedRun(id);
            if (!source.getCompanyId().equals(companyId)) {
                throw ApiException.badRequest("\"" + source.getTitle() + "\" belongs to another customer");
            }
            if (!AvatarRun.READY.equals(source.getStatus())) {
                throw ApiException.badRequest("\"" + source.getTitle() + "\" isn't finished yet");
            }
            Map<AvatarStep, String> sections = new EnumMap<>(AvatarStep.class);
            for (AvatarStep step : AvatarStep.values()) {
                sections.put(step, source.section(step));
                chars += source.section(step).length();
            }
            sources.add(new SourceSnapshot(source.getId(), source.getTitle(), sections));
        }
        if (chars > MAX_SOURCE_TEXT) {
            throw ApiException.badRequest("Those attempts hold " + String.format("%,d", chars) + " characters together; "
                    + "combine at most " + String.format("%,d", MAX_SOURCE_TEXT) + ". Choose fewer or shorten some sections.");
        }
        AvatarRun run = new AvatarRun();
        run.setCompanyId(companyId);
        run.setTitle(req.title() == null || req.title().isBlank() ? MASTER_TITLE : req.title().strip());
        run.setSourcesJson(write(sources));
        RunDetail started = launch(company, run);
        audit.record("AVATAR_MASTER_STARTED", "AvatarRun", String.valueOf(started.run().id()),
                sources.size() + " attempts for " + company.getName());
        return started;
    }

    /** A new attempt that keeps the sections before {@code from} and writes the rest afresh. */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public RunDetail rerun(Long runId, AvatarStep from) {
        AvatarRun original = settled(runId);
        AvatarRun run = new AvatarRun();
        run.setCompanyId(original.getCompanyId());
        run.setTitle(original.getTitle());
        run.setReviews(original.getReviews());
        run.setSourcesJson(original.getSourcesJson());
        for (AvatarStep step : AvatarStep.values()) {
            if (step.ordinal() < from.ordinal()) run.setSection(step, original.section(step));
        }
        return launch(owned(original.getCompanyId()), run);
    }

    /** Picks a failed attempt up at its first missing section. */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public RunDetail resume(Long runId) {
        AvatarRun run = ownedRun(runId);
        assertNoneRunning(run.getTenantId(), run.getCompanyId());
        if (runs.claimFailed(run.getTenantId(), runId, Instant.now()) == 0) {
            throw ApiException.conflict("Only an attempt that stopped can be continued");
        }
        runner.submit(run.getTenantId(), runId);
        return detail(ownedRun(runId));
    }

    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public RunDetail edit(Long runId, AvatarStep step, String text) {
        AvatarRun run = settled(runId);
        if (!run.has(step)) {
            throw ApiException.badRequest("That section hasn't been written yet");
        }
        run.setSection(step, text.strip());
        return detail(runs.save(run));
    }

    /** One post written as if this attempt were the customer's avatar. Never an asset, so it can't be published. */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public RunDetail samplePost(Long runId) {
        AvatarRun run = complete(runId);
        Company company = owned(run.getCompanyId());
        String post;
        try (AiCallScope scope = AiCallScope.forCompany(company.getId())) {
            post = ai.generate(prompts.forGeneration(AssetType.SOCIAL_MEDIA.name(), "single social media post", company.getName(),
                    identity.identityBlock(company.getTenantId(), company.getId(), run.profileText()),
                    "One short post that speaks to the customer avatar's strongest pain or desire, in words they'd use.")).text();
        }
        runs.saveSamplePost(run.getTenantId(), runId, post);
        return detail(ownedRun(runId));
    }

    /** From now on every AI call for this customer gets this attempt's avatar. */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public RunDetail saveToProfile(Long runId) {
        AvatarRun run = complete(runId);
        String text = run.profileText();
        if (text.length() > MAX_PROFILE_TEXT) {
            throw ApiException.badRequest("This avatar is " + text.length() + " characters; the profile holds "
                    + MAX_PROFILE_TEXT + ". Shorten a section first.");
        }
        profiles.saveAvatar(run.getCompanyId(), text);
        return detail(run);
    }

    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public void delete(Long runId) {
        AvatarRun run = settled(runId);
        runs.delete(run);
        audit.record("AVATAR_RUN_DELETED", "AvatarRun", String.valueOf(runId), run.getTitle());
    }

    // ---- helpers -------------------------------------------------------------------------

    private RunDetail launch(Company company, AvatarRun run) {
        assertNoneRunning(company.getTenantId(), company.getId());
        run.setStatus(AvatarRun.RUNNING);
        run.setStartedAt(Instant.now());
        run = runs.save(run);
        audit.record("AVATAR_RUN_STARTED", "AvatarRun", String.valueOf(run.getId()), company.getName());
        RunDetail started = detail(run);
        runner.submit(company.getTenantId(), run.getId());
        return started;
    }

    private void assertNoneRunning(Long tenantId, Long companyId) {
        if (runs.existsByTenantIdAndCompanyIdAndStatus(tenantId, companyId, AvatarRun.RUNNING)) {
            throw ApiException.conflict("An attempt is already running for this customer; wait for it to finish");
        }
    }

    private AvatarRun complete(Long runId) {
        AvatarRun run = settled(runId);
        if (!AvatarRun.READY.equals(run.getStatus())) {
            throw ApiException.badRequest("Finish all four sections first");
        }
        return run;
    }

    private AvatarRun settled(Long runId) {
        AvatarRun run = ownedRun(runId);
        if (AvatarRun.RUNNING.equals(run.getStatus())) {
            throw ApiException.conflict("This attempt is still being written");
        }
        return run;
    }

    private RunDetail detail(AvatarRun r) {
        Map<AvatarStep, String> sections = new EnumMap<>(AvatarStep.class);
        for (AvatarStep s : AvatarStep.values()) {
            if (r.has(s)) sections.put(s, r.section(s));
        }
        List<SourceRef> sources = sources(r).stream().map(s -> new SourceRef(s.id(), s.title())).toList();
        return new RunDetail(summary(r, profiles.get(r.getCompanyId()).avatar()), r.getCompanyId(), r.getReviews(), sections,
                r.getSamplePost(), r.getNote(), r.getStartedAt(), r.profileText(), sources);
    }

    private RunSummary summary(AvatarRun r, String savedAvatar) {
        return new RunSummary(r.getId(), r.getTitle(), r.getStatus(), r.getCurrentStep(),
                Arrays.stream(AvatarStep.values()).filter(r::has).toList(),
                AvatarRun.READY.equals(r.getStatus()) && r.profileText().equals(savedAvatar), r.getCreatedAt(),
                sources(r).size());
    }

    /** A master avatar's sources; empty for an attempt made from reviews. */
    List<SourceSnapshot> sources(AvatarRun r) {
        if (!r.isMaster()) return List.of();
        try {
            return json.readValue(r.getSourcesJson(), new TypeReference<List<SourceSnapshot>>() {});
        } catch (Exception e) {
            throw new IllegalStateException("Avatar attempt " + r.getId() + " has unreadable sources", e);
        }
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Company owned(Long companyId) {
        return TenantGuard.owned(companies.findById(companyId))
                .orElseThrow(() -> ApiException.notFound("Company not found"));
    }

    private AvatarRun ownedRun(Long runId) {
        return TenantGuard.owned(runs.findById(runId))
                .orElseThrow(() -> ApiException.notFound("Avatar attempt not found"));
    }
}
