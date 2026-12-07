-- V69: Correct organizational district/branch separation, consolidate roles (CRO/BRO -> RO, SRM/BRM -> RM),
-- scope SRMGMT/DISTDIR strictly to districts, and introduce dynamic N-stage normal & exception approval workflows.

-- 1. Schema extensions for dynamic multi-stage approval workflows and task tracking
ALTER TABLE cims_approval_hierarchy_configs
    ADD COLUMN IF NOT EXISTS workflow_name VARCHAR(160),
    ADD COLUMN IF NOT EXISTS workflow_kind VARCHAR(30) DEFAULT 'NORMAL',
    ADD COLUMN IF NOT EXISTS segment_scope VARCHAR(100),
    ADD COLUMN IF NOT EXISTS request_type_scope VARCHAR(120);

CREATE TABLE IF NOT EXISTS cims_approval_workflow_stages (
    id VARCHAR(64) PRIMARY KEY,
    workflow_config_id VARCHAR(64) NOT NULL REFERENCES cims_approval_hierarchy_configs(id) ON DELETE CASCADE,
    stage_order INTEGER NOT NULL,
    stage_name VARCHAR(120) NOT NULL,
    approver_role VARCHAR(64) NOT NULL,
    org_level VARCHAR(40) NOT NULL DEFAULT 'BRANCH',
    active BOOLEAN NOT NULL DEFAULT true
);

CREATE INDEX IF NOT EXISTS idx_cims_wf_stages_cfg
    ON cims_approval_workflow_stages (workflow_config_id, stage_order);

ALTER TABLE cims_workflow_tasks
    ADD COLUMN IF NOT EXISTS workflow_config_id VARCHAR(64),
    ADD COLUMN IF NOT EXISTS workflow_kind VARCHAR(30) DEFAULT 'NORMAL',
    ADD COLUMN IF NOT EXISTS current_stage_order INTEGER DEFAULT 1,
    ADD COLUMN IF NOT EXISTS total_stages INTEGER DEFAULT 1,
    ADD COLUMN IF NOT EXISTS current_stage_name VARCHAR(120),
    ADD COLUMN IF NOT EXISTS origin_branch VARCHAR(160),
    ADD COLUMN IF NOT EXISTS origin_district VARCHAR(160),
    ADD COLUMN IF NOT EXISTS origin_segment VARCHAR(120),
    ADD COLUMN IF NOT EXISTS assigned_approver_name VARCHAR(160),
    ADD COLUMN IF NOT EXISTS parent_task_id VARCHAR(64),
    ADD COLUMN IF NOT EXISTS resume_stage_order INTEGER;

CREATE INDEX IF NOT EXISTS idx_cims_wf_tasks_parent
    ON cims_workflow_tasks (parent_task_id);

-- 2. Reclassify the 4 misregistered District Offices out of active customer-serving branches
--    while preserving their historical IDs/codes/relationships safely.
UPDATE cims_branches
   SET canonical_district_id = 'org-dist-aa-east',
       parent_district_id = 'org-dist-aa-east'
 WHERE id IN ('brn-kazanchis', 'brn-yeka', 'brn-addis-bole', 'brn-bole')
   AND (canonical_district_id IS NULL OR parent_district_id = 'brn-dist-east');

UPDATE cims_branches
   SET canonical_district_id = 'org-dist-aa-west',
       parent_district_id = 'org-dist-aa-west'
 WHERE id IN ('brn-merkato-ifb', 'brn-addis-merkato', 'brn-merkato')
   AND (canonical_district_id IS NULL OR parent_district_id = 'brn-dist-west');

UPDATE cims_branches
   SET canonical_district_id = 'org-dist-aa-north',
       parent_district_id = 'org-dist-aa-north'
 WHERE id IN ('brn-addis-arada', 'brn-arada')
   AND (canonical_district_id IS NULL OR parent_district_id = 'brn-dist-north');

UPDATE cims_branches
   SET canonical_district_id = 'org-dist-bahirdar',
       parent_district_id = 'org-dist-bahirdar'
 WHERE id IN ('brn-tana', 'brn-amhara-bahirdar', 'brn-bahirdar')
   AND (canonical_district_id IS NULL OR parent_district_id = 'brn-dist-north');

UPDATE cims_branches
   SET canonical_district_id = 'org-dist-hawassa',
       parent_district_id = 'org-dist-hawassa'
 WHERE id IN ('brn-snnpr-hawassa', 'brn-hawassa')
   AND (canonical_district_id IS NULL OR parent_district_id = 'brn-dist-south');

