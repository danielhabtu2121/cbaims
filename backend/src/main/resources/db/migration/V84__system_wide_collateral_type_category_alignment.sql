-- ============================================================================
-- V84: System-Wide Collateral Type & Collateral Category Alignment
--      Retire legacy Immovable / Movable / old taxonomy classifications,
--      enforce the 18-entry Collateral Type / Collateral Category matrix across
--      collaterals, mandatory document rules, and insurance coverage rules,
--      while preserving genuinely unmapped CBS records in CLASSIFICATION_REVIEW.
-- ============================================================================

-- 1. Deactivate all legacy Immovable / Movable / pre-matrix taxonomy rows
UPDATE cims_collateral_taxonomies
SET active = FALSE,
    updated_at = '2026-12-18T12:00:00'
WHERE id NOT LIKE 'tax-mat-%'
  AND (
      id IN (
          'tax-1', 'tax-1b', 'tax-1c', 'tax-1d',
          'tax-2', 'tax-2b', 'tax-3', 'tax-4', 'tax-5', 'tax-6',
          'tax-bldg-comm', 'tax-bldg-res', 'tax-bldg-mix', 'tax-land',
          'tax-coffee', 'tax-farm', 'tax-veh', 'tax-const-mach',
          'tax-ind-mach', 'tax-off-mach', 'tax-furn',
          'tax-shares-bank', 'tax-shares-ins', 'tax-bills',
          'tax-cash-blocked', 'tax-cash-tbills', 'tax-live',
          'tax-whr', 'tax-ip', 'tax-guar-pers'
      )
      OR LOWER(COALESCE(category, '')) LIKE '%immovable%'
      OR LOWER(COALESCE(category, '')) LIKE '%movable%'
      OR LOWER(COALESCE(category, '')) IN (
          'business mortgages', 'financial assets', 'agricultural/other',
          'guarantees', 'real estate', 'vehicles', 'cash', 'fixed assets'
      )
  );

