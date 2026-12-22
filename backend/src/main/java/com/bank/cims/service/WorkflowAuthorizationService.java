package com.bank.cims.service;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;

@Service
public class WorkflowAuthorizationService {
    @Autowired private UserRepository userRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;
    @Autowired private RoleHierarchyService roleHierarchyService;
    @Autowired private ApprovalHistoryRepository approvalHistoryRepository;
    @Autowired(required = false) private DelegationRepository delegationRepository;
    @Autowired(required = false) private AuthorizationScopeService authorizationScopeService;
    @Autowired(required = false) private BranchRepository branchRepository;
    @Autowired(required = false) private OrganizationalUnitRepository organizationalUnitRepository;
    @Autowired(required = false) private UserOrgAssignmentRepository userOrgAssignmentRepository;
    @Autowired(required = false) private CollateralRepository collateralRepository;
    @Autowired(required = false) private InsurancePolicyRepository insurancePolicyRepository;
    @Autowired(required = false) private CustomerRepository customerRepository;
    @Autowired(required = false) private LoanAccountRepository loanAccountRepository;
    @Autowired(required = false) private LoanCollateralLinkRepository loanCollateralLinkRepository;
    @Autowired(required = false) private CimsExceptionRepository cimsExceptionRepository;
    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private WorkflowExecutionService workflowExecutionService;

    /**
     * Verifies that {@code userId} is entitled to approve, reject, or return the given
     * workflow task, enforcing:
     *  1. Active user and Pending workflow status
     *  2. Maker-Checker separation (including parent task maker for exception tasks)
     *  3. Multi-stage prior-approver Four-Eyes separation
     *  4. Non-approving role restrictions (RO, SYSADMIN, AUDITOR, RDONLY)
     *  5. Stage candidate role authorization
     *  6. Branch / District / Head Office organizational scope
     *  7. Role permission on Approvals / Exceptions module
     */
    public User assertCanApprove(String userId, String taskId) {
        User user = findUser(userId);
        if (user == null || !user.isActive()) {
            throw new IllegalStateException("Checker account is not active or could not be identified.");
        }
        WorkflowTask task = workflowTaskRepository.findById(taskId)
                .orElseThrow(() -> new IllegalStateException("Workflow task not found: " + taskId));
        if ("Pending Exception".equalsIgnoreCase(task.getStatus())) {
            throw new IllegalStateException("Workflow task is paused awaiting approval of linked exception(s).");
        }
        if (!"Pending".equalsIgnoreCase(task.getStatus())) {
            throw new IllegalStateException("Workflow task is no longer pending.");
        }

        // Reconcile the task's active stage with live Admin Approval Workflow settings
        // in case first/second approvers or stage roles were updated after submission.
        if (workflowExecutionService != null) {
            task = workflowExecutionService.syncTaskStageFromLiveConfig(task);
        }

        // Four-Eyes Principle: Maker can never authorize their own submission
        if (isSamePerson(task.getMakerId(), user)) {
            throw new IllegalStateException("Dual-Control Violation: Maker (" + task.getMakerId()
                    + ") cannot authorize their own submission. Segregation of duties (Four-Eyes Principle) strictly requires an independent Checker.");
        }

        // If this is an Exception workflow linked to a paused parent normal task,
        // the original Maker of the parent submission cannot self-approve the exception either.
        if (task.getParentTaskId() != null && !task.getParentTaskId().isBlank()) {
            WorkflowTask parent = workflowTaskRepository.findById(task.getParentTaskId()).orElse(null);
            if (parent != null && isSamePerson(parent.getMakerId(), user)) {
                throw new IllegalStateException("Dual-Control Violation: Original Maker (" + parent.getMakerId()
                        + ") cannot approve an exception on their own submission.");
            }
        }

        // Multi-Stage Four-Eyes Principle: an approver who already approved an earlier stage
        // in the current active cycle cannot approve a subsequent stage on the same task.
        if (task.getCurrentStageOrder() > 1 && approvalHistoryRepository != null) {
            List<ApprovalHistory> histories = approvalHistoryRepository.findByWorkflowTaskIdOrderByDecidedAtDesc(taskId);
            for (ApprovalHistory h : histories) {
                if ("Resubmitted".equalsIgnoreCase(h.getDecision())) break;
                if ("Approved".equalsIgnoreCase(h.getDecision()) && isSamePerson(h.getActorId(), user)) {
                    throw new IllegalStateException("Dual-Control Violation: You have already approved an earlier stage for this transaction. Stage "
                            + task.getCurrentStageOrder() + " must be completed by an independent " + task.getCandidateRole() + " approver.");
                }
            }
        }

        // Non-approving role check (RO, SYSADMIN, AUDITOR, RDONLY, etc.)
        if (roleHierarchyService.isNeverApprovesRole(user.getRole())) {
            throw new IllegalStateException("Role " + RoleHierarchyService.canonicalRole(user.getRole())
                    + " is not authorized to perform transactional approvals.");
        }

        // Strict stage candidate role match (supports multi-role stages AND active delegation authority)
        User actingAuthority = user;
        boolean directRoleMatch = task.getCandidateRole() == null
                || roleHierarchyService.isAuthorizedToActOn(user.getRole(), task.getCandidateRole());
        boolean directScopeOk = true;
        if (directRoleMatch) {
            try {
                assertOrganizationalScope(user, task);
                if (authorizationScopeService != null && task.getEntityId() != null) {
                    AuthorizationScopeService.Scope authScope = authorizationScopeService.resolve(user);
                    if (!isTaskBankingTypeAllowed(task, authScope)) {
                        directScopeOk = false;
                    }
                }
            } catch (IllegalStateException ex) {
                directScopeOk = false;
            }
        }

        if (!directRoleMatch || !directScopeOk) {
            User delegator = resolveEffectiveDelegatorForTask(user, task);
            if (delegator != null) {
                actingAuthority = delegator;
            } else if (!directRoleMatch) {
                throw new IllegalStateException("User role " + RoleHierarchyService.canonicalRole(user.getRole())
                        + " is not authorized for workflow stage role " + task.getCandidateRole() + ".");
            } else {
                // Re-throw the exact scope/bankingType violation message for the user
                assertOrganizationalScope(user, task);
                if (authorizationScopeService != null && task.getEntityId() != null) {
                    AuthorizationScopeService.Scope authScope = authorizationScopeService.resolve(user);
                    if (!isTaskBankingTypeAllowed(task, authScope)) {
                        throw new IllegalStateException("Organizational Scope Violation: Workflow task " + taskId
                                + " belongs to a different banking classification (" + authScope.getBankingType() + " mismatch).");
                    }
                }
            }
        } else {
            assertOrganizationalScope(user, task);
            if (authorizationScopeService != null && task.getEntityId() != null) {
                AuthorizationScopeService.Scope authScope = authorizationScopeService.resolve(user);
                if (!isTaskBankingTypeAllowed(task, authScope)) {
                    throw new IllegalStateException("Organizational Scope Violation: Workflow task " + taskId
                            + " belongs to a different banking classification (" + authScope.getBankingType() + " mismatch).");
                }
            }
        }

        // Module approval permission check (uses effective acting authority so delegated approvers work properly)
        String canonicalRole = RoleHierarchyService.canonicalRole(actingAuthority.getRole());
        List<RolePermission> permissions = rolePermissionRepository.findByRoleCodeIgnoreCaseAndScreenNameIgnoreCase(canonicalRole, "Approvals");
        if (permissions.isEmpty() && actingAuthority.getRole() != null && !actingAuthority.getRole().equalsIgnoreCase(canonicalRole)) {
            permissions = rolePermissionRepository.findByRoleCodeIgnoreCaseAndScreenNameIgnoreCase(actingAuthority.getRole(), "Approvals");
        }
        if (!permissions.isEmpty()) {
            List<RolePermission> activePerms = permissions.stream().filter(RolePermission::isActive).toList();
            if (activePerms.isEmpty() || activePerms.stream().noneMatch(RolePermission::isCanApprove)) {
                throw new IllegalStateException("User does not have approval permission for the Approvals module (permission inactive or approval not granted).");
            }
        }
        return user;
    }

