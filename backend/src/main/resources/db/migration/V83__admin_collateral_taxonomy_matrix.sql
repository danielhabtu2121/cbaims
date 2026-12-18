-- ============================================================================
-- V83: Admin-Configurable Collateral Taxonomy Matrix, CBS Classification Codes,
--      Isolated Asset Field Profiles, and Precious Metal Fields
-- ============================================================================

-- 1. Extend cims_collateral_taxonomies schema safely
ALTER TABLE cims_collateral_taxonomies
    ALTER COLUMN category TYPE VARCHAR(150),
    ALTER COLUMN sub_category TYPE VARCHAR(200),
    ALTER COLUMN mandatory_coverage_type TYPE TEXT;

ALTER TABLE cims_collateral_taxonomies
    ADD COLUMN IF NOT EXISTS cbs_type_code VARCHAR(20),
    ADD COLUMN IF NOT EXISTS cbs_category_code VARCHAR(20),
    ADD COLUMN IF NOT EXISTS field_profile VARCHAR(50) DEFAULT 'GENERAL',
    ADD COLUMN IF NOT EXISTS default_haircut DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS insurance_policy_mode VARCHAR(40) DEFAULT 'MANDATORY',
    ADD COLUMN IF NOT EXISTS notes TEXT,
    ADD COLUMN IF NOT EXISTS updated_at VARCHAR(50);

-- 2. Add dedicated nullable Precious Metal / Bullion metadata columns on cims_collaterals
ALTER TABLE cims_collaterals
    ADD COLUMN IF NOT EXISTS precious_metal_type VARCHAR(120),
    ADD COLUMN IF NOT EXISTS metal_purity VARCHAR(60),
    ADD COLUMN IF NOT EXISTS metal_weight_grams DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS custody_vault_ref VARCHAR(150),
    ADD COLUMN IF NOT EXISTS approved_valuator_name VARCHAR(200);

-- 3. Backfill field profiles & CBS mapping codes on existing legacy taxonomy rows
UPDATE cims_collateral_taxonomies
SET field_profile = 'BUILDING', cbs_type_code = COALESCE(cbs_type_code, 'P'), cbs_category_code = COALESCE(cbs_category_code, '1001'),
    insurance_policy_mode = CASE WHEN COALESCE(insurance_mandatory, true) THEN 'MANDATORY' ELSE 'OPTIONAL' END
WHERE id IN ('tax-1', 'tax-1b', 'tax-1c', 'tax-1d', 'tax-bldg-comm', 'tax-bldg-res', 'tax-bldg-mix');

UPDATE cims_collateral_taxonomies
SET field_profile = 'LAND', insurance_policy_mode = 'OPTIONAL'
WHERE id = 'tax-land';

UPDATE cims_collateral_taxonomies
SET field_profile = 'FARM_PRODUCT', insurance_policy_mode = CASE WHEN COALESCE(insurance_mandatory, true) THEN 'MANDATORY' ELSE 'OPTIONAL' END
WHERE id IN ('tax-coffee', 'tax-farm', 'tax-5');

UPDATE cims_collateral_taxonomies
SET field_profile = 'VEHICLE', cbs_type_code = COALESCE(cbs_type_code, 'V'), cbs_category_code = COALESCE(cbs_category_code, '1002'),
    insurance_policy_mode = CASE WHEN COALESCE(insurance_mandatory, true) THEN 'MANDATORY' ELSE 'OPTIONAL' END
WHERE id IN ('tax-2', 'tax-2b', 'tax-veh');

UPDATE cims_collateral_taxonomies
SET field_profile = 'MACHINERY', cbs_type_code = COALESCE(cbs_type_code, 'Y'),
    insurance_policy_mode = CASE WHEN COALESCE(insurance_mandatory, true) THEN 'MANDATORY' ELSE 'OPTIONAL' END
WHERE id = 'tax-const-mach';

UPDATE cims_collateral_taxonomies
SET field_profile = 'BUSINESS_MORTGAGE', cbs_type_code = COALESCE(cbs_type_code, 'P'), cbs_category_code = COALESCE(cbs_category_code, '1007'),
    insurance_policy_mode = CASE WHEN COALESCE(insurance_mandatory, true) THEN 'MANDATORY' ELSE 'OPTIONAL' END
