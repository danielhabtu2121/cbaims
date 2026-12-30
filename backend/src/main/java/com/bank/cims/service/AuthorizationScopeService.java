package com.bank.cims.service;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Authoritative authorization scope for CBAIMS.
 *
 * <p>The branch, segment and district of the signed-in user are read from the persisted
 * user record (and the normalized organization assignment tables), never from a client
 * supplied value. Every read API that returns portfolio data must filter through this
 * scope so that a branch user cannot see another branch's customers/collateral, a
 * district manager can only see their district, and a segment officer is limited to
 * their assigned business segments.</p>
 */
@Service
public class AuthorizationScopeService {

    @Autowired private UserRepository userRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private DistrictHierarchyRepository districtHierarchyRepository;
    @Autowired private UserOrgAssignmentRepository userOrgAssignmentRepository;
    @Autowired private OrganizationalUnitRepository organizationalUnitRepository;
    @Autowired private PortfolioAssignmentRepository portfolioAssignmentRepository;
    @Autowired private ObjectMapper objectMapper;

    /** Roles that inherently see the whole bank (subject to their own module permissions). */
    private static final Set<String> BANK_WIDE_ROLES = Set.of("SYSADMIN", "EXEC");
    /**
     * Bank-wide inspection roles. RISK and COMPLIANCE are intentionally not read-only:
     * the Administration > Workflow Approval Hierarchy may route approvals to them.
     * Only audit/inspection-only accounts are denied mutations.
     */
    private static final Set<String> READ_ONLY_BANK_WIDE_ROLES = Set.of("AUDITOR", "AUDIT", "RDONLY", "TEST_RISK_VIEW", "TEST_COMPLIANCE_VIEW");
    /** Roles limited to the operating branch they are posted to. */
    private static final Set<String> BRANCH_SCOPED_ROLES = Set.of(
            "BRMGR", "RM", "RO", "BRO", "CRO", "SRM", "BRM", "CRM", "COLLDOCOFF", "MGRCOLLDOC"
    );
    /** Roles limited to a district and all branches inside it. */
    private static final Set<String> DISTRICT_SCOPED_ROLES = Set.of("DISTDIR", "SRMGMT");

    public static class Scope {
        private String userId;
        private String username;
        private String role;
        private String branch;
        private String segment;
        private String district;
        private String bankingType;
        private String processingCenter;
        private boolean processingCenterScoped;
        private boolean bankWide;
        private boolean readOnly;
        private boolean restricted;
        private boolean districtScoped;
        private final Set<String> allowedSegments = new LinkedHashSet<>();
        private final Set<String> allowedBranches = new LinkedHashSet<>();
        private final Set<String> allowedDistricts = new LinkedHashSet<>();
        private final Set<String> allowedEntityIds = new LinkedHashSet<>();
        private final Set<String> knownBankBranches = new LinkedHashSet<>();

        public String getUserId() { return userId; }
        public String getUsername() { return username; }
        public String getRole() { return role; }
        public String getBranch() { return branch; }
        public String getSegment() { return segment; }
        public String getDistrict() { return district; }
        public String getBankingType() { return bankingType; }
        public String getProcessingCenter() { return processingCenter; }
        public boolean isProcessingCenterScoped() { return processingCenterScoped; }
        public boolean isBankWide() { return bankWide; }
        public boolean isReadOnly() { return readOnly; }
        public boolean isRestricted() { return restricted; }
        public boolean isDistrictScoped() { return districtScoped; }
        public Set<String> getAllowedSegments() { return allowedSegments; }
        public Set<String> getAllowedBranches() { return allowedBranches; }
        public Set<String> getAllowedDistricts() { return allowedDistricts; }
        public Set<String> getAllowedEntityIds() { return allowedEntityIds; }

        public boolean segmentAllowed(String value) {
            if (!restricted || allowedSegments.isEmpty() || isBlank(value)) return true;
            String v = norm(value);
            if (allowedSegments.contains(v)) return true;
            String vGroup = ValidationService.canonicalBusinessSegmentGroup(value);
            if (!vGroup.isEmpty() && !"IFB".equals(vGroup)) {
                for (String allowed : allowedSegments) {
                    if (vGroup.equals(ValidationService.canonicalBusinessSegmentGroup(allowed))) {
                        return true;
                    }
                }
            }
            return false;
        }

        public boolean branchAllowed(String... values) {
            if (!restricted || allowedBranches.isEmpty()) return true;
            for (String value : values) {
                if (isBlank(value)) continue;
                String v = norm(value);
                if (allowedBranches.contains(v)) return true;
                String vShort = normBranchShort(value);
                for (String allowed : allowedBranches) {
                    if (v.equals(allowed) || (!vShort.isEmpty() && vShort.equals(normBranchShort(allowed)))) {
                        return true;
                    }
                }
            }
            return false;
        }