    public boolean isDelegationActiveToday(Delegation d) {
        if (d == null || !"Active".equalsIgnoreCase(d.getStatus())) return false;
        LocalDate today = LocalDate.now();
        try {
            if (d.getStartDate() != null && !d.getStartDate().isBlank()) {
                LocalDate start = LocalDate.parse(d.getStartDate().trim().substring(0, 10));
                if (today.isBefore(start)) return false;
            }
            if (d.getEndDate() != null && !d.getEndDate().isBlank()) {
                LocalDate end = LocalDate.parse(d.getEndDate().trim().substring(0, 10));
                if (today.isAfter(end)) return false;
            }
        } catch (Exception ignored) {
            return false;
        }
        return true;
    }

    public List<Delegation> findAllActiveDelegationsToday() {
        if (delegationRepository == null) return List.of();
        List<Delegation> candidates = delegationRepository.findByStatusIgnoreCase("Active");
        List<Delegation> active = new ArrayList<>();
        for (Delegation d : candidates) {
            if (isDelegationActiveToday(d)) {
                active.add(d);
            }
        }
        return active;
    }

    public List<Delegation> findActiveDelegationsForDelegate(User delegateUser) {
        return findActiveDelegationsForDelegate(delegateUser, null);
    }

    public List<Delegation> findActiveDelegationsForDelegate(User delegateUser, Collection<Delegation> preloadedActiveDelegations) {
        if (delegateUser == null) return List.of();
        Collection<Delegation> source = preloadedActiveDelegations != null
                ? preloadedActiveDelegations
                : findAllActiveDelegationsToday();
        List<Delegation> active = new ArrayList<>();
        for (Delegation d : source) {
            if (!isDelegationActiveToday(d)) continue;
            if (isSamePerson(d.getDelegateId(), delegateUser)) {
                active.add(d);
            }
        }
        return active;
    }

