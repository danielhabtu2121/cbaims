import { confirmAction } from '../../utils/feedback';
import React, { useState, useEffect } from 'react';
import {
  Settings,
  Users,
  Building2,
  GitMerge,
  UserCheck,
  Clock,
  Bell,
  Mail,
  Send,
  FileText,
  Sliders,
  Shield,
  Plus,
  Edit,
  CheckCircle,
  Save,
  Trash2,
  Calendar,
  Search,
  Filter,
  Check,
  X,
  Lock,
  Unlock,
  FileCheck,
  AlertCircle,
  Info,
  Sparkles,
  Network,
  Layers,
  MapPin,
  RefreshCw,
  Database,
  ChevronDown,
  ChevronRight,
  Eye,
  EyeOff,
} from 'lucide-react';
import {
  BusinessSegment,
  Branch,
  RolePermission,
  ApprovalHierarchyConfig,
  ReminderSchedule,
  ScheduledReport,
  ApprovedInsurer,
  CollateralTaxonomy,
  MandatoryDocumentRule,
  HolidayCalendar,
  SystemParameter,
  UserSession,
  NotificationTemplate,
  InsuranceCoverageRule,
  OrganizationalUnit,
  CbsBranchMapping,
  CbsSegmentMapping,
  PortfolioAssignment,
  UnassignedRecord,
  ImpactPreview,
  AccessRequestDto,
} from '../../types';
import { StatusChip } from '../layout/StatusChip';
import { cimsApi } from '../../api/cimsApi';
import {
  UserFormFields,
  ALL_ROLES,
  ROLE_LABELS,
  buildNormalizedUserPayload,
  validateUserFormFields,
} from './UserFormFields';
import { AccessRequestsPanel } from '../approvals/AccessRequestsPanel';
import {
  COLLATERAL_FIELD_PROFILE_OPTIONS,
  getDynamicTaxonomyCategories,
  getDynamicSubtypesForCategory,
  inferFieldProfile,
} from '../../utils/collateralFieldProfiles';

export type AdminTabId =
  | 'overview'
  | 'runtime'
  | 'org-hierarchy'
  | 'segments'
  | 'users'
  | 'access-requests'
  | 'permissions'
  | 'branches'
  | 'cbs-mappings'
  | 'portfolio-matrix'
  | 'approval-configs'
  | 'reminders'
  | 'insurers'
  | 'taxonomy'
  | 'doc-rules'
  | 'parameters'
  | 'holidays'
  | 'templates'
  | 'coverage-rules';

export const ADMIN_TAB_META: Record<AdminTabId, { group: string; title: string; description: string }> = {
  overview: { group: 'Overview', title: 'Control Center', description: 'System health, scheduled jobs, and configuration summary' },
  runtime: { group: 'Overview', title: 'Runtime Configuration', description: 'Active integration mode, runtime diagnostics, and live switches' },
  users: { group: 'Identity & Access', title: 'Users & Roles', description: 'Manage user accounts, branch and Corporate Sector assignments, and access status' },
  'access-requests': { group: 'Identity & Access', title: 'Access Requests', description: 'Onboarding access requests and approvals' },
  permissions: { group: 'Identity & Access', title: 'Role Permissions Matrix', description: 'Control view, create, edit, delete, and approval privileges per role and module' },
  'org-hierarchy': { group: 'Organization', title: 'Districts & Areas', description: 'Maintain district offices, Corporate Center grouping, and area hierarchies' },
  branches: { group: 'Organization', title: 'Branch Hierarchy', description: 'Configure operating branches, CBS codes, banking mode, and parent districts' },
  segments: { group: 'Organization', title: 'Business Segments', description: 'Define active business segments enforced across the platform' },
  'portfolio-matrix': { group: 'Organization', title: 'Portfolio Matrix', description: 'Inspect and reassign customer, facility, and collateral ownership' },
  'approval-configs': { group: 'Rules & Workflows', title: 'Approval Workflows', description: 'Configure single and multi-stage maker-checker and exception approval paths' },
  taxonomy: { group: 'Rules & Workflows', title: 'Collateral Taxonomy', description: 'Manage collateral types, categories, field profiles, and insurance requirements' },
  'doc-rules': { group: 'Rules & Workflows', title: 'Document Rules', description: 'Set mandatory document checklists by collateral type and transaction stage' },
  'coverage-rules': { group: 'Rules & Workflows', title: 'Insurance Coverage Rules', description: 'Define minimum coverage percentages and over-insurance tolerance limits' },
  insurers: { group: 'Rules & Workflows', title: 'Approved Insurers', description: 'Maintain the whitelist of approved insurance providers' },
  reminders: { group: 'Communications', title: 'Reminder Schedules', description: 'Configure automated expiry, renewal, and overdue escalation reminders' },
  templates: { group: 'Communications', title: 'Email Templates', description: 'Manage email and notification message templates and test dispatch' },
  'cbs-mappings': { group: 'Integration & System', title: 'CBS Mappings', description: 'Map Core Banking branch and segment codes to CBAIMS master records' },
  parameters: { group: 'Integration & System', title: 'System Parameters', description: 'Global operational thresholds, security policies, and feature flags' },
  holidays: { group: 'Integration & System', title: 'Holiday Calendar', description: 'Manage banking holidays used in SLA and escalation calculations' },
};

type ParamInputKind = 'boolean' | 'integer' | 'percentage' | 'select' | 'password' | 'email' | 'url' | 'csv' | 'text';

interface ParamFieldSpec {
  label: string;
  kind: ParamInputKind;
  unit?: string;
  min?: number;
  max?: number;
  step?: number;
  allowBlank?: boolean;
  placeholder?: string;
  helper?: string;
  badge?: 'Runtime' | 'Reference' | 'Legacy' | 'Configured';
  options?: { value: string; label: string }[];
}

const PARAM_FIELD_SPECS: Record<string, ParamFieldSpec> = {
  // Insurance Policy & Coverage
  minimum_policy_validity_days: { label: 'Minimum Policy Validity', kind: 'integer', unit: 'days', min: 1, max: 3650, badge: 'Runtime' },
  maximum_policy_validity_days: { label: 'Maximum Policy Validity', kind: 'integer', unit: 'days', min: 1, max: 3650, badge: 'Runtime' },
  policy_expiry_grace_period_days: { label: 'Policy Expiry Grace Period', kind: 'integer', unit: 'days', min: 0, max: 365, badge: 'Runtime' },
  policy_expiring_status_days: { label: 'Expiring Status Lead Window', kind: 'integer', unit: 'days', min: 1, max: 365, badge: 'Runtime' },
  min_coverage_adequacy_pct: { label: 'Minimum Coverage Adequacy', kind: 'percentage', unit: '%', min: 0.01, max: 100, step: 0.01, badge: 'Runtime' },
  max_insurer_concentration_pct: { label: 'Max Insurer Concentration', kind: 'percentage', unit: '%', min: 0.01, max: 100, step: 0.01, badge: 'Runtime' },
  collateral_release_margin_pct: { label: 'Collateral Release Margin', kind: 'percentage', unit: '%', min: 0.01, max: 200, step: 0.1, badge: 'Runtime' },
  insurance_adequacy_formula_mode: {
    label: 'Adequacy Formula Mode',
    kind: 'select',
    badge: 'Runtime',
    options: [
      { value: 'TWO_TIER', label: 'TWO_TIER — Asset Value & Exposure' },
      { value: 'SINGLE_TIER_ASSET', label: 'SINGLE_TIER_ASSET — Asset Value Only' },
      { value: 'SINGLE_TIER_EXPOSURE', label: 'SINGLE_TIER_EXPOSURE — Exposure Only' },
    ],
  },
  approved_insurer_required: { label: 'Require Approved Insurer', kind: 'boolean', badge: 'Runtime' },

  // Documents & Controls
  mandatory_document_rules_enabled: { label: 'Enforce Mandatory Documents', kind: 'boolean', badge: 'Runtime' },
  document_expiry_warning_days: { label: 'Document Expiry Warning', kind: 'integer', unit: 'days', min: 1, max: 365, badge: 'Runtime' },
  dual_control_strict_mode: { label: 'Strict Maker-Checker Mode', kind: 'boolean', badge: 'Runtime' },
  default_currency: {
    label: 'Default Currency',
    kind: 'select',
    badge: 'Runtime',
    options: [
      { value: 'ETB', label: 'ETB — Ethiopian Birr' },
      { value: 'USD', label: 'USD — US Dollar' },
      { value: 'EUR', label: 'EUR — Euro' },
      { value: 'GBP', label: 'GBP — British Pound' },
    ],
  },
  charge_deduction_basis: {
    label: '2nd-Degree Charge Basis',
    kind: 'select',
    badge: 'Runtime',
    options: [
      { value: 'CBS_BALANCE', label: 'CBS_BALANCE — 1st-Degree Outstanding Balance' },
      { value: 'REGISTERED_MORTGAGE_AMOUNT', label: 'REGISTERED_MORTGAGE_AMOUNT — Registered Mortgage' },
    ],
  },
  exception_scan_enabled: { label: 'Background Exception Scan', kind: 'boolean', badge: 'Runtime' },
  exception_scan_interval_minutes: { label: 'Exception Scan Interval', kind: 'integer', unit: 'min', min: 1, max: 1440, badge: 'Runtime' },
  exception_sla_days_critical: { label: 'Exception SLA (Critical)', kind: 'integer', unit: 'days', min: 1, max: 365, badge: 'Runtime' },
  exception_sla_days_high: { label: 'Exception SLA (High)', kind: 'integer', unit: 'days', min: 1, max: 365, badge: 'Runtime' },
  exception_sla_days_medium: { label: 'Exception SLA (Medium)', kind: 'integer', unit: 'days', min: 1, max: 365, badge: 'Runtime' },
  exception_sla_days_low: { label: 'Exception SLA (Low)', kind: 'integer', unit: 'days', min: 1, max: 365, badge: 'Runtime' },

  // Reminders & Escalations
  reminder_scheduler_enabled: { label: 'Reminder Scheduler', kind: 'boolean', badge: 'Runtime' },
  reminder_scheduler_interval_minutes: { label: 'Reminder Run Interval', kind: 'integer', unit: 'min', min: 1, max: 1440, badge: 'Runtime' },
  max_reminder_notifications_per_recipient_per_day: { label: 'Max Reminders / Recipient / Day', kind: 'integer', unit: 'msgs', min: 1, max: 100, badge: 'Runtime' },
  escalation_first_days_before_expiry: { label: 'First Escalation Lead Time', kind: 'integer', unit: 'days', min: 1, max: 365, badge: 'Runtime' },
  escalation_second_days_before_expiry: { label: 'Second Escalation Lead Time', kind: 'integer', unit: 'days', min: 1, max: 365, badge: 'Runtime' },
  escalation_overdue_start_days: { label: 'Overdue Escalation Start', kind: 'integer', unit: 'days', min: 1, max: 365, badge: 'Runtime' },
  escalation_overdue_interval_days: { label: 'Overdue Escalation Repeat', kind: 'integer', unit: 'days', min: 1, max: 365, badge: 'Runtime' },
  notification_max_retries: { label: 'Notification Max Retries', kind: 'integer', unit: 'retries', min: 0, max: 20, badge: 'Runtime' },
  reminder_continuation_interval_working_days: {
    label: 'Continuation Interval (Ref.)',
    kind: 'integer',
    unit: 'work days',
    min: 1,
    max: 90,
    badge: 'Reference',
    helper: 'Reference value only. Active reminder cadence is configured under Reminder Schedules.',
  },
  customer_notification_start_days: {
    label: 'Customer Start Window (Ref.)',
    kind: 'integer',
    unit: 'days',
    min: 1,
    max: 365,
    badge: 'Reference',
    helper: 'Reference value only. Active reminder triggers are configured under Reminder Schedules.',
  },
  customer_notification_frequency_days: {
    label: 'Customer Frequency (Ref.)',
    kind: 'integer',
    unit: 'days',
    min: 1,
    max: 90,
    badge: 'Reference',
    helper: 'Reference value only. Active reminder cadence is configured under Reminder Schedules.',
  },

  // Email (Outlook / SMTP)
  notification_outlook_enabled: { label: 'Email Dispatch Enabled', kind: 'boolean', badge: 'Runtime' },
  notification_outlook_provider: {
    label: 'Email Provider',
    kind: 'select',
    badge: 'Runtime',
    options: [
      { value: 'OFFICE365_SMTP', label: 'OFFICE365_SMTP — Office 365 / Internal SMTP Relay' },
    ],
  },
  notification_outlook_sender_email: { label: 'Sender Mailbox Email', kind: 'email', placeholder: 'CBAIMS@dashenbanksc.com', badge: 'Runtime' },
  notification_outlook_smtp_host: { label: 'SMTP Host', kind: 'text', placeholder: 'smtp.office365.com or 10.40.30.112', badge: 'Runtime' },
  notification_outlook_smtp_port: { label: 'SMTP Port', kind: 'integer', min: 1, max: 65535, badge: 'Runtime' },
  notification_outlook_smtp_starttls: { label: 'Require STARTTLS', kind: 'boolean', helper: 'Automatically disabled for internal relay 10.40.30.112.', badge: 'Runtime' },
  notification_outlook_smtp_username: { label: 'SMTP Username', kind: 'text', allowBlank: true, placeholder: 'Optional for internal relay', badge: 'Runtime' },
  notification_outlook_smtp_password: { label: 'SMTP Password', kind: 'password', allowBlank: true, helper: 'Leave blank to keep the currently stored password.', badge: 'Runtime' },
  notification_outlook_connection_timeout_ms: { label: 'SMTP Connect Timeout', kind: 'integer', unit: 'ms', min: 1000, max: 120000, badge: 'Runtime' },
  notification_outlook_read_timeout_ms: { label: 'SMTP Read Timeout', kind: 'integer', unit: 'ms', min: 1000, max: 120000, badge: 'Runtime' },
  notification_outlook_write_timeout_ms: { label: 'SMTP Write Timeout', kind: 'integer', unit: 'ms', min: 1000, max: 120000, badge: 'Runtime' },
  notification_outlook_tenant_id: { label: 'Azure AD Tenant ID (Ref.)', kind: 'text', badge: 'Reference' },
  notification_outlook_client_id: { label: 'Azure AD Client ID (Ref.)', kind: 'text', badge: 'Reference' },
  notification_outlook_client_secret: { label: 'Azure AD Client Secret (Ref.)', kind: 'password', allowBlank: true, badge: 'Reference' },

  // SMS Gateway
  notification_sms_enabled: { label: 'SMS Dispatch Enabled', kind: 'boolean', badge: 'Runtime' },
  notification_sms_provider: {
    label: 'SMS Provider',
    kind: 'select',
    badge: 'Runtime',
    options: [
      { value: 'DASHEN_DATAPOWER', label: 'DASHEN_DATAPOWER — Live OAuth 2.0' },
      { value: 'SIMULATOR', label: 'SIMULATOR — No External Call' },
      { value: 'ETHIO_TELECOM_REST', label: 'ETHIO_TELECOM_REST — Simulated Stub' },
      { value: 'TWILIO_REST', label: 'TWILIO_REST — Simulated Stub' },
      { value: 'HTTP_GATEWAY', label: 'HTTP_GATEWAY — Simulated Stub' },
    ],
  },
  notification_sms_token_url: { label: 'OAuth Token URL', kind: 'url', placeholder: 'https://...', badge: 'Runtime' },
  notification_sms_api_url: { label: 'SMS Send API URL', kind: 'url', placeholder: 'https://...', badge: 'Runtime' },
  notification_sms_scope: { label: 'OAuth Scope', kind: 'text', placeholder: 'DASHEN', badge: 'Runtime' },
  notification_sms_send_for: { label: 'Application Tag (sendFor)', kind: 'text', placeholder: 'CBAIMS', badge: 'Runtime' },
  notification_sms_sender_id: { label: 'SMS Sender ID', kind: 'text', placeholder: 'CBAIMS', badge: 'Runtime' },
  notification_sms_client_id: { label: 'OAuth Client ID', kind: 'text', allowBlank: true, placeholder: 'Client ID or env var', badge: 'Runtime' },
  notification_sms_client_secret: { label: 'OAuth Client Secret', kind: 'password', allowBlank: true, helper: 'Leave blank to keep the currently stored secret.', badge: 'Runtime' },
  notification_sms_challenge_algo: {
    label: 'OAuth Challenge Algorithm',
    kind: 'select',
    badge: 'Runtime',
    options: [
      { value: 'S256', label: 'S256' },
      { value: 'PLAIN', label: 'PLAIN' },
    ],
  },
  notification_sms_phone_format: {
    label: 'Phone Normalization Format',
    kind: 'select',
    badge: 'Runtime',
    options: [
      { value: '+251', label: '+251 — International (+2519...)' },
      { value: '251', label: '251 — Country Code Without Plus' },
      { value: '09', label: '09 — Local Ethiopian Format' },
    ],
  },
  notification_sms_timeout_ms: { label: 'SMS API Timeout', kind: 'integer', unit: 'ms', min: 1000, max: 120000, badge: 'Runtime' },
  notification_sms_max_concat_parts: { label: 'Max SMS Parts', kind: 'integer', unit: 'parts', min: 1, max: 10, badge: 'Runtime' },

  // Security & Sessions
  session_timeout_minutes: { label: 'Idle Session Timeout (Minutes)', kind: 'integer', unit: 'min', min: 1, max: 1440, badge: 'Runtime' },
  session_timeout_seconds: { label: 'Idle Session Timeout (Seconds)', kind: 'integer', unit: 'sec', min: 15, max: 86400, badge: 'Runtime' },
  session_retention_days: { label: 'Expired Session Retention', kind: 'integer', unit: 'days', min: 1, max: 3650, badge: 'Runtime' },
  max_login_failed_attempts: { label: 'Max Failed Login Attempts', kind: 'integer', unit: 'attempts', min: 1, max: 50, badge: 'Runtime' },
  account_lockout_duration_minutes: { label: 'Account Lockout Duration', kind: 'integer', unit: 'min', min: 1, max: 1440, badge: 'Runtime' },
  password_min_length: { label: 'Password Minimum Length', kind: 'integer', unit: 'chars', min: 6, max: 128, badge: 'Runtime' },
  password_require_alpha: { label: 'Require Letters (A-Z / a-z)', kind: 'boolean', badge: 'Runtime' },
  password_require_digit: { label: 'Require Digits (0-9)', kind: 'boolean', badge: 'Runtime' },
  password_require_uppercase: { label: 'Require Uppercase (A-Z)', kind: 'boolean', badge: 'Runtime' },
  password_require_special: { label: 'Require Special Character', kind: 'boolean', badge: 'Runtime' },
  password_expiry_days: { label: 'Password Expiry Period', kind: 'integer', unit: 'days', min: 1, max: 3650, badge: 'Runtime' },
  password_history_count: { label: 'Password History Count', kind: 'integer', unit: 'pwds', min: 0, max: 24, badge: 'Runtime' },
  password_reset_token_validity_minutes: { label: 'Reset Token Validity', kind: 'integer', unit: 'min', min: 1, max: 1440, badge: 'Runtime' },
  trusted_proxies: { label: 'Trusted Reverse Proxies', kind: 'csv', placeholder: '127.0.0.1,::1,localhost', badge: 'Runtime' },

  // Integrations (CBS & DMS)
  cbs_integration_mode: {
    label: 'CBS Integration Mode',
    kind: 'select',
    badge: 'Runtime',
    options: [
      { value: 'REAL', label: 'REAL — Live CBS Views' },
      { value: 'SIMULATOR', label: 'SIMULATOR — Internal Test Data' },
    ],
  },
  cbs_sync_mode: {
    label: 'CBS Sync Mode',
    kind: 'select',
    badge: 'Runtime',
    options: [
      { value: 'Manual', label: 'Manual — On-Demand Only' },
      { value: 'Scheduled', label: 'Scheduled — Automatic Interval' },
    ],
  },
  cbs_sync_interval_minutes: { label: 'CBS Sync Interval', kind: 'integer', unit: 'min', min: 1, max: 1440, badge: 'Runtime' },
  dms_integration_mode: {
    label: 'DMS Storage Provider',
    kind: 'select',
    badge: 'Runtime',
    options: [
      { value: 'Local_Object_Store', label: 'Local_Object_Store — Local Vault' },
      { value: 'Alfresco_DMS', label: 'Alfresco_DMS — Enterprise Alfresco' },
    ],
  },

  // Legacy / Superseded DB Keys
  insurance_coverage_threshold: { label: 'Coverage Threshold (Legacy)', kind: 'percentage', unit: '%', badge: 'Legacy', helper: 'Superseded by min_coverage_adequacy_pct.' },
  coverage_threshold_percentage: { label: 'Coverage Threshold % (Legacy)', kind: 'percentage', unit: '%', badge: 'Legacy', helper: 'Superseded by min_coverage_adequacy_pct.' },
  min_policy_validity_period: { label: 'Min Policy Validity (Legacy)', kind: 'integer', unit: 'days', badge: 'Legacy', helper: 'Superseded by minimum_policy_validity_days.' },
  min_policy_validity_term_loan_years: { label: 'Term Loan Min Years (Legacy)', kind: 'integer', unit: 'years', badge: 'Legacy', helper: 'Superseded by minimum_policy_validity_days.' },
  doc_expiry_warning_period: { label: 'Doc Warning Period (Legacy)', kind: 'integer', unit: 'days', badge: 'Legacy', helper: 'Superseded by document_expiry_warning_days.' },
  staff_reminder_intervals: { label: 'Staff Reminder Intervals (Legacy)', kind: 'text', badge: 'Legacy', helper: 'Superseded by Reminder Schedules tab.' },
  reminder_intervals_working_days: { label: 'Reminder Intervals (Legacy)', kind: 'text', badge: 'Legacy', helper: 'Superseded by Reminder Schedules tab.' },
  max_staff_notifications_per_day: { label: 'Max Staff Notifs/Day (Legacy)', kind: 'integer', unit: 'msgs', badge: 'Legacy', helper: 'Superseded by max_reminder_notifications_per_recipient_per_day.' },
  customer_notification_frequency: { label: 'Customer Frequency (Legacy)', kind: 'integer', unit: 'days', badge: 'Legacy', helper: 'Superseded by Reminder Schedules tab.' },
  escalation_timelines: { label: 'Escalation SLA Hours (Legacy)', kind: 'integer', unit: 'hrs', badge: 'Legacy', helper: 'Superseded by escalation_* keys.' },
  escalation_level_1_days: { label: 'Escalation Level 1 (Legacy)', kind: 'integer', unit: 'days', badge: 'Legacy', helper: 'Superseded by escalation_first_days_before_expiry.' },
};

function getParamFieldSpec(paramKey: string, paramType?: string, paramValue?: string): ParamFieldSpec {
  const key = (paramKey || '').trim().toLowerCase();
  if (PARAM_FIELD_SPECS[key]) return PARAM_FIELD_SPECS[key];
  const t = (paramType || '').toLowerCase();
  if (t === 'password' || key.endsWith('_password') || key.includes('secret')) {
    return { label: paramKey, kind: 'password', allowBlank: true, badge: 'Configured' };
  }
  if (t === 'boolean') return { label: paramKey, kind: 'boolean', badge: 'Configured' };
  if (t === 'percentage' || key.endsWith('_pct')) return { label: paramKey, kind: 'percentage', unit: '%', min: 0.01, max: 100, step: 0.01, badge: 'Configured' };
  if (t === 'integer' || t === 'numeric' || t === 'number' || t === 'duration' || t.includes('days')) {
    return { label: paramKey, kind: 'integer', min: 0, badge: 'Configured' };
  }
  if (t === 'email') return { label: paramKey, kind: 'email', badge: 'Configured' };
  if (t === 'url') return { label: paramKey, kind: 'url', badge: 'Configured' };
  if (['true', 'false'].includes((paramValue || '').toLowerCase()) && key.includes('enabled')) {
    return { label: paramKey, kind: 'boolean', badge: 'Configured' };
  }
  return { label: paramKey, kind: 'text', badge: 'Configured' };
}

function normalizeBoolValue(val?: string): 'true' | 'false' {
  const v = (val || '').trim().toLowerCase();
  return ['true', '1', 'yes', 'y'].includes(v) ? 'true' : 'false';
}

interface ParamGroupDef {
  id: string;
  label: string;
  icon: React.ComponentType<{ className?: string }>;
  keys?: string[];
  prefixes?: string[];
  defaultCollapsed?: boolean;
}

const SYSTEM_PARAM_GROUPS: ParamGroupDef[] = [
  {
    id: 'insurance',
    label: 'Insurance Policy & Coverage',
    icon: Shield,
    keys: [
      'minimum_policy_validity_days',
      'maximum_policy_validity_days',
      'policy_expiry_grace_period_days',
      'policy_expiring_status_days',
      'min_coverage_adequacy_pct',
      'max_insurer_concentration_pct',
      'insurance_adequacy_formula_mode',
      'approved_insurer_required',
      'collateral_release_margin_pct',
    ],
  },
  {
    id: 'documents_controls',
    label: 'Documents & Controls',
    icon: FileCheck,
    keys: [
      'mandatory_document_rules_enabled',
      'document_expiry_warning_days',
      'dual_control_strict_mode',
      'default_currency',
      'charge_deduction_basis',
      'exception_scan_enabled',
      'exception_scan_interval_minutes',
      'exception_sla_days_critical',
      'exception_sla_days_high',
      'exception_sla_days_medium',
      'exception_sla_days_low',
    ],
  },
  {
    id: 'reminders_escalations',
    label: 'Reminders & Escalations',
    icon: Bell,
    keys: [
      'reminder_scheduler_enabled',
      'reminder_scheduler_interval_minutes',
      'max_reminder_notifications_per_recipient_per_day',
      'escalation_first_days_before_expiry',
      'escalation_second_days_before_expiry',
      'escalation_overdue_start_days',
      'escalation_overdue_interval_days',
      'notification_max_retries',
      'reminder_continuation_interval_working_days',
      'customer_notification_start_days',
      'customer_notification_frequency_days',
    ],
  },
  {
    id: 'email_outlook',
    label: 'Email (Outlook / SMTP)',
    icon: Mail,
    prefixes: ['notification_outlook_'],
  },
  {
    id: 'sms_gateway',
    label: 'SMS Gateway',
    icon: Send,
    prefixes: ['notification_sms_'],
  },
  {
    id: 'security_sessions',
    label: 'Security & Sessions',
    icon: Lock,
    keys: [
      'session_timeout_minutes',
      'session_timeout_seconds',
      'session_retention_days',
      'max_login_failed_attempts',
      'account_lockout_duration_minutes',
      'password_min_length',
      'password_require_alpha',
      'password_require_digit',
      'password_require_uppercase',
      'password_require_special',
      'password_expiry_days',
      'password_history_count',
      'password_reset_token_validity_minutes',
      'trusted_proxies',
    ],
  },
  {
    id: 'integrations',
    label: 'Integrations (CBS & DMS)',
    icon: Database,
    keys: [
      'cbs_integration_mode',
      'cbs_sync_mode',
      'cbs_sync_interval_minutes',
      'dms_integration_mode',
    ],
    prefixes: ['cbs_', 'dms_'],
  },
  {
    id: 'legacy',
    label: 'Legacy / Superseded Keys',
    icon: AlertCircle,
    defaultCollapsed: true,
    keys: [
      'insurance_coverage_threshold',
      'coverage_threshold_percentage',
      'min_policy_validity_period',
      'min_policy_validity_term_loan_years',
      'doc_expiry_warning_period',
      'staff_reminder_intervals',
      'reminder_intervals_working_days',
      'max_staff_notifications_per_day',
      'customer_notification_frequency',
      'escalation_timelines',
      'escalation_level_1_days',
    ],
  },
];

const OTHER_PARAM_GROUP: ParamGroupDef = {
  id: 'other',
  label: 'Other Parameters',
  icon: Sliders,
};

function resolveParamGroup(paramKey: string): ParamGroupDef {
  const key = (paramKey || '').trim().toLowerCase();
  for (const group of SYSTEM_PARAM_GROUPS) {
    if (group.keys?.includes(key)) return group;
    if (group.prefixes?.some((p) => key.startsWith(p))) return group;
  }
  return OTHER_PARAM_GROUP;
}

interface AdminPortalProps {
  activeTab?: AdminTabId;
  onTabChange?: (tab: AdminTabId) => void;
  segments: BusinessSegment[];
  branches: Branch[];
  permissions: RolePermission[];
  approvalConfigs: ApprovalHierarchyConfig[];
  reminderSchedules: ReminderSchedule[];
  scheduledReports: ScheduledReport[];
  insurers: ApprovedInsurer[];
  taxonomies: CollateralTaxonomy[];
  mandatoryDocRules: MandatoryDocumentRule[];
  holidayCalendars: HolidayCalendar[];
  systemParameters: SystemParameter[];
  allUsers: any[];
  currentUser: UserSession;
  onSaveSegment: (seg: Partial<BusinessSegment>) => Promise<void>;
  onToggleSegmentStatus: (id: string, active: boolean) => Promise<void>;
  onSavePermissionsBatch: (perms: RolePermission[]) => Promise<void>;
  onSaveUser: (user: any) => Promise<void>;
  onToggleUserStatus: (userId: string, active: boolean) => Promise<void>;
  onSaveBranch: (branch: Partial<Branch>) => Promise<void>;
  onSaveApprovalConfig: (config: Partial<ApprovalHierarchyConfig>) => Promise<void>;
  onSaveReminderSchedule: (schedule: Partial<ReminderSchedule>) => Promise<void>;
  onSaveParameter: (param: Partial<SystemParameter>) => Promise<void>;
  onSaveInsurer: (insurer: Partial<ApprovedInsurer>) => Promise<void>;
  onSaveTaxonomy: (tax: Partial<CollateralTaxonomy>) => Promise<void>;
  onToggleTaxonomyStatus?: (id: string, active: boolean) => Promise<void>;
  onSaveMandatoryDocRule: (rule: Partial<MandatoryDocumentRule>) => Promise<void>;
  onDeleteMandatoryDocRule?: (id: string) => Promise<void>;
  onDeleteAllMandatoryDocRules?: () => Promise<void>;
  onSaveHoliday: (holiday: Partial<HolidayCalendar>) => Promise<void>;
  onDeleteHoliday?: (id: string) => Promise<void>;
}

const EXCEPTION_TYPE_OPTIONS = [
  'Missing Mandatory Document',
  'Capacity Overflow',
  'Missing Insurance',
  'Expired Policy',
  'Underinsured Collateral',
  'Renewal Delay',
  'Stale Valuation',
  'Policy Inconsistency',
  'Document Nearing Expiry',
  'All',
];

const inferOrgLevelFromRole = (role: string): 'BRANCH' | 'DISTRICT' | 'HEAD_OFFICE' => {
  const r = (role || '').toUpperCase();
  if (['DISTDIR', 'SRMGMT'].includes(r)) return 'DISTRICT';
  if (['EXEC', 'HODEPT', 'RISK', 'COMPLIANCE'].includes(r)) return 'HEAD_OFFICE';
  return 'BRANCH';
};

