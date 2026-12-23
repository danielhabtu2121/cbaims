package com.bank.cims.service;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;

/**
 * Resolves organizational approval authorities and enforces access-request approval rules.
 * Completely independent of transaction maker-checker (WorkflowExecutionService / WorkflowAuthorizationService).
 * Preserves SRMGMT as a standalone DISTRICT role routed to SYSADMIN without subordinating SRMGMT to DISTDIR.
 */
@Service
public class AccessRequestAuthorityResolver {

    public static final Set<String> ADMIN_APPROVAL_ROLES = Set.of(
            "EXEC", "DISTDIR", "SYSADMIN", "SRMGMT",
            "RISK", "COMPLIANCE", "AUDITOR", "RDONLY",
            "COLLDOCOFF", "MGRCOLLDOC"
    );

    public record RoutingResult(
            String approvalTier,
            String requiredApproverRole,
            String targetAuthorityUnitType,
            String targetAuthorityUnitId,
            String assignedApproverUserId,
            String assignedApproverName,
            String routingWarning,
            String normalizedRole,
            String normalizedBranch,
            String normalizedBranchId,
            String normalizedDistrict,
            String normalizedDistrictId,
            String normalizedProcessingCenter
    ) {}

    private final OrgUnitAuthorityRepository authorityRepository;
    private final OrganizationalUnitRepository orgUnitRepository;
    private final BranchRepository branchRepository;
    private final UserRepository userRepository;
    private final AccessRequestRepository accessRequestRepository;

