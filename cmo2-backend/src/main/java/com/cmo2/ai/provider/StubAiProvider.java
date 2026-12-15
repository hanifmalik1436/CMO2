package com.cmo2.ai.provider;

import com.cmo2.ai.AiMessages.AiRequest;
import com.cmo2.ai.AiMessages.AiResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Default provider: produces realistic, structured marketing copy with no network
 * call, so the whole generate → translate → deploy pipeline runs without an API key.
 * Token counts are estimated from text length so metering/CostGuard behave realistically.
 * Set {@code cmo2.ai.provider=anthropic} (+ an API key) to use real Claude generation.
 */
@Component
public class StubAiProvider implements AiProvider {

    @Override
    public String name() {
        return "stub";
    }

    @Override
    public AiResult generate(AiRequest request, String modelId) {
        String kind = request.kind() == null ? "" : request.kind();
        String text;
        if ("CONTENT_IDEAS".equals(kind) && request.jsonSchema() != null) {
            text = StubContentWriter.ideas(request.userPrompt(), maxItems(request.jsonSchema(), "ideas", 8));
        } else if (kind.startsWith("STUDIO:")) {
            text = StubContentWriter.piece(kind.substring("STUDIO:".length()), request.fullSystemPrompt(), request.userPrompt());
        } else if (kind.startsWith("AVATAR_SHORTEN:")) {
            // Demo: keep the first 5,000 characters of the section.
            String section = request.userPrompt().substring(request.userPrompt().indexOf('\n') + 1);
            int end = section.lastIndexOf("\n\nShorten this section");
            section = end < 0 ? section : section.substring(0, end);
            text = section.length() <= 5_000 ? section : section.substring(0, 5_000);
        } else if (kind.startsWith("AVATAR_MASTER:")) {
            text = StubAvatarWriter.master(kind.substring("AVATAR_MASTER:".length()), request.userPrompt());
        } else if (kind.startsWith("AVATAR:")) {
            text = StubAvatarWriter.section(kind.substring("AVATAR:".length()), request.userPrompt());
        } else if (request.jsonSchema() != null) {
            text = sampleJson(request.jsonSchema(), "answer").toString();
        } else if (kind.startsWith("STRAT:")) {
            text = strategistDeliverable(kind.substring("STRAT:".length()));
        } else {
            text = switch (kind) {
                case "EMAIL_SEQUENCE" -> emailSequence();
                case "EMAIL" -> singleEmail();
                case "EBOOK" -> ebook();
                case "LANDING_PAGE" -> landingPage();
                case "BLOG_POST" -> blogPost();
                case "TRANSLATION" -> translate(request.userPrompt());
                case "SMS_CAMPAIGN" -> smsCampaign();
                case "SOCIAL_MEDIA" -> socialPack();
                default -> genericAsset(kind);
            };
        }
        long inTokens = estimateTokens(request.fullSystemPrompt()) + estimateTokens(request.userPrompt());
        long outTokens = estimateTokens(text);
        return new AiResult(text, inTokens, outTokens, modelId + " (demo)");
    }

    /** Demo transcript, so recordings work end to end without an OpenAI key. */
    @Override
    public AiResult transcribe(byte[] audio, String filename, String mimeType, String modelId) {
        String text = "(Demo transcript: set an OpenAI key to transcribe real recordings.) Most of our customers "
                + "come to us after months of trying to sort the problem out alone. The first thing we do is listen. "
                + "Then we lay out every option in plain English, including the ones that don't involve us. "
                + "People tell us the relief comes from finally understanding where they stand. "
                + "The biggest mistake we see is waiting too long, because every month narrows the choices. "
                + "If you take one thing from this: ask for a straight answer early, before the deadline decides for you.";
        return new AiResult(text, Math.max(1, audio.length / 4000), estimateTokens(text), modelId + " (demo)");
    }

