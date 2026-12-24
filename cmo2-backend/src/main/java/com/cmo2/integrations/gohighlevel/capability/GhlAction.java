package com.cmo2.integrations.gohighlevel.capability;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * One concrete request for a {@link GhlCapability}, with typed, validated parameters. Text that
 * came from leads or AI output only ever lands in these fields as data.
 */
public sealed interface GhlAction {

    GhlCapability capability();

    Pattern GHL_ID = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    /** Social account ids are longer: an OAuth id plus the profile id, e.g. "aF3K…_iVrV…_1255461656452598". */
    Pattern SOCIAL_ACCOUNT_ID = Pattern.compile("^[A-Za-z0-9_-]{1,200}$");
    int MAX_MEDIA = 10;
    int MAX_TAGS = 20;
    int MAX_TAG_LENGTH = 100;
    int MAX_SUBJECT = 150;
    int MAX_HTML = 500_000;
    int MAX_MEDIA_BYTES = 10 * 1024 * 1024;
    int MAX_CONTACT_PAGES = 50;
    /** What may go to the media library: eBooks, images (logos, blog covers) and landing pages. */
    java.util.Set<String> MEDIA_TYPES = java.util.Set.of("application/pdf", "image/png", "image/jpeg", "image/webp");

    record ReadLocation() implements GhlAction {
        public GhlCapability capability() { return GhlCapability.READ_LOCATION; }
    }

    record CountContacts() implements GhlAction {
        public GhlCapability capability() { return GhlCapability.COUNT_CONTACTS; }
    }

    record ListSocialAccounts() implements GhlAction {
        public GhlCapability capability() { return GhlCapability.LIST_SOCIAL_ACCOUNTS; }
    }

    record ListUsers() implements GhlAction {
        public GhlCapability capability() { return GhlCapability.LIST_USERS; }
    }

    record ListCustomValues() implements GhlAction {
        public GhlCapability capability() { return GhlCapability.LIST_CUSTOM_VALUES; }
    }

    record AddContactTags(String contactId, List<String> tags) implements GhlAction {
        public AddContactTags {
            requireId(contactId, "contactId");
            tags = requireTags(tags);
        }
        public GhlCapability capability() { return GhlCapability.ADD_CONTACT_TAGS; }
    }

    record RemoveContactTags(String contactId, List<String> tags) implements GhlAction {
        public RemoveContactTags {
            requireId(contactId, "contactId");
            tags = requireTags(tags);
        }
        public GhlCapability capability() { return GhlCapability.REMOVE_CONTACT_TAGS; }
    }

    record UpdateCustomValue(String customValueId, String name, String value) implements GhlAction {
        public UpdateCustomValue {
            requireId(customValueId, "customValueId");
            if (value == null) throw new IllegalArgumentException("value is required");
            if (value.length() > 50_000) throw new IllegalArgumentException("value is too long");
        }
        public GhlCapability capability() { return GhlCapability.UPDATE_CUSTOM_VALUE; }
    }

    /**
     * A post scheduled in the customer's Social Planner. {@code userId} is the sub-account user it
     * is posted as (GHL requires one for posts to connected channels).
     */
    record CreateSocialPost(List<String> accountIds, String summary, List<String> mediaUrls, Instant scheduledAt,
                            String userId) implements GhlAction {
        public CreateSocialPost {
            if (accountIds == null || accountIds.isEmpty()) throw new IllegalArgumentException("at least one social account is required");
            for (String id : accountIds) {
                if (id == null || !SOCIAL_ACCOUNT_ID.matcher(id).matches()) {
                    throw new IllegalArgumentException("accountId is not a valid GHL social account id");
                }
            }
            accountIds = List.copyOf(accountIds);
            if (summary == null || summary.isBlank()) throw new IllegalArgumentException("post text is required");
            mediaUrls = mediaUrls == null ? List.of() : List.copyOf(mediaUrls);
            if (mediaUrls.size() > MAX_MEDIA) throw new IllegalArgumentException("at most " + MAX_MEDIA + " media files");
            for (String url : mediaUrls) {
                if (url == null || !url.startsWith("https://") || url.length() > 2048) {
                    throw new IllegalArgumentException("media must be https:// links");
                }
            }
            if (scheduledAt == null) throw new IllegalArgumentException("a schedule time is required");
            requireId(userId, "userId");
        }
        public GhlCapability capability() { return GhlCapability.CREATE_SOCIAL_POST; }
    }

    record ListTags() implements GhlAction {
        public GhlCapability capability() { return GhlCapability.LIST_TAGS; }
    }

