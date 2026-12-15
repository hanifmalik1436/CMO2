package com.cmo2.assets.blog;

import com.cmo2.assets.blog.BlogChannels.BlogChannel;
import com.cmo2.assets.domain.Asset;
import com.cmo2.assets.domain.AssetDeployment;
import com.cmo2.assets.domain.AssetStatus;
import com.cmo2.assets.domain.AssetType;
import com.cmo2.assets.domain.ContentFormat;
import com.cmo2.assets.domain.DeploymentStatus;
import com.cmo2.assets.dto.AssetDtos.BlogOption;
import com.cmo2.assets.dto.AssetDtos.BlogOptionsResponse;
import com.cmo2.assets.dto.AssetDtos.BlogPublishRequest;
import com.cmo2.assets.dto.AssetDtos.DeploymentResponse;
import com.cmo2.assets.email.EmailRenderer;
import com.cmo2.assets.events.AssetPublishedEvent;
import com.cmo2.assets.repository.AssetDeploymentRepository;
import com.cmo2.assets.repository.AssetRepository;
import com.cmo2.assets.service.ApprovalService;
import com.cmo2.integrations.core.Platform;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlBlog;
import com.cmo2.integrations.gohighlevel.GhlBlog.Option;
import com.cmo2.integrations.gohighlevel.GhlBlog.Saved;
import com.cmo2.integrations.gohighlevel.GhlMedia;
import com.cmo2.integrations.gohighlevel.GhlPostUnconfirmedException;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveBlogPost;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.tenancy.TenantGuard;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

/**
 * Stage 1 (Innovation), publishing: an approved blog post goes to the customer's GHL blog, now, at
 * a chosen time, or as a draft the owner publishes later. Its featured image is an uploaded cover
 * or the customer's logo. The create request is never retried; an unanswered one needs the owner's
 * confirmation before trying again.
 */
@Service
public class BlogPublisher {

    static final Duration MIN_LEAD = Duration.ofMinutes(1);
    static final Duration MAX_AHEAD = Duration.ofDays(90);
    static final int MAX_COVER_BYTES = 5 * 1024 * 1024;

    private final AssetRepository assets;
    private final AssetDeploymentRepository deployments;
    private final BlogChannels channels;
    private final EmailRenderer renderer;
    private final GhlMedia media;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final ObjectMapper json;

    public BlogPublisher(AssetRepository assets, AssetDeploymentRepository deployments, BlogChannels channels,
                         EmailRenderer renderer, GhlMedia media, AuditService audit,
                         ApplicationEventPublisher events, ObjectMapper json) {
        this.assets = assets;
        this.deployments = deployments;
        this.channels = channels;
        this.renderer = renderer;
        this.media = media;
        this.audit = audit;
        this.events = events;
        this.json = json;
    }

    /** True for the blog posts this panel publishes: Asset Generator posts and Content Studio website articles. */
    public static boolean isBlogPost(Asset a) {
        if (a.getType() != AssetType.BLOG_POST) return false;
        return a.getContentFormat() == null || ContentFormat.SITE_ARTICLE.name().equals(a.getContentFormat());
    }

    @Transactional(readOnly = true, noRollbackFor = GhlApiException.class)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public BlogOptionsResponse options(Long assetId) {
        Asset post = blogPost(assetId);
        BlogContent c = content(post);
        BlogChannel channel = channels.forCompany(post.getCompanyId());
        Long company = post.getCompanyId();
        String logo = renderer.brand(post).logoUrl();
        String image = post.getCoverImageUrl() != null ? post.getCoverImageUrl() : logo;
        String source = post.getCoverImageUrl() != null ? "cover" : logo != null ? "logo" : null;
        return new BlogOptionsResponse(channel.live(), options(ghl(() -> channel.blogs(company))),
                options(ghl(() -> channel.authors(company))), options(ghl(() -> channel.categories(company))),
                c.title(), c.description(), c.slug(), image, source, c.problem(),
                latest(assetId).map(DeploymentResponse::of).orElse(null));
    }

