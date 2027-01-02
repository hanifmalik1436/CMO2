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
        } else if (kind.startsWith("STRAT_DELIVERABLES:") && request.jsonSchema() != null) {
            text = strategistDeliverables(kind.substring("STRAT_DELIVERABLES:".length()), request.jsonSchema(), request.userPrompt());
        } else if (kind.startsWith("AVATAR_OS:") && request.jsonSchema() != null) {
            text = StubAvatarOsWriter.step(kind.substring("AVATAR_OS:".length()), request.jsonSchema(), request.userPrompt());
        } else if ("AVATAR_FIELDS".equals(kind) && request.jsonSchema() != null) {
            text = """
                    {"name":"Careful Chris","coreDesire":"Health","niches":["Busy professionals","New to training"],\
                    "ageRange":"35-50 (estimate)","gender":"Mixed","location":"Near the gym","income":"$60k-$120k (estimate)",\
                    "companyRevenue":"","nicheSize":"Tens of thousands locally (estimate)","personalityTypes":["ISTJ","ISFJ"],\
                    "oneLiner":"A busy, careful beginner who wants to get fit without getting hurt or judged."}""";
        } else if ("OFFER_DRAFT".equals(kind)) {
            text = """
                    What it is: The main service described on the website (demo)
                    Who it's for: The people the website speaks to (demo)
                    Price: (to confirm)
                    What's included: (to confirm)
                    Guarantee: (to confirm)
                    Proof: (to confirm)""";
        } else if (kind.startsWith("AVATAR_OS_CHAT:")) {
            text = StubAvatarOsWriter.chat(kind.substring("AVATAR_OS_CHAT:".length()), request.userPrompt());
        } else if (request.jsonSchema() != null) {
            text = sampleJson(request.jsonSchema(), "answer").toString();
        } else if (kind.startsWith("WEBSITE:")) {
            text = websitePage(kind.substring("WEBSITE:".length()));
        } else if (kind.startsWith("STRAT:")) {
            text = strategistChat(kind.substring("STRAT:".length()), request.userPrompt());
        } else {
            text = switch (kind) {
                case "EMAIL_SEQUENCE" -> emailSequence();
                case "EMAIL" -> singleEmail();
                case "EBOOK" -> ebook();
                case "LANDING_PAGE" -> landingPage();
                case "BLOG_POST" -> blogPost();
                case "TRANSLATION" -> translate(request.userPrompt());
                case "SMS_CAMPAIGN" -> request.userPrompt().contains("{{capture_link}}") ? smsCampaignWithLink() : smsCampaign();
                case "SOCIAL_MEDIA" -> socialPack();
                case "VOICE_AGENT" -> voiceAgent();
                case "CHATBOT_SCRIPT" -> chatAgent();
                default -> genericAsset(kind);
            };
        }
        long inTokens = estimateTokens(request.fullSystemPrompt()) + estimateTokens(request.userPrompt());
        long outTokens = estimateTokens(text);
        return new AiResult(text, inTokens, outTokens, modelId + " (demo)");
    }

    /** Demo website pages, in the layout PromptRegistry.forWebsitePage asks for. */
    static String websitePage(String key) {
        return switch (key) {
            case "HOME" -> """
                    Title: Personal training that fits your life
                    Description: Coaching, classes and nutrition support that help busy people get stronger and feel better, week after week.
                    Headline: Get stronger without changing your whole life
                    Subheadline: Friendly coaching for busy people who want results they can keep.

                    ## Coaching built around you
                    Every plan starts with a conversation about your goals, your schedule and what has stopped you before.

                    ## Support between sessions
                    Simple check-ins keep you on track, so progress doesn't stop when you leave the gym.

                    ## A place that feels welcoming
                    No judgement and no crowds: just people who want to help you do your best.

                    ## What we offer
                    - **Personal training:** one-to-one sessions with a coach
                    - **Small-group classes:** strength and conditioning with a friendly group
                    - **Nutrition coaching:** simple habits that make a real difference

                    ## How it works
                    1. Book a free first visit.
                    2. Meet your coach and agree a plan.
                    3. Train, check in and see your progress.

                    Button: Book a free visit""";
            case "SERVICES" -> """
                    Title: Services | Training, classes and nutrition
                    Description: One-to-one training, small-group classes and nutrition coaching, each built around your goals.
                    Headline: Ways we can help
                    Subheadline: Pick the support that suits you, or combine them.

                    ## Personal training
                    For anyone who wants a plan made for them and a coach by their side.
                    - A first assessment and goal setting
                    - Sessions planned around your schedule
                    - Progress reviews every month

                    ## Small-group classes
                    For people who enjoy training with others.
                    - Strength and conditioning sessions
                    - Coaching on technique in every class

                    ## Nutrition coaching
                    For anyone who wants eating well to feel simple.
                    - Practical habits, not strict diets
                    - Regular check-ins

                    Button: Ask about a service""";
            case "ABOUT" -> """
                    Title: About us | Coaching with a personal touch
                    Description: Who we are, what we believe and why people choose to train with us.
                    Headline: Coaching with a personal touch
                    Subheadline: We help busy people build strength and habits that last.

                    ## Our story
                    We started because too many people felt gyms weren't made for them. We wanted a place where everyone gets real attention.

                    ## Our mission
                    To make getting fit feel achievable, friendly and worth it.

                    ## Who we serve
                    Busy adults who want to feel stronger and healthier, whatever their starting point.

                    ## Why choose us
                    - Plans built around your life
                    - Coaches who listen
                    - A welcoming, judgement-free space

                    Button: Come and meet us""";
            case "CONTACT" -> """
                    Title: Contact us | Book your free first visit
                    Description: Get in touch to ask a question or book a free first visit. We reply quickly.
                    Headline: Let's talk about your goals
                    Subheadline: Send us a message and we'll get back to you quickly.

                    ## What happens next
                    1. We read your message and reply, usually within one working day.
                    2. We suggest a time for a free first visit.
                    3. You meet your coach and decide if it's right for you.

                    Tell us a little about your goals and when you're usually free, and we'll take it from there.""";
            case "FAQ" -> """
                    Title: FAQ | Your questions answered
                    Description: Answers to the questions people ask most before they start training with us.
                    Headline: Questions, answered
                    Subheadline: Here's what people usually ask before they start.

                    ### Do I need to be fit to start?
                    Not at all. Every plan starts from where you are today.

                    ### How often should I train?
                    Most people start with two or three sessions a week. Your coach will suggest what suits you.

                    ### Can I try it before I commit?
                    Yes: your first visit is free, so you can meet a coach and see how it feels.

                    ### Do you help with nutrition?
                    Yes. Our nutrition coaching focuses on simple habits you can keep.

                    ### What should I bring?
                    Comfortable clothes, trainers and a bottle of water.

                    ### How much does it cost?
                    It depends on the support you choose. Get in touch and we'll explain the options.

                    Button: Ask us a question""";
            default -> """
                    Title: Start with a free first visit
                    Description: Meet a coach, talk about your goals and leave with a plan. Your first visit is free.
                    Headline: Your first visit is on us
                    Subheadline: Meet a coach, talk through your goals and leave with a clear plan.

                    ## What you get
                    A relaxed conversation about your goals, a look around, and a simple plan for your first weeks.

                    ## Who it's for
                    Anyone who wants to feel stronger and more energetic, whatever their starting point.

                    ## Why people choose us
                    - Coaching built around your schedule
                    - A friendly, judgement-free space
                    - Support between sessions

                    ## What happens next
                    Send your details and we'll suggest a time that suits you.

                    Button: Claim your free visit""";
        };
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
    /** Demo chat answer that shows how much of the conversation it was given. */
    private String strategistChat(String agentCode, String userPrompt) {
        String message = userPrompt;
        int at = userPrompt.lastIndexOf("The owner's new message:\n");
        if (at >= 0) {
            message = userPrompt.substring(at + "The owner's new message:\n".length());
            int end = message.indexOf("\n\nAnswer it in your role");
            if (end >= 0) message = message.substring(0, end);
        }
        int earlier = countOf(userPrompt, "\nOWNER: ") + (userPrompt.startsWith("OWNER: ") ? 1 : 0) + countOf(userPrompt, "\nYOU: ");
        String quoted = message.strip().length() <= 120 ? message.strip() : message.strip().substring(0, 120) + "…";
        return "**" + agentCode.replace('_', ' ') + " (demo)**\n\n"
                + "You asked: \"" + quoted + "\"\n\n"
                + (earlier == 0 ? "This is the start of our conversation." : "I have " + earlier + " earlier message"
                + (earlier == 1 ? "" : "s") + " of our conversation in view.")
                + "\n\n- A concrete next step for this customer\n- What to measure\n\n(Demo output — connect a real AI provider for live strategy.)";
    }

    private static int countOf(String text, String part) {
        int n = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + part.length())) n++;
        return n;
    }

    /** Demo deliverables: one section per name the schema allows, the agent's demo text in the first. */
    @SuppressWarnings("unchecked")
    private String strategistDeliverables(String agentCode, Map<String, Object> schema, String userPrompt) {
        List<String> names = List.of("Deliverables");
        try {
            Map<String, Object> items = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) schema.get("properties"))
                    .get("deliverables")).get("items");
            names = (List<String>) ((Map<String, Object>) ((Map<String, Object>) items.get("properties")).get("title")).get("enum");
        } catch (RuntimeException ignored) {
            // Fall back to one section.
        }
        boolean fromChat = userPrompt.contains("\nOWNER: ") || userPrompt.contains("The conversation so far");
        com.fasterxml.jackson.databind.node.ObjectNode root = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        root.put("summary", "Demo summary for " + agentCode.replace('_', ' ') + ": focus on the customer's best-fit audience "
                + "and one measurable offer this month" + (fromChat ? ", as agreed in the conversation." : "."));
        com.fasterxml.jackson.databind.node.ArrayNode items = root.putArray("deliverables");
        for (int i = 0; i < names.size(); i++) {
            String body = i == 0 ? strategistDeliverable(agentCode)
                    : "- Demo " + names.get(i).toLowerCase() + " for this customer\n- Next step and owner\n- How to measure it";
            items.addObject().put("title", names.get(i)).put("body", body);
        }
        return root.toString();
    }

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

    /** Demo SMS drip asking people to leave their email at the customer's lead capture link. */
    public static String smsCampaignWithLink() {
        return """
                Campaign: Free guide offer

                ## SMS 1
                Send: day 0
                Text: Hi {{first_name}}, it's the team at the studio. Get your free starter guide here: {{capture_link}} Reply STOP to opt out.

                ## SMS 2
                Send: day 3
                Text: Hi {{first_name}}, did the guide help? Reply YES and we'll book your free intro session.
                """;
    }

    /** Demo SMS drip, in the layout PromptRegistry asks for and the SMS panel reads. */
    public static String smsCampaign() {
        return """
                Campaign: New client welcome

                ## SMS 1
                Send: day 0
                Text: Hi {{first_name}}, it's the team at the studio. Thanks for reaching out! Want to book your free intro session? Reply YES. Reply STOP to opt out.

                ## SMS 2
                Send: day 2
                Text: Hi {{first_name}}, still thinking about your intro session? It takes 30 minutes and there's no commitment. Reply YES and we'll find a time.

                ## SMS 3
                Send: day 5
                Text: Quick one {{first_name}}: most people tell us the hardest part is starting. Reply with a day that suits you and we'll do the rest.

                ## SMS 4
                Send: day 9
                Text: Last message from us for now, {{first_name}}. When you're ready, just reply to this text and we'll get you booked in.
                """;
    }

    /** Demo Voice AI agent in the layout the voice agent panel reads. */
    private String chatAgent() {
        return """
                Bot name: Website Assistant
                Greeting: Hi there! I'm the team's AI assistant. What can I help you with today?

                ## Role and goal
                You answer the business's website chat and messages. Your main goal is to book people in for a free first visit.

                ## Who usually writes
                Busy people who want results but worry about time, cost and feeling out of place.

                ## How to write
                Warm, upbeat and brief: one to three sentences, one question at a time. Repeat details back to confirm them.

                ## Questions to ask
                Ask for their name, the best phone number or email, what they'd like help with, and the best time for a visit.

                ## FAQ
                ### What do you offer?
                Friendly, personal coaching that helps people reach their goals at their own pace.
                ### How do I get started?
                Book a free first visit and we'll talk through what you'd like to achieve.
                ### Is it suitable for beginners?
                Yes. Most people who come to us are just starting out, and everything is adapted to you.
                ### Can someone call me back?
                Of course. Share your name and number and someone from the team will be in touch.
                ### What should I bring to my first visit?
                Just comfortable clothes and any questions you have.

                ## Objections
                If they say they're too busy, mention that a first visit is short and can fit around their day.

                ## When to book or hand off
                Offer a booking once you know what they want. If they ask for a person, hand the chat over.

                Handoff when: The person asks to talk to someone, is unhappy, or asks about billing.
                Stop when: The person says goodbye or that they don't need anything else.
                """;
    }

    private String voiceAgent() {
        return """
                Agent name: Front Desk Assistant
                Welcome: Hi, thanks for calling! I'm the team's AI assistant. How can I help you today?

                ## Role and goal
                You answer calls for the business. Your main goal is to book the caller in for a free first visit.

                ## Who usually calls
                Busy people who want results but worry about time and about feeling out of place.

                ## How to talk
                Warm, upbeat and brief. Ask one question at a time and repeat details back to confirm them.

                ## Questions to ask
                Ask for their name, the best number to reach them, their email, what they'd like help with, and the best time for a visit.

                ## Answers
                If they ask what we offer, explain that we help people reach their goals with friendly coaching. For anything you don't know, offer to take a message.

                ## Objections
                If they say they're too busy, mention that a first visit is short and can fit around their day.

                ## When to book or transfer
                Offer a booking once you know what they want. If they ask for a person, transfer the call.

                SMS: Thanks for calling! We look forward to seeing you. Reply to this text if anything changes.
                Transfer when: The caller asks for a person or has a question about billing.
                """;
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
