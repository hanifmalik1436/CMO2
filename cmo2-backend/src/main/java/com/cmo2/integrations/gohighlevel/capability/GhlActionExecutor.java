package com.cmo2.integrations.gohighlevel.capability;

import com.cmo2.integrations.core.Platform;
import com.cmo2.integrations.core.PlatformCredentials;
import com.cmo2.integrations.domain.PlatformConnection;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlGateway;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.AddContactTags;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.CancelScheduledEmail;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.CheckBlogSlug;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListBlogAuthors;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListBlogCategories;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListBlogs;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveBlogPost;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListContacts;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListTags;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveEmailTemplate;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SendEmail;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.UploadMedia;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.CountContacts;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.CreateSocialPost;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListCustomValues;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListSocialAccounts;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListUsers;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ReadLocation;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.RemoveContactTags;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.UpdateCustomValue;
import com.cmo2.integrations.repository.PlatformConnectionRepository;
import com.cmo2.integrations.service.ConnectionService;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.exceptions.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The only way a Strange Loop stage or a person acts on a customer's GHL sub-account: check
 * the action against its risk tier, run it through {@link GhlGateway}, and audit it.
 */
@Service
public class GhlActionExecutor {

    private final CapabilityGuard guard;
    private final PlatformConnectionRepository connectionRepo;
    private final ConnectionService connectionService;
    private final GhlGateway gateway;
    private final AuditService audit;

    public GhlActionExecutor(CapabilityGuard guard, PlatformConnectionRepository connectionRepo,
                             ConnectionService connectionService, GhlGateway gateway, AuditService audit) {
        this.guard = guard;
        this.connectionRepo = connectionRepo;
        this.connectionService = connectionService;
        this.gateway = gateway;
        this.audit = audit;
    }

    /**
     * @param approvalRef what approved a client-facing action (e.g. an approved asset id); ignored for lower tiers
     */
    @Transactional(noRollbackFor = GhlApiException.class) // a GHL refusal must not undo the caller's record of it
    public JsonNode execute(Long companyId, GhlAction action, Actor actor, String approvalRef) {
        GhlCapability capability = action.capability();
        guard.check(capability, actor, approvalRef);

        PlatformConnection conn = connectionRepo.findFirstByCompanyIdAndPlatform(companyId, Platform.GOHIGHLEVEL)
                .orElseThrow(() -> ApiException.notFound("This customer has no GoHighLevel connection"));
        PlatformCredentials creds = connectionService.credentials(conn);
        String location = creds.locationId();
        if (location == null || location.isBlank()) {
            throw ApiException.badRequest("This customer's GHL connection has no sub-account id");
        }

        JsonNode result;
        try {
            result = dispatch(action, location, creds.bearerToken());
        } catch (GhlApiException e) {
            if ((e.status() == 401 || e.status() == 403) && SCOPE_HINTS.contains(capability)) {
                throw new GhlApiException(e.status(), e.getMessage() + ". The GoHighLevel app may be missing the '"
                        + capability.scope + "' scope: add it to the Marketplace app, then reconnect the customer.");
            }
            throw e;
        }

        audit.record("GHL_ACTION", "Company", String.valueOf(companyId),
                capability + " (" + capability.tier + ") by " + actor
                        + (approvalRef == null || approvalRef.isBlank() ? "" : ", approval " + approvalRef));
        return result;
    }

    /** Capabilities added after most apps were installed, so a refusal most likely means a missing scope. */
    private static final Set<GhlCapability> SCOPE_HINTS = Set.of(GhlCapability.LIST_TAGS, GhlCapability.UPLOAD_MEDIA,
            GhlCapability.SAVE_EMAIL_TEMPLATE, GhlCapability.SEND_EMAIL, GhlCapability.CANCEL_SCHEDULED_EMAIL,
            GhlCapability.LIST_BLOGS, GhlCapability.LIST_BLOG_AUTHORS, GhlCapability.LIST_BLOG_CATEGORIES,
            GhlCapability.CHECK_BLOG_SLUG, GhlCapability.PUBLISH_BLOG_POST, GhlCapability.UPDATE_BLOG_POST);