-- Any remaining branches pointing to the old DistrictOffice branch rows adopt their canonical_district_id
UPDATE cims_branches
   SET parent_district_id = canonical_district_id
 WHERE canonical_district_id IS NOT NULL
   AND parent_district_id IN ('brn-dist-east', 'brn-dist-west', 'brn-dist-north', 'brn-dist-south');

UPDATE cims_branches
   SET parent_district_id = CASE parent_district_id
           WHEN 'brn-dist-east' THEN 'org-dist-aa-east'
           WHEN 'brn-dist-west' THEN 'org-dist-aa-west'
           WHEN 'brn-dist-north' THEN 'org-dist-bahirdar'
           WHEN 'brn-dist-south' THEN 'org-dist-hawassa'
           ELSE parent_district_id
       END,
       canonical_district_id = COALESCE(canonical_district_id,
           CASE parent_district_id
               WHEN 'brn-dist-east' THEN 'org-dist-aa-east'
               WHEN 'brn-dist-west' THEN 'org-dist-aa-west'
               WHEN 'brn-dist-north' THEN 'org-dist-bahirdar'
               WHEN 'brn-dist-south' THEN 'org-dist-hawassa'
               ELSE canonical_district_id
           END)
 WHERE parent_district_id IN ('brn-dist-east', 'brn-dist-west', 'brn-dist-north', 'brn-dist-south');

-- Deactivate the 4 DistrictOffice rows in cims_branches so they never appear or act as branches,
-- while mapping their canonical_district_id for trace/history continuity.
UPDATE cims_branches
   SET is_active = false,
       parent_district_id = 'org-ho',
       canonical_district_id = CASE id
           WHEN 'brn-dist-east' THEN 'org-dist-aa-east'
           WHEN 'brn-dist-west' THEN 'org-dist-aa-west'
           WHEN 'brn-dist-north' THEN 'org-dist-bahirdar'
           WHEN 'brn-dist-south' THEN 'org-dist-hawassa'
           ELSE canonical_district_id
       END
 WHERE id IN ('brn-dist-east', 'brn-dist-west', 'brn-dist-north', 'brn-dist-south')
    OR UPPER(type) = 'DISTRICTOFFICE';

-- Fix legacy District-level users previously attached to misclassified DistrictOffice/branch records
UPDATE cims_users
   SET branch = 'Head Office',
       district = 'Addis Ababa – East',
       district_id = 'org-dist-aa-east'
 WHERE id = 'usr-distdir' OR UPPER(branch) = 'ADDIS ABABA EAST DISTRICT';

UPDATE cims_users
   SET branch = 'Head Office',
       district = 'Addis Ababa – West',
       district_id = 'org-dist-aa-west'
 WHERE id = 'usr-04069e35';

UPDATE cims_users
   SET branch = 'Head Office',
       district = 'Addis Ababa – East',
       district_id = 'org-dist-aa-east'
 WHERE id = 'usr-srmgmt' AND (district IS NULL OR TRIM(district) = '') AND (district_id IS NULL OR TRIM(district_id) = '');

UPDATE cims_users
   SET branch = 'Head Office',
       district = COALESCE(
           (SELECT ou.name FROM cims_organizational_units ou WHERE ou.id = cims_users.district LIMIT 1),
           NULLIF(TRIM(district), ''),
           'Addis Ababa – West'
       ),
       district_id = COALESCE(NULLIF(TRIM(district_id), ''), NULLIF(TRIM(district), ''), 'org-dist-aa-west')
 WHERE UPPER(role) IN ('DISTDIR', 'SRMGMT')
   AND id IN ('usr-test-dist-west', 'usr-test-ifb-area-west');

-- Backfill district_id for any user whose district contains an org-dist-* ID
UPDATE cims_users u
   SET district_id = ou.id,
       district = ou.name
  FROM cims_organizational_units ou
 WHERE ou.unit_type = 'DISTRICT'
   AND (LOWER(TRIM(COALESCE(u.district_id, ''))) = LOWER(ou.id)
        OR LOWER(TRIM(COALESCE(u.district, ''))) = LOWER(ou.id)
        OR LOWER(TRIM(COALESCE(u.district, ''))) = LOWER(ou.name));

-- Ensure District users have canonical cims_user_org_assignments rows
INSERT INTO cims_user_org_assignments (id, user_id, unit_id, branch_id, segment_id, is_primary, is_active)
SELECT 'uoa-auto-' || SUBSTRING(MD5(u.id) FROM 1 FOR 12),
       u.id,
       u.district_id,
       NULL,
       NULL,
       true,
       true
  FROM cims_users u
 WHERE UPPER(u.role) IN ('DISTDIR', 'SRMGMT')
   AND u.district_id IS NOT NULL
   AND NOT EXISTS (
       SELECT 1 FROM cims_user_org_assignments existing
        WHERE existing.user_id = u.id
          AND existing.unit_id = u.district_id
          AND existing.is_active = true
   );

