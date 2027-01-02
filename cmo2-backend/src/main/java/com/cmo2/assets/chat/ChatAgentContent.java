package com.cmo2.assets.chat;

import com.cmo2.assets.email.MergeFields;
import com.cmo2.integrations.gohighlevel.capability.GhlAction;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A chat agent draft as the AI writes it: "Bot name:", "Greeting:", the script in "## " sections,
 * an "## FAQ" section of "### " questions with short answers, "Handoff when:" and "Stop when:".
 * Spanish labels are accepted, because drafts are translated. The FAQ goes to a GHL knowledge
 * base; the rest of the unlabelled text is the script.
 */
public record ChatAgentContent(String botName, String greeting, String script, List<Faq> faqs,
                               String handoffWhen, String stopWhen) {

    /** The longest greeting CMO² accepts: one chat message. */
    public static final int MAX_GREETING = 300;
    /** The longest one-sentence condition ("Handoff when:", "Stop when:"). */
    public static final int MAX_CONDITION = 500;

    public record Faq(String question, String answer) {}

    public ChatAgentContent {
        faqs = faqs == null ? List.of() : List.copyOf(faqs);
    }

    private static final Pattern NAME = label("bot name|agent name|nombre del bot|nombre del asistente|nombre del agente");
    private static final Pattern GREETING = label("greeting|welcome(?: message)?|saludo|bienvenida|mensaje de bienvenida");
    private static final Pattern HANDOFF = label("hand ?off when|handover when|hand over when|"
            + "pasar a una persona cuando|derivar cuando|transferir cuando|traspasar cuando");
    private static final Pattern STOP = label("stop when|parar cuando|detener(?:se)? cuando|terminar cuando|dejar de responder cuando");
    private static final Pattern FAQ_HEADING = Pattern.compile(
            "^\\s*##\\s+(?:faqs?|frequently asked questions|preguntas frecuentes|preguntas)\\s*:?\\s*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SECTION = Pattern.compile("^\\s*##\\s+\\S.*$");
    private static final Pattern QUESTION = Pattern.compile("^\\s*###\\s+(?:[QP]\\s*:\\s*)?(.+?)\\s*$",
            Pattern.CASE_INSENSITIVE);

    private static Pattern label(String names) {
        return Pattern.compile("^\\s*(?:[#>*_]+\\s*)*(?:" + names + ")\\s*(?:\\*\\*|__)?\\s*:\\s*(?:\\*\\*|__)?\\s*(.*?)\\s*(?:\\*\\*|__)?\\s*$",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    public static ChatAgentContent parse(String body) {
        String name = null, greeting = null, handoff = null, stop = null;
        List<String> rest = new ArrayList<>();
        List<Faq> faqs = new ArrayList<>();
        boolean inFaq = false;
        String question = null;
        StringBuilder answer = new StringBuilder();
        for (String line : (body == null ? "" : body).split("\n", -1)) {
            Matcher m;
            if (name == null && (m = NAME.matcher(line)).matches()) { name = clean(m.group(1)); continue; }
            if (greeting == null && (m = GREETING.matcher(line)).matches()) { greeting = clean(m.group(1)); continue; }
            if (handoff == null && (m = HANDOFF.matcher(line)).matches()) { handoff = clean(m.group(1)); continue; }
            if (stop == null && (m = STOP.matcher(line)).matches()) { stop = clean(m.group(1)); continue; }
            if (FAQ_HEADING.matcher(line).matches()) {
                inFaq = true;
                continue;
            }
            if (inFaq && SECTION.matcher(line).matches() && !line.strip().startsWith("###")) {
                addFaq(faqs, question, answer);
                question = null;
                inFaq = false;
            }
            if (inFaq) {
                Matcher q = QUESTION.matcher(line);
                if (q.matches()) {
                    addFaq(faqs, question, answer);
                    question = stripBold(q.group(1));
                } else if (question != null && !line.isBlank()) {
                    String a = line.strip().replaceFirst("^(?i)[AR]\\s*:\\s*", "");
                    if (!answer.isEmpty()) answer.append(' ');
                    answer.append(a);
                }
                continue;
            }
            rest.add(line);
        }
        if (inFaq) addFaq(faqs, question, answer);
        return new ChatAgentContent(name, greeting, String.join("\n", rest).strip().replaceAll("\n{3,}", "\n\n"),
                faqs, handoff, stop);
    }

    private static void addFaq(List<Faq> faqs, String question, StringBuilder answer) {
        String a = answer.toString().strip();
        answer.setLength(0);
        if (question == null || question.isBlank() || a.isEmpty()) return;
        faqs.add(new Faq(question.strip(), a));
    }

    /** Why this agent can't be pushed yet, or null. */
    public String problem() {
        if (botName == null) return "The agent has no name: start the draft with 'Bot name: …' (regenerate older chatbot scripts)";
        if (botName.length() > GhlAction.MAX_CHAT_AGENT_NAME) {
            return "The bot name is longer than " + GhlAction.MAX_CHAT_AGENT_NAME + " characters: shorten it in the draft";
        }
        if (greeting == null) return "The agent has no greeting: add a 'Greeting: …' line";
        if (greeting.length() > MAX_GREETING) {
            return "The greeting is longer than " + MAX_GREETING + " characters (" + greeting.length() + "): shorten the 'Greeting:' line";
        }
        if (script.isBlank()) return "The agent has no script";
        if (faqs.isEmpty()) return "The draft has no FAQ: add an '## FAQ' section with '### ' questions and short answers";
        if (faqs.size() > GhlAction.MAX_FAQS) return "The FAQ has more than " + GhlAction.MAX_FAQS + " questions: remove some";
        Set<String> seen = new LinkedHashSet<>();
        for (Faq f : faqs) {
            if (f.question().length() > GhlAction.MAX_FAQ_QUESTION) return "An FAQ question is too long: \"" + clip(f.question(), 60) + "…\"";
            if (f.answer().length() > GhlAction.MAX_FAQ_ANSWER) return "The answer to \"" + clip(f.question(), 60) + "\" is too long";
            if (!seen.add(f.question().toLowerCase(Locale.ROOT))) return "The FAQ asks \"" + clip(f.question(), 60) + "\" twice";
        }
        if (handoffWhen != null && handoffWhen.length() > MAX_CONDITION) return "The 'Handoff when:' line is too long";
        if (stopWhen != null && stopWhen.length() > MAX_CONDITION) return "The 'Stop when:' line is too long";
        Set<String> fields = MergeFields.all(botName, greeting, script, handoffWhen, stopWhen,
                String.join("\n", faqs.stream().map(f -> f.question() + "\n" + f.answer()).toList()));
        if (!fields.isEmpty()) {
            return "The draft has placeholders a chat agent can't fill (" + String.join(", ", fields)
                    + "): replace them with plain words";
        }
        return null;
    }

    /** The FAQ as Markdown, for the prompt when it isn't in a knowledge base. */
    public String faqMarkdown() {
        StringBuilder sb = new StringBuilder("## FAQ\n");
        for (Faq f : faqs) sb.append("### ").append(f.question()).append("\n").append(f.answer()).append("\n");
        return sb.toString().strip();
    }

    /** The text of one "## " section of the script (heading matched case-insensitively by its start), or null. */
    public String section(String... headingStarts) {
        String current = null;
        StringBuilder out = null;
        for (String line : script.split("\n", -1)) {
            if (SECTION.matcher(line).matches()) {
                if (out != null) break;
                current = line.strip().substring(2).strip().toLowerCase(Locale.ROOT);
                for (String h : headingStarts) {
                    if (current.startsWith(h.toLowerCase(Locale.ROOT))) {
                        out = new StringBuilder();
                        break;
                    }
                }
            } else if (out != null) {
                out.append(line).append("\n");
            }
        }
        String v = out == null ? null : out.toString().strip();
        return v == null || v.isEmpty() ? null : v;
    }

    private static String stripBold(String s) {
        String v = s.strip();
        if (v.startsWith("**") && v.endsWith("**") && v.length() > 4) v = v.substring(2, v.length() - 2).strip();
        return v;
    }

    private static String clean(String s) {
        if (s == null) return null;
        String v = s.strip();
        if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"") || v.startsWith("“") && v.endsWith("”"))) {
            v = v.substring(1, v.length() - 1).strip();
        }
        return v.isEmpty() ? null : v;
    }

    private static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