    public AccessRequestAuthorityResolver(
            OrgUnitAuthorityRepository authorityRepository,
            OrganizationalUnitRepository orgUnitRepository,
            BranchRepository branchRepository,
            UserRepository userRepository,
            AccessRequestRepository accessRequestRepository) {
        this.authorityRepository = authorityRepository;
        this.orgUnitRepository = orgUnitRepository;
        this.branchRepository = branchRepository;
        this.userRepository = userRepository;
        this.accessRequestRepository = accessRequestRepository;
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

        String finalBranchName = "Head Office";
        String finalBranchId = null;
        String finalDistrictName = null;
        String finalDistrictId = null;

        boolean requiresAdmin = parsedRoles.stream().anyMatch(ADMIN_APPROVAL_ROLES::contains);
        boolean isDistrictRole = parsedRoles.stream().anyMatch(RoleHierarchyService::isDistrictScopedRole);

        if (cpc != null && (isDistrictRole || parsedRoles.contains("RO") || parsedRoles.contains("RM") || parsedRoles.contains("BRMGR"))) {
            if ("DISTDIR".equals(primaryRole)) {
                finalBranchName = "Head Office";
                finalDistrictName = null;
                finalDistrictId = null;
            } else if ("CORPORATE_CENTER".equals(cpc) && resolvedBranch != null) {
                finalBranchName = resolvedBranch.getName();
                finalBranchId = resolvedBranch.getId();
                finalDistrictName = "Corporate Center";
                finalDistrictId = "org-corp-center";
            } else {
                finalBranchName = "Head Office";
                finalDistrictName = null;
                finalDistrictId = null;
            }
        } else if (isDistrictRole) {
            if (resolvedDistrict == null) {
                throw new IllegalArgumentException("District-level roles (" + canonicalRoleList + ") must specify a valid District Office.");
            }
            finalBranchName = "Head Office";
            finalDistrictName = resolvedDistrict.getName();
            finalDistrictId = resolvedDistrict.getId();
        } else if ("HODEPT".equals(primaryRole) || requiresAdmin && !RoleHierarchyService.isBranchScopedRole(primaryRole)) {
            if (("RISK".equals(primaryRole) || "COMPLIANCE".equals(primaryRole) || "AUDITOR".equals(primaryRole))
                    && resolvedDistrict != null) {
                finalDistrictName = resolvedDistrict.getName();
                finalDistrictId = resolvedDistrict.getId();
            }
            finalBranchName = "Head Office";
        } else {
            // Standard branch-scoped roles (RO, RM, BRMGR, COLLDOCOFF, MGRCOLLDOC)
            if (resolvedBranch == null) {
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
            } else if (resolvedDistrict != null) {
                finalDistrictId = resolvedDistrict.getId();
                finalDistrictName = resolvedDistrict.getName();
            }
        }

        // 1. Administrator approval roles (EXEC, DISTDIR, SYSADMIN, SRMGMT, RISK, COMPLIANCE, AUDITOR, RDONLY, COLLDOCOFF, MGRCOLLDOC)
        if (requiresAdmin) {
            List<User> sysAdmins = userRepository.findByActiveTrue().stream()
                    .filter(u -> hasCanonicalRole(u, "SYSADMIN"))
                    .filter(u -> !isSamePerson(req, u))
                    .toList();
            User chosen = sysAdmins.isEmpty() ? null : sysAdmins.get(0);
            String warning = chosen == null
                    ? "No active alternate SYSADMIN is available to review this request (self-approval prevented)."
                    : null;
            return new RoutingResult(
                    "SYSADMIN",
                    "SYSADMIN",
                    "ORG_UNIT",
                    "org-ho",
                    chosen != null ? chosen.getId() : null,
                    chosen != null ? chosen.getFullName() : null,
                    warning,
                    canonicalRoleList,
                    finalBranchName,
                    finalBranchId,
                    finalDistrictName,
                    finalDistrictId,
                    cpc
            );
        }

        // 2. Corporate Sectors & IFB Corporate & Corporate Center routing
        if (cpc != null) {
            if ("CORPORATE_CENTER".equals(cpc)) {
                if ("BRMGR".equals(primaryRole) || resolvedBranch == null) {
                    return routeToOrgUnitAuthority(
                            req,
                            "CORPORATE_CENTER_DIRECTOR",
                            "DISTDIR",
                            "org-corp-center",
                            "CORPORATE_CENTER_DIRECTOR",
                            cpc,
                            "Corporate Centers Director",
                            canonicalRoleList,
                            finalBranchName,
                            finalBranchId,
                            finalDistrictName,
                            finalDistrictId
                    );
                }
                return routeToCorporateCenterBranchManager(
                        req,
                        resolvedBranch,
                        canonicalRoleList,
                        finalBranchName,
                        finalBranchId,
                        finalDistrictName,
                        finalDistrictId,
                        cpc
                );
            }

            if ("IFB_CORPORATE".equals(cpc)) {
                String unitId = orgUnitRepository.findByProcessingCenterCodeIgnoreCase("IFB_CORPORATE")
                        .map(OrganizationalUnit::getId)
                        .orElse("org-ifb-corp");
                return routeToOrgUnitAuthority(
                        req,
                        "IFB_CORPORATE_DIRECTOR",
                        "DISTDIR",
                        unitId,
                        "IFB_CORPORATE_DIRECTOR",
                        cpc,
                        "IFB Corporate Banking Director",
                        canonicalRoleList,
                        finalBranchName,
                        finalBranchId,
                        finalDistrictName,
                        finalDistrictId
                );
            }

            // Conventional Corporate Banking Sectors (DMTS, MFG_AGR, INTL_TRADE, INSTITUTIONAL)
            OrganizationalUnit sectorUnit = orgUnitRepository.findByProcessingCenterCodeIgnoreCase(cpc)
                    .orElseThrow(() -> new IllegalArgumentException("Unrecognized Corporate Banking Sector: " + cpc));
            return routeToOrgUnitAuthority(
                    req,
                    "SECTOR_DIRECTOR",
                    "DISTDIR",
                    sectorUnit.getId(),
                    "SECTOR_DIRECTOR",
                    cpc,
                    sectorUnit.getName() + " Director",
                    canonicalRoleList,
                    finalBranchName,
                    finalBranchId,
                    finalDistrictName,
                    finalDistrictId
            );
        }

        // 3. Head Office Department role (HODEPT)
        if ("HODEPT".equals(primaryRole)) {
            User mappedHo = findMappedAuthorityUser("ORG_UNIT", "org-ho", "HO_AUTHORITY", req);
            String warning = mappedHo == null
                    ? "No active Head Office Authority is mapped for 'org-ho'. Leave pending until SYSADMIN configures an HO_AUTHORITY mapping."
                    : null;
            return new RoutingResult(
                    "HO_AUTHORITY",
                    "HO_AUTHORITY",
                    "ORG_UNIT",
                    "org-ho",
                    mappedHo != null ? mappedHo.getId() : null,
                    mappedHo != null ? mappedHo.getFullName() : null,
                    warning,
                    canonicalRoleList,
                    finalBranchName,
                    finalBranchId,
                    finalDistrictName,
                    finalDistrictId,
                    null
            );
        }

        // 4. Geographic Branch Manager (BRMGR) -> District Director (never SRMGMT)
        if ("BRMGR".equals(primaryRole)) {
            if (finalDistrictId == null) {
                return new RoutingResult(
                        "DISTRICT_DIRECTOR",
                        "DISTDIR",
                        "BRANCH",
                        finalBranchId,
                        null,
                        null,
                        "Branch '" + finalBranchName + "' does not have a canonical District Office configured. Request held pending District Director mapping.",
                        canonicalRoleList,
                        finalBranchName,
                        finalBranchId,
                        finalDistrictName,
                        null,
                        null
                );
            }
            User mapped = findMappedAuthorityUser("ORG_UNIT", finalDistrictId, "DISTRICT_DIRECTOR", req);
            if (mapped == null) {
                mapped = findDistrictDirectorFallback(finalDistrictId, finalDistrictName, req);
            }
            String warning = mapped == null
                    ? "No active District Director (DISTDIR) found or mapped for district '" + notBlank(finalDistrictName, finalDistrictId) + "'."
                    : null;
            return new RoutingResult(
                    "DISTRICT_DIRECTOR",
                    "DISTDIR",
                    "ORG_UNIT",
                    finalDistrictId,
                    mapped != null ? mapped.getId() : null,
                    mapped != null ? mapped.getFullName() : null,
                    warning,
                    canonicalRoleList,
                    finalBranchName,
                    finalBranchId,
                    finalDistrictName,
                    finalDistrictId,
                    null
            );
        }

        // 5. Standard Branch RO / RM -> Branch Manager (BRMGR)
        User mappedBrmgr = findMappedAuthorityUser("BRANCH", finalBranchId, "BRANCH_MANAGER", req);
        if (mappedBrmgr == null) {
            mappedBrmgr = findBranchManagerFallback(finalBranchId, finalBranchName, req);
        }
        String warning = mappedBrmgr == null
                ? "No active Branch Manager (BRMGR) found or mapped for branch '" + finalBranchName + "'. SYSADMIN must assign an authority or provision a Branch Manager."
                : null;
        return new RoutingResult(
                "BRANCH_MANAGER",
                "BRMGR",
                "BRANCH",
                finalBranchId,
                mappedBrmgr != null ? mappedBrmgr.getId() : null,
                mappedBrmgr != null ? mappedBrmgr.getFullName() : null,
                warning,
                canonicalRoleList,
                finalBranchName,
                finalBranchId,
                finalDistrictName,
                finalDistrictId,
                null
        );
    }

