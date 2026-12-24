package com.bank.cims.service;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.ad.ActiveDirectoryProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CompletableFuture;

@Service
public class AccessRequestService {

    private static final Logger log = LoggerFactory.getLogger(AccessRequestService.class);

    private final AccessRequestRepository accessRequestRepository;
    private final AccessRequestHistoryRepository historyRepository;
    private final OnboardingSessionRepository onboardingSessionRepository;
    private final OrgUnitAuthorityRepository authorityRepository;
    private final OrganizationalUnitRepository orgUnitRepository;
    private final BranchRepository branchRepository;
    private final BusinessSegmentRepository businessSegmentRepository;
    private final UserRepository userRepository;
    private final AccessRequestAuthorityResolver authorityResolver;
    private final UserProvisioningService userProvisioningService;
    private final CimsService cimsService;
    private final NotificationService notificationService;

    public AccessRequestService(
            AccessRequestRepository accessRequestRepository,
            AccessRequestHistoryRepository historyRepository,
            OnboardingSessionRepository onboardingSessionRepository,
            OrgUnitAuthorityRepository authorityRepository,
            OrganizationalUnitRepository orgUnitRepository,
            BranchRepository branchRepository,
            BusinessSegmentRepository businessSegmentRepository,
            UserRepository userRepository,
            AccessRequestAuthorityResolver authorityResolver,
            UserProvisioningService userProvisioningService,
            CimsService cimsService,
            NotificationService notificationService) {
        this.accessRequestRepository = accessRequestRepository;
        this.historyRepository = historyRepository;
        this.onboardingSessionRepository = onboardingSessionRepository;
        this.authorityRepository = authorityRepository;
        this.orgUnitRepository = orgUnitRepository;
        this.branchRepository = branchRepository;
        this.businessSegmentRepository = businessSegmentRepository;
        this.userRepository = userRepository;
        this.authorityResolver = authorityResolver;
        this.userProvisioningService = userProvisioningService;
        this.cimsService = cimsService;
        this.notificationService = notificationService;
    }

    /**
     * Derives cautious optional prefill hints from AD attributes ONLY when there is an unambiguous catalog match.
     * Unreliable or ambiguous values leave the form fields unselected for employee correction.
     */
    public Map<String, Object> derivePrefillSuggestions(OnboardingSession session) {
        Map<String, Object> hints = new LinkedHashMap<>();
        if (session == null) return hints;

        String dept = session.getAdRawDepartment();
        String title = session.getAdRawTitle();

        if (dept != null && !dept.isBlank()) {
            String trimmedDept = dept.trim();
            List<Branch> branchMatches = branchRepository.findAll().stream()
                    .filter(b -> b.isActive() && !"DistrictOffice".equalsIgnoreCase(b.getType()))
                    .filter(b -> trimmedDept.equalsIgnoreCase(b.getName()) || trimmedDept.equalsIgnoreCase(b.getCode()))
                    .toList();
            if (branchMatches.size() == 1) {
                Branch b = branchMatches.get(0);
                hints.put("branch", b.getName());
                hints.put("branchId", b.getId());
                if (b.getCanonicalDistrictId() != null) {
                    hints.put("districtId", b.getCanonicalDistrictId());
                }
            }

            List<OrganizationalUnit> distMatches = orgUnitRepository.findByUnitTypeAndActiveTrue("DISTRICT").stream()
                    .filter(d -> trimmedDept.equalsIgnoreCase(d.getName()) || trimmedDept.equalsIgnoreCase(d.getCode()))
                    .toList();
            if (distMatches.size() == 1) {
                hints.put("districtId", distMatches.get(0).getId());
                hints.put("district", distMatches.get(0).getName());
            }

            List<OrganizationalUnit> cpcMatches = orgUnitRepository.findByActiveTrue().stream()
                    .filter(u -> u.getProcessingCenterCode() != null && !u.getProcessingCenterCode().isBlank())
                    .filter(u -> trimmedDept.equalsIgnoreCase(u.getName())
                            || trimmedDept.equalsIgnoreCase(u.getCode())
                            || trimmedDept.equalsIgnoreCase(u.getProcessingCenterCode()))
                    .toList();
            if (cpcMatches.size() == 1) {
                hints.put("processingCenter", cpcMatches.get(0).getProcessingCenterCode());
            }
        }

        if (title != null && !title.isBlank()) {
            String t = title.trim().toUpperCase(Locale.ROOT);
            if ("BRANCH MANAGER".equals(t) || "BRMGR".equals(t)) {
                hints.put("role", "BRMGR");
            } else if ("DISTRICT DIRECTOR".equals(t) || "DISTDIR".equals(t)) {
                hints.put("role", "DISTDIR");
            } else if ("RELATIONSHIP MANAGER".equals(t) || "RM".equals(t)) {
                hints.put("role", "RM");
            } else if ("RELATIONSHIP OFFICER".equals(t) || "RO".equals(t)) {
                hints.put("role", "RO");
            }
        }
        return hints;
    }

