-- =====================================================================
-- V24: emails and eBooks published through GoHighLevel.
--
-- Email is now a normal asset: approved in the Approvals queue, then
-- saved as a GHL email template and/or scheduled to the contacts with
-- one tag (one Conversations email per contact). V22's separate email
-- draft tables were never used and are dropped.
-- =====================================================================

DROP TABLE IF EXISTS email_custom_values;
DROP TABLE IF EXISTS email_drafts;
DROP TABLE IF EXISTS email_snapshots;

-- The eBook file attached to an email (in the customer's GHL Media), and the GHL template it was saved as.
ALTER TABLE assets
    ADD COLUMN attachment_url  VARCHAR(2048) NULL,
    ADD COLUMN attachment_name VARCHAR(255)  NULL,
    ADD COLUMN ghl_template_id VARCHAR(64)   NULL;

-- An email send: the tag it went to and how many contacts it reached.
ALTER TABLE asset_deployments
    ADD COLUMN audience_tag      VARCHAR(100) NULL,
    ADD COLUMN recipients        INT          NULL,
    ADD COLUMN scheduled_count   INT          NULL,
    ADD COLUMN failed_count      INT          NULL,
    ADD COLUMN unconfirmed_count INT          NULL;

-- One email to one contact. Never sent twice: a row that may have been sent is UNCONFIRMED, not retried.
CREATE TABLE email_sends (
    id            BIGINT        NOT NULL AUTO_INCREMENT,
    tenant_id     BIGINT        NOT NULL,
    company_id    BIGINT        NOT NULL,
    asset_id      BIGINT        NOT NULL,
    deployment_id BIGINT        NULL,                     -- null for a test send
    contact_id    VARCHAR(64)   NOT NULL,
    email         VARCHAR(320)  NULL,
    test          BIT(1)        NOT NULL DEFAULT 0,
    status        VARCHAR(16)   NOT NULL,                 -- PENDING, SCHEDULED, SENT, FAILED, UNCONFIRMED, CANCELLED
    message_id    VARCHAR(64)   NULL,
    error         VARCHAR(500)  NULL,
    scheduled_for DATETIME      NULL,
    created_at    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_email_send_asset (tenant_id, asset_id, created_at),
    KEY idx_email_send_status (status),
    CONSTRAINT fk_email_send_asset FOREIGN KEY (asset_id) REFERENCES assets (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
