package com.cmo2.integrations.gohighlevel.capability;

import com.cmo2.integrations.core.Platform;
import com.cmo2.integrations.core.PlatformCredentials;
import com.cmo2.integrations.domain.PlatformConnection;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlChat;
import com.cmo2.integrations.gohighlevel.GhlGateway;
import com.cmo2.integrations.gohighlevel.GhlPostUnconfirmedException;
import com.cmo2.integrations.gohighlevel.GhlVoice.Option;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ChatBooking;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ChatWorkflow;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.HumanHandover;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListChatAgents;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveChatAgent;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveChatAgentAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveKnowledgeFaq;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.StopBot;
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

/** Conversation AI and knowledge bases through the capability registry: typed checks and exact GHL requests. */
class GhlChatActionsTest {

    private final PlatformConnectionRepository connectionRepo = mock(PlatformConnectionRepository.class);
    private final ConnectionService connectionService = mock(ConnectionService.class);
    private final GhlGateway gateway = mock(GhlGateway.class);
    private GhlActionExecutor executor;
    private GhlChat chat;

    @BeforeEach
    void setUp() {
        executor = new GhlActionExecutor(new CapabilityGuard(), connectionRepo, connectionService, gateway, mock(AuditService.class));
        chat = new GhlChat(executor);
        PlatformConnection conn = new PlatformConnection();
        when(connectionRepo.findFirstByCompanyIdAndPlatform(7L, Platform.GOHIGHLEVEL)).thenReturn(Optional.of(conn));
        when(connectionService.credentials(conn))
                .thenReturn(PlatformCredentials.oauth("loc-token", "loc1", Instant.now().plusSeconds(3600)));
    }

    private static SaveChatAgent agent(String id, String mode, List<String> kb) {
        return new SaveChatAgent(id, "Website Assistant", "Acme Fitness", mode, List.of("WebChat", "Live_Chat"),
                "Warm and brief.", "Book a first visit.", "BUSINESS FACTS…", "BUSINESS FACTS…", 5, true, 75, kb);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        return (Map<String, Object>) o;
    }

