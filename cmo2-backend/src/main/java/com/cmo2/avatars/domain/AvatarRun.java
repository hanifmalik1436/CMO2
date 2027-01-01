package com.cmo2.avatars.domain;

import com.cmo2.shared.tenancy.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One attempt in the Avatar Lab and the sections written so far. It starts from reviews, or, for a
 * master avatar, from a copy of 2 to 5 finished attempts ({@link #sourcesJson}).
 */
@Entity
@Table(name = "avatar_runs")
@Getter
@Setter
public class AvatarRun extends BaseTenantEntity {

    public static final String RUNNING = "RUNNING";
    public static final String READY = "READY";
    public static final String FAILED = "FAILED";

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(nullable = false, length = 200)
    private String title;

    /** Null for a master avatar. */
    @Column(columnDefinition = "LONGTEXT")
    private String reviews;

    /** A master avatar's sources as they were when combined: JSON list of id, title and sections. */
    @Column(name = "sources_json", columnDefinition = "LONGTEXT")
    private String sourcesJson;

    @Column(nullable = false, length = 16)
    private String status = RUNNING;

    /** The section being written, or the one that failed; null once every section is done. */
    @Enumerated(EnumType.STRING)
    @Column(name = "current_step", length = 16, columnDefinition = "VARCHAR(16)")
    private AvatarStep currentStep;

    @Column(name = "avatar_text", columnDefinition = "LONGTEXT")
    private String avatarText;

    @Column(name = "market_text", columnDefinition = "LONGTEXT")
    private String marketText;

    @Column(name = "pains_text", columnDefinition = "LONGTEXT")
    private String painsText;

    @Column(name = "day_text", columnDefinition = "LONGTEXT")
    private String dayText;

    /** The competitors it was started from, with what their pages said: JSON list of {@code Competitor}. */
    @Column(name = "competitors_json", columnDefinition = "LONGTEXT")
    private String competitorsJson;

    /** The single market language section of attempts made before the nine market-tool steps (V30). */
    @Column(name = "language_text", columnDefinition = "LONGTEXT")
    private String languageText;

    @Column(name = "sample_post", columnDefinition = "LONGTEXT")
    private String samplePost;

    @Column(length = 500)
    private String note;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    /** Kept among the customer's saved avatars, which Avatar OS steps can build on. */
    @Column(name = "saved", nullable = false)
    private boolean saved;

    /** The saved avatar in the customer's profile (at most one per customer). */
    @Column(name = "is_primary", nullable = false)
    private boolean primary;

    /** A research step was edited after the final avatar was written. */
    @Column(name = "final_stale", nullable = false)
    private boolean finalStale;

    /** Fields read from the final avatar: JSON {@code AvatarFields}. */
    @Column(name = "fields_json", columnDefinition = "LONGTEXT")
    private String fieldsJson;

    @Column(name = "notion_url", length = 512)
    private String notionUrl;

    public boolean isMaster() {
        return sourcesJson != null;
    }

    /** The nine market-tool steps (METHOD to PHRASES) as JSON, step name to text. */
    @Column(name = "research_json", columnDefinition = "LONGTEXT")
    private String researchJson;

    @Column(name = "final_text", columnDefinition = "LONGTEXT")
    private String finalText;

    public String section(AvatarStep step) {
        return switch (step) {
            case AVATAR -> avatarText;
            case MARKET -> marketText;
            case PAINS -> painsText;
            case DAY -> dayText;
            case FINAL -> finalText;
            default -> research().get(step.name());
        };
    }

    public void setSection(AvatarStep step, String text) {
        switch (step) {
            case AVATAR -> avatarText = text;
            case MARKET -> marketText = text;
            case PAINS -> painsText = text;
            case DAY -> dayText = text;
            case FINAL -> finalText = text;
            default -> {
                Map<String, String> research = research();
                if (text == null) research.remove(step.name()); else research.put(step.name(), text);
                researchJson = research.isEmpty() ? null : write(research);
            }
        }
    }

    public boolean has(AvatarStep step) {
        return section(step) != null && !section(step).isBlank();
    }

    /**
     * What goes in the customer's profile: the final customer avatar. Attempts made before it existed give their
     * first four sections under the headings they were saved with, so a saved one still shows as saved.
     */
    public String profileText() {
        if (has(AvatarStep.FINAL)) return finalText.strip();
        StringBuilder b = new StringBuilder();
        for (AvatarStep step : List.of(AvatarStep.AVATAR, AvatarStep.MARKET, AvatarStep.PAINS, AvatarStep.DAY)) {
            if (has(step)) b.append("## ").append(LEGACY_HEADINGS.get(step)).append("\n\n").append(section(step).strip()).append("\n\n");
        }
        return b.toString().strip();
    }

    /**
     * The market's own words: the nine market-tool steps under their headings, or the single market language
     * section of an attempt made before them. Empty when there is none.
     */
    public String marketLanguage() {
        StringBuilder b = new StringBuilder();
        for (AvatarStep step : AvatarStep.values()) {
            if (step.isLanguage() && has(step)) b.append("## ").append(step.label).append("\n\n").append(section(step).strip()).append("\n\n");
        }
        if (b.isEmpty() && languageText != null) return languageText.strip();
        return b.toString().strip();
    }

    private static final Map<AvatarStep, String> LEGACY_HEADINGS = Map.of(
            AvatarStep.AVATAR, "Customer avatar", AvatarStep.MARKET, "Market thinking",
            AvatarStep.PAINS, "Pains and desires", AvatarStep.DAY, "A day in the life");
    private static final ObjectMapper JSON = new ObjectMapper();

    private Map<String, String> research() {
        if (researchJson == null || researchJson.isBlank()) return new LinkedHashMap<>();
        try {
            return JSON.readValue(researchJson, new TypeReference<LinkedHashMap<String, String>>() {});
        } catch (Exception e) {
            throw new IllegalStateException("Avatar attempt " + getId() + " has unreadable research", e);
        }
    }

    private static String write(Map<String, String> research) {
        try {
            return JSON.writeValueAsString(research);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
