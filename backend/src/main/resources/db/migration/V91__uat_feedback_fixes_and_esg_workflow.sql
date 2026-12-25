-- ============================================================================
-- V91: CBAIMS UAT Feedback Fixes & Optional ESG Risk Review Workflow
-- ============================================================================

-- 1. Optional ESG Risk Review tracking on workflow tasks & core entities (#4)
ALTER TABLE cims_workflow_tasks
    ADD COLUMN IF NOT EXISTS requires_esg_review BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS esg_review_status VARCHAR(40),
    ADD COLUMN IF NOT EXISTS esg_reviewed_by VARCHAR(100),
    ADD COLUMN IF NOT EXISTS esg_reviewed_at VARCHAR(50),
    ADD COLUMN IF NOT EXISTS esg_review_comments TEXT,
    ADD COLUMN IF NOT EXISTS preserved_checker_role VARCHAR(500),
    ADD COLUMN IF NOT EXISTS preserved_checker_user_id VARCHAR(100),
    ADD COLUMN IF NOT EXISTS preserved_checker_name VARCHAR(255),
    ADD COLUMN IF NOT EXISTS preserved_stage_order INTEGER,
    ADD COLUMN IF NOT EXISTS preserved_total_stages INTEGER,
    ADD COLUMN IF NOT EXISTS preserved_stage_name VARCHAR(255);

CREATE INDEX IF NOT EXISTS idx_cims_wf_tasks_esg
    ON cims_workflow_tasks (requires_esg_review, esg_review_status);

ALTER TABLE cims_collaterals
    ADD COLUMN IF NOT EXISTS requires_esg_review BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE cims_insurance_policies
    ADD COLUMN IF NOT EXISTS requires_esg_review BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE cims_loan_collateral_links
    ADD COLUMN IF NOT EXISTS requires_esg_review BOOLEAN NOT NULL DEFAULT FALSE;

-- 2. Seed default Admin-configurable Insurance Policy document rules (#1)
-- Only seeded if no Insurance Policy document rule exists yet, preserving any Admin edits/deletions.
INSERT INTO cims_mandatory_document_rules (
    id, collateral_category, collateral_type, segment, document_type,
    ownership_condition, applicability_condition, mandatory, exception_allowed, active
)
SELECT
    'doc-ins-schedule',
    'Insurance Policy',
    'All',
    'All Segments',
    'Insurance Policy Schedule',
    'Any',
    'Standard',
    TRUE,
    TRUE,
    TRUE
WHERE NOT EXISTS (
    SELECT 1 FROM cims_mandatory_document_rules
    WHERE LOWER(TRIM(collateral_category)) IN ('insurance policy', 'insurance')
      AND LOWER(TRIM(document_type)) = 'insurance policy schedule'
);

INSERT INTO cims_mandatory_document_rules (
    id, collateral_category, collateral_type, segment, document_type,
    ownership_condition, applicability_condition, mandatory, exception_allowed, active
)
SELECT
    'doc-ins-receipt',
    'Insurance Policy',
    'All',
    'All Segments',
    'Premium Payment Receipt',
    'Any',
    'Standard',
    FALSE,
    TRUE,
    TRUE
WHERE NOT EXISTS (
    SELECT 1 FROM cims_mandatory_document_rules
    WHERE LOWER(TRIM(collateral_category)) IN ('insurance policy', 'insurance')
      AND LOWER(TRIM(document_type)) = 'premium payment receipt'
);

-- 3. Replace global UNIQUE constraint on cims_insurance_policies.policy_number (#18)
-- Allows a policy renewal to reuse the expiring/renewed policy number or specify a new one,
-- while guaranteeing no two live active coverage records share the same policy number.
DO $$
DECLARE
    con_rec RECORD;
    idx_rec RECORD;
BEGIN
    FOR con_rec IN
        SELECT c.conname
        FROM pg_constraint c
        JOIN pg_class t ON t.oid = c.conrelid
        JOIN pg_attribute a ON a.attrelid = t.oid AND a.attnum = ANY(c.conkey)
        WHERE t.relname = 'cims_insurance_policies'
          AND c.contype = 'u'
          AND array_length(c.conkey, 1) = 1
          AND a.attname = 'policy_number'
    LOOP
        EXECUTE format('ALTER TABLE cims_insurance_policies DROP CONSTRAINT IF EXISTS %I', con_rec.conname);
    END LOOP;

    FOR idx_rec IN
        SELECT idx.relname AS index_name
        FROM pg_index i
        JOIN pg_class t ON t.oid = i.indrelid
        JOIN pg_class idx ON idx.oid = i.indexrelid
        JOIN pg_attribute a ON a.attrelid = t.oid AND a.attnum = ANY(i.indkey)
        WHERE t.relname = 'cims_insurance_policies'
          AND i.indisunique = TRUE
          AND NOT i.indisprimary
          AND array_length(i.indkey, 1) = 1
          AND a.attname = 'policy_number'
          AND NOT EXISTS (
              SELECT 1 FROM pg_constraint pc WHERE pc.conindid = idx.oid
          )
    LOOP
        EXECUTE format('DROP INDEX IF EXISTS %I', idx_rec.index_name);
    END LOOP;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS ux_cims_policies_active_policy_number
    ON cims_insurance_policies (LOWER(TRIM(policy_number)))
    WHERE LOWER(TRIM(COALESCE(status, ''))) IN ('active', 'approved', 'expiring soon', 'expiring');

-- 4. Performance index for single-collateral release request lookup (#6D)
CREATE INDEX IF NOT EXISTS idx_cims_release_req_collateral_status
    ON cims_collateral_release_requests (collateral_id, status);
