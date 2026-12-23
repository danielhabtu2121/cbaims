package com.bank.cims.service;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.cbs.CbsMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Shared user provisioning and organizational synchronization service.
 * Reused by both AdminConfigController (/api/admin/users/save) and approved AD AccessRequest provisioning.
 */
@Service
public class UserProvisioningService {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final UserRepository userRepository;
    private final BranchRepository branchRepository;
    private final OrganizationalUnitRepository organizationalUnitRepository;
    private final UserOrgAssignmentRepository userOrgAssignmentRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthService authService;
    private final CimsService cimsService;

    public UserProvisioningService(
            UserRepository userRepository,
            BranchRepository branchRepository,
            OrganizationalUnitRepository organizationalUnitRepository,
            UserOrgAssignmentRepository userOrgAssignmentRepository,
            PasswordEncoder passwordEncoder,
            AuthService authService,
            CimsService cimsService) {
        this.userRepository = userRepository;
        this.branchRepository = branchRepository;
        this.organizationalUnitRepository = organizationalUnitRepository;
        this.userOrgAssignmentRepository = userOrgAssignmentRepository;
        this.passwordEncoder = passwordEncoder;
        this.authService = authService;
        this.cimsService = cimsService;
    }

    public Map<String, Object> safeUser(User u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.getId());
        m.put("username", u.getUsername());
        m.put("fullName", u.getFullName());
        m.put("name", u.getFullName());
        m.put("email", u.getEmail());
        m.put("phone", u.getPhone());
        m.put("role", u.getRole());
        m.put("branch", u.getBranch());
        m.put("district", u.getDistrict());
        m.put("districtId", u.getDistrictId());
        m.put("processingCenter", u.getProcessingCenter());
        m.put("segment", u.getSegment());
        m.put("bankingType", u.getBankingType());
        m.put("active", u.isActive());
        m.put("authSource", u.getAuthSource() != null && !u.getAuthSource().isBlank() ? u.getAuthSource() : "LOCAL");
        m.put("adObjectGuid", u.getAdObjectGuid());
        m.put("employeeId", u.getEmployeeId());
        m.put("adUsername", u.getAdUsername());
        m.put("lastAdSyncAt", u.getLastAdSyncAt());
        m.put("provisionedFromRequestId", u.getProvisionedFromRequestId());
        m.put("isAdmin", u.getRole() != null && (u.getRole().toUpperCase(Locale.ROOT).contains("SYSADMIN")
                || u.getRole().equalsIgnoreCase("ADMIN")
                || u.getRole().toUpperCase(Locale.ROOT).endsWith("_ADMIN")));
        if (u.getSegmentIds() != null && !u.getSegmentIds().isBlank()) {
            String raw = u.getSegmentIds().trim();
            if (raw.startsWith("[") && raw.endsWith("]")) {
                try {
                    List<String> parsed = OBJECT_MAPPER.readValue(raw, new TypeReference<List<String>>() {});
                    m.put("segmentIds", parsed);
                } catch (Exception ignored) {
                    m.put("segmentIds", Arrays.stream(raw.replace("[", "").replace("]", "").replace("\"", "").split(","))
                            .map(String::trim).filter(s -> !s.isEmpty()).toList());
                }
            } else {
                m.put("segmentIds", Arrays.stream(raw.split(","))
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .toList());
            }
        } else if (u.getSegment() != null && !u.getSegment().isBlank()) {
            m.put("segmentIds", List.of(u.getSegment()));
        } else {
            m.put("segmentIds", List.of());
        }
        return m;
    }

    @Transactional
    public User saveUser(User user, String actorId, String actorRole) {
        return saveUserInternal(user, actorId, actorRole, "SAVE_USER", "Saved user " + user.getUsername());
    }

    @Transactional
    public User provisionFromAccessRequest(AccessRequest req, String approverId, String approverRole) {
        if (req == null) {
            throw new IllegalArgumentException("Access request is required for provisioning.");
        }
        if (req.getAdObjectGuid() == null || req.getAdObjectGuid().isBlank()) {
            throw new IllegalArgumentException("Cannot provision an AD access request without an objectGUID.");
        }

        // Prevent duplicate user records by adObjectGuid, employeeId, adUsername, or username
        Optional<User> existing = userRepository.findByAdObjectGuid(req.getAdObjectGuid().trim());
        if (existing.isEmpty() && req.getEmployeeId() != null && !req.getEmployeeId().isBlank()) {
            existing = userRepository.findByEmployeeIdIgnoreCase(req.getEmployeeId().trim());
        }
        if (existing.isEmpty() && req.getAdUsername() != null && !req.getAdUsername().isBlank()) {
            existing = userRepository.findByAdUsernameIgnoreCase(req.getAdUsername().trim())
                    .or(() -> userRepository.findByUsernameIgnoreCase(req.getAdUsername().trim()));
        }

        User user = existing.orElseGet(User::new);
        if (existing.isPresent()) {
            // Protect against hijacking an already AD-linked account belonging to another GUID
            String existingGuid = user.getAdObjectGuid();
            if (existingGuid != null && !existingGuid.isBlank()
                    && !existingGuid.equalsIgnoreCase(req.getAdObjectGuid().trim())) {
                throw new IllegalStateException("Existing user account is already linked to a different Active Directory identity.");
            }
        }

        user.setUsername(req.getAdUsername().trim());
        user.setFullName(req.getFullName() != null && !req.getFullName().isBlank()
                ? req.getFullName().trim() : req.getAdUsername().trim());
        user.setEmail(req.getEmail());
        user.setPhone(req.getPhone());

        String finalRole = notBlank(req.getApprovedRole(), req.getRequestedRole());
        String finalBranch = req.getApprovedBranch() != null ? req.getApprovedBranch() : req.getRequestedBranch();
        String finalDistrict = req.getApprovedDistrict() != null ? req.getApprovedDistrict() : req.getRequestedDistrict();
        String finalDistrictId = req.getApprovedDistrictId() != null ? req.getApprovedDistrictId() : req.getRequestedDistrictId();
        String finalCpc = req.getApprovedProcessingCenter() != null
                ? req.getApprovedProcessingCenter() : req.getRequestedProcessingCenter();
        String finalSegment = notBlank(req.getApprovedSegment(), req.getRequestedSegment());
        String finalSegmentIds = notBlank(req.getApprovedSegmentIds(), req.getRequestedSegmentIds());
        String finalBankingType = notBlank(req.getApprovedBankingType(), req.getRequestedBankingType());

        user.setRole(finalRole);
        user.setBranch(finalBranch);
        user.setDistrict(finalDistrict);
        user.setDistrictId(finalDistrictId);
        user.setProcessingCenter(finalCpc);
        user.setSegment(finalSegment);
        user.setSegmentIds(finalSegmentIds);
        user.setBankingType(finalBankingType != null ? finalBankingType : "ALL");
        user.setActive(true);
        user.setPassword(null);
        user.setAuthSource("ACTIVE_DIRECTORY");
        user.setAdObjectGuid(req.getAdObjectGuid().trim());
        user.setEmployeeId(req.getEmployeeId() != null && !req.getEmployeeId().isBlank() ? req.getEmployeeId().trim() : null);
        user.setAdUsername(req.getAdUsername().trim());
        user.setLastAdSyncAt(LocalDateTime.now());
        user.setProvisionedFromRequestId(req.getId());

        return saveUserInternal(
                user,
                approverId,
                approverRole,
                "PROVISION_AD_USER",
                "Provisioned AD user " + user.getUsername() + " from access request " + req.getRequestNumber());
    }

    private User saveUserInternal(User user, String actorId, String actorRole, String auditAction, String auditComments) {
        if (user.getUsername() == null || user.getUsername().isBlank()) {
            throw new IllegalArgumentException("Username is mandatory.");
        }
        String cleanUsername = user.getUsername().trim();
        user.setUsername(cleanUsername);

        // Verify username uniqueness across other users
        Optional<User> byUsername = userRepository.findByUsernameIgnoreCase(cleanUsername);
        if (user.getId() == null || user.getId().isBlank()) {
            if (byUsername.isPresent()) {
                user.setId(byUsername.get().getId());
            } else {
                user.setId("usr-" + UUID.randomUUID().toString().substring(0, 8));
            }
        } else if (byUsername.isPresent() && !byUsername.get().getId().equalsIgnoreCase(user.getId())) {
            throw new IllegalArgumentException("Username '" + cleanUsername + "' is already taken by another user.");
        }

        boolean isAdManaged = "ACTIVE_DIRECTORY".equalsIgnoreCase(user.getAuthSource())
                || (user.getAdObjectGuid() != null && !user.getAdObjectGuid().isBlank());
        if (isAdManaged) {
            user.setAuthSource("ACTIVE_DIRECTORY");
            // Never persist AD passwords or generate dummy passwords for AD-authenticated accounts
            user.setPassword(null);
            if (user.getAdUsername() == null || user.getAdUsername().isBlank()) {
                user.setAdUsername(cleanUsername);
            }
        } else {
            user.setAuthSource("LOCAL");
            if (user.getPassword() != null && !user.getPassword().isBlank()) {
                String rawPwd = user.getPassword().trim();
                if (!rawPwd.startsWith("$2a$") && !rawPwd.startsWith("$2b$") && !rawPwd.startsWith("$2y$")) {
                    authService.validatePasswordPolicy(rawPwd);
                    user.setPassword(passwordEncoder.encode(rawPwd));
                }
            } else {
                Optional<User> existing = userRepository.findById(user.getId());
                if (existing.isPresent() && existing.get().getPassword() != null && !existing.get().getPassword().isBlank()) {
                    user.setPassword(existing.get().getPassword());
                } else {
                    user.setPassword(passwordEncoder.encode("password123"));
                }
            }
        }

        if (user.getFullName() == null || user.getFullName().isBlank()) {
            user.setFullName(user.getUsername());
        }
        String canonicalRole = RoleHierarchyService.canonicalizeRoleList(user.getRole());
        if (canonicalRole.isBlank()) canonicalRole = "RO";
        user.setRole(canonicalRole);
        List<String> parsedRoles = RoleHierarchyService.parseRoles(canonicalRole);
        boolean isDistrictRole = parsedRoles.stream().anyMatch(RoleHierarchyService::isDistrictScopedRole);
        boolean isGovernanceRole = !parsedRoles.isEmpty() && parsedRoles.stream().allMatch(r -> {
            String ru = r.toUpperCase(Locale.ROOT);
            return Set.of("AUDITOR", "AUDIT", "RISK", "COMPLIANCE").contains(ru)
                    || ru.contains("AUDIT") || ru.contains("RISK") || ru.contains("COMPLIANCE");
        });
        boolean isBankWideOrHoRole = !parsedRoles.isEmpty() && parsedRoles.stream().allMatch(r -> {
            String ru = r.toUpperCase(Locale.ROOT);
            return Set.of("EXEC", "SYSADMIN", "AUDITOR", "AUDIT", "RISK", "COMPLIANCE", "RDONLY", "HODEPT").contains(ru)
                    || ru.contains("AUDIT") || ru.contains("RISK") || ru.contains("COMPLIANCE");
        });

        String suppliedDistRef = (user.getDistrictId() != null && !user.getDistrictId().isBlank())
                ? user.getDistrictId().trim()
                : (user.getDistrict() != null && !user.getDistrict().isBlank()
                        && !"Head Office".equalsIgnoreCase(user.getDistrict().trim())
                        && !"All".equalsIgnoreCase(user.getDistrict().trim())
                        && !"All Districts".equalsIgnoreCase(user.getDistrict().trim())
                        ? user.getDistrict().trim()
                        : null);

        String suppliedCpc = (user.getProcessingCenter() != null && !user.getProcessingCenter().isBlank())
                ? AuthorizationScopeService.Scope.canonicalProcessingCenter(user.getProcessingCenter())
                : null;
        user.setProcessingCenter(suppliedCpc);

        if (suppliedCpc != null && (isDistrictRole || parsedRoles.contains("RO") || parsedRoles.contains("RM"))) {
            // Corporate Sector / Corporate Center / IFB Corporate user:
            //   - DISTDIR: allowed at Head Office WITHOUT a geographic District Office.
            //   - Corporate Center RO/RM at Amoudi/Beklo Bet/Ghion/Wello Sefer Premier: preserve their branch for reporting.
            //   - Head Office Sector RO/RM: branch = Head Office, district = null.
            if (isDistrictRole) {
                user.setBranch("Head Office");
                user.setDistrict(null);
                user.setDistrictId(null);
            } else if ("CORPORATE_CENTER".equals(suppliedCpc)
                    && user.getBranch() != null && !user.getBranch().isBlank()
                    && !"Head Office".equalsIgnoreCase(user.getBranch().trim())) {
                Branch matchedBranch = branchRepository.findById(user.getBranch().trim())
                        .or(() -> branchRepository.findFirstByCodeIgnoreCase(user.getBranch().trim()))
                        .or(() -> branchRepository.findFirstByNameIgnoreCase(user.getBranch().trim()))
                        .orElse(null);
                if (matchedBranch != null) {
                    user.setBranch(matchedBranch.getName());
                    user.setDistrictId(matchedBranch.getCanonicalDistrictId() != null && !matchedBranch.getCanonicalDistrictId().isBlank()
                            ? matchedBranch.getCanonicalDistrictId() : matchedBranch.getParentDistrictId());
                }
                user.setDistrict("Corporate Center");
            } else {
                user.setBranch("Head Office");
                user.setDistrict(null);
                user.setDistrictId(null);
            }
            user.setSegment("Corporate Banking");
            if ("IFB_CORPORATE".equals(suppliedCpc)) {
                user.setBankingType("IFB");
            }
        } else if (isDistrictRole || (isGovernanceRole && suppliedDistRef != null)) {
            if (suppliedDistRef == null || suppliedDistRef.isBlank()) {
                throw new IllegalArgumentException("District-level officers (" + canonicalRole + ") must be assigned to a District Office.");
            }
            Optional<OrganizationalUnit> matchedDistrict = resolveCanonicalDistrict(suppliedDistRef);
            if (matchedDistrict.isPresent()) {
                user.setDistrictId(matchedDistrict.get().getId());
                user.setDistrict(matchedDistrict.get().getName());
            } else {
                user.setDistrict(suppliedDistRef);
            }
            user.setBranch("Head Office");
        } else if (isBankWideOrHoRole) {
            user.setBranch("Head Office");
            user.setDistrict(null);
            user.setDistrictId(null);
        } else {
            if (user.getBranch() == null || user.getBranch().isBlank()) {
                user.setBranch("Bole Special Branch");
            } else {
                user.setBranch(user.getBranch().trim());
            }
            Branch matchedBranch = branchRepository.findById(user.getBranch())
                    .or(() -> branchRepository.findFirstByCodeIgnoreCase(user.getBranch()))
                    .or(() -> branchRepository.findFirstByNameIgnoreCase(user.getBranch()))
                    .or(() -> branchRepository.findAll().stream()
                            .filter(b -> user.getBranch().equalsIgnoreCase(b.getCbsBranchCode()))
                            .findFirst())
                    .orElse(null);
            if (matchedBranch != null && "DistrictOffice".equalsIgnoreCase(matchedBranch.getType())) {
                throw new IllegalArgumentException("'" + matchedBranch.getName() + "' is a District Office, not a customer-serving branch. Assign a valid operational branch instead.");
            }
            if (matchedBranch != null) {
                user.setBranch(matchedBranch.getName());
                String distId = matchedBranch.getCanonicalDistrictId() != null && !matchedBranch.getCanonicalDistrictId().isBlank()
                        ? matchedBranch.getCanonicalDistrictId() : matchedBranch.getParentDistrictId();
                if (distId != null && !distId.isBlank()) {
                    user.setDistrictId(distId);
                    organizationalUnitRepository.findById(distId).ifPresent(ou -> user.setDistrict(ou.getName()));
                }
                if ((user.getBankingType() == null || user.getBankingType().isBlank())
                        && "IFB_DEDICATED".equalsIgnoreCase(matchedBranch.getBankingMode())) {
                    user.setBankingType("IFB");
                }
            } else if (user.getDistrict() != null && !user.getDistrict().isBlank()) {
                resolveCanonicalDistrict(user.getDistrict().trim()).ifPresent(ou -> {
                    user.setDistrictId(ou.getId());
                    user.setDistrict(ou.getName());
                });
            }
        }

        if (user.getDistrict() != null && !user.getDistrict().isBlank()) {
            user.setDistrict(user.getDistrict().trim());
        }
        if (user.getSegment() != null && !user.getSegment().isBlank()) {
            String rawSeg = user.getSegment().trim();
            String upperSeg = rawSeg.toUpperCase(Locale.ROOT);
            if ("IFB".equals(upperSeg) || upperSeg.contains("INTEREST-FREE") || upperSeg.contains("INTEREST FREE")) {
                if (user.getBankingType() == null || user.getBankingType().isBlank() || "ALL".equalsIgnoreCase(user.getBankingType())) {
                    user.setBankingType("IFB");
                }
                user.setSegment("Corporate Banking");
            } else {
                String resolved = CbsMapper.resolveBusinessSegment(rawSeg);
                user.setSegment(resolved != null && !resolved.isBlank() ? resolved : rawSeg);
            }
        } else {
            user.setSegment("Corporate Banking");
        }
        if (user.getSegmentIds() != null && !user.getSegmentIds().isBlank()) {
            List<String> cleanedSegs = Arrays.stream(user.getSegmentIds().replace("[", "").replace("]", "").replace("\"", "").split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .filter(s -> {
                        String u = s.toUpperCase(Locale.ROOT);
                        if ("IFB".equals(u) || u.contains("INTEREST-FREE") || u.contains("INTEREST FREE")) {
                            if (user.getBankingType() == null || user.getBankingType().isBlank() || "ALL".equalsIgnoreCase(user.getBankingType())) {
                                user.setBankingType("IFB");
                            }
                            return false;
                        }
                        return true;
                    })
                    .distinct()
                    .toList();
            user.setSegmentIds(cleanedSegs.isEmpty() ? user.getSegment() : String.join(",", cleanedSegs));
        } else {
            user.setSegmentIds(user.getSegment());
        }
        if (user.getBankingType() == null || user.getBankingType().isBlank()) {
            user.setBankingType("ALL");
        }

        User saved = userRepository.save(user);
        syncUserOrgAssignment(saved);
        cimsService.logAudit(
                actorId != null ? actorId : saved.getUsername(),
                actorRole != null ? actorRole : "SYSADMIN",
                auditAction,
                "User",
                saved.getId(),
                "All",
                "Old",
                saved.getUsername(),
                auditComments);
        return saved;
    }

    public Optional<OrganizationalUnit> resolveCanonicalDistrict(String ref) {
        if (ref == null || ref.isBlank()) return Optional.empty();
        String r = ref.trim();
        String normR = r.toLowerCase(Locale.ROOT).replace("district", "").replaceAll("[–-]+", " ").replaceAll("\\s+", " ").trim();
        return organizationalUnitRepository.findById(r)
                .filter(u -> "DISTRICT".equalsIgnoreCase(u.getUnitType()))
                .or(() -> organizationalUnitRepository.findByUnitType("DISTRICT").stream()
                        .filter(u -> r.equalsIgnoreCase(u.getCode()) || r.equalsIgnoreCase(u.getName())
                                || normR.equals(u.getName().toLowerCase(Locale.ROOT).replace("district", "").replaceAll("[–-]+", " ").replaceAll("\\s+", " ").trim()))
                        .findFirst());
    }

    public void syncUserOrgAssignment(User saved) {
        if (saved == null || saved.getId() == null) return;
        List<UserOrgAssignment> existing = userOrgAssignmentRepository.findByUserId(saved.getId());
        for (UserOrgAssignment a : existing) {
            if (a.isPrimary()) {
                a.setActive(false);
                userOrgAssignmentRepository.save(a);
            }
        }

        String branchId = null;
        if (!RoleHierarchyService.isDistrictScopedRole(saved.getRole())
                && saved.getBranch() != null
                && !"Head Office".equalsIgnoreCase(saved.getBranch().trim())) {
            branchId = branchRepository.findFirstByNameIgnoreCase(saved.getBranch())
                    .filter(b -> !"DistrictOffice".equalsIgnoreCase(b.getType()))
                    .map(Branch::getId)
                    .orElse(null);
        }

        String unitId = saved.getDistrictId();
        if ((unitId == null || unitId.isBlank()) && saved.getProcessingCenter() != null && !saved.getProcessingCenter().isBlank()) {
            unitId = organizationalUnitRepository.findByProcessingCenterCodeIgnoreCase(saved.getProcessingCenter().trim())
                    .map(OrganizationalUnit::getId)
                    .orElse(null);
        }
        if ((unitId == null || unitId.isBlank())
                && ("Head Office".equalsIgnoreCase(saved.getBranch()) || branchId == null)) {
            unitId = organizationalUnitRepository.findById("org-ho")
                    .or(() -> organizationalUnitRepository.findByCodeIgnoreCase("HO"))
                    .map(OrganizationalUnit::getId)
                    .orElse(null);
        }

        if (unitId != null || branchId != null || saved.getProcessingCenter() != null) {
            UserOrgAssignment primary = new UserOrgAssignment();
            primary.setId("uoa-" + UUID.randomUUID().toString().substring(0, 8));
            primary.setUserId(saved.getId());
            primary.setUnitId(unitId);
            primary.setBranchId(branchId);
            primary.setSegmentId(saved.getSegment());
            primary.setProcessingCenter(saved.getProcessingCenter());
            primary.setBankingType(saved.getBankingType() != null && !saved.getBankingType().isBlank() ? saved.getBankingType() : "ALL");
            primary.setPrimary(true);
            primary.setActive(saved.isActive());
            userOrgAssignmentRepository.save(primary);
        }
    }

    private String notBlank(String preferred, String fallback) {
        return preferred != null && !preferred.isBlank() ? preferred : fallback;
    }
}
