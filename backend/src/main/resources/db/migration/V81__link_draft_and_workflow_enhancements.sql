-- ============================================================================
-- V81: Forward-only idempotent link draft payload and workflow lookup index
-- ============================================================================
-- Safe for both fresh installations (after V79/V80) and existing UAT
-- installations regardless of whether either object already exists.

ALTER TABLE cims_loan_collateral_links
    ADD COLUMN IF NOT EXISTS draft_payload_json TEXT;

CREATE INDEX IF NOT EXISTS idx_cims_links_status_maker
    ON cims_loan_collateral_links (status, maker_id);