-- 2. Normalize canonical casing & active state for all 18 authoritative matrix entries
INSERT INTO cims_collateral_taxonomies (
    id, category, sub_category, cbs_type_code, cbs_category_code, field_profile,
    insurance_mandatory, mandatory_coverage_type, insurance_policy_mode, notes, active
) VALUES
    ('tax-mat-v-1002', 'Vehicle', 'Vehicle', 'V', '1002', 'VEHICLE',
     TRUE, 'Comprehensive Motor Insurance (own damage + third-party liability).', 'MANDATORY', NULL, TRUE),
    ('tax-mat-p-1001', 'Property', 'Building', 'P', '1001', 'BUILDING',
     TRUE, 'Fire and Lightning insurance', 'MANDATORY', NULL, TRUE),
    ('tax-mat-p-1007', 'Property', 'Business Mortgage', 'P', '1007', 'BUSINESS_MORTGAGE',
     TRUE, 'Comprehensive all-risk insurance covering machinery, equipment, furniture, fixtures and fitments pledged under the business mortgage including theft and burglary coverage', 'MANDATORY', NULL, TRUE),
    ('tax-mat-m-1004', 'Marketable Share', 'Share Certificate', 'M', '1004', 'MARKETABLE_SHARE',
     FALSE, 'N/A', 'OPTIONAL', NULL, TRUE),
    ('tax-mat-m-1012', 'Marketable Share', 'Security Issued by Government', 'M', '1012', 'MARKETABLE_SHARE',
     FALSE, 'N/A', 'OPTIONAL', NULL, TRUE),
    ('tax-mat-g-4', 'Guarantee', 'Guarantee', 'G', '4', 'GUARANTEE',
     FALSE, 'N/A', 'OPTIONAL', NULL, TRUE),
    ('tax-mat-g-1006', 'Guarantee', 'Personal Guarantee', 'G', '1006', 'GUARANTEE',
     FALSE, 'N/A', 'OPTIONAL', NULL, TRUE),
    ('tax-mat-g-1011', 'Guarantee', 'Foreign Bank Guarantee', 'G', '1011', 'GUARANTEE',
     FALSE, 'N/A', 'OPTIONAL', NULL, TRUE),
    ('tax-mat-g-1010', 'Guarantee', 'Export Credit Guarantee(ECG)', 'G', '1010', 'GUARANTEE',
     FALSE, 'N/A', 'OPTIONAL', NULL, TRUE),
    ('tax-mat-g-3', 'Guarantee', 'Export LC', 'G', '3', 'GUARANTEE',
     FALSE, 'N/A', 'OPTIONAL', NULL, TRUE),
    ('tax-mat-y-mpe', 'Plant and Machinery', 'Machinery, Plant & Equipment (MPE)', 'Y', '-', 'MACHINERY',
     TRUE, 'All-risk comprehensive insurance covering the plant/machinery and equipment including theft and burglary coverage', 'MANDATORY', NULL, TRUE),
    ('tax-mat-l-metal', 'Precious Metal', 'Bullion, Precious Metals & Valuable Assets', 'L', '-', 'PRECIOUS_METAL',
     TRUE, 'All-risk insurance against theft, loss and damage including burglary coverage, while in Bank custody or in transit. Valuation by approved valuator required.', 'BEST_PRACTICE', 'Recommended Collateral Type | Not stated in the Procedure (Best practice Yes)', TRUE),
    ('tax-mat-2', 'Cash and Cash Equivalent', 'CASA Account', NULL, '2', 'CASH_EQUIVALENT',
     FALSE, 'N/A', 'OPTIONAL', 'Recommended Collateral Type: Cash and Cash Equivalent', TRUE),
    ('tax-mat-5', 'Cash and Cash Equivalent', 'Term Deposit', NULL, '5', 'CASH_EQUIVALENT',
     FALSE, 'N/A', 'OPTIONAL', 'Recommended Collateral Type: Cash and Cash Equivalent', TRUE),
    ('tax-mat-1003', 'Cash and Cash Equivalent', 'Cash', NULL, '1003', 'CASH_EQUIVALENT',
     FALSE, 'N/A', 'OPTIONAL', 'Recommended Collateral Type: Cash and Cash Equivalent', TRUE),
    ('tax-mat-1005', 'Inventory', 'Merchant (Merchandise and Inventory)', NULL, '1005', 'INVENTORY',
     TRUE, 'Fire, lightning, burglary and spontaneous combustion insurance', 'MANDATORY', 'Recommended Collateral Type: Inventory', TRUE),
    ('tax-mat-1008', 'Clean', 'Clean (Clean Loan/Unsecured)', NULL, '1008', 'CLEAN',
     FALSE, 'N/A', 'OPTIONAL', 'Recommended Collateral Type: Clean', TRUE),
    ('tax-mat-1009', 'Cash and Cash Equivalent', 'Negotiable bill of Payment', NULL, '1009', 'CASH_EQUIVALENT',
     FALSE, 'N/A', 'OPTIONAL', 'Recommended Collateral Type: Cash and Cash Equivalent', TRUE)
ON CONFLICT (id) DO UPDATE SET
    category = EXCLUDED.category,
    sub_category = EXCLUDED.sub_category,
    cbs_type_code = EXCLUDED.cbs_type_code,
    cbs_category_code = EXCLUDED.cbs_category_code,
    field_profile = EXCLUDED.field_profile,
    insurance_mandatory = EXCLUDED.insurance_mandatory,
    mandatory_coverage_type = EXCLUDED.mandatory_coverage_type,
    insurance_policy_mode = EXCLUDED.insurance_policy_mode,
    notes = EXCLUDED.notes,
    active = TRUE;