-- 3. Role Consolidation: CRO/BRO -> RO (Maker), SRM/BRM -> RM (Checker)
UPDATE cims_users SET role = 'RO' WHERE UPPER(TRIM(role)) IN ('CRO', 'BRO');
UPDATE cims_users SET role = 'RM' WHERE UPPER(TRIM(role)) IN ('SRM', 'BRM');

-- Backfill branch users' district / district_id from their assigned branch
UPDATE cims_users u
   SET district_id = COALESCE(NULLIF(TRIM(b.canonical_district_id), ''), NULLIF(TRIM(b.parent_district_id), '')),
       district = COALESCE(ou.name, u.district)
  FROM cims_branches b
  LEFT JOIN cims_organizational_units ou
         ON ou.id = COALESCE(NULLIF(TRIM(b.canonical_district_id), ''), NULLIF(TRIM(b.parent_district_id), ''))
 WHERE UPPER(u.role) IN ('RO', 'RM', 'BRMGR', 'COLLDOCOFF', 'MGRCOLLDOC')
   AND (LOWER(TRIM(u.branch)) = LOWER(b.id) OR LOWER(TRIM(u.branch)) = LOWER(b.name))
   AND UPPER(b.type) <> 'DISTRICTOFFICE';

-- Consolidate role permissions for RO (Maker) and RM (Checker) and ensure SRMGMT/DISTDIR/EXEC/HODEPT/BRMGR/RISK are consistent
DELETE FROM cims_role_permissions WHERE UPPER(role_code) IN ('CRO', 'BRO', 'SRM', 'BRM', 'RO', 'RM');

INSERT INTO cims_role_permissions (id, role_code, screen_name, can_view, can_create, can_edit, can_approve, can_delete, active)
SELECT
    'perm-ro-' || LOWER(REPLACE(s.screen_name, ' ', '')),
    'RO',
    s.screen_name,
    s.screen_name NOT IN ('Administration', 'CBS Simulator'),
    s.screen_name IN ('Customers', 'Facilities', 'Collateral', 'Insurance', 'Documents'),
    s.screen_name IN ('Customers', 'Collateral', 'Insurance', 'Exceptions', 'Documents'),
    false,
    false,
    true
FROM (VALUES
    ('Dashboard'), ('Customers'), ('Facilities'), ('Collateral'), ('Insurance'),
    ('Approvals'), ('Exceptions'), ('Documents'), ('Reports'), ('Audit Trail'),
    ('Notifications'), ('Administration'), ('CBS Simulator')
) AS s(screen_name)
ON CONFLICT (id) DO UPDATE SET
    can_view = EXCLUDED.can_view,
    can_create = EXCLUDED.can_create,
    can_edit = EXCLUDED.can_edit,
    can_approve = EXCLUDED.can_approve,
    can_delete = EXCLUDED.can_delete,
    active = true;

INSERT INTO cims_role_permissions (id, role_code, screen_name, can_view, can_create, can_edit, can_approve, can_delete, active)
SELECT
    'perm-rm-' || LOWER(REPLACE(s.screen_name, ' ', '')),
    'RM',
    s.screen_name,
    s.screen_name NOT IN ('Administration', 'CBS Simulator'),
    false,
    s.screen_name IN ('Collateral', 'Insurance', 'Exceptions', 'Documents'),
    s.screen_name IN ('Approvals', 'Exceptions', 'Customers', 'Collateral', 'Insurance', 'Documents'),
    false,
    true
FROM (VALUES
    ('Dashboard'), ('Customers'), ('Facilities'), ('Collateral'), ('Insurance'),
    ('Approvals'), ('Exceptions'), ('Documents'), ('Reports'), ('Audit Trail'),
    ('Notifications'), ('Administration'), ('CBS Simulator')
) AS s(screen_name)
ON CONFLICT (id) DO UPDATE SET
    can_view = EXCLUDED.can_view,
    can_create = EXCLUDED.can_create,
    can_edit = EXCLUDED.can_edit,
    can_approve = EXCLUDED.can_approve,
    can_delete = EXCLUDED.can_delete,
    active = true;

