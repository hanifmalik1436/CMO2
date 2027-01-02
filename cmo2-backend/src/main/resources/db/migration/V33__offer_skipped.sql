-- Avatar OS: the owner can skip the core offer for now (e.g. a website that can't be read) and add it later.
-- Saving an offer clears it.
ALTER TABLE customer_profiles
    ADD COLUMN offer_skipped BIT(1) NOT NULL DEFAULT 0;