    /** Demo strategist deliverables; Market Analysis returns the TAM/SAM/SOM exit-criteria set. */
    private String strategistDeliverable(String agentCode) {
        if ("MARKET_ANALYSIS".equals(agentCode)) {
            return "# Market Analysis — Deliverables\n\n"
                    + "## TAM / SAM / SOM\n- TAM: $4.2B\n- SAM: $640M\n- SOM (yr 1): $18M\n\n"
                    + "## Segment heatmap\n- Agencies (3–50 staff): 🔥 high fit\n- Multi-brand operators: 🔥 high\n- Fractional CMOs: 🟧 medium\n- Growth SMBs: 🟧 medium\n\n"
                    + "## Jobs-to-be-done\n- \"Run all my marketing from one place.\"\n- \"Know what's working before the budget burns.\"\n- \"Produce on-brand content without a big team.\"\n\n"
                    + "## Audience hypotheses\n- Buyers feel pain from tool sprawl and manual reporting.\n\n"
                    + "## Top-10 keywords\nmarketing command center, agency dashboard, multi-brand marketing, "
                    + "marketing automation platform, CMO software, GoHighLevel alternative, AI marketing assistant, "
                    + "campaign analytics, lead generation software, marketing reporting tool\n";
        }
        return "# " + agentCode.replace('_', ' ') + " — Deliverables\n\n"
                + "Structured, on-brand recommendations covering each expected deliverable, "
                + "with concrete next steps and owners. (Demo output — connect a real AI provider for live strategy.)\n";
    }

    private long estimateTokens(String s) {
        return s == null ? 0 : Math.max(1, s.length() / 4);
    }

    private String emailSequence() {
        StringBuilder sb = new StringBuilder("# 7-Email Welcome Sequence\n\n");
        String[] themes = {"Welcome & quick win", "The big problem", "Your story", "Social proof",
                "Handle the objection", "The offer", "Last call"};
        for (int i = 0; i < themes.length; i++) {
            sb.append("## Email ").append(i + 1).append(" — ").append(themes[i]).append("\n");
            sb.append("Subject: ").append(themes[i]).append(" (open me)\n\n");
            sb.append("Hi {{first_name}},\n\nHere's a short, punchy message about \"")
              .append(themes[i].toLowerCase())
              .append("\" that moves the reader one step closer to booking. ")
              .append("Clear CTA at the end.\n\nTalk soon,\n{{sender}}\n\n---\n\n");
        }
        return sb.toString();
    }

    private String smsCampaign() {
        return "# SMS Drip (5 messages)\n"
                + "1. Hi {{first_name}}! Quick question — still interested in {{offer}}? Reply YES.\n"
                + "2. Spots are filling up for {{offer}}. Want me to hold one? 📅\n"
                + "3. Here's the link to grab your spot: {{link}}\n"
                + "4. Last chance for the {{offer}} bonus — ends tonight.\n"
                + "5. Doors closing. Reply STOP to opt out, or {{link}} to join.\n";
    }

    private String socialPack() {
        return "# Social Pack (5 posts)\n"
                + "1. [Hook] The one mistake costing you leads → ...\n"
                + "2. [Story] How {{company}} 3x'd bookings in 60 days.\n"
                + "3. [Tip] Steal this 2-line CTA we use everywhere.\n"
                + "4. [Proof] \"Best decision we made this year.\" — happy client.\n"
                + "5. [CTA] Comment 'INFO' and we'll send the playbook.\n";
    }

    /** Demo email in the layout the email panel reads: Subject, Preview, body, Button. */
    private String singleEmail() {
        return "Subject: Your free guide to a calmer decision\n"
                + "Preview: Five plain-English steps, and no pressure to call us.\n\n"
                + "Hi {{first_name}},\n\n"
                + "Most people we speak to have spent months trying to work things out alone. "
                + "So we wrote down what we tell every family in the first conversation.\n\n"
                + "**Inside the guide:**\n"
                + "- The three options most owners have, side by side\n"
                + "- The questions to ask before signing anything\n"
                + "- How to spot a lowball offer\n\n"
                + "It takes ten minutes to read, and it's yours to keep.\n\n"
                + "Talk soon,\nThe team\n\n"
                + "Button: Download the free guide";
    }

    /** Demo eBook with a title, sections and a closing call to action, for the PDF. */
    private String ebook() {
        return "# Your Three Paths Forward\n\n"
                + "A short guide for property owners who want a clear answer before a deadline decides for them.\n\n"
                + "## Who this guide is for\n"
                + "Owners who have **inherited a property**, fallen behind on taxes, or simply want to know their options.\n\n"
                + "## Path one: sell directly\n"
                + "- A fair cash offer within a week\n- No repairs, no showings\n- You choose the closing date\n\n"
                + "## Path two: refinance and keep it\n"
                + "1. Gather the last two years of statements\n2. Ask for a written payoff figure\n3. Compare two lenders\n\n"
                + "## Path three: list with an agent\n"
                + "Best when there is time to prepare the property and wait for the right buyer.\n\n"
                + "---\n\n"
                + "## Next step\n"
                + "Reply to our email or call us for a free, no-pressure conversation about which path fits you.";
    }

