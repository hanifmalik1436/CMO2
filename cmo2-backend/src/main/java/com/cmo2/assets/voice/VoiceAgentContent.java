package com.cmo2.assets.voice;

import com.cmo2.integrations.gohighlevel.capability.GhlAction;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A Voice AI agent draft as the AI writes it: "Agent name:", "Welcome:", the call script in
 * "## " sections, "SMS:" (the follow-up text) and "Transfer when:". Spanish labels are accepted,
 * because drafts are translated. Everything that isn't a labelled line is the script.
 */
public record VoiceAgentContent(String agentName, String welcome, String script, String sms, String transferWhen) {

    private static final Pattern NAME = label("agent name|nombre del agente");
    private static final Pattern WELCOME = label("welcome(?: message)?|greeting|bienvenida|saludo|mensaje de bienvenida");
    private static final Pattern SMS = label("sms|text message|follow-up sms|mensaje de texto|sms de seguimiento");
    private static final Pattern TRANSFER = label("transfer when|transferir(?: la llamada)? (?:cuando|si)|transferencia cuando");

    private static Pattern label(String names) {
        return Pattern.compile("^\\s*(?:[#>*_]+\\s*)*(?:" + names + ")\\s*(?:\\*\\*|__)?\\s*:\\s*(?:\\*\\*|__)?\\s*(.*?)\\s*(?:\\*\\*|__)?\\s*$",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    public static VoiceAgentContent parse(String body) {
        String name = null, welcome = null, sms = null, transfer = null;
        List<String> rest = new ArrayList<>();
        for (String line : (body == null ? "" : body).split("\n", -1)) {
            Matcher m;
            if (name == null && (m = NAME.matcher(line)).matches()) name = clean(m.group(1));
            else if (welcome == null && (m = WELCOME.matcher(line)).matches()) welcome = clean(m.group(1));
            else if (sms == null && (m = SMS.matcher(line)).matches()) sms = clean(m.group(1));
            else if (transfer == null && (m = TRANSFER.matcher(line)).matches()) transfer = clean(m.group(1));
            else rest.add(line);
        }
        return new VoiceAgentContent(name, welcome, String.join("\n", rest).strip(), sms, transfer);
    }

    /** Why this agent can't be pushed yet, or null. */
    public String problem() {
        if (agentName == null) return "The agent has no name: start the draft with 'Agent name: …'";
        if (agentName.length() > GhlAction.MAX_VOICE_AGENT_NAME) {
            return "The agent name is longer than " + GhlAction.MAX_VOICE_AGENT_NAME + " characters: shorten it in the draft";
        }
        if (welcome == null) return "The agent has no greeting: add a 'Welcome: …' line";
        if (welcome.length() > GhlAction.MAX_VOICE_WELCOME) {
            return "The greeting is longer than " + GhlAction.MAX_VOICE_WELCOME + " characters (" + welcome.length()
                    + "): shorten the 'Welcome:' line";
        }
        if (script.isBlank()) return "The agent has no call script";
        return null;
    }

    /** Why the follow-up SMS can't be used, or null. */
    public String smsProblem() {
        if (sms == null) return "The draft has no 'SMS: …' line for the follow-up text";
        if (sms.length() > GhlAction.MAX_VOICE_MESSAGE) {
            return "The follow-up SMS is longer than " + GhlAction.MAX_VOICE_MESSAGE + " characters";
        }
        return null;
    }

    private static String clean(String s) {
        if (s == null) return null;
        String v = s.strip();
        if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"") || v.startsWith("“") && v.endsWith("”"))) {
            v = v.substring(1, v.length() - 1).strip();
        }
        return v.isEmpty() ? null : v;
    }
}