-- 3. Align cims_collaterals to canonical (type = Collateral Type, category = Collateral Category)
-- 3a. Fix records saved in flipped orientation (category = parent Type, type = child Category)
UPDATE cims_collaterals
SET type = CASE
        WHEN LOWER(COALESCE(category, '')) = 'property' THEN 'Property'
        WHEN LOWER(COALESCE(category, '')) = 'vehicle' THEN 'Vehicle'
        WHEN LOWER(COALESCE(category, '')) IN ('plant and machinery', 'plant & machinery') THEN 'Plant and Machinery'
        WHEN LOWER(COALESCE(category, '')) = 'precious metal' THEN 'Precious Metal'
        WHEN LOWER(COALESCE(category, '')) IN ('marketable share', 'marketable shares') THEN 'Marketable Share'
        WHEN LOWER(COALESCE(category, '')) = 'guarantee' THEN 'Guarantee'
        WHEN LOWER(COALESCE(category, '')) = 'cash and cash equivalent' THEN 'Cash and Cash Equivalent'
        WHEN LOWER(COALESCE(category, '')) = 'inventory' THEN 'Inventory'
        WHEN LOWER(COALESCE(category, '')) = 'clean' THEN 'Clean'
        ELSE type
    END,
    category = type
WHERE LOWER(COALESCE(category, '')) IN (
        'property', 'plant and machinery', 'plant & machinery', 'precious metal',
        'marketable share', 'marketable shares', 'cash and cash equivalent', 'inventory', 'clean'
    )
  AND LOWER(COALESCE(type, '')) IN (
        'building', 'business mortgage', 'machinery, plant & equipment (mpe)',
        'bullion, precious metals & valuable assets', 'share certificate',
        'security issued by government', 'casa account', 'term deposit', 'cash',
        'negotiable bill of payment', 'merchant (merchandise and inventory)',
        'clean (clean loan/unsecured)'
    );

UPDATE cims_collaterals
SET type = 'Guarantee',
    category = type
WHERE LOWER(COALESCE(category, '')) = 'guarantee'
  AND LOWER(COALESCE(type, '')) IN (
      'personal guarantee', 'foreign bank guarantee', 'export credit guarantee(ecg)', 'export lc'
  );

-- 3b. Normalize Plant and machinery casing from earlier CBS sync
UPDATE cims_collaterals
SET type = 'Plant and Machinery'
WHERE LOWER(COALESCE(type, '')) IN ('plant and machinery', 'plant & machinery')
  AND COALESCE(type, '') <> 'Plant and Machinery';

-- 3c. Fill missing/unspecified Collateral Type on deterministically-mapped CBS Collateral Categories
UPDATE cims_collaterals
SET type = 'Property'
WHERE LOWER(COALESCE(category, '')) IN ('building', 'business mortgage')
  AND (type IS NULL OR BTRIM(type) = '' OR LOWER(type) = 'empty / unspecified' OR LOWER(type) IN ('building', 'business mortgage'));

UPDATE cims_collaterals
SET type = 'Vehicle'
WHERE LOWER(COALESCE(category, '')) = 'vehicle'
  AND (type IS NULL OR BTRIM(type) = '' OR LOWER(type) = 'empty / unspecified');

UPDATE cims_collaterals
SET type = 'Plant and Machinery',
    category = 'Machinery, Plant & Equipment (MPE)'
WHERE (LOWER(COALESCE(type, '')) IN ('y', 'plant and machinery', 'plant & machinery') AND (category IS NULL OR BTRIM(category) = '' OR BTRIM(category) = '-'))
   OR (LOWER(COALESCE(category, '')) = 'machinery, plant & equipment (mpe)' AND (type IS NULL OR BTRIM(type) = '' OR LOWER(type) = 'empty / unspecified'));

UPDATE cims_collaterals
SET type = 'Precious Metal',
    category = 'Bullion, Precious Metals & Valuable Assets'
WHERE (LOWER(COALESCE(type, '')) IN ('l', 'precious metal') AND (category IS NULL OR BTRIM(category) = '' OR BTRIM(category) = '-'))
   OR (LOWER(COALESCE(category, '')) = 'bullion, precious metals & valuable assets' AND (type IS NULL OR BTRIM(type) = '' OR LOWER(type) = 'empty / unspecified'));

