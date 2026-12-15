package com.cmo2.assets.domain;

import com.cmo2.shared.tenancy.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * A generated content asset — versioned and bilingual. The Spanish version is a
 * separate row linked to its English source via {@code parentAssetId}; regenerations
 * bump {@code version} and chain through the same field.
 */
@Entity
@Table(name = "assets")
@Getter
@Setter
public class Asset extends BaseTenantEntity {

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private AssetType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private Language language = Language.EN;

    /** The platform a Content Studio draft was written for (X, LINKEDIN…); null for other drafts. */
    @Column(length = 24)
    private String platform;

    /** The Content Studio format (X_POST, LINKEDIN_CAROUSEL…); null for other drafts. */
    @Column(name = "content_format", length = 40)
    private String contentFormat;

    @Column(name = "batch_id")
    private Long batchId;

    @Column(name = "idea_id")
    private Long ideaId;

    /** Smart Schedule's suggested publishing time; a suggestion only, nothing is scheduled before approval. */
    @Column(name = "suggested_publish_at")
    private Instant suggestedPublishAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private AssetStatus status = AssetStatus.PENDING_APPROVAL;

    @Column(length = 255)
    private String title;

    @Lob
    @Column(columnDefinition = "LONGTEXT", name = "content_json")
    private String contentJson;

    @Column(nullable = false)
    private int version = 1;

    @Column(name = "parent_asset_id")
    private Long parentAssetId;

    @Column(name = "tokens_used", nullable = false)
    private int tokensUsed = 0;

    /** The user who approved or rejected the draft. */
    @Column(name = "reviewed_by")
    private Long reviewedBy;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    /** Why it was rejected, or the approver's note. */
    @Column(name = "review_note", length = 1000)
    private String reviewNote;

    /** An email's eBook file, as uploaded to the customer's GHL Media. */
    @Column(name = "attachment_url", length = 2048)
    private String attachmentUrl;

    @Column(name = "attachment_name", length = 255)
    private String attachmentName;

    /** The GHL email template this email was saved as, so saving again updates it. */
    @Column(name = "ghl_template_id", length = 64)
    private String ghlTemplateId;

    /** A landing page's public link: its .html file in GHL media, or the GHL funnel page it was pasted into. */
    @Column(name = "page_url", length = 2048)
    private String pageUrl;

    /** {@code GHL_MEDIA} or {@code FUNNEL}. */
    @Column(name = "page_source", length = 16)
    private String pageSource;

    /** A blog post's featured image, when the owner uploaded one instead of using the logo. */
    @Column(name = "cover_image_url", length = 2048)
    private String coverImageUrl;
}
