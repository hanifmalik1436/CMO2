package com.cmo2.assets;

import com.cmo2.assets.domain.AssetStatus;
import com.cmo2.assets.dto.AssetDtos.VoicePushRequest;
import com.cmo2.assets.events.AssetPublishedEvent;
import com.cmo2.assets.repository.AssetRepository;
import com.cmo2.assets.voice.VoiceAgentPublisher;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlEmail;
import com.cmo2.integrations.gohighlevel.GhlPostUnconfirmedException;
import com.cmo2.integrations.gohighlevel.GhlVoice;
import com.cmo2.integrations.gohighlevel.GhlVoice.Option;
import com.cmo2.integrations.gohighlevel.GoHighLevelConnector;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.Booking;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.FollowUpSms;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveVoiceAgent;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveVoiceAgentAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.Transfer;
import com.cmo2.shared.security.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Voice AI agents through the real API: an approved agent is created in the customer's GHL Voice AI
 * without a number (it answers nobody), updated later with a number only after the owner confirms,
 * and the call actions CMO² made are kept in step. GHL is a mocked {@link GhlVoice}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class VoiceAgentFlowTest {

    private static final String NUMBER = "+15555550142";

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    AssetRepository assets;
    @Autowired
    VoiceAgentPublisher voice;
    @Autowired
    Published published;

    @MockBean
    GhlVoice ghlVoice;
    @MockBean
    GhlEmail ghlEmail;
    @SpyBean
    GoHighLevelConnector ghl;

    @TestConfiguration
    static class Events {
        @Bean
        Published voicePublished() {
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
        String token = ok(call(null, HttpMethod.POST, "/api/auth/register", Map.of("email", "voice." + UUID.randomUUID() + "@example.com",
                "password", "superSecret123", "fullName", "Owner", "organizationName", "Agency"))).get("accessToken").asText();
        ok(call(token, HttpMethod.POST, "/api/billing/simulate-activation", Map.of("plan", "PRO")));
        return token;
    }

    private long company(String token) throws Exception {
        long id = ok(call(token, HttpMethod.POST, "/api/companies", Map.of("name", "Acme Fitness"))).get("id").asLong();
        ok(call(token, HttpMethod.POST, "/api/companies/" + id + "/integrations", Map.of("platform", "GOHIGHLEVEL", "apiKey", "demo-key")));
        return id;
    }

    private long approvedAgent(String token, long company) throws Exception {
        long id = ok(call(token, HttpMethod.POST, "/api/companies/" + company + "/assets",
                Map.of("type", "VOICE_AGENT", "brief", "Inbound receptionist, book free first visits"))).get("english").get("id").asLong();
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

    private static Map<String, Object> push(String agentId, String number, boolean confirmLive, boolean booking,
                                            String transfer, boolean sms, boolean confirmRetry) {
        Map<String, Object> body = new HashMap<>();
        body.put("agentId", agentId);
        body.put("agentName", "Front Desk Assistant");
        body.put("patienceLevel", "medium");
        body.put("maxCallMinutes", 5);
        body.put("notifyAdmins", true);
        body.put("inboundNumber", number);
        body.put("confirmLive", confirmLive);
        if (booking) body.put("booking", Map.of("calendarId", "cal1", "daysOffered", 7, "slotsPerDay", 3, "hoursBetweenSlots", 1));
        body.put("transferNumber", transfer);
        body.put("followUpSms", sms);
        body.put("workflowIds", List.of("wf1"));
        body.put("confirmRetry", confirmRetry);
        return body;
    }

    private void live(long company) {
        doReturn(true).when(ghl).isLive(any());
        when(ghlVoice.agents(eq(company), any())).thenReturn(List.of(new Option("agentOld", "Old agent")));
        when(ghlVoice.numbers(company)).thenReturn(List.of(new Option(NUMBER, NUMBER + " (Main)")));
        when(ghlVoice.calendars(company)).thenReturn(List.of(new Option("cal1", "Consultations")));
        when(ghlVoice.workflows(company)).thenReturn(List.of(new Option("wf1", "New caller")));
        when(ghlVoice.voices(eq(company), any(), any())).thenReturn(List.of(
                new GhlVoice.Voice("voice-ava", "Ava", "female", "American", "https://example.com/ava.mp3", true)));
    }

    private static void as(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                role, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void anAgentIsCreatedWithoutANumberThenGoesLiveOnlyWhenTheOwnerConfirms() throws Exception {
        String token = register();
        long company = company(token);
        live(company);
        long agent = approvedAgent(token, company);
        String a = "/api/assets/" + agent + "/voice-agent/";

        JsonNode options = ok(call(token, HttpMethod.GET, a + "options", null));
        assertThat(options.get("live").asBoolean()).isTrue();
        assertThat(options.get("problem").isNull()).isTrue();
        assertThat(options.get("agentName").asText()).isEqualTo("Front Desk Assistant");
        assertThat(options.get("language").asText()).isEqualTo("en-US");
        assertThat(options.get("numbers").get(0).get("id").asText()).isEqualTo(NUMBER);
        assertThat(options.get("calendars").get(0).get("name").asText()).isEqualTo("Consultations");
        assertThat(options.get("voices").get(0).get("id").asText()).isEqualTo("voice-ava");
        String prompt = options.get("prompt").asText();
        assertThat(prompt).startsWith("BUSINESS FACTS").contains("- Business: Acme Fitness", "## Role and goal",
                "RULES", "Never give medical, legal or financial advice");

        // 1. Created with booking, transfer and SMS, no number: it answers nobody yet.
        when(ghlVoice.saveAgent(eq(company), any(), eq("asset:" + agent))).thenReturn("agent1");
        when(ghlVoice.saveAction(eq(company), any(), eq("asset:" + agent))).thenReturn("act-book", "act-transfer", "act-sms");
        Map<String, Object> firstPush = push(null, null, false, true, "+15555550199", true, false);
        firstPush.put("voiceId", "voice-ava");
        JsonNode first = ok(call(token, HttpMethod.POST, a + "push", firstPush));
        assertThat(first.get("settings").get("voiceId").asText()).isEqualTo("voice-ava");
        assertThat(first.get("status").asText()).isEqualTo("ACCEPTED");
        assertThat(first.get("externalRef").asText()).isEqualTo("agent1");
        assertThat(first.get("settings").get("actions").get("BOOKING").asText()).isEqualTo("act-book");
        assertThat(first.get("settings").has("inboundNumber")).isFalse();

        ArgumentCaptor<SaveVoiceAgent> saved = ArgumentCaptor.forClass(SaveVoiceAgent.class);
        verify(ghlVoice).saveAgent(eq(company), saved.capture(), eq("asset:" + agent));
        SaveVoiceAgent created = saved.getValue();
        assertThat(created.agentId()).isNull();
        assertThat(created.inboundNumber()).isNull();
        assertThat(created.welcomeMessage()).startsWith("Hi, thanks for calling");
        assertThat(created.maxCallDurationSeconds()).isEqualTo(300);
        assertThat(created.callEndWorkflowIds()).containsExactly("wf1");
        assertThat(created.agentPrompt()).isEqualTo(prompt);
        assertThat(created.voiceId()).isEqualTo("voice-ava");

        ArgumentCaptor<SaveVoiceAgentAction> actions = ArgumentCaptor.forClass(SaveVoiceAgentAction.class);
        verify(ghlVoice, times(3)).saveAction(eq(company), actions.capture(), eq("asset:" + agent));
        assertThat(actions.getAllValues()).allSatisfy(x -> {
            assertThat(x.agentId()).isEqualTo("agent1");
            assertThat(x.actionId()).isNull();
        });
        assertThat(actions.getAllValues().get(0).params()).isEqualTo(new Booking("cal1", 7, 3, 1));
        assertThat(((Transfer) actions.getAllValues().get(1).params()).number()).isEqualTo("+15555550199");
        assertThat(((Transfer) actions.getAllValues().get(1).params()).triggerPrompt()).contains("billing");
        assertThat(((FollowUpSms) actions.getAllValues().get(2).params()).messageBody()).startsWith("Thanks for calling!");
        assertThat(assets.findById(agent).orElseThrow().getStatus()).isEqualTo(AssetStatus.APPROVED);
        assertThat(published.events).noneMatch(e -> e.assetId().equals(agent));

        // 2. A number without the confirmation is refused, and nothing is sent.
        reset(ghlVoice);
        live(company);
        call(token, HttpMethod.POST, a + "push", push("agent1", NUMBER, false, true, null, false, false))
                .andExpect(status().isBadRequest());
        verify(ghlVoice, never()).saveAgent(anyLong(), any(), anyString());

        // 3. Confirmed: the same agent is updated with the number, the kept action is replaced, the unticked ones removed.
        when(ghlVoice.saveAgent(eq(company), any(), any())).thenReturn("agent1");
        when(ghlVoice.saveAction(eq(company), any(), any())).thenReturn("act-book");
        JsonNode second = ok(call(token, HttpMethod.POST, a + "push", push("agent1", NUMBER, true, true, null, false, false)));
        assertThat(second.get("settings").get("inboundNumber").asText()).isEqualTo(NUMBER);
        // A push that doesn't choose a voice keeps the one chosen before.
        assertThat(second.get("settings").get("voiceId").asText()).isEqualTo("voice-ava");
        assertThat(second.get("settings").get("actions").has("TRANSFER")).isFalse();
        verify(ghlVoice).saveAgent(eq(company), saved.capture(), any());
        assertThat(saved.getValue().agentId()).isEqualTo("agent1");
        assertThat(saved.getValue().inboundNumber()).isEqualTo(NUMBER);
        verify(ghlVoice).saveAction(eq(company), actions.capture(), any());
        assertThat(actions.getValue().actionId()).isEqualTo("act-book");
        verify(ghlVoice).deleteAction(company, "act-transfer", "agent1", "asset:" + agent);
        verify(ghlVoice).deleteAction(company, "act-sms", "agent1", "asset:" + agent);
        assertThat(assets.findById(agent).orElseThrow().getStatus()).isEqualTo(AssetStatus.DEPLOYED);
        assertThat(published.events).anyMatch(e -> e.assetId().equals(agent));

        // 4. A later push without a number leaves the number alone and still remembers it.
        JsonNode third = ok(call(token, HttpMethod.POST, a + "push", push("agent1", null, false, true, null, false, false)));
        assertThat(third.get("settings").get("inboundNumber").asText()).isEqualTo(NUMBER);
        verify(ghlVoice, times(2)).saveAgent(eq(company), saved.capture(), any());
        assertThat(saved.getValue().inboundNumber()).isNull();
    }

    @Test
    void aRefusedActionKeepsTheAgentAndAnUnansweredCreateIsNeverRepeatedBlindly() throws Exception {
        String token = register();
        long company = company(token);
        live(company);
        long agent = approvedAgent(token, company);
        String a = "/api/assets/" + agent + "/voice-agent/";

        // The agent saves but GHL refuses the booking action: the push is accepted with a warning.
        when(ghlVoice.saveAgent(eq(company), any(), any())).thenReturn("agent7");
        when(ghlVoice.saveAction(eq(company), any(), any())).thenThrow(new GhlApiException(422, "calendar not found"));
        JsonNode res = ok(call(token, HttpMethod.POST, a + "push", push(null, null, false, true, null, false, false)));
        assertThat(res.get("status").asText()).isEqualTo("ACCEPTED");
        assertThat(res.get("errorMessage").asText()).contains("Appointment booking", "calendar not found");

        // A second draft whose create goes unanswered.
        long other = approvedAgent(token, company);
        String b = "/api/assets/" + other + "/voice-agent/";
        reset(ghlVoice);
        live(company);
        when(ghlVoice.saveAgent(eq(company), any(), any())).thenThrow(new GhlPostUnconfirmedException(new GhlApiException(0, "timed out")));
        assertThat(ok(call(token, HttpMethod.POST, b + "push", push(null, null, false, false, null, false, false)))
                .get("status").asText()).isEqualTo("UNCONFIRMED");
        call(token, HttpMethod.POST, b + "push", push(null, null, false, false, null, false, false)).andExpect(status().isConflict());

        // Confirmed retry: the agent the unanswered call made is found by name and updated, not created again.
        reset(ghlVoice);
        live(company);
        when(ghlVoice.agents(company, "Front Desk Assistant")).thenReturn(List.of(new Option("agent9", "Front Desk Assistant")));
        when(ghlVoice.saveAgent(eq(company), any(), any())).thenReturn("agent9");
        assertThat(ok(call(token, HttpMethod.POST, b + "push", push(null, null, false, false, null, false, true)))
                .get("externalRef").asText()).isEqualTo("agent9");
        ArgumentCaptor<SaveVoiceAgent> saved = ArgumentCaptor.forClass(SaveVoiceAgent.class);
        verify(ghlVoice).saveAgent(eq(company), saved.capture(), any());
        assertThat(saved.getValue().agentId()).isEqualTo("agent9");
    }

    @Test
    void draftsMustBeApprovedAndActionsChecked() throws Exception {
        String token = register();
        long company = company(token);
        live(company);
        long draft = ok(call(token, HttpMethod.POST, "/api/companies/" + company + "/assets",
                Map.of("type", "VOICE_AGENT", "brief", "Receptionist"))).get("english").get("id").asLong();
        call(token, HttpMethod.GET, "/api/assets/" + draft + "/voice-agent/options", null).andExpect(status().isConflict());
        call(token, HttpMethod.POST, "/api/assets/" + draft + "/voice-agent/push", push(null, null, false, false, null, false, false))
                .andExpect(status().isConflict());

        long agent = approvedAgent(token, company);
        String a = "/api/assets/" + agent + "/voice-agent/";
        call(token, HttpMethod.POST, a + "push", push(null, null, false, false, "555-0199", false, false)).andExpect(status().isBadRequest());
        Map<String, Object> tooLong = push(null, null, false, false, null, false, false);
        tooLong.put("maxCallMinutes", 30);
        call(token, HttpMethod.POST, a + "push", tooLong).andExpect(status().isBadRequest());
        verify(ghlVoice, never()).saveAgent(anyLong(), any(), anyString());

        // Other asset types aren't voice agents, and the generic publish refuses voice agents.
        call(token, HttpMethod.POST, "/api/assets/" + agent + "/deploy", Map.of("platform", "GOHIGHLEVEL")).andExpect(status().isConflict());
    }

    @Test
    void anotherAgencyGetsNotFoundAndOnlyOwnersAndAdminsPush() throws Exception {
        String token = register();
        long company = company(token);
        long agent = approvedAgent(token, company);
        String other = register();
        String a = "/api/assets/" + agent + "/voice-agent/";
        call(other, HttpMethod.GET, a + "options", null).andExpect(status().isNotFound());
        call(other, HttpMethod.POST, a + "push", push(null, null, false, false, null, false, false)).andExpect(status().isNotFound());

        // Demo connection: Voice AI is simulated end to end.
        JsonNode options = ok(call(token, HttpMethod.GET, a + "options", null));
        assertThat(options.get("live").asBoolean()).isFalse();
        assertThat(ok(call(token, HttpMethod.POST, a + "push", push(null, null, false, true, null, true, false)))
                .get("status").asText()).isEqualTo("ACCEPTED");

        TenantContext.set(assets.findById(agent).orElseThrow().getTenantId(), null);
        VoicePushRequest request = new VoicePushRequest(null, "Front Desk", "medium", 5, true, null, false, null, null,
                false, List.of(), false);
        for (String role : List.of("STRATEGIST", "ANALYST")) {
            as(role);
            assertThatThrownBy(() -> voice.options(agent)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> voice.push(agent, request)).isInstanceOf(AccessDeniedException.class);
        }
        verify(ghlVoice, never()).saveAgent(anyLong(), any(), anyString());
    }
}