UPDATE cims_collaterals
SET type = 'Marketable Share'
WHERE LOWER(COALESCE(category, '')) IN ('share certificate', 'security issued by government')
  AND (type IS NULL OR BTRIM(type) = '' OR LOWER(type) = 'empty / unspecified');

UPDATE cims_collaterals
SET type = 'Guarantee'
WHERE LOWER(COALESCE(category, '')) IN ('guarantee', 'personal guarantee', 'foreign bank guarantee', 'export credit guarantee(ecg)', 'export lc')
  AND (type IS NULL OR BTRIM(type) = '' OR LOWER(type) = 'empty / unspecified');

UPDATE cims_collaterals
SET type = 'Cash and Cash Equivalent'
WHERE LOWER(COALESCE(category, '')) IN ('casa account', 'term deposit', 'cash', 'negotiable bill of payment')
  AND (type IS NULL OR BTRIM(type) = '' OR LOWER(type) = 'empty / unspecified');

UPDATE cims_collaterals
SET type = 'Inventory',
    category = 'Merchant (Merchandise and Inventory)'
WHERE (LOWER(COALESCE(category, '')) LIKE '%merchant%' OR LOWER(COALESCE(category, '')) LIKE '%merchandise%')
  AND (type IS NULL OR BTRIM(type) = '' OR LOWER(type) = 'empty / unspecified');

UPDATE cims_collaterals
SET type = 'Clean',
    category = 'Clean (Clean Loan/Unsecured)'
WHERE LOWER(COALESCE(category, '')) LIKE 'clean%'
  AND (type IS NULL OR BTRIM(type) = '' OR LOWER(type) = 'empty / unspecified');

-- 3d. Migrate deterministically-known non-CBS & seeded legacy collaterals (Immovable/Movable/etc.)
-- Leaves genuinely ambiguous / unmapped CBS_IMPORTED rows untouched so Data Quality highlights them
UPDATE cims_collaterals
SET type = 'Property',
    category = CASE
        WHEN LOWER(COALESCE(type, '')) LIKE '%business mortgage%' OR LOWER(COALESCE(category, '')) LIKE '%business mortgage%'
             OR LOWER(COALESCE(type, '')) LIKE '%furniture%' OR LOWER(COALESCE(type, '')) LIKE '%office mach%'
             THEN 'Business Mortgage'
        ELSE 'Building'
    END
WHERE (COALESCE(origin_type, '') <> 'CBS_IMPORTED' OR id LIKE 'cbs-col-%')
  AND (
      LOWER(COALESCE(category, '')) IN ('immovable properties', 'real estate', 'business mortgages')
      OR LOWER(COALESCE(type, '')) IN ('commercial property', 'commercial building', 'commercial buildings',
                                       'residential properties', 'industrial warehouses', 'buildings - commercial',
                                       'buildings - residential', 'buildings - mixed-use', 'building',
                                       'commercial/residential/mixed-use buildings', 'industrial/office machinery & furniture',
                                       'mixed-use building')
  );

UPDATE cims_collaterals
SET type = 'Vehicle',
    category = 'Vehicle'
WHERE (COALESCE(origin_type, '') <> 'CBS_IMPORTED' OR id LIKE 'cbs-col-%')
  AND (
      LOWER(COALESCE(category, '')) = 'vehicles'
      OR (LOWER(COALESCE(category, '')) = 'movable properties' AND (
          LOWER(COALESCE(type, '')) LIKE '%vehicle%' OR LOWER(COALESCE(type, '')) LIKE '%truck%'
          OR LOWER(COALESCE(type, '')) LIKE '%fleet%' OR LOWER(COALESCE(type, '')) LIKE '%auto%'
      ))
  );

UPDATE cims_collaterals
SET type = 'Plant and Machinery',
    category = 'Machinery, Plant & Equipment (MPE)'
