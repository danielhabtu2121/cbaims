-- ============================================================================
-- V80: Add indexes for customer/collateral loan joins and widen utilization_percentage
-- ============================================================================

CREATE INDEX IF NOT EXISTS idx_cims_customers_cif ON cims_customers (cif);
CREATE INDEX IF NOT EXISTS idx_cims_collaterals_code ON cims_collaterals (code);
CREATE INDEX IF NOT EXISTS idx_cims_collaterals_customer_id ON cims_collaterals (customer_id);
CREATE INDEX IF NOT EXISTS idx_cims_links_facility_id ON cims_loan_collateral_links (facility_id);

-- Prevent numeric(5,2) overflow when CBS collateral utilization exceeds 999.99%
ALTER TABLE cims_collaterals ALTER COLUMN utilization_percentage TYPE NUMERIC(12, 2);
