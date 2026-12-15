package com.cmo2.integrations.gohighlevel;

import com.cmo2.integrations.gohighlevel.capability.Actor;
import com.cmo2.integrations.gohighlevel.capability.GhlAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.CancelScheduledEmail;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListContacts;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListTags;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveEmailTemplate;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SendEmail;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.UploadMedia;
import com.cmo2.integrations.gohighlevel.capability.GhlActionExecutor;
import com.cmo2.shared.exceptions.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * A customer's GHL email tools: tags, contacts, the media library, email templates, and emails to
 * one contact at a time. Every call goes through {@link GhlActionExecutor}, so an email can't leave
 * without an approval reference.
 *
 * <p>Response shapes follow GHL's published OpenAPI files and are read defensively, because they
 * haven't been checked against a live sub-account yet.
 */
@Service
public class GhlEmail {

    private final GhlActionExecutor executor;
    private final GhlSocialPlanner planner;

    public GhlEmail(GhlActionExecutor executor, GhlSocialPlanner planner) {
        this.executor = executor;
        this.planner = planner;
    }

    /** {@code doNotEmail}: the contact asked not to be contacted, by email or at all. */
    public record Contact(String id, String email, List<String> tags, boolean doNotEmail) {}

    /** {@code truncated}: more contacts were left unread when the page limit ran out. */
    public record Contacts(List<Contact> contacts, boolean truncated) {}

    public List<String> tags(Long companyId) {
        JsonNode body = executor.execute(companyId, new ListTags(), Actor.HUMAN, null);
        JsonNode list = body == null ? null : body.path("tags");
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        if (list != null && list.isArray()) {
            for (JsonNode t : list) {
                String name = t.isTextual() ? t.asText() : t.path("name").asText("");
                if (!name.isBlank()) names.add(name.strip());
            }
        }
        return List.copyOf(names);
    }

    /** Contacts, up to {@code maxPages} pages of 100; {@code query} narrows them with GHL's own search. */
    public Contacts contacts(Long companyId, String query, int maxPages) {
        JsonNode body = executor.execute(companyId, new ListContacts(query, maxPages), Actor.HUMAN, null);
        List<Contact> out = new ArrayList<>();
        JsonNode list = body == null ? null : body.path("contacts");
        if (list != null && list.isArray()) {
            for (JsonNode c : list) {
                String id = c.path("id").asText("");
                if (id.isBlank()) continue;
                List<String> tags = new ArrayList<>();
                c.path("tags").forEach(t -> { if (t.isTextual()) tags.add(t.asText()); });
                String email = c.path("email").asText("").strip();
                out.add(new Contact(id, email.isEmpty() ? null : email, tags, doNotEmail(c)));
            }
        }
        return new Contacts(out, body != null && body.path("truncated").asBoolean(false));
    }

    /** The contact with exactly this email address, if GHL has one. */
    public Contact contactByEmail(Long companyId, String email) {
        String wanted = email.strip().toLowerCase(Locale.ROOT);
        return contacts(companyId, wanted, 1).contacts().stream()
                .filter(c -> c.email() != null && c.email().toLowerCase(Locale.ROOT).equals(wanted))
                .findFirst()
                .orElseThrow(() -> ApiException.badRequest("No contact with that email address in this customer's GoHighLevel"));
    }

    /** Puts a file in the media library and returns its public link. */
    public String uploadMedia(Long companyId, String fileName, String mimeType, byte[] bytes) {
        UploadMedia upload = typed(() -> new UploadMedia(fileName, mimeType, bytes));
        JsonNode body;
        try {
            body = executor.execute(companyId, upload, Actor.HUMAN, null);
        } catch (GhlApiException e) {
            throw GhlPostUnconfirmedException.isAmbiguous(e) ? new GhlPostUnconfirmedException(e) : e;
        }
        String url = body == null ? null : body.path("url").asText("");
        if (url == null || !url.startsWith("https://")) {
            throw new GhlApiException(0, "GoHighLevel stored the file but didn't return an https link to it");
        }
        return url;
    }

    /** Creates the template, or replaces the HTML of {@code templateId}; returns the template's id. */
    public String saveTemplate(Long companyId, String templateId, String name, String html, String previewText) {
        String userId = planner.postingUser(companyId);
        SaveEmailTemplate save = typed(() -> new SaveEmailTemplate(templateId, name, html, previewText, userId));
        JsonNode body = executor.execute(companyId, save, Actor.HUMAN, null);
        return body.path("templateId").asText();
    }

    /**
     * Sends one email now, or schedules it when {@code at} is given. Returns GHL's message id (null
     * if it accepted the email without one). Throws {@link GhlPostUnconfirmedException} when GHL
     * didn't answer, so the caller never sends it again by itself.
     */
    public String send(Long companyId, String contactId, String subject, String html, List<String> attachmentUrls,
                       Instant at, String approvalRef) {
        SendEmail email = typed(() -> new SendEmail(contactId, subject, html, attachmentUrls, at));
        JsonNode body;
        try {
            body = executor.execute(companyId, email, Actor.HUMAN, approvalRef);
        } catch (GhlApiException e) {
            throw GhlPostUnconfirmedException.isAmbiguous(e) ? new GhlPostUnconfirmedException(e) : e;
        }
        String id = body == null ? "" : body.path("messageId").asText("");
        if (id.isBlank() && body != null) id = body.path("emailMessageId").asText("");
        return id.isBlank() ? null : id;
    }

    public void cancel(Long companyId, String messageId) {
        executor.execute(companyId, typed(() -> new CancelScheduledEmail(messageId)), Actor.HUMAN, null);
    }

    /** GHL's contact-level DND, or DND for email only (dndSettings.Email.status = "active"). */
    static boolean doNotEmail(JsonNode contact) {
        if (contact.path("dnd").asBoolean(false)) return true;
        return "active".equalsIgnoreCase(contact.path("dndSettings").path("Email").path("status").asText(""));
    }

    private static <T extends GhlAction> T typed(Supplier<T> build) {
        try {
            return build.get();
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        }
    }
}
