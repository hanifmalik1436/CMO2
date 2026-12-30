package com.cmo2.integrations.gohighlevel.capability;

/**
 * The fixed list of GoHighLevel actions CMO² may take. Nothing outside this list can be called:
 * AI output can only pick one of these and fill in its typed parameters, never compose a request.
 */
public enum GhlCapability {
    READ_LOCATION(RiskTier.READ, "locations.readonly"),
    COUNT_CONTACTS(RiskTier.READ, "contacts.readonly"),
    LIST_SOCIAL_ACCOUNTS(RiskTier.READ, "socialplanner/account.readonly"),
    LIST_USERS(RiskTier.READ, "users.readonly"),
    LIST_CUSTOM_VALUES(RiskTier.READ, "locations/customValues.readonly"),
    LIST_TAGS(RiskTier.READ, "locations/tags.readonly"),
    LIST_CONTACTS(RiskTier.READ, "contacts.readonly"),
    LIST_BLOGS(RiskTier.READ, "blogs/list.readonly"),
    LIST_BLOG_AUTHORS(RiskTier.READ, "blogs/author.readonly"),
    LIST_BLOG_CATEGORIES(RiskTier.READ, "blogs/category.readonly"),
    CHECK_BLOG_SLUG(RiskTier.READ, "blogs/check-slug.readonly"),
    LIST_VOICE_AGENTS(RiskTier.READ, "voice-ai-agents.readonly"),
    LIST_VOICES(RiskTier.READ, "voice-ai-agents.readonly"),
    LIST_FORMS(RiskTier.READ, "forms.readonly"),
    LIST_PHONE_NUMBERS(RiskTier.READ, "phonenumbers.read"),
    LIST_CALENDARS(RiskTier.READ, "calendars.readonly"),
    LIST_WORKFLOWS(RiskTier.READ, "workflows.readonly"),
    ADD_CONTACT_TAGS(RiskTier.REVERSIBLE_WRITE, "contacts.write"),
    REMOVE_CONTACT_TAGS(RiskTier.REVERSIBLE_WRITE, "contacts.write"),
    UPDATE_CUSTOM_VALUE(RiskTier.REVERSIBLE_WRITE, "locations/customValues.write"),
    /** A new custom value (e.g. an SMS text slot); nobody receives it until a workflow uses it. */
    CREATE_CUSTOM_VALUE(RiskTier.REVERSIBLE_WRITE, "locations/customValues.write"),
    /** A file in the sub-account's media library; nobody receives it until something links to it. */
    UPLOAD_MEDIA(RiskTier.REVERSIBLE_WRITE, "medias.write"),
    /** A template in the sub-account's email builder; nobody receives it until someone sends it. */
    SAVE_EMAIL_TEMPLATE(RiskTier.REVERSIBLE_WRITE, "emails/builder.write"),
    CANCEL_SCHEDULED_EMAIL(RiskTier.REVERSIBLE_WRITE, "conversations/message.write"),
    CREATE_SOCIAL_POST(RiskTier.CLIENT_FACING, "socialplanner/post.write"),
    /** One email to one contact, now or scheduled. */
    SEND_EMAIL(RiskTier.CLIENT_FACING, "conversations/message.write"),
    /** A post in the customer's GHL blog: public once published or at its scheduled time. */
    PUBLISH_BLOG_POST(RiskTier.CLIENT_FACING, "blogs/post.write"),
    /** Changes a blog post, e.g. publishes a draft. */
    UPDATE_BLOG_POST(RiskTier.CLIENT_FACING, "blogs/post-update.write"),
    /**
     * Creates or updates a Voice AI agent. Client-facing: once the agent has a phone number it talks
     * to the customer's callers, and an update changes what a live agent says.
     */
    SAVE_VOICE_AGENT(RiskTier.CLIENT_FACING, "voice-ai-agents.write"),
    /** Creates or updates one of a Voice AI agent's call actions (booking, transfer, follow-up SMS). */
    SAVE_VOICE_AGENT_ACTION(RiskTier.CLIENT_FACING, "voice-ai-agent-goals.write"),
    /** Removes a call action CMO² created earlier, when the owner unticks it. */
    DELETE_VOICE_AGENT_ACTION(RiskTier.CLIENT_FACING, "voice-ai-agent-goals.write"),
    LIST_CHAT_AGENTS(RiskTier.READ, "conversation-ai.readonly"),
    LIST_KNOWLEDGE_BASES(RiskTier.READ, "knowledge-bases.readonly"),
    LIST_KNOWLEDGE_FAQS(RiskTier.READ, "knowledge-bases.readonly"),
    /**
     * Creates or updates a Conversation AI (chat) agent. Client-facing: in suggestive or auto-pilot
     * mode it drafts or sends replies to the customer's contacts.
     */
    SAVE_CHAT_AGENT(RiskTier.CLIENT_FACING, "conversation-ai.write"),
    /** Creates or updates one of a chat agent's actions (booking, handover, stop, workflow). */
    SAVE_CHAT_AGENT_ACTION(RiskTier.CLIENT_FACING, "conversation-ai.write"),
    /** Removes a chat agent action CMO² created earlier, when the owner unticks it. */
    DELETE_CHAT_AGENT_ACTION(RiskTier.CLIENT_FACING, "conversation-ai.write"),
    /** Creates the knowledge base CMO² keeps a chat agent's FAQs in. */
    SAVE_KNOWLEDGE_BASE(RiskTier.CLIENT_FACING, "knowledge-bases.write"),
    /** Creates or updates one FAQ: a live chat agent answers from it. */
    SAVE_KNOWLEDGE_FAQ(RiskTier.CLIENT_FACING, "knowledge-bases.write"),
    /** Removes an FAQ from a knowledge base CMO² manages. */
    DELETE_KNOWLEDGE_FAQ(RiskTier.CLIENT_FACING, "knowledge-bases.write"),
    DELETE_CONTACT(RiskTier.DESTRUCTIVE, "contacts.write");

    public final RiskTier tier;
    /** The GHL OAuth scope this action needs. */
    public final String scope;

    GhlCapability(RiskTier tier, String scope) {
        this.tier = tier;
        this.scope = scope;
    }
}