    /**
     * If {@code delegateUser} holds an active, date-valid delegation from a peer/officer whose
     * role and organizational scope qualify to act on {@code task}, returns that delegator.
     */
    public User resolveEffectiveDelegatorForTask(User delegateUser, WorkflowTask task) {
        return resolveEffectiveDelegatorForTask(delegateUser, task, null, null, null);
    }

    public User resolveEffectiveDelegatorForTask(
            User delegateUser,
            WorkflowTask task,
            Collection<Delegation> preloadedActiveForDelegate,
            Map<String, User> userCache,
            Map<String, AuthorizationScopeService.Scope> scopeCache) {
        if (delegateUser == null || task == null) return null;
        if (roleHierarchyService.isNeverApprovesRole(delegateUser.getRole())) return null;
        List<Delegation> delegations = preloadedActiveForDelegate != null
                ? (preloadedActiveForDelegate instanceof List<Delegation> l ? l : new ArrayList<>(preloadedActiveForDelegate))
                : findActiveDelegationsForDelegate(delegateUser);
        if (delegations.isEmpty()) return null;
        for (Delegation d : delegations) {
            if (!isDelegationActiveToday(d)) continue;
            if (preloadedActiveForDelegate != null && !isSamePerson(d.getDelegateId(), delegateUser)) continue;
            String delId = d.getDelegatorId();
            if (delId == null || delId.isBlank()) continue;
            User delegator = null;
            if (userCache != null) {
                delegator = userCache.get(delId.trim().toLowerCase(Locale.ROOT));
            }
            if (delegator == null) {
                delegator = findUser(delId);
            }
            if (delegator == null || !delegator.isActive()) continue;
            if (isSamePerson(task.getMakerId(), delegator)) continue;
            if (roleHierarchyService.isNeverApprovesRole(delegator.getRole())) continue;
            if (task.getCandidateRole() != null && !roleHierarchyService.isAuthorizedToActOn(delegator.getRole(), task.getCandidateRole())) {
                continue;
            }
            try {
                assertOrganizationalScope(delegator, task);
                if (authorizationScopeService != null && task.getEntityId() != null) {
                    final User effDelegator = delegator;
                    String cacheKey = effDelegator.getId() != null ? effDelegator.getId() : effDelegator.getUsername();
                    AuthorizationScopeService.Scope delScope = scopeCache != null && cacheKey != null
                            ? scopeCache.computeIfAbsent(cacheKey, k -> authorizationScopeService.resolve(effDelegator))
                            : authorizationScopeService.resolve(effDelegator);
                    if (!isTaskBankingTypeAllowed(task, delScope)) continue;
                }
                return delegator;
            } catch (IllegalStateException ignored) {
                // This delegator is out of task scope; check next delegation
            }
        }
        return null;
    }