    /** Demo landing page in the layout the landing page panel reads. */
    private String landingPage() {
        return "Subject: A clear answer for your property, in one call\n"
                + "Preview: What we do, who we help, and what happens next.\n"
                + "Headline: Know your options before the deadline does\n"
                + "Subheadline: Plain-English help for owners who want a fair, fast decision.\n\n"
                + "## What we do\n"
                + "We look at your situation, explain every option side by side, and help you pick the one that fits.\n\n"
                + "## Who we help\n"
                + "- Owners who inherited a property\n- Families behind on taxes\n- Anyone who wants a second opinion\n\n"
                + "## Why people choose us\n"
                + "**No pressure, no fees to talk.** You get a written summary you can keep, whatever you decide.\n\n"
                + "## What happens next\n"
                + "A short call, a written summary within a day, and a decision on your schedule.\n\n"
                + "Button: Book a free call";
    }

    /** Demo blog post with a title, a description and sections. */
    private String blogPost() {
        return "# Three questions to ask before you sell an inherited home\n"
                + "Description: What to check first when a property comes to you, and how to avoid the most common costly mistake.\n\n"
                + "Inheriting a home is rarely simple. Before you decide anything, these three questions save time and money.\n\n"
                + "## 1. Who is on the title?\n"
                + "Until the title is in your name, you can't sell. Start with the county records.\n\n"
                + "## 2. What is owed on it?\n"
                + "- Property taxes\n- Any mortgage or liens\n- Utilities and insurance\n\n"
                + "## 3. What do you want from it?\n"
                + "Keep, rent or sell: each has a different timeline. **Write down your goal first.**\n\n"
                + "## Next step\n"
                + "If you'd like a second opinion, we're happy to talk it through, with no pressure.";
    }

    private String genericAsset(String kind) {
        String label = kind == null ? "Asset" : kind.replace('_', ' ');
        return "# " + label + "\n\n"
                + "## Headline\nA compelling, benefit-led headline for {{company}}.\n\n"
                + "## Body\nThree tight paragraphs of on-brand copy tailored to the audience, "
                + "leading naturally to a single clear call to action.\n\n"
                + "## Call to action\nBook your free consultation today → {{link}}\n";
    }

    private String translate(String body) {
        // Demo translation: marks the text as Spanish without a real translation engine.
        return "[ES] (traducción de demostración)\n\n" + (body == null ? "" : body);
    }

    @SuppressWarnings("unchecked")
    private static int maxItems(Map<String, Object> schema, String property, int fallback) {
        if (schema.get("properties") instanceof Map<?, ?> props && ((Map<String, Object>) props).get(property) instanceof Map<?, ?> arr
                && ((Map<String, Object>) arr).get("maxItems") instanceof Number n) {
            return n.intValue();
        }
        return fallback;
    }

    /** A small value that matches {@code schema}: one array item, the first enum value, labelled strings. */
    @SuppressWarnings("unchecked")
    static JsonNode sampleJson(Map<String, Object> schema, String name) {
        String type = String.valueOf(schema.get("type"));
        switch (type) {
            case "object" -> {
                ObjectNode o = JsonNodeFactory.instance.objectNode();
                Map<String, Object> props = schema.get("properties") instanceof Map<?, ?> p ? (Map<String, Object>) p : Map.of();
                props.forEach((field, sub) -> o.set(field, sampleJson((Map<String, Object>) sub, field)));
                return o;
            }
            case "array" -> {
                ArrayNode a = JsonNodeFactory.instance.arrayNode();
                if (schema.get("items") instanceof Map<?, ?> items) a.add(sampleJson((Map<String, Object>) items, name));
                return a;
            }
            case "number", "integer" -> {
                double min = schema.get("minimum") instanceof Number n ? n.doubleValue() : 0;
                return "integer".equals(type) ? JsonNodeFactory.instance.numberNode((long) min) : JsonNodeFactory.instance.numberNode(min);
            }
            case "boolean" -> {
                return JsonNodeFactory.instance.booleanNode(true);
            }
            default -> {
                if (schema.get("enum") instanceof List<?> values && !values.isEmpty()) {
                    return JsonNodeFactory.instance.textNode(String.valueOf(values.get(0)));
                }
                String text = "Demo " + name.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase();
                if (schema.get("maxLength") instanceof Number max && text.length() > max.intValue()) {
                    text = text.substring(0, max.intValue());
                }
                return JsonNodeFactory.instance.textNode(text);
            }
        }
    }
}
