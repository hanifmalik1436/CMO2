package com.cmo2.strangeloop.stages;

import com.cmo2.strategists.service.StrategistDeliverableProvider.ApprovedStrategy;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The approved strategist deliverables as one text for the cycle plan: every agent's sections in full,
 * within a character cap. Over the cap, the oldest approvals shrink to their summary, then drop out.
 */
final class ApprovedStrategyText {

    enum Use { FULL, SUMMARY, LEFT_OUT }

    /** The text for the prompt (empty when nothing is approved) and how each agent was used. */
    record Built(String text, List<Map<String, Object>> used) {}

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);

    private ApprovedStrategyText() {}

    static Built build(List<ApprovedStrategy> approved, int maxChars) {
        int n = approved.size();
        Use[] use = new Use[n];
        String[] full = new String[n];
        String[] brief = new String[n];
        for (int i = 0; i < n; i++) {
            ApprovedStrategy a = approved.get(i);
            String head = "## " + a.agentName() + " (phase " + a.phase() + ", approved " + DAY.format(a.approvedAt()) + ")\n";
            String summary = a.deliverables().summary().isBlank() ? "" : "Summary: " + a.deliverables().summary() + "\n";
            brief[i] = head + summary;
            full[i] = head + summary + "\n" + a.deliverables().fullText() + "\n";
            use[i] = Use.FULL;
        }
        // Oldest approvals give way first.
        List<Integer> oldestFirst = new ArrayList<>();
        for (int i = 0; i < n; i++) oldestFirst.add(i);
        oldestFirst.sort(Comparator.comparing(i -> approved.get(i).approvedAt()));

        while (length(use, full, brief) > maxChars) {
            Integer next = oldestFirst.stream().filter(i -> use[i] == Use.FULL).findFirst()
                    .orElseGet(() -> oldestFirst.stream().filter(i -> use[i] == Use.SUMMARY).findFirst().orElse(null));
            if (next == null) break;
            use[next] = use[next] == Use.FULL ? Use.SUMMARY : Use.LEFT_OUT;
        }

        StringBuilder text = new StringBuilder();
        List<Map<String, Object>> used = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (use[i] == Use.FULL) text.append(full[i]).append('\n');
            else if (use[i] == Use.SUMMARY) text.append(brief[i]).append("(Only the summary fits; the full deliverables are in CMO².)\n\n");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("agent", approved.get(i).agentName());
            row.put("approvedAt", approved.get(i).approvedAt().toString());
            row.put("used", use[i].name());
            used.add(row);
        }
        return new Built(text.toString().strip(), used);
    }

    private static int length(Use[] use, String[] full, String[] brief) {
        int total = 0;
        for (int i = 0; i < use.length; i++) {
            if (use[i] == Use.FULL) total += full[i].length() + 1;
            else if (use[i] == Use.SUMMARY) total += brief[i].length() + 60;
        }
        return total;
    }
}