    /** The post's featured image instead of the logo: PNG, JPEG or WebP of at most 5 MB, in the customer's GHL media. */
    @Transactional(noRollbackFor = GhlApiException.class)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public BlogOptionsResponse setCover(Long assetId, MultipartFile file) {
        Asset post = blogPost(assetId);
        if (file == null || file.isEmpty()) throw ApiException.badRequest("Choose an image to upload");
        if (file.getSize() > MAX_COVER_BYTES) throw ApiException.badRequest("The image is larger than 5 MB");
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw ApiException.badRequest("Could not read the file");
        }
        String mime = GhlMedia.sniff(bytes);
        if (mime == null || GhlMedia.PDF.equals(mime)) throw ApiException.badRequest("The image must be a PNG, JPEG or WebP");
        String name = GhlMedia.fileName(file.getOriginalFilename(), mime, "cover");
        byte[] image = bytes;
        post.setCoverImageUrl(ghl(() -> media.upload(post.getCompanyId(), name, mime, image)));
        assets.save(post);
        audit.record("BLOG_COVER_UPLOADED", "Asset", String.valueOf(assetId), name);
        return options(assetId);
    }

    @Transactional(noRollbackFor = GhlApiException.class)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public DeploymentResponse publish(Long assetId, BlogPublishRequest request) {
        Asset post = blogPost(assetId);
        if (post.getStatus() != AssetStatus.APPROVED) {
            throw ApiException.conflict(post.getStatus() == AssetStatus.DEPLOYED
                    ? "This post is already published" : "Approve this post first (it's " + post.getStatus() + ")");
        }
        BlogContent c = content(post);
        if (c.problem() != null) throw ApiException.badRequest(c.problem());

        var last = latest(assetId);
        if (last.isPresent() && last.get().getStatus() == DeploymentStatus.ACCEPTED) {
            throw ApiException.conflict("This post is already saved in GHL as a draft: publish it from here or in GoHighLevel");
        }
        if (last.isPresent() && last.get().getStatus() == DeploymentStatus.UNCONFIRMED && !request.confirmRetry()) {
            throw ApiException.conflict("GoHighLevel never confirmed the last attempt, so the post may already exist. "
                    + "Check the customer's blog; if it isn't there, publish again and confirm the retry.");
        }

        Instant now = Instant.now();
        String status;
        Instant at;
        switch (request.mode()) {
            case "NOW" -> { status = "PUBLISHED"; at = now; }
            case "SCHEDULE" -> {
                at = request.at();
                if (at == null || at.isBefore(now.plus(MIN_LEAD))) throw ApiException.badRequest("Pick a time at least a minute from now");
                if (at.isAfter(now.plus(MAX_AHEAD))) throw ApiException.badRequest("Posts can be scheduled at most 90 days ahead");
                status = "SCHEDULED";
            }
            default -> { status = "DRAFT"; at = request.at() != null && request.at().isAfter(now) ? request.at() : now; }
        }

        String logo = renderer.brand(post).logoUrl();
        String image = post.getCoverImageUrl() != null ? post.getCoverImageUrl() : logo;
        if (image == null) {
            throw ApiException.badRequest("A blog post needs a featured image: upload a cover here or the customer's logo on their page");
        }
        String slug = request.slug().strip();
        BlogChannel channel = channels.forCompany(post.getCompanyId());
        if (ghl(() -> channel.slugExists(post.getCompanyId(), slug, null))) {
            throw ApiException.conflict("Another post already uses the link '" + slug + "'"
                    + (last.isPresent() && last.get().getStatus() == DeploymentStatus.UNCONFIRMED
                    ? ": it's probably this post from the unconfirmed attempt. Check the customer's blog." : ". Choose another."));
        }
        List<String> categories = request.categoryIds() == null ? List.of() : request.categoryIds();
        String alt = clip(c.title(), 200);
        String postStatus = status;
        Instant postAt = at;
        SaveBlogPost action = GhlBlog.typed(() -> new SaveBlogPost(null, request.blogId().strip(), request.authorId().strip(),
                categories, c.title(), c.description(), c.html(), image, alt, slug, postStatus, postAt));

        ObjectNode settings = json.createObjectNode()
                .put("blogId", action.blogId()).put("authorId", action.authorId())
                .put("slug", slug).put("status", status).put("publishedAt", at.toString()).put("imageUrl", image);
        var categoryArray = settings.putArray("categoryIds");
        categories.forEach(categoryArray::add);

        AssetDeployment d = new AssetDeployment();
        d.setAssetId(assetId);
        d.setPlatform(Platform.GOHIGHLEVEL);
        d.setScheduledFor("SCHEDULED".equals(status) ? at : null);
        try {
            Saved saved = channel.save(post.getCompanyId(), action, "asset:" + assetId);
            d.setStatus(DeploymentStatus.ACCEPTED);
            d.setExternalRef(saved.postId());
            if (saved.url() != null) settings.put("url", saved.url());
            if (!"DRAFT".equals(status)) d.setDeployedAt(now);
        } catch (GhlPostUnconfirmedException e) {
            d.setStatus(DeploymentStatus.UNCONFIRMED);
            d.setErrorMessage(clip("GoHighLevel didn't confirm the post (" + e.getMessage()
                    + "). It may still have been created: check the customer's blog before publishing again.", 1000));
        } catch (GhlApiException e) {
            d.setStatus(DeploymentStatus.FAILED);
            d.setErrorMessage(clip("GoHighLevel refused the post: " + e.getMessage(), 1000));
        }
        d.setSettingsJson(settings.toString());
        d = deployments.save(d);

        if (d.getStatus() == DeploymentStatus.ACCEPTED && !"DRAFT".equals(status)) {
            published(post, at);
        }
        audit.record(d.getStatus() != DeploymentStatus.ACCEPTED ? "ASSET_PUBLISH_FAILED"
                        : "DRAFT".equals(status) ? "BLOG_DRAFT_SAVED" : "ASSET_PUBLISHED",
                "Asset", String.valueOf(assetId), "GHL blog → " + d.getStatus() + " (" + status + ", " + at + ")");
        return DeploymentResponse.of(d);
    }

    /** Publishes a post that was saved as a draft (or scheduled) now, with the same settings. */
    @Transactional(noRollbackFor = GhlApiException.class)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public DeploymentResponse publishNow(Long assetId) {
        Asset post = blogPost(assetId);
        AssetDeployment d = latest(assetId)
                .filter(x -> x.getStatus() == DeploymentStatus.ACCEPTED && x.getExternalRef() != null)
                .orElseThrow(() -> ApiException.conflict("This post isn't in GHL yet"));
        ObjectNode settings = settings(d);
        String before = settings.path("status").asText();
        if ("PUBLISHED".equals(before)) throw ApiException.conflict("This post is already published");
        BlogContent c = content(post);
        if (c.problem() != null) throw ApiException.badRequest(c.problem());
        Instant now = Instant.now();
        List<String> categories = new java.util.ArrayList<>();
        settings.path("categoryIds").forEach(n -> categories.add(n.asText()));
        SaveBlogPost action = GhlBlog.typed(() -> new SaveBlogPost(d.getExternalRef(), settings.path("blogId").asText(),
                settings.path("authorId").asText(), categories, c.title(), c.description(), c.html(),
                settings.path("imageUrl").asText(), clip(c.title(), 200), settings.path("slug").asText(), "PUBLISHED", now));
        ghl(() -> channels.forCompany(post.getCompanyId()).save(post.getCompanyId(), action, "asset:" + assetId));
        settings.put("status", "PUBLISHED").put("publishedAt", now.toString());
        d.setSettingsJson(settings.toString());
        d.setScheduledFor(null);
        d.setDeployedAt(now);
        deployments.save(d);
        if (post.getStatus() != AssetStatus.DEPLOYED) published(post, now);
        audit.record("ASSET_PUBLISHED", "Asset", String.valueOf(assetId), "GHL blog " + before + " → PUBLISHED");
        return DeploymentResponse.of(d);
    }

    // ------------------------------------------------------------------ helpers

    private void published(Asset post, Instant at) {
        post.setStatus(AssetStatus.DEPLOYED);
        assets.save(post);
        events.publishEvent(new AssetPublishedEvent(post.getTenantId(), post.getCompanyId(), post.getId(), at));
    }

    /** The latest attempt to put this post in the blog (blog deployments carry their settings). */
    private java.util.Optional<AssetDeployment> latest(Long assetId) {
        return deployments.findByAssetIdOrderByCreatedAtDesc(assetId).stream()
                .filter(x -> x.getSettingsJson() != null).findFirst();
    }

    private ObjectNode settings(AssetDeployment d) {
        try {
            return (ObjectNode) json.readTree(d.getSettingsJson());
        } catch (Exception e) {
            throw ApiException.conflict("This post's GHL settings can't be read; publish it in GoHighLevel");
        }
    }

    private Asset blogPost(Long assetId) {
        Asset a = TenantGuard.owned(assets.findById(assetId)).orElseThrow(() -> ApiException.notFound("Asset not found"));
        if (!isBlogPost(a)) throw ApiException.badRequest("This isn't a blog post for the customer's website");
        if (a.getStatus() != AssetStatus.APPROVED && a.getStatus() != AssetStatus.DEPLOYED) {
            throw ApiException.conflict("Approve this post first (it's " + a.getStatus() + ")");
        }
        return a;
    }

    private BlogContent content(Asset post) {
        return BlogContent.parse(ApprovalService.body(post, json));
    }

    private static List<BlogOption> options(List<Option> in) {
        return in.stream().map(o -> new BlogOption(o.id(), o.name())).toList();
    }

    private static <T> T ghl(Supplier<T> call) {
        try {
            return call.get();
        } catch (GhlPostUnconfirmedException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "GoHighLevel didn't answer: " + e.getMessage());
        } catch (GhlApiException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "GoHighLevel: " + e.getMessage());
        }
    }

    private static String clip(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
