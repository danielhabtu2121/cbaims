-- ============================================================================
-- V82: Comprehensive UAT Feedback Fixes (Additive & Idempotent)
-- ============================================================================
-- 1. LHC Number column on cims_collaterals
ALTER TABLE cims_collaterals
    ADD COLUMN IF NOT EXISTS lhc_number VARCHAR(120);

-- 2. Widen workflow stage and task role columns for multi-role stage support
ALTER TABLE cims_approval_workflow_stages
    ALTER COLUMN approver_role TYPE VARCHAR(500);

ALTER TABLE cims_workflow_tasks
    ALTER COLUMN candidate_role TYPE VARCHAR(500);

ALTER TABLE cims_approval_hierarchy_configs
    ALTER COLUMN level1_role TYPE VARCHAR(500),
    ALTER COLUMN level2_role TYPE VARCHAR(500);

ALTER TABLE cims_exceptions
    ALTER COLUMN assigned_to_role TYPE VARCHAR(500);

-- 3. Server-enforced 60-second inactivity session timeout support
ALTER TABLE cims_user_sessions
    ADD COLUMN IF NOT EXISTS idle_timeout_seconds INTEGER DEFAULT 60;
