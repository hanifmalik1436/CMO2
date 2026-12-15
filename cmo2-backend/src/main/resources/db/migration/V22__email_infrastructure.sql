-- V22__email_infrastructure.sql
-- Email domain model tables for Path B: Snapshot + Custom Values approach

CREATE TABLE email_snapshots (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    company_id BIGINT NOT NULL,
    ghl_snapshot_id VARCHAR(128) NOT NULL,
    snapshot_timestamp DATETIME NOT NULL,
    captured_at DATETIME NOT NULL,
    snapshot_data LONGTEXT,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    created_by VARCHAR(128),
    updated_by VARCHAR(128),
    KEY idx_tenant_company (tenant_id, company_id),
    KEY idx_ghl_snapshot (ghl_snapshot_id),
    UNIQUE KEY idx_tenant_company_snapshot (tenant_id, company_id, ghl_snapshot_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE email_drafts (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    company_id BIGINT NOT NULL,
    cycle_id BIGINT,
    subject VARCHAR(255) NOT NULL,
    html_body LONGTEXT,
    text_body LONGTEXT,
    approval_status VARCHAR(32) NOT NULL DEFAULT 'PENDING_APPROVAL',
    approval_ref VARCHAR(128),
    approved_by VARCHAR(128),
    ai_context LONGTEXT,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    created_by VARCHAR(128),
    updated_by VARCHAR(128),
    KEY idx_tenant_company (tenant_id, company_id),
    KEY idx_approval_status (approval_status),
    KEY idx_cycle (cycle_id),
    UNIQUE KEY idx_tenant_approval_ref (tenant_id, approval_ref)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE email_custom_values (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    company_id BIGINT NOT NULL,
    email_draft_id BIGINT NOT NULL,
    field_key VARCHAR(255) NOT NULL,
    field_value LONGTEXT,
    is_placeholder BIT(1) NOT NULL DEFAULT 0,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    created_by VARCHAR(128),
    updated_by VARCHAR(128),
    KEY idx_tenant_company (tenant_id, company_id),
    KEY idx_email_draft (email_draft_id),
    FOREIGN KEY (email_draft_id) REFERENCES email_drafts(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
