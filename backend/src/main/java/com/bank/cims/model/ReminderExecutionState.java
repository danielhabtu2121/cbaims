package com.bank.cims.model;

import jakarta.persistence.*;

@Entity
@Table(name = "cims_reminder_state")
public class ReminderExecutionState {
    @Id
    private String id;

    @Column(name = "policy_id", nullable = false, length = 100)
    private String policyId;

    @Column(name = "schedule_id", nullable = false, length = 100)
    private String scheduleId;

    @Column(name = "schedule_version", nullable = false)
    private int scheduleVersion = 1;

    @Column(name = "first_triggered_at", nullable = false, length = 50)
    private String firstTriggeredAt;

    @Column(name = "last_triggered_at", nullable = false, length = 50)
    private String lastTriggeredAt;

    @Column(name = "next_trigger_at", length = 50)
    private String nextTriggerAt;

    @Column(name = "trigger_count", nullable = false)
    private int triggerCount = 1;

    @Column(nullable = false)
    private boolean stopped = false;

    @Column(name = "stop_reason")
    private String stopReason;

    public ReminderExecutionState() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getPolicyId() { return policyId; }
    public void setPolicyId(String policyId) { this.policyId = policyId; }
    public String getScheduleId() { return scheduleId; }
    public void setScheduleId(String scheduleId) { this.scheduleId = scheduleId; }
    public int getScheduleVersion() { return scheduleVersion; }
    public void setScheduleVersion(int scheduleVersion) { this.scheduleVersion = scheduleVersion; }
    public String getFirstTriggeredAt() { return firstTriggeredAt; }
    public void setFirstTriggeredAt(String firstTriggeredAt) { this.firstTriggeredAt = firstTriggeredAt; }
    public String getLastTriggeredAt() { return lastTriggeredAt; }
    public void setLastTriggeredAt(String lastTriggeredAt) { this.lastTriggeredAt = lastTriggeredAt; }
    public String getNextTriggerAt() { return nextTriggerAt; }
    public void setNextTriggerAt(String nextTriggerAt) { this.nextTriggerAt = nextTriggerAt; }
    public int getTriggerCount() { return triggerCount; }
    public void setTriggerCount(int triggerCount) { this.triggerCount = triggerCount; }
    public boolean isStopped() { return stopped; }
    public void setStopped(boolean stopped) { this.stopped = stopped; }
    public String getStopReason() { return stopReason; }
    public void setStopReason(String stopReason) { this.stopReason = stopReason; }
}