    public void assertOrganizationalScope(User actor, WorkflowTask task) {
        if (actor == null || task == null) return;

        // Corporate Sector / Corporate Center / IFB Corporate scoping (only active when actor has processingCenter set).
        // Any RM in the same Sector/Center/BankingType may approve any RO in that same scope (no 1-to-1 pairing).
        if (actor.getProcessingCenter() != null && !actor.getProcessingCenter().isBlank()) {
            String actorCpc = AuthorizationScopeService.Scope.canonicalProcessingCenter(actor.getProcessingCenter());
            String taskCpc = resolveTaskProcessingCenter(task);
            if (taskCpc == null || taskCpc.isBlank()) {
                // Fall back to maker's processing center when entity predates processing_center tagging
                User maker = findUser(task.getMakerId());
                if (maker != null && maker.getProcessingCenter() != null && !maker.getProcessingCenter().isBlank()) {
                    taskCpc = AuthorizationScopeService.Scope.canonicalProcessingCenter(maker.getProcessingCenter());
                }
            }
            if (taskCpc == null || taskCpc.isBlank() || !actorCpc.equals(AuthorizationScopeService.Scope.canonicalProcessingCenter(taskCpc))) {
                throw new IllegalStateException("Organizational Scope Violation: Officer '" + actor.getUsername()
                        + "' (processing center '" + actorCpc + "') cannot authorize a task outside their assigned Corporate Sector / Center.");
            }
            return;
        }

        String stageRole = task.getCandidateRole() != null ? task.getCandidateRole() : actor.getRole();
        List<String> stageRoles = RoleHierarchyService.parseRoles(stageRole);
        String orgLevel = stageRoles.size() > 1
                ? RoleHierarchyService.orgLevelForRole(actor.getRole())
                : RoleHierarchyService.orgLevelForRole(stageRole);

        if ("DISTRICT".equals(orgLevel)) {
            String taskDistrict = resolveTaskDistrict(task);
            if (taskDistrict == null || taskDistrict.isBlank()) {
                throw new IllegalStateException("Organizational Scope Error: Originating district cannot be resolved for workflow task " + task.getId() + ".");
            }
            Set<String> userDistrictTokens = resolveUserDistrictTokens(actor);
            if (userDistrictTokens.isEmpty()) {
                throw new IllegalStateException("Organizational Scope Violation: District officer '" + actor.getUsername() + "' has no assigned district.");
            }
            Set<String> taskDistrictTokens = expandDistrictTokens(taskDistrict);
            boolean matched = taskDistrictTokens.stream().anyMatch(userDistrictTokens::contains);
            if (!matched) {
                throw new IllegalStateException("Organizational Scope Violation: Officer '" + actor.getUsername()
                        + "' is not assigned to originating district '" + taskDistrict + "' and cannot act on cross-district tasks.");
            }
            return;
        }

        if ("BRANCH".equals(orgLevel)) {
            String taskBranch = resolveTaskBranch(task);
            if (taskBranch == null || taskBranch.isBlank() || isHeadOfficeLabel(taskBranch)) {
                return;
            }
            String actorBranch = actor.getBranch();
            // Do not allow a DistrictOffice placeholder to act as a branch checker
            if (isDistrictOfficeBranch(actorBranch)) {
                throw new IllegalStateException("Organizational Scope Violation: Account '" + actor.getUsername()
                        + "' is assigned to a District Office rather than an operating branch.");
            }
            Set<String> userBranchTokens = resolveUserBranchTokens(actor);
            Set<String> taskBranchTokens = expandBranchTokens(taskBranch);
            // Only enforce cross-branch denial when user has an explicit operating branch (not legacy empty-H2 Head Office fallback)
            if (!userBranchTokens.isEmpty() && !isHeadOfficeLabel(actorBranch)) {
                boolean branchMatched = taskBranchTokens.stream().anyMatch(userBranchTokens::contains);
                if (!branchMatched) {
                    throw new IllegalStateException("Organizational Scope Violation: Officer '" + actor.getUsername()
                            + "' (branch '" + actorBranch + "') cannot authorize a workflow item belonging to branch '" + taskBranch + "'.");
                }
            }
            return;
        }

        // HEAD_OFFICE level (HODEPT, EXEC, RISK): if HODEPT is segment-locked, respect segment
        if ("HODEPT".equalsIgnoreCase(RoleHierarchyService.canonicalRole(actor.getRole()))
                && task.getOriginSegment() != null && !task.getOriginSegment().isBlank()
                && authorizationScopeService != null) {
            AuthorizationScopeService.Scope scope = authorizationScopeService.resolve(actor);
            if (!scope.isBankWide() && !scope.getAllowedSegments().isEmpty()
                    && !scope.segmentAllowed(task.getOriginSegment())) {
                throw new IllegalStateException("Organizational Scope Violation: Head Office user '" + actor.getUsername()
                        + "' is not authorized for segment '" + task.getOriginSegment() + "'.");
            }
        }
    }

    public String resolveTaskProcessingCenter(WorkflowTask task) {
        if (task == null || task.getEntityId() == null || task.getEntityId().isBlank()) return null;
        String eid = task.getEntityId().trim();
        String et = task.getEntityType() == null ? "" : task.getEntityType().toUpperCase(Locale.ROOT);
        if (et.contains("POLICY") || et.contains("INSURANCE")) {
            if (insurancePolicyRepository != null) {
                var polOpt = insurancePolicyRepository.findById(eid);
                if (polOpt.isPresent()) {
                    String pc = polOpt.get().getProcessingCenter();
                    if (pc != null && !pc.isBlank()) return pc;
                    if (polOpt.get().getCollateralId() != null && collateralRepository != null) {
                        return collateralRepository.findById(polOpt.get().getCollateralId())
                                .map(Collateral::getProcessingCenter).orElse(null);
                    }
                }
            }
        }
        if (et.contains("COLLATERAL") && collateralRepository != null) {
            return collateralRepository.findById(eid)
                    .or(() -> collateralRepository.findByCode(eid))
                    .map(Collateral::getProcessingCenter).orElse(null);
        }
        if ((et.contains("LOAN") || et.contains("FACILITY")) && loanAccountRepository != null) {
            return loanAccountRepository.findById(eid)
                    .map(LoanAccount::getProcessingCenter).orElse(null);
        }
        if (et.contains("EXCEPTION") && cimsExceptionRepository != null) {
            return cimsExceptionRepository.findById(eid).map(ex -> {
                if (ex.getCollateralId() != null && collateralRepository != null) {
                    return collateralRepository.findById(ex.getCollateralId())
                            .map(Collateral::getProcessingCenter).orElse(null);
                }
                return null;
            }).orElse(null);
        }
        return null;
    }

