-- The customer's lead capture link, used in SMS campaigns: a hosted GHL form (by id or a pasted
-- link) or a ManyChat link. NONE until the owner sets one.
ALTER TABLE customer_profiles
    ADD COLUMN capture_mode         VARCHAR(16)  NOT NULL DEFAULT 'NONE',
    ADD COLUMN capture_form_id      VARCHAR(64)  NULL,
    ADD COLUMN capture_form_name    VARCHAR(255) NULL,
    ADD COLUMN capture_form_url     VARCHAR(512) NULL,
    ADD COLUMN capture_manychat_url VARCHAR(512) NULL;
