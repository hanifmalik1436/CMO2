package com.cmo2.assets.email;

import com.cmo2.assets.domain.Asset;
import com.cmo2.assets.domain.AssetDeployment;
import com.cmo2.assets.domain.AssetStatus;
import com.cmo2.assets.domain.DeploymentStatus;
import com.cmo2.assets.domain.EmailSend;
import com.cmo2.assets.events.AssetPublishedEvent;
import com.cmo2.assets.repository.AssetDeploymentRepository;
import com.cmo2.assets.repository.AssetRepository;
import com.cmo2.assets.repository.EmailSendRepository;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlPostUnconfirmedException;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.notify.TeamNotifier;
import com.cmo2.shared.security.TenantContext;
import com.cmo2.tenancy.repository.CompanyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Sends a scheduled email to a tag in the background: one GHL request per contact, each recorded
 * as it happens. Nothing is ever retried: a request GHL didn't answer leaves its row UNCONFIRMED,
 * and a restart in the middle marks the row being sent UNCONFIRMED and the rest FAILED.
 */
@Service
public class EmailSendRunner {

    private static final Logger log = LoggerFactory.getLogger(EmailSendRunner.class);

    private final EmailSendRepository sends;
    private final AssetDeploymentRepository deployments;
    private final AssetRepository assets;
    private final CompanyRepository companies;
    private final EmailChannels channels;
    private final EmailRenderer renderer;
    private final AuditService audit;
    private final TeamNotifier team;
    private final ApplicationEventPublisher events;
    private final TaskExecutor executor;
    private final Instant processStart = Instant.now();

