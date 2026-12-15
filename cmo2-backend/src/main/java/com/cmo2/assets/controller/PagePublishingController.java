package com.cmo2.assets.controller;

import com.cmo2.assets.blog.BlogPublisher;
import com.cmo2.assets.dto.AssetDtos.BlogOptionsResponse;
import com.cmo2.assets.dto.AssetDtos.BlogPublishRequest;
import com.cmo2.assets.dto.AssetDtos.DeploymentResponse;
import com.cmo2.assets.dto.AssetDtos.EmailInfo;
import com.cmo2.assets.dto.AssetDtos.LandingFragmentResponse;
import com.cmo2.assets.dto.AssetDtos.LandingLinkRequest;
import com.cmo2.assets.landing.LandingPublisher;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;

/** Approved landing pages (as web pages) and blog posts, published to the customer's GoHighLevel. */
@RestController
@RequestMapping("/api/assets/{assetId}")
@Tag(name = "Landing pages and blog posts")
public class PagePublishingController {

    private final LandingPublisher landing;
    private final BlogPublisher blog;

    public PagePublishingController(LandingPublisher landing, BlogPublisher blog) {
        this.landing = landing;
        this.blog = blog;
    }

    @GetMapping("/landing.html")
    @Operation(summary = "An approved landing page as a complete HTML file")
    public ResponseEntity<byte[]> landingHtml(@PathVariable Long assetId) {
        LandingPublisher.PageFile file = landing.html(assetId);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.fileName()).build().toString())
                // The file is downloaded, never shown on CMO²'s own origin.
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "sandbox")
                .body(file.html().getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/landing/fragment")
    @Operation(summary = "The landing page as one block for a GHL funnel page's custom-code element")
    public LandingFragmentResponse landingFragment(@PathVariable Long assetId) {
        return new LandingFragmentResponse(landing.fragment(assetId));
    }

    @PostMapping("/landing/upload")
    @Operation(summary = "Put the landing page in the customer's GHL media as an .html file; its link becomes the page link")
    public EmailInfo uploadLanding(@PathVariable Long assetId) {
        return landing.uploadToMedia(assetId);
    }

    @PutMapping("/landing/link")
    @Operation(summary = "Set the GHL funnel page the landing page was pasted into (https); blank clears it")
    public EmailInfo linkLanding(@PathVariable Long assetId, @Valid @RequestBody LandingLinkRequest request) {
        return landing.setPageLink(assetId, request.url());
    }

    @GetMapping("/blog/options")
    @Operation(summary = "The customer's GHL blogs, authors and categories, and the post's title, slug and image")
    public BlogOptionsResponse blogOptions(@PathVariable Long assetId) {
        return blog.options(assetId);
    }

    @PostMapping(value = "/blog/cover", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload the post's featured image (PNG, JPEG or WebP, at most 5 MB) instead of the logo")
    public BlogOptionsResponse blogCover(@PathVariable Long assetId, @RequestPart("file") MultipartFile file) {
        return blog.setCover(assetId, file);
    }

    @PostMapping("/blog/publish")
    @Operation(summary = "Publish the approved post to the customer's GHL blog now, at a time, or as a draft")
    public DeploymentResponse publishBlog(@PathVariable Long assetId, @Valid @RequestBody BlogPublishRequest request) {
        return blog.publish(assetId, request);
    }

    @PostMapping("/blog/publish-now")
    @Operation(summary = "Publish a post saved as a draft (or scheduled) now")
    public DeploymentResponse publishBlogNow(@PathVariable Long assetId) {
        return blog.publishNow(assetId);
    }
}
