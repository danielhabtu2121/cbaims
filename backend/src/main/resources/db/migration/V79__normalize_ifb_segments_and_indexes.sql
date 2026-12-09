-- ============================================================================
-- V79: Normalize legacy IFB segment assignments, rules, exceptions, and indexes
-- - IFB is a banking_type (CONVENTIONAL | IFB), not a 4th business segment.
-- - Legacy users/rules referencing IFB as a segment are normalized to the 3
--   canonical segments (Corporate Banking, MSME Banking, Retail Banking) with
--   banking_type = 'IFB' (or 'All Segments' for rules).
-- ============================================================================

-- 1. Promote legacy IFB-segment users to banking_type = 'IFB' and canonical segments
UPDATE cims_users
SET banking_type = 'IFB'
WHERE COALESCE(UPPER(banking_type), 'ALL') IN ('ALL', '')
  AND (
    UPPER(COALESCE(segment, '')) LIKE '%IFB%'
    OR UPPER(COALESCE(segment, '')) LIKE '%INTEREST-FREE%'
    OR UPPER(COALESCE(segment, '')) LIKE '%INTEREST FREE%'
    OR UPPER(COALESCE(segment_ids, '')) LIKE '%IFB%'
    OR UPPER(COALESCE(segment_ids, '')) LIKE '%INTEREST-FREE%'
    OR UPPER(COALESCE(segment_ids, '')) LIKE '%INTEREST FREE%'
  );

UPDATE cims_users
SET segment = 'Corporate Banking',
    segment_ids = 'Corporate Banking,MSME Banking,Retail Banking'
WHERE UPPER(COALESCE(segment, '')) LIKE '%IFB%'
   OR UPPER(COALESCE(segment, '')) LIKE '%INTEREST-FREE%'
   OR UPPER(COALESCE(segment, '')) LIKE '%INTEREST FREE%';

-- 2. Normalize Approval Hierarchy & Mandatory Document rules targeting IFB as a segment
UPDATE cims_approval_hierarchy_configs
SET segment_scope = 'ALL'
WHERE UPPER(COALESCE(segment_scope, '')) LIKE '%IFB%'
   OR UPPER(COALESCE(segment_scope, '')) LIKE '%INTEREST-FREE%'
   OR UPPER(COALESCE(segment_scope, '')) LIKE '%INTEREST FREE%';

UPDATE cims_mandatory_document_rules
SET segment = 'All Segments'
WHERE UPPER(COALESCE(segment, '')) LIKE '%IFB%'
   OR UPPER(COALESCE(segment, '')) LIKE '%INTEREST-FREE%'
   OR UPPER(COALESCE(segment, '')) LIKE '%INTEREST FREE%';

-- 3. Backfill banking_type = 'IFB' on exceptions belonging to IFB customers or collaterals
UPDATE cims_exceptions
SET banking_type = 'IFB'
WHERE COALESCE(UPPER(banking_type), 'CONVENTIONAL') <> 'IFB'
  AND (
    customer_id IN (SELECT id FROM cims_customers WHERE UPPER(COALESCE(banking_type, '')) = 'IFB')
    OR customer_id IN (SELECT cif FROM cims_customers WHERE UPPER(COALESCE(banking_type, '')) = 'IFB' AND cif IS NOT NULL)
    OR customer_id IN (SELECT customer_id FROM cims_loan_accounts WHERE UPPER(COALESCE(banking_type, '')) = 'IFB' AND customer_id IS NOT NULL)
    OR collateral_id IN (SELECT id FROM cims_collaterals WHERE UPPER(COALESCE(banking_type, '')) = 'IFB')
    OR collateral_id IN (SELECT code FROM cims_collaterals WHERE UPPER(COALESCE(banking_type, '')) = 'IFB' AND code IS NOT NULL)
  );

-- 4. Indexes for loan-driven customer and collateral scope queries
CREATE INDEX IF NOT EXISTS idx_cims_loans_customer_id ON cims_loan_accounts (customer_id);
CREATE INDEX IF NOT EXISTS idx_cims_loans_branch ON cims_loan_accounts (branch);
CREATE INDEX IF NOT EXISTS idx_cims_links_collateral_id ON cims_loan_collateral_links (collateral_id);
CREATE INDEX IF NOT EXISTS idx_cims_links_loan_account_id ON cims_loan_collateral_links (loan_account_id);
