package com.cmo2.assets.blog;

import com.cmo2.integrations.gohighlevel.GhlBlog;
import com.cmo2.integrations.gohighlevel.GhlBlog.Option;
import com.cmo2.integrations.gohighlevel.GhlBlog.Saved;
import com.cmo2.integrations.gohighlevel.GhlMedia;
import com.cmo2.integrations.gohighlevel.capability.GhlAction.SaveBlogPost;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * The customer's blog: live GoHighLevel when the connection reaches a real sub-account, otherwise
 * a demo that simulates every step so the screens work end to end.
 */
@Component
public class BlogChannels {

    /** Where a blog post goes. */
    public interface BlogChannel {
        boolean live();

        List<Option> blogs(Long companyId);

        List<Option> authors(Long companyId);

        List<Option> categories(Long companyId);

        boolean slugExists(Long companyId, String slug, String postId);

        Saved save(Long companyId, SaveBlogPost post, String approvalRef);
    }

    private final GhlMedia media;
    private final GhlBlog blog;

    public BlogChannels(GhlMedia media, GhlBlog blog) {
        this.media = media;
        this.blog = blog;
    }

    public BlogChannel forCompany(Long companyId) {
        return media.live(companyId) ? new Live(blog) : DEMO;
    }

    private record Live(GhlBlog g) implements BlogChannel {
        public boolean live() { return true; }
        public List<Option> blogs(Long c) { return g.blogs(c); }
        public List<Option> authors(Long c) { return g.authors(c); }
        public List<Option> categories(Long c) { return g.categories(c); }
        public boolean slugExists(Long c, String slug, String postId) { return g.slugExists(c, slug, postId); }
        public Saved save(Long c, SaveBlogPost post, String ref) { return g.save(c, post, ref); }
    }

    static final BlogChannel DEMO = new BlogChannel() {
        public boolean live() { return false; }
        public List<Option> blogs(Long c) { return List.of(new Option("demo-blog", "Company blog")); }
        public List<Option> authors(Long c) { return List.of(new Option("demo-author", "The team")); }
        public List<Option> categories(Long c) {
            return List.of(new Option("demo-news", "News"), new Option("demo-guides", "Guides"));
        }
        public boolean slugExists(Long c, String slug, String postId) { return false; }
        public Saved save(Long c, SaveBlogPost post, String ref) {
            String id = post.postId() != null ? post.postId() : "demo-post-" + UUID.randomUUID().toString().substring(0, 8);
            return new Saved(id, "https://demo.cmo2.invalid/blog/" + post.slug());
        }
    };
}
