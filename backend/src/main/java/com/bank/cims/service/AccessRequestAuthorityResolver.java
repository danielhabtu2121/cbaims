package com.bank.cims.service;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Built-in, automatic approval routing and authorization resolver for AD employee onboarding.
 *
 * Completely replaces manual OrgUnitAuthority configuration. Every access request is routed
 * automatically from the requester's canonical role and organizational assignment, and every
 * approval decision is validated dynamically against the actor's CURRENT active role and
 * organizational assignment.
 *
 * Built-in hierarchy:
 *  1. SYSADMIN approval: EXEC, SYSADMIN, SRMGMT, HODEPT, DISTDIR, MGRCOLLDOC, COLLDOCOFF,
 *     COMPLIANCE, RISK, AUDITOR, and RDONLY.
 *  2. Corporate Centers: DISTDIR assigned to CORPORATE_CENTER approves RO, RM, and BRMGR
 *     requests for the four Corporate Center branches:
 *       - Amoudi Branch (444)
 *       - Wello Sefer Premier Branch (237)
 *       - Ghion Branch (439)
 *       - Beklo Bet Branch (001)
 *  3. Corporate Sectors & IFB Corporate Banking: DISTDIR assigned to that exact sector
 *     (DMTS, MFG_AGR, INTL_TRADE, INSTITUTIONAL, or IFB_CORPORATE) approves Head Office
 *     RO and RM requests belonging to that same sector.
 *  4. Geographical Districts: DISTDIR assigned to a geographical district (no processing center)
 *     approves BRMGR requests for non-Corporate-Center branches under that district only.
 *  5. Operating Branches: BRMGR assigned to a non-Corporate-Center operating branch approves
 *     RO and RM requests assigned to that same branch only.
 *
 * Completely independent of transaction maker-checker (WorkflowExecutionService /
 * WorkflowAuthorizationService) and preserves SRMGMT as a district-scoped role routed to SYSADMIN.
 */
@Service
public class AccessRequestAuthorityResolver {

    public static final Set<String> ADMIN_APPROVAL_ROLES = Set.of(
            "EXEC", "SYSADMIN", "SRMGMT", "HODEPT", "DISTDIR",
            "MGRCOLLDOC", "COLLDOCOFF", "COMPLIANCE", "RISK", "AUDITOR", "RDONLY"
    );

    public static final Set<String> CORPORATE_CENTER_BRANCH_CODES = Set.of("001", "237", "439", "444");
    public static final Set<String> CORPORATE_CENTER_BRANCH_NAMES = Set.of(
            "amoudi branch",
            "wello sefer premier branch",
            "ghion branch",
            "beklo bet branch"
    );

    public record RoutingResult(
            String approvalTier,
            String requiredApproverRole,
            String requiredApproverLabel,
            String targetAuthorityUnitType,
            String targetAuthorityUnitId,
            String assignedApproverUserId,
            String assignedApproverName,
            List<Map<String, String>> eligibleApprovers,
            String routingWarning,
            String normalizedRole,
            String normalizedBranch,
            String normalizedBranchId,
            String normalizedDistrict,
            String normalizedDistrictId,
            String normalizedProcessingCenter
    ) {}

    private final OrganizationalUnitRepository orgUnitRepository;
    private final BranchRepository branchRepository;
    private final UserRepository userRepository;
    private final AccessRequestRepository accessRequestRepository;

    public AccessRequestAuthorityResolver(
            OrganizationalUnitRepository orgUnitRepository,
            BranchRepository branchRepository,
            UserRepository userRepository,
            AccessRequestRepository accessRequestRepository) {
        this.orgUnitRepository = orgUnitRepository;
        this.branchRepository = branchRepository;
        this.userRepository = userRepository;
        this.accessRequestRepository = accessRequestRepository;
    }

    public static boolean isCorporateCenterBranch(Branch branch) {
        if (branch == null) {
            return false;
        }
        if ("org-corp-center".equalsIgnoreCase(branch.getCanonicalDistrictId())
                || "org-corp-center".equalsIgnoreCase(branch.getParentDistrictId())) {
            return true;
        }
        if (branch.getCbsBranchCode() != null
                && CORPORATE_CENTER_BRANCH_CODES.contains(branch.getCbsBranchCode().trim())) {
            return true;
        }
        return branch.getName() != null
                && CORPORATE_CENTER_BRANCH_NAMES.contains(branch.getName().trim().toLowerCase(Locale.ROOT));
    }

