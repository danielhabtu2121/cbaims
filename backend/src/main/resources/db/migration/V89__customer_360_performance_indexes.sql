-- V89: Targeted functional indexes for Customer 360 lookup queries.
-- Safe/idempotent for existing environments; matches UPPER(TRIM(...)) predicates in Customer360Service repositories.

CREATE INDEX IF NOT EXISTS idx_cims_loans_cust_id_upper
    ON cims_loan_accounts (UPPER(TRIM(customer_id)));

CREATE INDEX IF NOT EXISTS idx_cims_collaterals_cust_id_upper
    ON cims_collaterals (UPPER(TRIM(customer_id)));

CREATE INDEX IF NOT EXISTS idx_cims_col_owners_id_num_upper
    ON cims_collateral_owners (UPPER(TRIM(id_number)));

CREATE INDEX IF NOT EXISTS idx_cims_policies_cust_id_upper
    ON cims_insurance_policies (UPPER(TRIM(customer_id)));

CREATE INDEX IF NOT EXISTS idx_cims_policies_col_id_upper
    ON cims_insurance_policies (UPPER(TRIM(collateral_id)));

CREATE INDEX IF NOT EXISTS idx_cims_docs_col_id_upper
    ON cims_ownership_documents (UPPER(TRIM(collateral_id)));

CREATE INDEX IF NOT EXISTS idx_cims_docs_entity_id_upper
    ON cims_ownership_documents (UPPER(TRIM(entity_id)));

CREATE INDEX IF NOT EXISTS idx_cims_wf_tasks_status_entity_upper
    ON cims_workflow_tasks (UPPER(TRIM(status)), UPPER(TRIM(entity_id)));

CREATE INDEX IF NOT EXISTS idx_cims_exceptions_cust_id_upper
    ON cims_exceptions (UPPER(TRIM(customer_id)));

CREATE INDEX IF NOT EXISTS idx_cims_exceptions_entity_id_upper
    ON cims_exceptions (UPPER(TRIM(entity_id)));

CREATE INDEX IF NOT EXISTS idx_cims_exceptions_col_id_upper
    ON cims_exceptions (UPPER(TRIM(collateral_id)));

CREATE INDEX IF NOT EXISTS idx_cims_audit_logs_entity_ts_upper
    ON cims_audit_logs (UPPER(TRIM(entity_id)), timestamp DESC);
