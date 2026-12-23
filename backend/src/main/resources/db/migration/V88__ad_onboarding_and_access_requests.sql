-- V88: Active Directory Identity Linking, Onboarding Sessions, Organizational Authorities, and Self-Service Access Requests
-- Additive, backward-compatible migration preserving all existing local users, roles, permissions, and maker-checker workflows.

-- 1. Extend cims_users with AD identity columns and allow NULL password for AD-authenticated accounts
ALTER TABLE cims_users ADD COLUMN IF NOT EXISTS ad_object_guid VARCHAR(64);
ALTER TABLE cims_users ADD COLUMN IF NOT EXISTS employee_id VARCHAR(64);
ALTER TABLE cims_users ADD COLUMN IF NOT EXISTS ad_username VARCHAR(128);
ALTER TABLE cims_users ADD COLUMN IF NOT EXISTS auth_source VARCHAR(24) NOT NULL DEFAULT 'LOCAL';
ALTER TABLE cims_users ADD COLUMN IF NOT EXISTS last_ad_sync_at TIMESTAMP;
ALTER TABLE cims_users ADD COLUMN IF NOT EXISTS provisioned_from_request_id VARCHAR(64);
ALTER TABLE cims_users ALTER COLUMN password DROP NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uq_cims_users_ad_object_guid
    ON cims_users (ad_object_guid) WHERE ad_object_guid IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uq_cims_users_employee_id
    ON cims_users (employee_id) WHERE employee_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uq_cims_users_ad_username
    ON cims_users (LOWER(ad_username)) WHERE ad_username IS NOT NULL;

-- 2. Normalize cims_organizational_units with processing_center_code and default_banking_type
ALTER TABLE cims_organizational_units ADD COLUMN IF NOT EXISTS processing_center_code VARCHAR(64);
ALTER TABLE cims_organizational_units ADD COLUMN IF NOT EXISTS default_banking_type VARCHAR(30) DEFAULT 'ALL';

UPDATE cims_organizational_units
   SET processing_center_code = 'DMTS', default_banking_type = 'CONVENTIONAL'
 WHERE id = 'org-corp-trade';
UPDATE cims_organizational_units
   SET processing_center_code = 'MFG_AGR', default_banking_type = 'CONVENTIONAL'
 WHERE id = 'org-corp-agrimfg';
UPDATE cims_organizational_units
   SET processing_center_code = 'INTL_TRADE', default_banking_type = 'CONVENTIONAL'
 WHERE id = 'org-corp-impexp';
UPDATE cims_organizational_units
   SET processing_center_code = 'INSTITUTIONAL', default_banking_type = 'CONVENTIONAL'
 WHERE id = 'org-corp-inst';
UPDATE cims_organizational_units
   SET processing_center_code = 'CORPORATE_CENTER', default_banking_type = 'CONVENTIONAL'
 WHERE id = 'org-corp-center';

INSERT INTO cims_organizational_units (
    id, code, name, unit_type, parent_id, sort_order, is_active, processing_center_code, default_banking_type
) VALUES (
    'org-ifb-corp', 'IFB-CORP', 'IFB Corporate Banking', 'OPERATING_UNIT', 'org-ho', 15, true, 'IFB_CORPORATE', 'IFB'
)
ON CONFLICT (id) DO UPDATE SET
    code = EXCLUDED.code,
    name = EXCLUDED.name,
    unit_type = EXCLUDED.unit_type,
    parent_id = EXCLUDED.parent_id,
    is_active = true,
    processing_center_code = EXCLUDED.processing_center_code,
    default_banking_type = EXCLUDED.default_banking_type;

CREATE UNIQUE INDEX IF NOT EXISTS uq_org_units_processing_center_code
    ON cims_organizational_units (processing_center_code) WHERE processing_center_code IS NOT NULL;

-- 3. Extend cims_user_org_assignments with processing_center and banking_type
ALTER TABLE cims_user_org_assignments ADD COLUMN IF NOT EXISTS processing_center VARCHAR(64);
ALTER TABLE cims_user_org_assignments ADD COLUMN IF NOT EXISTS banking_type VARCHAR(30) DEFAULT 'ALL';

