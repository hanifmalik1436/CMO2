package com.cmo2.strategists;

import com.cmo2.ai.AiMessages.AiRequest;
import com.cmo2.ai.provider.StubAiProvider;
import com.cmo2.shared.security.TenantContext;
import com.cmo2.strategists.service.ReviewGateService;
import com.cmo2.strategists.service.SessionService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Strategist chat memory, deliverables built from the chat, re-approval, and every approval reaching Stage 1. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StrategistMemoryAndLoopTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    SessionService sessions;
    @Autowired
    ReviewGateService gates;

    @SpyBean
    StubAiProvider stub;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    private String register() throws Exception {
        MvcResult res = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                        {"email":"strat.%s@example.com","password":"superSecret123","fullName":"Owner","organizationName":"Agency"}
                        """.formatted(UUID.randomUUID())))
                .andExpect(status().isCreated()).andReturn();
        String token = json.readTree(res.getResponse().getContentAsString()).get("accessToken").asText();
        mvc.perform(post("/api/billing/simulate-activation").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"PRO\"}")).andExpect(status().isOk());
        return token;
    }

    private long company(String token) throws Exception {
        MvcResult res = mvc.perform(post("/api/companies").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Acme " + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        return json.readTree(res.getResponse().getContentAsString()).get("id").asLong();
    }

    private JsonNode call(String token, String method, String path, String body) throws Exception {
        var req = ("GET".equals(method) ? get(path) : post(path)).header("Authorization", "Bearer " + token);
        if (body != null) req = req.contentType(MediaType.APPLICATION_JSON).content(body);
        MvcResult res = mvc.perform(req).andReturn();
        assertThat(res.getResponse().getStatus()).as(method + " " + path + ": " + res.getResponse().getContentAsString()).isBetween(200, 299);
        String text = res.getResponse().getContentAsString();
        return text.isBlank() ? null : json.readTree(text);
    }

    private long start(String token, long company, String agent) throws Exception {
        return call(token, "POST", "/api/companies/" + company + "/strategists/sessions", "{\"agentCode\":\"" + agent + "\"}").get("id").asLong();
    }

    private List<AiRequest> requests(String kindPrefix) {
        ArgumentCaptor<AiRequest> captor = ArgumentCaptor.forClass(AiRequest.class);
        verify(stub, atLeastOnce()).generate(captor.capture(), anyString());
        List<AiRequest> out = new ArrayList<>();
        for (AiRequest r : captor.getAllValues()) if (r.kind() != null && r.kind().startsWith(kindPrefix)) out.add(r);
        return out;
    }

    @Test
    void theChatRemembersAndTheDeliverablesBuildOnIt() throws Exception {
        String token = register();
        long company = company(token);
        long session = start(token, company, "COMPETITOR");
        String path = "/api/strategists/sessions/" + session;

        JsonNode first = call(token, "POST", path + "/messages", "{\"content\":\"Who are the main local competitors?\"}");
        assertThat(first.get("content").asText()).contains("start of our conversation");
        JsonNode second = call(token, "POST", path + "/messages", "{\"content\":\"Now give me three angles against them\"}");
        assertThat(second.get("content").asText()).contains("2 earlier messages");

        List<AiRequest> chats = requests("STRAT:COMPETITOR");
        AiRequest last = chats.get(chats.size() - 1);
        assertThat(last.userPrompt()).contains("OWNER: Who are the main local competitors?", "YOU: ", "Now give me three angles");
        assertThat(last.cacheBreaks()).hasSize(2);
        assertThat(last.context()).startsWith("CUSTOMER IDENTITY");
        assertThat(last.systemPrompt()).contains("Competitor strategist").doesNotContain("CUSTOMER IDENTITY");

        JsonNode done = call(token, "POST", path + "/deliverables", null);
        assertThat(done.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(done.get("deliverableCount").asInt()).isEqualTo(4);
        JsonNode stored = json.readTree(done.get("deliverablesJson").asText());
        assertThat(stored.get("summary").asText()).contains("agreed in the conversation");
        List<String> titles = new ArrayList<>();
        stored.get("deliverables").forEach(d -> titles.add(d.get("title").asText()));
        assertThat(titles).containsExactly("Competitor matrix", "Positioning gaps", "SWOT", "Differentiation angles");
        AiRequest deliverables = requests("STRAT_DELIVERABLES:COMPETITOR").get(0);
        assertThat(deliverables.jsonSchema()).isNotNull();
        assertThat(deliverables.userPrompt()).contains("OWNER: Who are the main local competitors?");

        // Past sessions are listed with their counts, and reopen with the whole chat.
        JsonNode list = call(token, "GET", "/api/companies/" + company + "/strategists/sessions", null);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).get("messageCount").asInt()).isEqualTo(4);
        assertThat(call(token, "GET", path, null).get("messages")).hasSize(5); // the agent prompt + 4 chat messages
    }

    @Test
    void everyApprovedDeliverableReachesTheLoopAndAGateCanBeApprovedAgain() throws Exception {
        String token = register();
        long company = company(token);
        long market = start(token, company, "MARKET_ANALYSIS");
        call(token, "POST", "/api/strategists/sessions/" + market + "/deliverables", null);
        call(token, "POST", "/api/companies/" + company + "/strategists/gates/RG-1/approve", "{}");

        long competitor = start(token, company, "COMPETITOR");
        call(token, "POST", "/api/strategists/sessions/" + competitor + "/deliverables", null);
        JsonNode rg1 = call(token, "GET", "/api/companies/" + company + "/strategists/gates", null).get(0);
        assertThat(rg1.get("status").asText()).isEqualTo("APPROVED");
        assertThat(rg1.get("waiting").asInt()).isEqualTo(1);
        JsonNode again = call(token, "POST", "/api/companies/" + company + "/strategists/gates/RG-1/approve", "{}");
        assertThat(again.get("waiting").asInt()).isZero();
        assertThat(call(token, "GET", "/api/strategists/sessions/" + competitor, null).get("session").get("status").asText())
                .isEqualTo("APPROVED");

        long iteration = call(token, "POST", "/api/companies/" + company + "/loop/cycles", null).get("id").asLong();
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(150)).untilAsserted(() ->
                assertThat(call(token, "GET", "/api/loop/cycles/" + iteration, null).get("iteration").get("status").asText())
                        .isEqualTo("COMPLETED"));

        String stage1 = null;
        for (JsonNode s : call(token, "GET", "/api/loop/cycles/" + iteration, null).get("stages")) {
            if (s.get("stageNo").asInt() == 1) stage1 = s.get("dataJson").asText();
        }
        assertThat(stage1).contains("strategist:approved", "\"agent\":\"Market Analysis\"", "\"agent\":\"Competitor\"");
        assertThat(stage1.split("\"used\":\"FULL\"", -1)).hasSize(3); // both in full
        AiRequest plan = requests("CYCLE_PLAN").get(requests("CYCLE_PLAN").size() - 1);
        assertThat(plan.userPrompt()).contains("DATA: approved strategy (from the strategist council)",
                "## Market Analysis", "TAM", "## Competitor", "### Differentiation angles");
    }

    @Test
    void otherAgenciesGet404AndLowerRolesCantChatOrApprove() throws Exception {
        String ownerA = register();
        long company = company(ownerA);
        long session = start(ownerA, company, "SEO");
        String ownerB = register();

        mvc.perform(get("/api/companies/" + company + "/strategists/sessions").header("Authorization", "Bearer " + ownerB))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/strategists/sessions/" + session).header("Authorization", "Bearer " + ownerB))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/strategists/sessions/" + session + "/messages").header("Authorization", "Bearer " + ownerB)
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"hi\"}")).andExpect(status().isNotFound());
        mvc.perform(post("/api/strategists/sessions/" + session + "/deliverables").header("Authorization", "Bearer " + ownerB))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/companies/" + company + "/strategists/gates/RG-3/approve").header("Authorization", "Bearer " + ownerB)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isNotFound());

        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "analyst", null, List.of(new SimpleGrantedAuthority("ROLE_ANALYST"))));
        assertThatThrownBy(() -> sessions.sendMessage(session, "hi")).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> sessions.produceDeliverables(session)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> gates.approve(company, "RG-3", null)).isInstanceOf(AccessDeniedException.class);
    }
}
