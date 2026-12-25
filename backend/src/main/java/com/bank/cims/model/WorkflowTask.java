package com.bank.cims.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "cims_workflow_tasks")
public class WorkflowTask {
    @Id
    private String id;
    
    @Column(name = "process_instance_id")
    private String processInstanceId;
    
    @Column(name = "entity_type", nullable = false)
    private String entityType;
    
    @Column(name = "entity_id", nullable = false)
    private String entityId;
    
    @Column(name = "action_type", nullable = false)
    private String actionType;
    
    @Column(name = "payload_diff_json", columnDefinition = "TEXT")
    private String payloadDiffJson;
    
    @Column(columnDefinition = "TEXT")
    private String remarks;
    
    @Column(name = "maker_id", nullable = false)
    private String makerId;
    
    @Column(name = "current_step", nullable = false)
    private String currentStep = "Checker Review";
    
    @Column(name = "candidate_role", nullable = false)
    private String candidateRole;
    
    @Column(name = "candidate_user_id")
    private String candidateUserId;
    
    @Column(nullable = false)
    private String status = "Pending";
    
    private String priority = "Medium";
    
    @Column(name = "submitted_at")
    private String submittedAt = LocalDateTime.now().toString();
    
    @Column(name = "completed_at")
    private String completedAt;
    
    @Column(name = "sla_due_at")
    private String slaDueAt;
    
    @Column(name = "is_escalated")
    private boolean isEscalated = false;

    @Column(name = "workflow_config_id")
    private String workflowConfigId;

    @Column(name = "workflow_kind")
    private String workflowKind = "NORMAL";

    @Column(name = "current_stage_order")
    private Integer currentStageOrder = 1;

    @Column(name = "total_stages")
    private Integer totalStages = 1;

    @Column(name = "current_stage_name")
    private String currentStageName;

    @Column(name = "origin_branch")
    private String originBranch;

    @Column(name = "origin_district")
    private String originDistrict;

    @Column(name = "origin_segment")
    private String originSegment;

    @Column(name = "assigned_approver_name")
    private String assignedApproverName;

    @Column(name = "parent_task_id")
    private String parentTaskId;

    @Column(name = "resume_stage_order")
    private Integer resumeStageOrder;

    @Column(name = "requires_esg_review")
    private boolean requiresEsgReview = false;

    @Column(name = "esg_review_status")
    private String esgReviewStatus;

    @Column(name = "esg_reviewed_by")
    private String esgReviewedBy;

    @Column(name = "esg_reviewed_at")
    private String esgReviewedAt;

    @Column(name = "esg_review_comments", columnDefinition = "TEXT")
    private String esgReviewComments;

    @Column(name = "preserved_checker_role")
    private String preservedCheckerRole;

    @Column(name = "preserved_checker_user_id")
    private String preservedCheckerUserId;

    @Column(name = "preserved_checker_name")
    private String preservedCheckerName;

    @Column(name = "preserved_stage_order")
    private Integer preservedStageOrder;

    @Column(name = "preserved_total_stages")
    private Integer preservedTotalStages;

    @Column(name = "preserved_stage_name")
    private String preservedStageName;

    @Transient
    private java.util.List<String> actorIds = new java.util.ArrayList<>();

    @Transient
    private java.util.List<ApprovalHistory> approvalHistory = new java.util.ArrayList<>();

