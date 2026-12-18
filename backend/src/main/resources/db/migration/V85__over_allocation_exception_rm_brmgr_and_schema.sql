-- ============================================================================
-- V85: Over-100% Collateral Allocation Exception Path (RM or BRMGR Approval)
--      & Link Percentage Column Widening
-- ============================================================================

-- 1. Widen link percentage columns to prevent numeric(5,2) overflow when
--    authorized over-100% allocations or high facility coverage percentages occur.
ALTER TABLE cims_loan_collateral_links ALTER COLUMN linked_percent TYPE NUMERIC(12, 2);
ALTER TABLE cims_loan_collateral_links ALTER COLUMN linked_percentage TYPE NUMERIC(12, 2);
ALTER TABLE cims_loan_collateral_links ALTER COLUMN utilization_percentage TYPE NUMERIC(12, 2);
ALTER TABLE cims_loan_collateral_links ALTER COLUMN facility_coverage_pct TYPE NUMERIC(12, 2);
ALTER TABLE cims_loan_collateral_links ALTER COLUMN collateral_allocation_pct TYPE NUMERIC(12, 2);

-- 2. Configure dedicated single-stage RM / BRMGR Exception Approval workflow for
--    Over-100% Collateral Allocation ('Capacity Overflow').
INSERT INTO cims_approval_hierarchy_configs (
    id, workflow_name, workflow_kind, transaction_type, request_type_scope, segment_scope,
    maker_role, approval_levels, level1_role, level2_role, bulk_approve_allowed,
    sla_hours, active, hierarchy_level, exception_type
) VALUES (
    'ah-exc-capacity-overflow',
    'Exception Approval – Capacity Overflow (>100% Allocation)',
    'EXCEPTION',
    'EXCEPTION_CAPACITY_OVERFLOW',
    'Capacity Overflow',
    'ALL',
    'RO',
    1,
    'RM,BRMGR',
    NULL,
    false,
    24,
    true,
    'Branch',
    'Capacity Overflow'
)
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
VALUES (
    'st-exc-cap-1',
    'ah-exc-capacity-overflow',
    1,
    'Over-100% Allocation Exception Approval (RM / Branch Manager)',
    'RM,BRMGR',
    'BRANCH',
    true
)
ON CONFLICT (id) DO UPDATE SET
    stage_order = EXCLUDED.stage_order,
    stage_name = EXCLUDED.stage_name,
    approver_role = EXCLUDED.approver_role,
    org_level = EXCLUDED.org_level,
    active = EXCLUDED.active;
