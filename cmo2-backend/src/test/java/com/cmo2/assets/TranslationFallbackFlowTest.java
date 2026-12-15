package com.cmo2.assets;

import com.cmo2.ai.AiMessages.AiRequest;
import com.cmo2.ai.AiModelTier;
import com.cmo2.ai.provider.StubAiProvider;
import com.cmo2.assets.repository.AssetRepository;
import com.cmo2.assets.service.GenerationService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.security.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A failed Spanish translation keeps the English draft (saved, with the reason returned) and the
 * draft can be translated again later; the agency plan's monthly AI budget is 1,000,000 tokens.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TranslationFallbackFlowTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    GenerationService generation;
    @Autowired
    AssetRepository assets;
    @SpyBean
    StubAiProvider stub;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    private String register() throws Exception {
        String body = """
                {"email":"tr.%s@example.com","password":"superSecret123","fullName":"Owner","organizationName":"Agency"}
                """.formatted(UUID.randomUUID());
        MvcResult res = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn();
        return json.readTree(res.getResponse().getContentAsString()).get("accessToken").asText();
    }

    private long company(String token) throws Exception {
        MvcResult res = mvc.perform(post("/api/companies").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Acme\"}"))
                .andExpect(status().isCreated()).andReturn();
        return json.readTree(res.getResponse().getContentAsString()).get("id").asLong();
    }

    private static boolean translation(AiRequest r) {
        return r != null && r.tier() == AiModelTier.TRANSLATION;
    }

    @Test
    void aFailedTranslationKeepsTheEnglishDraftAndCanBeRetried() throws Exception {
        String token = register();
        long companyId = company(token);

        // The agency plan allows 1,000,000 AI tokens a month.
        MvcResult usage = mvc.perform(get("/api/usage/current").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn();
        assertThat(json.readTree(usage.getResponse().getContentAsString()).get("tokenCeiling").asLong()).isEqualTo(1_000_000L);

        // The translation provider fails once (as OpenAI did with a 404).
        doThrow(new ApiException(HttpStatus.BAD_GATEWAY, "OpenAI returned 404 for model gpt-5-mini: no access"))
                .doCallRealMethod()
                .when(stub).generate(argThat(TranslationFallbackFlowTest::translation), any());

        MvcResult gen = mvc.perform(post("/api/companies/" + companyId + "/assets").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"EMAIL\",\"brief\":\"Welcome\"}"))
                .andExpect(status().isCreated()).andReturn();
        JsonNode body = json.readTree(gen.getResponse().getContentAsString());
        long english = body.get("english").get("id").asLong();
        assertThat(body.get("spanish").isNull()).isTrue();
        assertThat(body.get("translationError").asText()).contains("OpenAI returned 404 for model gpt-5-mini");
        // The English draft was saved, waiting for approval.
        assertThat(assets.findById(english)).get().satisfies(a -> assertThat(a.getStatus().name()).isEqualTo("PENDING_APPROVAL"));
        assertThat(assets.findByParentAssetId(english)).isEmpty();

        // Another agency can't translate it.
        String other = register();
        mvc.perform(post("/api/assets/" + english + "/translate").header("Authorization", "Bearer " + other))
                .andExpect(status().isNotFound());

        // Translating again makes the Spanish copy, once.
        MvcResult tr = mvc.perform(post("/api/assets/" + english + "/translate").header("Authorization", "Bearer " + token))
                .andExpect(status().isCreated()).andReturn();
        JsonNode spanish = json.readTree(tr.getResponse().getContentAsString());
        assertThat(spanish.get("language").asText()).isEqualTo("ES");
        assertThat(spanish.get("parentAssetId").asLong()).isEqualTo(english);
        assertThat(spanish.get("status").asText()).isEqualTo("PENDING_APPROVAL");
        mvc.perform(post("/api/assets/" + english + "/translate").header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict());
        // A Spanish copy is not itself translated.
        mvc.perform(post("/api/assets/" + spanish.get("id").asLong() + "/translate").header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict());

        // Viewers and analysts can't translate.
        TenantContext.set(assets.findById(english).orElseThrow().getTenantId(), null);
        for (String role : List.of("ANALYST", "VIEWER")) {
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                    role, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
            assertThatThrownBy(() -> generation.translate(english)).isInstanceOf(AccessDeniedException.class);
        }
    }
}