    /**
     * Reads the sub-account's contacts, a page of 100 at a time, up to {@code maxPages} pages; with
     * {@code query} (such as an email address) GHL's own search narrows them first.
     */
    record ListContacts(String query, int maxPages) implements GhlAction {
        public ListContacts {
            if (query != null && query.length() > 320) throw new IllegalArgumentException("query is too long");
            if (maxPages < 1 || maxPages > MAX_CONTACT_PAGES) {
                throw new IllegalArgumentException("maxPages must be 1-" + MAX_CONTACT_PAGES);
            }
        }
        public GhlCapability capability() { return GhlCapability.LIST_CONTACTS; }
    }

    /** A PDF or image put in the sub-account's media library (GHL refuses .html files: INVALID_FILE_TYPE). */
    record UploadMedia(String fileName, String mimeType, byte[] bytes) implements GhlAction {
        public UploadMedia {
            if (fileName == null || fileName.isBlank() || fileName.length() > 255) {
                throw new IllegalArgumentException("a file name of 1-255 characters is required");
            }
            if (!MEDIA_TYPES.contains(mimeType)) throw new IllegalArgumentException("only PDF, PNG, JPEG and WebP files");
            if (bytes == null || bytes.length == 0) throw new IllegalArgumentException("the file is empty");
            if (bytes.length > MAX_MEDIA_BYTES) throw new IllegalArgumentException("the file is larger than 10 MB");
        }
        public GhlCapability capability() { return GhlCapability.UPLOAD_MEDIA; }
    }

    /** Creates an HTML email template, or replaces the HTML of {@code templateId} when it is given. */
    record SaveEmailTemplate(String templateId, String name, String html, String previewText, String userId)
            implements GhlAction {
        public SaveEmailTemplate {
            if (templateId != null) requireId(templateId, "templateId");
            if (name == null || name.isBlank() || name.length() > 200) {
                throw new IllegalArgumentException("a template name of 1-200 characters is required");
            }
            requireHtml(html);
            if (previewText != null && previewText.length() > 300) throw new IllegalArgumentException("preview text is too long");
            requireId(userId, "userId");
        }
        public GhlCapability capability() { return GhlCapability.SAVE_EMAIL_TEMPLATE; }
    }

    /**
     * One email to one contact: sent now when {@code scheduledAt} is null, otherwise held by GHL
     * until then. Attachments are https links (an eBook in the media library).
     */
    record SendEmail(String contactId, String subject, String html, List<String> attachmentUrls, Instant scheduledAt)
            implements GhlAction {
        public SendEmail {
            requireId(contactId, "contactId");
            if (subject == null || subject.isBlank() || subject.length() > MAX_SUBJECT) {
                throw new IllegalArgumentException("a subject of 1-" + MAX_SUBJECT + " characters is required");
            }
            requireHtml(html);
            attachmentUrls = attachmentUrls == null ? List.of() : List.copyOf(attachmentUrls);
            if (attachmentUrls.size() > 5) throw new IllegalArgumentException("at most 5 attachments");
            for (String url : attachmentUrls) {
                if (url == null || !url.startsWith("https://") || url.length() > 2048) {
                    throw new IllegalArgumentException("attachments must be https:// links");
                }
            }
        }
        public GhlCapability capability() { return GhlCapability.SEND_EMAIL; }
    }

    record CancelScheduledEmail(String messageId) implements GhlAction {
        public CancelScheduledEmail {
            requireId(messageId, "messageId");
        }
        public GhlCapability capability() { return GhlCapability.CANCEL_SCHEDULED_EMAIL; }
    }

    /** GHL's largest page for the blog lists: a bigger {@code limit} is refused with 422. */
    int BLOG_PAGE = 50;

    /** One page of the location's blogs, starting at {@code offset}. */
    record ListBlogs(int offset) implements GhlAction {
        public ListBlogs { requireOffset(offset); }
        public ListBlogs() { this(0); }
        public GhlCapability capability() { return GhlCapability.LIST_BLOGS; }
    }

    /** One page of the blog's authors, starting at {@code offset}. */
    record ListBlogAuthors(int offset) implements GhlAction {
        public ListBlogAuthors { requireOffset(offset); }
        public ListBlogAuthors() { this(0); }
        public GhlCapability capability() { return GhlCapability.LIST_BLOG_AUTHORS; }
    }

    /** One page of the blog's categories, starting at {@code offset}. */
    record ListBlogCategories(int offset) implements GhlAction {
        public ListBlogCategories { requireOffset(offset); }
        public ListBlogCategories() { this(0); }
        public GhlCapability capability() { return GhlCapability.LIST_BLOG_CATEGORIES; }
    }

