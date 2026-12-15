package com.cmo2.integrations.gohighlevel.capability;

import com.cmo2.integrations.core.Platform;
import com.cmo2.integrations.core.PlatformCredentials;
import com.cmo2.integrations.domain.PlatformConnection;
import com.cmo2.integrations.gohighlevel.GhlGateway;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.AddContactTags;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.CancelScheduledEmail;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListContacts;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListTags;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveEmailTemplate;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SendEmail;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.UploadMedia;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveBlogPost;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.CheckBlogSlug;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListBlogs;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.CreateSocialPost;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.DeleteContact;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.RemoveContactTags;
import com.cmo2.integrations.repository.PlatformConnectionRepository;
import com.cmo2.integrations.service.ConnectionService;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.exceptions.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class GhlActionExecutorTest {

    private final PlatformConnectionRepository connectionRepo = mock(PlatformConnectionRepository.class);
    private final ConnectionService connectionService = mock(ConnectionService.class);
    private final GhlGateway gateway = mock(GhlGateway.class);
    private final AuditService audit = mock(AuditService.class);
    private GhlActionExecutor executor;

    @BeforeEach
    void setUp() {
        executor = new GhlActionExecutor(new CapabilityGuard(), connectionRepo, connectionService, gateway, audit);
        PlatformConnection conn = new PlatformConnection();
        when(connectionRepo.findFirstByCompanyIdAndPlatform(7L, Platform.GOHIGHLEVEL)).thenReturn(Optional.of(conn));
        when(connectionService.credentials(conn))
                .thenReturn(PlatformCredentials.oauth("loc-token", "loc1", Instant.now().plusSeconds(3600)));
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void reversibleWritesRunAutomaticallyAndAreAudited() {
        executor.execute(7L, new RemoveContactTags("c1", List.of("new-lead")), Actor.AGENT, null);

        verify(gateway).delete("/contacts/c1/tags", Map.of("tags", List.of("new-lead")), "loc-token", "loc1");
        verify(audit).record(eq("GHL_ACTION"), eq("Company"), eq("7"), contains("REMOVE_CONTACT_TAGS"));
    }

    @Test
    void addingTagsPostsToTheContact() {
        executor.execute(7L, new AddContactTags("c1", List.of("booked-call")), Actor.AGENT, null);

        verify(gateway).post("/contacts/c1/tags", Map.of("tags", List.of("booked-call")), "loc-token", "loc1");
    }

    private static final Instant AT = Instant.parse("2026-11-01T09:00:00Z");
    private static final String ACCOUNT = "aF3KhyL8JIuBwzK3m7Ly_iVrVJ2uoXNF0wzcBzgl5_12554616564525983496";
    private static final String USER = "64b1f0c2a1b2c3d4e5f60718";

    @Test
    void clientFacingActionsWithoutApprovalNeverReachGhl() {
        var post = new CreateSocialPost(List.of(ACCOUNT), "Hello", List.of(), AT, USER);

        assertThatThrownBy(() -> executor.execute(7L, post, Actor.AGENT, null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(gateway, audit);
    }

    @Test
    @SuppressWarnings("unchecked")
    void anApprovedPostIsScheduledInTheSocialPlanner() {
        var post = new CreateSocialPost(List.of(ACCOUNT), "Spring roof checks are open",
                List.of("https://cdn.test/roof.png?v=2"), AT, USER);

        executor.execute(7L, post, Actor.HUMAN, "asset:42");

        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(gateway).post(eq("/social-media-posting/loc1/posts"), body.capture(), eq("loc-token"), eq("loc1"));
        Map<String, Object> sent = (Map<String, Object>) body.getValue();
        assertThat(sent).containsEntry("type", "post")
                .containsEntry("status", "scheduled")
                .containsEntry("accountIds", List.of(ACCOUNT))
                .containsEntry("summary", "Spring roof checks are open")
                .containsEntry("userId", USER)
                .containsEntry("scheduleDate", "2026-11-01T09:00:00Z")
                .containsEntry("media", List.of(Map.of("url", "https://cdn.test/roof.png?v=2", "type", "image/png")));
        verify(audit).record(eq("GHL_ACTION"), eq("Company"), eq("7"), contains("approval asset:42"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void anApprovedTextOnlyPostSendsAnEmptyMediaArray() {
        var post = new CreateSocialPost(List.of(ACCOUNT), "Text-only announcement", List.of(), AT, USER);

        executor.execute(7L, post, Actor.HUMAN, "asset:43");

        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(gateway).post(eq("/social-media-posting/loc1/posts"), body.capture(), eq("loc-token"), eq("loc1"));
        Map<String, Object> sent = (Map<String, Object>) body.getValue();
        assertThat(sent)
                .containsEntry("summary", "Text-only announcement")
                .containsEntry("media", List.of());
        verify(audit).record(eq("GHL_ACTION"), eq("Company"), eq("7"), contains("approval asset:43"));
    }

    @Test
    void agentsCanNeverRunDestructiveActions() {
        signInAs("ROLE_OWNER");

        assertThatThrownBy(() -> executor.execute(7L, new DeleteContact("c1"), Actor.AGENT, "anything"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(gateway);
    }

    @Test
    void destructiveActionsNeedASignedInOwnerOrAdmin() {
        signInAs("ROLE_ANALYST");

        assertThatThrownBy(() -> executor.execute(7L, new DeleteContact("c1"), Actor.HUMAN, null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(gateway);
    }

    @Test
    void aCustomerWithNoGhlConnectionIsRejected() {
        when(connectionRepo.findFirstByCompanyIdAndPlatform(8L, Platform.GOHIGHLEVEL)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> executor.execute(8L, new GhlAction.ReadLocation(), Actor.AGENT, null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(gateway, org.mockito.Mockito.never()).get(anyString(), any(), anyString(), anyString());
    }

    @Test
    void actionParametersAreValidated() {
        assertThatThrownBy(() -> new AddContactTags("../contacts", List.of("x")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AddContactTags("c1", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AddContactTags("c1", java.util.Collections.nCopies(21, "t")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CreateSocialPost(List.of(), "Hello", null, AT, USER))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CreateSocialPost(List.of(ACCOUNT), "Hello", List.of("http://insecure.test/a.png"), AT, USER))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CreateSocialPost(List.of(ACCOUNT), "Hello", null, null, USER))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CreateSocialPost(List.of(ACCOUNT), "Hello", null, AT, "../users"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anEmailNeedsAnApprovalAndIsPostedAsOneConversationMessage() {
        var email = new SendEmail("c1", "Hello", "<p>Hi</p>", List.of("https://media.test/g.pdf"), AT);
        assertThatThrownBy(() -> executor.execute(7L, email, Actor.HUMAN, null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(gateway);

        executor.execute(7L, email, Actor.HUMAN, "asset:42");
        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(gateway).post(eq("/conversations/messages"), body.capture(), eq("loc-token"), eq("loc1"));
        assertThat(asMap(body.getValue())).containsEntry("type", "Email").containsEntry("contactId", "c1")
                .containsEntry("subject", "Hello").containsEntry("html", "<p>Hi</p>")
                .containsEntry("attachments", List.of("https://media.test/g.pdf"))
                .containsEntry("scheduledTimestamp", AT.getEpochSecond());
        verify(audit).record(eq("GHL_ACTION"), eq("Company"), eq("7"), contains("approval asset:42"));
    }

    @Test
    void emailFieldsAreCheckedBeforeAnythingIsSent() {
        assertThatThrownBy(() -> new SendEmail("c1", "", "<p>x</p>", null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SendEmail("c1", "s", "<p>x</p>", List.of("http://plain.test/a.pdf"), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SendEmail("../x", "s", "<p>x</p>", null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new UploadMedia("a.exe", "application/x-msdownload", new byte[] {1}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aNewTemplateIsCreatedThenGivenItsHtml() {
        when(gateway.post(eq("/emails/builder"), any(), anyString(), anyString()))
                .thenReturn(JsonNodeFactory.instance.objectNode().put("redirect", "tpl9"));
        var result = executor.execute(7L, new SaveEmailTemplate(null, "Guide", "<p>Hi</p>", "Preview", USER), Actor.HUMAN, null);

        assertThat(result.path("templateId").asText()).isEqualTo("tpl9");
        ArgumentCaptor<Object> data = ArgumentCaptor.forClass(Object.class);
        verify(gateway).post(eq("/emails/builder/data"), data.capture(), eq("loc-token"), eq("loc1"));
        assertThat(asMap(data.getValue())).containsEntry("templateId", "tpl9").containsEntry("html", "<p>Hi</p>")
                .containsEntry("editorType", "html").containsEntry("previewText", "Preview").containsEntry("locationId", "loc1");
    }

    @Test
    void contactsAreReadPageByPageAndFilesUploadAsMultipart() {
        when(gateway.getPages(eq("/contacts/"), any(), eq("contacts"), anyString(), anyString(), eq(3)))
                .thenReturn(new GhlGateway.Pages(List.of(JsonNodeFactory.instance.objectNode().put("id", "c1")), true));
        var page = executor.execute(7L, new ListContacts(null, 3), Actor.HUMAN, null);
        assertThat(page.path("contacts").get(0).path("id").asText()).isEqualTo("c1");
        assertThat(page.path("truncated").asBoolean()).isTrue();

        byte[] pdf = "%PDF-1.4".getBytes();
        executor.execute(7L, new UploadMedia("g.pdf", "application/pdf", pdf), Actor.HUMAN, null);
        verify(gateway).postMultipart("/medias/upload-file", "file", "g.pdf", "application/pdf", pdf, Map.of("name", "g.pdf"),
                "loc-token", "loc1");

        executor.execute(7L, new CancelScheduledEmail("m1"), Actor.HUMAN, null);
        verify(gateway).delete("/conversations/messages/m1/schedule", null, "loc-token", "loc1");
    }

    @Test
    void aRefusedEmailCallNamesTheScopeToAdd() {
        when(gateway.get(eq("/locations/loc1/tags"), any(), anyString(), anyString())).thenThrow(new GhlApiException(403, "forbidden"));
        assertThatThrownBy(() -> executor.execute(7L, new ListTags(), Actor.HUMAN, null))
                .isInstanceOf(GhlApiException.class).hasMessageContaining("locations/tags.readonly");
    }

    private static SaveBlogPost blogPost(String postId, String status) {
        return new SaveBlogPost(postId, "blog1", "auth1", List.of("cat1"), "Title", "Description", "<p>Hi</p>",
                "https://media.test/c.png", "Title", "my-post", status, AT);
    }

    @Test
    void anApprovedBlogPostIsCreatedWithEveryRequiredFieldAndUpdatedByPut() {
        assertThatThrownBy(() -> executor.execute(7L, blogPost(null, "PUBLISHED"), Actor.HUMAN, null))
                .isInstanceOf(ApiException.class);
        verifyNoInteractions(gateway);

        when(gateway.post(eq("/blogs/posts"), any(), anyString(), anyString()))
                .thenReturn(JsonNodeFactory.instance.objectNode().set("data",
                        JsonNodeFactory.instance.objectNode().put("_id", "post1").put("canonicalLink", "https://acme.test/post/my-post")));
        var created = executor.execute(7L, blogPost(null, "SCHEDULED"), Actor.HUMAN, "asset:42");
        assertThat(created.path("postId").asText()).isEqualTo("post1");
        assertThat(created.path("url").asText()).isEqualTo("https://acme.test/post/my-post");
        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(gateway).post(eq("/blogs/posts"), body.capture(), eq("loc-token"), eq("loc1"));
        assertThat(asMap(body.getValue())).containsEntry("locationId", "loc1").containsEntry("blogId", "blog1")
                .containsEntry("author", "auth1").containsEntry("categories", List.of("cat1")).containsEntry("rawHTML", "<p>Hi</p>")
                .containsEntry("status", "SCHEDULED").containsEntry("urlSlug", "my-post").containsEntry("publishedAt", AT.toString())
                .containsEntry("imageUrl", "https://media.test/c.png").containsEntry("imageAltText", "Title")
                .containsEntry("description", "Description").containsEntry("title", "Title");

        when(gateway.put(eq("/blogs/posts/post1"), any(), anyString(), anyString()))
                .thenReturn(JsonNodeFactory.instance.objectNode().set("updatedBlogPost", JsonNodeFactory.instance.objectNode().put("_id", "post1")));
        assertThat(executor.execute(7L, blogPost("post1", "PUBLISHED"), Actor.HUMAN, "asset:42").path("postId").asText()).isEqualTo("post1");
        assertThat(blogPost("post1", "PUBLISHED").capability()).isEqualTo(GhlCapability.UPDATE_BLOG_POST);
    }

    @Test
    void blogFieldsAreCheckedAndReadsNameTheirScope() {
        assertThatThrownBy(() -> new SaveBlogPost(null, "blog1", "auth1", List.of(), "T", "D", "<p>x</p>",
                "http://plain.test/c.png", "T", "my-post", "PUBLISHED", AT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SaveBlogPost(null, "blog1", "auth1", List.of(), "T", "D", "<p>x</p>",
                "https://media.test/c.png", "T", "My Post!", "PUBLISHED", AT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SaveBlogPost(null, "blog1", "auth1", List.of(), "T", "D".repeat(161), "<p>x</p>",
                "https://media.test/c.png", "T", "my-post", "PUBLISHED", AT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SaveBlogPost(null, "blog1", "auth1", List.of(), "T", "D", "<p>x</p>",
                "https://media.test/c.png", "T", "my-post", "ARCHIVED", AT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CheckBlogSlug("../x", null)).isInstanceOf(IllegalArgumentException.class);
        // WebP images may go to the media library; .html files may not (GHL answers INVALID_FILE_TYPE).
        assertThatThrownBy(() -> new UploadMedia("page.html", "text/html", "<p>x</p>".getBytes()))
                .isInstanceOf(IllegalArgumentException.class);
        new UploadMedia("logo.webp", "image/webp", new byte[] {1});

        when(gateway.get(eq("/blogs/site/all"), any(), anyString(), anyString())).thenThrow(new GhlApiException(401, "unauthorized"));
        assertThatThrownBy(() -> executor.execute(7L, new ListBlogs(), Actor.HUMAN, null))
                .isInstanceOf(GhlApiException.class).hasMessageContaining("blogs/list.readonly");
    }

    @Test
    void blogListsAskForAtMostFiftyAndReadEveryPage() {
        // GHL answers 422 "limit must not be greater than 50" to a bigger page.
        var json = JsonNodeFactory.instance;
        var page1 = json.objectNode();
        var authors = page1.putArray("authors");
        for (int i = 0; i < 50; i++) authors.addObject().put("_id", "a" + i).put("name", "Author " + i);
        var page2 = json.objectNode();
        page2.putArray("authors").addObject().put("_id", "a50").put("name", "Author 50");
        when(gateway.get(eq("/blogs/authors"), eq(Map.of("locationId", "loc1", "limit", 50, "offset", 0)), anyString(), anyString()))
                .thenReturn(page1);
        when(gateway.get(eq("/blogs/authors"), eq(Map.of("locationId", "loc1", "limit", 50, "offset", 50)), anyString(), anyString()))
                .thenReturn(page2);

        var all = new com.cmo2.integrations.gohighlevel.GhlBlog(executor).authors(7L);

        assertThat(all).hasSize(51);
        assertThat(all.get(50).id()).isEqualTo("a50");
        verify(gateway, org.mockito.Mockito.times(2)).get(eq("/blogs/authors"), any(), anyString(), anyString());

        executor.execute(7L, new GhlAction.ListBlogCategories(100), Actor.HUMAN, null);
        verify(gateway).get("/blogs/categories", Map.of("locationId", "loc1", "limit", 50, "offset", 100), "loc-token", "loc1");
        executor.execute(7L, new ListBlogs(), Actor.HUMAN, null);
        verify(gateway).get("/blogs/site/all", Map.of("locationId", "loc1", "skip", 0, "limit", 50), "loc-token", "loc1");
        assertThatThrownBy(() -> new GhlAction.ListBlogAuthors(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        return (Map<String, Object>) o;
    }

    private void signInAs(String role) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("user", null, List.of(new SimpleGrantedAuthority(role))));
    }
}
