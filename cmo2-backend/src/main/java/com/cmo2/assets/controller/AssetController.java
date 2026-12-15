package com.cmo2.assets.controller;

import com.cmo2.assets.dto.AssetDtos.AttachEbookRequest;
import com.cmo2.assets.dto.AssetDtos.AudienceRequest;
import com.cmo2.assets.dto.AssetDtos.AudienceResponse;
import com.cmo2.assets.dto.AssetDtos.EmailInfo;
import com.cmo2.assets.dto.AssetDtos.EmailSendResponse;
import com.cmo2.assets.dto.AssetDtos.EmailSendsResponse;
import com.cmo2.assets.dto.AssetDtos.ScheduleEmailRequest;
import com.cmo2.assets.dto.AssetDtos.TagsResponse;
import com.cmo2.assets.dto.AssetDtos.TestEmailRequest;
import com.cmo2.assets.email.EmailPublisher;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.multipart.MultipartFile;

import com.cmo2.assets.dto.AssetDtos.AssetResponse;
import com.cmo2.assets.dto.AssetDtos.DeployRequest;
import com.cmo2.assets.dto.AssetDtos.DeploymentResponse;
import com.cmo2.assets.dto.AssetDtos.GenerateRequest;
import com.cmo2.assets.dto.AssetDtos.GenerateResponse;
import com.cmo2.assets.dto.AssetDtos.TemplateResponse;
import com.cmo2.assets.repository.AssetTemplateRepository;
import com.cmo2.assets.service.Deployer;
import com.cmo2.assets.service.GenerationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
@Tag(name = "Asset Generator")
public class AssetController {

    private final GenerationService generationService;
    private final Deployer deployer;
    private final AssetTemplateRepository templateRepository;
    private final EmailPublisher emails;

    public AssetController(GenerationService generationService, Deployer deployer,
                           AssetTemplateRepository templateRepository, EmailPublisher emails) {
        this.emails = emails;
        this.generationService = generationService;
        this.deployer = deployer;
        this.templateRepository = templateRepository;
    }

    @PostMapping("/companies/{companyId}/assets")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Generate an asset (EN) and auto-translate to ES; tokens metered")
    public GenerateResponse generate(@PathVariable Long companyId, @Valid @RequestBody GenerateRequest request) {
        return generationService.generate(companyId, request.type(), request.brief());
    }

    @GetMapping("/companies/{companyId}/assets")
    @Operation(summary = "List a company's generated assets (newest first)")
    public List<AssetResponse> list(@PathVariable Long companyId) {
        return generationService.list(companyId);
    }

    @PostMapping("/assets/{assetId}/translate")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Make the Spanish copy of an English draft that has none (e.g. after a failed translation)")
    public AssetResponse translate(@PathVariable Long assetId) {
        return generationService.translate(assetId);
    }

    @GetMapping("/assets/{assetId}")
    @Operation(summary = "Get one asset with its content")
    public AssetResponse get(@PathVariable Long assetId) {
        return generationService.get(assetId);
    }

    @PostMapping("/assets/{assetId}/deploy")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Publish an approved asset (live GHL social posts are scheduled in the Social Planner)")
    public DeploymentResponse deploy(@PathVariable Long assetId, @Valid @RequestBody DeployRequest request) {
        return deployer.deploy(assetId, request);
    }

    @GetMapping("/assets/{assetId}/deployments")
    @Operation(summary = "Deployment history for an asset")
    public List<DeploymentResponse> deployments(@PathVariable Long assetId) {
        return deployer.listForAsset(assetId);
    }

    // ---------------------------------------------------------------- email and eBook publishing

    @GetMapping("/assets/{assetId}/ebook.pdf")
    @Operation(summary = "An eBook as a branded PDF")
    public ResponseEntity<byte[]> ebookPdf(@PathVariable Long assetId) {
        EmailPublisher.PdfFile file = emails.ebookPdf(assetId);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.fileName()).build().toString())
                .body(file.bytes());
    }

    @PostMapping("/assets/{assetId}/email/attach-ebook")
    @Operation(summary = "Attach an approved eBook's PDF to an approved email (uploaded to the customer's GHL Media)")
    public EmailInfo attachEbook(@PathVariable Long assetId, @Valid @RequestBody AttachEbookRequest request) {
        return emails.attachEbook(assetId, request.ebookAssetId());
    }

    @PostMapping(value = "/assets/{assetId}/email/attach-file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Attach an uploaded PDF, PNG or JPEG (at most 10 MB) to an approved email")
    public EmailInfo attachFile(@PathVariable Long assetId, @RequestPart("file") MultipartFile file) {
        return emails.attachFile(assetId, file);
    }

    @DeleteMapping("/assets/{assetId}/email/attachment")
    @Operation(summary = "Remove the email's attached file")
    public EmailInfo detach(@PathVariable Long assetId) {
        return emails.detach(assetId);
    }

    @PostMapping("/assets/{assetId}/email/template")
    @Operation(summary = "Save the approved email as an email template in the customer's GHL (updates it if saved before)")
    public EmailInfo saveTemplate(@PathVariable Long assetId) {
        return emails.saveTemplate(assetId);
    }

    @PostMapping("/assets/{assetId}/email/test")
    @Operation(summary = "Send the approved email now to one contact, found by email address")
    public EmailSendResponse sendTest(@PathVariable Long assetId, @Valid @RequestBody TestEmailRequest request) {
        return emails.sendTest(assetId, request.email());
    }

    @PostMapping("/assets/{assetId}/email/audience")
    @Operation(summary = "Who a send to this tag would reach, and who is skipped")
    public AudienceResponse audience(@PathVariable Long assetId, @Valid @RequestBody AudienceRequest request) {
        return emails.audience(assetId, request.tag());
    }

    @PostMapping("/assets/{assetId}/email/schedule")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Schedule the approved email to every contact with a tag (one GHL email each, in the background)")
    public DeploymentResponse schedule(@PathVariable Long assetId, @Valid @RequestBody ScheduleEmailRequest request) {
        return emails.schedule(assetId, request);
    }

    @GetMapping("/assets/{assetId}/email/sends")
    @Operation(summary = "The latest send to a tag and the most recent emails")
    public EmailSendsResponse sends(@PathVariable Long assetId) {
        return emails.sends(assetId);
    }

    @PostMapping("/assets/{assetId}/email/cancel")
    @Operation(summary = "Cancel this email's scheduled sends that haven't gone out")
    public EmailSendsResponse cancel(@PathVariable Long assetId) {
        return emails.cancel(assetId);
    }

    @GetMapping("/companies/{companyId}/ghl-tags")
    @Operation(summary = "The tags in a customer's GoHighLevel")
    public TagsResponse tags(@PathVariable Long companyId) {
        return emails.tags(companyId);
    }

    @GetMapping("/asset-templates")
    @Operation(summary = "List the global asset templates for the type picker")
    public List<TemplateResponse> templates() {
        return templateRepository.findAll().stream().map(TemplateResponse::of).toList();
    }
}
