package com.bank.cims.service;

import com.bank.cims.dto.*;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Authoritative Dashboard V2 Engine for Collateral Insurance Management System (CIMS).
 * Enforces strict authorization scopes, eliminates hardcoded business defaults,
 * grounds calculations in EffectiveInsuranceService, prevents duplicate recursive loads,
 * and provides deterministic operational intelligence.
 */
@Service
public class DashboardService {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private LoanAccountRepository loanAccountRepository;

    @Autowired
    private CollateralRepository collateralRepository;

    @Autowired
    private LoanCollateralLinkRepository loanCollateralLinkRepository;

    @Autowired
    private InsurancePolicyRepository insurancePolicyRepository;

    @Autowired
    private OwnershipDocumentRepository ownershipDocumentRepository;

    @Autowired
    private CimsExceptionRepository cimsExceptionRepository;

    @Autowired
    private WorkflowTaskRepository workflowTaskRepository;

    @Autowired
    private BusinessSegmentRepository businessSegmentRepository;

    @Autowired
    private BranchRepository branchRepository;

    @Autowired
    private MandatoryDocumentRuleRepository mandatoryDocumentRuleRepository;

    @Autowired
    private DistrictHierarchyRepository districtHierarchyRepository;

    @Autowired(required = false)
    private OrganizationalUnitRepository organizationalUnitRepository;

    @Autowired(required = false)
    private UserOrgAssignmentRepository userOrgAssignmentRepository;

    @Autowired
    private PolicyEndorsementRepository policyEndorsementRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private ConfigurationService configurationService;

    @Autowired
    private ValidationService validationService;

    @Autowired
    private EffectiveInsuranceService effectiveInsuranceService;

    @Autowired(required = false)
    private PolicyCollateralLinkRepository policyCollateralLinkRepository;

    @Autowired
    private DashboardSnapshotRepository dashboardSnapshotRepository;

    @Autowired
    private CbsSyncLogRepository cbsSyncLogRepository;

    @Autowired
    @org.springframework.context.annotation.Lazy
    private CimsService cimsService;

    @Autowired
    private AuthorizationScopeService authorizationScopeService;

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DashboardService.class);
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter DISPLAY_DT_FMT = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm");
    private static final long DASHBOARD_CACHE_TTL_MS = 900_000L; // 15 min TTL with stale-while-revalidate

    @org.springframework.beans.factory.annotation.Value("${cims.dashboard.cache.enabled:true}")
    private boolean dashboardCacheEnabled = true;

    private static final java.util.concurrent.ExecutorService SNAPSHOT_EXECUTOR =
            java.util.concurrent.Executors.newFixedThreadPool(6, new java.util.concurrent.ThreadFactory() {
                private final java.util.concurrent.atomic.AtomicInteger seq = new java.util.concurrent.atomic.AtomicInteger(1);
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "cims-dash-loader-" + seq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                }
            });

    private static class CachedValue<T> {
        final T value;
        final long expiresAt;
        CachedValue(T value, long ttlMs) {
            this.value = value;
            this.expiresAt = System.currentTimeMillis() + ttlMs;
        }
        boolean isValid() { return System.currentTimeMillis() < expiresAt; }
    }

    private static class RawBankSnapshot {
        List<Collateral> collaterals;
        List<Customer> customers;
        List<LoanAccount> facilities;
        List<LoanCollateralLink> links;
        List<InsurancePolicy> policies;
        List<PolicyCollateralLink> policyCollateralLinks;
        List<OwnershipDocument> docs;
        List<CimsException> exceptions;
        List<WorkflowTask> tasks;
        // Pre-built read-only indexes shared across all users and filter combinations
        Map<String, LoanAccount> facilityById;
        Map<String, Customer> customerByCif;
        Map<String, Customer> customerByKeyUpper;
        Map<String, Set<String>> customerSegmentsByKey;
        Set<String> allLoanCustomerKeys;
        Map<String, List<LoanCollateralLink>> linksByColKeyUpper;
        Map<String, InsurancePolicy> policyById;
    }

    private volatile CachedValue<RawBankSnapshot> rawSnapshotCache;
    private final Object rawSnapshotLock = new Object();
    private final java.util.concurrent.atomic.AtomicLong snapshotGeneration = new java.util.concurrent.atomic.AtomicLong(0);
    private final java.util.concurrent.atomic.AtomicBoolean snapshotRefreshInFlight = new java.util.concurrent.atomic.AtomicBoolean(false);

    private final java.util.concurrent.ConcurrentHashMap<String, CachedValue<DashboardSummaryDto>> summaryCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, CachedValue<DashboardChartDataDto>> chartsCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, CachedValue<Map<String, Object>>> hierarchyCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, CachedValue<ScopedDataset>> datasetCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, CachedValue<EnterpriseRiskConcentrationDto>> riskConcentrationCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, CachedValue<List<DashboardPortfolioRowDto>>> portfolioCache = new java.util.concurrent.ConcurrentHashMap<>();

    public void invalidateCache() {
        snapshotGeneration.incrementAndGet();
        rawSnapshotCache = null;
        summaryCache.clear();
        chartsCache.clear();
        hierarchyCache.clear();
        datasetCache.clear();
        riskConcentrationCache.clear();
        portfolioCache.clear();
        orgCacheLoadedAtMs = 0L;
    }

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void warmUpCacheOnStartup() {
        if (!dashboardCacheEnabled) {
            return;
        }
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                getOrLoadRawSnapshot();
            } catch (Exception ignored) {}
        }, SNAPSHOT_EXECUTOR);
    }

    private void triggerAsyncSnapshotRefresh(long expectedGeneration) {
        if (!snapshotRefreshInFlight.compareAndSet(false, true)) {
            return;
        }
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                RawBankSnapshot fresh = fetchRawBankSnapshot();
                synchronized (rawSnapshotLock) {
                    if (snapshotGeneration.get() == expectedGeneration) {
                        rawSnapshotCache = new CachedValue<>(fresh, DASHBOARD_CACHE_TTL_MS);
                        summaryCache.clear();
                        chartsCache.clear();
                        hierarchyCache.clear();
                        datasetCache.clear();
                        riskConcentrationCache.clear();
                        portfolioCache.clear();
                    }
                }
            } catch (Exception e) {
                log.warn("Background dashboard snapshot refresh failed: {}", e.getMessage());
            } finally {
                snapshotRefreshInFlight.set(false);
            }
        }, SNAPSHOT_EXECUTOR);
    }

    private RawBankSnapshot getOrLoadRawSnapshot() {
        if (dashboardCacheEnabled) {
            CachedValue<RawBankSnapshot> snap = rawSnapshotCache;
            if (snap != null) {
                if (!snap.isValid()) {
                    // Stale-while-revalidate: serve cached snapshot immediately so HTTP requests never block & 504 on TTL expiry.
                    triggerAsyncSnapshotRefresh(snapshotGeneration.get());
                }
                return snap.value;
            }
            synchronized (rawSnapshotLock) {
                snap = rawSnapshotCache;
                if (snap != null) {
                    return snap.value;
                }
                RawBankSnapshot raw = fetchRawBankSnapshot();
                rawSnapshotCache = new CachedValue<>(raw, DASHBOARD_CACHE_TTL_MS);
                return raw;
            }
        }
        return fetchRawBankSnapshot();
    }

    private RawBankSnapshot fetchRawBankSnapshot() {
        long startMs = System.currentTimeMillis();
        RawBankSnapshot raw = new RawBankSnapshot();
        boolean insideTx = org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive();
        java.util.function.Supplier<List<OwnershipDocument>> loadDocs = () -> ownershipDocumentRepository.findAllSummaries().stream().map(s -> {
            OwnershipDocument d = new OwnershipDocument();
            d.setId(s.getId());
            d.setEntityType(s.getEntityType());
            d.setEntityId(s.getEntityId());
            d.setCollateralId(s.getCollateralId());
            d.setName(s.getName());
            d.setType(s.getType());
            d.setVerificationStatus(s.getVerificationStatus());
            d.setStatus(s.getStatus());
            d.setExpiryDate(s.getExpiryDate());
            d.setVersion(s.getVersion());
            d.setLatest(s.isLatest());
            return d;
        }).toList();
        if (insideTx) {
            // Stay on the caller's thread so uncommitted transactional writes remain visible (e.g. @Transactional tests).
            raw.collaterals = collateralRepository.findAll();
            raw.customers = customerRepository.findAll();
            raw.facilities = loanAccountRepository.findAll();
            raw.links = loanCollateralLinkRepository.findAll();
            raw.policies = insurancePolicyRepository.findAll();
            raw.policyCollateralLinks = policyCollateralLinkRepository != null
                    ? policyCollateralLinkRepository.findAll() : Collections.emptyList();
            raw.docs = loadDocs.get();
            raw.exceptions = cimsExceptionRepository.findAll();
            raw.tasks = workflowTaskRepository.findAll();
        } else {
            var colFuture = java.util.concurrent.CompletableFuture.supplyAsync(() -> collateralRepository.findAll(), SNAPSHOT_EXECUTOR);
            var custFuture = java.util.concurrent.CompletableFuture.supplyAsync(() -> customerRepository.findAll(), SNAPSHOT_EXECUTOR);
            var facFuture = java.util.concurrent.CompletableFuture.supplyAsync(() -> loanAccountRepository.findAll(), SNAPSHOT_EXECUTOR);
            var linkFuture = java.util.concurrent.CompletableFuture.supplyAsync(() -> loanCollateralLinkRepository.findAll(), SNAPSHOT_EXECUTOR);
            var polFuture = java.util.concurrent.CompletableFuture.supplyAsync(() -> insurancePolicyRepository.findAll(), SNAPSHOT_EXECUTOR);
            var polLinkFuture = java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> policyCollateralLinkRepository != null ? policyCollateralLinkRepository.findAll() : Collections.<PolicyCollateralLink>emptyList(),
                    SNAPSHOT_EXECUTOR);
            var docFuture = java.util.concurrent.CompletableFuture.supplyAsync(loadDocs, SNAPSHOT_EXECUTOR);
            var excFuture = java.util.concurrent.CompletableFuture.supplyAsync(() -> cimsExceptionRepository.findAll(), SNAPSHOT_EXECUTOR);
            var taskFuture = java.util.concurrent.CompletableFuture.supplyAsync(() -> workflowTaskRepository.findAll(), SNAPSHOT_EXECUTOR);

            try {
                raw.collaterals = colFuture.join();
                raw.customers = custFuture.join();
                raw.facilities = facFuture.join();
                raw.links = linkFuture.join();
                raw.policies = polFuture.join();
                raw.policyCollateralLinks = polLinkFuture.join();
                raw.docs = docFuture.join();
                raw.exceptions = excFuture.join();
                raw.tasks = taskFuture.join();
            } catch (java.util.concurrent.CompletionException ce) {
                Throwable cause = ce.getCause();
                if (cause instanceof RuntimeException re) throw re;
                throw ce;
            }
        }

        // Pre-build shared read-only indexes once per snapshot
        Map<String, LoanAccount> facilityById = new HashMap<>(Math.max(16, raw.facilities.size() * 2));
        Map<String, Set<String>> customerSegmentsByKey = new HashMap<>(Math.max(16, raw.customers.size() * 2));
        for (LoanAccount f : raw.facilities) {
            if (f.getId() != null) facilityById.put(f.getId(), f);
            if (f.getLoanReference() != null) facilityById.put(f.getLoanReference(), f);
            if (f.getLineCode() != null) facilityById.put(f.getLineCode(), f);
            if (f.getCustomerId() != null && !f.getCustomerId().isBlank() && f.getSegment() != null && !f.getSegment().isBlank()) {
                customerSegmentsByKey
                        .computeIfAbsent(f.getCustomerId().trim().toUpperCase(Locale.ROOT), k -> new LinkedHashSet<>())
                        .add(f.getSegment().trim());
            }
        }
        Map<String, Customer> customerByCif = new HashMap<>(Math.max(16, raw.customers.size() * 2));
        Map<String, Customer> customerByKeyUpper = new HashMap<>(Math.max(16, raw.customers.size() * 2));
        for (Customer c : raw.customers) {
            if (c.getCif() != null) {
                customerByCif.put(c.getCif(), c);
                customerByKeyUpper.putIfAbsent(c.getCif().trim().toUpperCase(Locale.ROOT), c);
            }
            if (c.getId() != null) {
                customerByCif.put(c.getId(), c);
                customerByKeyUpper.putIfAbsent(c.getId().trim().toUpperCase(Locale.ROOT), c);
            }
            if (c.getId() != null && c.getCif() != null) {
                String idUp = c.getId().trim().toUpperCase(Locale.ROOT);
                String cifUp = c.getCif().trim().toUpperCase(Locale.ROOT);
                Set<String> fromCif = customerSegmentsByKey.get(cifUp);
                Set<String> fromId = customerSegmentsByKey.get(idUp);
                if (fromCif != null && !fromCif.isEmpty()) {
                    customerSegmentsByKey.computeIfAbsent(idUp, k -> new LinkedHashSet<>()).addAll(fromCif);
                }
                if (fromId != null && !fromId.isEmpty()) {
                    customerSegmentsByKey.computeIfAbsent(cifUp, k -> new LinkedHashSet<>()).addAll(fromId);
                }
            }
        }
        Set<String> allLoanCustomerKeys = new HashSet<>(Math.max(16, raw.facilities.size() * 2));
        for (LoanAccount f : raw.facilities) {
            if (f.getCustomerId() != null && !f.getCustomerId().isBlank()) {
                allLoanCustomerKeys.add(f.getCustomerId().trim().toUpperCase(Locale.ROOT));
                Customer cust = customerByCif.get(f.getCustomerId());
                if (cust != null) {
                    if (cust.getId() != null) allLoanCustomerKeys.add(cust.getId().trim().toUpperCase(Locale.ROOT));
                    if (cust.getCif() != null) allLoanCustomerKeys.add(cust.getCif().trim().toUpperCase(Locale.ROOT));
                }
            }
        }
        Map<String, List<LoanCollateralLink>> linksByColKeyUpper = new HashMap<>(Math.max(16, raw.collaterals.size() * 2));
        for (LoanCollateralLink l : raw.links) {
            if (l.getCollateralId() != null && !l.getCollateralId().isBlank()) {
                linksByColKeyUpper.computeIfAbsent(l.getCollateralId().trim().toUpperCase(Locale.ROOT), k -> new ArrayList<>()).add(l);
            }
        }
        Map<String, InsurancePolicy> policyById = new HashMap<>(Math.max(16, raw.policies.size() * 2));
        for (InsurancePolicy p : raw.policies) {
            if (p.getId() != null) policyById.putIfAbsent(p.getId(), p);
        }

        raw.facilityById = facilityById;
        raw.customerByCif = customerByCif;
        raw.customerByKeyUpper = customerByKeyUpper;
        raw.customerSegmentsByKey = customerSegmentsByKey;
        raw.allLoanCustomerKeys = allLoanCustomerKeys;
        raw.linksByColKeyUpper = linksByColKeyUpper;
        raw.policyById = policyById;
        log.info("Dashboard raw snapshot loaded in {}ms (customers={}, facilities={}, collaterals={}, links={}, policies={})",
                System.currentTimeMillis() - startMs,
                raw.customers.size(), raw.facilities.size(), raw.collaterals.size(), raw.links.size(), raw.policies.size());
        return raw;
    }

    private String currentRequestedBankingType() {
        try {
            org.springframework.web.context.request.ServletRequestAttributes attrs =
                    (org.springframework.web.context.request.ServletRequestAttributes) org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
            if (attrs != null) {
                String bt = attrs.getRequest().getParameter("bankingType");
                if (bt != null && !bt.isBlank()) return bt.trim().toUpperCase(Locale.ROOT);
            }
        } catch (Exception ignored) {}
        return "ALL";
    }

    private String buildCacheKey(String userId, String segment, String district, String branch, String category, String status, String expiry) {
        String effectiveActor = (userId != null && !userId.isBlank()) ? userId.trim() : "";
        if (effectiveActor.isEmpty() && authorizationScopeService != null) {
            User actor = authorizationScopeService.currentUser();
            if (actor != null) {
                effectiveActor = actor.getId() != null && !actor.getId().isBlank()
                        ? actor.getId()
                        : (actor.getUsername() != null ? actor.getUsername() : "");
            }
        }
        return String.join("|",
                effectiveActor,
                currentRequestedBankingType(),
                segment != null ? segment : "",
                district != null ? district : "",
                branch != null ? branch : "",
                category != null ? category : "",
                status != null ? status : "",
                expiry != null ? expiry : "");
    }

    public LocalDate getCurrentSystemDate() {
        if (cimsService != null) {
            String d = cimsService.getSimulatedSystemDate();
            LocalDate parsed = parseDate(d);
            if (parsed != null) return parsed;
        }
        return LocalDate.now();
    }

    public static class ResolvedScope {
        public User user;
        public String role;
        public String scopeLevel; // BANK_WIDE, SEGMENT, DISTRICT, BRANCH, PORTFOLIO
        public String effectiveSegment;
        public List<String> allowedSegments = new ArrayList<>();
        public List<String> allowedDistricts = new ArrayList<>();
        public List<String> allowedBranches = new ArrayList<>();
        public String effectiveDistrict;
        public String effectiveBranch;
        public String effectiveProcessingCenter;
        public String portfolioOwner;
        public boolean lockedSegment;
        public boolean lockedDistrict;
        public boolean lockedBranch;
        public boolean lockedProcessingCenter;
        public boolean isBankWide;
        public String effectiveBankingType; // null = ALL, "CONVENTIONAL", or "IFB"
        public List<String> allowedBankingTypes = List.of("CONVENTIONAL", "IFB");
        public boolean lockedBankingType;
        public DashboardAuthorizationScope authScope;

        public boolean isBankWide() {
            return isBankWide || "BANK_WIDE".equalsIgnoreCase(scopeLevel);
        }
    }

    private LocalDate parseDate(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            if (s.length() >= 10) {
                return LocalDate.parse(s.substring(0, 10));
            }
            return LocalDate.parse(s);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Resolves the dashboard scope strictly from the authenticated database user.
     * Client-supplied identity/header values are never used to widen scope.
     */
    public ResolvedScope resolveUserScope(String userId, String reqSegment, String reqDistrict, String reqBranch) {
        String reqBankingType = null;
        try {
            org.springframework.web.context.request.ServletRequestAttributes attrs =
                    (org.springframework.web.context.request.ServletRequestAttributes) org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
            if (attrs != null) {
                String bt = attrs.getRequest().getParameter("bankingType");
                if (bt != null && !bt.isBlank()) reqBankingType = bt.trim();
            }
        } catch (Exception ignored) {}
        return resolveUserScope(userId, reqBankingType, reqSegment, reqDistrict, reqBranch);
    }

    public ResolvedScope resolveUserScope(String userId, String reqBankingType, String reqSegment, String reqDistrict, String reqBranch) {
        User user = authorizationScopeService.currentUser();
        if (user == null && userId != null && !userId.isBlank()) {
            String ref = userId.trim();
            user = userRepository.findById(ref)
                    .or(() -> userRepository.findByUsernameIgnoreCase(ref))
                    .orElse(null);
        }
        if (user == null) {
            throw new org.springframework.security.access.AccessDeniedException("Access Denied: authenticated user account not recognized.");
        }
        if (!user.isActive()) {
            throw new org.springframework.security.access.AccessDeniedException("Access Denied: User account is deactivated: " + user.getUsername());
        }
        if (user.getRole() == null || user.getRole().isBlank()) {
            throw new org.springframework.security.access.AccessDeniedException("Access Denied: no role is configured for user " + user.getUsername());
        }

        ResolvedScope scope = new ResolvedScope();
        scope.user = user;
        String rawRole = user.getRole() == null ? "RDONLY" : user.getRole().trim().toUpperCase();
        List<String> parsedRoles = RoleHierarchyService.parseRoles(rawRole);
        String role = pickPrimaryScopeRole(parsedRoles, rawRole);
        scope.role = role;

        List<String> allSegments = getCanonicalSegments();

        List<String> userAssignedSegments = new ArrayList<>();
        boolean hadIfbSegment = false;
        if (user.getSegmentIds() != null && !user.getSegmentIds().isBlank()) {
            String raw = user.getSegmentIds().replaceAll("[\\[\\]\"']", "");
            for (String s : raw.split(",")) {
                String trimmed = s.trim();
                if (trimmed.isEmpty()) continue;
                String upper = trimmed.toUpperCase(Locale.ROOT);
                if ("IFB".equals(upper) || upper.contains("INTEREST-FREE") || upper.contains("INTEREST FREE")) {
                    hadIfbSegment = true;
                } else if (!"ALL".equals(upper) && !"ALL SEGMENTS".equals(upper)) {
                    userAssignedSegments.add(trimmed);
                }
            }
        }
        if (user.getSegment() != null && !user.getSegment().isBlank()) {
            String segTrimmed = user.getSegment().trim();
            String segUpper = segTrimmed.toUpperCase(Locale.ROOT);
            if ("IFB".equals(segUpper) || segUpper.contains("INTEREST-FREE") || segUpper.contains("INTEREST FREE")) {
                hadIfbSegment = true;
            } else if (userAssignedSegments.isEmpty() && !"ALL".equals(segUpper) && !"ALL SEGMENTS".equals(segUpper)) {
                userAssignedSegments.add(segTrimmed);
            }
        }
        if (hadIfbSegment && userAssignedSegments.isEmpty()) {
            userAssignedSegments.addAll(allSegments);
        }

        List<Branch> rawBranches = branchRepository.findAll();
        List<Branch> allBranches = rawBranches.stream()
                .filter(b -> !"DistrictOffice".equalsIgnoreCase(b.getType()))
                .toList();
        List<String> allBranchNames = allBranches.stream().map(Branch::getName).toList();
        List<String> allDistrictNames = organizationalUnitRepository != null
                ? organizationalUnitRepository.findByUnitTypeAndActiveTrue("DISTRICT").stream()
                        .map(OrganizationalUnit::getName)
                        .distinct()
                        .toList()
                : List.of();
        if (allDistrictNames.isEmpty()) {
            allDistrictNames = districtHierarchyRepository.findAll().stream()
                    .map(DistrictHierarchy::getDistrictName)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
        }
        if (allDistrictNames.isEmpty()) {
            allDistrictNames = rawBranches.stream()
                    .filter(b -> "DistrictOffice".equalsIgnoreCase(b.getType()) || (b.getCode() != null && b.getCode().startsWith("DIST-")))
                    .map(Branch::getName)
                    .distinct()
                    .toList();
        }

        DashboardAuthorizationScope auth = new DashboardAuthorizationScope();
        auth.setUserId(user.getId() != null ? user.getId() : user.getUsername());
        auth.setRole(role);
        auth.setRequestedSegment(reqSegment);
        auth.setRequestedDistrict(reqDistrict);
        auth.setRequestedBranch(reqBranch);

        String normalizedReqBankingType = (reqBankingType != null && !reqBankingType.isBlank() && !reqBankingType.equalsIgnoreCase("ALL"))
                ? reqBankingType.trim().toUpperCase()
                : null;
        applyUserBankingTypeScope(scope, user, normalizedReqBankingType);

        // Corporate Sectors (DMTS / MFG_AGR / INTL_TRADE / INSTITUTIONAL), Corporate Center, and IFB Corporate:
        // Scoped by processingCenter instead of geographic district/branch (zero impact when unset or for bank-wide roles).
        boolean isBankWideGovernanceRole = "EXEC".equals(role) || "SYSADMIN".equals(role) || "RDONLY".equals(role)
                || (("AUDITOR".equals(role) || "AUDIT".equals(role) || "RISK".equals(role) || "COMPLIANCE".equals(role))
                    && resolveExplicitUserDistrict(user) == null);
        if (!isBankWideGovernanceRole && user.getProcessingCenter() != null && !user.getProcessingCenter().isBlank()) {
            String cpc = AuthorizationScopeService.Scope.canonicalProcessingCenter(user.getProcessingCenter());
            String cpcLabel = AuthorizationScopeService.Scope.processingCenterDisplayName(cpc);
            if ("IFB_CORPORATE".equals(cpc)) {
                scope.allowedBankingTypes = List.of("IFB");
                scope.lockedBankingType = true;
                scope.effectiveBankingType = "IFB";
            }
            scope.scopeLevel = "PROCESSING_CENTER";
            scope.isBankWide = false;
            scope.effectiveProcessingCenter = cpc;
            scope.lockedProcessingCenter = true;
            scope.allowedSegments = List.of("Corporate Banking");
            scope.effectiveSegment = null;
            scope.effectiveDistrict = null;
            scope.effectiveBranch = null;
            scope.lockedSegment = false;
            scope.lockedDistrict = false;
            scope.lockedBranch = false;

            auth.setRootLevel("PROCESSING_CENTER");
            auth.setRootEntity(cpcLabel);
            auth.setBankWide(false);
            auth.setAllowedSegments(List.of("Corporate Banking"));
            auth.setAllowedDistricts(Collections.emptyList());
            auth.setAllowedBranches(Collections.emptyList());
            auth.setPermittedDrillLevels(Set.of("CUSTOMER", "FACILITY", "COLLATERAL", "POLICY"));

            scope.authScope = auth;
            scope.allowedDistricts = Collections.emptyList();
            scope.allowedBranches = Collections.emptyList();
            return scope;
        }

        switch (role) {
            case "EXEC":
            case "SYSADMIN":
            case "RDONLY":
                scope.scopeLevel = "BANK_WIDE";
                scope.isBankWide = true;
                scope.allowedSegments = allSegments;
                scope.effectiveSegment = (reqSegment != null && !reqSegment.equalsIgnoreCase("ALL")) ? reqSegment : null;
                scope.effectiveDistrict = (reqDistrict != null && !reqDistrict.equalsIgnoreCase("ALL")) ? reqDistrict : null;
                scope.effectiveBranch = (reqBranch != null && !reqBranch.equalsIgnoreCase("ALL")) ? reqBranch : null;
                scope.lockedSegment = false;
                scope.lockedDistrict = false;
                scope.lockedBranch = false;

                auth.setRootLevel("BANK");
                auth.setRootEntity("Bank-Wide");
                auth.setBankWide(true);
                auth.setAllowedSegments(allSegments);
                auth.setAllowedDistricts(allDistrictNames);
                auth.setAllowedBranches(allBranchNames);
                auth.setPermittedDrillLevels(Set.of("BANK", "SEGMENT", "DISTRICT", "AREA", "BRANCH", "CUSTOMER", "FACILITY", "COLLATERAL", "POLICY"));
                break;

            case "AUDITOR":
            case "AUDIT":
            case "RISK":
            case "COMPLIANCE": {
                String explicitGovDist = resolveExplicitUserDistrict(user);
                if (explicitGovDist != null) {
                    scope.scopeLevel = "DISTRICT";
                    scope.isBankWide = false;
                    // District oversight covers all segments within the assigned district (matches AuthorizationScopeService).
                    scope.allowedSegments = allSegments;
                    scope.effectiveSegment = (reqSegment != null && !reqSegment.equalsIgnoreCase("ALL")) ? reqSegment : null;
                    if (reqDistrict != null && !reqDistrict.equalsIgnoreCase("ALL") && !isSameDistrictName(reqDistrict, explicitGovDist)) {
                        throw new IllegalArgumentException("Access Denied: Officer is locked to district '" + explicitGovDist + "', cannot access district: " + reqDistrict);
                    }
                    scope.effectiveDistrict = explicitGovDist;
                    scope.lockedSegment = false;
                    scope.lockedDistrict = true;
                    if (reqBranch != null && !reqBranch.equalsIgnoreCase("ALL")) {
                        if (isBranchInDistrict(reqBranch, explicitGovDist)) {
                            scope.effectiveBranch = reqBranch;
                        } else {
                            throw new IllegalArgumentException("Access Denied: Branch '" + reqBranch + "' is outside assigned district: " + explicitGovDist);
                        }
                    } else {
                        scope.effectiveBranch = null;
                    }
                    scope.lockedBranch = false;

                    auth.setRootLevel("DISTRICT");
                    auth.setRootEntity(explicitGovDist);
                    auth.setAllowedDistricts(List.of(explicitGovDist));
                    auth.setAllowedBranches(allBranches.stream().filter(b -> isBranchInDistrict(b.getName(), explicitGovDist)).map(Branch::getName).toList());
                    auth.setAllowedSegments(scope.allowedSegments);
                    auth.setLockedDistrict(true);
                    auth.setPermittedDrillLevels(Set.of("DISTRICT", "AREA", "BRANCH", "CUSTOMER", "FACILITY", "COLLATERAL", "POLICY"));
                } else {
                    scope.scopeLevel = "BANK_WIDE";
                    scope.isBankWide = true;
                    scope.allowedSegments = allSegments;
                    scope.effectiveSegment = (reqSegment != null && !reqSegment.equalsIgnoreCase("ALL")) ? reqSegment : null;
                    scope.effectiveDistrict = (reqDistrict != null && !reqDistrict.equalsIgnoreCase("ALL")) ? reqDistrict : null;
                    scope.effectiveBranch = (reqBranch != null && !reqBranch.equalsIgnoreCase("ALL")) ? reqBranch : null;
                    scope.lockedSegment = false;
                    scope.lockedDistrict = false;
                    scope.lockedBranch = false;

                    auth.setRootLevel("BANK");
                    auth.setRootEntity("Bank-Wide");
                    auth.setBankWide(true);
                    auth.setAllowedSegments(allSegments);
                    auth.setAllowedDistricts(allDistrictNames);
                    auth.setAllowedBranches(allBranchNames);
                    auth.setPermittedDrillLevels(Set.of("BANK", "SEGMENT", "DISTRICT", "AREA", "BRANCH", "CUSTOMER", "FACILITY", "COLLATERAL", "POLICY"));
                }
                break;
            }

            case "HODEPT": {
                List<String> hoSegments = userAssignedSegments.isEmpty() ? allSegments : userAssignedSegments;
                boolean singleSeg = hoSegments.size() == 1;
                scope.scopeLevel = "SEGMENT";
                scope.isBankWide = false;
                scope.allowedSegments = hoSegments;
                if (reqSegment != null && !reqSegment.equalsIgnoreCase("ALL")) {
                    if (scope.allowedSegments.stream().anyMatch(s -> isSegmentMatch(s, reqSegment))) {
                        scope.effectiveSegment = reqSegment;
                    } else {
                        throw new IllegalArgumentException("Access Denied: User is locked to segment " + scope.allowedSegments + ", cannot access requested segment: " + reqSegment);
                    }
                } else {
                    scope.effectiveSegment = singleSeg ? scope.allowedSegments.get(0) : null;
                }
                scope.effectiveDistrict = (reqDistrict != null && !reqDistrict.equalsIgnoreCase("ALL")) ? reqDistrict : null;
                scope.effectiveBranch = (reqBranch != null && !reqBranch.equalsIgnoreCase("ALL")) ? reqBranch : null;
                scope.lockedSegment = singleSeg;
                scope.lockedDistrict = false;
                scope.lockedBranch = false;

                auth.setRootLevel("SEGMENT");
                auth.setRootEntity(scope.effectiveSegment != null ? scope.effectiveSegment : "All Assigned Segments");
                auth.setAllowedSegments(scope.allowedSegments);
                auth.setAllowedDistricts(allDistrictNames);
                auth.setAllowedBranches(allBranchNames);
                auth.setLockedSegment(singleSeg);
                auth.setPermittedDrillLevels(Set.of("SEGMENT", "DISTRICT", "AREA", "BRANCH", "CUSTOMER", "FACILITY", "COLLATERAL", "POLICY"));
                break;
            }

            case "DISTDIR":
            case "SRMGMT":
                scope.scopeLevel = "DISTRICT";
                scope.isBankWide = false;
                // Geographic District Directors oversee all operating segments within their district (matches AuthorizationScopeService).
                scope.allowedSegments = allSegments;
                scope.effectiveSegment = (reqSegment != null && !reqSegment.equalsIgnoreCase("ALL")) ? reqSegment : null;
                String resolvedDist = resolveUserAssignedDistrict(user);
                final String assignedDistrict = (resolvedDist != null && !resolvedDist.isBlank()) ? resolvedDist : user.getDistrict();
                if (assignedDistrict == null || assignedDistrict.isBlank()) {
                    throw new org.springframework.security.access.AccessDeniedException("Access Denied: no district assignment is configured for user " + user.getUsername());
                }
                if (reqDistrict != null && !reqDistrict.equalsIgnoreCase("ALL") && !isSameDistrictName(reqDistrict, assignedDistrict)) {
                    throw new IllegalArgumentException("Access Denied: District officer is locked to district '" + assignedDistrict + "', cannot access district: " + reqDistrict);
                }
                scope.effectiveDistrict = assignedDistrict;
                scope.lockedSegment = false;
                scope.lockedDistrict = true;

                if (reqBranch != null && !reqBranch.equalsIgnoreCase("ALL")) {
                    if (isBranchInDistrict(reqBranch, assignedDistrict)) {
                        scope.effectiveBranch = resolveCanonicalBranchName(reqBranch);
                    } else {
                        throw new IllegalArgumentException("Access Denied: Branch '" + reqBranch + "' is outside assigned district: " + assignedDistrict);
                    }
                } else {
                    scope.effectiveBranch = null;
                }
                scope.lockedBranch = false;

                auth.setRootLevel("DISTRICT");
                auth.setRootEntity(assignedDistrict);
                auth.setAllowedDistricts(List.of(assignedDistrict));
                auth.setAllowedBranches(allBranches.stream().filter(b -> isBranchInDistrict(b.getName(), assignedDistrict)).map(Branch::getName).toList());
                auth.setAllowedSegments(scope.allowedSegments);
                auth.setLockedDistrict(true);
                auth.setPermittedDrillLevels(Set.of("DISTRICT", "AREA", "BRANCH", "CUSTOMER", "FACILITY", "COLLATERAL", "POLICY"));
                break;

            case "BRMGR":
            case "RM":
            case "SRM":
            case "BRM":
            case "RO":
            case "CRO":
            case "BRO":
            case "COLLDOCOFF":
            case "MGRCOLLDOC": {
                if (user.getBranch() == null || user.getBranch().isBlank()) {
                    throw new org.springframework.security.access.AccessDeniedException("Access Denied: no branch assignment is configured for user " + user.getUsername());
                }
                String canonicalUserBranch = resolveCanonicalBranchName(user.getBranch());
                boolean branchIsHo = "Head Office".equalsIgnoreCase(canonicalUserBranch)
                        || "All Branches".equalsIgnoreCase(canonicalUserBranch);
                if (branchIsHo && ("COLLDOCOFF".equals(role) || "MGRCOLLDOC".equals(role))) {
                    scope.scopeLevel = "BANK_WIDE";
                    scope.isBankWide = true;
                    scope.allowedSegments = allSegments;
                    scope.effectiveSegment = (reqSegment != null && !reqSegment.equalsIgnoreCase("ALL")) ? reqSegment : null;
                    scope.effectiveDistrict = (reqDistrict != null && !reqDistrict.equalsIgnoreCase("ALL")) ? reqDistrict : null;
                    scope.effectiveBranch = (reqBranch != null && !reqBranch.equalsIgnoreCase("ALL")) ? reqBranch : null;
                    scope.lockedSegment = false;
                    scope.lockedDistrict = false;
                    scope.lockedBranch = false;
                    auth.setRootLevel("BANK");
                    auth.setRootEntity("Bank-Wide");
                    auth.setBankWide(true);
                    auth.setAllowedSegments(allSegments);
                    auth.setAllowedDistricts(allDistrictNames);
                    auth.setAllowedBranches(allBranchNames);
                    auth.setPermittedDrillLevels(Set.of("BANK", "SEGMENT", "DISTRICT", "AREA", "BRANCH", "CUSTOMER", "FACILITY", "COLLATERAL", "POLICY"));
                    break;
                }
                if (reqBranch != null && !reqBranch.equalsIgnoreCase("ALL") && !isSameBranch(reqBranch, canonicalUserBranch)) {
                    throw new IllegalArgumentException("Access Denied: Branch user is locked to branch '" + canonicalUserBranch + "', cannot access branch: " + reqBranch);
                }
                scope.scopeLevel = "BRANCH";
                scope.isBankWide = false;
                scope.allowedSegments = allSegments;
                if (reqSegment != null && !reqSegment.equalsIgnoreCase("ALL")) {
                    scope.effectiveSegment = reqSegment;
                } else {
                    scope.effectiveSegment = null;
                }
                scope.effectiveBranch = canonicalUserBranch;
                String branchDist = resolveDistrictForBranch(canonicalUserBranch);
                if (branchDist == null || branchDist.isBlank()) {
                    branchDist = resolveDistrictForBranch(user.getBranch());
                }
                scope.effectiveDistrict = (branchDist != null && !branchDist.isBlank()) ? branchDist : user.getDistrict();
                scope.portfolioOwner = null; // Branch/Segment/BankingType scope governs visibility
                scope.lockedSegment = false;
                scope.lockedDistrict = true;
                scope.lockedBranch = true;

                auth.setRootLevel("BRANCH");
                auth.setRootEntity(canonicalUserBranch);
                auth.setAllowedBranches(List.of(canonicalUserBranch));
                auth.setAllowedSegments(scope.allowedSegments);
                auth.setAllowedDistricts(scope.effectiveDistrict != null && !scope.effectiveDistrict.isBlank()
                        ? List.of(scope.effectiveDistrict) : Collections.emptyList());
                auth.setLockedBranch(true);
                auth.setLockedDistrict(true);
                auth.setLockedSegment(scope.lockedSegment);
                auth.setPermittedDrillLevels(Set.of("BRANCH", "CUSTOMER", "FACILITY", "COLLATERAL", "POLICY"));
                break;
            }

            default:
                // Auditor, Compliance, Risk, Collateral Doc Officer, Sysadmin: check organizational assignment
                boolean isHo = user.getBranch() == null || user.getBranch().isBlank()
                        || "Head Office".equalsIgnoreCase(user.getBranch())
                        || "All Branches".equalsIgnoreCase(user.getBranch());
                scope.scopeLevel = isHo ? "BANK_WIDE" : "BRANCH";
                scope.isBankWide = isHo;
                scope.allowedSegments = allSegments;
                if (reqSegment != null && !reqSegment.equalsIgnoreCase("ALL")) {
                    scope.effectiveSegment = reqSegment;
                } else {
                    scope.effectiveSegment = null;
                }
                scope.effectiveDistrict = isHo
                        ? ((reqDistrict != null && !reqDistrict.equalsIgnoreCase("ALL")) ? reqDistrict : null)
                        : ((resolveDistrictForBranch(user.getBranch()) != null) ? resolveDistrictForBranch(user.getBranch()) : user.getDistrict());
                scope.effectiveBranch = isHo ? ((reqBranch != null && !reqBranch.equalsIgnoreCase("ALL")) ? reqBranch : null) : user.getBranch();
                scope.lockedSegment = false;
                scope.lockedDistrict = !isHo;
                scope.lockedBranch = !isHo;

                auth.setRootLevel(isHo ? "BANK" : "BRANCH");
                auth.setRootEntity(isHo ? "Bank-Wide" : user.getBranch());
                auth.setBankWide(isHo);
                auth.setAllowedSegments(scope.allowedSegments);
                String defDist = resolveDistrictForBranch(user.getBranch());
                String safeDist = (defDist != null && !defDist.isBlank()) ? defDist : user.getDistrict();
                auth.setAllowedDistricts(isHo ? allDistrictNames
                        : (safeDist == null ? Collections.emptyList() : List.of(safeDist)));
                auth.setAllowedBranches(isHo ? allBranchNames
                        : (user.getBranch() == null ? Collections.emptyList() : List.of(user.getBranch())));
                auth.setPermittedDrillLevels(isHo
                        ? Set.of("BANK", "SEGMENT", "DISTRICT", "AREA", "BRANCH", "CUSTOMER", "FACILITY", "COLLATERAL", "POLICY")
                        : Set.of("BRANCH", "CUSTOMER", "FACILITY", "COLLATERAL", "POLICY"));
                break;
        }

        scope.authScope = auth;
        scope.allowedDistricts = auth.getAllowedDistricts() != null ? auth.getAllowedDistricts() : Collections.emptyList();
        scope.allowedBranches = auth.getAllowedBranches() != null ? auth.getAllowedBranches() : Collections.emptyList();
        return scope;
    }

    private void applyUserBankingTypeScope(ResolvedScope scope, User user, String normalizedReqBankingType) {
        String userBt = user.getBankingType() != null ? user.getBankingType().trim().toUpperCase() : "ALL";
        if (!"CONVENTIONAL".equals(userBt) && !"IFB".equals(userBt)) {
            boolean hasNonIfbSeg = user.getSegmentIds() != null && !user.getSegmentIds().isBlank()
                    && Arrays.stream(user.getSegmentIds().replaceAll("[\\[\\]\"']", "").split(","))
                            .map(String::trim).filter(s -> !s.isEmpty())
                            .anyMatch(s -> !s.equalsIgnoreCase("IFB") && !s.toUpperCase(Locale.ROOT).contains("INTEREST-FREE") && !s.toUpperCase(Locale.ROOT).contains("INTEREST FREE"));
            boolean segIsIfb = !hasNonIfbSeg && ((user.getSegment() != null && (user.getSegment().equalsIgnoreCase("IFB")
                    || user.getSegment().toUpperCase(Locale.ROOT).contains("INTEREST-FREE")
                    || user.getSegment().toUpperCase(Locale.ROOT).contains("INTEREST FREE")))
                    || (user.getSegmentIds() != null && (user.getSegmentIds().toUpperCase(Locale.ROOT).contains("IFB")
                    || user.getSegmentIds().toUpperCase(Locale.ROOT).contains("INTEREST-FREE"))));
            if (segIsIfb) {
                userBt = "IFB";
            } else if (user.getBranch() != null && !user.getBranch().isBlank()) {
                boolean isIfbBranch = user.getBranch().toUpperCase(Locale.ROOT).contains("IFB")
                        || branchRepository.findByNameIgnoreCase(user.getBranch()).stream()
                                .anyMatch(b -> "IFB_DEDICATED".equalsIgnoreCase(b.getBankingMode()));
                if (isIfbBranch) {
                    userBt = "IFB";
                }
            }
        }
        if ("CONVENTIONAL".equals(userBt) || "IFB".equals(userBt)) {
            scope.allowedBankingTypes = List.of(userBt);
            scope.lockedBankingType = true;
            if (normalizedReqBankingType != null && !normalizedReqBankingType.equalsIgnoreCase(userBt)) {
                throw new IllegalArgumentException("Access Denied: User is locked to banking type " + userBt + ", cannot access: " + normalizedReqBankingType);
            }
            scope.effectiveBankingType = userBt;
        } else {
            scope.allowedBankingTypes = List.of("CONVENTIONAL", "IFB");
            scope.lockedBankingType = false;
            scope.effectiveBankingType = normalizedReqBankingType;
        }
    }

    public DashboardAuthorizationScope resolveAuthorizationScope(String userId, String reqSegment, String reqDistrict, String reqBranch) {
        ResolvedScope res = resolveUserScope(userId, reqSegment, reqDistrict, reqBranch);
        return res.authScope;
    }

    private volatile long orgCacheLoadedAtMs = 0L;
    private volatile Map<String, Set<String>> cachedDistrictBranchesUpper = Collections.emptyMap();
    private volatile Map<String, String> cachedBranchToDistrict = Collections.emptyMap();
    private volatile Map<String, String> cachedBranchTokenToName = Collections.emptyMap();
    private volatile Map<String, Set<String>> cachedBranchAliases = Collections.emptyMap();
    private volatile Map<String, String> cachedDistrictIdToName = Collections.emptyMap();
    private volatile Map<String, String> cachedDistrictNormToName = Collections.emptyMap();

    private static String pickPrimaryScopeRole(List<String> parsedRoles, String rawRole) {
        if (parsedRoles == null || parsedRoles.isEmpty()) {
            return RoleHierarchyService.canonicalRole(rawRole);
        }
        for (String r : List.of("SYSADMIN", "EXEC", "HODEPT", "DISTDIR", "SRMGMT", "BRMGR", "MGRCOLLDOC", "RM", "COLLDOCOFF", "RO", "RISK", "COMPLIANCE", "AUDITOR", "RDONLY")) {
            if (parsedRoles.contains(r)) return r;
        }
        return parsedRoles.get(0);
    }

    private String resolveExplicitUserDistrict(User user) {
        if (user == null) return null;
        if (user.getDistrictId() != null && !user.getDistrictId().isBlank()) {
            String resolved = resolveCanonicalDistrictName(user.getDistrictId());
            if (resolved != null && !"Head Office".equalsIgnoreCase(resolved) && !"All Districts".equalsIgnoreCase(resolved)) {
                return resolved;
            }
        }
        if (user.getDistrict() != null && !user.getDistrict().isBlank()) {
            String d = user.getDistrict().trim();
            if (!"Head Office".equalsIgnoreCase(d) && !"All".equalsIgnoreCase(d) && !"All Districts".equalsIgnoreCase(d)) {
                String resolved = resolveCanonicalDistrictName(d);
                return resolved != null ? resolved : d;
            }
        }
        return null;
    }

    private synchronized void ensureOrgHierarchyCache() {
        long now = System.currentTimeMillis();
        if (now - orgCacheLoadedAtMs < 30_000L && (!cachedBranchToDistrict.isEmpty() || !cachedDistrictIdToName.isEmpty())) {
            return;
        }
        Map<String, Set<String>> distToBranches = new HashMap<>();
        Map<String, String> branchToDist = new HashMap<>();
        Map<String, String> districtIdToName = new HashMap<>();
        Map<String, String> districtNormToName = new HashMap<>();
        Map<String, String> tokenToName = new HashMap<>();
        Map<String, Set<String>> aliasesByNameUpper = new HashMap<>();
        if (organizationalUnitRepository != null) {
            for (OrganizationalUnit ou : organizationalUnitRepository.findByUnitType("DISTRICT")) {
                if (ou.getId() != null && ou.getName() != null && !ou.getName().isBlank()) {
                    String dName = ou.getName().trim();
                    districtIdToName.put(ou.getId().trim().toUpperCase(Locale.ROOT), dName);
                    districtNormToName.putIfAbsent(normalizeDistrictToken(ou.getId()), dName);
                    if (ou.getCode() != null && !ou.getCode().isBlank()) {
                        districtIdToName.put(ou.getCode().trim().toUpperCase(Locale.ROOT), dName);
                        districtNormToName.putIfAbsent(normalizeDistrictToken(ou.getCode()), dName);
                    }
                    districtIdToName.put(dName.toUpperCase(Locale.ROOT), dName);
                    districtNormToName.putIfAbsent(normalizeDistrictToken(dName), dName);
                    branchToDist.putIfAbsent(ou.getId().trim().toUpperCase(Locale.ROOT), dName);
                    branchToDist.putIfAbsent(dName.toUpperCase(Locale.ROOT), dName);
                }
            }
        }
        List<DistrictHierarchy> hierarchies = districtHierarchyRepository.findAll();
        List<Branch> allBranches = branchRepository.findAll();
        Map<String, Branch> branchById = new HashMap<>();
        for (Branch b : allBranches) {
            if (b.getId() != null) branchById.put(b.getId().toUpperCase(Locale.ROOT), b);
            if ("DistrictOffice".equalsIgnoreCase(b.getType()) && b.getName() != null && !b.getName().isBlank()) {
                String canonical = b.getCanonicalDistrictId() != null
                        ? districtIdToName.getOrDefault(b.getCanonicalDistrictId().toUpperCase(Locale.ROOT), b.getName().trim())
                        : b.getName().trim();
                districtIdToName.putIfAbsent(b.getId().toUpperCase(Locale.ROOT), canonical);
                if (b.getCode() != null) districtIdToName.putIfAbsent(b.getCode().toUpperCase(Locale.ROOT), canonical);
                districtIdToName.putIfAbsent(b.getName().trim().toUpperCase(Locale.ROOT), canonical);
            } else if (b.getName() != null && !b.getName().isBlank()) {
                String canonName = b.getName().trim();
                Set<String> tokens = aliasesByNameUpper.computeIfAbsent(canonName.toUpperCase(Locale.ROOT), k -> new HashSet<>());
                for (String rawTok : new String[]{b.getName(), b.getId(), b.getCode(), b.getCbsBranchCode()}) {
                    if (rawTok != null && !rawTok.isBlank()) {
                        String tUp = rawTok.trim().toUpperCase(Locale.ROOT);
                        tokens.add(tUp);
                        tokenToName.putIfAbsent(tUp, canonName);
                        if (tUp.startsWith("BRN-")) tokens.add(tUp.substring(4));
                        if (tUp.startsWith("CBS-")) tokens.add(tUp.substring(4));
                        if (tUp.endsWith(" BRANCH")) tokens.add(tUp.substring(0, tUp.length() - 7).trim());
                    }
                }
                for (String tUp : tokens) {
                    tokenToName.putIfAbsent(tUp, canonName);
                }
            }
        }
        for (DistrictHierarchy dh : hierarchies) {
            if (dh.getDistrictName() == null || dh.getDistrictName().isBlank()) continue;
            String rawDist = dh.getDistrictName().trim();
            String dName = districtIdToName.getOrDefault(rawDist.toUpperCase(Locale.ROOT), rawDist);
            if (dh.getDistrictId() != null && !dh.getDistrictId().isBlank()) {
                String dId = dh.getDistrictId().trim();
                dName = districtIdToName.getOrDefault(dId.toUpperCase(Locale.ROOT), dName);
                districtIdToName.putIfAbsent(dId.toUpperCase(Locale.ROOT), dName);
                districtNormToName.putIfAbsent(normalizeDistrictToken(dId), dName);
            }
            districtIdToName.putIfAbsent(rawDist.toUpperCase(Locale.ROOT), dName);
            districtNormToName.putIfAbsent(normalizeDistrictToken(rawDist), dName);
            districtNormToName.putIfAbsent(normalizeDistrictToken(dName), dName);
            String dUpper = dName.toUpperCase(Locale.ROOT);
            if (dh.getBranchName() != null && !dh.getBranchName().isBlank()) {
                String bUpper = dh.getBranchName().trim().toUpperCase(Locale.ROOT);
                distToBranches.computeIfAbsent(dUpper, k -> new HashSet<>()).add(bUpper);
                Set<String> bAliases = aliasesByNameUpper.get(bUpper);
                if (bAliases != null) {
                    distToBranches.get(dUpper).addAll(bAliases);
                    for (String al : bAliases) branchToDist.putIfAbsent(al, dName);
                }
                if (!rawDist.equalsIgnoreCase(dName)) {
                    distToBranches.computeIfAbsent(rawDist.toUpperCase(Locale.ROOT), k -> new HashSet<>()).add(bUpper);
                }
                branchToDist.putIfAbsent(bUpper, dName);
            }
            branchToDist.putIfAbsent(dUpper, dName);
        }
        for (Branch b : allBranches) {
            if (b.getName() == null || b.getName().isBlank()) continue;
            if ("DistrictOffice".equalsIgnoreCase(b.getType())) continue;
            String bName = b.getName().trim();
            String bUpper = bName.toUpperCase(Locale.ROOT);
            String parentId = b.getCanonicalDistrictId() != null && !b.getCanonicalDistrictId().isBlank()
                    ? b.getCanonicalDistrictId() : b.getParentDistrictId();
            if (parentId != null && !parentId.isBlank()) {
                String pUpper = parentId.trim().toUpperCase(Locale.ROOT);
                String distName = districtIdToName.get(pUpper);
                if (distName == null) {
                    Branch dist = branchById.get(pUpper);
                    if (dist != null && dist.getName() != null && !dist.getName().isBlank()) {
                        distName = dist.getName().trim();
                    }
                }
                if (distName != null && !distName.isBlank()) {
                    Set<String> targetSet = distToBranches.computeIfAbsent(distName.toUpperCase(Locale.ROOT), k -> new HashSet<>());
                    targetSet.add(bUpper);
                    distToBranches.computeIfAbsent(pUpper, k -> new HashSet<>()).add(bUpper);
                    Set<String> bAliases = aliasesByNameUpper.get(bUpper);
                    if (bAliases != null) {
                        targetSet.addAll(bAliases);
                        for (String al : bAliases) branchToDist.putIfAbsent(al, distName);
                    }
                    branchToDist.putIfAbsent(bUpper, distName);
                }
            }
        }
        Map<String, Set<String>> byAnyToken = new HashMap<>();
        for (Map.Entry<String, Set<String>> e : aliasesByNameUpper.entrySet()) {
            for (String tok : e.getValue()) {
                byAnyToken.put(tok, e.getValue());
            }
        }
        cachedDistrictBranchesUpper = distToBranches;
        cachedBranchToDistrict = branchToDist;
        cachedBranchTokenToName = tokenToName;
        cachedBranchAliases = byAnyToken;
        cachedDistrictIdToName = districtIdToName;
        cachedDistrictNormToName = districtNormToName;
        orgCacheLoadedAtMs = now;
    }

    private String resolveCanonicalBranchName(String rawBranch) {
        if (rawBranch == null || rawBranch.isBlank()) return rawBranch;
        ensureOrgHierarchyCache();
        String up = rawBranch.trim().toUpperCase(Locale.ROOT);
        String hit = cachedBranchTokenToName.get(up);
        if (hit != null) return hit;
        if (up.endsWith(" BRANCH")) {
            hit = cachedBranchTokenToName.get(up.substring(0, up.length() - 7).trim());
            if (hit != null) return hit;
        }
        return rawBranch.trim();
    }

    private boolean isSameBranch(String branchA, String branchB) {
        if (branchA == null || branchB == null || branchA.isBlank() || branchB.isBlank()) return false;
        String aUp = branchA.trim().toUpperCase(Locale.ROOT);
        String bUp = branchB.trim().toUpperCase(Locale.ROOT);
        if (aUp.equals(bUp)) return true;
        ensureOrgHierarchyCache();
        Set<String> aSet = cachedBranchAliases.get(aUp);
        if (aSet != null && aSet.contains(bUp)) return true;
        Set<String> bSet = cachedBranchAliases.get(bUp);
        if (bSet != null && bSet.contains(aUp)) return true;
        String ca = resolveCanonicalBranchName(branchA);
        String cb = resolveCanonicalBranchName(branchB);
        return ca != null && ca.equalsIgnoreCase(cb);
    }

    private String resolveUserAssignedDistrict(User user) {
        if (user == null) return null;
        if (user.getDistrictId() != null && !user.getDistrictId().isBlank()) {
            String resolved = resolveCanonicalDistrictName(user.getDistrictId());
            if (resolved != null) return resolved;
        }
        if (user.getDistrict() != null && !user.getDistrict().isBlank()) {
            String resolved = resolveCanonicalDistrictName(user.getDistrict());
            return resolved != null ? resolved : user.getDistrict().trim();
        }
        if (userOrgAssignmentRepository != null && user.getId() != null) {
            for (UserOrgAssignment a : userOrgAssignmentRepository.findByUserIdAndActiveTrue(user.getId())) {
                if (a.getUnitId() != null && !a.getUnitId().isBlank()) {
                    String resolved = resolveCanonicalDistrictName(a.getUnitId());
                    if (resolved != null) return resolved;
                }
            }
        }
        return resolveDistrictForBranch(user.getBranch());
    }

    private String resolveCanonicalDistrictName(String ref) {
        if (ref == null || ref.isBlank()) return null;
        String clean = ref.trim();
        ensureOrgHierarchyCache();
        String hit = cachedDistrictIdToName.get(clean.toUpperCase(Locale.ROOT));
        if (hit != null) return hit;
        String normRef = normalizeDistrictToken(clean);
        if (!normRef.isEmpty()) {
            hit = cachedDistrictNormToName.get(normRef);
            if (hit != null) return hit;
        }
        return clean;
    }

    private boolean isSameDistrictName(String a, String b) {
        if (a == null || b == null) return false;
        if (a.trim().equalsIgnoreCase(b.trim())) return true;
        String na = normalizeDistrictToken(a);
        String nb = normalizeDistrictToken(b);
        if (!na.isEmpty() && na.equals(nb)) return true;
        String ca = resolveCanonicalDistrictName(a);
        String cb = resolveCanonicalDistrictName(b);
        if (ca != null && cb != null) {
            if (ca.trim().equalsIgnoreCase(cb.trim())) return true;
            String nca = normalizeDistrictToken(ca);
            String ncb = normalizeDistrictToken(cb);
            if (!nca.isEmpty() && nca.equals(ncb)) return true;
        }
        return false;
    }

    private static String normalizeDistrictToken(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replace("district", "").replaceAll("[–-]+", " ").replaceAll("\\s+", " ").trim();
    }

    private boolean isBranchInDistrict(String branchName, String districtName) {
        if (branchName == null || districtName == null || branchName.isBlank() || districtName.isBlank()) return false;
        String cleanBranch = branchName.trim().toUpperCase(Locale.ROOT);
        String canonicalDist = resolveCanonicalDistrictName(districtName);
        String cleanDist = (canonicalDist != null ? canonicalDist : districtName).trim().toUpperCase(Locale.ROOT);
        if (cleanBranch.equals(cleanDist)) return true;
        ensureOrgHierarchyCache();
        Set<String> branches = cachedDistrictBranchesUpper.get(cleanDist);
        if (branches != null && branches.contains(cleanBranch)) return true;
        Set<String> rawBranches = cachedDistrictBranchesUpper.get(districtName.trim().toUpperCase(Locale.ROOT));
        if (rawBranches != null && rawBranches.contains(cleanBranch)) return true;
        for (Map.Entry<String, Set<String>> entry : cachedDistrictBranchesUpper.entrySet()) {
            if ((entry.getKey().contains(cleanDist) || cleanDist.contains(entry.getKey())) && entry.getValue().contains(cleanBranch)) {
                return true;
            }
        }
        return false;
    }

    private String resolveDistrictForBranch(String branchName) {
        if (branchName == null || branchName.isBlank()) return null;
        ensureOrgHierarchyCache();
        return cachedBranchToDistrict.get(branchName.trim().toUpperCase(Locale.ROOT));
    }

    private static Set<String> buildCustomerIdSet(List<Customer> customers) {
        Set<String> ids = new HashSet<>(customers.size() * 2);
        for (Customer c : customers) {
            if (c.getId() != null) ids.add(c.getId().trim().toUpperCase(Locale.ROOT));
            if (c.getCif() != null) ids.add(c.getCif().trim().toUpperCase(Locale.ROOT));
        }
        return ids;
    }

    private static boolean exceptionMatchesScope(CimsException e, Set<String> colIdsUpper, Set<String> custIdsUpper, Set<String> facIdsUpper) {
        if (e == null) return false;
        if (e.getEntityId() != null) {
            String eid = e.getEntityId().trim().toUpperCase(Locale.ROOT);
            if (colIdsUpper.contains(eid) || custIdsUpper.contains(eid) || facIdsUpper.contains(eid)) return true;
        }
        if (e.getCollateralId() != null && colIdsUpper.contains(e.getCollateralId().trim().toUpperCase(Locale.ROOT))) return true;
        if (e.getCustomerId() != null && custIdsUpper.contains(e.getCustomerId().trim().toUpperCase(Locale.ROOT))) return true;
        if (e.getFacilityId() != null && facIdsUpper.contains(e.getFacilityId().trim().toUpperCase(Locale.ROOT))) return true;
        return false;
    }

    public static String normalizeSegmentName(String segment) {
        if (segment == null || segment.isBlank()) return "";
        String s = segment.trim();
        String u = s.toUpperCase(Locale.ROOT);
        if (u.equals("IFB") || u.equals("INTEREST-FREE") || u.equals("INTEREST-FREE BANKING")
                || u.equals("INTEREST FREE BANKING") || u.equals("INTEREST-FREE BANKING (IFB)")) {
            return "Interest-Free Banking (IFB)";
        }
        if (u.equals("MSME") || u.equals("SME") || u.equals("MSME BANKING") || u.equals("MSME BANKING CUSTOMERS")) {
            return "MSME Banking";
        }
        if (u.equals("RETAIL") || u.equals("MRETAIL") || u.equals("RETAIL BANKING")
                || u.equals("RETAIL BANKING CUSTOMERS") || u.equals("2RETAIL BANKING CUSTOMERS")) {
            return "Retail Banking";
        }
        if (u.equals("CORPORATE") || u.equals("CORPORATE BANKING") || u.equals("CORPORATE BANKING CUSTOMERS")) {
            return "Corporate Banking";
        }
        return s;
    }

    public static boolean isSegmentMatch(String seg1, String seg2) {
        if (seg1 == null || seg2 == null) return false;
        if (seg1.equalsIgnoreCase(seg2)) return true;
        String n1 = normalizeSegmentName(seg1);
        String n2 = normalizeSegmentName(seg2);
        return !n1.isEmpty() && n1.equalsIgnoreCase(n2);
    }

    public void checkLeafEntityAccess(ResolvedScope scope, String branch, String segment) {
        if (scope.lockedProcessingCenter) {
            return;
        }
        if (scope.lockedBranch) {
            if (branch == null || branch.isBlank() || !isSameBranch(branch, scope.effectiveBranch)) {
                throw new IllegalArgumentException("Access Denied: Record belongs to branch '" + branch + "' outside user authorized branch: " + scope.effectiveBranch);
            }
        }
        if (scope.lockedDistrict && scope.effectiveDistrict != null) {
            if (branch == null || branch.isBlank() || (!isSameBranch(branch, scope.effectiveBranch) && !isBranchInDistrict(branch, scope.effectiveDistrict))) {
                throw new IllegalArgumentException("Access Denied: Record belongs to branch '" + branch + "' outside user authorized district: " + scope.effectiveDistrict);
            }
        }
        if (scope.lockedSegment) {
            if (segment == null || segment.isBlank() || (scope.allowedSegments.stream().noneMatch(s -> isSegmentMatch(s, segment)) && !isSegmentMatch(segment, scope.effectiveSegment))) {
                throw new IllegalArgumentException("Access Denied: Record belongs to segment '" + segment + "' outside user authorized segment: " + scope.effectiveSegment);
            }
        }
    }

    public static class ScopedDataset {
        public List<Customer> customers;
        public List<LoanAccount> facilities;
        public List<Collateral> collaterals;
        public List<LoanCollateralLink> links;
        public List<InsurancePolicy> policies;
        public List<OwnershipDocument> documents;
        public List<CimsException> exceptions;
        public List<WorkflowTask> tasks;
        public Map<String, List<LoanCollateralLink>> linksByCollateralId = new HashMap<>();
        public Map<String, List<LoanCollateralLink>> linksByFacilityId = new HashMap<>();
        public Map<String, LoanAccount> facilityById = new HashMap<>();
        public Map<String, Customer> customerByCif = new HashMap<>();
        public Map<String, Customer> customerByKeyUpper = new HashMap<>();
        public Map<String, Collateral> collateralByKeyUpper = new HashMap<>();
        public Map<String, List<InsurancePolicy>> policiesByCollateralId = new HashMap<>();
        public Map<String, List<OwnershipDocument>> documentsByCollateralId = new HashMap<>();
        public Map<String, EffectiveInsuranceService.CollateralProtectionResult> evaluationsByCollateralId = new HashMap<>();
        public Map<String, Set<String>> customerSegmentsByKey = new HashMap<>();
        public LocalDate currentDate;
    }

    private Set<String> getCustomerEffectiveSegments(Customer c, ScopedDataset ds) {
        Set<String> segs = new LinkedHashSet<>();
        if (ds != null && ds.customerSegmentsByKey != null) {
            if (c.getId() != null) {
                Set<String> byId = ds.customerSegmentsByKey.get(c.getId().trim().toUpperCase(Locale.ROOT));
                if (byId != null) segs.addAll(byId);
            }
            if (c.getCif() != null) {
                Set<String> byCif = ds.customerSegmentsByKey.get(c.getCif().trim().toUpperCase(Locale.ROOT));
                if (byCif != null) segs.addAll(byCif);
            }
        }
        if (segs.isEmpty() && c.getSegment() != null && !c.getSegment().isBlank()) {
            segs.add(c.getSegment().trim());
        }
        return segs;
    }

    private boolean customerMatchesSegment(Customer c, String targetSegment, ScopedDataset ds) {
        if (targetSegment == null || targetSegment.isBlank() || "ALL".equalsIgnoreCase(targetSegment)) return true;
        Set<String> segs = getCustomerEffectiveSegments(c, ds);
        if (segs.isEmpty()) return false;
        return segs.stream().anyMatch(s -> isSegmentMatch(targetSegment, s));
    }

    /**
     * Loads the scoped dataset based strictly on the resolved authorization scope.
     * Enforces strict task scoping (no leak of unauthorized workflow tasks).
     */
    public ScopedDataset loadScopedDataset(ResolvedScope scope, String categoryFilter, String statusFilter, String expiryFilter) {
        String dsKey = String.join("|",
                scope.effectiveBankingType != null ? scope.effectiveBankingType : "ALL",
                scope.allowedBankingTypes != null ? String.join(",", scope.allowedBankingTypes) : "",
                scope.effectiveSegment != null ? scope.effectiveSegment : "ALL",
                scope.effectiveDistrict != null ? scope.effectiveDistrict : "ALL",
                scope.effectiveBranch != null ? scope.effectiveBranch : "ALL",
                scope.effectiveProcessingCenter != null ? scope.effectiveProcessingCenter : "ALL",
                scope.portfolioOwner != null ? scope.portfolioOwner : "",
                categoryFilter != null ? categoryFilter : "ALL",
                statusFilter != null ? statusFilter : "ALL",
                expiryFilter != null ? expiryFilter : "ALL");
        CachedValue<ScopedDataset> cachedDs = dashboardCacheEnabled ? datasetCache.get(dsKey) : null;
        if (cachedDs != null && cachedDs.isValid()) {
            return cachedDs.value;
        }
        ScopedDataset ds = new ScopedDataset();
        ds.currentDate = getCurrentSystemDate();

        // 1. Scoped entity retrieval (reuses shared in-memory RawBankSnapshot across all users)
        RawBankSnapshot raw = getOrLoadRawSnapshot();
        List<Collateral> allCollaterals = raw.collaterals;
        List<Customer> allCustomers = raw.customers;
        List<LoanAccount> allFacilities = raw.facilities;
        List<LoanCollateralLink> allLinks = raw.links;
        List<InsurancePolicy> allPolicies = raw.policies;
        List<OwnershipDocument> allDocs = raw.docs;
        List<CimsException> allExceptions = raw.exceptions;
        List<WorkflowTask> allTasks = raw.tasks;

        ds.facilityById = raw.facilityById;
        ds.customerByCif = raw.customerByCif;
        ds.customerByKeyUpper = raw.customerByKeyUpper;
        ds.customerSegmentsByKey = raw.customerSegmentsByKey;
        Map<String, Customer> customerByKeyUpper = raw.customerByKeyUpper;

        final String scopeCpc = (scope.effectiveProcessingCenter != null && !scope.effectiveProcessingCenter.isBlank())
                ? AuthorizationScopeService.Scope.canonicalProcessingCenter(scope.effectiveProcessingCenter)
                : null;
        Map<String, String> colIdentifierToId = new HashMap<>();
        Map<String, String> colIdentifierToIdUpper = new HashMap<>();
        Set<String> scopedCollateralIdentifiers = new HashSet<>();
        Set<String> scopedCustomerIdentifiers = new HashSet<>();
        if (scopeCpc != null) {
            ds.facilities = allFacilities.stream().filter(f -> {
                String fBt = (f.getBankingType() != null && !f.getBankingType().isBlank())
                        ? f.getBankingType().trim()
                        : com.bank.cims.service.cbs.CbsMapper.resolveBankingTypeFromCif(f.getCustomerId());
                if (scope.effectiveBankingType != null && !scope.effectiveBankingType.equalsIgnoreCase("ALL")) {
                    if (!scope.effectiveBankingType.equalsIgnoreCase(fBt)) return false;
                } else if (scope.allowedBankingTypes != null && !scope.allowedBankingTypes.isEmpty()) {
                    if (scope.allowedBankingTypes.stream().noneMatch(bt -> bt.equalsIgnoreCase(fBt))) return false;
                }
                return f.getProcessingCenter() != null && !f.getProcessingCenter().isBlank()
                        && scopeCpc.equals(AuthorizationScopeService.Scope.canonicalProcessingCenter(f.getProcessingCenter()));
            }).collect(Collectors.toList());

            Set<String> pcFacilityLookupKeys = new HashSet<>();
            Set<String> pcFacilityCustomerKeys = new HashSet<>();
            for (LoanAccount f : ds.facilities) {
                if (f.getId() != null) pcFacilityLookupKeys.add(f.getId().trim().toUpperCase(Locale.ROOT));
                if (f.getLoanReference() != null) pcFacilityLookupKeys.add(f.getLoanReference().trim().toUpperCase(Locale.ROOT));
                if (f.getLineCode() != null) pcFacilityLookupKeys.add(f.getLineCode().trim().toUpperCase(Locale.ROOT));
                if (f.getAccountNumber() != null) pcFacilityLookupKeys.add(f.getAccountNumber().trim().toUpperCase(Locale.ROOT));
                if (f.getCustomerId() != null && !f.getCustomerId().isBlank()) {
                    String custKeyUpper = f.getCustomerId().trim().toUpperCase(Locale.ROOT);
                    pcFacilityCustomerKeys.add(custKeyUpper);
                    Customer cust = customerByKeyUpper.get(custKeyUpper);
                    if (cust != null) {
                        if (cust.getId() != null) pcFacilityCustomerKeys.add(cust.getId().trim().toUpperCase(Locale.ROOT));
                        if (cust.getCif() != null) pcFacilityCustomerKeys.add(cust.getCif().trim().toUpperCase(Locale.ROOT));
                    }
                }
            }
            Set<String> pcLinkedColKeys = new HashSet<>();
            for (LoanCollateralLink link : allLinks) {
                if (link.getStatus() != null && "RELEASED".equalsIgnoreCase(link.getStatus().trim())) continue;
                boolean facMatch = (link.getLoanAccountId() != null && pcFacilityLookupKeys.contains(link.getLoanAccountId().trim().toUpperCase(Locale.ROOT)))
                        || (link.getFacilityId() != null && pcFacilityLookupKeys.contains(link.getFacilityId().trim().toUpperCase(Locale.ROOT)));
                if (facMatch && link.getCollateralId() != null && !link.getCollateralId().isBlank()) {
                    pcLinkedColKeys.add(link.getCollateralId().trim().toUpperCase(Locale.ROOT));
                }
            }
            ds.collaterals = allCollaterals.stream().filter(c -> {
                String cBt = (c.getBankingType() != null && !c.getBankingType().isBlank())
                        ? c.getBankingType().trim()
                        : com.bank.cims.service.cbs.CbsMapper.resolveBankingTypeFromCif(c.getCustomerId());
                if (scope.effectiveBankingType != null && !scope.effectiveBankingType.equalsIgnoreCase("ALL")) {
                    if (!scope.effectiveBankingType.equalsIgnoreCase(cBt)) return false;
                } else if (scope.allowedBankingTypes != null && !scope.allowedBankingTypes.isEmpty()) {
                    if (scope.allowedBankingTypes.stream().noneMatch(bt -> bt.equalsIgnoreCase(cBt))) return false;
                }
                if (categoryFilter != null && !categoryFilter.equalsIgnoreCase("ALL")) {
                    boolean matchesCat = c.getCategory() != null && c.getCategory().equalsIgnoreCase(categoryFilter);
                    boolean matchesType = c.getType() != null && c.getType().equalsIgnoreCase(categoryFilter);
                    if (!matchesCat && !matchesType) return false;
                }
                boolean directMatch = c.getProcessingCenter() != null && !c.getProcessingCenter().isBlank()
                        && scopeCpc.equals(AuthorizationScopeService.Scope.canonicalProcessingCenter(c.getProcessingCenter()));
                boolean linkMatch = (c.getId() != null && pcLinkedColKeys.contains(c.getId().trim().toUpperCase(Locale.ROOT)))
                        || (c.getCode() != null && pcLinkedColKeys.contains(c.getCode().trim().toUpperCase(Locale.ROOT)));
                return directMatch || linkMatch;
            }).collect(Collectors.toList());

            for (Collateral c : ds.collaterals) {
                if (c.getId() != null) {
                    colIdentifierToId.put(c.getId(), c.getId());
                    colIdentifierToIdUpper.put(c.getId().trim().toUpperCase(Locale.ROOT), c.getId());
                    scopedCollateralIdentifiers.add(c.getId());
                }
                if (c.getCode() != null) {
                    colIdentifierToId.put(c.getCode(), c.getId());
                    colIdentifierToIdUpper.put(c.getCode().trim().toUpperCase(Locale.ROOT), c.getId());
                    scopedCollateralIdentifiers.add(c.getCode());
                }
                if (c.getCustomerId() != null) {
                    scopedCustomerIdentifiers.add(c.getCustomerId());
                    Customer cust = customerByKeyUpper.get(c.getCustomerId().trim().toUpperCase(Locale.ROOT));
                    if (cust != null) {
                        if (cust.getId() != null) scopedCustomerIdentifiers.add(cust.getId());
                        if (cust.getCif() != null) scopedCustomerIdentifiers.add(cust.getCif());
                    }
                }
            }
            for (LoanCollateralLink link : allLinks) {
                String canonColId = link.getCollateralId() != null
                        ? colIdentifierToIdUpper.get(link.getCollateralId().trim().toUpperCase(Locale.ROOT))
                        : null;
                if (canonColId != null) {
                    ds.linksByCollateralId.computeIfAbsent(canonColId, k -> new ArrayList<>()).add(link);
                }
                if (link.getFacilityId() != null) {
                    ds.linksByFacilityId.computeIfAbsent(link.getFacilityId(), k -> new ArrayList<>()).add(link);
                }
                if (link.getLoanAccountId() != null) {
                    ds.linksByFacilityId.computeIfAbsent(link.getLoanAccountId(), k -> new ArrayList<>()).add(link);
                }
            }
            ds.links = allLinks.stream().filter(l -> l.getCollateralId() != null && colIdentifierToIdUpper.containsKey(l.getCollateralId().trim().toUpperCase(Locale.ROOT))).collect(Collectors.toList());

            ds.customers = allCustomers.stream().filter(c ->
                    (c.getId() != null && pcFacilityCustomerKeys.contains(c.getId().trim().toUpperCase(Locale.ROOT)))
                    || (c.getCif() != null && pcFacilityCustomerKeys.contains(c.getCif().trim().toUpperCase(Locale.ROOT)))
            ).collect(Collectors.toList());
        } else {
        ds.collaterals = allCollaterals.stream().filter(c -> {
            String cBt = (c.getBankingType() != null && !c.getBankingType().isBlank())
                    ? c.getBankingType().trim()
                    : com.bank.cims.service.cbs.CbsMapper.resolveBankingTypeFromCif(c.getCustomerId());
            if (scope.effectiveBankingType != null && !scope.effectiveBankingType.equalsIgnoreCase("ALL")) {
                if (!scope.effectiveBankingType.equalsIgnoreCase(cBt)) return false;
            } else if (scope.allowedBankingTypes != null && !scope.allowedBankingTypes.isEmpty()) {
                if (scope.allowedBankingTypes.stream().noneMatch(bt -> bt.equalsIgnoreCase(cBt))) return false;
            }

            if (scope.effectiveSegment != null && !scope.effectiveSegment.equalsIgnoreCase("ALL")) {
                if (c.getOwningSegment() == null || c.getOwningSegment().isBlank() || !isSegmentMatch(c.getOwningSegment(), scope.effectiveSegment)) return false;
            } else if (!scope.allowedSegments.isEmpty()) {
                String seg = c.getOwningSegment();
                boolean crossSegmentAllowed = seg != null && "Cross-Segment".equalsIgnoreCase(seg.trim()) && scope.allowedSegments.size() > 1;
                if (!crossSegmentAllowed && (seg == null || seg.isBlank() || scope.allowedSegments.stream().noneMatch(s -> isSegmentMatch(s, seg)))) return false;
            }

            if (scope.effectiveDistrict != null && !scope.effectiveDistrict.equalsIgnoreCase("ALL")) {
                String colBranch = c.getBranch();
                String colDist = c.getDistrict();
                boolean branchOk = colBranch != null && !colBranch.isBlank() && isBranchInDistrict(colBranch, scope.effectiveDistrict);
                boolean distOk = colDist != null && !colDist.isBlank() && isSameDistrictName(colDist, scope.effectiveDistrict);
                if (!branchOk && !distOk) return false;
            }

            if (scope.effectiveBranch != null && !scope.effectiveBranch.equalsIgnoreCase("ALL")) {
                if (c.getBranch() == null || c.getBranch().isBlank() || !isSameBranch(c.getBranch(), scope.effectiveBranch)) return false;
            }

            // RM/RO/SRM/BRM portfolio scope: check actual portfolio assignment data, DO NOT equate to entire branch (§6)
            if (scope.portfolioOwner != null) {
                String uId = scope.user != null && scope.user.getId() != null ? scope.user.getId().toLowerCase() : "";
                String uName = scope.user != null && scope.user.getUsername() != null ? scope.user.getUsername().toLowerCase() : "";
                String uFull = scope.user != null && scope.user.getFullName() != null ? scope.user.getFullName().toLowerCase() : "";

                boolean matches = false;
                if (c.getMakerId() != null) {
                    String m = c.getMakerId().toLowerCase();
                    if (m.equals(uId) || m.equals(uName) || m.equals(uFull)) matches = true;
                }
                if (!matches && c.getCustomerId() != null) {
                    Customer cust = ds.customerByCif.get(c.getCustomerId());
                    if (cust != null && cust.getMakerId() != null) {
                        String cm = cust.getMakerId().toLowerCase();
                        if (cm.equals(uId) || cm.equals(uName) || cm.equals(uFull)) matches = true;
                    }
                }
                if (!matches) {
                    List<LoanCollateralLink> cLinks = null;
                    List<LoanCollateralLink> byId = c.getId() != null
                            ? raw.linksByColKeyUpper.get(c.getId().trim().toUpperCase(Locale.ROOT)) : null;
                    List<LoanCollateralLink> byCode = (c.getCode() != null && !c.getCode().equalsIgnoreCase(c.getId()))
                            ? raw.linksByColKeyUpper.get(c.getCode().trim().toUpperCase(Locale.ROOT)) : null;
                    if (byId != null && byCode != null) {
                        cLinks = new ArrayList<>(byId.size() + byCode.size());
                        cLinks.addAll(byId);
                        cLinks.addAll(byCode);
                    } else if (byId != null) {
                        cLinks = byId;
                    } else if (byCode != null) {
                        cLinks = byCode;
                    }
                    if (cLinks != null) {
                        for (LoanCollateralLink cl : cLinks) {
                            String fid = cl.getFacilityId() != null ? cl.getFacilityId() : cl.getLoanAccountId();
                            LoanAccount fac = ds.facilityById.get(fid);
                            if (fac != null && fac.getRmUserId() != null) {
                                String rm = fac.getRmUserId().toLowerCase();
                                if (rm.equals(uId) || rm.equals(uName) || rm.equals(uFull)) {
                                    matches = true;
                                    break;
                                }
                            }
                        }
                    }
                }
                if (!matches) return false;
            }

            if (categoryFilter != null && !categoryFilter.equalsIgnoreCase("ALL")) {
                boolean matchesCat = c.getCategory() != null && c.getCategory().equalsIgnoreCase(categoryFilter);
                boolean matchesType = c.getType() != null && c.getType().equalsIgnoreCase(categoryFilter);
                if (!matchesCat && !matchesType) return false;
            }

            return true;
        }).collect(Collectors.toList());

        for (Collateral c : ds.collaterals) {
            if (c.getId() != null) {
                colIdentifierToId.put(c.getId(), c.getId());
                scopedCollateralIdentifiers.add(c.getId());
            }
            if (c.getCode() != null) {
                colIdentifierToId.put(c.getCode(), c.getId());
                scopedCollateralIdentifiers.add(c.getCode());
            }
        }

        for (Collateral c : ds.collaterals) {
            if (c.getCustomerId() != null) {
                scopedCustomerIdentifiers.add(c.getCustomerId());
                Customer cust = ds.customerByCif.get(c.getCustomerId());
                if (cust != null) {
                    if (cust.getId() != null) scopedCustomerIdentifiers.add(cust.getId());
                    if (cust.getCif() != null) scopedCustomerIdentifiers.add(cust.getCif());
                }
            }
        }

        for (LoanCollateralLink link : allLinks) {
            String canonColId = colIdentifierToId.get(link.getCollateralId());
            if (canonColId != null) {
                ds.linksByCollateralId.computeIfAbsent(canonColId, k -> new ArrayList<>()).add(link);
            }
            if (link.getFacilityId() != null) {
                ds.linksByFacilityId.computeIfAbsent(link.getFacilityId(), k -> new ArrayList<>()).add(link);
            }
            if (link.getLoanAccountId() != null) {
                ds.linksByFacilityId.computeIfAbsent(link.getLoanAccountId(), k -> new ArrayList<>()).add(link);
            }
        }
        ds.links = allLinks.stream().filter(l -> l.getCollateralId() != null && colIdentifierToId.containsKey(l.getCollateralId())).collect(Collectors.toList());

        Set<String> linkedFacilityIds = ds.links.stream().map(l -> l.getFacilityId() != null ? l.getFacilityId() : l.getLoanAccountId()).filter(Objects::nonNull).collect(Collectors.toSet());
        ds.facilities = allFacilities.stream().filter(f -> {
            String fBt = (f.getBankingType() != null && !f.getBankingType().isBlank())
                    ? f.getBankingType().trim()
                    : com.bank.cims.service.cbs.CbsMapper.resolveBankingTypeFromCif(f.getCustomerId());
            if (scope.effectiveBankingType != null && !scope.effectiveBankingType.equalsIgnoreCase("ALL")) {
                if (!scope.effectiveBankingType.equalsIgnoreCase(fBt)) return false;
            } else if (scope.allowedBankingTypes != null && !scope.allowedBankingTypes.isEmpty()) {
                if (scope.allowedBankingTypes.stream().noneMatch(bt -> bt.equalsIgnoreCase(fBt))) return false;
            }

            if (scope.effectiveSegment != null && !scope.effectiveSegment.equalsIgnoreCase("ALL")) {
                if (f.getSegment() != null && !isSegmentMatch(f.getSegment(), scope.effectiveSegment)) return false;
            } else if (!scope.allowedSegments.isEmpty()) {
                if (f.getSegment() != null && scope.allowedSegments.stream().noneMatch(s -> isSegmentMatch(s, f.getSegment()))) return false;
            }

            if (scope.effectiveDistrict != null && !scope.effectiveDistrict.equalsIgnoreCase("ALL")) {
                String fBranch = f.getBranch();
                String fDist = f.getDistrict();
                boolean branchOk = fBranch != null && !fBranch.isBlank() && isBranchInDistrict(fBranch, scope.effectiveDistrict);
                boolean distOk = fDist != null && !fDist.isBlank() && isSameDistrictName(fDist, scope.effectiveDistrict);
                if (!branchOk && !distOk) return false;
            }

            if (scope.effectiveBranch != null && !scope.effectiveBranch.equalsIgnoreCase("ALL")) {
                if (f.getBranch() != null && !isSameBranch(f.getBranch(), scope.effectiveBranch)) return false;
            }

            if (scope.portfolioOwner != null) {
                String uId = scope.user != null && scope.user.getId() != null ? scope.user.getId().toLowerCase() : "";
                String uName = scope.user != null && scope.user.getUsername() != null ? scope.user.getUsername().toLowerCase() : "";
                String uFull = scope.user != null && scope.user.getFullName() != null ? scope.user.getFullName().toLowerCase() : "";

                boolean matches = false;
                if (f.getRmUserId() != null) {
                    String rm = f.getRmUserId().toLowerCase();
                    if (rm.equals(uId) || rm.equals(uName) || rm.equals(uFull)) matches = true;
                }
                if (!matches && f.getCustomerId() != null) {
                    Customer cust = ds.customerByCif.get(f.getCustomerId());
                    if (cust != null && cust.getMakerId() != null) {
                        String cm = cust.getMakerId().toLowerCase();
                        if (cm.equals(uId) || cm.equals(uName) || cm.equals(uFull)) matches = true;
                    }
                }
                if (!matches) {
                    if (linkedFacilityIds.contains(f.getId()) || (f.getLoanReference() != null && linkedFacilityIds.contains(f.getLoanReference()))) {
                        matches = true;
                    }
                }
                if (!matches) return false;
            }

            return true;
        }).collect(Collectors.toList());

        Set<String> facilityLookupKeys = new HashSet<>();
        Set<String> facilityCustomerKeys = new HashSet<>();
        for (LoanAccount f : ds.facilities) {
            if (f.getId() != null) facilityLookupKeys.add(f.getId().trim().toUpperCase(Locale.ROOT));
            if (f.getLoanReference() != null) facilityLookupKeys.add(f.getLoanReference().trim().toUpperCase(Locale.ROOT));
            if (f.getLineCode() != null) facilityLookupKeys.add(f.getLineCode().trim().toUpperCase(Locale.ROOT));
            if (f.getCustomerId() != null && !f.getCustomerId().isBlank()) {
                facilityCustomerKeys.add(f.getCustomerId().trim().toUpperCase(Locale.ROOT));
                Customer cust = ds.customerByCif.get(f.getCustomerId());
                if (cust != null) {
                    if (cust.getId() != null) facilityCustomerKeys.add(cust.getId().trim().toUpperCase(Locale.ROOT));
                    if (cust.getCif() != null) facilityCustomerKeys.add(cust.getCif().trim().toUpperCase(Locale.ROOT));
                }
            }
        }
        Set<String> facilityLinkedColKeys = new HashSet<>();
        for (LoanCollateralLink link : allLinks) {
            if (link.getStatus() != null && "RELEASED".equalsIgnoreCase(link.getStatus().trim())) continue;
            boolean facMatch = (link.getLoanAccountId() != null && facilityLookupKeys.contains(link.getLoanAccountId().trim().toUpperCase(Locale.ROOT)))
                    || (link.getFacilityId() != null && facilityLookupKeys.contains(link.getFacilityId().trim().toUpperCase(Locale.ROOT)));
            if (facMatch && link.getCollateralId() != null && !link.getCollateralId().isBlank()) {
                facilityLinkedColKeys.add(link.getCollateralId().trim().toUpperCase(Locale.ROOT));
            }
        }
        if (!facilityLinkedColKeys.isEmpty() || !facilityCustomerKeys.isEmpty()) {
            Set<String> existingColIds = ds.collaterals.stream()
                    .map(Collateral::getId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            for (Collateral c : allCollaterals) {
                if (c.getId() != null && existingColIds.contains(c.getId())) continue;
                if (categoryFilter != null && !categoryFilter.equalsIgnoreCase("ALL")) {
                    boolean matchesCat = c.getCategory() != null && c.getCategory().equalsIgnoreCase(categoryFilter);
                    boolean matchesType = c.getType() != null && c.getType().equalsIgnoreCase(categoryFilter);
                    if (!matchesCat && !matchesType) continue;
                }
                if (scope.effectiveBankingType != null && !scope.effectiveBankingType.equalsIgnoreCase("ALL")) {
                    String cBt = (c.getBankingType() != null && !c.getBankingType().isBlank())
                            ? c.getBankingType().trim()
                            : com.bank.cims.service.cbs.CbsMapper.resolveBankingTypeFromCif(c.getCustomerId());
                    if (!scope.effectiveBankingType.equalsIgnoreCase(cBt)) continue;
                }
                boolean linkedToFac = (c.getId() != null && facilityLinkedColKeys.contains(c.getId().trim().toUpperCase(Locale.ROOT)))
                        || (c.getCode() != null && facilityLinkedColKeys.contains(c.getCode().trim().toUpperCase(Locale.ROOT)));
                if (scope.effectiveSegment != null && !scope.effectiveSegment.equalsIgnoreCase("ALL")) {
                    boolean segBlank = c.getOwningSegment() == null || c.getOwningSegment().isBlank();
                    if (!(linkedToFac && segBlank) && (segBlank || !isSegmentMatch(c.getOwningSegment(), scope.effectiveSegment))) continue;
                }
                if (scope.effectiveDistrict != null && !scope.effectiveDistrict.equalsIgnoreCase("ALL")) {
                    boolean branchBlank = c.getBranch() == null || c.getBranch().isBlank();
                    boolean branchOk = !branchBlank && isBranchInDistrict(c.getBranch(), scope.effectiveDistrict);
                    boolean distOk = c.getDistrict() != null && !c.getDistrict().isBlank() && isSameDistrictName(c.getDistrict(), scope.effectiveDistrict);
                    if (!branchOk && !distOk && !(linkedToFac && branchBlank)) continue;
                }
                if (scope.effectiveBranch != null && !scope.effectiveBranch.equalsIgnoreCase("ALL")) {
                    boolean branchBlank = c.getBranch() == null || c.getBranch().isBlank();
                    if (!(linkedToFac && branchBlank) && (branchBlank || !isSameBranch(c.getBranch(), scope.effectiveBranch))) continue;
                }
                boolean ownedByFacCust = c.getCustomerId() != null && facilityCustomerKeys.contains(c.getCustomerId().trim().toUpperCase(Locale.ROOT));
                if (linkedToFac || ownedByFacCust) {
                    ds.collaterals.add(c);
                    if (c.getId() != null) {
                        existingColIds.add(c.getId());
                        colIdentifierToId.put(c.getId(), c.getId());
                        scopedCollateralIdentifiers.add(c.getId());
                    }
                    if (c.getCode() != null) {
                        colIdentifierToId.put(c.getCode(), c.getId());
                        scopedCollateralIdentifiers.add(c.getCode());
                    }
                    if (c.getCustomerId() != null) {
                        scopedCustomerIdentifiers.add(c.getCustomerId());
                        Customer cust = ds.customerByCif.get(c.getCustomerId());
                        if (cust != null) {
                            if (cust.getId() != null) scopedCustomerIdentifiers.add(cust.getId());
                            if (cust.getCif() != null) scopedCustomerIdentifiers.add(cust.getCif());
                        }
                    }
                }
            }
            ds.linksByCollateralId.clear();
            for (LoanCollateralLink link : allLinks) {
                String canonColId = colIdentifierToId.get(link.getCollateralId());
                if (canonColId != null) {
                    ds.linksByCollateralId.computeIfAbsent(canonColId, k -> new ArrayList<>()).add(link);
                }
            }
            ds.links = allLinks.stream().filter(l -> l.getCollateralId() != null && colIdentifierToId.containsKey(l.getCollateralId())).collect(Collectors.toList());
        }

        Set<String> allLoanCustomerKeys = raw.allLoanCustomerKeys;

        ds.customers = allCustomers.stream().filter(c -> {
            boolean inFacilityScope = (c.getId() != null && facilityCustomerKeys.contains(c.getId().trim().toUpperCase(Locale.ROOT)))
                    || (c.getCif() != null && facilityCustomerKeys.contains(c.getCif().trim().toUpperCase(Locale.ROOT)));
            if (inFacilityScope) return true;
            boolean hasAnyLoan = (c.getId() != null && allLoanCustomerKeys.contains(c.getId().trim().toUpperCase(Locale.ROOT)))
                    || (c.getCif() != null && allLoanCustomerKeys.contains(c.getCif().trim().toUpperCase(Locale.ROOT)));
            if (hasAnyLoan) return false;
            String custBt = (c.getBankingType() != null && !c.getBankingType().isBlank())
                    ? c.getBankingType().trim()
                    : com.bank.cims.service.cbs.CbsMapper.resolveBankingTypeFromCif(c.getCif());
            if (scope.effectiveBankingType != null && !scope.effectiveBankingType.equalsIgnoreCase("ALL")) {
                if (!scope.effectiveBankingType.equalsIgnoreCase(custBt)) return false;
            } else if (scope.allowedBankingTypes != null && !scope.allowedBankingTypes.isEmpty()) {
                if (scope.allowedBankingTypes.stream().noneMatch(bt -> bt.equalsIgnoreCase(custBt))) return false;
            }

            if (scope.effectiveSegment != null && !scope.effectiveSegment.equalsIgnoreCase("ALL")) {
                if (!customerMatchesSegment(c, scope.effectiveSegment, ds)) return false;
            } else if (!scope.allowedSegments.isEmpty()) {
                Set<String> custSegs = getCustomerEffectiveSegments(c, ds);
                if (!custSegs.isEmpty() && scope.allowedSegments.stream().noneMatch(s -> custSegs.stream().anyMatch(cs -> isSegmentMatch(s, cs)))) return false;
            }

            if (scope.effectiveDistrict != null && !scope.effectiveDistrict.equalsIgnoreCase("ALL")) {
                String cBranch = c.getBranch();
                if (cBranch != null && !isBranchInDistrict(cBranch, scope.effectiveDistrict)) return false;
            }

            if (scope.effectiveBranch != null && !scope.effectiveBranch.equalsIgnoreCase("ALL")) {
                if (c.getBranch() != null && !isSameBranch(c.getBranch(), scope.effectiveBranch)) return false;
            }

            if (scope.portfolioOwner != null) {
                String uId = scope.user != null && scope.user.getId() != null ? scope.user.getId().toLowerCase() : "";
                String uName = scope.user != null && scope.user.getUsername() != null ? scope.user.getUsername().toLowerCase() : "";
                String uFull = scope.user != null && scope.user.getFullName() != null ? scope.user.getFullName().toLowerCase() : "";

                boolean matches = false;
                if (c.getMakerId() != null) {
                    String cm = c.getMakerId().toLowerCase();
                    if (cm.equals(uId) || cm.equals(uName) || cm.equals(uFull)) matches = true;
                }
                if (!matches) {
                    if (c.getId() != null && scopedCustomerIdentifiers.contains(c.getId())) matches = true;
                    if (c.getCif() != null && scopedCustomerIdentifiers.contains(c.getCif())) matches = true;
                }
                if (!matches) return false;
            }

            return true;
        }).collect(Collectors.toList());
        } // end else (!processingCenterScoped)

        Set<String> scopedFacilityIds = ds.facilities.stream().map(LoanAccount::getId).filter(Objects::nonNull).collect(Collectors.toSet());
        ds.facilities.stream().map(LoanAccount::getLoanReference).filter(Objects::nonNull).forEach(scopedFacilityIds::add);

        Set<String> allScopedCustomerIds = ds.customers.stream().map(Customer::getId).filter(Objects::nonNull).collect(Collectors.toSet());
        ds.customers.stream().map(Customer::getCif).filter(Objects::nonNull).forEach(allScopedCustomerIds::add);

        Map<String, String> colIdentifierToIdLower = new HashMap<>();
        for (Map.Entry<String, String> e : colIdentifierToId.entrySet()) {
            if (e.getKey() != null) {
                colIdentifierToIdLower.put(e.getKey().trim().toLowerCase(Locale.ROOT), e.getValue());
            }
        }
        Set<String> seenPolicyIds = new HashSet<>();
        List<InsurancePolicy> scopedPolicies = new ArrayList<>();
        Map<String, Set<String>> policyMappedCollaterals = new HashMap<>();
        for (InsurancePolicy p : allPolicies) {
            if (p.getCollateralId() != null) {
                String canonColId = colIdentifierToId.get(p.getCollateralId());
                if (canonColId == null) {
                    canonColId = colIdentifierToIdLower.get(p.getCollateralId().trim().toLowerCase(Locale.ROOT));
                }
                if (canonColId != null) {
                    ds.policiesByCollateralId.computeIfAbsent(canonColId, k -> new ArrayList<>()).add(p);
                    policyMappedCollaterals.computeIfAbsent(p.getId(), k -> new HashSet<>()).add(canonColId);
                    if (p.getId() != null && seenPolicyIds.add(p.getId())) {
                        scopedPolicies.add(p);
                    }
                }
            }
        }
        if (raw.policyCollateralLinks != null && !raw.policyCollateralLinks.isEmpty()) {
            Map<String, InsurancePolicy> policyById = raw.policyById;
            for (PolicyCollateralLink pl : raw.policyCollateralLinks) {
                if (pl.getStatus() != null && ("Cancelled".equalsIgnoreCase(pl.getStatus()) || "Inactive".equalsIgnoreCase(pl.getStatus()))) {
                    continue;
                }
                String rawColId = pl.getCollateralId();
                if (rawColId == null || pl.getPolicyId() == null) continue;
                String canonColId = colIdentifierToId.get(rawColId);
                if (canonColId == null) {
                    canonColId = colIdentifierToIdLower.get(rawColId.trim().toLowerCase(Locale.ROOT));
                }
                InsurancePolicy p = policyById.get(pl.getPolicyId());
                if (canonColId != null && p != null) {
                    Set<String> colsForPol = policyMappedCollaterals.computeIfAbsent(p.getId(), k -> new HashSet<>());
                    if (colsForPol.add(canonColId)) {
                        ds.policiesByCollateralId.computeIfAbsent(canonColId, k -> new ArrayList<>()).add(p);
                    }
                    if (seenPolicyIds.add(p.getId())) {
                        scopedPolicies.add(p);
                    }
                }
            }
        }
        ds.policies = scopedPolicies;

        for (OwnershipDocument doc : allDocs) {
            String canonColId = colIdentifierToId.get(doc.getCollateralId());
            if (canonColId != null) {
                ds.documentsByCollateralId.computeIfAbsent(canonColId, k -> new ArrayList<>()).add(doc);
            }
        }
        ds.documents = allDocs.stream().filter(d -> d.getCollateralId() != null && colIdentifierToId.containsKey(d.getCollateralId())).collect(Collectors.toList());

        Set<String> scopedColIdsUpper = scopedCollateralIdentifiers.stream()
                .filter(Objects::nonNull).map(s -> s.trim().toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
        Set<String> scopedCustIdsUpper = allScopedCustomerIds.stream()
                .filter(Objects::nonNull).map(s -> s.trim().toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
        Set<String> scopedFacIdsUpper = scopedFacilityIds.stream()
                .filter(Objects::nonNull).map(s -> s.trim().toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
        ds.exceptions = allExceptions.stream().filter(e -> {
            if (e.getEntityId() != null) {
                String eid = e.getEntityId().trim().toUpperCase(Locale.ROOT);
                if (scopedColIdsUpper.contains(eid) || scopedCustIdsUpper.contains(eid) || scopedFacIdsUpper.contains(eid)) return true;
            }
            if (e.getCollateralId() != null && scopedColIdsUpper.contains(e.getCollateralId().trim().toUpperCase(Locale.ROOT))) return true;
            if (e.getCustomerId() != null && scopedCustIdsUpper.contains(e.getCustomerId().trim().toUpperCase(Locale.ROOT))) return true;
            if (e.getFacilityId() != null && scopedFacIdsUpper.contains(e.getFacilityId().trim().toUpperCase(Locale.ROOT))) return true;
            return false;
        }).collect(Collectors.toList());

        // STRICT TASK SCOPING (Fixes previous leak): tasks must match scoped entity IDs or be explicitly assigned to user's branch
        ds.tasks = allTasks.stream().filter(t -> {
            if (t.getEntityId() != null) {
                if (scopedCollateralIdentifiers.contains(t.getEntityId())) return true;
                if (scopedFacilityIds.contains(t.getEntityId())) return true;
                if (allScopedCustomerIds.contains(t.getEntityId())) return true;
            }
            if (scope.effectiveProcessingCenter != null && !scope.effectiveProcessingCenter.isBlank()) {
                return false;
            }
            if (scope.effectiveBranch != null) {
                // If the user is branch-scoped, only tasks whose entity belongs to their branch are permitted
                return false;
            }
            return scope.isBankWide();
        }).collect(Collectors.toList());

        Map<String, Collateral> collateralByKeyUpper = new HashMap<>(Math.max(16, ds.collaterals.size() * 2));
        for (Collateral c : ds.collaterals) {
            if (c.getId() != null && !c.getId().isBlank()) {
                collateralByKeyUpper.putIfAbsent(c.getId().trim().toUpperCase(Locale.ROOT), c);
            }
            if (c.getCode() != null && !c.getCode().isBlank()) {
                collateralByKeyUpper.putIfAbsent(c.getCode().trim().toUpperCase(Locale.ROOT), c);
            }
        }
        ds.collateralByKeyUpper = collateralByKeyUpper;

        if (dashboardCacheEnabled && dsKey != null) {
            datasetCache.put(dsKey, new CachedValue<>(ds, DASHBOARD_CACHE_TTL_MS));
        }
        return ds;
    }

    public EffectiveInsuranceService.CollateralProtectionResult getOrEvaluateCollateral(ScopedDataset ds, Collateral c) {
        return getOrEvaluateCollateral(c, ds);
    }

    public EffectiveInsuranceService.CollateralProtectionResult getOrEvaluateCollateral(Collateral c, ScopedDataset ds) {
        if (c == null || c.getId() == null) return new EffectiveInsuranceService.CollateralProtectionResult();
        return ds.evaluationsByCollateralId.computeIfAbsent(c.getId(), id -> {
            List<LoanAccount> linkedFacs = ds.linksByCollateralId.getOrDefault(id, Collections.emptyList()).stream()
                    .map(l -> ds.facilityById.get(l.getFacilityId() != null ? l.getFacilityId() : l.getLoanAccountId()))
                    .filter(Objects::nonNull).toList();
            List<InsurancePolicy> pols = ds.policiesByCollateralId.getOrDefault(id, Collections.emptyList());
            return effectiveInsuranceService.evaluateCollateral(
                    c,
                    ds.linksByCollateralId.getOrDefault(id, Collections.emptyList()),
                    linkedFacs,
                    pols,
                    ds.currentDate != null ? ds.currentDate : getCurrentSystemDate(),
                    ds.linksByFacilityId
            );
        });
    }

    public ScopeBannerDto buildScopeBanner(ResolvedScope scope) {
        ScopeBannerDto b = new ScopeBannerDto();
        b.setAuthorizedRole(scope.role);
        b.setScopeLevel(scope.scopeLevel);
        b.setSegment(scope.effectiveSegment != null ? scope.effectiveSegment : "All Segments (Bank-Wide)");
        b.setAvailableSegments(scope.allowedSegments);
        b.setDistrict(scope.effectiveDistrict != null ? scope.effectiveDistrict : "All Districts");
        b.setBranch(scope.effectiveBranch != null ? scope.effectiveBranch : "All Branches");
        b.setPortfolioOwner(scope.portfolioOwner);
        b.setLockedSegment(scope.lockedSegment);
        b.setLockedDistrict(scope.lockedDistrict);
        b.setLockedBranch(scope.lockedBranch);

        StringBuilder disp = new StringBuilder();
        if (scope.isBankWide() && scope.effectiveSegment == null && scope.effectiveDistrict == null && scope.effectiveBranch == null) {
            disp.append("BANK-WIDE");
        } else {
            disp.append(scope.effectiveSegment != null ? scope.effectiveSegment : "Bank-Wide");
            if (scope.effectiveDistrict != null) disp.append(" → ").append(scope.effectiveDistrict);
            if (scope.effectiveBranch != null) disp.append(" → ").append(scope.effectiveBranch);
            if (scope.portfolioOwner != null) disp.append(" → My Portfolio (").append(scope.portfolioOwner).append(")");
        }
        b.setDisplayScope(disp.toString());
        b.setServerDate(getCurrentSystemDate().format(DATE_FMT));
        b.setAsOfDate(getCurrentSystemDate().format(DATE_FMT));
        b.setLastRefresh(LocalDateTime.now().format(DISPLAY_DT_FMT));

        // CBS sync freshness (§6: Never fabricate CBS freshness)
        Map<String, String> freshness = getCbsDataFreshness();
        b.setCbsSyncStatus(freshness.getOrDefault("status", "Not Available"));
        b.setCbsLastSyncedAt(freshness.get("lastSyncedAt"));
        b.setCbsFreshnessMessage(freshness.getOrDefault("message", "No successful CBS synchronization recorded"));

        // Scope boundary description
        if (scope.effectiveProcessingCenter != null && !scope.effectiveProcessingCenter.isBlank()) {
            String cpcLabel = AuthorizationScopeService.Scope.processingCenterDisplayName(scope.effectiveProcessingCenter);
            b.setSegment(cpcLabel);
            b.setDisplayScope(cpcLabel);
            b.setScopeBoundaryDescription(scope.role + " | " + cpcLabel);
            b.setScopedBranchesCount(1);
            b.setAuthorizedBranchesCount(1);
        } else if ("BRMGR".equalsIgnoreCase(scope.role)) {
            b.setScopeBoundaryDescription("Branch Manager | " + scope.effectiveBranch + " | All Operating Segments");
            b.setScopedBranchesCount(1);
            b.setAuthorizedBranchesCount(1);
        } else if ("DISTDIR".equalsIgnoreCase(scope.role)) {
            b.setScopeBoundaryDescription("District Director | " + scope.effectiveDistrict + " | All Assigned Branches");
            long distBrnCount = branchRepository.findAll().stream().filter(br -> isBranchInDistrict(br.getName(), scope.effectiveDistrict) && !"DistrictOffice".equalsIgnoreCase(br.getType())).count();
            b.setScopedBranchesCount(distBrnCount);
            b.setAuthorizedBranchesCount(distBrnCount);
        } else if ("HODEPT".equalsIgnoreCase(scope.role)) {
            b.setScopeBoundaryDescription("Head Office Department | Segment: " + scope.effectiveSegment + " | Bank-Wide Districts");
            b.setScopedBranchesCount(branchRepository.count());
            b.setAuthorizedBranchesCount(branchRepository.count());
        } else {
            b.setScopeBoundaryDescription("Executive / Senior Management | Bank-Wide Oversight");
            b.setScopedBranchesCount(branchRepository.count());
            b.setAuthorizedBranchesCount(branchRepository.count());
        }

        return b;
    }

    private Map<String, String> getCbsDataFreshness() {
        Map<String, String> freshness = new HashMap<>();
        try {
            List<CbsSyncLog> logs = cbsSyncLogRepository.findAll();
            Optional<CbsSyncLog> latestSuccess = logs.stream()
                    .filter(l -> l.getTimestamp() != null && l.getResult() != null && (l.getResult().equalsIgnoreCase("SUCCESS") || l.getResult().equalsIgnoreCase("SYNCED") || l.getResult().equalsIgnoreCase("COMPLETED")))
                    .max(Comparator.comparing(CbsSyncLog::getTimestamp));
            if (latestSuccess.isPresent() && latestSuccess.get().getTimestamp() != null) {
                String ts = latestSuccess.get().getTimestamp();
                freshness.put("lastSyncedAt", ts);
                freshness.put("status", "Synced");
                freshness.put("message", "Last successful CBS sync: " + ts);
            } else {
                freshness.put("status", "Not synchronized");
                freshness.put("lastSyncedAt", null);
                freshness.put("message", "Not synchronized — CBS data unavailable");
            }
        } catch (Exception e) {
            freshness.put("status", "Not synchronized");
            freshness.put("lastSyncedAt", null);
            freshness.put("message", "Not synchronized — CBS data unavailable");
        }
        return freshness;
    }

    /**
     * Primary summary KPI computation. Grounded in EffectiveInsuranceService.
     * Separates bank-wide branch count from authorized/scoped branch count.
     */
    public DashboardSummaryDto getSummary(String userId, String segment, String district, String branch, String category, String status, String expiry) {
        String key = buildCacheKey(userId, segment, district, branch, category, status, expiry);
        CachedValue<DashboardSummaryDto> cached = dashboardCacheEnabled ? summaryCache.get(key) : null;
        if (cached != null && cached.isValid()) {
            return cached.value;
        }
        ResolvedScope scope = resolveUserScope(userId, segment, district, branch);
        ScopedDataset ds = loadScopedDataset(scope, category, status, expiry);
        DashboardSummaryDto result = computeSummary(ds, scope);
        if (dashboardCacheEnabled) {
            summaryCache.put(key, new CachedValue<>(result, DASHBOARD_CACHE_TTL_MS));
        }
        return result;
    }

    public DashboardSummaryDto computeSummary(ScopedDataset ds, ResolvedScope scope) {
        DashboardSummaryDto dto = new DashboardSummaryDto();
        dto.setScopeBanner(buildScopeBanner(scope));

        BigDecimal totalExposure = ds.facilities.stream()
                .map(f -> BigDecimal.valueOf(f.getOutstandingBalance()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        dto.setTotalOutstandingExposure(totalExposure);

        BigDecimal totalMarketValue = ds.collaterals.stream()
                .map(c -> BigDecimal.valueOf(c.getValuationAmount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        dto.setTotalCollateralMarketValue(totalMarketValue);

        BigDecimal totalNetSecurity = BigDecimal.ZERO;
        BigDecimal totalAllocatedSecured = BigDecimal.ZERO;
        BigDecimal totalRequiredInsurance = BigDecimal.ZERO;
        BigDecimal totalValidActiveInsurance = BigDecimal.ZERO;
        BigDecimal totalInsuranceGap = BigDecimal.ZERO;

        long uninsuredCount = 0;
        BigDecimal uninsuredMarketValue = BigDecimal.ZERO;
        long underinsuredCount = 0;
        BigDecimal underinsuredGap = BigDecimal.ZERO;
        long adequateCount = 0;

        long insuranceRequiredCollateralsCount = 0;
        long adequatelyInsuredCollateralsCount = 0;

        for (Collateral c : ds.collaterals) {
            EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(c, ds);

            totalNetSecurity = totalNetSecurity.add(BigDecimal.valueOf(eval.netSecurityValue));
            totalAllocatedSecured = totalAllocatedSecured.add(BigDecimal.valueOf(eval.totalAllocatedSecuredExposure));
            totalRequiredInsurance = totalRequiredInsurance.add(BigDecimal.valueOf(eval.insuranceRequired));
            totalValidActiveInsurance = totalValidActiveInsurance.add(BigDecimal.valueOf(eval.effectiveInsurance));
            totalInsuranceGap = totalInsuranceGap.add(BigDecimal.valueOf(eval.insuranceGap));

            boolean requiresInsurance = eval.isMandatory || eval.insuranceRequired > 0;
            if (requiresInsurance) {
                insuranceRequiredCollateralsCount++;
            }

            if ("Uninsured".equalsIgnoreCase(eval.adequacyStatus)) {
                uninsuredCount++;
                uninsuredMarketValue = uninsuredMarketValue.add(BigDecimal.valueOf(eval.marketValue));
            } else if ("Underinsured".equalsIgnoreCase(eval.adequacyStatus)) {
                underinsuredCount++;
                underinsuredGap = underinsuredGap.add(BigDecimal.valueOf(eval.insuranceGap));
            } else if ("Adequate".equalsIgnoreCase(eval.adequacyStatus)) {
                adequateCount++;
                if (requiresInsurance) {
                    adequatelyInsuredCollateralsCount++;
                }
            }
        }

        dto.setTotalNetSecurityValue(totalNetSecurity);
        dto.setTotalAllocatedSecuredExposure(totalAllocatedSecured);
        dto.setTotalInsuranceRequired(totalRequiredInsurance);
        dto.setTotalValidActiveInsurance(totalValidActiveInsurance);
        dto.setTotalInsuranceGap(totalInsuranceGap);
        dto.setMinimumCoverageAdequacyPct(configurationService.getMinimumCoverageAdequacyPct());

        dto.setUninsuredCollateralsCount(uninsuredCount);
        dto.setUninsuredCollateralsMarketValue(uninsuredMarketValue);
        dto.setUnderinsuredCollateralsCount(underinsuredCount);
        dto.setUnderinsuredCollateralsGap(underinsuredGap);
        dto.setAdequatelyInsuredCollateralsCount(adequateCount);
        dto.setInsuranceRequiredCollateralsCount(insuranceRequiredCollateralsCount);

        // Insurance Compliance Rate:
        // (Number of insurance-required collateral records that are adequately insured ÷ Total number of insurance-required collateral records) × 100
        double complianceRate = insuranceRequiredCollateralsCount > 0
                ? ((double) adequatelyInsuredCollateralsCount / insuranceRequiredCollateralsCount) * 100.0
                : 100.0;
        double roundedCompliance = Math.round(complianceRate * 10.0) / 10.0;
        dto.setInsuranceCoveragePct(roundedCompliance);
        dto.setInsuranceComplianceRate(roundedCompliance);

        // Authoritative policy categorization (§3: Replaced policies excluded from expired risks)
        EffectiveInsuranceService.PolicyCategorizationResult polCat = effectiveInsuranceService.categorizePolicies(
                ds.policies, ds.currentDate, configurationService.getPolicyExpiringStatusDays()
        );

        dto.setExpiredPoliciesCount(polCat.expiredPolicies.size());
        dto.setPoliciesDueWithin7DaysCount(polCat.dueWithin7DaysPolicies.size());
        dto.setPoliciesExpiringWithin30Days(polCat.expiring30DaysPolicies.size());

        // Operational & Governance KPIs (§10 Tier 4)
        long renewalsInProgress = ds.tasks.stream().filter(t -> t.getActionType() != null && t.getActionType().toUpperCase().contains("RENEWAL") && !"Completed".equalsIgnoreCase(t.getStatus()) && !"Approved".equalsIgnoreCase(t.getStatus())).count();
        if (renewalsInProgress == 0) {
            renewalsInProgress = ds.policies.stream().filter(p -> "Renewal In Progress".equalsIgnoreCase(p.getStatus()) || "Pending Renewal".equalsIgnoreCase(p.getStatus())).count();
        }
        dto.setRenewalsInProgressCount(renewalsInProgress);

        dto.setOpenExceptionsCount(ds.exceptions.stream().filter(e -> !"Resolved".equalsIgnoreCase(e.getStatus())).count());
        dto.setPendingApprovalsCount(ds.tasks.stream().filter(t -> "Pending".equalsIgnoreCase(t.getStatus())).count());
        dto.setReturnedTasksCount(ds.tasks.stream().filter(t -> "Returned".equalsIgnoreCase(t.getStatus())).count());
        dto.setActiveCollateralsCount(ds.collaterals.stream().filter(c -> !"Released".equalsIgnoreCase(c.getStatus()) && !"Closed".equalsIgnoreCase(c.getStatus())).count());

        dto.setTotalCustomersCount(ds.customers.size());
        dto.setTotalFacilitiesCount(ds.facilities.size());

        // Scope-aware branch counts
        long totalBranches;
        if (scope.isBankWide()) {
            totalBranches = branchRepository.count();
        } else if (scope.effectiveProcessingCenter != null && !scope.effectiveProcessingCenter.isBlank()) {
            long distinctBranches = ds.facilities.stream()
                    .map(LoanAccount::getBranch)
                    .filter(br -> br != null && !br.isBlank())
                    .map(br -> br.trim().toUpperCase(Locale.ROOT))
                    .distinct()
                    .count();
            totalBranches = Math.max(distinctBranches, 1);
        } else if (scope.effectiveDistrict != null) {
            totalBranches = branchRepository.findAll().stream()
                    .filter(b -> isBranchInDistrict(b.getName(), scope.effectiveDistrict) && !"DistrictOffice".equalsIgnoreCase(b.getType()))
                    .count();
        } else if (scope.effectiveBranch != null) {
            totalBranches = 1;
        } else {
            totalBranches = branchRepository.count();
        }
        dto.setTotalBranchesCount(totalBranches);
        dto.setScopedBranchesCount(totalBranches);
        dto.setAuthorizedBranchesCount(scope.allowedBranches.isEmpty() ? branchRepository.count() : scope.allowedBranches.size());

        // Objective Documentation Health metrics via MandatoryDocumentRule evaluation (§33)
        long docCompleteCollaterals = 0;
        long docMissingCollaterals = 0;
        long docExpiredCount = 0;
        long docExpiringCount = 0;
        long warningDays = configurationService.getDocumentExpiryWarningDays();
        if (warningDays <= 0) warningDays = 30;

        List<MandatoryDocumentRule> allRules = mandatoryDocumentRuleRepository.findAll();
        Map<String, List<MandatoryDocumentRule>> rulesByProfile = new HashMap<>();
        for (Collateral c : ds.collaterals) {
            String profileKey = (c.getCategory() != null ? c.getCategory() : "") + "|"
                    + (c.getType() != null ? c.getType() : "") + "|"
                    + (c.getOwningSegment() != null ? c.getOwningSegment() : "");
            List<MandatoryDocumentRule> rules = rulesByProfile.computeIfAbsent(profileKey, k ->
                    validationService.resolveApplicableDocumentRules(c, allRules).stream()
                            .filter(MandatoryDocumentRule::isMandatory)
                            .toList());
            if (rules.isEmpty()) {
                continue;
            }
            List<OwnershipDocument> colDocs = ds.documentsByCollateralId.getOrDefault(c.getId(), Collections.emptyList());
            if (colDocs.isEmpty()) {
                docMissingCollaterals++;
                continue;
            }
            boolean allRulesSatisfied = true;
            for (MandatoryDocumentRule r : rules) {
                Optional<OwnershipDocument> docOpt = colDocs.stream()
                        .filter(d -> !"Archived".equalsIgnoreCase(d.getStatus()) && !"Rejected".equalsIgnoreCase(d.getVerificationStatus()) &&
                                     d.getStoragePath() != null && !d.getStoragePath().isBlank() &&
                                     (validationService.docTypeMatches(r.getDocumentType(), d.getType()) ||
                                      validationService.docTypeMatches(r.getDocumentType(), d.getName())))
                        .findFirst();
                if (docOpt.isPresent()) {
                    OwnershipDocument d = docOpt.get();
                    LocalDate exp = parseDate(d.getExpiryDate());
                    if (exp != null && exp.isBefore(ds.currentDate)) {
                        docExpiredCount++;
                        allRulesSatisfied = false;
                    } else if (exp != null && ChronoUnit.DAYS.between(ds.currentDate, exp) <= warningDays) {
                        docExpiringCount++;
                    }
                } else {
                    allRulesSatisfied = false;
                }
            }
            if (allRulesSatisfied) {
                docCompleteCollaterals++;
            } else {
                docMissingCollaterals++;
            }
        }

        dto.setMandatoryDocumentsCompleteCount(docCompleteCollaterals);
        dto.setMissingMandatoryDocumentsCount(docMissingCollaterals);
        dto.setExpiredDocumentsCount(docExpiredCount);
        dto.setExpiringDocumentsCount(docExpiringCount);

        dto.setOverrideCount(ds.tasks.stream().filter(t -> t.getActionType() != null && t.getActionType().contains("OVERRIDE")).count());

        // Actual Insurer Exposure from active valid policies (§14: Separate actual exposure from configured limit)
        Map<String, Double> insurerShares = new HashMap<>();
        for (InsurancePolicy p : polCat.activeValidPolicies) {
            String ins = p.getInsurerName() != null && !p.getInsurerName().isBlank() ? p.getInsurerName().trim() : "Other Insurer";
            insurerShares.put(ins, insurerShares.getOrDefault(ins, 0.0) + p.getInsuredAmount());
        }
        double maxInsurerAmount = 0.0;
        String topInsurerName = "";
        for (Map.Entry<String, Double> entry : insurerShares.entrySet()) {
            if (entry.getValue() > maxInsurerAmount) {
                maxInsurerAmount = entry.getValue();
                topInsurerName = entry.getKey();
            }
        }
        double topInsurerSharePct = totalValidActiveInsurance.compareTo(BigDecimal.ZERO) > 0
                ? (maxInsurerAmount / totalValidActiveInsurance.doubleValue()) * 100.0
                : 0.0;
        dto.setActualTopInsurerExposurePct(Math.round(topInsurerSharePct * 10.0) / 10.0);
        dto.setActualTopInsurerName(topInsurerName);
        dto.setConfiguredInsurerConcentrationLimitPct(configurationService.getMaxInsurerConcentrationPct());
        dto.setInsurerConcentrationMaxPct(configurationService.getMaxInsurerConcentrationPct());

        dto.setSystemDate(ds.currentDate.format(DATE_FMT));
        dto.setLastRefreshTimestamp(LocalDateTime.now().format(DISPLAY_DT_FMT));

        return dto;
    }

    public List<String> getCanonicalSegments() {
        List<String> segs = businessSegmentRepository.findAll().stream()
                .filter(BusinessSegment::isActive)
                .map(BusinessSegment::getName)
                .filter(Objects::nonNull)
                .filter(name -> !name.toUpperCase().contains("IFB") && !name.toUpperCase().contains("INTEREST-FREE"))
                .distinct()
                .toList();
        if (segs.isEmpty()) {
            return List.of("Corporate Banking", "MSME Banking", "Retail Banking");
        }
        return segs;
    }

    /**
     * Computes a dynamic 12-month longitudinal portfolio and protection timeline.
     * Evaluates actual loan booking/maturity dates, policy effective/expiry dates,
     * and monthly protection inflows vs runoff outflows without requiring manual snapshots.
     */
    public List<Map<String, Object>> computePortfolioTimeline(ScopedDataset ds) {
        List<Map<String, Object>> timeline = new ArrayList<>();
        LocalDate baseDate = ds.currentDate != null ? ds.currentDate : getCurrentSystemDate();
        DateTimeFormatter monthFmt = DateTimeFormatter.ofPattern("MMM yyyy");
        DateTimeFormatter keyFmt = DateTimeFormatter.ofPattern("yyyy-MM");

        double baseReqIns = 0.0;
        for (Collateral c : ds.collaterals) {
            baseReqIns += getOrEvaluateCollateral(ds, c).insuranceRequired;
        }

        for (int i = -6; i <= 5; i++) {
            LocalDate monthRef = baseDate.plusMonths(i);
            LocalDate startOfMonth = monthRef.withDayOfMonth(1);
            LocalDate endOfMonth = monthRef.withDayOfMonth(monthRef.lengthOfMonth());
            String monthKey = monthRef.format(keyFmt);
            String monthLabel = monthRef.format(monthFmt);

            boolean isHistorical = monthRef.isBefore(baseDate.withDayOfMonth(1));
            boolean isCurrent = monthRef.getYear() == baseDate.getYear() && monthRef.getMonth() == baseDate.getMonth();
            boolean isProjected = monthRef.isAfter(baseDate.withDayOfMonth(1));

            // Loans active in this month
            double activeExp = 0.0;
            for (LoanAccount f : ds.facilities) {
                LocalDate disb = parseDate(f.getLineStartDate());
                if (disb == null) disb = parseDate(f.getMakerDtStamp());
                if (disb == null || !disb.isAfter(endOfMonth)) {
                    LocalDate mat = parseDate(f.getLineExpiryDate());
                    if (mat == null || !mat.isBefore(startOfMonth)) {
                        activeExp += f.getOutstandingBalance();
                    }
                }
            }

            // Policies incepted and expiring in this month
            long inceptedCount = 0;
            double inceptedAmt = 0.0;
            long expiringCount = 0;
            double expiringAmt = 0.0;
            double activeProt = 0.0;

            for (InsurancePolicy p : ds.policies) {
                if ("C".equalsIgnoreCase(p.getRecordStat()) || "U".equalsIgnoreCase(p.getAuthStat())) continue;
                String pStat = p.getStatus() != null ? p.getStatus().trim() : "";
                if ("Cancelled".equalsIgnoreCase(pStat) || "Closed".equalsIgnoreCase(pStat)
                        || "Draft".equalsIgnoreCase(pStat) || "Rejected".equalsIgnoreCase(pStat)
                        || "Renewed".equalsIgnoreCase(pStat) || "Replaced".equalsIgnoreCase(pStat)
                        || pStat.toLowerCase(Locale.ROOT).contains("pending")) {
                    continue;
                }
                LocalDate eff = parseDate(p.getEffectiveDate());
                LocalDate exp = parseDate(p.getExpiryDate());
                double amt = p.getInsuredAmount();

                if (eff != null && eff.getYear() == monthRef.getYear() && eff.getMonth() == monthRef.getMonth()) {
                    inceptedCount++;
                    inceptedAmt += amt;
                }
                if (exp != null && exp.getYear() == monthRef.getYear() && exp.getMonth() == monthRef.getMonth()) {
                    expiringCount++;
                    expiringAmt += amt;
                }

                // Active in this month
                if (eff != null && !eff.isAfter(endOfMonth)) {
                    if (exp != null && !exp.isBefore(startOfMonth)) {
                        activeProt += amt;
                    }
                }
            }

            // Required insurance for collaterals (pre-computed once outside monthly loop)
            double reqIns = baseReqIns;

            double gap = Math.max(0, reqIns - activeProt);
            double covPct = reqIns > 0 ? (activeProt / reqIns) * 100.0 : 100.0;

            Map<String, Object> point = new LinkedHashMap<>();
            point.put("monthKey", monthKey);
            point.put("month", monthLabel);
            point.put("monthLabel", monthLabel);
            point.put("isHistorical", isHistorical);
            point.put("isCurrent", isCurrent);
            point.put("isProjected", isProjected);
            point.put("activeExposure", Math.round(activeExp * 100.0) / 100.0);
            point.put("activeProtection", Math.round(activeProt * 100.0) / 100.0);
            point.put("insuranceRequired", Math.round(reqIns * 100.0) / 100.0);
            point.put("protectionGap", Math.round(gap * 100.0) / 100.0);
            point.put("coveragePct", Math.round(covPct * 10.0) / 10.0);
            point.put("policiesIncepted", inceptedCount);
            point.put("inceptedAmount", Math.round(inceptedAmt * 100.0) / 100.0);
            point.put("policiesExpiring", expiringCount);
            point.put("expiringAmount", Math.round(expiringAmt * 100.0) / 100.0);
            point.put("netProtectionFlow", Math.round((inceptedAmt - expiringAmt) * 100.0) / 100.0);
            timeline.add(point);
        }
        return timeline;
    }

    public DashboardChartDataDto getCharts(String userId, String segment, String district, String branch, String category, String status, String expiry) {
        String key = buildCacheKey(userId, segment, district, branch, category, status, expiry);
        CachedValue<DashboardChartDataDto> cached = dashboardCacheEnabled ? chartsCache.get(key) : null;
        if (cached != null && cached.isValid()) {
            return cached.value;
        }
        ResolvedScope scope = resolveUserScope(userId, segment, district, branch);
        ScopedDataset ds = loadScopedDataset(scope, category, status, expiry);
        DashboardChartDataDto charts = computeCharts(ds, scope);
        chartsCache.put(key, new CachedValue<>(charts, DASHBOARD_CACHE_TTL_MS));
        return charts;
    }

    public DashboardChartDataDto computeCharts(ScopedDataset ds, ResolvedScope scope) {
        DashboardChartDataDto charts = new DashboardChartDataDto();

        // 1. Exposure vs Protection by Segment (§15 Chart 2: Outstanding Exposure, Insurance Requirement, Active Valid Insurance)
        List<Map<String, Object>> exposureVsProtection = new ArrayList<>();
        List<String> segs = getCanonicalSegments();

        for (String seg : segs) {
            double segExp = ds.facilities.stream().filter(f -> isSegmentMatch(seg, f.getSegment())).mapToDouble(LoanAccount::getOutstandingBalance).sum();
            List<Collateral> segCols = ds.collaterals.stream().filter(c -> isSegmentMatch(seg, c.getOwningSegment())).toList();
            double segVal = segCols.stream().mapToDouble(Collateral::getValuationAmount).sum();
            double segAct = 0.0;
            double segReq = 0.0;
            double segAllocExp = 0.0;
            long segReqCount = 0;
            long segAdequateCount = 0;
            for (Collateral c : segCols) {
                EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(c, ds);
                segAct += eval.effectiveInsurance;
                segReq += eval.insuranceRequired;
                segAllocExp += eval.totalAllocatedSecuredExposure;

                boolean requiresInsurance = eval.isMandatory || eval.insuranceRequired > 0;
                if (requiresInsurance) {
                    segReqCount++;
                    if ("Adequate".equalsIgnoreCase(eval.adequacyStatus)) {
                        segAdequateCount++;
                    }
                }
            }
            double segGap = Math.max(0, segReq - segAct);
            double segComp = segReqCount > 0 ? ((double) segAdequateCount / segReqCount) * 100.0 : 100.0;

            Map<String, Object> item = new HashMap<>();
            item.put("category", seg.replace(" Banking", "").replace(" (IFB)", ""));
            item.put("segment", seg);
            item.put("collateralValue", segVal);
            item.put("exposure", segExp);
            item.put("allocatedSecuredExposure", segAllocExp);
            item.put("insuranceRequired", segReq);
            item.put("activeInsurance", segAct);
            item.put("insuredCoverage", segAct);
            item.put("gap", segGap);
            item.put("coveragePct", Math.round(segComp * 10.0) / 10.0);
            exposureVsProtection.add(item);
        }
        charts.setExposureVsProtection(exposureVsProtection);

        // 2. Compliance Donut (§14 Chart 1: Donut with Adequate, Underinsured, Uninsured - Expired NOT in Underinsured)
        long adequate = 0;
        double adequateVal = 0.0;
        long underinsured = 0;
        double underinsuredGap = 0.0;
        long uninsured = 0;
        double uninsuredVal = 0.0;
        for (Collateral c : ds.collaterals) {
            EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(c, ds);
            if ("Uninsured".equalsIgnoreCase(eval.adequacyStatus)) {
                uninsured++;
                uninsuredVal += eval.marketValue;
            } else if ("Underinsured".equalsIgnoreCase(eval.adequacyStatus)) {
                underinsured++;
                underinsuredGap += eval.insuranceGap;
            } else {
                adequate++;
                adequateVal += eval.marketValue;
            }
        }
        long totalMonitored = adequate + underinsured + uninsured;
        charts.setComplianceDonut(List.of(
                Map.of("name", "Adequately Insured", "value", adequate, "count", adequate, "pct", totalMonitored > 0 ? Math.round((double) adequate / totalMonitored * 1000.0) / 10.0 : 0.0, "marketValue", adequateVal, "gap", 0.0, "color", "#059669"),
                Map.of("name", "Underinsured Gap", "value", underinsured, "count", underinsured, "pct", totalMonitored > 0 ? Math.round((double) underinsured / totalMonitored * 1000.0) / 10.0 : 0.0, "marketValue", 0.0, "gap", underinsuredGap, "color", "#D97706"),
                Map.of("name", "Uninsured Assets", "value", uninsured, "count", uninsured, "pct", totalMonitored > 0 ? Math.round((double) uninsured / totalMonitored * 1000.0) / 10.0 : 0.0, "marketValue", uninsuredVal, "gap", uninsuredVal, "color", "#DC2626")
        ));

        // 3. Category Distribution (§19 Chart 6: Driven by active CollateralTaxonomy)
        Map<String, Double> catVal = new HashMap<>();
        Map<String, Integer> catCount = new HashMap<>();
        Map<String, Double> catExp = new HashMap<>();
        Map<String, Double> catReq = new HashMap<>();
        Map<String, Double> catAct = new HashMap<>();

        for (Collateral c : ds.collaterals) {
            String cat = c.getCategory() != null && !c.getCategory().isBlank() ? c.getCategory() : "Other";
            catVal.put(cat, catVal.getOrDefault(cat, 0.0) + c.getValuationAmount());
            catCount.put(cat, catCount.getOrDefault(cat, 0) + 1);

            EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(c, ds);
            catExp.put(cat, catExp.getOrDefault(cat, 0.0) + eval.totalAllocatedSecuredExposure);
            catReq.put(cat, catReq.getOrDefault(cat, 0.0) + eval.insuranceRequired);
            catAct.put(cat, catAct.getOrDefault(cat, 0.0) + eval.effectiveInsurance);
        }
        List<Map<String, Object>> catList = new ArrayList<>();
        catVal.forEach((k, v) -> {
            Map<String, Object> m = new HashMap<>();
            m.put("category", k);
            m.put("name", k);
            m.put("value", catCount.getOrDefault(k, 1));
            m.put("count", catCount.getOrDefault(k, 1));
            m.put("marketValue", v);
            m.put("collateralValue", v);
            m.put("exposure", catExp.getOrDefault(k, 0.0));
            m.put("insuranceRequired", catReq.getOrDefault(k, 0.0));
            m.put("activeInsurance", catAct.getOrDefault(k, 0.0));
            double gap = Math.max(0, catReq.getOrDefault(k, 0.0) - catAct.getOrDefault(k, 0.0));
            m.put("gap", gap);
            catList.add(m);
        });
        charts.setCollateralCategoryDistribution(catList);

        // 4. Collateral Type Exposure (§20 Chart 7)
        Map<String, Double> typeExp = new HashMap<>();
        Map<String, Double> typeVal = new HashMap<>();
        Map<String, Double> typeReq = new HashMap<>();
        Map<String, Double> typeAct = new HashMap<>();
        Map<String, Integer> typeCount = new HashMap<>();

        for (Collateral c : ds.collaterals) {
            String tp = c.getType() != null && !c.getType().isBlank() ? c.getType() : (c.getCategory() != null ? c.getCategory() : "Other");
            typeCount.put(tp, typeCount.getOrDefault(tp, 0) + 1);
            typeVal.put(tp, typeVal.getOrDefault(tp, 0.0) + c.getValuationAmount());

            EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(c, ds);
            typeExp.put(tp, typeExp.getOrDefault(tp, 0.0) + eval.totalAllocatedSecuredExposure);
            typeReq.put(tp, typeReq.getOrDefault(tp, 0.0) + eval.insuranceRequired);
            typeAct.put(tp, typeAct.getOrDefault(tp, 0.0) + eval.effectiveInsurance);
        }
        List<Map<String, Object>> typeList = new ArrayList<>();
        typeVal.forEach((tp, val) -> {
            Map<String, Object> m = new HashMap<>();
            m.put("type", tp);
            m.put("name", tp);
            m.put("collateralType", tp);
            m.put("count", typeCount.getOrDefault(tp, 1));
            m.put("collateralValue", val);
            m.put("marketValue", val);
            m.put("exposure", typeExp.getOrDefault(tp, 0.0));
            double req = typeReq.getOrDefault(tp, 0.0);
            double act = typeAct.getOrDefault(tp, 0.0);
            m.put("insuranceRequired", req);
            m.put("activeInsurance", act);
            m.put("insuranceGap", Math.max(0, req - act));
            m.put("coveragePct", req > 0 ? Math.round((act / req) * 1000.0) / 10.0 : 100.0);
            typeList.add(m);
        });
        typeList.sort((a, b) -> Double.compare(((Number) b.get("exposure")).doubleValue(), ((Number) a.get("exposure")).doubleValue()));
        charts.setCollateralTypeExposure(typeList);

        // 5. Expiry Pipeline (§17 Chart 4: Authoritative policy lifecycle; superseded excluded)
        EffectiveInsuranceService.PolicyCategorizationResult chartPolCat = effectiveInsuranceService.categorizePolicies(
                ds.policies, ds.currentDate, 90
        );
        long expOverdue = chartPolCat.expiredPolicies.size();
        double amtOverdue = chartPolCat.expiredPolicies.stream().mapToDouble(InsurancePolicy::getInsuredAmount).sum();
        long exp0_7 = 0, exp8_15 = 0, exp16_30 = 0, exp31_60 = 0, exp61_90 = 0, expOver90 = 0;
        double amt0_7 = 0.0, amt8_15 = 0.0, amt16_30 = 0.0, amt31_60 = 0.0, amt61_90 = 0.0, amtOver90 = 0.0;
        for (InsurancePolicy p : chartPolCat.activeValidPolicies) {
            LocalDate exp = parseDate(p.getExpiryDate());
            if (exp == null) continue;
            double amt = p.getInsuredAmount();
            long days = ChronoUnit.DAYS.between(ds.currentDate, exp);
            if (days <= 7) {
                exp0_7++;
                amt0_7 += amt;
            } else if (days <= 15) {
                exp8_15++;
                amt8_15 += amt;
            } else if (days <= 30) {
                exp16_30++;
                amt16_30 += amt;
            } else if (days <= 60) {
                exp31_60++;
                amt31_60 += amt;
            } else if (days <= 90) {
                exp61_90++;
                amt61_90 += amt;
            } else {
                expOver90++;
                amtOver90 += amt;
            }
        }
        charts.setExpiryPipeline(List.of(
                Map.of("bucket", "Expired / Overdue", "range", "Expired / Overdue", "count", expOverdue, "amount", amtOverdue, "color", "#DC2626"),
                Map.of("bucket", "0-7 Days", "range", "0-7 Days", "count", exp0_7, "amount", amt0_7, "color", "#EF4444"),
                Map.of("bucket", "8-15 Days", "range", "8-15 Days", "count", exp8_15, "amount", amt8_15, "color", "#F59E0B"),
                Map.of("bucket", "16-30 Days", "range", "16-30 Days", "count", exp16_30, "amount", amt16_30, "color", "#EAB308"),
                Map.of("bucket", "31-60 Days", "range", "31-60 Days", "count", exp31_60, "amount", amt31_60, "color", "#3B82F6"),
                Map.of("bucket", "61-90 Days", "range", "61-90 Days", "count", exp61_90, "amount", amt61_90, "color", "#6366F1"),
                Map.of("bucket", ">90 Days", "range", ">90 Days", "count", expOver90, "amount", amtOver90, "color", "#10B981")
        ));

        // 6. Insurance Company Exposure (§18 Chart 5: Actual Active Insurance by Insurer)
        Map<String, Double> insurerAct = new HashMap<>();
        Map<String, Integer> insurerPols = new HashMap<>();
        Map<String, Integer> insurerExpiring = new HashMap<>();
        for (InsurancePolicy p : chartPolCat.activeValidPolicies) {
            String pStat = p.getStatus() != null ? p.getStatus().trim() : "";
            if ("Active".equalsIgnoreCase(pStat) || "Approved".equalsIgnoreCase(pStat)
                    || "Expiring".equalsIgnoreCase(pStat) || "Expiring Soon".equalsIgnoreCase(pStat)) {
                String ins = p.getInsurerName() != null && !p.getInsurerName().isBlank() ? p.getInsurerName().trim() : "Other Insurer";
                insurerAct.put(ins, insurerAct.getOrDefault(ins, 0.0) + p.getInsuredAmount());
                insurerPols.put(ins, insurerPols.getOrDefault(ins, 0) + 1);

                LocalDate exp = parseDate(p.getExpiryDate());
                if (exp != null) {
                    long days = ChronoUnit.DAYS.between(ds.currentDate, exp);
                    if (days >= 0 && days <= 30) {
                        insurerExpiring.put(ins, insurerExpiring.getOrDefault(ins, 0) + 1);
                    }
                }
            }
        }
        double totalValidActive = insurerAct.values().stream().mapToDouble(Double::doubleValue).sum();
        double configuredConcentrationLimit = configurationService.getMaxInsurerConcentrationPct();

        List<Map<String, Object>> insurerList = new ArrayList<>();
        for (Map.Entry<String, Double> e : insurerAct.entrySet()) {
            Map<String, Object> m = new HashMap<>();
            m.put("insurer", e.getKey());
            m.put("insurerName", e.getKey());
            m.put("activeInsurance", e.getValue());
            double sharePct = totalValidActive > 0 ? (e.getValue() / totalValidActive) * 100.0 : 0.0;
            m.put("portfolioSharePct", Math.round(sharePct * 10.0) / 10.0);
            m.put("policyCount", insurerPols.getOrDefault(e.getKey(), 1));
            m.put("expiringPolicyCount", insurerExpiring.getOrDefault(e.getKey(), 0));
            m.put("configuredLimit", configuredConcentrationLimit);
            m.put("isConcentrationRisk", sharePct > configuredConcentrationLimit);
            insurerList.add(m);
        }
        insurerList.sort((a, b) -> Double.compare(((Number) b.get("activeInsurance")).doubleValue(), ((Number) a.get("activeInsurance")).doubleValue()));
        charts.setInsurerExposure(insurerList);

        // 7. Policy Ageing (§21 Chart 8: currentDate - effectiveDate in days)
        long ageUnder90 = 0, age90_180 = 0, age180_365 = 0, age1_2y = 0, ageOver2y = 0;
        double amtAgeUnder90 = 0, amtAge90_180 = 0, amtAge180_365 = 0, amtAge1_2y = 0, amtAgeOver2y = 0;
        long totalAgeDays = 0;
        long maxAgeDays = 0;
        int policyCountForAge = 0;

        for (InsurancePolicy p : ds.policies) {
            if ("C".equalsIgnoreCase(p.getRecordStat()) || "U".equalsIgnoreCase(p.getAuthStat())) continue;
            String pStat = p.getStatus() != null ? p.getStatus().trim() : "";
            if (!"Active".equalsIgnoreCase(pStat) && !"Approved".equalsIgnoreCase(pStat)
                    && !"Expiring".equalsIgnoreCase(pStat) && !"Expiring Soon".equalsIgnoreCase(pStat)) continue;
            LocalDate eff = parseDate(p.getEffectiveDate());
            if (eff == null) continue;
            long ageDays = Math.max(0, ChronoUnit.DAYS.between(eff, ds.currentDate));
            totalAgeDays += ageDays;
            if (ageDays > maxAgeDays) maxAgeDays = ageDays;
            policyCountForAge++;

            double amt = p.getInsuredAmount();
            if (ageDays < 90) {
                ageUnder90++;
                amtAgeUnder90 += amt;
            } else if (ageDays <= 180) {
                age90_180++;
                amtAge90_180 += amt;
            } else if (ageDays <= 365) {
                age180_365++;
                amtAge180_365 += amt;
            } else if (ageDays <= 730) {
                age1_2y++;
                amtAge1_2y += amt;
            } else {
                ageOver2y++;
                amtAgeOver2y += amt;
            }
        }
        double avgAge = policyCountForAge > 0 ? (double) totalAgeDays / policyCountForAge : 0.0;
        charts.setPolicyAgeing(List.of(
                Map.of("ageBucket", "< 90 Days", "policyCount", ageUnder90, "insuredAmount", amtAgeUnder90, "averageAgeDays", Math.round(avgAge), "oldestPolicyDays", maxAgeDays),
                Map.of("ageBucket", "90 - 180 Days", "policyCount", age90_180, "insuredAmount", amtAge90_180, "averageAgeDays", Math.round(avgAge), "oldestPolicyDays", maxAgeDays),
                Map.of("ageBucket", "180 - 365 Days", "policyCount", age180_365, "insuredAmount", amtAge180_365, "averageAgeDays", Math.round(avgAge), "oldestPolicyDays", maxAgeDays),
                Map.of("ageBucket", "1 - 2 Years", "policyCount", age1_2y, "insuredAmount", amtAge1_2y, "averageAgeDays", Math.round(avgAge), "oldestPolicyDays", maxAgeDays),
                Map.of("ageBucket", "> 2 Years", "policyCount", ageOver2y, "insuredAmount", amtAgeOver2y, "averageAgeDays", Math.round(avgAge), "oldestPolicyDays", maxAgeDays)
        ));

        // 8. District Ranking (Dynamic from configured data — single-pass grouping)
        List<Map<String, Object>> districtRanking = new ArrayList<>();
        Set<String> allDists = new LinkedHashSet<>();
        List<Branch> allBranchesForDist = branchRepository.findAll();
        Map<String, String> branchIdToName = new HashMap<>(allBranchesForDist.size() * 2);
        for (Branch b : allBranchesForDist) {
            if (b.getId() != null && b.getName() != null) branchIdToName.put(b.getId(), b.getName());
            if (b.getName() != null && ("DistrictOffice".equalsIgnoreCase(b.getType()) || (b.getCode() != null && b.getCode().startsWith("DIST-")))) {
                allDists.add(b.getName());
            }
        }
        districtHierarchyRepository.findAll().stream()
                .map(DistrictHierarchy::getDistrictName)
                .filter(Objects::nonNull)
                .forEach(allDists::add);
        if (allDists.isEmpty()) {
            for (Branch b : allBranchesForDist) {
                if (b.getParentDistrictId() != null) {
                    String dn = branchIdToName.get(b.getParentDistrictId());
                    if (dn != null) allDists.add(dn);
                }
            }
        }
        Map<String, List<Collateral>> colsByDistrict = new HashMap<>();
        ensureOrgHierarchyCache();
        for (Collateral c : ds.collaterals) {
            String br = c.getBranch();
            if (br == null || br.isBlank()) continue;
            String resolvedDist = resolveDistrictForBranch(br);
            if (resolvedDist != null) {
                colsByDistrict.computeIfAbsent(resolvedDist, k -> new ArrayList<>()).add(c);
            } else {
                for (String dist : allDists) {
                    if (isBranchInDistrict(br, dist)) {
                        colsByDistrict.computeIfAbsent(dist, k -> new ArrayList<>()).add(c);
                        break;
                    }
                }
            }
        }

        for (String dist : allDists) {
            List<Collateral> dCols = colsByDistrict.get(dist);
            if (dCols == null || dCols.isEmpty()) continue;
            double dExp = 0.0, dGap = 0.0, dReq = 0.0, dAct = 0.0;
            long dReqCount = 0;
            long dAdequateCount = 0;
            for (Collateral c : dCols) {
                EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(c, ds);
                dExp += eval.totalAllocatedSecuredExposure;
                dReq += eval.insuranceRequired;
                dAct += eval.effectiveInsurance;
                dGap += eval.insuranceGap;

                boolean requiresInsurance = eval.isMandatory || eval.insuranceRequired > 0;
                if (requiresInsurance) {
                    dReqCount++;
                    if ("Adequate".equalsIgnoreCase(eval.adequacyStatus)) {
                        dAdequateCount++;
                    }
                }
            }
            double compPct = dReqCount > 0 ? ((double) dAdequateCount / dReqCount) * 100.0 : 100.0;
            Map<String, Object> dm = new HashMap<>();
            dm.put("district", dist);
            dm.put("districtName", dist);
            dm.put("exposure", dExp);
            dm.put("insuranceRequired", dReq);
            dm.put("activeInsurance", dAct);
            dm.put("insuranceGap", dGap);
            dm.put("compliancePct", Math.round(compPct * 10.0) / 10.0);
            dm.put("collateralCount", dCols.size());
            districtRanking.add(dm);
        }
        districtRanking.sort((a, b) -> Double.compare(((Number) b.get("insuranceGap")).doubleValue(), ((Number) a.get("insuranceGap")).doubleValue()));
        charts.setDistrictRanking(districtRanking);

        // 9. Branch Ranking
        List<Map<String, Object>> branchRanking = new ArrayList<>();
        Map<String, List<Collateral>> colsByBranch = ds.collaterals.stream().filter(c -> c.getBranch() != null).collect(Collectors.groupingBy(Collateral::getBranch));
        for (Map.Entry<String, List<Collateral>> entry : colsByBranch.entrySet()) {
            double bVal = 0.0, bReq = 0.0, bAct = 0.0, bGap = 0.0, bExp = 0.0;
            long bReqCount = 0;
            long bAdequateCount = 0;
            for (Collateral c : entry.getValue()) {
                bVal += c.getValuationAmount();
                EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(c, ds);
                bExp += eval.totalAllocatedSecuredExposure;
                bReq += eval.insuranceRequired;
                bAct += eval.effectiveInsurance;
                bGap += eval.insuranceGap;

                boolean requiresInsurance = eval.isMandatory || eval.insuranceRequired > 0;
                if (requiresInsurance) {
                    bReqCount++;
                    if ("Adequate".equalsIgnoreCase(eval.adequacyStatus)) {
                        bAdequateCount++;
                    }
                }
            }
            double bComp = bReqCount > 0 ? ((double) bAdequateCount / bReqCount) * 100.0 : 100.0;
            Map<String, Object> bm = new HashMap<>();
            bm.put("branch", entry.getKey());
            bm.put("collateralValue", bVal);
            bm.put("exposure", bExp);
            bm.put("insuranceRequired", bReq);
            bm.put("insuredAmount", bAct);
            bm.put("activeInsurance", bAct);
            bm.put("insuranceGap", bGap);
            bm.put("compliancePct", Math.round(bComp * 10.0) / 10.0);
            branchRanking.add(bm);
        }
        branchRanking.sort((a, b) -> Double.compare(((Number) b.get("insuranceGap")).doubleValue(), ((Number) a.get("insuranceGap")).doubleValue()));
        charts.setBranchRanking(branchRanking);

        // 10. Documentation Health (§33: Rule-based evaluation)
        long docCompleteCollaterals = 0;
        long docMissingCollaterals = 0;
        long docExpiredCount = 0;
        long docExpiringCount = 0;
        long notEvaluatedCollaterals = 0;
        long warningDays = configurationService.getDocumentExpiryWarningDays();
        if (warningDays <= 0) warningDays = 30;

        List<MandatoryDocumentRule> allRulesForChart = mandatoryDocumentRuleRepository.findAll();
        Map<String, List<MandatoryDocumentRule>> chartRulesByProfile = new HashMap<>();
        for (Collateral c : ds.collaterals) {
            String profileKey = (c.getCategory() != null ? c.getCategory() : "") + "|"
                    + (c.getType() != null ? c.getType() : "") + "|"
                    + (c.getOwningSegment() != null ? c.getOwningSegment() : "");
            List<MandatoryDocumentRule> rules = chartRulesByProfile.computeIfAbsent(profileKey, k ->
                    validationService.resolveApplicableDocumentRules(c, allRulesForChart).stream()
                            .filter(MandatoryDocumentRule::isMandatory)
                            .toList());
            if (rules.isEmpty()) {
                notEvaluatedCollaterals++;
                continue;
            }
            List<OwnershipDocument> colDocs = ds.documentsByCollateralId.getOrDefault(c.getId(), Collections.emptyList());
            if (colDocs.isEmpty()) {
                docMissingCollaterals++;
                continue;
            }
            boolean allRulesSatisfied = true;
            for (MandatoryDocumentRule r : rules) {
                Optional<OwnershipDocument> docOpt = colDocs.stream()
                        .filter(d -> !"Archived".equalsIgnoreCase(d.getStatus()) && !"Rejected".equalsIgnoreCase(d.getVerificationStatus()) &&
                                     d.getStoragePath() != null && !d.getStoragePath().isBlank() &&
                                     (validationService.docTypeMatches(r.getDocumentType(), d.getType()) ||
                                      validationService.docTypeMatches(r.getDocumentType(), d.getName())))
                        .findFirst();
                if (docOpt.isPresent()) {
                    OwnershipDocument d = docOpt.get();
                    LocalDate exp = parseDate(d.getExpiryDate());
                    if (exp != null && exp.isBefore(ds.currentDate)) {
                        docExpiredCount++;
                        allRulesSatisfied = false;
                    } else if (exp != null && ChronoUnit.DAYS.between(ds.currentDate, exp) <= warningDays) {
                        docExpiringCount++;
                    }
                } else {
                    allRulesSatisfied = false;
                }
            }
            if (allRulesSatisfied) {
                docCompleteCollaterals++;
            } else {
                docMissingCollaterals++;
            }
        }
        List<Map<String, Object>> docHealthList = new ArrayList<>(List.of(
                Map.of("name", "Mandatory Complete", "value", docCompleteCollaterals, "count", docCompleteCollaterals, "color", "#059669"),
                Map.of("name", "Missing Mandatory", "value", docMissingCollaterals, "count", docMissingCollaterals, "color", "#DC2626"),
                Map.of("name", "Expired Documents", "value", docExpiredCount, "count", docExpiredCount, "color", "#D97706"),
                Map.of("name", "Expiring Soon", "value", docExpiringCount, "count", docExpiringCount, "color", "#2563EB")
        ));
        if (notEvaluatedCollaterals > 0) {
            docHealthList.add(Map.of("name", "Not Evaluated", "value", notEvaluatedCollaterals, "count", notEvaluatedCollaterals, "color", "#94A3B8"));
        }
        charts.setDocumentationHealth(docHealthList);

        // 11. Workflow Funnel / Workload (§24 Chart 11)
        Map<String, Long> taskStatusCount = ds.tasks.stream().collect(Collectors.groupingBy(WorkflowTask::getStatus, Collectors.counting()));
        List<Map<String, Object>> wfList = new ArrayList<>();
        taskStatusCount.forEach((k, v) -> wfList.add(Map.of("status", k, "count", v)));
        charts.setWorkflowFunnel(wfList);

        // 12. Ownership Distribution
        Map<String, Long> ownerCounts = ds.collaterals.stream().collect(Collectors.groupingBy(c -> c.getOwnershipType() != null ? c.getOwnershipType() : "Primary Borrower", Collectors.counting()));
        List<Map<String, Object>> ownerList = new ArrayList<>();
        ownerCounts.forEach((k, v) -> ownerList.add(Map.of("ownershipType", k, "count", v)));
        charts.setOwnershipDistribution(ownerList);

        // 13. Top Insurance Gaps (§16 Chart 3: Sorted largest gap first)
        List<EffectiveInsuranceService.CollateralProtectionResult> evals = new ArrayList<>(ds.collaterals.size());
        for (Collateral c : ds.collaterals) {
            evals.add(getOrEvaluateCollateral(c, ds));
        }
        evals.sort((a, b) -> Double.compare(b.insuranceGap, a.insuranceGap));
        List<Map<String, Object>> topGaps = new ArrayList<>();
        for (int i = 0; i < Math.min(10, evals.size()); i++) {
            EffectiveInsuranceService.CollateralProtectionResult ev = evals.get(i);
            Collateral c = ev.collateralId != null ? ds.collateralByKeyUpper.get(ev.collateralId.trim().toUpperCase(Locale.ROOT)) : null;
            Customer cust = c != null ? ds.customerByCif.get(c.getCustomerId()) : null;
            Map<String, Object> tg = new HashMap<>();
            tg.put("collateralCode", ev.collateralCode);
            tg.put("customerName", cust != null ? cust.getName() : "Customer");
            tg.put("cif", c != null ? c.getCustomerId() : "");
            tg.put("branch", c != null ? c.getBranch() : "");
            tg.put("requiredInsurance", ev.insuranceRequired);
            tg.put("activeInsurance", ev.effectiveInsurance);
            tg.put("insuranceGap", ev.insuranceGap);
            topGaps.add(tg);
        }
        charts.setTopInsuranceGaps(topGaps);

        // 14. RM Compliance Analysis (§23 Chart 10)
        Map<String, List<Collateral>> colsByRm = new HashMap<>();
        for (Collateral c : ds.collaterals) {
            String rm = "Unassigned";
            List<LoanCollateralLink> links = ds.linksByCollateralId.getOrDefault(c.getId(), Collections.emptyList());
            for (LoanCollateralLink l : links) {
                LoanAccount fac = ds.facilityById.get(l.getFacilityId() != null ? l.getFacilityId() : l.getLoanAccountId());
                if (fac != null && fac.getRmUserId() != null && !fac.getRmUserId().isBlank()) {
                    rm = fac.getRmUserId();
                    break;
                }
            }
            if ("Unassigned".equalsIgnoreCase(rm) && c.getMakerId() != null && !c.getMakerId().isBlank()) {
                rm = c.getMakerId();
            }
            colsByRm.computeIfAbsent(rm, k -> new ArrayList<>()).add(c);
        }

        List<Map<String, Object>> rmList = new ArrayList<>();
        for (Map.Entry<String, List<Collateral>> entry : colsByRm.entrySet()) {
            double rmVal = 0.0, rmExp = 0.0, rmReq = 0.0, rmAct = 0.0;
            long rmReqCount = 0;
            long rmAdequateCount = 0;
            Set<String> rmCusts = new HashSet<>();
            for (Collateral c : entry.getValue()) {
                rmVal += c.getValuationAmount();
                if (c.getCustomerId() != null) rmCusts.add(c.getCustomerId());
                EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(c, ds);
                rmExp += eval.totalAllocatedSecuredExposure;
                rmReq += eval.insuranceRequired;
                rmAct += eval.effectiveInsurance;

                boolean requiresInsurance = eval.isMandatory || eval.insuranceRequired > 0;
                if (requiresInsurance) {
                    rmReqCount++;
                    if ("Adequate".equalsIgnoreCase(eval.adequacyStatus)) {
                        rmAdequateCount++;
                    }
                }
            }
            double rmComp = rmReqCount > 0 ? ((double) rmAdequateCount / rmReqCount) * 100.0 : 100.0;
            Map<String, Object> rmM = new HashMap<>();
            rmM.put("rmName", entry.getKey());
            rmM.put("officer", entry.getKey());
            rmM.put("collateralCount", entry.getValue().size());
            rmM.put("customerCount", rmCusts.size());
            rmM.put("collateralValue", rmVal);
            rmM.put("exposure", rmExp);
            rmM.put("insuranceRequired", rmReq);
            rmM.put("activeInsurance", rmAct);
            rmM.put("insuranceGap", Math.max(0, rmReq - rmAct));
            rmM.put("coveragePct", Math.round(rmComp * 10.0) / 10.0);
            rmList.add(rmM);
        }
        rmList.sort((a, b) -> Double.compare(((Number) b.get("insuranceGap")).doubleValue(), ((Number) a.get("insuranceGap")).doubleValue()));
        charts.setRmCompliance(rmList);

        // 15. Genuine Historical Snapshots Check (§5 & §27: renders ONLY if >= 2 genuine snapshots exist)
        String scopeLevel = scope.scopeLevel != null ? scope.scopeLevel : "BANK";
        String scopeId = scope.effectiveBranch != null ? scope.effectiveBranch : (scope.effectiveDistrict != null ? scope.effectiveDistrict : (scope.effectiveSegment != null ? scope.effectiveSegment : "ALL"));
        String histUserId = scope.user != null ? scope.user.getUsername() : null;
        Map<String, Object> histResult = getHistoricalSnapshots(scopeLevel, scopeId, histUserId);
        Boolean hasSufficient = (Boolean) histResult.getOrDefault("hasSufficientData", false);
        if (Boolean.TRUE.equals(hasSufficient)) {
            @SuppressWarnings("unchecked")
            List<DashboardSnapshot> snaps = (List<DashboardSnapshot>) histResult.get("snapshots");
            charts.setHistoricalSnapshots(snaps.stream().map(s -> {
                Map<String, Object> sm = new HashMap<>();
                sm.put("snapshotDate", s.getSnapshotDate());
                sm.put("totalExposure", s.getTotalExposure());
                sm.put("activeInsurance", s.getActiveInsurance());
                sm.put("insuranceGap", s.getInsuranceGap());
                sm.put("coveragePercentage", s.getCoveragePercentage());
                sm.put("snapshotType", "Actual Snapshot");
                return sm;
            }).toList());
            charts.setHistoricalDataMessage((String) histResult.get("message"));
        } else {
            charts.setHistoricalSnapshots(Collections.emptyList());
            charts.setHistoricalDataMessage((String) histResult.getOrDefault("message", "Historical data not yet available — genuine stored snapshots required."));
        }

        charts.setPortfolioTimeline(computePortfolioTimeline(ds));
        return charts;
    }

    public List<DashboardPortfolioRowDto> getPortfolio(String userId, String segment, String district, String branch, String category, String status, String expiry) {
        String pCacheKey = "PORT|" + buildCacheKey(userId, segment, district, branch, category, status, expiry);
        CachedValue<List<DashboardPortfolioRowDto>> cachedPort = dashboardCacheEnabled ? portfolioCache.get(pCacheKey) : null;
        if (cachedPort != null && cachedPort.isValid()) {
            return cachedPort.value;
        }
        ResolvedScope scope = resolveUserScope(userId, segment, district, branch);
        ScopedDataset ds = loadScopedDataset(scope, category, status, expiry);

        List<DashboardPortfolioRowDto> rows = new ArrayList<>(ds.collaterals.size());
        for (Collateral c : ds.collaterals) {
            Customer cust = ds.customerByCif.get(c.getCustomerId());
            List<LoanCollateralLink> links = ds.linksByCollateralId.getOrDefault(c.getId(), Collections.emptyList());
            List<InsurancePolicy> pols = ds.policiesByCollateralId.getOrDefault(c.getId(), Collections.emptyList());
            List<OwnershipDocument> docs = ds.documentsByCollateralId.getOrDefault(c.getId(), Collections.emptyList());

            List<LoanAccount> linkedFacs = links.isEmpty() ? Collections.emptyList() : links.stream()
                    .map(l -> ds.facilityById.get(l.getFacilityId() != null ? l.getFacilityId() : l.getLoanAccountId()))
                    .filter(Objects::nonNull)
                    .toList();

            EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(c, ds);

            DashboardPortfolioRowDto row = new DashboardPortfolioRowDto();
            row.setCollateralId(c.getId());
            row.setCollateralCode(c.getCode());
            row.setCollateralDescription(c.getDescription());
            row.setCollateralCategory(c.getCategory());
            row.setCollateralType(c.getType() != null ? c.getType() : c.getCategory());
            row.setCustomerId(c.getCustomerId());
            row.setCustomerName(cust != null ? cust.getName() : c.getCustomerId());
            row.setCif(cust != null ? cust.getCif() : c.getCustomerId());
            row.setSegment(c.getOwningSegment() != null ? c.getOwningSegment() : (scope.effectiveSegment != null ? scope.effectiveSegment : "Unassigned"));
            row.setBranch(c.getBranch() != null ? c.getBranch() : (scope.effectiveBranch != null ? scope.effectiveBranch : "Unassigned"));
            row.setDistrict(resolveDistrictForBranch(c.getBranch()));
            String officer = !linkedFacs.isEmpty() && linkedFacs.get(0).getRmUserId() != null
                    ? linkedFacs.get(0).getRmUserId()
                    : (cust != null && cust.getMakerId() != null ? cust.getMakerId() : "Relationship Officer");
            row.setRmName(officer);
            row.setRoName(officer);

            if (!linkedFacs.isEmpty()) {
                LoanAccount f1 = linkedFacs.get(0);
                row.setFacilityId(f1.getId());
                row.setFacilityRef(f1.getLoanReference() != null ? f1.getLoanReference() : f1.getId());
                row.setFacilityType(f1.getFacilityType());
            }

            double primaryFacExposure = !linkedFacs.isEmpty()
                    ? linkedFacs.get(0).getOutstandingBalance()
                    : 0.0;
            row.setFacilityOutstandingExposure(BigDecimal.valueOf(primaryFacExposure));
            row.setAllocatedExposure(BigDecimal.valueOf(eval.totalAllocatedSecuredExposure));
            row.setOutstandingExposure(BigDecimal.valueOf(eval.totalAllocatedSecuredExposure));
            row.setAllocatedSecurity(BigDecimal.valueOf(eval.totalAllocatedSecurity));
            row.setMarketValue(BigDecimal.valueOf(eval.marketValue));
            row.setHaircut(eval.haircut);
            row.setNetSecurity(BigDecimal.valueOf(eval.netSecurityValue));
            row.setInsuranceRequired(BigDecimal.valueOf(eval.insuranceRequired));
            row.setInsuredAmount(BigDecimal.valueOf(eval.effectiveInsurance));
            row.setInsuranceGap(BigDecimal.valueOf(eval.insuranceGap));
            row.setCoveragePct(eval.coveragePercentage);
            row.setAdequacyStatus(eval.adequacyStatus);

            InsurancePolicy effectivePolicy = null;
            if (!pols.isEmpty()) {
                EffectiveInsuranceService.PolicyCategorizationResult polCat = effectiveInsuranceService.categorizePolicies(pols, ds.currentDate, 30);
                effectivePolicy = !polCat.activeValidPolicies.isEmpty()
                        ? polCat.activeValidPolicies.get(0)
                        : pols.get(0);
            }

            if (effectivePolicy != null) {
                row.setPolicyId(effectivePolicy.getId());
                row.setPolicyNumber(effectivePolicy.getPolicyNumber());
                row.setInsurerName(effectivePolicy.getInsurerName());
                row.setExpiryDate(effectivePolicy.getExpiryDate());
                LocalDate exp = parseDate(effectivePolicy.getExpiryDate());
                String rawPolStatus = effectivePolicy.getStatus() != null ? effectivePolicy.getStatus().trim() : "Active";
                if (exp != null) {
                    int daysLeft = (int) java.time.temporal.ChronoUnit.DAYS.between(ds.currentDate, exp);
                    row.setDaysToExpiry(daysLeft);
                    if (daysLeft < 0 && ("Active".equalsIgnoreCase(rawPolStatus) || "Expiring".equalsIgnoreCase(rawPolStatus) || "Approved".equalsIgnoreCase(rawPolStatus))) {
                        row.setPolicyStatus("Expired");
                    } else {
                        row.setPolicyStatus(rawPolStatus);
                    }
                } else {
                    row.setPolicyStatus(rawPolStatus);
                }
            }

            row.setDocumentStatus(docs.isEmpty() ? "Missing" : (docs.stream().allMatch(d -> "Valid".equalsIgnoreCase(d.getStatus())) ? "Complete" : "Action Required"));
            row.setWorkflowStatus("Approved");
            rows.add(row);
        }

        if (dashboardCacheEnabled) {
            portfolioCache.put(pCacheKey, new CachedValue<>(rows, DASHBOARD_CACHE_TTL_MS));
        }
        return rows;
    }


    public List<DashboardPortfolioRowDto> getFilteredSortedPortfolio(
            String userId, String segment, String district, String branch,
            String category, String status, String expiry, String search,
            String sortField, String sortDir) {

        List<DashboardPortfolioRowDto> allRows = getPortfolio(userId, segment, district, branch, category, status, expiry);

        if (search != null && !search.isBlank()) {
            String s = search.trim().toLowerCase(Locale.ROOT);
            allRows = allRows.stream().filter(r ->
                    (r.getCustomerName() != null && r.getCustomerName().toLowerCase(Locale.ROOT).contains(s)) ||
                    (r.getCif() != null && r.getCif().toLowerCase(Locale.ROOT).contains(s)) ||
                    (r.getCollateralCode() != null && r.getCollateralCode().toLowerCase(Locale.ROOT).contains(s)) ||
                    (r.getPolicyNumber() != null && r.getPolicyNumber().toLowerCase(Locale.ROOT).contains(s)) ||
                    (r.getFacilityRef() != null && r.getFacilityRef().toLowerCase(Locale.ROOT).contains(s)) ||
                    (r.getBranch() != null && r.getBranch().toLowerCase(Locale.ROOT).contains(s))
            ).toList();
        }

        if (sortField != null && !sortField.isBlank()) {
            boolean asc = !"desc".equalsIgnoreCase(sortDir);
            Comparator<DashboardPortfolioRowDto> comp = switch (sortField.toLowerCase(Locale.ROOT)) {
                case "customername" -> Comparator.comparing(r -> r.getCustomerName() != null ? r.getCustomerName() : "", String.CASE_INSENSITIVE_ORDER);
                case "collateralcode" -> Comparator.comparing(r -> r.getCollateralCode() != null ? r.getCollateralCode() : "", String.CASE_INSENSITIVE_ORDER);
                case "exposure" -> Comparator.comparing(r -> r.getOutstandingExposure() != null ? r.getOutstandingExposure() : BigDecimal.ZERO);
                case "marketvalue" -> Comparator.comparing(r -> r.getMarketValue() != null ? r.getMarketValue() : BigDecimal.ZERO);
                case "gap", "insurancegap" -> Comparator.comparing(r -> r.getInsuranceGap() != null ? r.getInsuranceGap() : BigDecimal.ZERO);
                case "coveragepct" -> Comparator.comparingDouble(DashboardPortfolioRowDto::getCoveragePct);
                default -> Comparator.comparing(r -> r.getCustomerName() != null ? r.getCustomerName() : "", String.CASE_INSENSITIVE_ORDER);
            };
            if (!asc) comp = comp.reversed();
            allRows = allRows.stream().sorted(comp).toList();
        }
        return allRows;
    }

    public PaginatedPortfolioResponseDto getPaginatedPortfolio(
            String userId, String segment, String district, String branch,
            String category, String status, String expiry, String search,
            int page, int size, String sortField, String sortDir) {

        List<DashboardPortfolioRowDto> allRows = getFilteredSortedPortfolio(
                userId, segment, district, branch, category, status, expiry, search, sortField, sortDir);

        int totalElements = allRows.size();
        int pageSize = Math.max(1, size);
        int totalPages = (int) Math.ceil((double) totalElements / pageSize);
        int currentPage = Math.max(0, Math.min(page, Math.max(0, totalPages - 1)));

        int fromIndex = Math.min(currentPage * pageSize, totalElements);
        int toIndex = Math.min(fromIndex + pageSize, totalElements);
        List<DashboardPortfolioRowDto> pageContent = allRows.subList(fromIndex, toIndex);

        return new PaginatedPortfolioResponseDto(pageContent, currentPage, pageSize, totalElements, totalPages);
    }

    public List<DashboardWorkQueueItemDto> getWorkQueue(String userId, String segment, String district, String branch) {
        ResolvedScope scope = resolveUserScope(userId, segment, district, branch);
        ScopedDataset ds = loadScopedDataset(scope, null, null, null);

        List<DashboardWorkQueueItemDto> queue = new ArrayList<>();
        LocalDate now = ds.currentDate != null ? ds.currentDate : LocalDate.now();

        if (ds.policies != null) {
            for (InsurancePolicy p : ds.policies) {
                LocalDate exp = parseDate(p.getExpiryDate());
                if (exp == null) continue;
                long days = ChronoUnit.DAYS.between(now, exp);

                if (days < 0 || "Expired".equalsIgnoreCase(p.getStatus())) {
                    DashboardWorkQueueItemDto item = new DashboardWorkQueueItemDto();
                    item.setId("wq-exp-" + p.getId());
                    item.setPriority("Critical");
                    item.setCategory("Expired Policy");
                    Customer cust = ds.customerByCif.get(p.getCustomerId());
                    item.setCustomerName(cust != null ? cust.getName() : p.getCustomerId());
                    item.setCustomerCif(p.getCustomerId());
                    item.setPolicyNumber(p.getPolicyNumber());
                    item.setIssueDescription("Policy expired " + Math.abs(days) + " days ago. Collateral is exposed.");
                    item.setDaysRemainingOrOverdue((int) days);
                    item.setRequiredAction("Initiate Policy Renewal / Customer Notice");
                    item.setStatus("Action Required");
                    item.setAssignedOfficer(scope.portfolioOwner != null ? scope.portfolioOwner : "Relationship Officer");
                    Collateral linkedCol = p.getCollateralId() != null
                            ? ds.collateralByKeyUpper.get(p.getCollateralId().trim().toUpperCase(Locale.ROOT))
                            : null;
                    item.setBranch(linkedCol != null && linkedCol.getBranch() != null ? linkedCol.getBranch() : (scope.effectiveBranch != null ? scope.effectiveBranch : (cust != null ? cust.getBranch() : "All Branches")));
                    item.setSegment(linkedCol != null && linkedCol.getOwningSegment() != null ? linkedCol.getOwningSegment() : (scope.effectiveSegment != null ? scope.effectiveSegment : (cust != null ? cust.getSegment() : "All Segments")));
                    item.setGapAmount(BigDecimal.valueOf(p.getInsuredAmount()));
                    item.setTargetModule("policies");
                    item.setTargetEntityId(p.getId());
                    queue.add(item);
                } else if (days <= 30 && !"Cancelled".equalsIgnoreCase(p.getStatus())) {
                    DashboardWorkQueueItemDto item = new DashboardWorkQueueItemDto();
                    item.setId("wq-due-" + p.getId());
                    item.setPriority(days <= 7 ? "Critical" : "High");
                    item.setCategory("Expiring Soon");
                    Customer cust = ds.customerByCif.get(p.getCustomerId());
                    item.setCustomerName(cust != null ? cust.getName() : p.getCustomerId());
                    item.setCustomerCif(p.getCustomerId());
                    item.setPolicyNumber(p.getPolicyNumber());
                    item.setIssueDescription("Policy expires in " + days + " days. Renewal notice required.");
                    item.setDaysRemainingOrOverdue((int) days);
                    item.setRequiredAction("Send Renewal Reminder / Review Endorsement");
                    item.setStatus("Pending Renewal");
                    item.setAssignedOfficer(scope.portfolioOwner != null ? scope.portfolioOwner : "Relationship Officer");
                    Collateral linkedCol = p.getCollateralId() != null
                            ? ds.collateralByKeyUpper.get(p.getCollateralId().trim().toUpperCase(Locale.ROOT))
                            : null;
                    item.setBranch(linkedCol != null && linkedCol.getBranch() != null ? linkedCol.getBranch() : (scope.effectiveBranch != null ? scope.effectiveBranch : (cust != null ? cust.getBranch() : "All Branches")));
                    item.setSegment(linkedCol != null && linkedCol.getOwningSegment() != null ? linkedCol.getOwningSegment() : (scope.effectiveSegment != null ? scope.effectiveSegment : (cust != null ? cust.getSegment() : "All Segments")));
                    item.setGapAmount(BigDecimal.valueOf(p.getInsuredAmount()));
                    item.setTargetModule("policies");
                    item.setTargetEntityId(p.getId());
                    queue.add(item);
                }
            }
        }

        if (ds.collaterals != null) {
            for (Collateral c : ds.collaterals) {
                EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(ds, c);
                if (!eval.isMandatory) continue;
                double val = eval.insuranceRequired > 0 ? eval.insuranceRequired : c.getValuationAmount();
                double ins = eval.effectiveInsurance;
                double gap = eval.insuranceGap;
                if (gap > 0.01) {
                    DashboardWorkQueueItemDto item = new DashboardWorkQueueItemDto();
                    item.setId("wq-gap-" + c.getId());
                    item.setPriority(ins == 0 ? "Critical" : "High");
                    item.setCategory(ins == 0 ? "Uninsured Collateral" : "Underinsured Protection Gap");
                    Customer cust = ds.customerByCif.get(c.getCustomerId());
                    item.setCustomerName(cust != null ? cust.getName() : c.getCustomerId());
                    item.setCustomerCif(c.getCustomerId());
                    item.setCollateralCode(c.getCode());
                    item.setIssueDescription("Protection deficit of ETB " + gap + " against required insurance of ETB " + val);
                    item.setDaysRemainingOrOverdue(0);
                    item.setRequiredAction("Attach or Enhance Policy Coverage");
                    item.setStatus("Coverage Deficit");
                    item.setAssignedOfficer(scope.portfolioOwner != null ? scope.portfolioOwner : "Relationship Officer");
                    item.setBranch(c.getBranch());
                    item.setSegment(c.getOwningSegment());
                    item.setExposureAmount(BigDecimal.valueOf(val));
                    item.setGapAmount(BigDecimal.valueOf(gap));
                    item.setTargetModule("collaterals");
                    item.setTargetEntityId(c.getId());
                    queue.add(item);
                }
            }
        }

        if (ds.tasks != null) {
            for (WorkflowTask t : ds.tasks) {
                if ("Pending".equalsIgnoreCase(t.getStatus()) || "Returned".equalsIgnoreCase(t.getStatus())) {
                    DashboardWorkQueueItemDto item = new DashboardWorkQueueItemDto();
                    item.setId("wq-task-" + t.getId());
                    item.setPriority("Returned".equalsIgnoreCase(t.getStatus()) ? "High" : "Medium");
                    item.setCategory("Returned".equalsIgnoreCase(t.getStatus()) ? "Returned Workflow Correction" : "Pending Checker Approval");
                    item.setIssueDescription(t.getActionType() + ": " + (t.getRemarks() != null ? t.getRemarks() : "Review required"));
                    item.setDaysRemainingOrOverdue(0);
                    item.setRequiredAction("Returned".equalsIgnoreCase(t.getStatus()) ? "Modify & Resubmit Transaction" : "Review & Authorize Task");
                    item.setStatus(t.getStatus());
                    item.setAssignedOfficer(t.getCandidateRole());
                    item.setTargetModule("workflow");
                    item.setTargetEntityId(t.getId());
                    queue.add(item);
                }
            }
        }

        Map<String, Integer> priorityRank = Map.of("Critical", 1, "High", 2, "Medium", 3, "Low", 4);
        queue.sort(Comparator.comparingInt(a -> priorityRank.getOrDefault(a.getPriority(), 5)));
        return queue;
    }

    public String exportPortfolioCsv(String userId, String segment, String district, String branch, String category, String status, String expiry) {
        return exportPortfolioCsv(userId, segment, district, branch, category, status, expiry, null, null, null);
    }

    public String exportPortfolioCsv(String userId, String segment, String district, String branch, String category, String status, String expiry, String search, String sortField, String sortDir) {
        List<DashboardPortfolioRowDto> rows = getFilteredSortedPortfolio(userId, segment, district, branch, category, status, expiry, search, sortField, sortDir);
        StringBuilder sb = new StringBuilder();
        sb.append("Customer Name,CIF,Segment,District,Branch,RM,RO,Facility Ref,Facility Outstanding Exposure,Allocated Secured Exposure,Allocated Security,Collateral Code,Collateral Category,Collateral Market Value,Haircut %,Net Security Value,Insurance Requirement,Active Valid Insurance,Insurance Gap,Coverage %,Policy Number,Insurer,Policy Status,Expiry Date,Document Status,Workflow Status\n");

        for (DashboardPortfolioRowDto r : rows) {
            sb.append("\"").append(safe(r.getCustomerName())).append("\",");
            sb.append("\"").append(safe(r.getCif())).append("\",");
            sb.append("\"").append(safe(r.getSegment())).append("\",");
            sb.append("\"").append(safe(r.getDistrict())).append("\",");
            sb.append("\"").append(safe(r.getBranch())).append("\",");
            sb.append("\"").append(safe(r.getRmName())).append("\",");
            sb.append("\"").append(safe(r.getRoName())).append("\",");
            sb.append("\"").append(safe(r.getFacilityRef())).append("\",");
            sb.append(r.getFacilityOutstandingExposure() != null ? r.getFacilityOutstandingExposure() : 0).append(",");
            sb.append(r.getAllocatedExposure() != null ? r.getAllocatedExposure() : (r.getOutstandingExposure() != null ? r.getOutstandingExposure() : 0)).append(",");
            sb.append(r.getAllocatedSecurity() != null ? r.getAllocatedSecurity() : 0).append(",");
            sb.append("\"").append(safe(r.getCollateralCode())).append("\",");
            sb.append("\"").append(safe(r.getCollateralCategory())).append("\",");
            sb.append(r.getMarketValue() != null ? r.getMarketValue() : 0).append(",");
            sb.append(r.getHaircut()).append(",");
            sb.append(r.getNetSecurity() != null ? r.getNetSecurity() : 0).append(",");
            sb.append(r.getInsuranceRequired() != null ? r.getInsuranceRequired() : 0).append(",");
            sb.append(r.getInsuredAmount() != null ? r.getInsuredAmount() : 0).append(",");
            sb.append(r.getInsuranceGap() != null ? r.getInsuranceGap() : 0).append(",");
            sb.append(r.getCoveragePct()).append("%,");
            sb.append("\"").append(safe(r.getPolicyNumber())).append("\",");
            sb.append("\"").append(safe(r.getInsurerName())).append("\",");
            sb.append("\"").append(safe(r.getPolicyStatus())).append("\",");
            sb.append("\"").append(safe(r.getExpiryDate())).append("\",");
            sb.append("\"").append(safe(r.getDocumentStatus())).append("\",");
            sb.append("\"").append(safe(r.getWorkflowStatus())).append("\"\n");
        }
        return sb.toString();
    }

    private String safe(String s) {
        return s == null ? "" : s.replace("\"", "\"\"");
    }

    /**
     * Compute shared collaterals across distinct facilities or business segments without double counting (§26).
     * Single-counted physical valuation; allocated facility exposure.
     */
    public List<Map<String, Object>> computeSharedCollaterals(ScopedDataset ds) {
        List<Map<String, Object>> sharedList = new ArrayList<>();
        if (ds == null || ds.collaterals == null) return sharedList;

        for (Collateral col : ds.collaterals) {
            List<LoanCollateralLink> links = ds.linksByCollateralId.getOrDefault(col.getId(), Collections.emptyList()).stream()
                    .filter(l -> l != null && l.isEffectiveActive())
                    .collect(Collectors.toList());
            Set<String> segments = new LinkedHashSet<>();
            Set<String> branches = new LinkedHashSet<>();
            if (col.getOwningSegment() != null && !col.getOwningSegment().isBlank()) {
                segments.add(col.getOwningSegment().trim());
            }
            if (col.getBranch() != null && !col.getBranch().isBlank()) {
                branches.add(col.getBranch().trim());
            }

            List<Map<String, Object>> facilityLinks = new ArrayList<>();
            List<LoanAccount> linkedFacs = new ArrayList<>();

            for (LoanCollateralLink link : links) {
                String fId = link.getFacilityId() != null ? link.getFacilityId() : link.getLoanAccountId();
                LoanAccount fac = ds.facilityById.get(fId);
                if (fac == null && link.getLoanAccountId() != null) {
                    fac = ds.facilityById.get(link.getLoanAccountId());
                }
                if (fac == null && link.getFacilityId() != null) {
                    fac = ds.facilityById.get(link.getFacilityId());
                }
                if (fac != null) {
                    linkedFacs.add(fac);
                    if (fac.getSegment() != null && !fac.getSegment().isBlank()) {
                        segments.add(fac.getSegment().trim());
                    }
                    if (fac.getBranch() != null && !fac.getBranch().isBlank()) {
                        branches.add(fac.getBranch().trim());
                    }

                    Map<String, Object> fm = new HashMap<>();
                    fm.put("facilityRef", fac.getLoanReference() != null ? fac.getLoanReference() : fac.getId());
                    fm.put("facilityId", fac.getId());
                    fm.put("segment", fac.getSegment());
                    fm.put("branch", fac.getBranch());
                    fm.put("outstandingBalance", fac.getOutstandingBalance());
                    fm.put("allocatedSecurity", link.getAllocatedAmount());
                    facilityLinks.add(fm);
                }
            }

            boolean sharedAcrossFacilities = links.size() > 1;
            boolean sharedAcrossSegments = segments.size() > 1;

            if (sharedAcrossFacilities || sharedAcrossSegments) {
                EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(col, ds);

                Map<String, Object> item = new LinkedHashMap<>();
                item.put("collateralId", col.getId());
                item.put("collateralCode", col.getCode());
                item.put("collateralType", col.getType() != null && !col.getType().isBlank() ? col.getType() : col.getCategory());
                item.put("category", col.getCategory());
                item.put("description", col.getDescription());
                item.put("marketValue", col.getValuationAmount()); // SINGLE-COUNTED (§26)
                item.put("haircut", col.getHaircut());
                item.put("netSecurityValue", col.getValuationAmount() * (1.0 - col.getHaircut() / 100.0));
                item.put("linkedFacilitiesCount", links.size());
                item.put("facilityCount", links.size());
                item.put("linkedFacilities", facilityLinks);
                item.put("aggregateSecuredExposure", eval.totalAllocatedSecuredExposure);
                item.put("allocatedSecuredExposure", eval.totalAllocatedSecuredExposure);
                item.put("allocatedSecurity", eval.totalAllocatedSecurity);
                item.put("totalAllocatedSecurity", eval.totalAllocatedSecurity);
                item.put("businessSegments", new ArrayList<>(segments));
                item.put("owningSegment", col.getOwningSegment());
                item.put("linkedSegments", new ArrayList<>(segments));
                item.put("branches", new ArrayList<>(branches));
                item.put("activeInsurance", eval.effectiveInsurance);
                item.put("insuranceRequirement", eval.insuranceRequired);
                item.put("insuranceGap", eval.insuranceGap);
                item.put("coveragePct", eval.coveragePercentage);
                item.put("sharedAcrossFacilities", sharedAcrossFacilities);
                item.put("sharedAcrossSegments", sharedAcrossSegments);

                Customer cust = ds.customerByCif.get(col.getCustomerId());
                if (cust == null && col.getCustomerId() != null && ds.customerByKeyUpper != null) {
                    cust = ds.customerByKeyUpper.get(col.getCustomerId().trim().toUpperCase(Locale.ROOT));
                }
                item.put("customerName", cust != null ? cust.getName() : "Customer " + col.getCustomerId());
                item.put("customerId", col.getCustomerId());
                item.put("branch", col.getBranch());
                item.put("insuranceStatus", col.getInsuranceStatus() != null ? col.getInsuranceStatus() : eval.adequacyStatus);
                sharedList.add(item);
                if (sharedList.size() >= 200) {
                    break;
                }
            }
        }
        return sharedList;
    }

    /**
     * Action-oriented operational hotspots classified into 4 distinct categories:
     * 1. INSURANCE_RISK
     * 2. DOCUMENTATION
     * 3. OPERATIONAL
     * 4. DATA_QUALITY
     */
    public List<Map<String, Object>> computeRequiresAttentionV2(ScopedDataset ds) {
        List<Map<String, Object>> items = new ArrayList<>();
        if (ds == null) return items;

        LocalDate now = ds.currentDate != null ? ds.currentDate : LocalDate.now();

        // 1. INSURANCE RISK
        if (ds.policies != null) {
            for (InsurancePolicy p : ds.policies) {
                LocalDate exp = parseDate(p.getExpiryDate());
                boolean isExpired = "Expired".equalsIgnoreCase(p.getStatus()) || (exp != null && exp.isBefore(now));
                if (isExpired) {
                    long daysOverdue = exp != null ? ChronoUnit.DAYS.between(exp, now) : 0;
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", p.getId());
                    item.put("entityId", p.getCollateralId() != null ? p.getCollateralId() : p.getId());
                    item.put("category", "INSURANCE_RISK");
                    item.put("type", "EXPIRED_POLICY");
                    item.put("severity", "CRITICAL");
                    item.put("code", p.getPolicyNumber());
                    item.put("title", "Expired Insurance Policy");
                    item.put("description", "Policy #" + p.getPolicyNumber() + " expired " + Math.max(0, daysOverdue) + " days ago. Collateral is exposed.");
                    item.put("amount", p.getInsuredAmount());
                    item.put("recommendedAction", "Initiate Policy Renewal / Customer Notice");
                    item.put("routeTarget", "/policies");
                    items.add(item);
                } else if (exp != null) {
                    long days = ChronoUnit.DAYS.between(now, exp);
                    if (days >= 0 && days <= 30 && !"Cancelled".equalsIgnoreCase(p.getStatus())) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("id", p.getId());
                        item.put("entityId", p.getCollateralId() != null ? p.getCollateralId() : p.getId());
                        item.put("category", "INSURANCE_RISK");
                        item.put("type", "EXPIRING_POLICY");
                        item.put("severity", days <= 7 ? "CRITICAL" : "HIGH");
                        item.put("code", p.getPolicyNumber());
                        item.put("title", "Policy Expiring in " + days + " Days");
                        item.put("description", "Policy #" + p.getPolicyNumber() + " expires on " + p.getExpiryDate() + ". Renewal binder required.");
                        item.put("amount", p.getInsuredAmount());
                        item.put("recommendedAction", "Send Renewal Reminder / Review Endorsement");
                        item.put("routeTarget", "/policies");
                        items.add(item);
                    }
                }
            }
        }

        if (ds.collaterals != null) {
            int criticalAdded = 0;
            int highAdded = 0;
            int mediumAdded = 0;
            for (Collateral c : ds.collaterals) {
                if (criticalAdded >= 50 && highAdded >= 50 && mediumAdded >= 50) break;
                EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(c, ds);

                if ("Uninsured".equalsIgnoreCase(eval.adequacyStatus) && eval.isMandatory) {
                    if (criticalAdded < 50) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("id", c.getId());
                        item.put("entityId", c.getId());
                        item.put("category", "INSURANCE_RISK");
                        item.put("type", "UNINSURED");
                        item.put("severity", "CRITICAL");
                        item.put("code", c.getCode());
                        item.put("title", "Uninsured Collateral Asset");
                        item.put("description", (c.getDescription() != null ? c.getDescription() : c.getCode()) + " has zero active insurance coverage.");
                        item.put("amount", eval.insuranceRequired);
                        item.put("recommendedAction", "Register / Attach Insurance Policy Binder");
                        item.put("routeTarget", "/collaterals");
                        items.add(item);
                        criticalAdded++;
                    }
                } else if ("Underinsured".equalsIgnoreCase(eval.adequacyStatus) && eval.insuranceGap > 0) {
                    if (highAdded < 50) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("id", c.getId());
                        item.put("entityId", c.getId());
                        item.put("category", "INSURANCE_RISK");
                        item.put("type", "UNDERINSURED");
                        item.put("severity", "HIGH");
                        item.put("code", c.getCode());
                        item.put("title", "Underinsured Protection Gap");
                        item.put("description", "Protection deficit of ETB " + String.format(Locale.ROOT, "%,.2f", eval.insuranceGap) + " against requirement.");
                        item.put("amount", eval.insuranceGap);
                        item.put("recommendedAction", "Review Additional Coverage / Request Top-up Endorsement");
                        item.put("routeTarget", "/collaterals");
                        items.add(item);
                        highAdded++;
                    }
                }

                // 4. DATA QUALITY: Collateral without facilities
                if (mediumAdded < 50 && criticalAdded < 50 && !"Released".equalsIgnoreCase(c.getStatus()) && !"Closed".equalsIgnoreCase(c.getStatus())) {
                    List<LoanCollateralLink> cLinks = ds.linksByCollateralId.getOrDefault(c.getId(), Collections.emptyList());
                    boolean hasLinkedFac = false;
                    for (LoanCollateralLink l : cLinks) {
                        if (ds.facilityById.get(l.getFacilityId() != null ? l.getFacilityId() : l.getLoanAccountId()) != null) {
                            hasLinkedFac = true;
                            break;
                        }
                    }
                    if (!hasLinkedFac) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("id", "dq-link-" + c.getId());
                        item.put("entityId", c.getId());
                        item.put("category", "DATA_QUALITY");
                        item.put("type", "UNLINKED_COLLATERAL");
                        item.put("severity", "MEDIUM");
                        item.put("code", c.getCode());
                        item.put("title", "Unlinked Collateral Record");
                        item.put("description", "Active collateral is not linked to any active credit facility.");
                        item.put("amount", c.getValuationAmount());
                        item.put("recommendedAction", "Verify Credit Facility Linkage in CIMS");
                        item.put("routeTarget", "/collaterals");
                        items.add(item);
                        mediumAdded++;
                    }
                }
            }
        }

        // 2. DOCUMENTATION HEALTH
        if (ds.documents != null) {
            for (OwnershipDocument doc : ds.documents) {
                LocalDate exp = parseDate(doc.getExpiryDate());
                boolean isExpired = "Expired".equalsIgnoreCase(doc.getStatus()) || (exp != null && exp.isBefore(now));
                if (isExpired) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", doc.getId());
                    item.put("entityId", doc.getCollateralId());
                    item.put("category", "DOCUMENTATION");
                    item.put("type", "EXPIRED_DOCUMENT");
                    item.put("severity", "HIGH");
                    item.put("code", doc.getDocumentType());
                    item.put("title", "Expired Ownership Document: " + doc.getDocumentType());
                    item.put("description", "Document #" + doc.getDocumentNumber() + " expired on " + doc.getExpiryDate());
                    item.put("amount", 0.0);
                    item.put("recommendedAction", "Request Renewed Title Deed / Registration Document");
                    item.put("routeTarget", "/collaterals");
                    items.add(item);
                } else if ("Missing".equalsIgnoreCase(doc.getStatus())) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", doc.getId());
                    item.put("entityId", doc.getCollateralId());
                    item.put("category", "DOCUMENTATION");
                    item.put("type", "MISSING_MANDATORY_DOCUMENT");
                    item.put("severity", "HIGH");
                    item.put("code", doc.getDocumentType());
                    item.put("title", "Missing Mandatory Document: " + doc.getDocumentType());
                    item.put("description", "Mandatory ownership document is not uploaded for collateral.");
                    item.put("amount", 0.0);
                    item.put("recommendedAction", "Upload Required Document Copy");
                    item.put("routeTarget", "/collaterals");
                    items.add(item);
                }
            }
        }

        // 3. OPERATIONAL WORKFLOW
        if (ds.tasks != null) {
            for (WorkflowTask t : ds.tasks) {
                if ("Pending".equalsIgnoreCase(t.getStatus())) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", t.getId());
                    item.put("entityId", t.getEntityId());
                    item.put("category", "OPERATIONAL");
                    item.put("type", "PENDING_APPROVAL");
                    item.put("severity", "MEDIUM");
                    item.put("code", t.getActionType());
                    item.put("title", "Pending Checker Approval: " + t.getActionType());
                    item.put("description", t.getRemarks() != null ? t.getRemarks() : "Workflow action awaiting verification.");
                    item.put("amount", 0.0);
                    item.put("recommendedAction", "Review & Authorize Task in Workflow Queue");
                    item.put("routeTarget", "/workflow");
                    items.add(item);
                } else if ("Returned".equalsIgnoreCase(t.getStatus())) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", t.getId());
                    item.put("entityId", t.getEntityId());
                    item.put("category", "OPERATIONAL");
                    item.put("type", "RETURNED_CORRECTION");
                    item.put("severity", "HIGH");
                    item.put("code", t.getActionType());
                    item.put("title", "Returned Transaction Correction Required");
                    item.put("description", "Checker returned task: " + (t.getRemarks() != null ? t.getRemarks() : "Modifications required."));
                    item.put("amount", 0.0);
                    item.put("recommendedAction", "Modify & Resubmit Transaction");
                    item.put("routeTarget", "/workflow");
                    items.add(item);
                }
            }
        }

        if (ds.exceptions != null) {
            for (CimsException ex : ds.exceptions) {
                if ("Open".equalsIgnoreCase(ex.getStatus()) || "Pending".equalsIgnoreCase(ex.getStatus())) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", ex.getId());
                    item.put("entityId", ex.getEntityId());
                    item.put("category", "OPERATIONAL");
                    item.put("type", "OPEN_EXCEPTION");
                    item.put("severity", "CRITICAL".equalsIgnoreCase(ex.getSeverity()) ? "CRITICAL" : "HIGH");
                    item.put("code", ex.getExceptionType());
                    item.put("title", "Open Exception: " + ex.getExceptionType());
                    item.put("description", ex.getDescription() != null ? ex.getDescription() : ex.getExceptionType());
                    item.put("amount", 0.0);
                    item.put("recommendedAction", "Review Exception & Submit Resolution / Waiver");
                    item.put("routeTarget", "/exceptions");
                    items.add(item);
                }
            }
        }

        items.sort((a, b) -> {
            int scoreA = "CRITICAL".equals(a.get("severity")) ? 4 : ("HIGH".equals(a.get("severity")) ? 3 : ("MEDIUM".equals(a.get("severity")) ? 2 : 1));
            int scoreB = "CRITICAL".equals(b.get("severity")) ? 4 : ("HIGH".equals(b.get("severity")) ? 3 : ("MEDIUM".equals(b.get("severity")) ? 2 : 1));
            return Integer.compare(scoreB, scoreA);
        });

        return items.stream().limit(50).collect(Collectors.toList());
    }

    public List<Map<String, Object>> computeRequiresAttention(ScopedDataset ds) {
        return computeRequiresAttentionV2(ds);
    }

    public List<Map<String, Object>> getSharedCollaterals(String userId, String segment, String district, String branch) {
        ResolvedScope scope = resolveUserScope(userId, segment, district, branch);
        ScopedDataset ds = loadScopedDataset(scope, null, null, null);
        return computeSharedCollaterals(ds);
    }

    public List<Map<String, Object>> getRequiresAttention(String userId, String segment, String district, String branch) {
        ResolvedScope scope = resolveUserScope(userId, segment, district, branch);
        ScopedDataset ds = loadScopedDataset(scope, null, null, null);
        return computeRequiresAttentionV2(ds);
    }

    /**
     * Deterministic KPI "Why?" Explanatory Breakdown Engine.
     */
    public KpiExplanationDto getKpiExplanatoryBreakdown(String kpiKey, String userId, String segment, String district, String branch) {
        ResolvedScope scope = resolveUserScope(userId, segment, district, branch);
        ScopedDataset ds = loadScopedDataset(scope, null, null, null);

        KpiExplanationDto dto = new KpiExplanationDto();
        String key = kpiKey != null ? kpiKey.toUpperCase() : "INSURANCE_GAP";
        dto.setKpiKey(key);
        dto.setScope(scope.effectiveBranch != null ? scope.effectiveBranch : (scope.effectiveDistrict != null ? scope.effectiveDistrict : (scope.effectiveSegment != null ? scope.effectiveSegment : "Bank-Wide")));
        dto.setAsOfDate(ds.currentDate.format(DATE_FMT));

        switch (key) {
            case "CUSTOMERS":
                dto.setKpiTitle("Total Borrower Customers");
                dto.setFormula("Total Customers = COUNT(DISTINCT Customer CIF where active in authorized scope)");
                dto.setDefinition("Unique borrowing entities holding active credit accounts or pledged collateral assets within the current organizational scope.");
                break;
            case "FACILITIES":
                dto.setKpiTitle("Active Credit Facilities");
                dto.setFormula("Credit Facilities = COUNT(DISTINCT Loan Account where Status IN ('ACTIVE', 'DISBURSED'))");
                dto.setDefinition("Running funded credit accounts, term facilities, letters of credit, and overdraft lines requiring asset-backed security.");
                break;
            case "COLLATERALS":
                dto.setKpiTitle("Pledged Collateral Assets");
                dto.setFormula("Total Collaterals = COUNT(DISTINCT Collateral ID across authorized scope)");
                dto.setDefinition("Pledged tangible and financial security assets registered to back bank facilities. Multi-facility links are deduplicated to ensure single counting.");
                break;
            case "OUTSTANDING_EXPOSURE":
            case "EXPOSURE":
                dto.setKpiTitle("Outstanding Credit Exposure");
                dto.setFormula("Outstanding Exposure = SUM(LoanAccount.outstandingBalance) for active facilities");
                dto.setDefinition("Aggregate principal balances currently disbursed and outstanding, representing direct financial credit risk across the borrowing portfolio.");
                break;
            case "INSURANCE_REQUIRED":
                dto.setKpiTitle("Mandatory Insurance Requirement");
                dto.setFormula("Insurance Requirement = SUM(MAX(Outstanding Balance, Collateral Market Value))");
                dto.setDefinition("Total statutory and credit policy required insurance protection needed to protect bank loan balances against collateral asset damage or destruction.");
                break;
            case "ACTIVE_INSURANCE":
                dto.setKpiTitle("Active Valid Insurance");
                dto.setFormula("Active Insurance = SUM(Policy.sumInsured where Status = 'ACTIVE' and Expiry Date >= Current Business Date)");
                dto.setDefinition("Total valid, unexpired insurance coverage currently in force with an approved underwriter and bank loss payee endorsement.");
                break;
            case "INSURANCE_GAP":
                dto.setKpiTitle("Insurance Protection Gap");
                dto.setFormula("Insurance Gap = MAX(0, Insurance Required - Current Effective Insurance)");
                dto.setDefinition("Total shortfall where active insurance coverage falls below the mandatory collateral requirement, leaving credit balances unprotected.");
                break;
            case "COVERAGE_PCT":
            case "COMPLIANCE_RATE":
            case "INSURANCE_COMPLIANCE_RATE":
                dto.setKpiTitle("Insurance Compliance Rate");
                dto.setFormula("Insurance Compliance Rate = (Number of insurance-required collateral records that are adequately insured ÷ Total number of insurance-required collateral records) × 100");
                dto.setDefinition("The percentage of insurance-required collateral records within the user's authorized role and scope that possess active and adequate insurance coverage meeting configured credit policy thresholds.");
                break;
            case "UNINSURED_COLLATERALS":
            case "UNINSURED":
                dto.setKpiTitle("Uninsured Collateral Assets");
                dto.setFormula("Uninsured = COUNT(Collaterals with 0 active valid insurance policies)");
                dto.setDefinition("Pledged tangible assets possessing zero active insurance policies, exposing 100% of their market value and linked facilities to loss.");
                break;
            case "UNDERINSURED_COLLATERALS":
            case "UNDERINSURED":
                dto.setKpiTitle("Underinsured Collateral Assets");
                dto.setFormula("Underinsured = COUNT(Collaterals where 0 < Active Insurance < Insurance Required)");
                dto.setDefinition("Pledged assets with active insurance coverage below the required insurance threshold, creating severe co-insurance shortfall risk.");
                break;
            case "EXPIRED_POLICIES":
                dto.setKpiTitle("Expired Insurance Policies");
                dto.setFormula("Expired Policies = COUNT(Policies where Expiry Date < Current Business Date and status != 'RENEWED')");
                dto.setDefinition("Insurance contracts whose term has lapsed without confirmed renewal, rendering the collateral asset legally unprotected.");
                break;
            case "DUE_7_DAYS":
                dto.setKpiTitle("Policies Due Within 7 Days");
                dto.setFormula("Policies Due in 7 Days = COUNT(Policies expiring within [Today, Today + 7 Calendar Days])");
                dto.setDefinition("Critical impending policy expirations requiring immediate underwriter renewal binder or grace period activation.");
                break;
            case "RENEWALS_IN_PROGRESS":
                dto.setKpiTitle("Renewals in Progress");
                dto.setFormula("Renewals in Progress = COUNT(Renewal Workflows with Status IN ('INITIATED', 'NOTICE_SENT', 'DOCUMENTS_PENDING', 'UNDERWRITING_SUBMITTED'))");
                dto.setDefinition("Active renewal pipelines currently in motion between the branch, relationship manager, borrower, and insurance carrier.");
                break;
            case "PENDING_APPROVALS":
                dto.setKpiTitle("Pending Workflow Approvals");
                dto.setFormula("Pending Approvals = COUNT(Approvals awaiting action within organizational scope)");
                dto.setDefinition("Insurance policy waivers, endorsement verifications, exception overrides, or policy limit authorizations awaiting supervisor sign-off.");
                break;
            case "OPEN_EXCEPTIONS":
                dto.setKpiTitle("Open Policy Exceptions");
                dto.setFormula("Open Exceptions = COUNT(Unresolved Exceptions across loan and collateral accounts)");
                dto.setDefinition("Authorized policy variances, grace period extensions, or documentation deviations requiring tracking until rectified.");
                break;
            case "INSURER_CONCENTRATION":
                dto.setKpiTitle("Insurance Company Concentration");
                dto.setFormula("Insurer Share = (Underwriter Active Sum Insured / Total Portfolio Active Sum Insured) * 100 vs Configured Concentration Ceiling");
                dto.setDefinition("Counterparty risk measuring the highest aggregate underwriting exposure concentrated in a single insurance company.");
                break;
            case "MANDATORY_COMPLETE":
                dto.setKpiTitle("Mandatory Documents Complete");
                dto.setFormula("Mandatory Complete = COUNT(Collaterals satisfying 100% of MandatoryDocumentRule requirements with active files)");
                dto.setDefinition("Assets having all required legal and insurance documents on file, current, and verified in accordance with bank credit policy.");
                break;
            case "MISSING_DOCUMENTS":
            case "MISSING_MANDATORY":
                dto.setKpiTitle("Missing Mandatory Documents");
                dto.setFormula("Missing Documents = COUNT(Collaterals lacking 1 or more mandatory document types)");
                dto.setDefinition("Assets in documentation breach where mandatory instruments (e.g. policy certificate, premium receipt, title deed) are missing.");
                break;
            case "EXPIRED_DOCUMENTS":
            case "EXPIRED_DOCS":
                dto.setKpiTitle("Expired Compliance Documents");
                dto.setFormula("Expired Documents = COUNT(Document records where Expiry Date < Current Business Date)");
                dto.setDefinition("Uploaded verification documents whose legal or regulatory validity has lapsed and require fresh certified copies.");
                break;
            case "EXPIRING_DOCUMENTS":
            case "EXPIRING_DOCS":
                dto.setKpiTitle("Documents Expiring Soon (30 Days)");
                dto.setFormula("Expiring Soon = COUNT(Document records expiring within [Today, Today + 30 Calendar Days])");
                dto.setDefinition("Compliance and legal documents that will expire within the next 30 calendar days, requiring proactive customer notification.");
                break;
            default:
                dto.setKpiTitle("Operational Metric: " + key);
                dto.setFormula("Direct aggregation over active authorized entities");
                dto.setDefinition("Standard CIMS portfolio measurement metric.");
                break;
        }

        List<String> canonicalSegments = businessSegmentRepository.findAll().stream()
                .filter(BusinessSegment::isActive)
                .map(BusinessSegment::getName)
                .toList();
        if (canonicalSegments.isEmpty()) {
            canonicalSegments = ds.collaterals.stream().map(Collateral::getOwningSegment).filter(Objects::nonNull).distinct().toList();
        }
        for (String seg : canonicalSegments) {
            List<Collateral> segCols = ds.collaterals.stream().filter(c -> isSegmentMatch(seg, c.getOwningSegment())).toList();
            double segReq = 0.0;
            double segAct = 0.0;
            double segExp = ds.facilities.stream().filter(f -> isSegmentMatch(seg, f.getSegment())).mapToDouble(LoanAccount::getOutstandingBalance).sum();
            for (Collateral c : segCols) {
                EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(c, ds);
                segReq += eval.insuranceRequired;
                segAct += eval.effectiveInsurance;
            }
            double gap = Math.max(0, segReq - segAct);
            double cov = segReq > 0 ? (segAct / segReq) * 100.0 : 100.0;

            Map<String, Object> subMap = new LinkedHashMap<>();
            subMap.put("name", seg);
            subMap.put("exposure", segExp);
            subMap.put("insuranceRequired", segReq);
            subMap.put("activeInsurance", segAct);
            subMap.put("gap", gap);
            subMap.put("coveragePct", Math.round(cov * 10.0) / 10.0);
            subMap.put("collateralCount", segCols.size());
            dto.getSubUnitContributions().add(subMap);
        }

        // Top 5 Risk Contributors (largest insurance gap collaterals)
        List<EffectiveInsuranceService.CollateralProtectionResult> evaluated = new ArrayList<>();
        for (Collateral c : ds.collaterals) {
            EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(c, ds);
            if (eval.insuranceGap > 0 || "Uninsured".equalsIgnoreCase(eval.adequacyStatus)) {
                evaluated.add(eval);
            }
        }
        evaluated.sort((a, b) -> Double.compare(b.insuranceGap, a.insuranceGap));

        for (int i = 0; i < Math.min(5, evaluated.size()); i++) {
            EffectiveInsuranceService.CollateralProtectionResult ev = evaluated.get(i);
            Collateral c = ev.collateralId != null ? ds.collateralByKeyUpper.get(ev.collateralId.trim().toUpperCase(Locale.ROOT)) : null;
            Customer cust = c != null ? ds.customerByCif.get(c.getCustomerId()) : null;

            Map<String, Object> topItem = new LinkedHashMap<>();
            topItem.put("id", ev.collateralId);
            topItem.put("code", ev.collateralCode);
            topItem.put("name", (c != null && c.getDescription() != null) ? c.getDescription() : ev.collateralCode);
            topItem.put("entityType", "Collateral");
            topItem.put("branch", c != null ? c.getBranch() : "Branch");
            topItem.put("segment", c != null ? c.getOwningSegment() : "Segment");
            topItem.put("borrowerName", cust != null ? cust.getName() : "Borrower");
            topItem.put("amount", ev.insuranceRequired);
            topItem.put("gap", ev.insuranceGap);
            topItem.put("issue", ev.adequacyStatus);
            topItem.put("actionLabel", "UNINSURED".equalsIgnoreCase(ev.adequacyStatus) ? "Register Binder" : "Request Endorsement");
            topItem.put("routeTarget", "/collaterals/" + ev.collateralId);
            dto.getTopRiskContributors().add(topItem);
        }

        // Tailor prescriptive recommendations based on metric category
        if (key.contains("DOC")) {
            dto.setRecommendedActions(List.of(
                    "Issue automated document deficiency alerts to assigned Relationship Managers",
                    "Audit collateral files lacking mandatory valuation certificates or title endorsements",
                    "Schedule customer document re-verification notices for items expiring within 30 days",
                    "Prevent facility disbursement or limit renewal until mandatory legal documents are complete"
            ));
        } else if (key.contains("RENEW") || key.contains("APPROV") || key.contains("EXCEPTION")) {
            dto.setRecommendedActions(List.of(
                    "Escalate pending approval workflows approaching their SLA expiration deadlines",
                    "Expedite underwriting submissions currently in progress with insurance brokers",
                    "Convene Credit Risk Committee to review and ratify unresolved policy exceptions",
                    "Verify premium payment receipts for renewed policies pending branch supervisor sign-off"
            ));
        } else if (key.contains("CONCENTRATION")) {
            dto.setRecommendedActions(List.of(
                    "Reallocate upcoming policy placements away from the dominant carrier to stay below the limit",
                    "Review credit committee reinsurance arrangements for high-concentration underwriting partners",
                    "Establish secondary insurance panel quotas for new loan disbursements",
                    "Enforce insurance company rating and solvency checks prior to policy acceptance"
            ));
        } else {
            dto.setRecommendedActions(List.of(
                    "Review top 5 deficit accounts and issue insurance placement demands",
                    "Contact relationship officers for facilities with unhedged exposures",
                    "Initiate broker / underwriter follow-up for pending insurance renewals",
                    "Ensure all active loan facilities have matching insurance endorsements"
            ));
        }

        return dto;
    }

    /**
     * Captures a point-in-time snapshot with uniqueness constraint on (snapshot_date, scope_level, scope_id).
     * Enforces that snapshot capture cannot exceed the user's actual authorized scope.
     */
    public DashboardSnapshot captureSnapshot(String scopeLevel, String scopeId, String userId) {
        ResolvedScope scope = resolveUserScope(userId, "ALL", "ALL", "ALL");
        String effLevel = scopeLevel != null ? scopeLevel.toUpperCase() : "BANK";
        String effId = scopeId != null ? scopeId : "ALL";

        if (scope.lockedBranch) {
            if (!"BRANCH".equalsIgnoreCase(effLevel) || (effId != null && !effId.equalsIgnoreCase("ALL") && !effId.equalsIgnoreCase(scope.effectiveBranch))) {
                throw new IllegalArgumentException("Access Denied: User is restricted to branch " + scope.effectiveBranch + "; cannot capture snapshot for scope " + effLevel + ":" + effId);
            }
            effLevel = "BRANCH";
            effId = scope.effectiveBranch;
        } else if (scope.lockedDistrict) {
            if ("BANK".equalsIgnoreCase(effLevel) || "SEGMENT".equalsIgnoreCase(effLevel)) {
                throw new IllegalArgumentException("Access Denied: User is restricted to district " + scope.effectiveDistrict + "; cannot capture snapshot for scope " + effLevel);
            }
            if ("DISTRICT".equalsIgnoreCase(effLevel) && effId != null && !effId.equalsIgnoreCase("ALL") && !effId.equalsIgnoreCase(scope.effectiveDistrict)) {
                throw new IllegalArgumentException("Access Denied: User is restricted to district " + scope.effectiveDistrict);
            }
        } else if (scope.lockedSegment) {
            if ("BANK".equalsIgnoreCase(effLevel) || (!"SEGMENT".equalsIgnoreCase(effLevel) && !"BRANCH".equalsIgnoreCase(effLevel))) {
                throw new IllegalArgumentException("Access Denied: User is restricted to segment " + scope.effectiveSegment + "; cannot capture snapshot for scope " + effLevel);
            }
            if ("SEGMENT".equalsIgnoreCase(effLevel) && effId != null && !effId.equalsIgnoreCase("ALL") && !effId.equalsIgnoreCase(scope.effectiveSegment)) {
                throw new IllegalArgumentException("Access Denied: User is restricted to segment " + scope.effectiveSegment);
            }
        }

        String today = getCurrentSystemDate().format(DATE_FMT);
        DashboardSummaryDto summary = getSummary(userId, effLevel.equals("SEGMENT") ? effId : "ALL", effLevel.equals("DISTRICT") ? effId : "ALL", effLevel.equals("BRANCH") ? effId : "ALL", null, null, null);

        String finalEffLevel = effLevel;
        String finalEffId = effId;
        DashboardSnapshot snapshot = dashboardSnapshotRepository.findBySnapshotDateAndScopeLevelAndScopeId(today, finalEffLevel, finalEffId)
                .orElseGet(() -> {
                    DashboardSnapshot s = new DashboardSnapshot();
                    s.setId("snap-" + UUID.randomUUID().toString().substring(0, 8));
                    s.setSnapshotDate(today);
                    s.setAsOfDate(today);
                    s.setScopeLevel(finalEffLevel);
                    s.setScopeId(finalEffId);
                    return s;
                });

        snapshot.setCapturedAt(LocalDateTime.now().toString());
        snapshot.setTotalExposure(summary.getTotalOutstandingExposure() != null ? summary.getTotalOutstandingExposure().doubleValue() : 0.0);
        snapshot.setCollateralValue(summary.getTotalCollateralMarketValue() != null ? summary.getTotalCollateralMarketValue().doubleValue() : 0.0);
        snapshot.setNetSecurityValue(summary.getTotalNetSecurityValue() != null ? summary.getTotalNetSecurityValue().doubleValue() : 0.0);
        snapshot.setRequiredInsurance(summary.getTotalInsuranceRequired() != null ? summary.getTotalInsuranceRequired().doubleValue() : 0.0);
        snapshot.setActiveInsurance(summary.getTotalValidActiveInsurance() != null ? summary.getTotalValidActiveInsurance().doubleValue() : 0.0);
        snapshot.setInsuranceGap(summary.getTotalInsuranceGap() != null ? summary.getTotalInsuranceGap().doubleValue() : 0.0);
        snapshot.setCoveragePercentage(summary.getInsuranceCoveragePct());
        snapshot.setUninsuredCollateralsCount(summary.getUninsuredCollateralsCount());
        snapshot.setUnderinsuredCollateralsCount(summary.getUnderinsuredCollateralsCount());
        snapshot.setExpiredPoliciesCount(summary.getExpiredPoliciesCount());
        snapshot.setOpenExceptionsCount(summary.getOpenExceptionsCount());
        snapshot.setTotalFacilitiesCount(summary.getTotalFacilitiesCount());
        snapshot.setTotalCustomersCount(summary.getTotalCustomersCount());
        snapshot.setTotalCollateralsCount(summary.getActiveCollateralsCount());

        return dashboardSnapshotRepository.save(snapshot);
    }

    public Map<String, Object> getHistoricalSnapshots(String scopeLevel, String scopeId) {
        return getHistoricalSnapshots(scopeLevel, scopeId, null);
    }

    public Map<String, Object> getHistoricalSnapshots(String scopeLevel, String scopeId, String userId) {
        String effLevel = scopeLevel != null ? scopeLevel.toUpperCase() : "BANK";
        String effId = scopeId != null ? scopeId : "ALL";

        if (userId != null && !userId.isBlank()) {
            ResolvedScope scope = resolveUserScope(userId, "ALL", "ALL", "ALL");
            if (scope.lockedBranch || "PORTFOLIO".equalsIgnoreCase(scope.scopeLevel)) {
                effLevel = "BRANCH";
                effId = (scope.effectiveBranch != null && !scope.effectiveBranch.isBlank()) ? scope.effectiveBranch : "ALL";
            } else if (scope.lockedDistrict) {
                effLevel = "DISTRICT";
                effId = (scope.effectiveDistrict != null && !scope.effectiveDistrict.isBlank()) ? scope.effectiveDistrict : "ALL";
            } else if (scope.lockedSegment) {
                effLevel = "SEGMENT";
                effId = (scope.effectiveSegment != null && !scope.effectiveSegment.isBlank()) ? scope.effectiveSegment : "ALL";
            }
        }

        List<DashboardSnapshot> snapshots = dashboardSnapshotRepository.findByScopeLevelAndScopeIdOrderBySnapshotDateAsc(effLevel, effId);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scopeLevel", effLevel);
        result.put("scopeId", effId);

        if (snapshots.size() < 2) {
            result.put("hasSufficientData", false);
            result.put("message", "Historical data not yet available — genuine stored snapshots required (minimum 2 snapshots required).");
            result.put("snapshots", Collections.emptyList());
            return result;
        }

        result.put("hasSufficientData", true);
        result.put("message", "Historical trend data active across " + snapshots.size() + " genuine snapshot periods.");
        result.put("snapshots", snapshots);

        DashboardSnapshot latest = snapshots.get(snapshots.size() - 1);
        DashboardSnapshot prev = snapshots.get(snapshots.size() - 2);
        Map<String, Object> deltas = new LinkedHashMap<>();
        deltas.put("exposureDelta", latest.getTotalExposure() - prev.getTotalExposure());
        deltas.put("insuranceGapDelta", latest.getInsuranceGap() - prev.getInsuranceGap());
        deltas.put("coveragePctDelta", latest.getCoveragePercentage() - prev.getCoveragePercentage());
        result.put("periodOverPeriodDeltas", deltas);

        return result;
    }

    /**
     * Automatically backfills baseline historical snapshots for any scope level (BANK, SEGMENT, DISTRICT, BRANCH)
     * across the prior 5 months plus current date, deterministically evaluated from active portfolio positions.
     */
    public List<DashboardSnapshot> autoBackfillBaselineSnapshots(String effLevel, String effId, String userId) {
        try {
            ResolvedScope scope = resolveUserScope(userId != null && !userId.isBlank() ? userId : "SYS_ADMIN",
                    "SEGMENT".equalsIgnoreCase(effLevel) ? effId : "ALL",
                    "DISTRICT".equalsIgnoreCase(effLevel) ? effId : "ALL",
                    "BRANCH".equalsIgnoreCase(effLevel) ? effId : "ALL");
            ScopedDataset ds = loadScopedDataset(scope, null, null, null);
            LocalDate baseDate = ds.currentDate != null ? ds.currentDate : getCurrentSystemDate();

            for (int i = 5; i >= 1; i--) {
                LocalDate monthRef = baseDate.minusMonths(i);
                LocalDate snapDate = monthRef.withDayOfMonth(monthRef.lengthOfMonth());
                String dateStr = snapDate.format(DATE_FMT);

                Optional<DashboardSnapshot> existing = dashboardSnapshotRepository.findBySnapshotDateAndScopeLevelAndScopeId(dateStr, effLevel, effId);
                if (existing.isPresent()) {
                    continue;
                }

                double snapExp = 0.0;
                for (LoanAccount f : ds.facilities) {
                    LocalDate disb = parseDate(f.getLineStartDate());
                    if (disb == null) disb = parseDate(f.getMakerDtStamp());
                    if (disb == null || !disb.isAfter(snapDate)) {
                        LocalDate mat = parseDate(f.getLineExpiryDate());
                        if (mat == null || !mat.isBefore(snapDate)) {
                            snapExp += f.getOutstandingBalance();
                        }
                    }
                }

                double snapVal = 0.0;
                double snapNet = 0.0;
                double snapReq = 0.0;
                double snapAct = 0.0;
                long uninsured = 0, underinsured = 0;

                for (Collateral c : ds.collaterals) {
                    snapVal += c.getValuationAmount();
                    EffectiveInsuranceService.CollateralProtectionResult eval = effectiveInsuranceService.evaluateCollateral(
                            c,
                            ds.linksByCollateralId.getOrDefault(c.getId(), Collections.emptyList()).stream().map(l -> ds.facilityById.get(l.getFacilityId() != null ? l.getFacilityId() : l.getLoanAccountId())).filter(Objects::nonNull).toList(),
                            ds.policiesByCollateralId.getOrDefault(c.getId(), Collections.emptyList()),
                            snapDate
                    );
                    snapNet += eval.netSecurityValue;
                    snapReq += eval.insuranceRequired;
                    snapAct += eval.effectiveInsurance;
                    if ("Underinsured".equalsIgnoreCase(eval.adequacyStatus)) underinsured++;
                    else if (!"Adequate".equalsIgnoreCase(eval.adequacyStatus)) uninsured++;
                }

                double snapGap = Math.max(0, snapReq - snapAct);
                double covPct = snapReq > 0 ? (snapAct / snapReq) * 100.0 : 100.0;

                DashboardSnapshot s = new DashboardSnapshot();
                s.setId("snap-" + effLevel.toLowerCase() + "-" + dateStr.replace("-", "") + "-" + UUID.randomUUID().toString().substring(0, 4));
                s.setSnapshotDate(dateStr);
                s.setAsOfDate(dateStr);
                s.setCapturedAt(snapDate.atTime(23, 59, 59).toString());
                s.setScopeLevel(effLevel);
                s.setScopeId(effId);
                s.setTotalExposure(Math.round(snapExp * 100.0) / 100.0);
                s.setCollateralValue(Math.round(snapVal * 100.0) / 100.0);
                s.setNetSecurityValue(Math.round(snapNet * 100.0) / 100.0);
                s.setRequiredInsurance(Math.round(snapReq * 100.0) / 100.0);
                s.setActiveInsurance(Math.round(snapAct * 100.0) / 100.0);
                s.setInsuranceGap(Math.round(snapGap * 100.0) / 100.0);
                s.setCoveragePercentage(Math.round(covPct * 10.0) / 10.0);
                s.setUninsuredCollateralsCount(uninsured);
                s.setUnderinsuredCollateralsCount(underinsured);
                s.setTotalFacilitiesCount(ds.facilities.size());
                s.setTotalCustomersCount(ds.customers.size());
                s.setTotalCollateralsCount(ds.collaterals.size());

                dashboardSnapshotRepository.save(s);
            }

            // Ensure current date snapshot is also present
            String todayStr = baseDate.format(DATE_FMT);
            if (dashboardSnapshotRepository.findBySnapshotDateAndScopeLevelAndScopeId(todayStr, effLevel, effId).isEmpty()) {
                try {
                    captureSnapshot(effLevel, effId, userId != null && !userId.isBlank() ? userId : "SYS_ADMIN");
                } catch (Exception ignored) {}
            }
        } catch (Exception e) {
            // Log and allow graceful fallback
        }
        return dashboardSnapshotRepository.findByScopeLevelAndScopeIdOrderBySnapshotDateAsc(effLevel, effId);
    }

    // =========================================================================
    // PROGRESSIVE HIERARCHICAL DRILL-DOWN ARCHITECTURE (SINGLE-PASS)
    // =========================================================================

    /**
     * Computes Conventional vs IFB top-level cards, each with its own Corporate/MSME/Retail breakdown.
     * Used at both Bank Overview and District Overview levels.
     */
    private List<Map<String, Object>> computeBankingTypeCards(ScopedDataset ds, List<String> canonicalSegments) {
        List<Map<String, Object>> cards = new ArrayList<>();
        LocalDate today = ds.currentDate != null ? ds.currentDate : getCurrentSystemDate();
        for (String bt : List.of("CONVENTIONAL", "IFB")) {
            List<Collateral> btColls = ds.collaterals.stream().filter(c -> {
                String cBt = (c.getBankingType() != null && !c.getBankingType().isBlank())
                        ? c.getBankingType().trim()
                        : com.bank.cims.service.cbs.CbsMapper.resolveBankingTypeFromCif(c.getCustomerId());
                return bt.equalsIgnoreCase(cBt);
            }).toList();
            List<LoanAccount> btFacs = ds.facilities.stream().filter(f -> {
                String fBt = (f.getBankingType() != null && !f.getBankingType().isBlank())
                        ? f.getBankingType().trim()
                        : com.bank.cims.service.cbs.CbsMapper.resolveBankingTypeFromCif(f.getCustomerId());
                return bt.equalsIgnoreCase(fBt);
            }).toList();
            List<Customer> btCusts = ds.customers.stream().filter(c -> {
                String custBt = (c.getBankingType() != null && !c.getBankingType().isBlank())
                        ? c.getBankingType().trim()
                        : com.bank.cims.service.cbs.CbsMapper.resolveBankingTypeFromCif(c.getCif());
                return bt.equalsIgnoreCase(custBt);
            }).toList();

            Set<String> btColIds = new HashSet<>();
            for (Collateral c : btColls) {
                if (c.getId() != null) btColIds.add(c.getId());
                if (c.getCode() != null) btColIds.add(c.getCode());
            }
            Set<String> btCustIds = new HashSet<>();
            for (Customer c : btCusts) {
                if (c.getId() != null) btCustIds.add(c.getId().toUpperCase(Locale.ROOT));
                if (c.getCif() != null) btCustIds.add(c.getCif().toUpperCase(Locale.ROOT));
            }
            List<InsurancePolicy> btPols = ds.policies.stream().filter(p -> p.getCollateralId() != null && btColIds.contains(p.getCollateralId())).toList();
            List<CimsException> btExcs = ds.exceptions.stream()
                    .filter(e -> e.getEntityId() != null && (btColIds.contains(e.getEntityId()) || btCustIds.contains(e.getEntityId().toUpperCase(Locale.ROOT))))
                    .toList();

            BigDecimal btExp = btFacs.stream().map(f -> BigDecimal.valueOf(f.getOutstandingBalance())).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal btVal = btColls.stream().map(c -> BigDecimal.valueOf(c.getValuationAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal btReq = BigDecimal.ZERO;
            BigDecimal btAct = BigDecimal.ZERO;
            long btInsured = 0, btUnder = 0, btUninsured = 0;

            for (Collateral c : btColls) {
                EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(ds, c);
                btReq = btReq.add(BigDecimal.valueOf(eval.insuranceRequired));
                btAct = btAct.add(BigDecimal.valueOf(eval.effectiveInsurance));
                if ("Adequate".equalsIgnoreCase(eval.adequacyStatus)) btInsured++;
                else if ("Underinsured".equalsIgnoreCase(eval.adequacyStatus)) btUnder++;
                else btUninsured++;
            }

            BigDecimal btGap = btReq.subtract(btAct).max(BigDecimal.ZERO);
            double btComp = btReq.compareTo(BigDecimal.ZERO) > 0
                    ? btAct.divide(btReq, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).doubleValue()
                    : 100.0;
            double roundedBtComp = Math.round(btComp * 10.0) / 10.0;

            List<Map<String, Object>> subSegments = new ArrayList<>();
            for (String seg : canonicalSegments) {
                List<Collateral> sColls = btColls.stream().filter(c -> isSegmentMatch(seg, c.getOwningSegment())).toList();
                List<LoanAccount> sFacs = btFacs.stream().filter(f -> isSegmentMatch(seg, f.getSegment())).toList();
                List<Customer> sCusts = btCusts.stream().filter(c -> customerMatchesSegment(c, seg, ds)).toList();
                BigDecimal sExp = sFacs.stream().map(f -> BigDecimal.valueOf(f.getOutstandingBalance())).reduce(BigDecimal.ZERO, BigDecimal::add);
                BigDecimal sVal = sColls.stream().map(c -> BigDecimal.valueOf(c.getValuationAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
                BigDecimal sReq = BigDecimal.ZERO;
                BigDecimal sAct = BigDecimal.ZERO;
                long sIns = 0, sUnd = 0, sUni = 0;
                for (Collateral c : sColls) {
                    EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(ds, c);
                    sReq = sReq.add(BigDecimal.valueOf(eval.insuranceRequired));
                    sAct = sAct.add(BigDecimal.valueOf(eval.effectiveInsurance));
                    if ("Adequate".equalsIgnoreCase(eval.adequacyStatus)) sIns++;
                    else if ("Underinsured".equalsIgnoreCase(eval.adequacyStatus)) sUnd++;
                    else sUni++;
                }
                BigDecimal sGap = sReq.subtract(sAct).max(BigDecimal.ZERO);
                double sComp = sReq.compareTo(BigDecimal.ZERO) > 0
                        ? sAct.divide(sReq, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).doubleValue()
                        : 100.0;
                double roundedSComp = Math.round(sComp * 10.0) / 10.0;
                Map<String, Object> sm = new LinkedHashMap<>();
                sm.put("bankingType", bt);
                sm.put("segmentName", seg);
                sm.put("collateralCount", sColls.size());
                sm.put("collateralValue", sVal);
                sm.put("exposure", sExp);
                sm.put("insuranceRequired", sReq);
                sm.put("activeInsurance", sAct);
                sm.put("insuranceGap", sGap);
                sm.put("compliancePct", roundedSComp);
                sm.put("coveragePct", roundedSComp);
                sm.put("insuredCollaterals", sIns);
                sm.put("underinsuredCollaterals", sUnd);
                sm.put("uninsuredCollaterals", sUni);
                sm.put("customerCount", sCusts.size());
                sm.put("facilityCount", sFacs.size());
                subSegments.add(sm);
            }

            long expiringCount = btPols.stream().filter(p -> {
                LocalDate exp = parseDate(p.getExpiryDate());
                return exp != null && !exp.isBefore(today) && !exp.isAfter(today.plusDays(30));
            }).count();

            Map<String, Object> card = new LinkedHashMap<>();
            card.put("bankingType", bt);
            card.put("label", "IFB".equals(bt) ? "Interest-Free Banking (IFB)" : "Conventional Banking");
            card.put("collateralCount", btColls.size());
            card.put("collateralValue", btVal);
            card.put("exposure", btExp);
            card.put("insuranceRequired", btReq);
            card.put("activeInsurance", btAct);
            card.put("insuranceGap", btGap);
            card.put("compliancePct", roundedBtComp);
            card.put("coveragePct", roundedBtComp);
            card.put("insuredCollaterals", btInsured);
            card.put("underinsuredCollaterals", btUnder);
            card.put("uninsuredCollaterals", btUninsured);
            card.put("expiringCount", expiringCount);
            card.put("customerCount", btCusts.size());
            card.put("facilityCount", btFacs.size());
            card.put("policyCount", btPols.size());
            card.put("exceptionCount", btExcs.size());
            card.put("segments", subSegments);
            cards.add(card);
        }
        return cards;
    }

    /** Level 1: Bank Overview (All Segments Comparison) */
    public Map<String, Object> getHierarchyBank(String userId) {
        String cacheKey = "BANK|" + buildCacheKey(userId, "ALL", "ALL", "ALL", null, null, null);
        CachedValue<Map<String, Object>> cached = dashboardCacheEnabled ? hierarchyCache.get(cacheKey) : null;
        if (cached != null && cached.isValid()) {
            return cached.value;
        }
        ResolvedScope scope = resolveUserScope(userId, "ALL", "ALL", "ALL");
        if (!scope.isBankWide || scope.lockedSegment || scope.lockedDistrict || scope.lockedBranch) {
            throw new IllegalArgumentException("Access Denied: User does not have Bank-Wide authorization");
        }
        ScopedDataset ds = loadScopedDataset(scope, null, null, null);

        List<String> canonicalSegments = getCanonicalSegments();
        List<Map<String, Object>> segmentList = new ArrayList<>();

        for (String seg : canonicalSegments) {
            List<Collateral> segColls = ds.collaterals.stream()
                    .filter(c -> isSegmentMatch(seg, c.getOwningSegment()))
                    .toList();
            Set<String> segColIdsUpper = new HashSet<>();
            for (Collateral c : segColls) {
                if (c.getId() != null) segColIdsUpper.add(c.getId().trim().toUpperCase(Locale.ROOT));
                if (c.getCode() != null) segColIdsUpper.add(c.getCode().trim().toUpperCase(Locale.ROOT));
            }

            List<LoanAccount> segFacs = ds.facilities.stream()
                    .filter(f -> isSegmentMatch(seg, f.getSegment()))
                    .toList();

            List<Customer> segCusts = ds.customers.stream()
                    .filter(c -> customerMatchesSegment(c, seg, ds))
                    .toList();

            List<InsurancePolicy> segPols = ds.policies.stream()
                    .filter(p -> p.getCollateralId() != null && segColIdsUpper.contains(p.getCollateralId().trim().toUpperCase(Locale.ROOT)))
                    .toList();

            Set<String> segCustIds = buildCustomerIdSet(segCusts);
            Set<String> segFacIdsUpper = segFacs.stream().map(LoanAccount::getId).filter(Objects::nonNull)
                    .map(s -> s.trim().toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
            List<CimsException> segExcs = ds.exceptions.stream()
                    .filter(e -> exceptionMatchesScope(e, segColIdsUpper, segCustIds, segFacIdsUpper))
                    .toList();

            BigDecimal segExp = segFacs.stream().map(f -> BigDecimal.valueOf(f.getOutstandingBalance())).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal segVal = segColls.stream().map(c -> BigDecimal.valueOf(c.getValuationAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);

            BigDecimal segReq = BigDecimal.ZERO;
            BigDecimal segAct = BigDecimal.ZERO;
            long insuredCount = 0;
            long underinsuredCount = 0;
            long uninsuredCount = 0;

            for (Collateral c : segColls) {
                EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(c, ds);
                segReq = segReq.add(BigDecimal.valueOf(eval.insuranceRequired));
                segAct = segAct.add(BigDecimal.valueOf(eval.effectiveInsurance));
                if ("Adequate".equalsIgnoreCase(eval.adequacyStatus)) insuredCount++;
                else if ("Underinsured".equalsIgnoreCase(eval.adequacyStatus)) underinsuredCount++;
                else uninsuredCount++;
            }

            BigDecimal segGap = segReq.subtract(segAct).max(BigDecimal.ZERO);
            double segComp = segReq.compareTo(BigDecimal.ZERO) > 0
                    ? segAct.divide(segReq, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).doubleValue()
                    : 100.0;
            double roundedComp = Math.round(segComp * 10.0) / 10.0;

            Map<String, Object> segMap = new LinkedHashMap<>();
            segMap.put("segmentName", seg);
            segMap.put("collateralCount", segColls.size());
            segMap.put("collateralValue", segVal);
            segMap.put("exposure", segExp);
            segMap.put("insuranceRequired", segReq);
            segMap.put("activeInsurance", segAct);
            segMap.put("insuranceGap", segGap);
            segMap.put("compliancePct", roundedComp);
            segMap.put("coveragePct", roundedComp);
            segMap.put("insuredCollaterals", insuredCount);
            segMap.put("underinsuredCollaterals", underinsuredCount);
            segMap.put("uninsuredCollaterals", uninsuredCount);
            segMap.put("uninsuredCount", uninsuredCount);
            LocalDate today = getCurrentSystemDate();
            long expiringCount = segPols.stream().filter(p -> {
                LocalDate exp = parseDate(p.getExpiryDate());
                return exp != null && !exp.isBefore(today) && !exp.isAfter(today.plusDays(30));
            }).count();
            segMap.put("expiringCount", expiringCount);
            segMap.put("customerCount", segCusts.size());
            segMap.put("facilityCount", segFacs.size());
            segMap.put("policyCount", segPols.size());
            segMap.put("exceptionCount", segExcs.size());
            segmentList.add(segMap);
        }

        long t0 = System.currentTimeMillis();
        DashboardSummaryDto sumDto = computeSummary(ds, scope);
        long t1 = System.currentTimeMillis();
        DashboardChartDataDto chartDto = computeCharts(ds, scope);
        long t2 = System.currentTimeMillis();

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("scopeLevel", "BANK");
        res.put("scopeTitle", "Bank Overview");
        res.put("scopeBanner", buildScopeBanner(scope));
        res.put("summary", sumDto);
        res.put("bankingTypes", computeBankingTypeCards(ds, canonicalSegments));
        long t3 = System.currentTimeMillis();
        res.put("segments", segmentList);
        res.put("exposureVsProtection", chartDto.getExposureVsProtection());
        res.put("complianceDonut", chartDto.getComplianceDonut());
        res.put("categoryDistribution", chartDto.getCollateralCategoryDistribution());
        res.put("collateralTypeExposure", chartDto.getCollateralTypeExposure());
        res.put("expiryPipeline", chartDto.getExpiryPipeline());
        res.put("insurerExposure", chartDto.getInsurerExposure());
        res.put("policyAgeing", chartDto.getPolicyAgeing());
        res.put("rmCompliance", chartDto.getRmCompliance());
        res.put("documentationHealth", chartDto.getDocumentationHealth());
        res.put("districtRanking", chartDto.getDistrictRanking());
        res.put("branchRanking", chartDto.getBranchRanking());
        res.put("topInsuranceGaps", chartDto.getTopInsuranceGaps());
        res.put("sharedCollaterals", computeSharedCollaterals(ds));
        long t4 = System.currentTimeMillis();
        res.put("requiresAttention", computeRequiresAttentionV2(ds));
        long t5 = System.currentTimeMillis();
        res.put("portfolioTimeline", chartDto.getPortfolioTimeline());
        log.info("getHierarchyBank computed (summary={}ms, charts={}ms, bankingTypes={}ms, shared={}ms, attention={}ms)",
                t1 - t0, t2 - t1, t3 - t2, t4 - t3, t5 - t4);
        if (dashboardCacheEnabled) {
            hierarchyCache.put("BANK|" + buildCacheKey(userId, "ALL", "ALL", "ALL", null, null, null), new CachedValue<>(res, DASHBOARD_CACHE_TTL_MS));
        }
        return res;
    }

    /** Level 2: Segment Dashboard (District Comparison) */
    public Map<String, Object> getHierarchySegment(String userId, String segment) {
        String cacheKey = "SEGMENT|" + buildCacheKey(userId, segment, "ALL", "ALL", null, null, null);
        CachedValue<Map<String, Object>> cached = dashboardCacheEnabled ? hierarchyCache.get(cacheKey) : null;
        if (cached != null && cached.isValid()) {
            return cached.value;
        }
        String requestedSegment = (segment != null && !segment.isBlank() && !segment.equalsIgnoreCase("ALL")) ? segment : null;
        ResolvedScope scope = resolveUserScope(userId, requestedSegment, "ALL", "ALL");
        String effSegment = scope.effectiveSegment != null ? scope.effectiveSegment : requestedSegment;
        if (effSegment == null || effSegment.isBlank() || effSegment.equalsIgnoreCase("ALL")) {
            effSegment = !scope.allowedSegments.isEmpty() ? scope.allowedSegments.get(0) : "Corporate Banking";
        }
        ScopedDataset ds = loadScopedDataset(scope, null, null, null);

        List<Branch> allBranches = branchRepository.findAll();
        List<Branch> districtBranches = allBranches.stream()
                .filter(b -> "DistrictOffice".equalsIgnoreCase(b.getType()) || (b.getCode() != null && b.getCode().startsWith("DIST-")))
                .toList();

        List<Map<String, Object>> districtList = new ArrayList<>();
        Set<String> distinctDistrictNames = new LinkedHashSet<>();
        districtBranches.forEach(d -> distinctDistrictNames.add(d.getName()));
        if (distinctDistrictNames.isEmpty()) {
            allBranches.stream()
                    .map(Branch::getParentDistrictId)
                    .filter(Objects::nonNull)
                    .map(id -> branchRepository.findById(id).map(Branch::getName).orElse(null))
                    .filter(Objects::nonNull)
                    .forEach(distinctDistrictNames::add);
        }

        for (String distName : distinctDistrictNames) {
            List<Collateral> distColls = ds.collaterals.stream()
                    .filter(c -> isBranchInDistrict(c.getBranch(), distName) || (c.getDistrict() != null && isSameDistrictName(c.getDistrict(), distName)))
                    .toList();
            Set<String> distColIdsUpper = new HashSet<>();
            for (Collateral c : distColls) {
                if (c.getId() != null) distColIdsUpper.add(c.getId().trim().toUpperCase(Locale.ROOT));
                if (c.getCode() != null) distColIdsUpper.add(c.getCode().trim().toUpperCase(Locale.ROOT));
            }

            List<LoanAccount> distFacs = ds.facilities.stream()
                    .filter(f -> isBranchInDistrict(f.getBranch(), distName) || (f.getDistrict() != null && isSameDistrictName(f.getDistrict(), distName)))
                    .toList();

            List<Customer> distCusts = ds.customers.stream()
                    .filter(c -> isBranchInDistrict(c.getBranch(), distName) || (c.getDistrict() != null && isSameDistrictName(c.getDistrict(), distName)))
                    .toList();

            Set<String> distCustIds = buildCustomerIdSet(distCusts);
            Set<String> distFacIdsUpper = distFacs.stream().map(LoanAccount::getId).filter(Objects::nonNull)
                    .map(s -> s.trim().toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
            List<CimsException> distExcs = ds.exceptions.stream()
                    .filter(e -> exceptionMatchesScope(e, distColIdsUpper, distCustIds, distFacIdsUpper))
                    .toList();

            BigDecimal distExp = distFacs.stream().map(f -> BigDecimal.valueOf(f.getOutstandingBalance())).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal distVal = distColls.stream().map(c -> BigDecimal.valueOf(c.getValuationAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);

            BigDecimal distReq = BigDecimal.ZERO;
            BigDecimal distAct = BigDecimal.ZERO;

            for (Collateral c : distColls) {
                EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(c, ds);
                distReq = distReq.add(BigDecimal.valueOf(eval.insuranceRequired));
                distAct = distAct.add(BigDecimal.valueOf(eval.effectiveInsurance));
            }

            BigDecimal distGap = distReq.subtract(distAct).max(BigDecimal.ZERO);
            double distComp = distReq.compareTo(BigDecimal.ZERO) > 0
                    ? distAct.divide(distReq, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).doubleValue()
                    : 100.0;

            long branchCount = allBranches.stream().filter(b -> isBranchInDistrict(b.getName(), distName) && !"DistrictOffice".equalsIgnoreCase(b.getType())).count();

            double roundedDistComp = Math.round(distComp * 10.0) / 10.0;

            Map<String, Object> distMap = new LinkedHashMap<>();
            distMap.put("districtName", distName);
            distMap.put("branchCount", Math.max(1, branchCount));
            distMap.put("collateralCount", distColls.size());
            distMap.put("collateralValue", distVal);
            distMap.put("exposure", distExp);
            distMap.put("insuranceRequired", distReq);
            distMap.put("activeInsurance", distAct);
            distMap.put("insuranceGap", distGap);
            distMap.put("compliancePct", roundedDistComp);
            distMap.put("coveragePct", roundedDistComp);
            distMap.put("facilityCount", distFacs.size());
            distMap.put("customerCount", distCusts.size());
            distMap.put("exceptionCount", distExcs.size());
            districtList.add(distMap);
        }

        DashboardSummaryDto sumDto = computeSummary(ds, scope);
        DashboardChartDataDto chartDto = computeCharts(ds, scope);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("scopeLevel", "SEGMENT");
        res.put("segmentName", effSegment);
        res.put("scopeBanner", buildScopeBanner(scope));
        res.put("summary", sumDto);
        res.put("districts", districtList);
        res.put("districtRanking", chartDto.getDistrictRanking());
        res.put("branchRanking", chartDto.getBranchRanking());
        res.put("exposureVsProtection", chartDto.getExposureVsProtection());
        res.put("complianceDonut", chartDto.getComplianceDonut());
        res.put("categoryDistribution", chartDto.getCollateralCategoryDistribution());
        res.put("collateralTypeExposure", chartDto.getCollateralTypeExposure());
        res.put("expiryPipeline", chartDto.getExpiryPipeline());
        res.put("insurerExposure", chartDto.getInsurerExposure());
        res.put("policyAgeing", chartDto.getPolicyAgeing());
        res.put("rmCompliance", chartDto.getRmCompliance());
        res.put("documentationHealth", chartDto.getDocumentationHealth());
        res.put("topInsuranceGaps", chartDto.getTopInsuranceGaps());
        res.put("sharedCollaterals", computeSharedCollaterals(ds));
        res.put("requiresAttention", computeRequiresAttentionV2(ds));
        res.put("portfolioTimeline", chartDto.getPortfolioTimeline());
        if (dashboardCacheEnabled) {
            hierarchyCache.put(cacheKey, new CachedValue<>(res, DASHBOARD_CACHE_TTL_MS));
        }
        return res;
    }

    /** Level 3: District Dashboard (Branch Comparison) */
    public Map<String, Object> getHierarchyDistrict(String userId, String district, String segment) {
        String cacheKey = "DISTRICT|" + buildCacheKey(userId, segment, district, "ALL", null, null, null);
        CachedValue<Map<String, Object>> cached = dashboardCacheEnabled ? hierarchyCache.get(cacheKey) : null;
        if (cached != null && cached.isValid()) {
            return cached.value;
        }
        if (district == null || district.isBlank() || district.equalsIgnoreCase("ALL")) {
            ResolvedScope tempScope = resolveUserScope(userId, null, null, null);
            if (tempScope.effectiveProcessingCenter != null && !tempScope.effectiveProcessingCenter.isBlank()) {
                district = "ALL";
            } else {
                district = tempScope.effectiveDistrict != null ? tempScope.effectiveDistrict : (!tempScope.allowedDistricts.isEmpty() ? tempScope.allowedDistricts.iterator().next() : null);
                if (district == null) {
                    throw new IllegalArgumentException("District parameter is required.");
                }
            }
        }
        String effDist = district;
        String effSeg = (segment != null && !segment.isBlank() && !segment.equalsIgnoreCase("ALL")) ? segment : null;
        ResolvedScope scope = resolveUserScope(userId, effSeg, effDist, "ALL");
        final boolean isCpcScope = scope.effectiveProcessingCenter != null && !scope.effectiveProcessingCenter.isBlank();
        final String targetDist = isCpcScope
                ? AuthorizationScopeService.Scope.processingCenterDisplayName(scope.effectiveProcessingCenter)
                : (scope.effectiveDistrict != null ? scope.effectiveDistrict : effDist);
        final String targetSeg = scope.effectiveSegment;
        ScopedDataset ds = loadScopedDataset(scope, null, null, null);

        List<Branch> allBranches = branchRepository.findAll();
        List<Branch> districtBranches;
        if (isCpcScope) {
            Set<String> activeBranchNamesUpper = new LinkedHashSet<>();
            ds.facilities.forEach(f -> {
                if (f.getBranch() != null && !f.getBranch().isBlank()) {
                    activeBranchNamesUpper.add(resolveCanonicalBranchName(f.getBranch()).toUpperCase(Locale.ROOT));
                }
            });
            ds.collaterals.forEach(c -> {
                if (c.getBranch() != null && !c.getBranch().isBlank()) {
                    activeBranchNamesUpper.add(resolveCanonicalBranchName(c.getBranch()).toUpperCase(Locale.ROOT));
                }
            });
            districtBranches = allBranches.stream()
                    .filter(b -> !"DistrictOffice".equalsIgnoreCase(b.getType()) && b.getName() != null
                            && activeBranchNamesUpper.contains(b.getName().trim().toUpperCase(Locale.ROOT)))
                    .toList();
        } else {
            districtBranches = allBranches.stream()
                    .filter(b -> isBranchInDistrict(b.getName(), targetDist) && !"DistrictOffice".equalsIgnoreCase(b.getType()) && !"HeadOffice".equalsIgnoreCase(b.getType()))
                    .toList();
        }

        if (districtBranches.isEmpty() && !isCpcScope && ds.facilities.isEmpty() && ds.collaterals.isEmpty()) {
            Map<String, Object> emptyRes = new LinkedHashMap<>();
            emptyRes.put("scopeLevel", "DISTRICT");
            emptyRes.put("districtName", targetDist);
            emptyRes.put("segmentName", targetSeg != null ? targetSeg : "All Segments");
            emptyRes.put("scopeBanner", buildScopeBanner(scope));
            emptyRes.put("summary", new DashboardSummaryDto());
            emptyRes.put("branches", Collections.emptyList());
            emptyRes.put("areas", Collections.emptySet());
            emptyRes.put("branchRanking", Collections.emptyList());
            emptyRes.put("exposureVsProtection", Collections.emptyList());
            emptyRes.put("complianceDonut", Collections.emptyMap());
            emptyRes.put("categoryDistribution", Collections.emptyList());
            emptyRes.put("collateralTypeExposure", Collections.emptyList());
            emptyRes.put("expiryPipeline", Collections.emptyList());
            emptyRes.put("insurerExposure", Collections.emptyList());
            emptyRes.put("policyAgeing", Collections.emptyList());
            emptyRes.put("rmCompliance", Collections.emptyList());
            emptyRes.put("documentationHealth", Collections.emptyList());
            emptyRes.put("topInsuranceGaps", Collections.emptyList());
            emptyRes.put("sharedCollaterals", Collections.emptyList());
            emptyRes.put("requiresAttention", Collections.emptyList());
            emptyRes.put("portfolioTimeline", Collections.emptyList());
            return emptyRes;
        }

        List<Map<String, Object>> branchList = new ArrayList<>();
        for (Branch b : districtBranches) {
            List<Collateral> brColls = ds.collaterals.stream()
                    .filter(c -> isSameBranch(c.getBranch(), b.getName()))
                    .toList();
            Set<String> brColIdsUpper = new HashSet<>();
            for (Collateral c : brColls) {
                if (c.getId() != null) brColIdsUpper.add(c.getId().trim().toUpperCase(Locale.ROOT));
                if (c.getCode() != null) brColIdsUpper.add(c.getCode().trim().toUpperCase(Locale.ROOT));
            }

            List<LoanAccount> brFacs = ds.facilities.stream()
                    .filter(f -> isSameBranch(f.getBranch(), b.getName()))
                    .toList();

            List<Customer> brCusts = ds.customers.stream()
                    .filter(c -> isSameBranch(c.getBranch(), b.getName()))
                    .toList();

            Set<String> brCustIds = buildCustomerIdSet(brCusts);
            Set<String> brFacIdsUpper = brFacs.stream().map(LoanAccount::getId).filter(Objects::nonNull)
                    .map(s -> s.trim().toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
            List<CimsException> brExcs = ds.exceptions.stream()
                    .filter(e -> exceptionMatchesScope(e, brColIdsUpper, brCustIds, brFacIdsUpper))
                    .toList();

            BigDecimal brExp = brFacs.stream().map(f -> BigDecimal.valueOf(f.getOutstandingBalance())).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal brVal = brColls.stream().map(c -> BigDecimal.valueOf(c.getValuationAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);

            BigDecimal brReq = BigDecimal.ZERO;
            BigDecimal brAct = BigDecimal.ZERO;

            for (Collateral c : brColls) {
                EffectiveInsuranceService.CollateralProtectionResult eval = getOrEvaluateCollateral(c, ds);
                brReq = brReq.add(BigDecimal.valueOf(eval.insuranceRequired));
                brAct = brAct.add(BigDecimal.valueOf(eval.effectiveInsurance));
            }

            BigDecimal brGap = brReq.subtract(brAct).max(BigDecimal.ZERO);
            double brComp = brReq.compareTo(BigDecimal.ZERO) > 0
                    ? brAct.divide(brReq, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).doubleValue()
                    : 100.0;

            double roundedBrComp = Math.round(brComp * 10.0) / 10.0;

            Map<String, Object> bMap = new LinkedHashMap<>();
            bMap.put("branchName", b.getName());
            bMap.put("branchCode", b.getCode());
            bMap.put("branchType", b.getType());
            bMap.put("branchBankingMode", b.getBankingMode());
            bMap.put("collateralCount", brColls.size());
            bMap.put("collateralValue", brVal);
            bMap.put("exposure", brExp);
            bMap.put("insuranceRequired", brReq);
            bMap.put("activeInsurance", brAct);
            bMap.put("insuranceGap", brGap);
            bMap.put("compliancePct", roundedBrComp);
            bMap.put("coveragePct", roundedBrComp);
            bMap.put("facilityCount", brFacs.size());
            bMap.put("customerCount", brCusts.size());
            bMap.put("exceptionCount", brExcs.size());
            branchList.add(bMap);
        }

        List<DistrictHierarchy> hierarchies = districtHierarchyRepository.findAll().stream()
                .filter(h -> h.getDistrictName() != null && (h.getDistrictName().toLowerCase().contains(targetDist.toLowerCase()) || targetDist.toLowerCase().contains(h.getDistrictName().toLowerCase())))
                .toList();
        Set<String> areaNames = hierarchies.stream().map(DistrictHierarchy::getAreaOffice).collect(Collectors.toCollection(LinkedHashSet::new));

        DashboardSummaryDto sumDto = computeSummary(ds, scope);
        DashboardChartDataDto chartDto = computeCharts(ds, scope);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("scopeLevel", "DISTRICT");
        res.put("districtName", targetDist);
        res.put("segmentName", targetSeg != null ? targetSeg : "All Segments");
        res.put("scopeBanner", buildScopeBanner(scope));
        res.put("summary", sumDto);
        res.put("bankingTypes", computeBankingTypeCards(ds, getCanonicalSegments()));
        res.put("branches", branchList);
        res.put("areas", areaNames);
        res.put("branchRanking", chartDto.getBranchRanking());
        res.put("exposureVsProtection", chartDto.getExposureVsProtection());
        res.put("complianceDonut", chartDto.getComplianceDonut());
        res.put("categoryDistribution", chartDto.getCollateralCategoryDistribution());
        res.put("collateralTypeExposure", chartDto.getCollateralTypeExposure());
        res.put("expiryPipeline", chartDto.getExpiryPipeline());
        res.put("insurerExposure", chartDto.getInsurerExposure());
        res.put("policyAgeing", chartDto.getPolicyAgeing());
        res.put("rmCompliance", chartDto.getRmCompliance());
        res.put("documentationHealth", chartDto.getDocumentationHealth());
        res.put("topInsuranceGaps", chartDto.getTopInsuranceGaps());
        res.put("sharedCollaterals", computeSharedCollaterals(ds));
        res.put("requiresAttention", computeRequiresAttentionV2(ds));
        res.put("portfolioTimeline", chartDto.getPortfolioTimeline());
        if (dashboardCacheEnabled) {
            hierarchyCache.put(cacheKey, new CachedValue<>(res, DASHBOARD_CACHE_TTL_MS));
        }
        return res;
    }

    /** Level 4: Area Dashboard (§11) */
    public Map<String, Object> getHierarchyArea(String userId, String area, String district, String segment) {
        String effSeg = (segment != null && !segment.equalsIgnoreCase("ALL")) ? segment : null;
        ResolvedScope scope = resolveUserScope(userId, effSeg, district, null);
        String effDist = district != null ? district : scope.effectiveDistrict;

        List<DistrictHierarchy> matches = districtHierarchyRepository.findAll().stream()
                .filter(h -> area != null && h.getAreaOffice() != null && h.getAreaOffice().equalsIgnoreCase(area))
                .toList();

        List<String> branchNames = new ArrayList<>(matches.stream().map(DistrictHierarchy::getBranchName).filter(Objects::nonNull).toList());
        if (branchNames.isEmpty() && area != null) {
            if (branchRepository.findAll().stream().anyMatch(b -> b.getName().equalsIgnoreCase(area))) {
                branchNames.add(area);
            }
        }

        ScopedDataset areaDs = loadScopedDataset(scope, null, null, null);

        List<Map<String, Object>> branchList = new ArrayList<>();
        List<Map<String, Object>> workloadList = new ArrayList<>();
        List<MandatoryDocumentRule> areaMandatoryRules = mandatoryDocumentRuleRepository.findAll();

        BigDecimal totalAreaExp = BigDecimal.ZERO;
        BigDecimal totalAreaVal = BigDecimal.ZERO;
        BigDecimal totalAreaNet = BigDecimal.ZERO;
        BigDecimal totalAreaReq = BigDecimal.ZERO;
        BigDecimal totalAreaAct = BigDecimal.ZERO;
        long totalAreaCustCount = 0;
        long totalAreaFacCount = 0;
        long totalAreaColCount = 0;
        long totalAreaUninsured = 0;
        long totalAreaUnderinsured = 0;
        long totalAreaExpiring = 0;
        long totalAreaExceptions = 0;
        long totalAreaPendingApprovals = 0;
        long totalAreaMissingDocs = 0;

        for (String bName : branchNames) {
            List<Collateral> brColls = areaDs.collaterals.stream()
                    .filter(c -> bName.equalsIgnoreCase(c.getBranch()))
                    .toList();
            Set<String> brColIds = brColls.stream().map(Collateral::getId).collect(Collectors.toSet());

            List<LoanAccount> brFacs = areaDs.facilities.stream()
                    .filter(f -> bName.equalsIgnoreCase(f.getBranch()))
                    .toList();

            List<Customer> brCusts = areaDs.customers.stream()
                    .filter(c -> bName.equalsIgnoreCase(c.getBranch()))
                    .toList();

            List<CimsException> brExcs = areaDs.exceptions.stream()
                    .filter(e -> e.getEntityId() != null && (brColIds.contains(e.getEntityId()) || brCusts.stream().anyMatch(c -> (c.getId() != null && c.getId().equalsIgnoreCase(e.getEntityId())) || (c.getCif() != null && c.getCif().equalsIgnoreCase(e.getEntityId())))))
                    .toList();

            BigDecimal brExp = brFacs.stream().map(f -> BigDecimal.valueOf(f.getOutstandingBalance())).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal brVal = brColls.stream().map(c -> BigDecimal.valueOf(c.getValuationAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal brNet = BigDecimal.ZERO;
            BigDecimal brReq = BigDecimal.ZERO;
            BigDecimal brAct = BigDecimal.ZERO;
            long brUninsured = 0;
            long brUnderinsured = 0;
            long brExpiring = 0;
            long brMissingDocs = 0;

            for (Collateral c : brColls) {
                List<LoanAccount> linkedFacs = areaDs.linksByCollateralId.getOrDefault(c.getId(), Collections.emptyList()).stream()
                        .map(l -> areaDs.facilityById.get(l.getFacilityId() != null ? l.getFacilityId() : l.getLoanAccountId()))
                        .filter(Objects::nonNull).toList();
                List<InsurancePolicy> pols = areaDs.policiesByCollateralId.getOrDefault(c.getId(), Collections.emptyList());

                EffectiveInsuranceService.CollateralProtectionResult eval = effectiveInsuranceService.evaluateCollateral(
                        c,
                        areaDs.linksByCollateralId.getOrDefault(c.getId(), Collections.emptyList()),
                        linkedFacs,
                        pols,
                        areaDs.currentDate,
                        areaDs.linksByFacilityId
                );
                brNet = brNet.add(BigDecimal.valueOf(eval.netSecurityValue));
                brReq = brReq.add(BigDecimal.valueOf(eval.insuranceRequired));
                brAct = brAct.add(BigDecimal.valueOf(eval.effectiveInsurance));

                if ("Uninsured".equalsIgnoreCase(eval.adequacyStatus)) brUninsured++;
                else if ("Underinsured".equalsIgnoreCase(eval.adequacyStatus)) brUnderinsured++;

                EffectiveInsuranceService.PolicyCategorizationResult polCat = effectiveInsuranceService.categorizePolicies(
                        pols, areaDs.currentDate, configurationService.getPolicyExpiringStatusDays()
                );
                brExpiring += polCat.expiring30DaysPolicies.size();

                List<MandatoryDocumentRule> rules = areaMandatoryRules.stream()
                        .filter(r -> r.isMandatory() && validationService.categoryMatches(r.getCollateralCategory(), c))
                        .toList();
                List<OwnershipDocument> docs = areaDs.documentsByCollateralId.getOrDefault(c.getId(), Collections.emptyList());
                boolean hasMissing = rules.stream().anyMatch(r -> docs.stream().noneMatch(d ->
                        validationService.docTypeMatches(r.getDocumentType(), d.getType()) ||
                        validationService.docTypeMatches(r.getDocumentType(), d.getName())));
                if (hasMissing) brMissingDocs++;
            }

            BigDecimal brGap = brReq.subtract(brAct).max(BigDecimal.ZERO);
            double brComp = brReq.compareTo(BigDecimal.ZERO) > 0
                    ? brAct.divide(brReq, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).doubleValue()
                    : 100.0;

            long pendingApprovals = areaDs.tasks.stream()
                    .filter(t -> ("PENDING".equalsIgnoreCase(t.getStatus()) || "IN_PROGRESS".equalsIgnoreCase(t.getStatus())) && brColIds.contains(t.getEntityId()))
                    .count();
            long returnedTasks = areaDs.tasks.stream()
                    .filter(t -> ("RETURNED".equalsIgnoreCase(t.getStatus()) || "REJECTED".equalsIgnoreCase(t.getStatus())) && brColIds.contains(t.getEntityId()))
                    .count();

            Map<String, Object> bMap = new LinkedHashMap<>();
            bMap.put("branchName", bName);
            bMap.put("customerCount", brCusts.size());
            bMap.put("facilityCount", brFacs.size());
            bMap.put("collateralCount", brColls.size());
            bMap.put("exposure", brExp);
            bMap.put("collateralValue", brVal);
            bMap.put("netSecurityValue", brNet);
            bMap.put("insuranceRequired", brReq);
            bMap.put("activeInsurance", brAct);
            bMap.put("insuranceGap", brGap);
            bMap.put("coveragePct", Math.round(brComp * 10.0) / 10.0);
            bMap.put("uninsuredCount", brUninsured);
            bMap.put("underinsuredCount", brUnderinsured);
            bMap.put("expiringCount", brExpiring);
            bMap.put("exceptionCount", brExcs.size());
            bMap.put("documentationIssues", brMissingDocs);
            bMap.put("pendingApprovals", pendingApprovals);
            branchList.add(bMap);

            // Operational Workload per branch (§11.4)
            Map<String, Object> wMap = new LinkedHashMap<>();
            wMap.put("branchName", bName);
            wMap.put("pendingApprovals", pendingApprovals);
            wMap.put("returnedTasks", returnedTasks);
            wMap.put("openExceptions", brExcs.size());
            wMap.put("overdueRenewals", brExpiring);
            workloadList.add(wMap);

            totalAreaExp = totalAreaExp.add(brExp);
            totalAreaVal = totalAreaVal.add(brVal);
            totalAreaNet = totalAreaNet.add(brNet);
            totalAreaReq = totalAreaReq.add(brReq);
            totalAreaAct = totalAreaAct.add(brAct);
            totalAreaCustCount += brCusts.size();
            totalAreaFacCount += brFacs.size();
            totalAreaColCount += brColls.size();
            totalAreaUninsured += brUninsured;
            totalAreaUnderinsured += brUnderinsured;
            totalAreaExpiring += brExpiring;
            totalAreaExceptions += brExcs.size();
            totalAreaPendingApprovals += pendingApprovals;
            totalAreaMissingDocs += brMissingDocs;
        }

        BigDecimal totalAreaGap = totalAreaReq.subtract(totalAreaAct).max(BigDecimal.ZERO);
        double totalAreaCoverage = totalAreaReq.compareTo(BigDecimal.ZERO) > 0
                ? totalAreaAct.divide(totalAreaReq, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).doubleValue()
                : 100.0;

        // Area Summary DTO / Map (§11.1)
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("branchesCount", branchNames.size());
        summary.put("totalBranchesCount", branchNames.size());
        summary.put("totalCustomersCount", totalAreaCustCount);
        summary.put("totalFacilitiesCount", totalAreaFacCount);
        summary.put("totalCollateralsCount", totalAreaColCount);
        summary.put("activeCollateralsCount", totalAreaColCount);
        summary.put("totalOutstandingExposure", totalAreaExp);
        summary.put("totalCollateralMarketValue", totalAreaVal);
        summary.put("totalNetSecurityValue", totalAreaNet);
        summary.put("totalInsuranceRequired", totalAreaReq);
        summary.put("totalValidActiveInsurance", totalAreaAct);
        summary.put("totalInsuranceGap", totalAreaGap);
        summary.put("insuranceCoveragePct", Math.round(totalAreaCoverage * 10.0) / 10.0);
        summary.put("uninsuredCollateralsCount", totalAreaUninsured);
        summary.put("underinsuredCollateralsCount", totalAreaUnderinsured);
        summary.put("policiesExpiringWithin30Days", totalAreaExpiring);
        summary.put("openExceptionsCount", totalAreaExceptions);
        summary.put("pendingApprovalsCount", totalAreaPendingApprovals);
        summary.put("missingDocumentsCount", totalAreaMissingDocs);
        summary.put("systemDate", areaDs.currentDate != null ? areaDs.currentDate.toString() : LocalDate.now().toString());

        // Area Charts (§11.3)
        Map<String, Object> charts = new LinkedHashMap<>();
        charts.put("branchExposure", branchList.stream().map(b -> Map.of("name", b.get("branchName"), "value", b.get("exposure"))).toList());
        charts.put("branchCoverage", branchList.stream().map(b -> Map.of("name", b.get("branchName"), "value", b.get("coveragePct"))).toList());
        charts.put("branchGap", branchList.stream().map(b -> Map.of("name", b.get("branchName"), "value", b.get("insuranceGap"))).toList());

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("scopeLevel", "AREA");
        res.put("areaName", area);
        res.put("districtName", effDist);
        res.put("summary", summary);
        res.put("branches", branchList);
        res.put("charts", charts);
        res.put("operationalWorkload", workloadList);
        res.put("requiresAttention", computeRequiresAttentionV2(areaDs));
        return res;
    }

    /** Level 5: Branch / Corporate Center Dashboard (Multi-Segment) */
    public Map<String, Object> getHierarchyBranch(String userId, String branch, String segment) {
        String cacheKey = "BRANCH|" + buildCacheKey(userId, segment, "ALL", branch, null, null, null);
        CachedValue<Map<String, Object>> cached = dashboardCacheEnabled ? hierarchyCache.get(cacheKey) : null;
        if (cached != null && cached.isValid()) {
            return cached.value;
        }
        if (branch == null || branch.isBlank() || branch.equalsIgnoreCase("ALL")) {
            ResolvedScope tempScope = resolveUserScope(userId, null, null, null);
            branch = tempScope.effectiveBranch != null ? tempScope.effectiveBranch : (!tempScope.allowedBranches.isEmpty() ? tempScope.allowedBranches.get(0) : null);
            if (branch == null) {
                throw new IllegalArgumentException("Branch parameter is required.");
            }
        }
        String effBranch = branch;
        String effSeg = (segment != null && !segment.isBlank() && !segment.equalsIgnoreCase("ALL")) ? segment : null;

        ResolvedScope scope = resolveUserScope(userId, effSeg, null, effBranch);
        effBranch = scope.effectiveBranch != null ? scope.effectiveBranch : effBranch;
        effSeg = scope.effectiveSegment;

        ScopedDataset ds = loadScopedDataset(scope, null, null, null);

        Map<String, Integer> segmentDistribution = new HashMap<>();
        for (Collateral c : ds.collaterals) {
            String seg = c.getOwningSegment() != null ? c.getOwningSegment() : (scope.effectiveSegment != null ? scope.effectiveSegment : "Unassigned");
            segmentDistribution.put(seg, segmentDistribution.getOrDefault(seg, 0) + 1);
        }

        Map<String, List<LoanAccount>> facsByCust = new HashMap<>();
        for (LoanAccount f : ds.facilities) {
            if (f.getCustomerId() != null) {
                facsByCust.computeIfAbsent(f.getCustomerId().trim().toUpperCase(Locale.ROOT), k -> new ArrayList<>()).add(f);
            }
        }
        Map<String, List<Collateral>> colsByCust = new HashMap<>();
        for (Collateral col : ds.collaterals) {
            if (col.getCustomerId() != null) {
                colsByCust.computeIfAbsent(col.getCustomerId().trim().toUpperCase(Locale.ROOT), k -> new ArrayList<>()).add(col);
            }
        }
        Map<String, List<InsurancePolicy>> polsByCust = new HashMap<>();
        for (InsurancePolicy p : ds.policies) {
            if (p.getCustomerId() != null) {
                polsByCust.computeIfAbsent(p.getCustomerId().trim().toUpperCase(Locale.ROOT), k -> new ArrayList<>()).add(p);
            }
        }

        List<Map<String, Object>> customerList = new ArrayList<>();
        for (Customer c : ds.customers) {
            String idKey = c.getId() != null ? c.getId().trim().toUpperCase(Locale.ROOT) : "";
            String cifKey = c.getCif() != null ? c.getCif().trim().toUpperCase(Locale.ROOT) : "";
            List<LoanAccount> cFacs = new ArrayList<>(facsByCust.getOrDefault(idKey, Collections.emptyList()));
            if (!cifKey.isEmpty() && !cifKey.equals(idKey)) cFacs.addAll(facsByCust.getOrDefault(cifKey, Collections.emptyList()));
            List<Collateral> cCols = new ArrayList<>(colsByCust.getOrDefault(idKey, Collections.emptyList()));
            if (!cifKey.isEmpty() && !cifKey.equals(idKey)) cCols.addAll(colsByCust.getOrDefault(cifKey, Collections.emptyList()));
            List<InsurancePolicy> cPols = new ArrayList<>(polsByCust.getOrDefault(idKey, Collections.emptyList()));
            if (!cifKey.isEmpty() && !cifKey.equals(idKey)) cPols.addAll(polsByCust.getOrDefault(cifKey, Collections.emptyList()));

            BigDecimal cExp = cFacs.stream().map(f -> BigDecimal.valueOf(f.getOutstandingBalance())).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal cVal = cCols.stream().map(col -> BigDecimal.valueOf(col.getValuationAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);

            double cReqTotal = 0.0;
            double cActTotal = 0.0;
            boolean anyMandatoryCol = false;
            LocalDate today = LocalDate.now();
            for (Collateral col : cCols) {
                if (effectiveInsuranceService != null) {
                    List<LoanCollateralLink> cl = ds.linksByCollateralId.getOrDefault(col.getId().trim().toUpperCase(Locale.ROOT), Collections.emptyList());
                    EffectiveInsuranceService.CollateralProtectionResult ceval =
                            effectiveInsuranceService.evaluateCollateral(col, cl, cFacs, cPols, today, ds.linksByFacilityId);
                    if (ceval.isMandatory) {
                        anyMandatoryCol = true;
                        cReqTotal += ceval.insuranceRequired;
                        cActTotal += ceval.effectiveInsurance;
                    }
                }
            }
            String compStatus;
            if (!anyMandatoryCol || cReqTotal <= 0.0) {
                compStatus = "Adequate";
            } else if (cActTotal <= 1e-6) {
                compStatus = "Uninsured";
            } else if (cActTotal + 1e-6 < cReqTotal) {
                compStatus = "Underinsured";
            } else {
                compStatus = "Adequate";
            }

            Map<String, Object> cMap = new LinkedHashMap<>();
            cMap.put("id", c.getId());
            cMap.put("cif", c.getCif() != null ? c.getCif() : c.getId());
            cMap.put("name", c.getName());
            cMap.put("customerType", c.getCustomerType());
            cMap.put("bankingType", c.getBankingType());
            cMap.put("segment", c.getSegment() != null ? c.getSegment() : (scope.effectiveSegment != null ? scope.effectiveSegment : "Unassigned"));
            cMap.put("riskRating", c.getRiskRating());
            cMap.put("status", c.getStatus());
            cMap.put("facilityCount", cFacs.size());
            cMap.put("collateralCount", cCols.size());
            cMap.put("policyCount", cPols.size());
            cMap.put("exposure", cExp);
            cMap.put("collateralValue", cVal);
            cMap.put("complianceStatus", compStatus);
            customerList.add(cMap);
        }

        DashboardSummaryDto sumDto = computeSummary(ds, scope);
        DashboardChartDataDto chartDto = computeCharts(ds, scope);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("scopeLevel", "BRANCH");
        res.put("branchName", effBranch);
        final String targetBranchName = effBranch;
        String branchBankingMode = branchRepository.findAll().stream()
                .filter(b -> b.getName() != null && isSameBranch(b.getName(), targetBranchName))
                .map(Branch::getBankingMode)
                .findFirst()
                .orElse("HYBRID");
        res.put("branchBankingMode", branchBankingMode);
        res.put("bankingTypes", computeBankingTypeCards(ds, getCanonicalSegments()));
        res.put("districtName", resolveDistrictForBranch(effBranch));
        res.put("scopeBanner", buildScopeBanner(scope));
        res.put("summary", sumDto);
        res.put("segmentDistribution", segmentDistribution);
        res.put("customers", customerList);
        res.put("exposureVsProtection", chartDto.getExposureVsProtection());
        res.put("complianceDonut", chartDto.getComplianceDonut());
        res.put("categoryDistribution", chartDto.getCollateralCategoryDistribution());
        res.put("collateralTypeExposure", chartDto.getCollateralTypeExposure());
        res.put("expiryPipeline", chartDto.getExpiryPipeline());
        res.put("insurerExposure", chartDto.getInsurerExposure());
        res.put("policyAgeing", chartDto.getPolicyAgeing());
        res.put("rmCompliance", chartDto.getRmCompliance());
        res.put("documentationHealth", chartDto.getDocumentationHealth());
        res.put("topInsuranceGaps", chartDto.getTopInsuranceGaps());
        res.put("sharedCollaterals", computeSharedCollaterals(ds));
        res.put("requiresAttention", computeRequiresAttentionV2(ds));
        res.put("portfolioTimeline", chartDto.getPortfolioTimeline());
        if (dashboardCacheEnabled) {
            hierarchyCache.put(cacheKey, new CachedValue<>(res, DASHBOARD_CACHE_TTL_MS));
        }
        return res;
    }

    /** Level 6: Customer View (Customer 360 - §13) */
    public Map<String, Object> getHierarchyCustomer(String userId, String cif) {
        ResolvedScope scope = resolveUserScope(userId, null, null, null);
        Customer c = customerRepository.findFirstByCifIgnoreCase(cif)
                .or(() -> customerRepository.findById(cif))
                .orElseThrow(() -> new IllegalArgumentException("Customer not found: " + cif));

        checkLeafEntityAccess(scope, c.getBranch(), c.getSegment());

        List<LoanAccount> facilities = new ArrayList<>(loanAccountRepository.findByCustomerId(c.getId()));
        if (c.getCif() != null && !c.getCif().equalsIgnoreCase(c.getId())) {
            for (LoanAccount fac : loanAccountRepository.findByCustomerId(c.getCif())) {
                if (facilities.stream().noneMatch(f -> f.getId().equals(fac.getId()))) {
                    facilities.add(fac);
                }
            }
        }

        List<Collateral> collaterals = new ArrayList<>(collateralRepository.findByCustomerId(c.getId()));
        if (c.getCif() != null && !c.getCif().equalsIgnoreCase(c.getId())) {
            for (Collateral col : collateralRepository.findByCustomerId(c.getCif())) {
                if (collaterals.stream().noneMatch(cl -> cl.getId().equals(col.getId()))) {
                    collaterals.add(col);
                }
            }
        }

        Set<String> colIds = collaterals.stream().map(Collateral::getId).collect(Collectors.toSet());
        List<InsurancePolicy> policies = new ArrayList<>(insurancePolicyRepository.findByCustomerId(c.getId()));
        if (c.getCif() != null && !c.getCif().equalsIgnoreCase(c.getId())) {
            for (InsurancePolicy pol : insurancePolicyRepository.findByCustomerId(c.getCif())) {
                if (policies.stream().noneMatch(p -> p.getId().equals(pol.getId()))) {
                    policies.add(pol);
                }
            }
        }

        List<OwnershipDocument> documents = new ArrayList<>(ownershipDocumentRepository.findByCustomerId(c.getId()));
        List<CimsException> exceptions = cimsExceptionRepository.findAll().stream()
                .filter(e -> e.getEntityId() != null && (c.getId().equalsIgnoreCase(e.getEntityId()) || (c.getCif() != null && c.getCif().equalsIgnoreCase(e.getEntityId())) || colIds.contains(e.getEntityId())))
                .toList();

        LocalDate today = getCurrentSystemDate();

        // 13.2 Customer KPI Summary & 13.3 Customer Insurance Position
        BigDecimal totalExposure = facilities.stream().map(f -> BigDecimal.valueOf(f.getOutstandingBalance())).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal approvedLimits = facilities.stream().map(f -> BigDecimal.valueOf(f.getApprovedLimit())).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal collateralMarketValue = collaterals.stream().map(cl -> BigDecimal.valueOf(cl.getValuationAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal totalNetSecurity = BigDecimal.ZERO;
        BigDecimal totalInsuranceRequired = BigDecimal.ZERO;
        BigDecimal totalActiveInsurance = BigDecimal.ZERO;

        List<Map<String, Object>> collateralDetails = new ArrayList<>();
        long expiringPoliciesCount = 0;
        long missingMandatoryDocsCount = 0;
        long satisfiedMandatoryCount = 0;
        long totalMandatoryRulesCount = 0;
        long expiredDocsCount = 0;
        long expiringDocsCount = 0;

        for (Collateral col : collaterals) {
            List<LoanCollateralLink> links = new ArrayList<>(loanCollateralLinkRepository.findByCollateralId(col.getId()));
            if (col.getCode() != null && !col.getCode().equalsIgnoreCase(col.getId())) {
                links.addAll(loanCollateralLinkRepository.findByCollateralId(col.getCode()));
            }

            List<LoanAccount> linkedFacs = new ArrayList<>();
            double allocatedSec = 0.0;
            for (LoanCollateralLink l : links) {
                String fId = l.getFacilityId() != null ? l.getFacilityId() : l.getLoanAccountId();
                if (fId != null) {
                    loanAccountRepository.findById(fId).or(() -> loanAccountRepository.findByLoanReference(fId)).ifPresent(linkedFacs::add);
                }
                allocatedSec += (l.getAllocatedAmount() > 0 ? l.getAllocatedAmount() : col.getValuationAmount() * (1 - col.getHaircut() / 100.0));
            }
            List<InsurancePolicy> colPols = new ArrayList<>(insurancePolicyRepository.findByCollateralId(col.getId()));
            if (col.getCode() != null && !col.getCode().equalsIgnoreCase(col.getId())) {
                for (InsurancePolicy p : insurancePolicyRepository.findByCollateralId(col.getCode())) {
                    if (colPols.stream().noneMatch(existing -> existing.getId().equals(p.getId()))) {
                        colPols.add(p);
                    }
                }
            }

            EffectiveInsuranceService.CollateralProtectionResult eval = effectiveInsuranceService.evaluateCollateral(
                    col, links, linkedFacs, colPols, today, null
            );
            totalNetSecurity = totalNetSecurity.add(BigDecimal.valueOf(eval.netSecurityValue));
            totalInsuranceRequired = totalInsuranceRequired.add(BigDecimal.valueOf(eval.insuranceRequired));
            totalActiveInsurance = totalActiveInsurance.add(BigDecimal.valueOf(eval.effectiveInsurance));

            // Document Health check for collateral
            List<MandatoryDocumentRule> rules = mandatoryDocumentRuleRepository.findAll().stream()
                    .filter(r -> r.isMandatory() && validationService.categoryMatches(r.getCollateralCategory(), col))
                    .toList();
            List<OwnershipDocument> colDocs = new ArrayList<>(ownershipDocumentRepository.findByCollateralId(col.getId()));
            if (col.getCode() != null && !col.getCode().equalsIgnoreCase(col.getId())) {
                for (OwnershipDocument d : ownershipDocumentRepository.findByCollateralId(col.getCode())) {
                    if (colDocs.stream().noneMatch(existing -> existing.getId().equals(d.getId()))) {
                        colDocs.add(d);
                    }
                }
            }
            totalMandatoryRulesCount += rules.size();
            long docWarnDays = configurationService.getDocumentExpiryWarningDays();
            for (MandatoryDocumentRule r : rules) {
                Optional<OwnershipDocument> docOpt = colDocs.stream().filter(d ->
                        validationService.docTypeMatches(r.getDocumentType(), d.getType()) ||
                        validationService.docTypeMatches(r.getDocumentType(), d.getName())).findFirst();
                if (docOpt.isPresent()) {
                    satisfiedMandatoryCount++;
                    LocalDate exp = parseDate(docOpt.get().getExpiryDate());
                    if (exp != null && exp.isBefore(today)) expiredDocsCount++;
                    else if (exp != null && ChronoUnit.DAYS.between(today, exp) <= docWarnDays) expiringDocsCount++;
                } else {
                    missingMandatoryDocsCount++;
                }
            }

            Map<String, Object> colMap = new LinkedHashMap<>();
            colMap.put("id", col.getId());
            colMap.put("code", col.getCode());
            colMap.put("description", col.getDescription());
            colMap.put("category", col.getCategory());
            colMap.put("type", col.getType());
            colMap.put("marketValue", col.getValuationAmount());
            colMap.put("haircut", col.getHaircut());
            colMap.put("netSecurityValue", eval.netSecurityValue);
            colMap.put("linkedFacilitiesCount", links.size());
            colMap.put("allocatedSecurity", allocatedSec);
            colMap.put("insuranceRequired", eval.insuranceRequired);
            colMap.put("activeInsurance", eval.effectiveInsurance);
            colMap.put("insuranceGap", eval.insuranceGap);
            colMap.put("coveragePct", eval.coveragePercentage);
            colMap.put("adequacyStatus", eval.adequacyStatus);
            collateralDetails.add(colMap);
        }

        BigDecimal insuranceGap = totalInsuranceRequired.subtract(totalActiveInsurance).max(BigDecimal.ZERO);
        double coveragePct = totalInsuranceRequired.compareTo(BigDecimal.ZERO) > 0
                ? totalActiveInsurance.divide(totalInsuranceRequired, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).doubleValue()
                : 100.0;

        String insuranceStatus;
        if (totalInsuranceRequired.compareTo(BigDecimal.ZERO) <= 0) {
            insuranceStatus = "Adequate";
        } else if (totalActiveInsurance.compareTo(BigDecimal.ZERO) <= 0) {
            insuranceStatus = "Uninsured";
        } else if (totalActiveInsurance.add(new BigDecimal("0.01")).compareTo(totalInsuranceRequired) < 0) {
            insuranceStatus = "Underinsured";
        } else {
            insuranceStatus = "Adequate";
        }

        // 13.4 Facility Portfolio
        List<Map<String, Object>> facilityDetails = new ArrayList<>();
        for (LoanAccount fac : facilities) {
            List<LoanCollateralLink> fLinks = loanCollateralLinkRepository.findByFacilityId(fac.getId());
            if (fLinks.isEmpty() && fac.getLoanReference() != null) {
                fLinks = loanCollateralLinkRepository.findByFacilityId(fac.getLoanReference());
            }
            double secValue = 0.0;
            double facReq = fac.getOutstandingBalance();
            double facActive = 0.0;
            for (LoanCollateralLink l : fLinks) {
                Optional<Collateral> clOpt = collateralRepository.findById(l.getCollateralId());
                if (clOpt.isPresent()) {
                    Collateral cl = clOpt.get();
                    double net = cl.getValuationAmount() * (1 - cl.getHaircut() / 100.0);
                    secValue += (l.getAllocatedAmount() > 0 ? l.getAllocatedAmount() : net);
                    List<InsurancePolicy> cpols = insurancePolicyRepository.findByCollateralId(cl.getId());
                    List<LoanCollateralLink> clLinks = loanCollateralLinkRepository.findByCollateralId(cl.getId());
                    EffectiveInsuranceService.CollateralProtectionResult ceval = effectiveInsuranceService.evaluateCollateral(
                            cl, clLinks, List.of(fac), cpols, today, null
                    );
                    facActive += ceval.effectiveInsurance;
                }
            }
            Map<String, Object> fMap = new LinkedHashMap<>();
            fMap.put("id", fac.getId());
            fMap.put("facilityReference", fac.getLoanReference() != null ? fac.getLoanReference() : fac.getId());
            fMap.put("facilityType", fac.getFacilityType());
            fMap.put("approvedLimit", fac.getApprovedLimit());
            fMap.put("outstandingBalance", fac.getOutstandingBalance());
            fMap.put("status", fac.getStatus() != null ? fac.getStatus() : "Active");
            fMap.put("linkedCollateralsCount", fLinks.size());
            fMap.put("securityValue", secValue);
            fMap.put("insuranceRequirement", facReq);
            fMap.put("insuranceCoverage", facActive);
            fMap.put("insuranceGap", Math.max(0, facReq - facActive));
            facilityDetails.add(fMap);
        }

        // 13.6 Customer Policies
        List<Map<String, Object>> policyDetails = new ArrayList<>();
        for (InsurancePolicy p : policies) {
            LocalDate exp = parseDate(p.getExpiryDate());
            if (exp != null && !exp.isBefore(today) && ChronoUnit.DAYS.between(today, exp) <= configurationService.getPolicyExpiringStatusDays()) {
                expiringPoliciesCount++;
            }
            Map<String, Object> pMap = new LinkedHashMap<>();
            pMap.put("id", p.getId());
            pMap.put("policyNumber", p.getPolicyNumber());
            pMap.put("insurerName", p.getInsurerName());
            pMap.put("coverageType", p.getCoverageType());
            pMap.put("sumInsured", p.getInsuredAmount());
            pMap.put("effectiveDate", p.getEffectiveDate());
            pMap.put("expiryDate", p.getExpiryDate());
            pMap.put("status", p.getStatus());
            pMap.put("lifecycleStatus", p.getStatus());
            pMap.put("effectiveContribution", "Active".equalsIgnoreCase(p.getStatus()) ? p.getInsuredAmount() : 0.0);
            policyDetails.add(pMap);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalExposure", totalExposure);
        summary.put("approvedLimits", approvedLimits);
        summary.put("collateralMarketValue", collateralMarketValue);
        summary.put("netSecurityValue", totalNetSecurity);
        summary.put("insuranceRequired", totalInsuranceRequired);
        summary.put("activeValidInsurance", totalActiveInsurance);
        summary.put("insuranceGap", insuranceGap);
        summary.put("coveragePct", Math.round(coveragePct * 10.0) / 10.0);
        summary.put("insuranceStatus", insuranceStatus);
        summary.put("facilitiesCount", facilities.size());
        summary.put("collateralsCount", collaterals.size());
        summary.put("policiesCount", policies.size());
        summary.put("openExceptionsCount", exceptions.size());
        summary.put("expiringPoliciesCount", expiringPoliciesCount);
        summary.put("missingMandatoryDocsCount", missingMandatoryDocsCount);

        Map<String, Object> docHealth = new LinkedHashMap<>();
        docHealth.put("mandatoryRequirements", totalMandatoryRulesCount);
        docHealth.put("satisfied", satisfiedMandatoryCount);
        docHealth.put("missing", missingMandatoryDocsCount);
        docHealth.put("expired", expiredDocsCount);
        docHealth.put("expiring", expiringDocsCount);
        docHealth.put("supportingDocuments", documents.size());

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("scopeLevel", "CUSTOMER");
        res.put("customer", c);
        res.put("summary", summary);
        res.put("facilityDetails", facilityDetails);
        res.put("collateralDetails", collateralDetails);
        res.put("policyDetails", policyDetails);
        res.put("facilities", facilities);
        res.put("collaterals", collaterals);
        res.put("policies", policies);
        res.put("documents", documents);
        res.put("documentationHealth", docHealth);
        res.put("exceptions", exceptions);
        return res;
    }

    /** Level 7: Facility View (§14) */
    public Map<String, Object> getHierarchyFacility(String userId, String facilityId) {
        ResolvedScope scope = resolveUserScope(userId, null, null, null);
        LoanAccount facility = loanAccountRepository.findById(facilityId)
                .or(() -> loanAccountRepository.findByLoanReference(facilityId))
                .orElseThrow(() -> new IllegalArgumentException("Credit facility not found: " + facilityId));

        checkLeafEntityAccess(scope, facility.getBranch(), facility.getSegment());

        Set<String> facKeysUpper = new LinkedHashSet<>();
        if (facility.getId() != null) facKeysUpper.add(facility.getId().trim().toUpperCase(Locale.ROOT));
        if (facility.getLoanReference() != null) facKeysUpper.add(facility.getLoanReference().trim().toUpperCase(Locale.ROOT));
        if (facility.getLineCode() != null) facKeysUpper.add(facility.getLineCode().trim().toUpperCase(Locale.ROOT));
        if (facility.getAccountNumber() != null) facKeysUpper.add(facility.getAccountNumber().trim().toUpperCase(Locale.ROOT));
        List<LoanCollateralLink> links = facKeysUpper.isEmpty()
                ? List.of()
                : loanCollateralLinkRepository.findActiveByFacilityKeysUpper(facKeysUpper);

        LocalDate today = getCurrentSystemDate();
        List<Map<String, Object>> securityMatrix = new ArrayList<>();
        List<Map<String, Object>> collateralAllocations = new ArrayList<>();

        double totalMarketValue = 0.0;
        double totalNetSecurity = 0.0;
        double totalAllocatedSecurity = 0.0;
        double totalEffectiveInsurance = 0.0;
        int activePolicyCount = 0;
        String nearestExpiry = null;

        for (LoanCollateralLink link : links) {
            Optional<Collateral> colOpt = collateralRepository.findById(link.getCollateralId())
                    .or(() -> collateralRepository.findByCode(link.getCollateralId()));
            if (colOpt.isPresent()) {
                Collateral col = colOpt.get();
                double net = col.getValuationAmount() * (1 - col.getHaircut() / 100.0);
                double alloc = link.getAllocatedAmount() > 0 ? link.getAllocatedAmount() : net;

                List<LoanCollateralLink> allLinksForCol = new ArrayList<>(loanCollateralLinkRepository.findByCollateralId(col.getId()));
                if (col.getCode() != null && !col.getCode().equalsIgnoreCase(col.getId())) {
                    allLinksForCol.addAll(loanCollateralLinkRepository.findByCollateralId(col.getCode()));
                }
                boolean isShared = allLinksForCol.size() > 1;

                List<InsurancePolicy> colPols = new ArrayList<>(insurancePolicyRepository.findByCollateralId(col.getId()));
                if (col.getCode() != null && !col.getCode().equalsIgnoreCase(col.getId())) {
                    for (InsurancePolicy p : insurancePolicyRepository.findByCollateralId(col.getCode())) {
                        if (colPols.stream().noneMatch(existing -> existing.getId().equals(p.getId()))) {
                            colPols.add(p);
                        }
                    }
                }
                EffectiveInsuranceService.CollateralProtectionResult eval = effectiveInsuranceService.evaluateCollateral(
                        col, allLinksForCol, List.of(facility), colPols, today, null
                );

                totalMarketValue += col.getValuationAmount();
                totalNetSecurity += net;
                totalAllocatedSecurity += alloc;
                totalEffectiveInsurance += eval.effectiveInsurance;

                for (InsurancePolicy p : colPols) {
                    if ("Active".equalsIgnoreCase(p.getStatus())) {
                        activePolicyCount++;
                        if (nearestExpiry == null || (p.getExpiryDate() != null && p.getExpiryDate().compareTo(nearestExpiry) < 0)) {
                            nearestExpiry = p.getExpiryDate();
                        }
                    }
                }

                Map<String, Object> m = new LinkedHashMap<>();
                m.put("linkId", link.getId());
                m.put("collateralId", col.getId());
                m.put("collateralCode", col.getCode());
                m.put("description", col.getDescription());
                m.put("category", col.getCategory());
                m.put("marketValue", col.getValuationAmount());
                m.put("haircut", col.getHaircut());
                m.put("netSecurityValue", net);
                m.put("allocatedAmount", alloc);
                m.put("linkageType", link.getLinkageType());
                m.put("isShared", isShared);
                m.put("insuranceRequired", eval.insuranceRequired);
                m.put("activeInsurance", eval.effectiveInsurance);
                m.put("insuranceGap", eval.insuranceGap);
                m.put("coveragePct", eval.coveragePercentage);
                m.put("status", eval.adequacyStatus);
                securityMatrix.add(m);

                if (isShared) {
                    double totalAllocAcrossFacs = allLinksForCol.stream().mapToDouble(l -> l.getAllocatedAmount() > 0 ? l.getAllocatedAmount() : net).sum();
                    Map<String, Object> allocMap = new LinkedHashMap<>();
                    allocMap.put("collateralId", col.getId());
                    allocMap.put("collateralCode", col.getCode());
                    allocMap.put("physicalMarketValue", col.getValuationAmount());
                    allocMap.put("facilityAllocation", alloc);
                    allocMap.put("otherLinkedFacilitiesCount", allLinksForCol.size() - 1);
                    allocMap.put("totalAllocatedAmount", totalAllocAcrossFacs);
                    collateralAllocations.add(allocMap);
                }
            }
        }

        Customer customer = facility.getCustomerId() != null
                ? customerRepository.findById(facility.getCustomerId()).or(() -> customerRepository.findByCif(facility.getCustomerId())).orElse(null)
                : null;

        double outstanding = facility.getOutstandingBalance();
        double insRequirement = Math.max(outstanding, totalMarketValue);
        double insGap = Math.max(0, insRequirement - totalEffectiveInsurance);
        double secCoverage = outstanding > 0 ? (totalNetSecurity / outstanding) * 100.0 : 100.0;
        double insCoverage = insRequirement > 0 ? (totalEffectiveInsurance / insRequirement) * 100.0 : 100.0;

        Map<String, Object> financialKpis = new LinkedHashMap<>();
        financialKpis.put("approvedLimit", facility.getApprovedLimit());
        financialKpis.put("outstandingBalance", outstanding);
        financialKpis.put("linkedSecurity", totalMarketValue);
        financialKpis.put("allocatedSecurity", totalAllocatedSecurity);
        financialKpis.put("netSecurity", totalNetSecurity);
        financialKpis.put("insuranceRequirement", insRequirement);
        financialKpis.put("effectiveInsurance", totalEffectiveInsurance);
        financialKpis.put("insuranceGap", insGap);
        financialKpis.put("securityCoverageRatio", Math.round(secCoverage * 10.0) / 10.0);
        financialKpis.put("insuranceCoverageRatio", Math.round(insCoverage * 10.0) / 10.0);

        Map<String, Object> insuranceAnalysis = new LinkedHashMap<>();
        insuranceAnalysis.put("insuranceRequired", insRequirement);
        insuranceAnalysis.put("activeValidInsurance", totalEffectiveInsurance);
        insuranceAnalysis.put("insuranceGap", insGap);
        insuranceAnalysis.put("coveragePct", Math.round(insCoverage * 10.0) / 10.0);
        insuranceAnalysis.put("activePoliciesCount", activePolicyCount);
        insuranceAnalysis.put("nearestExpiry", nearestExpiry);

        Set<String> colIds = securityMatrix.stream().map(m -> (String) m.get("collateralId")).collect(Collectors.toSet());
        List<CimsException> exceptions = cimsExceptionRepository.findAll().stream()
                .filter(e -> e.getEntityId() != null && (facility.getId().equalsIgnoreCase(e.getEntityId()) || (facility.getLoanReference() != null && facility.getLoanReference().equalsIgnoreCase(e.getEntityId())) || colIds.contains(e.getEntityId())))
                .toList();

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("scopeLevel", "FACILITY");
        res.put("facility", facility);
        res.put("customer", customer);
        res.put("financialKpis", financialKpis);
        res.put("securityMatrix", securityMatrix);
        res.put("linkedCollaterals", securityMatrix);
        res.put("collateralAllocations", collateralAllocations);
        res.put("insuranceAnalysis", insuranceAnalysis);
        res.put("totalSecurityValue", totalAllocatedSecurity);
        res.put("coverageRatio", Math.round(secCoverage * 10.0) / 10.0);
        res.put("exceptions", exceptions);
        return res;
    }

    /** Level 8: Collateral View (§15) */
    public Map<String, Object> getHierarchyCollateral(String userId, String collateralId) {
        ResolvedScope scope = resolveUserScope(userId, null, null, null);
        Collateral collateral = collateralRepository.findById(collateralId)
                .or(() -> collateralRepository.findByCode(collateralId))
                .orElseThrow(() -> new IllegalArgumentException("Collateral record not found: " + collateralId));

        checkLeafEntityAccess(scope, collateral.getBranch(), collateral.getOwningSegment());

        List<LoanCollateralLink> links = new ArrayList<>(loanCollateralLinkRepository.findByCollateralId(collateral.getId()));
        if (collateral.getCode() != null && !collateral.getCode().equalsIgnoreCase(collateral.getId())) {
            links.addAll(loanCollateralLinkRepository.findByCollateralId(collateral.getCode()));
        }

        List<LoanAccount> linkedFacilities = new ArrayList<>();
        double totalExp = 0.0;
        double totalAllocated = 0.0;
        for (LoanCollateralLink link : links) {
            String fId = link.getFacilityId() != null ? link.getFacilityId() : link.getLoanAccountId();
            if (fId != null) {
                loanAccountRepository.findById(fId).or(() -> loanAccountRepository.findByLoanReference(fId)).ifPresent(fac -> {
                    linkedFacilities.add(fac);
                });
            }
            double net = collateral.getValuationAmount() * (1 - collateral.getHaircut() / 100.0);
            totalAllocated += (link.getAllocatedAmount() > 0 ? link.getAllocatedAmount() : net);
        }
        for (LoanAccount fac : linkedFacilities) {
            totalExp += fac.getOutstandingBalance();
        }

        List<InsurancePolicy> policies = new ArrayList<>(insurancePolicyRepository.findByCollateralId(collateral.getId()));
        if (collateral.getCode() != null && !collateral.getCode().equalsIgnoreCase(collateral.getId())) {
            for (InsurancePolicy p : insurancePolicyRepository.findByCollateralId(collateral.getCode())) {
                if (policies.stream().noneMatch(existing -> existing.getId().equals(p.getId()))) {
                    policies.add(p);
                }
            }
        }

        List<OwnershipDocument> documents = new ArrayList<>(ownershipDocumentRepository.findByCollateralId(collateral.getId()));
        if (collateral.getCode() != null && !collateral.getCode().equalsIgnoreCase(collateral.getId())) {
            for (OwnershipDocument d : ownershipDocumentRepository.findByCollateralId(collateral.getCode())) {
                if (documents.stream().noneMatch(existing -> existing.getId().equals(d.getId()))) {
                    documents.add(d);
                }
            }
        }

        List<CimsException> exceptions = cimsExceptionRepository.findAll().stream()
                .filter(e -> collateral.getId().equalsIgnoreCase(e.getEntityId()) || (collateral.getCode() != null && collateral.getCode().equalsIgnoreCase(e.getEntityId())))
                .toList();
        List<MandatoryDocumentRule> mandatoryRules = mandatoryDocumentRuleRepository.findAll().stream()
                .filter(r -> r.isMandatory() && validationService.categoryMatches(r.getCollateralCategory(), collateral))
                .toList();

        LocalDate today = getCurrentSystemDate();
        EffectiveInsuranceService.CollateralProtectionResult eval = effectiveInsuranceService.evaluateCollateral(
                collateral, links, linkedFacilities, policies, today, null
        );

        // 15.2 Valuation Panel
        double netValue = collateral.getValuationAmount() * (1 - collateral.getHaircut() / 100.0);
        boolean valDocPresent = documents.stream().anyMatch(d -> d.getDocumentType() != null && d.getDocumentType().toLowerCase().contains("valuation"));
        Map<String, Object> valuationPanel = new LinkedHashMap<>();
        valuationPanel.put("marketValue", collateral.getValuationAmount());
        valuationPanel.put("haircut", collateral.getHaircut());
        valuationPanel.put("netSecurityValue", netValue);
        valuationPanel.put("valuationDate", collateral.getReviewDate() != null ? collateral.getReviewDate() : collateral.getStartDate());
        valuationPanel.put("valuationDocumentStatus", valDocPresent ? "Current" : "Missing");

        // 15.3 Insurance Protection Panel
        int activePolCount = 0;
        int expiredPolCount = 0;
        String nearestExp = null;
        for (InsurancePolicy p : policies) {
            if ("Active".equalsIgnoreCase(p.getStatus())) {
                activePolCount++;
                if (nearestExp == null || (p.getExpiryDate() != null && p.getExpiryDate().compareTo(nearestExp) < 0)) {
                    nearestExp = p.getExpiryDate();
                }
            } else if ("Expired".equalsIgnoreCase(p.getStatus())) {
                expiredPolCount++;
            }
        }
        Map<String, Object> insuranceProtection = new LinkedHashMap<>();
        insuranceProtection.put("insuranceRequired", eval.insuranceRequired);
        insuranceProtection.put("activeValidInsurance", eval.effectiveInsurance);
        insuranceProtection.put("insuranceGap", eval.insuranceGap);
        insuranceProtection.put("coveragePct", eval.coveragePercentage);
        insuranceProtection.put("adequacyStatus", eval.adequacyStatus);
        insuranceProtection.put("activePolicyCount", activePolCount);
        insuranceProtection.put("nearestExpiry", nearestExp);
        insuranceProtection.put("hasExpiredPolicy", expiredPolCount > 0);

        // 15.4 Linked Facility Matrix & 15.5 Shared Collateral Indicator
        boolean isShared = linkedFacilities.size() > 1;
        Set<String> distinctCusts = linkedFacilities.stream().map(LoanAccount::getCustomerId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<String> distinctSegs = linkedFacilities.stream().map(LoanAccount::getSegment).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<String, Object> sharedDetails = new LinkedHashMap<>();
        sharedDetails.put("isShared", isShared);
        sharedDetails.put("facilitiesCount", linkedFacilities.size());
        sharedDetails.put("customersCount", distinctCusts.size());
        sharedDetails.put("segmentsCount", distinctSegs.size());
        sharedDetails.put("totalMarketValue", collateral.getValuationAmount());
        sharedDetails.put("allocatedSecurity", totalAllocated);
        sharedDetails.put("allocatedExposure", totalExp);

        List<Map<String, Object>> linkedFacilitiesMatrix = new ArrayList<>();
        for (LoanCollateralLink link : links) {
            String fId = link.getFacilityId() != null ? link.getFacilityId() : link.getLoanAccountId();
            LoanAccount fac = linkedFacilities.stream().filter(f -> f.getId().equalsIgnoreCase(fId) || (f.getLoanReference() != null && f.getLoanReference().equalsIgnoreCase(fId))).findFirst().orElse(null);
            if (fac != null) {
                Map<String, Object> fm = new LinkedHashMap<>();
                fm.put("facilityId", fac.getId());
                fm.put("facilityRef", fac.getLoanReference() != null ? fac.getLoanReference() : fac.getId());
                fm.put("customerId", fac.getCustomerId());
                fm.put("segment", fac.getSegment());
                fm.put("outstandingBalance", fac.getOutstandingBalance());
                fm.put("allocatedSecurity", link.getAllocatedAmount() > 0 ? link.getAllocatedAmount() : netValue);
                fm.put("linkageType", link.getLinkageType());
                double sharePct = collateral.getValuationAmount() > 0 ? ((link.getAllocatedAmount() > 0 ? link.getAllocatedAmount() : netValue) / collateral.getValuationAmount()) * 100 : 100.0;
                fm.put("shareOfCollateralPct", Math.round(sharePct * 10.0) / 10.0);
                linkedFacilitiesMatrix.add(fm);
            }
        }

        // 15.8 Mandatory Document Health vs Supporting Documents
        List<Map<String, Object>> mandatoryHealth = new ArrayList<>();
        Set<String> matchedDocIds = new HashSet<>();
        long docWarnDays = configurationService.getDocumentExpiryWarningDays();
        for (MandatoryDocumentRule r : mandatoryRules) {
            Optional<OwnershipDocument> docOpt = documents.stream().filter(d ->
                    validationService.docTypeMatches(r.getDocumentType(), d.getType()) ||
                    validationService.docTypeMatches(r.getDocumentType(), d.getName())).findFirst();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("documentType", r.getDocumentType());
            item.put("description", r.getDocumentType());
            item.put("mandatory", true);
            if (docOpt.isPresent()) {
                OwnershipDocument doc = docOpt.get();
                matchedDocIds.add(doc.getId());
                item.put("present", true);
                item.put("documentId", doc.getId());
                item.put("fileName", doc.getFileName());
                LocalDate exp = parseDate(doc.getExpiryDate());
                boolean isExp = "Expired".equalsIgnoreCase(doc.getStatus()) || (exp != null && exp.isBefore(today));
                boolean isExpSoon = !isExp && exp != null && ChronoUnit.DAYS.between(today, exp) <= docWarnDays;
                item.put("status", isExp ? "Expired" : (isExpSoon ? "Expiring Soon" : "Current"));
            } else {
                item.put("present", false);
                item.put("documentId", null);
                item.put("fileName", null);
                item.put("status", "Missing");
            }
            mandatoryHealth.add(item);
        }

        List<OwnershipDocument> supportingDocs = documents.stream().filter(d -> !matchedDocIds.contains(d.getId())).toList();

        // 15.10 Optional GPS
        Map<String, Object> gpsCoordinates = new LinkedHashMap<>();
        String gpsStr = collateral.getGpsCoordinates();
        String lat = null;
        String lon = null;
        if (gpsStr != null && gpsStr.contains(",")) {
            String[] parts = gpsStr.split(",");
            if (parts.length >= 2) {
                lat = parts[0].trim();
                lon = parts[1].trim();
            }
        }
        gpsCoordinates.put("latitude", lat);
        gpsCoordinates.put("longitude", lon);
        gpsCoordinates.put("rawCoordinates", gpsStr);
        gpsCoordinates.put("isCaptured", gpsStr != null && !gpsStr.isBlank());

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("scopeLevel", "COLLATERAL");
        res.put("collateral", collateral);
        res.put("evaluation", eval);
        res.put("valuationPanel", valuationPanel);
        res.put("insuranceProtection", insuranceProtection);
        res.put("sharedCollateral", sharedDetails);
        res.put("linkedFacilities", linkedFacilities);
        res.put("linkedFacilitiesMatrix", linkedFacilitiesMatrix);
        res.put("totalExposure", totalExp);
        res.put("policies", policies);
        res.put("documents", documents);
        res.put("mandatoryChecklist", mandatoryRules);
        res.put("mandatoryDocumentHealth", mandatoryHealth);
        res.put("supportingDocuments", supportingDocs);
        res.put("exceptions", exceptions);
        res.put("gpsCoordinates", gpsCoordinates);
        return res;
    }

    /** Level 9: Policy Lifecycle View (§16) */
    public Map<String, Object> getHierarchyPolicy(String userId, String policyId) {
        ResolvedScope scope = resolveUserScope(userId, null, null, null);
        InsurancePolicy policy = insurancePolicyRepository.findById(policyId)
                .or(() -> insurancePolicyRepository.findByPolicyNumber(policyId))
                .orElseThrow(() -> new IllegalArgumentException("Insurance policy not found: " + policyId));

        Collateral linkedCollateral = policy.getCollateralId() != null
                ? collateralRepository.findById(policy.getCollateralId()).orElse(null)
                : null;
        Customer customer = policy.getCustomerId() != null
                ? customerRepository.findById(policy.getCustomerId()).or(() -> customerRepository.findByCif(policy.getCustomerId())).orElse(null)
                : null;

        String pBranch = linkedCollateral != null && linkedCollateral.getBranch() != null ? linkedCollateral.getBranch() : (customer != null ? customer.getBranch() : null);
        String pSegment = linkedCollateral != null && linkedCollateral.getOwningSegment() != null ? linkedCollateral.getOwningSegment() : (customer != null ? customer.getSegment() : null);
        checkLeafEntityAccess(scope, pBranch, pSegment);

        List<PolicyEndorsement> endorsements = policyEndorsementRepository.findByPolicyIdOrderByModNoDesc(policy.getId());
        List<OwnershipDocument> documents = policy.getCollateralId() != null
                ? ownershipDocumentRepository.findByCollateralId(policy.getCollateralId())
                : Collections.emptyList();
        List<AuditLog> history = auditLogRepository.findByEntityId(policy.getId());

        LocalDate today = getCurrentSystemDate();
        EffectiveInsuranceService.CollateralProtectionResult eval = null;
        if (linkedCollateral != null) {
            List<LoanCollateralLink> links = loanCollateralLinkRepository.findByCollateralId(linkedCollateral.getId());
            List<LoanAccount> facs = links.stream().map(l -> {
                String fId = l.getFacilityId() != null ? l.getFacilityId() : l.getLoanAccountId();
                return loanAccountRepository.findById(fId).or(() -> loanAccountRepository.findByLoanReference(fId)).orElse(null);
            }).filter(Objects::nonNull).toList();
            List<InsurancePolicy> pols = insurancePolicyRepository.findByCollateralId(linkedCollateral.getId());
            eval = effectiveInsuranceService.evaluateCollateral(linkedCollateral, links, facs, pols, today, null);
        }

        // 16.2 Financial Summary
        boolean isSuperseded = "REPLACED".equalsIgnoreCase(policy.getStatus()) || "SUPERSEDED".equalsIgnoreCase(policy.getStatus()) || "CANCELLED".equalsIgnoreCase(policy.getStatus()) || "CLOSED".equalsIgnoreCase(policy.getStatus());
        double effContrib = (!isSuperseded && "Active".equalsIgnoreCase(policy.getStatus())) ? policy.getInsuredAmount() : 0.0;
        Map<String, Object> financialSummary = new LinkedHashMap<>();
        financialSummary.put("sumInsured", policy.getInsuredAmount());
        financialSummary.put("premium", policy.getPremium());
        financialSummary.put("coverageContribution", effContrib);
        financialSummary.put("collateralInsuranceRequirement", eval != null ? eval.insuranceRequired : 0.0);
        financialSummary.put("effectiveInsurance", eval != null ? eval.effectiveInsurance : 0.0);
        financialSummary.put("remainingGap", eval != null ? eval.insuranceGap : 0.0);
        financialSummary.put("coveragePct", eval != null ? eval.coveragePercentage : 0.0);
        financialSummary.put("isSuperseded", isSuperseded);

        // 16.6 Policy Relationships
        Map<String, Object> relationships = new LinkedHashMap<>();
        relationships.put("renewedFrom", policy.getRenewedFromPolicyId());
        String renewedBy = insurancePolicyRepository.findAll().stream()
                .filter(p -> policy.getId().equalsIgnoreCase(p.getRenewedFromPolicyId()))
                .map(InsurancePolicy::getPolicyNumber)
                .findFirst().orElse(null);
        relationships.put("renewedBy", renewedBy);
        relationships.put("replaces", policy.getReplacesPolicyId());
        String replacedBy = insurancePolicyRepository.findAll().stream()
                .filter(p -> policy.getId().equalsIgnoreCase(p.getReplacesPolicyId()))
                .map(InsurancePolicy::getPolicyNumber)
                .findFirst().orElse(null);
        relationships.put("replacedBy", replacedBy);

        // 16.4 Dated Timeline
        List<Map<String, Object>> datedTimeline = new ArrayList<>();
        if (policy.getMakerDtStamp() != null) {
            datedTimeline.add(Map.of("event", "Policy Registered", "date", policy.getMakerDtStamp(), "status", "Completed"));
        }
        if (policy.getEffectiveDate() != null) {
            datedTimeline.add(Map.of("event", "Policy Inception / Effective", "date", policy.getEffectiveDate(), "status", "Active"));
        }
        for (PolicyEndorsement e : endorsements) {
            datedTimeline.add(Map.of("event", "Endorsement #" + e.getModNo() + " (" + e.getEndorsementNo() + ")", "date", e.getEffectiveDate() != null ? e.getEffectiveDate() : "", "status", e.getAuthStat()));
        }
        if (policy.getExpiryDate() != null) {
            boolean isExp = parseDate(policy.getExpiryDate()) != null && parseDate(policy.getExpiryDate()).isBefore(today);
            datedTimeline.add(Map.of("event", isExp ? "Policy Expired" : "Scheduled Expiry", "date", policy.getExpiryDate(), "status", isExp ? "Expired" : "Upcoming"));
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("scopeLevel", "POLICY");
        res.put("policy", policy);
        res.put("customer", customer);
        res.put("collateral", linkedCollateral);
        res.put("financialSummary", financialSummary);
        res.put("lifecycleStatus", policy.getStatus());
        res.put("datedTimeline", datedTimeline);
        res.put("endorsements", endorsements);
        res.put("relationships", relationships);
        res.put("documents", documents);
        res.put("history", history);
        return res;
    }

    // =========================================================================
    // HIGH-VOLUME ENTERPRISE SEARCH & CONCENTRATION RISK INTELLIGENCE
    // =========================================================================

    private boolean isSearchEntityInScope(ResolvedScope scope, String branch, String segment) {
        if (scope == null || scope.isBankWide()) return true;
        try {
            checkLeafEntityAccess(scope, branch, segment);
        } catch (Exception ex) {
            return false;
        }
        if (scope.allowedBranches != null && !scope.allowedBranches.isEmpty()) {
            if (branch == null || branch.isBlank()) return false;
            String bTrim = branch.trim();
            return scope.allowedBranches.stream().anyMatch(b -> b != null && b.trim().equalsIgnoreCase(bTrim));
        }
        return true;
    }

    public EnterpriseSearchResponseDto performEnterpriseGlobalSearch(String query, String userId, String segment, String district, String branch) {
        EnterpriseSearchResponseDto response = new EnterpriseSearchResponseDto();
        if (query == null || query.trim().length() < 2) {
            return response;
        }
        ResolvedScope scope = (userId != null && !userId.isBlank())
                ? resolveUserScope(userId, segment, district, branch)
                : null;
        String cleanQuery = query.trim();
        org.springframework.data.domain.Pageable limit10 = org.springframework.data.domain.PageRequest.of(0, 10);
        org.springframework.data.domain.Pageable scanLimit = org.springframework.data.domain.PageRequest.of(0, 50);

        // 1. Search Customers by Name, CIF, or TIN (scoped to authorized branch/district/segment)
        List<Customer> customers = customerRepository.searchCustomers(cleanQuery, scanLimit);
        List<EnterpriseSearchResponseDto.SearchCustomerItemDto> custDtos = new ArrayList<>();
        for (Customer c : customers) {
            if (scope != null && !isSearchEntityInScope(scope, c.getBranch(), c.getSegment())) continue;
            if (custDtos.size() >= 10) break;
            EnterpriseSearchResponseDto.SearchCustomerItemDto dto = new EnterpriseSearchResponseDto.SearchCustomerItemDto();
            dto.setId(c.getId());
            dto.setCif(c.getCif());
            dto.setName(c.getName());
            dto.setCustomerType(c.getCustomerType());
            dto.setSegment(c.getSegment());
            dto.setBranch(c.getBranch());
            dto.setStatus(c.getStatus());

            List<LoanAccount> facs = loanAccountRepository.findByCustomerId(c.getCif());
            if (facs.isEmpty() && c.getId() != null) facs = loanAccountRepository.findByCustomerId(c.getId());
            double totalExp = facs.stream()
                    .filter(f -> scope == null || isSearchEntityInScope(scope, f.getBranch(), f.getSegment()))
                    .mapToDouble(LoanAccount::getOutstandingBalance).sum();
            dto.setTotalExposure(totalExp);

            List<Collateral> cols = collateralRepository.findByCustomerId(c.getCif());
            if (cols.isEmpty() && c.getId() != null) cols = collateralRepository.findByCustomerId(c.getId());
            double totalCol = cols.stream()
                    .filter(col -> scope == null || isSearchEntityInScope(scope, col.getBranch(), col.getOwningSegment()))
                    .mapToDouble(Collateral::getValuationAmount).sum();
            dto.setTotalCollateralValue(totalCol);

            custDtos.add(dto);
        }
        response.setCustomers(custDtos);

        // 2. Search Facilities by Loan Reference, Account Number, or Customer Name (scoped)
        List<LoanAccount> facilities = loanAccountRepository.searchLoanAccounts(cleanQuery, scanLimit);
        List<EnterpriseSearchResponseDto.SearchFacilityItemDto> facDtos = new ArrayList<>();
        for (LoanAccount f : facilities) {
            if (scope != null && !isSearchEntityInScope(scope, f.getBranch(), f.getSegment())) continue;
            if (facDtos.size() >= 10) break;
            EnterpriseSearchResponseDto.SearchFacilityItemDto dto = new EnterpriseSearchResponseDto.SearchFacilityItemDto();
            dto.setId(f.getId());
            dto.setLoanReference(f.getLoanReference());
            dto.setAccountNumber(f.getLoanReference());
            dto.setCustomerId(f.getCustomerId());
            customerRepository.findById(f.getCustomerId())
                    .or(() -> customerRepository.findByCif(f.getCustomerId()))
                    .ifPresent(cust -> dto.setCustomerName(cust.getName()));
            dto.setFacilityType(f.getFacilityType());
            dto.setApprovedAmount(f.getApprovedLimit());
            dto.setCurrentBalance(f.getOutstandingBalance());
            dto.setOutstandingBalance(f.getOutstandingBalance());
            dto.setSegment(f.getSegment());
            dto.setBranch(f.getBranch());
            dto.setStatus(f.getStatus());
            facDtos.add(dto);
        }
        response.setFacilities(facDtos);

        // 3. Search Collaterals by Code, Description, LHC, Plate, Chassis, or Customer Name (scoped)
        List<Collateral> collaterals = collateralRepository.searchCollaterals(cleanQuery, scanLimit);
        List<EnterpriseSearchResponseDto.SearchCollateralItemDto> colDtos = new ArrayList<>();
        for (Collateral c : collaterals) {
            if (scope != null && !isSearchEntityInScope(scope, c.getBranch(), c.getOwningSegment())) continue;
            if (colDtos.size() >= 10) break;
            EnterpriseSearchResponseDto.SearchCollateralItemDto dto = new EnterpriseSearchResponseDto.SearchCollateralItemDto();
            dto.setId(c.getId());
            dto.setCode(c.getCode());
            dto.setDescription(c.getDescription());
            dto.setCategory(c.getCategory());
            dto.setType(c.getType());
            dto.setCustomerId(c.getCustomerId());
            customerRepository.findById(c.getCustomerId())
                    .or(() -> customerRepository.findByCif(c.getCustomerId()))
                    .ifPresent(cust -> dto.setCustomerName(cust.getName()));
            dto.setMarketValue(c.getValuationAmount());
            double nsv = c.getNsv() > 0 ? c.getNsv() : (c.getValuationAmount() * (1.0 - (c.getHaircut() > 0 ? c.getHaircut() / 100.0 : 0.20)));
            dto.setNetValue(nsv);
            dto.setOwningSegment(c.getOwningSegment());
            dto.setBranch(c.getBranch());
            dto.setStatus(c.getStatus());
            colDtos.add(dto);
        }
        response.setCollaterals(colDtos);

        response.setTotalMatches(custDtos.size() + facDtos.size() + colDtos.size());
        return response;
    }

    public EnterpriseRiskConcentrationDto getEnterpriseRiskConcentration(String userId, String segment, String district, String branch) {
        String rcCacheKey = "RC|" + buildCacheKey(userId, segment, district, branch, null, null, null);
        CachedValue<EnterpriseRiskConcentrationDto> cachedRc = dashboardCacheEnabled ? riskConcentrationCache.get(rcCacheKey) : null;
        if (cachedRc != null && cachedRc.isValid()) {
            return cachedRc.value;
        }
        ResolvedScope scope = resolveUserScope(userId, segment, district, branch);
        ScopedDataset ds = loadScopedDataset(scope, null, null, null);

        EnterpriseRiskConcentrationDto dto = new EnterpriseRiskConcentrationDto();
        if (ds.collaterals == null || ds.collaterals.isEmpty()) {
            return dto;
        }

        Map<String, List<LoanAccount>> facsByCustomer = new HashMap<>();
        Map<String, List<Collateral>> colsByCustomer = new HashMap<>();

        Set<String> processedFacIds = new HashSet<>();
        double totalBankExposure = 0.0;
        for (LoanAccount fac : ds.facilities) {
            if (fac.getId() != null && !processedFacIds.add(fac.getId())) continue;
            if (fac.getCustomerId() != null) {
                facsByCustomer.computeIfAbsent(fac.getCustomerId(), k -> new ArrayList<>()).add(fac);
            }
            double bal = fac.getOutstandingBalance();
            totalBankExposure += bal;
        }

        Set<String> processedColIds = new HashSet<>();
        double singleCountedCollateral = 0.0;
        double netRealizableTotal = 0.0;

        for (Collateral c : ds.collaterals) {
            if (c.getCustomerId() != null) {
                colsByCustomer.computeIfAbsent(c.getCustomerId(), k -> new ArrayList<>()).add(c);
            }
            if (processedColIds.add(c.getId())) {
                singleCountedCollateral += c.getValuationAmount();
                double net = c.getNsv() > 0 ? c.getNsv() : (c.getValuationAmount() * (1.0 - (c.getHaircut() > 0 ? c.getHaircut() / 100.0 : 0.20)));
                netRealizableTotal += net;
            }
        }

        dto.setTotalCreditExposure(BigDecimal.valueOf(totalBankExposure).setScale(2, RoundingMode.HALF_UP));
        dto.setGrossCollateralMarketValue(BigDecimal.valueOf(singleCountedCollateral).setScale(2, RoundingMode.HALF_UP));
        dto.setSingleCountedPledgedValue(BigDecimal.valueOf(singleCountedCollateral).setScale(2, RoundingMode.HALF_UP));
        dto.setNetRealizableSecurityValue(BigDecimal.valueOf(netRealizableTotal).setScale(2, RoundingMode.HALF_UP));

        double weightedLtv = singleCountedCollateral > 0 ? (totalBankExposure / singleCountedCollateral) * 100.0 : 0.0;
        dto.setPortfolioWeightedLtvPct(Math.round(weightedLtv * 10.0) / 10.0);

        double coveragePct = totalBankExposure > 0 ? (netRealizableTotal / totalBankExposure) * 100.0 : 0.0;
        dto.setPortfolioCoveragePct(Math.round(coveragePct * 10.0) / 10.0);

        double deficit = Math.max(0.0, totalBankExposure - netRealizableTotal);
        dto.setNetUncoveredDeficit(BigDecimal.valueOf(deficit).setScale(2, RoundingMode.HALF_UP));

        // 1. Top 10 High Exposure Corporate Borrowers
        List<EnterpriseRiskConcentrationDto.TopDebtorDto> topDebtors = new ArrayList<>();
        Set<String> processedCustomerCifs = new HashSet<>();
        for (Customer cust : ds.customers) {
            String dedupeKey = cust.getCif() != null ? cust.getCif() : cust.getId();
            if (dedupeKey != null && !processedCustomerCifs.add(dedupeKey)) continue;

            List<LoanAccount> cFacs = facsByCustomer.getOrDefault(cust.getCif(), Collections.emptyList());
            if (cFacs.isEmpty() && cust.getId() != null) {
                cFacs = facsByCustomer.getOrDefault(cust.getId(), Collections.emptyList());
            }
            double custExposure = cFacs.stream().mapToDouble(LoanAccount::getOutstandingBalance).sum();
            if (custExposure <= 0) continue;

            List<Collateral> cCols = colsByCustomer.getOrDefault(cust.getCif(), Collections.emptyList());
            if (cCols.isEmpty() && cust.getId() != null) {
                cCols = colsByCustomer.getOrDefault(cust.getId(), Collections.emptyList());
            }
            double custColMkt = cCols.stream().mapToDouble(Collateral::getValuationAmount).sum();
            double custColNet = cCols.stream().mapToDouble(c -> c.getNsv() > 0 ? c.getNsv() : (c.getValuationAmount() * 0.8)).sum();

            EnterpriseRiskConcentrationDto.TopDebtorDto d = new EnterpriseRiskConcentrationDto.TopDebtorDto();
            d.setCif(cust.getCif());
            d.setCustomerName(cust.getName());
            d.setCustomerType(cust.getCustomerType());
            d.setSegment(cust.getSegment());
            d.setBranch(cust.getBranch());
            d.setFacilityCount(cFacs.size());
            d.setCollateralCount(cCols.size());
            d.setTotalExposure(BigDecimal.valueOf(custExposure).setScale(2, RoundingMode.HALF_UP));
            d.setCollateralMarketValue(BigDecimal.valueOf(custColMkt).setScale(2, RoundingMode.HALF_UP));
            d.setNetSecurityValue(BigDecimal.valueOf(custColNet).setScale(2, RoundingMode.HALF_UP));

            double ltv = custColMkt > 0 ? (custExposure / custColMkt) * 100.0 : 999.0;
            d.setEffectiveLtvPct(Math.round(ltv * 10.0) / 10.0);
            double cov = custExposure > 0 ? (custColNet / custExposure) * 100.0 : 0.0;
            d.setCoveragePct(Math.round(cov * 10.0) / 10.0);
            d.setInsuranceStatus(cov >= 100.0 ? "Adequate" : (cov >= 70.0 ? "Partial Gap" : "Under-Secured"));
            d.setRiskRating(cust.getRiskRating() != null ? cust.getRiskRating() : (ltv > 85.0 ? "High" : "Medium"));
            topDebtors.add(d);
        }
        topDebtors.sort((a, b) -> b.getTotalExposure().compareTo(a.getTotalExposure()));
        dto.setTopDebtors(topDebtors.stream().limit(10).toList());

        // 2. Top 10 Deficit / Under-Collateralized Facilities
        List<EnterpriseRiskConcentrationDto.TopDeficitFacilityDto> topDeficits = new ArrayList<>();
        Set<String> processedDeficitFacIds = new HashSet<>();
        for (LoanAccount fac : ds.facilities) {
            if (fac.getId() != null && !processedDeficitFacIds.add(fac.getId())) continue;
            double bal = fac.getOutstandingBalance();
            if (bal <= 0) continue;

            List<LoanCollateralLink> links = ds.linksByFacilityId.getOrDefault(fac.getId(), Collections.emptyList());
            if (links.isEmpty() && fac.getLoanReference() != null) {
                links = ds.linksByFacilityId.getOrDefault(fac.getLoanReference(), Collections.emptyList());
            }

            double pledgedVal = 0.0;
            for (LoanCollateralLink l : links) {
                Collateral col = l.getCollateralId() != null
                        ? ds.collateralByKeyUpper.get(l.getCollateralId().trim().toUpperCase(Locale.ROOT))
                        : null;
                if (col != null) {
                    double alloc = l.getLinkedPercent() > 0 ? (l.getLinkedPercent() / 100.0) : 1.0;
                    double cNet = col.getNsv() > 0 ? col.getNsv() : (col.getValuationAmount() * 0.8);
                    pledgedVal += cNet * alloc;
                }
            }

            double shortfall = bal - pledgedVal;
            double facLtv = pledgedVal > 0 ? (bal / pledgedVal) * 100.0 : 999.0;

            if (shortfall > 0 || facLtv > 100.0) {
                EnterpriseRiskConcentrationDto.TopDeficitFacilityDto def = new EnterpriseRiskConcentrationDto.TopDeficitFacilityDto();
                def.setFacilityId(fac.getId());
                def.setLoanReference(fac.getLoanReference());
                def.setAccountNumber(fac.getLoanReference());
                def.setCif(fac.getCustomerId());
                Customer c = ds.customerByCif.get(fac.getCustomerId());
                def.setCustomerName(c != null ? c.getName() : fac.getCustomerId());
                def.setFacilityType(fac.getFacilityType());
                def.setApprovedLimit(BigDecimal.valueOf(fac.getApprovedLimit()).setScale(2, RoundingMode.HALF_UP));
                def.setOutstandingBalance(BigDecimal.valueOf(bal).setScale(2, RoundingMode.HALF_UP));
                def.setPledgedCollateralValue(BigDecimal.valueOf(pledgedVal).setScale(2, RoundingMode.HALF_UP));
                def.setShortfallAmount(BigDecimal.valueOf(Math.max(0.0, shortfall)).setScale(2, RoundingMode.HALF_UP));
                def.setLtvRatio(Math.round(facLtv * 10.0) / 10.0);
                def.setBranch(fac.getBranch());
                def.setSegment(fac.getSegment());
                def.setActionRequired(shortfall > 1_000_000 ? "Urgent Margin Call" : (facLtv > 120 ? "Collateral Top-Up" : "Formal Revaluation Review"));
                topDeficits.add(def);
            }
        }
        topDeficits.sort((a, b) -> b.getShortfallAmount().compareTo(a.getShortfallAmount()));
        dto.setTopDeficitFacilities(topDeficits.stream().limit(10).toList());

        // 3. Shared Collateral Pools (Collaterals securing >= 2 facilities)
        List<EnterpriseRiskConcentrationDto.SharedCollateralPoolDto> sharedPool = new ArrayList<>();
        int multiPledgedCount = 0;

        for (Collateral col : ds.collaterals) {
            List<LoanCollateralLink> links = ds.linksByCollateralId.getOrDefault(col.getId(), Collections.emptyList()).stream()
                    .filter(l -> l != null && l.isEffectiveActive())
                    .collect(Collectors.toList());
            if (links.size() >= 2) {
                multiPledgedCount++;
                EnterpriseRiskConcentrationDto.SharedCollateralPoolDto pool = new EnterpriseRiskConcentrationDto.SharedCollateralPoolDto();
                pool.setCollateralId(col.getId());
                pool.setCollateralCode(col.getCode());
                pool.setDescription(col.getDescription());
                pool.setCategory(col.getCategory());
                pool.setMarketValue(BigDecimal.valueOf(col.getValuationAmount()).setScale(2, RoundingMode.HALF_UP));
                double cNet = col.getNsv() > 0 ? col.getNsv() : (col.getValuationAmount() * 0.8);
                pool.setNetSecurityValue(BigDecimal.valueOf(cNet).setScale(2, RoundingMode.HALF_UP));
                pool.setLinkedFacilitiesCount(links.size());

                double totalLinkedBal = 0.0;
                double totalAllocPct = 0.0;
                List<String> refs = new ArrayList<>();

                for (LoanCollateralLink link : links) {
                    totalAllocPct += link.getLinkedPercent();
                    String fid = link.getFacilityId() != null ? link.getFacilityId() : link.getLoanAccountId();
                    LoanAccount la = ds.facilityById.get(fid);
                    if (la != null) {
                        totalLinkedBal += la.getOutstandingBalance();
                        refs.add(la.getLoanReference() != null ? la.getLoanReference() : la.getId());
                    }
                }

                pool.setTotalLinkedExposure(BigDecimal.valueOf(totalLinkedBal).setScale(2, RoundingMode.HALF_UP));
                pool.setTotalAllocationPct(Math.round(totalAllocPct * 10.0) / 10.0);
                pool.setOverCommitted(totalAllocPct > 100.0 || (cNet > 0 && totalLinkedBal > cNet));
                Customer owner = ds.customerByCif.get(col.getCustomerId());
                pool.setOwnerName(owner != null ? owner.getName() : col.getCustomerId());
                pool.setBranch(col.getBranch());
                pool.setLinkedFacilityRefs(refs);
                sharedPool.add(pool);
            }
        }
        sharedPool.sort((a, b) -> b.getTotalLinkedExposure().compareTo(a.getTotalLinkedExposure()));
        dto.setSharedCollaterals(sharedPool.stream().limit(10).toList());
        dto.setMultiPledgedCollateralCount(multiPledgedCount);

        // 4. Critical Expiring / Uninsured Collaterals
        List<EnterpriseRiskConcentrationDto.CriticalExpiringCollateralDto> critList = new ArrayList<>();
        LocalDate today = ds.currentDate != null ? ds.currentDate : LocalDate.now();

        for (Collateral col : ds.collaterals) {
            List<InsurancePolicy> pols = ds.policiesByCollateralId.getOrDefault(col.getId(), Collections.emptyList());
            boolean hasActive = pols.stream().anyMatch(p -> "Active".equalsIgnoreCase(p.getStatus()) && (parseDate(p.getExpiryDate()) == null || !parseDate(p.getExpiryDate()).isBefore(today)));

            if (!hasActive && col.getValuationAmount() > 0) {
                EnterpriseRiskConcentrationDto.CriticalExpiringCollateralDto crit = new EnterpriseRiskConcentrationDto.CriticalExpiringCollateralDto();
                crit.setCollateralId(col.getId());
                crit.setCollateralCode(col.getCode());
                crit.setDescription(col.getDescription());
                crit.setCategory(col.getCategory());
                Customer c = ds.customerByCif.get(col.getCustomerId());
                crit.setCustomerName(c != null ? c.getName() : col.getCustomerId());
                crit.setCif(col.getCustomerId());
                crit.setMarketValue(BigDecimal.valueOf(col.getValuationAmount()).setScale(2, RoundingMode.HALF_UP));

                List<LoanCollateralLink> links = ds.linksByCollateralId.getOrDefault(col.getId(), Collections.emptyList());
                double expLoan = 0.0;
                for (LoanCollateralLink l : links) {
                    LoanAccount la = ds.facilityById.get(l.getFacilityId() != null ? l.getFacilityId() : l.getLoanAccountId());
                    if (la != null) expLoan += la.getOutstandingBalance();
                }
                crit.setExposedLoanAmount(BigDecimal.valueOf(expLoan).setScale(2, RoundingMode.HALF_UP));

                if (pols.isEmpty()) {
                    crit.setIssueType("No Policy Registered");
                    crit.setDaysPastOrToExpiry(0);
                } else {
                    InsurancePolicy p0 = pols.get(0);
                    crit.setPolicyNumber(p0.getPolicyNumber());
                    crit.setExpiryDate(p0.getExpiryDate());
                    LocalDate exp = parseDate(p0.getExpiryDate());
                    crit.setIssueType("Policy Expired");
                    crit.setDaysPastOrToExpiry(exp != null ? (int) ChronoUnit.DAYS.between(exp, today) : 0);
                }
                crit.setBranch(col.getBranch());
                critList.add(crit);
            }
        }
        critList.sort((a, b) -> b.getMarketValue().compareTo(a.getMarketValue()));
        dto.setCriticalExpiringCollaterals(critList.stream().limit(10).toList());

        if (dashboardCacheEnabled) {
            riskConcentrationCache.put(rcCacheKey, new CachedValue<>(dto, DASHBOARD_CACHE_TTL_MS));
        }
        return dto;
    }
}
