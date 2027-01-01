package com.bank.cims.service;

import com.bank.cims.dto.WorkflowActionResultDto;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.cbs.CbsGateway;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class WorkflowExecutionService {

    @Autowired private WorkflowTaskRepository workflowTaskRepository;
    @Autowired private ApprovalHistoryRepository approvalHistoryRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired
    @org.springframework.context.annotation.Lazy
    private WorkflowAuthorizationService workflowAuthService;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private InsurancePolicyRepository insurancePolicyRepository;
    @Autowired private LoanCollateralLinkRepository loanCollateralLinkRepository;
    @Autowired private OwnershipDocumentRepository ownershipDocumentRepository;
    @Autowired private CimsExceptionRepository cimsExceptionRepository;
    @Autowired private CollateralReleaseRequestRepository collateralReleaseRequestRepository;
    @Autowired private InsuranceExceptionRepository insuranceExceptionRepository;
    @Autowired private CbsGateway cbsGateway;
    @Autowired private ExposureCalculationService exposureCalculationService;
    @Autowired private ValidationService validationService;
    @Autowired private RoleHierarchyService roleHierarchyService;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private LoanAccountRepository loanAccountRepository;
    @Autowired private PolicyEndorsementRepository policyEndorsementRepository;
    @Autowired private ApprovalHierarchyConfigRepository approvalHierarchyConfigRepository;
    @Autowired private BusinessCalendarService businessCalendarService;
    @Autowired private PolicyHistoryRepository policyHistoryRepository;

    @Autowired(required = false) private BranchRepository branchRepository;
    @Autowired(required = false) private OrganizationalUnitRepository organizationalUnitRepository;
    @Autowired(required = false) private UserRepository userRepository;
    @Autowired(required = false) private UserOrgAssignmentRepository userOrgAssignmentRepository;
    @Autowired(required = false) private PolicyCollateralLinkRepository policyCollateralLinkRepository;
    @Autowired(required = false) @org.springframework.context.annotation.Lazy private PolicyCollateralAllocationService policyCollateralAllocationService;

    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private FirstDegreeSecondDegreeService firstDegreeSecondDegreeService;

    @Autowired
    @org.springframework.context.annotation.Lazy
    private NotificationService notificationService;

    @Autowired
    @org.springframework.context.annotation.Lazy
    private EarlyCollateralReleaseService earlyCollateralReleaseService;

    @Autowired
    @org.springframework.context.annotation.Lazy
    private InsuranceAdequacyService insuranceAdequacyService;

    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private ConfigurationService configurationService;

    @Autowired
    @org.springframework.context.annotation.Lazy
    private CimsService cimsService;

    @Autowired(required = false)
    private AuthorizationScopeService authorizationScopeService;

    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private DashboardService dashboardService;

    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private CbsCollateralProvenanceLogRepository provenanceLogRepository;

    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private CollateralDataQualityService collateralDataQualityService;

    private void invalidateDashboardCache() {
        if (dashboardService != null) {
            dashboardService.invalidateCache();
        }
    }

    private static class OriginContext {
        String branch;
        String district;
        String segment;
    }

    private static class ApproverResolution {
        String userId;
        String displayName;
        String warning;
    }

    @Transactional
    public WorkflowActionResultDto submitToWorkflow(String entityType, String entityId, String actionType,
                                                    String makerId, String remarks, String payloadJson) {
        return submitToWorkflow(entityType, entityId, actionType, makerId, remarks, payloadJson, null);
    }

    @Transactional
    public WorkflowActionResultDto submitToWorkflow(String entityType, String entityId, String actionType, String makerId,
                                                    String remarks, String payloadJson, String explicitCandidateRole) {
        String now = LocalDateTime.now().toString();
        User currentActor = authorizationScopeService != null ? authorizationScopeService.currentUser() : null;
        final String effectiveMakerId = resolveEffectiveMakerId(currentActor, makerId);
        if (effectiveMakerId == null || effectiveMakerId.isBlank()) {
            throw new org.springframework.security.access.AccessDeniedException("An authenticated maker is required to submit a workflow task.");
        }

        // Route Exception entities cleanly through the dynamic exception workflow engine
        if ("CimsException".equalsIgnoreCase(entityType) || "Exception".equalsIgnoreCase(entityType)
                || "Exception Request".equalsIgnoreCase(entityType)) {
            CimsException exc = cimsExceptionRepository.findById(entityId).orElse(null);
            if (exc != null) {
                return submitExceptionToWorkflow(exc, exc.getEntityType(), exc.getEntityId(),
                        effectiveMakerId, remarks, payloadJson, actionType);
            }
        }

        OriginContext origin = resolveOriginContext(entityType, entityId, effectiveMakerId);

        ApprovalHierarchyConfig cfg = roleHierarchyService.findNormalWorkflowConfig(
                actionType, entityType, origin.segment, origin.branch, origin.district);
        if (cfg == null) {
            throw new IllegalStateException("No active Normal approval workflow is configured in Administration -> Approval Workflows.");
        }
        List<ApprovalWorkflowStage> stages = roleHierarchyService.resolveOrderedStages(cfg);
        if (stages.isEmpty()) {
            throw new IllegalStateException("Configured workflow '" + (cfg.getWorkflowName() != null ? cfg.getWorkflowName() : cfg.getTransactionType())
                    + "' has no active approval stages.");
        }

        ApprovalWorkflowStage stage1 = stages.get(0);
        String candidateRole = (explicitCandidateRole != null && !explicitCandidateRole.isBlank())
                ? RoleHierarchyService.canonicalizeRoleList(explicitCandidateRole)
                : stage1.getApproverRole();
        String orgLevel = stage1.getOrgLevel() != null && !stage1.getOrgLevel().isBlank()
                ? stage1.getOrgLevel() : RoleHierarchyService.orgLevelForRole(candidateRole);

        // Reuse existing active/returned task on same (entityType, entityId) to guarantee zero duplicate tasks
        WorkflowTask task = null;
        boolean wasReturned = false;
        for (WorkflowTask t : workflowTaskRepository.findByEntityId(entityId)) {
            if (!entityType.equalsIgnoreCase(t.getEntityType())) continue;
            if ("Pending".equalsIgnoreCase(t.getStatus()) || "Pending Exception".equalsIgnoreCase(t.getStatus())) {
                if (actionType != null && actionType.equalsIgnoreCase(t.getActionType())) {
                    task = t;
                    break;
                } else {
                    throw new IllegalStateException("An active workflow task (" + t.getActionType() + " - " + t.getId()
                            + ") is already pending for " + entityType + " " + entityId + ". Cannot submit concurrent action " + actionType + ".");
                }
            } else if ("Returned".equalsIgnoreCase(t.getStatus()) && actionType != null && actionType.equalsIgnoreCase(t.getActionType())) {
                task = t;
                wasReturned = true;
            }
        }

        if (task == null) {
            task = new WorkflowTask();
            task.setId("task-" + UUID.randomUUID().toString().substring(0, 8));
            task.setEntityType(entityType);
            task.setEntityId(entityId);
        }

        ApproverResolution normalApprover = resolveApproverForStage(
                candidateRole, orgLevel, origin.branch, origin.district, origin.segment, effectiveMakerId);

        boolean requiresEsg = resolveEntityRequiresEsgReview(entityType, entityId, actionType, task.isRequiresEsgReview());
        task.setActionType(actionType != null ? actionType : "REGISTRATION");
        task.setWorkflowConfigId(cfg.getId());
        task.setWorkflowKind("NORMAL");
        task.setMakerId(effectiveMakerId);
        task.setSubmittedAt(now);
        task.setCompletedAt(null);
        task.setStatus("Pending");
        task.setOriginBranch(origin.branch);
        task.setOriginDistrict(origin.district);
        task.setOriginSegment(origin.segment);
        task.setPreservedCheckerRole(candidateRole);
        task.setPreservedCheckerUserId(normalApprover.userId);
        task.setPreservedCheckerName(normalApprover.displayName != null ? normalApprover.displayName : normalApprover.warning);
        task.setPreservedStageOrder(1);
        task.setPreservedTotalStages(stages.size());
        task.setPreservedStageName(stage1.getStageName());

        ApproverResolution activeStageApprover = normalApprover;
        if (requiresEsg) {
            ApproverResolution riskApprover = resolveApproverForStage(
                    "RISK", "HEAD_OFFICE", origin.branch, origin.district, origin.segment, effectiveMakerId);
            task.setRequiresEsgReview(true);
            task.setEsgReviewStatus("PENDING_RISK_REVIEW");
            task.setEsgReviewedBy(null);
            task.setEsgReviewedAt(null);
            task.setEsgReviewComments(null);
            task.setCurrentStageOrder(0);
            task.setTotalStages(stages.size());
            task.setCurrentStageName("ESG Risk Review");
            task.setCandidateRole("RISK");
            task.setCandidateUserId(riskApprover.userId);
            task.setAssignedApproverName(riskApprover.displayName != null ? riskApprover.displayName : riskApprover.warning);
            task.setCurrentStep("ESG Risk Review (Risk Dept)" + (wasReturned ? " (Resubmitted)" : ""));
            activeStageApprover = riskApprover;
        } else {
            task.setRequiresEsgReview(false);
            task.setEsgReviewStatus("NOT_REQUIRED");
            task.setCurrentStageOrder(1);
            task.setTotalStages(stages.size());
            task.setCurrentStageName(stage1.getStageName());
            task.setCandidateRole(candidateRole);
            task.setCandidateUserId(normalApprover.userId);
            task.setAssignedApproverName(normalApprover.displayName != null ? normalApprover.displayName : normalApprover.warning);
            task.setCurrentStep(formatStageStep(false, 1, stages.size(), stage1.getStageName(), wasReturned));
        }
        task.setRemarks(remarks != null ? remarks : "Submitted for approval");
        if (payloadJson != null) {
            task.setPayloadDiffJson(payloadJson);
        }
        task.setSlaDueAt(calculateSlaDue(cfg));
        task = workflowTaskRepository.save(task);

        updateEntityToPendingState(entityType, entityId, actionType, effectiveMakerId, now);

        recordHistory(task.getId(), effectiveMakerId,
                currentActor != null ? RoleHierarchyService.canonicalRole(currentActor.getRole()) : "RO",
                wasReturned ? "Maker Resubmission" : "Maker Submission",
                wasReturned ? "Resubmitted" : "Submitted",
                (remarks != null ? remarks : actionType)
                        + (requiresEsg ? " [ESG Risk Review Requested -> Preserved Checker: " + candidateRole + "]" : "")
                        + (activeStageApprover.warning != null ? " [" + activeStageApprover.warning + "]" : ""),
                now);

        createAuditLog(effectiveMakerId, "MAKER", wasReturned ? "WORKFLOW_RESUBMIT" : "WORKFLOW_SUBMIT",
                entityType, entityId, "status", wasReturned ? "Returned" : "Draft", "Pending",
                requiresEsg
                        ? "Transaction submitted with ESG Risk Review selected (Risk Dept before Checker " + candidateRole + "): " + actionType
                        : "Transaction submitted to stage 1 (" + candidateRole + ") of " + stages.size() + ": " + actionType);

        WorkflowActionResultDto res = new WorkflowActionResultDto(true,
                activeStageApprover.warning != null
                        ? (requiresEsg
                            ? "Submitted with ESG Risk Review. Pending Risk Dept assignment: " + activeStageApprover.warning
                            : "Workflow task retained at Stage 1 (" + candidateRole + ") with assignment warning: " + activeStageApprover.warning)
                        : (requiresEsg
                            ? "Submitted for ESG Risk Review (Risk Dept) prior to Maker-Checker approval"
                            : "Submitted to workflow successfully"));
        res.setWorkflowTaskId(task.getId());
        res.setEntityType(entityType);
        res.setEntityId(entityId);
        res.setAction(actionType);
        res.setEntityStatus("Pending Approval");
        res.setWorkflowStatus("Pending");
        res.setCandidateRole(task.getCandidateRole());
        res.setCandidateUserId(activeStageApprover.userId);
        res.setAssignedApproverName(task.getAssignedApproverName());
        res.setCurrentStageOrder(task.getCurrentStageOrder());
        res.setTotalStages(stages.size());
        res.setAssignmentWarning(activeStageApprover.warning);
        return res;
    }

    /**
     * Submits an exception through its per-exception-type configurable workflow (default BRMGR -> RISK),
     * pausing or pre-registering the linked normal workflow task so that clearing all exceptions
     * resumes the normal flow at the appropriate stage without ever restarting from RO.
     */
    @Transactional
    public WorkflowActionResultDto submitExceptionToWorkflow(CimsException exc, String parentEntityType, String parentEntityId,
                                                             String makerId, String remarks, String payloadJson, String actionType) {
        if (exc == null) throw new IllegalArgumentException("Exception record is required.");
        String now = LocalDateTime.now().toString();
        User currentActor = authorizationScopeService != null ? authorizationScopeService.currentUser() : null;
        String effectiveMakerId = resolveEffectiveMakerId(currentActor, makerId);

        String targetEntityType = (parentEntityType != null && !parentEntityType.isBlank()) ? parentEntityType : exc.getEntityType();
        String targetEntityId = (parentEntityId != null && !parentEntityId.isBlank()) ? parentEntityId : exc.getEntityId();
        OriginContext origin = resolveOriginContext(
                targetEntityType != null ? targetEntityType : "CimsException",
                targetEntityId != null ? targetEntityId : exc.getId(),
                effectiveMakerId);
        if ((exc.getBranch() == null || exc.getBranch().isBlank()) && origin.branch != null) exc.setBranch(origin.branch);
        if ((exc.getDistrict() == null || exc.getDistrict().isBlank()) && origin.district != null) exc.setDistrict(origin.district);
        if ((exc.getBusinessSegment() == null || exc.getBusinessSegment().isBlank()) && origin.segment != null) exc.setBusinessSegment(origin.segment);

        ApprovalHierarchyConfig excCfg = roleHierarchyService.findExceptionWorkflowConfig(
                exc.getExceptionType(), origin.segment, origin.branch, origin.district);
        if (excCfg == null) {
            throw new IllegalStateException("No active Exception approval workflow is configured for exception type '"
                    + exc.getExceptionType() + "'.");
        }
        List<ApprovalWorkflowStage> excStages = roleHierarchyService.resolveOrderedStages(excCfg);
        if (excStages.isEmpty()) {
            throw new IllegalStateException("Exception workflow for '" + exc.getExceptionType() + "' has no active approval stages.");
        }

        // Integrate with active normal workflow task if entity belongs to a transactional entity
        WorkflowTask parentTask = ensureOrPauseParentNormalTask(targetEntityType, targetEntityId, effectiveMakerId, exc, origin, now);

        // Reuse if already pending for exact same exception
        WorkflowTask task = workflowTaskRepository.findByEntityId(exc.getId()).stream()
                .filter(t -> "CimsException".equalsIgnoreCase(t.getEntityType())
                        && ("Pending".equalsIgnoreCase(t.getStatus()) || "Returned".equalsIgnoreCase(t.getStatus())))
                .findFirst()
                .orElse(null);

        if (task == null) {
            task = new WorkflowTask();
            task.setId("task-" + UUID.randomUUID().toString().substring(0, 8));
            task.setEntityType("CimsException");
            task.setEntityId(exc.getId());
        }

        ApprovalWorkflowStage stage1 = excStages.get(0);
        String candidateRole = stage1.getApproverRole();
        String orgLevel = stage1.getOrgLevel() != null && !stage1.getOrgLevel().isBlank()
                ? stage1.getOrgLevel() : RoleHierarchyService.orgLevelForRole(candidateRole);

        ApproverResolution approver = resolveApproverForStage(
                candidateRole, orgLevel, origin.branch, origin.district, origin.segment,
                parentTask != null ? parentTask.getMakerId() : effectiveMakerId);

        task.setActionType(actionType != null && !actionType.isBlank() ? actionType : "APPROVE_EXCEPTION");
        task.setWorkflowConfigId(excCfg.getId());
        task.setWorkflowKind("EXCEPTION");
        task.setMakerId(effectiveMakerId);
        task.setParentTaskId(parentTask != null ? parentTask.getId() : null);
        task.setResumeStageOrder(parentTask != null ? parentTask.getResumeStageOrder() : null);
        task.setCurrentStageOrder(1);
        task.setTotalStages(excStages.size());
        task.setCurrentStageName(stage1.getStageName());
        task.setCandidateRole(candidateRole);
        task.setCandidateUserId(approver.userId);
        task.setAssignedApproverName(approver.displayName != null ? approver.displayName : approver.warning);
        task.setOriginBranch(origin.branch);
        task.setOriginDistrict(origin.district);
        task.setOriginSegment(origin.segment);
        task.setStatus("Pending");
        task.setCompletedAt(null);
        task.setSubmittedAt(now);
        task.setPriority("High");
        task.setCurrentStep(formatStageStep(true, 1, excStages.size(), stage1.getStageName(), false));
        task.setRemarks(remarks != null ? remarks : "Exception approval requested: " + exc.getExceptionType());
        if (payloadJson != null) {
            task.setPayloadDiffJson(payloadJson);
        }
        task.setSlaDueAt(calculateSlaDue(excCfg));
        task = workflowTaskRepository.save(task);

        exc.setAssignedToRole(candidateRole);
        if (approver.userId != null) exc.setAssignedToUserId(approver.userId);
        cimsExceptionRepository.save(exc);

        recordHistory(task.getId(), effectiveMakerId,
                currentActor != null ? RoleHierarchyService.canonicalRole(currentActor.getRole()) : "RO",
                "Exception Raised", "Submitted",
                exc.getExceptionType() + (remarks != null ? " — " + remarks : ""), now);

        createAuditLog(effectiveMakerId, "MAKER", "WORKFLOW_SUBMIT", "CimsException", exc.getId(),
                "status", "None", "Pending",
                "Submitted exception (" + exc.getExceptionType() + ") to Stage 1 (" + candidateRole + ") of " + excStages.size());

        WorkflowActionResultDto res = new WorkflowActionResultDto(true,
                approver.warning != null
                        ? "Exception workflow retained at Stage 1 (" + candidateRole + ") with assignment warning: " + approver.warning
                        : "Exception submitted to workflow successfully");
        res.setWorkflowTaskId(task.getId());
        res.setEntityType("CimsException");
        res.setEntityId(exc.getId());
        res.setAction(task.getActionType());
        res.setEntityStatus("Pending Exception Approval");
        res.setWorkflowStatus("Pending");
        res.setCandidateRole(candidateRole);
        res.setCandidateUserId(approver.userId);
        res.setAssignedApproverName(task.getAssignedApproverName());
        res.setCurrentStageOrder(1);
        res.setTotalStages(excStages.size());
        res.setAssignmentWarning(approver.warning);
        return res;
    }

    private WorkflowTask ensureOrPauseParentNormalTask(String entityType, String entityId, String makerId,
                                                       CimsException exc, OriginContext origin, String now) {
        if (entityType == null || entityId == null || entityId.isBlank()) return null;
        if (!isNormalWorkflowEntity(entityType)) return null;

        List<WorkflowTask> existingTasks = workflowTaskRepository.findByEntityId(entityId).stream()
                .filter(t -> entityType.equalsIgnoreCase(t.getEntityType()) && !"EXCEPTION".equalsIgnoreCase(t.getWorkflowKind()))
                .toList();

        for (WorkflowTask existing : existingTasks) {
            if ("Pending".equalsIgnoreCase(existing.getStatus())) {
                int resumeOrder = existing.getCurrentStageOrder() != null ? existing.getCurrentStageOrder() : 1;
                existing.setResumeStageOrder(resumeOrder);
                existing.setStatus("Pending Exception");
                existing.setCurrentStep("Paused Pending Exception (" + exc.getExceptionType() + ") — Resume Stage " + resumeOrder);
                workflowTaskRepository.save(existing);
                recordHistory(existing.getId(), makerId, "SYSTEM", "Exception Pause", "Paused",
                        "Paused at Stage " + resumeOrder + " awaiting exception approval (" + exc.getId() + ")", now);
                return existing;
            }
            if ("Pending Exception".equalsIgnoreCase(existing.getStatus())) {
                return existing;
            }
        }

        // If the underlying entity is already Active/Approved, a later standalone scan exception runs on its own.
        if (isEntityAlreadyAuthorized(entityType, entityId)) {
            return null;
        }

        String defaultAction = defaultActionForEntity(entityType);
        ApprovalHierarchyConfig normalCfg = roleHierarchyService.findNormalWorkflowConfig(
                defaultAction, entityType, origin.segment, origin.branch, origin.district);
        if (normalCfg == null) return null;
        List<ApprovalWorkflowStage> normalStages = roleHierarchyService.resolveOrderedStages(normalCfg);
        if (normalStages.isEmpty()) return null;
        ApprovalWorkflowStage stage1 = normalStages.get(0);

        WorkflowTask parent = new WorkflowTask();
        parent.setId("task-" + UUID.randomUUID().toString().substring(0, 8));
        parent.setEntityType(entityType);
        parent.setEntityId(entityId);
        parent.setActionType(defaultAction);
        parent.setWorkflowConfigId(normalCfg.getId());
        parent.setWorkflowKind("NORMAL");
        parent.setMakerId(makerId);
        parent.setStatus("Pending Exception");
        parent.setCurrentStageOrder(1);
        parent.setResumeStageOrder(1);
        parent.setTotalStages(normalStages.size());
        parent.setCurrentStageName(stage1.getStageName());
        parent.setCandidateRole(stage1.getApproverRole());
        parent.setOriginBranch(origin.branch);
        parent.setOriginDistrict(origin.district);
        parent.setOriginSegment(origin.segment);
        parent.setCurrentStep("Awaiting Exception Approval (Next: Stage 1 of " + normalStages.size() + ": " + stage1.getStageName() + ")");
        parent.setRemarks("Submitted with exception (" + exc.getExceptionType() + "); normal checker review resumes after exception approval.");
        parent.setSubmittedAt(now);
        parent.setSlaDueAt(calculateSlaDue(normalCfg));
        parent = workflowTaskRepository.save(parent);

        recordHistory(parent.getId(), makerId, "RO", "Maker Submission", "Submitted",
                "Submitted with exception (" + exc.getExceptionType() + "); queued behind exception approval.", now);
        return parent;
    }

    /**
     * Raises an exception during an active normal workflow review stage (mid-workflow),
     * pausing the parent task at its current stage and starting the configured exception stages.
     */
    @Transactional
    public WorkflowActionResultDto raiseMidWorkflowException(String parentTaskId, CimsException exc, String actorId, String remarks) {
        WorkflowTask parent = workflowTaskRepository.findById(parentTaskId)
                .orElseThrow(() -> new IllegalArgumentException("Parent workflow task not found: " + parentTaskId));
        if (!"Pending".equalsIgnoreCase(parent.getStatus())) {
            throw new IllegalStateException("Parent workflow task must be Pending to raise a mid-workflow exception.");
        }
        exc.setEntityType(parent.getEntityType());
        exc.setEntityId(parent.getEntityId());
        cimsExceptionRepository.save(exc);
        return submitExceptionToWorkflow(exc, parent.getEntityType(), parent.getEntityId(),
                actorId != null ? actorId : parent.getMakerId(), remarks, null, "APPROVE_EXCEPTION");
    }

    @Transactional
    public WorkflowActionResultDto approveWorkflowTask(String taskId, String checkerId, String checkerRole, String comments) {
        WorkflowTask task = workflowTaskRepository.findById(taskId)
                .orElseThrow(() -> new IllegalArgumentException("Workflow task not found: " + taskId));

        if ("Pending Exception".equalsIgnoreCase(task.getStatus())) {
            throw new IllegalStateException("Workflow task is paused awaiting approval of linked exception(s).");
        }
        if (!"Pending".equalsIgnoreCase(task.getStatus())) {
            throw new IllegalStateException("Workflow task " + taskId + " is not in an actionable Pending state (current: " + task.getStatus() + ").");
        }
        if (checkerId == null || checkerId.trim().isEmpty()) {
            throw new IllegalArgumentException("Checker identity is mandatory for authorization.");
        }

        boolean dualControlStrict = configurationService == null || configurationService.isDualControlStrictEnabled();
        if (dualControlStrict && task.getMakerId() != null && task.getMakerId().trim().equalsIgnoreCase(checkerId.trim())) {
            throw new IllegalStateException("Dual Control Violation: Maker (" + task.getMakerId() + ") cannot approve their own submission.");
        }

        User checker = workflowAuthService.assertCanApprove(checkerId, taskId);
        checkerId = checker.getUsername() != null && !checker.getUsername().isBlank()
                ? checker.getUsername() : (checker.getId() != null ? checker.getId() : checkerId);
        checkerRole = RoleHierarchyService.canonicalRole(checker.getRole());

        String now = LocalDateTime.now().toString();
        String entityType = task.getEntityType();
        String entityId = task.getEntityId();
        boolean isExceptionTask = "EXCEPTION".equalsIgnoreCase(task.getWorkflowKind())
                || "Exception".equalsIgnoreCase(entityType)
                || "Exception Request".equalsIgnoreCase(entityType)
                || "CimsException".equalsIgnoreCase(entityType);

        // Resolve full configured N-stage sequence dynamically
        ApprovalHierarchyConfig cfg = resolveConfigForTask(task, isExceptionTask);
        List<ApprovalWorkflowStage> stages = roleHierarchyService.resolveOrderedStages(cfg);

        // If task is currently in pre-checker ESG Risk Review stage (#4), RISK approval advances
        // it directly to the preserved Maker-Checker stage without losing the assigned checker.
        if (!isExceptionTask && task.isRequiresEsgReview() && "PENDING_RISK_REVIEW".equalsIgnoreCase(task.getEsgReviewStatus())) {
            recordHistory(task.getId(), checkerId, checkerRole, "ESG Risk Review", "Approved",
                    comments != null ? comments : "ESG Risk Review approved by Risk Department", now);

            task.setEsgReviewStatus("APPROVED");
            task.setEsgReviewedBy(checkerId);
            task.setEsgReviewedAt(now);
            task.setEsgReviewComments(comments);

            ApprovalWorkflowStage stage1 = !stages.isEmpty() ? stages.get(0) : null;
            int nextOrder = task.getPreservedStageOrder() != null ? task.getPreservedStageOrder() : 1;
            int resolvedTotal = task.getPreservedTotalStages() != null && task.getPreservedTotalStages() > 0
                    ? task.getPreservedTotalStages() : Math.max(1, stages.size());
            String nextRole = (task.getPreservedCheckerRole() != null && !task.getPreservedCheckerRole().isBlank())
                    ? task.getPreservedCheckerRole() : (stage1 != null ? stage1.getApproverRole() : "BRMGR");
            String nextStageName = (task.getPreservedStageName() != null && !task.getPreservedStageName().isBlank())
                    ? task.getPreservedStageName() : (stage1 != null ? stage1.getStageName() : "Checker Review");
            String nextUserId = task.getPreservedCheckerUserId();
            String nextApproverName = task.getPreservedCheckerName();
            String assignmentWarning = null;

            if (nextUserId == null || nextUserId.isBlank()
                    || workflowAuthService.normalizeIdentity(checkerId).equals(workflowAuthService.normalizeIdentity(nextUserId))) {
                String nextOrgLevel = stage1 != null && stage1.getOrgLevel() != null && !stage1.getOrgLevel().isBlank()
                        ? stage1.getOrgLevel() : RoleHierarchyService.orgLevelForRole(nextRole);
                OriginContext origin = resolveOriginContext(
                        task.getOriginBranch(), task.getOriginDistrict(), task.getOriginSegment(), entityType, entityId, task.getMakerId());
                ApproverResolution reResolved = resolveApproverForStage(
                        nextRole, nextOrgLevel, origin.branch, origin.district, origin.segment, task.getMakerId());
                if (reResolved.userId != null && !reResolved.userId.isBlank()) {
                    nextUserId = reResolved.userId;
                    nextApproverName = reResolved.displayName;
                } else if (nextUserId == null || nextUserId.isBlank()) {
                    nextApproverName = reResolved.warning;
                    assignmentWarning = reResolved.warning;
                }
            }

            task.setCurrentStageOrder(nextOrder);
            task.setTotalStages(resolvedTotal);
            task.setCurrentStageName(nextStageName);
            task.setCandidateRole(nextRole);
            task.setCandidateUserId(nextUserId);
            task.setAssignedApproverName(nextApproverName);
            task.setStatus("Pending");
            task.setCurrentStep(formatStageStep(false, nextOrder, resolvedTotal, nextStageName, false) + " (ESG Approved)");
            task.setRemarks(comments != null && !comments.isBlank() ? comments : "ESG Risk Review approved by " + checkerId + "; forwarded to " + nextRole);
            workflowTaskRepository.save(task);

            createAuditLog(checkerId, checkerRole, "WORKFLOW_ESG_APPROVED", entityType, entityId,
                    "esgReviewStatus", "PENDING_RISK_REVIEW", "APPROVED",
                    "ESG Risk Review approved by " + checkerId + "; routed to preserved checker (" + nextRole
                            + (nextUserId != null ? " / " + nextUserId : "") + ")"
                            + (comments != null ? ": " + comments : ""));

            WorkflowActionResultDto res = new WorkflowActionResultDto(true,
                    "ESG Risk Review approved. Forwarded to " + nextStageName + " (" + nextRole + ").");
            res.setWorkflowTaskId(taskId);
            res.setEntityType(entityType);
            res.setEntityId(entityId);
            res.setAction("ESG_APPROVE");
            res.setEntityStatus("Pending Approval");
            res.setWorkflowStatus("Pending");
            res.setCandidateRole(nextRole);
            res.setCandidateUserId(nextUserId);
            res.setAssignedApproverName(nextApproverName);
            res.setCurrentStageOrder(nextOrder);
            res.setTotalStages(resolvedTotal);
            res.setAssignmentWarning(assignmentWarning);
            invalidateDashboardCache();
            return res;
        }

        int currentOrder = task.getCurrentStageOrder() != null ? task.getCurrentStageOrder() : 1;
        int totalStages = Math.max(stages.size(), currentOrder);
        String completedStageName = (task.getCurrentStageName() != null && !task.getCurrentStageName().isBlank())
                ? task.getCurrentStageName()
                : (currentOrder - 1 < stages.size() ? stages.get(currentOrder - 1).getStageName() : "Stage " + currentOrder);

        // Record approval of the current stage
        recordHistory(task.getId(), checkerId, checkerRole, completedStageName, "Approved",
                comments != null ? comments : "Approved Stage " + currentOrder, now);

        // Check if another configured stage follows in this dynamic workflow
        if (currentOrder < stages.size()) {
            int nextOrder = currentOrder + 1;
            ApprovalWorkflowStage nextStage = stages.get(nextOrder - 1);
            String nextRole = nextStage.getApproverRole();
            String nextOrgLevel = nextStage.getOrgLevel() != null && !nextStage.getOrgLevel().isBlank()
                    ? nextStage.getOrgLevel() : RoleHierarchyService.orgLevelForRole(nextRole);

            OriginContext origin = resolveOriginContext(
                    task.getOriginBranch(), task.getOriginDistrict(), task.getOriginSegment(), entityType, entityId, task.getMakerId());

            String makerToExclude = task.getMakerId();
            if (task.getParentTaskId() != null) {
                WorkflowTask parent = workflowTaskRepository.findById(task.getParentTaskId()).orElse(null);
                if (parent != null && parent.getMakerId() != null) makerToExclude = parent.getMakerId();
            }

            ApproverResolution nextApprover = resolveApproverForStage(
                    nextRole, nextOrgLevel, origin.branch, origin.district, origin.segment, makerToExclude);

            task.setCurrentStageOrder(nextOrder);
            task.setTotalStages(stages.size());
            task.setCurrentStageName(nextStage.getStageName());
            task.setCandidateRole(nextRole);
            task.setCandidateUserId(nextApprover.userId);
            task.setAssignedApproverName(nextApprover.displayName != null ? nextApprover.displayName : nextApprover.warning);
            task.setOriginBranch(origin.branch);
            task.setOriginDistrict(origin.district);
            task.setOriginSegment(origin.segment);
            task.setStatus("Pending");
            task.setCurrentStep(formatStageStep(isExceptionTask, nextOrder, stages.size(), nextStage.getStageName(), false));
            task.setRemarks(comments != null ? comments : "Stage " + currentOrder + " approved by " + checkerId + "; routed to " + nextRole);
            workflowTaskRepository.save(task);

            if (isExceptionTask) {
                cimsExceptionRepository.findById(entityId).ifPresent(exc -> {
                    exc.setAssignedToRole(nextRole);
                    exc.setAssignedToUserId(nextApprover.userId);
                    cimsExceptionRepository.save(exc);
                });
            }

            createAuditLog(checkerId, checkerRole, "WORKFLOW_APPROVE_STAGE_" + currentOrder, entityType, entityId,
                    "currentStage", completedStageName, nextStage.getStageName(),
                    "Stage " + currentOrder + " of " + totalStages + " approved by " + checkerId + "; forwarded to " + nextRole);

            WorkflowActionResultDto res = new WorkflowActionResultDto(true,
                    nextApprover.warning != null
                            ? "Stage " + currentOrder + " approved. Retained at Stage " + nextOrder + " (" + nextRole + "): " + nextApprover.warning
                            : "Stage " + currentOrder + " approved. Forwarded to " + nextStage.getStageName() + " (" + nextRole + ").");
            res.setWorkflowTaskId(taskId);
            res.setEntityType(entityType);
            res.setEntityId(entityId);
            res.setAction(nextOrder == 2 ? "APPROVE_LEVEL1" : "APPROVE_STAGE_" + currentOrder);
            res.setEntityStatus("Pending Stage " + nextOrder);
            res.setWorkflowStatus("Pending");
            res.setCandidateRole(nextRole);
            res.setCandidateUserId(nextApprover.userId);
            res.setAssignedApproverName(task.getAssignedApproverName());
            res.setCurrentStageOrder(nextOrder);
            res.setTotalStages(stages.size());
            res.setAssignmentWarning(nextApprover.warning);
            return res;
        }

        // Guard: a normal task cannot complete final approval if child exception tasks remain pending
        if (!isExceptionTask) {
            boolean pendingChildExc = workflowTaskRepository.findByParentTaskId(task.getId()).stream()
                    .anyMatch(t -> "Pending".equalsIgnoreCase(t.getStatus()) || "Returned".equalsIgnoreCase(t.getStatus()));
            if (pendingChildExc) {
                throw new IllegalStateException("Cannot grant final approval while linked exception approval task(s) remain unresolved.");
            }
        }

        // Final configured stage reached -> execute entity mutation
        String finalEntityStatus = applyFinalStageApproval(task, entityType, entityId, checkerId, checkerRole, comments, now);

        task.setStatus("Approved");
        task.setCompletedAt(now);
        task.setCurrentStageOrder(totalStages);
        task.setTotalStages(totalStages);
        task.setCurrentStep("Approved");
        task.setRemarks(comments != null ? comments : "Approved by " + checkerId);
        workflowTaskRepository.save(task);

        createAuditLog(checkerId, checkerRole, "WORKFLOW_APPROVE", entityType, entityId, "status", "Pending", finalEntityStatus,
                "Final Stage " + currentOrder + " of " + totalStages + " approved by " + checkerId + ": " + comments);

        notifyMakerDecision(task, checkerId, checkerRole, "WORKFLOW_DECISION_APPROVED", "Approved", comments);

        WorkflowActionResultDto res = new WorkflowActionResultDto(true, "Transaction approved successfully.");
        res.setWorkflowTaskId(taskId);
        res.setEntityType(entityType);
        res.setEntityId(entityId);
        res.setAction("APPROVE");
        res.setEntityStatus(finalEntityStatus);
        res.setWorkflowStatus("Approved");
        res.setCandidateRole(task.getCandidateRole());
        res.setCurrentStageOrder(totalStages);
        res.setTotalStages(totalStages);
        invalidateDashboardCache();
        return res;
    }

    private String applyFinalStageApproval(WorkflowTask task, String entityType, String entityId,
                                           String checkerId, String checkerRole, String comments, String now) {
        String finalEntityStatus = "Active";
        if ("Collateral".equalsIgnoreCase(entityType)) {
            Collateral col = findCollateral(entityId);
            if (col != null) {
                if (task.getActionType() != null && task.getActionType().startsWith("Maintain ")) {
                    if (cimsService != null) cimsService.applyMaintenanceApproval(task, checkerId);
                    finalEntityStatus = col.getStatus();
                } else if ("Change Collateral Ownership".equalsIgnoreCase(task.getActionType())) {
                    if (cimsService != null) cimsService.applyCollateralOwnershipApproval(task, checkerId);
                    finalEntityStatus = col.getStatus();
                } else if ("COLLATERAL_ENRICHMENT".equalsIgnoreCase(task.getActionType())) {
                    col.setEnrichmentStatus("APPROVED");
                    col.setCheckerId(checkerId);
                    col.setCheckerDtStamp(now);
                    if (provenanceLogRepository != null) {
                        CbsCollateralProvenanceLog approvalLog = new CbsCollateralProvenanceLog();
                        approvalLog.setId("prov-" + UUID.randomUUID().toString().substring(0, 8));
                        approvalLog.setCollateralId(col.getId());
                        approvalLog.setFieldName("ENRICHMENT_APPROVAL");
                        approvalLog.setPreviousCbaimsValue("PENDING_CHECKER");
                        approvalLog.setNewCbaimsValue("APPROVED");
                        approvalLog.setChangeReason(comments != null && !comments.isBlank() ? comments : "Approved by Checker");
                        approvalLog.setChangedBy(checkerId);
                        approvalLog.setChangedAt(now);
                        provenanceLogRepository.save(approvalLog);
                    }
                    if (collateralDataQualityService != null) {
                        var findings = collateralDataQualityService.evaluateDataQuality(col);
                        col.setDataQualityStatus(collateralDataQualityService.calculateRecordQualityStatus(col, findings));
                    }
                    collateralRepository.save(col);
                    finalEntityStatus = col.getStatus() != null && !col.getStatus().isBlank() ? col.getStatus() : "Active";
                } else if ("COLLATERAL_RELEASE".equalsIgnoreCase(task.getActionType())) {
                    if (earlyCollateralReleaseService != null) {
                        String relId = col.getActiveReleaseRequestId();
                        if (relId != null) {
                            earlyCollateralReleaseService.approveReleaseRequest(relId, checkerId, checkerRole, comments);
                        } else {
                            var assessment = earlyCollateralReleaseService.performPreReleaseImpactAssessment(col.getId(), null);
                            if (assessment.isHardBlocked()) {
                                throw new IllegalStateException("Collateral release blocked: " + String.join("; ", assessment.getBlockingReasons()));
                            }
                            String makerReason = (task.getRemarks() != null && !task.getRemarks().isBlank())
                                    ? task.getRemarks().trim()
                                    : "Collateral release requested";
                            CollateralReleaseRequest req = new CollateralReleaseRequest();
                            req.setId("rel-req-" + UUID.randomUUID().toString().substring(0, 8));
                            req.setCollateralId(col.getId());
                            req.setFacilityIds("ALL");
                            req.setReleaseType("FULL_COLLATERAL");
                            req.setRequesterId(task.getMakerId());
                            req.setApproverId(checkerId);
                            req.setReason(makerReason);
                            req.setStatus("APPROVED");
                            req.setCbsUpdateStatus("PENDING");
                            req.setDecisionDate(now);
                            req.setDecisionComments(comments);
                            req.setWorkflowTaskId(task.getId());
                            collateralReleaseRequestRepository.save(req);
                            col.setActiveReleaseRequestId(req.getId());
                            collateralRepository.save(col);
                        }
                    }
                    finalEntityStatus = "Approved (Pending CBS Manual Update)";
                } else {
                    col.setAuthStat("A");
                    col.setRecordStat("O");
                    col.setCheckerId(checkerId);
                    col.setCheckerDtStamp(now);
                    col.setStatus("Active");
                    col.setDraftPayloadJson(null);
                    collateralRepository.save(col);
                    finalEntityStatus = "Active";
                    for (LoanCollateralLink link : loanCollateralLinkRepository.findByCollateralId(col.getId())) {
                        link.setStatus("Active");
                        link.setAuthStat("A");
                        link.setRecordStat("O");
                        link.setCheckerId(checkerId);
                        link.setCheckerDtStamp(now);
                        loanCollateralLinkRepository.save(link);
                    }
                }
                exposureCalculationService.calculateExposureAndAdequacy(col.getId());
            }
        } else if ("Insurance Policy".equalsIgnoreCase(entityType) || "Insurance".equalsIgnoreCase(entityType) || "Policy".equalsIgnoreCase(entityType)) {
            InsurancePolicy pol = findInsurancePolicy(entityId);
            if (pol != null) {
                if ("POLICY_RENEWAL".equalsIgnoreCase(task.getActionType())) {
                    String prevId = pol.getRenewedFromPolicyId() != null ? pol.getRenewedFromPolicyId() : pol.getPreviousPolicyId();
                    if (prevId != null) {
                        InsurancePolicy old = findInsurancePolicy(prevId);
                        if (old != null) {
                            String oldPrev = old.getStatus();
                            old.setStatus("Renewed");
                            old.setReplacedByPolicyId(pol.getId());
                            old.setRenewalCaseStatus("RENEWED");
                            old.setResolvedAt(now);
                            old.setResolvedBy(checkerId);
                            old.setNextNotificationAt(null);
                            appendPolicyHistory(old, String.format(Locale.ROOT, "{\"event\":\"RENEWED\",\"renewedIntoPolicyId\":\"%s\",\"renewedIntoPolicyNumber\":\"%s\",\"checkerId\":\"%s\",\"timestamp\":\"%s\"}", safe(pol.getId()), safe(pol.getPolicyNumber()), safe(checkerId), now));
                            insurancePolicyRepository.saveAndFlush(old);
                            if (cimsService != null) cimsService.stopPolicyReminderState(old.getId(), "RENEWED");
                            recordStructuredPolicyHistory(old.getId(), "RENEWED", oldPrev, "Renewed", old.getVersion(), checkerId, "Renewed into " + pol.getPolicyNumber(), task.getId(), null);
                        }
                    }
                    if (policyCollateralAllocationService != null) {
                        policyCollateralAllocationService.populateAllocations(List.of(pol));
                    }
                    validationService.validatePolicyForActivation(pol);
                    pol.setAuthStat("A"); pol.setRecordStat("O"); pol.setCheckerId(checkerId); pol.setCheckerDtStamp(now); pol.setOnceAuth("Y"); pol.setStatus("Active");
                    pol.setRenewalCaseStatus("ACTIVE");
                    appendPolicyHistory(pol, String.format(Locale.ROOT, "{\"event\":\"RENEWAL_APPROVED\",\"status\":\"Active\",\"checkerId\":\"%s\",\"comments\":\"%s\",\"timestamp\":\"%s\"}", safe(checkerId), safe(comments), now));
                    insurancePolicyRepository.save(pol);
                    recordStructuredPolicyHistory(pol.getId(), "RENEWAL_APPROVED", "Pending Approval", "Active", pol.getVersion(), checkerId, comments, task.getId(), null);
                    recalculatePolicyCollateralExposures(pol);
                } else if ("POLICY_REPLACEMENT".equalsIgnoreCase(task.getActionType())) {
                    String prevId = pol.getReplacesPolicyId() != null ? pol.getReplacesPolicyId() : pol.getPreviousPolicyId();
                    if (prevId != null) {
                        InsurancePolicy old = findInsurancePolicy(prevId);
                        if (old != null) {
                            String oldPrev = old.getStatus();
                            old.setStatus("Replaced");
                            old.setReplacedByPolicyId(pol.getId());
                            old.setRenewalCaseStatus("REPLACED");
                            old.setResolvedAt(now);
                            old.setResolvedBy(checkerId);
                            old.setNextNotificationAt(null);
                            appendPolicyHistory(old, String.format(Locale.ROOT, "{\"event\":\"REPLACED\",\"replacedByPolicyId\":\"%s\",\"replacedByPolicyNumber\":\"%s\",\"checkerId\":\"%s\",\"timestamp\":\"%s\"}", safe(pol.getId()), safe(pol.getPolicyNumber()), safe(checkerId), now));
                            insurancePolicyRepository.saveAndFlush(old);
                            if (cimsService != null) cimsService.stopPolicyReminderState(old.getId(), "REPLACED");
                            recordStructuredPolicyHistory(old.getId(), "REPLACED", oldPrev, "Replaced", old.getVersion(), checkerId, "Replaced by " + pol.getPolicyNumber(), task.getId(), null);
                        }
                    }
                    if (policyCollateralAllocationService != null) {
                        policyCollateralAllocationService.populateAllocations(List.of(pol));
                    }
                    validationService.validatePolicyForActivation(pol);
                    pol.setAuthStat("A"); pol.setRecordStat("O"); pol.setCheckerId(checkerId); pol.setCheckerDtStamp(now); pol.setOnceAuth("Y"); pol.setStatus("Active");
                    pol.setRenewalCaseStatus("ACTIVE");
                    appendPolicyHistory(pol, String.format(Locale.ROOT, "{\"event\":\"REPLACEMENT_APPROVED\",\"status\":\"Active\",\"checkerId\":\"%s\",\"comments\":\"%s\",\"timestamp\":\"%s\"}", safe(checkerId), safe(comments), now));
                    insurancePolicyRepository.save(pol);
                    recordStructuredPolicyHistory(pol.getId(), "REPLACEMENT_APPROVED", "Pending Approval", "Active", pol.getVersion(), checkerId, comments, task.getId(), null);
                    recalculatePolicyCollateralExposures(pol);
                } else if ("POLICY_CANCELLATION".equalsIgnoreCase(task.getActionType())) {
                    pol.setAuthStat("A"); pol.setRecordStat("O"); pol.setCheckerId(checkerId); pol.setCheckerDtStamp(now); pol.setStatus("Cancelled");
                    pol.setCancelledAt(now); pol.setCancelledBy(checkerId);
                    pol.setRenewalCaseStatus("CANCELLED"); pol.setResolvedAt(now); pol.setResolvedBy(checkerId); pol.setNextNotificationAt(null);
                    appendPolicyHistory(pol, String.format(Locale.ROOT, "{\"event\":\"CANCELLATION_APPROVED\",\"reason\":\"%s\",\"checkerId\":\"%s\",\"comments\":\"%s\",\"timestamp\":\"%s\"}", safe(pol.getCancellationReason()), safe(checkerId), safe(comments), now));
                    insurancePolicyRepository.save(pol);
                    if (policyCollateralLinkRepository != null) {
                        List<PolicyCollateralLink> polLinks = policyCollateralLinkRepository.findByPolicyId(pol.getId());
                        for (PolicyCollateralLink pl : polLinks) {
                            pl.setStatus("Cancelled");
                            pl.setUpdatedAt(now);
                        }
                        if (!polLinks.isEmpty()) {
                            policyCollateralLinkRepository.saveAll(polLinks);
                        }
                    }
                    if (cimsService != null) cimsService.stopPolicyReminderState(pol.getId(), "CANCELLED");
                    recordStructuredPolicyHistory(pol.getId(), "CANCELLATION_APPROVED", "Cancellation Pending", "Cancelled", pol.getVersion(), checkerId, pol.getCancellationReason(), task.getId(), null);
                    recalculatePolicyCollateralExposures(pol);
                    finalEntityStatus = "Cancelled";
                } else if ("POLICY_CLOSURE".equalsIgnoreCase(task.getActionType())) {
                    pol.setAuthStat("A"); pol.setRecordStat("O"); pol.setCheckerId(checkerId); pol.setCheckerDtStamp(now); pol.setStatus("Closed");
                    pol.setRenewalCaseStatus("RESOLVED"); pol.setResolvedAt(now); pol.setResolvedBy(checkerId); pol.setNextNotificationAt(null);
                    appendPolicyHistory(pol, String.format(Locale.ROOT, "{\"event\":\"CLOSURE_APPROVED\",\"reason\":\"%s\",\"checkerId\":\"%s\",\"comments\":\"%s\",\"timestamp\":\"%s\"}", safe(pol.getClosureReason()), safe(checkerId), safe(comments), now));
                    insurancePolicyRepository.save(pol);
                    if (cimsService != null) cimsService.stopPolicyReminderState(pol.getId(), "CLOSED");
                    recordStructuredPolicyHistory(pol.getId(), "CLOSURE_APPROVED", "Closure Pending", "Closed", pol.getVersion(), checkerId, pol.getClosureReason(), task.getId(), null);
                    recalculatePolicyCollateralExposures(pol);
                    finalEntityStatus = "Closed";
                } else if ("POLICY_CASE_RESOLUTION".equalsIgnoreCase(task.getActionType())) {
                    String prevStatus = pol.getStatus();
                    pol.setAuthStat("A"); pol.setRecordStat("O"); pol.setCheckerId(checkerId); pol.setCheckerDtStamp(now);
                    pol.setRenewalCaseStatus("RESOLVED");
                    pol.setResolvedAt(now);
                    pol.setResolvedBy(checkerId);
                    pol.setNextNotificationAt(null);
                    appendPolicyHistory(pol, String.format(Locale.ROOT, "{\"event\":\"CASE_RESOLUTION_APPROVED\",\"resolutionType\":\"%s\",\"notes\":\"%s\",\"checkerId\":\"%s\",\"comments\":\"%s\",\"timestamp\":\"%s\"}",
                            safe(pol.getRenewalActionType()), safe(pol.getResolutionNotes()), safe(checkerId), safe(comments), now));
                    insurancePolicyRepository.save(pol);
                    if (cimsService != null) cimsService.stopPolicyReminderState(pol.getId(), "OVERDUE_CASE_RESOLVED");
                    recordStructuredPolicyHistory(pol.getId(), "CASE_RESOLUTION_APPROVED", prevStatus, prevStatus, pol.getVersion(), checkerId,
                            (pol.getRenewalActionType() != null ? pol.getRenewalActionType() + ": " : "") + (pol.getResolutionNotes() != null ? pol.getResolutionNotes() : comments), task.getId(), null);
                    finalEntityStatus = prevStatus;
                } else if ("POLICY_REOPEN".equalsIgnoreCase(task.getActionType())) {
                    if (policyCollateralAllocationService != null) {
                        policyCollateralAllocationService.populateAllocations(List.of(pol));
                    }
                    validationService.validatePolicyForActivation(pol);
                    pol.setAuthStat("A"); pol.setRecordStat("O"); pol.setCheckerId(checkerId); pol.setCheckerDtStamp(now); pol.setOnceAuth("Y"); pol.setStatus("Active");
                    appendPolicyHistory(pol, String.format(Locale.ROOT, "{\"event\":\"REOPEN_APPROVED\",\"reason\":\"%s\",\"checkerId\":\"%s\",\"comments\":\"%s\",\"timestamp\":\"%s\"}", safe(pol.getReopeningReason()), safe(checkerId), safe(comments), now));
                    insurancePolicyRepository.save(pol);
                    recordStructuredPolicyHistory(pol.getId(), "REOPEN_APPROVED", "Reopen Pending", "Active", pol.getVersion(), checkerId, pol.getReopeningReason(), task.getId(), null);
                    recalculatePolicyCollateralExposures(pol);
                } else if ("POLICY_ENDORSEMENT".equalsIgnoreCase(task.getActionType())) {
                    String prevStatus = extractPreviousPolicyStatus(pol, task, pol.getStatus());
                    String resolvedStatus = (prevStatus != null && !"Pending Approval".equalsIgnoreCase(prevStatus)) ? prevStatus : "Active";
                    pol.setAuthStat("A"); pol.setRecordStat("O"); pol.setCheckerId(checkerId); pol.setCheckerDtStamp(now);
                    pol.setStatus(resolvedStatus);
                    if ("ENDORSEMENT_PENDING".equalsIgnoreCase(pol.getRenewalCaseStatus())) {
                        pol.setRenewalCaseStatus("NONE");
                    }
                    int approvedCount = 0;
                    for (PolicyEndorsement end : policyEndorsementRepository.findByPolicyId(pol.getId())) {
                        if ("Pending".equalsIgnoreCase(end.getRecordStat()) || "U".equalsIgnoreCase(end.getRecordStat())) {
                            end.setRecordStat("O"); end.setAuthStat("A"); end.setCheckerId(checkerId); end.setCheckerDtStamp(now);
                            policyEndorsementRepository.save(end);
                        }
                        if (!"R".equalsIgnoreCase(end.getRecordStat()) && !"Returned".equalsIgnoreCase(end.getRecordStat())) {
                            approvedCount++;
                        }
                    }
                    pol.setEndorsementCount(approvedCount);
                    appendPolicyHistory(pol, String.format(Locale.ROOT, "{\"event\":\"ENDORSEMENT_APPROVED\",\"checkerId\":\"%s\",\"comments\":\"%s\",\"timestamp\":\"%s\"}", safe(checkerId), safe(comments), now));
                    insurancePolicyRepository.save(pol);
                    recordStructuredPolicyHistory(pol.getId(), "ENDORSEMENT_APPROVED", resolvedStatus, resolvedStatus, pol.getVersion(), checkerId, comments, task.getId(), null);
                    finalEntityStatus = resolvedStatus;
                } else if ("POLICY_AMENDMENT".equalsIgnoreCase(task.getActionType())) {
                    double prevInsuredAmount = pol.getInsuredAmount();
                    applyProposedAmendmentFields(pol, task);
                    syncPolicyAllocationsAfterAmendment(pol, prevInsuredAmount, now);
                    if (policyCollateralAllocationService != null) {
                        policyCollateralAllocationService.populateAllocations(List.of(pol));
                    }
                    validationService.validatePolicyForActivation(pol, true);
                    pol.setAuthStat("A"); pol.setRecordStat("O"); pol.setCheckerId(checkerId); pol.setCheckerDtStamp(now); pol.setOnceAuth("Y"); pol.setStatus("Active");
                    pol.setDraftPayloadJson(null);
                    pol.setRenewalCaseStatus("NONE");
                    pol.setRenewalActionType(null);
                    appendPolicyHistory(pol, String.format(Locale.ROOT, "{\"event\":\"AMENDMENT_APPROVED\",\"version\":%d,\"status\":\"Active\",\"checkerId\":\"%s\",\"comments\":\"%s\",\"timestamp\":\"%s\"}", pol.getVersion(), safe(checkerId), safe(comments), now));
                    insurancePolicyRepository.save(pol);
                    recordStructuredPolicyHistory(pol.getId(), "AMENDMENT_APPROVED", "Pending Approval", "Active", pol.getVersion(), checkerId, pol.getAmendmentReason() != null ? pol.getAmendmentReason() : comments, task.getId(), null);
                    recalculatePolicyCollateralExposures(pol);
                } else {
                    if (policyCollateralAllocationService != null) {
                        policyCollateralAllocationService.populateAllocations(List.of(pol));
                    }
                    validationService.validatePolicyForActivation(pol);
                    pol.setAuthStat("A"); pol.setRecordStat("O"); pol.setCheckerId(checkerId); pol.setCheckerDtStamp(now); pol.setOnceAuth("Y"); pol.setStatus("Active");
                    pol.setDraftPayloadJson(null);
                    appendPolicyHistory(pol, String.format(Locale.ROOT, "{\"event\":\"REGISTRATION_APPROVED\",\"status\":\"Active\",\"checkerId\":\"%s\",\"comments\":\"%s\",\"timestamp\":\"%s\"}", safe(checkerId), safe(comments), now));
                    insurancePolicyRepository.save(pol);
                    recalculatePolicyCollateralExposures(pol);
                    recordStructuredPolicyHistory(pol.getId(), "REGISTRATION_APPROVED", "Pending Approval", "Active", pol.getVersion(), checkerId, comments, task.getId(), null);
                }
                if ("POLICY_ENDORSEMENT".equalsIgnoreCase(task.getActionType())
                        || "POLICY_CASE_RESOLUTION".equalsIgnoreCase(task.getActionType())) {
                    recalculatePolicyCollateralExposures(pol);
                }
            }
        } else if ("Customer".equalsIgnoreCase(entityType)) {
            Customer cust = customerRepository.findById(entityId).or(() -> customerRepository.findFirstByCifIgnoreCase(entityId)).orElse(null);
            if (cust != null) {
                if (task.getActionType() != null && task.getActionType().startsWith("Maintain ")) {
                    if (cimsService != null) cimsService.applyMaintenanceApproval(task, checkerId);
                    finalEntityStatus = cust.getStatus();
                } else {
                    cust.setRecordStat("O"); cust.setAuthStat("A"); cust.setStatus("Active");
                    cust.setCheckerId(checkerId); cust.setCheckerDtStamp(now); cust.setOnceAuth("Y");
                    customerRepository.save(cust);
                }
            }
        } else if ("LoanCollateralLink".equalsIgnoreCase(entityType) || "CollateralFacilityLink".equalsIgnoreCase(entityType)
                || "Collateral Link".equalsIgnoreCase(entityType) || "Collateral-to-Loan Link".equalsIgnoreCase(entityType)
                || "COLLATERAL_LINK".equalsIgnoreCase(entityType) || "Link".equalsIgnoreCase(entityType)
                || "Relationship".equalsIgnoreCase(entityType)) {
            LoanCollateralLink link = loanCollateralLinkRepository.findById(entityId).orElse(null);
            if (link != null) {
                link.setStatus("Active"); link.setRelationshipStatus("Active");
                link.setAuthStat("A"); link.setRecordStat("O");
                link.setCheckerId(checkerId); link.setCheckerDtStamp(now);
                link.setDraftPayloadJson(null);
                loanCollateralLinkRepository.save(link);
                Collateral col = collateralRepository.findById(link.getCollateralId()).orElse(null);
                if (col != null) {
                    List<LoanCollateralLink> colLinks = loanCollateralLinkRepository.findByCollateralId(col.getId());
                    double totalAllocated = colLinks.stream().filter(LoanCollateralLink::isCapacityConsuming).mapToDouble(LoanCollateralLink::getAllocatedAmount).sum();
                    col.setCurrentAllocation(totalAllocated);
                    double nsv = col.getValuationAmount() * (1.0 - (col.getHaircut() / 100.0));
                    col.setUtilizationPercentage(nsv > 0 ? (totalAllocated / nsv) * 100.0 : 0.0);
                    collateralRepository.save(col);
                    exposureCalculationService.calculateExposureAndAdequacy(col.getId());
                }
            }
        } else if ("Document".equalsIgnoreCase(entityType) || "Ownership Document".equalsIgnoreCase(entityType) || "Collateral Document".equalsIgnoreCase(entityType)) {
            OwnershipDocument doc = ownershipDocumentRepository.findById(entityId).orElse(null);
            if (doc != null) {
                doc.setVerificationStatus("Verified");
                doc.setStatus("Active");
                ownershipDocumentRepository.save(doc);
                finalEntityStatus = "Verified";
            }
        } else if ("Exception".equalsIgnoreCase(entityType) || "Exception Request".equalsIgnoreCase(entityType) || "CimsException".equalsIgnoreCase(entityType)) {
            CimsException exc = cimsExceptionRepository.findById(entityId).orElse(null);
            if (exc != null) {
                exc.setStatus("Resolved");
                exc.setResolvedBy(checkerId);
                exc.setResolvedAt(now);
                exc.setResolutionNotes("[AUTHORIZED OVERRIDE - Approved by " + checkerId + " (" + checkerRole + ")]: " +
                        (comments != null && !comments.isBlank() ? comments : "Exception request approved"));
                cimsExceptionRepository.save(exc);
                finalEntityStatus = "Resolved";

                boolean otherExceptionsPending = cimsExceptionRepository
                        .findByEntityTypeAndEntityId(exc.getEntityType(), exc.getEntityId()).stream()
                        .filter(other -> !other.getId().equals(exc.getId()))
                        .anyMatch(other -> !isTerminalExceptionStatus(other.getStatus()));

                if (!otherExceptionsPending) {
                    resumeOrAdvanceNormalWorkflowAfterExceptions(task, exc, checkerId, comments, now);
                }
            }
        } else if ("Collateral Release".equalsIgnoreCase(entityType) || "CollateralReleaseRequest".equalsIgnoreCase(entityType) || "COLLATERAL_RELEASE".equalsIgnoreCase(entityType)) {
            if (earlyCollateralReleaseService != null) {
                earlyCollateralReleaseService.approveReleaseRequest(entityId, checkerId, checkerRole, comments);
            }
            finalEntityStatus = "Approved (Pending CBS Manual Update)";
        } else if ("Insurance Exception".equalsIgnoreCase(entityType) || "InsuranceException".equalsIgnoreCase(entityType) || "INSURANCE_EXCEPTION".equalsIgnoreCase(entityType)) {
            if (insuranceAdequacyService != null) {
                insuranceAdequacyService.approveException(entityId, checkerId, checkerRole, comments);
            }
            finalEntityStatus = "Approved";
        }
        return finalEntityStatus;
    }

    private void resumeOrAdvanceNormalWorkflowAfterExceptions(WorkflowTask excTask, CimsException exc,
                                                              String checkerId, String comments, String now) {
        WorkflowTask parent = null;
        if (excTask.getParentTaskId() != null && !excTask.getParentTaskId().isBlank()) {
            parent = workflowTaskRepository.findById(excTask.getParentTaskId()).orElse(null);
        }
        if (parent == null && exc.getEntityType() != null && exc.getEntityId() != null) {
            parent = workflowTaskRepository.findByEntityId(exc.getEntityId()).stream()
                    .filter(t -> exc.getEntityType().equalsIgnoreCase(t.getEntityType())
                            && "Pending Exception".equalsIgnoreCase(t.getStatus()))
                    .findFirst()
                    .orElse(null);
        }

        // Update entity back to Pending Approval while normal checker flow completes
        if ("Insurance Policy".equalsIgnoreCase(exc.getEntityType()) || "Policy".equalsIgnoreCase(exc.getEntityType())) {
            InsurancePolicy pol = findInsurancePolicy(exc.getEntityId());
            if (pol != null) {
                pol.setStatus("Pending Approval");
                pol.setAuthStat("U");
                pol.setRecordStat("U");
                appendPolicyHistory(pol, String.format(Locale.ROOT,
                        "{\"event\":\"EXCEPTION_APPROVED_TRANSACTION_RESUMED\",\"exceptionId\":\"%s\",\"checkerId\":\"%s\",\"comments\":\"%s\",\"timestamp\":\"%s\"}",
                        safe(exc.getId()), safe(checkerId), safe(comments), now));
                insurancePolicyRepository.save(pol);
            }
        } else if ("Collateral".equalsIgnoreCase(exc.getEntityType()) || "Collateral Asset".equalsIgnoreCase(exc.getEntityType())) {
            Collateral col = collateralRepository.findById(exc.getEntityId())
                    .or(() -> collateralRepository.findByCode(exc.getEntityId()))
                    .orElse(null);
            if (col != null) {
                col.setStatus("Pending Approval");
                col.setAuthStat("U");
                col.setRecordStat("U");
                collateralRepository.save(col);
            }
        } else if ("LoanCollateralLink".equalsIgnoreCase(exc.getEntityType()) || "Collateral Link".equalsIgnoreCase(exc.getEntityType())
                || "Collateral-to-Loan Link".equalsIgnoreCase(exc.getEntityType()) || "COLLATERAL_LINK".equalsIgnoreCase(exc.getEntityType())) {
            LoanCollateralLink link = loanCollateralLinkRepository.findById(exc.getEntityId()).orElse(null);
            if (link != null) {
                link.setStatus("Pending Approval");
                link.setRelationshipStatus("Pending Approval");
                link.setAuthStat("U");
                link.setRecordStat("U");
                loanCollateralLinkRepository.save(link);
            }
        }

        if (parent != null) {
            ApprovalHierarchyConfig parentCfg = resolveConfigForTask(parent, false);
            List<ApprovalWorkflowStage> stages = roleHierarchyService.resolveOrderedStages(parentCfg);
            if (stages.isEmpty()) return;

            int requestedOrder = parent.getResumeStageOrder() != null ? parent.getResumeStageOrder()
                    : (excTask.getResumeStageOrder() != null ? excTask.getResumeStageOrder() : 1);
            int resumeOrder = Math.max(1, Math.min(requestedOrder, stages.size()));
            ApprovalWorkflowStage stage = stages.get(resumeOrder - 1);
            String targetRole = stage.getApproverRole();
            String orgLevel = stage.getOrgLevel() != null && !stage.getOrgLevel().isBlank()
                    ? stage.getOrgLevel() : RoleHierarchyService.orgLevelForRole(targetRole);

            OriginContext origin = resolveOriginContext(
                    parent.getOriginBranch(), parent.getOriginDistrict(), parent.getOriginSegment(),
                    parent.getEntityType(), parent.getEntityId(), parent.getMakerId());
            ApproverResolution normalApprover = resolveApproverForStage(
                    targetRole, orgLevel, origin.branch, origin.district, origin.segment, parent.getMakerId());

            boolean requiresEsg = parent.isRequiresEsgReview() || resolveEntityRequiresEsgReview(
                    parent.getEntityType(), parent.getEntityId(), parent.getActionType(), false);
            parent.setOriginBranch(origin.branch);
            parent.setOriginDistrict(origin.district);
            parent.setOriginSegment(origin.segment);
            parent.setPreservedCheckerRole(targetRole);
            parent.setPreservedCheckerUserId(normalApprover.userId);
            parent.setPreservedCheckerName(normalApprover.displayName != null ? normalApprover.displayName : normalApprover.warning);
            parent.setPreservedStageOrder(resumeOrder);
            parent.setPreservedTotalStages(stages.size());
            parent.setPreservedStageName(stage.getStageName());
            parent.setStatus("Pending");

            if (requiresEsg && !"APPROVED".equalsIgnoreCase(parent.getEsgReviewStatus())) {
                ApproverResolution riskApprover = resolveApproverForStage(
                        "RISK", "HEAD_OFFICE", origin.branch, origin.district, origin.segment, parent.getMakerId());
                parent.setRequiresEsgReview(true);
                parent.setEsgReviewStatus("PENDING_RISK_REVIEW");
                parent.setCurrentStageOrder(0);
                parent.setTotalStages(stages.size());
                parent.setCurrentStageName("ESG Risk Review");
                parent.setCandidateRole("RISK");
                parent.setCandidateUserId(riskApprover.userId);
                parent.setAssignedApproverName(riskApprover.displayName != null ? riskApprover.displayName : riskApprover.warning);
                parent.setCurrentStep("ESG Risk Review (Risk Dept) (Resumed After Exception)");
                workflowTaskRepository.save(parent);

                recordHistory(parent.getId(), checkerId, "SYSTEM", "Exception Cleared", "Resumed",
                        "All linked exceptions approved; routed to ESG Risk Review prior to Stage " + resumeOrder + " (" + targetRole + ").", now);
            } else {
                parent.setCurrentStageOrder(resumeOrder);
                parent.setTotalStages(stages.size());
                parent.setCurrentStageName(stage.getStageName());
                parent.setCandidateRole(targetRole);
                parent.setCandidateUserId(normalApprover.userId);
                parent.setAssignedApproverName(normalApprover.displayName != null ? normalApprover.displayName : normalApprover.warning);
                parent.setCurrentStep("Stage " + resumeOrder + " of " + stages.size() + ": " + stage.getStageName() + " (Resumed After Exception)");
                workflowTaskRepository.save(parent);

                recordHistory(parent.getId(), checkerId, "SYSTEM", "Exception Cleared", "Resumed",
                        "All linked exceptions approved; resumed normal workflow at Stage " + resumeOrder + " (" + targetRole + ").", now);
            }
            return;
        }

        // Standalone fallback (if no parent task existed beforehand)
        if ("Insurance Policy".equalsIgnoreCase(exc.getEntityType()) || "Policy".equalsIgnoreCase(exc.getEntityType())) {
            submitToWorkflow("Insurance Policy", exc.getEntityId(), "POLICY_REGISTRATION",
                    excTask.getMakerId(), "Policy registration resumed following exception approval: " + comments, null);
        } else if ("Collateral".equalsIgnoreCase(exc.getEntityType()) || "Collateral Asset".equalsIgnoreCase(exc.getEntityType())) {
            submitToWorkflow("Collateral", exc.getEntityId(), "COLLATERAL_REGISTRATION",
                    excTask.getMakerId(), "Collateral registration resumed following exception approval: " + comments, excTask.getPayloadDiffJson());
        } else if ("LoanCollateralLink".equalsIgnoreCase(exc.getEntityType()) || "Collateral Link".equalsIgnoreCase(exc.getEntityType())
                || "Collateral-to-Loan Link".equalsIgnoreCase(exc.getEntityType()) || "COLLATERAL_LINK".equalsIgnoreCase(exc.getEntityType())) {
            submitToWorkflow("LoanCollateralLink", exc.getEntityId(), "LINK_CREATION",
                    excTask.getMakerId(), "Facility-collateral linking resumed following exception approval: " + comments, excTask.getPayloadDiffJson());
        }
    }

    @Transactional
    public WorkflowActionResultDto returnWorkflowTask(String taskId, String checkerId, String checkerRole, String comments) {
        if (comments == null || comments.trim().isEmpty()) {
            throw new IllegalArgumentException("Correction comments are mandatory when returning a transaction.");
        }

        WorkflowTask task = workflowTaskRepository.findById(taskId)
                .orElseThrow(() -> new IllegalArgumentException("Workflow task not found: " + taskId));

        User checker = workflowAuthService.assertCanApprove(checkerId, taskId);
        checkerId = checker.getUsername() != null && !checker.getUsername().isBlank()
                ? checker.getUsername() : (checker.getId() != null ? checker.getId() : checkerId);
        checkerRole = RoleHierarchyService.canonicalRole(checker.getRole());

        String now = LocalDateTime.now().toString();
        String entityType = task.getEntityType();
        String entityId = task.getEntityId();

        if ("Collateral".equalsIgnoreCase(entityType)) {
            Collateral col = findCollateral(entityId);
            if (col != null) {
                if ("COLLATERAL_ENRICHMENT".equalsIgnoreCase(task.getActionType())) {
                    col.setEnrichmentStatus("RETURNED");
                    col.setCheckerId(checkerId);
                    col.setCheckerDtStamp(now);
                    if (provenanceLogRepository != null) {
                        CbsCollateralProvenanceLog returnLog = new CbsCollateralProvenanceLog();
                        returnLog.setId("prov-" + UUID.randomUUID().toString().substring(0, 8));
                        returnLog.setCollateralId(col.getId());
                        returnLog.setFieldName("ENRICHMENT_RETURN");
                        returnLog.setPreviousCbaimsValue("PENDING_CHECKER");
                        returnLog.setNewCbaimsValue("RETURNED");
                        returnLog.setChangeReason(comments);
                        returnLog.setChangedBy(checkerId);
                        returnLog.setChangedAt(now);
                        provenanceLogRepository.save(returnLog);
                    }
                    if (collateralDataQualityService != null) {
                        var findings = collateralDataQualityService.evaluateDataQuality(col);
                        col.setDataQualityStatus(collateralDataQualityService.calculateRecordQualityStatus(col, findings));
                    }
                } else if ("COLLATERAL_RELEASE".equalsIgnoreCase(task.getActionType())) {
                    String relId = col.getActiveReleaseRequestId();
                    if (relId != null && !relId.isBlank() && collateralReleaseRequestRepository != null) {
                        CollateralReleaseRequest rel = collateralReleaseRequestRepository.findById(relId).orElse(null);
                        if (rel != null) {
                            rel.setStatus("RETURNED");
                            rel.setApproverId(checkerId);
                            rel.setDecisionDate(now);
                            rel.setDecisionComments(comments);
                            collateralReleaseRequestRepository.save(rel);
                        }
                    }
                    col.setActiveReleaseRequestId(null);
                    col.setAuthStat("A");
                    col.setRecordStat("O");
                    col.setStatus("Active");
                } else if ((task.getActionType() != null && task.getActionType().startsWith("Maintain "))
                        || "Change Collateral Ownership".equalsIgnoreCase(task.getActionType())) {
                    col.setAuthStat("A");
                    col.setRecordStat("O");
                } else {
                    col.setAuthStat("U");
                    col.setRecordStat("U");
                    col.setStatus("Draft");
                    for (LoanCollateralLink link : loanCollateralLinkRepository.findByCollateralId(col.getId())) {
                        if ("Pending Approval".equalsIgnoreCase(link.getStatus())) {
                            link.setStatus("Draft"); link.setAuthStat("U"); link.setRecordStat("U");
                            loanCollateralLinkRepository.save(link);
                        }
                    }
                }
                collateralRepository.save(col);
            }
        } else if ("Customer".equalsIgnoreCase(entityType)) {
            Customer cust = customerRepository.findById(entityId).or(() -> customerRepository.findFirstByCifIgnoreCase(entityId)).orElse(null);
            if (cust != null) {
                if (task.getActionType() != null && task.getActionType().startsWith("Maintain ")) {
                    cust.setAuthStat("A"); cust.setRecordStat("O");
                } else {
                    cust.setAuthStat("R"); cust.setRecordStat("R"); cust.setStatus("Rejected");
                }
                customerRepository.save(cust);
            }
        } else if ("Insurance Policy".equalsIgnoreCase(entityType) || "Insurance".equalsIgnoreCase(entityType) || "Policy".equalsIgnoreCase(entityType)) {
            InsurancePolicy pol = findInsurancePolicy(entityId);
            if (pol != null) {
                String prevStatus = pol.getStatus();
                String action = task.getActionType();
                if ("POLICY_CANCELLATION".equalsIgnoreCase(action) || "POLICY_CLOSURE".equalsIgnoreCase(action)
                        || "POLICY_AMENDMENT".equalsIgnoreCase(action) || "POLICY_REOPEN".equalsIgnoreCase(action)
                        || "POLICY_ENDORSEMENT".equalsIgnoreCase(action)) {
                    String fallback = "POLICY_REOPEN".equalsIgnoreCase(action) ? "Closed" : "Active";
                    String restored = extractPreviousPolicyStatus(pol, task, fallback);
                    pol.setStatus(restored);
                    pol.setAuthStat("A");
                    pol.setRecordStat("O");
                    if ("POLICY_AMENDMENT".equalsIgnoreCase(action)) {
                        pol.setDraftPayloadJson(null);
                    }
                    pol.setRenewalCaseStatus("NONE");
                    pol.setRenewalActionType(null);
                    if ("POLICY_ENDORSEMENT".equalsIgnoreCase(action)) {
                        for (PolicyEndorsement end : policyEndorsementRepository.findByPolicyId(pol.getId())) {
                            if ("Pending".equalsIgnoreCase(end.getRecordStat()) || "U".equalsIgnoreCase(end.getRecordStat())) {
                                end.setRecordStat("Returned");
                                end.setAuthStat("U");
                                policyEndorsementRepository.save(end);
                            }
                        }
                    }
                } else if ("POLICY_CASE_RESOLUTION".equalsIgnoreCase(action)) {
                    pol.setRenewalCaseStatus("NONE");
                    pol.setRenewalActionType(null);
                    pol.setAuthStat("A");
                    pol.setRecordStat("O");
                } else {
                    pol.setAuthStat("U"); pol.setRecordStat("U"); pol.setStatus("Draft");
                }
                insurancePolicyRepository.save(pol);
                recordStructuredPolicyHistory(pol.getId(), "POLICY_RETURNED", prevStatus, pol.getStatus(), pol.getVersion(), checkerId, comments, task.getId(), null);
            }
        } else if ("Exception".equalsIgnoreCase(entityType) || "Exception Request".equalsIgnoreCase(entityType) || "CimsException".equalsIgnoreCase(entityType)) {
            CimsException exc = cimsExceptionRepository.findById(entityId).orElse(null);
            if (exc != null) {
                exc.setStatus("Returned");
                exc.setResolutionNotes("Returned for correction by " + checkerId + ": " + comments);
                cimsExceptionRepository.save(exc);
                if ("Insurance Policy".equalsIgnoreCase(exc.getEntityType()) || "Policy".equalsIgnoreCase(exc.getEntityType())) {
                    InsurancePolicy pol = findInsurancePolicy(exc.getEntityId());
                    if (pol != null) {
                        pol.setStatus("Draft"); pol.setAuthStat("U"); pol.setRecordStat("U");
                        appendPolicyHistory(pol, String.format(Locale.ROOT, "{\"event\":\"EXCEPTION_RETURNED_FOR_CORRECTION\",\"exceptionId\":\"%s\",\"checkerId\":\"%s\",\"comments\":\"%s\",\"timestamp\":\"%s\"}", safe(exc.getId()), safe(checkerId), safe(comments), now));
                        insurancePolicyRepository.save(pol);
                    }
                } else if ("Collateral".equalsIgnoreCase(exc.getEntityType()) || "Collateral Asset".equalsIgnoreCase(exc.getEntityType())) {
                    Collateral col = collateralRepository.findById(exc.getEntityId()).or(() -> collateralRepository.findByCode(exc.getEntityId())).orElse(null);
                    if (col != null) {
                        col.setStatus("Draft"); col.setAuthStat("U"); col.setRecordStat("U");
                        collateralRepository.save(col);
                    }
                } else if ("LoanCollateralLink".equalsIgnoreCase(exc.getEntityType()) || "Collateral Link".equalsIgnoreCase(exc.getEntityType())
                        || "Collateral-to-Loan Link".equalsIgnoreCase(exc.getEntityType()) || "COLLATERAL_LINK".equalsIgnoreCase(exc.getEntityType())) {
                    LoanCollateralLink link = loanCollateralLinkRepository.findById(exc.getEntityId()).orElse(null);
                    if (link != null) {
                        link.setStatus("Draft"); link.setRelationshipStatus("Draft");
                        link.setAuthStat("U"); link.setRecordStat("U");
                        loanCollateralLinkRepository.save(link);
                    }
                }
            }
            if (task.getParentTaskId() != null && !task.getParentTaskId().isBlank()) {
                workflowTaskRepository.findById(task.getParentTaskId()).ifPresent(parent -> {
                    if ("Pending Exception".equalsIgnoreCase(parent.getStatus())) {
                        parent.setStatus("Returned");
                        parent.setCurrentStep("Returned to Maker (" + exc.getExceptionType() + ")");
                        parent.setRemarks(comments);
                        workflowTaskRepository.save(parent);
                    }
                });
            }
        } else if ("LoanCollateralLink".equalsIgnoreCase(entityType) || "Collateral Link".equalsIgnoreCase(entityType)
                || "Collateral-to-Loan Link".equalsIgnoreCase(entityType) || "COLLATERAL_LINK".equalsIgnoreCase(entityType)
                || "Link".equalsIgnoreCase(entityType) || "Relationship".equalsIgnoreCase(entityType)) {
            LoanCollateralLink link = loanCollateralLinkRepository.findById(entityId).orElse(null);
            if (link != null) {
                link.setStatus("Draft"); link.setRelationshipStatus("Draft");
                link.setAuthStat("U"); link.setRecordStat("U");
                loanCollateralLinkRepository.save(link);
            }
        } else if ("Collateral Release".equalsIgnoreCase(entityType) || "CollateralReleaseRequest".equalsIgnoreCase(entityType) || "COLLATERAL_RELEASE".equalsIgnoreCase(entityType)) {
            if (earlyCollateralReleaseService != null) {
                earlyCollateralReleaseService.returnReleaseRequest(entityId, checkerId, checkerRole, comments);
            }
        } else if ("Insurance Exception".equalsIgnoreCase(entityType) || "InsuranceException".equalsIgnoreCase(entityType) || "INSURANCE_EXCEPTION".equalsIgnoreCase(entityType)) {
            if (insuranceAdequacyService != null) {
                insuranceAdequacyService.returnException(entityId, checkerId, checkerRole, comments);
            }
        }

        String stageName = task.getCurrentStageName() != null && !task.getCurrentStageName().isBlank() ? task.getCurrentStageName() : "Checker Review";
        boolean wasEsgStage = task.isRequiresEsgReview() && "PENDING_RISK_REVIEW".equalsIgnoreCase(task.getEsgReviewStatus());
        if (wasEsgStage) {
            task.setEsgReviewStatus("RETURNED_TO_MAKER");
            task.setEsgReviewedBy(checkerId);
            task.setEsgReviewedAt(now);
            task.setEsgReviewComments(comments);
            stageName = "ESG Risk Review";
        }
        task.setStatus("Returned");
        task.setCurrentStep("Returned to Maker (" + stageName + ")");
        task.setRemarks(comments);
        workflowTaskRepository.save(task);

        recordHistory(task.getId(), checkerId, checkerRole, stageName, "Returned", comments, now);

        createAuditLog(checkerId, checkerRole, wasEsgStage ? "WORKFLOW_ESG_RETURN" : "WORKFLOW_RETURN", entityType, entityId, "status", "Pending", "Returned",
                "Returned to maker for corrections (" + stageName + "): " + comments);

        notifyMakerDecision(task, checkerId, checkerRole, "WORKFLOW_DECISION_RETURNED", "Returned", comments);

        WorkflowActionResultDto res = new WorkflowActionResultDto(true, "Transaction returned to maker for correction.");
        res.setWorkflowTaskId(taskId);
        res.setEntityType(entityType);
        res.setEntityId(entityId);
        res.setAction("RETURN");
        res.setEntityStatus("Draft");
        res.setWorkflowStatus("Returned");
        invalidateDashboardCache();
        return res;
    }

    @Transactional
    public WorkflowActionResultDto rejectWorkflowTask(String taskId, String checkerId, String checkerRole, String comments) {
        if (comments == null || comments.trim().isEmpty()) {
            throw new IllegalArgumentException("Rejection comments are mandatory when rejecting a transaction.");
        }

        WorkflowTask task = workflowTaskRepository.findById(taskId)
                .orElseThrow(() -> new IllegalArgumentException("Workflow task not found: " + taskId));

        User checker = workflowAuthService.assertCanApprove(checkerId, taskId);
        checkerId = checker.getUsername() != null && !checker.getUsername().isBlank()
                ? checker.getUsername() : (checker.getId() != null ? checker.getId() : checkerId);
        checkerRole = RoleHierarchyService.canonicalRole(checker.getRole());

        // Per ESG Risk Review business rules (#4): if RISK rejects during the ESG Risk Review stage,
        // return the request to the original maker for correction & resubmission instead of permanently killing it.
        if (task.isRequiresEsgReview() && "PENDING_RISK_REVIEW".equalsIgnoreCase(task.getEsgReviewStatus())) {
            return returnWorkflowTask(taskId, checkerId, checkerRole, "ESG Risk Review Rejected -> Returned for Correction: " + comments);
        }

        String now = LocalDateTime.now().toString();
        String entityType = task.getEntityType();
        String entityId = task.getEntityId();

        if ("Collateral".equalsIgnoreCase(entityType)) {
            Collateral col = findCollateral(entityId);
            if (col != null) {
                if ("COLLATERAL_ENRICHMENT".equalsIgnoreCase(task.getActionType())) {
                    col.setEnrichmentStatus("REJECTED");
                    col.setCheckerId(checkerId);
                    col.setCheckerDtStamp(now);
                    if (provenanceLogRepository != null) {
                        CbsCollateralProvenanceLog rejectLog = new CbsCollateralProvenanceLog();
                        rejectLog.setId("prov-" + UUID.randomUUID().toString().substring(0, 8));
                        rejectLog.setCollateralId(col.getId());
                        rejectLog.setFieldName("ENRICHMENT_REJECT");
                        rejectLog.setPreviousCbaimsValue("PENDING_CHECKER");
                        rejectLog.setNewCbaimsValue("REJECTED");
                        rejectLog.setChangeReason(comments);
                        rejectLog.setChangedBy(checkerId);
                        rejectLog.setChangedAt(now);
                        provenanceLogRepository.save(rejectLog);
                    }
                    if (collateralDataQualityService != null) {
                        var findings = collateralDataQualityService.evaluateDataQuality(col);
                        col.setDataQualityStatus(collateralDataQualityService.calculateRecordQualityStatus(col, findings));
                    }
                    collateralRepository.save(col);
                } else if ("COLLATERAL_RELEASE".equalsIgnoreCase(task.getActionType())) {
                    String relId = col.getActiveReleaseRequestId();
                    if (relId != null && !relId.isBlank() && collateralReleaseRequestRepository != null) {
                        CollateralReleaseRequest rel = collateralReleaseRequestRepository.findById(relId).orElse(null);
                        if (rel != null) {
                            rel.setStatus("REJECTED");
                            rel.setApproverId(checkerId);
                            rel.setDecisionDate(now);
                            rel.setDecisionComments(comments);
                            collateralReleaseRequestRepository.save(rel);
                        }
                    }
                    col.setActiveReleaseRequestId(null);
                    col.setAuthStat("A");
                    col.setRecordStat("O");
                    col.setStatus("Active");
                    collateralRepository.save(col);
                } else {
                    col.setAuthStat("R"); col.setRecordStat("R"); col.setStatus("Rejected");
                    collateralRepository.save(col);
                    for (LoanCollateralLink link : loanCollateralLinkRepository.findByCollateralId(col.getId())) {
                        if ("Pending Approval".equalsIgnoreCase(link.getStatus())) {
                            link.setStatus("Rejected"); link.setAuthStat("R"); link.setRecordStat("R");
                            link.setCheckerId(checkerId); link.setCheckerDtStamp(now);
                            loanCollateralLinkRepository.save(link);
                        }
                    }
                }
            }
        } else if ("Insurance Policy".equalsIgnoreCase(entityType) || "Insurance".equalsIgnoreCase(entityType) || "Policy".equalsIgnoreCase(entityType)) {
            InsurancePolicy pol = findInsurancePolicy(entityId);
            if (pol != null) {
                String prevStatus = pol.getStatus();
                if ("POLICY_CANCELLATION".equalsIgnoreCase(task.getActionType()) || "POLICY_CLOSURE".equalsIgnoreCase(task.getActionType())) {
                    String restoredStatus = extractPreviousPolicyStatus(pol, task, "Active");
                    pol.setStatus(restoredStatus); pol.setAuthStat("A"); pol.setRecordStat("O"); pol.setRenewalCaseStatus("NONE");
                } else if ("POLICY_REOPEN".equalsIgnoreCase(task.getActionType())) {
                    String restoredStatus = extractPreviousPolicyStatus(pol, task, "Closed");
                    pol.setStatus(restoredStatus); pol.setAuthStat("A"); pol.setRecordStat("O"); pol.setRenewalCaseStatus("NONE");
                } else if ("POLICY_AMENDMENT".equalsIgnoreCase(task.getActionType())) {
                    String restoredStatus = extractPreviousPolicyStatus(pol, task, "Active");
                    pol.setStatus(restoredStatus); pol.setAuthStat("A"); pol.setRecordStat("O");
                    pol.setDraftPayloadJson(null); pol.setRenewalCaseStatus("NONE"); pol.setRenewalActionType(null);
                } else if ("POLICY_ENDORSEMENT".equalsIgnoreCase(task.getActionType())) {
                    String restoredStatus = extractPreviousPolicyStatus(pol, task, prevStatus != null && !"Pending Approval".equalsIgnoreCase(prevStatus) ? prevStatus : "Active");
                    pol.setStatus(restoredStatus); pol.setAuthStat("A"); pol.setRecordStat("O");
                    if ("ENDORSEMENT_PENDING".equalsIgnoreCase(pol.getRenewalCaseStatus())) {
                        pol.setRenewalCaseStatus("NONE");
                    }
                    int approvedCount = 0;
                    for (PolicyEndorsement end : policyEndorsementRepository.findByPolicyId(pol.getId())) {
                        if ("Pending".equalsIgnoreCase(end.getRecordStat()) || "U".equalsIgnoreCase(end.getRecordStat())) {
                            end.setRecordStat("R"); end.setAuthStat("R"); end.setCheckerId(checkerId); end.setCheckerDtStamp(now);
                            policyEndorsementRepository.save(end);
                        }
                        if (!"R".equalsIgnoreCase(end.getRecordStat()) && !"Returned".equalsIgnoreCase(end.getRecordStat()) && !"U".equalsIgnoreCase(end.getRecordStat())) {
                            approvedCount++;
                        }
                    }
                    pol.setEndorsementCount(approvedCount);
                } else if ("POLICY_CASE_RESOLUTION".equalsIgnoreCase(task.getActionType())) {
                    pol.setRenewalCaseStatus("OVERDUE_REJECTED"); pol.setAuthStat("A"); pol.setRecordStat("O");
                } else {
                    pol.setAuthStat("R"); pol.setRecordStat("R"); pol.setStatus("Rejected");
                    if ("POLICY_RENEWAL".equalsIgnoreCase(task.getActionType()) || "POLICY_REPLACEMENT".equalsIgnoreCase(task.getActionType())) {
                        String prevId = pol.getRenewedFromPolicyId() != null ? pol.getRenewedFromPolicyId()
                                : (pol.getReplacesPolicyId() != null ? pol.getReplacesPolicyId() : pol.getPreviousPolicyId());
                        if (prevId != null && !prevId.isBlank()) {
                            InsurancePolicy old = findInsurancePolicy(prevId);
                            if (old != null && ("PENDING_RENEWAL".equalsIgnoreCase(old.getRenewalCaseStatus()) || "PENDING_REPLACEMENT".equalsIgnoreCase(old.getRenewalCaseStatus()))) {
                                old.setRenewalCaseStatus("NONE");
                                old.setRenewalActionType(null);
                                insurancePolicyRepository.save(old);
                            }
                        }
                    }
                }
                appendPolicyHistory(pol, String.format(Locale.ROOT, "{\"event\":\"REJECTED\",\"previousStatus\":\"%s\",\"newStatus\":\"%s\",\"checkerId\":\"%s\",\"comments\":\"%s\",\"timestamp\":\"%s\"}", safe(prevStatus), safe(pol.getStatus()), safe(checkerId), safe(comments), now));
                insurancePolicyRepository.save(pol);
                recordStructuredPolicyHistory(pol.getId(), "POLICY_REJECTED", prevStatus, pol.getStatus(), pol.getVersion(), checkerId, comments, task.getId(), null);
            }
        } else if ("Customer".equalsIgnoreCase(entityType)) {
            Customer cust = customerRepository.findById(entityId).or(() -> customerRepository.findFirstByCifIgnoreCase(entityId)).orElse(null);
            if (cust != null) {
                cust.setAuthStat("R"); cust.setRecordStat("R"); cust.setStatus("Rejected");
                customerRepository.save(cust);
            }
        } else if ("Exception".equalsIgnoreCase(entityType) || "Exception Request".equalsIgnoreCase(entityType) || "CimsException".equalsIgnoreCase(entityType)) {
            CimsException exc = cimsExceptionRepository.findById(entityId).orElse(null);
            if (exc != null) {
                exc.setStatus("Rejected");
                exc.setResolvedBy(checkerId);
                exc.setResolvedAt(now);
                exc.setResolutionNotes("Exception rejected by management: " + comments);
                cimsExceptionRepository.save(exc);

                cancelSiblingExceptionTasks(exc, checkerId, now);

                if ("Insurance Policy".equalsIgnoreCase(exc.getEntityType()) || "Policy".equalsIgnoreCase(exc.getEntityType())) {
                    InsurancePolicy pol = findInsurancePolicy(exc.getEntityId());
                    if (pol != null) {
                        pol.setStatus("Draft"); pol.setAuthStat("U"); pol.setRecordStat("U");
                        appendPolicyHistory(pol, String.format(Locale.ROOT, "{\"event\":\"EXCEPTION_REJECTED_RETURNED_TO_MAKER\",\"exceptionId\":\"%s\",\"checkerId\":\"%s\",\"comments\":\"%s\",\"timestamp\":\"%s\"}", safe(exc.getId()), safe(checkerId), safe(comments), now));
                        insurancePolicyRepository.save(pol);
                    }
                } else if ("Collateral".equalsIgnoreCase(exc.getEntityType()) || "Collateral Asset".equalsIgnoreCase(exc.getEntityType())) {
                    Collateral col = collateralRepository.findById(exc.getEntityId()).or(() -> collateralRepository.findByCode(exc.getEntityId())).orElse(null);
                    if (col != null) {
                        col.setStatus("Draft"); col.setAuthStat("U"); col.setRecordStat("U");
                        collateralRepository.save(col);
                    }
                } else if ("LoanCollateralLink".equalsIgnoreCase(exc.getEntityType()) || "Collateral Link".equalsIgnoreCase(exc.getEntityType())
                        || "Collateral-to-Loan Link".equalsIgnoreCase(exc.getEntityType()) || "COLLATERAL_LINK".equalsIgnoreCase(exc.getEntityType())) {
                    LoanCollateralLink link = loanCollateralLinkRepository.findById(exc.getEntityId()).orElse(null);
                    if (link != null) {
                        link.setStatus("Rejected"); link.setRelationshipStatus("Rejected");
                        link.setAuthStat("R"); link.setRecordStat("R");
                        link.setCheckerId(checkerId); link.setCheckerDtStamp(now);
                        loanCollateralLinkRepository.save(link);
                    }
                }
            }
            if (task.getParentTaskId() != null && !task.getParentTaskId().isBlank()) {
                workflowTaskRepository.findById(task.getParentTaskId()).ifPresent(parent -> {
                    if ("Pending Exception".equalsIgnoreCase(parent.getStatus())) {
                        parent.setStatus("Rejected");
                        parent.setCompletedAt(now);
                        parent.setCurrentStep("Rejected (Exception Rejected)");
                        parent.setRemarks("Linked exception rejected: " + comments);
                        workflowTaskRepository.save(parent);
                    }
                });
            }
        } else if ("LoanCollateralLink".equalsIgnoreCase(entityType) || "Collateral Link".equalsIgnoreCase(entityType)
                || "Collateral-to-Loan Link".equalsIgnoreCase(entityType) || "COLLATERAL_LINK".equalsIgnoreCase(entityType)
                || "Link".equalsIgnoreCase(entityType) || "Relationship".equalsIgnoreCase(entityType)) {
            LoanCollateralLink link = loanCollateralLinkRepository.findById(entityId).orElse(null);
            if (link != null) {
                link.setStatus("Rejected"); link.setRelationshipStatus("Rejected");
                link.setAuthStat("R"); link.setRecordStat("R");
                link.setCheckerId(checkerId); link.setCheckerDtStamp(now);
                loanCollateralLinkRepository.save(link);
            }
        } else if ("Collateral Release".equalsIgnoreCase(entityType) || "CollateralReleaseRequest".equalsIgnoreCase(entityType) || "COLLATERAL_RELEASE".equalsIgnoreCase(entityType)) {
            if (earlyCollateralReleaseService != null) {
                earlyCollateralReleaseService.rejectReleaseRequest(entityId, checkerId, checkerRole, comments);
            }
        } else if ("Insurance Exception".equalsIgnoreCase(entityType) || "InsuranceException".equalsIgnoreCase(entityType) || "INSURANCE_EXCEPTION".equalsIgnoreCase(entityType)) {
            if (insuranceAdequacyService != null) {
                insuranceAdequacyService.rejectException(entityId, checkerId, checkerRole, comments);
            }
        }

        String stageName = task.getCurrentStageName() != null && !task.getCurrentStageName().isBlank() ? task.getCurrentStageName() : "Checker Review";
        task.setStatus("Rejected");
        task.setCompletedAt(now);
        task.setCurrentStep("Rejected");
        task.setRemarks(comments);
        workflowTaskRepository.save(task);

        recordHistory(task.getId(), checkerId, checkerRole, stageName, "Rejected", comments, now);

        createAuditLog(checkerId, checkerRole, "WORKFLOW_REJECT", entityType, entityId, "status", "Pending", "Rejected",
                "Permanently rejected transaction: " + comments);

        notifyMakerDecision(task, checkerId, checkerRole, "WORKFLOW_DECISION_REJECTED", "Rejected", comments);

        WorkflowActionResultDto res = new WorkflowActionResultDto(true, "Transaction rejected permanently.");
        res.setWorkflowTaskId(taskId);
        res.setEntityType(entityType);
        res.setEntityId(entityId);
        res.setAction("REJECT");
        res.setEntityStatus("Rejected");
        res.setWorkflowStatus("Rejected");
        invalidateDashboardCache();
        return res;
    }

    /**
     * Continues an existing returned workflow task without creating a duplicate task,
     * preserving history, entity linkages, and routing from the configured Stage 1 checker.
     */
    @Transactional
    public WorkflowActionResultDto resubmitTask(String taskId, String makerId, String updatedRemarks) {
        WorkflowTask task = workflowTaskRepository.findById(taskId)
                .orElseThrow(() -> new IllegalStateException("Workflow task not found: " + taskId));
        if (!"Returned".equalsIgnoreCase(task.getStatus())) {
            throw new IllegalStateException("Only returned tasks can be resubmitted.");
        }
        User actor = authorizationScopeService != null ? authorizationScopeService.currentUser() : null;
        if (actor == null && makerId != null && !makerId.isBlank()) {
            actor = workflowAuthService.findUser(makerId);
        }
        String effectiveMakerId = resolveEffectiveMakerId(actor, makerId);
        if (actor != null && !workflowAuthService.isSamePerson(task.getMakerId(), actor)) {
            throw new IllegalStateException("Only the original maker (" + task.getMakerId() + ") can resubmit this returned task.");
        } else if (actor == null && !workflowAuthService.normalizeIdentity(task.getMakerId()).equals(workflowAuthService.normalizeIdentity(effectiveMakerId))) {
            throw new IllegalStateException("Only the original maker can resubmit this returned task.");
        }

        String now = LocalDateTime.now().toString();
        boolean isExceptionTask = "EXCEPTION".equalsIgnoreCase(task.getWorkflowKind())
                || "CimsException".equalsIgnoreCase(task.getEntityType())
                || "Exception".equalsIgnoreCase(task.getEntityType());
        ApprovalHierarchyConfig cfg = resolveConfigForTask(task, isExceptionTask);
        List<ApprovalWorkflowStage> stages = roleHierarchyService.resolveOrderedStages(cfg);
        if (stages.isEmpty()) {
            throw new IllegalStateException("Configured workflow has no active stages for resubmission.");
        }

        ApprovalWorkflowStage stage1 = stages.get(0);
        String candidateRole = (task.getPreservedCheckerRole() != null && !task.getPreservedCheckerRole().isBlank())
                ? task.getPreservedCheckerRole()
                : stage1.getApproverRole();
        String orgLevel = stage1.getOrgLevel() != null && !stage1.getOrgLevel().isBlank()
                ? stage1.getOrgLevel() : RoleHierarchyService.orgLevelForRole(candidateRole);
        OriginContext origin = resolveOriginContext(
                task.getOriginBranch(), task.getOriginDistrict(), task.getOriginSegment(),
                task.getEntityType(), task.getEntityId(), effectiveMakerId);
        ApproverResolution normalApprover = resolveApproverForStage(
                candidateRole, orgLevel, origin.branch, origin.district, origin.segment, effectiveMakerId);

        if (!isMaintenanceAction(task.getActionType())) {
            if (isExceptionTask) {
                cimsExceptionRepository.findById(task.getEntityId()).ifPresent(exc -> {
                    exc.setStatus("Pending Exception Approval");
                    exc.setAssignedToRole(candidateRole);
                    cimsExceptionRepository.save(exc);
                });
            } else {
                updateEntityToPendingState(task.getEntityType(), task.getEntityId(), task.getActionType(), effectiveMakerId, now);
            }
        }

        boolean requiresEsg = !isExceptionTask && resolveEntityRequiresEsgReview(
                task.getEntityType(), task.getEntityId(), task.getActionType(), task.isRequiresEsgReview());

        task.setWorkflowConfigId(cfg.getId());
        task.setStatus("Pending");
        task.setOriginBranch(origin.branch);
        task.setOriginDistrict(origin.district);
        task.setOriginSegment(origin.segment);
        task.setPreservedCheckerRole(candidateRole);
        task.setPreservedCheckerUserId(normalApprover.userId);
        task.setPreservedCheckerName(normalApprover.displayName != null ? normalApprover.displayName : normalApprover.warning);
        task.setPreservedStageOrder(1);
        task.setPreservedTotalStages(stages.size());
        task.setPreservedStageName(stage1.getStageName());

        ApproverResolution activeApprover = normalApprover;
        if (requiresEsg) {
            ApproverResolution riskApprover = resolveApproverForStage(
                    "RISK", "HEAD_OFFICE", origin.branch, origin.district, origin.segment, effectiveMakerId);
            task.setRequiresEsgReview(true);
            task.setEsgReviewStatus("PENDING_RISK_REVIEW");
            task.setEsgReviewedBy(null);
            task.setEsgReviewedAt(null);
            task.setEsgReviewComments(null);
            task.setCurrentStageOrder(0);
            task.setTotalStages(stages.size());
            task.setCurrentStageName("ESG Risk Review");
            task.setCandidateRole("RISK");
            task.setCandidateUserId(riskApprover.userId);
            task.setAssignedApproverName(riskApprover.displayName != null ? riskApprover.displayName : riskApprover.warning);
            task.setCurrentStep("ESG Risk Review (Risk Dept) (Resubmitted)");
            activeApprover = riskApprover;
        } else {
            task.setRequiresEsgReview(false);
            task.setEsgReviewStatus("NOT_REQUIRED");
            task.setCurrentStageOrder(1);
            task.setTotalStages(stages.size());
            task.setCurrentStageName(stage1.getStageName());
            task.setCandidateRole(candidateRole);
            task.setCandidateUserId(normalApprover.userId);
            task.setAssignedApproverName(normalApprover.displayName != null ? normalApprover.displayName : normalApprover.warning);
            task.setCurrentStep(formatStageStep(isExceptionTask, 1, stages.size(), stage1.getStageName(), true));
        }
        task.setCompletedAt(null);
        task.setSubmittedAt(now);
        if (updatedRemarks != null && !updatedRemarks.isBlank()) {
            task.setRemarks(updatedRemarks);
        }
        workflowTaskRepository.save(task);

        recordHistory(task.getId(), effectiveMakerId,
                actor != null ? RoleHierarchyService.canonicalRole(actor.getRole()) : "RO",
                "Maker Correction", "Resubmitted",
                (task.getRemarks() != null ? task.getRemarks() : "Resubmitted after correction")
                        + (requiresEsg ? " [ESG Risk Review Re-applied]" : ""),
                now);

        createAuditLog(effectiveMakerId, actor != null ? actor.getRole() : "RO",
                "RESUBMIT_WORKFLOW_TASK", task.getEntityType(), task.getEntityId(),
                "Status", "Returned", "Pending",
                requiresEsg ? "Resubmitted after correction; routed to ESG Risk Review prior to Checker " + candidateRole
                        : "Resubmitted after maker correction");

        WorkflowActionResultDto res = new WorkflowActionResultDto(true,
                requiresEsg ? "Task resubmitted for ESG Risk Review (Risk Dept) prior to configured checker."
                        : "Task resubmitted to configured checker.");
        res.setWorkflowTaskId(taskId);
        res.setEntityType(task.getEntityType());
        res.setEntityId(task.getEntityId());
        res.setAction("RESUBMIT");
        res.setEntityStatus("Pending Approval");
        res.setWorkflowStatus("Pending");
        res.setCandidateRole(task.getCandidateRole());
        res.setCandidateUserId(activeApprover.userId);
        res.setAssignedApproverName(task.getAssignedApproverName());
        res.setCurrentStageOrder(task.getCurrentStageOrder());
        res.setTotalStages(stages.size());
        res.setAssignmentWarning(activeApprover.warning);
        return res;
    }

    private ApproverResolution resolveApproverForStage(String role, String orgLevel, String originBranch,
                                                       String originDistrict, String originSegment, String excludeMakerId) {
        ApproverResolution res = new ApproverResolution();
        if (userRepository == null) return res;
        List<String> targetRoles = RoleHierarchyService.parseRoles(role);
        String canonicalTarget = targetRoles.isEmpty() ? RoleHierarchyService.canonicalRole(role) : String.join(",", targetRoles);
        List<User> activeUsers = userRepository.findAll().stream()
                .filter(User::isActive)
                .filter(u -> u.getRole() != null && targetRoles.contains(RoleHierarchyService.canonicalRole(u.getRole())))
                .filter(u -> excludeMakerId == null || !workflowAuthService.isSamePerson(excludeMakerId, u))
                .toList();

        if (targetRoles.size() > 1) {
            List<User> eligible = new ArrayList<>();
            for (User u : activeUsers) {
                String uLevel = RoleHierarchyService.orgLevelForRole(u.getRole());
                if ("DISTRICT".equalsIgnoreCase(uLevel)) {
                    if (originDistrict != null && !originDistrict.isBlank()) {
                        Set<String> taskDistTokens = workflowAuthService.expandDistrictTokens(originDistrict);
                        Set<String> userTokens = workflowAuthService.resolveUserDistrictTokens(u);
                        if (!userTokens.isEmpty() && taskDistTokens.stream().anyMatch(userTokens::contains)) {
                            eligible.add(u);
                        }
                    }
                } else if ("BRANCH".equalsIgnoreCase(uLevel)) {
                    if (originBranch == null || originBranch.isBlank() || isHeadOfficeLabel(originBranch)) {
                        eligible.add(u);
                    } else if (u.getBranch() != null && !u.getBranch().isBlank()) {
                        Set<String> taskBrTokens = workflowAuthService.expandBranchTokens(originBranch);
                        Set<String> userBrTokens = workflowAuthService.expandBranchTokens(u.getBranch());
                        if (taskBrTokens.stream().anyMatch(userBrTokens::contains)) {
                            eligible.add(u);
                        }
                    }
                } else {
                    if ("HODEPT".equalsIgnoreCase(RoleHierarchyService.canonicalRole(u.getRole()))
                            && originSegment != null && !originSegment.isBlank()) {
                        boolean segOk = (u.getSegment() != null && DashboardService.isSegmentMatch(u.getSegment(), originSegment))
                                || (u.getSegmentIds() != null && u.getSegmentIds().toLowerCase(Locale.ROOT).contains(originSegment.toLowerCase(Locale.ROOT)));
                        if (segOk || u.getSegment() == null || u.getSegment().isBlank()) {
                            eligible.add(u);
                        }
                    } else {
                        eligible.add(u);
                    }
                }
            }
            if (!eligible.isEmpty()) {
                User chosen = eligible.get(0);
                res.userId = chosen.getUsername();
                res.displayName = chosen.getFullName() != null ? chosen.getFullName() : chosen.getUsername();
            } else {
                res.warning = "Assignment Warning: No active user in eligible roles (" + canonicalTarget + ") matches organizational scope.";
            }
            return res;
        }

        if ("DISTRICT".equalsIgnoreCase(orgLevel)) {
            if (originDistrict == null || originDistrict.isBlank()) {
                res.warning = "Configuration Error: Originating district could not be resolved for district-level stage (" + canonicalTarget + ").";
                return res;
            }
            Set<String> taskDistTokens = workflowAuthService.expandDistrictTokens(originDistrict);
            List<User> matchingDistrict = activeUsers.stream()
                    .filter(u -> {
                        Set<String> userTokens = workflowAuthService.resolveUserDistrictTokens(u);
                        return !userTokens.isEmpty() && taskDistTokens.stream().anyMatch(userTokens::contains);
                    })
                    .toList();
            if (matchingDistrict.isEmpty()) {
                res.warning = "Assignment Error: No active " + canonicalTarget + " officer is assigned to district '" + originDistrict + "'.";
                return res;
            }
            User chosen = matchingDistrict.get(0);
            res.userId = chosen.getUsername();
            res.displayName = chosen.getFullName() != null ? chosen.getFullName() : chosen.getUsername();
            return res;
        }

        if ("BRANCH".equalsIgnoreCase(orgLevel)) {
            if (originBranch != null && !originBranch.isBlank() && !isHeadOfficeLabel(originBranch)) {
                Set<String> taskBrTokens = workflowAuthService.expandBranchTokens(originBranch);
                List<User> matchingBranch = activeUsers.stream()
                        .filter(u -> u.getBranch() != null && !u.getBranch().isBlank())
                        .filter(u -> {
                            Set<String> userBrTokens = workflowAuthService.expandBranchTokens(u.getBranch());
                            return taskBrTokens.stream().anyMatch(userBrTokens::contains);
                        })
                        .toList();
                if (!matchingBranch.isEmpty()) {
                    User chosen = matchingBranch.get(0);
                    res.userId = chosen.getUsername();
                    res.displayName = chosen.getFullName() != null ? chosen.getFullName() : chosen.getUsername();
                    return res;
                }
                res.warning = "No active " + canonicalTarget + " assigned specifically to branch '" + originBranch + "'.";
                return res;
            }
        }

        // HEAD_OFFICE stage (EXEC, HODEPT, RISK, COMPLIANCE)
        List<User> matched = activeUsers;
        if ("HODEPT".equalsIgnoreCase(canonicalTarget) && originSegment != null && !originSegment.isBlank()) {
            List<User> segMatches = activeUsers.stream()
                    .filter(u -> (u.getSegment() != null && DashboardService.isSegmentMatch(u.getSegment(), originSegment))
                            || (u.getSegmentIds() != null && u.getSegmentIds().toLowerCase(Locale.ROOT).contains(originSegment.toLowerCase(Locale.ROOT))))
                    .toList();
            if (!segMatches.isEmpty()) matched = segMatches;
        }
        if (!matched.isEmpty()) {
            User chosen = matched.get(0);
            res.userId = chosen.getUsername();
            res.displayName = chosen.getFullName() != null ? chosen.getFullName() : chosen.getUsername();
        } else {
            res.warning = "Assignment Error: No active " + canonicalTarget + " officer found.";
        }
        return res;
    }

    private OriginContext resolveOriginContext(String existingBranch, String existingDistrict, String existingSegment,
                                               String entityType, String entityId, String makerId) {
        OriginContext ctx = resolveOriginContext(entityType, entityId, makerId);
        if ((ctx.branch == null || ctx.branch.isBlank()) && existingBranch != null && !existingBranch.isBlank()) {
            ctx.branch = existingBranch;
        }
        if ((ctx.district == null || ctx.district.isBlank()) && existingDistrict != null && !existingDistrict.isBlank()) {
            ctx.district = existingDistrict;
        }
        if ((ctx.segment == null || ctx.segment.isBlank()) && existingSegment != null && !existingSegment.isBlank()) {
            ctx.segment = existingSegment;
        }
        if ((ctx.district == null || ctx.district.isBlank()) && ctx.branch != null && !ctx.branch.isBlank()) {
            ctx.district = resolveDistrictNameForBranch(ctx.branch);
        }
        return ctx;
    }

    private OriginContext resolveOriginContext(String entityType, String entityId, String makerId) {
        OriginContext ctx = new OriginContext();
        if (entityType != null && entityId != null) {
            if ("Collateral".equalsIgnoreCase(entityType) || "Collateral Asset".equalsIgnoreCase(entityType)) {
                Collateral col = findCollateral(entityId);
                if (col != null) {
                    ctx.branch = col.getBranch();
                    ctx.district = col.getDistrict();
                    ctx.segment = col.getOwningSegment();
                }
            } else if ("Insurance Policy".equalsIgnoreCase(entityType) || "Policy".equalsIgnoreCase(entityType) || "Insurance".equalsIgnoreCase(entityType)) {
                InsurancePolicy pol = findInsurancePolicy(entityId);
                if (pol != null && pol.getCollateralId() != null) {
                    Collateral col = findCollateral(pol.getCollateralId());
                    if (col != null) {
                        ctx.branch = col.getBranch();
                        ctx.district = col.getDistrict();
                        ctx.segment = col.getOwningSegment();
                    }
                }
            } else if ("Customer".equalsIgnoreCase(entityType)) {
                Customer cust = customerRepository.findById(entityId).or(() -> customerRepository.findFirstByCifIgnoreCase(entityId)).orElse(null);
                if (cust != null) {
                    ctx.branch = cust.getBranch();
                    ctx.district = cust.getDistrict();
                    ctx.segment = cust.getSegment();
                }
            } else if ("LoanCollateralLink".equalsIgnoreCase(entityType) || entityType.toLowerCase(Locale.ROOT).contains("link")) {
                LoanCollateralLink link = loanCollateralLinkRepository.findById(entityId).orElse(null);
                if (link != null) {
                    if (link.getCollateralId() != null) {
                        Collateral col = findCollateral(link.getCollateralId());
                        if (col != null) {
                            ctx.branch = col.getBranch();
                            ctx.district = col.getDistrict();
                            ctx.segment = col.getOwningSegment();
                        }
                    }
                    if ((ctx.branch == null || ctx.branch.isBlank() || ctx.segment == null || ctx.segment.isBlank()) && link.getLoanAccountId() != null) {
                        LoanAccount loan = loanAccountRepository.findById(link.getLoanAccountId()).orElse(null);
                        if (loan != null) {
                            if (ctx.branch == null || ctx.branch.isBlank()) ctx.branch = loan.getBranch();
                            if (ctx.segment == null || ctx.segment.isBlank()) ctx.segment = loan.getSegment();
                        }
                    }
                }
            } else if ("CimsException".equalsIgnoreCase(entityType) || "Exception".equalsIgnoreCase(entityType)) {
                CimsException exc = cimsExceptionRepository.findById(entityId).orElse(null);
                if (exc != null) {
                    ctx.branch = exc.getBranch();
                    ctx.district = exc.getDistrict();
                    ctx.segment = exc.getBusinessSegment();
                    if ((ctx.branch == null || ctx.branch.isBlank()) && exc.getEntityId() != null) {
                        OriginContext parentCtx = resolveOriginContext(exc.getEntityType(), exc.getEntityId(), makerId);
                        if (ctx.branch == null || ctx.branch.isBlank()) ctx.branch = parentCtx.branch;
                        if (ctx.district == null || ctx.district.isBlank()) ctx.district = parentCtx.district;
                        if (ctx.segment == null || ctx.segment.isBlank()) ctx.segment = parentCtx.segment;
                    }
                }
            }
        }
        User maker = makerId != null ? workflowAuthService.findUser(makerId) : null;
        if (maker != null) {
            if (ctx.branch == null || ctx.branch.isBlank()) ctx.branch = maker.getBranch();
            if (ctx.segment == null || ctx.segment.isBlank()) ctx.segment = maker.getSegment();
            if (ctx.district == null || ctx.district.isBlank()) {
                ctx.district = maker.getDistrictId() != null && !maker.getDistrictId().isBlank() ? maker.getDistrictId() : maker.getDistrict();
            }
        }
        // Normalize branch if someone mistakenly passed a DistrictOffice row
        if (ctx.branch != null && branchRepository != null) {
            Branch b = branchRepository.findById(ctx.branch)
                    .or(() -> branchRepository.findFirstByCodeIgnoreCase(ctx.branch))
                    .or(() -> branchRepository.findFirstByNameIgnoreCase(ctx.branch))
                    .orElse(null);
            if (b != null) {
                if ("DistrictOffice".equalsIgnoreCase(b.getType())) {
                    if (ctx.district == null || ctx.district.isBlank()) {
                        ctx.district = b.getCanonicalDistrictId() != null ? b.getCanonicalDistrictId() : b.getName();
                    }
                    ctx.branch = "Head Office";
                } else {
                    ctx.branch = b.getName();
                    if (ctx.district == null || ctx.district.isBlank()) {
                        ctx.district = resolveDistrictNameForBranch(b.getName());
                    }
                }
            }
        }
        if ((ctx.district == null || ctx.district.isBlank()) && ctx.branch != null && !ctx.branch.isBlank()) {
            ctx.district = resolveDistrictNameForBranch(ctx.branch);
        }
        // Convert canonical district ID (e.g. org-dist-aa-east) to readable canonical district name when available
        if (ctx.district != null && organizationalUnitRepository != null) {
            OrganizationalUnit ou = organizationalUnitRepository.findById(ctx.district).orElse(null);
            if (ou != null && ou.getName() != null && !ou.getName().isBlank()) {
                ctx.district = ou.getName();
            }
        }
        return ctx;
    }

    private String resolveDistrictNameForBranch(String branchRef) {
        String distRef = workflowAuthService.resolveDistrictFromBranch(branchRef);
        if (distRef != null && organizationalUnitRepository != null) {
            OrganizationalUnit ou = organizationalUnitRepository.findById(distRef).orElse(null);
            if (ou != null && ou.getName() != null && !ou.getName().isBlank()) return ou.getName();
        }
        return distRef;
    }

    @Transactional
    public void reconcilePendingTasksWithConfig(ApprovalHierarchyConfig savedConfig) {
        for (WorkflowTask t : workflowTaskRepository.findAll()) {
            if (t == null) continue;
            if ("Pending".equalsIgnoreCase(t.getStatus()) || "Pending Exception".equalsIgnoreCase(t.getStatus())) {
                syncTaskStageFromLiveConfig(t, savedConfig);
            }
        }
    }

    @Transactional
    public WorkflowTask syncTaskStageFromLiveConfig(WorkflowTask task) {
        return syncTaskStageFromLiveConfig(task, null);
    }

    @Transactional
    public WorkflowTask syncTaskStageFromLiveConfig(WorkflowTask task, ApprovalHierarchyConfig preferredConfig) {
        if (task == null) return null;
        if (!"Pending".equalsIgnoreCase(task.getStatus()) && !"Pending Exception".equalsIgnoreCase(task.getStatus())) {
            return task;
        }
        // Preserve pre-checker ESG Risk Review stage until Risk Department decides (#4)
        if (task.isRequiresEsgReview() && "PENDING_RISK_REVIEW".equalsIgnoreCase(task.getEsgReviewStatus())) {
            if (task.getCandidateUserId() == null || task.getCandidateUserId().isBlank()) {
                OriginContext origin = resolveOriginContext(
                        task.getOriginBranch(), task.getOriginDistrict(), task.getOriginSegment(),
                        task.getEntityType(), task.getEntityId(), task.getMakerId());
                ApproverResolution riskApprover = resolveApproverForStage(
                        "RISK", "HEAD_OFFICE", origin.branch, origin.district, origin.segment, task.getMakerId());
                if (riskApprover.userId != null && !riskApprover.userId.isBlank()) {
                    task.setCandidateUserId(riskApprover.userId);
                    task.setAssignedApproverName(riskApprover.displayName);
                    task = workflowTaskRepository.save(task);
                }
            }
            return task;
        }
        boolean isExceptionTask = "EXCEPTION".equalsIgnoreCase(task.getWorkflowKind())
                || "Exception".equalsIgnoreCase(task.getEntityType())
                || "Exception Request".equalsIgnoreCase(task.getEntityType())
                || "CimsException".equalsIgnoreCase(task.getEntityType());

        ApprovalHierarchyConfig cfg = resolveConfigForTask(task, isExceptionTask);
        if (preferredConfig != null && preferredConfig.isActive()
                && ((cfg != null && preferredConfig.getId().equalsIgnoreCase(cfg.getId()))
                || preferredConfig.getId().equalsIgnoreCase(task.getWorkflowConfigId()))) {
            cfg = preferredConfig;
        }
        if (cfg == null) return task;

        List<ApprovalWorkflowStage> stages = roleHierarchyService.resolveOrderedStages(cfg);
        if (stages.isEmpty()) return task;

        int requestedOrder = task.getCurrentStageOrder() != null ? task.getCurrentStageOrder() : 1;
        int effectiveOrder = Math.max(1, Math.min(requestedOrder, stages.size()));
        ApprovalWorkflowStage stage = stages.get(effectiveOrder - 1);
        String liveRole = RoleHierarchyService.canonicalizeRoleList(stage.getApproverRole());
        String liveOrgLevel = (stage.getOrgLevel() != null && !stage.getOrgLevel().isBlank())
                ? stage.getOrgLevel() : RoleHierarchyService.orgLevelForRole(liveRole);

        String existingRole = task.getCandidateRole() != null ? RoleHierarchyService.canonicalizeRoleList(task.getCandidateRole()) : "";
        boolean configChanged = !Objects.equals(cfg.getId(), task.getWorkflowConfigId())
                || task.getCurrentStageOrder() == null || task.getCurrentStageOrder() != effectiveOrder
                || task.getTotalStages() == null || task.getTotalStages() != stages.size()
                || !liveRole.equalsIgnoreCase(existingRole)
                || !Objects.equals(stage.getStageName(), task.getCurrentStageName());

        if (!configChanged) {
            return task;
        }

        OriginContext origin = resolveOriginContext(
                task.getOriginBranch(), task.getOriginDistrict(), task.getOriginSegment(),
                task.getEntityType(), task.getEntityId(), task.getMakerId());
        String makerToExclude = task.getMakerId();
        if (task.getParentTaskId() != null && !task.getParentTaskId().isBlank()) {
            WorkflowTask parent = workflowTaskRepository.findById(task.getParentTaskId()).orElse(null);
            if (parent != null && parent.getMakerId() != null) makerToExclude = parent.getMakerId();
        }
        ApproverResolution approver = resolveApproverForStage(
                liveRole, liveOrgLevel, origin.branch, origin.district, origin.segment, makerToExclude);

        task.setWorkflowConfigId(cfg.getId());
        task.setCurrentStageOrder(effectiveOrder);
        if ("Pending Exception".equalsIgnoreCase(task.getStatus())) {
            int resumeOrder = task.getResumeStageOrder() != null ? task.getResumeStageOrder() : effectiveOrder;
            task.setResumeStageOrder(Math.max(1, Math.min(resumeOrder, stages.size())));
        }
        task.setTotalStages(stages.size());
        task.setCurrentStageName(stage.getStageName());
        task.setCandidateRole(liveRole);
        task.setCandidateUserId(approver.userId);
        task.setAssignedApproverName(approver.displayName != null ? approver.displayName : approver.warning);
        task.setOriginBranch(origin.branch);
        task.setOriginDistrict(origin.district);
        task.setOriginSegment(origin.segment);
        if ("Pending".equalsIgnoreCase(task.getStatus())) {
            task.setCurrentStep(formatStageStep(isExceptionTask, effectiveOrder, stages.size(), stage.getStageName(), false));
        }
        task = workflowTaskRepository.save(task);

        if (isExceptionTask && "Pending".equalsIgnoreCase(task.getStatus())) {
            cimsExceptionRepository.findById(task.getEntityId()).ifPresent(exc -> {
                exc.setAssignedToRole(liveRole);
                exc.setAssignedToUserId(approver.userId);
                cimsExceptionRepository.save(exc);
            });
        }
        return task;
    }

    public ApprovalHierarchyConfig resolveConfigForTask(WorkflowTask task, boolean isExceptionTask) {
        if (isExceptionTask) {
            String excType = cimsExceptionRepository.findById(task.getEntityId()).map(CimsException::getExceptionType).orElse(null);
            ApprovalHierarchyConfig dynamicExc = roleHierarchyService.findExceptionWorkflowConfig(
                    excType, task.getOriginSegment(), task.getOriginBranch(), task.getOriginDistrict());
            if (dynamicExc != null && !roleHierarchyService.resolveOrderedStages(dynamicExc).isEmpty()) {
                return dynamicExc;
            }
        } else {
            ApprovalHierarchyConfig dynamicNorm = roleHierarchyService.findNormalWorkflowConfig(
                    task.getActionType(), task.getEntityType(), task.getOriginSegment(), task.getOriginBranch(), task.getOriginDistrict());
            if (dynamicNorm != null && !roleHierarchyService.resolveOrderedStages(dynamicNorm).isEmpty()) {
                return dynamicNorm;
            }
        }
        if (task.getWorkflowConfigId() != null && !task.getWorkflowConfigId().isBlank()) {
            ApprovalHierarchyConfig cfg = approvalHierarchyConfigRepository.findById(task.getWorkflowConfigId()).orElse(null);
            if (cfg != null && cfg.isActive() && !roleHierarchyService.resolveOrderedStages(cfg).isEmpty()) {
                return cfg;
            }
        }
        return null;
    }

    private String resolveEffectiveMakerId(User currentActor, String fallbackMakerId) {
        if (currentActor != null && currentActor.getUsername() != null && !currentActor.getUsername().isBlank()) {
            return currentActor.getUsername();
        }
        if (currentActor != null && currentActor.getId() != null && !currentActor.getId().isBlank()) {
            return currentActor.getId();
        }
        return (fallbackMakerId != null && !fallbackMakerId.isBlank()) ? fallbackMakerId : null;
    }

    private boolean isNormalWorkflowEntity(String entityType) {
        String e = entityType.trim().toLowerCase(Locale.ROOT);
        return e.equals("collateral") || e.equals("collateral asset")
                || e.equals("insurance policy") || e.equals("policy") || e.equals("insurance")
                || e.equals("loancollaterallink") || e.contains("link")
                || e.equals("customer");
    }

    private boolean isEntityAlreadyAuthorized(String entityType, String entityId) {
        if ("Collateral".equalsIgnoreCase(entityType) || "Collateral Asset".equalsIgnoreCase(entityType)) {
            Collateral col = findCollateral(entityId);
            return col != null && "A".equalsIgnoreCase(col.getAuthStat()) && !"Draft".equalsIgnoreCase(col.getStatus())
                    && !"Pending Approval".equalsIgnoreCase(col.getStatus()) && !"Pending Exception Approval".equalsIgnoreCase(col.getStatus());
        }
        if ("Insurance Policy".equalsIgnoreCase(entityType) || "Policy".equalsIgnoreCase(entityType) || "Insurance".equalsIgnoreCase(entityType)) {
            InsurancePolicy pol = findInsurancePolicy(entityId);
            return pol != null && "A".equalsIgnoreCase(pol.getAuthStat()) && "Active".equalsIgnoreCase(pol.getStatus());
        }
        if ("LoanCollateralLink".equalsIgnoreCase(entityType) || "Collateral Link".equalsIgnoreCase(entityType)
                || "Collateral-to-Loan Link".equalsIgnoreCase(entityType) || "COLLATERAL_LINK".equalsIgnoreCase(entityType)) {
            LoanCollateralLink link = loanCollateralLinkRepository.findById(entityId).orElse(null);
            return link != null && "A".equalsIgnoreCase(link.getAuthStat()) && "Active".equalsIgnoreCase(link.getStatus());
        }
        return false;
    }

    private String defaultActionForEntity(String entityType) {
        if ("Collateral".equalsIgnoreCase(entityType) || "Collateral Asset".equalsIgnoreCase(entityType)) return "COLLATERAL_REGISTRATION";
        if ("Insurance Policy".equalsIgnoreCase(entityType) || "Policy".equalsIgnoreCase(entityType) || "Insurance".equalsIgnoreCase(entityType)) return "POLICY_REGISTRATION";
        if ("Customer".equalsIgnoreCase(entityType)) return "CUSTOMER_REGISTRATION";
        return "LINK_CREATION";
    }

    private boolean isMaintenanceAction(String actionType) {
        if (actionType == null) return false;
        String a = actionType.toLowerCase(Locale.ROOT);
        return a.startsWith("maintain ") || a.contains("maintenance") || a.contains("ownership");
    }

    private String formatStageStep(boolean isException, int stageOrder, int totalStages, String stageName, boolean resubmitted) {
        String prefix = (isException ? "Exception " : "") + "Stage " + stageOrder + " of " + totalStages;
        String label = (stageName != null && !stageName.isBlank()) ? prefix + ": " + stageName : prefix;
        return resubmitted ? label + " (Resubmitted)" : label;
    }

    private String calculateSlaDue(ApprovalHierarchyConfig cfg) {
        if (cfg != null && cfg.getSlaHours() > 0 && businessCalendarService != null) {
            int workingDays = Math.max(1, (int) Math.ceil(cfg.getSlaHours() / 8.0));
            LocalDate dueDay = businessCalendarService.addWorkingDays(LocalDate.now(), workingDays);
            return dueDay.atTime(17, 0).toString();
        }
        return LocalDateTime.now().plusHours(24).toString();
    }

    private boolean isHeadOfficeLabel(String value) {
        if (value == null || value.isBlank()) return false;
        String v = value.trim().toLowerCase(Locale.ROOT);
        return v.equals("head office") || v.equals("ho") || v.equals("brn-ho") || v.contains("head office");
    }

    private void recordHistory(String taskId, String actorId, String actorRole, String stepName,
                               String decision, String comments, String decidedAt) {
        ApprovalHistory history = new ApprovalHistory();
        history.setId("hist-" + UUID.randomUUID().toString().substring(0, 8));
        history.setWorkflowTaskId(taskId);
        history.setActorId(actorId != null ? actorId : "SYSTEM");
        history.setActorRole(actorRole != null ? actorRole : "SYSTEM");
        history.setStepName(stepName != null ? stepName : "Workflow Step");
        history.setDecision(decision);
        history.setComments(comments);
        history.setDecidedAt(decidedAt);
        approvalHistoryRepository.save(history);
    }

    private void notifyMakerDecision(WorkflowTask task, String checkerId, String checkerRole,
                                     String templateCode, String decision, String comments) {
        if (notificationService != null && task.getMakerId() != null) {
            try {
                User maker = userRepository.findById(task.getMakerId())
                        .or(() -> userRepository.findByUsername(task.getMakerId()))
                        .orElse(null);
                User checker = checkerId != null
                        ? userRepository.findById(checkerId).or(() -> userRepository.findByUsername(checkerId)).orElse(null)
                        : null;
                String makerDisplayName = maker != null && maker.getFullName() != null && !maker.getFullName().isBlank()
                        ? maker.getFullName().trim() : task.getMakerId();
                String checkerDisplay = checker != null && checker.getFullName() != null && !checker.getFullName().isBlank()
                        ? checker.getFullName().trim()
                        : checkerId;
                if (checkerRole != null && !checkerRole.isBlank()) {
                    checkerDisplay = checkerDisplay + " (" + checkerRole + ")";
                }
                String readableAction = formatWorkflowActionLabel(task.getActionType());
                String readableEntity = formatReadableEntityType(task.getEntityType());
                String businessRef = resolveNotificationBusinessRef(task.getEntityType(), task.getEntityId());
                String cleanRemarks = comments != null && !comments.isBlank() ? comments.trim() : decision;

                String subject = "Dual-Control " + decision + " Notice: " + readableAction + " (" + businessRef + ")";
                String body = "Dear " + makerDisplayName
                        + ",\n\nYour transaction decision: " + decision + " by " + checkerDisplay + ".\n"
                        + "• Entity: " + readableEntity + " (" + businessRef + ")\n"
                        + "• Remarks: " + cleanRemarks;
                String recipient = maker != null && maker.getEmail() != null && !maker.getEmail().isBlank()
                        ? maker.getEmail() : task.getMakerId();
                String channel = maker != null && maker.getEmail() != null && !maker.getEmail().isBlank()
                        ? "Email" : "In-App";
                notificationService.sendNotificationAsyncAfterCommit(
                        channel,
                        templateCode,
                        recipient,
                        makerDisplayName,
                        subject,
                        body,
                        readableEntity,
                        businessRef,
                        Map.of("recipientUserId", maker != null ? maker.getId() : task.getMakerId())
                );
            } catch (Exception ignored) {}
        }
    }

    private String resolveNotificationBusinessRef(String entityType, String entityId) {
        if (entityId == null || entityId.isBlank()) return "N/A";
        String et = entityType != null ? entityType.trim().toLowerCase(Locale.ROOT) : "";
        final String lookupId = entityId.trim();
        String resolved = lookupId;
        try {
            if (et.contains("collateral") && !et.contains("link") && !et.contains("release")) {
                Collateral col = findCollateral(lookupId);
                if (col != null && col.getCode() != null && !col.getCode().isBlank()) {
                    resolved = col.getCode().trim();
                }
            } else if (et.contains("policy") || et.contains("insurance")) {
                InsurancePolicy pol = findInsurancePolicy(lookupId);
                if (pol != null && pol.getPolicyNumber() != null && !pol.getPolicyNumber().isBlank()) {
                    resolved = pol.getPolicyNumber().trim();
                }
            } else if (et.contains("customer")) {
                Customer cust = customerRepository.findById(lookupId)
                        .or(() -> customerRepository.findFirstByCifIgnoreCase(lookupId))
                        .orElse(null);
                if (cust != null && cust.getCif() != null && !cust.getCif().isBlank()) {
                    resolved = cust.getCif().trim();
                }
            } else if ((et.contains("facility") || et.contains("loan")) && !et.contains("link")) {
                LoanAccount la = loanAccountRepository.findById(lookupId).orElse(null);
                if (la != null && la.getLoanReference() != null && !la.getLoanReference().isBlank()) {
                    resolved = la.getLoanReference().trim();
                }
            } else if (et.contains("exception")) {
                CimsException exc = cimsExceptionRepository.findById(lookupId).orElse(null);
                if (exc != null && exc.getEntityId() != null && !exc.getEntityId().isBlank()) {
                    return resolveNotificationBusinessRef(exc.getEntityType(), exc.getEntityId());
                }
            }
        } catch (Exception ignored) {}
        return resolved
                .replaceAll("(?i)^col-col-([a-z0-9-]+)$", "COL-$1")
                .replaceAll("(?i)^pol-pol-([a-z0-9-]+)$", "POL-$1");
    }

    private String formatWorkflowActionLabel(String actionType) {
        if (actionType == null || actionType.isBlank()) return "Workflow Request";
        return switch (actionType.trim().toUpperCase(Locale.ROOT)) {
            case "COLLATERAL_REGISTRATION" -> "Collateral Registration";
            case "COLLATERAL_RELEASE" -> "Collateral Release";
            case "COLLATERAL_ENRICHMENT" -> "Collateral Data Enrichment";
            case "POLICY_REGISTRATION" -> "Insurance Policy Registration";
            case "POLICY_AMENDMENT" -> "Insurance Policy Amendment";
            case "POLICY_RENEWAL" -> "Insurance Policy Renewal";
            case "POLICY_REPLACEMENT" -> "Insurance Policy Replacement";
            case "POLICY_CANCELLATION" -> "Insurance Policy Cancellation";
            case "POLICY_CLOSURE" -> "Insurance Policy Closure";
            case "POLICY_REOPEN" -> "Insurance Policy Reopening";
            case "POLICY_ENDORSEMENT" -> "Insurance Policy Endorsement";
            case "POLICY_CASE_RESOLUTION" -> "Overdue Policy Resolution";
            case "LINK_CREATION" -> "Facility-Collateral Linkage";
            case "LINK_UPDATE" -> "Facility-Collateral Allocation Update";
            case "LINK_REMOVAL" -> "Facility-Collateral Deallocation";
            default -> {
                String cleaned = actionType.trim().replace('_', ' ').toLowerCase(Locale.ROOT);
                String[] words = cleaned.split("\\s+");
                StringBuilder sb = new StringBuilder();
                for (String w : words) {
                    if (w.isEmpty()) continue;
                    if (!sb.isEmpty()) sb.append(' ');
                    sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
                }
                yield sb.toString();
            }
        };
    }

    private String formatReadableEntityType(String entityType) {
        if (entityType == null || entityType.isBlank()) return "Record";
        String et = entityType.trim();
        if ("LoanCollateralLink".equalsIgnoreCase(et) || "CollateralFacilityLink".equalsIgnoreCase(et)) {
            return "Facility-Collateral Link";
        }
        if ("CimsException".equalsIgnoreCase(et)) {
            return "Compliance Exception";
        }
        return et;
    }

    private boolean resolveEntityRequiresEsgReview(String entityType, String entityId, String actionType, boolean fallbackFlag) {
        if (entityType == null || entityId == null || entityId.isBlank()) return fallbackFlag;
        if ("Collateral".equalsIgnoreCase(entityType)) {
            if ("COLLATERAL_RELEASE".equalsIgnoreCase(actionType)) return false;
            Collateral col = findCollateral(entityId);
            return col != null ? col.isRequiresEsgReview() : fallbackFlag;
        }
        if ("Insurance Policy".equalsIgnoreCase(entityType) || "Insurance".equalsIgnoreCase(entityType) || "Policy".equalsIgnoreCase(entityType)) {
            if ("POLICY_CANCELLATION".equalsIgnoreCase(actionType) || "POLICY_CLOSURE".equalsIgnoreCase(actionType)) return false;
            InsurancePolicy pol = findInsurancePolicy(entityId);
            return pol != null ? pol.isRequiresEsgReview() : fallbackFlag;
        }
        if ("LoanCollateralLink".equalsIgnoreCase(entityType) || (entityType != null && entityType.toLowerCase(Locale.ROOT).contains("link"))) {
            LoanCollateralLink link = loanCollateralLinkRepository.findById(entityId).orElse(null);
            return link != null ? link.isRequiresEsgReview() : fallbackFlag;
        }
        return false;
    }

    private void updateEntityToPendingState(String entityType, String entityId, String actionType, String makerId, String now) {
        if ("Collateral".equalsIgnoreCase(entityType)) {
            Collateral col = findCollateral(entityId);
            if (col != null) {
                col.setMakerId(makerId); col.setMakerDtStamp(now);
                if ("COLLATERAL_ENRICHMENT".equalsIgnoreCase(actionType)) {
                    col.setEnrichmentStatus("PENDING_CHECKER");
                    col.setDataQualityStatus("UNDER_REVIEW");
                } else if ("COLLATERAL_RELEASE".equalsIgnoreCase(actionType)) {
                    col.setAuthStat("A"); col.setRecordStat("O");
                    col.setStatus("Release Pending");
                } else {
                    col.setAuthStat("U"); col.setRecordStat("U");
                    col.setStatus("Pending Approval");
                }
                collateralRepository.save(col);
            }
        } else if ("Collateral Release".equalsIgnoreCase(entityType) || "CollateralReleaseRequest".equalsIgnoreCase(entityType)
                || "COLLATERAL_RELEASE".equalsIgnoreCase(entityType)) {
            if (collateralReleaseRequestRepository != null) {
                collateralReleaseRequestRepository.findById(entityId).ifPresent(rel -> {
                    rel.setStatus("PENDING_APPROVAL");
                    rel.setUpdatedAt(now);
                    collateralReleaseRequestRepository.save(rel);
                    Collateral col = findCollateral(rel.getCollateralId());
                    if (col != null) {
                        col.setActiveReleaseRequestId(rel.getId());
                        col.setStatus("Release Pending");
                        collateralRepository.save(col);
                    }
                });
            }
        } else if ("Insurance Policy".equalsIgnoreCase(entityType) || "Insurance".equalsIgnoreCase(entityType) || "Policy".equalsIgnoreCase(entityType)) {
            InsurancePolicy pol = findInsurancePolicy(entityId);
            if (pol != null) {
                pol.setMakerId(makerId); pol.setMakerDtStamp(now);
                if ("POLICY_CANCELLATION".equalsIgnoreCase(actionType)) { pol.setAuthStat("U"); pol.setRecordStat("U"); pol.setStatus("Cancellation Pending"); }
                else if ("POLICY_CLOSURE".equalsIgnoreCase(actionType)) { pol.setAuthStat("U"); pol.setRecordStat("U"); pol.setStatus("Closure Pending"); }
                else if ("POLICY_REOPEN".equalsIgnoreCase(actionType)) { pol.setAuthStat("U"); pol.setRecordStat("U"); pol.setStatus("Reopen Pending"); }
                else if ("POLICY_CASE_RESOLUTION".equalsIgnoreCase(actionType)) { pol.setRenewalCaseStatus("RESOLUTION_PENDING"); }
                else if ("POLICY_ENDORSEMENT".equalsIgnoreCase(actionType)) { pol.setRenewalCaseStatus("ENDORSEMENT_PENDING"); }
                else { pol.setAuthStat("U"); pol.setRecordStat("U"); pol.setStatus("Pending Approval"); }
                insurancePolicyRepository.save(pol);
            }
        } else if ("Customer".equalsIgnoreCase(entityType)) {
            customerRepository.findById(entityId).or(() -> customerRepository.findFirstByCifIgnoreCase(entityId))
                    .ifPresent(c -> { c.setRecordStat("U"); c.setAuthStat("U"); customerRepository.save(c); });
        } else if ("LoanCollateralLink".equalsIgnoreCase(entityType) || (entityType != null && entityType.toLowerCase(Locale.ROOT).contains("link"))) {
            loanCollateralLinkRepository.findById(entityId).ifPresent(l -> {
                l.setAuthStat("U"); l.setRecordStat("U"); l.setStatus("Pending Approval");
                l.setRelationshipStatus("Pending Approval");
                l.setDraftPayloadJson(null);
                loanCollateralLinkRepository.save(l);
            });
        }
    }

    private void createAuditLog(String userId, String roleCode, String actionType, String entityType, String entityId,
                                String fieldName, String oldVal, String newVal, String comments) {
        if (userId == null || userId.isBlank() || roleCode == null || roleCode.isBlank()) {
            throw new IllegalStateException("An authenticated actor and role are required to record workflow audit history.");
        }
        AuditLog audit = new AuditLog();
        audit.setId("audit-" + UUID.randomUUID().toString().substring(0, 8));
        audit.setUserId(userId);
        audit.setRoleCode(roleCode);
        audit.setActionType(actionType);
        audit.setEntityType(entityType);
        audit.setEntityId(entityId);
        audit.setFieldName(fieldName);
        audit.setOldValue(oldVal);
        audit.setNewValue(newVal);
        audit.setComments(comments);
        audit.setIpAddress("127.0.0.1");
        auditLogRepository.save(audit);
    }

    private Collateral findCollateral(String idOrCode) {
        return collateralRepository.findById(idOrCode).orElseGet(() -> collateralRepository.findByCode(idOrCode).orElse(null));
    }

    private InsurancePolicy findInsurancePolicy(String idOrNumber) {
        return insurancePolicyRepository.findById(idOrNumber).orElseGet(() -> insurancePolicyRepository.findByPolicyNumber(idOrNumber).orElse(null));
    }

    private boolean isTerminalExceptionStatus(String status) {
        if (status == null || status.isBlank()) return false;
        String s = status.trim();
        return "Resolved".equalsIgnoreCase(s) || "Rejected".equalsIgnoreCase(s)
                || "Closed".equalsIgnoreCase(s) || "Cancelled".equalsIgnoreCase(s) || "Canceled".equalsIgnoreCase(s);
    }

    private void cancelSiblingExceptionTasks(CimsException rejected, String checkerId, String now) {
        if (rejected == null || rejected.getEntityType() == null || rejected.getEntityId() == null) return;
        for (CimsException sibling : cimsExceptionRepository.findByEntityTypeAndEntityId(rejected.getEntityType(), rejected.getEntityId())) {
            if (sibling.getId() == null || sibling.getId().equals(rejected.getId())) continue;
            if (isTerminalExceptionStatus(sibling.getStatus())) continue;
            sibling.setStatus("Cancelled");
            sibling.setResolvedBy(checkerId);
            sibling.setResolvedAt(now);
            sibling.setResolutionNotes("Cancelled because a related exception for the same submission was rejected by " + checkerId + ".");
            cimsExceptionRepository.save(sibling);
            for (WorkflowTask siblingTask : workflowTaskRepository.findByEntityId(sibling.getId())) {
                if ("Pending".equalsIgnoreCase(siblingTask.getStatus())) {
                    siblingTask.setStatus("Cancelled");
                    siblingTask.setCompletedAt(now);
                    siblingTask.setCurrentStep("Cancelled");
                    siblingTask.setRemarks("Cancelled due to rejection of a related exception.");
                    workflowTaskRepository.save(siblingTask);
                }
            }
        }
    }

    private void recalculatePolicyCollateralExposures(InsurancePolicy pol) {
        if (pol == null || exposureCalculationService == null) return;
        Set<String> collateralIds = new LinkedHashSet<>();
        if (pol.getCollateralId() != null && !pol.getCollateralId().isBlank()) {
            collateralIds.add(pol.getCollateralId());
        }
        if (policyCollateralLinkRepository != null && pol.getId() != null) {
            for (PolicyCollateralLink link : policyCollateralLinkRepository.findByPolicyId(pol.getId())) {
                if (link.getCollateralId() != null && !link.getCollateralId().isBlank()) {
                    collateralIds.add(link.getCollateralId());
                }
            }
        }
        for (String colId : collateralIds) {
            try {
                exposureCalculationService.calculateExposureAndAdequacy(colId);
            } catch (Exception ignored) {}
        }
    }

    private void syncPolicyAllocationsAfterAmendment(InsurancePolicy pol, double previousInsuredAmount, String now) {
        if (pol == null || pol.getId() == null || policyCollateralLinkRepository == null) return;
        double newInsuredAmount = pol.getInsuredAmount();
        if (newInsuredAmount <= 0 || Math.abs(newInsuredAmount - previousInsuredAmount) < 0.01) return;
        List<PolicyCollateralLink> activeLinks = policyCollateralLinkRepository.findByPolicyId(pol.getId()).stream()
                .filter(l -> !"Released".equalsIgnoreCase(l.getStatus()) && !"Cancelled".equalsIgnoreCase(l.getStatus()))
                .toList();
        if (activeLinks.isEmpty()) return;

        if (activeLinks.size() == 1) {
            PolicyCollateralLink link = activeLinks.get(0);
            link.setAllocatedInsuredAmount(newInsuredAmount);
            link.setAllocationPct(100.0);
            link.setUpdatedAt(now);
            policyCollateralLinkRepository.save(link);
            return;
        }

        double oldAllocatedTotal = activeLinks.stream().mapToDouble(PolicyCollateralLink::getAllocatedInsuredAmount).sum();
        if (oldAllocatedTotal <= 0) return;
        // Preserve full-allocation ratio when scaling multi-collateral policy sum insured
        double remaining = newInsuredAmount;
        for (int i = 0; i < activeLinks.size(); i++) {
            PolicyCollateralLink link = activeLinks.get(i);
            double updatedAlloc = (i == activeLinks.size() - 1)
                    ? Math.max(0.01, Math.round(remaining * 100.0) / 100.0)
                    : Math.max(0.01, Math.round((newInsuredAmount * (link.getAllocatedInsuredAmount() / oldAllocatedTotal)) * 100.0) / 100.0);
            remaining -= updatedAlloc;
            link.setAllocatedInsuredAmount(updatedAlloc);
            link.setAllocationPct(Math.round((updatedAlloc / newInsuredAmount) * 10000.0) / 100.0);
            link.setUpdatedAt(now);
        }
        policyCollateralLinkRepository.saveAll(activeLinks);
    }

    private void applyProposedAmendmentFields(InsurancePolicy pol, WorkflowTask task) {
        String rawJson = (task != null && task.getPayloadDiffJson() != null && !task.getPayloadDiffJson().isBlank())
                ? task.getPayloadDiffJson()
                : pol.getDraftPayloadJson();
        if (rawJson == null || rawJson.isBlank()) return;
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = com.fasterxml.jackson.databind.json.JsonMapper.builder()
                    .enable(com.fasterxml.jackson.core.json.JsonReadFeature.ALLOW_UNESCAPED_CONTROL_CHARS)
                    .build();
            com.fasterxml.jackson.databind.JsonNode root = mapper.readTree(rawJson);
            com.fasterxml.jackson.databind.JsonNode proposed = root.path("proposedAmendment");
            if (proposed.isMissingNode() || !proposed.isObject()) {
                if (root.isObject() && (root.has("insurerName") || root.has("insuredAmount") || root.has("expiryDate") || root.has("coverageType"))) {
                    proposed = root;
                } else {
                    return;
                }
            }
            if (proposed.hasNonNull("insurerId") && !proposed.get("insurerId").asText().isBlank()) {
                pol.setInsurerId(proposed.get("insurerId").asText().trim());
            }
            if (proposed.hasNonNull("insurerName") && !proposed.get("insurerName").asText().isBlank()) {
                pol.setInsurerName(proposed.get("insurerName").asText().trim());
            }
            if (proposed.hasNonNull("coverageType") && !proposed.get("coverageType").asText().isBlank()) {
                pol.setCoverageType(proposed.get("coverageType").asText().trim());
            }
            double nextInsured = parseJsonDouble(proposed.get("insuredAmount"));
            if (nextInsured > 0) {
                pol.setInsuredAmount(nextInsured);
            }
            double nextPremium = parseJsonDouble(proposed.get("premium"));
            if (nextPremium > 0) {
                pol.setPremium(nextPremium);
            }
            if (proposed.hasNonNull("effectiveDate") && !proposed.get("effectiveDate").asText().isBlank()) {
                pol.setEffectiveDate(proposed.get("effectiveDate").asText().trim());
            }
            if (proposed.hasNonNull("expiryDate") && !proposed.get("expiryDate").asText().isBlank()) {
                pol.setExpiryDate(proposed.get("expiryDate").asText().trim());
            }
            int proposedVer = parseJsonInt(proposed.get("version"));
            if (proposedVer > pol.getVersion()) {
                pol.setVersion(proposedVer);
            } else {
                pol.setVersion(pol.getVersion() + 1);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Unable to read proposed policy amendment details from workflow payload: "
                    + (e.getMessage() != null ? e.getMessage() : "invalid amendment JSON"), e);
        }
    }

    private double parseJsonDouble(com.fasterxml.jackson.databind.JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) return 0.0;
        if (node.isNumber()) return node.asDouble();
        try {
            return Double.parseDouble(node.asText().replace(",", "").trim());
        } catch (Exception e) {
            return 0.0;
        }
    }

    private int parseJsonInt(com.fasterxml.jackson.databind.JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) return 0;
        if (node.isInt() || node.isNumber()) return node.asInt();
        try {
            return Integer.parseInt(node.asText().trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private String extractPreviousPolicyStatus(InsurancePolicy pol, WorkflowTask task, String fallback) {
        String rawJson = (task != null && task.getPayloadDiffJson() != null && !task.getPayloadDiffJson().isBlank())
                ? task.getPayloadDiffJson()
                : (pol != null ? pol.getDraftPayloadJson() : null);
        if (rawJson != null && !rawJson.isBlank()) {
            try {
                com.fasterxml.jackson.databind.JsonNode root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(rawJson);
                String nested = root.path("previousPolicy").path("status").asText(null);
                if (nested != null && !nested.isBlank()) return nested;
                String direct = root.path("previousStatus").asText(null);
                if (direct != null && !direct.isBlank()) return direct;
            } catch (Exception ignored) {}
        }
        return fallback;
    }

    private String safe(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\r", "\\r")
                .replace("\n", "\\n")
                .replace("\t", "\\t");
    }

    private void appendPolicyHistory(InsurancePolicy policy, String jsonEntry) {
        String current = policy.getHistoryJson() != null && !policy.getHistoryJson().isBlank() ? policy.getHistoryJson().trim() : "[]";
        if (current.endsWith("]")) {
            policy.setHistoryJson(current.length() > 2 ? current.substring(0, current.length() - 1) + "," + jsonEntry + "]" : "[" + jsonEntry + "]");
        } else {
            policy.setHistoryJson("[" + jsonEntry + "]");
        }
    }

    private void recordStructuredPolicyHistory(String policyId, String eventType, String prevStatus, String newStatus,
                                               Integer version, String actorId, String reason, String workflowTaskId, String snapshotJson) {
        if (policyHistoryRepository == null || policyId == null) return;
        PolicyHistory hist = new PolicyHistory();
        hist.setId("polhist-" + UUID.randomUUID().toString().substring(0, 8));
        hist.setPolicyId(policyId);
        hist.setEventType(eventType);
        hist.setPreviousStatus(prevStatus);
        hist.setNewStatus(newStatus);
        hist.setVersion(version != null ? version : 1);
        hist.setUserId(actorId != null ? actorId : "SYSTEM");
        hist.setTimestamp(LocalDateTime.now().toString());
        hist.setReason(reason);
        hist.setWorkflowTaskId(workflowTaskId);
        hist.setSnapshotJson(snapshotJson);
        policyHistoryRepository.save(hist);
    }
}