    public String resolveTaskBranch(WorkflowTask task) {
        if (task.getOriginBranch() != null && !task.getOriginBranch().isBlank()) {
            return task.getOriginBranch().trim();
        }
        return resolveEntityBranch(task.getEntityType(), task.getEntityId());
    }

    public String resolveTaskDistrict(WorkflowTask task) {
        if (task.getOriginDistrict() != null && !task.getOriginDistrict().isBlank()) {
            return task.getOriginDistrict().trim();
        }
        String branchRef = resolveTaskBranch(task);
        if (branchRef != null && !branchRef.isBlank()) {
            String fromBranch = resolveDistrictFromBranch(branchRef);
            if (fromBranch != null && !fromBranch.isBlank()) return fromBranch;
        }
        if ("CimsException".equalsIgnoreCase(task.getEntityType()) || "Exception".equalsIgnoreCase(task.getEntityType())) {
            if (cimsExceptionRepository != null) {
                CimsException exc = cimsExceptionRepository.findById(task.getEntityId()).orElse(null);
                if (exc != null && exc.getDistrict() != null && !exc.getDistrict().isBlank()) {
                    return exc.getDistrict().trim();
                }
            }
        }
        if (task.getMakerId() != null && !task.getMakerId().isBlank()) {
            User maker = findUser(task.getMakerId());
            if (maker != null) {
                if (maker.getDistrictId() != null && !maker.getDistrictId().isBlank()) return maker.getDistrictId();
                if (maker.getDistrict() != null && !maker.getDistrict().isBlank()) return maker.getDistrict();
                if (maker.getBranch() != null && !maker.getBranch().isBlank()) {
                    return resolveDistrictFromBranch(maker.getBranch());
                }
            }
        }
        return null;
    }

    private String resolveEntityBranch(String entityType, String entityId) {
        if (entityType == null || entityId == null) return null;
        if ("Collateral".equalsIgnoreCase(entityType) && collateralRepository != null) {
            return collateralRepository.findById(entityId).or(() -> collateralRepository.findByCode(entityId))
                    .map(Collateral::getBranch).orElse(null);
        }
        if (("Insurance Policy".equalsIgnoreCase(entityType) || "Policy".equalsIgnoreCase(entityType) || "Insurance".equalsIgnoreCase(entityType))
                && insurancePolicyRepository != null && collateralRepository != null) {
            return insurancePolicyRepository.findById(entityId).or(() -> insurancePolicyRepository.findByPolicyNumber(entityId))
                    .flatMap(p -> p.getCollateralId() != null
                            ? collateralRepository.findById(p.getCollateralId()).map(Collateral::getBranch)
                            : Optional.empty())
                    .orElse(null);
        }
        if ("Customer".equalsIgnoreCase(entityType) && customerRepository != null) {
            return customerRepository.findById(entityId).or(() -> customerRepository.findFirstByCifIgnoreCase(entityId))
                    .map(Customer::getBranch).orElse(null);
        }
        if (("LoanCollateralLink".equalsIgnoreCase(entityType) || entityType.toLowerCase(Locale.ROOT).contains("link"))
                && loanCollateralLinkRepository != null && collateralRepository != null) {
            return loanCollateralLinkRepository.findById(entityId)
                    .flatMap(l -> collateralRepository.findById(l.getCollateralId()).map(Collateral::getBranch))
                    .orElse(null);
        }
        if (("CimsException".equalsIgnoreCase(entityType) || "Exception".equalsIgnoreCase(entityType))
                && cimsExceptionRepository != null) {
            CimsException exc = cimsExceptionRepository.findById(entityId).orElse(null);
            if (exc != null) {
                if (exc.getBranch() != null && !exc.getBranch().isBlank()) return exc.getBranch();
                if (exc.getCollateralId() != null && collateralRepository != null) {
                    String colBr = collateralRepository.findById(exc.getCollateralId()).map(Collateral::getBranch).orElse(null);
                    if (colBr != null) return colBr;
                }
                return resolveEntityBranch(exc.getEntityType(), exc.getEntityId());
            }
        }
        return null;
    }

