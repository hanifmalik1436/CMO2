package com.cmo2.avatars.service;

import com.cmo2.ai.AiCallScope;
import com.cmo2.ai.AiService;
import com.cmo2.ai.PromptRegistry;
import com.cmo2.avatars.domain.AvatarRun;
import com.cmo2.avatars.domain.AvatarStep;
import com.cmo2.avatars.dto.AvatarDtos;
import com.cmo2.avatars.dto.AvatarDtos.AvatarFields;
import com.cmo2.avatars.dto.AvatarDtos.Competitor;
import com.cmo2.avatars.dto.AvatarDtos.SourceSnapshot;
import com.cmo2.avatars.repository.AvatarRunRepository;
import com.cmo2.customers.service.CustomerIdentityService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.notify.TeamNotifier;
import com.cmo2.shared.security.TenantContext;
import com.cmo2.tenancy.repository.CompanyRepository;
import com.cmo2.studio.service.SourceIntake;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Writes an attempt's missing sections in the background, saving each one as it's done: the lab's
 * progress bar shows exactly that. A failed attempt keeps its finished sections and can continue.
 */
@Component
public class AvatarRunner {

    private static final Logger log = LoggerFactory.getLogger(AvatarRunner.class);
    static final String TRY_AGAIN = "Something went wrong writing this section. Click Continue to try again.";
    static final String INTERRUPTED = "CMO² restarted before this attempt finished. Click Continue to pick it up.";

    private final AvatarRunRepository runs;
    private final AiService ai;
    private final PromptRegistry prompts;
    private final CustomerIdentityService identity;
    private final TaskExecutor executor;
    private final ObjectMapper json;
    private final SourceIntake intake;
    private final TeamNotifier team;
    private final CompanyRepository companies;
    private final Instant processStart = Instant.now();
    /** Longest a generated section may be. */
    public static final int SECTION_MAX = 6_000;
    /** Longest text kept from one competitor's site (its page and up to two pages it links to). */
    public static final int PAGE_MAX = 15_000;
    /** Pages read from one competitor's site: the one linked and up to two about, services, pricing or reviews pages. */
    static final int SITE_PAGES = 3;
    /** Longest text kept from one competitor's reviews page. */
    static final int LINKED_REVIEWS_MAX = 20_000;