    public EmailSendRunner(EmailSendRepository sends, AssetDeploymentRepository deployments, AssetRepository assets,
                           CompanyRepository companies, EmailChannels channels, EmailRenderer renderer,
                           AuditService audit, TeamNotifier team, ApplicationEventPublisher events,
                           @Qualifier("emailSendExecutor") TaskExecutor executor) {
        this.sends = sends;
        this.deployments = deployments;
        this.assets = assets;
        this.companies = companies;
        this.channels = channels;
        this.renderer = renderer;
        this.audit = audit;
        this.team = team;
        this.events = events;
        this.executor = executor;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterrupted() {
        int maybe = sends.markInterruptedSending(processStart,
                "CMO² restarted while sending this one: it may have gone out. Check the contact's conversation in GoHighLevel.");
        int not = sends.failNotStarted(processStart, "Not sent: CMO² restarted before reaching this contact");
        for (Long id : sends.unfinishedDeployments(processStart)) {
            deployments.findById(id).ifPresent(d -> {
                TenantContext.set(d.getTenantId(), null);
                try {
                    finish(d.getTenantId(), d.getId());
                } finally {
                    TenantContext.clear();
                }
            });
        }
        if (maybe + not > 0) log.info("Email sends interrupted by a restart: {} unconfirmed, {} not sent", maybe, not);
    }

    /** Internal: the deployment and its PENDING rows must already be saved. */
    public void submit(Long tenantId, Long deploymentId) {
        try {
            executor.execute(() -> run(tenantId, deploymentId));
        } catch (TaskRejectedException e) {
            TenantContext.set(tenantId, null);
            try {
                stopRemaining(tenantId, deploymentId, "Not sent: too many sends were waiting. Try again in a few minutes.");
                finish(tenantId, deploymentId);
            } finally {
                TenantContext.clear();
            }
        }
    }

    void run(Long tenantId, Long deploymentId) {
        TenantContext.set(tenantId, null);
        try {
            Optional<AssetDeployment> found = deployment(tenantId, deploymentId);
            if (found.isEmpty()) return;
            AssetDeployment d = found.get();
            Asset asset = assets.findById(d.getAssetId()).filter(a -> tenantId.equals(a.getTenantId())).orElse(null);
            if (asset == null) return;
            EmailRenderer.Rendered email;
            EmailChannel channel;
            try {
                email = renderer.render(asset);
                channel = channels.forCompany(asset.getCompanyId());
            } catch (ApiException e) {
                stopRemaining(tenantId, deploymentId, "Not sent: " + e.getMessage());
                finish(tenantId, deploymentId);
                return;
            }
            String stop = null;
            for (EmailSend row : sends.findByTenantIdAndDeploymentIdAndStatusOrderByIdAsc(tenantId, deploymentId, EmailSend.PENDING)) {
                if (stop != null) {
                    fail(row, stop);
                    continue;
                }
                row.setStatus(EmailSend.SENDING);
                row = sends.save(row);
                try {
                    String messageId = channel.send(asset.getCompanyId(), row.getContactId(), email.subject(), email.html(),
                            email.attachments(), d.getScheduledFor(), "asset:" + asset.getId());
                    row.setMessageId(messageId);
                    row.setStatus(EmailSend.SCHEDULED);
                    row.setError(null);
                    sends.save(row);
                } catch (GhlPostUnconfirmedException e) {
                    row.setStatus(EmailSend.UNCONFIRMED);
                    row.setError(clip("GoHighLevel didn't answer, so it may have been scheduled: " + e.getMessage()));
                    sends.save(row);
                } catch (GhlApiException e) {
                    fail(row, "GoHighLevel refused it: " + e.getMessage());
                    if (e.status() == 401 || e.status() == 403) stop = "Not sent: " + e.getMessage();
                } catch (ApiException e) {
                    fail(row, e.getMessage());
                } catch (RuntimeException e) {
                    log.error("Email send {} failed unexpectedly", row.getId(), e);
                    row.setStatus(EmailSend.UNCONFIRMED);
                    row.setError("Something went wrong while sending; check the contact's conversation in GoHighLevel");
                    sends.save(row);
                }
            }
            finish(tenantId, deploymentId);
        } catch (RuntimeException e) {
            log.error("Email deployment {} failed", deploymentId, e);
        } finally {
            TenantContext.clear();
        }
    }

    /** Adds up the rows; ACCEPTED (and the asset published) if any email was scheduled. */
    void finish(Long tenantId, Long deploymentId) {
        AssetDeployment d = deployment(tenantId, deploymentId).orElse(null);
        if (d == null) return;
        int scheduled = (int) sends.countByTenantIdAndDeploymentIdAndStatus(tenantId, deploymentId, EmailSend.SCHEDULED);
        int failed = (int) sends.countByTenantIdAndDeploymentIdAndStatus(tenantId, deploymentId, EmailSend.FAILED);
        int unconfirmed = (int) sends.countByTenantIdAndDeploymentIdAndStatus(tenantId, deploymentId, EmailSend.UNCONFIRMED);
        d.setScheduledCount(scheduled);
        d.setFailedCount(failed);
        d.setUnconfirmedCount(unconfirmed);
        Asset asset = assets.findById(d.getAssetId()).filter(a -> tenantId.equals(a.getTenantId())).orElse(null);
        String summary = scheduled + " scheduled, " + failed + " failed, " + unconfirmed + " unconfirmed (tag "
                + d.getAudienceTag() + ")";
        if (scheduled > 0) {
            d.setStatus(DeploymentStatus.ACCEPTED);
            d.setDeployedAt(Instant.now());
            d.setErrorMessage(failed + unconfirmed == 0 ? null : clip(summary));
            deployments.save(d);
            if (asset != null) {
                asset.setStatus(AssetStatus.DEPLOYED);
                assets.save(asset);
                events.publishEvent(new AssetPublishedEvent(tenantId, asset.getCompanyId(), asset.getId(), d.getScheduledFor()));
            }
            audit.record("ASSET_PUBLISHED", "Asset", String.valueOf(d.getAssetId()), "Email → " + summary);
        } else {
            d.setStatus(unconfirmed > 0 ? DeploymentStatus.UNCONFIRMED : DeploymentStatus.FAILED);
            d.setErrorMessage(clip(firstError(tenantId, deploymentId, summary)));
            deployments.save(d);
            audit.record("ASSET_PUBLISH_FAILED", "Asset", String.valueOf(d.getAssetId()), "Email → " + summary);
        }
        if (failed + unconfirmed > 0 && asset != null) {
            String company = companies.findById(asset.getCompanyId()).map(c -> c.getName()).orElse("a customer");
            team.notify(tenantId, (scheduled > 0 ? ":warning: Email partly scheduled for " : ":x: Email not sent for ")
                    + company + " (Email #" + asset.getId() + "): " + summary);
        }
    }

    private String firstError(Long tenantId, Long deploymentId, String summary) {
        return sends.findByTenantIdAndDeploymentIdAndStatusOrderByIdAsc(tenantId, deploymentId, EmailSend.FAILED).stream()
                .map(EmailSend::getError).filter(e -> e != null && !e.isBlank()).findFirst()
                .map(e -> summary + ". " + e).orElse(summary);
    }

    private void stopRemaining(Long tenantId, Long deploymentId, String note) {
        List<EmailSend> pending = sends.findByTenantIdAndDeploymentIdAndStatusOrderByIdAsc(tenantId, deploymentId, EmailSend.PENDING);
        pending.forEach(r -> fail(r, note));
    }

    private void fail(EmailSend row, String error) {
        row.setStatus(EmailSend.FAILED);
        row.setError(clip(error));
        sends.save(row);
    }

    private Optional<AssetDeployment> deployment(Long tenantId, Long id) {
        return deployments.findById(id).filter(x -> tenantId.equals(x.getTenantId()));
    }

    static String clip(String s) {
        if (s == null) return null;
        return s.length() <= 500 ? s : s.substring(0, 500);
    }
}
