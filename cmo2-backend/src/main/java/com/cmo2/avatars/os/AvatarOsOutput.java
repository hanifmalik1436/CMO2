package com.cmo2.avatars.os;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What an Avatar OS step wrote: a short summary, titled Markdown sections, and for some steps a list
 * of items (lead magnet ideas, the story bank). Stored as JSON in {@code avatar_os_works.output_json}.
 */
public record AvatarOsOutput(String summary, List<Section> sections, List<Map<String, Object>> items) {

    private static final ObjectMapper JSON = new ObjectMapper();

    public record Section(String title, String body) {}

    public AvatarOsOutput {
        summary = summary == null ? "" : summary.strip();
        sections = sections == null ? List.of() : List.copyOf(sections);
        items = items == null ? List.of() : List.copyOf(items);
    }

    public boolean isEmpty() {
        return summary.isBlank() && sections.isEmpty() && items.isEmpty();
    }

    public String section(String title) {
        return sections.stream().filter(s -> s.title().equals(title)).map(Section::body).findFirst().orElse(null);
    }

    /** The summary, then every section under a '### ' heading, then the items as a list: what later steps read. */
    public String fullText() {
        StringBuilder b = new StringBuilder();
        if (!summary.isBlank()) b.append("Summary: ").append(summary).append("\n\n");
        for (Section s : sections) {
            b.append("### ").append(s.title()).append('\n').append(s.body().strip()).append("\n\n");
        }
        for (int i = 0; i < items.size(); i++) {
            b.append(i + 1).append(". ").append(itemText(items.get(i))).append('\n');
        }
        return b.toString().strip();
    }

    /** One item on one line: "title: field value; field value". */
    public static String itemText(Map<String, Object> item) {
        StringBuilder b = new StringBuilder(String.valueOf(item.getOrDefault("title", "Item")));
        String sep = ": ";
        for (Map.Entry<String, Object> e : item.entrySet()) {
            if (e.getKey().equals("title") || e.getValue() == null) continue;
            b.append(sep).append(e.getKey()).append(' ').append(String.valueOf(e.getValue()).replaceAll("\\s+", " ").strip());
            sep = "; ";
        }
        return b.toString();
    }

    /**
     * The AI's answer, kept to the section titles it may use (each once, in its order) and to
     * {@code maxItems} items. The schema has already been checked by {@code AiService.generateJson}.
     */
    @SuppressWarnings("unchecked")
    public static AvatarOsOutput fromAnswer(JsonNode answer, List<String> titles, int maxItems) {
        List<Section> sections = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode s : answer.path("sections")) {
            String title = s.path("title").asText("");
            String body = s.path("body").asText("").strip();
            if (titles.contains(title) && !body.isEmpty() && seen.add(title)) sections.add(new Section(title, body));
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (JsonNode item : answer.path("items")) {
            if (items.size() >= maxItems) break;
            if (item.isObject()) items.add(JSON.convertValue(item, Map.class));
        }
        return new AvatarOsOutput(answer.path("summary").asText(""), sections, items);
    }

    public String toJson() {
        ObjectNode root = JSON.createObjectNode();
        root.put("summary", summary);
        ArrayNode list = root.putArray("sections");
        sections.forEach(s -> list.addObject().put("title", s.title()).put("body", s.body()));
        ArrayNode itemList = root.putArray("items");
        items.forEach(i -> itemList.add(JSON.valueToTree(i)));
        return root.toString();
    }

    /** Null or unreadable gives an empty output. */
    @SuppressWarnings("unchecked")
    public static AvatarOsOutput parse(String stored) {
        if (stored == null || stored.isBlank()) return new AvatarOsOutput("", List.of(), List.of());
        try {
            JsonNode root = JSON.readTree(stored);
            List<Section> sections = new ArrayList<>();
            for (JsonNode s : root.path("sections")) {
                sections.add(new Section(s.path("title").asText(""), s.path("body").asText("")));
            }
            List<Map<String, Object>> items = new ArrayList<>();
            for (JsonNode i : root.path("items")) {
                if (i.isObject()) items.add(JSON.convertValue(i, Map.class));
            }
            return new AvatarOsOutput(root.path("summary").asText(""), sections, items);
        } catch (Exception e) {
            return new AvatarOsOutput("", List.of(), List.of());
        }
    }

    /** A copy with one section's body (or the summary, for title "Summary") replaced. */
    public AvatarOsOutput withEdit(String title, String body) {
        if ("Summary".equals(title)) return new AvatarOsOutput(body, sections, items);
        List<Section> out = new ArrayList<>();
        boolean found = false;
        for (Section s : sections) {
            if (s.title().equals(title)) {
                out.add(new Section(title, body));
                found = true;
            } else {
                out.add(s);
            }
        }
        if (!found) throw new IllegalArgumentException(title);
        return new AvatarOsOutput(summary, out, items);
    }
}
