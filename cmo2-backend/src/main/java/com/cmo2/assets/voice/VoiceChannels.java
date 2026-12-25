package com.cmo2.assets.voice;

import com.cmo2.integrations.gohighlevel.GhlMedia;
import com.cmo2.integrations.gohighlevel.GhlVoice;
import com.cmo2.integrations.gohighlevel.GhlVoice.Option;
import com.cmo2.integrations.gohighlevel.GhlVoice.Voice;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveVoiceAgent;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveVoiceAgentAction;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * The customer's Voice AI: live GoHighLevel when the connection reaches a real sub-account,
 * otherwise a demo that simulates every step so the screens work end to end.
 */
@Component
public class VoiceChannels {

    /** Where a voice agent goes. */
    public interface VoiceChannel {
        boolean live();

        List<Option> agents(Long companyId, String nameQuery);

        List<Option> numbers(Long companyId);

        List<Voice> voices(Long companyId, String agentId, String language);

        List<Option> calendars(Long companyId);

        List<Option> workflows(Long companyId);

        String saveAgent(Long companyId, SaveVoiceAgent agent, String approvalRef);

        String saveAction(Long companyId, SaveVoiceAgentAction action, String approvalRef);

        void deleteAction(Long companyId, String actionId, String agentId, String approvalRef);
    }

    private final GhlMedia media;
    private final GhlVoice voice;

    public VoiceChannels(GhlMedia media, GhlVoice voice) {
        this.media = media;
        this.voice = voice;
    }

    public VoiceChannel forCompany(Long companyId) {
        return media.live(companyId) ? new Live(voice) : DEMO;
    }

    private record Live(GhlVoice g) implements VoiceChannel {
        public boolean live() { return true; }
        public List<Option> agents(Long c, String q) { return g.agents(c, q); }
        public List<Option> numbers(Long c) { return g.numbers(c); }
        public List<Voice> voices(Long c, String agentId, String language) { return g.voices(c, agentId, language); }
        public List<Option> calendars(Long c) { return g.calendars(c); }
        public List<Option> workflows(Long c) { return g.workflows(c); }
        public String saveAgent(Long c, SaveVoiceAgent a, String ref) { return g.saveAgent(c, a, ref); }
        public String saveAction(Long c, SaveVoiceAgentAction a, String ref) { return g.saveAction(c, a, ref); }
        public void deleteAction(Long c, String actionId, String agentId, String ref) { g.deleteAction(c, actionId, agentId, ref); }
    }

    static final VoiceChannel DEMO = new VoiceChannel() {
        public boolean live() { return false; }
        public List<Option> agents(Long c, String q) { return List.of(new Option("demo-agent", "Front desk (demo)")); }
        public List<Option> numbers(Long c) { return List.of(new Option("+15555550100", "+15555550100 (Main line, demo)")); }
        public List<Voice> voices(Long c, String agentId, String language) {
            return List.of(new Voice("demo-voice-ava", "Ava (demo)", "female", "American", null, true),
                    new Voice("demo-voice-leo", "Leo (demo)", "male", "British", null, false));
        }
        public List<Option> calendars(Long c) { return List.of(new Option("demo-calendar", "Consultations (demo)")); }
        public List<Option> workflows(Long c) { return List.of(new Option("demo-workflow", "New caller follow-up (demo)")); }
        public String saveAgent(Long c, SaveVoiceAgent a, String ref) {
            return a.agentId() != null ? a.agentId() : "demo-agent-" + UUID.randomUUID().toString().substring(0, 8);
        }
        public String saveAction(Long c, SaveVoiceAgentAction a, String ref) {
            return a.actionId() != null ? a.actionId() : "demo-action-" + UUID.randomUUID().toString().substring(0, 8);
        }
        public void deleteAction(Long c, String actionId, String agentId, String ref) {}
    };
}
