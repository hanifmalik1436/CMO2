package com.cmo2.integrations.manychat;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ManyChatConnectionRepository extends JpaRepository<ManyChatConnection, Long> {

    Optional<ManyChatConnection> findByTenantIdAndCompanyId(Long tenantId, Long companyId);
}