WHERE id IN ('tax-3', 'tax-ind-mach', 'tax-off-mach', 'tax-furn');

UPDATE cims_collateral_taxonomies
SET field_profile = 'MARKETABLE_SHARE', cbs_type_code = COALESCE(cbs_type_code, 'M'), cbs_category_code = COALESCE(cbs_category_code, '1004'),
    insurance_policy_mode = 'OPTIONAL'
WHERE id IN ('tax-shares-bank', 'tax-shares-ins');

UPDATE cims_collateral_taxonomies
SET field_profile = 'CASH_EQUIVALENT', insurance_policy_mode = 'OPTIONAL'
WHERE id IN ('tax-4', 'tax-bills', 'tax-cash-blocked', 'tax-cash-tbills');

UPDATE cims_collateral_taxonomies
SET field_profile = 'LIVESTOCK', insurance_policy_mode = CASE WHEN COALESCE(insurance_mandatory, true) THEN 'MANDATORY' ELSE 'OPTIONAL' END
WHERE id = 'tax-live';

UPDATE cims_collateral_taxonomies
SET field_profile = 'WAREHOUSE_RECEIPT', insurance_policy_mode = CASE WHEN COALESCE(insurance_mandatory, true) THEN 'MANDATORY' ELSE 'OPTIONAL' END
WHERE id = 'tax-whr';

UPDATE cims_collateral_taxonomies
SET field_profile = 'INTELLECTUAL_PROPERTY', insurance_policy_mode = 'OPTIONAL'
WHERE id = 'tax-ip';

UPDATE cims_collateral_taxonomies
SET field_profile = 'GUARANTEE', cbs_type_code = COALESCE(cbs_type_code, 'G'), cbs_category_code = COALESCE(cbs_category_code, '1006'),
    insurance_policy_mode = 'OPTIONAL'
WHERE id IN ('tax-6', 'tax-guar-pers');

-- 4. Upsert the Authoritative 18 Collateral Classification Matrix entries (Admin-editable system-wide)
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
    ('tax-mat-y-mpe', 'Plant and Machinery', 'Machinery, Plant & Equipment (MPE)', 'Y', NULL, 'MACHINERY',
     TRUE, 'All-risk comprehensive insurance covering the plant/machinery and equipment including theft and burglary coverage', 'MANDATORY', NULL, TRUE),
    ('tax-mat-l-metal', 'Precious Metal', 'Bullion, Precious Metals & Valuable Assets', 'L', NULL, 'PRECIOUS_METAL',
     TRUE, 'All-risk insurance against theft, loss and damage including burglary coverage, while in Bank custody or in transit. Valuation by approved valuator required.', 'BEST_PRACTICE',
     'Recommended Collateral Type | Not stated in the Procedure (Best practice Yes)', TRUE),
    ('tax-mat-2', 'Cash and Cash Equivalent', 'CASA Account', NULL, '2', 'CASH_EQUIVALENT',
     FALSE, 'N/A', 'OPTIONAL', 'Recommended Collateral Type: Cash and Cash Equivalent', TRUE),
    ('tax-mat-5', 'Cash and Cash Equivalent', 'Term Deposit', NULL, '5', 'CASH_EQUIVALENT',
     FALSE, 'N/A', 'OPTIONAL', 'Recommended Collateral Type: Cash and Cash Equivalent', TRUE),
    ('tax-mat-1003', 'Cash and Cash Equivalent', 'Cash', NULL, '1003', 'CASH_EQUIVALENT',
     FALSE, 'N/A', 'OPTIONAL', 'Recommended Collateral Type: Cash and Cash Equivalent', TRUE),
    ('tax-mat-1005', 'Inventory', 'Merchant (Merchandise and Inventory)', NULL, '1005', 'INVENTORY',
     TRUE, 'Fire, lightning, burglary and spontaneous combustion insurance', 'MANDATORY',
     'Recommended Collateral Type: Inventory', TRUE),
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
    active = EXCLUDED.active;