    private RoutingResult routeToOrgUnitAuthority(
            AccessRequest req,
            String tier,
            String requiredRole,
            String unitId,
            String authorityRole,
            String processingCenter,
            String authorityLabel,
            String canonicalRoleList,
            String branchName,
            String branchId,
            String districtName,
            String districtId) {
        User mapped = findMappedAuthorityUser("ORG_UNIT", unitId, authorityRole, req);
        if (mapped == null) {
            mapped = userRepository.findByActiveTrue().stream()
                    .filter(u -> hasCanonicalRole(u, "DISTDIR"))
                    .filter(u -> u.getProcessingCenter() != null
                            && processingCenter.equalsIgnoreCase(AuthorizationScopeService.Scope.canonicalProcessingCenter(u.getProcessingCenter())))
                    .filter(u -> !isSamePerson(req, u))
                    .findFirst()
                    .orElse(null);
        }
        String warning = mapped == null
                ? "No active " + authorityLabel + " authority is mapped or provisioned. Request remains pending until configured."
                : null;
        return new RoutingResult(
                tier,
                requiredRole,
                "ORG_UNIT",
                unitId,
                mapped != null ? mapped.getId() : null,
                mapped != null ? mapped.getFullName() : null,
                warning,
                canonicalRoleList,
                branchName,
                branchId,
                districtName,
                districtId,
                processingCenter
        );
    }