        private static String normBranchShort(String value) {
            if (value == null) return "";
            return value.trim().toLowerCase(Locale.ROOT)
                    .replaceAll("\\s+", " ")
                    .replaceAll("\\s+branch$", "")
                    .trim();
        }

        public boolean districtAllowed(String value) {
            if (!restricted || allowedDistricts.isEmpty()) return true;
            if (isBlank(value)) return false;
            String v = norm(value);
            if (allowedDistricts.contains(v)) return true;
            String vToken = normDistrictToken(value);
            for (String allowed : allowedDistricts) {
                if (v.equals(allowed)) return true;
                String aToken = normDistrictToken(allowed);
                if (!vToken.isEmpty() && vToken.equals(aToken)) return true;
            }
            return false;
        }

        private static String normDistrictToken(String value) {
            if (value == null) return "";
            return value.trim().toLowerCase(Locale.ROOT)
                    .replaceAll("\\bdistrict\\b", "")
                    .replaceAll("\\s+", " ")
                    .trim();
        }

        public boolean bankingTypeAllowed(String entityBankingType, String cifOrCustomerId) {
            if (bankingType == null || bankingType.isBlank()) return true;
            String effective = (entityBankingType != null && !entityBankingType.isBlank())
                    ? entityBankingType.trim()
                    : com.bank.cims.service.cbs.CbsMapper.resolveBankingTypeFromCif(cifOrCustomerId);
            return bankingType.equalsIgnoreCase(effective);
        }

        public boolean allowsCustomer(Customer c) {
            if (c == null) return true;
            if (!bankingTypeAllowed(c.getBankingType(), c.getCif())) return false;
            if (bankWide) return true;
            // Customers do not carry processing_center; visibility must be derived from loans in that processingCenter.
            if (processingCenterScoped) return false;
            if (!segmentAllowed(c.getSegment())) return false;
            if (!allowedBranches.isEmpty() && !branchAllowed(c.getBranch())) return false;
            if (!allowedDistricts.isEmpty() && !districtAllowed(c.getDistrict())) return false;
            return true;
        }

        public boolean processingCenterAllowed(String value) {
            if (!processingCenterScoped || isBlank(processingCenter)) return true;
            if (isBlank(value)) return false;
            return canonicalProcessingCenter(processingCenter).equals(canonicalProcessingCenter(value));
        }

        public static String canonicalProcessingCenter(String value) {
            if (value == null || value.isBlank()) return "";
            String v = value.trim().toUpperCase(Locale.ROOT);
            return switch (v) {
                case "01", "DMTS", "DOMESTIC TRADE & SERVICES", "DOMESTIC TRADE & SERVICES SECTOR" -> "DMTS";
                case "02", "MFG_AGR", "MFG AND AGR", "MANUFACTURING & AGRICULTURE", "MANUFACTURING & AGRICULTURE SECTOR" -> "MFG_AGR";
                case "03", "INTL_TRADE", "INTERNATIONAL TRADE", "IMPORT & EXPORT", "IMPORT & EXPORT SECTOR" -> "INTL_TRADE";
                case "17", "INSTITUTIONAL", "INSTITUTIONAL BANKING", "INSTITUTIONAL BANKING SECTOR" -> "INSTITUTIONAL";
                case "18", "CORPORATE_CENTER", "CORPORATE CENTER" -> "CORPORATE_CENTER";
                case "IFB_CORPORATE", "IFB CORPORATE", "IFB CORPORATE BANKING" -> "IFB_CORPORATE";
                default -> v;
            };
        }

        public static String processingCenterDisplayName(String value) {
            return switch (canonicalProcessingCenter(value)) {
                case "DMTS" -> "Domestic Trade & Services Sector";
                case "MFG_AGR" -> "Manufacturing & Agriculture Sector";
                case "INTL_TRADE" -> "Import & Export Sector";
                case "INSTITUTIONAL" -> "Institutional Banking Sector";
                case "CORPORATE_CENTER" -> "Corporate Center";
                case "IFB_CORPORATE" -> "IFB Corporate Banking";
                default -> value == null ? "" : value.trim();
            };
        }