    public RoutingResult resolveAndValidate(AccessRequest req) {
        List<String> parsedRoles = RoleHierarchyService.parseRoles(req.getRequestedRole());
        String canonicalRoleList = RoleHierarchyService.canonicalizeRoleList(req.getRequestedRole());
        if (canonicalRoleList.isBlank()) {
            throw new IllegalArgumentException("Requested role is required.");
        }
        String primaryRole = parsedRoles.isEmpty() ? RoleHierarchyService.canonicalRole(req.getRequestedRole()) : parsedRoles.get(0);

        String cpc = (req.getRequestedProcessingCenter() != null && !req.getRequestedProcessingCenter().isBlank())
                ? AuthorizationScopeService.Scope.canonicalProcessingCenter(req.getRequestedProcessingCenter())
                : null;

        Branch resolvedBranch = resolveBranch(req.getRequestedBranchId(), req.getRequestedBranch());
        OrganizationalUnit resolvedDistrict = resolveDistrict(req.getRequestedDistrictId(), req.getRequestedDistrict());

        boolean requiresAdmin = parsedRoles.stream().anyMatch(ADMIN_APPROVAL_ROLES::contains);
        boolean isDistrictRole = parsedRoles.stream().anyMatch(RoleHierarchyService::isDistrictScopedRole);

        String finalBranchName = "Head Office";
        String finalBranchId = null;
        String finalDistrictName = null;
        String finalDistrictId = null;
        String finalProcessingCenter = null;

        // 1. SYSADMIN approval tier (always checked first so mixed role lists never downgrade approval)
        if (requiresAdmin) {
            if (isDistrictRole) {
                if ("DISTDIR".equals(primaryRole) && cpc != null) {
                    if (!"CORPORATE_CENTER".equals(cpc) && !"IFB_CORPORATE".equals(cpc)) {
                        orgUnitRepository.findByProcessingCenterCodeIgnoreCase(cpc)
                                .orElseThrow(() -> new IllegalArgumentException("Unrecognized Corporate Banking Sector: " + cpc));
                    }
                    finalBranchName = "Head Office";
                    finalDistrictName = null;
                    finalDistrictId = null;
                    finalProcessingCenter = cpc;
                } else {
                    if (resolvedDistrict == null || "org-corp-center".equalsIgnoreCase(resolvedDistrict.getId())) {
                        throw new IllegalArgumentException("District-level roles (" + canonicalRoleList + ") must specify a valid District Office.");
                    }
                    finalBranchName = "Head Office";
                    finalDistrictName = resolvedDistrict.getName();
                    finalDistrictId = resolvedDistrict.getId();
                }
            } else if ("MGRCOLLDOC".equals(primaryRole) || "COLLDOCOFF".equals(primaryRole)) {
                if (resolvedBranch != null && !"DistrictOffice".equalsIgnoreCase(resolvedBranch.getType())) {
                    finalBranchName = resolvedBranch.getName();
                    finalBranchId = resolvedBranch.getId();
                    String distId = notBlank(resolvedBranch.getCanonicalDistrictId(), resolvedBranch.getParentDistrictId());
                    if (distId != null) {
                        finalDistrictId = distId;
                        finalDistrictName = orgUnitRepository.findById(distId)
                                .map(OrganizationalUnit::getName)
                                .orElse(null);
                    }
                }
            } else if ("RISK".equals(primaryRole) || "COMPLIANCE".equals(primaryRole) || "AUDITOR".equals(primaryRole)) {
                if (resolvedDistrict != null && !"org-corp-center".equalsIgnoreCase(resolvedDistrict.getId())) {
                    finalDistrictName = resolvedDistrict.getName();
                    finalDistrictId = resolvedDistrict.getId();
                }
            }

            List<User> eligible = userRepository.findByActiveTrue().stream()
                    .filter(u -> hasCanonicalRole(u, "SYSADMIN"))
                    .filter(u -> !isSamePerson(req, u) && !isCircularApproval(req, u))
                    .sorted(Comparator.comparing(u -> safeLower(u.getUsername())))
                    .toList();
            String warning = eligible.isEmpty()
                    ? "No active System Administrator (SYSADMIN) is available to review this request (self-approval prevented). Request remains pending."
                    : null;
            return buildResult(
                    "SYSADMIN",
                    "SYSADMIN",
                    "System Administrator (SYSADMIN)",
                    "ORG_UNIT",
                    "org-ho",
                    eligible,
                    warning,
                    canonicalRoleList,
                    finalBranchName,
                    finalBranchId,
                    finalDistrictName,
                    finalDistrictId,
                    finalProcessingCenter
            );
        }

        // Only RO, RM, and BRMGR reach tiers 2-5
        boolean isCorpCenterReq = isCorporateCenterBranch(resolvedBranch) || "CORPORATE_CENTER".equals(cpc);

        // 2. Corporate Center branches (Amoudi, Wello Sefer Premier, Ghion, Beklo Bet) -> Corporate Centers DISTDIR
        if (isCorpCenterReq) {
            if (resolvedBranch == null) {
                throw new IllegalArgumentException(
                        "Corporate Center requests must select one of the four Corporate Center branches: Amoudi Branch, Wello Sefer Premier Branch, Ghion Branch, or Beklo Bet Branch.");
            }
            if (!isCorporateCenterBranch(resolvedBranch)) {
                throw new IllegalArgumentException(
                        "Branch '" + resolvedBranch.getName() + "' is not one of the four Corporate Center branches (Amoudi Branch, Wello Sefer Premier Branch, Ghion Branch, Beklo Bet Branch).");
            }
            finalBranchName = resolvedBranch.getName();
            finalBranchId = resolvedBranch.getId();
            finalDistrictName = "Corporate Center";
            finalDistrictId = "org-corp-center";
            // Preserve CORPORATE_CENTER scope only when Corporate segment / CORPORATE_CENTER was requested.
            // Retail/MSME staff at Corporate Center branches still get routed to Corporate Center DISTDIR for onboarding approval,
            // while keeping processingCenter=null so they retain standard branch data scope.
            boolean isCorporateSegment = req.getRequestedSegment() != null
                    && req.getRequestedSegment().toUpperCase(Locale.ROOT).contains("CORPORATE");
            if (!"BRMGR".equals(primaryRole) && ("CORPORATE_CENTER".equals(cpc) || isCorporateSegment)) {
                finalProcessingCenter = "CORPORATE_CENTER";
            } else {
                finalProcessingCenter = null;
            }

            List<User> eligible = findProcessingCenterDirectors("CORPORATE_CENTER", req);
            String warning = eligible.isEmpty()
                    ? "No active Corporate Centers Director (DISTDIR assigned to Corporate Centers) is available for '"
                            + finalBranchName + "'. Request remains pending until an eligible Director is active."
                    : null;
            return buildResult(
                    "CORPORATE_CENTER_DIRECTOR",
                    "DISTDIR",
                    "Corporate Centers Director (DISTDIR)",
                    "ORG_UNIT",
                    "org-corp-center",
                    eligible,
                    warning,
                    canonicalRoleList,
                    finalBranchName,
                    finalBranchId,
                    finalDistrictName,
                    finalDistrictId,
                    finalProcessingCenter
            );
        }

        // 3. Corporate Sectors & IFB Corporate Banking (Head Office RO / RM) -> Matching Sector DISTDIR
        if (cpc != null) {
            if ("BRMGR".equals(primaryRole)) {
                throw new IllegalArgumentException("Branch Manager (BRMGR) requests must be assigned to an operating branch, not a Head Office Corporate Sector.");
            }
            if ("IFB_CORPORATE".equals(cpc)) {
                String unitId = orgUnitRepository.findByProcessingCenterCodeIgnoreCase("IFB_CORPORATE")
                        .map(OrganizationalUnit::getId)
                        .orElse("org-ifb-corp");
                List<User> eligible = findProcessingCenterDirectors("IFB_CORPORATE", req);
                String warning = eligible.isEmpty()
                        ? "No active IFB Corporate Banking Director (DISTDIR assigned to IFB Corporate Banking) is available. Request remains pending until one is active."
                        : null;
                return buildResult(
                        "IFB_CORPORATE_DIRECTOR",
                        "DISTDIR",
                        "IFB Corporate Banking Director (DISTDIR)",
                        "ORG_UNIT",
                        unitId,
                        eligible,
                        warning,
                        canonicalRoleList,
                        "Head Office",
                        null,
                        null,
                        null,
                        "IFB_CORPORATE"
                );
            }

            OrganizationalUnit sectorUnit = orgUnitRepository.findByProcessingCenterCodeIgnoreCase(cpc)
                    .orElseThrow(() -> new IllegalArgumentException("Unrecognized Corporate Banking Sector: " + cpc));
            List<User> eligible = findProcessingCenterDirectors(cpc, req);
            String label = sectorUnit.getName() + " Director (DISTDIR)";
            String warning = eligible.isEmpty()
                    ? "No active " + label + " is available for sector '" + sectorUnit.getName() + "'. Request remains pending until one is active."
                    : null;
            return buildResult(
                    "SECTOR_DIRECTOR",
                    "DISTDIR",
                    label,
                    "ORG_UNIT",
                    sectorUnit.getId(),
                    eligible,
                    warning,
                    canonicalRoleList,
                    "Head Office",
                    null,
                    null,
                    null,
                    cpc
            );
        }

        // Standard operating branch roles require a concrete non-DistrictOffice branch
        if (resolvedBranch == null) {
            if ("RO".equals(primaryRole) || "RM".equals(primaryRole)) {
                throw new IllegalArgumentException("Role '" + canonicalRoleList + "' requires either an operating Branch or a Head Office Corporate Sector.");
            }
            throw new IllegalArgumentException("Role '" + canonicalRoleList + "' requires a valid operational Branch selection.");
        }
        if ("DistrictOffice".equalsIgnoreCase(resolvedBranch.getType())) {
            throw new IllegalArgumentException("'" + resolvedBranch.getName() + "' is a District Office, not an operational branch.");
        }

        finalBranchName = resolvedBranch.getName();
        finalBranchId = resolvedBranch.getId();
        String distId = notBlank(resolvedBranch.getCanonicalDistrictId(), resolvedBranch.getParentDistrictId());
        if (distId != null) {
            finalDistrictId = distId;
            finalDistrictName = orgUnitRepository.findById(distId)
                    .map(OrganizationalUnit::getName)
                    .orElse(null);
        }

        // 4. Geographic Branch Manager (BRMGR) -> Same District's DISTDIR (never SRMGMT, never Corporate Center/Sector DISTDIR)
        if ("BRMGR".equals(primaryRole)) {
            if (finalDistrictId == null) {
                return buildResult(
                        "DISTRICT_DIRECTOR",
                        "DISTDIR",
                        "District Director (DISTDIR)",
                        "ORG_UNIT",
                        null,
                        List.of(),
                        "Branch '" + finalBranchName + "' does not have a District Office configured. Request remains pending until the branch-to-district mapping is set.",
                        canonicalRoleList,
                        finalBranchName,
                        finalBranchId,
                        null,
                        null,
                        null
                );
            }
            List<User> eligible = findDistrictDirectors(finalDistrictId, finalDistrictName, req);
            String distLabel = notBlank(finalDistrictName, finalDistrictId);
            String warning = eligible.isEmpty()
                    ? "No active District Director (DISTDIR) is assigned to '" + distLabel + "'. Request remains pending until a District Director for this district is active."
                    : null;
            return buildResult(
                    "DISTRICT_DIRECTOR",
                    "DISTDIR",
                    distLabel + " Director (DISTDIR)",
                    "ORG_UNIT",
                    finalDistrictId,
                    eligible,
                    warning,
                    canonicalRoleList,
                    finalBranchName,
                    finalBranchId,
                    finalDistrictName,
                    finalDistrictId,
                    null
            );
        }

        // 5. Standard Geographic Branch RO / RM -> Same Branch's BRMGR
        List<User> eligible = findBranchManagers(finalBranchId, finalBranchName, req);
        String warning = eligible.isEmpty()
                ? "No active Branch Manager (BRMGR) is assigned to '" + finalBranchName + "'. Request remains pending until a Branch Manager for this branch is active."
                : null;
        return buildResult(
                "BRANCH_MANAGER",
                "BRMGR",
                "Branch Manager — " + finalBranchName + " (BRMGR)",
                "BRANCH",
                finalBranchId,
                eligible,
                warning,
                canonicalRoleList,
                finalBranchName,
                finalBranchId,
                finalDistrictName,
                finalDistrictId,
                null
        );
    }