    public AvatarRunner(AvatarRunRepository runs, AiService ai, PromptRegistry prompts, CustomerIdentityService identity,
                        @Qualifier("avatarTaskExecutor") TaskExecutor executor, ObjectMapper json, SourceIntake intake,
                        TeamNotifier team, CompanyRepository companies) {
        this.team = team;
        this.companies = companies;
        this.runs = runs;
        this.ai = ai;
        this.prompts = prompts;
        this.identity = identity;
        this.executor = executor;
        this.json = json;
        this.intake = intake;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void failInterrupted() {
        int n = runs.failInterrupted(processStart, INTERRUPTED);
        if (n > 0) log.info("{} Avatar Lab attempts were interrupted by a restart", n);
    }

    /** Internal: the attempt must already be saved as RUNNING. */
    public void submit(Long tenantId, Long runId) {
        try {
            executor.execute(() -> run(tenantId, runId));
        } catch (TaskRejectedException e) {
            find(tenantId, runId).ifPresent(r -> fail(r, "Too many attempts are waiting. Click Continue in a few minutes."));
        }
    }

    void run(Long tenantId, Long runId) {
        TenantContext.set(tenantId, null);
        try {
            AvatarRun run = find(tenantId, runId).orElse(null);
            if (run == null) return;
            try (AiCallScope scope = AiCallScope.forCompany(run.getCompanyId())) {
                // Without the saved avatar, so new research isn't steered by the old.
                String context = identity.identityBlock(tenantId, run.getCompanyId(), null);
                List<SourceSnapshot> sources = run.isMaster()
                        ? json.readValue(run.getSourcesJson(), new TypeReference<List<SourceSnapshot>>() {}) : null;
                run = readPages(run);
                if (!run.has(AvatarStep.AVATAR) && !run.isMaster() && reviewChars(run) < AvatarDtos.MIN_REVIEWS) {
                    throw ApiException.badRequest("Not enough reviews could be read from the reviews pages ("
                            + reviewChars(run) + " characters). Open them, copy the reviews and paste them instead.");
                }
                for (AvatarStep step : AvatarStep.values()) {
                    if (run.has(step)) continue;
                    run.setCurrentStep(step);
                    run = runs.save(run);
                    // The final avatar is always written from this attempt's own steps; a master's are merged first.
                    String text = ai.generate(sources == null || step == AvatarStep.FINAL
                            ? prompts.forAvatarSection(step.name(), context, run.getReviews(),
                                    step == AvatarStep.AVATAR ? pages(run) : Map.of(), before(run, step))
                            : prompts.forMasterSection(step.name(), context, sourceSections(sources, step), before(run, step))).text();
                    if (text == null || text.isBlank()) {
                        throw new IllegalStateException("The AI returned an empty " + step + " section");
                    }
                    run.setSection(step, fit(step, text.strip()));
                    if (step == AvatarStep.FINAL) {
                        run.setFinalStale(false);
                        run.setFieldsJson(null);
                    }
                    run = runs.save(run);
                }
                if (run.getFieldsJson() == null) {
                    run.setFieldsJson(fields(run));
                }
                run.setCurrentStep(null);
                run.setStatus(AvatarRun.READY);
                run = runs.save(run);
                tell(run, "is ready (" + AvatarStep.research().size() + " research steps and the final avatar)");
            } catch (ApiException e) {
                log.warn("Avatar attempt {} failed: {}", runId, e.getMessage());
                fail(run, e.getMessage());
            } catch (Exception e) {
                log.error("Avatar attempt {} failed", runId, e);
                fail(run, TRY_AGAIN);
            }
        } finally {
            TenantContext.clear();
        }
    }

    /**
     * Reads each competitor's site and reviews page once, before the first section, and keeps the text with the
     * attempt; what a reviews page said joins the reviews. A page that can't be read gets a note and is left out; it
     * never stops the attempt by itself.
     */
    private AvatarRun readPages(AvatarRun run) throws Exception {
        if (run.getCompetitorsJson() == null || run.has(AvatarStep.AVATAR)) return run;
        List<Competitor> competitors = json.readValue(run.getCompetitorsJson(), new TypeReference<List<Competitor>>() {});
        List<Competitor> read = new ArrayList<>();
        boolean changed = false;
        for (Competitor c : competitors) {
            if (c.pageToRead()) {
                changed = true;
                try {
                    String text = intake.fromSite(c.link(), c.name(), SITE_PAGES, PAGE_MAX).text();
                    c = text == null || text.isBlank()
                            ? c.withPage(null, "The page had no readable text")
                            : c.withPage(cut(text.strip(), PAGE_MAX), null);
                } catch (ApiException e) {
                    c = c.withPage(null, e.getMessage());
                } catch (Exception e) {
                    log.warn("Avatar attempt {}: couldn't read {}", run.getId(), c.link(), e);
                    c = c.withPage(null, "Couldn't read that page");
                }
            }
            if (c.reviewsToRead()) {
                changed = true;
                try {
                    String text = intake.fromLink(c.reviewsLink(), c.name()).text();
                    c = text == null || text.isBlank()
                            ? c.withLinkedReviews(null, "The reviews page had no readable text")
                            : c.withLinkedReviews(cut(text.strip(), LINKED_REVIEWS_MAX), null);
                } catch (ApiException e) {
                    c = c.withLinkedReviews(null, e.getMessage());
                } catch (Exception e) {
                    log.warn("Avatar attempt {}: couldn't read {}", run.getId(), c.reviewsLink(), e);
                    c = c.withLinkedReviews(null, "Couldn't read that reviews page");
                }
            }
            read.add(c);
        }
        if (!changed) return run;
        run.setCompetitorsJson(json.writeValueAsString(read));
        String reviews = AvatarLabService.reviewsText(read);
        run.setReviews(cut(reviews, AvatarDtos.MAX_REVIEWS));
        return runs.save(run);
    }

    private static int reviewChars(AvatarRun run) {
        return run.getReviews() == null ? 0 : run.getReviews().strip().length();
    }

    /** The fields of the final avatar as JSON, or null when they couldn't be read: the attempt still finishes. */
    private String fields(AvatarRun run) {
        if (!run.has(AvatarStep.FINAL)) return null;
        try {
            AvatarFields f = ai.generateJson(prompts.forAvatarFields(run.section(AvatarStep.FINAL)),
                    PromptRegistry.avatarFieldsSchema(), AvatarFields.class);
            return f == null ? null : json.writeValueAsString(f);
        } catch (Exception e) {
            log.warn("Avatar attempt {}: couldn't read the final avatar's fields: {}", run.getId(), e.getMessage());
            return null;
        }
    }

    /** Tells the agency's team channel (Slack, when connected) that an attempt finished or stopped. Never throws. */
    private void tell(AvatarRun run, String what) {
        try {
            String customer = companies.findById(run.getCompanyId()).filter(c -> run.getTenantId().equals(c.getTenantId()))
                    .map(c -> c.getName()).orElse("a customer");
            team.notify(run.getTenantId(), "Avatar Lab: \"" + run.getTitle() + "\" for " + customer + " " + what + ".");
        } catch (Exception e) {
            log.warn("Avatar attempt {}: couldn't notify the team: {}", run.getId(), e.getMessage());
        }
    }

    /** What each competitor's page says, by name. */
    private Map<String, String> pages(AvatarRun run) throws Exception {
        if (run.getCompetitorsJson() == null) return Map.of();
        Map<String, String> out = new LinkedHashMap<>();
        for (Competitor c : json.readValue(run.getCompetitorsJson(), new TypeReference<List<Competitor>>() {})) {
            if (c.pageText() != null && !c.pageText().isBlank()) {
                out.put(c.name().replaceAll("[\\p{Cntrl}]", " ") + " (" + c.link() + ")", c.pageText());
            }
        }
        return out;
    }

    /**
     * Keeps a section short enough to read and, for the final avatar, to fit the profile's 25,000 characters: one request to shorten it, then a cut at a line break if it is still too long.
     */
    private String fit(AvatarStep step, String text) {
        if (text.length() <= SECTION_MAX) return text;
        String shorter = ai.generate(prompts.forShorterAvatarSection(step.label, text)).text();
        if (shorter != null && !shorter.isBlank() && shorter.strip().length() < text.length()) {
            text = shorter.strip();
        }
        return cut(text, SECTION_MAX);
    }

    /** {@code text} cut to at most {@code max} characters, at the last line break when there is one in the second half. */
    public static String cut(String text, int max) {
        if (text.length() <= max) return text;
        int lineBreak = text.lastIndexOf('\n', max);
        return (lineBreak > max / 2 ? text.substring(0, lineBreak) : text.substring(0, max)).strip();
    }

    /** Each source's version of {@code step}, labelled so the AI can count how many agree. */
    private static Map<String, String> sourceSections(List<SourceSnapshot> sources, AvatarStep step) {
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < sources.size(); i++) {
            String text = sources.get(i).sections().get(step);
            out.put("Source " + (i + 1) + " \"" + sources.get(i).title().replaceAll("[\\p{Cntrl}\"]", " ") + "\"",
                    text == null || text.isBlank() ? "(empty)" : text);
        }
        return out;
    }

    private static Map<String, String> before(AvatarRun run, AvatarStep step) {
        Map<String, String> earlier = new LinkedHashMap<>();
        for (AvatarStep s : AvatarStep.values()) {
            if (s.ordinal() < step.ordinal() && run.has(s)) earlier.put(s.label, run.section(s));
        }
        return earlier;
    }

    private Optional<AvatarRun> find(Long tenantId, Long runId) {
        return runs.findById(runId).filter(r -> tenantId.equals(r.getTenantId()));
    }

    private void fail(AvatarRun run, String note) {
        run.setStatus(AvatarRun.FAILED);
        run.setNote(note == null || note.length() <= 500 ? note : note.substring(0, 500));
        runs.save(run);
        tell(run, "stopped" + (run.getCurrentStep() == null ? "" : " at " + run.getCurrentStep().label.toLowerCase()));
    }
}