    private RoutingResult routeToCorporateCenterBranchManager(
            AccessRequest req,
            Branch branch,
            String canonicalRoleList,
            String branchName,
            String branchId,
            String districtName,
            String districtId,
            String cpc) {
        User mapped = findMappedAuthorityUser("BRANCH", branch.getId(), "CORPORATE_CENTER_MANAGER", req);
        if (mapped == null) {
            mapped = findMappedAuthorityUser("BRANCH", branch.getId(), "BRANCH_MANAGER", req);
        }
        if (mapped == null) {
            mapped = findBranchManagerFallback(branch.getId(), branch.getName(), req);
        }
        String warning = mapped == null
                ? "No active Corporate Center Manager authority found for branch '" + branch.getName() + "'."
                : null;
        return new RoutingResult(
                "CORPORATE_CENTER_MANAGER",
                "BRMGR",
                "BRANCH",
                branch.getId(),
                mapped != null ? mapped.getId() : null,
                mapped != null ? mapped.getFullName() : null,
                warning,
                canonicalRoleList,
                branchName,
                branchId,
                districtName,
                districtId,
                cpc
        );
    }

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

        String tier = req.getApprovalTier() != null ? req.getApprovalTier().toUpperCase(Locale.ROOT) : "";
        if ("SYSADMIN".equals(tier)) {
            return hasCanonicalRole(actor, "SYSADMIN");
        }

        if (req.getAssignedApproverUserId() != null && req.getAssignedApproverUserId().equalsIgnoreCase(actor.getId())) {
            return true;
        }

        String unitType = req.getTargetAuthorityUnitType();
        String unitId = req.getTargetAuthorityUnitId();
        if (unitType != null && unitId != null) {
            boolean explicitAuthority = authorityRepository
                    .findByTargetTypeIgnoreCaseAndTargetIdAndActiveTrue(unitType, unitId)
                    .stream()
                    .filter(this::isEffectiveNow)
                    .anyMatch(a -> a.getUserId().equalsIgnoreCase(actor.getId())
                            && authorityMatchesTier(a.getAuthorityRole(), tier));
            if (explicitAuthority) {
                return true;
            }
        }