    private JsonNode dispatch(GhlAction action, String location, String token) {
        if (action instanceof ReadLocation) {
            return gateway.get("/locations/" + location, Map.of(), token, location);
        }
        if (action instanceof CountContacts) {
            long total = gateway.count("/contacts/", Map.of("locationId", location), "contacts", token, location);
            return JsonNodeFactory.instance.objectNode().put("total", total);
        }
        if (action instanceof ListSocialAccounts) {
            return gateway.get("/social-media-posting/" + location + "/accounts", Map.of(), token, location);
        }
        if (action instanceof ListCustomValues) {
            return gateway.get("/locations/" + location + "/customValues", Map.of(), token, location);
        }
        if (action instanceof ListUsers) {
            return gateway.get("/users/", Map.of("locationId", location), token, location);
        }
        if (action instanceof CreateSocialPost p) {
            // Always "scheduled": a post that is due now is scheduled a few minutes ahead by the caller,
            // which leaves time to delete it in the Social Planner if something is wrong.
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("type", "post");
            body.put("status", "scheduled");
            body.put("accountIds", p.accountIds());
            body.put("summary", p.summary());
            body.put("userId", p.userId());
            body.put("scheduleDate", p.scheduledAt().toString());
            body.put("media", p.mediaUrls().stream()
                    .map(url -> Map.of("url", url, "type", mimeType(url)))
                    .toList());
            return gateway.post("/social-media-posting/" + location + "/posts", body, token, location);
        }
        if (action instanceof AddContactTags a) {
            return gateway.post("/contacts/" + a.contactId() + "/tags", Map.of("tags", a.tags()), token, location);
        }
        if (action instanceof RemoveContactTags r) {
            return gateway.delete("/contacts/" + r.contactId() + "/tags", Map.of("tags", r.tags()), token, location);
        }
        if (action instanceof UpdateCustomValue u) {
            Map<String, Object> body = new LinkedHashMap<>();
            if (u.name() != null && !u.name().isBlank()) body.put("name", u.name());
            body.put("value", u.value());
            return gateway.put("/locations/" + location + "/customValues/" + u.customValueId(), body, token, location);
        }
        if (action instanceof ListTags) {
            return gateway.get("/locations/" + location + "/tags", Map.of(), token, location);
        }
        if (action instanceof ListContacts c) {
            Map<String, Object> query = new LinkedHashMap<>();
            query.put("locationId", location);
            if (c.query() != null && !c.query().isBlank()) query.put("query", c.query());
            GhlGateway.Pages pages = gateway.getPages("/contacts/", query, "contacts", token, location, c.maxPages());
            ObjectNode out = JsonNodeFactory.instance.objectNode();
            out.putArray("contacts").addAll(pages.items());
            out.put("truncated", pages.truncated());
            return out;
        }
        if (action instanceof UploadMedia m) {
            return gateway.postMultipart("/medias/upload-file", "file", m.fileName(), m.mimeType(), m.bytes(),
                    Map.of("name", m.fileName()), token, location);
        }
        if (action instanceof SaveEmailTemplate t) {
            String templateId = t.templateId();
            if (templateId == null) {
                Map<String, Object> create = new LinkedHashMap<>();
                create.put("locationId", location);
                create.put("type", "html");
                create.put("title", t.name());
                create.put("name", t.name());
                create.put("updatedBy", t.userId());
                create.put("builderVersion", "2");
                JsonNode created = gateway.post("/emails/builder", create, token, location);
                templateId = firstText(created, "redirect", "id", "_id", "templateId");
                if (templateId == null) {
                    throw new GhlApiException(0, "GoHighLevel created the template but didn't return its id");
                }
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("locationId", location);
            data.put("templateId", templateId);
            data.put("updatedBy", t.userId());
            data.put("dnd", Map.of("elements", java.util.List.of(), "attrs", Map.of(), "templateSettings", Map.of()));
            data.put("html", t.html());
            data.put("editorType", "html");
            if (t.previewText() != null && !t.previewText().isBlank()) data.put("previewText", t.previewText());
            gateway.post("/emails/builder/data", data, token, location);
            return JsonNodeFactory.instance.objectNode().put("templateId", templateId);
        }
        if (action instanceof SendEmail e) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("type", "Email");
            body.put("contactId", e.contactId());
            body.put("subject", e.subject());
            body.put("html", e.html());
            if (!e.attachmentUrls().isEmpty()) body.put("attachments", e.attachmentUrls());
            if (e.scheduledAt() != null) body.put("scheduledTimestamp", e.scheduledAt().getEpochSecond());
            return gateway.post("/conversations/messages", body, token, location);
        }
        if (action instanceof ListBlogs b) {
            return gateway.get("/blogs/site/all",
                    Map.of("locationId", location, "skip", b.offset(), "limit", GhlAction.BLOG_PAGE), token, location);
        }
        if (action instanceof ListBlogAuthors a) {
            return gateway.get("/blogs/authors",
                    Map.of("locationId", location, "limit", GhlAction.BLOG_PAGE, "offset", a.offset()), token, location);
        }
        if (action instanceof ListBlogCategories c) {
            return gateway.get("/blogs/categories",
                    Map.of("locationId", location, "limit", GhlAction.BLOG_PAGE, "offset", c.offset()), token, location);
        }
        if (action instanceof CheckBlogSlug c) {
            Map<String, Object> query = new LinkedHashMap<>();
            query.put("urlSlug", c.slug());
            query.put("locationId", location);
            if (c.postId() != null) query.put("postId", c.postId());
            return gateway.get("/blogs/posts/url-slug-exists", query, token, location);
        }
        if (action instanceof SaveBlogPost p) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("title", p.title());
            body.put("locationId", location);
            body.put("blogId", p.blogId());
            body.put("imageUrl", p.imageUrl());
            body.put("description", p.description());
            body.put("rawHTML", p.html());
            body.put("status", p.status());
            body.put("imageAltText", p.imageAltText());
            body.put("categories", p.categoryIds());
            body.put("author", p.authorId());
            body.put("urlSlug", p.slug());
            body.put("publishedAt", p.publishedAt().toString());
            JsonNode res = p.postId() == null
                    ? gateway.post("/blogs/posts", body, token, location)
                    : gateway.put("/blogs/posts/" + p.postId(), body, token, location);
            JsonNode post = res == null ? null : res.has("data") ? res.get("data")
                    : res.has("updatedBlogPost") ? res.get("updatedBlogPost") : res.has("blogPost") ? res.get("blogPost") : res;
            String id = firstText(post, "_id", "id");
            if (id == null && p.postId() == null) {
                throw new GhlApiException(0, "GoHighLevel created the blog post but didn't return its id");
            }
            ObjectNode out = JsonNodeFactory.instance.objectNode();
            out.put("postId", id != null ? id : p.postId());
            String link = firstText(post, "canonicalLink", "url");
            if (link != null) out.put("url", link);
            return out;
        }
        if (action instanceof CancelScheduledEmail c) {
            return gateway.delete("/conversations/messages/" + c.messageId() + "/schedule", null, token, location);
        }
        throw new ApiException(HttpStatus.NOT_IMPLEMENTED,
                action.capability() + " passed its safety check but is not wired to GoHighLevel yet");
    }

    /** The first of {@code fields} that is a non-blank text value at the top of {@code node}. */
    static String firstText(JsonNode node, String... fields) {
        if (node == null) return null;
        for (String f : fields) {
            JsonNode v = node.get(f);
            if (v != null && v.isTextual() && !v.asText().isBlank()) return v.asText();
        }
        return null;
    }

    /** GHL wants each media item's MIME type; it is inferred from the link's file extension. */
    static String mimeType(String url) {
        String path = url.toLowerCase();
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        if (path.endsWith(".png")) return "image/png";
        if (path.endsWith(".gif")) return "image/gif";
        if (path.endsWith(".webp")) return "image/webp";
        if (path.endsWith(".mp4")) return "video/mp4";
        if (path.endsWith(".mov")) return "video/quicktime";
        return "image/jpeg";
    }
}
