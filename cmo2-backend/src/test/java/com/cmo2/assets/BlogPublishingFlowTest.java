package com.cmo2.assets;

import com.cmo2.assets.blog.BlogPublisher;
import com.cmo2.assets.dto.AssetDtos.BlogPublishRequest;
import com.cmo2.assets.events.AssetPublishedEvent;
import com.cmo2.assets.repository.AssetRepository;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlBlog;
import com.cmo2.integrations.gohighlevel.GhlBlog.Option;
import com.cmo2.integrations.gohighlevel.GhlBlog.Saved;
import com.cmo2.integrations.gohighlevel.GhlEmail;
import com.cmo2.integrations.gohighlevel.GhlPostUnconfirmedException;
import com.cmo2.integrations.gohighlevel.GoHighLevelConnector;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveBlogPost;
import com.cmo2.shared.security.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Blog posts through the real API: an approved post goes to the customer's GHL blog now, at a time,
 * or as a draft published later, with an uploaded cover or the logo as its image. The create request
 * is sent once; an unanswered one needs confirmation. GHL is a mocked {@link GhlBlog}/{@link GhlEmail}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BlogPublishingFlowTest {

    private static final String COVER = "https://media.test/cover.png";
    private static final String TITLE = "Three questions to ask before you sell an inherited home";
    private static final String SLUG = "three-questions-to-ask-before-you-sell-an-inherited-home";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0};

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    AssetRepository assets;
    @Autowired
    BlogPublisher blog;
    @Autowired
    Published published;

    @MockBean
    GhlBlog ghlBlog;
    @MockBean
    GhlEmail ghlEmail;
    @SpyBean
    GoHighLevelConnector ghl;

    @TestConfiguration
    static class Events {
        @Bean
        Published blogPublished() {
            return new Published();
        }
    }

    static class Published {
        final Queue<AssetPublishedEvent> events = new ConcurrentLinkedQueue<>();

        @EventListener
        void on(AssetPublishedEvent e) {
            events.add(e);
        }
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    private String register() throws Exception {
        String token = ok(call(null, HttpMethod.POST, "/api/auth/register", Map.of("email", "blog." + UUID.randomUUID() + "@example.com",
                "password", "superSecret123", "fullName", "Owner", "organizationName", "Agency"))).get("accessToken").asText();
        ok(call(token, HttpMethod.POST, "/api/billing/simulate-activation", Map.of("plan", "PRO")));
        return token;
    }

    private long company(String token) throws Exception {
        long id = ok(call(token, HttpMethod.POST, "/api/companies", Map.of("name", "Acme Homes"))).get("id").asLong();
        ok(call(token, HttpMethod.POST, "/api/companies/" + id + "/integrations", Map.of("platform", "GOHIGHLEVEL", "apiKey", "demo-key")));
        return id;
    }

    private long approvedPost(String token, long company) throws Exception {
        long id = ok(call(token, HttpMethod.POST, "/api/companies/" + company + "/assets",
                Map.of("type", "BLOG_POST", "brief", "Inherited homes"))).get("english").get("id").asLong();
        ok(call(token, HttpMethod.POST, "/api/assets/" + id + "/approve", null));
        return id;
    }

    private ResultActions call(String token, HttpMethod method, String path, Object body) throws Exception {
        var req = MockMvcRequestBuilders.request(method, path);
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        return mvc.perform(req);
    }

    private JsonNode ok(ResultActions result) throws Exception {
        String body = result.andExpect(r -> assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString())
                .isBetween(200, 299)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return body.isEmpty() ? null : json.readTree(body);
    }

    private static Map<String, Object> publish(String mode, Instant at, boolean confirm) {
        Map<String, Object> body = new HashMap<>(Map.of("blogId", "blog1", "authorId", "auth1", "categoryIds", List.of("cat1"),
                "slug", SLUG, "mode", mode, "confirmRetry", confirm));
        if (at != null) body.put("at", at.toString());
        return body;
    }

    private void liveBlog(long company) {
        doReturn(true).when(ghl).isLive(any());
        when(ghlBlog.blogs(company)).thenReturn(List.of(new Option("blog1", "Acme blog")));
        when(ghlBlog.authors(company)).thenReturn(List.of(new Option("auth1", "Kevin")));
        when(ghlBlog.categories(company)).thenReturn(List.of(new Option("cat1", "Guides")));
    }

    private static void as(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                role, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void anApprovedPostIsPublishedOnceWithItsImageAndSettings() throws Exception {
        String token = register();
        long company = company(token);
        liveBlog(company);
        long post = approvedPost(token, company);
        String a = "/api/assets/" + post + "/blog/";

        JsonNode options = ok(call(token, HttpMethod.GET, a + "options", null));
        assertThat(options.get("live").asBoolean()).isTrue();
        assertThat(options.get("blogs").get(0).get("name").asText()).isEqualTo("Acme blog");
        assertThat(options.get("title").asText()).isEqualTo(TITLE);
        assertThat(options.get("slug").asText()).isEqualTo(SLUG);
        assertThat(options.get("problem").isNull()).isTrue();

        // GHL requires an image: without a cover or logo nothing is sent.
        call(token, HttpMethod.POST, a + "publish", publish("NOW", null, false)).andExpect(status().isBadRequest());
        verify(ghlBlog, never()).save(anyLong(), any(), any());
        when(ghlEmail.uploadMedia(eq(company), eq("cover.png"), eq("image/png"), any())).thenReturn(COVER);
        JsonNode withCover = ok(mvc.perform(multipart(a + "cover").file(new MockMultipartFile("file", "cover.png", "image/png", PNG))
                .header("Authorization", "Bearer " + token)));
        assertThat(withCover.get("imageUrl").asText()).isEqualTo(COVER);
        assertThat(withCover.get("imageSource").asText()).isEqualTo("cover");

        // A link another post uses is refused before anything is created.
        when(ghlBlog.slugExists(company, SLUG, null)).thenReturn(true);
        call(token, HttpMethod.POST, a + "publish", publish("NOW", null, false)).andExpect(status().isConflict());
        when(ghlBlog.slugExists(company, SLUG, null)).thenReturn(false);

        when(ghlBlog.save(eq(company), any(), eq("asset:" + post))).thenReturn(new Saved("post1", "https://acme.test/post/" + SLUG));
        published.events.clear();
        JsonNode d = ok(call(token, HttpMethod.POST, a + "publish", publish("NOW", null, false)));
        assertThat(d.get("status").asText()).isEqualTo("ACCEPTED");
        assertThat(d.get("externalRef").asText()).isEqualTo("post1");
        assertThat(d.get("settings").get("status").asText()).isEqualTo("PUBLISHED");

        ArgumentCaptor<SaveBlogPost> sent = ArgumentCaptor.forClass(SaveBlogPost.class);
        verify(ghlBlog, times(1)).save(eq(company), sent.capture(), eq("asset:" + post));
        SaveBlogPost p = sent.getValue();
        assertThat(p.postId()).isNull();
        assertThat(p.status()).isEqualTo("PUBLISHED");
        assertThat(p.title()).isEqualTo(TITLE);
        assertThat(p.description()).startsWith("What to check first");
        assertThat(p.html()).contains("<h2>1. Who is on the title?</h2>").doesNotContain("style=").doesNotContain(TITLE);
        assertThat(p.imageUrl()).isEqualTo(COVER);
        assertThat(p.categoryIds()).containsExactly("cat1");
        assertThat(p.blogId()).isEqualTo("blog1");
        assertThat(p.authorId()).isEqualTo("auth1");
        assertThat(assets.findById(post).orElseThrow().getStatus().name()).isEqualTo("DEPLOYED");
        assertThat(published.events).extracting(AssetPublishedEvent::assetId).containsExactly(post);

        // Published once: again is refused, and so is the generic Publish route.
        call(token, HttpMethod.POST, a + "publish", publish("NOW", null, false)).andExpect(status().isConflict());
        String refused = call(token, HttpMethod.POST, "/api/assets/" + post + "/deploy", Map.of("platform", "GOHIGHLEVEL"))
                .andExpect(status().isConflict()).andReturn().getResponse().getContentAsString();
        assertThat(refused).contains("already been published");
    }

    @Test
    void aDraftIsPublishedLaterAndAScheduledPostCarriesItsTime() throws Exception {
        String token = register();
        long company = company(token);
        liveBlog(company);
        when(ghlEmail.uploadMedia(eq(company), any(), any(), any())).thenReturn("https://media.test/logo.png");
        ok(mvc.perform(multipart("/api/companies/" + company + "/profile/logo")
                .file(new MockMultipartFile("file", "logo.png", "image/png", PNG)).header("Authorization", "Bearer " + token)));

        // Draft: in GHL but not public, so the post isn't published yet.
        long draft = approvedPost(token, company);
        when(ghlBlog.save(eq(company), any(), eq("asset:" + draft))).thenReturn(new Saved("post2", null));
        JsonNode d = ok(call(token, HttpMethod.POST, "/api/assets/" + draft + "/blog/publish", publish("DRAFT", null, false)));
        assertThat(d.get("settings").get("status").asText()).isEqualTo("DRAFT");
        assertThat(d.get("settings").get("imageUrl").asText()).isEqualTo("https://media.test/logo.png");
        assertThat(assets.findById(draft).orElseThrow().getStatus().name()).isEqualTo("APPROVED");
        call(token, HttpMethod.POST, "/api/assets/" + draft + "/blog/publish", publish("NOW", null, false)).andExpect(status().isConflict());

        // Publish now: an update of the same post with the same settings.
        JsonNode now = ok(call(token, HttpMethod.POST, "/api/assets/" + draft + "/blog/publish-now", null));
        assertThat(now.get("settings").get("status").asText()).isEqualTo("PUBLISHED");
        ArgumentCaptor<SaveBlogPost> sent = ArgumentCaptor.forClass(SaveBlogPost.class);
        verify(ghlBlog, times(2)).save(eq(company), sent.capture(), eq("asset:" + draft));
        assertThat(sent.getAllValues().get(1).postId()).isEqualTo("post2");
        assertThat(sent.getAllValues().get(1).status()).isEqualTo("PUBLISHED");
        assertThat(sent.getAllValues().get(1).slug()).isEqualTo(SLUG);
        assertThat(assets.findById(draft).orElseThrow().getStatus().name()).isEqualTo("DEPLOYED");
        call(token, HttpMethod.POST, "/api/assets/" + draft + "/blog/publish-now", null).andExpect(status().isConflict());

        // Scheduled: GHL gets SCHEDULED and the time; too soon is refused.
        long scheduled = approvedPost(token, company);
        call(token, HttpMethod.POST, "/api/assets/" + scheduled + "/blog/publish", publish("SCHEDULE", Instant.now(), false))
                .andExpect(status().isBadRequest());
        Instant at = Instant.now().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        when(ghlBlog.save(eq(company), any(), eq("asset:" + scheduled))).thenReturn(new Saved("post3", null));
        JsonNode s = ok(call(token, HttpMethod.POST, "/api/assets/" + scheduled + "/blog/publish", publish("SCHEDULE", at, false)));
        assertThat(Instant.parse(s.get("scheduledFor").asText())).isEqualTo(at);
        ArgumentCaptor<SaveBlogPost> sched = ArgumentCaptor.forClass(SaveBlogPost.class);
        verify(ghlBlog).save(eq(company), sched.capture(), eq("asset:" + scheduled));
        assertThat(sched.getValue().status()).isEqualTo("SCHEDULED");
        assertThat(sched.getValue().publishedAt()).isEqualTo(at);
    }

    @Test
    void anUnansweredCreateIsNeverRetriedWithoutConfirmation() throws Exception {
        String token = register();
        long company = company(token);
        liveBlog(company);
        when(ghlEmail.uploadMedia(eq(company), any(), any(), any())).thenReturn(COVER);
        long post = approvedPost(token, company);
        String a = "/api/assets/" + post + "/blog/";
        ok(mvc.perform(multipart(a + "cover").file(new MockMultipartFile("file", "c.png", "image/png", PNG))
                .header("Authorization", "Bearer " + token)));

        when(ghlBlog.save(eq(company), any(), any())).thenThrow(new GhlPostUnconfirmedException(new GhlApiException(504, "timeout")));
        JsonNode d = ok(call(token, HttpMethod.POST, a + "publish", publish("NOW", null, false)));
        assertThat(d.get("status").asText()).isEqualTo("UNCONFIRMED");
        verify(ghlBlog, times(1)).save(eq(company), any(), any());
        assertThat(assets.findById(post).orElseThrow().getStatus().name()).isEqualTo("APPROVED");

        call(token, HttpMethod.POST, a + "publish", publish("NOW", null, false)).andExpect(status().isConflict());
        verify(ghlBlog, times(1)).save(eq(company), any(), any());
        // Confirmed, but GHL shows the link is taken: it was probably created, so nothing is sent.
        when(ghlBlog.slugExists(company, SLUG, null)).thenReturn(true);
        String taken = call(token, HttpMethod.POST, a + "publish", publish("NOW", null, true))
                .andExpect(status().isConflict()).andReturn().getResponse().getContentAsString();
        assertThat(taken).contains("unconfirmed attempt");
        verify(ghlBlog, times(1)).save(eq(company), any(), any());

        reset(ghlBlog);
        liveBlog(company);
        when(ghlBlog.save(eq(company), any(), any())).thenReturn(new Saved("post4", null));
        assertThat(ok(call(token, HttpMethod.POST, a + "publish", publish("NOW", null, true))).get("status").asText()).isEqualTo("ACCEPTED");
    }

    @Test
    void anotherAgencyGetsNotFoundAndOnlyOwnersAndAdminsPublish() throws Exception {
        String token = register();
        long company = company(token);
        long post = approvedPost(token, company);
        String other = register();
        String a = "/api/assets/" + post + "/blog/";
        call(other, HttpMethod.GET, a + "options", null).andExpect(status().isNotFound());
        call(other, HttpMethod.POST, a + "publish", publish("NOW", null, false)).andExpect(status().isNotFound());
        call(other, HttpMethod.POST, a + "publish-now", null).andExpect(status().isNotFound());
        mvc.perform(multipart(a + "cover").file(new MockMultipartFile("file", "c.png", "image/png", PNG))
                .header("Authorization", "Bearer " + other)).andExpect(status().isNotFound());

        // Demo connection: blogs are simulated end to end.
        assertThat(ok(call(token, HttpMethod.GET, a + "options", null)).get("live").asBoolean()).isFalse();

        TenantContext.set(assets.findById(post).orElseThrow().getTenantId(), null);
        BlogPublishRequest request = new BlogPublishRequest("blog1", "auth1", List.of(), SLUG, "NOW", null, false);
        for (String role : List.of("STRATEGIST", "ANALYST")) {
            as(role);
            assertThatThrownBy(() -> blog.options(post)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> blog.publish(post, request)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> blog.publishNow(post)).isInstanceOf(AccessDeniedException.class);
        }
        verify(ghlBlog, never()).save(anyLong(), any(), isNull());
    }
}
