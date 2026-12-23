package com.bank.cims.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "cims_access_request_history")
public class AccessRequestHistory {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "access_request_id", nullable = false, length = 64)
    private String accessRequestId;

    @Column(name = "actor_id", nullable = false, length = 64)
    private String actorId;

    @Column(name = "actor_role", length = 64)
    private String actorRole;

    @Column(nullable = false, length = 40)
    private String action; // SUBMITTED, RESUBMITTED, APPROVED, REJECTED, RETURNED, CANCELLED, REASSIGNED

    @Column(columnDefinition = "TEXT")
    private String comments;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getAccessRequestId() { return accessRequestId; }
    public void setAccessRequestId(String accessRequestId) { this.accessRequestId = accessRequestId; }

    public String getActorId() { return actorId; }
    public void setActorId(String actorId) { this.actorId = actorId; }

    public String getActorRole() { return actorRole; }
    public void setActorRole(String actorRole) { this.actorRole = actorRole; }

    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }

    public String getComments() { return comments; }
    public void setComments(String comments) { this.comments = comments; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
