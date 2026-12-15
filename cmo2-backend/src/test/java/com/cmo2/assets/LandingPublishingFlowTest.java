package com.cmo2.assets;

import com.cmo2.assets.landing.LandingPublisher;
import com.cmo2.assets.repository.AssetRepository;
import com.cmo2.customers.service.CustomerProfileService;
import com.cmo2.integrations.gohighlevel.GhlEmail;
import com.cmo2.integrations.gohighlevel.GhlEmail.Contact;
import com.cmo2.integrations.gohighlevel.GhlEmail.Contacts;
import com.cmo2.integrations.gohighlevel.GoHighLevelConnector;
import com.cmo2.shared.security.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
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

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Landing pages through the real API: the customer's logo goes to GHL media; an approved landing
 * page downloads as a branded, script-free web page, copies as a funnel fragment, uploads to GHL
 * media, takes a funnel page link, and is emailed (template, test, tag) with its button pointing to
 * that page. GHL itself is a mocked {@link GhlEmail}; the connection is treated as live.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LandingPublishingFlowTest {

    private static final String LOGO = "https://media.test/acme-logo.png";
    private static final String PAGE = "https://media.test/know-your-options.html";
    private static final String FUNNEL = "https://acme.test/offer";
    /** The first bytes of a PNG: enough for the content check. */
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0};

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    AssetRepository assets;
    @Autowired
    LandingPublisher landing;
    @Autowired
    CustomerProfileService profiles;

    @MockBean
    GhlEmail ghlEmail;
    @SpyBean
    GoHighLevelConnector ghl;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    private String register() throws Exception {
        String token = ok(call(null, HttpMethod.POST, "/api/auth/register", Map.of("email", "lp." + UUID.randomUUID() + "@example.com",
                "password", "superSecret123", "fullName", "Owner", "organizationName", "Agency"))).get("accessToken").asText();
        ok(call(token, HttpMethod.POST, "/api/billing/simulate-activation", Map.of("plan", "PRO")));
        return token;
    }

    private long company(String token) throws Exception {
        long id = ok(call(token, HttpMethod.POST, "/api/companies", Map.of("name", "Acme Homes", "website", "acme.test"))).get("id").asLong();
        ok(call(token, HttpMethod.POST, "/api/companies/" + id + "/integrations", Map.of("platform", "GOHIGHLEVEL", "apiKey", "demo-key")));
        return id;
    }

    private long approvedLanding(String token, long company) throws Exception {
        long id = ok(call(token, HttpMethod.POST, "/api/companies/" + company + "/assets",
                Map.of("type", "LANDING_PAGE", "brief", "Lead page"))).get("english").get("id").asLong();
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
                .isBetween(200, 299)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return body.isEmpty() ? null : json.readTree(body);
    }

    private ResultActions logo(String token, long company, byte[] bytes) throws Exception {
        return mvc.perform(multipart("/api/companies/" + company + "/profile/logo")
                .file(new MockMultipartFile("file", "Acme Logo!.png", "image/png", bytes))
                .header("Authorization", "Bearer " + token));
    }

    private static void as(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                role, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void anApprovedLandingPageIsAWebPageAndAnEmailWithTheLogo() throws Exception {
        String token = register();
        long company = company(token);
        doReturn(true).when(ghl).isLive(any());

        // The logo is checked by content and stored in the customer's GHL media.
        logo(token, company, "MZ not an image".getBytes()).andExpect(status().isBadRequest());
        when(ghlEmail.uploadMedia(eq(company), eq("Acme Logo.png"), eq("image/png"), any())).thenReturn(LOGO);
        JsonNode profile = ok(logo(token, company, PNG));
        assertThat(profile.get("logoUrl").asText()).isEqualTo(LOGO);

        long page = approvedLanding(token, company);
        // The generic Publish route points to the panel.
        String refused = call(token, HttpMethod.POST, "/api/assets/" + page + "/deploy", Map.of("platform", "GOHIGHLEVEL"))
                .andExpect(status().isConflict()).andReturn().getResponse().getContentAsString();
        assertThat(refused).contains("landing page panel");
        JsonNode item = ok(call(token, HttpMethod.GET, "/api/approvals?companyId=" + company + "&status=APPROVED", null)).get(0);
        assertThat(item.get("email").get("subject").asText()).isEqualTo("A clear answer for your property, in one call");
        assertThat(item.get("email").get("logoUrl").asText()).isEqualTo(LOGO);
        assertThat(item.get("email").get("problem").isNull()).isTrue();

        // A branded, script-free web page that downloads; and a fragment for a GHL funnel.
        var download = call(token, HttpMethod.GET, "/api/assets/" + page + "/landing.html", null)
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(download.getHeader("Content-Disposition")).contains("know-your-options-before-the-deadline-does.html");
        String html = download.getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains(LOGO).contains("href=\"https://acme.test\"").contains("Know your options before the deadline does")
                .contains("Book a free call").doesNotContain("<script");
        assertThat(ok(call(token, HttpMethod.GET, "/api/assets/" + page + "/landing/fragment", null)).get("html").asText())
                .startsWith("<style>").contains("cmo2-lp").contains(LOGO);

        // Into GHL media as a PDF (GHL refuses .html files): its link becomes the page link.
        when(ghlEmail.uploadMedia(eq(company), eq("know-your-options-before-the-deadline-does.pdf"), eq("application/pdf"),
                argThat(b -> new String(b, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-")))).thenReturn(PAGE);
        JsonNode uploaded = ok(call(token, HttpMethod.POST, "/api/assets/" + page + "/landing/upload", null));
        assertThat(uploaded.get("pageUrl").asText()).isEqualTo(PAGE);
        assertThat(uploaded.get("pageSource").asText()).isEqualTo("GHL_MEDIA");

        // Or a GHL funnel page it was pasted into: https only.
        call(token, HttpMethod.PUT, "/api/assets/" + page + "/landing/link", Map.of("url", "http://acme.test/offer"))
                .andExpect(status().isBadRequest());
        call(token, HttpMethod.PUT, "/api/assets/" + page + "/landing/link", Map.of("url", "javascript:alert(1)"))
                .andExpect(status().isBadRequest());
        JsonNode linked = ok(call(token, HttpMethod.PUT, "/api/assets/" + page + "/landing/link", Map.of("url", FUNNEL)));
        assertThat(linked.get("pageSource").asText()).isEqualTo("FUNNEL");

        // Emailed like any approved email: the button goes to the page, the logo is on top.
        when(ghlEmail.saveTemplate(eq(company), isNull(), any(), argThat(h -> h.contains("href=\"" + FUNNEL + "\"") && h.contains(LOGO)),
                any())).thenReturn("tpl9");
        assertThat(ok(call(token, HttpMethod.POST, "/api/assets/" + page + "/email/template", null)).get("ghlTemplateId").asText())
                .isEqualTo("tpl9");
        when(ghlEmail.contactByEmail(company, "me@acme.test")).thenReturn(new Contact("ct0", "me@acme.test", List.of(), false));
        when(ghlEmail.send(eq(company), eq("ct0"), eq("[Test] A clear answer for your property, in one call"),
                contains("View this page online"), eq(List.of()), isNull(), eq("asset:" + page))).thenReturn("m0");
        assertThat(ok(call(token, HttpMethod.POST, "/api/assets/" + page + "/email/test", Map.of("email", "me@acme.test")))
                .get("status").asText()).isEqualTo("SENT");
        // A landing page carries no eBook.
        call(token, HttpMethod.POST, "/api/assets/" + page + "/email/attach-ebook", Map.of("ebookAssetId", page))
                .andExpect(status().isBadRequest());

        // Scheduled to a tag: one email per contact, then the page counts as published.
        when(ghlEmail.contacts(eq(company), isNull(), anyInt())).thenReturn(new Contacts(List.of(
                new Contact("c1", "a@x.test", List.of("new-lead"), false),
                new Contact("c2", "b@x.test", List.of("new-lead"), true)), false));
        when(ghlEmail.send(anyLong(), eq("c1"), any(), contains(FUNNEL), any(), any(), eq("asset:" + page))).thenReturn("m1");
        ok(call(token, HttpMethod.POST, "/api/assets/" + page + "/email/schedule", Map.of("tag", "new-lead",
                "scheduleAt", Instant.now().plus(1, ChronoUnit.DAYS).toString(), "consent", true)));
        await().atMost(Duration.ofSeconds(10)).until(() -> assets.findById(page).orElseThrow().getStatus().name().equals("DEPLOYED"));
        verify(ghlEmail).send(anyLong(), eq("c1"), any(), any(), any(), any(), eq("asset:" + page));

    }

    @Test
    void anotherAgencyGetsNotFoundAndOnlyOwnersAndAdminsChangeIt() throws Exception {
        String token = register();
        long company = company(token);
        long page = approvedLanding(token, company);
        String other = register();
        String a = "/api/assets/" + page;
        call(other, HttpMethod.GET, a + "/landing.html", null).andExpect(status().isNotFound());
        call(other, HttpMethod.GET, a + "/landing/fragment", null).andExpect(status().isNotFound());
        call(other, HttpMethod.POST, a + "/landing/upload", null).andExpect(status().isNotFound());
        call(other, HttpMethod.PUT, a + "/landing/link", Map.of("url", FUNNEL)).andExpect(status().isNotFound());
        logo(other, company, PNG).andExpect(status().isNotFound());
        call(other, HttpMethod.DELETE, "/api/companies/" + company + "/profile/logo", null).andExpect(status().isNotFound());

        // Demo connection: the logo upload is simulated, and it can be removed.
        assertThat(ok(logo(token, company, PNG)).get("logoUrl").asText()).startsWith("https://demo.cmo2.invalid/media/");
        assertThat(ok(call(token, HttpMethod.DELETE, "/api/companies/" + company + "/profile/logo", null)).get("logoUrl").isNull()).isTrue();

        TenantContext.set(assets.findById(page).orElseThrow().getTenantId(), null);
        for (String role : List.of("STRATEGIST", "ANALYST")) {
            as(role);
            assertThatThrownBy(() -> landing.uploadToMedia(page)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> landing.setPageLink(page, FUNNEL)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> landing.html(page)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> profiles.removeLogo(company)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> profiles.uploadLogo(company, new MockMultipartFile("file", "l.png", "image/png", PNG)))
                    .isInstanceOf(AccessDeniedException.class);
        }
    }
}
