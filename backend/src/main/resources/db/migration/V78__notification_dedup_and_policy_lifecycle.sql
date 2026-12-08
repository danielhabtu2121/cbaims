-- V78: Notification Deduplication, Scheduler Concurrency Locks, Reminder Execution State & Policy Lifecycle (FR-05, FR-08)
-- Append-only migration reconciled after UAT V65-V77 history. Does not modify applied migrations.

-- 1. Outbound Notification deduplication & bounded retry tracking
ALTER TABLE cims_notifications ADD COLUMN IF NOT EXISTS dedupe_key VARCHAR(255);
ALTER TABLE cims_notifications ADD COLUMN IF NOT EXISTS schedule_id VARCHAR(100);
ALTER TABLE cims_notifications ADD COLUMN IF NOT EXISTS schedule_version INT;
ALTER TABLE cims_notifications ADD COLUMN IF NOT EXISTS occurrence_at VARCHAR(50);
ALTER TABLE cims_notifications ADD COLUMN IF NOT EXISTS policy_id VARCHAR(100);
ALTER TABLE cims_notifications ADD COLUMN IF NOT EXISTS renewal_case_id VARCHAR(100);
ALTER TABLE cims_notifications ADD COLUMN IF NOT EXISTS max_attempts INT DEFAULT 3;
ALTER TABLE cims_notifications ADD COLUMN IF NOT EXISTS next_retry_at VARCHAR(50);
ALTER TABLE cims_notifications ADD COLUMN IF NOT EXISTS last_attempt_at VARCHAR(50);
ALTER TABLE cims_notifications ADD COLUMN IF NOT EXISTS processed_at VARCHAR(50);

CREATE UNIQUE INDEX IF NOT EXISTS uk_cims_notifications_dedupe_key
    ON cims_notifications (dedupe_key)
    WHERE dedupe_key IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_cims_notifications_retry_due
    ON cims_notifications (status, next_retry_at);

CREATE INDEX IF NOT EXISTS idx_cims_notifications_policy_id
    ON cims_notifications (policy_id);

-- 2. Reminder schedule unit, versioning, deterministic expiry time reference, and timezone
ALTER TABLE cims_reminder_schedules ADD COLUMN IF NOT EXISTS offset_unit VARCHAR(20) DEFAULT 'DAYS';
ALTER TABLE cims_reminder_schedules ADD COLUMN IF NOT EXISTS schedule_version INT DEFAULT 1;
ALTER TABLE cims_reminder_schedules ADD COLUMN IF NOT EXISTS timezone VARCHAR(64) DEFAULT 'Africa/Addis_Ababa';
ALTER TABLE cims_reminder_schedules ADD COLUMN IF NOT EXISTS expiry_reference_time VARCHAR(16) DEFAULT '17:00';
ALTER TABLE cims_reminder_schedules ADD COLUMN IF NOT EXISTS escalation_stage VARCHAR(64);

-- Normalize any legacy email simulator provider setting strictly to OFFICE365_SMTP
UPDATE cims_system_parameters
   SET param_value = 'OFFICE365_SMTP',
       description = 'Email provider mode: OFFICE365_SMTP'
 WHERE param_key = 'notification_outlook_provider'
   AND UPPER(COALESCE(param_value, '')) IN ('SIMULATOR', 'MICROSOFT_GRAPH', '');

-- 3. Persistent per-policy, per-schedule reminder execution state
-- Anchors recurrence strictly to first_triggered_at so restarts and polling never restart schedules
CREATE TABLE IF NOT EXISTS cims_reminder_state (
    id VARCHAR(160) PRIMARY KEY,
    policy_id VARCHAR(100) NOT NULL,
    schedule_id VARCHAR(100) NOT NULL,
    schedule_version INT NOT NULL DEFAULT 1,
    first_triggered_at VARCHAR(50) NOT NULL,
    last_triggered_at VARCHAR(50) NOT NULL,
    next_trigger_at VARCHAR(50),
    trigger_count INT NOT NULL DEFAULT 1,
    stopped BOOLEAN NOT NULL DEFAULT FALSE,
    stop_reason VARCHAR(255)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_cims_reminder_state_policy_sched
    ON cims_reminder_state (policy_id, schedule_id);

-- 4. Database lease locks to prevent overlapping / concurrent scheduler runs
CREATE TABLE IF NOT EXISTS cims_scheduler_locks (
    lock_name VARCHAR(100) PRIMARY KEY,
    locked_until TIMESTAMP,
    locked_by VARCHAR(120),
    acquired_at TIMESTAMP
);

-- 5. Insurance policy lifecycle chain & overdue renewal case resolution (FR-08)
ALTER TABLE cims_insurance_policies ADD COLUMN IF NOT EXISTS previous_policy_id VARCHAR(100);
ALTER TABLE cims_insurance_policies ADD COLUMN IF NOT EXISTS replaced_by_policy_id VARCHAR(100);
ALTER TABLE cims_insurance_policies ADD COLUMN IF NOT EXISTS renewal_case_status VARCHAR(64) DEFAULT 'NONE';
ALTER TABLE cims_insurance_policies ADD COLUMN IF NOT EXISTS renewal_action_type VARCHAR(64);
ALTER TABLE cims_insurance_policies ADD COLUMN IF NOT EXISTS cancelled_at VARCHAR(50);
ALTER TABLE cims_insurance_policies ADD COLUMN IF NOT EXISTS cancelled_by VARCHAR(100);
ALTER TABLE cims_insurance_policies ADD COLUMN IF NOT EXISTS resolved_at VARCHAR(50);
ALTER TABLE cims_insurance_policies ADD COLUMN IF NOT EXISTS resolved_by VARCHAR(100);
ALTER TABLE cims_insurance_policies ADD COLUMN IF NOT EXISTS resolution_notes TEXT;
ALTER TABLE cims_insurance_policies ADD COLUMN IF NOT EXISTS next_notification_at VARCHAR(50);

CREATE INDEX IF NOT EXISTS idx_cims_insurance_policies_prev_id ON cims_insurance_policies (previous_policy_id);
CREATE INDEX IF NOT EXISTS idx_cims_insurance_policies_repl_id ON cims_insurance_policies (replaced_by_policy_id);
CREATE INDEX IF NOT EXISTS idx_cims_insurance_policies_renewal_case ON cims_insurance_policies (renewal_case_status);
