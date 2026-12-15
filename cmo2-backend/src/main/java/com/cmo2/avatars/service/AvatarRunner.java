package com.cmo2.avatars.service;

import com.cmo2.ai.AiCallScope;
import com.cmo2.ai.AiService;
import com.cmo2.ai.PromptRegistry;
import com.cmo2.avatars.domain.AvatarRun;
import com.cmo2.avatars.domain.AvatarStep;
import com.cmo2.avatars.dto.AvatarDtos.SourceSnapshot;
import com.cmo2.avatars.repository.AvatarRunRepository;
import com.cmo2.customers.service.CustomerIdentityService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.security.TenantContext;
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
    private final Instant processStart = Instant.now();
    /** Longest a generated section may be. */
    public static final int SECTION_MAX = 6_000;

    public AvatarRunner(AvatarRunRepository runs, AiService ai, PromptRegistry prompts, CustomerIdentityService identity,
                        @Qualifier("avatarTaskExecutor") TaskExecutor executor, ObjectMapper json) {
        this.runs = runs;
        this.ai = ai;
        this.prompts = prompts;
        this.identity = identity;
        this.executor = executor;
        this.json = json;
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
                for (AvatarStep step : AvatarStep.values()) {
                    if (run.has(step)) continue;
                    run.setCurrentStep(step);
                    run = runs.save(run);
                    String text = ai.generate(sources == null
                            ? prompts.forAvatarSection(step.name(), context, run.getReviews(), before(run, step))
                            : prompts.forMasterSection(step.name(), context, sourceSections(sources, step), before(run, step))).text();
                    if (text == null || text.isBlank()) {
                        throw new IllegalStateException("The AI returned an empty " + step + " section");
                    }
                    run.setSection(step, fit(step, text.strip()));
                    run = runs.save(run);
                }
                run.setCurrentStep(null);
                run.setStatus(AvatarRun.READY);
                runs.save(run);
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
     * Keeps a section short enough that all four fit in the profile (4 x {@value #SECTION_MAX} plus headings is under
     * 25,000): one request to shorten it, then a cut at a line break if it is still too long.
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
    }
}