    private static void requireOffset(int offset) {
        if (offset < 0 || offset > 10_000) throw new IllegalArgumentException("offset out of range");
    }

    /** Whether a post already uses {@code slug} (other than {@code postId}, when given). */
    record CheckBlogSlug(String slug, String postId) implements GhlAction {
        public CheckBlogSlug {
            requireSlug(slug);
            if (postId != null) requireId(postId, "postId");
        }
        public GhlCapability capability() { return GhlCapability.CHECK_BLOG_SLUG; }
    }

    /** Statuses a blog post can be created or updated with. */
    Set<String> BLOG_STATUSES = Set.of("DRAFT", "PUBLISHED", "SCHEDULED");
    Pattern BLOG_SLUG = Pattern.compile("^[a-z0-9]+(?:-[a-z0-9]+)*$");
    int MAX_BLOG_DESCRIPTION = 160;

    /**
     * Every field GHL requires for a blog post, for create ({@code postId} null) and update. The
     * HTML is CMO²'s own rendering of an approved draft; {@code publishedAt} is when it goes live.
     */
    record SaveBlogPost(String postId, String blogId, String authorId, List<String> categoryIds, String title,
                        String description, String html, String imageUrl, String imageAltText, String slug,
                        String status, Instant publishedAt) implements GhlAction {
        public SaveBlogPost {
            if (postId != null) requireId(postId, "postId");
            requireId(blogId, "blogId");
            requireId(authorId, "authorId");
            categoryIds = categoryIds == null ? List.of() : List.copyOf(categoryIds);
            if (categoryIds.size() > 10) throw new IllegalArgumentException("at most 10 categories");
            for (String c : categoryIds) requireId(c, "categoryId");
            if (title == null || title.isBlank() || title.length() > 200) {
                throw new IllegalArgumentException("a title of 1-200 characters is required");
            }
            if (description == null || description.isBlank() || description.length() > MAX_BLOG_DESCRIPTION) {
                throw new IllegalArgumentException("a description of 1-" + MAX_BLOG_DESCRIPTION + " characters is required");
            }
            requireHtml(html);
            if (imageUrl == null || !imageUrl.startsWith("https://") || imageUrl.length() > 2048) {
                throw new IllegalArgumentException("the image must be an https:// link");
            }
            if (imageAltText == null || imageAltText.isBlank() || imageAltText.length() > 200) {
                throw new IllegalArgumentException("image alt text of 1-200 characters is required");
            }
            requireSlug(slug);
            if (!BLOG_STATUSES.contains(status)) throw new IllegalArgumentException("status must be DRAFT, PUBLISHED or SCHEDULED");
            if (publishedAt == null) throw new IllegalArgumentException("a publish time is required");
        }
        public GhlCapability capability() {
            return postId == null ? GhlCapability.PUBLISH_BLOG_POST : GhlCapability.UPDATE_BLOG_POST;
        }
    }

    // ---- Voice AI ---------------------------------------------------------------------------

    /** Languages GHL's Voice AI accepts for an agent. */
    Set<String> VOICE_LANGUAGES = Set.of("en-US", "pt-BR", "es", "fr", "de", "it", "nl-NL", "multi");
    Set<String> VOICE_PATIENCE = Set.of("low", "medium", "high");
    /** A phone number in E.164 form: "+" and 10 to 15 digits (GHL wants 11-16 characters). */
    Pattern E164 = Pattern.compile("^\\+[1-9][0-9]{9,14}$");
    /** GHL's own pattern for an agent's timezone, e.g. "America/New_York". */
    Pattern VOICE_TIMEZONE = Pattern.compile("^[A-Za-z_]+/[A-Za-z_]+$");
    int MAX_VOICE_AGENT_NAME = 40;
    int MAX_VOICE_WELCOME = 190;
    int MAX_VOICE_PROMPT = 20_000;
    int MIN_VOICE_CALL_SECONDS = 180;
    int MAX_VOICE_CALL_SECONDS = 900;
    int MAX_VOICE_WORKFLOWS = 10;
    int VOICE_AGENT_PAGE = 50;
    int MAX_VOICE_TRIGGER = 500;
    int MAX_VOICE_MESSAGE = 300;

    /** The sub-account's Voice AI agents, 50 a page, optionally filtered by name. */
    record ListVoiceAgents(String query, int page) implements GhlAction {
        public ListVoiceAgents {
            if (page < 1 || page > 100) throw new IllegalArgumentException("page out of range");
            if (query != null && (query.isBlank() || query.length() > MAX_VOICE_AGENT_NAME)) query = null;
        }
        public GhlCapability capability() { return GhlCapability.LIST_VOICE_AGENTS; }
    }

