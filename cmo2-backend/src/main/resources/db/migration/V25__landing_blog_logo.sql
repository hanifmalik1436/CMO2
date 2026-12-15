-- =====================================================================
-- V25: landing pages, blog posts and customer logos.
--
-- A customer's logo is uploaded once to their GHL media and reused in
-- landing pages, emails and blog images. An approved landing page is a
-- web page (downloaded, pasted into a GHL funnel, or put in GHL media)
-- and an email; an approved blog post is published to the customer's
-- GHL blog.
-- =====================================================================

ALTER TABLE customer_profiles
    ADD COLUMN logo_url  VARCHAR(2048) NULL,
    ADD COLUMN logo_name VARCHAR(255)  NULL;

-- A landing page's link (GHL_MEDIA: the uploaded .html file; FUNNEL: a funnel page the owner pasted it into),
-- and a blog post's featured image when it isn't the logo.
ALTER TABLE assets
    ADD COLUMN page_url        VARCHAR(2048) NULL,
    ADD COLUMN page_source     VARCHAR(16)   NULL,
    ADD COLUMN cover_image_url VARCHAR(2048) NULL;

-- A blog post's choices (blog, author, categories, slug, status, time), needed again to update it.
ALTER TABLE asset_deployments
    ADD COLUMN settings_json LONGTEXT NULL;
