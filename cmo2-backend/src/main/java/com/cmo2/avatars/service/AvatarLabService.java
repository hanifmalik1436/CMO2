package com.cmo2.avatars.service;

import com.cmo2.ai.AiCallScope;
import com.cmo2.ai.AiService;
import com.cmo2.ai.PromptRegistry;
import com.cmo2.assets.domain.AssetType;
import com.cmo2.avatars.domain.AvatarRun;
import com.cmo2.avatars.domain.AvatarStep;
import com.cmo2.avatars.dto.AvatarDtos;
import com.cmo2.avatars.dto.AvatarDtos.CombineRequest;
import com.cmo2.avatars.dto.AvatarDtos.Competitor;
import com.cmo2.avatars.dto.AvatarDtos.CompetitorInput;
import com.cmo2.avatars.dto.AvatarDtos.CompetitorView;
import com.cmo2.avatars.dto.AvatarDtos.RunDetail;
import com.cmo2.avatars.dto.AvatarDtos.RunSummary;
import com.cmo2.avatars.dto.AvatarDtos.SourceRef;
import com.cmo2.avatars.dto.AvatarDtos.SourceSnapshot;
import com.cmo2.avatars.dto.AvatarDtos.StartRunRequest;
import com.cmo2.avatars.repository.AvatarRunRepository;
import com.cmo2.customers.service.CustomerIdentityService;
import com.cmo2.customers.service.CustomerProfileService;
import com.cmo2.docs.service.NotionAvatarExport;
import com.cmo2.avatars.dto.AvatarDtos.AvatarFields;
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
import java.util.Locale;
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
    private final NotionAvatarExport notion;

    public AvatarLabService(AvatarRunRepository runs, AvatarRunner runner, CompanyRepository companies,
                            CustomerProfileService profiles, CustomerIdentityService identity, AiService ai,
                            PromptRegistry prompts, AuditService audit, ObjectMapper json, NotionAvatarExport notion) {
        this.notion = notion;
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
        List<AvatarRun> all = runs.findByTenantIdAndCompanyIdOrderByIdDesc(company.getTenantId(), companyId, PageRequest.of(0, MAX_LISTED));
        adoptLegacyPrimary(company.getTenantId(), companyId, all, saved);
        return all.stream().map(r -> summary(r, saved)).toList();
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
        List<Competitor> competitors = competitors(req);
        run.setReviews(reviewsText(competitors));
        if (competitors.stream().anyMatch(c -> c.name() != null)) run.setCompetitorsJson(write(competitors));
        return launch(company, run);
    }

    /**
     * The request's competitors, checked; the older single {@code reviews} block becomes one unnamed entry. With a
     * reviews page to read, the length of the reviews is checked once it has been read (see {@link AvatarRunner}).
     */
    private static List<Competitor> competitors(StartRunRequest req) {
        List<Competitor> out = new ArrayList<>();
        if (req.competitors() != null) {
            for (CompetitorInput c : req.competitors()) {
                String link = blankToNull(c.link());
                String reviews = blankToNull(c.reviews());
                String reviewsLink = blankToNull(c.reviewsLink());
                String name = c.name().strip().replaceAll("\\s+", " ");
                if (link == null && reviews == null && reviewsLink == null) {
                    throw ApiException.badRequest("Add reviews, a reviews page or a web page for " + name);
                }
                if (reviewsLink != null && isGoogle(reviewsLink)) {
                    throw ApiException.badRequest("Google reviews can't be read automatically: open them, copy the reviews of "
                            + name + " and paste them instead");
                }
                out.add(new Competitor(name, link, reviews, null, null, reviewsLink, null, null));
            }
        }
        if (req.reviews() != null && !req.reviews().isBlank()) out.add(new Competitor(null, null, req.reviews().strip(), null, null));
        if (out.isEmpty()) throw ApiException.badRequest("Add at least one competitor with their reviews");
        if (out.size() > AvatarDtos.MAX_COMPETITORS) throw ApiException.badRequest("Add at most " + AvatarDtos.MAX_COMPETITORS + " competitors");
        int chars = reviewsText(out).length();
        if (chars < AvatarDtos.MIN_REVIEWS && out.stream().noneMatch(c -> c.reviewsLink() != null)) {
            throw ApiException.badRequest("Paste at least " + AvatarDtos.MIN_REVIEWS + " characters of reviews in all, or add a reviews page");
        }
        if (chars > AvatarDtos.MAX_REVIEWS) {
            throw ApiException.badRequest("The reviews come to " + String.format("%,d", chars) + " characters; use at most "
                    + String.format("%,d", AvatarDtos.MAX_REVIEWS));
        }
        return out;
    }

    /** Google Maps and Search pages load their reviews with JavaScript, so nothing readable comes back. */
    static boolean isGoogle(String url) {
        try {
            String host = java.net.URI.create(url.strip()).getHost();
            if (host == null) return false;
            host = host.toLowerCase(Locale.ROOT);
            return host.equals("g.page") || host.equals("goo.gl") || host.equals("maps.app.goo.gl")
                    || host.matches("(.+\\.)?google\\.[a-z.]+");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** All reviews as one text, each competitor's under its own label so the AI can tell them apart. */
    static String reviewsText(List<Competitor> competitors) {
        StringBuilder b = new StringBuilder();
        for (Competitor c : competitors) {
            if (c.reviews() != null) {
                if (!b.isEmpty()) b.append("\n\n");
                if (c.name() != null) b.append("Reviews of ").append(c.name()).append(":\n");
                b.append(c.reviews());
            }
            if (c.linkedReviews() != null && !c.linkedReviews().isBlank()) {
                if (!b.isEmpty()) b.append("\n\n");
                b.append("Reviews of ").append(c.name()).append(" (from ").append(c.reviewsLink().replaceAll("\\s", ""))
                        .append("):\n").append(c.linkedReviews());
            }
        }
        return b.toString();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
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
            for (AvatarStep step : AvatarStep.research()) {
                String text = source.section(step);
                sections.put(step, text);
                chars += text == null ? 0 : text.length();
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
        run.setCompetitorsJson(original.getCompetitorsJson());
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
        if (step != AvatarStep.FINAL && run.has(AvatarStep.FINAL)) run.setFinalStale(true);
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

    /** The older "save to profile": saves this avatar as the primary one. */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public RunDetail saveToProfile(Long runId) {
        return save(runId, true);
    }

    /**
     * Keeps this avatar among the customer's saved avatars, which Avatar OS steps can build on. It becomes the primary
     * one (the one in the profile, which every AI call gets) when {@code primary} is asked for or there is none yet.
     */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public RunDetail save(Long runId, boolean primary) {
        AvatarRun run = complete(runId);
        boolean hasPrimary = runs.findByTenantIdAndCompanyIdAndPrimaryTrue(run.getTenantId(), run.getCompanyId()).stream()
                .anyMatch(r -> !r.getId().equals(runId));
        if (primary || !hasPrimary) return makePrimary(run);
        run.setSaved(true);
        run = runs.save(run);
        audit.record("AVATAR_SAVED", "AvatarRun", String.valueOf(runId), run.getTitle());
        return detail(run);
    }

    /** Makes this the primary avatar: the profile gets its text, and every AI call for the customer with it. */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public RunDetail makePrimary(Long runId) {
        return makePrimary(complete(runId));
    }

    private RunDetail makePrimary(AvatarRun run) {
        String text = run.profileText();
        if (text.length() > MAX_PROFILE_TEXT) {
            throw ApiException.badRequest("This avatar is " + text.length() + " characters; the profile holds "
                    + MAX_PROFILE_TEXT + ". Shorten a section first.");
        }
        for (AvatarRun other : runs.findByTenantIdAndCompanyIdAndPrimaryTrue(run.getTenantId(), run.getCompanyId())) {
            if (other.getId().equals(run.getId())) continue;
            other.setPrimary(false);
            runs.save(other);
        }
        run.setSaved(true);
        run.setPrimary(true);
        run = runs.save(run);
        profiles.saveAvatar(run.getCompanyId(), text);
        audit.record("AVATAR_MADE_PRIMARY", "AvatarRun", String.valueOf(run.getId()), run.getTitle());
        return detail(run);
    }

    /** Takes an avatar off the saved list. The primary one stays until another is made primary. */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public RunDetail unsave(Long runId) {
        AvatarRun run = settled(runId);
        if (run.isPrimary()) {
            throw ApiException.badRequest("This is the primary avatar; make another one primary first");
        }
        run.setSaved(false);
        run = runs.save(run);
        audit.record("AVATAR_UNSAVED", "AvatarRun", String.valueOf(runId), run.getTitle());
        return detail(run);
    }

    /**
     * Writes the final avatar (and its fields) again from the 13 steps as they are now, in the same attempt, after
     * the owner edited some of them. A primary avatar's profile changes only when the owner updates it.
     */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public RunDetail rewriteFinal(Long runId) {
        AvatarRun run = complete(runId);
        assertNoneRunning(run.getTenantId(), run.getCompanyId());
        run.setSection(AvatarStep.FINAL, null);
        run.setFieldsJson(null);
        run.setStatus(AvatarRun.RUNNING);
        run.setNote(null);
        run.setCurrentStep(null);
        run.setStartedAt(Instant.now());
        run = runs.save(run);
        audit.record("AVATAR_FINAL_REWRITTEN", "AvatarRun", String.valueOf(runId), run.getTitle());
        RunDetail started = detail(run);
        runner.submit(run.getTenantId(), runId);
        return started;
    }

    /**
     * Puts the avatar in the owner's Notion under the customer's page: the fields and the final avatar, then one
     * sub-page per research step.
     */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public RunDetail toNotion(Long runId) {
        AvatarRun run = complete(runId);
        AvatarFields fields = fields(run);
        String name = fields != null && fields.name() != null && !fields.name().isBlank() ? fields.name() : run.getTitle();
        StringBuilder body = new StringBuilder();
        if (fields != null) {
            line(body, "Core desire", fields.coreDesire());
            line(body, "Niches", fields.niches() == null ? null : String.join(", ", fields.niches()));
            line(body, "Age", fields.ageRange());
            line(body, "Gender", fields.gender());
            line(body, "Location", fields.location());
            line(body, "Income", fields.income());
            line(body, "Company revenue", fields.companyRevenue());
            line(body, "Niche size", fields.nicheSize());
            line(body, "Personality types", fields.personalityTypes() == null ? null : String.join(", ", fields.personalityTypes()));
            if (fields.oneLiner() != null && !fields.oneLiner().isBlank()) body.append('\n').append(fields.oneLiner().strip()).append('\n');
            body.append('\n');
        }
        body.append(run.profileText());
        List<NotionAvatarExport.Section> sections = new ArrayList<>();
        List<AvatarStep> research = AvatarStep.research();
        for (int i = 0; i < research.size(); i++) {
            AvatarStep step = research.get(i);
            if (run.has(step)) sections.add(new NotionAvatarExport.Section((i + 1) + " · " + step.label, run.section(step)));
        }
        String url = notion.export(run.getTenantId(), run.getCompanyId(), "Avatar · " + oneLine(name), body.toString(), sections);
        run.setNotionUrl(url == null || url.length() <= 512 ? url : null);
        run = runs.save(run);
        audit.record("AVATAR_SENT_TO_NOTION", "AvatarRun", String.valueOf(runId), run.getTitle());
        return detail(run);
    }

    private static void line(StringBuilder b, String label, String value) {
        if (value != null && !value.isBlank()) b.append("- **").append(label).append(":** ").append(oneLine(value)).append('\n');
    }

    private static String oneLine(String s) {
        return s.replaceAll("[\\p{Cntrl}]", " ").replaceAll("\\s+", " ").strip();
    }

    /**
     * Attempts saved before there were several saved avatars: the one whose text the profile holds becomes the saved,
     * primary one, once.
     */
    private void adoptLegacyPrimary(Long tenantId, Long companyId, List<AvatarRun> all, String savedAvatar) {
        if (savedAvatar == null || savedAvatar.isBlank() || all.stream().anyMatch(AvatarRun::isPrimary)) return;
        if (!runs.findByTenantIdAndCompanyIdAndPrimaryTrue(tenantId, companyId).isEmpty()) return;
        all.stream().filter(r -> AvatarRun.READY.equals(r.getStatus()) && r.profileText().equals(savedAvatar)).findFirst()
                .ifPresent(r -> {
                    r.setSaved(true);
                    r.setPrimary(true);
                    runs.save(r);
                });
    }

    /** The fields read from the final avatar; null until read. */
    public AvatarFields fields(AvatarRun r) {
        if (r.getFieldsJson() == null || r.getFieldsJson().isBlank()) return null;
        try {
            return json.readValue(r.getFieldsJson(), AvatarFields.class);
        } catch (Exception e) {
            return null;
        }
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
            throw ApiException.badRequest("Finish all the sections first");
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
                r.getSamplePost(), r.getNote(), r.getStartedAt(), r.profileText(), sources,
                competitors(r).stream().filter(c -> c.name() != null).map(CompetitorView::of).toList(), fields(r), r.getNotionUrl());
    }

    private RunSummary summary(AvatarRun r, String savedAvatar) {
        return new RunSummary(r.getId(), r.getTitle(), r.getStatus(), r.getCurrentStep(),
                Arrays.stream(AvatarStep.values()).filter(r::has).toList(),
                AvatarRun.READY.equals(r.getStatus()) && r.profileText().equals(savedAvatar), r.getCreatedAt(),
                sources(r).size(), r.isSaved(), r.isPrimary(), name(r), r.isFinalStale() && r.has(AvatarStep.FINAL));
    }

    private String name(AvatarRun r) {
        AvatarFields f = fields(r);
        return f == null || f.name() == null || f.name().isBlank() ? null : f.name().strip();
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

    /** The competitors an attempt was started from; empty for older attempts and master avatars. */
    public List<Competitor> competitors(AvatarRun r) {
        if (r.getCompetitorsJson() == null) return List.of();
        try {
            return json.readValue(r.getCompetitorsJson(), new TypeReference<List<Competitor>>() {});
        } catch (Exception e) {
            throw new IllegalStateException("Avatar attempt " + r.getId() + " has unreadable competitors", e);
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
