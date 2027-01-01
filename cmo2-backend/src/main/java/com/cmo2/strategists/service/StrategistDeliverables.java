package com.cmo2.strategists.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A strategist session's deliverables: a short summary and one Markdown section per deliverable.
 * Stored as JSON in {@code strategist_sessions.deliverables_json}; sessions from before the structured
 * format hold free text, read as a single section.
 */
public record StrategistDeliverables(String summary, List<Section> sections) {

    public record Section(String title, String body) {}

    static final int LEGACY_SUMMARY_CHARS = 600;
    private static final ObjectMapper JSON = new ObjectMapper();

    public StrategistDeliverables {
        summary = summary == null ? "" : summary.strip();
        sections = sections == null ? List.of() : List.copyOf(sections);
    }

    public boolean isEmpty() {
        return summary.isEmpty() && sections.isEmpty();
    }

    /** Every section in full, as Markdown. */
    public String fullText() {
        StringBuilder sb = new StringBuilder();
        for (Section s : sections) {
            sb.append("### ").append(s.title()).append('\n').append(s.body().strip()).append("\n\n");
        }
        return sb.toString().strip();
    }

    /** What's stored: {"summary": …, "deliverables": [{"title", "body"}…]}. */
    public String toJson() {
        ObjectNode root = JSON.createObjectNode();
        root.put("summary", summary);
        ArrayNode items = root.putArray("deliverables");
        for (Section s : sections) items.addObject().put("title", s.title()).put("body", s.body());
        return root.toString();
    }

    /**
     * The AI's structured answer, kept to the agent's deliverable names (unknown titles dropped, a
     * repeated title kept once) and in the agent's own order.
     */
    public static StrategistDeliverables fromAnswer(JsonNode answer, List<String> names) {
        List<Section> found = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode item : answer.path("deliverables")) {
            String title = item.path("title").asText("").strip();
            String body = item.path("body").asText("").strip();
            if (title.isEmpty() || body.isEmpty() || (!names.isEmpty() && !names.contains(title)) || !seen.add(title)) continue;
            found.add(new Section(title, body));
        }
        found.sort((a, b) -> Integer.compare(order(names, a.title()), order(names, b.title())));
        return new StrategistDeliverables(answer.path("summary").asText(""), found);
    }

    /** Reads what a session stored: the structured JSON, or older free text as one section. */
    public static StrategistDeliverables parse(String stored) {
        if (stored == null || stored.isBlank()) return new StrategistDeliverables("", List.of());
        String text = stored.strip();
        if (text.startsWith("{")) {
            try {
                JsonNode root = JSON.readTree(text);
                if (root != null && root.has("deliverables")) {
                    List<Section> sections = new ArrayList<>();
                    for (JsonNode item : root.path("deliverables")) {
                        sections.add(new Section(item.path("title").asText(""), item.path("body").asText("")));
                    }
                    return new StrategistDeliverables(root.path("summary").asText(""), sections);
                }
            } catch (Exception ignored) {
                // Not our JSON: fall through and treat it as text.
            }
        }
        String summary = text.length() <= LEGACY_SUMMARY_CHARS ? text : text.substring(0, LEGACY_SUMMARY_CHARS) + "…";
        return new StrategistDeliverables(summary, List.of(new Section("Deliverables", text)));
    }

    private static int order(List<String> names, String title) {
        int i = names.indexOf(title);
        return i < 0 ? Integer.MAX_VALUE : i;
    }
}
