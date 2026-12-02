-- ============================================================================
-- V60: PCI / Database Hardening Policy Parameters & Retention Defaults
-- - Account lockout duration: 30 min
-- - Account lockout threshold: 6 failed attempts
-- - Session timeout: 15 min
-- - Password min length: 12
-- - Password complexity: enabled (alphabetic + numeric + uppercase + special)
-- - Password history: Last 4
-- - Password expiry: 90 days
-- - Retention periods for secure data deletion
-- ============================================================================

INSERT INTO cims_system_parameters (param_key, param_value, description, param_type)
VALUES
    ('account_lockout_duration_minutes', '30', 'PCI Hardening: Account lockout duration in minutes', 'INTEGER'),
    ('max_login_failed_attempts', '6', 'PCI Hardening: Account lockout threshold (failed attempts)', 'INTEGER'),
    ('session_timeout_minutes', '15', 'PCI Hardening: Idle session timeout in minutes', 'INTEGER'),
    ('password_min_length', '12', 'PCI Hardening: Minimum password length', 'INTEGER'),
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
