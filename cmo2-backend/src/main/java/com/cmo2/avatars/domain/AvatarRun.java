package com.cmo2.avatars.domain;

import com.cmo2.shared.tenancy.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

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

    @Column(name = "sample_post", columnDefinition = "LONGTEXT")
    private String samplePost;

    @Column(length = 500)
    private String note;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    public boolean isMaster() {
        return sourcesJson != null;
    }

    public String section(AvatarStep step) {
        return switch (step) {
            case AVATAR -> avatarText;
            case MARKET -> marketText;
            case PAINS -> painsText;
            case DAY -> dayText;
        };
    }

    public void setSection(AvatarStep step, String text) {
        switch (step) {
            case AVATAR -> avatarText = text;
            case MARKET -> marketText = text;
            case PAINS -> painsText = text;
            case DAY -> dayText = text;
        }
    }

    public boolean has(AvatarStep step) {
        return section(step) != null && !section(step).isBlank();
    }

    /** Every finished section under its heading: what goes in the customer's profile. */
    public String profileText() {
        StringBuilder b = new StringBuilder();
        for (AvatarStep step : AvatarStep.values()) {
            if (has(step)) b.append("## ").append(step.label).append("\n\n").append(section(step).strip()).append("\n\n");
        }
        return b.toString().strip();
    }
}
