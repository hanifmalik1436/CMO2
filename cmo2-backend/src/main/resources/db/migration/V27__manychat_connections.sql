-- A customer's own ManyChat account (SMS on their Twilio number). Only the API key's ciphertext is
-- stored (AES-256-GCM); the UI sees ••••last4. Kept apart from platform_connections so the GHL sync
-- scheduler never touches it.
CREATE TABLE manychat_connections (
    id                  BIGINT        NOT NULL AUTO_INCREMENT,
    tenant_id           BIGINT        NOT NULL,
    company_id          BIGINT        NOT NULL,
    api_key_enc         LONGTEXT      NOT NULL,
    api_key_last4       VARCHAR(8)    NULL,
    page_name           VARCHAR(255)  NULL,
    last_push_asset_id  BIGINT        NULL,
    last_push_at        DATETIME      NULL,
    created_at          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_manychat_company (tenant_id, company_id),
    CONSTRAINT fk_manychat_company FOREIGN KEY (company_id) REFERENCES companies (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
