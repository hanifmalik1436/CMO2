-- Avatar Lab: an attempt starts from competitors (name, optional link, their reviews), and writes a
-- sixth section, the market's own language. Market language stays out of the profile's avatar text.
ALTER TABLE avatar_runs
    ADD COLUMN competitors_json LONGTEXT NULL,
    ADD COLUMN language_text LONGTEXT NULL;