    public String resolveDistrictFromBranch(String branchRef) {
        if (branchRef == null || branchRef.isBlank() || branchRepository == null) return null;
        Branch b = findBranchByRef(branchRef);
        if (b == null) return null;
        String distId = (b.getCanonicalDistrictId() != null && !b.getCanonicalDistrictId().isBlank())
                ? b.getCanonicalDistrictId() : b.getParentDistrictId();
        if (distId == null || distId.isBlank()) return null;
        if (organizationalUnitRepository != null) {
            OrganizationalUnit ou = organizationalUnitRepository.findById(distId).orElse(null);
            if (ou != null) return ou.getId();
        }
        Branch legacyDist = branchRepository.findById(distId).orElse(null);
        return legacyDist != null ? legacyDist.getName() : distId;
    }

    public Set<String> resolveUserDistrictTokens(User user) {
        Set<String> tokens = new LinkedHashSet<>();
        if (user == null) return tokens;
        if (user.getDistrictId() != null && !user.getDistrictId().isBlank()) {
            tokens.addAll(expandDistrictTokens(user.getDistrictId()));
        }
        if (user.getDistrict() != null && !user.getDistrict().isBlank()) {
            tokens.addAll(expandDistrictTokens(user.getDistrict()));
        }
        if (userOrgAssignmentRepository != null && user.getId() != null) {
            for (UserOrgAssignment uoa : userOrgAssignmentRepository.findByUserIdAndActiveTrue(user.getId())) {
                if (uoa.getUnitId() != null && !uoa.getUnitId().isBlank()) {
                    tokens.addAll(expandDistrictTokens(uoa.getUnitId()));
                }
            }
        }
        if (tokens.isEmpty() && user.getBranch() != null && !user.getBranch().isBlank()) {
            String fromBr = resolveDistrictFromBranch(user.getBranch());
            if (fromBr != null) tokens.addAll(expandDistrictTokens(fromBr));
            if (isDistrictOfficeBranch(user.getBranch())) {
                tokens.addAll(expandDistrictTokens(user.getBranch()));
            }
        }
        return tokens;
    }

    public Set<String> expandDistrictTokens(String districtRef) {
        Set<String> tokens = new LinkedHashSet<>();
        if (districtRef == null || districtRef.isBlank()) return tokens;
        String clean = districtRef.trim();
        tokens.add(normDist(clean));
        tokens.add(clean.toLowerCase(Locale.ROOT));
        if (organizationalUnitRepository != null) {
            for (OrganizationalUnit ou : organizationalUnitRepository.findByUnitType("DISTRICT")) {
                if (clean.equalsIgnoreCase(ou.getId()) || clean.equalsIgnoreCase(ou.getCode())
                        || clean.equalsIgnoreCase(ou.getName())
                        || normDist(clean).equals(normDist(ou.getName()))) {
                    if (ou.getId() != null) tokens.add(ou.getId().toLowerCase(Locale.ROOT));
                    if (ou.getCode() != null) {
                        tokens.add(ou.getCode().toLowerCase(Locale.ROOT));
                        tokens.add(normDist(ou.getCode()));
                    }
                    if (ou.getName() != null) {
                        tokens.add(ou.getName().toLowerCase(Locale.ROOT));
                        tokens.add(normDist(ou.getName()));
                    }
                }
            }
        }
        if (branchRepository != null) {
            Branch legacy = findBranchByRef(clean);
            if (legacy != null && "DistrictOffice".equalsIgnoreCase(legacy.getType())) {
                if (legacy.getId() != null) tokens.add(legacy.getId().toLowerCase(Locale.ROOT));
                if (legacy.getCanonicalDistrictId() != null) tokens.add(legacy.getCanonicalDistrictId().toLowerCase(Locale.ROOT));
                if (legacy.getName() != null) tokens.add(normDist(legacy.getName()));
            }
        }
        return tokens;
    }

    private Set<String> resolveUserBranchTokens(User user) {
        Set<String> tokens = new LinkedHashSet<>();
        if (user == null) return tokens;
        if (user.getBranch() != null && !user.getBranch().isBlank()) {
            tokens.addAll(expandBranchTokens(user.getBranch()));
        }
        if (userOrgAssignmentRepository != null && user.getId() != null) {
            for (UserOrgAssignment uoa : userOrgAssignmentRepository.findByUserIdAndActiveTrue(user.getId())) {
                if (uoa.getBranchId() != null && !uoa.getBranchId().isBlank()) {
                    tokens.addAll(expandBranchTokens(uoa.getBranchId()));
                }
            }
        }
        return tokens;
    }

    public Set<String> expandBranchTokens(String branchRef) {
        Set<String> tokens = new LinkedHashSet<>();
        if (branchRef == null || branchRef.isBlank()) return tokens;
        String clean = branchRef.trim().toLowerCase(Locale.ROOT);
        tokens.add(clean);
        Branch b = findBranchByRef(branchRef);
        if (b != null) {
            if (b.getId() != null) tokens.add(b.getId().trim().toLowerCase(Locale.ROOT));
            if (b.getCode() != null) tokens.add(b.getCode().trim().toLowerCase(Locale.ROOT));
            if (b.getName() != null) tokens.add(b.getName().trim().toLowerCase(Locale.ROOT));
            if (b.getCbsBranchCode() != null) tokens.add(b.getCbsBranchCode().trim().toLowerCase(Locale.ROOT));
        }
        return tokens;
    }

