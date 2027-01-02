package com.cmo2.strategists.service;

import java.time.Instant;
import java.util.List;

/**
 * Read seam that lets the Strange Loop (Stage 1 Innovation) consume the approved strategist
 * deliverables for a company — without strangeloop depending on the strategist internals.
 * Dependency direction is strangeloop → strategists (acyclic).
 */
public interface StrategistDeliverableProvider {

    /** One agent's approved deliverables (its newest approved session). */
    record ApprovedStrategy(String agentCode, String agentName, int phase, Instant approvedAt,
                            StrategistDeliverables deliverables) {}

    /**
     * Internal (background callers, e.g. Stage 1): every agent's newest approved deliverables for the
     * customer, in phase and agent order. Names the tenant, as the tenant filter isn't on there.
     */
    List<ApprovedStrategy> approved(Long tenantId, Long companyId);
}
