-- ============================================================================
-- V73: PCI / Database Hardening Policy Parameters, Retention Defaults, & CBS Mode Default
-- Integrated from upstream Daniel V71, plus persistent cbs_integration_mode parameter.
-- ============================================================================

INSERT INTO cims_system_parameters (param_key, param_value, description, param_type)
VALUES
    ('account_lockout_duration_minutes', '30', 'PCI Hardening: Account lockout duration in minutes', 'INTEGER'),
    ('max_login_failed_attempts', '6', 'PCI Hardening: Account lockout threshold (failed attempts)', 'INTEGER'),
    ('session_timeout_minutes', '15', 'PCI Hardening: Idle session timeout in minutes', 'INTEGER'),
    ('password_min_length', '12', 'PCI Hardening: Minimum password length (applies to new users & password changes)', 'INTEGER'),
    ('password_require_alpha', 'true', 'PCI Hardening: Require alphabetic characters', 'BOOLEAN'),
    ('password_require_digit', 'true', 'PCI Hardening: Require numeric digits', 'BOOLEAN'),
    ('password_require_uppercase', 'true', 'PCI Hardening: Require uppercase letters', 'BOOLEAN'),
    ('password_require_special', 'true', 'PCI Hardening: Require special characters', 'BOOLEAN'),
    ('password_history_count', '4', 'PCI Hardening: Password history count (last 4)', 'INTEGER'),
    ('password_expiry_days', '90', 'PCI Hardening: Password expiry in days', 'INTEGER'),
    ('session_retention_days', '90', 'Retention days for expired user sessions before secure purge', 'INTEGER'),
    ('snapshot_retention_days', '365', 'Retention days for transient CBS raw snapshots before secure purge', 'INTEGER')
ON CONFLICT (param_key) DO UPDATE SET
    param_value = EXCLUDED.param_value,
    description = EXCLUDED.description;

-- Ensure CBS integration mode is persisted with REAL as default when not already explicitly configured
INSERT INTO cims_system_parameters (param_key, param_value, description, param_type)
VALUES
    ('cbs_integration_mode', 'REAL', 'Active Core Banking integration mode (REAL or SIMULATOR), switchable by SYSADMIN', 'STRING')
ON CONFLICT (param_key) DO NOTHING;
