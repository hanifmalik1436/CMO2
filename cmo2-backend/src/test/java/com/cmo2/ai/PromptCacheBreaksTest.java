package com.cmo2.ai;

import com.cmo2.ai.AiMessages.AiRequest;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The prompts that send the same data again on the next call (Avatar Lab sections, Content Studio
 * drafts) mark where it ends, so a provider can cache it. The text itself is what it always was.
 */
class PromptCacheBreaksTest {

    private final PromptRegistry prompts = new PromptRegistry();

    @Test
    void eachAvatarSectionStartsWithTheBlocksTheSectionBeforeSent() {
        Map<String, String> none = Map.of();
        Map<String, String> one = new LinkedHashMap<>();
        one.put("Customer avatar", "Maria, 42, owns a bakery.");

        AiRequest first = prompts.forAvatarSection("AVATAR", "CUSTOMER IDENTITY. Acme", "Great service.\nSlow quotes.", none);
        AiRequest second = prompts.forAvatarSection("MARKET", "CUSTOMER IDENTITY. Acme", "Great service.\nSlow quotes.", one);

        assertThat(first.cacheBreaks()).hasSize(1);
        assertThat(second.cacheBreaks()).hasSize(2);
        // The reviews block is identical in both calls, so the second reads it from the cache.
        assertThat(second.userBlocks().get(0)).isEqualTo(first.userBlocks().get(0)).startsWith("DATA: reviews");
        assertThat(second.userBlocks().get(1)).contains("DATA: Customer avatar (already written)").contains("Maria, 42");
        // The instructions come last, outside the cached blocks.
        assertThat(second.userBlocks().get(2)).contains("Write what this market is thinking");
        assertThat(String.join("", second.userBlocks())).isEqualTo(second.userPrompt());
        assertThat(second.systemPrompt()).isEqualTo(first.systemPrompt());
    }

    @Test
    void masterSectionsCacheTheSourcesAndTheSectionsAlreadyMerged() {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("Source 1 \"A\"", "Bakers, 40s.");
        sources.put("Source 2 \"B\"", "Cafe owners, 30s.");
        Map<String, String> earlier = new LinkedHashMap<>();
        earlier.put("Customer avatar", "Small food businesses.");

        AiRequest first = prompts.forMasterSection("AVATAR", "CUSTOMER IDENTITY. Acme", sources, Map.of());
        AiRequest second = prompts.forMasterSection("MARKET", "CUSTOMER IDENTITY. Acme", sources, earlier);

        assertThat(second.userBlocks().get(0)).isEqualTo(first.userBlocks().get(0)).contains("Bakers").contains("Cafe owners");
        assertThat(second.userBlocks().get(1)).contains("DATA: master customer avatar (already written)");
        assertThat(String.join("", second.userBlocks())).isEqualTo(second.userPrompt());
    }

    @Test
    void everyStudioFormatSharesTheSystemPromptAndTheMaterialBlock() {
        String source = "Source: Webinar\nQuotes stall because they show cost, not savings.";
        AiRequest linkedIn = prompts.forContentPiece("LINKEDIN_POST", "LinkedIn", "Post", "Open with a hook.", 3000,
                "CUSTOMER IDENTITY. Acme", "the full source material", source, 1, 2);
        AiRequest x = prompts.forContentPiece("X_POST", "X", "Post", "Be brief.", 280,
                "CUSTOMER IDENTITY. Acme", "the full source material", source, 2, 2);

        assertThat(x.systemPrompt()).isEqualTo(linkedIn.systemPrompt());
        assertThat(x.userBlocks().get(0)).isEqualTo(linkedIn.userBlocks().get(0)).startsWith("DATA: the full source material");
        assertThat(linkedIn.userBlocks().get(1)).contains("You are the LinkedIn specialist").contains("Open with a hook.")
                .contains("Never exceed 3000 characters").contains("draft 1 of 2");
        assertThat(x.userBlocks().get(1)).contains("You are the X specialist").contains("Never exceed 280 characters");
        assertThat(String.join("", x.userBlocks())).isEqualTo(x.userPrompt());
    }
}
