package com.cmo2.strangeloop.stages;

import com.cmo2.strategists.service.StrategistDeliverableProvider.ApprovedStrategy;
import com.cmo2.strategists.service.StrategistDeliverables;
import com.cmo2.strategists.service.StrategistDeliverables.Section;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ApprovedStrategyTextTest {

    private static ApprovedStrategy agent(String name, int phase, String day, int bodyChars) {
        return new ApprovedStrategy(name.toUpperCase(), name, phase, Instant.parse(day + "T10:00:00Z"),
                new StrategistDeliverables(name + " summary", List.of(new Section("Plan", "x".repeat(bodyChars)))));
    }

    private static List<Object> uses(ApprovedStrategyText.Built b) {
        return b.used().stream().map(m -> (Object) m.get("used")).toList();
    }

    @Test
    void everythingGoesInFullWhenItFits() {
        var built = ApprovedStrategyText.build(List.of(agent("Market", 1, "2026-12-01", 500), agent("Seo", 3, "2026-12-10", 500)), 60_000);
        assertThat(uses(built)).containsExactly("FULL", "FULL");
        assertThat(built.text()).contains("## Market (phase 1, approved 2026-12-01)", "Summary: Market summary", "### Plan",
                "## Seo (phase 3");
        assertThat(built.text().indexOf("## Market")).isLessThan(built.text().indexOf("## Seo")); // phase order kept
    }

    @Test
    void overTheCapTheOldestShrinkToSummariesThenDropOut() {
        var market = agent("Market", 1, "2026-12-01", 3_000);
        var seo = agent("Seo", 3, "2026-12-10", 3_000);
        var shrunk = ApprovedStrategyText.build(List.of(market, seo), 3_500);
        assertThat(uses(shrunk)).containsExactly("SUMMARY", "FULL");
        assertThat(shrunk.text()).contains("Market summary", "Only the summary fits").contains("x".repeat(3_000));

        var tight = ApprovedStrategyText.build(List.of(market, seo), 150);
        assertThat(uses(tight)).containsExactly("LEFT_OUT", "SUMMARY");
        assertThat(tight.text()).doesNotContain("Market summary").contains("Seo summary");
        assertThat(tight.used().get(0)).containsEntry("agent", "Market");
    }

    @Test
    void nothingApprovedGivesNoText() {
        assertThat(ApprovedStrategyText.build(List.of(), 60_000).text()).isEmpty();
    }

    @Test
    void olderFreeTextDeliverablesStillParse() {
        StrategistDeliverables legacy = StrategistDeliverables.parse("# Market Analysis\n\n## TAM\n" + "y".repeat(700));
        assertThat(legacy.sections()).extracting(Section::title).containsExactly("Deliverables");
        assertThat(legacy.summary()).hasSize(601).endsWith("…");
        StrategistDeliverables structured = StrategistDeliverables.parse(
                new StrategistDeliverables("Short", List.of(new Section("SWOT", "- strong"))).toJson());
        assertThat(structured.summary()).isEqualTo("Short");
        assertThat(structured.sections()).containsExactly(new Section("SWOT", "- strong"));
    }
}
