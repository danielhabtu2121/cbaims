-- V90: Targeted functional and composite indexes for scoped /api/state queries (findScopedSliceRaw)
-- Eliminates full table scans and slow correlated EXISTS/NOT EXISTS checks on 100k+ row tables.

CREATE INDEX IF NOT EXISTS idx_cims_loans_branch_upper_trim
    ON cims_loan_accounts (UPPER(TRIM(branch)));

CREATE INDEX IF NOT EXISTS idx_cims_loans_pc_upper_trim
    ON cims_loan_accounts (UPPER(TRIM(processing_center)));

CREATE INDEX IF NOT EXISTS idx_cims_loans_segment_upper
    ON cims_loan_accounts (UPPER(segment));

CREATE INDEX IF NOT EXISTS idx_cims_loans_banking_type_upper
    ON cims_loan_accounts (UPPER(COALESCE(banking_type, 'CONVENTIONAL')));

CREATE INDEX IF NOT EXISTS idx_cims_collaterals_branch_upper_trim
    ON cims_collaterals (UPPER(TRIM(branch)));

CREATE INDEX IF NOT EXISTS idx_cims_collaterals_pc_upper_trim
    ON cims_collaterals (UPPER(TRIM(processing_center)));

CREATE INDEX IF NOT EXISTS idx_cims_collaterals_segment_upper
    ON cims_collaterals (UPPER(owning_segment));

CREATE INDEX IF NOT EXISTS idx_cims_collaterals_banking_type_upper
    ON cims_collaterals (UPPER(COALESCE(banking_type, 'CONVENTIONAL')));

CREATE INDEX IF NOT EXISTS idx_cims_collaterals_origin_upper
    ON cims_collaterals (UPPER(origin_type));

CREATE INDEX IF NOT EXISTS idx_cims_customers_branch_upper_trim
    ON cims_customers (UPPER(TRIM(branch)));

CREATE INDEX IF NOT EXISTS idx_cims_customers_segment_upper
    ON cims_customers (UPPER(segment));

CREATE INDEX IF NOT EXISTS idx_cims_customers_banking_type_upper
    ON cims_customers (UPPER(COALESCE(banking_type, 'CONVENTIONAL')));

CREATE INDEX IF NOT EXISTS idx_cims_links_col_id_status
    ON cims_loan_collateral_links (collateral_id, status);

CREATE INDEX IF NOT EXISTS idx_cims_links_loan_acc_status
    ON cims_loan_collateral_links (loan_account_id, status);

CREATE INDEX IF NOT EXISTS idx_cims_links_fac_id_status
    ON cims_loan_collateral_links (facility_id, status);