    public WorkflowTask() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getProcessInstanceId() { return processInstanceId; }
    public void setProcessInstanceId(String processInstanceId) { this.processInstanceId = processInstanceId; }
    public String getEntityType() { return entityType; }
    public void setEntityType(String entityType) { this.entityType = entityType; }
    public String getEntityId() { return entityId; }
    public void setEntityId(String entityId) { this.entityId = entityId; }
    public String getActionType() { return actionType; }
    public void setActionType(String actionType) { this.actionType = actionType; }
    public String getPayloadDiffJson() { return payloadDiffJson; }
    public void setPayloadDiffJson(String payloadDiffJson) { this.payloadDiffJson = payloadDiffJson; }
    public String getRemarks() { return remarks; }
    public void setRemarks(String remarks) { this.remarks = remarks; }
    public String getMakerId() { return makerId; }
    public void setMakerId(String makerId) { this.makerId = makerId; }
    public String getCurrentStep() { return currentStep; }
    public void setCurrentStep(String currentStep) { this.currentStep = currentStep; }
    public String getCandidateRole() { return candidateRole; }
    public void setCandidateRole(String candidateRole) { this.candidateRole = candidateRole; }
    public String getCandidateUserId() { return candidateUserId; }
    public void setCandidateUserId(String candidateUserId) { this.candidateUserId = candidateUserId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getPriority() { return priority; }
    public void setPriority(String priority) { this.priority = priority; }
    public String getSubmittedAt() { return submittedAt; }
    public void setSubmittedAt(String submittedAt) { this.submittedAt = submittedAt; }
    public String getCompletedAt() { return completedAt; }
    public void setCompletedAt(String completedAt) { this.completedAt = completedAt; }
    public String getSlaDueAt() { return slaDueAt; }
    public void setSlaDueAt(String slaDueAt) { this.slaDueAt = slaDueAt; }
    public boolean isEscalated() { return isEscalated; }
    public void setEscalated(boolean isEscalated) { this.isEscalated = isEscalated; }
    public String getWorkflowConfigId() { return workflowConfigId; }
    public void setWorkflowConfigId(String workflowConfigId) { this.workflowConfigId = workflowConfigId; }
    public String getWorkflowKind() { return workflowKind; }
    public void setWorkflowKind(String workflowKind) { this.workflowKind = workflowKind; }
    public Integer getCurrentStageOrder() { return currentStageOrder != null ? currentStageOrder : 1; }
    public void setCurrentStageOrder(Integer currentStageOrder) { this.currentStageOrder = currentStageOrder; }
    public Integer getTotalStages() { return totalStages != null ? totalStages : 1; }
    public void setTotalStages(Integer totalStages) { this.totalStages = totalStages; }
    public String getCurrentStageName() { return currentStageName; }
    public void setCurrentStageName(String currentStageName) { this.currentStageName = currentStageName; }
    public String getOriginBranch() { return originBranch; }
    public void setOriginBranch(String originBranch) { this.originBranch = originBranch; }
    public String getOriginDistrict() { return originDistrict; }
    public void setOriginDistrict(String originDistrict) { this.originDistrict = originDistrict; }
    public String getOriginSegment() { return originSegment; }
    public void setOriginSegment(String originSegment) { this.originSegment = originSegment; }
    public String getAssignedApproverName() { return assignedApproverName; }
    public void setAssignedApproverName(String assignedApproverName) { this.assignedApproverName = assignedApproverName; }
    public String getParentTaskId() { return parentTaskId; }
    public void setParentTaskId(String parentTaskId) { this.parentTaskId = parentTaskId; }
    public Integer getResumeStageOrder() { return resumeStageOrder; }
    public void setResumeStageOrder(Integer resumeStageOrder) { this.resumeStageOrder = resumeStageOrder; }
    public boolean isRequiresEsgReview() { return requiresEsgReview; }
    public void setRequiresEsgReview(boolean requiresEsgReview) { this.requiresEsgReview = requiresEsgReview; }
    public String getEsgReviewStatus() { return esgReviewStatus; }
    public void setEsgReviewStatus(String esgReviewStatus) { this.esgReviewStatus = esgReviewStatus; }
    public String getEsgReviewedBy() { return esgReviewedBy; }
    public void setEsgReviewedBy(String esgReviewedBy) { this.esgReviewedBy = esgReviewedBy; }
    public String getEsgReviewedAt() { return esgReviewedAt; }
    public void setEsgReviewedAt(String esgReviewedAt) { this.esgReviewedAt = esgReviewedAt; }
    public String getEsgReviewComments() { return esgReviewComments; }
    public void setEsgReviewComments(String esgReviewComments) { this.esgReviewComments = esgReviewComments; }
    public String getPreservedCheckerRole() { return preservedCheckerRole; }
    public void setPreservedCheckerRole(String preservedCheckerRole) { this.preservedCheckerRole = preservedCheckerRole; }
    public String getPreservedCheckerUserId() { return preservedCheckerUserId; }
    public void setPreservedCheckerUserId(String preservedCheckerUserId) { this.preservedCheckerUserId = preservedCheckerUserId; }
    public String getPreservedCheckerName() { return preservedCheckerName; }
    public void setPreservedCheckerName(String preservedCheckerName) { this.preservedCheckerName = preservedCheckerName; }
    public Integer getPreservedStageOrder() { return preservedStageOrder; }
    public void setPreservedStageOrder(Integer preservedStageOrder) { this.preservedStageOrder = preservedStageOrder; }
    public Integer getPreservedTotalStages() { return preservedTotalStages; }
    public void setPreservedTotalStages(Integer preservedTotalStages) { this.preservedTotalStages = preservedTotalStages; }
    public String getPreservedStageName() { return preservedStageName; }
    public void setPreservedStageName(String preservedStageName) { this.preservedStageName = preservedStageName; }
    public java.util.List<String> getActorIds() { return actorIds; }
    public void setActorIds(java.util.List<String> actorIds) { this.actorIds = actorIds; }
    public java.util.List<ApprovalHistory> getApprovalHistory() { return approvalHistory; }
    public void setApprovalHistory(java.util.List<ApprovalHistory> approvalHistory) { this.approvalHistory = approvalHistory; }
}
