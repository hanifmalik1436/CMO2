package com.cmo2.assets;

import com.cmo2.assets.chat.ChatAgentPublisher;
import com.cmo2.assets.domain.AssetStatus;
import com.cmo2.assets.dto.AssetDtos.ChatPushRequest;
import com.cmo2.assets.events.AssetPublishedEvent;
import com.cmo2.assets.repository.AssetRepository;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlChat;
import com.cmo2.integrations.gohighlevel.GhlEmail;
import com.cmo2.integrations.gohighlevel.GhlPostUnconfirmedException;
import com.cmo2.integrations.gohighlevel.GhlVoice;
import com.cmo2.integrations.gohighlevel.GhlVoice.Option;
import com.cmo2.integrations.gohighlevel.GoHighLevelConnector;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ChatBooking;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.HumanHandover;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveChatAgent;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveChatAgentAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveKnowledgeFaq;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.StopBot;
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
import java.util.concurrent.atomic.AtomicInteger;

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
 * Chat agents through the real API: an approved chatbot script becomes a GHL Conversation AI
 * agent with its FAQ in a knowledge base CMO² keeps in step; auto-pilot needs the owner's
 * confirmation, and the actions CMO² made are kept in step. GHL is a mocked {@link GhlChat}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ChatAgentFlowTest {

    private static final List<String> QUESTIONS = List.of("What do you offer?", "How do I get started?",
            "Is it suitable for beginners?", "Can someone call me back?", "What should I bring to my first visit?");

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    AssetRepository assets;
    @Autowired
    ChatAgentPublisher chat;
    @Autowired
    Published published;

    @MockBean
    GhlChat ghlChat;
    @MockBean
    GhlVoice ghlVoice;
    @MockBean
    GhlEmail ghlEmail;
    @SpyBean
    GoHighLevelConnector ghl;

    @TestConfiguration
    static class Events {
        @Bean
        Published chatPublished() {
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
        String token = ok(call(null, HttpMethod.POST, "/api/auth/register", Map.of("email", "chat." + UUID.randomUUID() + "@example.com",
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
                Map.of("type", "CHATBOT_SCRIPT", "brief", "Website chat, book free first visits"))).get("english").get("id").asLong();
    }

    private long approvedAgent(String token, long company) throws Exception {
        long id = draft(token, company);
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

    private static Map<String, Object> push(String agentId, String mode, boolean confirmLive, boolean booking,
                                            boolean handover, boolean stop, boolean confirmRetry) {
        Map<String, Object> body = new HashMap<>();
        body.put("agentId", agentId);
        body.put("agentName", "Website Assistant");
        body.put("mode", mode);
        body.put("channels", List.of("WebChat", "Live_Chat"));
        body.put("waitSeconds", 5);
        body.put("autoPilotMaxMessages", 50);
        body.put("confirmLive", confirmLive);
        body.put("pushFaqs", true);
        if (booking) body.put("booking", Map.of("calendarId", "cal1", "onlySendLink", true));
        body.put("handover", handover);
        body.put("handoverUserId", "user1");
        body.put("handoverTags", List.of("chat-handover"));
        body.put("stopBot", stop);
        body.put("workflowIds", List.of());
        body.put("confirmRetry", confirmRetry);
        return body;
    }

    private void live(long company) {
        doReturn(true).when(ghl).isLive(any());
        when(ghlChat.agents(eq(company), any())).thenReturn(List.of(new Option("chatOld", "Old agent")));
        when(ghlChat.users(company)).thenReturn(List.of(new Option("user1", "Front desk")));
        when(ghlVoice.calendars(company)).thenReturn(List.of(new Option("cal1", "Consultations")));
        when(ghlVoice.workflows(company)).thenReturn(List.of(new Option("wf1", "New lead")));
        AtomicInteger n = new AtomicInteger();
        when(ghlChat.saveFaq(eq(company), any(), any())).thenAnswer(i -> {
            SaveKnowledgeFaq f = i.getArgument(1);
            return f.faqId() != null ? f.faqId() : "f" + n.incrementAndGet();
        });
    }

    private static void as(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                role, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void anAgentGoesToConversationAiWithItsFaqAndIsKeptInStep() throws Exception {
        String token = register();
        long company = company(token);
        live(company);
        long agent = approvedAgent(token, company);
        String a = "/api/assets/" + agent + "/chat-agent/";
        String ref = "asset:" + agent;

        JsonNode options = ok(call(token, HttpMethod.GET, a + "options", null));
        assertThat(options.get("live").asBoolean()).isTrue();
        assertThat(options.get("problem").isNull()).isTrue();
        assertThat(options.get("botName").asText()).isEqualTo("Website Assistant");
        assertThat(options.get("faqs")).hasSize(5);
        assertThat(options.get("users").get(0).get("id").asText()).isEqualTo("user1");
        assertThat(options.get("channels")).hasSize(7);
        String prompt = options.get("prompt").asText();
        assertThat(prompt).startsWith("BUSINESS FACTS").contains("- Business: Acme Fitness", "FIRST MESSAGE", "## Role and goal",
                "RULES", "Never give medical, legal or financial advice", "knowledge base").doesNotContain("### What do you offer?");

        // 1. Auto-pilot replies to real contacts on its own: refused without the confirmation, nothing sent.
        call(token, HttpMethod.POST, a + "push", push(null, "auto-pilot", false, false, false, false, false))
                .andExpect(status().isBadRequest());
        verify(ghlChat, never()).saveAgent(anyLong(), any(), anyString());
        verify(ghlChat, never()).createKnowledgeBase(anyLong(), any(), any(), any());

        // 2. Created switched off, with its FAQ, booking, handover and stop: pushed but not Published.
        when(ghlChat.knowledgeBases(eq(company), any())).thenReturn(List.of());
        when(ghlChat.createKnowledgeBase(eq(company), eq("CMO² FAQ – Website Assistant"), any(), eq(ref))).thenReturn("kb1");
        when(ghlChat.faqs(company, "kb1")).thenReturn(List.of());
        when(ghlChat.saveAgent(eq(company), any(), eq(ref))).thenReturn("chat1");
        when(ghlChat.saveAction(eq(company), any(), eq(ref))).thenReturn("act-book", "act-hand", "act-stop");
        JsonNode first = ok(call(token, HttpMethod.POST, a + "push", push(null, "off", false, true, true, true, false)));
        assertThat(first.get("status").asText()).isEqualTo("ACCEPTED");
        assertThat(first.get("externalRef").asText()).isEqualTo("chat1");
        assertThat(first.get("errorMessage").isNull()).isTrue();
        assertThat(first.get("settings").get("knowledgeBaseId").asText()).isEqualTo("kb1");
        assertThat(first.get("settings").get("actions").get("HANDOVER").asText()).isEqualTo("act-hand");

        ArgumentCaptor<SaveKnowledgeFaq> faqs = ArgumentCaptor.forClass(SaveKnowledgeFaq.class);
        verify(ghlChat, times(5)).saveFaq(eq(company), faqs.capture(), eq(ref));
        assertThat(faqs.getAllValues()).extracting(SaveKnowledgeFaq::question).containsExactlyElementsOf(QUESTIONS);
        assertThat(faqs.getAllValues()).allSatisfy(f -> {
            assertThat(f.faqId()).isNull();
            assertThat(f.knowledgeBaseId()).isEqualTo("kb1");
        });

        ArgumentCaptor<SaveChatAgent> saved = ArgumentCaptor.forClass(SaveChatAgent.class);
        verify(ghlChat).saveAgent(eq(company), saved.capture(), eq(ref));
        SaveChatAgent created = saved.getValue();
        assertThat(created.agentId()).isNull();
        assertThat(created.mode()).isEqualTo("off");
        assertThat(created.channels()).containsExactly("WebChat", "Live_Chat");
        assertThat(created.knowledgeBaseIds()).containsExactly("kb1");
        assertThat(created.fullPrompt()).isEqualTo(prompt);
        assertThat(created.goal()).contains("free first visit");
        assertThat(created.businessName()).isEqualTo("Acme Fitness");

        ArgumentCaptor<SaveChatAgentAction> actions = ArgumentCaptor.forClass(SaveChatAgentAction.class);
        verify(ghlChat, times(3)).saveAction(eq(company), actions.capture(), eq(ref));
        assertThat(actions.getAllValues()).allSatisfy(x -> assertThat(x.agentId()).isEqualTo("chat1"));
        assertThat(actions.getAllValues().get(0).params()).isEqualTo(new ChatBooking("cal1", true));
        HumanHandover handover = (HumanHandover) actions.getAllValues().get(1).params();
        assertThat(handover.triggerCondition()).contains("billing");
        assertThat(handover.assignToUserId()).isEqualTo("user1");
        assertThat(handover.tags()).containsExactly("chat-handover");
        assertThat(((StopBot) actions.getAllValues().get(2).params()).triggerCondition()).contains("goodbye");
        assertThat(assets.findById(agent).orElseThrow().getStatus()).isEqualTo(AssetStatus.APPROVED);
        assertThat(published.events).noneMatch(e -> e.assetId().equals(agent));

        // 3. Switched to suggestive: the same agent and knowledge base; a changed answer is updated,
        //    an FAQ no longer in the script removed, the unticked actions removed. Now it's Published.
        reset(ghlChat);
        live(company);
        when(ghlChat.faqs(company, "kb1")).thenReturn(List.of(
                new GhlChat.Faq("f1", QUESTIONS.get(0), "Something else entirely."),
                new GhlChat.Faq("f2", QUESTIONS.get(1), "Book a free first visit and we'll talk through what you'd like to achieve."),
                new GhlChat.Faq("f3", QUESTIONS.get(2), "Yes. Most people who come to us are just starting out, and everything is adapted to you."),
                new GhlChat.Faq("f4", QUESTIONS.get(3), "Of course. Share your name and number and someone from the team will be in touch."),
                new GhlChat.Faq("f5", QUESTIONS.get(4), "Just comfortable clothes and any questions you have."),
                new GhlChat.Faq("f6", "Do you have parking?", "Yes.")));
        when(ghlChat.saveAgent(eq(company), any(), any())).thenReturn("chat1");
        when(ghlChat.saveAction(eq(company), any(), any())).thenReturn("act-stop");
        JsonNode second = ok(call(token, HttpMethod.POST, a + "push", push("chat1", "suggestive", false, false, false, true, false)));
        assertThat(second.get("status").asText()).isEqualTo("ACCEPTED");
        verify(ghlChat, never()).createKnowledgeBase(anyLong(), any(), any(), any());
        verify(ghlChat).saveFaq(eq(company), faqs.capture(), any());
        assertThat(faqs.getValue().faqId()).isEqualTo("f1");
        verify(ghlChat).deleteFaq(company, "f6", ref);
        verify(ghlChat).saveAgent(eq(company), saved.capture(), any());
        assertThat(saved.getValue().agentId()).isEqualTo("chat1");
        assertThat(saved.getValue().mode()).isEqualTo("suggestive");
        verify(ghlChat).saveAction(eq(company), actions.capture(), any());
        assertThat(actions.getValue().actionId()).isEqualTo("act-stop");
        verify(ghlChat).deleteAction(company, "chat1", "act-book", ref);
        verify(ghlChat).deleteAction(company, "chat1", "act-hand", ref);
        assertThat(second.get("settings").get("actions").has("HANDOVER")).isFalse();
        assertThat(assets.findById(agent).orElseThrow().getStatus()).isEqualTo(AssetStatus.DEPLOYED);
        assertThat(published.events).anyMatch(e -> e.assetId().equals(agent));

        // 4. Auto-pilot once the owner confirms.
        ok(call(token, HttpMethod.POST, a + "push", push("chat1", "auto-pilot", true, false, false, true, false)));
        verify(ghlChat, times(2)).saveAgent(eq(company), saved.capture(), any());
        assertThat(saved.getValue().mode()).isEqualTo("auto-pilot");
        assertThat(saved.getValue().autoPilotMaxMessages()).isEqualTo(50);
    }

    @Test
    void aRefusedKnowledgeBasePutsTheFaqInThePromptAndAnUnansweredCreateIsNeverRepeatedBlindly() throws Exception {
        String token = register();
        long company = company(token);
        live(company);
        long agent = approvedAgent(token, company);
        String a = "/api/assets/" + agent + "/chat-agent/";

        when(ghlChat.knowledgeBases(eq(company), any())).thenThrow(new GhlApiException(403, "missing knowledge-bases.readonly"));
        when(ghlChat.saveAgent(eq(company), any(), any())).thenReturn("chat7");
        JsonNode res = ok(call(token, HttpMethod.POST, a + "push", push(null, "suggestive", false, false, false, false, false)));
        assertThat(res.get("status").asText()).isEqualTo("ACCEPTED");
        assertThat(res.get("errorMessage").asText()).contains("Knowledge base", "missing knowledge-bases.readonly");
        ArgumentCaptor<SaveChatAgent> saved = ArgumentCaptor.forClass(SaveChatAgent.class);
        verify(ghlChat).saveAgent(eq(company), saved.capture(), any());
        assertThat(saved.getValue().knowledgeBaseIds()).isEmpty();
        assertThat(saved.getValue().fullPrompt()).contains("## FAQ", "### What do you offer?");

        // A second draft whose create goes unanswered.
        long other = approvedAgent(token, company);
        String b = "/api/assets/" + other + "/chat-agent/";
        reset(ghlChat);
        live(company);
        when(ghlChat.knowledgeBases(eq(company), any())).thenReturn(List.of(new Option("kb5", "CMO² FAQ – Website Assistant")));
        when(ghlChat.faqs(company, "kb5")).thenReturn(List.of());
        when(ghlChat.saveAgent(eq(company), any(), any())).thenThrow(new GhlPostUnconfirmedException(new GhlApiException(0, "timed out")));
        assertThat(ok(call(token, HttpMethod.POST, b + "push", push(null, "suggestive", false, false, false, false, false)))
                .get("status").asText()).isEqualTo("UNCONFIRMED");
        call(token, HttpMethod.POST, b + "push", push(null, "suggestive", false, false, false, false, false)).andExpect(status().isConflict());

        // Confirmed retry: the agent the unanswered call made is found by name and updated; the knowledge base is reused.
        reset(ghlChat);
        live(company);
        when(ghlChat.knowledgeBases(eq(company), any())).thenReturn(List.of(new Option("kb5", "CMO² FAQ – Website Assistant")));
        when(ghlChat.faqs(company, "kb5")).thenReturn(List.of());
        when(ghlChat.agents(company, "Website Assistant")).thenReturn(List.of(new Option("chat9", "Website Assistant")));
        when(ghlChat.saveAgent(eq(company), any(), any())).thenReturn("chat9");
        assertThat(ok(call(token, HttpMethod.POST, b + "push", push(null, "suggestive", false, false, false, false, true)))
                .get("externalRef").asText()).isEqualTo("chat9");
        verify(ghlChat).saveAgent(eq(company), saved.capture(), any());
        assertThat(saved.getValue().agentId()).isEqualTo("chat9");
        assertThat(saved.getValue().knowledgeBaseIds()).containsExactly("kb5");
        verify(ghlChat, never()).createKnowledgeBase(anyLong(), any(), any(), any());
    }

    @Test
    void draftsMustBeApprovedAndRequestsChecked() throws Exception {
        String token = register();
        long company = company(token);
        live(company);
        long draft = draft(token, company);
        call(token, HttpMethod.GET, "/api/assets/" + draft + "/chat-agent/options", null).andExpect(status().isConflict());
        call(token, HttpMethod.POST, "/api/assets/" + draft + "/chat-agent/push", push(null, "off", false, false, false, false, false))
                .andExpect(status().isConflict());

        long agent = approvedAgent(token, company);
        String a = "/api/assets/" + agent + "/chat-agent/";
        Map<String, Object> badChannel = push(null, "off", false, false, false, false, false);
        badChannel.put("channels", List.of("Telegram"));
        call(token, HttpMethod.POST, a + "push", badChannel).andExpect(status().isBadRequest());
        Map<String, Object> noChannel = push(null, "off", false, false, false, false, false);
        noChannel.put("channels", List.of());
        call(token, HttpMethod.POST, a + "push", noChannel).andExpect(status().isBadRequest());
        call(token, HttpMethod.POST, a + "push", push(null, "always", false, false, false, false, false)).andExpect(status().isBadRequest());
        verify(ghlChat, never()).saveAgent(anyLong(), any(), anyString());

        // A voice agent isn't a chat agent, and the generic publish refuses chat agents.
        long voice = ok(call(token, HttpMethod.POST, "/api/companies/" + company + "/assets",
                Map.of("type", "VOICE_AGENT", "brief", "Receptionist"))).get("english").get("id").asLong();
        ok(call(token, HttpMethod.POST, "/api/assets/" + voice + "/approve", null));
        call(token, HttpMethod.GET, "/api/assets/" + voice + "/chat-agent/options", null).andExpect(status().isBadRequest());
        call(token, HttpMethod.POST, "/api/assets/" + agent + "/deploy", Map.of("platform", "GOHIGHLEVEL")).andExpect(status().isConflict());
    }

    @Test
    void anotherAgencyGetsNotFoundAndOnlyOwnersAndAdminsPush() throws Exception {
        String token = register();
        long company = company(token);
        long agent = approvedAgent(token, company);
        String other = register();
        String a = "/api/assets/" + agent + "/chat-agent/";
        call(other, HttpMethod.GET, a + "options", null).andExpect(status().isNotFound());
        call(other, HttpMethod.POST, a + "push", push(null, "off", false, false, false, false, false)).andExpect(status().isNotFound());

        // Demo connection: Conversation AI is simulated end to end.
        JsonNode options = ok(call(token, HttpMethod.GET, a + "options", null));
        assertThat(options.get("live").asBoolean()).isFalse();
        JsonNode demo = ok(call(token, HttpMethod.POST, a + "push", push(null, "suggestive", false, true, true, true, false)));
        assertThat(demo.get("status").asText()).isEqualTo("ACCEPTED");
        assertThat(demo.get("settings").get("knowledgeBaseId").asText()).startsWith("demo-kb-");

        TenantContext.set(assets.findById(agent).orElseThrow().getTenantId(), null);
        ChatPushRequest request = new ChatPushRequest(null, "Website Assistant", "off", List.of("WebChat"), 0, 75, false, true,
                null, false, null, null, false, null, false);
        for (String role : List.of("STRATEGIST", "ANALYST")) {
            as(role);
            assertThatThrownBy(() -> chat.options(agent)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> chat.push(agent, request)).isInstanceOf(AccessDeniedException.class);
        }
        verify(ghlChat, never()).saveAgent(anyLong(), any(), anyString());
    }
}