    /**
     * Dynamically authorizes whether actor may approve/reject/return req based solely on
     * actor's CURRENT active role and organizational assignment (never trusting stale stored approver IDs).
     */
    public boolean canActorActOnRequest(User actor, AccessRequest req) {
        if (actor == null || !actor.isActive() || req == null) {
            return false;
        }
        if (isSamePerson(req, actor)) {
            return false;
        }
        if (isCircularApproval(req, actor)) {
            return false;
        }

        EffectiveTarget target = resolveEffectiveTarget(req);
        return switch (target.tier()) {
            case "SYSADMIN" -> hasCanonicalRole(actor, "SYSADMIN");
            case "CORPORATE_CENTER_DIRECTOR" -> isDirectorForProcessingCenter(actor, "CORPORATE_CENTER");
            case "IFB_CORPORATE_DIRECTOR" -> isDirectorForProcessingCenter(actor, "IFB_CORPORATE");
            case "SECTOR_DIRECTOR" -> target.processingCenter() != null
                    && isDirectorForProcessingCenter(actor, target.processingCenter());
            case "DISTRICT_DIRECTOR" -> hasCanonicalRole(actor, "DISTDIR")
                    && (actor.getProcessingCenter() == null || actor.getProcessingCenter().isBlank())
                    && target.districtId() != null
                    && actorMatchesDistrict(actor, target.districtId(), target.districtName());
            case "BRANCH_MANAGER" -> hasCanonicalRole(actor, "BRMGR")
                    && (actor.getProcessingCenter() == null || actor.getProcessingCenter().isBlank())
                    && target.branchId() != null
                    && actorMatchesBranch(actor, target.branchId(), target.branchName());
            default -> false;
        };
    }

