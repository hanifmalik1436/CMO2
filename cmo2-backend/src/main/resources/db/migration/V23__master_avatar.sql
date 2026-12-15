-- =====================================================================
-- V23: master avatars in the Avatar Lab.
--
-- A master avatar combines 2 to 5 finished attempts instead of reviews.
-- sources_json is a copy of each source (id, title, sections) taken when
-- it was combined, so later edits or deletes don't change it. A master
-- has no reviews of its own, so reviews may now be null.
-- =====================================================================

ALTER TABLE avatar_runs
    MODIFY COLUMN reviews LONGTEXT NULL,
    ADD COLUMN sources_json LONGTEXT NULL AFTER reviews;
