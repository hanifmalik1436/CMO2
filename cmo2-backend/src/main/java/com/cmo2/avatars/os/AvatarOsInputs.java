package com.cmo2.avatars.os;

import com.cmo2.avatars.domain.AvatarRun;
import com.cmo2.avatars.domain.AvatarStep;
import com.cmo2.avatars.dto.AvatarDtos.Competitor;
import com.cmo2.avatars.repository.AvatarRunRepository;
import com.cmo2.avatars.service.AvatarRunner;
import com.cmo2.customers.service.CustomerIdentityService;
import com.cmo2.customers.service.CustomerProfileService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The DATA an Avatar OS step reads: the chosen (or newest finished) results of the steps it builds on,
 * then what the owner gave for this run. The saved avatar, the core offer and the chosen messaging are
 * in the identity block already, so they aren't repeated here. The avatar attempt's market language and
 * competitors aren't in the profile, so they come from the attempt itself (see {@link #avatarRun}).
 */
@Component
public class AvatarOsInputs {

    /** Longest earlier result a step reads in full. */
    static final int MAX_EARLIER = 12_000;
    /** Longest market language (the nine market-tool steps together) a step reads. */
    static final int MAX_LANGUAGE = 20_000;
    /** Longest text kept from one web page. */
    public static final int MAX_PAGE = 15_000;
    /** How much of one avatar competitor's page and reviews positioning reads. */
    static final int MAX_COMPETITOR_PAGE = 6_000;
    static final int MAX_COMPETITOR_REVIEWS = 4_000;
    private static final int RUNS_SEARCHED = 50;

    /** A web page the owner linked, as read when the run started. */
    public record Page(String url, String title, String text, String note) {}

    /**
     * What the owner gave for a run, stored with it so a retry reads the same material.
     *
     * @param notes  the owner's notes or focus (any step)
     * @param idea   a lead magnet idea of their own, when none is picked from a list
     * @param source pasted material: lead magnet source, Story Time's rough story, or reviews of referral partners
     * @param pages  linked pages: competitors, lead magnet sources, or referral partners
     * @param item   the lead magnet idea or story picked from an earlier run's list
     */
    public record Given(String notes, String idea, String source, List<Page> pages, Map<String, Object> item, Long fromWorkId) {
        public Given {
            pages = pages == null ? List.of() : List.copyOf(pages);
        }
    }

    private final AvatarOsWorkRepository works;
    private final AvatarRunRepository avatarRuns;
    private final CustomerProfileService profiles;
    private final CustomerIdentityService identity;
    private final ObjectMapper json;

    public AvatarOsInputs(AvatarOsWorkRepository works, AvatarRunRepository avatarRuns, CustomerProfileService profiles,
                          CustomerIdentityService identity, ObjectMapper json) {
        this.identity = identity;
        this.works = works;
        this.avatarRuns = avatarRuns;
        this.profiles = profiles;
        this.json = json;
    }

    /**
     * Internal: the avatar attempt the steps build on by default: the primary one, else the one whose text the profile
     * holds, else the newest finished one.
     */
    public Optional<AvatarRun> avatarRun(Long tenantId, Long companyId) {
        Optional<AvatarRun> primary = avatarRuns.findByTenantIdAndCompanyIdAndPrimaryTrue(tenantId, companyId).stream()
                .filter(r -> AvatarRun.READY.equals(r.getStatus())).findFirst();
        if (primary.isPresent()) return primary;
        List<AvatarRun> ready = avatarRuns.findByTenantIdAndCompanyIdOrderByIdDesc(tenantId, companyId, PageRequest.of(0, RUNS_SEARCHED))
                .stream().filter(r -> AvatarRun.READY.equals(r.getStatus())).toList();
        String saved = profiles.avatarOsProfile(tenantId, companyId).avatar();
        return ready.stream().filter(r -> saved != null && r.profileText().equals(saved)).findFirst()
                .or(() -> ready.stream().findFirst());
    }

    /** Internal: the avatar attempt a run builds on: the saved one the owner chose for it, else the default. */
    public Optional<AvatarRun> avatarRun(AvatarOsWork work) {
        if (work.getAvatarRunId() != null) {
            Optional<AvatarRun> chosen = savedAvatar(work.getTenantId(), work.getCompanyId(), work.getAvatarRunId());
            if (chosen.isPresent()) return chosen;
        }
        return avatarRun(work.getTenantId(), work.getCompanyId());
    }

    /** Internal: one of the customer's saved, finished avatars. */
    public Optional<AvatarRun> savedAvatar(Long tenantId, Long companyId, Long runId) {
        return avatarRuns.findById(runId).filter(r -> tenantId.equals(r.getTenantId()) && companyId.equals(r.getCompanyId())
                && r.isSaved() && AvatarRun.READY.equals(r.getStatus()));
    }

    /** Internal: the customer's saved avatars, newest first. */
    public List<AvatarRun> savedAvatars(Long tenantId, Long companyId) {
        return avatarRuns.findByTenantIdAndCompanyIdAndSavedTrueOrderByIdDesc(tenantId, companyId).stream()
                .filter(r -> AvatarRun.READY.equals(r.getStatus())).toList();
    }

    /**
     * Internal: the identity block for a run. Built on a saved avatar other than the primary one, it carries that
     * avatar in place of the profile's, so the prompt and the identity describe the same people.
     */
    public String identityBlock(AvatarOsWork work) {
        if (work.getAvatarRunId() != null) {
            Optional<AvatarRun> chosen = savedAvatar(work.getTenantId(), work.getCompanyId(), work.getAvatarRunId());
            if (chosen.isPresent() && !chosen.get().isPrimary()) {
                return identity.identityBlock(work.getTenantId(), work.getCompanyId(), chosen.get().profileText());
            }
        }
        return identity.identityBlock(work.getTenantId(), work.getCompanyId());
    }

