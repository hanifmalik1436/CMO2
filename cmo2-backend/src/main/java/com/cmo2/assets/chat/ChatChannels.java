package com.cmo2.assets.chat;

import com.cmo2.integrations.gohighlevel.GhlChat;
import com.cmo2.integrations.gohighlevel.GhlChat.Faq;
import com.cmo2.integrations.gohighlevel.GhlMedia;
import com.cmo2.integrations.gohighlevel.GhlVoice;
import com.cmo2.integrations.gohighlevel.GhlVoice.Option;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveChatAgent;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveChatAgentAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveKnowledgeFaq;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * The customer's Conversation AI: live GoHighLevel when the connection reaches a real
 * sub-account, otherwise a demo that simulates every step so the screens work end to end.
 */
@Component
public class ChatChannels {

    /** Where a chat agent goes. */
    public interface ChatChannel {
        boolean live();

        List<Option> agents(Long companyId, String nameQuery);

        List<Option> calendars(Long companyId);

        List<Option> workflows(Long companyId);

        List<Option> users(Long companyId);

        List<Option> knowledgeBases(Long companyId, String query);

        List<Faq> faqs(Long companyId, String knowledgeBaseId);

        String createKnowledgeBase(Long companyId, String name, String description, String approvalRef);

        String saveFaq(Long companyId, SaveKnowledgeFaq faq, String approvalRef);

        void deleteFaq(Long companyId, String faqId, String approvalRef);

        String saveAgent(Long companyId, SaveChatAgent agent, String approvalRef);

        String saveAction(Long companyId, SaveChatAgentAction action, String approvalRef);

        void deleteAction(Long companyId, String agentId, String actionId, String approvalRef);
    }

    private final GhlMedia media;
    private final GhlChat chat;
    private final GhlVoice voice;

    public ChatChannels(GhlMedia media, GhlChat chat, GhlVoice voice) {
        this.media = media;
        this.chat = chat;
        this.voice = voice;
    }

    public ChatChannel forCompany(Long companyId) {
        return media.live(companyId) ? new Live(chat, voice) : DEMO;
    }

    private record Live(GhlChat g, GhlVoice v) implements ChatChannel {
        public boolean live() { return true; }
        public List<Option> agents(Long c, String q) { return g.agents(c, q); }
        public List<Option> calendars(Long c) { return v.calendars(c); }
        public List<Option> workflows(Long c) { return v.workflows(c); }
        public List<Option> users(Long c) { return g.users(c); }
        public List<Option> knowledgeBases(Long c, String q) { return g.knowledgeBases(c, q); }
        public List<Faq> faqs(Long c, String kb) { return g.faqs(c, kb); }
        public String createKnowledgeBase(Long c, String n, String d, String ref) { return g.createKnowledgeBase(c, n, d, ref); }
        public String saveFaq(Long c, SaveKnowledgeFaq f, String ref) { return g.saveFaq(c, f, ref); }
        public void deleteFaq(Long c, String id, String ref) { g.deleteFaq(c, id, ref); }
        public String saveAgent(Long c, SaveChatAgent a, String ref) { return g.saveAgent(c, a, ref); }
        public String saveAction(Long c, SaveChatAgentAction a, String ref) { return g.saveAction(c, a, ref); }
        public void deleteAction(Long c, String agentId, String actionId, String ref) { g.deleteAction(c, agentId, actionId, ref); }
    }

    static final ChatChannel DEMO = new ChatChannel() {
        public boolean live() { return false; }
        public List<Option> agents(Long c, String q) { return List.of(new Option("demo-chat-agent", "Website chat (demo)")); }
        public List<Option> calendars(Long c) { return List.of(new Option("demo-calendar", "Consultations (demo)")); }
        public List<Option> workflows(Long c) { return List.of(new Option("demo-workflow", "New lead follow-up (demo)")); }
        public List<Option> users(Long c) { return List.of(new Option("demo-user", "Front desk (demo)")); }
        public List<Option> knowledgeBases(Long c, String q) { return List.of(); }
        public List<Faq> faqs(Long c, String kb) { return List.of(); }
        public String createKnowledgeBase(Long c, String n, String d, String ref) { return "demo-kb-" + id(); }
        public String saveFaq(Long c, SaveKnowledgeFaq f, String ref) { return f.faqId() != null ? f.faqId() : "demo-faq-" + id(); }
        public void deleteFaq(Long c, String id, String ref) {}
        public String saveAgent(Long c, SaveChatAgent a, String ref) { return a.agentId() != null ? a.agentId() : "demo-chat-" + id(); }
        public String saveAction(Long c, SaveChatAgentAction a, String ref) {
            return a.actionId() != null ? a.actionId() : "demo-action-" + id();
        }
        public void deleteAction(Long c, String agentId, String actionId, String ref) {}
    };

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