-- Ensure all checker/approval-capable roles have Approvals & Exceptions approval permissions active
INSERT INTO cims_role_permissions (id, role_code, screen_name, can_view, can_create, can_edit, can_approve, can_delete, active)
VALUES
    ('perm-srmgmt-approvals', 'SRMGMT', 'Approvals', true, false, false, true, false, true),
    ('perm-srmgmt-exceptions', 'SRMGMT', 'Exceptions', true, false, true, true, false, true),
    ('perm-distdir-approvals', 'DISTDIR', 'Approvals', true, false, true, true, false, true),
    ('perm-distdir-exceptions', 'DISTDIR', 'Exceptions', true, false, true, true, false, true),
    ('perm-brmgr-approvals', 'BRMGR', 'Approvals', true, false, true, true, false, true),
    ('perm-brmgr-exceptions', 'BRMGR', 'Exceptions', true, false, true, true, false, true),
    ('perm-hodept-approvals', 'HODEPT', 'Approvals', true, false, true, true, false, true),
    ('perm-hodept-exceptions', 'HODEPT', 'Exceptions', true, false, true, true, false, true),
    ('perm-exec-approvals', 'EXEC', 'Approvals', true, false, false, true, false, true),
    ('perm-exec-exceptions', 'EXEC', 'Exceptions', true, false, false, true, false, true),
    ('perm-risk-approvals', 'RISK', 'Approvals', true, false, true, true, false, true),
    ('perm-risk-exceptions', 'RISK', 'Exceptions', true, false, true, true, false, true)
ON CONFLICT (id) DO UPDATE SET
    can_view = true,
    can_approve = true,
    active = true;

-- 4. Deactivate legacy approval hierarchy configurations (preserving audit/task references)
UPDATE cims_approval_hierarchy_configs
   SET active = false
 WHERE id NOT LIKE 'ah-normal-%'
   AND id NOT LIKE 'ah-exc-%';

-- 5. Seed the single default Normal Maker-Checker Approval workflow (RO -> RM -> Approved)
--    and independent configurable Exception Approval workflows (default BRMGR -> RISK).
INSERT INTO cims_approval_hierarchy_configs (
    id, workflow_name, workflow_kind, transaction_type, request_type_scope, segment_scope,
    maker_role, approval_levels, level1_role, level2_role, bulk_approve_allowed,
    sla_hours, active, hierarchy_level, exception_type
) VALUES
    ('ah-normal-default', 'Normal Maker–Checker Approval', 'NORMAL', 'NORMAL_MAKER_CHECKER', 'ALL', 'ALL',
     'RO', 1, 'RM', NULL, true, 24, true, 'Branch', NULL),

    ('ah-exc-missing-doc', 'Exception Approval – Missing Mandatory Document', 'EXCEPTION', 'EXCEPTION_MISSING_MANDATORY_DOCUMENT', 'Missing Mandatory Document', 'ALL',
     'RO', 2, 'BRMGR', 'RISK', false, 24, true, 'Branch', 'Missing Mandatory Document'),

    ('ah-exc-missing-ins', 'Exception Approval – Missing Insurance', 'EXCEPTION', 'EXCEPTION_MISSING_INSURANCE', 'Missing Insurance', 'ALL',
     'RO', 2, 'BRMGR', 'RISK', false, 24, true, 'Branch', 'Missing Insurance'),

    ('ah-exc-expired-policy', 'Exception Approval – Expired Policy', 'EXCEPTION', 'EXCEPTION_EXPIRED_POLICY', 'Expired Policy', 'ALL',
     'RO', 2, 'BRMGR', 'RISK', false, 24, true, 'Branch', 'Expired Policy'),

    ('ah-exc-underinsured', 'Exception Approval – Underinsured Collateral', 'EXCEPTION', 'EXCEPTION_UNDERINSURED_COLLATERAL', 'Underinsured Collateral', 'ALL',
     'RO', 2, 'BRMGR', 'RISK', false, 24, true, 'Branch', 'Underinsured Collateral'),

    ('ah-exc-renewal-delay', 'Exception Approval – Renewal Delay', 'EXCEPTION', 'EXCEPTION_RENEWAL_DELAY', 'Renewal Delay', 'ALL',
     'RO', 2, 'BRMGR', 'RISK', false, 24, true, 'Branch', 'Renewal Delay'),

    ('ah-exc-stale-val', 'Exception Approval – Stale Valuation', 'EXCEPTION', 'EXCEPTION_STALE_VALUATION', 'Stale Valuation', 'ALL',
     'RO', 2, 'BRMGR', 'RISK', false, 24, true, 'Branch', 'Stale Valuation'),

    ('ah-exc-policy-incons', 'Exception Approval – Policy Inconsistency', 'EXCEPTION', 'EXCEPTION_POLICY_INCONSISTENCY', 'Policy Inconsistency', 'ALL',
     'RO', 2, 'BRMGR', 'RISK', false, 24, true, 'Branch', 'Policy Inconsistency'),

    ('ah-exc-doc-expiry', 'Exception Approval – Document Nearing Expiry', 'EXCEPTION', 'EXCEPTION_DOCUMENT_NEARING_EXPIRY', 'Document Nearing Expiry', 'ALL',
     'RO', 2, 'BRMGR', 'RISK', false, 24, true, 'Branch', 'Document Nearing Expiry')
