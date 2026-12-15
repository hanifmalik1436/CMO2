package com.cmo2.assets.dto;

import com.cmo2.assets.domain.Asset;
import com.cmo2.assets.domain.AssetDeployment;
import com.cmo2.assets.domain.AssetTemplate;
import com.cmo2.assets.domain.EmailSend;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/** Request/response DTOs for the AI Asset Generator. */
public final class AssetDtos {

    private AssetDtos() {}

    public record GenerateRequest(
            @NotBlank String type,                 // AssetType name, e.g. "EMAIL_SEQUENCE"
            @Size(max = 2000) String brief
    ) {}

    /**
     * Publish an approved asset. For a live GHL social post: {@code accountIds} (default: every
     * connected account that hasn't expired), {@code scheduleAt} (default: five minutes from now),
     * optional https {@code mediaUrls}, and {@code confirmRetry} after an unconfirmed attempt.
     */
    public record DeployRequest(
            @NotBlank String platform,
            @Size(max = 20) List<@Size(max = 200) String> accountIds,
            Instant scheduleAt,
            @Size(max = 10) List<@Size(max = 2048) String> mediaUrls,
            boolean confirmRetry
    ) {
        public DeployRequest(String platform) {
            this(platform, null, null, null, false);
        }
    }

    public record EditContentRequest(@NotBlank @Size(max = 20_000) String body) {}

    public record ApproveRequest(@Size(max = 1000) String note) {}

    public record RejectRequest(@NotBlank @Size(max = 1000) String reason) {}

    /**
     * A draft in the approval queue, with its customer's name and its latest publish attempt; for an
     * email, also its subject, preview line and attached file.
     */
    public record ApprovalItem(AssetResponse asset, String companyName, DeploymentResponse latestDeployment,
                               EmailInfo email) {
        public ApprovalItem(AssetResponse asset, String companyName, DeploymentResponse latestDeployment) {
            this(asset, companyName, latestDeployment, null);
        }
    }

    /** {@code problem}: why it can't be sent yet (e.g. no subject line), or null. */
    /**
     * What the email panel needs about an email or a landing page: subject, preview, file, template,
     * and why it can't be sent yet. A landing page also has its page link and where it came from.
     */
    public record EmailInfo(String subject, String preview, String buttonText, String attachmentUrl,
                            String attachmentName, String ghlTemplateId, String problem,
                            String pageUrl, String pageSource, String logoUrl) {
        public EmailInfo(String subject, String preview, String buttonText, String attachmentUrl,
                         String attachmentName, String ghlTemplateId, String problem) {
            this(subject, preview, buttonText, attachmentUrl, attachmentName, ghlTemplateId, problem, null, null, null);
        }
    }

    /** The page link a landing page's email button goes to: the GHL funnel page it was pasted into. Blank clears it. */
    public record LandingLinkRequest(@Size(max = 2048) String url) {}

    /** The landing page as one block to paste into a GHL funnel page's custom-code element. */
    public record LandingFragmentResponse(String html) {}

    /** A blog, author or category in the customer's GHL blog. */
    public record BlogOption(String id, String name) {}

    /**
     * What the blog panel needs: the customer's blogs, authors and categories, the post's title,
     * description and suggested slug, its featured image (an uploaded cover, else the logo), why it
     * can't be published yet, and the latest attempt.
     */
    public record BlogOptionsResponse(boolean live, List<BlogOption> blogs, List<BlogOption> authors,
                                      List<BlogOption> categories, String title, String description, String slug,
                                      String imageUrl, String imageSource, String problem, DeploymentResponse latest) {}

    /** mode: NOW (publish at once), SCHEDULE (at {@code at}) or DRAFT (saved in GHL, not public). */
    public record BlogPublishRequest(
            @NotBlank @Size(max = 64) String blogId,
            @NotBlank @Size(max = 64) String authorId,
            @Size(max = 10) List<@NotBlank @Size(max = 64) String> categoryIds,
            @NotBlank @Size(max = 100) String slug,
            @NotBlank @jakarta.validation.constraints.Pattern(regexp = "NOW|SCHEDULE|DRAFT") String mode,
            Instant at,
            boolean confirmRetry) {}

    /** The email drafts made from a sequence; each waits for approval. */
    public record SplitResponse(List<AssetResponse> emails) {}

    public record AttachEbookRequest(@NotNull Long ebookAssetId) {}

    public record TestEmailRequest(@NotBlank @Email @Size(max = 320) String email) {}