-- 4. Explicit organizational approval-authority mappings (independent of AD manager attribute)
CREATE TABLE IF NOT EXISTS cims_org_unit_authorities (
    id VARCHAR(64) PRIMARY KEY,
    target_type VARCHAR(20) NOT NULL, -- BRANCH, ORG_UNIT
    target_id VARCHAR(64) NOT NULL,
    authority_role VARCHAR(40) NOT NULL, -- BRANCH_MANAGER, CORPORATE_CENTER_MANAGER, DISTRICT_DIRECTOR, SECTOR_DIRECTOR, CORPORATE_CENTER_DIRECTOR, IFB_CORPORATE_DIRECTOR, HO_AUTHORITY
    user_id VARCHAR(64) NOT NULL REFERENCES cims_users(id) ON DELETE CASCADE,
    is_primary BOOLEAN NOT NULL DEFAULT TRUE,
    effective_from DATE,
    effective_to DATE,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    assigned_by VARCHAR(64),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_org_unit_auth_lookup
    ON cims_org_unit_authorities (target_type, target_id, authority_role, active);
CREATE INDEX IF NOT EXISTS idx_org_unit_auth_user
    ON cims_org_unit_authorities (user_id, active);

-- 5. Isolated onboarding sessions for authenticated AD employees without an approved CBAIMS account
CREATE TABLE IF NOT EXISTS cims_onboarding_sessions (
    id VARCHAR(64) PRIMARY KEY,
    ad_object_guid VARCHAR(64) NOT NULL,
    employee_id VARCHAR(64),
    ad_username VARCHAR(128) NOT NULL,
    full_name VARCHAR(255) NOT NULL,
    email VARCHAR(255),
    phone VARCHAR(50),
    ad_raw_department VARCHAR(255),
    ad_raw_title VARCHAR(255),
    client_ip VARCHAR(64),
    user_agent VARCHAR(255),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP NOT NULL,
    revoked BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE INDEX IF NOT EXISTS idx_onb_sess_guid ON cims_onboarding_sessions (ad_object_guid, revoked);

-- 6. Self-service access requests (separate from cims_workflow_tasks)
CREATE TABLE IF NOT EXISTS cims_access_requests (
    id VARCHAR(64) PRIMARY KEY,
    request_number VARCHAR(40) NOT NULL UNIQUE,
    ad_object_guid VARCHAR(64) NOT NULL,
    employee_id VARCHAR(64),
    ad_username VARCHAR(128) NOT NULL,
    full_name VARCHAR(255) NOT NULL,
    email VARCHAR(255),
    phone VARCHAR(50),
    requested_role VARCHAR(64) NOT NULL,
    requested_branch VARCHAR(160),
    requested_branch_id VARCHAR(64),
    requested_district VARCHAR(160),
    requested_district_id VARCHAR(64),
    requested_processing_center VARCHAR(64),
    requested_segment VARCHAR(100) NOT NULL,
    requested_segment_ids TEXT,
    requested_banking_type VARCHAR(30) NOT NULL DEFAULT 'ALL',
    justification TEXT NOT NULL,
    ad_department_snapshot VARCHAR(255),
    ad_title_snapshot VARCHAR(255),
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING_APPROVAL',
    approval_tier VARCHAR(40) NOT NULL,
    required_approver_role VARCHAR(64) NOT NULL,
    target_authority_unit_type VARCHAR(20),
    target_authority_unit_id VARCHAR(64),
    assigned_approver_user_id VARCHAR(64),
    assigned_approver_name VARCHAR(255),
    routing_warning TEXT,
    approved_role VARCHAR(64),
    approved_branch VARCHAR(160),
    approved_branch_id VARCHAR(64),
    approved_district VARCHAR(160),
    approved_district_id VARCHAR(64),
    approved_processing_center VARCHAR(64),
    approved_segment VARCHAR(100),
    approved_segment_ids TEXT,
    approved_banking_type VARCHAR(30),
    decision_by VARCHAR(64),
    decision_role VARCHAR(64),
    decision_at TIMESTAMP,
    decision_comments TEXT,
    provisioned_user_id VARCHAR(64),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_access_req_active_guid
    ON cims_access_requests (ad_object_guid)
    WHERE status IN ('PENDING_APPROVAL', 'RETURNED');
CREATE INDEX IF NOT EXISTS idx_access_req_status_role
    ON cims_access_requests (status, required_approver_role);
CREATE INDEX IF NOT EXISTS idx_access_req_guid_status
    ON cims_access_requests (ad_object_guid, status);

-- 7. Access request audit history
CREATE TABLE IF NOT EXISTS cims_access_request_history (
    id VARCHAR(64) PRIMARY KEY,
    access_request_id VARCHAR(64) NOT NULL REFERENCES cims_access_requests(id) ON DELETE CASCADE,
    actor_id VARCHAR(64) NOT NULL,
    actor_role VARCHAR(64),
    action VARCHAR(40) NOT NULL,
    comments TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_access_req_hist_req
    ON cims_access_request_history (access_request_id, created_at);
