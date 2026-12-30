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
import com.cmo2.integrations.gohighlevel.capability.GhlAction.CreateCustomValue;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.Booking;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.DeleteVoiceAgentAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.FollowUpSms;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListCalendars;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListPhoneNumbers;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListVoiceAgents;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListVoices;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListForms;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListWorkflows;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveVoiceAgent;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveVoiceAgentAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.Transfer;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.VoiceActionParams;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ChatActionParams;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ChatBooking;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ChatWorkflow;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.DeleteChatAgentAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.DeleteKnowledgeFaq;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.HumanHandover;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListChatAgents;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListKnowledgeBases;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListKnowledgeFaqs;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveChatAgent;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveChatAgentAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveKnowledgeBase;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveKnowledgeFaq;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.StopBot;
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
import java.util.List;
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
            GhlCapability.CHECK_BLOG_SLUG, GhlCapability.PUBLISH_BLOG_POST, GhlCapability.UPDATE_BLOG_POST,
            GhlCapability.LIST_VOICE_AGENTS, GhlCapability.LIST_PHONE_NUMBERS, GhlCapability.LIST_CALENDARS,
            GhlCapability.LIST_WORKFLOWS, GhlCapability.SAVE_VOICE_AGENT, GhlCapability.SAVE_VOICE_AGENT_ACTION,
            GhlCapability.DELETE_VOICE_AGENT_ACTION, GhlCapability.LIST_VOICES, GhlCapability.LIST_FORMS,
            GhlCapability.LIST_CHAT_AGENTS, GhlCapability.LIST_KNOWLEDGE_BASES, GhlCapability.LIST_KNOWLEDGE_FAQS,
            GhlCapability.SAVE_CHAT_AGENT, GhlCapability.SAVE_CHAT_AGENT_ACTION, GhlCapability.DELETE_CHAT_AGENT_ACTION,
            GhlCapability.SAVE_KNOWLEDGE_BASE, GhlCapability.SAVE_KNOWLEDGE_FAQ, GhlCapability.DELETE_KNOWLEDGE_FAQ,
            GhlCapability.CREATE_CUSTOM_VALUE);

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
        if (action instanceof CreateCustomValue c) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("name", c.name());
            body.put("value", c.value());
            return gateway.post("/locations/" + location + "/customValues", body, token, location);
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
        if (action instanceof ListVoiceAgents l) {
            Map<String, Object> query = new LinkedHashMap<>();
            query.put("locationId", location);
            query.put("page", l.page());
            query.put("pageSize", GhlAction.VOICE_AGENT_PAGE);
            if (l.query() != null) query.put("query", l.query());
            return gateway.get("/voice-ai/agents", query, token, location);
        }
        if (action instanceof ListVoices v) {
            Map<String, Object> query = new LinkedHashMap<>();
            query.put("page", v.page());
            query.put("pageSize", GhlAction.VOICE_PAGE);
            if (v.language() != null) query.put("language", v.language());
            if (v.agentId() != null) query.put("agentId", v.agentId());
            return gateway.get("/voice-ai/voices", query, token, location);
        }
        if (action instanceof ListForms f) {
            return gateway.get("/forms/", Map.of("locationId", location, "limit", GhlAction.FORM_PAGE, "skip", f.skip()),
                    token, location);
        }
        if (action instanceof ListPhoneNumbers) {
            return gateway.get("/phone-system/numbers/location/" + location, Map.of("pageSize", 200), token, location);
        }
        if (action instanceof ListCalendars) {
            return gateway.get("/calendars/", Map.of("locationId", location), token, location);
        }
        if (action instanceof ListWorkflows) {
            return gateway.get("/workflows/", Map.of("locationId", location), token, location);
        }
        if (action instanceof SaveVoiceAgent a) {
            Map<String, Object> body = new LinkedHashMap<>();
            if (a.agentId() == null) body.put("locationId", location);
            body.put("agentName", a.agentName());
            body.put("businessName", a.businessName());
            body.put("welcomeMessage", a.welcomeMessage());
            body.put("agentPrompt", a.agentPrompt());
            body.put("language", a.language());
            body.put("patienceLevel", a.patienceLevel());
            body.put("maxCallDuration", a.maxCallDurationSeconds());
            if (a.inboundNumber() != null) body.put("inboundNumber", a.inboundNumber());
            if (a.voiceId() != null) body.put("voiceId", a.voiceId());
            if (a.timezone() != null) body.put("timezone", a.timezone());
            body.put("callEndWorkflowIds", a.callEndWorkflowIds());
            Map<String, Object> notify = new LinkedHashMap<>();
            notify.put("admins", a.notifyAdmins());
            notify.put("allUsers", false);
            notify.put("contactAssignedUser", false);
            notify.put("specificUsers", List.of());
            notify.put("customEmails", List.of());
            body.put("sendPostCallNotificationTo", notify);
            JsonNode res = a.agentId() == null
                    ? gateway.post("/voice-ai/agents", body, token, location)
                    : gateway.patch("/voice-ai/agents/" + a.agentId(), Map.of("locationId", location), body, token, location);
            JsonNode agent = res == null ? null : res.has("agent") ? res.get("agent") : res;
            String id = firstText(agent, "id", "_id");
            if (id == null && a.agentId() == null) {
                throw new GhlApiException(0, "GoHighLevel created the voice agent but didn't return its id");
            }
            ObjectNode out = JsonNodeFactory.instance.objectNode();
            out.put("agentId", id != null ? id : a.agentId());
            return out;
        }
        if (action instanceof SaveVoiceAgentAction a) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("agentId", a.agentId());
            body.put("locationId", location);
            body.put("actionType", a.params().type());
            body.put("name", a.name());
            body.put("actionParameters", actionParameters(a.params()));
            JsonNode res = a.actionId() == null
                    ? gateway.post("/voice-ai/actions", body, token, location)
                    : gateway.put("/voice-ai/actions/" + a.actionId(), body, token, location);
            JsonNode saved = res == null ? null : res.has("action") ? res.get("action") : res;
            String id = firstText(saved, "id", "_id");
            if (id == null && a.actionId() == null) {
                throw new GhlApiException(0, "GoHighLevel created the call action but didn't return its id");
            }
            ObjectNode out = JsonNodeFactory.instance.objectNode();
            out.put("actionId", id != null ? id : a.actionId());
            return out;
        }
        if (action instanceof DeleteVoiceAgentAction d) {
            gateway.deleteWithQuery("/voice-ai/actions/" + d.actionId(),
                    Map.of("locationId", location, "agentId", d.agentId()), token, location);
            return JsonNodeFactory.instance.objectNode().put("deleted", d.actionId());
        }
        if (action instanceof ListChatAgents l) {
            Map<String, Object> query = new LinkedHashMap<>();
            query.put("limit", GhlAction.CHAT_AGENT_PAGE);
            if (l.startAfter() != null) query.put("startAfter", l.startAfter());
            if (l.query() != null) query.put("query", l.query());
            return gateway.get("/conversation-ai/agents/search", query, token, location);
        }
        if (action instanceof ListKnowledgeBases k) {
            Map<String, Object> query = new LinkedHashMap<>();
            query.put("locationId", location);
            query.put("limit", 50);
            if (k.query() != null) query.put("query", k.query());
            return gateway.get("/knowledge-bases/", query, token, location);
        }
        if (action instanceof ListKnowledgeFaqs f) {
            return gateway.get("/knowledge-bases/faqs", Map.of("knowledgeBaseId", f.knowledgeBaseId(), "locationId", location,
                    "limit", GhlAction.FAQ_PAGE, "offset", f.offset()), token, location);
        }
        if (action instanceof SaveChatAgent a) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("name", a.name());
            body.put("businessName", a.businessName());
            body.put("mode", a.mode());
            body.put("channels", a.channels());
            body.put("waitTime", a.waitSeconds());
            body.put("waitTimeUnit", "seconds");
            body.put("sleepOnManualMessage", a.sleepOnManualMessage());
            body.put("personality", a.personality());
            body.put("goal", a.goal());
            body.put("instructions", a.instructions());
            body.put("fullPrompt", a.fullPrompt());
            body.put("autoPilotMaxMessages", a.autoPilotMaxMessages());
            body.put("knowledgeBaseIds", a.knowledgeBaseIds());
            JsonNode res = a.agentId() == null
                    ? gateway.post("/conversation-ai/agents", body, token, location)
                    : gateway.put("/conversation-ai/agents/" + a.agentId(), body, token, location);
            JsonNode agent = res == null ? null : res.has("agent") ? res.get("agent") : res.has("data") ? res.get("data") : res;
            String id = firstText(agent, "id", "_id");
            if (id == null && a.agentId() == null) {
                throw new GhlApiException(0, "GoHighLevel created the chat agent but didn't return its id");
            }
            return JsonNodeFactory.instance.objectNode().put("agentId", id != null ? id : a.agentId());
        }
        if (action instanceof SaveChatAgentAction a) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("type", a.params().type());
            body.put("name", a.name().strip());
            body.put("details", chatActionDetails(a.params()));
            String base = "/conversation-ai/agents/" + a.agentId() + "/actions";
            JsonNode res = a.actionId() == null
                    ? gateway.post(base, body, token, location)
                    : gateway.put(base + "/" + a.actionId(), body, token, location);
            JsonNode saved = res == null ? null : res.has("data") ? res.get("data") : res;
            String id = firstText(saved, "id", "_id");
            if (id == null && a.actionId() == null) {
                throw new GhlApiException(0, "GoHighLevel created the chat action but didn't return its id");
            }
            return JsonNodeFactory.instance.objectNode().put("actionId", id != null ? id : a.actionId());
        }
        if (action instanceof DeleteChatAgentAction d) {
            gateway.delete("/conversation-ai/agents/" + d.agentId() + "/actions/" + d.actionId(), null, token, location);
            return JsonNodeFactory.instance.objectNode().put("deleted", d.actionId());
        }
        if (action instanceof SaveKnowledgeBase k) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("name", k.name());
            if (k.description() != null) body.put("description", k.description());
            body.put("locationId", location);
            JsonNode res = gateway.post("/knowledge-bases/", body, token, location);
            String id = firstText(res == null ? null : res.has("data") ? res.get("data") : res, "id", "_id");
            if (id == null) throw new GhlApiException(0, "GoHighLevel created the knowledge base but didn't return its id");
            return JsonNodeFactory.instance.objectNode().put("knowledgeBaseId", id);
        }
        if (action instanceof SaveKnowledgeFaq f) {
            if (f.faqId() != null) {
                gateway.put("/knowledge-bases/faqs/" + f.faqId(), Map.of("question", f.question(), "answer", f.answer()),
                        token, location);
                return JsonNodeFactory.instance.objectNode().put("faqId", f.faqId());
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("locationId", location);
            body.put("question", f.question());
            body.put("answer", f.answer());
            body.put("knowledgeBaseId", f.knowledgeBaseId());
            JsonNode res = gateway.post("/knowledge-bases/faqs", body, token, location);
            String id = firstText(res == null ? null : res.has("faq") ? res.get("faq") : res.has("data") ? res.get("data") : res,
                    "id", "_id");
            if (id == null) throw new GhlApiException(0, "GoHighLevel created the FAQ but didn't return its id");
            return JsonNodeFactory.instance.objectNode().put("faqId", id);
        }
        if (action instanceof DeleteKnowledgeFaq f) {
            gateway.delete("/knowledge-bases/faqs/" + f.faqId(), null, token, location);
            return JsonNodeFactory.instance.objectNode().put("deleted", f.faqId());
        }
        if (action instanceof CancelScheduledEmail c) {
            return gateway.delete("/conversations/messages/" + c.messageId() + "/schedule", null, token, location);
        }
        throw new ApiException(HttpStatus.NOT_IMPLEMENTED,
                action.capability() + " passed its safety check but is not wired to GoHighLevel yet");
    }

    /** The {@code actionParameters} GHL requires for each call action type. */
    static Map<String, Object> actionParameters(VoiceActionParams params) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (params instanceof Booking b) {
            out.put("calendarId", b.calendarId());
            out.put("daysOfOfferingDates", b.daysOfOfferingDates());
            out.put("slotsPerDay", b.slotsPerDay());
            out.put("hoursBetweenSlots", b.hoursBetweenSlots());
        } else if (params instanceof Transfer t) {
            out.put("triggerPrompt", t.triggerPrompt());
            out.put("transferToType", "number");
            out.put("transferToValue", t.number());
            out.put("triggerMessage", t.triggerMessage());
        } else if (params instanceof FollowUpSms m) {
            out.put("triggerPrompt", m.triggerPrompt());
            out.put("triggerMessage", m.triggerMessage());
            out.put("messageBody", m.messageBody());
        }
        return out;
    }

    /** The {@code details} GHL requires for each chat action type. */
    static Map<String, Object> chatActionDetails(ChatActionParams params) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (params instanceof ChatBooking b) {
            out.put("calendarId", b.calendarId());
            out.put("onlySendLink", b.onlySendLink());
            // GHL refuses any of these with onlySendLink; CMO² leaves them for the owner to set in GHL.
            out.put("triggerWorkflow", false);
            out.put("sleepAfterBooking", false);
            out.put("transferBot", false);
            out.put("rescheduleEnabled", false);
            out.put("cancelEnabled", false);
        } else if (params instanceof HumanHandover h) {
            out.put("enabled", true);
            out.put("handoverType", "custom");
            out.put("triggerCondition", h.triggerCondition());
            out.put("examples", h.examples());
            if (h.assignToUserId() != null) out.put("assignToUserId", h.assignToUserId());
            out.put("skipAssignToUser", h.assignToUserId() == null);
            out.put("createTask", true);
            out.put("reactivateEnabled", false);
            out.put("finalMessage", h.finalMessage());
            out.put("tags", h.tags());
        } else if (params instanceof StopBot s) {
            out.put("enabled", true);
            out.put("stopBotDetectionType", "Custom");
            out.put("stopBotTriggerCondition", s.triggerCondition());
            out.put("stopBotExamples", s.examples());
            out.put("reactivateEnabled", false);
            out.put("finalMessage", s.finalMessage());
        } else if (params instanceof ChatWorkflow w) {
            out.put("workflowIds", w.workflowIds());
            out.put("triggerCondition", w.triggerCondition());
        }
        return out;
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
