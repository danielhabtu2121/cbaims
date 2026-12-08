package com.bank.cims.model;

import jakarta.persistence.*;

@Entity
@Table(name = "cims_reminder_schedules")
public class ReminderSchedule {
    @Id
    private String id;

    @Column(name = "name")
    private String name;

    @Column(name = "days_before_expiry", nullable = false)
    private int daysBeforeExpiry;

    @Column(name = "audience")
    private String audience = "Staff";

    @Column(name = "trigger_basis")
    private String triggerBasis = "Before Expiry";

    @Column(name = "offset_days")
    private int offsetDays = 30;

    @Column(name = "day_type")
    private String dayType = "Working Day";

    @Column(name = "recurrence")
    private String recurrence = "One-time";

    @Column(name = "recurrence_interval")
    private int recurrenceInterval = 1;

    @Column(name = "recurrence_unit")
    private String recurrenceUnit = "DAYS";

    @Column(name = "continue_until")
    private String continueUntil = "Renewed";

    @Column(name = "channels_json")
    private String channelsJson = "[\"SMS\",\"Email\"]";

    @Column(name = "recipient_roles_json")
    private String recipientRolesJson = "[\"CRO\",\"BRO\",\"SRM\",\"BRM\"]";

    @Column(name = "offset_unit", length = 20)
    private String offsetUnit = "DAYS";

    @Column(name = "schedule_version")
    private int scheduleVersion = 1;

    @Column(name = "timezone", length = 64)
    private String timezone = "Africa/Addis_Ababa";

    @Column(name = "expiry_reference_time", length = 16)
    private String expiryReferenceTime = "17:00";

    @Column(name = "escalation_stage", length = 64)
    private String escalationStage;

    private boolean active = true;

    public ReminderSchedule() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getName() {
        if (name != null && !name.isBlank()) return name;
        return (triggerBasis != null ? triggerBasis : "Expiry") + " " + offsetDays + " " + (dayType != null ? dayType : "Day(s)");
    }
    public void setName(String name) { this.name = name; }
    public int getDaysBeforeExpiry() { return daysBeforeExpiry; }
    public void setDaysBeforeExpiry(int daysBeforeExpiry) { 
        this.daysBeforeExpiry = daysBeforeExpiry; 
        this.offsetDays = daysBeforeExpiry;
    }
    public String getAudience() { return audience; }
    public void setAudience(String audience) { this.audience = audience; }
    public String getTriggerBasis() { return triggerBasis; }
    public void setTriggerBasis(String triggerBasis) { this.triggerBasis = triggerBasis; }
    public int getOffsetDays() { return offsetDays; }
    public void setOffsetDays(int offsetDays) { 
        this.offsetDays = offsetDays; 
        this.daysBeforeExpiry = offsetDays;
    }
    public String getDayType() { return dayType; }
    public void setDayType(String dayType) { this.dayType = dayType; }
    public String getRecurrence() { return recurrence; }
    public void setRecurrence(String recurrence) { this.recurrence = recurrence; }
    public int getRecurrenceInterval() { return recurrenceInterval > 0 ? recurrenceInterval : 1; }
    public void setRecurrenceInterval(int recurrenceInterval) { this.recurrenceInterval = Math.max(1, recurrenceInterval); }
    public String getRecurrenceUnit() { return recurrenceUnit != null ? recurrenceUnit : "DAYS"; }
    public void setRecurrenceUnit(String recurrenceUnit) { this.recurrenceUnit = recurrenceUnit; }
    public String getContinueUntil() { return continueUntil; }
    public void setContinueUntil(String continueUntil) { this.continueUntil = continueUntil; }
    public String getChannelsJson() { return channelsJson; }
    public void setChannelsJson(String channelsJson) { this.channelsJson = channelsJson; }
    public String getRecipientRolesJson() { return recipientRolesJson; }
    public void setRecipientRolesJson(String recipientRolesJson) { this.recipientRolesJson = recipientRolesJson; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }

    public String getOffsetUnit() { return offsetUnit != null && !offsetUnit.isBlank() ? offsetUnit : "DAYS"; }
    public void setOffsetUnit(String offsetUnit) { this.offsetUnit = (offsetUnit == null || offsetUnit.isBlank()) ? "DAYS" : offsetUnit.toUpperCase(java.util.Locale.ROOT); }
    public int getScheduleVersion() { return scheduleVersion > 0 ? scheduleVersion : 1; }
    public void setScheduleVersion(int scheduleVersion) { this.scheduleVersion = Math.max(1, scheduleVersion); }
    public String getTimezone() { return timezone != null && !timezone.isBlank() ? timezone : "Africa/Addis_Ababa"; }
    public void setTimezone(String timezone) { this.timezone = (timezone == null || timezone.isBlank()) ? "Africa/Addis_Ababa" : timezone; }
    public String getExpiryReferenceTime() { return expiryReferenceTime != null && !expiryReferenceTime.isBlank() ? expiryReferenceTime : "17:00"; }
    public void setExpiryReferenceTime(String expiryReferenceTime) { this.expiryReferenceTime = (expiryReferenceTime == null || expiryReferenceTime.isBlank()) ? "17:00" : expiryReferenceTime; }
    public String getEscalationStage() { return escalationStage; }
    public void setEscalationStage(String escalationStage) { this.escalationStage = escalationStage; }
    public int getOffsetCount() { return offsetDays > 0 ? offsetDays : daysBeforeExpiry; }
    public void setOffsetCount(int offsetCount) {
        this.offsetDays = offsetCount;
        this.daysBeforeExpiry = offsetCount;
    }
}
