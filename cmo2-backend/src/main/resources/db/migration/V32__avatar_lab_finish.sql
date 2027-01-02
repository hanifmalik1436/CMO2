-- Avatar Lab: several saved avatars per customer with one primary (the one in the profile), a flag for a final
-- avatar older than edits to its steps, structured fields read from the final avatar, and its Notion page.
ALTER TABLE avatar_runs
    ADD COLUMN saved BIT(1) NOT NULL DEFAULT 0,
    ADD COLUMN is_primary BIT(1) NOT NULL DEFAULT 0,
    ADD COLUMN final_stale BIT(1) NOT NULL DEFAULT 0,
    ADD COLUMN fields_json LONGTEXT NULL,
    ADD COLUMN notion_url VARCHAR(512) NULL;

-- The saved avatar an Avatar OS run was built on; null means the primary one.
ALTER TABLE avatar_os_works
    ADD COLUMN avatar_run_id BIGINT NULL;
