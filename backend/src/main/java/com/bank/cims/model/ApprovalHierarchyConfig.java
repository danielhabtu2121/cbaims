package com.bank.cims.model;

import jakarta.persistence.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Entity
@Table(name = "cims_approval_hierarchy_configs")
public class ApprovalHierarchyConfig {
    @Id
    private String id;

    @Column(name = "workflow_name")
    private String workflowName;

    @Column(name = "workflow_kind")
    private String workflowKind = "NORMAL"; // NORMAL or EXCEPTION
    
    @Column(name = "transaction_type", nullable = false)
    private String transactionType;

    @Column(name = "request_type_scope")
    private String requestTypeScope;

    @Column(name = "segment_scope")
    private String segmentScope;
    
    @Column(name = "hierarchy_level")
    private String hierarchyLevel = "Branch";

    @Column(name = "branch_code")
    private String branchCode;

    @Column(name = "district_name")
    private String districtName;

    @Column(name = "ho_department")
    private String hoDepartment;

    @Column(name = "exception_type")
    private String exceptionType;

    @Column(name = "maker_role")
    private String makerRole = "RO";

    @Column(name = "approval_levels")
    private int approvalLevels = 1;
    
    @Column(name = "level1_role", nullable = false)
    private String level1Role;
    
    @Column(name = "level2_role")
    private String level2Role;
    
    @Column(name = "bulk_approve_allowed")
    private boolean bulkApproveAllowed = false;
    
    @Column(name = "sla_hours")
    private int slaHours = 24;
    
    private boolean active = true;

    @OneToMany(mappedBy = "config", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @OrderBy("stageOrder ASC")
    private List<ApprovalWorkflowStage> stages = new ArrayList<>();

    public ApprovalHierarchyConfig() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getWorkflowName() { return workflowName; }
    public void setWorkflowName(String workflowName) { this.workflowName = workflowName; }
    public String getWorkflowKind() { return workflowKind; }
    public void setWorkflowKind(String workflowKind) { this.workflowKind = workflowKind; }
    public String getTransactionType() { return transactionType; }
    public void setTransactionType(String transactionType) { this.transactionType = transactionType; }
    public String getRequestTypeScope() { return requestTypeScope; }
    public void setRequestTypeScope(String requestTypeScope) { this.requestTypeScope = requestTypeScope; }
    public String getSegmentScope() { return segmentScope; }
    public void setSegmentScope(String segmentScope) { this.segmentScope = segmentScope; }
    public String getHierarchyLevel() { return hierarchyLevel; }
    public void setHierarchyLevel(String hierarchyLevel) { this.hierarchyLevel = hierarchyLevel; }
    public String getBranchCode() { return branchCode; }
    public void setBranchCode(String branchCode) { this.branchCode = branchCode; }
    public String getDistrictName() { return districtName; }
    public void setDistrictName(String districtName) { this.districtName = districtName; }
    public String getHoDepartment() { return hoDepartment; }
    public void setHoDepartment(String hoDepartment) { this.hoDepartment = hoDepartment; }
    public String getExceptionType() { return exceptionType; }
    public void setExceptionType(String exceptionType) { this.exceptionType = exceptionType; }
    public String getMakerRole() { return makerRole; }
    public void setMakerRole(String makerRole) { this.makerRole = makerRole; }
    public int getApprovalLevels() { return approvalLevels; }
    public void setApprovalLevels(int approvalLevels) { this.approvalLevels = approvalLevels; }
    public String getLevel1Role() { return level1Role; }
    public void setLevel1Role(String level1Role) { this.level1Role = level1Role; }
    public String getLevel2Role() { return level2Role; }
    public void setLevel2Role(String level2Role) { this.level2Role = level2Role; }
    public boolean isBulkApproveAllowed() { return bulkApproveAllowed; }
    public void setBulkApproveAllowed(boolean bulkApproveAllowed) { this.bulkApproveAllowed = bulkApproveAllowed; }
    public int getSlaHours() { return slaHours; }
    public void setSlaHours(int slaHours) { this.slaHours = slaHours; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }

    public List<ApprovalWorkflowStage> getStages() { return stages; }
    public void setStages(List<ApprovalWorkflowStage> stages) {
        this.stages = stages != null ? stages : new ArrayList<>();
    }

    /**
     * Returns active stages in configured ascending order; falls back to legacy
     * level1Role/level2Role only when no explicit stage rows are attached.
     */
    @Transient
    public List<ApprovalWorkflowStage> resolveOrderedActiveStages() {
        if (stages != null && !stages.isEmpty()) {
            List<ApprovalWorkflowStage> ordered = stages.stream()
                    .filter(ApprovalWorkflowStage::isActive)
                    .sorted(Comparator.comparingInt(ApprovalWorkflowStage::getStageOrder))
                    .toList();
            if (!ordered.isEmpty()) {
                return ordered;
            }
        }
        List<ApprovalWorkflowStage> fallback = new ArrayList<>();
        if (level1Role != null && !level1Role.isBlank()) {
            fallback.add(new ApprovalWorkflowStage(
                    id + "-fallback-1", id, 1, "Stage 1 (" + level1Role.trim() + ")",
                    level1Role.trim(), inferOrgLevel(level1Role.trim()), true));
        }
        if (approvalLevels >= 2 && level2Role != null && !level2Role.isBlank()) {
            fallback.add(new ApprovalWorkflowStage(
                    id + "-fallback-2", id, 2, "Stage 2 (" + level2Role.trim() + ")",
                    level2Role.trim(), inferOrgLevel(level2Role.trim()), true));
        }
        return fallback;
    }

    private static String inferOrgLevel(String role) {
        String r = role.toUpperCase();
        if ("DISTDIR".equals(r) || "SRMGMT".equals(r)) return "DISTRICT";
        if ("EXEC".equals(r) || "HODEPT".equals(r) || "RISK".equals(r) || "COMPLIANCE".equals(r)) return "HEAD_OFFICE";
        return "BRANCH";
    }
}
