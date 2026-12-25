package com.cmo2.assets;

import com.cmo2.ai.AiService;
import com.cmo2.assets.domain.AssetStatus;
import com.cmo2.assets.dto.AssetDtos.WebsitePageMarkRequest;
import com.cmo2.assets.events.AssetPublishedEvent;
import com.cmo2.assets.repository.AssetRepository;
import com.cmo2.assets.website.WebsitePublisher;
import com.cmo2.integrations.gohighlevel.GhlForms;
import com.cmo2.integrations.gohighlevel.GoHighLevelConnector;
import com.cmo2.shared.security.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Websites through the real API: six AI-written pages plus CMO²'s Thank you and Privacy Policy
 * pages in one draft; after approval, a preview, GHL blocks, a ZIP, the Contact page's GHL form,
 * and the paste checklist that publishes the site. GHL's forms are a mocked {@link GhlForms}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class WebsiteFlowTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    AssetRepository assets;
    @Autowired
    WebsitePublisher websites;
    @Autowired
    Published published;

    @MockBean
    GhlForms ghlForms;
    @SpyBean
    GoHighLevelConnector ghl;
    @SpyBean
    AiService ai;

    @TestConfiguration
    static class Events {
        @Bean
        Published websitePublished() {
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

    private String register() throws Exception {
        String token = ok(call(null, HttpMethod.POST, "/api/auth/register", Map.of("email", "site." + UUID.randomUUID() + "@example.com",
                "password", "superSecret123", "fullName", "Owner", "organizationName", "Agency"))).get("accessToken").asText();
        ok(call(token, HttpMethod.POST, "/api/billing/simulate-activation", Map.of("plan", "PRO")));
        return token;
    }

    private long company(String token) throws Exception {
        long id = ok(call(token, HttpMethod.POST, "/api/companies", Map.of("name", "Acme Fitness"))).get("id").asLong();
        ok(call(token, HttpMethod.POST, "/api/companies/" + id + "/integrations", Map.of("platform", "GOHIGHLEVEL", "apiKey", "demo-key")));
        return id;
    }

    private long draft(String token, long company) throws Exception {
        return ok(call(token, HttpMethod.POST, "/api/companies/" + company + "/assets",
                Map.of("type", "WEBSITE", "brief", "Focus on personal training"))).get("english").get("id").asLong();
    }

    private ResultActions call(String token, HttpMethod method, String path, Object body) throws Exception {
        var req = MockMvcRequestBuilders.request(method, path);
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        return mvc.perform(req);
    }

    private MockHttpServletResponse okResponse(ResultActions result) throws Exception {
        return result.andExpect(r -> assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString())
                .isBetween(200, 299)).andReturn().getResponse();
    }

    private JsonNode ok(ResultActions result) throws Exception {
        String body = okResponse(result).getContentAsString(StandardCharsets.UTF_8);
        return body.isEmpty() ? null : json.readTree(body);
    }

    private String html(String token, String path) throws Exception {
        return okResponse(call(token, HttpMethod.GET, path, null)).getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void aWebsiteIsWrittenPreviewedDownloadedAndPublishedWhenEveryPageIsPasted() throws Exception {
        String token = register();
        long company = company(token);
        doReturn(true).when(ghl).isLive(any());
        when(ghlForms.forms(company)).thenReturn(List.of(new GhlForms.Form("form1", "Contact form")));

        long site = draft(token, company);
        verify(ai, times(6)).generate(any());
        String w = "/api/assets/" + site + "/website/";
        call(token, HttpMethod.GET, w + "options", null).andExpect(status().isConflict());
        ok(call(token, HttpMethod.POST, "/api/assets/" + site + "/approve", null));
        // Websites have no Spanish copy.
        assertThat(assets.findByParentAssetId(site)).isEmpty();

        JsonNode options = ok(call(token, HttpMethod.GET, w + "options", null));
        assertThat(options.get("problem").isNull()).isTrue();
        assertThat(options.get("live").asBoolean()).isTrue();
        List<String> paths = new ArrayList<>();
        options.get("pages").forEach(p -> paths.add(p.get("path").asText()));
        assertThat(paths).containsExactly("/", "/services", "/about", "/contact", "/faq", "/get-started", "/thank-you", "/privacy-policy");
        assertThat(options.get("pastedCount").asInt()).isZero();
        assertThat(options.get("forms").get(0).get("name").asText()).isEqualTo("Contact form");
        assertThat(options.get("privacyTemplate").asBoolean()).isTrue();
        assertThat(options.get("accent").asText()).isEqualTo("#4f46e5");

        // The home page as a file, as a GHL block, and the preview of the whole site.
        var file = okResponse(call(token, HttpMethod.GET, w + "pages/0?mode=full", null));
        assertThat(file.getHeader("Content-Security-Policy")).isEqualTo("sandbox");
        String full = file.getContentAsString(StandardCharsets.UTF_8);
        assertThat(full).startsWith("<!DOCTYPE html>").contains("<title>Personal training that fits your life</title>",
                "href=\"services.html\"", "type=\"application/ld+json\"", "\"@type\":\"LocalBusiness\"");
        String block = html(token, w + "pages/0?mode=ghl");
        assertThat(block).startsWith("<style>").contains("class=\"cmo2-site\"", "href=\"/services\"", "href=\"/contact\"")
                .doesNotContain("<html");
        assertThat(html(token, w + "pages/1?mode=preview")).contains("id=\"p-services\"", "href=\"#p-about\"");
        call(token, HttpMethod.GET, w + "pages/8?mode=full", null).andExpect(status().isNotFound());
        call(token, HttpMethod.GET, w + "pages/0?mode=pdf", null).andExpect(status().isBadRequest());

        // The ZIP: one file per page and the README.
        byte[] zip = okResponse(call(token, HttpMethod.GET, "/api/assets/" + site + "/website.zip", null)).getContentAsByteArray();
        List<String> entries = new ArrayList<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) entries.add(e.getName());
        }
        assertThat(entries).containsExactly("index.html", "services.html", "about.html", "contact.html", "faq.html",
                "get-started.html", "thank-you.html", "privacy-policy.html", "README.txt");

        // The look: checked, then the chosen GHL form sits on the Contact page.
        call(token, HttpMethod.PUT, w + "settings", Map.of("accent", "red")).andExpect(status().isBadRequest());
        call(token, HttpMethod.PUT, w + "settings", Map.of("formUrl", "http://example.com/form")).andExpect(status().isBadRequest());
        call(token, HttpMethod.PUT, w + "settings", Map.of("formId", "nope")).andExpect(status().isBadRequest());
        JsonNode saved = ok(call(token, HttpMethod.PUT, w + "settings", Map.of("accent", "#0EA5E9", "formId", "form1")));
        assertThat(saved.get("accent").asText()).isEqualTo("#0ea5e9");
        assertThat(saved.get("formName").asText()).isEqualTo("Contact form");
        assertThat(html(token, w + "pages/3?mode=ghl")).contains("--accent:#0ea5e9",
                "<iframe class=\"s-form\" src=\"https://api.leadconnectorhq.com/widget/form/form1\"");
        assertThat(html(token, w + "pages/0?mode=ghl")).doesNotContain("<iframe");
        assertThat(html(token, w + "pages/3?mode=preview")).doesNotContain("<iframe").contains("Contact form");

        // The checklist: a bad link is refused; the last page pasted publishes the website.
        call(token, HttpMethod.PUT, w + "pages/0", Map.of("pasted", true, "liveUrl", "http://acme.example")).andExpect(status().isBadRequest());
        for (int i = 0; i < 7; i++) {
            ok(call(token, HttpMethod.PUT, w + "pages/" + i, Map.of("pasted", true, "liveUrl", "https://acme.example/p" + i)));
        }
        assertThat(assets.findById(site).orElseThrow().getStatus()).isEqualTo(AssetStatus.APPROVED);
        assertThat(published.events).noneMatch(e -> e.assetId().equals(site));
        JsonNode done = ok(call(token, HttpMethod.PUT, w + "pages/7", Map.of("pasted", true)));
        assertThat(done.get("pastedCount").asInt()).isEqualTo(8);
        assertThat(done.get("published").asBoolean()).isTrue();
        assertThat(done.get("pages").get(0).get("liveUrl").asText()).isEqualTo("https://acme.example/p0");
        assertThat(assets.findById(site).orElseThrow().getStatus()).isEqualTo(AssetStatus.DEPLOYED);
        assertThat(published.events).anyMatch(e -> e.assetId().equals(site));

        // The generic publish refuses websites; they aren't translated.
        call(token, HttpMethod.POST, "/api/assets/" + site + "/deploy", Map.of("platform", "GOHIGHLEVEL")).andExpect(status().isConflict());
        call(token, HttpMethod.POST, "/api/assets/" + site + "/translate", null).andExpect(status().isConflict());
    }

    @Test
    void anotherAgencyGetsNotFoundAndOnlyOwnersAndAdminsUseTheWebsite() throws Exception {
        String token = register();
        long company = company(token);
        long site = draft(token, company);
        ok(call(token, HttpMethod.POST, "/api/assets/" + site + "/approve", null));
        String w = "/api/assets/" + site + "/website/";

        String other = register();
        call(other, HttpMethod.GET, w + "options", null).andExpect(status().isNotFound());
        call(other, HttpMethod.GET, w + "pages/0?mode=full", null).andExpect(status().isNotFound());
        call(other, HttpMethod.GET, "/api/assets/" + site + "/website.zip", null).andExpect(status().isNotFound());
        call(other, HttpMethod.PUT, w + "settings", Map.of("accent", "#000000")).andExpect(status().isNotFound());
        call(other, HttpMethod.PUT, w + "pages/0", Map.of("pasted", true)).andExpect(status().isNotFound());

        // Demo connection: demo forms are listed.
        JsonNode options = ok(call(token, HttpMethod.GET, w + "options", null));
        assertThat(options.get("live").asBoolean()).isFalse();
        assertThat(options.get("forms").size()).isEqualTo(2);

        TenantContext.set(assets.findById(site).orElseThrow().getTenantId(), null);
        for (String role : List.of("STRATEGIST", "ANALYST")) {
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                    role, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
            assertThatThrownBy(() -> websites.options(site)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> websites.zip(site)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> websites.markPage(site, 0, new WebsitePageMarkRequest(true, null)))
                    .isInstanceOf(AccessDeniedException.class);
        }
    }
}