    @Test
    void agentAndActionFieldsAreCheckedBeforeAnythingIsSent() {
        assertThatThrownBy(() -> agent(null, "always-on", List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SaveChatAgent(null, "N", "B", "off", List.of("Telegram"), "p", "g", "i", "f", 0, true, 75, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SaveChatAgent(null, "N", "B", "off", List.of(), "p", "g", "i", "f", 0, true, 75, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SaveChatAgent(null, "N", "B", "off", List.of("SMS"), "p", "g", "i", "f", 301, true, 75, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SaveChatAgent(null, "N", "B", "off", List.of("SMS"), "p", "g", "i", "f", 0, true, 101, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new StopBot("when", List.of("bye"), "Thanks!")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HumanHandover("when", List.of(), "Passing you on", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ChatWorkflow(List.of(), "when")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SaveChatAgentAction(null, "agent1", "Go", new ChatBooking("cal1", false)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SaveKnowledgeFaq(null, "kb1", "Q?", "A".repeat(2001))).isInstanceOf(IllegalArgumentException.class);
        // The same channel twice is sent once; the search text goes to GHL in lower case, as it requires.
        assertThat(new SaveChatAgent(null, "N", "B", "off", List.of("SMS", "SMS"), "p", "g", "i", "f", 0, true, 75, null).channels())
                .containsExactly("SMS");
        assertThat(new ListChatAgents("Website Assistant", null).query()).isEqualTo("website assistant");
    }

    @Test
    void anAgentNeedsAnApprovalIsCreatedByPostAndUpdatedByPutWithEveryField() {
        assertThatThrownBy(() -> executor.execute(7L, agent(null, "suggestive", List.of()), Actor.HUMAN, null))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> executor.execute(7L, agent(null, "suggestive", List.of()), Actor.AGENT, null))
                .isInstanceOf(ApiException.class);
        verifyNoInteractions(gateway);

        when(gateway.post(eq("/conversation-ai/agents"), any(), anyString(), anyString()))
                .thenReturn(JsonNodeFactory.instance.objectNode().put("id", "chat1"));
        assertThat(chat.saveAgent(7L, agent(null, "suggestive", List.of("kb1")), "asset:42")).isEqualTo("chat1");
        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(gateway).post(eq("/conversation-ai/agents"), body.capture(), eq("loc-token"), eq("loc1"));
        assertThat(asMap(body.getValue())).containsEntry("name", "Website Assistant").containsEntry("businessName", "Acme Fitness")
                .containsEntry("mode", "suggestive").containsEntry("channels", List.of("WebChat", "Live_Chat"))
                .containsEntry("waitTime", 5).containsEntry("waitTimeUnit", "seconds").containsEntry("fullPrompt", "BUSINESS FACTS…")
                .containsEntry("personality", "Warm and brief.").containsEntry("goal", "Book a first visit.")
                .containsEntry("autoPilotMaxMessages", 75).containsEntry("knowledgeBaseIds", List.of("kb1"))
                .doesNotContainKey("locationId").doesNotContainKey("isPrimary");

        when(gateway.put(eq("/conversation-ai/agents/chat1"), any(), anyString(), anyString()))
                .thenReturn(new ObjectMapper().createObjectNode().put("id", "chat1"));
        assertThat(chat.saveAgent(7L, agent("chat1", "auto-pilot", List.of()), "asset:42")).isEqualTo("chat1");
        ArgumentCaptor<Object> put = ArgumentCaptor.forClass(Object.class);
        verify(gateway).put(eq("/conversation-ai/agents/chat1"), put.capture(), anyString(), anyString());
        assertThat(asMap(put.getValue())).containsEntry("mode", "auto-pilot").containsKey("instructions").containsKey("channels");
    }

    @Test
    void anUnansweredCreateIsUnconfirmedAndARefusalNamesTheScope() {
        when(gateway.post(eq("/conversation-ai/agents"), any(), anyString(), anyString())).thenThrow(new GhlApiException(0, "timed out"));
        assertThatThrownBy(() -> chat.saveAgent(7L, agent(null, "off", List.of()), "asset:42"))
                .isInstanceOf(GhlPostUnconfirmedException.class);

        when(gateway.get(eq("/conversation-ai/agents/search"), anyMap(), anyString(), anyString()))
                .thenThrow(new GhlApiException(401, "unauthorized"));
        assertThatThrownBy(() -> chat.agents(7L, null)).isInstanceOf(GhlApiException.class)
                .hasMessageContaining("conversation-ai.readonly");
    }

    @Test
    void actionsSendExactlyTheDetailsGhlRequires() {
        when(gateway.post(eq("/conversation-ai/agents/chat1/actions"), any(), anyString(), anyString()))
                .thenReturn(new ObjectMapper().createObjectNode().set("data", JsonNodeFactory.instance.objectNode().put("id", "act1")));
        assertThat(chat.saveAction(7L, new SaveChatAgentAction(null, "chat1", "Book an appointment",
                new ChatBooking("cal1", true)), "asset:42")).isEqualTo("act1");
        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(gateway).post(eq("/conversation-ai/agents/chat1/actions"), body.capture(), anyString(), anyString());
        Map<String, Object> sent = asMap(body.getValue());
        assertThat(sent).containsEntry("type", "appointmentBooking").containsEntry("name", "Book an appointment");
        // With "only send the link" GHL refuses every after-booking option, so all are off.
        assertThat(asMap(sent.get("details"))).isEqualTo(Map.of("calendarId", "cal1", "onlySendLink", true,
                "triggerWorkflow", false, "sleepAfterBooking", false, "transferBot", false,
                "rescheduleEnabled", false, "cancelEnabled", false));

        when(gateway.put(eq("/conversation-ai/agents/chat1/actions/act2"), any(), anyString(), anyString()))
                .thenReturn(JsonNodeFactory.instance.objectNode().put("id", "act2"));
        chat.saveAction(7L, new SaveChatAgentAction("act2", "chat1", "Hand over to a person",
                new HumanHandover("They ask for a person.", List.of("a person please"), "Passing you on.", "user1", List.of("handover"))),
                "asset:42");
        ArgumentCaptor<Object> put = ArgumentCaptor.forClass(Object.class);
        verify(gateway).put(eq("/conversation-ai/agents/chat1/actions/act2"), put.capture(), anyString(), anyString());
        Map<String, Object> details = asMap(asMap(put.getValue()).get("details"));
        assertThat(details).containsEntry("handoverType", "custom").containsEntry("enabled", true)
                .containsEntry("assignToUserId", "user1").containsEntry("skipAssignToUser", false)
                .containsEntry("reactivateEnabled", false).containsEntry("finalMessage", "Passing you on.")
                .containsEntry("examples", List.of("a person please")).containsEntry("tags", List.of("handover"));

        Map<String, Object> stop = GhlActionExecutor.chatActionDetails(new StopBot("They say bye.", List.of("bye", "thanks"), "Bye!"));
        assertThat(stop).containsEntry("stopBotDetectionType", "Custom").containsEntry("stopBotExamples", List.of("bye", "thanks"))
                .containsEntry("enabled", true).containsEntry("reactivateEnabled", false);

        chat.deleteAction(7L, "chat1", "act2", "asset:42");
        verify(gateway).delete("/conversation-ai/agents/chat1/actions/act2", null, "loc-token", "loc1");
    }

    @Test
    void knowledgeBasesAndFaqsAreListedCreatedUpdatedAndRemoved() throws Exception {
        ObjectMapper json = new ObjectMapper();
        when(gateway.get(eq("/knowledge-bases/"), anyMap(), anyString(), anyString())).thenReturn(json.readTree(
                "{\"success\":true,\"data\":{\"knowledgeBases\":[{\"id\":\"kb1\",\"name\":\"CMO² FAQ – Website Assistant\"}],"
                        + "\"activeCount\":1,\"hasMore\":false}}"));
        assertThat(chat.knowledgeBases(7L, "CMO² FAQ")).containsExactly(new Option("kb1", "CMO² FAQ – Website Assistant"));
        verify(gateway).get("/knowledge-bases/", Map.of("locationId", "loc1", "limit", 50, "query", "CMO² FAQ"), "loc-token", "loc1");

        when(gateway.get(eq("/knowledge-bases/faqs"), anyMap(), anyString(), anyString())).thenReturn(json.readTree(
                "{\"count\":2,\"faqs\":[{\"id\":\"f1\",\"question\":\"Q1?\",\"answer\":\"A1\"},"
                        + "{\"id\":\"f2\",\"question\":\"Old?\",\"answer\":\"x\",\"deleted\":true}],\"hasMore\":false}"));
        assertThat(chat.faqs(7L, "kb1")).containsExactly(new GhlChat.Faq("f1", "Q1?", "A1"));

        when(gateway.post(eq("/knowledge-bases/"), any(), anyString(), anyString())).thenReturn(json.readTree(
                "{\"success\":true,\"data\":{\"id\":\"kb2\",\"name\":\"x\"}}"));
        assertThat(chat.createKnowledgeBase(7L, "CMO² FAQ – Bot", "desc", "asset:42")).isEqualTo("kb2");
        ArgumentCaptor<Object> kb = ArgumentCaptor.forClass(Object.class);
        verify(gateway).post(eq("/knowledge-bases/"), kb.capture(), anyString(), anyString());
        assertThat(asMap(kb.getValue())).containsEntry("locationId", "loc1").containsEntry("name", "CMO² FAQ – Bot");

        when(gateway.post(eq("/knowledge-bases/faqs"), any(), anyString(), anyString())).thenReturn(json.readTree(
                "{\"success\":true,\"faq\":{\"id\":\"f9\"}}"));
        assertThat(chat.saveFaq(7L, new SaveKnowledgeFaq(null, "kb2", "Q?", "A."), "asset:42")).isEqualTo("f9");
        ArgumentCaptor<Object> faq = ArgumentCaptor.forClass(Object.class);
        verify(gateway).post(eq("/knowledge-bases/faqs"), faq.capture(), anyString(), anyString());
        assertThat(asMap(faq.getValue())).isEqualTo(Map.of("locationId", "loc1", "question", "Q?", "answer", "A.", "knowledgeBaseId", "kb2"));

        assertThat(chat.saveFaq(7L, new SaveKnowledgeFaq("f9", "kb2", "Q?", "B."), "asset:42")).isEqualTo("f9");
        verify(gateway).put("/knowledge-bases/faqs/f9", Map.of("question", "Q?", "answer", "B."), "loc-token", "loc1");
        chat.deleteFaq(7L, "f9", "asset:42");
        verify(gateway).delete("/knowledge-bases/faqs/f9", null, "loc-token", "loc1");

        // Writing an FAQ changes what a live agent says, so it needs an approval like the agent itself.
        assertThatThrownBy(() -> executor.execute(7L, new SaveKnowledgeFaq(null, "kb2", "Q?", "A."), Actor.HUMAN, null))
                .isInstanceOf(ApiException.class);
    }
}
