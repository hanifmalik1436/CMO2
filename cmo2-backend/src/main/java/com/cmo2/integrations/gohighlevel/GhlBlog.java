package com.cmo2.integrations.gohighlevel;

import com.cmo2.integrations.gohighlevel.capability.Actor;
import com.cmo2.integrations.gohighlevel.capability.GhlAction;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.CheckBlogSlug;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListBlogAuthors;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListBlogCategories;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.ListBlogs;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveBlogPost;
import com.cmo2.integrations.gohighlevel.capability.GhlActionExecutor;
import com.cmo2.shared.exceptions.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/**
 * A customer's GHL blog: its blogs, authors and categories, and posts created or updated through
 * {@link GhlActionExecutor}, so a post can't go out without an approval reference. Response shapes
 * follow GHL's published OpenAPI files and are read defensively.
 */
@Service
public class GhlBlog {

    private final GhlActionExecutor executor;

    public GhlBlog(GhlActionExecutor executor) {
        this.executor = executor;
    }

    /** A blog, author or category: GHL's id and what it's called. */
    public record Option(String id, String name) {}

    /** {@code url}: the post's link, when GHL gives one. */
    public record Saved(String postId, String url) {}

    /** GHL pages these lists 50 at a time; at most this many pages are read (500 entries). */
    static final int MAX_PAGES = 10;

    public List<Option> blogs(Long companyId) {
        return all(offset -> executor.execute(companyId, new ListBlogs(offset), Actor.HUMAN, null), "data", "name");
    }

    public List<Option> authors(Long companyId) {
        return all(offset -> executor.execute(companyId, new ListBlogAuthors(offset), Actor.HUMAN, null), "authors", "name");
    }

    public List<Option> categories(Long companyId) {
        return all(offset -> executor.execute(companyId, new ListBlogCategories(offset), Actor.HUMAN, null), "categories", "label");
    }

    /** Reads page after page until one comes back short (GET calls, so safe to repeat). */
    private static List<Option> all(IntFunction<JsonNode> page, String listField, String nameField) {
        List<Option> out = new ArrayList<>();
        for (int i = 0; i < MAX_PAGES; i++) {
            JsonNode body = page.apply(i * GhlAction.BLOG_PAGE);
            int size = body == null ? 0 : body.path(listField).size();
            out.addAll(options(body, listField, nameField));
            if (size < GhlAction.BLOG_PAGE) break;
        }
        return out;
    }

    public boolean slugExists(Long companyId, String slug, String postId) {
        JsonNode body = executor.execute(companyId, typed(() -> new CheckBlogSlug(slug, postId)), Actor.HUMAN, null);
        return body != null && body.path("exists").asBoolean(false);
    }

    /**
     * Creates the post ({@code post.postId()} null) or updates it. Never retried: when GHL doesn't
     * answer a create, {@link GhlPostUnconfirmedException} says the post may exist.
     */
    public Saved save(Long companyId, SaveBlogPost post, String approvalRef) {
        JsonNode body;
        try {
            body = executor.execute(companyId, post, Actor.HUMAN, approvalRef);
        } catch (GhlApiException e) {
            throw GhlPostUnconfirmedException.isAmbiguous(e) ? new GhlPostUnconfirmedException(e) : e;
        }
        String url = body == null ? "" : body.path("url").asText("");
        return new Saved(body == null ? post.postId() : body.path("postId").asText(post.postId()), url.isBlank() ? null : url);
    }

    /** Builds a post action, turning a validation failure into a 400 the owner can read. */
    public static <T extends GhlAction> T typed(Supplier<T> build) {
        try {
            return build.get();
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        }
    }

    private static List<Option> options(JsonNode body, String listField, String nameField) {
        List<Option> out = new ArrayList<>();
        JsonNode list = body == null ? null : body.path(listField);
        if (list != null && list.isArray()) {
            for (JsonNode n : list) {
                String id = n.path("_id").asText(n.path("id").asText(""));
                String name = n.path(nameField).asText(n.path("name").asText(""));
                if (!id.isBlank()) out.add(new Option(id, name.isBlank() ? id : name.strip()));
            }
        }
        return out;
    }
}
