package com.cmo2.integrations.gohighlevel;

import com.cmo2.integrations.gohighlevel.GhlVoice.Option;
import com.cmo2.integrations.gohighlevel.capability.Actor;
import com.cmo2.integrations.gohighlevel.capability.GhlAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.DeleteChatAgentAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.DeleteKnowledgeFaq;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListChatAgents;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListKnowledgeBases;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListKnowledgeFaqs;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListUsers;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveChatAgent;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveChatAgentAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveKnowledgeBase;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveKnowledgeFaq;
import com.cmo2.integrations.gohighlevel.capability.GhlActionExecutor;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * A customer's GHL Conversation AI: its chat agents, knowledge bases and FAQs, and its users (for
 * handovers). Everything that changes GHL goes through {@link GhlActionExecutor} with an approval
 * reference. Response shapes follow GHL's published docs and are read defensively.
 */
@Service
public class GhlChat {

    /** At most this many pages of agents are read (200 agents). */
    static final int MAX_AGENT_PAGES = 4;
    /** At most this many pages of FAQs are read (1,000 FAQs). */
    static final int MAX_FAQ_PAGES = 10;

    private final GhlActionExecutor executor;

    public GhlChat(GhlActionExecutor executor) {
        this.executor = executor;
    }

    /** One FAQ in a knowledge base. */
    public record Faq(String id, String question, String answer) {}

    public List<Option> agents(Long companyId, String nameQuery) {
        List<Option> out = new ArrayList<>();
        String after = null;
        for (int page = 0; page < MAX_AGENT_PAGES; page++) {
            String a = after;
            JsonNode body = executor.execute(companyId, GhlBlog.typed(() -> new ListChatAgents(nameQuery, a)), Actor.HUMAN, null);
            List<Option> found = options(body == null ? null : body.path("agents"));
            out.addAll(found);
            if (found.size() < GhlAction.CHAT_AGENT_PAGE) break;
            after = found.get(found.size() - 1).id();
        }
        return out;
    }

    /** Knowledge bases whose name contains {@code query} (all when null). */
    public List<Option> knowledgeBases(Long companyId, String query) {
        JsonNode body = executor.execute(companyId, new ListKnowledgeBases(query), Actor.HUMAN, null);
        JsonNode list = body == null ? null : body.path("data").path("knowledgeBases");
        if (list == null || !list.isArray()) list = body == null ? null : body.path("knowledgeBases");
        return options(list);
    }

    public List<Faq> faqs(Long companyId, String knowledgeBaseId) {
        List<Faq> out = new ArrayList<>();
        for (int page = 0; page < MAX_FAQ_PAGES; page++) {
            int offset = page * GhlAction.FAQ_PAGE;
            JsonNode body = executor.execute(companyId, GhlBlog.typed(() -> new ListKnowledgeFaqs(knowledgeBaseId, offset)),
                    Actor.HUMAN, null);
            JsonNode list = body == null ? null : body.path("faqs");
            int size = list != null && list.isArray() ? list.size() : 0;
            for (int i = 0; i < size; i++) {
                JsonNode f = list.get(i);
                String id = f.path("id").asText(f.path("_id").asText(""));
                if (id.isBlank() || f.path("deleted").asBoolean(false)) continue;
                out.add(new Faq(id, f.path("question").asText(""), f.path("answer").asText("")));
            }
            if (size < GhlAction.FAQ_PAGE || !body.path("hasMore").asBoolean(true)) break;
        }
        return out;
    }

    /** The sub-account's users, for assigning a handed-over conversation. */
    public List<Option> users(Long companyId) {
        JsonNode body = executor.execute(companyId, new ListUsers(), Actor.HUMAN, null);
        List<Option> out = new ArrayList<>();
        JsonNode users = body == null ? null : body.path("users");
        if (users != null && users.isArray()) {
            for (JsonNode u : users) {
                String id = u.path("id").asText("");
                String name = u.path("name").asText((u.path("firstName").asText("") + " " + u.path("lastName").asText("")).strip());
                if (!id.isBlank()) out.add(new Option(id, name.isBlank() ? u.path("email").asText(id) : name.strip()));
            }
        }
        return out;
    }

    /**
     * Creates or updates the agent and returns its id. Never retried: when GHL doesn't answer a
     * create, {@link GhlPostUnconfirmedException} says the agent may exist.
     */
    public String saveAgent(Long companyId, SaveChatAgent agent, String approvalRef) {
        JsonNode body = unconfirmedOnCreate(() -> executor.execute(companyId, agent, Actor.HUMAN, approvalRef),
                agent.agentId() == null);
        return body == null ? agent.agentId() : body.path("agentId").asText(agent.agentId());
    }

    /** Creates or replaces one action and returns its id. */
    public String saveAction(Long companyId, SaveChatAgentAction action, String approvalRef) {
        JsonNode body = executor.execute(companyId, action, Actor.HUMAN, approvalRef);
        return body == null ? action.actionId() : body.path("actionId").asText(action.actionId());
    }

    public void deleteAction(Long companyId, String agentId, String actionId, String approvalRef) {
        executor.execute(companyId, GhlBlog.typed(() -> new DeleteChatAgentAction(agentId, actionId)), Actor.HUMAN, approvalRef);
    }

    public String createKnowledgeBase(Long companyId, String name, String description, String approvalRef) {
        JsonNode body = executor.execute(companyId, GhlBlog.typed(() -> new SaveKnowledgeBase(name, description)),
                Actor.HUMAN, approvalRef);
        return body.path("knowledgeBaseId").asText();
    }

    /** Creates ({@code faqId} null) or updates one FAQ and returns its id. */
    public String saveFaq(Long companyId, SaveKnowledgeFaq faq, String approvalRef) {
        JsonNode body = executor.execute(companyId, faq, Actor.HUMAN, approvalRef);
        return body == null ? faq.faqId() : body.path("faqId").asText(faq.faqId());
    }

    public void deleteFaq(Long companyId, String faqId, String approvalRef) {
        executor.execute(companyId, GhlBlog.typed(() -> new DeleteKnowledgeFaq(faqId)), Actor.HUMAN, approvalRef);
    }

    private static JsonNode unconfirmedOnCreate(Supplier<JsonNode> call, boolean create) {
        try {
            return call.get();
        } catch (GhlApiException e) {
            throw create && GhlPostUnconfirmedException.isAmbiguous(e) && !(e instanceof GhlPostUnconfirmedException)
                    ? new GhlPostUnconfirmedException(e) : e;
        }
    }

    private static List<Option> options(JsonNode list) {
        List<Option> out = new ArrayList<>();
        if (list != null && list.isArray()) {
            for (JsonNode n : list) {
                String id = n.path("id").asText(n.path("_id").asText(""));
                String name = n.path("name").asText("");
                if (!id.isBlank()) out.add(new Option(id, name.isBlank() ? id : name.strip()));
            }
        }
        return out;
    }
}
