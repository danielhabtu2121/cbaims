package com.bank.cims.controller;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.AuthorizationScopeService;
import com.bank.cims.service.CimsService;
import com.bank.cims.service.WorkflowAuthorizationService;
import com.bank.cims.service.RoleHierarchyService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/workflow")
@CrossOrigin(origins = "*")
public class WorkflowController {

    @Autowired
    private WorkflowTaskRepository workflowTaskRepository;

    @Autowired
    private ApprovalHistoryRepository approvalHistoryRepository;

    @Autowired
    private DelegationRepository delegationRepository;

    @Autowired
    private CimsService cimsService;

    @Autowired
    private WorkflowAuthorizationService workflowAuthorizationService;

    @Autowired
    private RoleHierarchyService roleHierarchyService;

    @Autowired
    private com.bank.cims.service.AuthorizationScopeService authorizationScopeService;

    @Autowired
    private com.bank.cims.service.WorkflowExecutionService workflowExecutionService;

    /** Resolves the checker from the verified token only - client supplied IDs are ignored. */
    private User currentActor() {
        return authorizationScopeService.currentUser();
    }

    @GetMapping("/tasks")
    public ResponseEntity<List<WorkflowTask>> getTasks(
            @RequestParam(required = false) String role,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String makerId) {
        User actor = currentActor();
        if (actor == null) return ResponseEntity.ok(List.of());

        String canonicalActorRole = RoleHierarchyService.canonicalRole(actor.getRole());
        String effectiveStatus = (status == null || status.isBlank()) ? "ALL" : status.trim();
        AuthorizationScopeService.Scope scope = authorizationScopeService.resolve(actor);
        boolean isBankWideViewer = scope.isBankWide()
                || "COMPLIANCE".equalsIgnoreCase(canonicalActorRole)
                || "RISK".equalsIgnoreCase(canonicalActorRole);

        List<WorkflowTask> allTasks = workflowTaskRepository.findAll();
        Map<String, List<ApprovalHistory>> historyByTaskId = new LinkedHashMap<>();
        for (ApprovalHistory h : approvalHistoryRepository.findAll()) {
            if (h.getWorkflowTaskId() != null) {
                historyByTaskId.computeIfAbsent(h.getWorkflowTaskId(), k -> new ArrayList<>()).add(h);
            }
        }
        historyByTaskId.values().forEach(list -> list.sort((a, b) -> {
            String da = a.getDecidedAt() != null ? a.getDecidedAt() : "";
            String db = b.getDecidedAt() != null ? b.getDecidedAt() : "";
            return db.compareTo(da);
        }));

        LinkedHashMap<String, WorkflowTask> result = new LinkedHashMap<>();

        for (WorkflowTask t : allTasks) {
            if ("Draft".equalsIgnoreCase(t.getStatus() != null ? t.getStatus().trim() : "")) {
                continue;
            }
            if ("Pending".equalsIgnoreCase(t.getStatus()) || "Pending Exception".equalsIgnoreCase(t.getStatus())) {
                t = workflowExecutionService.syncTaskStageFromLiveConfig(t);
            }
            if (!"ALL".equalsIgnoreCase(effectiveStatus) && !effectiveStatus.equalsIgnoreCase(t.getStatus())) {
                continue;
            }
            List<ApprovalHistory> taskHist = t.getId() != null
                    ? historyByTaskId.getOrDefault(t.getId(), List.of())
                    : List.of();
            if (isTaskVisibleToActor(t, actor, canonicalActorRole, scope, isBankWideViewer, taskHist)) {
                t.setApprovalHistory(taskHist);
                List<String> actors = taskHist.stream()
                        .map(ApprovalHistory::getActorId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList();
                t.setActorIds(actors);
                result.put(t.getId(), t);
            }
        }

        List<WorkflowTask> ordered = new java.util.ArrayList<>(result.values());
        ordered.sort((a, b) -> {
            String sa = a.getSubmittedAt() != null ? a.getSubmittedAt() : "";
            String sb = b.getSubmittedAt() != null ? b.getSubmittedAt() : "";
            return sb.compareTo(sa);
        });
        return ResponseEntity.ok(ordered);
    }

    @GetMapping("/my-submissions")
    public ResponseEntity<List<WorkflowTask>> getMySubmissions() {
        User actor = currentActor();
        if (actor == null) return ResponseEntity.ok(List.of());

        String canonicalActorRole = RoleHierarchyService.canonicalRole(actor.getRole());
        AuthorizationScopeService.Scope scope = authorizationScopeService.resolve(actor);
        boolean isBankWideViewer = scope.isBankWide();

        Map<String, List<ApprovalHistory>> historyByTaskId = new LinkedHashMap<>();
        for (ApprovalHistory h : approvalHistoryRepository.findAll()) {
            if (h.getWorkflowTaskId() != null) {
                historyByTaskId.computeIfAbsent(h.getWorkflowTaskId(), k -> new ArrayList<>()).add(h);
            }
        }
        historyByTaskId.values().forEach(list -> list.sort((a, b) -> {
            String da = a.getDecidedAt() != null ? a.getDecidedAt() : "";
            String db = b.getDecidedAt() != null ? b.getDecidedAt() : "";
            return db.compareTo(da);
        }));

        List<WorkflowTask> submissions = new ArrayList<>();
        for (WorkflowTask t : workflowTaskRepository.findAll()) {
            if (t == null || "Draft".equalsIgnoreCase(t.getStatus() != null ? t.getStatus().trim() : "")) {
                continue;
            }
            if ("Pending".equalsIgnoreCase(t.getStatus()) || "Pending Exception".equalsIgnoreCase(t.getStatus())) {
                t = workflowExecutionService.syncTaskStageFromLiveConfig(t);
            }
            List<ApprovalHistory> taskHist = t.getId() != null
                    ? historyByTaskId.getOrDefault(t.getId(), List.of())
                    : List.of();
            boolean isMaker = workflowAuthorizationService.isSamePerson(t.getMakerId(), actor);
            boolean isAssignedUser = workflowAuthorizationService.isSamePerson(t.getCandidateUserId(), actor);
            boolean participated = taskHist.stream()
                    .anyMatch(h -> workflowAuthorizationService.isSamePerson(h.getActorId(), actor));
            boolean inCheckerScope = isTaskVisibleToActor(t, actor, canonicalActorRole, scope, isBankWideViewer, taskHist)
                    && roleHierarchyService.isAuthorizedToActOn(canonicalActorRole, t.getCandidateRole());
            if (isMaker || isAssignedUser || participated || inCheckerScope) {
                t.setApprovalHistory(taskHist);
                t.setActorIds(taskHist.stream().map(ApprovalHistory::getActorId).filter(Objects::nonNull).distinct().toList());
                submissions.add(t);
            }
        }
        submissions.sort((a, b) -> {
            String sa = a.getSubmittedAt() != null ? a.getSubmittedAt() : "";
            String sb = b.getSubmittedAt() != null ? b.getSubmittedAt() : "";
            return sb.compareTo(sa);
        });
        return ResponseEntity.ok(submissions);
    }

    private boolean isTaskVisibleToActor(WorkflowTask t, User actor, String canonicalActorRole,
                                         AuthorizationScopeService.Scope scope, boolean isBankWideViewer,
                                         List<ApprovalHistory> taskHistory) {
        if (t == null) return false;
        // 1. Original Maker always sees their submitted, pending-exception, returned, approved, and rejected tasks
        if (workflowAuthorizationService.isSamePerson(t.getMakerId(), actor)) {
            return true;
        }
        // 2. Assigned or Prior Approvers retain persistent visibility across all workflow stages & final outcomes
        if (workflowAuthorizationService.isSamePerson(t.getCandidateUserId(), actor)) {
            return true;
        }
        boolean participated = taskHistory != null && taskHistory.stream()
                .anyMatch(h -> workflowAuthorizationService.isSamePerson(h.getActorId(), actor));
        if (participated) {
            return true;
        }
        // Non-maker visibility respects actor's explicit bankingType (CONVENTIONAL / IFB) when configured
        if (!workflowAuthorizationService.isTaskBankingTypeAllowed(t, scope)) {
            return false;
        }
        // 3. Bank-wide executive / sysadmin / audit / compliance / risk visibility
        if (isBankWideViewer) {
            if ("RISK".equalsIgnoreCase(canonicalActorRole)) {
                if ("Pending".equalsIgnoreCase(t.getStatus())
                        && roleHierarchyService.isAuthorizedToActOn(canonicalActorRole, t.getCandidateRole())) {
                    return true;
                }
                return "EXCEPTION".equalsIgnoreCase(t.getWorkflowKind())
                        || "CimsException".equalsIgnoreCase(t.getEntityType())
                        || "Exception".equalsIgnoreCase(t.getEntityType());
            }
            return true;
        }
        // 4. HODEPT: segment-scoped visibility
        if ("HODEPT".equalsIgnoreCase(canonicalActorRole)) {
            if (t.getOriginSegment() == null || t.getOriginSegment().isBlank() || scope.getAllowedSegments().isEmpty()) {
                return true;
            }
            return scope.segmentAllowed(t.getOriginSegment());
        }
        // 5. District-level (DISTDIR, SRMGMT): strictly scoped to tasks in their assigned district
        if (RoleHierarchyService.isDistrictScopedRole(canonicalActorRole)) {
            String taskDist = workflowAuthorizationService.resolveTaskDistrict(t);
            if (taskDist == null || taskDist.isBlank()) return false;
            java.util.Set<String> userDistTokens = workflowAuthorizationService.resolveUserDistrictTokens(actor);
            if (userDistTokens.isEmpty()) return false;
            return workflowAuthorizationService.expandDistrictTokens(taskDist).stream().anyMatch(userDistTokens::contains);
        }
        // 6. Branch-level (RM, BRMGR, MGRCOLLDOC, COLLDOCOFF, etc.): scoped to branch & segment
        if ("Pending".equalsIgnoreCase(t.getStatus())
                && roleHierarchyService.isAuthorizedToActOn(canonicalActorRole, t.getCandidateRole())) {
            try {
                workflowAuthorizationService.assertOrganizationalScope(actor, t);
                return true;
            } catch (IllegalStateException outOfScope) {
                return false;
            }
        }
        // Non-pending tasks in the same operating branch for Branch Managers
        if ("BRMGR".equalsIgnoreCase(canonicalActorRole)) {
            String taskBr = workflowAuthorizationService.resolveTaskBranch(t);
            return taskBr != null && scope.branchAllowed(taskBr);
        }
        return false;
    }

    private boolean isSamePerson(String id1, String id2) {
        if (id1 == null || id2 == null) return false;
        return normalizeIdentity(id1).equals(normalizeIdentity(id2));
    }

    private String normalizeIdentity(String value) {
        if (value == null || value.isBlank()) return "";
        return value.trim().toLowerCase()
                .replace("_user", "")
                .replaceFirst("^usr[-_ ]?", "")
                .replace("-", "");
    }

    @PostMapping("/tasks/{taskId}/approve")
    public ResponseEntity<Map<String, Object>> approveTask(
            @PathVariable String taskId,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String role,
            @RequestParam(required = false, defaultValue = "Approved by checker") String comments) {
        User actor = currentActor();
        if (actor == null) {
            return ResponseEntity.status(401).body(Map.of("success", false, "error", "Authentication required."));
        }
        if (comments == null || comments.trim().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "error", "Approval comments cannot be blank."));
        }
        try {
            User authorized = workflowAuthorizationService.assertCanApprove(actor.getUsername(), taskId);
            com.bank.cims.dto.WorkflowActionResultDto dto = workflowExecutionService.approveWorkflowTask(
                    taskId, authorized.getUsername(), authorized.getRole(), comments.trim());
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", dto.isSuccess());
            body.put("message", dto.getMessage());
            body.put("workflowTaskId", dto.getWorkflowTaskId());
            body.put("action", dto.getAction());
            body.put("entityStatus", dto.getEntityStatus());
            body.put("workflowStatus", dto.getWorkflowStatus());
            body.put("candidateRole", dto.getCandidateRole());
            body.put("candidateUserId", dto.getCandidateUserId());
            body.put("assignedApproverName", dto.getAssignedApproverName());
            body.put("currentStageOrder", dto.getCurrentStageOrder());
            body.put("totalStages", dto.getTotalStages());
            if (dto.getAssignmentWarning() != null) body.put("assignmentWarning", dto.getAssignmentWarning());
            return ResponseEntity.ok(body);
        } catch (RuntimeException e) {
            return ResponseEntity.status(409).body(Map.of("success", false, "error", e.getMessage() == null ? "Workflow action failed." : e.getMessage()));
        }
    }

    @PostMapping("/tasks/{taskId}/reject")
    public ResponseEntity<Map<String, Object>> rejectTask(
            @PathVariable String taskId,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String role,
            @RequestParam String comments) {
        User actor = currentActor();
        if (actor == null) {
            return ResponseEntity.status(401).body(Map.of("success", false, "error", "Authentication required."));
        }
        if (comments == null || comments.trim().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "error", "Mandatory rejection reason/comments required."));
        }
        try {
            User authorized = workflowAuthorizationService.assertCanApprove(actor.getUsername(), taskId);
            cimsService.rejectWorkflowTask(taskId, authorized.getUsername(), authorized.getRole(), comments.trim());
            return ResponseEntity.ok(Map.of("success", true, "message", "Task " + taskId + " rejected."));
        } catch (RuntimeException e) {
            return ResponseEntity.status(409).body(Map.of("success", false, "error", e.getMessage() == null ? "Workflow action failed." : e.getMessage()));
        }
    }

    @PostMapping("/tasks/{taskId}/return")
    public ResponseEntity<Map<String, Object>> returnTask(
            @PathVariable String taskId,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String role,
            @RequestParam String correctionNote) {
        User actor = currentActor();
        if (actor == null) {
            return ResponseEntity.status(401).body(Map.of("success", false, "error", "Authentication required."));
        }
        if (correctionNote == null || correctionNote.trim().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "error", "Mandatory return/correction notes required."));
        }
        try {
            User authorized = workflowAuthorizationService.assertCanApprove(actor.getUsername(), taskId);
            cimsService.returnWorkflowTask(taskId, authorized.getUsername(), authorized.getRole(), correctionNote.trim());
            return ResponseEntity.ok(Map.of("success", true, "message", "Task " + taskId + " returned to maker for correction."));
        } catch (RuntimeException e) {
            return ResponseEntity.status(409).body(Map.of("success", false, "error", e.getMessage() == null ? "Workflow action failed." : e.getMessage()));
        }
    }

    @PostMapping("/tasks/{taskId}/resubmit")
    public ResponseEntity<Map<String, Object>> resubmitTask(
            @PathVariable String taskId,
            @RequestParam(required = false) String userId) {
        User actor = currentActor();
        if (actor == null) {
            return ResponseEntity.status(401).body(Map.of("success", false, "error", "Authentication required."));
        }
        try {
            cimsService.resubmitReturnedWorkflowTask(taskId, actor.getId() != null && !actor.getId().isBlank()
                    ? actor.getId() : actor.getUsername());
            return ResponseEntity.ok(Map.of("success", true, "message", "Task resubmitted to the configured checker."));
        } catch (RuntimeException e) {
            return ResponseEntity.status(400).body(Map.of("success", false, "error", e.getMessage()));
        }
    }

    @PostMapping("/bulk-approve")
    public ResponseEntity<Map<String, Object>> bulkApprove(
            @RequestBody List<String> taskIds,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String role,
            @RequestParam(required = false, defaultValue = "Bulk approved by checker") String comments) {
        User actor = currentActor();
        if (actor == null) {
            return ResponseEntity.status(401).body(Map.of("success", false, "error", "Authentication required."));
        }
        if (comments == null || comments.trim().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "error", "A valid approval comment is required for bulk authorization."));
        }
        int approved = 0;
        List<String> failures = new java.util.ArrayList<>();
        for (String id : taskIds) {
            try {
                User authorized = workflowAuthorizationService.assertCanApprove(actor.getUsername(), id);
                cimsService.approveWorkflowTask(id, authorized.getUsername(), authorized.getRole(), comments);
                approved++;
            } catch (RuntimeException e) {
                failures.add(id + ": " + (e.getMessage() == null ? "approval failed" : e.getMessage()));
            }
        }
        boolean success = failures.isEmpty();
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("success", success);
        result.put("approvedCount", approved);
        result.put("failedCount", failures.size());
        result.put("failures", failures);
        return ResponseEntity.status(success ? 200 : 409).body(result);
    }

    @GetMapping("/tasks/{taskId}/history")
    public ResponseEntity<List<ApprovalHistory>> getTaskHistory(@PathVariable String taskId) {
        return ResponseEntity.ok(approvalHistoryRepository.findByWorkflowTaskIdOrderByDecidedAtDesc(taskId));
    }

    @PostMapping("/tasks/{taskId}/raise-exception")
    public ResponseEntity<Map<String, Object>> raiseExceptionDuringWorkflow(
            @PathVariable String taskId,
            @RequestBody Map<String, String> payload) {
        User actor = currentActor();
        if (actor == null) {
            return ResponseEntity.status(401).body(Map.of("success", false, "error", "Authentication required."));
        }
        String excType = payload != null ? payload.getOrDefault("exceptionType", "Missing Mandatory Document") : "Missing Mandatory Document";
        String reason = payload != null ? payload.getOrDefault("reason", "") : "";
        if (reason.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "error", "Exception justification reason is required."));
        }
        try {
            CimsException exc = new CimsException();
            exc.setId("exc-wf-" + UUID.randomUUID().toString().substring(0, 8));
            exc.setExceptionType(excType.trim());
            exc.setFailedRequirement(payload.getOrDefault("failedRequirement", excType));
            exc.setSeverity(payload.getOrDefault("severity", "High"));
            exc.setDescription(reason.trim());
            exc.setResolutionNotes(payload.getOrDefault("comments", reason));
            exc.setStatus("Pending Exception Approval");
            exc.setDetectionSource("WORKFLOW_ESCALATION");
            com.bank.cims.dto.WorkflowActionResultDto dto = workflowExecutionService.raiseMidWorkflowException(
                    taskId, exc, actor.getUsername(), reason.trim());
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", dto.isSuccess());
            body.put("exceptionId", exc.getId());
            body.put("workflowTaskId", dto.getWorkflowTaskId());
            body.put("candidateRole", dto.getCandidateRole());
            body.put("message", dto.getMessage());
            return ResponseEntity.ok(body);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "error", e.getMessage() == null ? "Failed to raise exception." : e.getMessage()));
        }
    }

    // --- Delegations ---
    @GetMapping("/delegations")
    public ResponseEntity<List<Delegation>> getDelegations() {
        return ResponseEntity.ok(delegationRepository.findAll());
    }

    @PostMapping("/delegations")
    public ResponseEntity<Delegation> createDelegation(@RequestBody Delegation delegation) {
        if (delegation.getId() == null || delegation.getId().isBlank()) {
            delegation.setId("del-" + UUID.randomUUID().toString().substring(0, 8));
        }
        delegation.setStatus("Active");
        return ResponseEntity.ok(delegationRepository.save(delegation));
    }

    @PostMapping("/delegations/{id}/revoke")
    public ResponseEntity<Map<String, Object>> revokeDelegation(@PathVariable String id) {
        delegationRepository.findById(id).ifPresent(d -> {
            d.setStatus("Revoked");
            delegationRepository.save(d);
        });
        return ResponseEntity.ok(Map.of("success", true, "message", "Delegation revoked."));
    }
}
