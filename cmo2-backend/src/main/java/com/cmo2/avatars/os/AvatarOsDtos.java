package com.cmo2.avatars.os;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

public final class AvatarOsDtos {

    private AvatarOsDtos() {}

    /**
     * Start a step. Which fields a step uses: {@code notes} any step; {@code links} positioning
     * (competitors), lead magnet (sources) and referral partners (the partners, at least one);
     * {@code idea} or a picked idea ({@code fromWorkId} + {@code itemIndex}) for a lead magnet;
     * {@code source} the lead magnet's material, Story Time's rough story, or reviews of referral partners.
     */
    public record StartRequest(
            @Size(max = 200) String title,
            @Size(max = 10_000) String notes,
            @Size(max = 4_000) String idea,
            @Size(max = 60_000) String source,
            @Size(max = 3, message = "add at most 3 links")
            List<@NotBlank @Size(max = 2048) @Pattern(regexp = "(?i)https?://\\S+", message = "must be a web address starting with http:// or https://") String> links,
            Long fromWorkId,
            Integer itemIndex,
            Long avatarRunId
    ) {
        public StartRequest(String title, String notes, String idea, String source, List<String> links, Long fromWorkId,
                            Integer itemIndex) {
            this(title, notes, idea, source, links, fromWorkId, itemIndex, null);
        }
    }

    public record EditRequest(@NotBlank @Size(max = 120) String section, @NotBlank @Size(max = 20_000) String body) {}

    public record MessageRequest(@NotBlank @Size(max = 8_000) String content) {}

    public record OfferRequest(@Size(max = 10_000) String text) {}

    /** Optional extra material for a hand-off, such as sales page text for the emails. */
    public record HandoffRequest(@Size(max = 10_000) String notes) {}

    /**
     * {@code inUse}: the owner chose this run for its step. {@code live}: for brand story and positioning,
     * the customer's profile holds exactly this run's text (false after an edit until it's chosen again).
     */
    /** {@code avatarRunId}: the saved avatar it was built on, when the owner chose one other than the primary. */
    public record WorkSummary(Long id, AvatarOsStep step, String title, String status, boolean inUse, boolean live,
                              boolean hasOutput, long messageCount, String note, Instant createdAt, Long avatarRunId) {}

    public record Message(Long id, String role, String content, Instant createdAt) {}

    public record WorkDetail(WorkSummary work, Long companyId, AvatarOsInputs.Given given, AvatarOsOutput output,
                             List<Message> messages) {}

    /** {@code waitingFor}: the earlier steps it reads that have no finished result yet. */
    public record StepOverview(AvatarOsStep step, String label, List<AvatarOsStep> reads, boolean chat, List<WorkSummary> works,
                               List<AvatarOsStep> waitingFor) {}

    /**
     * The avatar attempt the steps build on (the one saved to the profile, else the newest finished one):
     * whether it has market language, and the competitors it was started from.
     */
    public record AvatarSource(Long runId, String title, boolean saved, boolean marketLanguage, List<String> competitors) {}

    /** A saved avatar a step can build on; {@code name} is read from its final avatar. */
    public record SavedAvatar(Long runId, String title, String name, boolean primary, boolean marketLanguage,
                              List<String> competitors) {}

    /**
     * Everything the Avatar OS tabs show for one customer. {@code avatar}: what steps build on by default (the primary
     * avatar, else the newest finished one). {@code savedAvatars}: the ones a step can be built on instead.
     * {@code website}: the customer's website from their page, which the core offer can be drafted from.
     * {@code offerSkipped}: the owner skipped the core offer for now (never true once an offer is saved).
     */
    public record Overview(Long companyId, boolean avatarSaved, String offerDetails, String positioning, String brandStory,
                           List<StepOverview> steps, AvatarSource avatar, String website, List<SavedAvatar> savedAvatars,
                           boolean offerSkipped) {}

    public record SkipOfferRequest(boolean skipped) {}

    public record FileText(String title, String text, String note) {}

    /** A core offer drafted from the customer's website, for the owner to check and save; never saved by itself. */
    public record OfferDraft(String text, String source, String note) {
        public OfferDraft(String text, String source) {
            this(text, source, null);
        }
    }

    /** Draft from text the owner pasted (for a website that can't be read) instead of reading the website. */
    public record OfferDraftRequest(@Size(max = 60_000) String pageText) {}
}
