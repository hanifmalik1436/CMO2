package com.cmo2.integrations.gohighlevel.capability;

import com.cmo2.integrations.core.Platform;
import com.cmo2.integrations.core.PlatformCredentials;
import com.cmo2.integrations.domain.PlatformConnection;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlGateway;
import com.cmo2.integrations.gohighlevel.GhlPostUnconfirmedException;
import com.cmo2.integrations.gohighlevel.GhlVoice;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.Booking;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.FollowUpSms;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListVoiceAgents;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListVoices;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveVoiceAgent;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveVoiceAgentAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.Transfer;
import com.cmo2.integrations.repository.PlatformConnectionRepository;
import com.cmo2.integrations.service.ConnectionService;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.exceptions.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Voice AI through the capability registry: typed checks, exact GHL requests, and safe handling of creates. */
class GhlVoiceActionsTest {

    private final PlatformConnectionRepository connectionRepo = mock(PlatformConnectionRepository.class);
    private final ConnectionService connectionService = mock(ConnectionService.class);
    private final GhlGateway gateway = mock(GhlGateway.class);
    private GhlActionExecutor executor;
    private GhlVoice voice;

    @BeforeEach
    void setUp() {
        executor = new GhlActionExecutor(new CapabilityGuard(), connectionRepo, connectionService, gateway, mock(AuditService.class));
        voice = new GhlVoice(executor);
        PlatformConnection conn = new PlatformConnection();
        when(connectionRepo.findFirstByCompanyIdAndPlatform(7L, Platform.GOHIGHLEVEL)).thenReturn(Optional.of(conn));
        when(connectionService.credentials(conn))
                .thenReturn(PlatformCredentials.oauth("loc-token", "loc1", Instant.now().plusSeconds(3600)));
    }

    private static SaveVoiceAgent agent(String id, String number) {
        return new SaveVoiceAgent(id, "Front Desk", "Acme Fitness", "Hi, thanks for calling Acme!", "BUSINESS FACTS…",
                "en-US", "medium", 300, number, "America/New_York", List.of("wf1"), true);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        return (Map<String, Object>) o;
    }

