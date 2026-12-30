package com.cmo2.customers;

import com.cmo2.customers.dto.LeadCaptureDtos.LeadCaptureRequest;
import com.cmo2.customers.service.LeadCaptureService;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlForms;
import com.cmo2.integrations.gohighlevel.GoHighLevelConnector;
import com.cmo2.shared.audit.AuditEntryRepository;
import com.cmo2.shared.security.TenantContext;
import com.cmo2.tenancy.repository.CompanyRepository;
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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The customer's lead capture link through the real API: GHL form (chosen or pasted), ManyChat link, or none. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LeadCaptureFlowTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    LeadCaptureService capture;
    @Autowired
    CompanyRepository companies;
    @Autowired
    AuditEntryRepository auditEntries;

    @MockBean
    GhlForms ghlForms;
    @SpyBean
    GoHighLevelConnector ghl;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    private String register() throws Exception {
        String token = ok(call(null, HttpMethod.POST, "/api/auth/register", Map.of("email", "capture." + UUID.randomUUID() + "@example.com",
                "password", "superSecret123", "fullName", "Owner", "organizationName", "Agency"))).get("accessToken").asText();
        ok(call(token, HttpMethod.POST, "/api/billing/simulate-activation", Map.of("plan", "PRO")));
        return token;
    }

    private long company(String token, boolean ghlConnection) throws Exception {
        long id = ok(call(token, HttpMethod.POST, "/api/companies", Map.of("name", "Acme Fitness " + UUID.randomUUID().toString().substring(0, 6)))).get("id").asLong();
        if (ghlConnection) {
            ok(call(token, HttpMethod.POST, "/api/companies/" + id + "/integrations", Map.of("platform", "GOHIGHLEVEL", "apiKey", "demo-key")));
        }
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

    private static Map<String, Object> body(String mode, String formId, String formUrl, String manyChatUrl) {
        Map<String, Object> b = new HashMap<>();
        b.put("mode", mode);
        b.put("formId", formId);
        b.put("formUrl", formUrl);
        b.put("manyChatUrl", manyChatUrl);
        return b;
    }

    @Test
    void aLiveFormAPastedLinkOrAManyChatLinkCanBeTheCaptureLink() throws Exception {
        String token = register();
        long company = company(token, true);
        String path = "/api/companies/" + company + "/lead-capture";
        doReturn(true).when(ghl).isLive(any());
        when(ghlForms.forms(company)).thenReturn(List.of(new GhlForms.Form("form123", "Free guide")));

        JsonNode none = ok(call(token, HttpMethod.GET, path, null));
        assertThat(none.get("mode").asText()).isEqualTo("NONE");
        assertThat(none.get("exampleLink").isNull()).isTrue();
        assertThat(none.get("live").asBoolean()).isTrue();
        assertThat(none.get("forms").get(0).get("name").asText()).isEqualTo("Free guide");
        assertThat(none.get("ghlRecipe")).isNotEmpty();
        assertThat(none.get("manyChatRecipe").toString()).contains("Inbound Webhook", "$0.01");

        JsonNode form = ok(call(token, HttpMethod.PUT, path, body("GHL_FORM", "form123", null, null)));
        assertThat(form.get("mode").asText()).isEqualTo("GHL_FORM");
        assertThat(form.get("formName").asText()).isEqualTo("Free guide");
        assertThat(form.get("exampleLink").asText())
                .isEqualTo("https://api.leadconnectorhq.com/widget/form/form123?utm_source=sms&utm_campaign=example-campaign");
        assertThat(ok(call(token, HttpMethod.GET, path, null)).get("formId").asText()).isEqualTo("form123");
        assertThat(auditEntries.findAll()).anyMatch(e -> "LEAD_CAPTURE_CHANGED".equals(e.getAction())
                && String.valueOf(company).equals(e.getEntityId()) && e.getDetail().contains("form123"));

        // Refused: both a form and a link, a form that isn't in the sub-account, a non-https link, a bad mode.
        call(token, HttpMethod.PUT, path, body("GHL_FORM", "form123", "https://forms.acme.com/f", null)).andExpect(status().isBadRequest());
        call(token, HttpMethod.PUT, path, body("GHL_FORM", "other", null, null)).andExpect(status().isBadRequest());
        call(token, HttpMethod.PUT, path, body("GHL_FORM", "bad id!", null, null)).andExpect(status().isBadRequest());
        call(token, HttpMethod.PUT, path, body("GHL_FORM", null, "http://forms.acme.com/f", null)).andExpect(status().isBadRequest());
        call(token, HttpMethod.PUT, path, body("SOMETHING", null, null, null)).andExpect(status().isBadRequest());
        call(token, HttpMethod.PUT, path, body("MANYCHAT", null, null, "https://example.com/x")).andExpect(status().isBadRequest());
        call(token, HttpMethod.PUT, path, body("MANYCHAT", null, null, null)).andExpect(status().isBadRequest());
        when(ghlForms.forms(company)).thenThrow(new GhlApiException(403, "missing scope"));
        call(token, HttpMethod.PUT, path, body("GHL_FORM", "form123", null, null)).andExpect(status().isBadRequest());
        assertThat(ok(call(token, HttpMethod.GET, path, null)).get("formsProblem").asText()).contains("missing scope");

        JsonNode pasted = ok(call(token, HttpMethod.PUT, path, body("GHL_FORM", null, "https://forms.acme.com/f/1", null)));
        assertThat(pasted.get("exampleLink").asText()).isEqualTo("https://forms.acme.com/f/1?utm_source=sms&utm_campaign=example-campaign");
        assertThat(pasted.get("formId").isNull()).isTrue();

        // ManyChat links are used as they are; the form link is kept for switching back.
        JsonNode mc = ok(call(token, HttpMethod.PUT, path, body("MANYCHAT", null, null, "https://m.me/acmefitness?ref=sms")));
        assertThat(mc.get("exampleLink").asText()).isEqualTo("https://m.me/acmefitness?ref=sms");
        assertThat(mc.get("formUrl").asText()).isEqualTo("https://forms.acme.com/f/1");
        assertThat(mc.get("manyChatConnected").asBoolean()).isFalse();

        assertThat(ok(call(token, HttpMethod.PUT, path, body("NONE", null, null, null))).get("exampleLink").isNull()).isTrue();
    }

    @Test
    void demoAndUnconnectedCustomersStillWork() throws Exception {
        String token = register();
        long demo = company(token, true);
        JsonNode options = ok(call(token, HttpMethod.GET, "/api/companies/" + demo + "/lead-capture", null));
        assertThat(options.get("live").asBoolean()).isFalse();
        assertThat(options.get("forms").get(0).get("id").asText()).isEqualTo("demo-form-contact");
        assertThat(ok(call(token, HttpMethod.PUT, "/api/companies/" + demo + "/lead-capture", body("GHL_FORM", "demo-form-contact", null, null)))
                .get("formName").asText()).isEqualTo("Contact us (demo)");

        long bare = company(token, false);
        String path = "/api/companies/" + bare + "/lead-capture";
        assertThat(ok(call(token, HttpMethod.GET, path, null)).get("formsProblem").asText()).contains("no GoHighLevel connection");
        call(token, HttpMethod.PUT, path, body("GHL_FORM", "form123", null, null)).andExpect(status().isBadRequest());
        assertThat(ok(call(token, HttpMethod.PUT, path, body("GHL_FORM", null, "https://forms.acme.com/f/1", null))).get("mode").asText())
                .isEqualTo("GHL_FORM");
    }

    @Test
    void anotherAgencyGetsNotFoundAndOnlyOwnersAndAdminsChangeIt() throws Exception {
        String token = register();
        long company = company(token, true);
        String other = register();
        String path = "/api/companies/" + company + "/lead-capture";
        call(other, HttpMethod.GET, path, null).andExpect(status().isNotFound());
        call(other, HttpMethod.PUT, path, body("MANYCHAT", null, null, "https://m.me/acme")).andExpect(status().isNotFound());
        assertThat(ok(call(token, HttpMethod.GET, path, null)).get("mode").asText()).isEqualTo("NONE");

        TenantContext.set(companies.findById(company).orElseThrow().getTenantId(), null);
        for (String role : List.of("STRATEGIST", "ANALYST")) {
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                    role, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
            assertThatThrownBy(() -> capture.options(company)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> capture.save(company, new LeadCaptureRequest("NONE", null, null, null)))
                    .isInstanceOf(AccessDeniedException.class);
        }
    }
}
