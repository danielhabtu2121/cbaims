-- ============================================================================
-- V86: Processing Center / Head Office Corporate Sector & IFB Facility Support
--      (Strictly additive & nullable; zero impact on existing records/users)
-- ============================================================================

ALTER TABLE cims_users ADD COLUMN IF NOT EXISTS processing_center VARCHAR(64);
ALTER TABLE cims_loan_accounts ADD COLUMN IF NOT EXISTS processing_center VARCHAR(64);
ALTER TABLE cims_collaterals ADD COLUMN IF NOT EXISTS processing_center VARCHAR(64);
ALTER TABLE cims_insurance_policies ADD COLUMN IF NOT EXISTS processing_center VARCHAR(64);

CREATE INDEX IF NOT EXISTS idx_loan_accounts_processing_center ON cims_loan_accounts (processing_center);
CREATE INDEX IF NOT EXISTS idx_collaterals_processing_center ON cims_collaterals (processing_center);
CREATE INDEX IF NOT EXISTS idx_policies_processing_center ON cims_insurance_policies (processing_center);
CREATE INDEX IF NOT EXISTS idx_users_processing_center ON cims_users (processing_center);