    /**
     * GHL's voice library, 20 a page: for {@code agentId} when given (voices that agent can use),
     * else for new agents; {@code language} narrows it to one of the agent languages.
     */
    record ListVoices(String agentId, String language, int page) implements GhlAction {
        public ListVoices {
            if (agentId != null) requireId(agentId, "agentId");
            if (language != null && !VOICE_LANGUAGES.contains(language)) language = null;
            if (page < 1 || page > 10) throw new IllegalArgumentException("page out of range");
        }
        public GhlCapability capability() { return GhlCapability.LIST_VOICES; }
    }

    int VOICE_PAGE = 20;
    int FORM_PAGE = 50;

    /** The sub-account's forms, 50 at a time from {@code skip}. */
    record ListForms(int skip) implements GhlAction {
        public ListForms { requireOffset(skip); }
        public GhlCapability capability() { return GhlCapability.LIST_FORMS; }
    }

    /** The sub-account's phone numbers. */
    record ListPhoneNumbers() implements GhlAction {
        public GhlCapability capability() { return GhlCapability.LIST_PHONE_NUMBERS; }
    }

    /** The sub-account's calendars. */
    record ListCalendars() implements GhlAction {
        public GhlCapability capability() { return GhlCapability.LIST_CALENDARS; }
    }

    /** The sub-account's workflows. */
    record ListWorkflows() implements GhlAction {
        public GhlCapability capability() { return GhlCapability.LIST_WORKFLOWS; }
    }

    /**
     * Creates a Voice AI agent ({@code agentId} null) or updates one. {@code inboundNumber} null
     * leaves the number alone (none on create): an agent with a number answers real calls.
     * {@code timezone} null lets GHL use the sub-account's.
     */
    record SaveVoiceAgent(String agentId, String agentName, String businessName, String welcomeMessage,
                          String agentPrompt, String language, String patienceLevel, int maxCallDurationSeconds,
                          String inboundNumber, String timezone, List<String> callEndWorkflowIds,
                          boolean notifyAdmins, String voiceId) implements GhlAction {
        /** Without a voice: GHL keeps the agent's voice (its default for a new agent). */
        public SaveVoiceAgent(String agentId, String agentName, String businessName, String welcomeMessage,
                              String agentPrompt, String language, String patienceLevel, int maxCallDurationSeconds,
                              String inboundNumber, String timezone, List<String> callEndWorkflowIds, boolean notifyAdmins) {
            this(agentId, agentName, businessName, welcomeMessage, agentPrompt, language, patienceLevel,
                    maxCallDurationSeconds, inboundNumber, timezone, callEndWorkflowIds, notifyAdmins, null);
        }

        public SaveVoiceAgent {
            if (voiceId != null) requireId(voiceId, "voiceId");
            if (agentId != null) requireId(agentId, "agentId");
            requireText(agentName, MAX_VOICE_AGENT_NAME, "the agent name");
            requireText(businessName, 200, "the business name");
            requireText(welcomeMessage, MAX_VOICE_WELCOME, "the welcome message");
            requireText(agentPrompt, MAX_VOICE_PROMPT, "the agent's instructions");
            if (!VOICE_LANGUAGES.contains(language)) throw new IllegalArgumentException("unsupported agent language");
            if (!VOICE_PATIENCE.contains(patienceLevel)) throw new IllegalArgumentException("patience must be low, medium or high");
            if (maxCallDurationSeconds < MIN_VOICE_CALL_SECONDS || maxCallDurationSeconds > MAX_VOICE_CALL_SECONDS) {
                throw new IllegalArgumentException("the longest call must be 3 to 15 minutes");
            }
            if (inboundNumber != null) requirePhone(inboundNumber, "the agent's phone number");
            if (timezone != null && !VOICE_TIMEZONE.matcher(timezone).matches()) timezone = null;
            callEndWorkflowIds = callEndWorkflowIds == null ? List.of() : List.copyOf(callEndWorkflowIds);
            if (callEndWorkflowIds.size() > MAX_VOICE_WORKFLOWS) {
                throw new IllegalArgumentException("at most " + MAX_VOICE_WORKFLOWS + " workflows after a call");
            }
            for (String w : callEndWorkflowIds) requireId(w, "workflowId");
        }
        public GhlCapability capability() { return GhlCapability.SAVE_VOICE_AGENT; }
    }

    /** What one Voice AI call action does; each type carries exactly the fields GHL requires for it. */
    sealed interface VoiceActionParams permits Booking, Transfer, FollowUpSms {
        /** GHL's {@code actionType}. */
        String type();
    }

