package com.cmo2.avatars.os;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AvatarOsMessageRepository extends JpaRepository<AvatarOsMessage, Long> {

    List<AvatarOsMessage> findByTenantIdAndWorkIdOrderByIdAsc(Long tenantId, Long workId);

    long countByTenantIdAndWorkId(Long tenantId, Long workId);
}
