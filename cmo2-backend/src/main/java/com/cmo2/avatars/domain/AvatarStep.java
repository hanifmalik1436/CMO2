package com.cmo2.avatars.domain;

/** The sections of an avatar, in the order they're written. Each one builds on those before it. */
public enum AvatarStep {
    AVATAR("Customer avatar"),
    MARKET("Market thinking"),
    PAINS("Pains and desires"),
    DAY("A day in the life");

    public final String label;

    AvatarStep(String label) {
        this.label = label;
    }
}
