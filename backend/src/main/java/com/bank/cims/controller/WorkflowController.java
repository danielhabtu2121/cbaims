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

    @Autowired(required = false)
    private LoanCollateralLinkRepository loanCollateralLinkRepository;

    @Autowired(required = false)
    private CollateralRepository collateralRepository;

    @Autowired(required = false)
    private LoanAccountRepository loanAccountRepository;

    @Autowired(required = false)
    private CustomerRepository customerRepository;

    @Autowired(required = false)
    private CimsExceptionRepository cimsExceptionRepository;

    @Autowired(required = false)
    private InsurancePolicyRepository insurancePolicyRepository;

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
        Map<String, List<WorkflowTask>> childTasksByParent = new HashMap<>();
        for (WorkflowTask wt : allTasks) {
            if (wt != null && wt.getParentTaskId() != null && !wt.getParentTaskId().isBlank()) {
                childTasksByParent.computeIfAbsent(wt.getParentTaskId(), k -> new ArrayList<>()).add(wt);
            }
        }
        Comparator<ApprovalHistory> chronoOrder = (a, b) -> {
            String da = a.getDecidedAt() != null ? a.getDecidedAt() : "";
            String db = b.getDecidedAt() != null ? b.getDecidedAt() : "";
            return da.compareTo(db);
        };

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
            List<ApprovalHistory> taskHist = mergeLinkedTaskHistory(t, historyByTaskId, childTasksByParent, chronoOrder);
            if (isTaskVisibleToActor(t, actor, canonicalActorRole, scope, isBankWideViewer, taskHist)) {
                t.setApprovalHistory(taskHist);
                List<String> actors = taskHist.stream()
                        .map(ApprovalHistory::getActorId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList();
                t.setActorIds(actors);
                enrichTaskPayloadCustomerContext(t);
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

        List<WorkflowTask> allTasks = workflowTaskRepository.findAll();
        Map<String, List<ApprovalHistory>> historyByTaskId = new LinkedHashMap<>();
        for (ApprovalHistory h : approvalHistoryRepository.findAll()) {
            if (h.getWorkflowTaskId() != null) {
                historyByTaskId.computeIfAbsent(h.getWorkflowTaskId(), k -> new ArrayList<>()).add(h);
            }
        }
        Map<String, List<WorkflowTask>> childTasksByParent = new HashMap<>();
        for (WorkflowTask wt : allTasks) {
            if (wt != null && wt.getParentTaskId() != null && !wt.getParentTaskId().isBlank()) {
                childTasksByParent.computeIfAbsent(wt.getParentTaskId(), k -> new ArrayList<>()).add(wt);
            }
        }
        Comparator<ApprovalHistory> chronoOrder = (a, b) -> {
            String da = a.getDecidedAt() != null ? a.getDecidedAt() : "";
            String db = b.getDecidedAt() != null ? b.getDecidedAt() : "";
            return da.compareTo(db);
        };

        List<WorkflowTask> submissions = new ArrayList<>();
        for (WorkflowTask t : allTasks) {
            if (t == null || "Draft".equalsIgnoreCase(t.getStatus() != null ? t.getStatus().trim() : "")) {
                continue;
            }
            if ("Pending".equalsIgnoreCase(t.getStatus()) || "Pending Exception".equalsIgnoreCase(t.getStatus())) {
                t = workflowExecutionService.syncTaskStageFromLiveConfig(t);
            }
            List<ApprovalHistory> taskHist = mergeLinkedTaskHistory(t, historyByTaskId, childTasksByParent, chronoOrder);
            boolean isMaker = workflowAuthorizationService.isSamePerson(t.getMakerId(), actor);
            boolean isAssignedUser = workflowAuthorizationService.isSamePerson(t.getCandidateUserId(), actor);
            boolean participated = taskHist.stream()
                    .anyMatch(h -> workflowAuthorizationService.isSamePerson(h.getActorId(), actor));
            boolean inCheckerScope = isTaskVisibleToActor(t, actor, canonicalActorRole, scope, isBankWideViewer, taskHist)
                    && roleHierarchyService.isAuthorizedToActOn(canonicalActorRole, t.getCandidateRole());
            if (isMaker || isAssignedUser || participated || inCheckerScope) {
                t.setApprovalHistory(taskHist);
                t.setActorIds(taskHist.stream().map(ApprovalHistory::getActorId).filter(Objects::nonNull).distinct().toList());
                enrichTaskPayloadCustomerContext(t);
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

    private void enrichTaskPayloadCustomerContext(WorkflowTask t) {
        if (t == null || t.getEntityId() == null) return;
        String payloadJson = t.getPayloadDiffJson();
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            Map<String, Object> payload = new LinkedHashMap<>();
            if (payloadJson != null && !payloadJson.isBlank()) {
                try {
                    payload.putAll(mapper.readValue(payloadJson, Map.class));
                } catch (Exception ignored) {}
            }
            Object existingName = payload.get("customerName");
            Object existingCif = payload.get("customerCif");
            if (existingName != null && !String.valueOf(existingName).isBlank()
                    && existingCif != null && !String.valueOf(existingCif).isBlank()) {
                return;
            }
            String entityType = t.getEntityType() != null ? t.getEntityType() : "";
            String entityTypeLower = entityType.toLowerCase(Locale.ROOT);
            LoanCollateralLink link = null;
            Collateral col = null;
            LoanAccount loan = null;
            CimsException exc = null;

            if ("CimsException".equalsIgnoreCase(entityType) || "Exception".equalsIgnoreCase(entityType)) {
                if (cimsExceptionRepository != null) {
                    exc = cimsExceptionRepository.findById(t.getEntityId()).orElse(null);
                }
                if (exc != null) {
                    payload.putIfAbsent("exceptionId", exc.getId());
                    payload.putIfAbsent("exceptionType", exc.getExceptionType());
                    if (exc.getCollateralId() != null) payload.putIfAbsent("collateralId", exc.getCollateralId());
                    if (exc.getCollateralCode() != null) payload.putIfAbsent("collateralCode", exc.getCollateralCode());
                    if (exc.getFacilityId() != null) payload.putIfAbsent("loanAccountId", exc.getFacilityId());
                    if (exc.getLoanReference() != null) payload.putIfAbsent("loanReference", exc.getLoanReference());
                    if (exc.getCustomerId() != null) payload.putIfAbsent("customerId", exc.getCustomerId());
                    if (exc.getCustomerCif() != null) payload.putIfAbsent("customerCif", exc.getCustomerCif());
                    if ("LoanCollateralLink".equalsIgnoreCase(exc.getEntityType()) && loanCollateralLinkRepository != null && exc.getEntityId() != null) {
                        link = loanCollateralLinkRepository.findById(exc.getEntityId()).orElse(null);
                    }
                }
            } else if (entityTypeLower.contains("link") && loanCollateralLinkRepository != null) {
                link = loanCollateralLinkRepository.findById(t.getEntityId()).orElse(null);
            } else if (entityTypeLower.contains("collateral")) {
                payload.putIfAbsent("collateralId", t.getEntityId());
            } else if ((entityTypeLower.contains("policy") || entityTypeLower.contains("insurance")) && insurancePolicyRepository != null) {
                InsurancePolicy policy = insurancePolicyRepository.findById(t.getEntityId()).orElse(null);
                if (policy != null) {
                    if (policy.getPolicyNumber() != null) payload.putIfAbsent("policyNumber", policy.getPolicyNumber());
                    if (policy.getCollateralId() != null) payload.putIfAbsent("collateralId", policy.getCollateralId());
                    if (policy.getCustomerId() != null) payload.putIfAbsent("customerId", policy.getCustomerId());
                }
            }

            if (link != null) {
                payload.putIfAbsent("linkId", link.getId());
                if (link.getCollateralId() != null) payload.putIfAbsent("collateralId", link.getCollateralId());
                if (link.getLoanAccountId() != null) payload.putIfAbsent("loanAccountId", link.getLoanAccountId());
                if (link.getCustomerId() != null) payload.putIfAbsent("customerId", link.getCustomerId());
                if (link.getConsentDocumentRef() != null) payload.putIfAbsent("consentDocumentRef", link.getConsentDocumentRef());
                payload.putIfAbsent("allocatedAmount", link.getAllocatedAmount());
            }

            String colRef = payload.get("collateralId") != null ? String.valueOf(payload.get("collateralId")) : null;
            if (colRef != null && collateralRepository != null) {
                col = collateralRepository.findById(colRef).or(() -> collateralRepository.findByCode(colRef)).orElse(null);
            }
            if (col != null) {
                payload.putIfAbsent("collateralCode", col.getCode());
                payload.putIfAbsent("collateralDescription", col.getDescription());
                payload.putIfAbsent("collateralCategory", col.getCategory());
                payload.putIfAbsent("collateralType", col.getType());
                if (col.getCustomerId() != null) payload.putIfAbsent("customerId", col.getCustomerId());
            }

            String loanRef = payload.get("loanAccountId") != null ? String.valueOf(payload.get("loanAccountId")) : null;
            if (loanRef != null && loanAccountRepository != null) {
                loan = loanAccountRepository.findById(loanRef).orElse(null);
            }
            if (loan != null) {
                payload.putIfAbsent("loanReference", loan.getLoanReference());
                payload.putIfAbsent("accountNumber", loan.getAccountNumber());
                if (loan.getCustomerId() != null) payload.put("customerId", loan.getCustomerId());
                if (loan.getCustomerName() != null) payload.putIfAbsent("customerName", loan.getCustomerName());
            }

            String custRef = null;
            for (String key : List.of("customerId", "borrowerCustomerId", "customerCif", "borrowerCif")) {
                Object val = payload.get(key);
                if (val != null && !String.valueOf(val).isBlank()) {
                    custRef = String.valueOf(val).trim();
                    break;
                }
            }
            if (custRef != null && customerRepository != null) {
                final String custLookup = custRef;
                Customer cust = customerRepository.findById(custLookup)
                        .or(() -> customerRepository.findFirstByCifIgnoreCase(custLookup))
                        .orElse(null);
                if (cust != null) {
                    if (cust.getName() != null) payload.put("customerName", cust.getName());
                    if (cust.getCif() != null) payload.put("customerCif", cust.getCif());
                }
            }
            if (!payload.isEmpty()) {
                t.setPayloadDiffJson(mapper.writeValueAsString(payload));
            }
        } catch (Exception ignored) {}
    }

    private List<ApprovalHistory> mergeLinkedTaskHistory(
            WorkflowTask task,
            Map<String, List<ApprovalHistory>> historyByTaskId,
            Map<String, List<WorkflowTask>> childTasksByParent,
            Comparator<ApprovalHistory> chronoOrder) {
        Map<String, ApprovalHistory> merged = new LinkedHashMap<>();
        if (task != null && task.getId() != null) {
            for (ApprovalHistory h : historyByTaskId.getOrDefault(task.getId(), List.of())) {
                if (h != null && h.getId() != null) merged.putIfAbsent(h.getId(), h);
            }
            if (task.getParentTaskId() != null && !task.getParentTaskId().isBlank()) {
                for (ApprovalHistory h : historyByTaskId.getOrDefault(task.getParentTaskId(), List.of())) {
                    if (h != null && h.getId() != null) merged.putIfAbsent(h.getId(), h);
                }
            }
            for (WorkflowTask child : childTasksByParent.getOrDefault(task.getId(), List.of())) {
                if (child != null && child.getId() != null) {
                    for (ApprovalHistory h : historyByTaskId.getOrDefault(child.getId(), List.of())) {
                        if (h != null && h.getId() != null) merged.putIfAbsent(h.getId(), h);
                    }
                }
            }
        }
        List<ApprovalHistory> ordered = new ArrayList<>(merged.values());
        ordered.sort(chronoOrder);
        return ordered;
    }

    private boolean isTaskVisibleToActor(WorkflowTask t, User actor, String canonicalActorRole,
                                         AuthorizationScopeService.Scope scope, boolean isBankWideViewer,
                                         List<ApprovalHistory> taskHistory) {
        if (t == null) return false;
        boolean isExceptionTask = "EXCEPTION".equalsIgnoreCase(t.getWorkflowKind())
                || "CimsException".equalsIgnoreCase(t.getEntityType())
                || "Exception".equalsIgnoreCase(t.getEntityType())
                || "APPROVE_EXCEPTION".equalsIgnoreCase(t.getActionType());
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
                return isExceptionTask;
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
        // 5. District-level (DISTDIR, SRMGMT): strictly scoped to tasks & exceptions in their assigned district
        if (RoleHierarchyService.isDistrictScopedRole(canonicalActorRole)) {
            String taskDist = workflowAuthorizationService.resolveTaskDistrict(t);
            if (taskDist == null || taskDist.isBlank()) return false;
            java.util.Set<String> userDistTokens = workflowAuthorizationService.resolveUserDistrictTokens(actor);
            if (userDistTokens.isEmpty()) return false;
            return workflowAuthorizationService.expandDistrictTokens(taskDist).stream().anyMatch(userDistTokens::contains);
        }
        // 6. Branch-level (RM, BRMGR, MGRCOLLDOC, COLLDOCOFF, etc.): scoped to branch & segment + stage/workflow participation
        if ("Pending".equalsIgnoreCase(t.getStatus())
                && roleHierarchyService.isAuthorizedToActOn(canonicalActorRole, t.getCandidateRole())) {
            try {
                workflowAuthorizationService.assertOrganizationalScope(actor, t);
                return true;
            } catch (IllegalStateException outOfScope) {
                return false;
            }
        }
        // Non-pending tasks and exceptions in the same operating branch for Branch Managers
        if ("BRMGR".equalsIgnoreCase(canonicalActorRole)) {
            String taskBr = workflowAuthorizationService.resolveTaskBranch(t);
            return taskBr != null && scope.branchAllowed(taskBr)
                    && (!isExceptionTask || "BRMGR".equalsIgnoreCase(t.getCandidateRole()) || participated);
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
        WorkflowTask task = workflowTaskRepository.findById(taskId).orElse(null);
        Map<String, ApprovalHistory> merged = new LinkedHashMap<>();
        List<String> taskIds = new ArrayList<>();
        taskIds.add(taskId);
        if (task != null) {
            if (task.getParentTaskId() != null && !task.getParentTaskId().isBlank()) {
                taskIds.add(task.getParentTaskId());
            }
            for (WorkflowTask child : workflowTaskRepository.findByParentTaskId(taskId)) {
                if (child != null && child.getId() != null) {
                    taskIds.add(child.getId());
                }
            }
        }
        for (String tid : taskIds.stream().distinct().toList()) {
            for (ApprovalHistory h : approvalHistoryRepository.findByWorkflowTaskIdOrderByDecidedAtDesc(tid)) {
                if (h != null && h.getId() != null) merged.putIfAbsent(h.getId(), h);
            }
        }
        List<ApprovalHistory> ordered = new ArrayList<>(merged.values());
        ordered.sort((a, b) -> {
            String da = a.getDecidedAt() != null ? a.getDecidedAt() : "";
            String db = b.getDecidedAt() != null ? b.getDecidedAt() : "";
            return da.compareTo(db);
        });
        return ResponseEntity.ok(ordered);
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