        return switch (tier) {
            case "BRANCH_MANAGER", "CORPORATE_CENTER_MANAGER" ->
                    hasCanonicalRole(actor, "BRMGR")
                            && actorMatchesBranch(actor, req.getRequestedBranchId(), req.getRequestedBranch());
            case "DISTRICT_DIRECTOR" ->
                    // Explicitly requires DISTDIR (NOT SRMGMT) within the same district
                    hasExactCanonicalRole(actor, "DISTDIR")
                            && actorMatchesDistrict(actor, req.getRequestedDistrictId(), req.getRequestedDistrict());
            case "SECTOR_DIRECTOR", "CORPORATE_CENTER_DIRECTOR", "IFB_CORPORATE_DIRECTOR" ->
                    hasExactCanonicalRole(actor, "DISTDIR")
                            && req.getRequestedProcessingCenter() != null
                            && actor.getProcessingCenter() != null
                            && req.getRequestedProcessingCenter().equalsIgnoreCase(
                                    AuthorizationScopeService.Scope.canonicalProcessingCenter(actor.getProcessingCenter()));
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
     * Prevents circular approval chains:
     * 1) If requester is already mapped as an authority over actor's own branch/district/org unit.
     * 2) If actor currently has an active pending/returned access request targeting an org unit/branch
     *    that the requester is associated with or previously approved.
     */
    public boolean isCircularApproval(AccessRequest req, User actor) {
        if (req == null || actor == null) return false;
        Optional<User> requesterExisting = findUserForRequest(req);
        if (requesterExisting.isPresent()) {
            User requesterUser = requesterExisting.get();
            List<OrgUnitAuthority> requesterAuthorities = authorityRepository.findByUserIdAndActiveTrue(requesterUser.getId());
            for (OrgUnitAuthority auth : requesterAuthorities) {
                if ("BRANCH".equalsIgnoreCase(auth.getTargetType())
                        && actorMatchesBranch(actor, auth.getTargetId(), null)) {
                    return true;
                }
                if ("ORG_UNIT".equalsIgnoreCase(auth.getTargetType())) {
                    if (actorMatchesDistrict(actor, auth.getTargetId(), null)) {
                        return true;
                    }
                    if (actor.getProcessingCenter() != null) {
                        Optional<OrganizationalUnit> ou = orgUnitRepository.findById(auth.getTargetId());
                        if (ou.isPresent() && ou.get().getProcessingCenterCode() != null
                                && ou.get().getProcessingCenterCode().equalsIgnoreCase(actor.getProcessingCenter())) {
                            return true;
                        }
                    }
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
        boolean isSysAdmin = hasCanonicalRole(actor, "SYSADMIN");
        if (isSysAdmin) {
            return;
        }
        if (newRole != null && !newRole.isBlank()) {
            List<String> adjustedRoles = RoleHierarchyService.parseRoles(newRole);
            boolean triesAdminEscalation = adjustedRoles.stream().anyMatch(ADMIN_APPROVAL_ROLES::contains)
                    || adjustedRoles.contains("HODEPT");
            if (triesAdminEscalation) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "Cannot escalate access request to privileged or administrator-approved role '" + newRole + "'.");
            }
            if ("BRANCH_MANAGER".equalsIgnoreCase(req.getApprovalTier())
                    || "CORPORATE_CENTER_MANAGER".equalsIgnoreCase(req.getApprovalTier())) {
                if (adjustedRoles.contains("BRMGR")) {
                    throw new org.springframework.security.access.AccessDeniedException(
                            "Branch Manager cannot approve or escalate a request to BRMGR.");
                }
            }
        }
        if (newBranch != null && !newBranch.isBlank()) {
            Branch b = resolveBranch(newBranch, newBranch);
            if ("BRANCH_MANAGER".equalsIgnoreCase(req.getApprovalTier())
                    && (b == null || !actorMatchesBranch(actor, b.getId(), b.getName()))) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "Branch Manager cannot assign a user to another branch.");
            }
            if ("DISTRICT_DIRECTOR".equalsIgnoreCase(req.getApprovalTier())) {
                String bDist = b != null ? notBlank(b.getCanonicalDistrictId(), b.getParentDistrictId()) : null;
                String bDistName = orgUnitRepository.findById(bDist).map(OrganizationalUnit::getName).orElse(null);
                if (bDist == null || !actorMatchesDistrict(actor, bDist, bDistName)) {
                    throw new org.springframework.security.access.AccessDeniedException(
                            "District Director cannot move an access request to a branch outside their district.");
                }
            }
        }
        if (newCpc != null && !newCpc.isBlank() && actor.getProcessingCenter() != null) {
            String canonActor = AuthorizationScopeService.Scope.canonicalProcessingCenter(actor.getProcessingCenter());
            String canonNew = AuthorizationScopeService.Scope.canonicalProcessingCenter(newCpc);
            if (!Objects.equals(canonActor, canonNew)) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "Approver cannot move a request to a different Corporate Sector / Center.");
            }
        }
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

    private User findMappedAuthorityUser(String targetType, String targetId, String authorityRole, AccessRequest req) {
        if (targetId == null || targetId.isBlank()) return null;
        List<OrgUnitAuthority> mappings = authorityRepository
                .findByTargetTypeIgnoreCaseAndTargetIdAndAuthorityRoleIgnoreCaseAndActiveTrueOrderByIsPrimaryDescUpdatedAtDesc(
                        targetType, targetId, authorityRole);
        for (OrgUnitAuthority mapping : mappings) {
            if (!isEffectiveNow(mapping)) continue;
            Optional<User> uOpt = userRepository.findById(mapping.getUserId());
            if (uOpt.isPresent() && uOpt.get().isActive()
                    && !isSamePerson(req, uOpt.get())
                    && !isCircularApproval(req, uOpt.get())) {
                return uOpt.get();
            }
        }
        return null;
    }

    private User findDistrictDirectorFallback(String districtId, String districtName, AccessRequest req) {
        return userRepository.findByActiveTrue().stream()
                .filter(u -> hasExactCanonicalRole(u, "DISTDIR"))
                .filter(u -> u.getProcessingCenter() == null || u.getProcessingCenter().isBlank())
                .filter(u -> actorMatchesDistrict(u, districtId, districtName))
                .filter(u -> !isSamePerson(req, u) && !isCircularApproval(req, u))
                .findFirst()
                .orElse(null);
    }

    private User findBranchManagerFallback(String branchId, String branchName, AccessRequest req) {
        return userRepository.findByActiveTrue().stream()
                .filter(u -> hasExactCanonicalRole(u, "BRMGR"))
                .filter(u -> actorMatchesBranch(u, branchId, branchName))
                .filter(u -> !isSamePerson(req, u) && !isCircularApproval(req, u))
                .findFirst()
                .orElse(null);
    }

    private boolean isEffectiveNow(OrgUnitAuthority a) {
        LocalDate today = LocalDate.now();
        if (a.getEffectiveFrom() != null && today.isBefore(a.getEffectiveFrom())) return false;
        if (a.getEffectiveTo() != null && today.isAfter(a.getEffectiveTo())) return false;
        return a.isActive();
    }

    private boolean authorityMatchesTier(String authorityRole, String tier) {
        if (authorityRole == null || tier == null) return false;
        String ar = authorityRole.toUpperCase(Locale.ROOT);
        return switch (tier) {
            case "BRANCH_MANAGER" -> "BRANCH_MANAGER".equals(ar);
            case "CORPORATE_CENTER_MANAGER" -> "CORPORATE_CENTER_MANAGER".equals(ar) || "BRANCH_MANAGER".equals(ar);
            case "DISTRICT_DIRECTOR" -> "DISTRICT_DIRECTOR".equals(ar);
            case "SECTOR_DIRECTOR" -> "SECTOR_DIRECTOR".equals(ar);
            case "CORPORATE_CENTER_DIRECTOR" -> "CORPORATE_CENTER_DIRECTOR".equals(ar);
            case "IFB_CORPORATE_DIRECTOR" -> "IFB_CORPORATE_DIRECTOR".equals(ar);
            case "HO_AUTHORITY" -> "HO_AUTHORITY".equals(ar);
            default -> false;
        };
    }

    public boolean hasCanonicalRole(User u, String targetRole) {
        return RoleHierarchyService.parseRoles(u.getRole()).stream()
                .anyMatch(r -> targetRole.equalsIgnoreCase(r));
    }

    public boolean hasExactCanonicalRole(User u, String targetRole) {
        return RoleHierarchyService.parseRoles(u.getRole()).stream()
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

    private String notBlank(String a, String b) {
        return (a != null && !a.isBlank()) ? a : b;
    }
}
