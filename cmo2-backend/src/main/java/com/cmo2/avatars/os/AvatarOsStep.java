package com.cmo2.avatars.os;

import java.util.List;

/**
 * The Avatar OS steps that run as AI work in CMO², after the customer avatar (Avatar Lab), in the order the lab
 * shows them: positioning, then the brand story built on it, lead magnets, stories, referral partners.
 * The landing page and engagement emails aren't here: they hand a lead magnet to the Asset Generator.
 * What each step asks the AI for is in {@code PromptRegistry.forAvatarOs}.
 */
public enum AvatarOsStep {
    POSITIONING("Positioning", List.of(), false),
    BRAND_STORY("Brand story", List.of("POSITIONING"), false),
    LEAD_MAGNET_IDEAS("Lead magnet ideas", List.of("POSITIONING", "BRAND_STORY"), false),
    LEAD_MAGNET("Lead magnet", List.of("POSITIONING", "BRAND_STORY"), false),
    STORY_MINER("Story Miner", List.of("BRAND_STORY"), true),
    STORY_TIME("Story Time", List.of("BRAND_STORY"), false),
    REFERRAL_PARTNERS("Referral partners", List.of("POSITIONING"), true);

    public final String label;
    /** Steps whose chosen (or newest finished) result this step reads, by name. */
    private final List<String> reads;
    /** A conversation with the owner: Story Miner before its write-up, referral partners after. */
    public final boolean chat;

    AvatarOsStep(String label, List<String> reads, boolean chat) {
        this.label = label;
        this.reads = reads;
        this.chat = chat;
    }

    public List<AvatarOsStep> reads() {
        return reads.stream().map(AvatarOsStep::valueOf).toList();
    }

    /** Whether the step reads the avatar's market language (from the avatar attempt saved to the profile). */
    public boolean readsLanguage() {
        return this != REFERRAL_PARTNERS;
    }

    /** Whether the owner's choice of this step goes into every AI call for the customer. */
    public boolean feedsIdentity() {
        return this == BRAND_STORY || this == POSITIONING;
    }
}