ON CONFLICT (id) DO UPDATE SET
    workflow_name = EXCLUDED.workflow_name,
    workflow_kind = EXCLUDED.workflow_kind,
    transaction_type = EXCLUDED.transaction_type,
    request_type_scope = EXCLUDED.request_type_scope,
    segment_scope = EXCLUDED.segment_scope,
    maker_role = EXCLUDED.maker_role,
    approval_levels = EXCLUDED.approval_levels,
    level1_role = EXCLUDED.level1_role,
    level2_role = EXCLUDED.level2_role,
    bulk_approve_allowed = EXCLUDED.bulk_approve_allowed,
    sla_hours = EXCLUDED.sla_hours,
    active = EXCLUDED.active,
    hierarchy_level = EXCLUDED.hierarchy_level,
    exception_type = EXCLUDED.exception_type;

INSERT INTO cims_approval_workflow_stages (id, workflow_config_id, stage_order, stage_name, approver_role, org_level, active)
VALUES
    ('st-normal-1', 'ah-normal-default', 1, 'Relationship Manager Checker Review', 'RM', 'BRANCH', true),

    ('st-exc-mdoc-1', 'ah-exc-missing-doc', 1, 'Branch Manager Exception Review', 'BRMGR', 'BRANCH', true),
    ('st-exc-mdoc-2', 'ah-exc-missing-doc', 2, 'Risk Exception Approval', 'RISK', 'HEAD_OFFICE', true),

    ('st-exc-mins-1', 'ah-exc-missing-ins', 1, 'Branch Manager Exception Review', 'BRMGR', 'BRANCH', true),
    ('st-exc-mins-2', 'ah-exc-missing-ins', 2, 'Risk Exception Approval', 'RISK', 'HEAD_OFFICE', true),

    ('st-exc-exp-1', 'ah-exc-expired-policy', 1, 'Branch Manager Exception Review', 'BRMGR', 'BRANCH', true),
    ('st-exc-exp-2', 'ah-exc-expired-policy', 2, 'Risk Exception Approval', 'RISK', 'HEAD_OFFICE', true),

    ('st-exc-und-1', 'ah-exc-underinsured', 1, 'Branch Manager Exception Review', 'BRMGR', 'BRANCH', true),
    ('st-exc-und-2', 'ah-exc-underinsured', 2, 'Risk Exception Approval', 'RISK', 'HEAD_OFFICE', true),

    ('st-exc-ren-1', 'ah-exc-renewal-delay', 1, 'Branch Manager Exception Review', 'BRMGR', 'BRANCH', true),
    ('st-exc-ren-2', 'ah-exc-renewal-delay', 2, 'Risk Exception Approval', 'RISK', 'HEAD_OFFICE', true),

    ('st-exc-val-1', 'ah-exc-stale-val', 1, 'Branch Manager Exception Review', 'BRMGR', 'BRANCH', true),
    ('st-exc-val-2', 'ah-exc-stale-val', 2, 'Risk Exception Approval', 'RISK', 'HEAD_OFFICE', true),

    ('st-exc-pol-1', 'ah-exc-policy-incons', 1, 'Branch Manager Exception Review', 'BRMGR', 'BRANCH', true),
    ('st-exc-pol-2', 'ah-exc-policy-incons', 2, 'Risk Exception Approval', 'RISK', 'HEAD_OFFICE', true),

    ('st-exc-doc-1', 'ah-exc-doc-expiry', 1, 'Branch Manager Exception Review', 'BRMGR', 'BRANCH', true),
    ('st-exc-doc-2', 'ah-exc-doc-expiry', 2, 'Risk Exception Approval', 'RISK', 'HEAD_OFFICE', true)
ON CONFLICT (id) DO UPDATE SET
    stage_order = EXCLUDED.stage_order,
    stage_name = EXCLUDED.stage_name,
    approver_role = EXCLUDED.approver_role,
    org_level = EXCLUDED.org_level,
    active = EXCLUDED.active;