    private Branch findBranchByRef(String ref) {
        if (ref == null || ref.isBlank() || branchRepository == null) return null;
        String r = ref.trim();
        return branchRepository.findById(r)
                .or(() -> branchRepository.findFirstByCodeIgnoreCase(r))
                .or(() -> branchRepository.findFirstByNameIgnoreCase(r))
                .orElse(null);
    }

    private boolean isDistrictOfficeBranch(String branchRef) {
        if (branchRef == null || branchRef.isBlank() || branchRepository == null) return false;
        Branch b = findBranchByRef(branchRef);
        return b != null && "DistrictOffice".equalsIgnoreCase(b.getType());
    }

    private boolean isHeadOfficeLabel(String value) {
        if (value == null || value.isBlank()) return false;
        String v = value.trim().toLowerCase(Locale.ROOT);
        return v.equals("head office") || v.equals("ho") || v.equals("brn-ho") || v.contains("head office");
    }

    private static String normDist(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT)
                .replace("district", "")
                .replaceAll("[–-]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    public boolean isSamePerson(String makerId, User checker) {
        if (makerId == null || checker == null) return false;
        String maker = normalizeIdentity(makerId);
        String checkerUsername = normalizeIdentity(checker.getUsername());
        String checkerId = normalizeIdentity(checker.getId());
        return !maker.isEmpty() && (maker.equals(checkerUsername) || maker.equals(checkerId));
    }

    /** Normalizes ids such as usr-cro and usernames such as cro_user to the same person key. */
    public String normalizeIdentity(String value) {
        if (value == null || value.isBlank()) return "";
        return value.trim().toLowerCase()
                .replace("_user", "")
                .replaceFirst("^usr[-_ ]?", "")
                .replace("-", "");
    }

    public User findUser(String value) {
        if (value == null || value.isBlank()) return null;
        String v = value.trim();
        Optional<User> id = userRepository.findById(v);
        if (id.isPresent()) return id.get();
        Optional<User> username = userRepository.findByUsernameIgnoreCase(v);
        if (username.isPresent()) return username.get();

        for (User u : userRepository.findAll()) {
            if (u.getUsername() != null && u.getUsername().equalsIgnoreCase(v)) return u;
            if (u.getId() != null && u.getId().equalsIgnoreCase(v)) return u;
        }

        if (v.toLowerCase().endsWith("_user")) {
            String base = v.substring(0, v.length() - 5);
            for (User u : userRepository.findAll()) {
                if (u.getUsername() != null && (u.getUsername().equalsIgnoreCase(base) || u.getUsername().equalsIgnoreCase(base + "_user"))) return u;
                if (u.getRole() != null && RoleHierarchyService.canonicalRole(u.getRole()).equalsIgnoreCase(RoleHierarchyService.canonicalRole(base))) return u;
            }
        }
        return null;
    }

    public boolean isTaskBankingTypeAllowed(WorkflowTask task, AuthorizationScopeService.Scope scope) {
        if (task == null || scope == null || scope.getBankingType() == null || scope.getBankingType().isBlank()
                || "ALL".equalsIgnoreCase(scope.getBankingType())) {
            return true;
        }
        String etype = task.getEntityType() != null ? task.getEntityType().trim().toLowerCase(Locale.ROOT) : "";
        String eid = task.getEntityId();
        if (eid == null || eid.isBlank()) return true;
        if (etype.contains("customer") && customerRepository != null) {
            return customerRepository.findById(eid).or(() -> customerRepository.findFirstByCifIgnoreCase(eid))
                    .map(c -> isCustomerBankingTypeAllowed(c, scope)).orElse(true);
        }
        if (etype.contains("collateral") && collateralRepository != null) {
            return collateralRepository.findById(eid).or(() -> collateralRepository.findByCode(eid))
                    .map(c -> isCollateralBankingTypeAllowed(c, scope)).orElse(true);
        }
        if ((etype.contains("facility") || etype.contains("loan")) && loanAccountRepository != null) {
            return loanAccountRepository.findById(eid).or(() -> loanAccountRepository.findByLoanReference(eid))
                    .map(f -> isFacilityBankingTypeAllowed(f, scope)).orElse(true);
        }
        if (etype.contains("exception") && cimsExceptionRepository != null) {
            return cimsExceptionRepository.findById(eid)
                    .map(ex -> {
                        if (scope.bankingTypeAllowed(ex.getBankingType(), ex.getCustomerCif() != null ? ex.getCustomerCif() : ex.getCustomerId())) {
                            return true;
                        }
                        if (ex.getCollateralId() != null && collateralRepository != null) {
                            boolean colOk = collateralRepository.findById(ex.getCollateralId())
                                    .or(() -> collateralRepository.findByCode(ex.getCollateralId()))
                                    .map(c -> isCollateralBankingTypeAllowed(c, scope)).orElse(false);
                            if (colOk) return true;
                        }
                        String custRef = ex.getCustomerId() != null ? ex.getCustomerId() : ex.getCustomerCif();
                        if (custRef != null && customerRepository != null) {
                            return customerRepository.findById(custRef).or(() -> customerRepository.findFirstByCifIgnoreCase(custRef))
                                    .map(c -> isCustomerBankingTypeAllowed(c, scope)).orElse(false);
                        }
                        return false;
                    })
                    .orElse(true);
        }
        return true;
    }

