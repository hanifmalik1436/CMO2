package com.cmo2.avatars.dto;

import com.cmo2.avatars.domain.AvatarStep;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class AvatarDtos {

    private AvatarDtos() {}

    public static final int MAX_COMPETITORS = 5;
    public static final int MIN_REVIEWS = 200;
    public static final int MAX_REVIEWS = 60_000;

    /**
     * Start an attempt from up to {@value #MAX_COMPETITORS} competitors, each with an optional web page and the
     * reviews people left them. {@code reviews} is the older form (one block of reviews) and still accepted.
     */
    public record StartRunRequest(
            @NotBlank @Size(max = 200) String title,
            @Size(max = MAX_REVIEWS, message = "must be at most 60,000 characters") String reviews,
            @Valid @Size(max = MAX_COMPETITORS, message = "add at most 5 competitors") List<@NotNull @Valid CompetitorInput> competitors
    ) {
        public StartRunRequest(String title, String reviews) {
            this(title, reviews, null);
        }
    }

    /**
     * A competitor: a name, and at least one of their web page, a page of their reviews ({@code reviewsLink}, such as
     * Trustpilot or Yelp; read in the background) and pasted reviews.
     */
    public record CompetitorInput(
            @NotBlank(message = "give each competitor a name") @Size(max = 200) String name,
            @Size(max = 2_000) @Pattern(regexp = "^$|^https?://\\S+$", message = "must be a web address starting with http:// or https://") String link,
            @Size(max = MAX_REVIEWS) String reviews,
            @Size(max = 2_000) @Pattern(regexp = "^$|^https?://\\S+$", message = "must be a web address starting with http:// or https://") String reviewsLink
    ) {
        public CompetitorInput(String name, String link, String reviews) {
            this(name, link, reviews, null);
        }
    }

    /**
     * A competitor as stored with the attempt: {@code pageText} is what its site said, {@code note} why it couldn't be
     * read; {@code linkedReviews} what its reviews page said, {@code reviewsNote} why that couldn't be read.
     */
    public record Competitor(String name, String link, String reviews, String pageText, String note,
                             String reviewsLink, String linkedReviews, String reviewsNote) {
        public Competitor(String name, String link, String reviews, String pageText, String note) {
            this(name, link, reviews, pageText, note, null, null, null);
        }

        public Competitor withPage(String text, String why) {
            return new Competitor(name, link, reviews, text, why, reviewsLink, linkedReviews, reviewsNote);
        }

        public Competitor withLinkedReviews(String text, String why) {
            return new Competitor(name, link, reviews, pageText, note, reviewsLink, text, why);
        }

        public boolean pageToRead() {
            return link != null && pageText == null && note == null;
        }

        public boolean reviewsToRead() {
            return reviewsLink != null && linkedReviews == null && reviewsNote == null;
        }
    }

    /** What the lab shows about a competitor: not the page text itself. */
    public record CompetitorView(String name, String link, int reviewChars, boolean pageRead, String note,
                                 String reviewsLink, int linkedReviewChars, String reviewsNote) {
        public static CompetitorView of(Competitor c) {
            return new CompetitorView(c.name(), c.link(), c.reviews() == null ? 0 : c.reviews().length(),
                    c.pageText() != null && !c.pageText().isBlank(), c.note(), c.reviewsLink(),
                    c.linkedReviews() == null ? 0 : c.linkedReviews().length(), c.reviewsNote());
        }
    }

    /**
     * Fields read from the final avatar, like the cards in the owner's Avatars OS. Empty strings where the avatar
     * doesn't say.
     */
    public record AvatarFields(String name, String coreDesire, List<String> niches, String ageRange, String gender,
                               String location, String income, String companyRevenue, String nicheSize,
                               List<String> personalityTypes, String oneLiner) {}

    /** 2 to 5 finished attempts of one customer to merge into a master avatar. A blank title means "Master avatar". */
    public record CombineRequest(
            @Size(max = 200) String title,
            @NotNull @Size(min = 2, max = 5, message = "choose between 2 and 5 attempts") List<@NotNull Long> runIds
    ) {}

    /** A copy of one attempt, kept inside the master avatar made from it. */
    public record SourceSnapshot(Long id, String title, Map<AvatarStep, String> sections) {}

    public record SourceRef(Long id, String title) {}

    public record EditSectionRequest(@NotBlank @Size(max = 20_000) String text) {}

    /**
     * {@code live}: this attempt is exactly what the customer's profile holds now.
     * {@code sourceCount}: how many attempts a master avatar combines; 0 for one made from reviews.
     * {@code saved}: kept among the saved avatars; {@code primary}: the one that goes in the profile.
     * {@code name}: the avatar's name from its fields, when read. {@code finalStale}: a step was edited after the
     * final avatar was written.
     */
    public record RunSummary(Long id, String title, String status, AvatarStep currentStep, List<AvatarStep> done,
                             boolean live, Instant createdAt, int sourceCount, boolean saved, boolean primary, String name,
                             boolean finalStale) {}

    /** {@code profileText} is what saving it as the primary avatar would store. */
    public record RunDetail(RunSummary run, Long companyId, String reviews, Map<AvatarStep, String> sections,
                            String samplePost, String note, Instant startedAt, String profileText, List<SourceRef> sources,
                            List<CompetitorView> competitors, AvatarFields fields, String notionUrl) {}
}
