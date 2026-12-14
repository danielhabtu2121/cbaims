package com.bank.cims.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "cims_user_sessions")
public class UserSession {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    @Column(nullable = false, length = 64)
    private String username;

    @Column(nullable = false, length = 64)
    private String role;

    @Column(name = "client_ip", length = 64)
    private String clientIp;

    @Column(name = "user_agent", length = 255)
    private String userAgent;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "last_activity_at", nullable = false)
    private LocalDateTime lastActivityAt = LocalDateTime.now();

    @Column(name = "idle_timeout_minutes", nullable = false)
    private Integer idleTimeoutMinutes = 15;

    @Column(name = "idle_timeout_seconds")
    private Integer idleTimeoutSeconds = 900;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(nullable = false)
    private boolean revoked = false;

    @Column(name = "revocation_reason", length = 255)
    private String revocationReason;

    @Column(name = "logged_out_at")
    private LocalDateTime loggedOutAt;

    public UserSession() {}

    public UserSession(String id, String userId, String username, String role, String clientIp, String userAgent, int idleTimeoutMinutes) {
        this(id, userId, username, role, clientIp, userAgent, idleTimeoutMinutes, idleTimeoutMinutes * 60);
    }

    public UserSession(String id, String userId, String username, String role, String clientIp, String userAgent, int idleTimeoutMinutes, int idleTimeoutSeconds) {
        this.id = id;
        this.userId = userId;
        this.username = username;
        this.role = role;
        this.clientIp = clientIp;
        this.userAgent = userAgent;
        this.idleTimeoutMinutes = idleTimeoutMinutes;
        this.idleTimeoutSeconds = Math.max(15, idleTimeoutSeconds);
        this.createdAt = LocalDateTime.now();
        this.lastActivityAt = this.createdAt;
        this.expiresAt = this.createdAt.plusSeconds(this.idleTimeoutSeconds);
        this.revoked = false;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }

    public String getClientIp() { return clientIp; }
    public void setClientIp(String clientIp) { this.clientIp = clientIp; }

    public String getUserAgent() { return userAgent; }
    public void setUserAgent(String userAgent) { this.userAgent = userAgent; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getLastActivityAt() { return lastActivityAt; }
    public void setLastActivityAt(LocalDateTime lastActivityAt) { this.lastActivityAt = lastActivityAt; }

    public Integer getIdleTimeoutMinutes() { return idleTimeoutMinutes; }
    public void setIdleTimeoutMinutes(Integer idleTimeoutMinutes) { this.idleTimeoutMinutes = idleTimeoutMinutes; }

    public Integer getIdleTimeoutSeconds() { return idleTimeoutSeconds; }
    public void setIdleTimeoutSeconds(Integer idleTimeoutSeconds) { this.idleTimeoutSeconds = idleTimeoutSeconds; }

    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }

    public boolean isRevoked() { return revoked; }
    public void setRevoked(boolean revoked) { this.revoked = revoked; }

    public String getRevocationReason() { return revocationReason; }
    public void setRevocationReason(String revocationReason) { this.revocationReason = revocationReason; }

    public LocalDateTime getLoggedOutAt() { return loggedOutAt; }
    public void setLoggedOutAt(LocalDateTime loggedOutAt) { this.loggedOutAt = loggedOutAt; }

    public boolean isExpired() {
        return LocalDateTime.now().isAfter(expiresAt);
    }
}