        public boolean allowsCollateral(Collateral c, Set<String> visibleCustomerIds) {
            if (c == null) return true;
            if (!bankingTypeAllowed(c.getBankingType(), c.getCustomerId())) return false;
            if (bankWide) return true;
            if (processingCenterScoped) {
                if (processingCenterAllowed(c.getProcessingCenter())) return true;
                if (c.getCustomerId() != null && visibleCustomerIds != null && visibleCustomerIds.contains(c.getCustomerId())) {
                    return true;
                }
                return false;
            }
            if (districtScoped) {
                boolean hasBranch = !isBlank(c.getBranch());
                boolean branchInDistrict = hasBranch && !allowedBranches.isEmpty() && branchAllowed(c.getBranch());
                if (hasBranch && !branchInDistrict && knownBankBranches.contains(norm(c.getBranch()))) {
                    return false;
                }
                boolean explicitDistrictMatch = !isBlank(c.getDistrict()) && districtAllowed(c.getDistrict());
                if (!branchInDistrict && !explicitDistrictMatch) return false;
            } else if (!allowedBranches.isEmpty()) {
                if (isBlank(c.getBranch()) || !branchAllowed(c.getBranch())) return false;
            } else if (!allowedDistricts.isEmpty()) {
                if (isBlank(c.getDistrict()) || !districtAllowed(c.getDistrict())) return false;
            }
            if (!segmentAllowed(c.getOwningSegment())) {
                if (c.getCustomerId() != null && visibleCustomerIds != null && visibleCustomerIds.contains(c.getCustomerId())) {
                    return true;
                }
                return false;
            }
            return true;
        }

        public boolean allowsFacility(LoanAccount f, Set<String> visibleCustomerIds) {
            if (f == null) return true;
            if (!bankingTypeAllowed(f.getBankingType(), f.getCustomerId())) return false;
            if (bankWide) return true;
            if (processingCenterScoped) {
                return processingCenterAllowed(f.getProcessingCenter());
            }
            if (districtScoped) {
                boolean branchInDistrict = !isBlank(f.getBranch()) && !allowedBranches.isEmpty() && branchAllowed(f.getBranch());
                boolean explicitDistrictMatch = !isBlank(f.getDistrict()) && districtAllowed(f.getDistrict());
                if (!branchInDistrict && !explicitDistrictMatch) return false;
            } else if (!allowedBranches.isEmpty()) {
                if (isBlank(f.getBranch()) || !branchAllowed(f.getBranch())) return false;
            } else if (!allowedDistricts.isEmpty()) {
                if (isBlank(f.getDistrict()) || !districtAllowed(f.getDistrict())) return false;
            }
            if (!segmentAllowed(f.getSegment())) {
                if (f.getCustomerId() != null && visibleCustomerIds != null && visibleCustomerIds.contains(f.getCustomerId())) {
                    return true;
                }
                return false;
            }
            return true;
        }

        public boolean allowsException(CimsException e, Set<String> visibleCustomerIds, Set<String> visibleCollateralIds) {
            if (e == null || bankWide) return true;
            if (e.getCustomerId() != null && visibleCustomerIds != null && visibleCustomerIds.contains(e.getCustomerId())) return true;
            if (e.getCollateralId() != null && visibleCollateralIds != null && visibleCollateralIds.contains(e.getCollateralId())) return true;
            if (e.getEntityId() != null && ((visibleCustomerIds != null && visibleCustomerIds.contains(e.getEntityId()))
                    || (visibleCollateralIds != null && visibleCollateralIds.contains(e.getEntityId())))) return true;
            if (processingCenterScoped) return false;
            if (!segmentAllowed(e.getBusinessSegment())) return false;
            if (!allowedBranches.isEmpty()) {
                if (isBlank(e.getBranch()) || !branchAllowed(e.getBranch())) return false;
            }
            if (!allowedDistricts.isEmpty()) {
                boolean districtOk = !isBlank(e.getDistrict()) && districtAllowed(e.getDistrict());
                boolean branchOk = !isBlank(e.getBranch()) && !allowedBranches.isEmpty() && branchAllowed(e.getBranch());
                if (!districtOk && !branchOk) return false;
            }
            return !isBlank(e.getBranch()) || !isBlank(e.getDistrict()) || !isBlank(e.getBusinessSegment());
        }
    }

    public Scope currentScope() {
        return resolve(currentUser());
    }

