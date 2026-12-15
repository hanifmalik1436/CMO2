package com.cmo2.assets.email;

import com.cmo2.integrations.core.Platform;
import com.cmo2.integrations.domain.PlatformConnection;
import com.cmo2.integrations.gohighlevel.GhlEmail;
import com.cmo2.integrations.gohighlevel.GhlEmail.Contact;
import com.cmo2.integrations.gohighlevel.GhlEmail.Contacts;
import com.cmo2.integrations.gohighlevel.GoHighLevelConnector;
import com.cmo2.integrations.repository.PlatformConnectionRepository;
import com.cmo2.integrations.service.ConnectionService;
import com.cmo2.shared.exceptions.ApiException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Picks the channel for a customer: live GoHighLevel when its connection reaches a real
 * sub-account, otherwise the demo, which simulates every step so the screens work end to end.
 */
@Component
public class EmailChannels {

    private final PlatformConnectionRepository connections;
    private final ConnectionService connectionService;
    private final GoHighLevelConnector ghl;
    private final GhlEmail ghlEmail;

    public EmailChannels(PlatformConnectionRepository connections, ConnectionService connectionService,
                         GoHighLevelConnector ghl, GhlEmail ghlEmail) {
        this.connections = connections;
        this.connectionService = connectionService;
        this.ghl = ghl;
        this.ghlEmail = ghlEmail;
    }

    public EmailChannel forCompany(Long companyId) {
        PlatformConnection conn = connections.findFirstByCompanyIdAndPlatform(companyId, Platform.GOHIGHLEVEL)
                .orElseThrow(() -> ApiException.badRequest("This customer has no GoHighLevel connection"));
        return ghl.isLive(connectionService.credentials(conn)) ? new Live(ghlEmail) : DEMO;
    }

    private record Live(GhlEmail g) implements EmailChannel {
        public boolean live() { return true; }
        public List<String> tags(Long c) { return g.tags(c); }
        public Contacts contacts(Long c, String q, int pages) { return g.contacts(c, q, pages); }
        public Contact contactByEmail(Long c, String email) { return g.contactByEmail(c, email); }
        public String uploadMedia(Long c, String name, String mime, byte[] bytes) { return g.uploadMedia(c, name, mime, bytes); }
        public String saveTemplate(Long c, String id, String name, String html, String preview) {
            return g.saveTemplate(c, id, name, html, preview);
        }
        public String send(Long c, String contactId, String subject, String html, List<String> att, Instant at, String ref) {
            return g.send(c, contactId, subject, html, att, at, ref);
        }
        public void cancel(Long c, String messageId) { g.cancel(c, messageId); }
    }

    static final EmailChannel DEMO = new EmailChannel() {
        private static final List<String> TAGS = List.of("new-lead", "newsletter", "past-customer");

        public boolean live() { return false; }

        public List<String> tags(Long c) { return TAGS; }

        /** Four contacts per tag: three can receive email, one asked not to be emailed. */
        public Contacts contacts(Long c, String q, int pages) {
            List<Contact> out = new ArrayList<>();
            for (String tag : TAGS) {
                for (int i = 1; i <= 4; i++) {
                    String id = "demo-" + tag + "-" + i;
                    out.add(new Contact(id, id + "@example.com", List.of(tag), i == 4));
                }
            }
            if (q != null && !q.isBlank()) {
                String wanted = q.strip().toLowerCase(Locale.ROOT);
                out.removeIf(x -> !x.email().equals(wanted));
                if (out.isEmpty()) out.add(new Contact("demo-contact", wanted, List.of(), false));
            }
            return new Contacts(out, false);
        }

        public Contact contactByEmail(Long c, String email) {
            return contacts(c, email, 1).contacts().get(0);
        }

        public String uploadMedia(Long c, String name, String mime, byte[] bytes) {
            return "https://demo.cmo2.invalid/media/" + UUID.randomUUID() + "/" + name.replaceAll("[^A-Za-z0-9._-]", "-");
        }

        public String saveTemplate(Long c, String id, String name, String html, String preview) {
            return id != null ? id : "demo-template-" + UUID.randomUUID().toString().substring(0, 8);
        }

        public String send(Long c, String contactId, String subject, String html, List<String> att, Instant at, String ref) {
            return "demo-msg-" + UUID.randomUUID().toString().substring(0, 12);
        }

        public void cancel(Long c, String messageId) { }
    };
}