    private boolean isCustomerBankingTypeAllowed(Customer c, AuthorizationScopeService.Scope scope) {
        if (c == null) return true;
        if (loanAccountRepository != null) {
            Set<String> keys = new LinkedHashSet<>();
            if (c.getId() != null && !c.getId().isBlank()) keys.add(c.getId());
            if (c.getCif() != null && !c.getCif().isBlank()) keys.add(c.getCif());
            if (!keys.isEmpty()) {
                List<LoanAccount> loans = loanAccountRepository.findByCustomerIdIn(keys);
                if (!loans.isEmpty()) {
                    return loans.stream().anyMatch(f -> isFacilityBankingTypeAllowed(f, scope));
                }
            }
        }
        return scope.bankingTypeAllowed(c.getBankingType(), c.getCif());
    }

    private boolean isFacilityBankingTypeAllowed(LoanAccount f, AuthorizationScopeService.Scope scope) {
        if (f == null) return true;
        String cifOrId = f.getCustomerId();
        if ((f.getBankingType() == null || f.getBankingType().isBlank()) && cifOrId != null && customerRepository != null) {
            cifOrId = customerRepository.findById(cifOrId).map(Customer::getCif).orElse(cifOrId);
        }
        if (scope.bankingTypeAllowed(f.getBankingType(), cifOrId)) return true;
        return "IFB".equalsIgnoreCase(scope.getBankingType()) && isIfbBranch(f.getBranch());
    }

    private boolean isCollateralBankingTypeAllowed(Collateral c, AuthorizationScopeService.Scope scope) {
        if (c == null) return true;
        if (loanCollateralLinkRepository != null && loanAccountRepository != null) {
            Set<String> colKeys = new LinkedHashSet<>();
            if (c.getId() != null && !c.getId().isBlank()) colKeys.add(c.getId());
            if (c.getCode() != null && !c.getCode().isBlank()) colKeys.add(c.getCode());
            if (!colKeys.isEmpty()) {
                Set<String> facIds = new LinkedHashSet<>();
                for (LoanCollateralLink lnk : loanCollateralLinkRepository.findByCollateralIdIn(colKeys)) {
                    if (lnk.getStatus() != null && "RELEASED".equalsIgnoreCase(lnk.getStatus().trim())) continue;
                    if (lnk.getLoanAccountId() != null && !lnk.getLoanAccountId().isBlank()) facIds.add(lnk.getLoanAccountId());
                    if (lnk.getFacilityId() != null && !lnk.getFacilityId().isBlank()) facIds.add(lnk.getFacilityId());
                }
                if (!facIds.isEmpty()) {
                    List<LoanAccount> linkedLoans = loanAccountRepository.findAllById(facIds);
                    if (!linkedLoans.isEmpty()) {
                        return linkedLoans.stream().anyMatch(f -> isFacilityBankingTypeAllowed(f, scope));
                    }
                }
            }
        }
        if (c.getCustomerId() != null && !c.getCustomerId().isBlank() && customerRepository != null) {
            Optional<Customer> owner = customerRepository.findById(c.getCustomerId())
                    .or(() -> customerRepository.findFirstByCifIgnoreCase(c.getCustomerId()));
            if (owner.isPresent() && isCustomerBankingTypeAllowed(owner.get(), scope)) {
                return true;
            }
        }
        if (scope.bankingTypeAllowed(c.getBankingType(), c.getCustomerId())) return true;
        return "IFB".equalsIgnoreCase(scope.getBankingType()) && isIfbBranch(c.getBranch());
    }

    private boolean isIfbBranch(String branchRef) {
        if (branchRef == null || branchRef.isBlank()) return false;
        if (branchRef.toUpperCase(Locale.ROOT).contains("IFB")) return true;
        if (branchRepository == null) return false;
        return branchRepository.findByNameIgnoreCase(branchRef.trim()).stream()
                .anyMatch(b -> "IFB_DEDICATED".equalsIgnoreCase(b.getBankingMode()));
    }
}
