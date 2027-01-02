-- =====================================================================
-- V29: Avatar OS, the steps after the customer avatar (Strange Loop stage 1).
--
-- customer_profiles:
--   offer_details  the customer's core offer in full, written by the owner
--   positioning    the positioning chosen in Avatar OS ("Use for this customer")
--   brand_story    the brand story chosen in Avatar OS
-- All three go in the customer's identity block, so every AI call gets them.
--
-- avatar_os_works: one run of one Avatar OS step for a customer. Every run is
-- kept; the owner marks at most one per step as in use, and later steps read it.
--
-- avatar_os_messages: the conversation of a chat step (Story Miner, the
-- referral partner follow-up).
-- =====================================================================

ALTER TABLE customer_profiles
    ADD COLUMN offer_details LONGTEXT NULL AFTER offer,
    ADD COLUMN positioning   LONGTEXT NULL AFTER avatar_updated_at,
    ADD COLUMN brand_story   LONGTEXT NULL AFTER positioning;

CREATE TABLE avatar_os_works (
    id           BIGINT        NOT NULL AUTO_INCREMENT,
    tenant_id    BIGINT        NOT NULL,
    company_id   BIGINT        NOT NULL,
    step         VARCHAR(24)   NOT NULL,                 -- BRAND_STORY, POSITIONING, LEAD_MAGNET_IDEAS, ...
    title        VARCHAR(200)  NOT NULL,
    status       VARCHAR(16)   NOT NULL,                 -- RUNNING, READY, FAILED
    inputs_json  LONGTEXT      NULL,                     -- what the owner gave, plus text read from links or files
    output_json  LONGTEXT      NULL,                     -- {summary, sections[], items[]}
    note         VARCHAR(500)  NULL,
    in_use       BIT(1)        NOT NULL DEFAULT b'0',
    started_at   DATETIME      NOT NULL,
    created_at   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_avatar_os_company_step (tenant_id, company_id, step, created_at),
    CONSTRAINT fk_avatar_os_company FOREIGN KEY (company_id) REFERENCES companies (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE avatar_os_messages (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    tenant_id   BIGINT       NOT NULL,
    work_id     BIGINT       NOT NULL,
    role        VARCHAR(16)  NOT NULL,                   -- USER, ASSISTANT
    content     LONGTEXT     NOT NULL,
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_avatar_os_msg_work (tenant_id, work_id, id),
    CONSTRAINT fk_avatar_os_msg_work FOREIGN KEY (work_id) REFERENCES avatar_os_works (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