    public Map<String, Object> getOnboardingContext(String sessionId) {
        OnboardingSession session = requireActiveOnboardingSession(sessionId);
        List<AccessRequest> requests = accessRequestRepository.findByAdObjectGuidOrderByCreatedAtDesc(session.getAdObjectGuid());
        AccessRequest latest = requests.isEmpty() ? null : requests.get(0);
        List<AccessRequestHistory> history = latest != null
                ? historyRepository.findByAccessRequestIdOrderByCreatedAtAsc(latest.getId())
                : List.of();

        Map<String, Object> adProfile = new LinkedHashMap<>();
        adProfile.put("adObjectGuid", session.getAdObjectGuid());
        adProfile.put("employeeId", session.getEmployeeId());
        adProfile.put("username", session.getAdUsername());
        adProfile.put("fullName", session.getFullName());
        adProfile.put("email", session.getEmail());
        adProfile.put("phone", session.getPhone());
        adProfile.put("department", session.getAdRawDepartment());
        adProfile.put("title", session.getAdRawTitle());

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("adProfile", adProfile);
        res.put("prefillSuggestions", derivePrefillSuggestions(session));
        res.put("accessRequest", latest);
        res.put("history", history);
        res.put("allRequests", requests);
        return res;
    }

    public Map<String, Object> getOnboardingReferenceData() {
        List<Branch> branches = branchRepository.findAll().stream()
                .filter(b -> b.isActive() && !"DistrictOffice".equalsIgnoreCase(b.getType()))
                .toList();
        List<OrganizationalUnit> districts = orgUnitRepository.findByUnitTypeAndActiveTrue("DISTRICT");
        List<OrganizationalUnit> orgUnits = orgUnitRepository.findByActiveTrue();
        List<BusinessSegment> segments = businessSegmentRepository.findAll();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("branches", branches);
        data.put("districts", districts);
        data.put("orgUnits", orgUnits);
        data.put("segments", segments);
        return data;
    }

    @Transactional
    public Map<String, Object> submitOrResubmitRequest(String sessionId, Map<String, Object> payload) {
        OnboardingSession session = requireActiveOnboardingSession(sessionId);

        // Ensure user is not already provisioned
        Optional<User> existingActive = userRepository.findByAdObjectGuid(session.getAdObjectGuid());
        if (existingActive.isPresent()) {
            throw new IllegalStateException("An active CBAIMS user account already exists for your Active Directory identity. Please sign in normally.");
        }

        String justification = str(payload.get("justification"));
        if (justification == null || justification.isBlank()) {
            throw new IllegalArgumentException("Access-request justification is required.");
        }

        String role = str(payload.get("role"));
        if (role == null || role.isBlank()) {
            throw new IllegalArgumentException("Role is required.");
        }

        String segment = str(payload.get("segment"));
        List<String> segmentIdsList = parseStringList(payload.get("segmentIds"));
        if ((segment == null || segment.isBlank()) && !segmentIdsList.isEmpty()) {
            segment = segmentIdsList.get(0);
        }
        if (segment == null || segment.isBlank()) {
            segment = "Corporate Banking";
        }
        if (segmentIdsList.isEmpty()) {
            segmentIdsList = List.of(segment);
        }

        List<AccessRequest> activeReqs = accessRequestRepository.findByAdObjectGuidAndStatusInOrderByCreatedAtDesc(
                session.getAdObjectGuid(), List.of("PENDING_APPROVAL", "RETURNED"));

        AccessRequest req;
        String historyAction;
        if (!activeReqs.isEmpty()) {
            AccessRequest existingReq = activeReqs.get(0);
            if ("PENDING_APPROVAL".equalsIgnoreCase(existingReq.getStatus())) {
                throw new IllegalStateException("You already have a pending access request (" + existingReq.getRequestNumber() + ") awaiting approval.");
            }
            req = existingReq;
            historyAction = "RESUBMITTED";
        } else {
            req = new AccessRequest();
            req.setId("acr-" + UUID.randomUUID().toString().substring(0, 12));
            req.setRequestNumber("AR-" + LocalDate.now().getYear() + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT));
            req.setCreatedAt(LocalDateTime.now());
            historyAction = "SUBMITTED";
        }

