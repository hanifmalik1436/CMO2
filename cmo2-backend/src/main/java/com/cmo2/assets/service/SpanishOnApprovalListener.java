package com.cmo2.assets.service;

import com.cmo2.assets.events.AssetReviewedEvent;
import com.cmo2.shared.security.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Stage 1 (Innovation): writes the Spanish copy once the English draft is approved, so drafts that
 * are rejected or discarded cost no translation and the copy is made from the approved text, edits
 * included. Runs off the request thread so approving stays instant; the copy then waits for its own
 * approval.
 */
@Component
public class SpanishOnApprovalListener {

    private static final Logger log = LoggerFactory.getLogger(SpanishOnApprovalListener.class);

    private final GenerationService generation;
    private final TaskExecutor executor;

    public SpanishOnApprovalListener(GenerationService generation,
                                     @Qualifier("translationExecutor") TaskExecutor executor) {
        this.generation = generation;
        this.executor = executor;
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onReviewed(AssetReviewedEvent event) {
        if (!event.approved()) return;
        try {
            executor.execute(() -> translate(event.tenantId(), event.assetId()));
        } catch (RuntimeException e) {
            log.warn("Could not start the Spanish copy of approved asset {}: {}", event.assetId(), e.getMessage());
        }
    }

    void translate(Long tenantId, Long assetId) {
        TenantContext.set(tenantId, null);
        try {
            generation.translateApproved(tenantId, assetId);
        } catch (RuntimeException e) {
            log.warn("Spanish copy of approved asset {} failed: {}", assetId, e.getMessage());
        } finally {
            TenantContext.clear();
        }
    }
}
