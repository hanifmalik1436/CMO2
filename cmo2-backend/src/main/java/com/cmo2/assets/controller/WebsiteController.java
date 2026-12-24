package com.cmo2.assets.controller;

import com.cmo2.assets.dto.AssetDtos.WebsiteOptionsResponse;
import com.cmo2.assets.dto.AssetDtos.WebsitePageMarkRequest;
import com.cmo2.assets.dto.AssetDtos.WebsiteSettingsRequest;
import com.cmo2.assets.website.WebsitePublisher;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/** Approved websites: preview, ZIP download, and the checklist for pasting each page into GHL. */
@RestController
@RequestMapping("/api/assets/{assetId}")
@Tag(name = "Websites")
public class WebsiteController {

    private final WebsitePublisher websites;

    public WebsiteController(WebsitePublisher websites) {
        this.websites = websites;
    }

    @GetMapping("/website/options")
    @Operation(summary = "The website's pages, look, the sub-account's GHL forms and which pages are pasted")
    public WebsiteOptionsResponse options(@PathVariable Long assetId) {
        return websites.options(assetId);
    }

    @GetMapping("/website/pages/{index}")
    @Operation(summary = "One page as HTML: mode=full (a file), ghl (a block for a custom-code element) or preview (the whole site)")
    public ResponseEntity<byte[]> page(@PathVariable Long assetId, @PathVariable int index,
                                       @RequestParam(defaultValue = "full") String mode) {
        WebsitePublisher.SiteFile file = websites.page(assetId, index, mode);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.fileName()).build().toString())
                // Never shown on CMO²'s own origin.
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "sandbox")
                .body(file.html().getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/website.zip")
    @Operation(summary = "The whole website as a ZIP: one .html file per page and a README")
    public ResponseEntity<byte[]> zip(@PathVariable Long assetId) {
        WebsitePublisher.ZipFile zip = websites.zip(assetId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(zip.fileName()).build().toString())
                .body(zip.bytes());
    }

    @PutMapping("/website/settings")
    @Operation(summary = "The accent colour and the Contact page's GHL form (an id from the list, or a pasted https link)")
    public WebsiteOptionsResponse settings(@PathVariable Long assetId, @Valid @RequestBody WebsiteSettingsRequest request) {
        return websites.saveSettings(assetId, request);
    }

    @PutMapping("/website/pages/{index}")
    @Operation(summary = "Tick a page as pasted into GHL, with its live link; all pages pasted publishes the website")
    public WebsiteOptionsResponse mark(@PathVariable Long assetId, @PathVariable int index,
                                       @Valid @RequestBody WebsitePageMarkRequest request) {
        return websites.markPage(assetId, index, request);
    }
}
