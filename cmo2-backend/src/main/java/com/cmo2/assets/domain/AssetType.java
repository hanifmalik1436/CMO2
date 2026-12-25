package com.cmo2.assets.domain;

/** Generated content types. The last three come from the Content Studio. */
public enum AssetType {
    /** One email: subject, preview line, body and a button; can be sent through GoHighLevel. */
    EMAIL("Email"),
    EMAIL_SEQUENCE("Email Sequence"),
    EBOOK("eBook"),
    BLOG_POST("Blog Post"),
    SOCIAL_MEDIA("Social Media"),
    LANDING_PAGE("Landing Page"),
    SMS_CAMPAIGN("SMS Campaign"),
    CHATBOT_SCRIPT("Chatbot Script"),
    /** A phone agent for GHL's Voice AI: name, greeting, call script, follow-up SMS. */
    VOICE_AGENT("Voice AI Agent"),
    /** A whole website: Home, Services, About, Contact, FAQ, Get started, Thank you and Privacy Policy pages. */
    WEBSITE("Website"),
    // Content Studio formats that aren't a single post:
    VIDEO_SCRIPT("Video Script"),
    CAROUSEL("Carousel"),
    NEWSLETTER("Newsletter");

    public final String displayName;

    AssetType(String displayName) {
        this.displayName = displayName;
    }
}
