package com.cmo2.ai.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Demo answers for Avatar OS steps: one section per title the schema allows, demo items where the
 * step lists some, and a summary that names the DATA the step was given, so the demo shows how each
 * step builds on the ones before.
 */
final class StubAvatarOsWriter {

    private static final ObjectMapper JSON = new ObjectMapper();

    private StubAvatarOsWriter() {}

    @SuppressWarnings("unchecked")
    static String step(String step, Map<String, Object> schema, String userPrompt) {
        Map<String, Object> props = (Map<String, Object>) schema.get("properties");
        List<String> titles = List.of("Result");
        try {
            Map<String, Object> sectionItem = (Map<String, Object>) ((Map<String, Object>) props.get("sections")).get("items");
            titles = (List<String>) ((Map<String, Object>) ((Map<String, Object>) sectionItem.get("properties")).get("title")).get("enum");
        } catch (RuntimeException ignored) {
            // One section.
        }
        List<String> data = dataLabels(userPrompt);
        ObjectNode root = JSON.createObjectNode();
        String summary = "Demo " + step.replace('_', ' ').toLowerCase() + " for this customer"
                + (data.isEmpty() ? "." : ", built on: " + String.join("; ", data) + ".");
        root.put("summary", summary.length() <= 800 ? summary : summary.substring(0, 799) + "…");
        ArrayNode sections = root.putArray("sections");
        for (String title : titles) {
            sections.addObject().put("title", title).put("body", body(step, title));
        }
        if (props.get("items") instanceof Map<?, ?> items && ((Map<String, Object>) items).get("items") instanceof Map<?, ?> item) {
            ArrayNode list = root.putArray("items");
            int n = "STORY_MINER".equals(step) ? 2 : 3;
            for (int i = 0; i < n; i++) {
                ObjectNode o = (ObjectNode) StubAiProvider.sampleJson((Map<String, Object>) item, "item");
                o.put("title", ("STORY_MINER".equals(step) ? "Demo story " : "Demo lead magnet idea ") + (i + 1));
                if (o.has("score")) o.put("score", 9 - i);
                list.add(o);
            }
        }
        return root.toString();
    }

    private static String body(String step, String title) {
        if ("LEAD_MAGNET".equals(step) && "Title and subtitle".equals(title)) {
            return "Title: The 7-Day Strength Starter\nSubtitle: A simple plan for busy people who want to feel stronger in a week\n"
                    + "Cover headlines:\n- Stronger in 7 days\n- No gym? No problem\n- Your first week, sorted";
        }
        if ("LEAD_MAGNET".equals(step) && "The content".equals(title)) {
            return "#### Day 1\n- [ ] 10 minutes of bodyweight squats and push-ups\n#### Day 2\n- [ ] A 20-minute walk\n"
                    + "#### Day 3\n- [ ] Repeat day 1 and add one round";
        }
        return "- Demo " + title.toLowerCase() + " for this customer\n- A concrete point from the avatar\n"
                + "- **Next:** what to do with it\n\n(Demo output — connect a real AI provider for real research.)";
    }

    /** Demo chat reply that quotes the message and shows how much of the conversation it was given. */
    static String chat(String step, String userPrompt) {
        String message = userPrompt;
        int at = userPrompt.lastIndexOf("The owner's new message:\n");
        if (at >= 0) {
            message = userPrompt.substring(at + "The owner's new message:\n".length());
            int end = message.indexOf("\n\nReply in your role");
            if (end >= 0) message = message.substring(0, end);
        }
        int earlier = count(userPrompt, "\nOWNER: ") + (userPrompt.startsWith("OWNER: ") ? 1 : 0) + count(userPrompt, "\nYOU: ")
                + (userPrompt.startsWith("YOU: ") ? 1 : 0);
        String quoted = message.strip().length() <= 120 ? message.strip() : message.strip().substring(0, 120) + "…";
        String next = "STORY_MINER".equals(step)
                ? "Thanks — what happened next? Tell me about the moment things started to change."
                : "Start with five people you already know in that group, and send each the short message from Partner 1.";
        return "You said: \"" + quoted + "\"\n\n" + (earlier == 0 ? "This is the start of our conversation." : "I have " + earlier
                + " earlier message" + (earlier == 1 ? "" : "s") + " of our conversation in view.") + "\n\n" + next
                + "\n\n(Demo output — connect a real AI provider for a real conversation.)";
    }

    private static List<String> dataLabels(String userPrompt) {
        List<String> labels = new ArrayList<>();
        for (String line : userPrompt.split("\n")) {
            if (line.startsWith("DATA: ")) labels.add(line.substring(6).strip());
        }
        return labels;
    }

    private static int count(String text, String part) {
        int n = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + part.length())) n++;
        return n;
    }
}
