package com.bank.cims.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "cims_onboarding_sessions")
public class OnboardingSession {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "ad_object_guid", nullable = false, length = 64)
    private String adObjectGuid;

    @Column(name = "employee_id", length = 64)
    private String employeeId;

    @Column(name = "ad_username", nullable = false, length = 128)
    private String adUsername;

    @Column(name = "full_name", nullable = false, length = 255)
    private String fullName;

    @Column(length = 255)
    private String email;

    @Column(length = 50)
    private String phone;

    @Column(name = "ad_raw_department", length = 255)
    private String adRawDepartment;

    @Column(name = "ad_raw_title", length = 255)
    private String adRawTitle;

    @Column(name = "client_ip", length = 64)
    private String clientIp;

    @Column(name = "user_agent", length = 255)
    private String userAgent;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(nullable = false)
    private boolean revoked = false;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getAdObjectGuid() { return adObjectGuid; }
    public void setAdObjectGuid(String adObjectGuid) { this.adObjectGuid = adObjectGuid; }

    public String getEmployeeId() { return employeeId; }
    public void setEmployeeId(String employeeId) { this.employeeId = employeeId; }

    public String getAdUsername() { return adUsername; }
    public void setAdUsername(String adUsername) { this.adUsername = adUsername; }

    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }

    public String getAdRawDepartment() { return adRawDepartment; }
    public void setAdRawDepartment(String adRawDepartment) { this.adRawDepartment = adRawDepartment; }

    public String getAdRawTitle() { return adRawTitle; }
    public void setAdRawTitle(String adRawTitle) { this.adRawTitle = adRawTitle; }

    public String getClientIp() { return clientIp; }
    public void setClientIp(String clientIp) { this.clientIp = clientIp; }

    public String getUserAgent() { return userAgent; }
    public void setUserAgent(String userAgent) { this.userAgent = userAgent; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }

    public boolean isRevoked() { return revoked; }
    public void setRevoked(boolean revoked) { this.revoked = revoked; }
}