WHERE (COALESCE(origin_type, '') <> 'CBS_IMPORTED' OR id LIKE 'cbs-col-%')
  AND LOWER(COALESCE(category, '')) = 'movable properties'
  AND (
      LOWER(COALESCE(type, '')) LIKE '%machin%' OR LOWER(COALESCE(type, '')) LIKE '%equipment%'
      OR LOWER(COALESCE(type, '')) LIKE '%tractor%' OR LOWER(COALESCE(type, '')) LIKE '%harvester%'
  );

UPDATE cims_collaterals
SET type = 'Marketable Share',
    category = CASE
        WHEN LOWER(COALESCE(type, '')) LIKE '%treasury%' OR LOWER(COALESCE(type, '')) LIKE '%government%'
             THEN 'Security Issued by Government'
        ELSE 'Share Certificate'
    END
WHERE (COALESCE(origin_type, '') <> 'CBS_IMPORTED' OR id LIKE 'cbs-col-%')
  AND LOWER(COALESCE(category, '')) = 'financial assets'
  AND (LOWER(COALESCE(type, '')) LIKE '%share%' OR LOWER(COALESCE(type, '')) LIKE '%treasury%' OR LOWER(COALESCE(type, '')) LIKE '%government%' OR LOWER(COALESCE(type, '')) LIKE '%bond%');

UPDATE cims_collaterals
SET type = 'Cash and Cash Equivalent',
    category = CASE
        WHEN LOWER(COALESCE(type, '')) LIKE '%casa%' THEN 'CASA Account'
        WHEN LOWER(COALESCE(type, '')) LIKE '%negotiable%' OR LOWER(COALESCE(type, '')) LIKE '%bill%' THEN 'Negotiable bill of Payment'
        WHEN LOWER(COALESCE(type, '')) LIKE '%term%' OR LOWER(COALESCE(type, '')) LIKE '%fixed%' OR LOWER(COALESCE(type, '')) LIKE '%blocked%' THEN 'Term Deposit'
        ELSE 'Cash'
    END
WHERE (COALESCE(origin_type, '') <> 'CBS_IMPORTED' OR id LIKE 'cbs-col-%')
  AND (
      LOWER(COALESCE(category, '')) IN ('cash', 'financial assets')
      AND NOT (LOWER(COALESCE(type, '')) LIKE '%share%' OR LOWER(COALESCE(type, '')) LIKE '%treasury%' OR LOWER(COALESCE(type, '')) LIKE '%government%')
  );

UPDATE cims_collaterals
SET type = 'Guarantee',
    category = CASE
        WHEN LOWER(COALESCE(type, '')) LIKE '%personal%' THEN 'Personal Guarantee'
        WHEN LOWER(COALESCE(type, '')) LIKE '%foreign%' THEN 'Foreign Bank Guarantee'
        WHEN LOWER(COALESCE(type, '')) LIKE '%ecg%' OR LOWER(COALESCE(type, '')) LIKE '%credit%' THEN 'Export Credit Guarantee(ECG)'
        WHEN LOWER(COALESCE(type, '')) LIKE '%export lc%' THEN 'Export LC'
        ELSE 'Guarantee'
    END
WHERE (COALESCE(origin_type, '') <> 'CBS_IMPORTED' OR id LIKE 'cbs-col-%')
  AND LOWER(COALESCE(category, '')) = 'guarantees';

UPDATE cims_collaterals
SET type = 'Inventory',
    category = 'Merchant (Merchandise and Inventory)'
WHERE (COALESCE(origin_type, '') <> 'CBS_IMPORTED' OR id LIKE 'cbs-col-%')
  AND LOWER(COALESCE(category, '')) = 'agricultural/other';

-- 3e. Flag any CBS_IMPORTED collaterals that are NOT mapped to an active matrix (Type, Category)
--     into CLASSIFICATION_REVIEW so Data Quality Workbench exposes them instead of hiding under Immovable/Movable
UPDATE cims_collaterals
SET data_quality_status = 'CLASSIFICATION_REVIEW'
WHERE origin_type = 'CBS_IMPORTED'
  AND (
      LOWER(COALESCE(category, '')) LIKE '%immovable%'
      OR LOWER(COALESCE(category, '')) LIKE '%movable%'
      OR LOWER(COALESCE(category, '')) IN ('building & cdt', 'financial assets', 'agricultural/other', 'business mortgages', 'guarantees', '')
      OR category IS NULL
      OR type IS NULL
      OR BTRIM(type) = ''
      OR LOWER(COALESCE(type, '')) = 'empty / unspecified'
  );