    @Test
    void agentFieldsAreCheckedBeforeAnythingIsSent() {
        assertThatThrownBy(() -> new SaveVoiceAgent(null, "N".repeat(41), "B", "W", "P", "en-US", "medium", 300, null, null, null, true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SaveVoiceAgent(null, "N", "B", "W".repeat(191), "P", "en-US", "medium", 300, null, null, null, true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SaveVoiceAgent(null, "N", "B", "W", "P", "klingon", "medium", 300, null, null, null, true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SaveVoiceAgent(null, "N", "B", "W", "P", "en-US", "relaxed", 300, null, null, null, true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SaveVoiceAgent(null, "N", "B", "W", "P", "en-US", "low", 120, null, null, null, true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SaveVoiceAgent(null, "N", "B", "W", "P", "en-US", "low", 300, "555-0100", null, null, true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Transfer("+1", "when", "say")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Booking("cal1", 0, 3, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FollowUpSms("when", "say", "x".repeat(301))).isInstanceOf(IllegalArgumentException.class);
        // A timezone GHL wouldn't accept is left out, so GHL uses the sub-account's.
        assertThat(new SaveVoiceAgent(null, "N", "B", "W", "P", "es", "high", 900, "+15555550100", "Etc/GMT+5", null, false)
                .timezone()).isNull();
    }

    @Test
    void anAgentNeedsAnApprovalIsCreatedByPostAndUpdatedByPatch() {
        assertThatThrownBy(() -> executor.execute(7L, agent(null, null), Actor.HUMAN, null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> executor.execute(7L, agent(null, null), Actor.AGENT, null)).isInstanceOf(ApiException.class);
        verifyNoInteractions(gateway);

        when(gateway.post(eq("/voice-ai/agents"), any(), anyString(), anyString()))
                .thenReturn(JsonNodeFactory.instance.objectNode().put("id", "agent1"));
        assertThat(voice.saveAgent(7L, agent(null, null), "asset:42")).isEqualTo("agent1");
        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(gateway).post(eq("/voice-ai/agents"), body.capture(), eq("loc-token"), eq("loc1"));
        Map<String, Object> sent = asMap(body.getValue());
        assertThat(sent).containsEntry("locationId", "loc1").containsEntry("agentName", "Front Desk")
                .containsEntry("businessName", "Acme Fitness").containsEntry("welcomeMessage", "Hi, thanks for calling Acme!")
                .containsEntry("language", "en-US").containsEntry("patienceLevel", "medium").containsEntry("maxCallDuration", 300)
                .containsEntry("timezone", "America/New_York").containsEntry("callEndWorkflowIds", List.of("wf1"))
                .doesNotContainKey("inboundNumber");
        assertThat(asMap(sent.get("sendPostCallNotificationTo"))).containsEntry("admins", true).containsEntry("allUsers", false);

        when(gateway.patch(eq("/voice-ai/agents/agent1"), any(), any(), anyString(), anyString()))
                .thenReturn(JsonNodeFactory.instance.objectNode().put("id", "agent1"));
        assertThat(voice.saveAgent(7L, agent("agent1", "+15555550100"), "asset:42")).isEqualTo("agent1");
        ArgumentCaptor<Object> patch = ArgumentCaptor.forClass(Object.class);
        verify(gateway).patch(eq("/voice-ai/agents/agent1"), eq(Map.of("locationId", "loc1")), patch.capture(), eq("loc-token"), eq("loc1"));
        assertThat(asMap(patch.getValue())).containsEntry("inboundNumber", "+15555550100").doesNotContainKey("locationId");
    }

    @Test
    void anUnansweredCreateIsUnconfirmedAndARefusalNamesTheScope() {
        when(gateway.post(eq("/voice-ai/agents"), any(), anyString(), anyString())).thenThrow(new GhlApiException(0, "timed out"));
        assertThatThrownBy(() -> voice.saveAgent(7L, agent(null, null), "asset:42")).isInstanceOf(GhlPostUnconfirmedException.class);

        when(gateway.get(eq("/voice-ai/agents"), anyMap(), anyString(), anyString())).thenThrow(new GhlApiException(403, "forbidden"));
        assertThatThrownBy(() -> executor.execute(7L, new ListVoiceAgents(null, 1), Actor.HUMAN, null))
                .isInstanceOf(GhlApiException.class).hasMessageContaining("voice-ai-agents.readonly");
    }

    @Test
    void callActionsSendExactlyTheFieldsGhlRequires() {
        when(gateway.post(eq("/voice-ai/actions"), any(), anyString(), anyString()))
                .thenReturn(JsonNodeFactory.instance.objectNode().put("id", "act1"));
        assertThat(voice.saveAction(7L, new SaveVoiceAgentAction(null, "agent1", "Transfer to a person",
                new Transfer("+15555550199", "The caller asks for a person.", "Connecting you now.")), "asset:42")).isEqualTo("act1");
        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(gateway).post(eq("/voice-ai/actions"), body.capture(), anyString(), anyString());
        Map<String, Object> sent = asMap(body.getValue());
        assertThat(sent).containsEntry("agentId", "agent1").containsEntry("locationId", "loc1")
                .containsEntry("actionType", "CALL_TRANSFER").containsEntry("name", "Transfer to a person");
        assertThat(asMap(sent.get("actionParameters"))).containsEntry("transferToType", "number")
                .containsEntry("transferToValue", "+15555550199").containsEntry("triggerPrompt", "The caller asks for a person.")
                .containsEntry("triggerMessage", "Connecting you now.");

        when(gateway.put(eq("/voice-ai/actions/act2"), any(), anyString(), anyString()))
                .thenReturn(JsonNodeFactory.instance.objectNode().put("id", "act2"));
        voice.saveAction(7L, new SaveVoiceAgentAction("act2", "agent1", "Book an appointment", new Booking("cal1", 7, 3, 1)), "asset:42");
        ArgumentCaptor<Object> put = ArgumentCaptor.forClass(Object.class);
        verify(gateway).put(eq("/voice-ai/actions/act2"), put.capture(), anyString(), anyString());
        assertThat(asMap(asMap(put.getValue()).get("actionParameters"))).isEqualTo(Map.of("calendarId", "cal1",
                "daysOfOfferingDates", 7, "slotsPerDay", 3, "hoursBetweenSlots", 1));

        voice.deleteAction(7L, "act2", "agent1", "asset:42");
        verify(gateway).deleteWithQuery("/voice-ai/actions/act2", Map.of("locationId", "loc1", "agentId", "agent1"), "loc-token", "loc1");
    }

    @Test
    void listsReadAgentsNumbersCalendarsAndWorkflows() throws Exception {
        ObjectMapper json = new ObjectMapper();
        when(gateway.get(eq("/voice-ai/agents"), anyMap(), anyString(), anyString())).thenReturn(json.readTree(
                "{\"total\":1,\"page\":1,\"pageSize\":50,\"agents\":[{\"id\":\"agent1\",\"agentName\":\"Front Desk\"}]}"));
        when(gateway.get(eq("/phone-system/numbers/location/loc1"), anyMap(), anyString(), anyString())).thenReturn(json.readTree(
                "{\"status\":\"success\",\"data\":{\"numbers\":[{\"phoneNumber\":\"+15555550100\",\"friendlyName\":\"Main\","
                        + "\"capabilities\":{\"voice\":true}},{\"phoneNumber\":\"+15555550101\",\"capabilities\":{\"voice\":false}}]}}"));
        when(gateway.get(eq("/calendars/"), anyMap(), anyString(), anyString())).thenReturn(json.readTree(
                "{\"calendars\":[{\"id\":\"cal1\",\"name\":\"Consultations\"}]}"));
        when(gateway.get(eq("/workflows/"), anyMap(), anyString(), anyString())).thenReturn(json.readTree(
                "{\"workflows\":[{\"id\":\"wf1\",\"name\":\"New caller\"}]}"));

        assertThat(voice.agents(7L, null)).containsExactly(new GhlVoice.Option("agent1", "Front Desk"));
        assertThat(voice.numbers(7L)).containsExactly(new GhlVoice.Option("+15555550100", "+15555550100 (Main)"));
        assertThat(voice.calendars(7L)).containsExactly(new GhlVoice.Option("cal1", "Consultations"));
        assertThat(voice.workflows(7L)).containsExactly(new GhlVoice.Option("wf1", "New caller"));
        verify(gateway).get("/voice-ai/agents", Map.of("locationId", "loc1", "page", 1, "pageSize", 50), "loc-token", "loc1");
    }

    @Test
    void aChosenVoiceIsSentAndVoicesAreListedRecommendedFirst() throws Exception {
        assertThatThrownBy(() -> new SaveVoiceAgent(null, "N", "B", "W", "P", "en-US", "low", 300, null, null, null, true, "bad id!"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ListVoices(null, "en-US", 11)).isInstanceOf(IllegalArgumentException.class);

        when(gateway.post(eq("/voice-ai/agents"), any(), anyString(), anyString()))
                .thenReturn(JsonNodeFactory.instance.objectNode().put("id", "agent1"));
        voice.saveAgent(7L, new SaveVoiceAgent(null, "Front Desk", "Acme Fitness", "Hi!", "P", "en-US", "medium", 300,
                null, null, null, true, "voice-ava"), "asset:42");
        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(gateway).post(eq("/voice-ai/agents"), body.capture(), anyString(), anyString());
        assertThat(asMap(body.getValue())).containsEntry("voiceId", "voice-ava");
        // Without a choice the field is left out, so GHL keeps its default.
        assertThat(agent(null, null).voiceId()).isNull();

        when(gateway.get(eq("/voice-ai/voices"), anyMap(), anyString(), anyString())).thenReturn(new ObjectMapper().readTree(
                "{\"voices\":[{\"voiceId\":\"v1\",\"name\":\"Leo\",\"gender\":\"male\",\"accent\":\"American\",\"recommended\":false},"
                        + "{\"voiceId\":\"v2\",\"name\":\"Old\",\"deprecated\":true},"
                        + "{\"voiceId\":\"v3\",\"name\":\"Ava\",\"previewUrl\":\"https://x/ava.mp3\",\"recommended\":true}]}"));
        assertThat(voice.voices(7L, "agent1", "en-US")).extracting(GhlVoice.Voice::id).containsExactly("v3", "v1");
        verify(gateway).get("/voice-ai/voices", Map.of("page", 1, "pageSize", 20, "language", "en-US", "agentId", "agent1"),
                "loc-token", "loc1");
    }
}