export const AdminPortal: React.FC<AdminPortalProps> = ({
  activeTab: controlledActiveTab,
  onTabChange,
  segments = [],
  branches = [],
  permissions = [],
  approvalConfigs = [],
  reminderSchedules = [],
  scheduledReports = [],
  insurers = [],
  taxonomies = [],
  mandatoryDocRules = [],
  holidayCalendars = [],
  systemParameters = [],
  allUsers = [],
  currentUser,
  onSaveSegment,
  onToggleSegmentStatus,
  onSavePermissionsBatch,
  onSaveUser,
  onToggleUserStatus,
  onSaveBranch,
  onSaveApprovalConfig,
  onSaveReminderSchedule,
  onSaveParameter,
  onSaveInsurer,
  onSaveTaxonomy,
  onToggleTaxonomyStatus,
  onSaveMandatoryDocRule,
  onDeleteMandatoryDocRule,
  onDeleteAllMandatoryDocRules,
  onSaveHoliday,
  onDeleteHoliday,
}) => {
  const [internalActiveTab, setInternalActiveTab] = useState<AdminTabId>(controlledActiveTab || 'overview');
  const activeTab: AdminTabId = controlledActiveTab ?? internalActiveTab;
  const setActiveTab = (tab: AdminTabId) => {
    setInternalActiveTab(tab);
    if (onTabChange) onTabChange(tab);
  };

  // Organizational Hierarchy, CBS Mappings, Portfolio Matrix State
  const [orgUnits, setOrgUnits] = useState<OrganizationalUnit[]>([]);
  const [cbsBranchMappings, setCbsBranchMappings] = useState<CbsBranchMapping[]>([]);
  const [cbsSegmentMappings, setCbsSegmentMappings] = useState<CbsSegmentMapping[]>([]);
  const [portfolioAssignments, setPortfolioAssignments] = useState<PortfolioAssignment[]>([]);
  const [unassignedRecords, setUnassignedRecords] = useState<UnassignedRecord[]>([]);
  const [impactPreview, setImpactPreview] = useState<ImpactPreview | null>(null);
  const [taxonomySearch, setTaxonomySearch] = useState('');
  const [loadingOrgData, setLoadingOrgData] = useState(false);
  const [showReassignModal, setShowReassignModal] = useState(false);
  const [reassignForm, setReassignForm] = useState<{ entityType: string; entityId: string; newMakerId: string; newCheckerId: string; reason: string }>({
    entityType: 'CUSTOMER',
    entityId: '',
    newMakerId: '',
    newCheckerId: '',
    reason: '',
  });

  const loadOrgAndMappingData = async () => {
    setLoadingOrgData(true);
    try {
      const [ou, cbm, csm, pa, ur] = await Promise.all([
        cimsApi.getOrgUnits().catch(() => []),
        cimsApi.getCbsBranchMappings().catch(() => []),
        cimsApi.getCbsSegmentMappings().catch(() => []),
        cimsApi.getPortfolioAssignments().catch(() => []),
        cimsApi.getUnassignedRecords().catch(() => []),
      ]);
      setOrgUnits(ou || []);
      setCbsBranchMappings(cbm || []);
      setCbsSegmentMappings(csm || []);
      setPortfolioAssignments(pa || []);
      setUnassignedRecords(ur || []);
    } catch (err) {
      console.warn('Failed to load org and mapping data:', err);
    } finally {
      setLoadingOrgData(false);
    }
  };

  useEffect(() => {
    loadOrgAndMappingData();
  }, []);

  // Coverage Rules State (BR-18 Credit Policy)
  const [coverageRules, setCoverageRules] = useState<InsuranceCoverageRule[]>([]);
  const [loadingCoverageRules, setLoadingCoverageRules] = useState(false);
  const [showCoverageRuleModal, setShowCoverageRuleModal] = useState(false);
  const [editingCoverageRule, setEditingCoverageRule] = useState<Partial<InsuranceCoverageRule> | null>(null);
  const [coverageRuleSaving, setCoverageRuleSaving] = useState(false);

  const loadCoverageRules = async () => {
    setLoadingCoverageRules(true);
    try {
      const list = await cimsApi.getInsuranceCoverageRules();
      const normalized = (list || []).map((r: any) => ({
        ...r,
        ruleCode: r.ruleCode || r.id,
        businessSegment: r.businessSegment || r.customerSegment || 'All',
        customerSegment: r.businessSegment || r.customerSegment || 'All',
        requiredCoveragePercentage: r.requiredCoveragePercentage ?? r.requiredCoveragePct ?? 100,
        requiredCoveragePct: r.requiredCoveragePercentage ?? r.requiredCoveragePct ?? 100,
        overInsuranceTolerancePct: r.overInsuranceTolerancePct ?? 10,
        active: r.status ? r.status.toLowerCase() === 'active' : r.active !== false,
        approvalStatus: r.creditPolicyApproved ? 'Approved' : (r.status === 'Pending Approval' ? 'Pending Approval' : (r.approvalStatus || 'Pending Approval')),
      }));
      setCoverageRules(normalized);
    } catch (err) {
      console.warn('Failed to load coverage rules:', err);
    } finally {
      setLoadingCoverageRules(false);
    }
  };

  useEffect(() => {
    if (activeTab === 'coverage-rules') {
      void loadCoverageRules();
    }
  }, [activeTab]);

  const handleSaveCoverageRule = async () => {
    if (!editingCoverageRule) return;
    setCoverageRuleSaving(true);
    setModalError(null);
    try {
      if (!editingCoverageRule.collateralType?.trim()) {
        setModalError('Collateral Type is mandatory.');
        setCoverageRuleSaving(false);
        return;
      }
      const covPct = editingCoverageRule.requiredCoveragePercentage ?? editingCoverageRule.requiredCoveragePct;
      if (covPct === undefined || covPct === '' as any || Number(covPct) <= 0 || Number(covPct) > 200) {
        setModalError('Required coverage percentage must be greater than 0% and at most 200%.');
        setCoverageRuleSaving(false);
        return;
      }
      const rawTol = editingCoverageRule.overInsuranceTolerancePct;
      const tolPct = rawTol === undefined || rawTol === null || rawTol === '' as any ? 10 : Number(rawTol);
      if (Number.isNaN(tolPct) || tolPct < 0 || tolPct > 200) {
        setModalError('Over-insurance tolerance percentage must be between 0% and 200%.');
        setCoverageRuleSaving(false);
        return;
      }
      const wantActive = editingCoverageRule.active !== false;
      const segVal = (editingCoverageRule.businessSegment || editingCoverageRule.customerSegment || 'All').trim();
      const normalizedSeg = segVal.toUpperCase() === 'ALL' ? 'All' : segVal;
      const requestedStatus = wantActive
        ? (editingCoverageRule.approvalStatus === 'Pending Approval' ? 'Pending Approval' : 'Active')
        : 'Inactive';

      const ruleToSave = {
        ...editingCoverageRule,
        id: editingCoverageRule.id || editingCoverageRule.ruleCode || undefined,
        collateralType: editingCoverageRule.collateralType.trim(),
        businessSegment: normalizedSeg,
        customerSegment: normalizedSeg,
        requiredCoveragePercentage: Number(covPct),
        requiredCoveragePct: Number(covPct),
        overInsuranceTolerancePct: tolPct,
        status: requestedStatus,
        creditPolicyApproved: requestedStatus === 'Active',
        effectiveTo: editingCoverageRule.effectiveTo?.trim() || '',
      };
      await cimsApi.saveInsuranceCoverageRule(ruleToSave);
      await loadCoverageRules();
      setShowCoverageRuleModal(false);
      setEditingCoverageRule(null);
      showToast('Credit Policy Insurance Coverage Rule saved and activated.');
    } catch (err: any) {
      setModalError(err?.message || 'Failed to save coverage rule');
    } finally {
      setCoverageRuleSaving(false);
    }
  };

  const handleApproveCoverageRule = async (ruleId: string) => {
    try {
      await cimsApi.approveInsuranceCoverageRule(ruleId);
      await loadCoverageRules();
      showToast('Coverage rule approved and activated.');
    } catch (err: any) {
      showToast(err?.message || 'Failed to approve coverage rule');
    }
  };

  const handleToggleCoverageRule = async (ruleId: string) => {
    try {
      await cimsApi.toggleInsuranceCoverageRule(ruleId);
      await loadCoverageRules();
      showToast('Coverage rule active status updated.');
    } catch (err: any) {
      showToast(err?.message || 'Failed to toggle rule');
    }
  };

  // Health and Trigger state
  const [healthData, setHealthData] = useState<{ status: string; healthyCount: number; warningCount: number; warnings: string[]; healthyChecks: string[] } | null>(null);
  const [runningReminders, setRunningReminders] = useState(false);
  const [runtimeData, setRuntimeData] = useState<any>(null);
  const [runtimeLoading, setRuntimeLoading] = useState(false);
  const [calendarDate, setCalendarDate] = useState('2026-09-11');
  const [calendarResult, setCalendarResult] = useState<any>(null);
  const [templates, setTemplates] = useState<NotificationTemplate[]>([]);
  const [templateDraft, setTemplateDraft] = useState<NotificationTemplate | null>(null);
  const [templatePreview, setTemplatePreview] = useState('');
  const [usageMap, setUsageMap] = useState<Record<string, string>>({});
  const [dependencyHealth, setDependencyHealth] = useState<any>(null);
  const [districts, setDistricts] = useState<any[]>([]);
  const [orgDistricts, setOrgDistricts] = useState<any[]>([]);
  const [runningEscalations, setRunningEscalations] = useState(false);
  const [scanningExceptions, setScanningExceptions] = useState(false);
  const [modalError, setModalError] = useState<string | null>(null);
  const [modalSaving, setModalSaving] = useState(false);
  const [paramSearch, setParamSearch] = useState('');
  const [userSearch, setUserSearch] = useState('');

  const loadRuntimeData = React.useCallback(async () => {
    setRuntimeLoading(true);
    try {
      const [runtime, templateRows, usage, dependencies, districtRows, orgDistrictRows] = await Promise.all([
        cimsApi.getAdminRuntimeConfiguration(),
        cimsApi.getNotificationTemplates(),
        cimsApi.getConfigurationUsage(),
        cimsApi.getDependencyHealth(),
        cimsApi.getDistricts().catch(() => []),
        cimsApi.getOrgDistricts().catch(() => []),
      ]);
      setRuntimeData(runtime);
      setTemplates(templateRows || []);
      setUsageMap(usage || {});
      setDependencyHealth(dependencies || null);
      if (districtRows && districtRows.length > 0) setDistricts(districtRows);
      if (orgDistrictRows && orgDistrictRows.length > 0) setOrgDistricts(orgDistrictRows);
    } catch (error: any) {
      showToast(error?.message || 'Unable to load runtime configuration.');
    } finally {
      setRuntimeLoading(false);
    }
  }, []);

  const executeModalSave = async (saveFn: () => Promise<void>, successToast: string, closeModalFn: () => void) => {
    setModalError(null);
    setModalSaving(true);
    try {
      await saveFn();
      closeModalFn();
      showToast(successToast);
    } catch (err: any) {
      setModalError(err?.message || 'Operation failed. Please verify the submitted data.');
    } finally {
      setModalSaving(false);
    }
  };

  React.useEffect(() => {
    loadRuntimeData();
  }, [loadRuntimeData, systemParameters, reminderSchedules, holidayCalendars]);

  React.useEffect(() => {
    cimsApi.getAdminHealth().then(data => setHealthData(data)).catch(() => setHealthData(null));
  }, [systemParameters, reminderSchedules, holidayCalendars, templates.length]);

  const handleRunRemindersNow = async () => {
    setRunningReminders(true);
    try {
      const data = await cimsApi.runPolicyReminders(currentUser.userId || currentUser.username || 'SYSADMIN');
      showToast(data.message || `Dispatched ${data.dispatchedCount || 0} reminders successfully.`);
      await loadRuntimeData();
    } catch (e: any) {
      showToast(e?.message || 'Reminder execution failed.');
    } finally {
      setRunningReminders(false);
    }
  };

  const handleRunEscalations = async () => {
    setRunningEscalations(true);
    try {
      const data = await cimsApi.runRenewalEscalations(currentUser.userId || currentUser.username || 'SYSADMIN');
      showToast(`Renewal escalation completed: ${data.escalatedCount || 0} notification(s).`);
    } catch (e: any) { showToast(e?.message || 'Escalation run failed.'); }
    finally { setRunningEscalations(false); }
  };

  const handleScanExceptions = async () => {
    setScanningExceptions(true);
    try {
      await cimsApi.scanExceptionsNow(currentUser.userId || currentUser.username || 'SYSADMIN');
      showToast('Portfolio exception scan completed.');
    } catch (e: any) { showToast(e?.message || 'Exception scan failed.'); }
    finally { setScanningExceptions(false); }
  };

  // Success message toast
  const [toastMessage, setToastMessage] = useState<string | null>(null);
  const showToast = (msg: string) => {
    setToastMessage(msg);
    setTimeout(() => setToastMessage(null), 3500);
  };

  // --- Segments State ---
  const [showSegmentModal, setShowSegmentModal] = useState(false);
  const [editingSegment, setEditingSegment] = useState<Partial<BusinessSegment> | null>(null);

  // --- Users State ---
  const [showUserModal, setShowUserModal] = useState(false);
  const [editingUser, setEditingUser] = useState<any | null>(null);
  const [showSendEmailModal, setShowSendEmailModal] = useState(false);
  const [selectedEmailUser, setSelectedEmailUser] = useState<any | null>(null);
  const [emailSubject, setEmailSubject] = useState('');
  const [emailBody, setEmailBody] = useState('');
  const [emailSending, setEmailSending] = useState(false);
  const [emailResult, setEmailResult] = useState<any | null>(null);
  const [emailError, setEmailError] = useState<string>('');

  // --- Branches State ---
  const [showBranchModal, setShowBranchModal] = useState(false);
  const [editingBranch, setEditingBranch] = useState<Partial<Branch> | null>(null);

  // --- Approval Config State ---
  const [showApprovalModal, setShowApprovalModal] = useState(false);
  const [editingApproval, setEditingApproval] = useState<Partial<ApprovalHierarchyConfig> | null>(null);

  // --- Reminder Schedule State ---
  const [showReminderModal, setShowReminderModal] = useState(false);
  const [editingReminder, setEditingReminder] = useState<Partial<ReminderSchedule> | null>(null);
  const [reminderOffsetInput, setReminderOffsetInput] = useState<string>('15');
  const [reminderRecurrenceInput, setReminderRecurrenceInput] = useState<string>('1');

  const openReminderEditor = (sched?: Partial<ReminderSchedule>) => {
    setModalError(null);
    const initial: Partial<ReminderSchedule> = sched ? { ...sched } : {
      name: '',
      daysBeforeExpiry: 15,
      offsetDays: 15,
      offsetUnit: 'DAYS',
      timezone: 'Africa/Addis_Ababa',
      expiryReferenceTime: '17:00',
      channelsJson: '["Email","SMS"]',
      recipientRolesJson: '["RM","RO","BRMGR"]',
      active: true,
      audience: 'Staff',
      triggerBasis: 'Before Expiry',
      dayType: 'Working Day',
      recurrence: 'One-time',
      recurrenceInterval: 1,
      recurrenceUnit: 'ONE_TIME',
      continueUntil: 'Renewed',
    };
    const rawOffset = initial.offsetDays ?? initial.daysBeforeExpiry ?? 15;
    const rawRec = initial.recurrenceInterval ?? (initial.recurrence?.includes('15') ? 15 : 1);
    if (!initial.recurrenceUnit) {
      initial.recurrenceUnit = (!initial.recurrence || initial.recurrence === 'One-time') ? 'ONE_TIME'
        : (initial.recurrence.includes('Minute') ? 'MINUTES' : (initial.dayType === 'Calendar Day' ? 'CALENDAR_DAYS' : 'DAYS'));
    }
    setEditingReminder(initial);
    setReminderOffsetInput(String(rawOffset));
    setReminderRecurrenceInput(String(rawRec));
    setShowReminderModal(true);
  };

  // --- Insurers State ---
  const [showInsurerModal, setShowInsurerModal] = useState(false);
  const [editingInsurer, setEditingInsurer] = useState<Partial<ApprovedInsurer> | null>(null);

  // --- Taxonomy State ---
  const [showTaxonomyModal, setShowTaxonomyModal] = useState(false);
  const [editingTaxonomy, setEditingTaxonomy] = useState<Partial<CollateralTaxonomy> | null>(null);

  // --- Doc Rules State ---
  const [showDocRuleModal, setShowDocRuleModal] = useState(false);
  const [editingDocRule, setEditingDocRule] = useState<Partial<MandatoryDocumentRule> | null>(null);
  const [docRuleScopeFilter, setDocRuleScopeFilter] = useState<'ALL' | 'COLLATERAL' | 'INSURANCE'>('ALL');

  // --- System Parameters State ---
  const [showParamModal, setShowParamModal] = useState(false);
  const [editingParam, setEditingParam] = useState<Partial<SystemParameter> | null>(null);
  const [editingParamHasSecret, setEditingParamHasSecret] = useState(false);
  const [showParamSecret, setShowParamSecret] = useState(false);
  const [paramGroupFilter, setParamGroupFilter] = useState<string>('ALL');
  const [collapsedParamGroups, setCollapsedParamGroups] = useState<Record<string, boolean>>({ legacy: true });
  const [cbsMode, setCbsMode] = useState<'REAL' | 'SIMULATOR'>('REAL');
  const [cbsModeSwitching, setCbsModeSwitching] = useState(false);

  const loadCbsMode = async () => {
    try {
      const st = await cimsApi.fetchCbsSyncStatus();
      const m = (st?.cbsMode || 'REAL').toUpperCase();
      setCbsMode(m === 'SIMULATOR' ? 'SIMULATOR' : 'REAL');
    } catch {
      const paramMode = systemParameters.find((p) => p.paramKey === 'cbs_integration_mode')?.paramValue?.toUpperCase();
      if (paramMode === 'SIMULATOR' || paramMode === 'REAL') {
        setCbsMode(paramMode);
      }
    }
  };

  useEffect(() => {
    loadCbsMode();
  }, [systemParameters]);

  const handleSwitchCbsMode = async (targetMode: 'REAL' | 'SIMULATOR') => {
    if (currentUser?.role !== 'SYSADMIN' || cbsMode === targetMode) return;
    setCbsModeSwitching(true);
    setModalError(null);
    try {
      await cimsApi.setCbsMode(targetMode);
      setCbsMode(targetMode);
    } catch (err: any) {
      setModalError(err?.message || 'Failed to switch CBS integration mode.');
    } finally {
      setCbsModeSwitching(false);
    }
  };

  // --- Holidays State ---
  const [showHolidayModal, setShowHolidayModal] = useState(false);
  const [editingHoliday, setEditingHoliday] = useState<Partial<HolidayCalendar> | null>(null);

  // --- AD Access Requests State ---
  const [adminAccessRequests, setAdminAccessRequests] = useState<AccessRequestDto[]>([]);
  const [accessReqStatusFilter, setAccessReqStatusFilter] = useState<string>('ALL');
  const [adStatusInfo, setAdStatusInfo] = useState<any>(null);
  const [loadingAccessAdmin, setLoadingAccessAdmin] = useState(false);

  const loadAccessAdminData = async (statusFilter = accessReqStatusFilter) => {
    setLoadingAccessAdmin(true);
    try {
      const [reqs, adSt] = await Promise.all([
        cimsApi.getAdminAccessRequests(statusFilter).catch(() => []),
        cimsApi.getAdStatus().catch(() => null),
      ]);
      setAdminAccessRequests(Array.isArray(reqs) ? reqs : []);
      setAdStatusInfo(adSt);
    } finally {
      setLoadingAccessAdmin(false);
    }
  };

  useEffect(() => {
    if (activeTab === 'access-requests') {
      loadAccessAdminData();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [activeTab]);

  // --- Permission Matrix Local Editable State ---
  const [localPermissions, setLocalPermissions] = useState<RolePermission[]>(permissions);
  const [selectedRoleFilter, setSelectedRoleFilter] = useState<string>('ALL');
  const [permSearch, setPermSearch] = useState('');
  const [savingPerms, setSavingPerms] = useState(false);

  const ALL_SCREENS = [
    'Dashboard', 'Customers', 'Facilities', 'Collateral', 'Insurance',
    'Approvals', 'Exceptions', 'Documents', 'Reports', 'Audit Trail',
    'Notifications', 'Administration', 'CBS Simulator'
  ];

  // Sync permissions if prop updates
  React.useEffect(() => {
    const fullMatrix: RolePermission[] = [];
    ALL_ROLES.forEach((role) => {
      ALL_SCREENS.forEach((screen) => {
        const found = permissions?.find(
          (p) => p.roleCode === role && p.screenName.toLowerCase() === screen.toLowerCase()
        );
        if (found) {
          fullMatrix.push(found);
        } else {
          fullMatrix.push({
            id: `perm-${role.toLowerCase()}-${screen.toLowerCase().replace(/\s+/g, '')}`,
            roleCode: role as any,
            screenName: screen,
            canView: role === 'SYSADMIN' || (screen !== 'Administration' && screen !== 'CBS Simulator'),
            canCreate: role === 'SYSADMIN' || ['RO', 'MGRCOLLDOC', 'COLLDOCOFF'].includes(role),
            canEdit: role === 'SYSADMIN' || ['RO', 'RM', 'BRMGR', 'HODEPT', 'DISTDIR', 'SRMGMT', 'MGRCOLLDOC', 'COLLDOCOFF'].includes(role),
            canApprove: ['RM', 'BRMGR', 'EXEC', 'SRMGMT', 'HODEPT', 'DISTDIR', 'RISK', 'MGRCOLLDOC'].includes(role),
            canDelete: role === 'SYSADMIN' || ['BRMGR', 'MGRCOLLDOC'].includes(role),
          });
        }
      });
    });
    setLocalPermissions(fullMatrix);
  }, [permissions]);

  const handleTogglePerm = (id: string, field: 'canView' | 'canCreate' | 'canEdit' | 'canApprove' | 'canDelete') => {
    setLocalPermissions((prev) =>
      prev.map((p) => (p.id === id ? { ...p, [field]: !p[field] } : p))
    );
  };

  const handleSaveAllPermissions = async () => {
    setSavingPerms(true);
    try {
      await onSavePermissionsBatch(localPermissions);
      showToast('Role permissions matrix saved successfully!');
    } finally {
      setSavingPerms(false);
    }
  };

  const filteredPermissions = localPermissions.filter((p) => {
    if (selectedRoleFilter !== 'ALL' && p.roleCode !== selectedRoleFilter) return false;
    if (permSearch && !p.screenName.toLowerCase().includes(permSearch.toLowerCase())) return false;
    return true;
  });

  return (
    <div className="p-6 space-y-6">
      {/* Toast Notification */}
      {toastMessage && (
        <div className="fixed top-5 right-5 z-50 bg-emerald-700 text-white px-4 py-3 rounded-lg shadow-xl flex items-center gap-2 text-xs font-semibold animate-fade-in">
          <CheckCircle className="w-4 h-4" />
          {toastMessage}
        </div>
      )}

      {/* Enterprise Admin Section Header */}
      {(() => {
        const meta = ADMIN_TAB_META[activeTab] || ADMIN_TAB_META.overview;
        const countByTab: Partial<Record<AdminTabId, number>> = {
          'org-hierarchy': orgUnits.length,
          'cbs-mappings': cbsBranchMappings.length,
          'portfolio-matrix': portfolioAssignments.length,
          segments: segments.length,
          users: allUsers.length,
          'access-requests': adminAccessRequests.length || undefined,
          permissions: localPermissions.length,
          branches: branches.length,
          'approval-configs': approvalConfigs.length,
          reminders: reminderSchedules.length,
          insurers: insurers.length,
          taxonomy: taxonomies.length,
          'doc-rules': mandatoryDocRules.length,
          templates: templates.length,
          parameters: systemParameters.length,
          holidays: holidayCalendars.length,
          'coverage-rules': coverageRules.length,
        };
        const siblingTabs = (Object.keys(ADMIN_TAB_META) as AdminTabId[]).filter(
          (id) => ADMIN_TAB_META[id].group === meta.group
        );
        const currentCount = countByTab[activeTab];
        return (
          <div className="bg-white rounded-xl border border-slate-200/90 shadow-xs overflow-hidden">
            <div className="px-5 py-4 flex flex-col md:flex-row md:items-center justify-between gap-4">
              <div className="flex items-start gap-3.5 min-w-0">
                <div className="w-10 h-10 rounded-xl bg-[#0B1220] text-[#D48806] flex items-center justify-center shrink-0 shadow-xs">
                  <Settings className="w-5 h-5" />
                </div>
                <div className="min-w-0">
                  <div className="flex items-center gap-2 text-[11px] font-semibold uppercase tracking-wider text-slate-500">
                    <span>Admin Console</span>
                    <span className="text-slate-300">/</span>
                    <span className="text-[#00205B]">{meta.group}</span>
                  </div>
                  <div className="flex items-center gap-2.5 mt-0.5 flex-wrap">
                    <h1 className="text-lg font-extrabold text-slate-900 tracking-tight">
                      {meta.title}
                    </h1>
                    {currentCount !== undefined && (
                      <span className="px-2 py-0.5 rounded-full text-[11px] font-bold bg-slate-100 text-slate-700 border border-slate-200 tabular-nums">
                        {currentCount}
                      </span>
                    )}
                  </div>
                  <p className="text-xs text-slate-500 mt-0.5">
                    {meta.description}
                  </p>
                </div>
              </div>
              {siblingTabs.length > 1 && (
                <div className="flex items-center gap-1.5 flex-wrap bg-slate-50 p-1 rounded-lg border border-slate-200/80 shrink-0">
                  {siblingTabs.map((tid) => {
                    const isCurrent = tid === activeTab;
                    const c = countByTab[tid];
                    return (
                      <button
                        key={tid}
                        type="button"
                        onClick={() => {
                          setActiveTab(tid);
                          if (tid === 'coverage-rules') loadCoverageRules();
                          if (tid === 'access-requests') loadAccessAdminData();
                        }}
                        className={`px-3 py-1.5 rounded-md text-xs font-semibold transition-all whitespace-nowrap flex items-center gap-1.5 cursor-pointer ${
                          isCurrent
                            ? 'bg-[#0B1220] text-white shadow-xs'
                            : 'text-slate-600 hover:text-slate-900 hover:bg-white'
                        }`}
                      >
                        <span>{ADMIN_TAB_META[tid].title.replace(' Matrix', '').replace(' Hierarchy', '')}</span>
                        {c !== undefined && (
                          <span className={`text-[10px] font-mono px-1.5 py-0 rounded-full tabular-nums ${
                            isCurrent ? 'bg-white/20 text-white' : 'bg-slate-200/80 text-slate-600'
                          }`}>
                            {c}
                          </span>
                        )}
                      </button>
                    );
                  })}
                </div>
              )}
            </div>
          </div>
        );
      })()}

      {/* --- Tab 0: Overview / Governance Control Center --- */}
      {activeTab === 'overview' && (
        <div className="space-y-6">
          <div className="flex flex-wrap gap-2 justify-end">
            <button onClick={handleRunRemindersNow} disabled={runningReminders} className="px-3 py-2 rounded-lg bg-[#00205B] text-white text-xs font-bold disabled:opacity-50">{runningReminders ? 'Running reminders…' : 'Run reminders now'}</button>
            <button onClick={handleRunEscalations} disabled={runningEscalations} className="px-3 py-2 rounded-lg border border-[#E2E8F0] bg-white text-xs font-bold disabled:opacity-50">{runningEscalations ? 'Escalating…' : 'Run renewal escalations'}</button>
            <button onClick={handleScanExceptions} disabled={scanningExceptions} className="px-3 py-2 rounded-lg border border-[#E2E8F0] bg-white text-xs font-bold disabled:opacity-50">{scanningExceptions ? 'Scanning…' : 'Scan exceptions now'}</button>
          </div>
          {/* Health & Diagnostic Banner */}
          <div className={`p-5 rounded-lg border flex flex-col md:flex-row justify-between items-start md:items-center gap-4 ${healthData?.status === 'HEALTHY' ? 'bg-emerald-50 border-emerald-200 text-emerald-900' : 'bg-amber-50 border-amber-200 text-amber-900'
            }`}>
            <div>
              <div className="flex items-center gap-2">
                <span className={`px-2.5 py-0.5 rounded text-xs font-bold ${healthData?.status === 'HEALTHY' ? 'bg-emerald-600 text-white' : 'bg-amber-600 text-white'
                  }`}>
                  {healthData?.status || 'HEALTHY'}
                </span>
                <h3 className="text-base font-bold">Runtime Configuration Health & System Diagnostics</h3>
              </div>
              <p className="text-xs mt-1 opacity-90">
                {healthData?.healthyChecks?.join(' • ') || 'All critical parameters active and synchronized.'}
              </p>
            </div>
            <div className="flex items-center gap-3">
              <button
                onClick={handleRunRemindersNow}
                disabled={runningReminders}
                className="px-4 py-2 bg-[#00205B] hover:bg-[#173F63] text-white text-xs font-bold rounded-lg shadow transition flex items-center gap-2"
              >
                <Clock className="w-4 h-4" />
                {runningReminders ? 'Evaluating Schedules...' : '⚡ Trigger Expiry Reminders'}
              </button>
            </div>
          </div>

          {/* Core Configuration Summary Grid */}
          <div className="grid grid-cols-1 md:grid-cols-3 lg:grid-cols-4 gap-4">
            <div className="cims-card p-4 flex flex-col justify-between">
              <div>
                <div className="flex items-center justify-between">
                  <span className="text-xs font-bold text-[#5B6472] uppercase">System Parameters</span>
                  <Sliders className="w-4 h-4 text-[#00205B]" />
                </div>
                <div className="text-2xl font-black text-[#00205B] mt-2">{systemParameters.length}</div>
                <p className="text-[11px] text-[#5B6472] mt-1">Live runtime thresholds & rules</p>
              </div>
              <button onClick={() => setActiveTab('parameters')} className="mt-3 text-xs font-bold text-[#00205B] hover:underline text-left">
                Configure Parameters →
              </button>
            </div>

            <div className="cims-card p-4 flex flex-col justify-between">
              <div>
                <div className="flex items-center justify-between">
                  <span className="text-xs font-bold text-[#5B6472] uppercase">Approved Insurers</span>
                  <Shield className="w-4 h-4 text-blue-700" />
                </div>
                <div className="text-2xl font-black text-[#00205B] mt-2">{insurers.length}</div>
                <p className="text-[11px] text-[#5B6472] mt-1">Underwriters & concentration caps</p>
              </div>
              <button onClick={() => setActiveTab('insurers')} className="mt-3 text-xs font-bold text-[#00205B] hover:underline text-left">
                Manage Insurers →
              </button>
            </div>

            <div className="cims-card p-4 flex flex-col justify-between">
              <div>
                <div className="flex items-center justify-between">
                  <span className="text-xs font-bold text-[#5B6472] uppercase">Approval Workflows</span>
                  <GitMerge className="w-4 h-4 text-purple-700" />
                </div>
                <div className="text-2xl font-black text-[#00205B] mt-2">{approvalConfigs.length}</div>
                <p className="text-[11px] text-[#5B6472] mt-1">Maker-Checker SLA hierarchies</p>
              </div>
              <button onClick={() => setActiveTab('approval-configs')} className="mt-3 text-xs font-bold text-[#00205B] hover:underline text-left">
                Configure Workflows →
              </button>
            </div>

            <div className="cims-card p-4 flex flex-col justify-between">
              <div>
                <div className="flex items-center justify-between">
                  <span className="text-xs font-bold text-[#5B6472] uppercase">Reminder Schedules</span>
                  <Bell className="w-4 h-4 text-amber-700" />
                </div>
                <div className="text-2xl font-black text-[#00205B] mt-2">{reminderSchedules.length}</div>
                <p className="text-[11px] text-[#5B6472] mt-1">Working-day pre-expiry alerts</p>
              </div>
              <button onClick={() => setActiveTab('reminders')} className="mt-3 text-xs font-bold text-[#00205B] hover:underline text-left">
                Configure Reminders →
              </button>
            </div>

            <div className="cims-card p-4 flex flex-col justify-between">
              <div>
                <div className="flex items-center justify-between">
                  <span className="text-xs font-bold text-[#5B6472] uppercase">Taxonomies & Haircuts</span>
                  <FileText className="w-4 h-4 text-emerald-700" />
                </div>
                <div className="text-2xl font-black text-[#00205B] mt-2">{taxonomies.length}</div>
                <p className="text-[11px] text-[#5B6472] mt-1">Asset categories & valuation rules</p>
              </div>
              <button onClick={() => setActiveTab('taxonomy')} className="mt-3 text-xs font-bold text-[#00205B] hover:underline text-left">
                Configure Taxonomy →
              </button>
            </div>

            <div className="cims-card p-4 flex flex-col justify-between">
              <div>
                <div className="flex items-center justify-between">
                  <span className="text-xs font-bold text-[#5B6472] uppercase">Holiday Calendar</span>
                  <Calendar className="w-4 h-4 text-rose-700" />
                </div>
                <div className="text-2xl font-black text-[#00205B] mt-2">{holidayCalendars.length}</div>
                <p className="text-[11px] text-[#5B6472] mt-1">Bank holidays & working days</p>
              </div>
              <button onClick={() => setActiveTab('holidays')} className="mt-3 text-xs font-bold text-[#00205B] hover:underline text-left">
                Configure Holidays →
              </button>
            </div>

            <div className="cims-card p-4 flex flex-col justify-between">
              <div>
                <div className="flex items-center justify-between">
                  <span className="text-xs font-bold text-[#5B6472] uppercase">Mandatory Doc Rules</span>
                  <FileCheck className="w-4 h-4 text-indigo-700" />
                </div>
                <div className="text-2xl font-black text-[#00205B] mt-2">{mandatoryDocRules.length}</div>
                <p className="text-[11px] text-[#5B6472] mt-1">Required compliance documents</p>
              </div>
              <button onClick={() => setActiveTab('doc-rules')} className="mt-3 text-xs font-bold text-[#00205B] hover:underline text-left">
                Configure Rules →
              </button>
            </div>

            <div className="cims-card p-4 flex flex-col justify-between">
              <div>
                <div className="flex items-center justify-between">
                  <span className="text-xs font-bold text-[#5B6472] uppercase">Users & RBAC</span>
                  <Users className="w-4 h-4 text-teal-700" />
                </div>
                <div className="text-2xl font-black text-[#00205B] mt-2">{allUsers.length}</div>
                <p className="text-[11px] text-[#5B6472] mt-1">Bank personnel & matrix permissions</p>
              </div>
              <button onClick={() => setActiveTab('users')} className="mt-3 text-xs font-bold text-[#00205B] hover:underline text-left">
                Manage Users →
              </button>
            </div>
          </div>
        </div>
      )}

      {/* --- Runtime Configuration --- */}
      {activeTab === 'runtime' && (
        <div className="space-y-5">
          <div className="flex items-center justify-between bg-white p-5 rounded-lg border border-[#E2E8F0]">
            <div>
              <h3 className="text-sm font-bold text-[#00205B]">Effective Runtime Configuration</h3>
              <p className="text-xs text-[#5B6472] mt-1">Active configuration values currently applied across the system.</p>
            </div>
            <button onClick={loadRuntimeData} disabled={runtimeLoading} className="btn-secondary text-xs">
              {runtimeLoading ? 'Refreshing…' : 'Refresh Runtime State'}
            </button>
          </div>

          <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-4 gap-4">
            {[
              ['Coverage adequacy', `${runtimeData?.effectiveConfiguration?.minCoverageAdequacyPct ?? '—'}%`, 'Used by insurance/coverage validation'],
              ['Insurer concentration', `${runtimeData?.effectiveConfiguration?.maxInsurerConcentrationPct ?? '—'}%`, 'Used by portfolio concentration checks'],
              ['Expiry grace period', `${runtimeData?.effectiveConfiguration?.policyExpiryGracePeriodDays ?? '—'} days`, 'Runtime policy configuration'],
              ['Dual control', runtimeData?.effectiveConfiguration?.dualControlStrictMode ? 'ENABLED' : 'DISABLED', 'Maker-checker runtime mode'],
              ['Default currency', runtimeData?.effectiveConfiguration?.defaultCurrency ?? '—', 'Runtime default currency'],
              ['CBS sync', runtimeData?.effectiveConfiguration?.cbsSyncMode ?? '—', `${runtimeData?.effectiveConfiguration?.cbsSyncIntervalMinutes ?? '—'} minute interval`],
              ['Holidays', String(runtimeData?.holidayCount ?? holidayCalendars.length), 'Loaded into business calendar'],
              ['Templates', String(runtimeData?.templateCount ?? templates.length), 'Available notification templates'],
              ['Minimum policy validity', `${runtimeData?.effectiveConfiguration?.minimumPolicyValidityDays ?? '—'} days`, 'Activation validation'],
              ['Maximum policy validity', `${runtimeData?.effectiveConfiguration?.maximumPolicyValidityDays ?? '—'} days`, 'Coverage period cap'],
              ['Document warning', `${runtimeData?.effectiveConfiguration?.documentExpiryWarningDays ?? '—'} days`, 'Ownership document monitoring'],
              ['Reminder throttle', String(runtimeData?.effectiveConfiguration?.maxReminderNotificationsPerRecipientPerDay ?? '—'), 'Maximum reminder notifications per recipient/day'],
              ['Customer frequency', `${runtimeData?.effectiveConfiguration?.customerNotificationFrequencyDays ?? '—'} days`, 'Customer renewal notification cadence'],
              ['Escalation', `${runtimeData?.effectiveConfiguration?.escalationFirstDaysBeforeExpiry ?? '—'} / ${runtimeData?.effectiveConfiguration?.escalationSecondDaysBeforeExpiry ?? '—'} days`, 'First and second escalation thresholds'],
            ].map(([label, value, hint]) => (
              <div key={label} className="cims-card p-4">
                <div className="text-[10px] font-bold uppercase tracking-wider text-[#5B6472]">{label}</div>
                <div className="text-xl font-black text-[#00205B] mt-2">{value}</div>
                <div className="text-[11px] text-[#5B6472] mt-1">{hint}</div>
              </div>
            ))}
          </div>

          <div className="grid grid-cols-1 xl:grid-cols-2 gap-5">
            <div className="cims-card p-5">
              <h4 className="font-bold text-sm text-[#00205B]">Business-Day Calculator</h4>
              <p className="text-xs text-[#5B6472] mt-1">Verify that Admin holiday configuration is being consumed by runtime calendar logic.</p>
              <div className="flex gap-2 mt-4">
                <input type="date" value={calendarDate} onChange={e => setCalendarDate(e.target.value)} className="input-field flex-1" />
                <button onClick={async () => { try { setCalendarResult(await cimsApi.checkBusinessDate(calendarDate)); } catch (e: any) { showToast(e.message); } }} className="btn-primary text-xs">Check Date</button>
              </div>
              {calendarResult && (
                <div className="mt-4 grid grid-cols-2 gap-2 text-xs">
                  <div className="p-3 bg-slate-50 rounded border"><b>Working day:</b> {calendarResult.workingDay ? 'Yes' : 'No'}</div>
                  <div className="p-3 bg-slate-50 rounded border"><b>Holiday:</b> {calendarResult.holiday ? 'Yes' : 'No'}</div>
                  <div className="p-3 bg-slate-50 rounded border"><b>Weekend:</b> {calendarResult.weekend ? 'Yes' : 'No'}</div>
                  <div className="p-3 bg-slate-50 rounded border"><b>Next:</b> {calendarResult.nextWorkingDay}</div>
                </div>
              )}
            </div>
            <div className="cims-card p-5">
              <h4 className="font-bold text-sm text-[#00205B]">Configuration Health</h4>
              <div className="mt-3 flex items-center gap-2">
                <span className={`px-2 py-1 rounded text-xs font-bold ${runtimeData?.health?.status === 'HEALTHY' ? 'bg-emerald-100 text-emerald-800' : 'bg-amber-100 text-amber-800'}`}>{runtimeData?.health?.status || 'CHECKING'}</span>
                <span className="text-xs text-[#5B6472]">{runtimeData?.health?.healthyCount ?? 0} healthy checks · {runtimeData?.health?.warningCount ?? 0} warnings</span>
              </div>
              <div className="mt-4 space-y-2 text-xs">
                {(runtimeData?.health?.warnings || []).map((w: string) => <div key={w} className="p-2 rounded bg-amber-50 text-amber-900 border border-amber-200">⚠ {w}</div>)}
                {(runtimeData?.health?.healthyChecks || []).map((h: string) => <div key={h} className="p-2 rounded bg-emerald-50 text-emerald-900 border border-emerald-200">✓ {h}</div>)}
              </div>
            </div>
          </div>
        </div>
      )}

      {/* --- Tab: Notification Templates --- */}

      {activeTab === 'runtime' && (
        <div className="mt-6 bg-white border border-[#E2E8F0] rounded-xl p-5">
          <div className="flex items-center justify-between mb-4">
            <div><h3 className="font-bold text-[#101828]">Runtime configuration consumers</h3><p className="text-xs text-[#5B6472]">Every administrator-controlled value should have a defined business consumer.</p></div>
            <span className="text-xs font-semibold text-[#5B6472]">Dependencies: {dependencyHealth ? 'Available' : 'Loading'}</span>
          </div>
          <div className="space-y-2">
            {Object.entries(usageMap).map(([key, consumer]) => (
              <div key={key} className="flex flex-col md:flex-row md:items-center gap-2 border-b border-[#E2E8F0] last:border-0 py-3">
                <code className="text-xs font-bold text-[#173F63] md:w-64">{key}</code>
                <span className="text-xs text-[#5B6472]">{consumer}</span>
              </div>
            ))}
          </div>
        </div>
      )}
      {activeTab === 'templates' && (
        <div className="space-y-4">
          <div className="flex items-center justify-between bg-white p-4 rounded-lg border border-[#E2E8F0]">
            <div>
              <h3 className="text-sm font-bold text-[#00205B]">Notification Templates</h3>
              <p className="text-xs text-[#5B6472]">Templates are linked to Reminder Schedules and dispatched to Staff, Customers, and Insurers with full audience isolation.</p>
            </div>
            <button
              onClick={() => {
                setModalError(null);
                setTemplatePreview('');
                const defaultSched = reminderSchedules.length > 0 ? reminderSchedules[0] : null;
                setTemplateDraft({
                  id: '',
                  name: defaultSched ? `${defaultSched.name || defaultSched.id} (Staff)` : '',
                  type: 'Email',
                  channel: 'Email',
                  eventType: defaultSched?.triggerBasis || 'Expiry Reminder',
                  triggerDaysBefore: defaultSched?.offsetDays || defaultSched?.daysBeforeExpiry || 30,
                  scheduleId: defaultSched?.id || '',
                  audience: 'Staff',
                  subject: 'Staff Alert: Insurance Expiry Due - {Policy Number}',
                  body: 'Dear {Staff Name},\n\nPolicy {Policy Number} for collateral {Collateral ID} (Customer: {Customer Name}) is expiring on {Expiry Date}.\nPlease review and initiate required renewal actions.\n\nBranch: {Branch Name}',
                  active: true
                });
              }}
              className="btn-primary text-xs"
            >
              <Plus className="w-3.5 h-3.5" /> New Template
            </button>
          </div>

          <div className="cims-card overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                <tr>
                  <th className="p-3">Template Name</th>
                  <th className="p-3">Linked Reminder Schedule</th>
                  <th className="p-3">Audience</th>
                  <th className="p-3">Channel</th>
                  <th className="p-3">Trigger Offset</th>
                  <th className="p-3">Status</th>
                  <th className="p-3 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#E2E8F0]">
                {templates.map(t => {
                  const linkedSched = reminderSchedules.find(s => s.id === t.scheduleId);
                  return (
                    <tr key={t.id} className="hover:bg-[#EFF5FB]">
                      <td className="p-3 font-semibold text-[#00205B]">{t.name}</td>
                      <td className="p-3">
                        {linkedSched ? (
                          <div className="font-medium text-[#101828]">
                            <span className="text-[#00205B] font-bold">{linkedSched.name || linkedSched.id}</span>
                            <div className="text-[10px] text-[#5B6472]">
                              T {linkedSched.triggerBasis?.includes('After') ? '+' : '-'} {linkedSched.offsetDays || linkedSched.daysBeforeExpiry} Days ({linkedSched.dayType || 'Working Day'})
                            </div>
                          </div>
                        ) : (
                          <span className="text-[#5B6472] italic text-[11px]">Standalone / General</span>
                        )}
                      </td>
                      <td className="p-3">
                        <span className={`px-2 py-0.5 rounded font-semibold text-[11px] ${
                          (t.audience || '').toLowerCase() === 'customer'
                            ? 'bg-amber-100 text-amber-900 border border-amber-200'
                            : (t.audience || '').toLowerCase() === 'insurer'
                            ? 'bg-purple-100 text-purple-900 border border-purple-200'
                            : 'bg-blue-100 text-blue-900 border border-blue-200'
                        }`}>
                          {t.audience || 'Staff'}
                        </span>
                      </td>
                      <td className="p-3 font-medium">{t.type || t.channel}</td>
                      <td className="p-3 tabular-nums font-semibold">{t.triggerDaysBefore || 0} working days</td>
                      <td className="p-3"><StatusChip label={t.active === false ? 'Inactive' : 'Active'} /></td>
                      <td className="p-3 text-right">
                        <button
                          onClick={() => {
                            setModalError(null);
                            setTemplatePreview('');
                            setTemplateDraft(t);
                          }}
                          className="text-[#00205B] font-semibold hover:underline"
                        >
                          Edit
                        </button>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>

          {templateDraft && (() => {
            const currentSched = reminderSchedules.find(s => s.id === templateDraft.scheduleId);
            const currentAudience = templateDraft.audience || 'Staff';

            // Reminder Schedule is the single source of truth for audience. Only
            // expose template sections for audiences enabled on the linked schedule.
            const parseScheduleAudiences = (audience?: string): string[] => {
              const s = (audience || '').toLowerCase();
              const out: string[] = [];
              if (s.includes('both') || (s.includes('staff') && s.includes('customer'))) {
                out.push('Staff', 'Customer');
              } else if (s.includes('customer')) {
                out.push('Customer');
              } else if (s.includes('insurer') || s.includes('insurance')) {
                out.push('Insurer');
              } else {
                out.push('Staff');
              }
              if ((s.includes('insurer') || s.includes('insurance')) && !out.includes('Insurer')) {
                out.push('Insurer');
              }
              return out;
            };
            const allAudienceSections = [
              { key: 'Staff', label: 'Staff Notification Template', hint: 'Internal task, review action, portfolio digest' },
              { key: 'Customer', label: 'Customer Notification Template', hint: 'Formal renewal reminder letter/SMS' },
              { key: 'Insurer', label: 'Insurance Company Template', hint: 'Partner Underwriter notice' },
            ];
            const allowedAudiences = currentSched
              ? parseScheduleAudiences(currentSched.audience)
              : allAudienceSections.map(a => a.key);
            const audienceSections = allAudienceSections.filter(a =>
              allowedAudiences.some(x => x.toLowerCase() === a.key.toLowerCase())
            );

            // Distinct placeholder tokens tailored for each audience
            const audienceTokens: Record<string, string[]> = {
              Staff: [
                '{Staff Name}',
                '{Total Policies}',
                '{Policy Details}',
                '{Expiring Count}',
                '{Branch Name}',
                '{Current Date}',
                '{Days Remaining}',
                '{Summary}',
                '{Collateral ID}',
                '{Policy Number}',
                '{Customer Name}',
              ],
              Customer: [
                '{Customer Name}',
                '{Policy Number}',
                '{Collateral ID}',
                '{Expiry Date}',
                '{Insurer Name}',
                '{Branch Name}',
                '{RM Name}',
                '{RM Phone}',
                '{Days Remaining}',
                '{Days Overdue}',
                '{Loan Account Number}',
              ],
              Insurer: [
                '{Insurer Name}',
                '{Policy Number}',
                '{Collateral ID}',
                '{Customer Name}',
                '{Expiry Date}',
                '{Branch Name}',
                '{Current Date}',
              ],
            };

            const tokens = audienceTokens[currentAudience] || audienceTokens.Staff;

            return (
              <div className="fixed inset-0 z-50 bg-black/50 flex items-center justify-center p-4">
                <div className="bg-white rounded-xl p-6 w-full max-w-3xl shadow-2xl space-y-4 max-h-[90vh] overflow-y-auto">
                  <div className="flex justify-between items-start">
                    <div>
                      <h3 className="font-bold text-[#00205B] text-base">
                        {templateDraft.id ? 'Edit' : 'Create'} Notification Template
                      </h3>
                      <p className="text-xs text-[#5B6472]">
                        Linked to reminder schedules.
                      </p>
                    </div>
                    <button onClick={() => { setTemplateDraft(null); setModalError(null); }}>
                      <X className="w-5 h-5 text-[#5B6472] hover:text-[#00205B]" />
                    </button>
                  </div>

                  {modalError && (
                    <div className="p-3 bg-rose-50 border border-rose-200 rounded-lg flex items-center gap-2 text-xs text-rose-800 animate-fadeIn">
                      <AlertCircle className="w-4 h-4 flex-shrink-0 text-rose-600" />
                      <span>{modalError}</span>
                    </div>
                  )}

                  {/* Requirement 7: Link Templates directly to Reminder Schedules via dropdown */}
                  <div className="space-y-3">
                    <div>
                      <label className="block text-[11px] font-semibold text-[#5B6472] mb-1">
                        Linked Reminder Schedule *
                      </label>
                      <select
                        className="input-field w-full font-bold text-[#00205B]"
                        value={templateDraft.scheduleId || ''}
                        onChange={async (e) => {
                          const schedId = e.target.value;
                          const sched = reminderSchedules.find(s => s.id === schedId);
                          if (sched) {
                            const nextAllowed = parseScheduleAudiences(sched.audience);
                            const curAud = templateDraft.audience || 'Staff';
                            if (!nextAllowed.some(a => a.toLowerCase() === curAud.toLowerCase())) {
                              const hasContent = Boolean((templateDraft.subject || '').trim() || (templateDraft.body || '').trim());
                              const ok = await confirmAction(
                                `Reminder schedule "${sched.name || sched.id}" only targets ${nextAllowed.join(' and ')}. ` +
                                `The current ${curAud} template section will no longer be available.` +
                                (hasContent ? ' Its existing content will be preserved, not deleted.' : '') +
                                ` Continue and switch to the ${nextAllowed[0]} section?`
                              );
                              if (!ok) return;
                              const nextAud = nextAllowed[0];
                              // Prefer an existing template for the target audience so we
                              // never overwrite it with content from the hidden section.
                              const existingForAud = templates.find(t =>
                                t.scheduleId === sched.id &&
                                (t.audience || '').toLowerCase() === nextAud.toLowerCase()
                              );
                              if (existingForAud) {
                                setTemplateDraft({ ...existingForAud });
                                return;
                              }
                              setTemplateDraft({
                                ...templateDraft,
                                scheduleId: sched.id,
                                triggerDaysBefore: sched.offsetDays || sched.daysBeforeExpiry || 30,
                                eventType: sched.triggerBasis || 'Expiry Reminder',
                                audience: nextAud,
                                name: `${sched.name || sched.id} (${nextAud})`,
                              });
                              return;
                            }
                            setTemplateDraft({
                              ...templateDraft,
                              scheduleId: sched.id,
                              triggerDaysBefore: sched.offsetDays || sched.daysBeforeExpiry || 30,
                              eventType: sched.triggerBasis || 'Expiry Reminder',
                              name: `${sched.name || sched.id} (${currentAudience})`,
                            });
                          } else {
                            setTemplateDraft({
                              ...templateDraft,
                              scheduleId: '',
                            });
                          }
                        }}
                      >
                        <option value="">-- Standalone / General Template (Not linked to schedule) --</option>
                        {reminderSchedules.map(s => (
                          <option key={s.id} value={s.id}>
                            {s.name || s.id} (T {s.triggerBasis?.includes('After') ? '+' : '-'} {s.offsetDays || s.daysBeforeExpiry} Days | Audience: {s.audience || 'Staff'})
                          </option>
                        ))}
                      </select>
                    </div>

                    {/* Summary Banner displaying inherited settings */}
                    {currentSched && (
                      <div className="p-3.5 bg-[#EFF5FB] border border-[#BBD3EB] rounded-lg text-xs space-y-2 animate-fadeIn">
                        <div className="flex items-center justify-between">
                          <span className="font-bold text-[#00205B] text-xs">
                            Inherited from Schedule: {currentSched.name || currentSched.id}
                          </span>
                          <span className="px-2 py-0.5 rounded text-[10px] font-bold bg-[#00205B] text-white">
                            {currentSched.active ? 'ACTIVE' : 'PAUSED'}
                          </span>
                        </div>
                        <div className="grid grid-cols-2 md:grid-cols-4 gap-2 text-[11px] text-[#173F63] pt-1">
                          <div className="p-2 bg-white rounded border border-[#E2E8F0]">
                            <span className="text-[#5B6472] block text-[10px]">Trigger Event</span>
                            <span className="font-bold">{currentSched.triggerBasis || 'Before Expiry'} ({currentSched.dayType || 'Working Day'})</span>
                          </div>
                          <div className="p-2 bg-white rounded border border-[#E2E8F0]">
                            <span className="text-[#5B6472] block text-[10px]">Offset Days</span>
                            <span className="font-bold">{currentSched.offsetDays || currentSched.daysBeforeExpiry} Days</span>
                          </div>
                          <div className="p-2 bg-white rounded border border-[#E2E8F0]">
                            <span className="text-[#5B6472] block text-[10px]">Recurrence</span>
                            <span className="font-bold">{currentSched.recurrence || 'One-time'}</span>
                          </div>
                          <div className="p-2 bg-white rounded border border-[#E2E8F0]">
                            <span className="text-[#5B6472] block text-[10px]">Configured Audience</span>
                            <span className="font-bold">{currentSched.audience || 'Both'}</span>
                          </div>
                        </div>
                        <p className="text-[11px] text-[#5B6472] italic">
                          ✓ Trigger timing ({currentSched.offsetDays || currentSched.daysBeforeExpiry} days) and event type are automatically synchronized from this schedule.
                        </p>
                      </div>
                    )}

                    {/* Separate Template Sections for Each Audience */}
                    <div>
                      <label className="block text-[11px] font-semibold text-[#5B6472] mb-1.5">
                        Target Audience Template Section *
                      </label>
                      <div className="flex gap-2">
                        {audienceSections.map(({ key, label, hint }) => {
                          const isSelected = (templateDraft.audience || 'Staff').toLowerCase() === key.toLowerCase();
                          return (
                            <button
                              key={key}
                              type="button"
                              onClick={() => {
                                const newAud = key;
                                // Check if a template already exists for this schedule and audience
                                const existingForAud = templateDraft.scheduleId
                                  ? templates.find(t => t.scheduleId === templateDraft.scheduleId && (t.audience || '').toLowerCase() === newAud.toLowerCase())
                                  : null;

                                if (existingForAud) {
                                  setTemplateDraft(existingForAud);
                                } else {
                                  let newSub = '';
                                  let newBody = '';
                                  if (newAud === 'Staff') {
                                    newSub = 'Staff Alert: Insurance Expiry Due - {Policy Number}';
                                    newBody = 'Dear {Staff Name},\n\nPolicy {Policy Number} for collateral {Collateral ID} (Customer: {Customer Name}) is expiring on {Expiry Date}.\nPlease review and initiate required renewal actions.\n\nBranch: {Branch Name}';
                                  } else if (newAud === 'Customer') {
                                    newSub = 'Dashen Bank Notice: Insurance Policy Renewal - {Policy Number}';
                                    newBody = 'Dear {Customer Name},\n\nYour insurance policy {Policy Number} securing your loan at Dashen Bank expires on {Expiry Date}.\nPlease submit your renewal policy certificate to avoid loan irregularity.\n\nBranch: {Branch Name}';
                                  } else {
                                    newSub = 'Underwriter Notice: Insurance Expiry Reminder - {Policy Number}';
                                    newBody = 'Dear Partner Underwriter {Insurer Name},\n\nPlease be advised that policy {Policy Number} for collateral {Collateral ID} is expiring on {Expiry Date}.\nPlease coordinate renewal with Dashen Bank.\n\nBranch: {Branch Name}';
                                  }

                                  setTemplateDraft({
                                    ...templateDraft,
                                    id: templateDraft.id && templateDraft.audience === newAud ? templateDraft.id : '',
                                    audience: newAud,
                                    name: currentSched ? `${currentSched.name || currentSched.id} (${newAud})` : `${templateDraft.name} (${newAud})`,
                                    subject: newSub,
                                    body: newBody,
                                  });
                                }
                              }}
                              className={`flex-1 p-2.5 rounded-lg border text-left transition-all ${
                                isSelected
                                  ? 'bg-[#00205B] text-white border-[#00205B] shadow-sm'
                                  : 'bg-white text-[#5B6472] border-[#E2E8F0] hover:bg-[#EFF5FB]'
                              }`}
                            >
                              <div className="font-bold text-xs">{label}</div>
                              <div className={`text-[10px] ${isSelected ? 'text-slate-200' : 'text-[#5B6472]'}`}>{hint}</div>
                            </button>
                          );
                        })}
                      </div>
                      {currentSched && allowedAudiences.length < allAudienceSections.length && (
                        <p className="mt-1.5 text-[10px] text-[#5B6472]">
                          Only the {allowedAudiences.join(' and ')} section(s) are shown because the linked reminder schedule targets {allowedAudiences.join(' and ')}. Existing template content for other audiences is preserved and is not deleted.
                        </p>
                      )}
                      {currentSched && !allowedAudiences.some(a => a.toLowerCase() === currentAudience.toLowerCase()) && (
                        <div className="mt-2 p-2 bg-amber-50 border border-amber-200 rounded text-[11px] text-amber-900 flex items-center justify-between gap-2">
                          <span>
                            The current <strong>{currentAudience}</strong> section is no longer enabled on this schedule. Existing content is preserved.
                          </span>
                          <button
                            type="button"
                            onClick={() => {
                              const nextAud = allowedAudiences[0];
                              setTemplateDraft({
                                ...templateDraft,
                                audience: nextAud,
                                name: `${currentSched.name || currentSched.id} (${nextAud})`,
                              });
                            }}
                            className="px-2 py-1 bg-amber-600 text-white rounded font-semibold shrink-0"
                          >
                            Switch to {allowedAudiences[0]}
                          </button>
                        </div>
                      )}
                    </div>
                  </div>

                  <div className="grid grid-cols-2 gap-3 text-xs pt-1">
                    <div>
                      <label className="block text-[11px] font-semibold text-[#5B6472] mb-1">Template Name *</label>
                      <input
                        className="input-field w-full font-semibold"
                        placeholder="e.g. 30 Working Days Notice (Staff)"
                        value={templateDraft.name}
                        onChange={e => setTemplateDraft({ ...templateDraft, name: e.target.value })}
                      />
                    </div>
                    <div>
                      <label className="block text-[11px] font-semibold text-[#5B6472] mb-1">Channel *</label>
                      <select
                        className="input-field w-full font-semibold"
                        value={templateDraft.channel || templateDraft.type || 'Email'}
                        onChange={e => setTemplateDraft({ ...templateDraft, type: e.target.value, channel: e.target.value as any })}
                      >
                        <option value="Email">Email</option>
                        <option value="SMS">SMS</option>
                      </select>
                    </div>
                    <div className="col-span-2">
                      <label className="block text-[11px] font-semibold text-[#5B6472] mb-1">
                        Subject Line {(templateDraft.channel || templateDraft.type) === 'Email' ? <span className="text-red-600">* (Mandatory for Email)</span> : <span className="text-slate-400 font-normal">(Optional for SMS)</span>}
                      </label>
                      <input
                        className="input-field w-full font-medium"
                        placeholder="e.g. Dashen Bank Alert: Policy Expiry Notice for {Policy Number}"
                        value={templateDraft.subject || ''}
                        onChange={e => setTemplateDraft({ ...templateDraft, subject: e.target.value })}
                      />
                    </div>
                  </div>

                  <div>
                    <div className="flex items-center justify-between mb-1.5">
                      <label className="block text-[11px] font-semibold text-[#5B6472]">
                        Message Body * (Click placeholder token to insert for {currentAudience})
                      </label>
                      <span className="text-[10px] text-[#5B6472]">
                        Standardized merge tags for {currentAudience}
                      </span>
                    </div>
                    <div className="flex flex-wrap gap-1.5 mb-2 p-2 bg-[#F8FAFC] border border-[#E2E8F0] rounded-lg">
                      {tokens.map(ph => (
                        <button
                          key={ph}
                          type="button"
                          onClick={() => setTemplateDraft({ ...templateDraft, body: (templateDraft.body || '') + ph })}
                          className="px-2 py-0.5 text-[11px] font-mono bg-white border border-[#CBD5E1] rounded hover:border-[#00205B] hover:bg-[#EFF5FB] text-[#00205B] transition-colors"
                          title={`Insert ${ph}`}
                        >
                          + {ph}
                        </button>
                      ))}
                    </div>
                    <textarea
                      className="input-field w-full font-mono text-xs"
                      rows={6}
                      placeholder="Enter template message body with placeholders..."
                      value={templateDraft.body}
                      onChange={e => setTemplateDraft({ ...templateDraft, body: e.target.value })}
                    />
                  </div>

                  <div className="flex items-center justify-between">
                    <label className="text-xs flex items-center gap-2 cursor-pointer font-medium text-[#00205B]">
                      <input
                        type="checkbox"
                        checked={templateDraft.active !== false}
                        onChange={e => setTemplateDraft({ ...templateDraft, active: e.target.checked })}
                      />
                      Template Active (Participates in automated schedule dispatch)
                    </label>
                    <button
                      type="button"
                      onClick={async () => {
                        setModalError(null);
                        try {
                          const r = await cimsApi.previewNotificationTemplate(templateDraft.body, {
                            'Customer Name': 'Selam Alemayehu',
                            CustomerName: 'Selam Alemayehu',
                            'Staff Name': 'Alemayehu Tadesse',
                            StaffName: 'Alemayehu Tadesse',
                            'Total Policies': '3',
                            'Expiring Count': '3',
                            'Policy Details': '• POL-001 | Collateral: COL-00045 | Expiry: 2026-12-15',
                            'Summary': '• POL-001 | Collateral: COL-00045 | Expiry: 2026-12-15',
                            'Policy Number': 'POL-2026-001',
                            PolicyNumber: 'POL-2026-001',
                            'Collateral ID': 'COL-00045',
                            CollateralID: 'COL-00045',
                            'Expiry Date': '2026-12-15',
                            ExpiryDate: '2026-12-15',
                            'Current Date': '2026-11-18',
                            CurrentDate: '2026-11-18',
                            'Insurer Name': 'Ethiopian Insurance Corporation',
                            InsurerName: 'Ethiopian Insurance Corporation',
                            'Loan Account Number': 'LN-2026-9901',
                            LoanAccountNumber: 'LN-2026-9901',
                            'Facility Number': 'FAC-2026-004',
                            FacilityNumber: 'FAC-2026-004',
                            'Branch Name': 'Main Corporate Branch',
                            Branch: 'Main Corporate Branch',
                            'Days Remaining': 30,
                            DaysRemaining: 30,
                            'Days Overdue': 0,
                            DaysOverdue: 0,
                            RMName: 'Alemayehu Tadesse',
                            RMPhone: '+251 91 123 4567',
                          });
                          setTemplatePreview(r.preview);
                        } catch (e: any) {
                          setModalError(e.message || 'Failed to generate preview with the given placeholders.');
                        }
                      }}
                      className="btn-secondary text-xs"
                    >
                      Preview Template
                    </button>
                  </div>

                  {templatePreview && (
                    <div className="p-3 rounded-lg bg-slate-50 border border-slate-200 text-xs whitespace-pre-wrap max-h-36 overflow-auto font-mono text-[#334155] animate-fadeIn">
                      <div className="text-[10px] uppercase font-bold text-slate-400 mb-1">Generated Output Preview</div>
                      {templatePreview}
                    </div>
                  )}

                  <div className="flex justify-end gap-2 pt-2 border-t border-[#E2E8F0]">
                    <button onClick={() => { setTemplateDraft(null); setModalError(null); }} className="btn-secondary text-xs">
                      Cancel
                    </button>
                    <button
                      onClick={() => {
                        if (!templateDraft.name || !templateDraft.name.trim()) {
                          setModalError('Template name is required.');
                          return;
                        }
                        const channel = templateDraft.channel || templateDraft.type || 'Email';
                        if (channel === 'Email' && (!templateDraft.subject || !templateDraft.subject.trim())) {
                          setModalError('Email subject is mandatory for Email channel templates.');
                          return;
                        }
                        if (!templateDraft.body || !templateDraft.body.trim()) {
                          setModalError('Template body is required.');
                          return;
                        }
                        if (currentSched) {
                          const allowed = parseScheduleAudiences(currentSched.audience);
                          const aud = templateDraft.audience || '';
                          if (!aud || !allowed.some(a => a.toLowerCase() === aud.toLowerCase())) {
                            setModalError(`Select one of the audiences enabled on reminder schedule "${currentSched.name || currentSched.id}": ${allowed.join(', ')}.`);
                            return;
                          }
                        }
                        executeModalSave(
                          async () => {
                            await cimsApi.saveNotificationTemplate(templateDraft, currentUser.userId);
                            setTemplatePreview('');
                            await loadRuntimeData();
                          },
                          'Notification template saved and linked to reminder schedule successfully!',
                          () => setTemplateDraft(null)
                        );
                      }}
                      disabled={modalSaving}
                      className="btn-primary text-xs"
                    >
                      {modalSaving ? 'Validating & Saving...' : 'Save Template'}
                    </button>
                  </div>
                </div>
              </div>
            );
          })()}
        </div>
      )}

      {/* --- Tab: Organization Hierarchy & 14 Districts --- */}
      {activeTab === 'org-hierarchy' && (
        <div className="space-y-4">
          <div className="flex justify-between items-center bg-white p-4 rounded-lg border border-[#E2E8F0]">
            <div>
              <h3 className="text-sm font-bold text-[#101828]">Bank Organizational Hierarchy & 14 Canonical Districts</h3>
              <p className="text-xs text-[#5B6472]">Two-dimensional structure: Geographic (HO → District → Area Office → Area → Branch) & Business Hierarchy</p>
            </div>
            <button
              onClick={() => loadOrgAndMappingData()}
              className="btn-secondary py-1.5 px-3 text-xs flex items-center gap-1.5"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${loadingOrgData ? 'animate-spin' : ''}`} />
              Refresh Hierarchy
            </button>
          </div>

          <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
            <div className="p-3 bg-blue-50 border border-blue-200 rounded-lg">
              <span className="text-[11px] font-bold text-blue-700 uppercase">Geographic Districts</span>
              <div className="text-xl font-black text-blue-950 mt-1">14 Canonical</div>
              <p className="text-[10px] text-blue-600 mt-0.5">4 Addis Ababa + 10 Upcountry</p>
            </div>
            <div className="p-3 bg-purple-50 border border-purple-200 rounded-lg">
              <span className="text-[11px] font-bold text-purple-700 uppercase">Core Segments</span>
              <div className="text-xl font-black text-purple-950 mt-1">4 Segments</div>
              <p className="text-[10px] text-purple-600 mt-0.5">Corporate, Retail, MSME, IFB Overlay</p>
            </div>
            <div className="p-3 bg-emerald-50 border border-emerald-200 rounded-lg">
              <span className="text-[11px] font-bold text-emerald-700 uppercase">Corporate Units</span>
              <div className="text-xl font-black text-emerald-950 mt-1">5 Operating Units</div>
              <p className="text-[10px] text-emerald-600 mt-0.5">Center, Institutional, Trade, Imp/Exp, Agri</p>
            </div>
            <div className="p-3 bg-amber-50 border border-amber-200 rounded-lg">
              <span className="text-[11px] font-bold text-amber-700 uppercase">Pilot Branches</span>
              <div className="text-xl font-black text-amber-950 mt-1">8 Mapped</div>
              <p className="text-[10px] text-amber-600 mt-0.5">Bole, Merkato, Arada, Kirkos, Upcountry</p>
            </div>
          </div>

          {/* Canonical 14 Districts Table */}
          <div className="cims-card overflow-x-auto">
            <div className="p-3 border-b border-[#E2E8F0] font-bold text-xs text-[#00205B] bg-slate-50 flex items-center justify-between">
              <span>Canonical 14 Districts & Area Structure</span>
              <span className="text-[11px] font-normal text-slate-500">IFB operates as segment overlay across all 14 districts</span>
            </div>
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                <tr>
                  <th className="p-3">District Code</th>
                  <th className="p-3">District Name</th>
                  <th className="p-3">Region / Scope</th>
                  <th className="p-3">Unit Type</th>
                  <th className="p-3">Status</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#E2E8F0]">
                {orgUnits.filter(u => u.unitType === 'DISTRICT').map((d) => (
                  <tr key={d.id} className="hover:bg-[#EFF5FB]">
                    <td className="p-3 font-mono font-bold text-blue-900">{d.code}</td>
                    <td className="p-3 font-semibold text-[#00205B]">{d.name}</td>
                    <td className="p-3 text-[#5B6472]">{d.code.includes('AA') ? 'Addis Ababa' : 'Upcountry'}</td>
                    <td className="p-3"><span className="px-2 py-0.5 rounded bg-blue-100 text-blue-800 text-[10px] font-semibold">DISTRICT</span></td>
                    <td className="p-3"><StatusChip label={d.active ? 'Active' : 'Inactive'} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* --- Tab: CBS Branch & Segment Mappings --- */}
      {activeTab === 'cbs-mappings' && (
        <div className="space-y-4">
          <div className="flex justify-between items-center bg-white p-4 rounded-lg border border-[#E2E8F0]">
            <div>
              <h3 className="text-sm font-bold text-[#101828]">CBS Source Branch & Segment Mapping Engine</h3>
              <p className="text-xs text-[#5B6472]">FLEXCUBE to CBAIMS field mappings</p>
            </div>
            <button
              onClick={() => loadOrgAndMappingData()}
              className="btn-secondary py-1.5 px-3 text-xs flex items-center gap-1.5"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${loadingOrgData ? 'animate-spin' : ''}`} />
              Refresh Mappings
            </button>
          </div>

          <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
            {/* CBS Branch Mappings */}
            <div className="cims-card overflow-x-auto">
              <div className="p-3 border-b border-[#E2E8F0] font-bold text-xs text-[#00205B] bg-slate-50 flex items-center justify-between">
                <span>CBS Branch Code Aliases ({cbsBranchMappings.length})</span>
                <span className="text-[10px] text-slate-500">Preserves Leading Zeroes</span>
              </div>
              <table className="w-full text-left text-xs">
                <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                  <tr>
                    <th className="p-2.5">CBS Code</th>
                    <th className="p-2.5">Official Branch Name</th>
                    <th className="p-2.5">CBAIMS Branch ID</th>
                    <th className="p-2.5">Status</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-[#E2E8F0]">
                  {cbsBranchMappings.map((bm) => (
                    <tr key={bm.id} className="hover:bg-[#EFF5FB]">
                      <td className="p-2.5 font-mono font-bold text-blue-900">{bm.sourceBranchCode}</td>
                      <td className="p-2.5 font-semibold text-[#00205B]">{bm.officialName}</td>
                      <td className="p-2.5 font-mono text-slate-600">{bm.cbaimsBranchId}</td>
                      <td className="p-2.5"><StatusChip label={bm.status || (bm.active ? 'ACTIVE' : 'INACTIVE')} /></td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>

            {/* CBS Segment Mappings */}
            <div className="cims-card overflow-x-auto">
              <div className="p-3 border-b border-[#E2E8F0] font-bold text-xs text-[#00205B] bg-slate-50 flex items-center justify-between">
                <span>CBS Segment Mappings ({cbsSegmentMappings.length})</span>
                <span className="text-[10px] text-slate-500">Holds Unapproved Values</span>
              </div>
              <table className="w-full text-left text-xs">
                <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                  <tr>
                    <th className="p-2.5">CBS Value</th>
                    <th className="p-2.5">Canonical Segment</th>
                    <th className="p-2.5">Mapping Status</th>
                    <th className="p-2.5">Notes</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-[#E2E8F0]">
                  {cbsSegmentMappings.map((sm) => (
                    <tr key={sm.id} className="hover:bg-[#EFF5FB]">
                      <td className="p-2.5 font-mono font-bold text-purple-900">{sm.sourceValue}</td>
                      <td className="p-2.5 font-semibold text-[#00205B]">{sm.canonicalSegment || '—'}</td>
                      <td className="p-2.5">
                        <span className={`px-2 py-0.5 rounded text-[10px] font-semibold ${sm.mappingStatus === 'ACTIVE' ? 'bg-emerald-100 text-emerald-800' : 'bg-amber-100 text-amber-800'}`}>
                          {sm.mappingStatus}
                        </span>
                      </td>
                      <td className="p-2.5 text-[11px] text-slate-500 max-w-[150px] truncate" title={sm.reason}>{sm.reason || '—'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
        </div>
      )}

      {/* --- Tab: Portfolio Matrix & Routing --- */}
      {activeTab === 'portfolio-matrix' && (
        <div className="space-y-4">
          <div className="flex justify-between items-center bg-white p-4 rounded-lg border border-[#E2E8F0]">
            <div>
              <h3 className="text-sm font-bold text-[#101828]">Portfolio Assignment Matrix & Unassigned Records Queue</h3>
              <p className="text-xs text-[#5B6472]">Maker-checker portfolio routing across segment directorates, operating branches, and officers</p>
            </div>
            <div className="flex gap-2">
              <button
                onClick={() => {
                  setReassignForm({ entityType: 'CUSTOMER', entityId: '', newMakerId: '', newCheckerId: '', reason: '' });
                  setShowReassignModal(true);
                }}
                className="btn-primary py-1.5 px-3 text-xs flex items-center gap-1.5"
              >
                <GitMerge className="w-3.5 h-3.5" />
                Reassign Portfolio
              </button>
              <button
                onClick={() => loadOrgAndMappingData()}
                className="btn-secondary py-1.5 px-3 text-xs flex items-center gap-1.5"
              >
                <RefreshCw className={`w-3.5 h-3.5 ${loadingOrgData ? 'animate-spin' : ''}`} />
                Refresh Matrix
              </button>
            </div>
          </div>

          {/* Impact Analysis Simulator Card */}
          <div className="cims-card p-4 bg-gradient-to-r from-slate-50 to-blue-50/30 border border-blue-200">
            <h4 className="text-xs font-bold text-blue-950 flex items-center gap-1.5">
              <Sliders className="w-3.5 h-3.5 text-blue-700" />
              Administrative Impact Simulator
            </h4>
            <p className="text-[11px] text-slate-600 mt-1">Preview operational consequences before committing branch relocations, segment reorganizations, or officer deactivations.</p>
            <div className="mt-3 flex flex-wrap gap-2 items-center">
              <button
                onClick={async () => {
                  try {
                    const res = await cimsApi.getImpactPreview({ changeType: 'REASSIGN_BRANCH', targetId: 'brn-bole' });
                    setImpactPreview(res);
                  } catch (e: any) {
                    showToast(e.message || 'Simulation error');
                  }
                }}
                className="btn-ghost py-1 px-2.5 text-xs border border-blue-300 rounded bg-white hover:bg-blue-50 text-blue-900"
              >
                Simulate Bole Branch Relocation
              </button>
              <button
                onClick={async () => {
                  try {
                    const res = await cimsApi.getImpactPreview({ changeType: 'DEACTIVATE_USER', targetId: 'TEST_CORP_RO_BOLE' });
                    setImpactPreview(res);
                  } catch (e: any) {
                    showToast(e.message || 'Simulation error');
                  }
                }}
                className="btn-ghost py-1 px-2.5 text-xs border border-purple-300 rounded bg-white hover:bg-purple-50 text-purple-900"
              >
                Simulate Corporate RO Deactivation
              </button>
              <button
                onClick={async () => {
                  try {
                    const res = await cimsApi.getImpactPreview({ changeType: 'CBS_MAPPING_CHANGE', targetId: '0101' });
                    setImpactPreview(res);
                  } catch (e: any) {
                    showToast(e.message || 'Simulation error');
                  }
                }}
                className="btn-ghost py-1 px-2.5 text-xs border border-amber-300 rounded bg-white hover:bg-amber-50 text-amber-900"
              >
                Simulate CBS Code 0101 Re-map
              </button>
            </div>

            {impactPreview && (
              <div className="mt-3 p-3 bg-white rounded border border-blue-200 text-xs space-y-1.5">
                <div className="font-bold text-[#00205B]">{impactPreview.description}</div>
                <div className="grid grid-cols-2 md:grid-cols-4 gap-2 text-[11px] mt-2">
                  <div>Affected Loans: <strong>{impactPreview.affectedFacilitiesCount}</strong></div>
                  <div>Affected Collaterals: <strong>{impactPreview.affectedCollateralsCount}</strong></div>
                  <div>Affected Portfolios: <strong>{impactPreview.affectedCustomersCount}</strong></div>
                  <div>Dual Approval Required: <strong className={impactPreview.requiresDualApproval ? 'text-amber-700' : 'text-emerald-700'}>{impactPreview.requiresDualApproval ? 'YES' : 'NO'}</strong></div>
                </div>
                {impactPreview.riskWarnings?.map((w, idx) => (
                  <div key={idx} className="text-amber-700 text-[11px] flex items-center gap-1 mt-1">
                    <AlertCircle className="w-3.5 h-3.5 shrink-0" />
                    <span>{w}</span>
                  </div>
                ))}
              </div>
            )}
          </div>

          {/* Unassigned Records Queue */}
          {unassignedRecords.length > 0 && (
            <div className="cims-card overflow-x-auto border-amber-300 bg-amber-50/20">
              <div className="p-3 border-b border-amber-200 font-bold text-xs text-amber-950 bg-amber-100/40 flex items-center justify-between">
                <span className="flex items-center gap-1.5">
                  <AlertCircle className="w-4 h-4 text-amber-600" />
                  Unassigned / Mapping Review Queue ({unassignedRecords.length})
                </span>
                <span className="text-[11px] font-normal text-amber-800">Pending supervisor resolution</span>
              </div>
              <table className="w-full text-left text-xs">
                <thead className="bg-amber-100/50 border-b border-amber-200 text-amber-900 font-semibold">
                  <tr>
                    <th className="p-2.5">Entity Type</th>
                    <th className="p-2.5">Source Key</th>
                    <th className="p-2.5">Source Branch</th>
                    <th className="p-2.5">Source Segment</th>
                    <th className="p-2.5">Unassigned Reason</th>
                    <th className="p-2.5">Status</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-amber-100">
                  {unassignedRecords.map((ur) => (
                    <tr key={ur.id} className="hover:bg-amber-100/40">
                      <td className="p-2.5 font-bold text-amber-900">{ur.entityType}</td>
                      <td className="p-2.5 font-mono">{ur.entityId}</td>
                      <td className="p-2.5 font-mono">{ur.sourceBranchCode || '—'}</td>
                      <td className="p-2.5 font-mono">{ur.sourceSegment || '—'}</td>
                      <td className="p-2.5 text-red-700 font-medium">{ur.reason}</td>
                      <td className="p-2.5"><span className="px-2 py-0.5 rounded bg-amber-200 text-amber-900 font-bold text-[10px]">{ur.status}</span></td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}

          {/* Active Portfolio Assignments Table */}
          <div className="cims-card overflow-x-auto">
            <div className="p-3 border-b border-[#E2E8F0] font-bold text-xs text-[#00205B] bg-slate-50 flex items-center justify-between">
              <span>Active Portfolio Assignments ({portfolioAssignments.length})</span>
              <span className="text-[10px] text-slate-500">Strict Segregation of Duties Enforced</span>
            </div>
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                <tr>
                  <th className="p-2.5">Type</th>
                  <th className="p-2.5">Entity ID</th>
                  <th className="p-2.5">Segment</th>
                  <th className="p-2.5">Branch</th>
                  <th className="p-2.5">Assigned Maker</th>
                  <th className="p-2.5">Assigned Checker</th>
                  <th className="p-2.5">Source</th>
                  <th className="p-2.5">Status</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#E2E8F0]">
                {portfolioAssignments.length === 0 ? (
                  <tr><td colSpan={8} className="p-4 text-center text-[#5B6472]">No active portfolio assignments found.</td></tr>
                ) : (
                  portfolioAssignments.map((pa) => (
                    <tr key={pa.id} className="hover:bg-[#EFF5FB]">
                      <td className="p-2.5 font-bold text-blue-900">{pa.entityType}</td>
                      <td className="p-2.5 font-mono font-semibold">{pa.entityId}</td>
                      <td className="p-2.5">{pa.segmentId || '—'}</td>
                      <td className="p-2.5">{pa.branchId || '—'}</td>
                      <td className="p-2.5 font-semibold text-emerald-800">{pa.makerUserId || 'UNASSIGNED'}</td>
                      <td className="p-2.5 font-semibold text-blue-800">{pa.checkerUserId || 'UNASSIGNED'}</td>
                      <td className="p-2.5 text-[10px] font-mono text-slate-500">{pa.assignmentSource}</td>
                      <td className="p-2.5"><StatusChip label={pa.status} /></td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* Reassign Portfolio Modal */}
      {showReassignModal && (
        <div className="fixed inset-0 bg-[#00205B]/60 backdrop-blur-xs flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-xl border border-slate-200 shadow-2xl max-w-md w-full p-5 space-y-4">
            <div className="flex justify-between items-center border-b border-slate-100 pb-3">
              <h3 className="font-bold text-sm text-[#00205B] flex items-center gap-2">
                <GitMerge className="w-4 h-4 text-blue-700" />
                Administrative Portfolio Reassignment
              </h3>
              <button onClick={() => setShowReassignModal(false)} className="text-slate-400 hover:text-slate-600">
                <X className="w-4 h-4" />
              </button>
            </div>
            <div className="space-y-3 text-xs">
              <div>
                <label className="block font-semibold text-slate-700 mb-1">Entity Type</label>
                <select
                  value={reassignForm.entityType}
                  onChange={(e) => setReassignForm({ ...reassignForm, entityType: e.target.value })}
                  className="w-full border border-slate-300 rounded p-2 text-xs"
                >
                  <option value="CUSTOMER">Customer Master</option>
                  <option value="FACILITY">Credit Facility</option>
                  <option value="COLLATERAL">Collateral Master</option>
                </select>
              </div>
              <div>
                <label className="block font-semibold text-slate-700 mb-1">Entity ID / Account / CIF</label>
                <input
                  type="text"
                  value={reassignForm.entityId}
                  onChange={(e) => setReassignForm({ ...reassignForm, entityId: e.target.value })}
                  placeholder="e.g. 000001004 or ACC-CORP-001"
                  className="w-full border border-slate-300 rounded p-2 text-xs font-mono"
                />
              </div>
              <div>
                <label className="block font-semibold text-slate-700 mb-1">New Maker User (RO / CRO)</label>
                <select
                  value={reassignForm.newMakerId}
                  onChange={(e) => setReassignForm({ ...reassignForm, newMakerId: e.target.value })}
                  className="w-full border border-slate-300 rounded p-2 text-xs"
                >
                  <option value="">Select Maker...</option>
                  {allUsers.filter((u: any) => ['CRO', 'BRO', 'RO', 'COLLDOCOFF'].includes(u.role)).map((u: any) => (
                    <option key={u.id} value={u.username || u.id}>{u.fullName} ({u.username}) - {u.role}</option>
                  ))}
                </select>
              </div>
              <div>
                <label className="block font-semibold text-slate-700 mb-1">New Checker User (RM / BM)</label>
                <select
                  value={reassignForm.newCheckerId}
                  onChange={(e) => setReassignForm({ ...reassignForm, newCheckerId: e.target.value })}
                  className="w-full border border-slate-300 rounded p-2 text-xs"
                >
                  <option value="">Select Checker...</option>
                  {allUsers.filter((u: any) => ['BRMGR', 'SRM', 'CRM', 'BRM', 'DISTDIR', 'HODEPT'].includes(u.role)).map((u: any) => (
                    <option key={u.id} value={u.username || u.id}>{u.fullName} ({u.username}) - {u.role}</option>
                  ))}
                </select>
              </div>
              <div>
                <label className="block font-semibold text-slate-700 mb-1">Reassignment Reason</label>
                <textarea
                  value={reassignForm.reason}
                  onChange={(e) => setReassignForm({ ...reassignForm, reason: e.target.value })}
                  rows={2}
                  placeholder="Justification for administrative reassignment..."
                  className="w-full border border-slate-300 rounded p-2 text-xs"
                />
              </div>
            </div>
            <div className="flex justify-end gap-2 pt-2 border-t border-slate-100">
              <button
                onClick={() => setShowReassignModal(false)}
                className="btn-secondary py-1.5 px-3 text-xs"
              >
                Cancel
              </button>
              <button
                onClick={async () => {
                  if (!reassignForm.entityId || !reassignForm.newMakerId || !reassignForm.newCheckerId) {
                    showToast('Entity ID, Maker, and Checker are required.');
                    return;
                  }
                  try {
                    await cimsApi.reassignPortfolio(reassignForm);
                    showToast('Portfolio successfully reassigned!');
                    setShowReassignModal(false);
                    loadOrgAndMappingData();
                  } catch (e: any) {
                    showToast(e.message || 'Reassignment failed.');
                  }
                }}
                className="btn-primary py-1.5 px-3 text-xs"
              >
                Confirm Reassignment
              </button>
            </div>
          </div>
        </div>
      )}

      {/* --- Tab 1: Business Segments --- */}
      {activeTab === 'segments' && (
        <div className="space-y-4">
          <div className="flex justify-between items-center bg-white p-4 rounded-lg border border-[#E2E8F0]">
            <div>
              <h3 className="text-sm font-bold text-[#101828]">Business Segment Portfolio Units</h3>
              <p className="text-xs text-[#5B6472]">Core business divisions governing collateral ownership & portfolio segregation</p>
            </div>
            <button
              onClick={() => {
                setEditingSegment({ name: '', description: '', riskProfile: 'Medium', active: true });
                setShowSegmentModal(true);
              }}
              className="btn-primary py-1.5 px-3 text-xs"
            >
              <Plus className="w-3.5 h-3.5" />
              Add Business Segment
            </button>
          </div>

          <div className="cims-card overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                <tr>
                  <th className="p-3">Segment Name</th>
                  <th className="p-3">Description</th>
                  <th className="p-3">Risk Profile</th>
                  <th className="p-3">Status</th>
                  <th className="p-3 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#E2E8F0]">
                {segments.map((seg) => (
                  <tr key={seg.id} className="hover:bg-[#EFF5FB]">
                    <td className="p-3 font-semibold text-[#00205B]">{seg.name}</td>
                    <td className="p-3 text-[#5B6472]">{seg.description}</td>
                    <td className="p-3"><StatusChip label={seg.riskProfile || 'Medium'} /></td>
                    <td className="p-3"><StatusChip label={seg.active ? 'Active' : 'Inactive'} /></td>
                    <td className="p-3 text-right space-x-3">
                      <button
                        onClick={() => {
                          setEditingSegment(seg);
                          setShowSegmentModal(true);
                        }}
                        className="text-[#00205B] hover:underline font-semibold"
                      >
                        Edit
                      </button>
                      <button
                        onClick={async () => {
                          await onToggleSegmentStatus(seg.id, !seg.active);
                          showToast(`Segment status updated to ${!seg.active ? 'Active' : 'Inactive'}`);
                        }}
                        className="text-amber-700 hover:underline font-semibold"
                      >
                        {seg.active ? 'Deactivate' : 'Activate'}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* --- Tab 2: Users --- */}
      {activeTab === 'users' && (
        <div className="space-y-4">
          <div className="flex flex-col md:flex-row justify-between items-start md:items-center gap-3 bg-white p-4 rounded-lg border border-[#E2E8F0]">
            <div>
              <h3 className="text-sm font-bold text-[#101828]">User Accounts & Roles</h3>
              <p className="text-xs text-[#5B6472]">Manage staff accounts, role mappings, branch domiciliaries, and security locks</p>
            </div>
            <div className="flex items-center gap-3 w-full md:w-auto">
              <div className="relative flex-1 md:w-64">
                <Search className="w-3.5 h-3.5 absolute left-3 top-2.5 text-[#5B6472]" />
                <input
                  type="text"
                  placeholder="Search users..."
                  value={userSearch}
                  onChange={(e) => setUserSearch(e.target.value)}
                  className="pl-9 pr-8 py-1.5 text-xs bg-[#EFF5FB] border border-[#E2E8F0] rounded-md focus:outline-none focus:ring-1 focus:ring-[#3E7AB0] w-full text-[#101828]"
                />
                {userSearch && (
                  <button
                    onClick={() => setUserSearch('')}
                    className="absolute right-2.5 top-2.5 text-[#5B6472] hover:text-[#101828]"
                    title="Clear user search"
                  >
                    <X className="w-3.5 h-3.5" />
                  </button>
                )}
              </div>
              <button
                onClick={() => {
                  setEditingUser({
                    username: '',
                    name: '',
                    fullName: '',
                    email: '',
                    role: 'RO',
                    branch: 'Bole Special Branch',
                    segment: 'Corporate Banking',
                    active: true,
                  });
                  setShowUserModal(true);
                }}
                className="btn-primary py-1.5 px-3 text-xs whitespace-nowrap"
              >
                <Plus className="w-3.5 h-3.5" />
                Create New User
              </button>
            </div>
          </div>

          <div className="cims-card overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                <tr>
                  <th className="p-3">Username</th>
                  <th className="p-3">Full Name</th>
                  <th className="p-3">Role Code</th>
                  <th className="p-3">Domicile Branch</th>
                  <th className="p-3">Primary Segment</th>
                  <th className="p-3">Auth Source</th>
                  <th className="p-3">Status</th>
                  <th className="p-3 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#E2E8F0]">
                {allUsers
                  .filter((u) => {
                    if (!userSearch.trim()) return true;
                    const terms = userSearch.toLowerCase().split(/\s+/).filter(Boolean);
                    const userText = [u.username, u.name, u.fullName, u.role, u.branch, u.segment, u.email, u.authSource, u.employeeId]
                      .filter(Boolean)
                      .join(' ')
                      .toLowerCase();
                    return terms.every((t) => userText.includes(t));
                  })
                  .map((u) => (
                    <tr key={u.id || u.userId} className="hover:bg-[#EFF5FB]">
                      <td className="p-3 font-semibold text-[#00205B]">{u.username}</td>
                      <td className="p-3">{u.name || u.fullName}</td>
                      <td className="p-3 font-bold text-[#00205B]">{u.role}</td>
                      <td className="p-3">{u.branch}</td>
                      <td className="p-3">{u.segment}</td>
                      <td className="p-3">
                        <span className={`px-2 py-0.5 rounded text-[10px] font-bold ${
                          u.authSource === 'ACTIVE_DIRECTORY'
                            ? 'bg-indigo-100 text-indigo-800'
                            : 'bg-slate-100 text-slate-700'
                        }`}>
                          {u.authSource === 'ACTIVE_DIRECTORY' ? 'AD' : 'Local'}
                        </span>
                      </td>
                      <td className="p-3"><StatusChip label={u.active !== false ? 'Active' : 'Locked'} /></td>
                      <td className="p-3 text-right space-x-3">
                        <button
                          onClick={() => {
                            const isIfbSeg = (s?: string) => {
                              const up = (s || '').toUpperCase();
                              return up === 'IFB' || up.includes('INTEREST-FREE') || up.includes('INTEREST FREE');
                            };
                            const rawSegIds: string[] = Array.isArray(u.segmentIds)
                              ? u.segmentIds
                              : (typeof u.segmentIds === 'string' && u.segmentIds.trim()
                                  ? u.segmentIds.split(',').map((x: string) => x.trim()).filter(Boolean)
                                  : []);
                            const hadIfb = isIfbSeg(u.segment) || rawSegIds.some(isIfbSeg);
                            const cleanSegIds = rawSegIds.filter((s) => !isIfbSeg(s));
                            const cleanPrimary = isIfbSeg(u.segment) ? (cleanSegIds[0] || 'Corporate Banking') : (u.segment || 'Corporate Banking');
                            setEditingUser({
                              ...u,
                              segment: cleanPrimary,
                              segmentIds: cleanSegIds.length ? cleanSegIds : [cleanPrimary],
                              bankingType: u.bankingType && u.bankingType !== 'ALL' ? u.bankingType : (hadIfb ? 'IFB' : (u.bankingType || 'ALL')),
                            });
                            setShowUserModal(true);
                          }}
                          className="text-[#00205B] hover:underline font-semibold"
                        >
                          Edit
                        </button>
                        <button
                          onClick={() => {
                            setSelectedEmailUser(u);
                            setEmailSubject(`CBAIMS Notification: Test Dispatch to ${u.name || u.fullName || u.username}`);
                            setEmailBody(`Dear ${u.name || u.fullName || u.username},\n\nThis is an administrative test notification dispatched from the CBAIMS Admin Console to verify your configured email channel connectivity.\n\nAccount: ${u.username}\nRole: ${u.role}\nBranch: ${u.branch}\nSegment: ${u.segment}\n\nThank you,\nCBAIMS System Administration`);
                            setEmailResult(null);
                            setEmailError('');
                            setShowSendEmailModal(true);
                          }}
                          className="text-blue-600 hover:underline font-semibold"
                          title={`Send test email to ${u.email || u.username}`}
                        >
                          Send Email
                        </button>
                        <button
                          onClick={async () => {
                            await onToggleUserStatus(u.id || u.userId, u.active === false);
                            showToast(`User account ${u.username} is now ${u.active === false ? 'Active' : 'Locked'}`);
                          }}
                          className="text-amber-700 hover:underline font-semibold"
                        >
                          {u.active !== false ? 'Lock' : 'Unlock'}
                        </button>
                      </td>
                    </tr>
                  ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* --- Tab 2B: AD Access Requests Oversight & Approvals --- */}
      {activeTab === 'access-requests' && (
        <div className="space-y-4">
          <div className="bg-white p-4 rounded-lg border border-[#E2E8F0] flex flex-wrap items-center justify-between gap-3">
            <div>
              <h3 className="text-sm font-bold text-[#101828]">Access Request Oversight</h3>
              <p className="text-xs text-[#5B6472]">
                Directory:{' '}
                <strong className={adStatusInfo?.enabled ? 'text-emerald-700' : 'text-slate-600'}>
                  {adStatusInfo?.enabled ? 'Connected' : 'Local Mode'}
                </strong>
              </p>
            </div>
            <div className="flex items-center gap-2">
              <select
                value={accessReqStatusFilter}
                onChange={(e) => {
                  setAccessReqStatusFilter(e.target.value);
                  loadAccessAdminData(e.target.value);
                }}
                className="input-field text-xs py-1 px-2"
              >
                <option value="ALL">All Statuses</option>
                <option value="PENDING_APPROVAL">Pending Approval</option>
                <option value="RETURNED">Returned</option>
                <option value="APPROVED">Approved</option>
                <option value="REJECTED">Rejected</option>
                <option value="CANCELLED">Cancelled</option>
              </select>
              <button
                type="button"
                onClick={() => loadAccessAdminData()}
                className="btn-secondary py-1.5 px-3 text-xs flex items-center gap-1"
              >
                <RefreshCw className={`w-3.5 h-3.5 ${loadingAccessAdmin ? 'animate-spin' : ''}`} />
                Refresh
              </button>
            </div>
          </div>

          <AccessRequestsPanel
            currentUser={currentUser}
            branches={branches}
            orgUnits={orgUnits}
            segments={segments}
            onProvisioned={() => loadAccessAdminData()}
          />

          <div className="cims-card overflow-x-auto">
            <div className="p-3 border-b border-[#E2E8F0] font-bold text-xs text-[#00205B] bg-slate-50">
              All Employee Access Requests ({adminAccessRequests.length})
            </div>
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                <tr>
                  <th className="p-3">Request #</th>
                  <th className="p-3">Employee</th>
                  <th className="p-3">Role</th>
                  <th className="p-3">Branch / District / Sector</th>
                  <th className="p-3">Tier &amp; Approver</th>
                  <th className="p-3">Status</th>
                  <th className="p-3 text-right">Admin Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#E2E8F0]">
                {adminAccessRequests.map((req) => (
                  <tr key={req.id} className="hover:bg-[#EFF5FB]">
                    <td className="p-3 font-mono font-bold text-[#00205B]">{req.requestNumber}</td>
                    <td className="p-3">
                      <div className="font-semibold">{req.fullName}</div>
                      <div className="text-[10px] text-slate-500">{req.adUsername}</div>
                    </td>
                    <td className="p-3 font-bold">{req.requestedRole}</td>
                    <td className="p-3">{req.requestedProcessingCenter || req.requestedDistrict || req.requestedBranch || 'Head Office'}</td>
                    <td className="p-3">
                      <div className="font-semibold">{req.approvalTier}</div>
                      <div className="text-[10px] text-slate-500">
                        {req.assignedApproverName || req.routingWarning || req.requiredApproverRole}
                      </div>
                    </td>
                    <td className="p-3"><StatusChip label={req.status} /></td>
                    <td className="p-3 text-right">
                      {req.status === 'PENDING_APPROVAL' && (
                        <button
                          type="button"
                          onClick={async () => {
                            await cimsApi.recalculateAccessRequestRouting(req.id);
                            showToast(`Re-evaluated routing for ${req.requestNumber}`);
                            await loadAccessAdminData();
                          }}
                          className="text-blue-700 hover:underline font-semibold"
                        >
                          Re-route Approver
                        </button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* --- Tab 3: Permissions Matrix (Interactive Editable) --- */}
      {activeTab === 'permissions' && (
        <div className="space-y-4">
          <div className="flex flex-col md:flex-row md:items-center justify-between gap-3 bg-white p-4 rounded-lg border border-[#E2E8F0]">
            <div>
              <h3 className="text-sm font-bold text-[#101828]">Role × Screen Permission Matrix</h3>
              <p className="text-xs text-[#5B6472]">Granular permissions governing screen visibility, creation, editing, checker approval, and deletion</p>
            </div>
            <div className="flex items-center gap-3">
              <div className="flex items-center gap-1.5">
                <label className="text-xs font-semibold text-[#5B6472]">Filter Role:</label>
                <select
                  value={selectedRoleFilter}
                  onChange={(e) => setSelectedRoleFilter(e.target.value)}
                  className="input-field text-xs py-1 px-2 font-semibold text-[#00205B]"
                >
                  <option value="ALL">All Roles ({ALL_ROLES.length})</option>
                  {ALL_ROLES.map((r) => (
                    <option key={r} value={r}>{ROLE_LABELS[r] || r}</option>
                  ))}
                </select>
              </div>
              <button
                onClick={handleSaveAllPermissions}
                disabled={savingPerms}
                className="btn-primary py-1.5 px-4 text-xs font-bold flex items-center gap-1.5"
              >
                <Save className="w-3.5 h-3.5" />
                {savingPerms ? 'Saving Matrix...' : 'Save Permissions Matrix'}
              </button>
            </div>
          </div>

          <div className="cims-card overflow-x-auto max-h-[600px]">
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold sticky top-0 z-10">
                <tr>
                  <th className="p-3 bg-[#EFF5FB]">Role Code</th>
                  <th className="p-3 bg-[#EFF5FB]">Screen / Module</th>
                  <th className="p-3 text-center bg-[#EFF5FB]">View</th>
                  <th className="p-3 text-center bg-[#EFF5FB]">Create</th>
                  <th className="p-3 text-center bg-[#EFF5FB]">Edit</th>
                  <th className="p-3 text-center bg-[#EFF5FB] text-emerald-800">Approve (Checker)</th>
                  <th className="p-3 text-center bg-[#EFF5FB] text-red-800">Delete</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#E2E8F0]">
                {filteredPermissions.map((p) => (
                  <tr key={p.id} className="hover:bg-[#EFF5FB]">
                    <td className="p-3 font-bold text-[#173F63]">{p.roleCode}</td>
                    <td className="p-3 font-semibold text-[#101828]">{p.screenName}</td>

                    {/* View Checkbox */}
                    <td className="p-3 text-center">
                      <input
                        type="checkbox"
                        checked={p.canView}
                        onChange={() => handleTogglePerm(p.id, 'canView')}
                        className="w-4 h-4 text-[#00205B] rounded border-[#E2E8F0] focus:ring-[#3E7AB0] cursor-pointer"
                      />
                    </td>

                    {/* Create Checkbox */}
                    <td className="p-3 text-center">
                      <input
                        type="checkbox"
                        checked={p.canCreate}
                        onChange={() => handleTogglePerm(p.id, 'canCreate')}
                        className="w-4 h-4 text-[#00205B] rounded border-[#E2E8F0] focus:ring-[#3E7AB0] cursor-pointer"
                      />
                    </td>

                    {/* Edit Checkbox */}
                    <td className="p-3 text-center">
                      <input
                        type="checkbox"
                        checked={p.canEdit}
                        onChange={() => handleTogglePerm(p.id, 'canEdit')}
                        className="w-4 h-4 text-[#00205B] rounded border-[#E2E8F0] focus:ring-[#3E7AB0] cursor-pointer"
                      />
                    </td>

                    {/* Approve Checkbox */}
                    <td className="p-3 text-center bg-emerald-50/50">
                      <input
                        type="checkbox"
                        checked={p.canApprove}
                        onChange={() => handleTogglePerm(p.id, 'canApprove')}
                        className="w-4 h-4 text-emerald-600 rounded border-[#E2E8F0] focus:ring-emerald-500 cursor-pointer"
                      />
                    </td>

                    {/* Delete Checkbox */}
                    <td className="p-3 text-center bg-red-50/50">
                      <input
                        type="checkbox"
                        checked={p.canDelete}
                        onChange={() => handleTogglePerm(p.id, 'canDelete')}
                        className="w-4 h-4 text-red-600 rounded border-[#E2E8F0] focus:ring-red-500 cursor-pointer"
                      />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* --- Tab 4: Branch Hierarchy --- */}
      {activeTab === 'branches' && (() => {
        const operationalBranches = branches.filter((b) => (b.type || '').toLowerCase() !== 'districtoffice');
        const districtNameFor = (b: Branch) => {
          const ref = b.canonicalDistrictId || b.parentDistrictId || 'Head Office';
          const matched = orgDistricts.find((d: any) => d.id === ref || d.code === ref || d.name === ref);
          return matched ? matched.name : ref;
        };
        return (
        <div className="space-y-4">
          <div className="flex justify-between items-center bg-white p-4 rounded-lg border border-[#E2E8F0]">
            <div>
              <h3 className="text-sm font-bold text-[#101828]">Operating Branch Directory & District Assignment</h3>
              <p className="text-xs text-[#5B6472]">Customer-serving branches mapped cleanly to their parent District Office ({orgDistricts.length || 14} canonical districts)</p>
            </div>
            <button
              onClick={() => {
                setEditingBranch({ code: '', name: '', type: 'Branch', parentDistrictId: orgDistricts[0]?.id || 'Head Office', canonicalDistrictId: orgDistricts[0]?.id, active: true });
                setShowBranchModal(true);
              }}
              className="btn-primary py-1.5 px-3 text-xs"
            >
              <Plus className="w-3.5 h-3.5" />
              Add Branch
            </button>
          </div>

          <div className="cims-card overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                <tr>
                  <th className="p-3">Branch Code</th>
                  <th className="p-3">Branch Name</th>
                  <th className="p-3">Type</th>
                  <th className="p-3">Parent District</th>
                  <th className="p-3">Status</th>
                  <th className="p-3 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#E2E8F0]">
                {operationalBranches.map((b) => (
                  <tr key={b.id} className="hover:bg-[#EFF5FB]">
                    <td className="p-3 font-semibold text-[#00205B]">{b.code}</td>
                    <td className="p-3">{b.name}</td>
                    <td className="p-3 font-medium text-[#00205B]">{b.type}</td>
                    <td className="p-3">{districtNameFor(b)}</td>
                    <td className="p-3"><StatusChip label={b.active !== false ? 'Active' : 'Inactive'} /></td>
                    <td className="p-3 text-right space-x-3">
                      <button
                        onClick={() => {
                          setEditingBranch(b);
                          setShowBranchModal(true);
                        }}
                        className="text-[#00205B] hover:underline font-semibold"
                      >
                        Edit
                      </button>
                      <button
                        onClick={async () => {
                          await onSaveBranch({ ...b, active: b.active === false });
                          showToast(`Branch ${b.code} updated.`);
                        }}
                        className="text-amber-700 hover:underline font-semibold"
                      >
                        {b.active !== false ? 'Deactivate' : 'Activate'}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
        );
      })()}

      {/* --- Tab 5: Approval Workflows (Single Source of Truth) --- */}
      {activeTab === 'approval-configs' && (
        <div className="space-y-4">
          <div className="flex justify-between items-center bg-white p-4 rounded-lg border border-[#E2E8F0]">
            <div>
              <h3 className="text-sm font-bold text-[#101828]">Configurable Multi-Stage Approval Workflows</h3>
              <p className="text-xs text-[#5B6472]">Single source of truth for Normal Maker–Checker and per-Exception-Type approval chains (dynamically add, remove, and reorder stages)</p>
            </div>
            <button
              onClick={() => {
                setModalError(null);
                setEditingApproval({
                  workflowName: '',
                  workflowKind: 'NORMAL',
                  transactionType: '',
                  requestTypeScope: 'ALL',
                  segmentScope: 'ALL',
                  makerRole: 'RO',
                  approvalLevels: 1,
                  level1Role: 'RM',
                  level2Role: '',
                  bulkApproveAllowed: false,
                  slaHours: 24,
                  active: true,
                  stages: [
                    { stageOrder: 1, stageName: 'Relationship Manager Checker Review', approverRole: 'RM', orgLevel: 'BRANCH', active: true },
                  ],
                });
                setShowApprovalModal(true);
              }}
              className="btn-primary py-1.5 px-3 text-xs"
            >
              <Plus className="w-3.5 h-3.5" />
              Add Approval Workflow
            </button>
          </div>

          <div className="cims-card overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                <tr>
                  <th className="p-3">Workflow Name & Scope</th>
                  <th className="p-3">Kind</th>
                  <th className="p-3">Maker Role</th>
                  <th className="p-3">Configured Approval Stages Chain</th>
                  <th className="p-3 text-center">Bulk</th>
                  <th className="p-3 text-right">SLA</th>
                  <th className="p-3">Status</th>
                  <th className="p-3 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#E2E8F0]">
                {[...approvalConfigs]
                  .sort((a, b) => Number(b.active) - Number(a.active))
                  .map((cfg) => {
                    const orderedStages = (cfg.stages && cfg.stages.length > 0
                      ? [...cfg.stages].filter(s => s.active !== false).sort((a, b) => a.stageOrder - b.stageOrder)
                      : [
                          { stageOrder: 1, stageName: 'Stage 1', approverRole: cfg.level1Role, orgLevel: inferOrgLevelFromRole(cfg.level1Role), active: true },
                          ...(cfg.approvalLevels >= 2 && cfg.level2Role
                            ? [{ stageOrder: 2, stageName: 'Stage 2', approverRole: cfg.level2Role, orgLevel: inferOrgLevelFromRole(cfg.level2Role), active: true }]
                            : []),
                        ]);
                    const isExc = cfg.workflowKind === 'EXCEPTION' || Boolean(cfg.exceptionType);
                    return (
                      <tr key={cfg.id} className={`hover:bg-[#EFF5FB] ${!cfg.active ? 'opacity-55 bg-slate-50/70' : ''}`}>
                        <td className="p-3">
                          <div className="font-bold text-[#00205B]">{cfg.workflowName || cfg.transactionType}</div>
                          <div className="text-[10px] text-[#5B6472] font-mono">{cfg.transactionType}</div>
                          {cfg.exceptionType && (
                            <div className="text-[10px] text-amber-700 font-semibold mt-0.5">Exception: {cfg.exceptionType}</div>
                          )}
                          {cfg.segmentScope && cfg.segmentScope !== 'ALL' && (
                            <div className="text-[10px] text-blue-700">Segment: {cfg.segmentScope}</div>
                          )}
                        </td>
                        <td className="p-3">
                          <span className={`px-2 py-0.5 rounded-full text-[10px] font-bold border ${isExc ? 'bg-amber-50 text-amber-800 border-amber-200' : 'bg-blue-50 text-blue-800 border-blue-200'}`}>
                            {isExc ? 'EXCEPTION' : 'NORMAL'}
                          </span>
                        </td>
                        <td className="p-3 font-mono font-semibold text-slate-700">{cfg.makerRole || 'RO'}</td>
                        <td className="p-3">
                          <div className="flex flex-wrap items-center gap-1">
                            {orderedStages.map((st, idx) => (
                              <React.Fragment key={st.id || idx}>
                                <span className="px-2 py-0.5 rounded bg-slate-100 border border-slate-300 text-[10px] font-bold text-[#00205B]">
                                  {idx + 1}. {String(st.approverRole || '').split(',').map((r: string) => r.trim()).filter(Boolean).join(' / ')} <span className="text-slate-500 font-normal">({st.orgLevel})</span>
                                </span>
                                {idx < orderedStages.length - 1 && <span className="text-slate-400">→</span>}
                              </React.Fragment>
                            ))}
                            <span className="text-slate-400">→</span>
                            <span className="px-2 py-0.5 rounded bg-emerald-50 border border-emerald-200 text-[10px] font-bold text-emerald-800">
                              {isExc ? 'Resume Normal' : 'Approved'}
                            </span>
                          </div>
                        </td>
                        <td className="p-3 text-center">{cfg.bulkApproveAllowed ? 'Yes' : 'No'}</td>
                        <td className="p-3 text-right tabular-nums font-semibold">{cfg.slaHours}h</td>
                        <td className="p-3"><StatusChip label={cfg.active ? 'Active' : 'Disabled'} /></td>
                        <td className="p-3 text-right space-x-2 whitespace-nowrap">
                          <button
                            onClick={() => {
                              setModalError(null);
                              setEditingApproval({
                                ...cfg,
                                workflowName: cfg.workflowName || cfg.transactionType,
                                workflowKind: isExc ? 'EXCEPTION' : 'NORMAL',
                                stages: orderedStages,
                              });
                              setShowApprovalModal(true);
                            }}
                            className="text-[#00205B] hover:underline font-semibold"
                          >
                            Edit Stages
                          </button>
                          {cfg.active && (
                            <button
                              onClick={async () => {
                                await onSaveApprovalConfig({ ...cfg, active: false, stages: orderedStages });
                                showToast(`Workflow '${cfg.workflowName || cfg.transactionType}' deactivated.`);
                              }}
                              className="text-rose-700 hover:underline font-semibold"
                            >
                              Disable
                            </button>
                          )}
                        </td>
                      </tr>
                    );
                  })}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* --- Tab 6: Reminder Schedules --- */}
      {activeTab === 'reminders' && (
        <div className="space-y-4">
          <div className="flex justify-between items-center bg-white p-4 rounded-lg border border-[#E2E8F0]">
            <div>
              <h3 className="text-sm font-bold text-[#101828]">Policy Expiry Pre-Alert Reminder Schedules (US-09.2)</h3>
              <p className="text-xs text-[#5B6472]">Configured working-day offsets below trigger the reminder engine; changes are applied to runtime scheduling immediately after save.</p>
            </div>
            <button
              onClick={() => openReminderEditor()}
              className="btn-primary py-1.5 px-3 text-xs"
            >
              <Plus className="w-3.5 h-3.5" />
              Add Reminder Schedule
            </button>
          </div>

          <div className="cims-card overflow-x-auto">
            {reminderSchedules.length === 0 ? (
              <div className="p-8 text-center text-xs text-[#5B6472] space-y-2">
                <div className="font-bold text-[#00205B]">No Configurable Reminder Rules Active</div>
                <p>No scheduled expiry reminder rules exist. The notification engine will not generate automated expiry reminders until an administrator creates and activates a schedule rule.</p>
              </div>
            ) : (
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                <tr>
                  <th className="p-3">Reminder Name</th>
                  <th className="p-3">Audience</th>
                  <th className="p-3">Offset &amp; Trigger Basis</th>
                  <th className="p-3">Recurrence / Limit</th>
                  <th className="p-3">Channels</th>
                  <th className="p-3">Recipients</th>
                  <th className="p-3">Status</th>
                  <th className="p-3 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#E2E8F0]">
                {reminderSchedules.map((r) => (
                  <tr key={r.id} className="hover:bg-[#EFF5FB]">
                    <td className="p-3 font-bold text-[#00205B]">
                      <div>{r.name || r.id}</div>
                      <div className="text-[10px] font-normal text-[#5B6472]">TZ: {r.timezone || 'Africa/Addis_Ababa'} @ {r.expiryReferenceTime || '17:00'}</div>
                    </td>
                    <td className="p-3">
                      <span className={`px-2 py-0.5 rounded font-semibold text-[11px] ${r.audience === 'Customer' ? 'bg-amber-100 text-amber-900' : 'bg-blue-100 text-blue-900'}`}>
                        {r.audience || 'Staff'}
                      </span>
                    </td>
                    <td className="p-3 font-bold text-[#00205B] tabular-nums">
                      {r.triggerBasis === 'After Expiry' ? `T + ${r.offsetDays ?? r.daysBeforeExpiry}` : `T - ${r.offsetDays ?? r.daysBeforeExpiry}`}{' '}
                      {r.offsetUnit === 'MINUTES' ? 'Minutes' : `Days (${r.dayType || 'Working Day'})`}
                    </td>
                    <td className="p-3">
                      <div className="font-semibold text-[#101828]">{r.recurrence || 'One-time'}</div>
                      {(r.recurrenceUnit === 'MINUTES' || r.offsetUnit === 'MINUTES') && (
                        <span className="inline-block px-1.5 py-0.5 rounded text-[10px] font-bold bg-amber-100 text-amber-800 border border-amber-300">
                          Minute Precision
                        </span>
                      )}
                      <div className="text-[10px] text-[#5B6472]">Until: {r.continueUntil || 'Renewed'}</div>
                    </td>
                    <td className="p-3 font-medium">{r.channelsJson}</td>
                    <td className="p-3 font-mono text-[11px]">{r.audience === 'Customer' ? 'Customer Contact' : r.recipientRolesJson}</td>
                    <td className="p-3"><StatusChip label={r.active ? 'Active' : 'Paused'} /></td>
                    <td className="p-3 text-right">
                      <button
                        onClick={() => openReminderEditor(r)}
                        className="text-[#00205B] hover:underline font-semibold"
                      >
                        Configure
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            )}
          </div>
        </div>
      )}

      {/* --- Tab 7: Approved Insurers --- */}
      {activeTab === 'insurers' && (
        <div className="space-y-4">
          <div className="flex justify-between items-center bg-white p-4 rounded-lg border border-[#E2E8F0]">
            <div>
              <h3 className="text-sm font-bold text-[#101828]">Approved Insurance Companies List</h3>
              <p className="text-xs text-[#5B6472]">National Bank of Ethiopia licensed underwriters approved for collateral coverage</p>
            </div>
            <button
              onClick={() => {
                setEditingInsurer({ name: '', active: true });
                setShowInsurerModal(true);
              }}
              className="btn-primary py-1.5 px-3 text-xs"
            >
              <Plus className="w-3.5 h-3.5" />
              Add Approved Insurer
            </button>
          </div>

          <div className="cims-card overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                <tr>
                  <th className="p-3">Insurer ID</th>
                  <th className="p-3">Company Name</th>
                  <th className="p-3">Status</th>
                  <th className="p-3 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#E2E8F0]">
                {insurers.map((ins) => (
                  <tr key={ins.id} className="hover:bg-[#EFF5FB]">
                    <td className="p-3 font-mono text-[#00205B]">{ins.id}</td>
                    <td className="p-3 font-bold text-[#00205B]">{ins.name}</td>
                    <td className="p-3"><StatusChip label={ins.active ? 'Approved' : 'Suspended'} /></td>
                    <td className="p-3 text-right space-x-3">
                      <button
                        onClick={() => {
                          setEditingInsurer(ins);
                          setShowInsurerModal(true);
                        }}
                        className="text-[#00205B] hover:underline font-semibold"
                      >
                        Edit
                      </button>
                      <button
                        onClick={async () => {
                          await onSaveInsurer({ ...ins, active: !ins.active });
                          showToast(`Insurer ${ins.name} status updated.`);
                        }}
                        className="text-amber-700 hover:underline font-semibold"
                      >
                        {ins.active ? 'Suspend' : 'Approve'}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* --- Tab 8: Collateral Taxonomy --- */}
      {activeTab === 'taxonomy' && (() => {
        const q = taxonomySearch.trim().toLowerCase();
        const filteredTaxonomies = taxonomies.filter((tax) => {
          if (!q) return true;
          return [
            tax.category,
            tax.subCategory,
            tax.cbsTypeCode,
            tax.cbsCategoryCode,
            tax.fieldProfile,
            tax.mandatoryCoverageType,
            tax.notes,
          ]
            .filter(Boolean)
            .some((v) => String(v).toLowerCase().includes(q));
        });
        return (
        <div className="space-y-4">
          <div className="flex flex-wrap justify-between items-center gap-3 bg-white p-4 rounded-lg border border-[#E2E8F0]">
            <div>
              <h3 className="text-sm font-bold text-[#101828]">Collateral Asset Taxonomy, CBS Codes &amp; Asset Field Profiles</h3>
              <p className="text-xs text-[#5B6472]">
                Admin-configured collateral matrix propagated system-wide across registration wizards, CBS sync/enrichment, mandatory documents, and insurance adequacy.
              </p>
            </div>
            <div className="flex items-center gap-2">
              <div className="relative">
                <Search className="w-3.5 h-3.5 text-slate-400 absolute left-2.5 top-2" />
                <input
                  type="text"
                  value={taxonomySearch}
                  onChange={(e) => setTaxonomySearch(e.target.value)}
                  placeholder="Filter by category, CBS code, profile..."
                  className="input-field pl-8 py-1.5 text-xs w-64"
                />
              </div>
              <button
                onClick={() => {
                  setModalError(null);
                  setEditingTaxonomy({
                    category: taxonomies?.[0]?.category || 'Property',
                    subCategory: '',
                    cbsTypeCode: '',
                    cbsCategoryCode: '',
                    fieldProfile: 'GENERAL',
                    insuranceMandatory: true,
                    insurancePolicyMode: 'MANDATORY',
                    mandatoryCoverageType: 'Fire and Lightning insurance',
                    notes: '',
                    active: true,
                  });
                  setShowTaxonomyModal(true);
                }}
                className="btn-primary py-1.5 px-3 text-xs"
              >
                <Plus className="w-3.5 h-3.5" />
                Add Taxonomy Rule
              </button>
            </div>
          </div>

          <div className="cims-card overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                <tr>
                  <th className="p-3">CBS Type / Cat</th>
                  <th className="p-3">Collateral Type</th>
                  <th className="p-3">Collateral Category</th>
                  <th className="p-3">Field Profile</th>
                  <th className="p-3">Insurance Requirement</th>
                  <th className="p-3">Mandatory Coverage</th>
                  <th className="p-3">Status</th>
                  <th className="p-3 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#E2E8F0]">
                {filteredTaxonomies.map((tax) => (
                  <tr key={tax.id} className={`hover:bg-[#EFF5FB] ${tax.active === false ? 'opacity-60 bg-slate-50' : ''}`}>
                    <td className="p-3 font-mono text-[11px] whitespace-nowrap">
                      <span className="inline-block bg-slate-100 border border-slate-200 px-1.5 py-0.5 rounded font-bold text-[#00205B]">
                        {tax.cbsTypeCode || '—'}
                      </span>
                      {' / '}
                      <span className="inline-block bg-blue-50 border border-blue-200 px-1.5 py-0.5 rounded font-bold text-blue-900">
                        {tax.cbsCategoryCode || '—'}
                      </span>
                    </td>
                    <td className="p-3 font-bold text-[#00205B]">{tax.category}</td>
                    <td className="p-3 font-medium text-[#101828]">
                      <div>{tax.subCategory}</div>
                      {tax.notes && <div className="text-[10px] text-amber-700 mt-0.5">{tax.notes}</div>}
                    </td>
                    <td className="p-3">
                      <span className="inline-block px-2 py-0.5 rounded bg-indigo-50 text-indigo-800 border border-indigo-200 font-mono text-[10px] font-semibold">
                        {tax.fieldProfile || inferFieldProfile(tax.category, tax.subCategory)}
                      </span>
                      {tax.defaultHaircut != null && (
                        <div className="text-[10px] text-slate-500 mt-0.5">Default Haircut: {tax.defaultHaircut}%</div>
                      )}
                    </td>
                    <td className="p-3">
                      <StatusChip
                        label={
                          tax.insurancePolicyMode === 'BEST_PRACTICE'
                            ? 'Best Practice (Yes)'
                            : tax.insuranceMandatory
                              ? 'Mandatory'
                              : 'Optional / No'
                        }
                      />
                    </td>
                    <td className="p-3 text-[#00205B] max-w-xs">{tax.mandatoryCoverageType || 'N/A'}</td>
                    <td className="p-3">
                      <StatusChip label={tax.active !== false ? 'Active' : 'Inactive'} />
                    </td>
                    <td className="p-3 text-right whitespace-nowrap space-x-2">
                      <button
                        onClick={() => {
                          setModalError(null);
                          setEditingTaxonomy({
                            ...tax,
                            fieldProfile: tax.fieldProfile || inferFieldProfile(tax.category, tax.subCategory),
                            insurancePolicyMode: tax.insurancePolicyMode || (tax.insuranceMandatory ? 'MANDATORY' : 'OPTIONAL'),
                          });
                          setShowTaxonomyModal(true);
                        }}
                        className="text-[#00205B] hover:underline font-semibold"
                      >
                        Edit Rule
                      </button>
                      {onToggleTaxonomyStatus && (
                        <button
                          onClick={() => executeModalSave(
                            () => onToggleTaxonomyStatus(tax.id, tax.active === false),
                            `Taxonomy '${tax.subCategory}' marked ${tax.active === false ? 'Active' : 'Inactive'}.`,
                            () => {}
                          )}
                          className={`font-semibold hover:underline ${tax.active === false ? 'text-emerald-700' : 'text-amber-700'}`}
                        >
                          {tax.active === false ? 'Activate' : 'Deactivate'}
                        </button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
        );
      })()}

      {/* --- Tab 9: Mandatory Document Rules --- */}
      {activeTab === 'doc-rules' && (
        <div className="space-y-4">
          <div className="flex flex-wrap justify-between items-center gap-3 bg-white p-4 rounded-lg border border-[#E2E8F0]">
            <div>
              <h3 className="text-sm font-bold text-[#101828]">Mandatory Collateral &amp; Insurance Document Rules</h3>
              <p className="text-xs text-[#5B6472]">Configure required document checklists for Collateral Registration and Insurance Policy workflows</p>
            </div>
            <div className="flex flex-wrap items-center gap-2">
              <div className="inline-flex rounded-md border border-[#E2E8F0] bg-slate-50 p-0.5 text-xs">
                {(['ALL', 'COLLATERAL', 'INSURANCE'] as const).map((scope) => (
                  <button
                    key={scope}
                    type="button"
                    onClick={() => setDocRuleScopeFilter(scope)}
                    className={`px-2.5 py-1 rounded font-semibold transition-colors ${
                      docRuleScopeFilter === scope ? 'bg-[#00205B] text-white' : 'text-[#5B6472] hover:text-[#101828]'
                    }`}
                  >
                    {scope === 'ALL' ? 'All Rules' : scope === 'COLLATERAL' ? 'Collateral Rules' : 'Insurance Policy Rules'}
                  </button>
                ))}
              </div>
              {onDeleteAllMandatoryDocRules && mandatoryDocRules.length > 0 && (
                <button
                  onClick={async () => {
                    if (await confirmAction(`Are you sure you want to remove ALL ${mandatoryDocRules.length} mandatory document rules? This cannot be undone.`)) {
                      try {
                        await onDeleteAllMandatoryDocRules();
                        showToast('All mandatory document rules have been removed.');
                      } catch (e: any) {
                        showToast(e?.message || 'Failed to remove all document rules.');
                      }
                    }
                  }}
                  className="bg-red-50 text-red-700 hover:bg-red-100 border border-red-200 py-1.5 px-3 text-xs font-semibold rounded-md flex items-center gap-1.5 transition-colors"
                >
                  <Trash2 className="w-3.5 h-3.5" />
                  Remove All Rules
                </button>
              )}
              <button
                onClick={() => {
                  setModalError(null);
                  setEditingDocRule({
                    segment: 'All Segments',
                    collateralCategory: 'Insurance Policy',
                    collateralType: 'All',
                    documentType: '',
                    mandatory: true,
                    exceptionAllowed: true,
                    active: true,
                  });
                  setShowDocRuleModal(true);
                }}
                className="btn-secondary py-1.5 px-3 text-xs flex items-center gap-1.5"
              >
                <Plus className="w-3.5 h-3.5" />
                Add Insurance Document Rule
              </button>
              <button
                onClick={() => {
                  setModalError(null);
                  setEditingDocRule({ segment: 'All Segments', collateralCategory: 'All Categories', collateralType: 'All', documentType: '', mandatory: true, exceptionAllowed: true, active: true });
                  setShowDocRuleModal(true);
                }}
                className="btn-primary py-1.5 px-3 text-xs flex items-center gap-1.5"
              >
                <Plus className="w-3.5 h-3.5" />
                Add Document Rule
              </button>
            </div>
          </div>

          <div className="cims-card overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                <tr>
                  <th className="p-3">Collateral Type / Policy Context</th>
                  <th className="p-3">Category / Module</th>
                  <th className="p-3">Business Segment</th>
                  <th className="p-3">Required Document Type</th>
                  <th className="p-3">Ownership Scope</th>
                  <th className="p-3">Applicability</th>
                  <th className="p-3">Requirement</th>
                  <th className="p-3">Status</th>
                  <th className="p-3 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#E2E8F0]">
                {mandatoryDocRules
                  .filter((rule) => {
                    const isIns = ['insurance policy', 'insurance'].includes((rule.collateralCategory || '').trim().toLowerCase());
                    if (docRuleScopeFilter === 'INSURANCE') return isIns;
                    if (docRuleScopeFilter === 'COLLATERAL') return !isIns;
                    return true;
                  })
                  .map((rule) => (
                  <tr key={rule.id} className="hover:bg-[#EFF5FB]">
                    <td className="p-3 font-medium text-[#00205B]">{rule.collateralType || 'All Types'}</td>
                    <td className="p-3 font-bold text-[#00205B]">{rule.collateralCategory}</td>
                    <td className="p-3 font-medium text-[#00205B]">{rule.segment || 'All Segments'}</td>
                    <td className="p-3 font-semibold">{rule.documentType}</td>
                    <td className="p-3">{rule.ownershipCondition || 'Any'}</td>
                    <td className="p-3">{rule.applicabilityCondition || 'Standard'}</td>
                    <td className="p-3">
                      <StatusChip label={rule.mandatory ? 'Mandatory' : 'Recommended'} />
                    </td>
                    <td className="p-3">
                      <StatusChip label={rule.active !== false ? 'Active' : 'Disabled'} />
                    </td>
                    <td className="p-3 text-right space-x-3">
                      <button
                        onClick={() => {
                          setModalError(null);
                          setEditingDocRule(rule);
                          setShowDocRuleModal(true);
                        }}
                        className="text-[#00205B] hover:underline font-semibold"
                      >
                        Edit
                      </button>
                      {onDeleteMandatoryDocRule && (
                        <button
                          onClick={async () => {
                            if (await confirmAction(`Are you sure you want to delete mandatory document rule "${rule.documentType}" for ${rule.collateralCategory}?`)) {
                              try {
                                await onDeleteMandatoryDocRule(rule.id);
                                showToast(`Document rule "${rule.documentType}" deleted successfully.`);
                              } catch (e: any) {
                                showToast(e?.message || 'Failed to delete document rule.');
                              }
                            }
                          }}
                          className="text-red-600 hover:underline font-semibold"
                        >
                          Delete
                        </button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* --- Tab 10: System Parameters --- */}
      {activeTab === 'parameters' && (
        <div className="space-y-4">
          {/* SYSADMIN-only Persisted CBS Integration Mode Switcher */}
          <div className="bg-white p-4 rounded-lg border border-[#E2E8F0] flex flex-col sm:flex-row justify-between items-start sm:items-center gap-4">
            <div className="flex items-start gap-3">
              <div className={`p-2 rounded-lg border ${cbsMode === 'REAL' ? 'bg-emerald-50 border-emerald-200 text-emerald-700' : 'bg-amber-50 border-amber-200 text-amber-700'}`}>
                <Database className="w-5 h-5" />
              </div>
              <div>
                <div className="flex items-center gap-2">
                  <h4 className="text-sm font-bold text-[#101828]">Core Banking (CBS) Integration Mode</h4>
                  <span className={`text-[10px] font-bold px-2 py-0.5 rounded-full border ${
                    cbsMode === 'REAL'
                      ? 'bg-emerald-100 text-emerald-800 border-emerald-300'
                      : 'bg-amber-100 text-amber-800 border-amber-300'
                  }`}>
                    {cbsMode === 'REAL' ? 'REAL CBS (DEFAULT)' : 'CBS SIMULATOR'}
                  </span>
                </div>
                <p className="text-xs text-[#5B6472] mt-0.5">
                  Persisted in <code>cbs_integration_mode</code> and active across restarts. Only <strong>SYSADMIN</strong> may switch active CBS adapters.
                </p>
              </div>
            </div>
            <div className="flex items-center gap-2 shrink-0">
              <button
                type="button"
                disabled={currentUser?.role !== 'SYSADMIN' || cbsModeSwitching || cbsMode === 'REAL'}
                onClick={() => handleSwitchCbsMode('REAL')}
                className={`px-3 py-1.5 rounded-lg text-xs font-bold border transition ${
                  cbsMode === 'REAL'
                    ? 'bg-emerald-700 text-white border-emerald-700'
                    : 'bg-white text-emerald-800 border-emerald-300 hover:bg-emerald-50 disabled:opacity-50'
                }`}
              >
                Real CBS (Default)
              </button>
              <button
                type="button"
                disabled={currentUser?.role !== 'SYSADMIN' || cbsModeSwitching || cbsMode === 'SIMULATOR'}
                onClick={() => handleSwitchCbsMode('SIMULATOR')}
                className={`px-3 py-1.5 rounded-lg text-xs font-bold border transition ${
                  cbsMode === 'SIMULATOR'
                    ? 'bg-amber-600 text-white border-amber-600'
                    : 'bg-white text-amber-800 border-amber-300 hover:bg-amber-50 disabled:opacity-50'
                }`}
              >
                CBS Simulator
              </button>
            </div>
          </div>

          <div className="bg-white p-4 rounded-lg border border-[#E2E8F0] space-y-3">
            <div className="flex flex-col sm:flex-row justify-between items-start sm:items-center gap-4">
              <div>
                <h3 className="text-sm font-bold text-[#101828]">System Global Configuration Parameters</h3>
                <p className="text-xs text-[#5B6472]">Grouped by domain. Values are validated and applied immediately.</p>
              </div>
              <div className="relative w-full sm:w-72">
                <Search className="w-3.5 h-3.5 absolute left-3 top-2.5 text-[#5B6472]" />
                <input
                  type="text"
                  placeholder="Search key, group, or description..."
                  value={paramSearch}
                  onChange={(e) => setParamSearch(e.target.value)}
                  className="input-field pl-8 text-xs w-full"
                />
              </div>
            </div>

            {(() => {
              const allGroupDefs = [...SYSTEM_PARAM_GROUPS, OTHER_PARAM_GROUP];
              const q = paramSearch.trim().toLowerCase();
              const countsByGroup = new Map<string, number>();
              let totalMatching = 0;

              systemParameters.forEach((p) => {
                const g = resolveParamGroup(p.paramKey);
                const matchesQuery =
                  !q ||
                  p.paramKey.toLowerCase().includes(q) ||
                  (p.description || '').toLowerCase().includes(q) ||
                  g.label.toLowerCase().includes(q);
                if (!matchesQuery) return;
                totalMatching += 1;
                countsByGroup.set(g.id, (countsByGroup.get(g.id) || 0) + 1);
              });

              const populatedGroups = allGroupDefs.filter((g) => (countsByGroup.get(g.id) || 0) > 0);
              const allCollapsed =
                populatedGroups.length > 0 && populatedGroups.every((g) => collapsedParamGroups[g.id]);

              return (
                <div className="flex flex-wrap items-center justify-between gap-2 pt-2 border-t border-[#E2E8F0]">
                  <div className="flex flex-wrap items-center gap-1.5">
                    <button
                      type="button"
                      onClick={() => setParamGroupFilter('ALL')}
                      className={`px-2.5 py-1 rounded-full text-[11px] font-semibold border transition ${
                        paramGroupFilter === 'ALL'
                          ? 'bg-[#00205B] text-white border-[#00205B]'
                          : 'bg-[#F8FAFC] text-[#5B6472] border-[#E2E8F0] hover:bg-[#EFF5FB] hover:text-[#00205B]'
                      }`}
                    >
                      All ({totalMatching})
                    </button>
                    {populatedGroups.map((g) => {
                      const active = paramGroupFilter === g.id;
                      const count = countsByGroup.get(g.id) || 0;
                      return (
                        <button
                          key={g.id}
                          type="button"
                          onClick={() => {
                            setParamGroupFilter(g.id);
                            setCollapsedParamGroups((prev) => ({ ...prev, [g.id]: false }));
                          }}
                          className={`px-2.5 py-1 rounded-full text-[11px] font-semibold border transition ${
                            active
                              ? 'bg-[#00205B] text-white border-[#00205B]'
                              : 'bg-[#F8FAFC] text-[#5B6472] border-[#E2E8F0] hover:bg-[#EFF5FB] hover:text-[#00205B]'
                          }`}
                        >
                          {g.label} ({count})
                        </button>
                      );
                    })}
                  </div>
                  {paramGroupFilter === 'ALL' && !q && populatedGroups.length > 1 && (
                    <button
                      type="button"
                      onClick={() => {
                        const next: Record<string, boolean> = {};
                        populatedGroups.forEach((g) => {
                          next[g.id] = !allCollapsed;
                        });
                        setCollapsedParamGroups(next);
                      }}
                      className="text-[11px] font-semibold text-[#00205B] hover:underline shrink-0"
                    >
                      {allCollapsed ? 'Expand all' : 'Collapse all'}
                    </button>
                  )}
                </div>
              );
            })()}
          </div>

          {(() => {
            const q = paramSearch.trim().toLowerCase();
            const grouped = new Map<string, { def: ParamGroupDef; items: SystemParameter[] }>();

            systemParameters.forEach((p) => {
              const g = resolveParamGroup(p.paramKey);
              if (paramGroupFilter !== 'ALL' && g.id !== paramGroupFilter) return;
              const matchesQuery =
                !q ||
                p.paramKey.toLowerCase().includes(q) ||
                (p.description || '').toLowerCase().includes(q) ||
                g.label.toLowerCase().includes(q);
              if (!matchesQuery) return;
              if (!grouped.has(g.id)) {
                grouped.set(g.id, { def: g, items: [] });
              }
              grouped.get(g.id)!.items.push(p);
            });

            const orderedGroups = [...SYSTEM_PARAM_GROUPS, OTHER_PARAM_GROUP]
              .map((def) => grouped.get(def.id))
              .filter((entry): entry is { def: ParamGroupDef; items: SystemParameter[] } => !!entry && entry.items.length > 0)
              .map(({ def, items }) => {
                const order = def.keys || [];
                const sorted = [...items].sort((a, b) => {
                  const ai = order.indexOf(a.paramKey.trim().toLowerCase());
                  const bi = order.indexOf(b.paramKey.trim().toLowerCase());
                  if (ai !== -1 && bi !== -1) return ai - bi;
                  if (ai !== -1) return -1;
                  if (bi !== -1) return 1;
                  return a.paramKey.localeCompare(b.paramKey);
                });
                return { def, items: sorted };
              });

            if (orderedGroups.length === 0) {
              return (
                <div className="cims-card p-8 text-center text-xs text-[#5B6472]">
                  No system parameters match the current filter.
                </div>
              );
            }

            return (
              <div className="space-y-3">
                {orderedGroups.map(({ def, items }) => {
                  const Icon = def.icon;
                  const canCollapse = !q && paramGroupFilter === 'ALL';
                  const isCollapsed = canCollapse && !!collapsedParamGroups[def.id];
                  const envOverrides: Record<string, string> = runtimeData?.envOverrides || {};
                  return (
                    <div key={def.id} className="cims-card overflow-hidden">
                      <button
                        type="button"
                        onClick={() => {
                          if (!canCollapse) return;
                          setCollapsedParamGroups((prev) => ({
                            ...prev,
                            [def.id]: !prev[def.id],
                          }));
                        }}
                        className={`w-full px-4 py-3 bg-[#F8FAFC] border-b border-[#E2E8F0] flex items-center justify-between text-left transition ${
                          canCollapse ? 'hover:bg-[#EFF5FB] cursor-pointer' : 'cursor-default'
                        }`}
                      >
                        <div className="flex items-center gap-2.5">
                          <span className="p-1.5 rounded-md bg-white border border-[#E2E8F0] text-[#00205B]">
                            <Icon className="w-3.5 h-3.5" />
                          </span>
                          <span className="text-xs font-bold text-[#00205B]">{def.label}</span>
                          <span className="text-[10px] font-bold px-2 py-0.5 rounded-full bg-[#EFF5FB] text-[#00205B] border border-[#D4E2F4]">
                            {items.length}
                          </span>
                        </div>
                        {canCollapse && (isCollapsed ? (
                          <ChevronRight className="w-4 h-4 text-[#5B6472]" />
                        ) : (
                          <ChevronDown className="w-4 h-4 text-[#5B6472]" />
                        ))}
                      </button>

                      {!isCollapsed && (
                        <div className="overflow-x-auto">
                          <table className="w-full text-left text-xs">
                            <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                              <tr>
                                <th className="p-3 w-[300px]">Parameter</th>
                                <th className="p-3 w-[200px]">Value</th>
                                <th className="p-3 w-[125px]">Status</th>
                                <th className="p-3">Description</th>
                                <th className="p-3 w-[90px] text-right">Action</th>
                              </tr>
                            </thead>
                            <tbody className="divide-y divide-[#E2E8F0]">
                              {items.map((param) => {
                                const normKey = (param.paramKey || '').trim().toLowerCase();
                                const spec = getParamFieldSpec(normKey, param.paramType, param.paramValue);
                                const envVar = envOverrides[normKey];
                                const statusLabel = spec.badge || 'Configured';
                                const isMaskedSecret = spec.kind === 'password';
                                const boolOn = spec.kind === 'boolean' && normalizeBoolValue(param.paramValue) === 'true';

                                return (
                                  <tr key={param.paramKey} className="hover:bg-[#EFF5FB]">
                                    <td className="p-3">
                                      <div className="font-semibold text-[#101828]">{spec.label}</div>
                                      <div className="font-mono text-[10px] text-[#5B6472] break-all">{normKey}</div>
                                    </td>
                                    <td className="p-3 break-all">
                                      {spec.kind === 'boolean' ? (
                                        <span className={`inline-flex items-center px-2 py-0.5 rounded-full text-[11px] font-bold border ${
                                          boolOn
                                            ? 'bg-emerald-50 text-emerald-700 border-emerald-200'
                                            : 'bg-slate-100 text-slate-600 border-slate-200'
                                        }`}>
                                          {boolOn ? 'Enabled' : 'Disabled'}
                                        </span>
                                      ) : isMaskedSecret ? (
                                        <span className={`inline-flex items-center px-2 py-0.5 rounded-full text-[11px] font-semibold border ${
                                          param.paramValue
                                            ? 'bg-indigo-50 text-indigo-700 border-indigo-200'
                                            : 'bg-slate-100 text-slate-500 border-slate-200'
                                        }`}>
                                          {param.paramValue ? '•••••••• (Set)' : 'Not set'}
                                        </span>
                                      ) : spec.kind === 'percentage' ? (
                                        <span className="font-bold text-emerald-800">{param.paramValue}%</span>
                                      ) : spec.unit ? (
                                        <span className="font-bold text-emerald-800">
                                          {param.paramValue} <span className="text-[11px] font-normal text-[#5B6472]">{spec.unit}</span>
                                        </span>
                                      ) : (
                                        <span className={`font-semibold ${param.paramValue ? 'text-emerald-800' : 'text-[#94A3B8] italic'}`}>
                                          {param.paramValue || 'Empty'}
                                        </span>
                                      )}
                                      {envVar && (
                                        <div className="mt-1">
                                          <span className="inline-flex items-center px-1.5 py-0.5 rounded text-[9px] font-bold bg-amber-50 text-amber-800 border border-amber-200">
                                            ENV: {envVar}
                                          </span>
                                        </div>
                                      )}
                                    </td>
                                    <td className="p-3">
                                      {statusLabel === 'Legacy' ? (
                                        <span className="inline-flex items-center px-2 py-0.5 rounded-full text-[10px] font-bold bg-amber-50 text-amber-800 border border-amber-200">
                                          Legacy
                                        </span>
                                      ) : statusLabel === 'Reference' ? (
                                        <span className="inline-flex items-center px-2 py-0.5 rounded-full text-[10px] font-bold bg-slate-100 text-slate-700 border border-slate-200">
                                          Reference
                                        </span>
                                      ) : (
                                        <StatusChip label={statusLabel} />
                                      )}
                                    </td>
                                    <td className="p-3 text-[#5B6472]">{param.description}</td>
                                    <td className="p-3 text-right whitespace-nowrap">
                                      <button
                                        onClick={() => {
                                          setModalError(null);
                                          setShowParamSecret(false);
                                          const hasStored = spec.kind === 'password' && !!(param.paramValue && param.paramValue.trim());
                                          setEditingParamHasSecret(hasStored);
                                          setEditingParam({
                                            ...param,
                                            paramKey: normKey,
                                            paramValue:
                                              spec.kind === 'password'
                                                ? ''
                                                : spec.kind === 'boolean'
                                                  ? normalizeBoolValue(param.paramValue)
                                                  : (param.paramValue ?? ''),
                                          });
                                          setShowParamModal(true);
                                        }}
                                        className="text-[#00205B] hover:underline font-semibold"
                                      >
                                        Edit Value
                                      </button>
                                    </td>
                                  </tr>
                                );
                              })}
                            </tbody>
                          </table>
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
            );
          })()}
        </div>
      )}

      {/* --- Tab 11: Holiday Calendar --- */}
      {activeTab === 'holidays' && (
        <div className="space-y-4">
          <div className="flex justify-between items-center bg-white p-4 rounded-lg border border-[#E2E8F0]">
            <div>
              <h3 className="text-sm font-bold text-[#101828]">Bank Holiday Calendar & Business Day Rules</h3>
              <p className="text-xs text-[#5B6472]">Official Ethiopian public and banking holidays for SLA calculation</p>
            </div>
            <button
              onClick={() => {
                setModalError(null);
                setEditingHoliday({ holidayDate: '2026-09-11', description: 'Enkutatash (Ethiopian New Year)' });
                setShowHolidayModal(true);
              }}
              className="btn-primary py-1.5 px-3 text-xs"
            >
              <Plus className="w-3.5 h-3.5" />
              Add Bank Holiday
            </button>
          </div>

          <div className="cims-card overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                <tr>
                  <th className="p-3">Holiday Date</th>
                  <th className="p-3">Holiday Name / Description</th>
                  <th className="p-3 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#E2E8F0]">
                {holidayCalendars.map((h) => (
                  <tr key={h.id} className="hover:bg-[#EFF5FB]">
                    <td className="p-3 font-mono font-bold text-[#00205B]">{h.holidayDate}</td>
                    <td className="p-3 font-semibold">{h.description}</td>
                    <td className="p-3 text-right space-x-3">
                      <button
                        onClick={() => {
                          setModalError(null);
                          setEditingHoliday(h);
                          setShowHolidayModal(true);
                        }}
                        className="text-[#00205B] hover:underline font-semibold"
                      >
                        Edit
                      </button>
                      {onDeleteHoliday && (
                        <button
                          onClick={async () => {
                            if (await confirmAction(`Are you sure you want to delete bank holiday "${h.description}" (${h.holidayDate})?`)) {
                              try {
                                await onDeleteHoliday(h.id);
                                showToast(`Bank holiday "${h.description}" deleted successfully.`);
                              } catch (e: any) {
                                showToast(e?.message || 'Failed to delete holiday.');
                              }
                            }
                          }}
                          className="text-red-600 hover:underline font-semibold"
                        >
                          Delete
                        </button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* --- Tab 12: Credit Policy Insurance Coverage Rules (BR-18) --- */}
      {activeTab === 'coverage-rules' && (
        <div className="space-y-4">
          <div className="flex justify-between items-center bg-white p-4 rounded-lg border border-[#E2E8F0]">
            <div>
              <h3 className="text-sm font-bold text-[#101828] flex items-center gap-2">
                <Shield className="w-4 h-4 text-[#00205B]" />
                Credit Policy Insurance Coverage Rules (BR-18)
              </h3>
              <p className="text-xs text-[#5B6472]">
                Configure required coverage percentages and over-insurance tolerances by collateral type and business segment.
              </p>
            </div>
            <button
              onClick={() => {
                setModalError(null);
                setEditingCoverageRule({
                  ruleCode: `ICR-${Date.now().toString().slice(-4)}`,
                  collateralType: 'Commercial Building',
                  businessSegment: 'All',
                  customerSegment: 'All',
                  requiredCoveragePercentage: 100,
                  requiredCoveragePct: 100,
                  overInsuranceTolerancePct: 10,
                  effectiveFrom: new Date().toISOString().substring(0, 10),
                  active: true,
                  status: 'Active',
                  creditPolicyApproved: true,
                  approvalStatus: 'Approved',
                });
                setShowCoverageRuleModal(true);
              }}
              className="btn-primary py-1.5 px-3 text-xs flex items-center gap-1.5"
            >
              <Plus className="w-3.5 h-3.5" />
              Add Coverage Rule
            </button>
          </div>

          <div className="p-3 bg-amber-50/80 border border-amber-200 rounded-lg text-xs flex items-start gap-2.5 text-amber-950">
            <Info className="w-4 h-4 text-amber-600 shrink-0 mt-0.5" />
            <div>
              <strong className="block text-[11px] text-amber-900">
                Credit Policy Mandate &amp; Over-Insurance Tolerance Controls
              </strong>
              <p className="text-[11px] text-amber-800 mt-0.5">
                Coverage thresholds and over-insurance tolerances configured here are actively enforced on policy registration, amendment, renewal, and checker approval. Policies exceeding Required Coverage + Configured Over-Insurance Tolerance are automatically blocked.
              </p>
            </div>
          </div>

          <div className="cims-card overflow-x-auto">
            {loadingCoverageRules ? (
              <div className="p-8 text-center text-xs text-[#5B6472]">Loading Credit Policy coverage rules…</div>
            ) : coverageRules.length === 0 ? (
              <div className="p-8 text-center text-xs text-[#5B6472] space-y-2">
                <p>No insurance coverage rules defined.</p>
                <button
                  onClick={loadCoverageRules}
                  className="btn-secondary text-xs px-3 py-1.5"
                >
                  Refresh Rules
                </button>
              </div>
            ) : (
              <table className="w-full text-left text-xs">
                <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
                  <tr>
                    <th className="p-3">Rule Code</th>
                    <th className="p-3">Collateral Type</th>
                    <th className="p-3">Customer Segment</th>
                    <th className="p-3">Required Coverage %</th>
                    <th className="p-3">Over-Insurance Tolerance %</th>
                    <th className="p-3">Effective Period</th>
                    <th className="p-3">Status</th>
                    <th className="p-3">Approval</th>
                    <th className="p-3 text-right">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-[#E2E8F0]">
                  {coverageRules.map((rule: any) => {
                    const reqPctVal = rule.requiredCoveragePercentage ?? rule.requiredCoveragePct;
                    const segLabel = rule.businessSegment || rule.customerSegment || 'All';
                    const isRuleActive = rule.status ? rule.status.toLowerCase() === 'active' : rule.active !== false;
                    const isApproved = rule.creditPolicyApproved !== false && rule.status !== 'Pending Approval';
                    return (
                    <tr key={rule.id} className="hover:bg-[#EFF5FB]">
                      <td className="p-3 font-mono font-bold text-[#00205B]">{rule.ruleCode || rule.id}</td>
                      <td className="p-3 font-semibold text-[#00205B]">{rule.collateralType}</td>
                      <td className="p-3">{segLabel}</td>
                      <td className="p-3 font-bold text-slate-800">
                        {reqPctVal != null ? `${reqPctVal}%` : 'Unconfigured'}
                      </td>
                      <td className="p-3 font-medium text-slate-600">
                        {rule.overInsuranceTolerancePct != null ? `+${rule.overInsuranceTolerancePct}%` : '+10% (Default)'}
                      </td>
                      <td className="p-3 text-[11px] text-[#5B6472]">
                        {rule.effectiveFrom || 'Immediate'}
                        {rule.effectiveTo ? ` to ${rule.effectiveTo}` : ' (Indefinite)'}
                      </td>
                      <td className="p-3">
                        <StatusChip label={rule.status || (isRuleActive ? 'Active' : 'Inactive')} />
                      </td>
                      <td className="p-3">
                        <StatusChip label={isApproved ? 'Approved' : (rule.approvalStatus || 'Pending Approval')} />
                      </td>
                      <td className="p-3 text-right space-x-2">
                        {!isApproved && (
                          <button
                            onClick={() => handleApproveCoverageRule(rule.id)}
                            className="text-emerald-700 hover:underline font-semibold"
                          >
                            Approve
                          </button>
                        )}
                        <button
                          onClick={() => {
                            setModalError(null);
                            setEditingCoverageRule({
                              ...rule,
                              ruleCode: rule.ruleCode || rule.id,
                              businessSegment: segLabel,
                              customerSegment: segLabel,
                              requiredCoveragePercentage: reqPctVal ?? 100,
                              requiredCoveragePct: reqPctVal ?? 100,
                              overInsuranceTolerancePct: rule.overInsuranceTolerancePct ?? 10,
                              active: isRuleActive,
                              approvalStatus: isApproved ? 'Approved' : 'Pending Approval',
                            });
                            setShowCoverageRuleModal(true);
                          }}
                          className="text-[#00205B] hover:underline font-semibold"
                        >
                          Edit
                        </button>
                        <button
                          onClick={() => handleToggleCoverageRule(rule.id)}
                          className={`hover:underline font-semibold ${isRuleActive ? 'text-amber-700' : 'text-emerald-700'}`}
                        >
                          {isRuleActive ? 'Disable' : 'Enable'}
                        </button>
                      </td>
                    </tr>
                    );
                  })}
                </tbody>
              </table>
            )}
          </div>
        </div>
      )}

      {/* ========================================================================= */}
      {/* MODALS FOR ADMIN CRUD OPERATIONS (PRODUCTION-GRADE GOVERNANCE) */}
      {/* ========================================================================= */}

      {/* Segment Modal */}
      {showSegmentModal && editingSegment && (
        <div className="fixed inset-0 z-50 bg-black/50 flex items-center justify-center p-4">
          <div className="bg-white rounded-lg p-6 max-w-md w-full shadow-2xl space-y-4 max-h-[90vh] overflow-y-auto">
            <h3 className="text-base font-bold text-[#00205B]">
              {editingSegment.id ? 'Edit Business Segment' : 'Add New Business Segment'}
            </h3>
            {modalError && (
              <div className="p-2.5 bg-red-50 border border-red-200 text-red-700 text-xs rounded flex items-start gap-1.5">
                <AlertCircle className="w-4 h-4 shrink-0 text-red-500 mt-0.5" />
                <span>{modalError}</span>
              </div>
            )}
            <div className="space-y-3 text-xs">
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Segment Name *</label>
                <input
                  type="text"
                  value={editingSegment.name || ''}
                  onChange={(e) => setEditingSegment({ ...editingSegment, name: e.target.value })}
                  placeholder="e.g. Agricultural Banking, Retail Banking"
                  className="input-field w-full"
                />
              </div>
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Description</label>
                <textarea
                  value={editingSegment.description || ''}
                  onChange={(e) => setEditingSegment({ ...editingSegment, description: e.target.value })}
                  placeholder="Scope, collateral policy, and credit facility governance criteria"
                  rows={3}
                  className="input-field w-full"
                />
              </div>
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Risk Profile</label>
                <select
                  value={editingSegment.riskProfile || 'Medium'}
                  onChange={(e) => setEditingSegment({ ...editingSegment, riskProfile: e.target.value })}
                  className="input-field w-full"
                >
                  <option value="Low">Low Risk</option>
                  <option value="Medium">Medium Risk</option>
                  <option value="High">High Risk</option>
                </select>
              </div>
            </div>
            <div className="flex justify-end gap-3 pt-3 border-t border-[#E2E8F0]">
              <button onClick={() => setShowSegmentModal(false)} className="btn-secondary text-xs" disabled={modalSaving}>
                Cancel
              </button>
              <button
                onClick={() => {
                  if (!editingSegment.name || !editingSegment.name.trim()) {
                    setModalError('Business segment name is mandatory.');
                    return;
                  }
                  executeModalSave(() => onSaveSegment({
                    ...editingSegment,
                    riskProfile: editingSegment.riskProfile || 'Medium',
                    active: editingSegment.active !== false,
                  }), 'Business segment saved successfully!', () => setShowSegmentModal(false));
                }}
                disabled={modalSaving}
                className="btn-primary text-xs"
              >
                {modalSaving ? 'Saving...' : 'Save Segment'}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* User Modal */}
      {showUserModal && editingUser && (
        <div className="fixed inset-0 z-50 bg-black/50 flex items-center justify-center p-4">
          <div className="bg-white rounded-lg p-6 max-w-lg w-full shadow-2xl space-y-4 max-h-[90vh] overflow-y-auto">
            <h3 className="text-base font-bold text-[#00205B]">
              {editingUser.id ? `Edit User — ${editingUser.username}` : 'Create Staff User Account'}
            </h3>
            {modalError && (
              <div className="p-2.5 bg-red-50 border border-red-200 text-red-700 text-xs rounded flex items-start gap-1.5">
                <AlertCircle className="w-4 h-4 shrink-0 text-red-500 mt-0.5" />
                <span>{modalError}</span>
              </div>
            )}
            <UserFormFields
              mode="ADMIN"
              value={editingUser}
              onChange={setEditingUser}
              branches={branches}
              districts={districts}
              orgUnits={orgUnits}
              segments={segments}
            />
            <div className="flex justify-end gap-3 pt-3 border-t border-[#E2E8F0]">
              <button onClick={() => setShowUserModal(false)} className="btn-secondary text-xs" disabled={modalSaving}>
                Cancel
              </button>
              <button
                onClick={() => {
                  const validationErr = validateUserFormFields(editingUser, 'ADMIN');
                  if (validationErr) {
                    setModalError(validationErr);
                    return;
                  }
                  const userPayload = buildNormalizedUserPayload(
                    editingUser,
                    branches,
                    districts,
                    orgUnits,
                    segments,
                    'ADMIN'
                  );
                  executeModalSave(() => onSaveUser(userPayload), 'User account saved successfully!', () => setShowUserModal(false));
                }}
                disabled={modalSaving}
                className="btn-primary text-xs"
              >
                {modalSaving ? 'Saving...' : 'Save User'}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* --- Send Test Email Modal --- */}
      {showSendEmailModal && selectedEmailUser && (
        <div className="fixed inset-0 z-50 bg-black/50 flex items-center justify-center p-4">
          <div className="bg-white rounded-lg p-6 max-w-lg w-full shadow-2xl space-y-4 max-h-[90vh] overflow-y-auto">
            <div className="flex items-center justify-between border-b pb-3 border-[#E2E8F0]">
              <div className="flex items-center gap-2">
                <Mail className="w-5 h-5 text-[#00205B]" />
                <h3 className="text-base font-bold text-[#00205B]">
                  Send Email — {selectedEmailUser.name || selectedEmailUser.fullName || selectedEmailUser.username}
                </h3>
              </div>
              <button
                onClick={() => setShowSendEmailModal(false)}
                className="text-gray-400 hover:text-gray-600"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            {/* Recipient Details Card */}
            <div className="p-3 bg-[#EFF5FB] rounded-lg border border-[#DCE4EE] space-y-1 text-xs">
              <div className="flex justify-between">
                <span className="text-[#5B6472] font-semibold">Recipient Name:</span>
                <span className="font-bold text-[#101828]">{selectedEmailUser.name || selectedEmailUser.fullName}</span>
              </div>
              <div className="flex justify-between">
                <span className="text-[#5B6472] font-semibold">Username:</span>
                <span className="text-[#101828]">{selectedEmailUser.username}</span>
              </div>
              <div className="flex justify-between">
                <span className="text-[#5B6472] font-semibold">Configured Email:</span>
                <span className={`font-mono font-bold ${selectedEmailUser.email ? 'text-blue-700' : 'text-red-600'}`}>
                  {selectedEmailUser.email || 'None Configured (Delivery Blocked)'}
                </span>
              </div>
              <div className="flex justify-between">
                <span className="text-[#5B6472] font-semibold">Role / Branch:</span>
                <span className="text-[#101828]">{selectedEmailUser.role} / {selectedEmailUser.branch}</span>
              </div>
            </div>

            {/* Error or Warning Banner */}
            {(!selectedEmailUser.email || selectedEmailUser.email.trim() === '') && (
              <div className="p-3 bg-red-50 border border-red-200 text-red-700 text-xs rounded-lg flex items-start gap-2">
                <AlertCircle className="w-4 h-4 text-red-600 shrink-0 mt-0.5" />
                <div>
                  <strong>Missing Email Address:</strong> This user does not have a configured email address. Please click 'Edit' to update their email before dispatching.
                </div>
              </div>
            )}

            {emailError && (
              <div className="p-3 bg-red-50 border border-red-200 text-red-700 text-xs rounded-lg flex items-start gap-2">
                <AlertCircle className="w-4 h-4 text-red-600 shrink-0 mt-0.5" />
                <span>{emailError}</span>
              </div>
            )}

            {/* Dispatch Result Feedback */}
            {emailResult && (
              <div
                className={`p-3 rounded-lg border text-xs space-y-1.5 ${
                  emailResult.success
                    ? 'bg-green-50 border-green-200 text-green-900'
                    : 'bg-red-50 border-red-200 text-red-900'
                }`}
              >
                <div className="flex items-center gap-1.5 font-bold">
                  {emailResult.success ? (
                    <CheckCircle className="w-4 h-4 text-green-600" />
                  ) : (
                    <AlertCircle className="w-4 h-4 text-red-600" />
                  )}
                  <span>
                    {emailResult.success
                      ? 'Email Dispatched via SMTP'
                      : 'Delivery Failed'}
                  </span>
                </div>
                <div className="text-[11px] space-y-0.5 pl-5">
                  <div><strong>Provider Mode:</strong> <span className="font-mono">{emailResult.provider || 'OFFICE365_SMTP'}</span></div>
                  <div><strong>Delivery Status:</strong> <span className="font-semibold">{emailResult.status}</span></div>
                  {emailResult.deliveryReference && (
                    <div><strong>Reference:</strong> <span className="font-mono">{emailResult.deliveryReference}</span></div>
                  )}
                  {emailResult.errorMessage && (
                    <div className="text-red-700"><strong>Error:</strong> {emailResult.errorMessage}</div>
                  )}
                  <div><strong>Timestamp:</strong> {emailResult.timestamp}</div>
                </div>
              </div>
            )}

            {/* Subject Field */}
            <div className="space-y-1">
              <label className="text-xs font-semibold text-[#101828]">Subject:</label>
              <input
                type="text"
                value={emailSubject}
                onChange={(e) => setEmailSubject(e.target.value)}
                placeholder="Enter email subject"
                className="w-full text-xs p-2.5 bg-[#EFF5FB] border border-[#E2E8F0] rounded-md focus:outline-none focus:ring-1 focus:ring-[#3E7AB0]"
              />
            </div>

            {/* Message Body Field */}
            <div className="space-y-1">
              <label className="text-xs font-semibold text-[#101828]">Message Body:</label>
              <textarea
                rows={5}
                value={emailBody}
                onChange={(e) => setEmailBody(e.target.value)}
                placeholder="Enter email body"
                className="w-full text-xs p-2.5 bg-[#EFF5FB] border border-[#E2E8F0] rounded-md focus:outline-none focus:ring-1 focus:ring-[#3E7AB0] resize-y"
              />
            </div>

            {/* Footer Buttons */}
            <div className="flex justify-end gap-2 pt-3 border-t border-[#E2E8F0]">
              <button
                onClick={() => setShowSendEmailModal(false)}
                className="btn-secondary text-xs px-3 py-1.5"
                disabled={emailSending}
              >
                Close
              </button>
              <button
                onClick={async () => {
                  if (!selectedEmailUser.email || selectedEmailUser.email.trim() === '') {
                    setEmailError('User does not have a configured email address.');
                    return;
                  }
                  if (!emailSubject.trim()) {
                    setEmailError('Email subject is required.');
                    return;
                  }
                  setEmailSending(true);
                  setEmailError('');
                  setEmailResult(null);
                  try {
                    const res = await cimsApi.sendAdminTestEmail(
                      selectedEmailUser.id || selectedEmailUser.userId || selectedEmailUser.username,
                      emailSubject,
                      emailBody
                    );
                    setEmailResult(res);
                    if (res?.success) {
                      showToast(`Test email dispatched successfully (${res.provider || 'SMTP'})`);
                    } else {
                      setEmailError(res?.errorMessage || 'Email dispatch failed on provider.');
                    }
                  } catch (err: any) {
                    setEmailError(err.message || 'Failed to dispatch test email.');
                  } finally {
                    setEmailSending(false);
                  }
                }}
                disabled={emailSending || !selectedEmailUser.email}
                className="btn-primary text-xs px-4 py-1.5 flex items-center gap-1.5"
              >
                {emailSending ? (
                  <>
                    <Clock className="w-3.5 h-3.5 animate-spin" />
                    <span>Dispatching...</span>
                  </>
                ) : (
                  <>
                    <Send className="w-3.5 h-3.5" />
                    <span>Send Email</span>
                  </>
                )}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Branch Modal */}
      {showBranchModal && editingBranch && (
        <div className="fixed inset-0 z-50 bg-black/50 flex items-center justify-center p-4">
          <div className="bg-white rounded-lg p-6 max-w-md w-full shadow-2xl space-y-4 max-h-[90vh] overflow-y-auto">
            <h3 className="text-base font-bold text-[#00205B]">
              {editingBranch.id ? 'Edit Operating Branch' : 'Add New Operating Branch'}
            </h3>
            {modalError && (
              <div className="p-2.5 bg-red-50 border border-red-200 text-red-700 text-xs rounded flex items-start gap-1.5">
                <AlertCircle className="w-4 h-4 shrink-0 text-red-500 mt-0.5" />
                <span>{modalError}</span>
              </div>
            )}
            <div className="space-y-3 text-xs">
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Branch Code *</label>
                <input
                  type="text"
                  value={editingBranch.code || ''}
                  onChange={(e) => setEditingBranch({ ...editingBranch, code: e.target.value.toUpperCase() })}
                  placeholder="e.g. BRN-010"
                  className="input-field w-full font-mono font-semibold"
                />
              </div>
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Branch Name *</label>
                <input
                  type="text"
                  value={editingBranch.name || ''}
                  onChange={(e) => setEditingBranch({ ...editingBranch, name: e.target.value })}
                  placeholder="e.g. Kazanchis Branch"
                  className="input-field w-full"
                />
              </div>
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Parent District Office</label>
                <select
                  value={editingBranch.canonicalDistrictId || editingBranch.parentDistrictId || 'Head Office'}
                  onChange={(e) => setEditingBranch({ ...editingBranch, parentDistrictId: e.target.value, canonicalDistrictId: e.target.value })}
                  className="input-field w-full"
                >
                  <option value="Head Office">Head Office Directorate</option>
                  {orgDistricts.map((d: any) => (
                    <option key={d.id} value={d.id}>{d.name} ({d.code})</option>
                  ))}
                </select>
              </div>
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Area Office (Optional)</label>
                <input
                  type="text"
                  value={editingBranch.areaOffice || ''}
                  onChange={(e) => setEditingBranch({ ...editingBranch, areaOffice: e.target.value })}
                  placeholder="e.g. Bole Sub-City Area Office"
                  className="input-field w-full"
                />
              </div>
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Branch Tier / Type</label>
                <select
                  value={editingBranch.type === 'DistrictOffice' ? 'Branch' : (editingBranch.type || 'Branch')}
                  onChange={(e) => setEditingBranch({ ...editingBranch, type: e.target.value as any })}
                  className="input-field w-full"
                >
                  <option value="Branch">Standard Operating Branch</option>
                  <option value="CorporateCenter">Corporate Banking Center</option>
                  <option value="HeadOffice">Head Office Executive Division</option>
                </select>
              </div>
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Banking Mode</label>
                <select
                  value={(editingBranch as any).bankingMode || 'CONVENTIONAL'}
                  onChange={(e) => setEditingBranch({ ...editingBranch, bankingMode: e.target.value } as any)}
                  className="input-field w-full"
                >
                  <option value="CONVENTIONAL">Conventional</option>
                  <option value="IFB_DEDICATED">IFB Dedicated</option>
                  <option value="HYBRID">Hybrid (Conventional & IFB)</option>
                </select>
              </div>
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Supported Business Segments</label>
                <div className="flex flex-wrap gap-1.5 p-2 border border-[#E2E8F0] rounded bg-slate-50">
                  {segments.filter((seg) => {
                    const u = (seg.name || '').toUpperCase();
                    return !u.includes('IFB') && !u.includes('INTEREST-FREE') && !u.includes('INTEREST FREE');
                  }).map((seg) => {
                    const activeSegs: string[] = (() => {
                      try {
                        if (!editingBranch.segmentIds) return [];
                        if (editingBranch.segmentIds.startsWith('[')) return JSON.parse(editingBranch.segmentIds);
                        return editingBranch.segmentIds.split(',').map(s => s.trim());
                      } catch { return []; }
                    })();
                    const isSelected = activeSegs.includes(seg.id) || activeSegs.includes(seg.name);
                    return (
                      <button
                        key={seg.id}
                        type="button"
                        onClick={() => {
                          const next = isSelected
                            ? activeSegs.filter(s => s !== seg.id && s !== seg.name)
                            : [...activeSegs, seg.id];
                          setEditingBranch({ ...editingBranch, segmentIds: JSON.stringify(next) });
                        }}
                        className={`px-2 py-1 rounded text-xs font-semibold border transition-all ${isSelected
                          ? 'bg-[#00205B] text-white border-[#00205B] shadow-xs'
                          : 'bg-white text-[#5B6472] border-[#E2E8F0] hover:bg-slate-100'
                          }`}
                      >
                        {isSelected ? '✓ ' : '+ '}{seg.name}
                      </button>
                    );
                  })}
                </div>
              </div>
            </div>
            <div className="flex justify-end gap-3 pt-3 border-t border-[#E2E8F0]">
              <button onClick={() => setShowBranchModal(false)} className="btn-secondary text-xs" disabled={modalSaving}>
                Cancel
              </button>
              <button
                onClick={() => {
                  if (!editingBranch.code || !editingBranch.code.trim()) {
                    setModalError('Branch code is mandatory.');
                    return;
                  }
                  if (!editingBranch.name || !editingBranch.name.trim()) {
                    setModalError('Branch name is mandatory.');
                    return;
                  }
                  executeModalSave(() => onSaveBranch({
                    ...editingBranch,
                    type: editingBranch.type === 'DistrictOffice' ? 'Branch' : (editingBranch.type || 'Branch'),
                    bankingMode: (editingBranch as any).bankingMode || 'CONVENTIONAL',
                    active: editingBranch.active !== false,
                  } as any), 'Operating branch saved successfully!', () => setShowBranchModal(false));
                }}
                disabled={modalSaving}
                className="btn-primary text-xs"
              >
                {modalSaving ? 'Saving...' : 'Save Branch'}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Approval Config Modal (Dynamic N-Stage Normal & Exception Builder) */}
      {showApprovalModal && editingApproval && (() => {
        const currentStages = (editingApproval.stages && editingApproval.stages.length > 0)
          ? editingApproval.stages
          : [{ stageOrder: 1, stageName: 'Stage 1 Checker Review', approverRole: editingApproval.level1Role || 'RM', orgLevel: inferOrgLevelFromRole(editingApproval.level1Role || 'RM'), active: true }];
        const checkerRoles = ALL_ROLES.filter(r => !['SYSADMIN', 'RDONLY', 'AUDITOR', 'RO'].includes(r));
        const isExceptionKind = editingApproval.workflowKind === 'EXCEPTION';
        const updateStages = (nextStages: any[]) => {
          const reordered = nextStages.map((s, idx) => ({ ...s, stageOrder: idx + 1 }));
          setEditingApproval({
            ...editingApproval,
            stages: reordered,
            approvalLevels: reordered.filter(s => s.active !== false).length,
            level1Role: reordered[0]?.approverRole || 'RM',
            level2Role: reordered[1]?.approverRole || '',
          });
        };
        return (
        <div className="fixed inset-0 z-50 bg-black/50 flex items-center justify-center p-4">
          <div className="bg-white rounded-lg p-6 max-w-2xl w-full shadow-2xl space-y-4 max-h-[90vh] overflow-y-auto">
            <h3 className="text-base font-bold text-[#00205B]">
              {editingApproval.id ? `Edit Approval Workflow: ${editingApproval.workflowName || editingApproval.transactionType}` : 'Create Multi-Stage Approval Workflow'}
            </h3>
            {modalError && (
              <div className="p-2.5 bg-red-50 border border-red-200 text-red-700 text-xs rounded flex items-start gap-1.5">
                <AlertCircle className="w-4 h-4 shrink-0 text-red-500 mt-0.5" />
                <span>{modalError}</span>
              </div>
            )}
            <div className="grid grid-cols-2 gap-3 text-xs">
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Workflow Kind *</label>
                <select
                  value={editingApproval.workflowKind || 'NORMAL'}
                  onChange={(e) => {
                    const kind = e.target.value;
                    setEditingApproval({
                      ...editingApproval,
                      workflowKind: kind,
                      exceptionType: kind === 'EXCEPTION' ? (editingApproval.exceptionType || 'Missing Mandatory Document') : undefined,
                      stages: kind === 'EXCEPTION' && currentStages.length === 1 && currentStages[0].approverRole === 'RM'
                        ? [
                            { stageOrder: 1, stageName: 'Branch Manager Exception Review', approverRole: 'BRMGR', orgLevel: 'BRANCH', active: true },
                            { stageOrder: 2, stageName: 'Risk Exception Approval', approverRole: 'RISK', orgLevel: 'HEAD_OFFICE', active: true },
                          ]
                        : currentStages,
                    });
                  }}
                  className="input-field w-full font-bold text-[#00205B]"
                  disabled={Boolean(editingApproval.id)}
                >
                  <option value="NORMAL">Normal Approval Workflow</option>
                  <option value="EXCEPTION">Exception Approval Workflow</option>
                </select>
              </div>
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Workflow Name *</label>
                <input
                  type="text"
                  value={editingApproval.workflowName || ''}
                  onChange={(e) => setEditingApproval({
                    ...editingApproval,
                    workflowName: e.target.value,
                    transactionType: editingApproval.id ? editingApproval.transactionType : e.target.value.trim().toUpperCase().replace(/[^A-Z0-9]+/g, '_'),
                  })}
                  placeholder="e.g. Normal Maker–Checker Approval"
                  className="input-field w-full font-semibold"
                />
              </div>

              {isExceptionKind ? (
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Exception Type *</label>
                  <select
                    value={editingApproval.exceptionType || 'Missing Mandatory Document'}
                    onChange={(e) => setEditingApproval({
                      ...editingApproval,
                      exceptionType: e.target.value,
                      requestTypeScope: e.target.value,
                    })}
                    className="input-field w-full font-semibold text-amber-900"
                  >
                    {EXCEPTION_TYPE_OPTIONS.map((t) => (
                      <option key={t} value={t}>{t}</option>
                    ))}
                  </select>
                </div>
              ) : (
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Request Type Scope</label>
                  <select
                    value={editingApproval.requestTypeScope || 'ALL'}
                    onChange={(e) => setEditingApproval({ ...editingApproval, requestTypeScope: e.target.value })}
                    className="input-field w-full font-medium"
                  >
                    <option value="ALL">All Standard Transactions</option>
                    <option value="COLLATERAL_REGISTRATION">Collateral Registration</option>
                    <option value="POLICY_REGISTRATION">Policy Registration / Endorsement</option>
                    <option value="COLLATERAL_RELEASE">Collateral Release</option>
                    <option value="LINK_CREATION">Collateral–Facility Linkage</option>
                    <option value="CUSTOMER_REGISTRATION">Customer Registration / Maintenance</option>
                  </select>
                </div>
              )}

              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Segment Scope</label>
                <select
                  value={editingApproval.segmentScope || 'ALL'}
                  onChange={(e) => setEditingApproval({ ...editingApproval, segmentScope: e.target.value })}
                  className="input-field w-full"
                >
                  <option value="ALL">All Business Segments</option>
                  {segments.map((s) => (
                    <option key={s.id} value={s.name}>{s.name}</option>
                  ))}
                </select>
              </div>

              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Initiator / Maker Role</label>
                <select
                  value={editingApproval.makerRole || 'RO'}
                  onChange={(e) => setEditingApproval({ ...editingApproval, makerRole: e.target.value })}
                  className="input-field w-full font-medium"
                >
                  <option value="RO">RO (Relationship Officer - Maker)</option>
                  {ALL_ROLES.filter(r => !['SYSADMIN', 'AUDITOR', 'RDONLY', 'RO'].includes(r)).map((r) => (
                    <option key={r} value={r}>{r}</option>
                  ))}
                </select>
              </div>

              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">SLA Target Resolution (Hours) *</label>
                <input
                  type="number"
                  min="1"
                  max="720"
                  value={editingApproval.slaHours !== undefined ? editingApproval.slaHours : 24}
                  onChange={(e) => setEditingApproval({ ...editingApproval, slaHours: e.target.value === '' ? ('' as any) : Number(e.target.value) })}
                  className="input-field w-full"
                />
              </div>
            </div>

            {/* Dynamic Ordered N-Stage Checker Builder */}
            <div className="border border-[#E2E8F0] rounded-lg p-3 bg-slate-50/70 space-y-2.5 text-xs">
              <div className="flex justify-between items-center">
                <div>
                  <h4 className="font-bold text-[#00205B]">Ordered Checker Approval Stages ({currentStages.length})</h4>
                  <p className="text-[10px] text-[#5B6472]">Stages advance in order. Assign one or multiple eligible roles per stage — any selected role can authorize that stage.</p>
                </div>
                <button
                  type="button"
                  onClick={() => updateStages([
                    ...currentStages,
                    { stageOrder: currentStages.length + 1, stageName: `Stage ${currentStages.length + 1} Approval`, approverRole: 'BRMGR', orgLevel: 'BRANCH', active: true },
                  ])}
                  className="btn-secondary py-1 px-2.5 text-xs font-semibold text-[#00205B]"
                >
                  + Add Stage
                </button>
              </div>

              <div className="space-y-2">
                {currentStages.map((stage, idx) => {
                  const selectedRoles = String(stage.approverRole || '')
                    .split(',')
                    .map((r: string) => r.trim())
                    .filter(Boolean);
                  const toggleStageRole = (roleCode: string) => {
                    const exists = selectedRoles.includes(roleCode);
                    let nextRoles: string[];
                    if (exists) {
                      if (selectedRoles.length <= 1) return; // Require at least one role per stage
                      nextRoles = selectedRoles.filter((r: string) => r !== roleCode);
                    } else {
                      nextRoles = [...selectedRoles, roleCode];
                    }
                    const next = [...currentStages];
                    next[idx] = {
                      ...stage,
                      approverRole: nextRoles.join(','),
                      orgLevel: inferOrgLevelFromRole(nextRoles[0]),
                    };
                    updateStages(next);
                  };
                  return (
                  <div key={idx} className="bg-white p-2.5 rounded border border-[#E2E8F0] space-y-2">
                    <div className="grid grid-cols-12 gap-2 items-center">
                      <div className="col-span-1 font-mono font-bold text-[#00205B] text-center">#{idx + 1}</div>
                      <div className="col-span-5">
                        <input
                          type="text"
                          value={stage.stageName}
                          onChange={(e) => {
                            const next = [...currentStages];
                            next[idx] = { ...stage, stageName: e.target.value };
                            updateStages(next);
                          }}
                          placeholder="Stage Name"
                          className="input-field w-full text-xs"
                        />
                      </div>
                      <div className="col-span-3">
                        <select
                          value={selectedRoles[0] || 'RM'}
                          onChange={(e) => {
                            const primary = e.target.value;
                            const extras = selectedRoles.filter((r: string) => r !== primary && r !== selectedRoles[0]);
                            const nextRoles = [primary, ...extras];
                            const next = [...currentStages];
                            next[idx] = {
                              ...stage,
                              approverRole: nextRoles.join(','),
                              orgLevel: inferOrgLevelFromRole(primary),
                            };
                            updateStages(next);
                          }}
                          className="input-field w-full text-xs font-bold text-[#00205B]"
                          title="Primary role for this stage"
                        >
                          {checkerRoles.map((r) => (
                            <option key={r} value={r}>{r}</option>
                          ))}
                        </select>
                      </div>
                      <div className="col-span-2">
                        <select
                          value={stage.orgLevel}
                          onChange={(e) => {
                            const next = [...currentStages];
                            next[idx] = { ...stage, orgLevel: e.target.value };
                            updateStages(next);
                          }}
                          className="input-field w-full text-[11px]"
                        >
                          <option value="BRANCH">BRANCH</option>
                          <option value="DISTRICT">DISTRICT</option>
                          <option value="HEAD_OFFICE">HEAD_OFFICE</option>
                        </select>
                      </div>
                      <div className="col-span-1 flex items-center justify-end gap-1">
                        <button
                          type="button"
                          disabled={idx === 0}
                          onClick={() => {
                            const next = [...currentStages];
                            [next[idx - 1], next[idx]] = [next[idx], next[idx - 1]];
                            updateStages(next);
                          }}
                          className="px-1.5 py-0.5 rounded border border-slate-200 hover:bg-slate-100 disabled:opacity-30"
                          title="Move Up"
                        >↑</button>
                        <button
                          type="button"
                          disabled={idx === currentStages.length - 1}
                          onClick={() => {
                            const next = [...currentStages];
                            [next[idx + 1], next[idx]] = [next[idx], next[idx + 1]];
                            updateStages(next);
                          }}
                          className="px-1.5 py-0.5 rounded border border-slate-200 hover:bg-slate-100 disabled:opacity-30"
                          title="Move Down"
                        >↓</button>
                        <button
                          type="button"
                          disabled={currentStages.length <= 1}
                          onClick={() => updateStages(currentStages.filter((_, i) => i !== idx))}
                          className="px-1.5 py-0.5 rounded border border-rose-200 text-rose-700 hover:bg-rose-50 disabled:opacity-30"
                          title="Remove Stage"
                        >✕</button>
                      </div>
                    </div>
                    <div className="pl-6 flex flex-wrap items-center gap-1.5">
                      <span className="text-[10px] font-semibold text-slate-500 mr-1">Eligible Roles at Stage #{idx + 1}:</span>
                      {checkerRoles.map((r) => {
                        const checked = selectedRoles.includes(r);
                        return (
                          <button
                            key={r}
                            type="button"
                            onClick={() => toggleStageRole(r)}
                            className={`px-2 py-0.5 rounded text-[10px] font-semibold border transition ${
                              checked
                                ? 'bg-[#00205B] text-white border-[#00205B]'
                                : 'bg-slate-50 text-slate-600 border-slate-200 hover:bg-slate-100'
                            }`}
                          >
                            {checked ? '✓ ' : '+ '}{r}
                          </button>
                        );
                      })}
                    </div>
                  </div>
                  );
                })}
              </div>
            </div>

            <div className="flex items-center gap-6 text-xs pt-1">
              <label className="flex items-center gap-2 font-semibold text-[#101828] cursor-pointer">
                <input
                  type="checkbox"
                  checked={editingApproval.bulkApproveAllowed || false}
                  onChange={(e) => setEditingApproval({ ...editingApproval, bulkApproveAllowed: e.target.checked })}
                  className="w-4 h-4 text-[#00205B] rounded border-[#E2E8F0]"
                />
                Allow Bulk Approval
              </label>
              <label className="flex items-center gap-2 font-semibold text-[#101828] cursor-pointer">
                <input
                  type="checkbox"
                  checked={editingApproval.active !== false}
                  onChange={(e) => setEditingApproval({ ...editingApproval, active: e.target.checked })}
                  className="w-4 h-4 text-[#00205B] rounded border-[#E2E8F0]"
                />
                Active Workflow Rule
              </label>
            </div>

            <div className="flex justify-end gap-3 pt-3 border-t border-[#E2E8F0]">
              <button onClick={() => setShowApprovalModal(false)} className="btn-secondary text-xs" disabled={modalSaving}>
                Cancel
              </button>
              <button
                onClick={() => {
                  const wfName = (editingApproval.workflowName || editingApproval.transactionType || '').trim();
                  if (!wfName) {
                    setModalError('Workflow name / transaction type is mandatory.');
                    return;
                  }
                  if (!editingApproval.slaHours || editingApproval.slaHours <= 0) {
                    setModalError('Approval SLA hours must be greater than zero.');
                    return;
                  }
                  const payload = {
                    ...editingApproval,
                    workflowName: wfName,
                    transactionType: editingApproval.transactionType || wfName.toUpperCase().replace(/[^A-Z0-9]+/g, '_'),
                    stages: currentStages,
                  };
                  executeModalSave(() => onSaveApprovalConfig(payload), 'Approval workflow configuration saved!', () => setShowApprovalModal(false));
                }}
                disabled={modalSaving}
                className="btn-primary text-xs"
              >
                {modalSaving ? 'Saving...' : 'Save Workflow'}
              </button>
            </div>
          </div>
        </div>
        );
      })()}

      {/* Reminder Modal */}
      {showReminderModal && editingReminder && (
        <div className="fixed inset-0 z-50 bg-black/50 flex items-center justify-center p-4">
          <div className="bg-white rounded-lg p-6 max-w-lg w-full shadow-2xl space-y-4 max-h-[90vh] overflow-y-auto">
            <div className="flex items-start justify-between">
              <div>
                <h3 className="text-base font-bold text-[#00205B]">
                  {editingReminder.id
                    ? `Configure Reminder Schedule (${editingReminder.name || editingReminder.id})`
                    : 'Add New Expiry Reminder Schedule'}
                </h3>
                <p className="text-[11px] text-[#5B6472]">
                  Timezone: <strong className="text-[#00205B]">{editingReminder.timezone || 'Africa/Addis_Ababa'}</strong> &bull; Expiry Cut-off Reference: <strong className="text-[#00205B]">{editingReminder.expiryReferenceTime || '17:00'}</strong>
                </p>
              </div>
              <button onClick={() => setShowReminderModal(false)} className="text-[#5B6472] hover:text-[#00205B]">
                <X className="w-4 h-4" />
              </button>
            </div>
            {modalError && (
              <div className="p-2.5 bg-red-50 border border-red-200 text-red-700 text-xs rounded flex items-start gap-1.5">
                <AlertCircle className="w-4 h-4 shrink-0 text-red-500 mt-0.5" />
                <span>{modalError}</span>
              </div>
            )}
            <div className="space-y-3 text-xs">
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Reminder Name *</label>
                <input
                  type="text"
                  value={editingReminder.name || ''}
                  onChange={(e) => setEditingReminder({ ...editingReminder, name: e.target.value })}
                  placeholder="e.g. 30 Working Days Pre-Expiry Notice"
                  className="input-field w-full font-bold"
                />
              </div>
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Target Audience *</label>
                  <select
                    value={editingReminder.audience || 'Staff'}
                    onChange={(e) => setEditingReminder({ ...editingReminder, audience: e.target.value as any })}
                    className="input-field w-full font-semibold"
                  >
                    <option value="Staff">Staff (Bank Officers)</option>
                    <option value="Customer">Customer (Borrower / Pledgor)</option>
                    <option value="Both">Both (Staff &amp; Customer)</option>
                    <option value="Insurer">Insurer (Insurance Company)</option>
                  </select>
                </div>
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Trigger Basis *</label>
                  <select
                    value={editingReminder.triggerBasis || 'Before Expiry'}
                    onChange={(e) => setEditingReminder({ ...editingReminder, triggerBasis: e.target.value as any })}
                    className="input-field w-full font-semibold"
                  >
                    <option value="Before Expiry">Before Expiry (Pre-Alert)</option>
                    <option value="After Expiry">After Expiry (Grace/Overdue Alert)</option>
                  </select>
                </div>
              </div>
              <div className="grid grid-cols-3 gap-3">
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Offset Count *</label>
                  <input
                    type="text"
                    inputMode="numeric"
                    value={reminderOffsetInput}
                    onChange={(e) => {
                      const raw = e.target.value.replace(/[^0-9]/g, '');
                      setReminderOffsetInput(raw);
                      if (raw !== '') {
                        const num = parseInt(raw, 10);
                        setEditingReminder({ ...editingReminder, daysBeforeExpiry: num, offsetDays: num });
                      }
                    }}
                    placeholder="e.g. 30"
                    className="input-field w-full font-bold text-[#00205B]"
                  />
                </div>
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Offset Unit *</label>
                  <select
                    value={editingReminder.offsetUnit || 'DAYS'}
                    onChange={(e) => setEditingReminder({ ...editingReminder, offsetUnit: e.target.value })}
                    className="input-field w-full font-semibold"
                  >
                    <option value="DAYS">Days</option>
                    <option value="MINUTES">Minutes</option>
                  </select>
                </div>
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">
                    {editingReminder.offsetUnit === 'MINUTES' ? 'Cut-off Time (EAT)' : 'Day Type *'}
                  </label>
                  {editingReminder.offsetUnit === 'MINUTES' ? (
                    <input
                      type="time"
                      value={editingReminder.expiryReferenceTime || '17:00'}
                      onChange={(e) => setEditingReminder({ ...editingReminder, expiryReferenceTime: e.target.value })}
                      className="input-field w-full font-mono"
                    />
                  ) : (
                    <select
                      value={editingReminder.dayType || 'Working Day'}
                      onChange={(e) => setEditingReminder({ ...editingReminder, dayType: e.target.value as any })}
                      className="input-field w-full"
                    >
                      <option value="Working Day">Working Day (Bank Calendar)</option>
                      <option value="Calendar Day">Calendar Day</option>
                    </select>
                  )}
                </div>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Recurrence Mode *</label>
                  <select
                    value={editingReminder.recurrenceUnit || 'ONE_TIME'}
                    onChange={(e) => {
                      const u = e.target.value;
                      const n = Math.max(1, parseInt(reminderRecurrenceInput, 10) || 1);
                      let recStr = 'One-time';
                      if (u === 'MINUTES') recStr = `Every ${n} Minute(s)`;
                      else if (u === 'CALENDAR_DAYS') recStr = `Every ${n} Calendar Day(s)`;
                      else if (u === 'DAYS') recStr = `Every ${n} ${editingReminder.dayType === 'Calendar Day' ? 'Calendar' : 'Working'} Day(s)`;
                      setEditingReminder({
                        ...editingReminder,
                        recurrenceUnit: u,
                        recurrenceInterval: u === 'ONE_TIME' ? 1 : n,
                        recurrence: recStr,
                      });
                    }}
                    className="input-field w-full font-semibold"
                  >
                    <option value="ONE_TIME">One-time (Single Trigger)</option>
                    <option value="DAYS">Repeat Every N Working Days</option>
                    <option value="CALENDAR_DAYS">Repeat Every N Calendar Days</option>
                    <option value="MINUTES">Repeat Every N Minutes</option>
                  </select>
                </div>
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Recurrence Interval (N)</label>
                  <input
                    type="text"
                    inputMode="numeric"
                    disabled={(editingReminder.recurrenceUnit || 'ONE_TIME') === 'ONE_TIME'}
                    placeholder="e.g. 2 or 15"
                    value={reminderRecurrenceInput}
                    onChange={(e) => {
                      const raw = e.target.value.replace(/[^0-9]/g, '');
                      setReminderRecurrenceInput(raw);
                      if (raw !== '') {
                        const val = Math.max(1, parseInt(raw, 10) || 1);
                        const u = editingReminder.recurrenceUnit || 'DAYS';
                        const recStr = u === 'MINUTES' ? `Every ${val} Minute(s)`
                          : u === 'CALENDAR_DAYS' ? `Every ${val} Calendar Day(s)`
                          : u === 'ONE_TIME' ? 'One-time'
                          : `Every ${val} Working Day(s)`;
                        setEditingReminder({ ...editingReminder, recurrenceInterval: val, recurrence: recStr });
                      }
                    }}
                    className="input-field w-full font-bold text-[#00205B] disabled:bg-slate-100 disabled:text-slate-400"
                  />
                </div>
              </div>

              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Continue Until *</label>
                <select
                  value={editingReminder.continueUntil || 'Renewed'}
                  onChange={(e) => setEditingReminder({ ...editingReminder, continueUntil: e.target.value as any })}
                  className="input-field w-full"
                >
                  <option value="Renewed">Policy Renewed / Replaced / Cancelled</option>
                  <option value="Resolved">Overdue Case Resolved</option>
                  <option value="Manual Termination">Manual Termination</option>
                </select>
              </div>

              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Notification Channels *</label>
                <div className="flex gap-2">
                  {['Email', 'SMS'].map((ch) => {
                    const current: string[] = (() => {
                      try { return JSON.parse(editingReminder.channelsJson || '[]'); } catch { return ['Email', 'SMS']; }
                    })();
                    const active = current.some(x => x.toLowerCase() === ch.toLowerCase());
                    return (
                      <button
                        key={ch}
                        type="button"
                        onClick={() => {
                          const next = active ? current.filter(x => x.toLowerCase() !== ch.toLowerCase()) : [...current, ch];
                          setEditingReminder({ ...editingReminder, channelsJson: JSON.stringify(next) });
                        }}
                        className={`py-1.5 px-3 rounded text-xs font-semibold border transition-all ${active ? 'bg-[#00205B] text-white border-[#00205B] shadow-sm' : 'bg-white text-[#5B6472] border-[#E2E8F0]'}`}
                      >
                        {active ? '✓ ' : '+ '}{ch}
                      </button>
                    );
                  })}
                </div>
              </div>
              {editingReminder.audience !== 'Customer' ? (
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Target Recipient Roles *</label>
                  <div className="flex flex-wrap gap-1.5 max-h-32 overflow-auto p-1 border border-[#E2E8F0] rounded">
                    {['RO', 'RM', 'CRO', 'BRO', 'SRM', 'BRM', 'BRMGR', 'COLLDOCOFF', 'MGRCOLLDOC', 'SRMGMT', 'DISTDIR', 'HODEPT', 'COMPLIANCE', 'RISK', 'EXEC'].map((role) => {
                      const current: string[] = (() => {
                        try { return JSON.parse(editingReminder.recipientRolesJson || '[]'); } catch { return ['RM', 'RO', 'BRMGR']; }
                      })();
                      const active = current.includes(role);
                      return (
                        <button
                          key={role}
                          type="button"
                          onClick={() => {
                            const next = active ? current.filter(x => x !== role) : [...current, role];
                            setEditingReminder({ ...editingReminder, recipientRolesJson: JSON.stringify(next) });
                          }}
                          className={`py-1 px-2.5 rounded text-xs font-semibold border transition-all ${active ? 'bg-[#00205B] text-white border-[#00205B] shadow-sm' : 'bg-slate-50 text-[#5B6472] border-[#E2E8F0]'}`}
                        >
                          {active ? '✓ ' : '+ '}{role}
                        </button>
                      );
                    })}
                  </div>
                </div>
              ) : (
                <div className="p-2.5 bg-amber-50 border border-amber-200 text-amber-900 rounded text-xs">
                  <p className="font-semibold">Customer Notification Routing</p>
                  <p className="text-[11px] text-amber-800">Alerts will be automatically dispatched to the customer primary mobile number (SMS) and registered email from the customer master profile.</p>
                </div>
              )}
              <div className="flex items-center gap-2 pt-1">
                <input
                  type="checkbox"
                  id="activeRem"
                  checked={editingReminder.active !== false}
                  onChange={(e) => setEditingReminder({ ...editingReminder, active: e.target.checked })}
                  className="w-4 h-4 text-[#00205B] rounded border-[#E2E8F0]"
                />
                <label htmlFor="activeRem" className="font-semibold text-[#101828]">Enable Automated Alert Dispatch Engine</label>
              </div>
            </div>
            <div className="flex justify-end gap-3 pt-3 border-t border-[#E2E8F0]">
              <button onClick={() => setShowReminderModal(false)} className="btn-secondary text-xs" disabled={modalSaving}>
                Cancel
              </button>
              <button
                onClick={() => {
                  if (!editingReminder.name || !editingReminder.name.trim()) {
                    setModalError('Reminder name is mandatory.');
                    return;
                  }
                  const parsedOffset = parseInt(reminderOffsetInput, 10);
                  const unit = editingReminder.offsetUnit || 'DAYS';
                  if (Number.isNaN(parsedOffset) || (unit === 'MINUTES' ? parsedOffset < 1 : parsedOffset < 0)) {
                    setModalError(unit === 'MINUTES' ? 'Offset in minutes must be a positive integer.' : 'Offset in days must be zero or greater.');
                    return;
                  }
                  const recUnit = editingReminder.recurrenceUnit || 'ONE_TIME';
                  const parsedRec = parseInt(reminderRecurrenceInput, 10);
                  if (recUnit !== 'ONE_TIME' && (Number.isNaN(parsedRec) || parsedRec < 1)) {
                    setModalError('Recurrence interval (N) must be a positive integer greater than zero.');
                    return;
                  }
                  const payload: Partial<ReminderSchedule> = {
                    ...editingReminder,
                    daysBeforeExpiry: parsedOffset,
                    offsetDays: parsedOffset,
                    offsetCount: parsedOffset,
                    offsetUnit: unit,
                    recurrenceUnit: recUnit,
                    recurrenceInterval: recUnit === 'ONE_TIME' ? 1 : parsedRec,
                    timezone: editingReminder.timezone || 'Africa/Addis_Ababa',
                    expiryReferenceTime: editingReminder.expiryReferenceTime || '17:00',
                  };
                  executeModalSave(() => onSaveReminderSchedule(payload), 'Reminder schedule saved successfully!', () => setShowReminderModal(false));
                }}
                disabled={modalSaving}
                className="btn-primary text-xs"
              >
                {modalSaving ? 'Saving...' : 'Save Schedule'}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Insurer Modal */}
      {showInsurerModal && editingInsurer && (
        <div className="fixed inset-0 z-50 bg-black/50 flex items-center justify-center p-4">
          <div className="bg-white rounded-lg p-6 max-w-md w-full shadow-2xl space-y-4 max-h-[90vh] overflow-y-auto">
            <h3 className="text-base font-bold text-[#00205B]">
              {editingInsurer.id ? 'Edit Approved Underwriter' : 'Add NBE Approved Insurer'}
            </h3>
            {modalError && (
              <div className="p-2.5 bg-red-50 border border-red-200 text-red-700 text-xs rounded flex items-start gap-1.5">
                <AlertCircle className="w-4 h-4 shrink-0 text-red-500 mt-0.5" />
                <span>{modalError}</span>
              </div>
            )}
            <div className="space-y-3 text-xs">
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Insurance Company Name *</label>
                <input
                  type="text"
                  value={editingInsurer.name || ''}
                  onChange={(e) => setEditingInsurer({ ...editingInsurer, name: e.target.value })}
                  placeholder="e.g. Ethiopian Insurance Corporation, Nyala Insurance S.C."
                  className="input-field w-full font-bold text-[#00205B]"
                />
              </div>
              <div className="flex items-center gap-2 pt-2">
                <input
                  type="checkbox"
                  id="activeIns"
                  checked={editingInsurer.active !== false}
                  onChange={(e) => setEditingInsurer({ ...editingInsurer, active: e.target.checked })}
                  className="w-4 h-4 text-[#00205B] rounded border-[#E2E8F0]"
                />
                <label htmlFor="activeIns" className="font-semibold text-[#101828]">NBE Approved Underwriter (Active for Pledging)</label>
              </div>
            </div>
            <div className="flex justify-end gap-3 pt-3 border-t border-[#E2E8F0]">
              <button onClick={() => setShowInsurerModal(false)} className="btn-secondary text-xs" disabled={modalSaving}>
                Cancel
              </button>
              <button
                onClick={() => {
                  if (!editingInsurer.name || !editingInsurer.name.trim()) {
                    setModalError('Insurer company name is mandatory.');
                    return;
                  }
                  executeModalSave(() => onSaveInsurer(editingInsurer), 'Approved insurer saved successfully!', () => setShowInsurerModal(false));
                }}
                disabled={modalSaving}
                className="btn-primary text-xs"
              >
                {modalSaving ? 'Saving...' : 'Save Insurer'}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Taxonomy Modal */}
      {showTaxonomyModal && editingTaxonomy && (
        <div className="fixed inset-0 z-50 bg-black/50 flex items-center justify-center p-4">
          <div className="bg-white rounded-lg p-6 max-w-lg w-full shadow-2xl space-y-4 max-h-[90vh] overflow-y-auto">
            <h3 className="text-base font-bold text-[#00205B]">
              {editingTaxonomy.id ? 'Edit Collateral Asset Taxonomy Rule' : 'Add New Collateral Taxonomy Rule'}
            </h3>
            {modalError && (
              <div className="p-2.5 bg-red-50 border border-red-200 text-red-700 text-xs rounded flex items-start gap-1.5">
                <AlertCircle className="w-4 h-4 shrink-0 text-red-500 mt-0.5" />
                <span>{modalError}</span>
              </div>
            )}
            <div className="space-y-3 text-xs">
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">CBS Type Code (Optional)</label>
                  <input
                    type="text"
                    value={editingTaxonomy.cbsTypeCode || ''}
                    onChange={(e) => setEditingTaxonomy({ ...editingTaxonomy, cbsTypeCode: e.target.value.toUpperCase() })}
                    placeholder="e.g. V, P, M, G, Y, L"
                    className="input-field w-full font-mono font-bold"
                  />
                </div>
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">CBS Category Code (Optional)</label>
                  <input
                    type="text"
                    value={editingTaxonomy.cbsCategoryCode || ''}
                    onChange={(e) => setEditingTaxonomy({ ...editingTaxonomy, cbsCategoryCode: e.target.value })}
                    placeholder="e.g. 1001, 1002, 1007"
                    className="input-field w-full font-mono font-bold"
                  />
                </div>
              </div>
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Collateral Type *</label>
                <input
                  type="text"
                  list="admin-taxonomy-categories"
                  value={editingTaxonomy.category || ''}
                  onChange={(e) => setEditingTaxonomy({
                    ...editingTaxonomy,
                    category: e.target.value,
                    fieldProfile: editingTaxonomy.fieldProfile && editingTaxonomy.fieldProfile !== 'GENERAL'
                      ? editingTaxonomy.fieldProfile
                      : inferFieldProfile(e.target.value, editingTaxonomy.subCategory),
                  })}
                  placeholder="Select existing Collateral Type or enter new Type (e.g. Property, Vehicle)"
                  className="input-field w-full font-bold text-[#00205B]"
                />
                <datalist id="admin-taxonomy-categories">
                  {getDynamicTaxonomyCategories(taxonomies).map((cat) => (
                    <option key={cat} value={cat} />
                  ))}
                </datalist>
              </div>
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Collateral Category *</label>
                <input
                  type="text"
                  value={editingTaxonomy.subCategory || ''}
                  onChange={(e) => setEditingTaxonomy({
                    ...editingTaxonomy,
                    subCategory: e.target.value,
                    subType: e.target.value,
                  })}
                  placeholder="e.g. Building, Business Mortgage, Vehicle, Precious Metal"
                  className="input-field w-full font-semibold"
                />
              </div>
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Asset Input Field Profile *</label>
                  <select
                    value={editingTaxonomy.fieldProfile || inferFieldProfile(editingTaxonomy.category, editingTaxonomy.subCategory)}
                    onChange={(e) => setEditingTaxonomy({ ...editingTaxonomy, fieldProfile: e.target.value })}
                    className="input-field w-full font-semibold"
                  >
                    {COLLATERAL_FIELD_PROFILE_OPTIONS.map((opt) => (
                      <option key={opt.value} value={opt.value}>
                        {opt.label}
                      </option>
                    ))}
                  </select>
                  <p className="text-[10px] text-[#5B6472] mt-0.5">
                    Controls which form inputs &amp; validations show (e.g. never asks Plate No for a Building).
                  </p>
                </div>
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Default Haircut % (Optional)</label>
                  <input
                    type="number"
                    min="0"
                    max="100"
                    step="0.5"
                    value={editingTaxonomy.defaultHaircut ?? ''}
                    onChange={(e) => setEditingTaxonomy({
                      ...editingTaxonomy,
                      defaultHaircut: e.target.value === '' ? undefined : Number(e.target.value),
                    })}
                    placeholder="e.g. 20"
                    className="input-field w-full"
                  />
                </div>
              </div>
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Insurance Policy Requirement Mode</label>
                <select
                  value={editingTaxonomy.insurancePolicyMode || (editingTaxonomy.insuranceMandatory ? 'MANDATORY' : 'OPTIONAL')}
                  onChange={(e) => {
                    const mode = e.target.value;
                    setEditingTaxonomy({
                      ...editingTaxonomy,
                      insurancePolicyMode: mode,
                      insuranceMandatory: mode === 'MANDATORY' || mode === 'BEST_PRACTICE',
                    });
                  }}
                  className="input-field w-full font-semibold"
                >
                  <option value="MANDATORY">Yes — Mandatory Insurance Required</option>
                  <option value="BEST_PRACTICE">Best Practice (Yes — Recommended by Bank Procedure)</option>
                  <option value="OPTIONAL">No — Insurance Not Required (N/A)</option>
                </select>
              </div>
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Mandatory Insurance Coverage Type</label>
                <textarea
                  rows={2}
                  value={editingTaxonomy.mandatoryCoverageType || ''}
                  onChange={(e) => setEditingTaxonomy({ ...editingTaxonomy, mandatoryCoverageType: e.target.value })}
                  placeholder="e.g. Fire and Lightning insurance, Comprehensive Motor Insurance, or N/A"
                  className="input-field w-full font-semibold text-[#00205B]"
                />
              </div>
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Procedure / Notes</label>
                <input
                  type="text"
                  value={editingTaxonomy.notes || ''}
                  onChange={(e) => setEditingTaxonomy({ ...editingTaxonomy, notes: e.target.value })}
                  placeholder="Optional procedure note or valuator requirement"
                  className="input-field w-full"
                />
              </div>
              <div className="flex items-center gap-2 pt-1">
                <input
                  type="checkbox"
                  id="taxMandatory"
                  checked={editingTaxonomy.insuranceMandatory !== false}
                  onChange={(e) => setEditingTaxonomy({
                    ...editingTaxonomy,
                    insuranceMandatory: e.target.checked,
                    insurancePolicyMode: e.target.checked
                      ? (editingTaxonomy.insurancePolicyMode === 'BEST_PRACTICE' ? 'BEST_PRACTICE' : 'MANDATORY')
                      : 'OPTIONAL',
                  })}
                  className="w-4 h-4 text-[#00205B] rounded border-[#E2E8F0]"
                />
                <label htmlFor="taxMandatory" className="font-semibold text-[#101828]">Insurance Coverage is Required / Enforced for Pledging</label>
              </div>
              <div className="flex items-center gap-2">
                <input
                  type="checkbox"
                  id="taxActive"
                  checked={editingTaxonomy.active !== false}
                  onChange={(e) => setEditingTaxonomy({ ...editingTaxonomy, active: e.target.checked })}
                  className="w-4 h-4 text-[#00205B] rounded border-[#E2E8F0]"
                />
                <label htmlFor="taxActive" className="font-semibold text-[#101828]">Active Asset Classification for Collateral Intake</label>
              </div>
            </div>
            <div className="flex justify-end gap-3 pt-3 border-t border-[#E2E8F0]">
              <button onClick={() => setShowTaxonomyModal(false)} className="btn-secondary text-xs" disabled={modalSaving}>
                Cancel
              </button>
              <button
                onClick={() => {
                  if (!editingTaxonomy.category || !editingTaxonomy.category.trim()) {
                    setModalError('Category is mandatory.');
                    return;
                  }
                  if (!editingTaxonomy.subCategory || !editingTaxonomy.subCategory.trim()) {
                    setModalError('Sub-category is mandatory.');
                    return;
                  }
                  executeModalSave(() => onSaveTaxonomy(editingTaxonomy), 'Taxonomy rule saved successfully!', () => setShowTaxonomyModal(false));
                }}
                disabled={modalSaving}
                className="btn-primary text-xs"
              >
                {modalSaving ? 'Saving...' : 'Save Taxonomy'}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Doc Rule Modal */}
      {showDocRuleModal && editingDocRule && (
        <div className="fixed inset-0 z-50 bg-black/50 flex items-center justify-center p-4">
          <div className="bg-white rounded-lg p-6 max-w-md w-full shadow-2xl space-y-4 max-h-[90vh] overflow-y-auto">
            <h3 className="text-base font-bold text-[#00205B]">
              {editingDocRule.id ? 'Edit Mandatory Document Rule' : 'Add Mandatory Document Rule'}
            </h3>
            {modalError && (
              <div className="p-2.5 bg-red-50 border border-red-200 text-red-700 text-xs rounded flex items-start gap-1.5">
                <AlertCircle className="w-4 h-4 shrink-0 text-red-500 mt-0.5" />
                <span>{modalError}</span>
              </div>
            )}
            <div className="space-y-3 text-xs">
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Registration Context *</label>
                <select
                  value={
                    ['insurance policy', 'insurance'].includes((editingDocRule.collateralCategory || '').trim().toLowerCase())
                      ? 'INSURANCE'
                      : 'COLLATERAL'
                  }
                  onChange={(e) => {
                    const isIns = e.target.value === 'INSURANCE';
                    setEditingDocRule({
                      ...editingDocRule,
                      collateralCategory: isIns ? 'Insurance Policy' : 'All Categories',
                      collateralType: 'All',
                    });
                  }}
                  className="input-field w-full font-bold"
                >
                  <option value="COLLATERAL">Collateral Registration &amp; Maintenance</option>
                  <option value="INSURANCE">Insurance Policy Registration &amp; Lifecycle</option>
                </select>
              </div>
              {['insurance policy', 'insurance'].includes((editingDocRule.collateralCategory || '').trim().toLowerCase()) ? (
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Insurance Policy Process Context *</label>
                  <select
                    value={editingDocRule.collateralType || 'All'}
                    onChange={(e) => setEditingDocRule({ ...editingDocRule, collateralCategory: 'Insurance Policy', collateralType: e.target.value })}
                    className="input-field w-full font-bold"
                  >
                    <option value="All">All Insurance Policy Processes</option>
                    <option value="Policy Registration">Policy Registration</option>
                    <option value="Policy Renewal">Policy Renewal</option>
                    <option value="Policy Replacement">Policy Replacement</option>
                    <option value="Policy Endorsement">Policy Endorsement</option>
                    <option value="Policy Amendment">Policy Amendment</option>
                  </select>
                </div>
              ) : (
                <>
                  <div>
                    <label className="font-semibold text-[#5B6472] block mb-1">Collateral Type *</label>
                    <select
                      value={editingDocRule.collateralType || 'All'}
                      onChange={(e) => {
                        const nextType = e.target.value;
                        const validCats = nextType === 'All'
                          ? []
                          : getDynamicSubtypesForCategory(taxonomies, nextType);
                        const keepCat = editingDocRule.collateralCategory === 'All Categories'
                          || editingDocRule.collateralCategory === 'All'
                          || validCats.some((c) => c.toLowerCase() === (editingDocRule.collateralCategory || '').toLowerCase());
                        setEditingDocRule({
                          ...editingDocRule,
                          collateralType: nextType,
                          collateralCategory: keepCat ? (editingDocRule.collateralCategory || 'All Categories') : (validCats[0] || 'All Categories'),
                        });
                      }}
                      className="input-field w-full font-bold"
                    >
                      <option value="All">All Types (Applies to Any Collateral Type)</option>
                      {getDynamicTaxonomyCategories(taxonomies).map((colType) => (
                        <option key={colType} value={colType}>{colType}</option>
                      ))}
                      {editingDocRule.collateralType &&
                        editingDocRule.collateralType !== 'All' &&
                        editingDocRule.collateralType !== 'All Types' &&
                        !getDynamicTaxonomyCategories(taxonomies).some(
                          (c) => c.toLowerCase() === editingDocRule.collateralType!.toLowerCase()
                        ) && (
                          <option value={editingDocRule.collateralType}>{editingDocRule.collateralType}</option>
                        )}
                    </select>
                  </div>
                  <div>
                    <label className="font-semibold text-[#5B6472] block mb-1">Collateral Category *</label>
                    <select
                      value={
                        editingDocRule.collateralCategory === 'All'
                          ? 'All Categories'
                          : editingDocRule.collateralCategory || 'All Categories'
                      }
                      onChange={(e) => setEditingDocRule({ ...editingDocRule, collateralCategory: e.target.value })}
                      className="input-field w-full font-bold"
                    >
                      <option value="All Categories">All Categories</option>
                      {(editingDocRule.collateralType && editingDocRule.collateralType !== 'All'
                        ? getDynamicSubtypesForCategory(taxonomies, editingDocRule.collateralType)
                        : taxonomies
                            .filter((t) => t.active !== false)
                            .map((t) => t.subCategory)
                            .filter((v, idx, arr) => v && arr.indexOf(v) === idx)
                      ).map((cat) => (
                        <option key={cat} value={cat}>{cat}</option>
                      ))}
                      {editingDocRule.collateralCategory &&
                        editingDocRule.collateralCategory !== 'All' &&
                        editingDocRule.collateralCategory !== 'All Categories' &&
                        !taxonomies.some(
                          (t) => (t.subCategory || '').toLowerCase() === editingDocRule.collateralCategory!.toLowerCase()
                        ) && (
                          <option value={editingDocRule.collateralCategory}>{editingDocRule.collateralCategory}</option>
                        )}
                    </select>
                  </div>
                </>
              )}
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Business Segment *</label>
                <select
                  value={editingDocRule.segment || 'All Segments'}
                  onChange={(e) => setEditingDocRule({ ...editingDocRule, segment: e.target.value })}
                  className="input-field w-full font-bold"
                >
                  <option value="All Segments">All Segments</option>
                  {segments.filter((s) => s.active !== false && !s.name?.toUpperCase().includes('IFB') && !s.name?.toUpperCase().includes('INTEREST-FREE')).map((s) => (
                    <option key={s.id} value={s.name}>{s.name}</option>
                  ))}
                </select>
                <p className="mt-1 text-[10px] text-[#5B6472]">
                  All Segments applies everywhere. A specific segment takes precedence for that segment; duplicate document types are only required once.
                </p>
              </div>
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Required Document Type *</label>
                <input
                  type="text"
                  value={editingDocRule.documentType || ''}
                  onChange={(e) => setEditingDocRule({ ...editingDocRule, documentType: e.target.value })}
                  placeholder="e.g. Title Deed / Ownership Certificate, Vehicle Logbook, Valuation Report"
                  className="input-field w-full font-semibold"
                />
              </div>
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Ownership Condition</label>
                  <select
                    value={editingDocRule.ownershipCondition || 'Any'}
                    onChange={(e) => setEditingDocRule({ ...editingDocRule, ownershipCondition: e.target.value })}
                    className="input-field w-full font-medium"
                  >
                    <option value="Any">Any Ownership</option>
                    <option value="Borrower-Owned">Borrower-Owned</option>
                    <option value="Third-Party-Owned">Third-Party-Owned</option>
                  </select>
                </div>
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Applicability Condition</label>
                  <select
                    value={editingDocRule.applicabilityCondition || 'Standard'}
                    onChange={(e) => setEditingDocRule({ ...editingDocRule, applicabilityCondition: e.target.value })}
                    className="input-field w-full font-medium"
                  >
                    <option value="Standard">Standard Asset</option>
                    <option value="Under Construction">Under Construction</option>
                    <option value="Leased">Leased Asset</option>
                    <option value="Imported">Imported / Transit Asset</option>
                    <option value="All">All Conditions</option>
                  </select>
                </div>
              </div>
              <div className="flex items-center gap-2 pt-1">
                <input
                  type="checkbox"
                  id="docMandatory"
                  checked={editingDocRule.mandatory !== false}
                  onChange={(e) => setEditingDocRule({ ...editingDocRule, mandatory: e.target.checked })}
                  className="w-4 h-4 text-[#00205B] rounded border-[#E2E8F0]"
                />
                <label htmlFor="docMandatory" className="font-semibold text-[#101828]">Mandatory Requirement for Submission</label>
              </div>
              <div className="flex items-center gap-2">
                <input
                  type="checkbox"
                  id="docExceptionAllowed"
                  checked={editingDocRule.exceptionAllowed !== false}
                  onChange={(e) => setEditingDocRule({ ...editingDocRule, exceptionAllowed: e.target.checked })}
                  className="w-4 h-4 text-[#00205B] rounded border-[#E2E8F0]"
                />
                <label htmlFor="docExceptionAllowed" className="font-semibold text-[#101828]">Allow Exception Request if Missing</label>
              </div>
              <div className="flex items-center gap-2">
                <input
                  type="checkbox"
                  id="docRuleActive"
                  checked={editingDocRule.active !== false}
                  onChange={(e) => setEditingDocRule({ ...editingDocRule, active: e.target.checked })}
                  className="w-4 h-4 text-[#00205B] rounded border-[#E2E8F0]"
                />
                <label htmlFor="docRuleActive" className="font-semibold text-[#101828]">Active Compliance Validation Rule</label>
              </div>
            </div>
            <div className="flex justify-between items-center pt-3 border-t border-[#E2E8F0]">
              <div>
                {editingDocRule.id && onDeleteMandatoryDocRule && (
                  <button
                    type="button"
                    onClick={async () => {
                      if (await confirmAction(`Are you sure you want to delete mandatory document rule "${editingDocRule.documentType}"?`)) {
                        try {
                          await onDeleteMandatoryDocRule(editingDocRule.id!);
                          setShowDocRuleModal(false);
                          showToast(`Document rule "${editingDocRule.documentType}" deleted successfully.`);
                        } catch (e: any) {
                          setModalError(e?.message || 'Failed to delete document rule.');
                        }
                      }
                    }}
                    className="text-red-600 hover:text-red-800 text-xs font-semibold px-2 py-1 rounded hover:bg-red-50 flex items-center gap-1 transition-colors"
                  >
                    <Trash2 className="w-3.5 h-3.5" />
                    Delete Rule
                  </button>
                )}
              </div>
              <div className="flex justify-end gap-3">
                <button onClick={() => setShowDocRuleModal(false)} className="btn-secondary text-xs" disabled={modalSaving}>
                  Cancel
                </button>
                <button
                  onClick={() => {
                    if (!editingDocRule.documentType || !editingDocRule.documentType.trim()) {
                      setModalError('Required document type is mandatory.');
                      return;
                    }
                    executeModalSave(() => onSaveMandatoryDocRule({
                      ...editingDocRule,
                      collateralCategory: editingDocRule.collateralCategory || 'All Categories',
                      segment: editingDocRule.segment || 'All Segments',
                      ownershipCondition: editingDocRule.ownershipCondition || 'Any',
                      applicabilityCondition: editingDocRule.applicabilityCondition || 'Standard',
                      mandatory: editingDocRule.mandatory !== false,
                      active: editingDocRule.active !== false,
                    }), 'Mandatory document rule saved successfully!', () => setShowDocRuleModal(false));
                  }}
                  disabled={modalSaving}
                  className="btn-primary text-xs"
                >
                  {modalSaving ? 'Saving...' : 'Save Document Rule'}
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Parameter Modal */}
      {showParamModal && editingParam && (() => {
        const paramKey = (editingParam.paramKey || '').trim().toLowerCase();
        const spec = getParamFieldSpec(paramKey, editingParam.paramType, editingParam.paramValue);
        const envOverrideVar: string | undefined = runtimeData?.envOverrides?.[paramKey];
        const rawVal = editingParam.paramValue ?? '';
        const pairedMinValidity = systemParameters.find((p) => p.paramKey.toLowerCase() === 'minimum_policy_validity_days')?.paramValue;
        const pairedMaxValidity = systemParameters.find((p) => p.paramKey.toLowerCase() === 'maximum_policy_validity_days')?.paramValue;

        const handleValidateAndSave = () => {
          const trimmed = rawVal.trim();
          if (!trimmed && !spec.allowBlank && spec.kind !== 'password') {
            setModalError('Parameter value cannot be empty.');
            return;
          }

          if (trimmed) {
            if (spec.kind === 'integer') {
              const num = Number(trimmed);
              if (!Number.isFinite(num) || !Number.isInteger(num)) {
                setModalError(`${spec.label} must be a whole number.`);
                return;
              }
              if (spec.min !== undefined && num < spec.min) {
                setModalError(`${spec.label} must be at least ${spec.min}${spec.unit ? ` ${spec.unit}` : ''}.`);
                return;
              }
              if (spec.max !== undefined && num > spec.max) {
                setModalError(`${spec.label} cannot exceed ${spec.max}${spec.unit ? ` ${spec.unit}` : ''}.`);
                return;
              }
            } else if (spec.kind === 'percentage') {
              const num = Number(trimmed);
              const maxAllowed = spec.max ?? 100;
              const minAllowed = spec.min ?? 0.01;
              if (!Number.isFinite(num) || num < minAllowed || num > maxAllowed) {
                setModalError(`${spec.label} must be between ${minAllowed}% and ${maxAllowed}%.`);
                return;
              }
            } else if (spec.kind === 'email') {
              if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(trimmed)) {
                setModalError('Please enter a valid email address.');
                return;
              }
            } else if (spec.kind === 'url') {
              if (!/^https?:\/\/\S+$/.test(trimmed)) {
                setModalError('URL must start with http:// or https://.');
                return;
              }
            }
          }

          const payload: Partial<SystemParameter> = {
            ...editingParam,
            paramKey,
            paramValue: spec.kind === 'boolean' ? normalizeBoolValue(rawVal) : rawVal,
          };
          executeModalSave(
            () => onSaveParameter(payload),
            'System parameter updated and applied immediately.',
            () => {
              setShowParamModal(false);
              setShowParamSecret(false);
            }
          );
        };

        return (
          <div className="fixed inset-0 z-50 bg-black/50 flex items-center justify-center p-4">
            <div className="bg-white rounded-lg p-6 max-w-lg w-full shadow-2xl space-y-4 max-h-[90vh] overflow-y-auto">
              <div>
                <h3 className="text-base font-bold text-[#00205B]">{spec.label}</h3>
                <div className="text-[11px] font-mono text-[#5B6472] mt-0.5">{paramKey}</div>
              </div>

              {modalError && (
                <div className="p-2.5 bg-red-50 border border-red-200 text-red-700 text-xs rounded flex items-start gap-1.5">
                  <AlertCircle className="w-4 h-4 shrink-0 text-red-500 mt-0.5" />
                  <span>{modalError}</span>
                </div>
              )}

              {envOverrideVar && (
                <div className="p-2.5 bg-amber-50 border border-amber-200 text-amber-900 text-xs rounded flex items-start gap-1.5">
                  <AlertCircle className="w-4 h-4 shrink-0 text-amber-600 mt-0.5" />
                  <span>
                    Overridden on server by environment variable <code className="font-bold">{envOverrideVar}</code>. Changes saved here take effect only when that variable is unset.
                  </span>
                </div>
              )}

              <div className="space-y-3 text-xs">
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">
                    Parameter Value {spec.kind !== 'password' && !spec.allowBlank ? '*' : ''}
                    {spec.kind === 'integer' && (spec.min !== undefined || spec.max !== undefined) && (
                      <span className="ml-1.5 font-normal text-[#5B6472]">
                        ({spec.min ?? 0}{spec.max !== undefined ? `–${spec.max}` : '+'}{spec.unit ? ` ${spec.unit}` : ''})
                      </span>
                    )}
                    {spec.kind === 'percentage' && (
                      <span className="ml-1.5 font-normal text-[#5B6472]">
                        ({spec.min ?? 0.01}%–{spec.max ?? 100}%)
                      </span>
                    )}
                  </label>

                  {spec.kind === 'boolean' ? (
                    <div className="grid grid-cols-2 gap-2">
                      <button
                        type="button"
                        onClick={() => setEditingParam({ ...editingParam, paramValue: 'true' })}
                        className={`px-3 py-2 rounded-lg text-xs font-bold border transition ${
                          normalizeBoolValue(rawVal) === 'true'
                            ? 'bg-emerald-700 text-white border-emerald-700'
                            : 'bg-white text-[#5B6472] border-[#E2E8F0] hover:bg-[#EFF5FB]'
                        }`}
                      >
                        Enabled (true)
                      </button>
                      <button
                        type="button"
                        onClick={() => setEditingParam({ ...editingParam, paramValue: 'false' })}
                        className={`px-3 py-2 rounded-lg text-xs font-bold border transition ${
                          normalizeBoolValue(rawVal) === 'false'
                            ? 'bg-slate-700 text-white border-slate-700'
                            : 'bg-white text-[#5B6472] border-[#E2E8F0] hover:bg-[#EFF5FB]'
                        }`}
                      >
                        Disabled (false)
                      </button>
                    </div>
                  ) : spec.kind === 'select' ? (
                    <select
                      value={rawVal}
                      onChange={(e) => setEditingParam({ ...editingParam, paramValue: e.target.value })}
                      className="input-field w-full font-semibold text-[#00205B]"
                    >
                      {rawVal && !(spec.options || []).some((o) => o.value.toLowerCase() === rawVal.toLowerCase()) && (
                        <option value={rawVal}>{rawVal} (Current)</option>
                      )}
                      {(spec.options || []).map((opt) => (
                        <option key={opt.value} value={opt.value}>{opt.label}</option>
                      ))}
                    </select>
                  ) : spec.kind === 'password' ? (
                    <div className="space-y-1">
                      <div className="relative">
                        <input
                          type={showParamSecret ? 'text' : 'password'}
                          value={rawVal}
                          onChange={(e) => setEditingParam({ ...editingParam, paramValue: e.target.value })}
                          placeholder={editingParamHasSecret ? 'Leave blank to keep stored secret' : 'Enter secret value'}
                          autoComplete="new-password"
                          className="input-field w-full pr-9 font-mono text-[#00205B]"
                        />
                        <button
                          type="button"
                          onClick={() => setShowParamSecret((s) => !s)}
                          className="absolute right-2.5 top-2 text-[#5B6472] hover:text-[#00205B]"
                          aria-label={showParamSecret ? 'Hide secret' : 'Show secret'}
                        >
                          {showParamSecret ? <EyeOff className="w-4 h-4" /> : <Eye className="w-4 h-4" />}
                        </button>
                      </div>
                      {editingParamHasSecret && (
                        <div className="text-[11px] text-indigo-700">A secret value is currently stored.</div>
                      )}
                    </div>
                  ) : spec.kind === 'percentage' || spec.kind === 'integer' ? (
                    <div className="relative">
                      <input
                        type="number"
                        min={spec.min}
                        max={spec.max}
                        step={spec.step ?? (spec.kind === 'integer' ? 1 : 0.01)}
                        value={rawVal}
                        onChange={(e) => setEditingParam({ ...editingParam, paramValue: e.target.value })}
                        placeholder={spec.placeholder || 'Enter value'}
                        className={`input-field w-full font-bold text-[#00205B] ${spec.unit ? 'pr-20' : ''}`}
                      />
                      {spec.unit && (
                        <span className="absolute right-3 top-2 text-[#5B6472] font-semibold pointer-events-none">
                          {spec.unit}
                        </span>
                      )}
                    </div>
                  ) : spec.kind === 'csv' ? (
                    <textarea
                      value={rawVal}
                      onChange={(e) => setEditingParam({ ...editingParam, paramValue: e.target.value })}
                      rows={3}
                      placeholder={spec.placeholder}
                      className="input-field w-full font-mono text-[#00205B]"
                    />
                  ) : (
                    <input
                      type={spec.kind === 'email' ? 'email' : spec.kind === 'url' ? 'url' : 'text'}
                      value={rawVal}
                      onChange={(e) => setEditingParam({ ...editingParam, paramValue: e.target.value })}
                      placeholder={spec.placeholder}
                      className="input-field w-full font-semibold text-[#00205B]"
                    />
                  )}

                  {spec.helper && <p className="text-[11px] text-[#5B6472] mt-1">{spec.helper}</p>}

                  {paramKey === 'session_timeout_minutes' && Number.isFinite(Number(rawVal)) && Number(rawVal) > 0 && (
                    <p className="text-[11px] text-[#00205B] mt-1">
                      Will auto-sync <code>session_timeout_seconds</code> to <strong>{Math.round(Number(rawVal)) * 60} sec</strong>.
                    </p>
                  )}
                  {paramKey === 'session_timeout_seconds' && Number.isFinite(Number(rawVal)) && Number(rawVal) >= 15 && (
                    <p className="text-[11px] text-[#00205B] mt-1">
                      Will auto-sync <code>session_timeout_minutes</code> to <strong>{Math.max(1, Math.round(Number(rawVal) / 60))} min</strong>.
                    </p>
                  )}
                  {paramKey === 'minimum_policy_validity_days' && pairedMaxValidity && (
                    <p className="text-[11px] text-[#5B6472] mt-1">
                      Current <code>maximum_policy_validity_days</code>: <strong>{pairedMaxValidity} days</strong>.
                    </p>
                  )}
                  {paramKey === 'maximum_policy_validity_days' && pairedMinValidity && (
                    <p className="text-[11px] text-[#5B6472] mt-1">
                      Current <code>minimum_policy_validity_days</code>: <strong>{pairedMinValidity} days</strong>.
                    </p>
                  )}
                </div>

                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Description</label>
                  <textarea
                    value={editingParam.description || ''}
                    onChange={(e) => setEditingParam({ ...editingParam, description: e.target.value })}
                    rows={2}
                    className="input-field w-full text-[#5B6472]"
                  />
                </div>

                {paramKey && usageMap[paramKey] && (
                  <div className="p-2.5 bg-sky-50 border border-sky-200 text-sky-900 rounded text-xs space-y-1">
                    <div className="font-bold flex items-center gap-1 text-[#00205B]">
                      <Info className="w-3.5 h-3.5" />
                      <span>Runtime Impact</span>
                    </div>
                    <p className="text-[11px] text-sky-800 leading-relaxed">
                      {usageMap[paramKey]}
                    </p>
                  </div>
                )}
              </div>

              <div className="flex justify-end gap-3 pt-3 border-t border-[#E2E8F0]">
                <button
                  onClick={() => {
                    setShowParamModal(false);
                    setShowParamSecret(false);
                  }}
                  className="btn-secondary text-xs"
                  disabled={modalSaving}
                >
                  Cancel
                </button>
                <button
                  onClick={handleValidateAndSave}
                  disabled={modalSaving}
                  className="btn-primary text-xs"
                >
                  {modalSaving ? 'Saving...' : 'Save Parameter'}
                </button>
              </div>
            </div>
          </div>
        );
      })()}

      {/* Holiday Modal */}
      {showHolidayModal && editingHoliday && (
        <div className="fixed inset-0 z-50 bg-black/50 flex items-center justify-center p-4">
          <div className="bg-white rounded-lg p-6 max-w-md w-full shadow-2xl space-y-4 max-h-[90vh] overflow-y-auto">
            <h3 className="text-base font-bold text-[#00205B]">
              {editingHoliday.id ? 'Edit Bank Holiday' : 'Add Bank Holiday to Business Calendar'}
            </h3>
            {modalError && (
              <div className="p-2.5 bg-red-50 border border-red-200 text-red-700 text-xs rounded flex items-start gap-1.5">
                <AlertCircle className="w-4 h-4 shrink-0 text-red-500 mt-0.5" />
                <span>{modalError}</span>
              </div>
            )}
            <div className="space-y-3 text-xs">
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Holiday Date (YYYY-MM-DD) *</label>
                <input
                  type="date"
                  value={editingHoliday.holidayDate || ''}
                  onChange={(e) => setEditingHoliday({ ...editingHoliday, holidayDate: e.target.value })}
                  className="input-field w-full font-mono font-bold text-[#00205B]"
                />
              </div>
              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Official Name / Description *</label>
                <input
                  type="text"
                  value={editingHoliday.description || ''}
                  onChange={(e) => setEditingHoliday({ ...editingHoliday, description: e.target.value })}
                  placeholder="e.g. Meskel (Finding of the True Cross), Id Al Fitr"
                  className="input-field w-full"
                />
              </div>
            </div>
            <div className="flex justify-end gap-3 pt-3 border-t border-[#E2E8F0]">
              <button onClick={() => setShowHolidayModal(false)} className="btn-secondary text-xs" disabled={modalSaving}>
                Cancel
              </button>
              <button
                onClick={() => {
                  if (!editingHoliday.holidayDate || !editingHoliday.holidayDate.trim()) {
                    setModalError('Holiday date is mandatory.');
                    return;
                  }
                  if (!editingHoliday.description || !editingHoliday.description.trim()) {
                    setModalError('Holiday description is mandatory.');
                    return;
                  }
                  executeModalSave(() => onSaveHoliday(editingHoliday), 'Bank holiday saved to business calendar!', () => setShowHolidayModal(false));
                }}
                disabled={modalSaving}
                className="btn-primary text-xs"
              >
                {modalSaving ? 'Saving...' : 'Save Holiday'}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Coverage Rule Modal (BR-18) */}
      {showCoverageRuleModal && editingCoverageRule && (
        <div className="fixed inset-0 z-50 bg-black/50 flex items-center justify-center p-4">
          <div className="bg-white rounded-lg p-6 max-w-lg w-full shadow-2xl space-y-4 max-h-[90vh] overflow-y-auto">
            <div className="flex justify-between items-center border-b border-[#E2E8F0] pb-3">
              <h3 className="text-base font-bold text-[#00205B] flex items-center gap-2">
                <Shield className="w-5 h-5 text-[#00205B]" />
                {editingCoverageRule.id ? 'Edit Insurance Coverage Rule (BR-18)' : 'Add Insurance Coverage Rule (BR-18)'}
              </h3>
              <button
                onClick={() => setShowCoverageRuleModal(false)}
                className="text-slate-400 hover:text-slate-600 text-lg font-bold"
              >
                ✕
              </button>
            </div>

            {modalError && (
              <div className="p-2.5 bg-red-50 border border-red-200 text-red-700 text-xs rounded flex items-start gap-1.5">
                <AlertCircle className="w-4 h-4 shrink-0 text-red-500 mt-0.5" />
                <span>{modalError}</span>
              </div>
            )}

            <div className="space-y-3 text-xs">
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Rule Code *</label>
                  <input
                    type="text"
                    value={editingCoverageRule.ruleCode || ''}
                    onChange={(e) => setEditingCoverageRule({ ...editingCoverageRule, ruleCode: e.target.value })}
                    className="input-field w-full font-mono font-bold"
                  />
                </div>
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Collateral Type / Category *</label>
                  <input
                    type="text"
                    list="coverage-rule-collateral-types"
                    placeholder="e.g. Property, Building, Business Mortgage, Vehicle, MPE"
                    value={editingCoverageRule.collateralType || ''}
                    onChange={(e) => setEditingCoverageRule({ ...editingCoverageRule, collateralType: e.target.value })}
                    className="input-field w-full"
                  />
                  <datalist id="coverage-rule-collateral-types">
                    <option value="All" />
                    {getDynamicTaxonomyCategories(taxonomies).map((tp) => (
                      <option key={`type-${tp}`} value={tp} />
                    ))}
                    {taxonomies
                      .filter((t) => t.active !== false)
                      .map((t) => t.subCategory)
                      .filter((v, idx, arr) => v && arr.indexOf(v) === idx)
                      .map((sub) => (
                        <option key={`cat-${sub}`} value={sub} />
                      ))}
                  </datalist>
                </div>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Customer / Business Segment</label>
                  <select
                    value={editingCoverageRule.businessSegment || editingCoverageRule.customerSegment || 'All'}
                    onChange={(e) => setEditingCoverageRule({
                      ...editingCoverageRule,
                      businessSegment: e.target.value,
                      customerSegment: e.target.value,
                    })}
                    className="input-field w-full"
                  >
                    <option value="All">All — Universal Application</option>
                    {segments.map((s) => (
                      <option key={s.id} value={s.name}>
                        {s.name}
                      </option>
                    ))}
                  </select>
                </div>
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Required Coverage Percentage (%) *</label>
                  <input
                    type="number"
                    min="0"
                    max="200"
                    step="1"
                    placeholder="e.g. 100"
                    value={editingCoverageRule.requiredCoveragePercentage ?? editingCoverageRule.requiredCoveragePct ?? ''}
                    onChange={(e) => {
                      const val = e.target.value === '' ? ('' as any) : Number(e.target.value);
                      setEditingCoverageRule({
                        ...editingCoverageRule,
                        requiredCoveragePercentage: val,
                        requiredCoveragePct: val,
                      });
                    }}
                    className="input-field w-full font-bold"
                  />
                  <span className="text-[10px] text-amber-700 italic">Per Credit Policy (e.g. 100% of structure value)</span>
                </div>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Over-Insurance Tolerance (%)</label>
                  <input
                    type="number"
                    min="0"
                    max="200"
                    step="1"
                    placeholder="e.g. 10"
                    value={editingCoverageRule.overInsuranceTolerancePct ?? ''}
                    onChange={(e) => setEditingCoverageRule({ ...editingCoverageRule, overInsuranceTolerancePct: e.target.value === '' ? ('' as any) : Number(e.target.value) })}
                    className="input-field w-full"
                  />
                  <span className="text-[10px] text-[#5B6472]">Hard cap above required coverage; blocks excess over-insurance</span>
                </div>
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Approval Status</label>
                  <select
                    value={editingCoverageRule.approvalStatus || 'Approved'}
                    onChange={(e) => setEditingCoverageRule({ ...editingCoverageRule, approvalStatus: e.target.value })}
                    className="input-field w-full"
                  >
                    <option value="Approved">Approved (Credit Policy Committee)</option>
                    <option value="Pending Approval">Pending Approval</option>
                    <option value="Under Review">Under Review</option>
                  </select>
                </div>
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Effective From (Date)</label>
                  <input
                    type="date"
                    value={editingCoverageRule.effectiveFrom || ''}
                    onChange={(e) => setEditingCoverageRule({ ...editingCoverageRule, effectiveFrom: e.target.value })}
                    className="input-field w-full"
                  />
                </div>
                <div>
                  <label className="font-semibold text-[#5B6472] block mb-1">Effective To (Date - Optional)</label>
                  <input
                    type="date"
                    value={editingCoverageRule.effectiveTo || ''}
                    onChange={(e) => setEditingCoverageRule({ ...editingCoverageRule, effectiveTo: e.target.value })}
                    className="input-field w-full"
                  />
                </div>
              </div>

              <div>
                <label className="font-semibold text-[#5B6472] block mb-1">Description / Credit Policy Reference</label>
                <textarea
                  rows={2}
                  value={editingCoverageRule.description || ''}
                  onChange={(e) => setEditingCoverageRule({ ...editingCoverageRule, description: e.target.value })}
                  placeholder="e.g. Dashen Bank Credit Policy Section 4.2 - Standard commercial building coverage"
                  className="input-field w-full"
                />
              </div>

              <div className="pt-1">
                <label className="flex items-center gap-2 cursor-pointer">
                  <input
                    type="checkbox"
                    checked={editingCoverageRule.active !== false}
                    onChange={(e) => setEditingCoverageRule({ ...editingCoverageRule, active: e.target.checked })}
                    className="rounded text-indigo-600"
                  />
                  <span className="font-semibold text-[#00205B]">Active Rule in Insurance Adequacy Engine</span>
                </label>
              </div>
            </div>

            <div className="flex justify-end gap-3 pt-3 border-t border-[#E2E8F0]">
              <button
                onClick={() => setShowCoverageRuleModal(false)}
                className="btn-secondary text-xs"
                disabled={coverageRuleSaving}
              >
                Cancel
              </button>
              <button
                onClick={handleSaveCoverageRule}
                disabled={coverageRuleSaving}
                className="btn-primary text-xs flex items-center gap-1.5"
              >
                {coverageRuleSaving ? 'Saving Rule…' : 'Save Coverage Rule'}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
