package com.cmo2.avatars.domain;

import java.util.Arrays;
import java.util.List;

/**
 * The steps of an avatar attempt, in the order they're written: the 13 market research tools of the owner's
 * Avatars OS, each building on the competitors' reviews and pages and every step before it, then the final
 * customer avatar compiled from all of them. Only the final avatar is saved to the customer's profile.
 */
public enum AvatarStep {
    AVATAR("Customer avatar"),
    MARKET("What the market is thinking"),
    PAINS("Pains and desires"),
    DAY("A day in the life"),
    METHOD("Preferred method"),
    METHOD2("Preferred method 2"),
    SURVIVAL("Survival and enjoyment of life"),
    TOPICS("Broad topics and specific keywords"),
    PROBLEMS("Problem statements"),
    QUESTIONS("Questions in their mind"),
    SLANG("Common colloquialisms"),
    NEEDS("Need and desire statements"),
    PHRASES("Relevant phrases"),
    /** The finished customer avatar, written from the 13 steps: what "Save to customer profile" stores. */
    FINAL("Final customer avatar");

    public final String label;

    AvatarStep(String label) {
        this.label = label;
    }

    /** The research steps (everything but the final avatar). */
    public static List<AvatarStep> research() {
        return Arrays.stream(values()).filter(s -> s != FINAL).toList();
    }

    /** The steps about the market's own words, read by later stages as "market language". */
    public boolean isLanguage() {
        return ordinal() >= METHOD.ordinal() && this != FINAL;
    }
}
