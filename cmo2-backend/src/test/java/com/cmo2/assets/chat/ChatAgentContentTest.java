package com.cmo2.assets.chat;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChatAgentContentTest {

    private static final String DRAFT = """
            **Bot name:** Website Assistant
            Greeting: "Hi! I'm the team's AI assistant. How can I help?"

            ## Role and goal
            Book people in for a free first visit.

            ## How to write
            Warm and brief.

            ## FAQ
            ### What do you offer?
            Friendly coaching
            at your own pace.
            ### **Is parking free?**
            A: Yes, right outside.
            ### A question with no answer

            ## Objections
            Too busy: a first visit is short.

            Handoff when: They ask for a person.
            Stop when: They say goodbye.
            """;

    @Test
    void readsTheLabelsTheFaqAndTheScript() {
        ChatAgentContent c = ChatAgentContent.parse(DRAFT);
        assertThat(c.botName()).isEqualTo("Website Assistant");
        assertThat(c.greeting()).isEqualTo("Hi! I'm the team's AI assistant. How can I help?");
        assertThat(c.handoffWhen()).isEqualTo("They ask for a person.");
        assertThat(c.stopWhen()).isEqualTo("They say goodbye.");
        assertThat(c.faqs()).containsExactly(new ChatAgentContent.Faq("What do you offer?", "Friendly coaching at your own pace."),
                new ChatAgentContent.Faq("Is parking free?", "Yes, right outside."));
        // The FAQ leaves the script (it goes to the knowledge base); the other sections stay.
        assertThat(c.script()).contains("## Role and goal", "## Objections").doesNotContain("What do you offer", "## FAQ");
        assertThat(c.section("role")).isEqualTo("Book people in for a free first visit.");
        assertThat(c.section("how to write")).isEqualTo("Warm and brief.");
        assertThat(c.section("pricing")).isNull();
        assertThat(c.faqMarkdown()).startsWith("## FAQ\n### What do you offer?\nFriendly coaching at your own pace.");
        assertThat(c.problem()).isNull();
    }

    @Test
    void acceptsSpanishLabels() {
        ChatAgentContent c = ChatAgentContent.parse("""
                Nombre del bot: Asistente web
                Saludo: ¡Hola! Soy el asistente de IA del equipo.
                ## Rol y objetivo
                Reservar visitas.
                ## Preguntas frecuentes
                ### ¿Qué ofrecen?
                Entrenamiento personal.
                Pasar a una persona cuando: Pide hablar con alguien.
                Parar cuando: Se despide.
                """);
        assertThat(c.botName()).isEqualTo("Asistente web");
        assertThat(c.greeting()).startsWith("¡Hola!");
        assertThat(c.faqs()).containsExactly(new ChatAgentContent.Faq("¿Qué ofrecen?", "Entrenamiento personal."));
        assertThat(c.handoffWhen()).isEqualTo("Pide hablar con alguien.");
        assertThat(c.stopWhen()).isEqualTo("Se despide.");
        assertThat(c.problem()).isNull();
    }

    @Test
    void explainsWhyADraftCantBePushed() {
        assertThat(ChatAgentContent.parse("A free-text chatbot script from before.").problem()).contains("Bot name");
        assertThat(ChatAgentContent.parse("Bot name: " + "x".repeat(41)).problem()).contains("40 characters");
        assertThat(ChatAgentContent.parse("Bot name: Bot\n## Role\nHelp.").problem()).contains("greeting");
        assertThat(ChatAgentContent.parse("Bot name: Bot\nGreeting: " + "x".repeat(301) + "\n## Role\nHelp.").problem())
                .contains("300 characters");
        assertThat(ChatAgentContent.parse("Bot name: Bot\nGreeting: Hi\n## Role\nHelp.").problem()).contains("no FAQ");
        assertThat(ChatAgentContent.parse("Bot name: Bot\nGreeting: Hi {{first_name}}\n## Role\nHelp.\n## FAQ\n### Q?\nA.").problem())
                .contains("{{first_name}}");
        assertThat(ChatAgentContent.parse("Bot name: Bot\nGreeting: Hi\n## Role\nHelp.\n## FAQ\n### Q?\nA.\n### q?\nB.").problem())
                .contains("twice");
    }
}
