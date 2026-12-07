package com.bank.cims.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;

@Entity
@Table(name = "cims_approval_workflow_stages")
public class ApprovalWorkflowStage {

    @Id
    private String id;

    @Column(name = "workflow_config_id", nullable = false)
    private String workflowConfigId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "workflow_config_id", insertable = false, updatable = false)
    @JsonIgnore
    private ApprovalHierarchyConfig config;

    @Column(name = "stage_order", nullable = false)
    private int stageOrder = 1;

    @Column(name = "stage_name", nullable = false)
    private String stageName;

    @Column(name = "approver_role", nullable = false)
    private String approverRole;

    @Column(name = "org_level", nullable = false)
    private String orgLevel = "BRANCH"; // BRANCH, DISTRICT, HEAD_OFFICE

    @Column(nullable = false)
    private boolean active = true;

    public ApprovalWorkflowStage() {}

    public ApprovalWorkflowStage(String id, String workflowConfigId, int stageOrder, String stageName, String approverRole, String orgLevel, boolean active) {
        this.id = id;
        this.workflowConfigId = workflowConfigId;
        this.stageOrder = stageOrder;
        this.stageName = stageName;
        this.approverRole = approverRole;
        this.orgLevel = orgLevel;
        this.active = active;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getWorkflowConfigId() { return workflowConfigId; }
    public void setWorkflowConfigId(String workflowConfigId) { this.workflowConfigId = workflowConfigId; }

    public int getStageOrder() { return stageOrder; }
    public void setStageOrder(int stageOrder) { this.stageOrder = stageOrder; }

    public String getStageName() { return stageName; }
    public void setStageName(String stageName) { this.stageName = stageName; }

    public String getApproverRole() { return approverRole; }
    public void setApproverRole(String approverRole) { this.approverRole = approverRole; }

    public String getOrgLevel() { return orgLevel; }
    public void setOrgLevel(String orgLevel) { this.orgLevel = orgLevel; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
