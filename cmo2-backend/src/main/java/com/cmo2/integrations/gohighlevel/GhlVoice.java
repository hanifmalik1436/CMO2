package com.cmo2.integrations.gohighlevel;

import com.cmo2.integrations.gohighlevel.capability.Actor;
import com.cmo2.integrations.gohighlevel.capability.GhlAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.DeleteVoiceAgentAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListCalendars;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListPhoneNumbers;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListVoiceAgents;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListVoices;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListWorkflows;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveVoiceAgent;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveVoiceAgentAction;
import com.cmo2.integrations.gohighlevel.capability.GhlActionExecutor;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * A customer's GHL Voice AI: its agents, phone numbers, calendars and workflows, and agents and
 * call actions saved through {@link GhlActionExecutor}, so nothing reaches callers without an
 * approval reference. Response shapes follow GHL's published docs and are read defensively.
 */
@Service
public class GhlVoice {

    /** At most this many pages of agents are read (200 agents). */
    static final int MAX_AGENT_PAGES = 4;

    private final GhlActionExecutor executor;

    public GhlVoice(GhlActionExecutor executor) {
        this.executor = executor;
    }

    /** An agent, number, calendar or workflow: GHL's id and what it's called. */
    public record Option(String id, String name) {}

    /** A voice from GHL's library; {@code previewUrl} is a short audio sample. */
    public record Voice(String id, String name, String gender, String accent, String previewUrl, boolean recommended) {}

    /** At most this many pages of voices are read (200 voices). */
    static final int MAX_VOICE_PAGES = 10;

    /**
     * Voices that speak {@code language}, recommended first; for {@code agentId} when given.
     * Voices GHL is removing are left out.
     */
    public List<Voice> voices(Long companyId, String agentId, String language) {
        List<Voice> out = new ArrayList<>();
        for (int page = 1; page <= MAX_VOICE_PAGES; page++) {
            int p = page;
            JsonNode body = executor.execute(companyId, GhlBlog.typed(() -> new ListVoices(agentId, language, p)), Actor.HUMAN, null);
            JsonNode list = body == null ? null : body.path("voices");
            int size = list != null && list.isArray() ? list.size() : 0;
            for (int i = 0; i < size; i++) {
                JsonNode v = list.get(i);
                String id = v.path("voiceId").asText(v.path("id").asText(""));
                if (id.isBlank() || v.path("deprecated").asBoolean(false)) continue;
                String name = v.path("name").asText("").strip();
                out.add(new Voice(id, name.isBlank() ? id : name, blankToNull(v.path("gender").asText("")),
                        blankToNull(v.path("accent").asText("")), blankToNull(v.path("previewUrl").asText("")),
                        v.path("recommended").asBoolean(false)));
            }
            if (size < GhlAction.VOICE_PAGE) break;
        }
        out.sort((a, b) -> Boolean.compare(b.recommended(), a.recommended()));
        return out;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    public List<Option> agents(Long companyId, String nameQuery) {
        List<Option> out = new ArrayList<>();
        for (int page = 1; page <= MAX_AGENT_PAGES; page++) {
            int p = page;
            JsonNode body = executor.execute(companyId, GhlBlog.typed(() -> new ListVoiceAgents(nameQuery, p)), Actor.HUMAN, null);
            List<Option> found = options(body == null ? null : body.path("agents"), "agentName");
            out.addAll(found);
            if (found.size() < GhlAction.VOICE_AGENT_PAGE) break;
        }
        return out;
    }

    /** Numbers that can take calls (all of them when GHL doesn't say). The id is the number itself. */
    public List<Option> numbers(Long companyId) {
        return numbers(companyId, "voice");
    }

    /** The sub-account's numbers that can send texts (GHL's {@code capabilities.sms}); used to warn before an SMS push. */
    public List<Option> smsNumbers(Long companyId) {
        return numbers(companyId, "sms");
    }

    private List<Option> numbers(Long companyId, String capability) {
        JsonNode body = executor.execute(companyId, new ListPhoneNumbers(), Actor.HUMAN, null);
        JsonNode list = body == null ? null : body.path("data").path("numbers");
        if (list == null || !list.isArray()) list = body == null ? null : body.path("numbers");
        List<Option> out = new ArrayList<>();
        if (list != null && list.isArray()) {
            for (JsonNode n : list) {
                String number = n.path("phoneNumber").asText("");
                JsonNode can = n.path("capabilities").path(capability);
                if (number.isBlank() || (can.isBoolean() && !can.asBoolean())) continue;
                String name = n.path("friendlyName").asText("");
                out.add(new Option(number, name.isBlank() || name.equals(number) ? number : number + " (" + name.strip() + ")"));
            }
        }
        return out;
    }

    public List<Option> calendars(Long companyId) {
        JsonNode body = executor.execute(companyId, new ListCalendars(), Actor.HUMAN, null);
        return options(body == null ? null : body.path("calendars"), "name");
    }

    public List<Option> workflows(Long companyId) {
        JsonNode body = executor.execute(companyId, new ListWorkflows(), Actor.HUMAN, null);
        return options(body == null ? null : body.path("workflows"), "name");
    }

    /**
     * Creates or updates the agent and returns its id. Never retried: when GHL doesn't answer a
     * create, {@link GhlPostUnconfirmedException} says the agent may exist.
     */
    public String saveAgent(Long companyId, SaveVoiceAgent agent, String approvalRef) {
        JsonNode body = unconfirmedOnCreate(() -> executor.execute(companyId, agent, Actor.HUMAN, approvalRef),
                agent.agentId() == null);
        return body == null ? agent.agentId() : body.path("agentId").asText(agent.agentId());
    }

    /** Creates or replaces one call action and returns its id. */
    public String saveAction(Long companyId, SaveVoiceAgentAction action, String approvalRef) {
        JsonNode body = unconfirmedOnCreate(() -> executor.execute(companyId, action, Actor.HUMAN, approvalRef),
                action.actionId() == null);
        return body == null ? action.actionId() : body.path("actionId").asText(action.actionId());
    }

    public void deleteAction(Long companyId, String actionId, String agentId, String approvalRef) {
        executor.execute(companyId, GhlBlog.typed(() -> new DeleteVoiceAgentAction(actionId, agentId)), Actor.HUMAN, approvalRef);
    }

    private static JsonNode unconfirmedOnCreate(java.util.function.Supplier<JsonNode> call, boolean create) {
        try {
            return call.get();
        } catch (GhlApiException e) {
            throw create && GhlPostUnconfirmedException.isAmbiguous(e) && !(e instanceof GhlPostUnconfirmedException)
                    ? new GhlPostUnconfirmedException(e) : e;
        }
    }

    private static List<Option> options(JsonNode list, String nameField) {
        List<Option> out = new ArrayList<>();
        if (list != null && list.isArray()) {
            for (JsonNode n : list) {
                String id = n.path("id").asText(n.path("_id").asText(""));
                String name = n.path(nameField).asText(n.path("name").asText(""));
                if (!id.isBlank()) out.add(new Option(id, name.isBlank() ? id : name.strip()));
            }
        }
        return out;
    }
}