    public User currentUser() {
        try {
            var attrs = RequestContextHolder.getRequestAttributes();
            if (attrs instanceof ServletRequestAttributes servletAttrs) {
                HttpServletRequest request = servletAttrs.getRequest();
                Object bound = request.getAttribute("authenticatedUser");
                if (bound instanceof User u) return u;
            }
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated() && auth.getName() != null
                    && !"anonymousUser".equalsIgnoreCase(auth.getName())) {
                String principal = auth.getName();
                return userRepository.findByUsernameIgnoreCase(principal)
                        .or(() -> userRepository.findById(principal))
                        .orElse(null);
            }
        } catch (Exception ignored) { }
        return null;
    }

    public Scope resolve(String userReference) {
        if (isBlank(userReference)) return unrestricted(null);
        String ref = userReference.trim();
        User user = userRepository.findById(ref)
                .or(() -> userRepository.findByUsernameIgnoreCase(ref))
                .or(() -> userRepository.findByUsername(ref))
                .orElse(null);
        return resolve(user);
    }

    private static String pickPrimaryScopeRole(List<String> parsedRoles, String rawRole) {
        if (parsedRoles == null || parsedRoles.isEmpty()) {
            return RoleHierarchyService.canonicalRole(rawRole);
        }
        for (String r : List.of("SYSADMIN", "EXEC", "HODEPT", "DISTDIR", "SRMGMT", "BRMGR", "MGRCOLLDOC", "RM", "COLLDOCOFF", "RO", "RISK", "COMPLIANCE", "AUDITOR", "AUDIT", "RDONLY")) {
            if (parsedRoles.contains(r)) return r;
        }
        return parsedRoles.get(0);
    }

    public Scope resolve(User user) {
        if (user == null) return unrestricted(null);

        String rawRole = user.getRole() == null ? "" : user.getRole().trim().toUpperCase(Locale.ROOT);
        List<String> parsedRoles = RoleHierarchyService.parseRoles(rawRole);
        String role = pickPrimaryScopeRole(parsedRoles, rawRole);
        Scope scope = new Scope();
        scope.userId = user.getId();
        scope.username = user.getUsername();
        scope.role = !parsedRoles.isEmpty() ? String.join(",", parsedRoles) : role;
        scope.branch = user.getBranch();
        scope.segment = user.getSegment();
        scope.district = user.getDistrictId() != null && !user.getDistrictId().isBlank() ? user.getDistrictId() : user.getDistrict();
        List<UserOrgAssignment> assignments = safeAssignments(user);
        if (!isBlank(user.getProcessingCenter())) {
            scope.processingCenter = Scope.canonicalProcessingCenter(user.getProcessingCenter());
        } else {
            for (UserOrgAssignment a : assignments) {
                if (!isBlank(a.getProcessingCenter())) {
                    scope.processingCenter = Scope.canonicalProcessingCenter(a.getProcessingCenter());
                    if (a.isPrimary()) break;
                }
            }
        }
        String userBt = user.getBankingType() != null ? user.getBankingType().trim().toUpperCase(Locale.ROOT) : "ALL";
        if (!"CONVENTIONAL".equals(userBt) && !"IFB".equals(userBt)) {
            for (UserOrgAssignment a : assignments) {
                String aBt = a.getBankingType() != null ? a.getBankingType().trim().toUpperCase(Locale.ROOT) : "ALL";
                if ("CONVENTIONAL".equals(aBt) || "IFB".equals(aBt)) {
                    userBt = aBt;
                    if (a.isPrimary()) break;
                }
            }
        }
        if ("CONVENTIONAL".equals(userBt) || "IFB".equals(userBt)) {
            scope.bankingType = userBt;
        } else {
            boolean segIsIfb = (user.getSegment() != null && (user.getSegment().equalsIgnoreCase("IFB")
                    || user.getSegment().toUpperCase(Locale.ROOT).contains("INTEREST-FREE")
                    || user.getSegment().toUpperCase(Locale.ROOT).contains("INTEREST FREE")));
            if (segIsIfb) {
                scope.bankingType = "IFB";
            } else if (!isBlank(user.getBranch())) {
                resolveBranch(user.getBranch()).ifPresent(b -> {
                    if ("IFB_DEDICATED".equalsIgnoreCase(b.getBankingMode())) {
                        scope.bankingType = "IFB";
                    }
                });
                if (scope.bankingType == null && user.getBranch().toUpperCase(Locale.ROOT).contains("IFB")) {
                    scope.bankingType = "IFB";
                }
            }
        }
        scope.readOnly = !parsedRoles.isEmpty() && parsedRoles.stream().allMatch(r ->
                READ_ONLY_BANK_WIDE_ROLES.contains(r) || r.contains("AUDIT") || r.contains("RDONLY")
                || r.contains("TEST_RISK_VIEW") || r.contains("TEST_COMPLIANCE_VIEW"));

        boolean hasExplicitDistrict = (!isBlank(user.getDistrictId()) && !isHeadOffice(user.getDistrictId()))
                || (!isBlank(user.getDistrict()) && !isHeadOffice(user.getDistrict()) && !"ALL".equalsIgnoreCase(user.getDistrict().trim()) && !"ALL DISTRICTS".equalsIgnoreCase(user.getDistrict().trim()));
        boolean isExplicitGovRoleOnly = !parsedRoles.isEmpty() && parsedRoles.stream().allMatch(r ->
                READ_ONLY_BANK_WIDE_ROLES.contains(r) || r.contains("AUDIT") || r.contains("RISK") || r.contains("COMPLIANCE"));
        boolean isBankWideRole = parsedRoles.stream().anyMatch(BANK_WIDE_ROLES::contains)
                || READ_ONLY_BANK_WIDE_ROLES.contains(rawRole)
                || (isExplicitGovRoleOnly && !hasExplicitDistrict);
        // Head-office users without an operating branch are not branch restricted.
        boolean hasOperatingBranch = !isBlank(user.getBranch()) && !isHeadOffice(user.getBranch());
        boolean headOffice = !hasOperatingBranch && (isHeadOffice(user.getBranch()) || isHeadOffice(user.getSegment()));

        if (isBankWideRole) {
            scope.bankWide = true;
            scope.restricted = false;
            addSegments(scope, parseSegments(user.getSegmentIds()));
            if (scope.allowedSegments.isEmpty() && !isBlank(user.getSegment())) {
                scope.allowedSegments.add(norm(user.getSegment()));
            }
            return scope;
        }

        // Head Office Corporate Sectors (01/02/03/17), Corporate Center (18), and IFB Corporate:
        // Scoped by processingCenter instead of geographic branch/district (zero impact when unset).
        if (!isBlank(scope.processingCenter)) {
            scope.processingCenterScoped = true;
            scope.districtScoped = false;
            scope.restricted = true;
            scope.allowedSegments.add(norm("Corporate Banking"));
            if ("IFB_CORPORATE".equals(scope.processingCenter)) {
                scope.bankingType = "IFB";
            }
            return scope;
        }

        boolean isDistrictScoped = parsedRoles.stream().anyMatch(DISTRICT_SCOPED_ROLES::contains)
                || (isExplicitGovRoleOnly && hasExplicitDistrict);

        // Branch scope: explicit organization assignments first, then the legacy branch field.
        Set<String> branchRefs = new LinkedHashSet<>();
        for (UserOrgAssignment a : assignments) {
            if (!isBlank(a.getBranchId())) branchRefs.add(a.getBranchId());
        }
        if (!isBlank(user.getBranch())) branchRefs.add(user.getBranch());

        Set<Branch> resolvedBranches = new LinkedHashSet<>();
        for (String ref : branchRefs) {
            resolveBranch(ref).ifPresent(resolvedBranches::add);
        }

        boolean branchScoped = !headOffice && !resolvedBranches.isEmpty() && !isDistrictScoped;
        if (branchScoped) {
            for (Branch b : resolvedBranches) addBranch(scope, b);
        } else if (!headOffice && !isBlank(user.getBranch()) && !isDistrictScoped) {
            scope.allowedBranches.add(norm(user.getBranch()));
        }

        // Only Head Office segment users (non-branch, non-district) are locked by segment.
        boolean isBranchOrDistrictScoped = branchScoped || isDistrictScoped;
        Set<String> segments = new LinkedHashSet<>();
        if (!isBranchOrDistrictScoped) {
            if (user.getSegmentIds() != null && !user.getSegmentIds().isBlank()) {
                segments.addAll(parseSegments(user.getSegmentIds()));
            }
            for (UserOrgAssignment a : assignments) {
                if (!isBlank(a.getSegmentId())) segments.add(a.getSegmentId());
            }
            if (segments.isEmpty() && !isBlank(user.getSegment()) && !isHeadOffice(user.getSegment())) {
                segments.add(user.getSegment());
            }
        }
        addSegments(scope, segments);

        if (isDistrictScoped) {
            scope.districtScoped = true;
            Set<String> districtRefs = new LinkedHashSet<>();
            if (!isBlank(user.getDistrictId())) districtRefs.add(user.getDistrictId());
            if (!isBlank(user.getDistrict())) districtRefs.add(user.getDistrict());
            if (!isBlank(user.getBranch()) && !isHeadOffice(user.getBranch())) districtRefs.add(user.getBranch());
            for (UserOrgAssignment a : assignments) {
                if (!isBlank(a.getUnitId())) {
                    organizationalUnitRepository.findById(a.getUnitId())
                            .filter(u -> "DISTRICT".equalsIgnoreCase(u.getUnitType()))
                            .ifPresent(u -> districtRefs.add(u.getId()));
                }
            }
            if (districtRefs.isEmpty() && !resolvedBranches.isEmpty()) {
                for (Branch b : resolvedBranches) {
                    if (!isBlank(b.getCanonicalDistrictId())) districtRefs.add(b.getCanonicalDistrictId());
                    else if (!isBlank(b.getParentDistrictId())) districtRefs.add(b.getParentDistrictId());
                }
            }
            Set<String> districtRefsNormalized = districtRefs.stream()
                    .map(AuthorizationScopeService::norm)
                    .filter(s -> !isBlank(s) && !isHeadOfficeRef(s))
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            Set<OrganizationalUnit> districts = new LinkedHashSet<>();
            for (String ref : districtRefs) {
                if (isHeadOfficeRef(norm(ref))) continue;
                resolveDistrict(ref).ifPresent(districts::add);
                scope.allowedDistricts.add(norm(ref));
            }
            List<Branch> allBranches = branchRepository.findAll();
            for (Branch b : allBranches) {
                if (!"DistrictOffice".equalsIgnoreCase(b.getType())) {
                    if (!isBlank(b.getId())) scope.knownBankBranches.add(norm(b.getId()));
                    if (!isBlank(b.getCode())) scope.knownBankBranches.add(norm(b.getCode()));
                    if (!isBlank(b.getName())) scope.knownBankBranches.add(norm(b.getName()));
                    if (!isBlank(b.getCbsBranchCode())) scope.knownBankBranches.add(norm(b.getCbsBranchCode()));
                }
            }
            for (OrganizationalUnit d : districts) {
                if (!"HEAD_OFFICE".equalsIgnoreCase(d.getUnitType())) {
                    scope.allowedDistricts.add(norm(d.getName()));
                    scope.allowedDistricts.add(norm(d.getCode()));
                    scope.allowedDistricts.add(norm(d.getId()));
                }
            }
            scope.allowedDistricts.removeIf(AuthorizationScopeService::isHeadOfficeRef);
            for (Branch b : allBranches) {
                String normId = norm(b.getId());
                String normName = norm(b.getName());
                String normCode = norm(b.getCode());
                String normCanon = norm(b.getCanonicalDistrictId());
                String normParent = norm(b.getParentDistrictId());
                boolean matchedCanon = !isBlank(normCanon) && !isHeadOfficeRef(normCanon) && scope.allowedDistricts.contains(normCanon);
                boolean matchedParent = !isBlank(normParent) && !isHeadOfficeRef(normParent) && scope.allowedDistricts.contains(normParent);
                boolean matchedDistOffice = "DistrictOffice".equalsIgnoreCase(b.getType()) && (
                        scope.allowedDistricts.contains(normId)
                        || scope.allowedDistricts.contains(normName)
                        || scope.allowedDistricts.contains(normCode));
                if (matchedCanon || matchedParent || matchedDistOffice) {
                    if (!isBlank(normCanon) && !isHeadOfficeRef(normCanon)) {
                        scope.allowedDistricts.add(normCanon);
                    }
                    // Never escalate upward from a child branch / deactivated DistrictOffice to its parent_district_id (e.g. 'org-ho').
                    if ("DistrictOffice".equalsIgnoreCase(b.getType())) {
                        if (!isBlank(normId)) scope.allowedDistricts.add(normId);
                        if (!isBlank(normName)) scope.allowedDistricts.add(normName);
                        if (!isBlank(normCode)) scope.allowedDistricts.add(normCode);
                    }
                }
            }
            for (Branch b : allBranches) {
                String normCanon = norm(b.getCanonicalDistrictId());
                String normParent = norm(b.getParentDistrictId());
                boolean matchesDistrict = (!isBlank(normCanon) && scope.allowedDistricts.contains(normCanon))
                        || (!isBlank(normParent) && !isHeadOfficeRef(normParent) && scope.allowedDistricts.contains(normParent))
                        || scope.allowedDistricts.contains(norm(b.getId()))
                        || scope.allowedDistricts.contains(norm(b.getName()))
                        || scope.allowedDistricts.contains(norm(b.getCode()));
                if (matchesDistrict) {
                    addBranch(scope, b);
                }
            }
            for (DistrictHierarchy dh : districtHierarchyRepository.findAll()) {
                if (!isBlank(dh.getDistrictName()) && scope.allowedDistricts.contains(norm(dh.getDistrictName()))) {
                    if (!isBlank(dh.getBranchName())) {
                        scope.allowedBranches.add(norm(dh.getBranchName()));
                        resolveBranch(dh.getBranchName()).ifPresent(b -> addBranch(scope, b));
                    }
                }
            }
            for (String ref : districtRefs) {
                if (!isBlank(ref)) scope.allowedDistricts.add(norm(ref));
            }
            if (scope.allowedBranches.isEmpty()) {
                for (Branch b : resolvedBranches) addBranch(scope, b);
            }
            if (scope.allowedDistricts.isEmpty()) {
                scope.allowedDistricts.add("__NONE__");
            }
            if (scope.allowedBranches.isEmpty()) {
                scope.allowedBranches.add("__NONE__");
            }
        }

        // Portfolio assignments can extend (never reduce) a user's visible portfolio.
        for (PortfolioAssignment pa : safePortfolioAssignments(user)) {
            if (!"ASSIGNED".equalsIgnoreCase(pa.getStatus())) continue;
            if (pa.getEntityId() != null) scope.allowedEntityIds.add(pa.getEntityId());
            if (!isBlank(pa.getBranchId())) resolveBranch(pa.getBranchId()).ifPresent(b -> addBranch(scope, b));
        }

        scope.restricted = !scope.allowedBranches.isEmpty() || !scope.allowedSegments.isEmpty()
                || !scope.allowedDistricts.isEmpty();

        if (!scope.restricted) {
            // Unknown/unspecified assignment: fail closed to the user's own declared branch/segment.
            if (!isBlank(user.getBranch())) {
                scope.allowedBranches.add(norm(user.getBranch()));
                scope.restricted = true;
            }
        }
        return scope;
    }

    public Scope unrestricted(String userReference) {
        Scope scope = new Scope();
        scope.userId = userReference;
        scope.bankWide = true;
        scope.restricted = false;
        return scope;
    }

    public Set<String> visibleFinancialSegments(Scope scope) {
        if (scope == null || scope.isBankWide() || scope.getAllowedSegments().isEmpty()) return null;
        return scope.getAllowedSegments();
    }

    private void addSegments(Scope scope, Collection<String> values) {
        if (values == null) return;
        boolean sawIfb = false;
        for (String v : values) {
            if (!isBlank(v) && !isHeadOffice(v)) {
                String upper = v.trim().toUpperCase(Locale.ROOT);
                if ("IFB".equals(upper) || upper.contains("INTEREST-FREE") || upper.contains("INTEREST FREE")) {
                    sawIfb = true;
                    continue;
                }
                scope.allowedSegments.add(norm(v));
            }
        }
        if (sawIfb && scope.allowedSegments.isEmpty() && scope.bankingType == null) {
            scope.bankingType = "IFB";
        }
    }

    private void addBranch(Scope scope, Branch b) {
        if (b == null) return;
        if (!isBlank(b.getId())) scope.allowedBranches.add(norm(b.getId()));
        if (!isBlank(b.getCode())) scope.allowedBranches.add(norm(b.getCode()));
        if (!isBlank(b.getName())) scope.allowedBranches.add(norm(b.getName()));
        if (!isBlank(b.getCbsBranchCode())) scope.allowedBranches.add(norm(b.getCbsBranchCode()));
        String normCanon = norm(b.getCanonicalDistrictId());
        if (!isBlank(normCanon) && !isHeadOfficeRef(normCanon) && !scope.districtScoped) {
            scope.allowedDistricts.add(normCanon);
        }
    }

    private static boolean isHeadOfficeRef(String normVal) {
        if (normVal == null || normVal.isBlank()) return false;
        return "org-ho".equals(normVal)
                || "head office".equals(normVal)
                || "headoffice".equals(normVal)
                || "head_office".equals(normVal)
                || "ho".equals(normVal)
                || "000".equals(normVal);
    }

    private Optional<Branch> resolveBranch(String reference) {
        if (isBlank(reference)) return Optional.empty();
        String ref = reference.trim();
        return branchRepository.findById(ref)
                .filter(b -> !"DistrictOffice".equalsIgnoreCase(b.getType()))
                .or(() -> branchRepository.findFirstByCodeIgnoreCase(ref).filter(b -> !"DistrictOffice".equalsIgnoreCase(b.getType())))
                .or(() -> branchRepository.findFirstByNameIgnoreCase(ref).filter(b -> !"DistrictOffice".equalsIgnoreCase(b.getType())))
                .or(() -> branchRepository.findAll().stream()
                        .filter(b -> !"DistrictOffice".equalsIgnoreCase(b.getType()))
                        .filter(b -> ref.equalsIgnoreCase(b.getCbsBranchCode())
                                || ref.equalsIgnoreCase(b.getCode())
                                || ref.equalsIgnoreCase(b.getName()))
                        .findFirst());
    }

    private Optional<OrganizationalUnit> resolveDistrict(String reference) {
        if (isBlank(reference)) return Optional.empty();
        String ref = reference.trim();
        String refNorm = normDistrict(ref);
        if (isHeadOfficeRef(norm(ref))) return Optional.empty();
        return organizationalUnitRepository.findById(ref)
                .filter(u -> !"HEAD_OFFICE".equalsIgnoreCase(u.getUnitType()))
                .or(() -> organizationalUnitRepository.findByCodeIgnoreCase(ref)
                        .filter(u -> !"HEAD_OFFICE".equalsIgnoreCase(u.getUnitType())))
                .or(() -> organizationalUnitRepository.findAll().stream()
                        .filter(u -> "DISTRICT".equalsIgnoreCase(u.getUnitType()))
                        .filter(u -> ref.equalsIgnoreCase(u.getName())
                                || ref.equalsIgnoreCase(u.getCode())
                                || (!refNorm.isEmpty() && normDistrict(u.getName()).equals(refNorm)))
                        .findFirst());
    }

    private static String normDistrict(String value) {
        if (value == null) return "";
        return value.toLowerCase(Locale.ROOT)
                .replace("district", "")
                .replaceAll("[–-]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private List<UserOrgAssignment> safeAssignments(User user) {
        try {
            List<UserOrgAssignment> byId = userOrgAssignmentRepository.findByUserIdAndActiveTrue(user.getId());
            if (!byId.isEmpty()) return byId;
            return userOrgAssignmentRepository.findByUserIdAndActiveTrue(user.getUsername());
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<PortfolioAssignment> safePortfolioAssignments(User user) {
        try {
            List<PortfolioAssignment> result = new ArrayList<>();
            if (user.getId() != null) {
                result.addAll(portfolioAssignmentRepository.findByMakerUserId(user.getId()));
                result.addAll(portfolioAssignmentRepository.findByCheckerUserId(user.getId()));
            }
            if (user.getUsername() != null) {
                result.addAll(portfolioAssignmentRepository.findByMakerUserId(user.getUsername()));
                result.addAll(portfolioAssignmentRepository.findByCheckerUserId(user.getUsername()));
            }
            return result.stream().filter(Objects::nonNull).distinct().collect(Collectors.toList());
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<String> parseSegments(String raw) {
        if (isBlank(raw)) return List.of();
        try {
            return objectMapper.readValue(raw, new TypeReference<List<String>>() {});
        } catch (Exception ignored) {
            return Arrays.stream(raw.replace("[", "").replace("]", "").split(","))
                    .map(String::trim)
                    .map(s -> s.replace("\"", ""))
                    .filter(s -> !s.isBlank())
                    .collect(Collectors.toList());
        }
    }

    /**
     * Checks whether a collateral's own branch is permitted for an insurance policy registration
     * action by the given actor. Bank-wide or non-branch-restricted actors are unrestricted;
     * branch/district-restricted actors must match collateral.getBranch() against allowedBranches.
     */
    public boolean isCollateralInUserBranch(User actor, Collateral collateral) {
        if (actor == null || collateral == null) return true;
        Scope scope = resolve(actor);
        if (scope.isBankWide() || !scope.isRestricted()) {
            return true;
        }
        if (scope.isProcessingCenterScoped()) {
            return isBlank(collateral.getProcessingCenter()) || scope.processingCenterAllowed(collateral.getProcessingCenter());
        }
        if (scope.getAllowedBranches().isEmpty()) {
            return true;
        }
        String colBranch = collateral.getBranch();
        if (isBlank(colBranch)) {
            return true;
        }
        return scope.branchAllowed(colBranch);
    }

    /**
     * Enforces strict collateral branch scoping for insurance policy registration.
     */
    public void assertCollateralBranchForInsurance(User actor, Collateral collateral) {
        if (actor == null || collateral == null) return;
        Scope scope = resolve(actor);
        if (scope.isBankWide() || !scope.isRestricted()) {
            return;
        }
        if (scope.isProcessingCenterScoped()) {
            if (!isBlank(collateral.getProcessingCenter()) && !scope.processingCenterAllowed(collateral.getProcessingCenter())) {
                String colRef = collateral.getCode() != null && !collateral.getCode().isBlank()
                        ? collateral.getCode()
                        : collateral.getId();
                throw new IllegalArgumentException(String.format(
                        "Authorization Error: Collateral %s belongs to %s, which is outside your assigned unit (%s). Select an eligible collateral belonging to your sector/center.",
                        colRef,
                        Scope.processingCenterDisplayName(collateral.getProcessingCenter()),
                        Scope.processingCenterDisplayName(scope.getProcessingCenter())));
            }
            return;
        }
        if (scope.getAllowedBranches().isEmpty()) {
            return;
        }
        String colBranch = collateral.getBranch();
        if (isBlank(colBranch)) {
            return;
        }
        if (!scope.branchAllowed(colBranch)) {
            String userBranchLabel = !isBlank(scope.getBranch())
                    ? scope.getBranch()
                    : String.join(", ", scope.getAllowedBranches());
            String colRef = collateral.getCode() != null && !collateral.getCode().isBlank()
                    ? collateral.getCode()
                    : collateral.getId();
            throw new IllegalArgumentException(String.format(
                    "Branch Authorization Error: Collateral %s belongs to branch '%s', which is outside your assigned branch (%s). Select an eligible collateral belonging to your branch.",
                    colRef, colBranch, userBranchLabel));
        }
    }

    private static boolean isHeadOffice(String value) {
        if (isBlank(value)) return false;
        String v = value.trim().toLowerCase(Locale.ROOT);
        return v.equals("head office") || v.equals("ho") || v.equals("head office / ho")
                || v.contains("head office") || v.equals("hq") || v.startsWith("hq-");
    }

    private static String norm(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