        // Authoritative identity comes strictly from verified OnboardingSession (AD profile)
        req.setAdObjectGuid(session.getAdObjectGuid());
        req.setEmployeeId(session.getEmployeeId());
        req.setAdUsername(session.getAdUsername());
        req.setFullName(session.getFullName());
        req.setEmail(session.getEmail());
        String suppliedPhone = str(payload.get("phone"));
        req.setPhone(suppliedPhone != null && !suppliedPhone.isBlank() ? suppliedPhone : session.getPhone());

        req.setRequestedRole(RoleHierarchyService.canonicalizeRoleList(role));
        req.setRequestedBranch(str(payload.get("branch")));
        req.setRequestedBranchId(str(payload.get("branchId")));
        req.setRequestedDistrict(str(payload.get("district")));
        req.setRequestedDistrictId(str(payload.get("districtId")));
        req.setRequestedProcessingCenter(str(payload.get("processingCenter")));
        req.setRequestedSegment(segment);
        req.setRequestedSegmentIds(String.join(",", segmentIdsList));
        String bankingType = str(payload.get("bankingType"));
        req.setRequestedBankingType(bankingType != null && !bankingType.isBlank() ? bankingType.toUpperCase(Locale.ROOT) : "ALL");
        req.setJustification(justification.trim());
        req.setAdDepartmentSnapshot(session.getAdRawDepartment());
        req.setAdTitleSnapshot(session.getAdRawTitle());

        AccessRequestAuthorityResolver.RoutingResult routing = authorityResolver.resolveAndValidate(req);
        req.setRequestedRole(routing.normalizedRole());
        req.setRequestedBranch(routing.normalizedBranch());
        req.setRequestedBranchId(routing.normalizedBranchId());
        req.setRequestedDistrict(routing.normalizedDistrict());
        req.setRequestedDistrictId(routing.normalizedDistrictId());
        req.setRequestedProcessingCenter(routing.normalizedProcessingCenter());

        req.setStatus("PENDING_APPROVAL");
        req.setApprovalTier(routing.approvalTier());
        req.setRequiredApproverRole(routing.requiredApproverRole());
        req.setTargetAuthorityUnitType(routing.targetAuthorityUnitType());
        req.setTargetAuthorityUnitId(routing.targetAuthorityUnitId());
        req.setAssignedApproverUserId(routing.assignedApproverUserId());
        req.setAssignedApproverName(routing.assignedApproverName());
        req.setRoutingWarning(routing.routingWarning());
        req.setUpdatedAt(LocalDateTime.now());

        AccessRequest saved = accessRequestRepository.save(req);
        recordHistory(saved.getId(), session.getAdUsername(), "ONBOARDING", historyAction, justification.trim());

        cimsService.logAudit(session.getAdUsername(), "ONBOARDING", "ACCESS_REQUEST_" + historyAction,
                "AccessRequest", saved.getId(), "Role/Scope", "None",
                saved.getRequestedRole() + " | " + saved.getRequestedBranch() + " | " + saved.getApprovalTier(),
                "Employee submitted access request " + saved.getRequestNumber());

