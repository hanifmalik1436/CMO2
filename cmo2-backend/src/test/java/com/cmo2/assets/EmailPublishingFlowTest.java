package com.cmo2.assets;

import com.cmo2.assets.email.EmailPublisher;
import com.cmo2.assets.events.AssetPublishedEvent;
import com.cmo2.assets.repository.AssetRepository;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlEmail;
import com.cmo2.integrations.gohighlevel.GhlEmail.Contact;
import com.cmo2.integrations.gohighlevel.GhlEmail.Contacts;
import com.cmo2.integrations.gohighlevel.GhlPostUnconfirmedException;
import com.cmo2.integrations.gohighlevel.GoHighLevelConnector;
import com.cmo2.shared.security.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.time.Duration;
import com.cmo2.assets.email.EmailRenderer;
import com.cmo2.assets.service.ApprovalService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Emails and eBooks through the real API: an approved email gets its eBook (generated PDF or an
 * upload) in the customer's GHL media, is saved as a GHL template, sent as a test, and scheduled to
 * the contacts with one tag, each exactly once. GHL itself is a mocked {@link GhlEmail}; the
 * connection is treated as live so the real path runs.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EmailPublishingFlowTest {

    private static final String MEDIA = "https://media.test/your-three-paths-forward.pdf";

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    EmailPublisher publisher;
    @Autowired
    AssetRepository assets;
    @Autowired
    Published published;
    @Autowired
    ApprovalService approvals;
    @Autowired
    EmailRenderer renderer;

    @MockBean
    GhlEmail ghlEmail;
    @SpyBean
    GoHighLevelConnector ghl;

    @TestConfiguration
    static class Events {
        @Bean
        Published published() {
            return new Published();
        }
    }

    static class Published {
        final Queue<AssetPublishedEvent> events = new ConcurrentLinkedQueue<>();

        @EventListener
        void on(AssetPublishedEvent e) {
            events.add(e);
        }
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    // ------------------------------------------------------------------ helpers

    private String register() throws Exception {
        String body = ok(call(null, HttpMethod.POST, "/api/auth/register", Map.of("email", "mail." + UUID.randomUUID() + "@example.com",
                "password", "superSecret123", "fullName", "Owner", "organizationName", "Agency"))).toString();
        String token = json.readTree(body).get("accessToken").asText();
        ok(call(token, HttpMethod.POST, "/api/billing/simulate-activation", Map.of("plan", "PRO")));
        return token;
    }

    private long company(String token) throws Exception {
        long id = ok(call(token, HttpMethod.POST, "/api/companies", Map.of("name", "Acme Homes"))).get("id").asLong();
        ok(call(token, HttpMethod.POST, "/api/companies/" + id + "/integrations",
                Map.of("platform", "GOHIGHLEVEL", "apiKey", "demo-key")));
        return id;
    }

    private long generate(String token, long company, String type) throws Exception {
        return ok(call(token, HttpMethod.POST, "/api/companies/" + company + "/assets", Map.of("type", type, "brief", "Free guide")))
                .get("english").get("id").asLong();
    }

    private long approved(String token, long company, String type) throws Exception {
        long id = generate(token, company, type);
        ok(call(token, HttpMethod.POST, "/api/assets/" + id + "/approve", null));
        return id;
    }

    private ResultActions call(String token, HttpMethod method, String path, Object body) throws Exception {
        var req = MockMvcRequestBuilders.request(method, path);
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        return mvc.perform(req);
    }

    private JsonNode ok(ResultActions result) throws Exception {
        String body = result.andExpect(r -> assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString())
                .isBetween(200, 299)).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return body.isEmpty() ? null : json.readTree(body);
    }

    private static Contact contact(String id, String email, String tag, boolean dnd) {
        return new Contact(id, email, List.of(tag), dnd);
    }

    private static void as(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                role, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    // ------------------------------------------------------------------ tests

    @Test
    void anApprovedEmailCarriesItsEbookIntoAGhlTemplateAndATestSend() throws Exception {
        String token = register();
        long company = company(token);
        doReturn(true).when(ghl).isLive(any());
        long email = generate(token, company, "EMAIL");
        long ebook = approved(token, company, "EBOOK");

        // The queue shows the email's subject and preview; nothing can be sent before approval.
        JsonNode queue = ok(call(token, HttpMethod.GET, "/api/approvals?companyId=" + company, null));
        JsonNode item = queue.get(0);
        assertThat(item.get("email").get("subject").asText()).isEqualTo("Your free guide to a calmer decision");
        assertThat(item.get("email").get("preview").asText()).startsWith("Five plain-English steps");
        assertThat(item.get("email").get("problem").isNull()).isTrue();
        call(token, HttpMethod.POST, "/api/assets/" + email + "/email/test", Map.of("email", "me@acme.test"))
                .andExpect(status().isConflict());
        ok(call(token, HttpMethod.POST, "/api/assets/" + email + "/approve", null));

        // The eBook downloads as a real PDF with its title on the cover.
        byte[] pdf = call(token, HttpMethod.GET, "/api/assets/" + ebook + "/ebook.pdf", null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var doc = Loader.loadPDF(pdf)) {
            String text = new PDFTextStripper().getText(doc);
            assertThat(text).contains("Your Three Paths Forward").contains("Acme Homes").contains("Path one: sell directly");
        }

        when(ghlEmail.uploadMedia(eq(company), eq("your-three-paths-forward.pdf"), eq("application/pdf"), any())).thenReturn(MEDIA);
        JsonNode info = ok(call(token, HttpMethod.POST, "/api/assets/" + email + "/email/attach-ebook", Map.of("ebookAssetId", ebook)));
        assertThat(info.get("attachmentUrl").asText()).isEqualTo(MEDIA);

        // An .exe renamed to .pdf is refused by its content; the attached eBook stays.
        mvc.perform(multipart("/api/assets/" + email + "/email/attach-file")
                        .file(new MockMultipartFile("file", "guide.pdf", "application/pdf", "MZ\u0090\u0000fake".getBytes()))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());

        when(ghlEmail.saveTemplate(eq(company), isNull(), any(), contains(MEDIA), startsWith("Five plain-English"))).thenReturn("tpl1");
        when(ghlEmail.saveTemplate(eq(company), eq("tpl1"), any(), contains(MEDIA), any())).thenReturn("tpl1");
        assertThat(ok(call(token, HttpMethod.POST, "/api/assets/" + email + "/email/template", null)).get("ghlTemplateId").asText())
                .isEqualTo("tpl1");
        ok(call(token, HttpMethod.POST, "/api/assets/" + email + "/email/template", null)); // updates the same template
        verify(ghlEmail).saveTemplate(eq(company), eq("tpl1"), any(), any(), any());

        when(ghlEmail.contactByEmail(company, "me@acme.test")).thenReturn(contact("ct0", "me@acme.test", "staff", false));
        when(ghlEmail.send(eq(company), eq("ct0"), eq("[Test] Your free guide to a calmer decision"),
                contains("{{contact.first_name}}"), eq(List.of(MEDIA)), isNull(), eq("asset:" + email))).thenReturn("m0");
        JsonNode test = ok(call(token, HttpMethod.POST, "/api/assets/" + email + "/email/test", Map.of("email", "me@acme.test")));
        assertThat(test.get("status").asText()).isEqualTo("SENT");
        assertThat(test.get("test").asBoolean()).isTrue();
        // A test isn't publishing: the email is still waiting to be sent to a tag.
        assertThat(assets.findById(email).orElseThrow().getStatus().name()).isEqualTo("APPROVED");
    }

    @Test
    void anEmailToATagGoesToEachContactOnceAndCanBeCancelled() throws Exception {
        String token = register();
        long company = company(token);
        doReturn(true).when(ghl).isLive(any());
        long email = approved(token, company, "EMAIL");
        when(ghlEmail.contacts(eq(company), isNull(), anyInt())).thenReturn(new Contacts(List.of(
                contact("a1", "ann@acme.test", "new-lead", false),
                contact("b2", "bob@acme.test", "New-Lead", false),
                contact("c3", "cat@acme.test", "new-lead", true),
                contact("d4", null, "new-lead", false),
                contact("e5", "eve@acme.test", "past-customer", false)), false));

        JsonNode audience = ok(call(token, HttpMethod.POST, "/api/assets/" + email + "/email/audience", Map.of("tag", "new-lead")));
        assertThat(audience.get("recipients").asInt()).isEqualTo(2);
        assertThat(audience.get("doNotEmail").asInt()).isEqualTo(1);
        assertThat(audience.get("noEmail").asInt()).isEqualTo(1);

        Instant at = Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        String path = "/api/assets/" + email + "/email/schedule";
        call(token, HttpMethod.POST, path, Map.of("tag", "new-lead", "scheduleAt", at.toString(), "consent", false))
                .andExpect(status().isBadRequest());
        call(token, HttpMethod.POST, path, Map.of("tag", "new-lead", "scheduleAt", Instant.now().plusSeconds(10).toString(), "consent", true))
                .andExpect(status().isBadRequest());
        call(token, HttpMethod.POST, path, Map.of("tag", "nobody", "scheduleAt", at.toString(), "consent", true))
                .andExpect(status().isBadRequest());

        when(ghlEmail.send(eq(company), eq("a1"), eq("Your free guide to a calmer decision"), any(), eq(List.of()), eq(at),
                eq("asset:" + email))).thenReturn("m1");
        when(ghlEmail.send(eq(company), eq("b2"), any(), any(), any(), eq(at), any()))
                .thenThrow(new GhlPostUnconfirmedException(new GhlApiException(0, "Could not reach GoHighLevel")));
        int before = published.events.size();
        call(token, HttpMethod.POST, path, Map.of("tag", "new-lead", "scheduleAt", at.toString(), "consent", true))
                .andExpect(status().isAccepted());

        JsonNode[] sends = new JsonNode[1];
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            sends[0] = ok(call(token, HttpMethod.GET, "/api/assets/" + email + "/email/sends", null));
            assertThat(sends[0].get("deployment").get("status").asText()).isEqualTo("ACCEPTED");
        });
        JsonNode d = sends[0].get("deployment");
        assertThat(d.get("recipients").asInt()).isEqualTo(2);
        assertThat(d.get("scheduledCount").asInt()).isEqualTo(1);
        assertThat(d.get("unconfirmedCount").asInt()).isEqualTo(1);
        assertThat(d.get("audienceTag").asText()).isEqualTo("new-lead");
        // Each contact is asked for exactly once, and the unanswered one isn't tried again.
        verify(ghlEmail, times(1)).send(eq(company), eq("a1"), any(), any(), any(), any(), any());
        verify(ghlEmail, times(1)).send(eq(company), eq("b2"), any(), any(), any(), any(), any());
        verify(ghlEmail, never()).send(eq(company), eq("c3"), any(), any(), any(), any(), any());
        assertThat(assets.findById(email).orElseThrow().getStatus().name()).isEqualTo("DEPLOYED");
        assertThat(published.events.stream().skip(before)).anyMatch(e -> e.assetId() == email && e.goesOutAt().equals(at));

        call(token, HttpMethod.POST, path, Map.of("tag", "new-lead", "scheduleAt", at.toString(), "consent", true))
                .andExpect(status().isConflict());
        // Old publish route is closed for emails.
        call(token, HttpMethod.POST, "/api/assets/" + email + "/deploy", Map.of("platform", "GOHIGHLEVEL"))
                .andExpect(status().isConflict());

        JsonNode afterCancel = ok(call(token, HttpMethod.POST, "/api/assets/" + email + "/email/cancel", null));
        verify(ghlEmail).cancel(company, "m1");
        assertThat(afterCancel.get("latest").findValuesAsText("status")).contains("CANCELLED", "UNCONFIRMED");
        // The unconfirmed one may still go out, so the email stays published.
        assertThat(assets.findById(email).orElseThrow().getStatus().name()).isEqualTo("DEPLOYED");
    }

    @Test
    void cancellingEverythingLetsTheEmailBeScheduledAgainAndTheCapIsEnforced() throws Exception {
        String token = register();
        long company = company(token);
        doReturn(true).when(ghl).isLive(any());
        long email = approved(token, company, "EMAIL");
        when(ghlEmail.contacts(eq(company), isNull(), anyInt())).thenReturn(new Contacts(List.of(
                contact("a1", "ann@acme.test", "vip", false)), false));
        when(ghlEmail.send(anyLong(), anyString(), any(), any(), any(), any(), any())).thenReturn("m1");
        Instant at = Instant.now().plus(1, ChronoUnit.DAYS);
        String path = "/api/assets/" + email + "/email/schedule";
        call(token, HttpMethod.POST, path, Map.of("tag", "vip", "scheduleAt", at.toString(), "consent", true))
                .andExpect(status().isAccepted());
        await().atMost(Duration.ofSeconds(10)).until(() -> assets.findById(email).orElseThrow().getStatus().name().equals("DEPLOYED"));

        ok(call(token, HttpMethod.POST, "/api/assets/" + email + "/email/cancel", null));
        assertThat(assets.findById(email).orElseThrow().getStatus().name()).isEqualTo("APPROVED");

        // More contacts than the cap: refused, with the template route suggested.
        List<Contact> many = new java.util.ArrayList<>();
        for (int i = 0; i < 501; i++) many.add(contact("c" + i, "c" + i + "@acme.test", "vip", false));
        when(ghlEmail.contacts(eq(company), isNull(), anyInt())).thenReturn(new Contacts(many, false));
        String error = call(token, HttpMethod.POST, path, Map.of("tag", "vip", "scheduleAt", at.toString(), "consent", true))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        assertThat(error).contains("at most 500").contains("template");
    }

    @Test
    void anEmailWithoutASubjectCantBeSent() throws Exception {
        String token = register();
        long company = company(token);
        doReturn(true).when(ghl).isLive(any());
        long email = generate(token, company, "EMAIL");
        ok(call(token, HttpMethod.PUT, "/api/assets/" + email + "/content", Map.of("body", "Hello there, no subject line here.")));
        ok(call(token, HttpMethod.POST, "/api/assets/" + email + "/approve", null));
        String error = call(token, HttpMethod.POST, "/api/assets/" + email + "/email/template", null)
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        assertThat(error).contains("no subject line");
        verify(ghlEmail, never()).saveTemplate(anyLong(), any(), any(), any(), any());
    }

    @Test
    void demoConnectionsSimulateEveryStep() throws Exception {
        String token = register();
        long company = company(token);
        long email = approved(token, company, "EMAIL");
        JsonNode tags = ok(call(token, HttpMethod.GET, "/api/companies/" + company + "/ghl-tags", null));
        assertThat(tags.get("live").asBoolean()).isFalse();
        assertThat(tags.get("tags").get(0).asText()).isEqualTo("new-lead");
        JsonNode audience = ok(call(token, HttpMethod.POST, "/api/assets/" + email + "/email/audience", Map.of("tag", "new-lead")));
        assertThat(audience.get("recipients").asInt()).isEqualTo(3);
        call(token, HttpMethod.POST, "/api/assets/" + email + "/email/schedule",
                Map.of("tag", "new-lead", "scheduleAt", Instant.now().plus(1, ChronoUnit.HOURS).toString(), "consent", true))
                .andExpect(status().isAccepted());
        await().atMost(Duration.ofSeconds(10)).until(() -> assets.findById(email).orElseThrow().getStatus().name().equals("DEPLOYED"));
        verify(ghlEmail, never()).send(anyLong(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void anotherAgencyGetsNotFoundAndOnlyOwnersAndAdminsPublish() throws Exception {
        String token = register();
        long company = company(token);
        long email = approved(token, company, "EMAIL");
        long ebook = approved(token, company, "EBOOK");
        String other = register();

        String a = "/api/assets/" + email + "/email/";
        call(other, HttpMethod.GET, "/api/assets/" + ebook + "/ebook.pdf", null).andExpect(status().isNotFound());
        call(other, HttpMethod.GET, "/api/companies/" + company + "/ghl-tags", null).andExpect(status().isNotFound());
        call(other, HttpMethod.POST, a + "attach-ebook", Map.of("ebookAssetId", ebook)).andExpect(status().isNotFound());
        call(other, HttpMethod.DELETE, a + "attachment", null).andExpect(status().isNotFound());
        call(other, HttpMethod.POST, a + "template", null).andExpect(status().isNotFound());
        call(other, HttpMethod.POST, a + "test", Map.of("email", "x@y.test")).andExpect(status().isNotFound());
        call(other, HttpMethod.POST, a + "audience", Map.of("tag", "new-lead")).andExpect(status().isNotFound());
        call(other, HttpMethod.POST, a + "schedule", Map.of("tag", "new-lead",
                "scheduleAt", Instant.now().plus(1, ChronoUnit.DAYS).toString(), "consent", true)).andExpect(status().isNotFound());
        call(other, HttpMethod.GET, a + "sends", null).andExpect(status().isNotFound());
        call(other, HttpMethod.POST, a + "cancel", null).andExpect(status().isNotFound());
        mvc.perform(multipart(a + "attach-file").file(new MockMultipartFile("file", "g.pdf", "application/pdf", "%PDF-1.4".getBytes()))
                .header("Authorization", "Bearer " + other)).andExpect(status().isNotFound());
        // Another customer's eBook can't be attached either.
        long otherCompany = company(other);
        long otherEbook = approved(other, otherCompany, "EBOOK");
        call(token, HttpMethod.POST, a + "attach-ebook", Map.of("ebookAssetId", otherEbook)).andExpect(status().isNotFound());

        TenantContext.set(assets.findById(email).orElseThrow().getTenantId(), null);
        for (String role : List.of("STRATEGIST", "ANALYST")) {
            as(role);
            assertThatThrownBy(() -> publisher.saveTemplate(email)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> publisher.sendTest(email, "x@y.test")).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> publisher.audience(email, "vip")).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> publisher.cancel(email)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> publisher.attachEbook(email, ebook)).isInstanceOf(AccessDeniedException.class);
        }
        as("STRATEGIST");
        assertThat(publisher.ebookPdf(ebook).bytes()).startsWith((byte) '%', (byte) 'P', (byte) 'D', (byte) 'F');
        as("ANALYST");
        assertThatThrownBy(() -> publisher.ebookPdf(ebook)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void anEmailSequenceIsSplitIntoEmailDraftsOnceAndUnknownPlaceholdersAreFlagged() throws Exception {
        String token = register();
        long company = company(token);
        long sequence = generate(token, company, "EMAIL_SEQUENCE");
        ok(call(token, HttpMethod.PUT, "/api/assets/" + sequence + "/content", Map.of("body", """
                Here's the sequence.

                **Email 1 — Subject: Quick check-in on {PropertyAddress}**
                Hi {FirstName},

                Just checking in.

                ---

                ## Email 2 (Day 3)
                Subject: A question for you, {First Name}
                Send: Day 3
                Hi {FirstName},

                One question.

                Button: Book a call
                """)));

        JsonNode split = ok(call(token, HttpMethod.POST, "/api/assets/" + sequence + "/split-emails", null));
        assertThat(split.get("emails")).hasSize(2);
        long first = split.get("emails").get(0).get("id").asLong();
        long second = split.get("emails").get(1).get("id").asLong();
        assertThat(split.get("emails").get(0).get("type").asText()).isEqualTo("EMAIL");
        assertThat(split.get("emails").get(0).get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(split.get("emails").get(0).get("title").asText()).isEqualTo("Email 1 of 2 — Quick check-in on {PropertyAddress}");

        // The waiting queue shows both, and flags the placeholder GHL has no field for.
        JsonNode queue = ok(call(token, HttpMethod.GET, "/api/approvals?companyId=" + company, null));
        JsonNode one = null, two = null;
        for (JsonNode item : queue) {
            if (item.get("asset").get("id").asLong() == first) one = item;
            if (item.get("asset").get("id").asLong() == second) two = item;
        }
        assertThat(one.get("email").get("problem").asText()).contains("{PropertyAddress}");
        assertThat(two.get("email").get("problem").isNull()).isTrue();
        assertThat(two.get("email").get("buttonText").asText()).isEqualTo("Book a call");

        // Placeholders GHL knows become its merge fields in what is sent; the planning note is gone.
        ok(call(token, HttpMethod.POST, "/api/assets/" + second + "/approve", null));
        EmailRenderer.Rendered rendered = renderer.render(assets.findById(second).orElseThrow());
        assertThat(rendered.subject()).isEqualTo("A question for you, {{contact.first_name}}");
        assertThat(rendered.html()).contains("Hi {{contact.first_name}},").doesNotContain("Day 3").doesNotContain("{FirstName}");
        // The unknown one can't be sent until it is edited.
        ok(call(token, HttpMethod.POST, "/api/assets/" + first + "/approve", null));
        call(token, HttpMethod.POST, "/api/assets/" + first + "/email/template", null).andExpect(status().isBadRequest());

        // Only once, only sequences, only this agency, only owners and admins.
        call(token, HttpMethod.POST, "/api/assets/" + sequence + "/split-emails", null).andExpect(status().isConflict());
        call(token, HttpMethod.POST, "/api/assets/" + second + "/split-emails", null).andExpect(status().isBadRequest());
        String other = register();
        call(other, HttpMethod.POST, "/api/assets/" + sequence + "/split-emails", null).andExpect(status().isNotFound());
        TenantContext.set(assets.findById(sequence).orElseThrow().getTenantId(), null);
        as("STRATEGIST");
        assertThatThrownBy(() -> approvals.splitSequence(sequence)).isInstanceOf(AccessDeniedException.class);

        // The generic Publish route explains where a sequence goes instead of failing vaguely.
        SecurityContextHolder.clearContext();
        ok(call(token, HttpMethod.POST, "/api/assets/" + sequence + "/approve", null));
        String refused = call(token, HttpMethod.POST, "/api/assets/" + sequence + "/deploy", Map.of("platform", "GOHIGHLEVEL"))
                .andExpect(status().isConflict()).andReturn().getResponse().getContentAsString();
        assertThat(refused).contains("Split the sequence into single emails");
    }
}
