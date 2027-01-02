-- A customer is either a sub-account of the owner's agency (AGENCY) or has its own GHL account
-- outside it, connected with its own credentials (INDIVIDUAL).
ALTER TABLE companies
    ADD COLUMN customer_type VARCHAR(24) NOT NULL DEFAULT 'INDIVIDUAL' AFTER ghl_location_id;

UPDATE companies c
    JOIN platform_connections pc ON pc.company_id = c.id
SET c.customer_type = 'AGENCY'
WHERE pc.auth_mode = 'GHL_AGENCY';

-- Customers connected by API key never had their sub-account recorded, so the same sub-account could
-- be added twice. Record it where exactly one connection uses it and no customer holds it yet.
UPDATE companies c
    JOIN platform_connections pc ON pc.company_id = c.id AND pc.platform = 'GOHIGHLEVEL'
    JOIN (SELECT location_id
          FROM platform_connections
          WHERE platform = 'GOHIGHLEVEL' AND location_id IS NOT NULL AND location_id <> ''
            AND CHAR_LENGTH(location_id) <= 64
          GROUP BY location_id
          HAVING COUNT(*) = 1) single_use ON single_use.location_id = pc.location_id
    LEFT JOIN companies holder ON holder.ghl_location_id = pc.location_id
SET c.ghl_location_id = pc.location_id
WHERE c.ghl_location_id IS NULL AND holder.id IS NULL;
