-- V44: INTERIOR_DESIGNER and CARPENTER become self-onboardable service-leg types.
--
-- Both price work only after a site visit, so their listings default to
-- REQUEST_FIRST, and their storefront requests carry a site-visit step
-- (menuDescription.siteVisit), set by POST /chef-events/{id}/vendor-visit.
-- Joined-inheritance children of services.service_listings, same pattern as
-- makeup_artist_attributes. Plan: _bmad-output/planning-artifacts/*interiors-carpentry*.

CREATE TABLE IF NOT EXISTS services.interior_designer_attributes (
    service_listing_id          UUID PRIMARY KEY REFERENCES services.service_listings(id) ON DELETE CASCADE,
    design_styles               VARCHAR(40)[],   -- MODERN, CONTEMPORARY, MINIMAL, TRADITIONAL, SCANDINAVIAN, INDUSTRIAL, LUXURY, BOHO
    services_offered            VARCHAR(40)[],   -- FULL_HOME, MODULAR_KITCHEN, WARDROBES, LIVING_ROOM, BEDROOM, FALSE_CEILING, OFFICE, RENOVATION, CONSULTATION
    project_types               VARCHAR(40)[],   -- APARTMENT, VILLA, INDEPENDENT_HOUSE, OFFICE, RETAIL
    min_project_budget_rupees   INT,
    experience_years            INT,
    team_size                   INT,
    provides_3d_designs         BOOLEAN,
    execution_included          BOOLEAN,         -- design + build (true) or design only (false)
    warranty_years              INT,
    iiid_member                 BOOLEAN          -- Institute of Indian Interior Designers
);

CREATE TABLE IF NOT EXISTS services.carpenter_attributes (
    service_listing_id          UUID PRIMARY KEY REFERENCES services.service_listings(id) ON DELETE CASCADE,
    work_types                  VARCHAR(40)[],   -- FURNITURE, WARDROBE, MODULAR_KITCHEN, BED, TV_UNIT, DOOR_WINDOW, PARTITION, FALSE_CEILING, POLISHING, ASSEMBLY, REPAIR
    materials                   VARCHAR(40)[],   -- PLYWOOD, MDF, HDHMR, SOLID_WOOD, LAMINATE, VENEER, ACRYLIC
    experience_years            INT,
    team_size                   INT,
    has_workshop                BOOLEAN,
    does_small_repairs          BOOLEAN,
    warranty_months             INT
);

-- Commission: material-heavy, high-ticket work, like TENT_HOUSE (V41).
INSERT INTO services.commission_rate_config (service_type, tier, commission_pct, promotion_threshold, notes)
VALUES
  ('CARPENTER',         'STARTER',    12.00,  0, 'Material-heavy jobs: wood, hardware, laminate'),
  ('CARPENTER',         'PRO',        10.00, 10, NULL),
  ('CARPENTER',         'COMMERCIAL',  8.00, 50, NULL),
  ('INTERIOR_DESIGNER', 'STARTER',    10.00,  0, 'High-ticket projects; materials pass through'),
  ('INTERIOR_DESIGNER', 'PRO',         8.00, 10, NULL),
  ('INTERIOR_DESIGNER', 'COMMERCIAL',  6.00, 50, NULL)
ON CONFLICT (service_type, tier) DO NOTHING;
