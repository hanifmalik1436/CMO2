package com.cmo2.avatars.os;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

public interface AvatarOsWorkRepository extends JpaRepository<AvatarOsWork, Long> {

    List<AvatarOsWork> findByTenantIdAndCompanyIdOrderByIdDesc(Long tenantId, Long companyId);

    List<AvatarOsWork> findByTenantIdAndCompanyIdAndStepOrderByIdDesc(Long tenantId, Long companyId, AvatarOsStep step);

    boolean existsByTenantIdAndCompanyIdAndStepAndStatus(Long tenantId, Long companyId, AvatarOsStep step, String status);

    /** Takes a failed run for another go; 0 if someone else already has, so it never runs twice at once. */
    @Modifying
    @Transactional
    @Query("update AvatarOsWork w set w.status = 'RUNNING', w.note = null, w.startedAt = :now "
            + "where w.id = :id and w.tenantId = :tenantId and w.status = 'FAILED'")
    int claimFailed(Long tenantId, Long id, Instant now);

    /** At startup, for every agency: nothing can still be writing a run started before this process. */
    @Modifying
    @Transactional
    @Query("update AvatarOsWork w set w.status = 'FAILED', w.note = :note where w.status = 'RUNNING' and w.startedAt < :before")
    int failInterrupted(Instant before, String note);
}