    public record AudienceRequest(@NotBlank @Size(max = 100) String tag) {}

    /** Who a send to {@code tag} would reach; {@code scanned} contacts were read to find them. */
    public record AudienceResponse(String tag, int recipients, int doNotEmail, int noEmail, int scanned,
                                   boolean truncated, int maxRecipients, boolean live) {}

    public record ScheduleEmailRequest(@NotBlank @Size(max = 100) String tag, @NotNull Instant scheduleAt,
                                       boolean consent) {}

    public record TagsResponse(boolean live, List<String> tags) {}

    public record EmailSendResponse(Long id, String email, boolean test, String status, String error,
                                    Instant scheduledFor, Instant createdAt) {
        public static EmailSendResponse of(EmailSend s) {
            return new EmailSendResponse(s.getId(), s.getEmail(), s.isTest(), s.getStatus(), s.getError(),
                    s.getScheduledFor(), s.getCreatedAt());
        }
    }

    /** The latest send to a tag (null if none yet) and the most recent emails, newest first. */
    public record EmailSendsResponse(DeploymentResponse deployment, List<EmailSendResponse> latest) {}

    public record SocialAccountResponse(String id, String name, String platform, boolean expired) {}

    /** {@code live}: false for demo connections, whose posts are simulated. */
    public record SocialAccountsResponse(boolean live, List<SocialAccountResponse> accounts, String message) {}

    public record AssetResponse(
            Long id,
            Long companyId,
            String type,
            String language,
            String status,
            String title,
            String contentJson,
            int version,
            Long parentAssetId,
            int tokensUsed,
            Instant createdAt,
            Long reviewedBy,
            Instant reviewedAt,
            String reviewNote,
            String platform,
            String contentFormat,
            Long batchId,
            Instant suggestedPublishAt
    ) {
        public static AssetResponse of(Asset a) {
            return new AssetResponse(a.getId(), a.getCompanyId(), a.getType().name(), a.getLanguage().name(),
                    a.getStatus().name(), a.getTitle(), a.getContentJson(), a.getVersion(),
                    a.getParentAssetId(), a.getTokensUsed(), a.getCreatedAt(),
                    a.getReviewedBy(), a.getReviewedAt(), a.getReviewNote(),
                    a.getPlatform(), a.getContentFormat(), a.getBatchId(), a.getSuggestedPublishAt());
        }
    }

    /**
     * {@code spanish} is null when the translation failed; {@code translationError} then says why,
     * and the English draft is kept (retry with POST /api/assets/{id}/translate).
     */
    public record GenerateResponse(AssetResponse english, AssetResponse spanish, String translationError) {
        public GenerateResponse(AssetResponse english, AssetResponse spanish) {
            this(english, spanish, null);
        }
    }

    public record DeploymentResponse(
            Long id,
            String platform,
            String status,
            String externalRef,
            String errorMessage,
            Instant deployedAt,
            Instant scheduledFor,
            List<String> targetAccounts,
            String audienceTag,
            Integer recipients,
            Integer scheduledCount,
            Integer failedCount,
            Integer unconfirmedCount,
            /** A blog post's choices (blog, author, categories, slug, status, time); null otherwise. */
            java.util.Map<String, Object> settings
    ) {
        private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

        public static DeploymentResponse of(AssetDeployment d) {
            List<String> targets = d.getTargetAccounts() == null || d.getTargetAccounts().isBlank()
                    ? List.of() : List.of(d.getTargetAccounts().split(","));
            return new DeploymentResponse(d.getId(), d.getPlatform().name(), d.getStatus().name(),
                    d.getExternalRef(), d.getErrorMessage(), d.getDeployedAt(), d.getScheduledFor(), targets,
                    d.getAudienceTag(), d.getRecipients(), d.getScheduledCount(), d.getFailedCount(),
                    d.getUnconfirmedCount(), settings(d.getSettingsJson()));
        }

        @SuppressWarnings("unchecked")
        private static java.util.Map<String, Object> settings(String json) {
            if (json == null || json.isBlank()) return null;
            try {
                return JSON.readValue(json, java.util.Map.class);
            } catch (Exception e) {
                return null;
            }
        }
    }

    public record TemplateResponse(Long id, String type, String language, String name) {
        public static TemplateResponse of(AssetTemplate t) {
            return new TemplateResponse(t.getId(), t.getType(), t.getLanguage(), t.getName());
        }
    }
}
