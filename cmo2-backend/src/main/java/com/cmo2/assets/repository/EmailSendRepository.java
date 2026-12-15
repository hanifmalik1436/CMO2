package com.cmo2.assets.repository;

import com.cmo2.assets.domain.EmailSend;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

public interface EmailSendRepository extends JpaRepository<EmailSend, Long> {

    List<EmailSend> findTop50ByTenantIdAndAssetIdOrderByIdDesc(Long tenantId, Long assetId);

    List<EmailSend> findByTenantIdAndDeploymentIdAndStatusOrderByIdAsc(Long tenantId, Long deploymentId, String status);

    List<EmailSend> findByTenantIdAndAssetIdAndStatusAndTestFalse(Long tenantId, Long assetId, String status);

    long countByTenantIdAndDeploymentIdAndStatus(Long tenantId, Long deploymentId, String status);

    long countByTenantIdAndDeploymentId(Long tenantId, Long deploymentId);

    /** After a restart: a row that was being sent may have gone out; rows not yet started did not. */
    @Modifying
    @Transactional
    @Query("update EmailSend e set e.status = 'UNCONFIRMED', e.error = :note where e.status = 'SENDING' and e.updatedAt < :before")
    int markInterruptedSending(Instant before, String note);

    @Modifying
    @Transactional
    @Query("update EmailSend e set e.status = 'FAILED', e.error = :note where e.status = 'PENDING' and e.createdAt < :before")
    int failNotStarted(Instant before, String note);

    @Query("select distinct e.deploymentId from EmailSend e where e.deploymentId is not null and e.createdAt < :before "
            + "and exists (select d from AssetDeployment d where d.id = e.deploymentId and d.status = com.cmo2.assets.domain.DeploymentStatus.PENDING)")
    List<Long> unfinishedDeployments(Instant before);
}