        notifyAssignedApprover(saved);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        out.put("accessRequest", saved);
        out.put("history", historyRepository.findByAccessRequestIdOrderByCreatedAtAsc(saved.getId()));
        return out;
    }

    @Transactional
    public AccessRequest cancelRequest(String sessionId, String requestId, String comments) {
        OnboardingSession session = requireActiveOnboardingSession(sessionId);
        AccessRequest req = accessRequestRepository.findById(requestId)
                .orElseThrow(() -> new IllegalArgumentException("Access request not found: " + requestId));
        if (!session.getAdObjectGuid().equalsIgnoreCase(req.getAdObjectGuid())) {
            throw new AccessDeniedException("You may only cancel your own access request.");
        }
        if (!"PENDING_APPROVAL".equalsIgnoreCase(req.getStatus()) && !"RETURNED".equalsIgnoreCase(req.getStatus())) {
            throw new IllegalStateException("Only pending or returned access requests can be cancelled.");
        }
        req.setStatus("CANCELLED");
        req.setDecisionAt(LocalDateTime.now());
        req.setDecisionBy(session.getAdUsername());
        req.setDecisionRole("ONBOARDING");
        req.setDecisionComments(comments != null ? comments : "Cancelled by applicant");
        req.setUpdatedAt(LocalDateTime.now());
        AccessRequest saved = accessRequestRepository.save(req);
        recordHistory(saved.getId(), session.getAdUsername(), "ONBOARDING", "CANCELLED", saved.getDecisionComments());
        cimsService.logAudit(session.getAdUsername(), "ONBOARDING", "ACCESS_REQUEST_CANCELLED",
                "AccessRequest", saved.getId(), "Status", "PENDING_APPROVAL", "CANCELLED", saved.getDecisionComments());
        return saved;
    }

    public List<AccessRequest> listPendingForApprover(User actor) {
        if (actor == null || !actor.isActive()) {
            throw new AccessDeniedException("Authenticated active approver is required.");
        }
        List<AccessRequest> pending = accessRequestRepository.findByStatusInOrderByCreatedAtDesc(
                List.of("PENDING_APPROVAL", "RETURNED"));
        return pending.stream()
                .filter(req -> "PENDING_APPROVAL".equalsIgnoreCase(req.getStatus()))
                .filter(req -> authorityResolver.canActorActOnRequest(actor, req))
                .toList();
    }

    public List<AccessRequest> listAllForAdmin(String statusFilter) {
        if (statusFilter != null && !statusFilter.isBlank() && !"ALL".equalsIgnoreCase(statusFilter.trim())) {
            return accessRequestRepository.findByStatusOrderByCreatedAtDesc(statusFilter.trim().toUpperCase(Locale.ROOT));
        }
        return accessRequestRepository.findAllByOrderByCreatedAtDesc();
    }

    public Map<String, Object> getRequestDetail(String requestId, User actor) {
        AccessRequest req = accessRequestRepository.findById(requestId)
                .orElseThrow(() -> new IllegalArgumentException("Access request not found: " + requestId));
        boolean isAdmin = authorityResolver.hasCanonicalRole(actor, "SYSADMIN");
        if (!isAdmin && !authorityResolver.canActorActOnRequest(actor, req)) {
            throw new AccessDeniedException("You are not authorized to inspect this access request.");
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("accessRequest", req);
        res.put("history", historyRepository.findByAccessRequestIdOrderByCreatedAtAsc(req.getId()));
        return res;
    }

    @Transactional
    public Map<String, Object> approveRequest(String requestId, User actor, Map<String, Object> body) {
        if (actor == null || !actor.isActive()) {
            throw new AccessDeniedException("Authenticated approver is required.");
        }
        AccessRequest req = accessRequestRepository.findById(requestId)
                .orElseThrow(() -> new IllegalArgumentException("Access request not found: " + requestId));
        if (!"PENDING_APPROVAL".equalsIgnoreCase(req.getStatus())) {
            throw new IllegalStateException("Access request is not in PENDING_APPROVAL state (current: " + req.getStatus() + ").");
        }
        if (authorityResolver.isSamePerson(req, actor)) {
            throw new AccessDeniedException("Self-approval of your own access request is strictly prohibited.");
        }
        if (authorityResolver.isCircularApproval(req, actor)) {
            throw new AccessDeniedException("Circular approval detected: approver and applicant have a cyclic organizational authority relationship.");
        }
        if (!authorityResolver.canActorActOnRequest(actor, req)) {
            throw new AccessDeniedException("You do not hold approval authority for this organizational access request.");
        }

        String adjRole = body != null ? str(body.get("approvedRole")) : null;
        String adjBranch = body != null ? str(body.get("approvedBranch")) : null;
        String adjDistrict = body != null ? str(body.get("approvedDistrict")) : null;
        String adjCpc = body != null ? str(body.get("approvedProcessingCenter")) : null;
        String adjSegment = body != null ? str(body.get("approvedSegment")) : null;
        String adjSegmentIds = body != null ? joinList(body.get("approvedSegmentIds")) : null;
        String adjBankingType = body != null ? str(body.get("approvedBankingType")) : null;
        String comments = body != null ? str(body.get("comments")) : null;

        authorityResolver.validateApprovalAdjustments(actor, req, adjRole, adjBranch, adjDistrict, adjCpc);

        if (adjRole != null && !adjRole.isBlank()) {
            req.setApprovedRole(RoleHierarchyService.canonicalizeRoleList(adjRole));
        }
        if (adjBranch != null && !adjBranch.isBlank()) {
            Branch b = authorityResolver.resolveBranch(adjBranch, adjBranch);
            req.setApprovedBranch(b != null ? b.getName() : adjBranch);
            req.setApprovedBranchId(b != null ? b.getId() : null);
        }
        if (adjDistrict != null && !adjDistrict.isBlank()) {
            OrganizationalUnit d = authorityResolver.resolveDistrict(adjDistrict, adjDistrict);
            req.setApprovedDistrict(d != null ? d.getName() : adjDistrict);
            req.setApprovedDistrictId(d != null ? d.getId() : null);
        }
        if (adjCpc != null && !adjCpc.isBlank()) {
            req.setApprovedProcessingCenter(AuthorizationScopeService.Scope.canonicalProcessingCenter(adjCpc));
        }
        if (adjSegment != null && !adjSegment.isBlank()) {
            req.setApprovedSegment(adjSegment);
        }
        if (adjSegmentIds != null && !adjSegmentIds.isBlank()) {
            req.setApprovedSegmentIds(adjSegmentIds);
        }
        if (adjBankingType != null && !adjBankingType.isBlank()) {
            req.setApprovedBankingType(adjBankingType.toUpperCase(Locale.ROOT));
        }

        // Provision account through the single shared UserProvisioningService
        User provisionedUser = userProvisioningService.provisionFromAccessRequest(req, actor.getUsername(), actor.getRole());

        req.setStatus("APPROVED");
        req.setDecisionBy(actor.getUsername());
        req.setDecisionRole(actor.getRole());
        req.setDecisionAt(LocalDateTime.now());
        req.setDecisionComments(comments != null && !comments.isBlank() ? comments : "Approved");
        req.setProvisionedUserId(provisionedUser.getId());
        req.setUpdatedAt(LocalDateTime.now());

        AccessRequest saved = accessRequestRepository.save(req);

        // Revoke active onboarding sessions once user has been provisioned
        List<OnboardingSession> openSessions = onboardingSessionRepository.findByAdObjectGuidAndRevokedFalse(saved.getAdObjectGuid());
        for (OnboardingSession s : openSessions) {
            s.setRevoked(true);
        }
        if (!openSessions.isEmpty()) {
            onboardingSessionRepository.saveAll(openSessions);
        }

        recordHistory(saved.getId(), actor.getUsername(), actor.getRole(), "APPROVED", saved.getDecisionComments());
        cimsService.logAudit(actor.getUsername(), actor.getRole(), "ACCESS_REQUEST_APPROVED",
                "AccessRequest", saved.getId(), "ProvisionedUser", "Pending", provisionedUser.getId(),
                "Approved request " + saved.getRequestNumber() + " and provisioned " + provisionedUser.getUsername());

        notifyApplicant(saved, "APPROVED");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        out.put("accessRequest", saved);
        out.put("provisionedUser", userProvisioningService.safeUser(provisionedUser));
        out.put("history", historyRepository.findByAccessRequestIdOrderByCreatedAtAsc(saved.getId()));
        return out;
    }

    @Transactional
    public AccessRequest rejectRequest(String requestId, User actor, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Rejection reason is mandatory.");
        }
        AccessRequest req = validatePendingDecisionAccess(requestId, actor);
        req.setStatus("REJECTED");
        req.setDecisionBy(actor.getUsername());
        req.setDecisionRole(actor.getRole());
        req.setDecisionAt(LocalDateTime.now());
        req.setDecisionComments(reason.trim());
        req.setUpdatedAt(LocalDateTime.now());
        AccessRequest saved = accessRequestRepository.save(req);
        recordHistory(saved.getId(), actor.getUsername(), actor.getRole(), "REJECTED", reason.trim());
        cimsService.logAudit(actor.getUsername(), actor.getRole(), "ACCESS_REQUEST_REJECTED",
                "AccessRequest", saved.getId(), "Status", "PENDING_APPROVAL", "REJECTED", reason.trim());
        notifyApplicant(saved, "REJECTED");
        return saved;
    }

    @Transactional
    public AccessRequest returnRequest(String requestId, User actor, String comments) {
        if (comments == null || comments.isBlank()) {
            throw new IllegalArgumentException("Return reason/comments are required.");
        }
        AccessRequest req = validatePendingDecisionAccess(requestId, actor);
        req.setStatus("RETURNED");
        req.setDecisionBy(actor.getUsername());
        req.setDecisionRole(actor.getRole());
        req.setDecisionAt(LocalDateTime.now());
        req.setDecisionComments(comments.trim());
        req.setUpdatedAt(LocalDateTime.now());
        AccessRequest saved = accessRequestRepository.save(req);
        recordHistory(saved.getId(), actor.getUsername(), actor.getRole(), "RETURNED", comments.trim());
        cimsService.logAudit(actor.getUsername(), actor.getRole(), "ACCESS_REQUEST_RETURNED",
                "AccessRequest", saved.getId(), "Status", "PENDING_APPROVAL", "RETURNED", comments.trim());
        notifyApplicant(saved, "RETURNED");
        return saved;
    }

    @Transactional
    public AccessRequest recalculateRouting(String requestId, User adminActor) {
        AccessRequest req = accessRequestRepository.findById(requestId)
                .orElseThrow(() -> new IllegalArgumentException("Access request not found: " + requestId));
        if (!"PENDING_APPROVAL".equalsIgnoreCase(req.getStatus()) && !"RETURNED".equalsIgnoreCase(req.getStatus())) {
            return req;
        }
        AccessRequestAuthorityResolver.RoutingResult routing = authorityResolver.resolveAndValidate(req);
        req.setApprovalTier(routing.approvalTier());
        req.setRequiredApproverRole(routing.requiredApproverRole());
        req.setTargetAuthorityUnitType(routing.targetAuthorityUnitType());
        req.setTargetAuthorityUnitId(routing.targetAuthorityUnitId());
        req.setAssignedApproverUserId(routing.assignedApproverUserId());
        req.setAssignedApproverName(routing.assignedApproverName());
        req.setRoutingWarning(routing.routingWarning());
        req.setUpdatedAt(LocalDateTime.now());
        AccessRequest saved = accessRequestRepository.save(req);
        recordHistory(saved.getId(), adminActor != null ? adminActor.getUsername() : "SYSTEM", "SYSADMIN",
                "REASSIGNED", "Re-evaluated routing -> approver: " + (saved.getAssignedApproverName() != null ? saved.getAssignedApproverName() : "Unassigned"));
        return saved;
    }

    @Transactional
    public OrgUnitAuthority saveOrgUnitAuthority(Map<String, Object> payload, String adminUsername) {
        String targetType = str(payload.get("targetType"));
        String targetId = str(payload.get("targetId"));
        String authorityRole = str(payload.get("authorityRole"));
        String userId = str(payload.get("userId"));
        if (targetType == null || targetId == null || authorityRole == null || userId == null) {
            throw new IllegalArgumentException("targetType, targetId, authorityRole, and userId are mandatory.");
        }
        User targetUser = userRepository.findById(userId)
                .or(() -> userRepository.findByUsernameIgnoreCase(userId))
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));
        if (!targetUser.isActive()) {
            throw new IllegalArgumentException("Cannot assign an inactive user as an organizational authority.");
        }

        String id = str(payload.get("id"));
        OrgUnitAuthority auth = (id != null && !id.isBlank())
                ? authorityRepository.findById(id).orElseGet(OrgUnitAuthority::new)
                : new OrgUnitAuthority();
        if (auth.getId() == null) {
            auth.setId("oua-" + UUID.randomUUID().toString().substring(0, 10));
            auth.setCreatedAt(LocalDateTime.now());
        }
        auth.setTargetType(targetType.trim().toUpperCase(Locale.ROOT));
        auth.setTargetId(targetId.trim());
        auth.setAuthorityRole(authorityRole.trim().toUpperCase(Locale.ROOT));
        auth.setUserId(targetUser.getId());
        auth.setPrimary(payload.get("isPrimary") == null || Boolean.parseBoolean(String.valueOf(payload.get("isPrimary"))));
        auth.setActive(payload.get("active") == null || Boolean.parseBoolean(String.valueOf(payload.get("active"))));
        auth.setAssignedBy(adminUsername);
        auth.setUpdatedAt(LocalDateTime.now());

        OrgUnitAuthority saved = authorityRepository.save(auth);
        cimsService.logAudit(adminUsername, "SYSADMIN", "ORG_AUTHORITY_SAVED",
                "OrgUnitAuthority", saved.getId(), saved.getAuthorityRole(), saved.getTargetId(),
                targetUser.getUsername(), "Assigned organizational approval authority");

        // Re-evaluate any pending requests targeting this unit/branch
        List<AccessRequest> pending = accessRequestRepository.findByStatusOrderByCreatedAtDesc("PENDING_APPROVAL");
        for (AccessRequest pr : pending) {
            if (pr.getAssignedApproverUserId() == null
                    || (saved.getTargetId().equalsIgnoreCase(pr.getTargetAuthorityUnitId()))) {
                AccessRequestAuthorityResolver.RoutingResult res = authorityResolver.resolveAndValidate(pr);
                pr.setAssignedApproverUserId(res.assignedApproverUserId());
                pr.setAssignedApproverName(res.assignedApproverName());
                pr.setRoutingWarning(res.routingWarning());
                pr.setUpdatedAt(LocalDateTime.now());
                accessRequestRepository.save(pr);
            }
        }
        return saved;
    }

    @Transactional
    public void deactivateOrgUnitAuthority(String id, String adminUsername) {
        OrgUnitAuthority auth = authorityRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Authority mapping not found: " + id));
        auth.setActive(false);
        auth.setUpdatedAt(LocalDateTime.now());
        authorityRepository.save(auth);
        cimsService.logAudit(adminUsername, "SYSADMIN", "ORG_AUTHORITY_DEACTIVATED",
                "OrgUnitAuthority", auth.getId(), "Active", "true", "false", "Deactivated organizational approval authority");
    }

    public List<Map<String, Object>> listOrgUnitAuthoritiesEnriched() {
        List<OrgUnitAuthority> all = authorityRepository.findAll();
        Map<String, Branch> branchMap = new HashMap<>();
        branchRepository.findAll().forEach(b -> branchMap.put(b.getId(), b));
        Map<String, OrganizationalUnit> ouMap = new HashMap<>();
        orgUnitRepository.findAll().forEach(ou -> ouMap.put(ou.getId(), ou));
        Map<String, User> userMap = new HashMap<>();
        userRepository.findAll().forEach(u -> userMap.put(u.getId(), u));

        return all.stream().map(a -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.getId());
            m.put("targetType", a.getTargetType());
            m.put("targetId", a.getTargetId());
            String targetName = a.getTargetId();
            if ("BRANCH".equalsIgnoreCase(a.getTargetType()) && branchMap.containsKey(a.getTargetId())) {
                targetName = branchMap.get(a.getTargetId()).getName();
            } else if ("ORG_UNIT".equalsIgnoreCase(a.getTargetType()) && ouMap.containsKey(a.getTargetId())) {
                targetName = ouMap.get(a.getTargetId()).getName();
            }
            m.put("targetName", targetName);
            m.put("authorityRole", a.getAuthorityRole());
            m.put("userId", a.getUserId());
            User u = userMap.get(a.getUserId());
            m.put("username", u != null ? u.getUsername() : a.getUserId());
            m.put("userFullName", u != null ? u.getFullName() : a.getUserId());
            m.put("userRole", u != null ? u.getRole() : null);
            m.put("isPrimary", a.isPrimary());
            m.put("active", a.isActive());
            m.put("assignedBy", a.getAssignedBy());
            m.put("updatedAt", a.getUpdatedAt());
            return m;
        }).toList();
    }

    private AccessRequest validatePendingDecisionAccess(String requestId, User actor) {
        if (actor == null || !actor.isActive()) {
            throw new AccessDeniedException("Authenticated approver is required.");
        }
        AccessRequest req = accessRequestRepository.findById(requestId)
                .orElseThrow(() -> new IllegalArgumentException("Access request not found: " + requestId));
        if (!"PENDING_APPROVAL".equalsIgnoreCase(req.getStatus())) {
            throw new IllegalStateException("Access request is not awaiting approval (current: " + req.getStatus() + ").");
        }
        if (authorityResolver.isSamePerson(req, actor)) {
            throw new AccessDeniedException("Self-decision on your own access request is strictly prohibited.");
        }
        if (!authorityResolver.canActorActOnRequest(actor, req)) {
            throw new AccessDeniedException("You do not hold approval authority for this access request.");
        }
        return req;
    }

    private OnboardingSession requireActiveOnboardingSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new AccessDeniedException("Onboarding session missing.");
        }
        OnboardingSession session = onboardingSessionRepository.findByIdAndRevokedFalse(sessionId)
                .orElseThrow(() -> new AccessDeniedException("Onboarding session is invalid or revoked."));
        if (session.getExpiresAt() == null || session.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new AccessDeniedException("Onboarding session has expired. Please sign in again.");
        }
        return session;
    }

    private void recordHistory(String requestId, String actorId, String actorRole, String action, String comments) {
        AccessRequestHistory h = new AccessRequestHistory();
        h.setId("arh-" + UUID.randomUUID().toString().substring(0, 12));
        h.setAccessRequestId(requestId);
        h.setActorId(actorId);
        h.setActorRole(actorRole);
        h.setAction(action);
        h.setComments(comments);
        h.setCreatedAt(LocalDateTime.now());
        historyRepository.save(h);
    }

    private void runAfterCommitAsync(String context, Runnable task) {
        Runnable asyncRunner = () -> {
            try {
                CompletableFuture.runAsync(() -> {
                    try {
                        task.run();
                    } catch (Exception ex) {
                        log.warn("Async notification dispatch failed for {}: {}", context, ex.getMessage(), ex);
                    }
                });
            } catch (Exception ex) {
                log.warn("Could not schedule async notification for {}: {}", context, ex.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    asyncRunner.run();
                }
            });
        } else {
            asyncRunner.run();
        }
    }

    private void notifyAssignedApprover(AccessRequest req) {
        final String approverUserId = req.getAssignedApproverUserId();
        if (approverUserId == null || approverUserId.isBlank()) {
            return;
        }
        final String reqId = req.getId();
        final String reqNumber = req.getRequestNumber() != null ? req.getRequestNumber() : "";
        final String requestedRole = req.getRequestedRole() != null ? req.getRequestedRole() : "";
        final String fullName = req.getFullName() != null ? req.getFullName() : "";
        final String adUsername = req.getAdUsername() != null ? req.getAdUsername() : "";

        runAfterCommitAsync("accessRequest=" + reqNumber, () ->
                userRepository.findById(approverUserId).ifPresent(approver -> {
                    String recipient = approver.getEmail() != null && !approver.getEmail().isBlank()
                            ? approver.getEmail() : approver.getUsername();
                    Map<String, Object> ctx = new LinkedHashMap<>();
                    ctx.put("requestNumber", reqNumber);
                    ctx.put("requestedRole", requestedRole);
                    ctx.put("recipientUserId", approver.getId());
                    notificationService.sendNotification(
                            "EMAIL",
                            "ACCESS_REQUEST_PENDING",
                            recipient,
                            approver.getFullName(),
                            "CBAIMS Access Request Awaiting Your Approval: " + reqNumber,
                            "Employee " + fullName + " (" + adUsername + ") requested " + requestedRole + " access.",
                            "AccessRequest",
                            reqId,
                            ctx
                    );
                })
        );
    }

    private void notifyApplicant(AccessRequest req, String outcome) {
        final String reqId = req.getId();
        final String reqNumber = req.getRequestNumber() != null ? req.getRequestNumber() : "";
        final String safeOutcome = outcome != null ? outcome : "";
        final String recipient = req.getEmail() != null && !req.getEmail().isBlank() ? req.getEmail() : req.getAdUsername();
        final String fullName = req.getFullName() != null ? req.getFullName() : "";
        final String provisionedUserId = req.getProvisionedUserId();

        runAfterCommitAsync("accessRequest=" + reqNumber + ":" + safeOutcome, () -> {
            Map<String, Object> ctx = new LinkedHashMap<>();
            ctx.put("requestNumber", reqNumber);
            ctx.put("status", safeOutcome);
            if (provisionedUserId != null && !provisionedUserId.isBlank()) {
                ctx.put("recipientUserId", provisionedUserId);
            }
            notificationService.sendNotification(
                    "EMAIL",
                    "ACCESS_REQUEST_" + safeOutcome,
                    recipient,
                    fullName,
                    "CBAIMS Access Request " + safeOutcome + ": " + reqNumber,
                    "Your CBAIMS access request " + reqNumber + " status is now " + safeOutcome + ".",
                    "AccessRequest",
                    reqId,
                    ctx
            );
        });
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o).trim();
    }

    private List<String> parseStringList(Object val) {
        if (val == null) return List.of();
        if (val instanceof Collection<?> col) {
            return col.stream().map(String::valueOf).map(String::trim).filter(s -> !s.isEmpty()).toList();
        }
        String raw = String.valueOf(val).replace("[", "").replace("]", "").replace("\"", "");
        return Arrays.stream(raw.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private String joinList(Object val) {
        List<String> list = parseStringList(val);
        return list.isEmpty() ? null : String.join(",", list);
    }
}
