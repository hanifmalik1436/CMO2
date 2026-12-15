package com.cmo2.assets.email;

import com.cmo2.assets.domain.Asset;
import com.cmo2.assets.domain.AssetDeployment;
import com.cmo2.assets.domain.AssetStatus;
import com.cmo2.assets.domain.AssetType;
import com.cmo2.assets.domain.DeploymentStatus;
import com.cmo2.assets.domain.EmailSend;
import com.cmo2.assets.dto.AssetDtos.AudienceResponse;
import com.cmo2.assets.dto.AssetDtos.DeploymentResponse;
import com.cmo2.assets.dto.AssetDtos.EmailInfo;
import com.cmo2.assets.dto.AssetDtos.EmailSendResponse;
import com.cmo2.assets.dto.AssetDtos.EmailSendsResponse;
import com.cmo2.assets.dto.AssetDtos.ScheduleEmailRequest;
import com.cmo2.assets.dto.AssetDtos.TagsResponse;
import com.cmo2.assets.repository.AssetDeploymentRepository;
import com.cmo2.assets.repository.AssetRepository;
import com.cmo2.assets.repository.EmailSendRepository;
import com.cmo2.assets.service.ApprovalService;
import com.cmo2.integrations.core.Platform;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlEmail.Contact;
import com.cmo2.integrations.gohighlevel.GhlEmail.Contacts;
import com.cmo2.integrations.gohighlevel.GhlMedia;
import com.cmo2.integrations.gohighlevel.GhlPostUnconfirmedException;
import com.cmo2.integrations.gohighlevel.capability.GhlAction;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.security.TenantContext;
import com.cmo2.shared.tenancy.TenantGuard;
import com.cmo2.tenancy.repository.CompanyRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Stage 1 (Innovation), publishing: an approved email goes to the customer's GoHighLevel as an
 * email template, as a test to one contact, or scheduled to every contact with one tag. An eBook
 * (its generated PDF, or a file the owner uploads) is put in the customer's GHL media library and
 * linked from the email. Nothing here runs before the email is approved.
 */
@Service
public class EmailPublisher {

    static final Duration MIN_LEAD = Duration.ofMinutes(1);
    static final Duration MAX_AHEAD = Duration.ofDays(30);
    /** A scheduled email this close to its time can no longer be safely cancelled. */
    static final Duration CANCEL_MARGIN = Duration.ofSeconds(30);
    static final int MAX_UPLOAD = GhlAction.MAX_MEDIA_BYTES;
    private static final Set<DeploymentStatus> ACTIVE = Set.of(DeploymentStatus.PENDING, DeploymentStatus.ACCEPTED,
            DeploymentStatus.UNCONFIRMED);

    private final AssetRepository assets;
    private final AssetDeploymentRepository deployments;
    private final EmailSendRepository sends;
    private final CompanyRepository companies;
    private final EmailChannels channels;
    private final EmailRenderer renderer;
    private final EmailSendRunner runner;
    private final AuditService audit;
    private final ObjectMapper json;
    private final int maxRecipients;

    public EmailPublisher(AssetRepository assets, AssetDeploymentRepository deployments, EmailSendRepository sends,
                          CompanyRepository companies, EmailChannels channels, EmailRenderer renderer,
                          EmailSendRunner runner, AuditService audit, ObjectMapper json,
                          @Value("${cmo2.email.max-recipients:500}") int maxRecipients) {
        this.assets = assets;
        this.deployments = deployments;
        this.sends = sends;
        this.companies = companies;
        this.channels = channels;
        this.renderer = renderer;
        this.runner = runner;
        this.audit = audit;
        this.json = json;
        this.maxRecipients = maxRecipients;
    }

    /** A generated eBook's PDF file. */
    public record PdfFile(String fileName, byte[] bytes) {}

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public PdfFile ebookPdf(Long assetId) {
        Asset ebook = owned(assetId);
        if (ebook.getType() != AssetType.EBOOK) throw ApiException.badRequest("Only an eBook has a PDF");
        if (ebook.getStatus() == AssetStatus.REJECTED) throw ApiException.conflict("This eBook was rejected");
        return pdf(ebook);
    }