    public boolean isSamePerson(AccessRequest req, User candidate) {
        if (req == null || candidate == null) return false;
        if (req.getAdObjectGuid() != null && candidate.getAdObjectGuid() != null
                && req.getAdObjectGuid().equalsIgnoreCase(candidate.getAdObjectGuid())) {
            return true;
        }
        if (req.getEmployeeId() != null && !req.getEmployeeId().isBlank()
                && candidate.getEmployeeId() != null && !candidate.getEmployeeId().isBlank()
                && req.getEmployeeId().equalsIgnoreCase(candidate.getEmployeeId())) {
            return true;
        }
        if (req.getAdUsername() != null && candidate.getUsername() != null
                && req.getAdUsername().equalsIgnoreCase(candidate.getUsername())) {
            return true;
        }
        return req.getAdUsername() != null && candidate.getAdUsername() != null
                && req.getAdUsername().equalsIgnoreCase(candidate.getAdUsername());
    }

    /**
     * Prevents cyclic approval relationships using built-in organizational hierarchy:
     *  1) If the requester already has an active account whose role+org governs actor's own unit.
     *  2) If actor currently has an active pending/returned access request assigned to requester.
     */
    public boolean isCircularApproval(AccessRequest req, User actor) {
        if (req == null || actor == null) return false;
        Optional<User> requesterExisting = findUserForRequest(req);
        if (requesterExisting.isPresent()) {
            User requesterUser = requesterExisting.get();
            if (requesterUser.isActive()) {
                // If requester is a DISTDIR over actor's district/sector/corporate center, actor cannot approve requester
                if (hasCanonicalRole(requesterUser, "DISTDIR")) {
                    if (requesterUser.getProcessingCenter() != null && !requesterUser.getProcessingCenter().isBlank()) {
                        String reqCpc = AuthorizationScopeService.Scope.canonicalProcessingCenter(requesterUser.getProcessingCenter());
                        String actorCpc = actor.getProcessingCenter() != null
                                ? AuthorizationScopeService.Scope.canonicalProcessingCenter(actor.getProcessingCenter())
                                : null;
                        if (reqCpc != null && reqCpc.equalsIgnoreCase(actorCpc)) {
                            return true;
                        }
                        if ("CORPORATE_CENTER".equals(reqCpc)) {
                            Branch actorBranch = resolveBranch(actor.getBranch(), actor.getBranch());
                            if (isCorporateCenterBranch(actorBranch)) {
                                return true;
                            }
                        }
                    } else if (actorMatchesDistrict(actor, requesterUser.getDistrictId(), requesterUser.getDistrict())) {
                        return true;
                    }
                }
                // If requester is a BRMGR over actor's branch, actor cannot approve requester
                if (hasCanonicalRole(requesterUser, "BRMGR")
                        && actor.getBranch() != null && !actor.getBranch().isBlank()
                        && actorMatchesBranch(requesterUser, null, actor.getBranch())) {
                    return true;
                }
            }
        }
        if (actor.getAdObjectGuid() != null && !actor.getAdObjectGuid().isBlank()) {
            List<AccessRequest> actorPending = accessRequestRepository
                    .findByAdObjectGuidAndStatusInOrderByCreatedAtDesc(
                            actor.getAdObjectGuid(), List.of("PENDING_APPROVAL", "RETURNED"));
            for (AccessRequest pending : actorPending) {
                if (requesterExisting.isPresent()
                        && pending.getAssignedApproverUserId() != null
                        && pending.getAssignedApproverUserId().equalsIgnoreCase(requesterExisting.get().getId())) {
                    return true;
                }
            }
        }
        return false;
    }

