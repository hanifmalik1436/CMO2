package com.cmo2.integrations.manychat;

import com.cmo2.shared.tenancy.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * A customer's own ManyChat account, used to push approved SMS texts into its bot fields. The API
 * key is stored only as AES-256-GCM ciphertext and shown as {@code ••••last4}.
 */
@Entity
@Table(name = "manychat_connections",
        uniqueConstraints = @UniqueConstraint(name = "uk_manychat_company", columnNames = {"tenant_id", "company_id"}))
@Getter
@Setter
public class ManyChatConnection extends BaseTenantEntity {

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "api_key_enc", columnDefinition = "LONGTEXT", nullable = false)
    private String apiKeyEnc;

    @Column(name = "api_key_last4", length = 8)
    private String apiKeyLast4;

    @Column(name = "page_name", length = 255)
    private String pageName;

    @Column(name = "last_push_asset_id")
    private Long lastPushAssetId;

    @Column(name = "last_push_at")
    private Instant lastPushAt;
}
