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

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The Spanish copy is written when the English draft is approved, from the approved text; rejected
 * drafts are never translated, and a failed translation can be retried. The agency plan's monthly
 * AI budget is 1,000,000 tokens.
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

    private long generate(String token, long companyId) throws Exception {
        MvcResult gen = mvc.perform(post("/api/companies/" + companyId + "/assets").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"EMAIL\",\"brief\":\"Welcome\"}"))
                .andExpect(status().isCreated()).andReturn();
        JsonNode body = json.readTree(gen.getResponse().getContentAsString());
        // No Spanish copy yet: it's written when the English draft is approved.
        assertThat(body.get("spanish").isNull()).isTrue();
        assertThat(body.get("translationError").isNull()).isTrue();
        return body.get("english").get("id").asLong();
    }

    private void approve(String token, long assetId) throws Exception {
        mvc.perform(post("/api/assets/" + assetId + "/approve").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    private boolean hasSpanish(long english) {
        return assets.findByParentAssetId(english).stream().anyMatch(a -> a.getLanguage().name().equals("ES"));
    }

    @Test
    void theSpanishCopyIsWrittenOnApprovalFromTheApprovedText() throws Exception {
        String token = register();
        long companyId = company(token);

        // The agency plan allows 1,000,000 AI tokens a month.
        MvcResult usage = mvc.perform(get("/api/usage/current").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn();
        assertThat(json.readTree(usage.getResponse().getContentAsString()).get("tokenCeiling").asLong()).isEqualTo(1_000_000L);

        long english = generate(token, companyId);
        assertThat(assets.findByParentAssetId(english)).isEmpty();
        verify(stub, never()).generate(argThat(TranslationFallbackFlowTest::translation), any());

        // The owner edits, then approves: the Spanish copy follows, translated from the edited text.
        mvc.perform(put("/api/assets/" + english + "/content").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"Subject: Hello\\n\\nHi {{first_name}}, our spring roof checks are open.\"}"))
                .andExpect(status().isOk());
        approve(token, english);
        await().atMost(Duration.ofSeconds(10)).until(() -> hasSpanish(english));
        verify(stub).generate(argThat(r -> translation(r) && r.userPrompt().contains("our spring roof checks are open")), any());
        assertThat(assets.findByParentAssetId(english)).singleElement()
                .satisfies(es -> assertThat(es.getStatus().name()).isEqualTo("PENDING_APPROVAL"));

        // A rejected draft is never translated.
        long rejected = generate(token, companyId);
        mvc.perform(post("/api/assets/" + rejected + "/reject").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Not now\"}"))
                .andExpect(status().isOk());
        verify(stub, times(1)).generate(argThat(TranslationFallbackFlowTest::translation), any());
        mvc.perform(post("/api/assets/" + rejected + "/translate").header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict());
    }

    @Test
    void aCustomerWithSpanishCopiesOffGetsNoTranslationOnApproval() throws Exception {
        String token = register();
        long companyId = company(token);

        MvcResult profile = mvc.perform(put("/api/companies/" + companyId + "/profile").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Acme\",\"spanishCopies\":false}"))
                .andExpect(status().isOk()).andReturn();
        assertThat(json.readTree(profile.getResponse().getContentAsString()).get("spanishCopies").asBoolean()).isFalse();
        // Another agency can't change it.
        mvc.perform(put("/api/companies/" + companyId + "/profile").header("Authorization", "Bearer " + register())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Acme\",\"spanishCopies\":true}"))
                .andExpect(status().isNotFound());

        long english = generate(token, companyId);
        assertThat(assets.findById(english).orElseThrow().getContentJson()).doesNotContain("spanishOnApproval");
        approve(token, english);
        verify(stub, after(1500).never()).generate(argThat(TranslationFallbackFlowTest::translation), any());
        assertThat(hasSpanish(english)).isFalse();

        // Saving the profile without the field keeps the setting; the Translate button still works.
        MvcResult kept = mvc.perform(put("/api/companies/" + companyId + "/profile").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Acme\"}"))
                .andExpect(status().isOk()).andReturn();
        assertThat(json.readTree(kept.getResponse().getContentAsString()).get("spanishCopies").asBoolean()).isFalse();
        mvc.perform(post("/api/assets/" + english + "/translate").header("Authorization", "Bearer " + token))
                .andExpect(status().isCreated());
    }

    @Test
    void aFailedTranslationOnApprovalCanBeRetried() throws Exception {
        String token = register();
        long companyId = company(token);

        // The translation provider fails once (as OpenAI did with a 404).
        doThrow(new ApiException(HttpStatus.BAD_GATEWAY, "OpenAI returned 404 for model gpt-5-mini: no access"))
                .doCallRealMethod()
                .when(stub).generate(argThat(TranslationFallbackFlowTest::translation), any());

        long english = generate(token, companyId);
        approve(token, english);
        verify(stub, timeout(10_000)).generate(argThat(TranslationFallbackFlowTest::translation), any());
        // The approved English draft is kept; there's no Spanish copy yet.
        assertThat(assets.findById(english)).get().satisfies(a -> assertThat(a.getStatus().name()).isEqualTo("APPROVED"));
        assertThat(hasSpanish(english)).isFalse();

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