    public void validateApprovalAdjustments(User actor, AccessRequest req, String newRole, String newBranch, String newDistrict, String newCpc) {
        if (hasCanonicalRole(actor, "SYSADMIN")) {
            return;
        }
        EffectiveTarget target = resolveEffectiveTarget(req);
        String tier = target.tier();

        if (newRole != null && !newRole.isBlank()) {
            List<String> adjustedRoles = RoleHierarchyService.parseRoles(newRole);
            if (adjustedRoles.stream().anyMatch(ADMIN_APPROVAL_ROLES::contains)) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "Cannot escalate access request to privileged or SYSADMIN-approved role '" + newRole + "'.");
            }
            if ("BRANCH_MANAGER".equals(tier) && adjustedRoles.contains("BRMGR")) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "Branch Manager cannot approve or escalate a request to BRMGR.");
            }
        }

        if (newBranch != null && !newBranch.isBlank()) {
            boolean isHoRef = "Head Office".equalsIgnoreCase(newBranch.trim());
            Branch b = isHoRef ? null : resolveBranch(newBranch, newBranch);

            if ("BRANCH_MANAGER".equals(tier)) {
                if (b == null || isCorporateCenterBranch(b) || !actorMatchesBranch(actor, b.getId(), b.getName())) {
                    throw new org.springframework.security.access.AccessDeniedException(
                            "Branch Manager cannot assign a user outside their own branch.");
                }
            } else if ("DISTRICT_DIRECTOR".equals(tier)) {
                String bDist = b != null ? notBlank(b.getCanonicalDistrictId(), b.getParentDistrictId()) : null;
                String bDistName = bDist != null ? orgUnitRepository.findById(bDist).map(OrganizationalUnit::getName).orElse(null) : null;
                if (b == null || isCorporateCenterBranch(b) || bDist == null || !actorMatchesDistrict(actor, bDist, bDistName)) {
                    throw new org.springframework.security.access.AccessDeniedException(
                            "District Director cannot move an access request to a branch outside their district.");
                }
            } else if ("CORPORATE_CENTER_DIRECTOR".equals(tier)) {
                if (b == null || !isCorporateCenterBranch(b)) {
                    throw new org.springframework.security.access.AccessDeniedException(
                            "Corporate Centers Director can only approve users assigned to the four Corporate Center branches.");
                }
            } else if ("SECTOR_DIRECTOR".equals(tier) || "IFB_CORPORATE_DIRECTOR".equals(tier)) {
                if (!isHoRef) {
                    throw new org.springframework.security.access.AccessDeniedException(
                            "Corporate Sector Director cannot move a Head Office sector request to an operating branch.");
                }
            }
        }

        if (newDistrict != null && !newDistrict.isBlank() && "DISTRICT_DIRECTOR".equals(tier)) {
            OrganizationalUnit d = resolveDistrict(newDistrict, newDistrict);
            if (d == null || !actorMatchesDistrict(actor, d.getId(), d.getName())) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "District Director cannot move an access request to another district.");
            }
        }

        if (newCpc != null && !newCpc.isBlank()) {
            String canonNew = AuthorizationScopeService.Scope.canonicalProcessingCenter(newCpc);
            if ("BRANCH_MANAGER".equals(tier) || "DISTRICT_DIRECTOR".equals(tier)) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "Approver cannot assign a Corporate Center or Corporate Sector processing center outside their authority.");
            }
            if (actor.getProcessingCenter() != null && !actor.getProcessingCenter().isBlank()) {
                String canonActor = AuthorizationScopeService.Scope.canonicalProcessingCenter(actor.getProcessingCenter());
                if (!Objects.equals(canonActor, canonNew)) {
                    throw new org.springframework.security.access.AccessDeniedException(
                            "Approver cannot move a request to a different Corporate Sector / Corporate Center.");
                }
            }
        }
    }

    private record EffectiveTarget(
            String tier,
            String branchId,
            String branchName,
            String districtId,
            String districtName,
            String processingCenter
    ) {}

    private EffectiveTarget resolveEffectiveTarget(AccessRequest req) {
        List<String> parsedRoles = RoleHierarchyService.parseRoles(req.getRequestedRole());
        if (parsedRoles.stream().anyMatch(ADMIN_APPROVAL_ROLES::contains)) {
            return new EffectiveTarget("SYSADMIN", null, null, null, null, req.getRequestedProcessingCenter());
        }
        String primaryRole = parsedRoles.isEmpty() ? RoleHierarchyService.canonicalRole(req.getRequestedRole()) : parsedRoles.get(0);
        String cpc = (req.getRequestedProcessingCenter() != null && !req.getRequestedProcessingCenter().isBlank())
                ? AuthorizationScopeService.Scope.canonicalProcessingCenter(req.getRequestedProcessingCenter())
                : null;
        Branch branch = resolveBranch(req.getRequestedBranchId(), req.getRequestedBranch());

        if (isCorporateCenterBranch(branch) || "CORPORATE_CENTER".equals(cpc)) {
            return new EffectiveTarget(
                    "CORPORATE_CENTER_DIRECTOR",
                    branch != null ? branch.getId() : req.getRequestedBranchId(),
                    branch != null ? branch.getName() : req.getRequestedBranch(),
                    "org-corp-center",
                    "Corporate Center",
                    "CORPORATE_CENTER"
            );
        }

        if (cpc != null) {
            if ("IFB_CORPORATE".equals(cpc)) {
                return new EffectiveTarget("IFB_CORPORATE_DIRECTOR", null, "Head Office", null, null, "IFB_CORPORATE");
            }
            return new EffectiveTarget("SECTOR_DIRECTOR", null, "Head Office", null, null, cpc);
        }

        if (branch == null) {
            return new EffectiveTarget("UNASSIGNED", null, null, null, null, null);
        }

        String distId = notBlank(branch.getCanonicalDistrictId(), branch.getParentDistrictId());
        String distName = distId != null
                ? orgUnitRepository.findById(distId).map(OrganizationalUnit::getName).orElse(req.getRequestedDistrict())
                : req.getRequestedDistrict();

        if ("BRMGR".equals(primaryRole)) {
            return new EffectiveTarget("DISTRICT_DIRECTOR", branch.getId(), branch.getName(), distId, distName, null);
        }
        return new EffectiveTarget("BRANCH_MANAGER", branch.getId(), branch.getName(), distId, distName, null);
    }

    private RoutingResult buildResult(
            String approvalTier,
            String requiredApproverRole,
            String requiredApproverLabel,
            String unitType,
            String unitId,
            List<User> eligible,
            String warning,
            String normalizedRole,
            String normalizedBranch,
            String normalizedBranchId,
            String normalizedDistrict,
            String normalizedDistrictId,
            String normalizedProcessingCenter) {
        List<Map<String, String>> approverList = eligible.stream().map(u -> {
            Map<String, String> item = new LinkedHashMap<>();
            item.put("id", u.getId());
            item.put("username", u.getUsername());
            item.put("fullName", u.getFullName() != null && !u.getFullName().isBlank() ? u.getFullName() : u.getUsername());
            item.put("role", u.getRole());
            return item;
        }).toList();

        String primaryId = eligible.isEmpty() ? null : eligible.get(0).getId();
        String displayNames = eligible.isEmpty()
                ? null
                : truncate(eligible.stream()
                        .map(this::formatApproverName)
                        .collect(Collectors.joining(", ")), 255);

        return new RoutingResult(
                approvalTier,
                requiredApproverRole,
                requiredApproverLabel,
                unitType,
                unitId,
                primaryId,
                displayNames,
                approverList,
                warning,
                normalizedRole,
                normalizedBranch,
                normalizedBranchId,
                normalizedDistrict,
                normalizedDistrictId,
                normalizedProcessingCenter
        );
    }

    private List<User> findProcessingCenterDirectors(String processingCenter, AccessRequest req) {
        return userRepository.findByActiveTrue().stream()
                .filter(u -> isDirectorForProcessingCenter(u, processingCenter))
                .filter(u -> !isSamePerson(req, u) && !isCircularApproval(req, u))
                .sorted(Comparator.comparing(u -> safeLower(u.getUsername())))
                .toList();
    }

    private boolean isDirectorForProcessingCenter(User u, String processingCenter) {
        if (!hasCanonicalRole(u, "DISTDIR")) return false;
        if (u.getProcessingCenter() == null || u.getProcessingCenter().isBlank()) return false;
        String actorCpc = AuthorizationScopeService.Scope.canonicalProcessingCenter(u.getProcessingCenter());
        return processingCenter.equalsIgnoreCase(actorCpc);
    }

    private List<User> findDistrictDirectors(String districtId, String districtName, AccessRequest req) {
        return userRepository.findByActiveTrue().stream()
                .filter(u -> hasCanonicalRole(u, "DISTDIR"))
                .filter(u -> u.getProcessingCenter() == null || u.getProcessingCenter().isBlank())
                .filter(u -> actorMatchesDistrict(u, districtId, districtName))
                .filter(u -> !isSamePerson(req, u) && !isCircularApproval(req, u))
                .sorted(Comparator.comparing(u -> safeLower(u.getUsername())))
                .toList();
    }

    private List<User> findBranchManagers(String branchId, String branchName, AccessRequest req) {
        return userRepository.findByActiveTrue().stream()
                .filter(u -> hasCanonicalRole(u, "BRMGR"))
                .filter(u -> u.getProcessingCenter() == null || u.getProcessingCenter().isBlank())
                .filter(u -> actorMatchesBranch(u, branchId, branchName))
                .filter(u -> !isSamePerson(req, u) && !isCircularApproval(req, u))
                .sorted(Comparator.comparing(u -> safeLower(u.getUsername())))
                .toList();
    }

    private Optional<User> findUserForRequest(AccessRequest req) {
        if (req.getAdObjectGuid() != null && !req.getAdObjectGuid().isBlank()) {
            Optional<User> byGuid = userRepository.findByAdObjectGuid(req.getAdObjectGuid());
            if (byGuid.isPresent()) return byGuid;
        }
        if (req.getAdUsername() != null && !req.getAdUsername().isBlank()) {
            return userRepository.findByAdUsernameIgnoreCase(req.getAdUsername())
                    .or(() -> userRepository.findByUsernameIgnoreCase(req.getAdUsername()));
        }
        return Optional.empty();
    }

    public boolean hasCanonicalRole(User u, String targetRole) {
        return u != null && RoleHierarchyService.parseRoles(u.getRole()).stream()
                .anyMatch(r -> targetRole.equalsIgnoreCase(r));
    }

    private boolean actorMatchesBranch(User actor, String branchId, String branchName) {
        if (actor.getBranch() == null || actor.getBranch().isBlank()) return false;
        if (branchName != null && actor.getBranch().equalsIgnoreCase(branchName.trim())) {
            return true;
        }
        Branch actorBranch = resolveBranch(actor.getBranch(), actor.getBranch());
        if (actorBranch == null) return false;
        if (branchId != null && actorBranch.getId().equalsIgnoreCase(branchId)) return true;
        return branchName != null && actorBranch.getName().equalsIgnoreCase(branchName.trim());
    }

    private boolean actorMatchesDistrict(User actor, String districtId, String districtName) {
        if (districtId != null && actor.getDistrictId() != null && districtId.equalsIgnoreCase(actor.getDistrictId())) {
            return true;
        }
        if (districtName != null && actor.getDistrict() != null && districtName.equalsIgnoreCase(actor.getDistrict().trim())) {
            return true;
        }
        OrganizationalUnit actorDist = resolveDistrict(actor.getDistrictId(), actor.getDistrict());
        if (actorDist == null) return false;
        if (districtId != null && actorDist.getId().equalsIgnoreCase(districtId)) return true;
        return districtName != null && actorDist.getName().equalsIgnoreCase(districtName.trim());
    }

    public Branch resolveBranch(String branchId, String branchRef) {
        if (branchId != null && !branchId.isBlank() && !"Head Office".equalsIgnoreCase(branchId.trim())) {
            Optional<Branch> byId = branchRepository.findById(branchId.trim());
            if (byId.isPresent()) return byId.get();
        }
        if (branchRef == null || branchRef.isBlank() || "Head Office".equalsIgnoreCase(branchRef.trim())) {
            return null;
        }
        String r = branchRef.trim();
        return branchRepository.findById(r)
                .or(() -> branchRepository.findFirstByCodeIgnoreCase(r))
                .or(() -> branchRepository.findFirstByNameIgnoreCase(r))
                .orElse(null);
    }

    public OrganizationalUnit resolveDistrict(String districtId, String districtRef) {
        if (districtId != null && !districtId.isBlank()) {
            Optional<OrganizationalUnit> byId = orgUnitRepository.findById(districtId.trim())
                    .filter(u -> "DISTRICT".equalsIgnoreCase(u.getUnitType()));
            if (byId.isPresent()) return byId.get();
        }
        if (districtRef == null || districtRef.isBlank()
                || "Head Office".equalsIgnoreCase(districtRef.trim())
                || "All".equalsIgnoreCase(districtRef.trim())
                || "All Districts".equalsIgnoreCase(districtRef.trim())) {
            return null;
        }
        String r = districtRef.trim();
        String normR = r.toLowerCase(Locale.ROOT).replace("district", "").replaceAll("[–-]+", " ").replaceAll("\\s+", " ").trim();
        return orgUnitRepository.findByUnitType("DISTRICT").stream()
                .filter(u -> r.equalsIgnoreCase(u.getId())
                        || r.equalsIgnoreCase(u.getCode())
                        || r.equalsIgnoreCase(u.getName())
                        || normR.equals(u.getName().toLowerCase(Locale.ROOT).replace("district", "").replaceAll("[–-]+", " ").replaceAll("\\s+", " ").trim()))
                .findFirst()
                .orElse(null);
    }

    private String formatApproverName(User u) {
        String name = (u.getFullName() != null && !u.getFullName().isBlank()) ? u.getFullName().trim() : u.getUsername();
        if (u.getUsername() != null && !u.getUsername().isBlank() && !name.equalsIgnoreCase(u.getUsername())) {
            return name + " (" + u.getUsername() + ")";
        }
        return name;
    }

    private String truncate(String val, int maxLen) {
        if (val == null || val.length() <= maxLen) return val;
        return val.substring(0, maxLen - 3) + "...";
    }

    private String safeLower(String val) {
        return val == null ? "" : val.toLowerCase(Locale.ROOT);
    }

    private String notBlank(String a, String b) {
        return (a != null && !a.isBlank()) ? a : b;
    }
}