    /** The competitors an avatar attempt was started from, with what their pages said. */
    public List<Competitor> competitors(AvatarRun run) {
        if (run.getCompetitorsJson() == null) return List.of();
        try {
            return json.readValue(run.getCompetitorsJson(), new TypeReference<List<Competitor>>() {}).stream()
                    .filter(c -> c.name() != null).toList();
        } catch (Exception e) {
            throw new IllegalStateException("Avatar attempt " + run.getId() + " has unreadable competitors", e);
        }
    }

    /** The result later steps read: the one marked in use, else the newest finished one. */
    public Optional<AvatarOsWork> chosen(Long tenantId, Long companyId, AvatarOsStep step) {
        List<AvatarOsWork> all = works.findByTenantIdAndCompanyIdAndStepOrderByIdDesc(tenantId, companyId, step);
        Optional<AvatarOsWork> inUse = all.stream().filter(AvatarOsWork::isInUse).findFirst();
        if (inUse.isPresent()) return inUse;
        return all.stream().filter(w -> AvatarOsWork.READY.equals(w.getStatus()) && !AvatarOsOutput.parse(w.getOutputJson()).isEmpty())
                .findFirst();
    }

    /** Earlier results first (they change least, so they're cached), then this run's material. */
    public Map<String, String> data(AvatarOsWork work) {
        Map<String, String> data = new LinkedHashMap<>();
        Optional<AvatarRun> avatar = avatarRun(work);
        if (work.getStep().readsLanguage()) {
            avatar.map(AvatarRun::marketLanguage).filter(t -> !t.isEmpty())
                    .ifPresent(t -> data.put("market language (from the customer avatar)", AvatarRunner.cut(t, MAX_LANGUAGE)));
        }
        if (work.getStep() == AvatarOsStep.POSITIONING) {
            avatar.ifPresent(r -> competitors(r).forEach(c -> data.put(
                    "competitor from the customer avatar: " + c.name().replaceAll("[\\p{Cntrl}]", " "), competitorText(c))));
        }
        for (AvatarOsStep earlier : work.getStep().reads()) {
            chosen(work.getTenantId(), work.getCompanyId(), earlier).ifPresent(w -> data.put(
                    earlier.label.toLowerCase() + (w.isInUse() ? " (chosen by the owner)" : " (newest, not yet chosen)"),
                    AvatarRunner.cut(AvatarOsOutput.parse(w.getOutputJson()).fullText(), MAX_EARLIER)));
        }
        Given given = given(work);
        switch (work.getStep()) {
            case POSITIONING -> pages(data, "competitor page", given);
            case LEAD_MAGNET -> {
                data.put("the chosen idea", given.item() != null ? AvatarOsOutput.itemText(given.item()) : given.idea());
                data.put("source material (the owner's own knowledge)", given.source());
                pages(data, "source page", given);
            }
            case STORY_TIME -> data.put("the rough story", given.item() != null
                    ? storyText(given.item()) + (blank(given.source()) ? "" : "\n\nMore detail from the owner:\n" + given.source())
                    : given.source());
            case REFERRAL_PARTNERS -> {
                pages(data, "partner page", given);
                data.put("reviews of these businesses", given.source());
            }
            default -> { }
        }
        return data;
    }

    /** The owner's notes for the task itself. */
    public String notes(AvatarOsWork work) {
        return given(work).notes();
    }

    public Given given(AvatarOsWork work) {
        if (work.getInputsJson() == null || work.getInputsJson().isBlank()) return new Given(null, null, null, List.of(), null, null);
        try {
            return json.readValue(work.getInputsJson(), Given.class);
        } catch (Exception e) {
            throw new IllegalStateException("Avatar OS run " + work.getId() + " has unreadable inputs", e);
        }
    }

    public String write(Given given) {
        try {
            return json.writeValueAsString(given);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void pages(Map<String, String> data, String label, Given given) {
        for (int i = 0; i < given.pages().size(); i++) {
            Page p = given.pages().get(i);
            data.put(label + " " + (i + 1) + ": " + p.url().replaceAll("\\s", ""),
                    (blank(p.title()) ? "" : "Title: " + p.title().replaceAll("[\\p{Cntrl}]", " ") + "\n") + p.text());
        }
    }

    /** What positioning reads about one of the avatar's competitors. */
    static String competitorText(Competitor c) {
        StringBuilder b = new StringBuilder();
        if (c.link() != null) b.append("Web page: ").append(c.link().replaceAll("\\s", "")).append('\n');
        if (!blank(c.pageText())) b.append("What the page says:\n").append(AvatarRunner.cut(c.pageText(), MAX_COMPETITOR_PAGE)).append("\n\n");
        if (!blank(c.reviews())) b.append("What their customers say (reviews):\n").append(AvatarRunner.cut(c.reviews(), MAX_COMPETITOR_REVIEWS));
        return b.toString().strip();
    }

    /** A story bank item as a rough story. */
    static String storyText(Map<String, Object> item) {
        StringBuilder b = new StringBuilder();
        for (String key : List.of("title", "situation", "struggle", "turningPoint", "outcome", "lesson")) {
            Object v = item.get(key);
            if (v != null && !String.valueOf(v).isBlank()) b.append(key).append(": ").append(v).append('\n');
        }
        return b.toString().strip();
    }

    static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
