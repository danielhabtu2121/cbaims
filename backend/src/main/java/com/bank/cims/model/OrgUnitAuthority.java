package com.bank.cims.model;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "cims_org_unit_authorities")
public class OrgUnitAuthority {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "target_type", nullable = false, length = 20)
    private String targetType; // BRANCH, ORG_UNIT

    @Column(name = "target_id", nullable = false, length = 64)
    private String targetId;

    @Column(name = "authority_role", nullable = false, length = 40)
    private String authorityRole; // BRANCH_MANAGER, CORPORATE_CENTER_MANAGER, DISTRICT_DIRECTOR, SECTOR_DIRECTOR, CORPORATE_CENTER_DIRECTOR, IFB_CORPORATE_DIRECTOR, HO_AUTHORITY

    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    @Column(name = "is_primary", nullable = false)
    private boolean isPrimary = true;

    @Column(name = "effective_from")
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "assigned_by", length = 64)
    private String assignedBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getTargetType() { return targetType; }
    public void setTargetType(String targetType) { this.targetType = targetType; }

    public String getTargetId() { return targetId; }
    public void setTargetId(String targetId) { this.targetId = targetId; }

    public String getAuthorityRole() { return authorityRole; }
    public void setAuthorityRole(String authorityRole) { this.authorityRole = authorityRole; }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    public boolean isPrimary() { return isPrimary; }
    public void setPrimary(boolean primary) { isPrimary = primary; }

    public LocalDate getEffectiveFrom() { return effectiveFrom; }
    public void setEffectiveFrom(LocalDate effectiveFrom) { this.effectiveFrom = effectiveFrom; }

    public LocalDate getEffectiveTo() { return effectiveTo; }
    public void setEffectiveTo(LocalDate effectiveTo) { this.effectiveTo = effectiveTo; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }

    public String getAssignedBy() { return assignedBy; }
    public void setAssignedBy(String assignedBy) { this.assignedBy = assignedBy; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