    @Transactional(noRollbackFor = GhlApiException.class)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public EmailInfo attachEbook(Long assetId, Long ebookAssetId) {
        Asset email = onlyEmail(approvedEmail(assetId));
        Asset ebook = owned(ebookAssetId);
        if (ebook.getType() != AssetType.EBOOK || !ebook.getCompanyId().equals(email.getCompanyId())) {
            throw ApiException.badRequest("Choose an eBook of the same customer");
        }
        if (ebook.getStatus() != AssetStatus.APPROVED && ebook.getStatus() != AssetStatus.DEPLOYED) {
            throw ApiException.conflict("Approve the eBook before attaching it");
        }
        PdfFile file = pdf(ebook);
        return attach(email, file.fileName(), "application/pdf", file.bytes(), "eBook #" + ebook.getId());
    }

    @Transactional(noRollbackFor = GhlApiException.class)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public EmailInfo attachFile(Long assetId, MultipartFile file) {
        Asset email = onlyEmail(approvedEmail(assetId));
        if (file == null || file.isEmpty()) throw ApiException.badRequest("Choose a file to upload");
        if (file.getSize() > MAX_UPLOAD) throw ApiException.badRequest("The file is larger than 10 MB");
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw ApiException.badRequest("Could not read the file");
        }
        String mime = sniff(bytes);
        if (mime == null) throw ApiException.badRequest("Only PDF, PNG and JPEG files can be attached");
        return attach(email, fileName(file.getOriginalFilename(), mime), mime, bytes, "upload");
    }

    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public EmailInfo detach(Long assetId) {
        Asset email = onlyEmail(approvedEmail(assetId));
        email.setAttachmentUrl(null);
        email.setAttachmentName(null);
        assets.save(email);
        audit.record("EMAIL_ATTACHMENT_REMOVED", "Asset", String.valueOf(assetId), null);
        return info(email);
    }

    @Transactional(noRollbackFor = GhlApiException.class)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public EmailInfo saveTemplate(Long assetId) {
        Asset email = approvedOrSentEmail(assetId);
        EmailRenderer.Rendered r = renderer.render(email);
        String name = email.getTitle() == null || email.getTitle().isBlank() ? r.subject() : email.getTitle();
        String id = ghl(() -> channels.forCompany(email.getCompanyId()).saveTemplate(email.getCompanyId(),
                email.getGhlTemplateId(), clip(name, 200), r.html(), r.preview()));
        boolean updated = email.getGhlTemplateId() != null;
        email.setGhlTemplateId(id);
        assets.save(email);
        audit.record("EMAIL_TEMPLATE_SAVED", "Asset", String.valueOf(assetId), (updated ? "updated " : "created ") + id);
        return info(email);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public TagsResponse tags(Long companyId) {
        TenantGuard.owned(companies.findById(companyId)).orElseThrow(() -> ApiException.notFound("Company not found"));
        EmailChannel channel = channels.forCompany(companyId);
        return new TagsResponse(channel.live(), ghl(() -> channel.tags(companyId)));
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public AudienceResponse audience(Long assetId, String tag) {
        Asset email = approvedEmail(assetId);
        return audience(email, tag.strip()).response();
    }

    @Transactional(noRollbackFor = GhlApiException.class)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public EmailSendResponse sendTest(Long assetId, String address) {
        Asset email = approvedOrSentEmail(assetId);
        EmailRenderer.Rendered r = renderer.render(email);
        EmailChannel channel = channels.forCompany(email.getCompanyId());
        Contact contact = ghl(() -> channel.contactByEmail(email.getCompanyId(), address));
        EmailSend row = newRow(email, contact, null, null);
        row.setTest(true);
        try {
            row.setMessageId(channel.send(email.getCompanyId(), contact.id(), "[Test] " + r.subject(), r.html(),
                    r.attachments(), null, "asset:" + email.getId()));
            row.setStatus(EmailSend.SENT);
        } catch (GhlPostUnconfirmedException e) {
            row.setStatus(EmailSend.UNCONFIRMED);
            row.setError(EmailSendRunner.clip("GoHighLevel didn't answer, so it may have been sent: " + e.getMessage()));
        } catch (GhlApiException e) {
            row.setStatus(EmailSend.FAILED);
            row.setError(EmailSendRunner.clip("GoHighLevel refused it: " + e.getMessage()));
        }
        row = sends.save(row);
        audit.record("EMAIL_TEST_SENT", "Asset", String.valueOf(assetId), row.getStatus() + " to " + mask(contact.email()));
        return EmailSendResponse.of(row);
    }

    @Transactional(noRollbackFor = GhlApiException.class)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public DeploymentResponse schedule(Long assetId, ScheduleEmailRequest request) {
        Asset email = approvedEmail(assetId);
        if (!request.consent()) {
            throw ApiException.badRequest("Confirm that these contacts agreed to hear from this business");
        }
        Instant now = Instant.now();
        Instant at = request.scheduleAt();
        if (at.isBefore(now.plus(MIN_LEAD))) throw ApiException.badRequest("Pick a time at least a minute from now");
        if (at.isAfter(now.plus(MAX_AHEAD))) throw ApiException.badRequest("Emails can be scheduled at most 30 days ahead");
        renderer.render(email); // the draft must be sendable before anything is written
        if (deployments.findByAssetIdOrderByCreatedAtDesc(assetId).stream().anyMatch(d -> ACTIVE.contains(d.getStatus()))) {
            throw ApiException.conflict("This email has already been sent to a tag");
        }
        Audience audience = audience(email, request.tag().strip());
        if (audience.recipients.isEmpty()) {
            throw ApiException.badRequest("No contact tagged '" + request.tag().strip() + "' can receive email");
        }
        if (audience.recipients.size() > maxRecipients) {
            throw ApiException.badRequest(audience.recipients.size() + " contacts have this tag; CMO² sends to at most "
                    + maxRecipients + " at once. Save the email as a GHL template and send it as a GoHighLevel campaign.");
        }

        AssetDeployment d = new AssetDeployment();
        d.setAssetId(assetId);
        d.setPlatform(Platform.GOHIGHLEVEL);
        d.setStatus(DeploymentStatus.PENDING);
        d.setScheduledFor(at);
        d.setAudienceTag(clip(request.tag().strip(), 100));
        d.setRecipients(audience.recipients.size());
        d.setScheduledCount(0);
        d.setFailedCount(0);
        d.setUnconfirmedCount(0);
        AssetDeployment saved = deployments.save(d);
        List<EmailSend> rows = new ArrayList<>();
        for (Contact c : audience.recipients) rows.add(newRow(email, c, saved.getId(), at));
        sends.saveAll(rows);
        audit.record("EMAIL_SCHEDULED", "Asset", String.valueOf(assetId),
                rows.size() + " contacts tagged '" + saved.getAudienceTag() + "' for " + at);

        Long tenantId = TenantContext.requireTenantId();
        afterCommit(() -> runner.submit(tenantId, saved.getId()));
        return DeploymentResponse.of(saved);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public EmailSendsResponse sends(Long assetId) {
        Asset email = owned(assetId);
        Long tenantId = TenantContext.requireTenantId();
        DeploymentResponse latest = deployments.findByAssetIdOrderByCreatedAtDesc(email.getId()).stream()
                .filter(d -> d.getAudienceTag() != null).findFirst().map(DeploymentResponse::of).orElse(null);
        return new EmailSendsResponse(latest, sends.findTop50ByTenantIdAndAssetIdOrderByIdDesc(tenantId, email.getId())
                .stream().map(EmailSendResponse::of).toList());
    }

    /** Cancels every scheduled email of this asset that hasn't gone out yet. */
    @Transactional(noRollbackFor = GhlApiException.class)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public EmailSendsResponse cancel(Long assetId) {
        Asset email = owned(assetId);
        if (!SENDABLE.contains(email.getType())) throw ApiException.badRequest("Only emails can be cancelled here");
        Long tenantId = TenantContext.requireTenantId();
        AssetDeployment d = deployments.findByAssetIdOrderByCreatedAtDesc(assetId).stream()
                .filter(x -> x.getAudienceTag() != null).findFirst()
                .orElseThrow(() -> ApiException.conflict("This email hasn't been scheduled"));
        if (d.getStatus() == DeploymentStatus.PENDING) {
            throw ApiException.conflict("Still scheduling these emails; cancel when it has finished");
        }
        Instant cutoff = Instant.now().plus(CANCEL_MARGIN);
        EmailChannel channel = channels.forCompany(email.getCompanyId());
        int cancelled = 0, kept = 0;
        for (EmailSend row : sends.findByTenantIdAndAssetIdAndStatusAndTestFalse(tenantId, assetId, EmailSend.SCHEDULED)) {
            if (row.getScheduledFor() == null || !row.getScheduledFor().isAfter(cutoff)) {
                kept++;
                continue;
            }
            if (row.getMessageId() == null) {
                row.setError("GoHighLevel didn't give this email an id, so cancel it in the contact's conversation");
                sends.save(row);
                kept++;
                continue;
            }
            try {
                channel.cancel(email.getCompanyId(), row.getMessageId());
                row.setStatus(EmailSend.CANCELLED);
                row.setError(null);
                cancelled++;
            } catch (GhlApiException e) {
                row.setError(EmailSendRunner.clip("Could not cancel: " + e.getMessage()));
                kept++;
            }
            sends.save(row);
        }
        long stillOut = sends.countByTenantIdAndDeploymentIdAndStatus(tenantId, d.getId(), EmailSend.SCHEDULED)
                + sends.countByTenantIdAndDeploymentIdAndStatus(tenantId, d.getId(), EmailSend.UNCONFIRMED);
        d.setScheduledCount((int) sends.countByTenantIdAndDeploymentIdAndStatus(tenantId, d.getId(), EmailSend.SCHEDULED));
        if (stillOut == 0) {
            // Nothing left to go out: the email can be scheduled again.
            d.setStatus(DeploymentStatus.FAILED);
            d.setErrorMessage("Cancelled before sending");
            email.setStatus(AssetStatus.APPROVED);
            assets.save(email);
        }
        deployments.save(d);
        audit.record("EMAIL_CANCELLED", "Asset", String.valueOf(assetId), cancelled + " cancelled, " + kept + " not cancelled");
        return sends(assetId);
    }

    /** For the approval queue: an email's subject, preview, file and whether it can be sent. */
    public EmailInfo info(Asset email) {
        return renderer.info(email);
    }

    // ------------------------------------------------------------------ helpers

    private record Audience(String tag, List<Contact> recipients, int doNotEmail, int noEmail, int scanned,
                            boolean truncated, int max, boolean live) {
        AudienceResponse response() {
            return new AudienceResponse(tag, recipients.size(), doNotEmail, noEmail, scanned, truncated, max, live);
        }
    }

    private Audience audience(Asset email, String tag) {
        if (tag.isEmpty()) throw ApiException.badRequest("Choose a tag");
        EmailChannel channel = channels.forCompany(email.getCompanyId());
        Contacts all = ghl(() -> channel.contacts(email.getCompanyId(), null, GhlAction.MAX_CONTACT_PAGES));
        List<Contact> recipients = new ArrayList<>();
        int dnd = 0, noEmail = 0;
        for (Contact c : all.contacts()) {
            if (c.tags().stream().noneMatch(t -> t.equalsIgnoreCase(tag))) continue;
            if (c.doNotEmail()) dnd++;
            else if (c.email() == null || !c.email().contains("@")) noEmail++;
            else recipients.add(c);
        }
        return new Audience(tag, recipients, dnd, noEmail, all.contacts().size(), all.truncated(), maxRecipients, channel.live());
    }

    private EmailInfo attach(Asset email, String name, String mime, byte[] bytes, String source) {
        String url = ghl(() -> channels.forCompany(email.getCompanyId()).uploadMedia(email.getCompanyId(), name, mime, bytes));
        email.setAttachmentUrl(url);
        email.setAttachmentName(clip(name, 255));
        assets.save(email);
        audit.record("EMAIL_ATTACHED", "Asset", String.valueOf(email.getId()), name + " (" + source + ")");
        return info(email);
    }

    private PdfFile pdf(Asset ebook) {
        String body = ApprovalService.body(ebook, json);
        String title = EbookPdf.title(body, ebook.getTitle());
        byte[] bytes = EbookPdf.render(body, ebook.getTitle(), renderer.companyName(ebook));
        return new PdfFile(slug(title) + ".pdf", bytes);
    }

    private EmailSend newRow(Asset email, Contact contact, Long deploymentId, Instant at) {
        EmailSend row = new EmailSend();
        row.setCompanyId(email.getCompanyId());
        row.setAssetId(email.getId());
        row.setDeploymentId(deploymentId);
        row.setContactId(contact.id());
        row.setEmail(contact.email() == null ? null : clip(contact.email(), 320));
        row.setScheduledFor(at);
        row.setStatus(EmailSend.PENDING);
        return row;
    }

    private Asset owned(Long assetId) {
        return TenantGuard.owned(assets.findById(assetId)).orElseThrow(() -> ApiException.notFound("Asset not found"));
    }

    /** Emails, and landing pages sent as emails. */
    static final Set<AssetType> SENDABLE = Set.of(AssetType.EMAIL, AssetType.LANDING_PAGE);

    private static Asset onlyEmail(Asset a) {
        if (a.getType() != AssetType.EMAIL) {
            throw ApiException.badRequest("Only an email carries an eBook; a landing page's button links to its page");
        }
        return a;
    }

    private Asset approvedEmail(Long assetId) {
        Asset a = owned(assetId);
        if (!SENDABLE.contains(a.getType())) throw ApiException.badRequest("This isn't an email");
        if (a.getStatus() != AssetStatus.APPROVED) {
            throw ApiException.conflict(a.getStatus() == AssetStatus.DEPLOYED
                    ? "This email has already been sent to a tag"
                    : "Approve this email first (it's " + a.getStatus() + ")");
        }
        return a;
    }

    /** Templates and tests are also allowed after the email went out. */
    private Asset approvedOrSentEmail(Long assetId) {
        Asset a = owned(assetId);
        if (!SENDABLE.contains(a.getType())) throw ApiException.badRequest("This isn't an email");
        if (a.getStatus() != AssetStatus.APPROVED && a.getStatus() != AssetStatus.DEPLOYED) {
            throw ApiException.conflict("Approve this email first (it's " + a.getStatus() + ")");
        }
        return a;
    }

    /** GHL errors become a 502 the owner can read; "maybe created" uploads say so. */
    private static <T> T ghl(java.util.function.Supplier<T> call) {
        try {
            return call.get();
        } catch (GhlPostUnconfirmedException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "GoHighLevel didn't answer: " + e.getMessage());
        } catch (GhlApiException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "GoHighLevel: " + e.getMessage());
        }
    }

    private static void afterCommit(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    /** The file's real type from its first bytes, never from its name; an email attachment is a PDF, PNG or JPEG. */
    static String sniff(byte[] b) {
        String mime = GhlMedia.sniff(b);
        return GhlMedia.WEBP.equals(mime) ? null : mime;
    }

    static String fileName(String original, String mime) {
        return GhlMedia.fileName(original, mime, "guide");
    }

    static String slug(String title) {
        String s = title == null ? "" : title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        if (s.isEmpty()) s = "guide";
        return clip(s, 80);
    }

    private static String mask(String email) {
        if (email == null) return "a contact";
        int at = email.indexOf('@');
        return at <= 1 ? "***" + email.substring(Math.max(at, 0)) : email.charAt(0) + "***" + email.substring(at);
    }

    private static String clip(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
