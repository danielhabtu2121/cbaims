-- ============================================================================
-- V58: Two-Tier Banking Classification (CONVENTIONAL vs IFB) & Branch Mode
-- - Adds banking_type (CONVENTIONAL | IFB) to customers, loans, collaterals, exceptions
-- - Adds banking_type (ALL | CONVENTIONAL | IFB) to users
-- - Adds target_banking_type to notifications
-- - Adds banking_mode (IFB_DEDICATED | CONVENTIONAL | HYBRID) to branches
-- - Auto-classifies IFB dedicated branches and backfills legacy IFB records
-- ============================================================================

ALTER TABLE cims_customers ADD COLUMN IF NOT EXISTS banking_type VARCHAR(30) DEFAULT 'CONVENTIONAL';
ALTER TABLE cims_loan_accounts ADD COLUMN IF NOT EXISTS banking_type VARCHAR(30) DEFAULT 'CONVENTIONAL';
ALTER TABLE cims_collaterals ADD COLUMN IF NOT EXISTS banking_type VARCHAR(30) DEFAULT 'CONVENTIONAL';
ALTER TABLE cims_exceptions ADD COLUMN IF NOT EXISTS banking_type VARCHAR(30) DEFAULT 'CONVENTIONAL';
ALTER TABLE cims_users ADD COLUMN IF NOT EXISTS banking_type VARCHAR(30) DEFAULT 'ALL';
ALTER TABLE cims_notifications ADD COLUMN IF NOT EXISTS target_banking_type VARCHAR(30);
ALTER TABLE cims_branches ADD COLUMN IF NOT EXISTS banking_mode VARCHAR(30) DEFAULT 'HYBRID';

-- Auto-identify dedicated IFB branches by name/code/CBS branch code pattern
UPDATE cims_branches
SET banking_mode = 'IFB_DEDICATED'
WHERE UPPER(COALESCE(name, '')) LIKE '%IFB%'
   OR UPPER(COALESCE(code, '')) LIKE 'CBS-I%'
   OR UPPER(COALESCE(cbs_branch_code, '')) LIKE 'I%';

-- Backfill legacy IFB records into banking_type = 'IFB' and default sub-segment
UPDATE cims_customers
SET banking_type = 'IFB',
    segment = 'Corporate Banking'
WHERE UPPER(COALESCE(segment, '')) LIKE '%IFB%'
   OR UPPER(COALESCE(segment, '')) LIKE '%INTEREST-FREE%'
   OR UPPER(COALESCE(segment, '')) LIKE '%INTEREST FREE%';

UPDATE cims_loan_accounts
SET banking_type = 'IFB',
    segment = 'Corporate Banking'
WHERE UPPER(COALESCE(segment, '')) LIKE '%IFB%'
   OR UPPER(COALESCE(segment, '')) LIKE '%INTEREST-FREE%'
   OR UPPER(COALESCE(segment, '')) LIKE '%INTEREST FREE%';

UPDATE cims_collaterals
SET banking_type = 'IFB',
    owning_segment = 'Corporate Banking'
WHERE UPPER(COALESCE(owning_segment, '')) LIKE '%IFB%'
   OR UPPER(COALESCE(owning_segment, '')) LIKE '%INTEREST-FREE%'
   OR UPPER(COALESCE(owning_segment, '')) LIKE '%INTEREST FREE%';

-- Update IFB HODEPT users to banking_type = 'IFB' if previously assigned to IFB segment
UPDATE cims_users
SET banking_type = 'IFB',
    segment = 'Corporate Banking',
    segment_ids = 'Corporate Banking,MSME Banking,Retail Banking'
WHERE UPPER(COALESCE(segment, '')) LIKE '%IFB%'
   OR UPPER(COALESCE(segment, '')) LIKE '%INTEREST-FREE%';

-- Deactivate flat IFB entry in cims_business_segments so canonical segments are the 3 sub-segments
UPDATE cims_business_segments
SET active = false
WHERE UPPER(name) LIKE '%IFB%' OR UPPER(name) LIKE '%INTEREST-FREE%';

-- Composite indexes for banking_type + segment + branch queries
CREATE INDEX IF NOT EXISTS idx_cims_customers_banking_segment ON cims_customers (banking_type, segment, branch);
CREATE INDEX IF NOT EXISTS idx_cims_loans_banking_segment ON cims_loan_accounts (banking_type, segment, branch);
CREATE INDEX IF NOT EXISTS idx_cims_collaterals_banking_segment_branch ON cims_collaterals (banking_type, owning_segment, branch);
