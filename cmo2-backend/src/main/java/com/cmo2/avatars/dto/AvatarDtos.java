package com.cmo2.avatars.dto;

import com.cmo2.avatars.domain.AvatarStep;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class AvatarDtos {

    private AvatarDtos() {}

    public record StartRunRequest(
            @NotBlank @Size(max = 200) String title,
            @NotBlank @Size(min = 200, max = 60_000, message = "must be between 200 and 60,000 characters") String reviews
    ) {}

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
     */
    public record RunSummary(Long id, String title, String status, AvatarStep currentStep, List<AvatarStep> done,
                             boolean live, Instant createdAt, int sourceCount) {}

    /** {@code profileText} is what "Save to customer profile" would store. */
    public record RunDetail(RunSummary run, Long companyId, String reviews, Map<AvatarStep, String> sections,
                            String samplePost, String note, Instant startedAt, String profileText, List<SourceRef> sources) {}
}
