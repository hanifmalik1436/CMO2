package com.cmo2.ai.repository;

import com.cmo2.ai.domain.AiBatchCall;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Lookups name the tenant or run across tenants on purpose: batched calls live on loop and poller threads. */
public interface AiBatchCallRepository extends JpaRepository<AiBatchCall, Long> {

    Optional<AiBatchCall> findByTenantIdAndIterationIdAndStageAndCallNo(Long tenantId, Long iterationId, String stage, Integer callNo);

    long countByTenantIdAndIterationIdAndStatus(Long tenantId, Long iterationId, String status);

    /** Every tenant's calls still waiting for the provider (the poller runs with no tenant bound). */
    List<AiBatchCall> findByStatusOrderByIdAsc(String status);

    /** Retention: answers already used, or that never came, are dropped after a while. */
    @Modifying
    @Query("delete from AiBatchCall c where c.status in :statuses and c.updatedAt < :before")
    int deleteFinishedBefore(@Param("statuses") Collection<String> statuses, @Param("before") Instant before);
}