    /** Offers and books slots in one of the sub-account's calendars. */
    record Booking(String calendarId, int daysOfOfferingDates, int slotsPerDay, int hoursBetweenSlots)
            implements VoiceActionParams {
        public Booking {
            requireId(calendarId, "calendarId");
            if (daysOfOfferingDates < 1 || daysOfOfferingDates > 30) throw new IllegalArgumentException("offer 1 to 30 days");
            if (slotsPerDay < 1 || slotsPerDay > 10) throw new IllegalArgumentException("offer 1 to 10 slots a day");
            if (hoursBetweenSlots < 1 || hoursBetweenSlots > 24) throw new IllegalArgumentException("1 to 24 hours between slots");
        }
        public String type() { return "APPOINTMENT_BOOKING"; }
    }

    /** Forwards the call to a person's number. */
    record Transfer(String number, String triggerPrompt, String triggerMessage) implements VoiceActionParams {
        public Transfer {
            requirePhone(number, "the transfer number");
            requireText(triggerPrompt, MAX_VOICE_TRIGGER, "when to transfer");
            requireText(triggerMessage, MAX_VOICE_MESSAGE, "what the agent says before transferring");
        }
        public String type() { return "CALL_TRANSFER"; }
    }

    /** Texts the caller a short follow-up during the call. */
    record FollowUpSms(String triggerPrompt, String triggerMessage, String messageBody) implements VoiceActionParams {
        public FollowUpSms {
            requireText(triggerPrompt, MAX_VOICE_TRIGGER, "when to text");
            requireText(triggerMessage, MAX_VOICE_MESSAGE, "what the agent says before texting");
            requireText(messageBody, MAX_VOICE_MESSAGE, "the text message");
        }
        public String type() { return "SMS"; }
    }

    /** Creates ({@code actionId} null) or replaces one call action on an agent. */
    record SaveVoiceAgentAction(String actionId, String agentId, String name, VoiceActionParams params)
            implements GhlAction {
        public SaveVoiceAgentAction {
            if (actionId != null) requireId(actionId, "actionId");
            requireId(agentId, "agentId");
            requireText(name, 100, "the action name");
            if (params == null) throw new IllegalArgumentException("the action has no settings");
        }
        public GhlCapability capability() { return GhlCapability.SAVE_VOICE_AGENT_ACTION; }
    }

    /** Removes a call action from an agent. */
    record DeleteVoiceAgentAction(String actionId, String agentId) implements GhlAction {
        public DeleteVoiceAgentAction {
            requireId(actionId, "actionId");
            requireId(agentId, "agentId");
        }
        public GhlCapability capability() { return GhlCapability.DELETE_VOICE_AGENT_ACTION; }
    }

    private static void requireText(String text, int max, String what) {
        if (text == null || text.isBlank()) throw new IllegalArgumentException(what + " is required");
        if (text.length() > max) throw new IllegalArgumentException(what + " is longer than " + max + " characters");
    }

    private static void requirePhone(String number, String what) {
        if (number == null || !E164.matcher(number).matches()) {
            throw new IllegalArgumentException(what + " must be in international form, e.g. +15551234567");
        }
    }

    record DeleteContact(String contactId) implements GhlAction {
        public DeleteContact {
            requireId(contactId, "contactId");
        }
        public GhlCapability capability() { return GhlCapability.DELETE_CONTACT; }
    }

    private static void requireId(String id, String field) {
        if (id == null || !GHL_ID.matcher(id).matches()) {
            throw new IllegalArgumentException(field + " is not a valid GHL id");
        }
    }

    private static void requireSlug(String slug) {
        if (slug == null || slug.length() > 100 || !BLOG_SLUG.matcher(slug).matches()) {
            throw new IllegalArgumentException("the URL slug must be lower-case letters, digits and dashes (at most 100)");
        }
    }

    private static void requireHtml(String html) {
        if (html == null || html.isBlank()) throw new IllegalArgumentException("the email has no body");
        if (html.length() > MAX_HTML) throw new IllegalArgumentException("the email is too long");
    }

    private static List<String> requireTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) throw new IllegalArgumentException("at least one tag is required");
        if (tags.size() > MAX_TAGS) throw new IllegalArgumentException("at most " + MAX_TAGS + " tags at once");
        for (String t : tags) {
            if (t == null || t.isBlank() || t.length() > MAX_TAG_LENGTH) {
                throw new IllegalArgumentException("tags must be 1-" + MAX_TAG_LENGTH + " characters");
            }
        }
        return List.copyOf(tags);
    }
}
