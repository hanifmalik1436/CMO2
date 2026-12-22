-- =====================================================================
-- V26: batched AI calls for scheduled Strange Loop cycles, and a
-- per-customer switch for Spanish copies.
--
-- A scheduled cycle sends its strategy calls (plan, learning,
-- experiments) through the provider's Batch API, which costs about
-- half. The stage waits for the answer; when it arrives the cycle
-- resumes at that stage, reads the answer from here and carries on.
-- =====================================================================

CREATE TABLE ai_batch_calls (
    id                 BIGINT        NOT NULL AUTO_INCREMENT,
    tenant_id          BIGINT        NOT NULL,
    company_id         BIGINT        NULL,
    iteration_id       BIGINT        NOT NULL,
    stage              VARCHAR(24)   NOT NULL,
    call_no            INT           NOT NULL,                 -- the stage's n-th batched call
    kind               VARCHAR(64)   NOT NULL,
    provider           VARCHAR(32)   NOT NULL,
    model              VARCHAR(80)   NOT NULL,
    batch_id           VARCHAR(128)  NULL,
    status             VARCHAR(16)   NOT NULL,                 -- SUBMITTED, READY, CONSUMED, FAILED
    result_text        LONGTEXT      NULL,
    result_model       VARCHAR(80)   NULL,
    input_tokens       BIGINT        NOT NULL DEFAULT 0,
    output_tokens      BIGINT        NOT NULL DEFAULT 0,
    cache_read_tokens  BIGINT        NOT NULL DEFAULT 0,
    cache_write_tokens BIGINT        NOT NULL DEFAULT 0,
    error              VARCHAR(1000) NULL,
    submitted_at       DATETIME(6)   NULL,
    completed_at       DATETIME(6)   NULL,
    created_at         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ai_batch_call (iteration_id, stage, call_no),
    KEY idx_ai_batch_status (status),
    CONSTRAINT fk_ai_batch_company FOREIGN KEY (company_id) REFERENCES companies (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Whether approved drafts for this customer get a Spanish copy (on by default, as before).
ALTER TABLE customer_profiles
    ADD COLUMN spanish_copies BIT(1) NOT NULL DEFAULT b'1';