-- 4. Align cims_mandatory_document_rules (remove legacy Immovable/Movable references)
-- Note: In cims_mandatory_document_rules, collateral_category holds parent Collateral Type and collateral_type holds child Collateral Category.
UPDATE cims_mandatory_document_rules
SET collateral_category = 'Property',
    collateral_type = 'Building'
WHERE LOWER(COALESCE(collateral_category, '')) IN ('immovable properties', 'real estate');

UPDATE cims_mandatory_document_rules
SET collateral_category = CASE
        WHEN LOWER(COALESCE(document_type, '')) LIKE '%machin%' THEN 'Plant and Machinery'
        ELSE 'Vehicle'
    END,
    collateral_type = CASE
        WHEN LOWER(COALESCE(document_type, '')) LIKE '%machin%' THEN 'Machinery, Plant & Equipment (MPE)'
        ELSE 'Vehicle'
    END
WHERE LOWER(COALESCE(collateral_category, '')) IN ('movable properties', 'vehicles');

UPDATE cims_mandatory_document_rules
SET collateral_category = 'Property',
    collateral_type = 'Business Mortgage'
WHERE LOWER(COALESCE(collateral_category, '')) = 'business mortgages';

UPDATE cims_mandatory_document_rules
SET collateral_category = 'Marketable Share',
    collateral_type = 'All Categories'
WHERE LOWER(COALESCE(collateral_category, '')) = 'financial assets';

UPDATE cims_mandatory_document_rules
SET collateral_category = 'Guarantee',
    collateral_type = 'Guarantee'
WHERE LOWER(COALESCE(collateral_category, '')) = 'guarantees';

UPDATE cims_mandatory_document_rules
SET collateral_category = 'Inventory',
    collateral_type = 'Merchant (Merchandise and Inventory)'
WHERE LOWER(COALESCE(collateral_category, '')) = 'agricultural/other';

-- 5. Align cims_insurance_coverage_rules away from legacy Immovable/Movable names
UPDATE cims_insurance_coverage_rules
SET collateral_type = 'Property'
WHERE LOWER(COALESCE(collateral_type, '')) IN ('immovable properties', 'real estate')
  AND NOT EXISTS (
      SELECT 1 FROM cims_insurance_coverage_rules existing
      WHERE LOWER(existing.collateral_type) = 'property'
        AND LOWER(COALESCE(existing.business_segment, 'all')) = LOWER(COALESCE(cims_insurance_coverage_rules.business_segment, 'all'))
  );

UPDATE cims_insurance_coverage_rules
SET collateral_type = 'Vehicle'
WHERE LOWER(COALESCE(collateral_type, '')) IN ('movable properties', 'vehicles')
  AND NOT EXISTS (
      SELECT 1 FROM cims_insurance_coverage_rules existing
      WHERE LOWER(existing.collateral_type) = 'vehicle'
        AND LOWER(COALESCE(existing.business_segment, 'all')) = LOWER(COALESCE(cims_insurance_coverage_rules.business_segment, 'all'))
  );

UPDATE cims_insurance_coverage_rules
SET collateral_type = 'Business Mortgage'
WHERE LOWER(COALESCE(collateral_type, '')) = 'business mortgages'
  AND NOT EXISTS (
      SELECT 1 FROM cims_insurance_coverage_rules existing
      WHERE LOWER(existing.collateral_type) = 'business mortgage'
        AND LOWER(COALESCE(existing.business_segment, 'all')) = LOWER(COALESCE(cims_insurance_coverage_rules.business_segment, 'all'))
  );
