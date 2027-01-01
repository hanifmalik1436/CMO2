package com.cmo2.avatars.repository;

import com.cmo2.avatars.domain.AvatarRun;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

public interface AvatarRunRepository extends JpaRepository<AvatarRun, Long> {

    List<AvatarRun> findByTenantIdAndCompanyIdOrderByIdDesc(Long tenantId, Long companyId, Pageable page);

    boolean existsByTenantIdAndCompanyIdAndStatus(Long tenantId, Long companyId, String status);

    List<AvatarRun> findByTenantIdAndCompanyIdAndPrimaryTrue(Long tenantId, Long companyId);

    List<AvatarRun> findByTenantIdAndCompanyIdAndSavedTrueOrderByIdDesc(Long tenantId, Long companyId);

    /** Takes a failed attempt for another go; 0 if someone else already has, so it never runs twice at once. */
    @Modifying
    @Transactional
    @Query("update AvatarRun r set r.status = 'RUNNING', r.note = null, r.startedAt = :now "
            + "where r.id = :id and r.tenantId = :tenantId and r.status = 'FAILED'")
    int claimFailed(Long tenantId, Long id, Instant now);

    /** Only this column, so a slow sample can't undo an edit made meanwhile. */
    @Modifying
    @Transactional
    @Query("update AvatarRun r set r.samplePost = :post where r.id = :id and r.tenantId = :tenantId")
    int saveSamplePost(Long tenantId, Long id, String post);

    /** At startup, for every agency: nothing can still be writing an attempt started before this process. */
    @Modifying
    @Transactional
    @Query("update AvatarRun r set r.status = 'FAILED', r.note = :note where r.status = 'RUNNING' and r.startedAt < :before")
    int failInterrupted(Instant before, String note);
}
