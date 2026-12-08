package com.bank.cims.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "cims_scheduler_locks")
public class SchedulerLock {
    @Id
    @Column(name = "lock_name", length = 100)
    private String lockName;

    @Column(name = "locked_until")
    private LocalDateTime lockedUntil;

    @Column(name = "locked_by", length = 120)
    private String lockedBy;

    @Column(name = "acquired_at")
    private LocalDateTime acquiredAt;

    public SchedulerLock() {}

    public SchedulerLock(String lockName, LocalDateTime lockedUntil, String lockedBy, LocalDateTime acquiredAt) {
        this.lockName = lockName;
        this.lockedUntil = lockedUntil;
        this.lockedBy = lockedBy;
        this.acquiredAt = acquiredAt;
    }

    public String getLockName() { return lockName; }
    public void setLockName(String lockName) { this.lockName = lockName; }
    public LocalDateTime getLockedUntil() { return lockedUntil; }
    public void setLockedUntil(LocalDateTime lockedUntil) { this.lockedUntil = lockedUntil; }
    public String getLockedBy() { return lockedBy; }
    public void setLockedBy(String lockedBy) { this.lockedBy = lockedBy; }
    public LocalDateTime getAcquiredAt() { return acquiredAt; }
    public void setAcquiredAt(LocalDateTime acquiredAt) { this.acquiredAt = acquiredAt; }
}
