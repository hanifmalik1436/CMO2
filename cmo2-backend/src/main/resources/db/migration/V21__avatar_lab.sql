-- =====================================================================
-- V21: Avatar Lab.
--
-- customer_profiles.avatar: who the customer's business sells to, as text.
-- Every AI call for the customer gets it (CustomerIdentityService).
--
-- avatar_runs: one attempt in the Avatar Lab. Reviews go in, and four
-- sections are written in order in the background. An attempt changes
-- nothing outside the lab until it is saved to the customer's profile.
-- =====================================================================

ALTER TABLE customer_profiles
    ADD COLUMN avatar            LONGTEXT NULL AFTER audience,
    ADD COLUMN avatar_updated_at DATETIME NULL AFTER avatar;

CREATE TABLE avatar_runs (
    id            BIGINT        NOT NULL AUTO_INCREMENT,
    tenant_id     BIGINT        NOT NULL,
    company_id    BIGINT        NOT NULL,
    title         VARCHAR(200)  NOT NULL,
    reviews       LONGTEXT      NOT NULL,
    status        VARCHAR(16)   NOT NULL,                 -- RUNNING, READY, FAILED
    current_step  VARCHAR(16)   NULL,                     -- AVATAR, MARKET, PAINS, DAY; null when finished
    avatar_text   LONGTEXT      NULL,
    market_text   LONGTEXT      NULL,
    pains_text    LONGTEXT      NULL,
    day_text      LONGTEXT      NULL,
    sample_post   LONGTEXT      NULL,
    note          VARCHAR(500)  NULL,
    started_at    DATETIME      NOT NULL,
    created_at    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_avatar_run_company (tenant_id, company_id, created_at),
    CONSTRAINT fk_avatar_run_company FOREIGN KEY (company_id) REFERENCES companies (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
