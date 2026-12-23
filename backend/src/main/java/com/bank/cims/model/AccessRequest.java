package com.bank.cims.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "cims_access_requests")
public class AccessRequest {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "request_number", nullable = false, unique = true, length = 40)
    private String requestNumber;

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

    @Column(name = "requested_role", nullable = false, length = 64)
    private String requestedRole;

    @Column(name = "requested_branch", length = 160)
    private String requestedBranch;

    @Column(name = "requested_branch_id", length = 64)
    private String requestedBranchId;

    @Column(name = "requested_district", length = 160)
    private String requestedDistrict;

    @Column(name = "requested_district_id", length = 64)
    private String requestedDistrictId;

    @Column(name = "requested_processing_center", length = 64)
    private String requestedProcessingCenter;

    @Column(name = "requested_segment", nullable = false, length = 100)
    private String requestedSegment;

    @Column(name = "requested_segment_ids", columnDefinition = "TEXT")
    private String requestedSegmentIds;

    @Column(name = "requested_banking_type", nullable = false, length = 30)
    private String requestedBankingType = "ALL";

    @Column(nullable = false, columnDefinition = "TEXT")
    private String justification;

    @Column(name = "ad_department_snapshot", length = 255)
    private String adDepartmentSnapshot;

    @Column(name = "ad_title_snapshot", length = 255)
    private String adTitleSnapshot;

    @Column(nullable = false, length = 32)
    private String status = "PENDING_APPROVAL"; // PENDING_APPROVAL, RETURNED, APPROVED, REJECTED, CANCELLED

    @Column(name = "approval_tier", nullable = false, length = 40)
    private String approvalTier;

    @Column(name = "required_approver_role", nullable = false, length = 64)
    private String requiredApproverRole;

    @Column(name = "target_authority_unit_type", length = 20)
    private String targetAuthorityUnitType;

    @Column(name = "target_authority_unit_id", length = 64)
    private String targetAuthorityUnitId;

    @Column(name = "assigned_approver_user_id", length = 64)
    private String assignedApproverUserId;

    @Column(name = "assigned_approver_name", length = 255)
    private String assignedApproverName;

    @Column(name = "routing_warning", columnDefinition = "TEXT")
    private String routingWarning;

    @Column(name = "approved_role", length = 64)
    private String approvedRole;

    @Column(name = "approved_branch", length = 160)
    private String approvedBranch;

    @Column(name = "approved_branch_id", length = 64)
    private String approvedBranchId;

    @Column(name = "approved_district", length = 160)
    private String approvedDistrict;

    @Column(name = "approved_district_id", length = 64)
    private String approvedDistrictId;

    @Column(name = "approved_processing_center", length = 64)
    private String approvedProcessingCenter;

    @Column(name = "approved_segment", length = 100)
    private String approvedSegment;

    @Column(name = "approved_segment_ids", columnDefinition = "TEXT")
    private String approvedSegmentIds;

    @Column(name = "approved_banking_type", length = 30)
    private String approvedBankingType;

    @Column(name = "decision_by", length = 64)
    private String decisionBy;

    @Column(name = "decision_role", length = 64)
    private String decisionRole;

    @Column(name = "decision_at")
    private LocalDateTime decisionAt;

    @Column(name = "decision_comments", columnDefinition = "TEXT")
    private String decisionComments;

    @Column(name = "provisioned_user_id", length = 64)
    private String provisionedUserId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getRequestNumber() { return requestNumber; }
    public void setRequestNumber(String requestNumber) { this.requestNumber = requestNumber; }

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

    public String getRequestedRole() { return requestedRole; }
    public void setRequestedRole(String requestedRole) { this.requestedRole = requestedRole; }

    public String getRequestedBranch() { return requestedBranch; }
    public void setRequestedBranch(String requestedBranch) { this.requestedBranch = requestedBranch; }

    public String getRequestedBranchId() { return requestedBranchId; }
    public void setRequestedBranchId(String requestedBranchId) { this.requestedBranchId = requestedBranchId; }

    public String getRequestedDistrict() { return requestedDistrict; }
    public void setRequestedDistrict(String requestedDistrict) { this.requestedDistrict = requestedDistrict; }

    public String getRequestedDistrictId() { return requestedDistrictId; }
    public void setRequestedDistrictId(String requestedDistrictId) { this.requestedDistrictId = requestedDistrictId; }

    public String getRequestedProcessingCenter() { return requestedProcessingCenter; }
    public void setRequestedProcessingCenter(String requestedProcessingCenter) { this.requestedProcessingCenter = requestedProcessingCenter; }

    public String getRequestedSegment() { return requestedSegment; }
    public void setRequestedSegment(String requestedSegment) { this.requestedSegment = requestedSegment; }

    public String getRequestedSegmentIds() { return requestedSegmentIds; }
    public void setRequestedSegmentIds(String requestedSegmentIds) { this.requestedSegmentIds = requestedSegmentIds; }

    public String getRequestedBankingType() { return requestedBankingType; }
    public void setRequestedBankingType(String requestedBankingType) { this.requestedBankingType = requestedBankingType; }

    public String getJustification() { return justification; }
    public void setJustification(String justification) { this.justification = justification; }

    public String getAdDepartmentSnapshot() { return adDepartmentSnapshot; }
    public void setAdDepartmentSnapshot(String adDepartmentSnapshot) { this.adDepartmentSnapshot = adDepartmentSnapshot; }

    public String getAdTitleSnapshot() { return adTitleSnapshot; }
    public void setAdTitleSnapshot(String adTitleSnapshot) { this.adTitleSnapshot = adTitleSnapshot; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getApprovalTier() { return approvalTier; }
    public void setApprovalTier(String approvalTier) { this.approvalTier = approvalTier; }

    public String getRequiredApproverRole() { return requiredApproverRole; }
    public void setRequiredApproverRole(String requiredApproverRole) { this.requiredApproverRole = requiredApproverRole; }

    public String getTargetAuthorityUnitType() { return targetAuthorityUnitType; }
    public void setTargetAuthorityUnitType(String targetAuthorityUnitType) { this.targetAuthorityUnitType = targetAuthorityUnitType; }

    public String getTargetAuthorityUnitId() { return targetAuthorityUnitId; }
    public void setTargetAuthorityUnitId(String targetAuthorityUnitId) { this.targetAuthorityUnitId = targetAuthorityUnitId; }

    public String getAssignedApproverUserId() { return assignedApproverUserId; }
    public void setAssignedApproverUserId(String assignedApproverUserId) { this.assignedApproverUserId = assignedApproverUserId; }

    public String getAssignedApproverName() { return assignedApproverName; }
    public void setAssignedApproverName(String assignedApproverName) { this.assignedApproverName = assignedApproverName; }

    public String getRoutingWarning() { return routingWarning; }
    public void setRoutingWarning(String routingWarning) { this.routingWarning = routingWarning; }

    public String getApprovedRole() { return approvedRole; }
    public void setApprovedRole(String approvedRole) { this.approvedRole = approvedRole; }

    public String getApprovedBranch() { return approvedBranch; }
    public void setApprovedBranch(String approvedBranch) { this.approvedBranch = approvedBranch; }

    public String getApprovedBranchId() { return approvedBranchId; }
    public void setApprovedBranchId(String approvedBranchId) { this.approvedBranchId = approvedBranchId; }

    public String getApprovedDistrict() { return approvedDistrict; }
    public void setApprovedDistrict(String approvedDistrict) { this.approvedDistrict = approvedDistrict; }

    public String getApprovedDistrictId() { return approvedDistrictId; }
    public void setApprovedDistrictId(String approvedDistrictId) { this.approvedDistrictId = approvedDistrictId; }

    public String getApprovedProcessingCenter() { return approvedProcessingCenter; }
    public void setApprovedProcessingCenter(String approvedProcessingCenter) { this.approvedProcessingCenter = approvedProcessingCenter; }

    public String getApprovedSegment() { return approvedSegment; }
    public void setApprovedSegment(String approvedSegment) { this.approvedSegment = approvedSegment; }

    public String getApprovedSegmentIds() { return approvedSegmentIds; }
    public void setApprovedSegmentIds(String approvedSegmentIds) { this.approvedSegmentIds = approvedSegmentIds; }

    public String getApprovedBankingType() { return approvedBankingType; }
    public void setApprovedBankingType(String approvedBankingType) { this.approvedBankingType = approvedBankingType; }

    public String getDecisionBy() { return decisionBy; }
    public void setDecisionBy(String decisionBy) { this.decisionBy = decisionBy; }

    public String getDecisionRole() { return decisionRole; }
    public void setDecisionRole(String decisionRole) { this.decisionRole = decisionRole; }

    public LocalDateTime getDecisionAt() { return decisionAt; }
    public void setDecisionAt(LocalDateTime decisionAt) { this.decisionAt = decisionAt; }

    public String getDecisionComments() { return decisionComments; }
    public void setDecisionComments(String decisionComments) { this.decisionComments = decisionComments; }

    public String getProvisionedUserId() { return provisionedUserId; }
    public void setProvisionedUserId(String provisionedUserId) { this.provisionedUserId = provisionedUserId; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
