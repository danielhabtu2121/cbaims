package com.bank.cims.service;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Single authoritative service for all collateral insurance requirement, effective coverage,
 * and adequacy calculations across CIMS.
 *
 * Grounded in the CIMS policy lifecycle:
 * Insurance Requirement = MAX(Outstanding Exposure, Collateral Market Value)
 * Coverage % = (Active Valid Insurance / Insurance Requirement) * 100
 * Status:
 *   - 0% = Uninsured
 *   - >0% and <100% = Underinsured
 *   - >=100% = Adequate
 */
@Service
public class EffectiveInsuranceService {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    @Autowired
    private CollateralTaxonomyRepository collateralTaxonomyRepository;

    @Autowired
    private PolicyEndorsementRepository policyEndorsementRepository;

    @Autowired
    @org.springframework.context.annotation.Lazy
    private ConfigurationService configurationService;

    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private InsuranceCoverageRuleService insuranceCoverageRuleService;

    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private PolicyCollateralAllocationService policyCollateralAllocationService;

    public static class CollateralProtectionResult {
        public String collateralId;
        public String collateralCode;
        public String category;
        public double marketValue;
        public double haircut;
        public double netSecurityValue;
        public double totalLinkedExposure;
        public double totalAllocatedSecuredExposure;
        public double totalAllocatedSecurity;
        public double insuranceRequired;
        public double effectiveInsurance;
        public double insuranceGap;
        public double coveragePercentage;
        public String adequacyStatus;
        public boolean isMandatory;
        public boolean hasExpiredPolicies;
        public int activePolicyCount;
        public List<String> activePolicyNumbers = new ArrayList<>();
    }

    public static class PolicyCategorizationResult {
        public List<InsurancePolicy> activeValidPolicies = new ArrayList<>();
        public List<InsurancePolicy> expiredPolicies = new ArrayList<>();
        public List<InsurancePolicy> expiring30DaysPolicies = new ArrayList<>();
        public List<InsurancePolicy> dueWithin7DaysPolicies = new ArrayList<>();
        public double totalActiveSumInsured = 0.0;
        public boolean hasExpiredUnreplacedPolicies = false;
    }

    /**
     * Authoritative single-point policy lifecycle categorization.
     * Accurately distinguishes Draft, Pending Approval, Active, Expiring, Expired, Renewed, Replaced, Cancelled, Closed.
     * When an old policy is replaced/renewed by a valid policy, the old policy is NEVER treated as an active risk.
     */
    public PolicyCategorizationResult categorizePolicies(List<InsurancePolicy> policies, LocalDate asOfDate, int expiringDays) {
        return categorizePoliciesWithAllocations(policies, null, asOfDate, expiringDays);
    }

    /**
     * Categorizes policies while using explicit per-collateral allocated insured amounts when provided,
     * preventing double-counting when one policy covers multiple collaterals.
     */
    public PolicyCategorizationResult categorizePoliciesWithAllocations(
            List<InsurancePolicy> policies,
            Map<String, Double> allocatedAmountByPolicyId,
            LocalDate asOfDate,
            int expiringDays) {
        PolicyCategorizationResult res = new PolicyCategorizationResult();
        if (policies == null || policies.isEmpty()) return res;

        LocalDate effectiveAsOf = asOfDate != null ? asOfDate : LocalDate.now();
        int warnDays = expiringDays > 0 ? expiringDays : 30;

        // 1. Identify all superseded policy IDs (only when replaced/renewed by an effective authorized or already-progressed successor;
        // a Rejected, Returned, Draft, Cancelled, Closed, or still-Pending replacement/renewal must NEVER invalidate existing active coverage)
        Set<String> supersededPolicyIds = new HashSet<>();
        for (InsurancePolicy p : policies) {
            String stat = p.getStatus() != null ? p.getStatus().trim() : "";
            String statLower = stat.toLowerCase(Locale.ROOT);
            if ("C".equalsIgnoreCase(p.getRecordStat()) || "R".equalsIgnoreCase(p.getRecordStat())) continue;
            if ("U".equalsIgnoreCase(p.getAuthStat()) || "R".equalsIgnoreCase(p.getAuthStat())) continue;
            if (statLower.contains("pending")
                    || "Cancelled".equalsIgnoreCase(stat)
                    || "Closed".equalsIgnoreCase(stat)
                    || "Draft".equalsIgnoreCase(stat)
                    || "Rejected".equalsIgnoreCase(stat)
                    || "Returned".equalsIgnoreCase(stat)) {
                continue;
            }
            if (p.getReplacesPolicyId() != null && !p.getReplacesPolicyId().isBlank()) {
                LocalDate eff = parseDate(p.getEffectiveDate());
                if (eff == null || !eff.isAfter(effectiveAsOf)) {
                    supersededPolicyIds.add(p.getReplacesPolicyId().trim());
                }
            }
            if (p.getRenewedFromPolicyId() != null && !p.getRenewedFromPolicyId().isBlank()) {
                // If renewal is active/approved and effective, old policy is superseded
                LocalDate eff = parseDate(p.getEffectiveDate());
                if (eff == null || !eff.isAfter(effectiveAsOf)) {
                    supersededPolicyIds.add(p.getRenewedFromPolicyId().trim());
                }
            }
        }

        // 2. Classify each policy
        for (InsurancePolicy p : policies) {
            if ("C".equalsIgnoreCase(p.getRecordStat()) || "R".equalsIgnoreCase(p.getRecordStat())) continue;
            if ("U".equalsIgnoreCase(p.getAuthStat()) || "R".equalsIgnoreCase(p.getAuthStat())) continue;

            String stat = p.getStatus() != null ? p.getStatus().trim() : "";
            String statLower = stat.toLowerCase(Locale.ROOT);
            if (statLower.contains("pending")
                    || "Cancelled".equalsIgnoreCase(stat)
                    || "Closed".equalsIgnoreCase(stat)
                    || "Draft".equalsIgnoreCase(stat)
                    || "Rejected".equalsIgnoreCase(stat)
                    || "Returned".equalsIgnoreCase(stat)
                    || "Renewed".equalsIgnoreCase(stat)
                    || "Replaced".equalsIgnoreCase(stat)) {
                continue;
            }

            // If this policy was replaced or renewed by an active policy, it is superseded
            if (p.getId() != null && supersededPolicyIds.contains(p.getId().trim())) {
                continue;
            }

            LocalDate expDate = parseDate(p.getExpiryDate());
            LocalDate effDate = parseDate(p.getEffectiveDate());

            boolean isExpired = "Expired".equalsIgnoreCase(stat) || (expDate != null && expDate.isBefore(effectiveAsOf));

            if (isExpired) {
                res.expiredPolicies.add(p);
                res.hasExpiredUnreplacedPolicies = true;
                continue;
            }

            // Check if status is Active / Approved / Expiring Soon (unexpired, authorized policies)
            if ("Active".equalsIgnoreCase(stat)
                    || "Approved".equalsIgnoreCase(stat)
                    || "Expiring".equalsIgnoreCase(stat)
                    || "Expiring Soon".equalsIgnoreCase(stat)) {
                if (effDate != null && effDate.isAfter(effectiveAsOf)) {
                    // Future inception policy, not yet effective
                    continue;
                }

                res.activeValidPolicies.add(p);
                double effectiveAmt = (allocatedAmountByPolicyId != null && allocatedAmountByPolicyId.containsKey(p.getId()))
                        ? allocatedAmountByPolicyId.get(p.getId())
                        : p.getInsuredAmount();
                res.totalActiveSumInsured += effectiveAmt;

                if (expDate != null) {
                    long daysToExpiry = java.time.temporal.ChronoUnit.DAYS.between(effectiveAsOf, expDate);
                    if (daysToExpiry >= 0 && daysToExpiry <= 7) {
                        res.dueWithin7DaysPolicies.add(p);
                    }
                    if (daysToExpiry >= 0 && daysToExpiry <= warnDays) {
                        res.expiring30DaysPolicies.add(p);
                    }
                }
            }
        }

        return res;
    }

    /**
     * Compute current effective insurance coverage for a collateral asset grounded in CIMS policy lifecycle.
     */
    public double computeEffectiveCoverage(String collateralId, List<InsurancePolicy> policies, LocalDate asOfDate) {
        PolicyCategorizationResult cat = categorizePolicies(policies, asOfDate, 30);
        return cat.totalActiveSumInsured;
    }

    /**
     * Determine if a collateral has any expired policies requiring replacement or renewal.
     */
    public boolean checkHasExpiredPolicies(List<InsurancePolicy> policies, LocalDate asOfDate) {
        PolicyCategorizationResult cat = categorizePolicies(policies, asOfDate, 30);
        return cat.hasExpiredUnreplacedPolicies;
    }

    /**
     * Comprehensive protection calculation for a single collateral asset (backward-compatible overload).
     */
    public CollateralProtectionResult evaluateCollateral(Collateral collateral, List<LoanAccount> linkedFacilities, List<InsurancePolicy> policies, LocalDate asOfDate) {
        return evaluateCollateral(collateral, null, linkedFacilities, policies, asOfDate, null);
    }

    /**
     * Comprehensive protection calculation for a single collateral asset with allocation-aware exposure.
     * Correctly handles:
     * - 1 collateral -> 1 facility
     * - 1 collateral -> multiple facilities
     * - multiple collateral -> 1 facility
     * - multiple collateral -> multiple facilities
     * - cross-collateralization
     * Uses link allocations (allocatedAmount, linkedAmount, linkedPercent, utilAmount, utilizationPct, linkageType).
     * Never double counts facility exposure against multiple collaterals.
     */
    public CollateralProtectionResult evaluateCollateral(
            Collateral collateral,
            List<LoanCollateralLink> collateralLinks,
            List<LoanAccount> linkedFacilities,
            List<InsurancePolicy> policies,
            LocalDate asOfDate,
            Map<String, List<LoanCollateralLink>> allLinksByFacilityId) {

        CollateralProtectionResult res = new CollateralProtectionResult();
        if (collateral == null) return res;

        res.collateralId = collateral.getId();
        res.collateralCode = collateral.getCode();
        res.category = collateral.getCategory();
        res.marketValue = collateral.getValuationAmount();
        res.haircut = collateral.getHaircut();
        res.netSecurityValue = collateral.getValuationAmount() * (1.0 - (collateral.getHaircut() / 100.0));

        // Allocation-aware exposure calculation
        double allocatedSecuredExp = 0.0;
        double totalNominalAllocSecurity = 0.0;
        double rawFacilityBalanceSum = 0.0;

        if (linkedFacilities != null && !linkedFacilities.isEmpty()) {
            for (LoanAccount f : linkedFacilities) {
                if (f == null) continue;
                rawFacilityBalanceSum += f.getOutstandingBalance();
                double balance = f.getOutstandingBalance();
                String facId = f.getId();
                String facRef = f.getLoanReference();

                // Find link between this collateral and facility
                LoanCollateralLink matchingLink = null;
                if (collateralLinks != null) {
                    for (LoanCollateralLink l : collateralLinks) {
                        if (!isLinkActive(l)) continue;
                        String lFacId = l.getFacilityId();
                        String lLoanAccId = l.getLoanAccountId();
                        String fLineCode = f.getLineCode();
                        boolean matches = (lFacId != null && (lFacId.equalsIgnoreCase(facId) || (facRef != null && lFacId.equalsIgnoreCase(facRef)) || (fLineCode != null && lFacId.equalsIgnoreCase(fLineCode))))
                                       || (lLoanAccId != null && (lLoanAccId.equalsIgnoreCase(facId) || (facRef != null && lLoanAccId.equalsIgnoreCase(facRef)) || (fLineCode != null && lLoanAccId.equalsIgnoreCase(fLineCode))));
                        if (matches) {
                            matchingLink = l;
                            break;
                        }
                    }
                }

                // If no direct link passed, try 1:1 fallback
                if (matchingLink == null && collateralLinks == null) {
                    allocatedSecuredExp += balance;
                    totalNominalAllocSecurity += res.netSecurityValue;
                    continue;
                }

                if (matchingLink == null) {
                    continue;
                }

                // Compute nominal link allocation
                double nomAlloc = resolveLinkAllocationAmount(matchingLink, balance);

                totalNominalAllocSecurity += nomAlloc;

                // Find all links for this facility to compute total allocation and apportion balance without double counting
                List<LoanCollateralLink> facLinks = null;
                if (allLinksByFacilityId != null) {
                    facLinks = allLinksByFacilityId.get(facId);
                    if (facLinks == null && facRef != null) {
                        facLinks = allLinksByFacilityId.get(facRef);
                    }
                    if (facLinks == null && f.getLineCode() != null) {
                        facLinks = allLinksByFacilityId.get(f.getLineCode());
                    }
                }

                double linkExposure = computeApportionedLinkExposure(balance, nomAlloc, facLinks);

                allocatedSecuredExp += linkExposure;
            }
        }

        res.totalAllocatedSecuredExposure = allocatedSecuredExp;
        res.totalLinkedExposure = allocatedSecuredExp > 0 ? allocatedSecuredExp : rawFacilityBalanceSum;
        res.totalAllocatedSecurity = Math.min(res.netSecurityValue, totalNominalAllocSecurity > 0 ? totalNominalAllocSecurity : res.netSecurityValue);

        // Check if insurance is mandatory for this category and type
        res.isMandatory = isInsuranceMandatory(collateral.getCategory(), collateral.getType());

        // Single consistent Insurance Coverage Requirement calculation:
        // Required Insured Value = MAX(Effective Exposure, Applicable Insurable Value * Rule Required Coverage %)
        if (res.isMandatory) {
            double baseAssetVal = (collateral.getInsurableValue() != null && collateral.getInsurableValue() > 0)
                    ? collateral.getInsurableValue()
                    : collateral.getValuationAmount();
            double reqPct = 100.0;
            if (insuranceCoverageRuleService != null) {
                Optional<InsuranceCoverageRule> ruleOpt = insuranceCoverageRuleService.resolveApplicableRule(
                        collateral.getType(), collateral.getCategory(), collateral.getOwningSegment());
                if (ruleOpt.isPresent()) {
                    reqPct = ruleOpt.get().getRequiredCoveragePercentage();
                } else if (configurationService != null) {
                    reqPct = configurationService.getMinimumCoverageAdequacyPct();
                }
            } else if (configurationService != null) {
                reqPct = configurationService.getMinimumCoverageAdequacyPct();
            }
            double ruleRequiredAssetCoverage = baseAssetVal * (reqPct / 100.0);
            boolean isSecondDegree = "2nd".equalsIgnoreCase(collateral.getCollateralRank());
            double effectiveExposure = isSecondDegree
                    ? (Math.max(0.0, collateral.getFirstDegreeOutstandingBalance()) + res.totalAllocatedSecuredExposure)
                    : res.totalAllocatedSecuredExposure;
            res.insuranceRequired = Math.max(effectiveExposure, ruleRequiredAssetCoverage);
        } else {
            res.insuranceRequired = 0.0;
        }

        // Resolve per-collateral allocated insured amounts so multi-collateral policies are counted accurately
        Map<String, Double> allocByPolicyId = null;
        if (policyCollateralAllocationService != null && policies != null && !policies.isEmpty()) {
            try {
                PolicyCollateralAllocationService.ResolvedCollateralPolicies resolved =
                        policyCollateralAllocationService.getPoliciesForCollateral(collateral.getId(), collateral.getCode());
                if (resolved != null && resolved.allocatedAmountByPolicyId != null && !resolved.allocatedAmountByPolicyId.isEmpty()) {
                    allocByPolicyId = resolved.allocatedAmountByPolicyId;
                }
            } catch (Exception ignored) {}
        }

        // Effective Insurance Coverage using authoritative policy categorization
        LocalDate effectiveAsOf = asOfDate != null ? asOfDate : LocalDate.now();
        PolicyCategorizationResult polCat = categorizePoliciesWithAllocations(policies, allocByPolicyId, effectiveAsOf, 30);
        res.effectiveInsurance = polCat.totalActiveSumInsured;
        res.hasExpiredPolicies = polCat.hasExpiredUnreplacedPolicies;

        // Insurance Gap = MAX(0, Required - Effective)
        res.insuranceGap = Math.max(0.0, res.insuranceRequired - res.effectiveInsurance);

        // Coverage Percentage against required insured value
        if (!res.isMandatory || res.insuranceRequired <= 0.0) {
            res.coveragePercentage = 100.0;
        } else {
            res.coveragePercentage = Math.round((res.effectiveInsurance / res.insuranceRequired) * 1000.0) / 10.0;
        }

        // A collateral covering 100% or more of its required insured value is NEVER Underinsured
        if (!res.isMandatory) {
            res.adequacyStatus = "Not Required";
        } else if (res.insuranceRequired <= 0.0) {
            res.adequacyStatus = "Adequate";
        } else if (res.effectiveInsurance <= 1e-6) {
            res.adequacyStatus = "Uninsured";
        } else if (res.effectiveInsurance + 1e-6 < res.insuranceRequired) {
            res.adequacyStatus = "Underinsured";
        } else {
            res.adequacyStatus = "Adequate";
        }

        // Active policy numbers
        for (InsurancePolicy p : polCat.activeValidPolicies) {
            if (p.getPolicyNumber() != null) {
                res.activePolicyNumbers.add(p.getPolicyNumber());
            }
        }
        res.activePolicyCount = res.activePolicyNumbers.size();

        return res;
    }

    /**
     * Resolves nominal link allocation amount from allocated/linked/utilization fields.
     */
    public double resolveLinkAllocationAmount(LoanCollateralLink link, double facilityBalance) {
        if (link == null) return 0.0;
        if (link.getAllocatedAmount() > 0) return link.getAllocatedAmount();
        if (link.getLinkedAmount() > 0) return link.getLinkedAmount();
        if (link.getLinkedPercent() > 0) return (link.getLinkedPercent() / 100.0) * facilityBalance;
        if (link.getUtilAmount() > 0) return link.getUtilAmount();
        if (link.getUtilizationPct() > 0) return (link.getUtilizationPct() / 100.0) * facilityBalance;
        return 0.0;
    }

    /**
     * Apportions facility outstanding balance for a single collateral link without double-counting
     * shared multi-collateral facilities and never exceeding the link's explicit allocated cap.
     */
    public double computeApportionedLinkExposure(
            double facilityBalance,
            double nominalAllocation,
            List<LoanCollateralLink> allFacilityLinks) {
        double balance = Math.max(0.0, facilityBalance);
        double totalFacNomAlloc = 0.0;
        int activeFacLinkCount = 0;

        if (allFacilityLinks != null && !allFacilityLinks.isEmpty()) {
            for (LoanCollateralLink fl : allFacilityLinks) {
                if (!isLinkActive(fl)) continue;
                activeFacLinkCount++;
                totalFacNomAlloc += resolveLinkAllocationAmount(fl, balance);
            }
        }
        if (activeFacLinkCount <= 0) {
            activeFacLinkCount = 1;
        }

        if (totalFacNomAlloc > 0 && nominalAllocation > 0) {
            double ratio = Math.min(1.0, nominalAllocation / totalFacNomAlloc);
            return Math.min(nominalAllocation, balance * ratio);
        } else if (activeFacLinkCount > 1) {
            return balance / activeFacLinkCount;
        } else if (nominalAllocation > 0) {
            return Math.min(balance, nominalAllocation);
        }
        return balance;
    }

    /**
     * Computes total apportioned secured facility exposure for a collateral across its active links.
     */
    public double calculateAllocatedSecuredExposure(
            Collateral collateral,
            LoanCollateralLinkRepository linkRepo,
            LoanAccountRepository loanRepo) {
        if (collateral == null || linkRepo == null || loanRepo == null) return 0.0;
        List<LoanCollateralLink> links = new ArrayList<>(linkRepo.findByCollateralId(collateral.getId()));
        if (collateral.getCode() != null && !collateral.getCode().equalsIgnoreCase(collateral.getId())) {
            for (LoanCollateralLink cl : linkRepo.findByCollateralId(collateral.getCode())) {
                if (links.stream().noneMatch(l -> l.getId().equalsIgnoreCase(cl.getId()))) {
                    links.add(cl);
                }
            }
        }
        double totalExposure = 0.0;
        Set<String> seenFacilityIds = new HashSet<>();
        for (LoanCollateralLink link : links) {
            if (!isLinkActive(link)) continue;
            String facId = link.getLoanAccountId() != null ? link.getLoanAccountId() : link.getFacilityId();
            if (facId == null || facId.isBlank()) continue;
            Optional<LoanAccount> facOpt = loanRepo.findById(facId)
                    .or(() -> loanRepo.findFirstByLoanReferenceIgnoreCase(facId))
                    .or(() -> loanRepo.findFirstByLineCodeIgnoreCase(facId));
            if (facOpt.isEmpty()) continue;
            LoanAccount facility = facOpt.get();
            if (!seenFacilityIds.add(facility.getId())) continue;
            double balance = Math.max(0.0, facility.getOutstandingBalance());
            double nomAlloc = resolveLinkAllocationAmount(link, balance);
            List<LoanCollateralLink> facLinks = new ArrayList<>(linkRepo.findByLoanAccountId(facility.getId()));
            if (facility.getLoanReference() != null) {
                for (LoanCollateralLink fl : linkRepo.findByLoanAccountId(facility.getLoanReference())) {
                    if (facLinks.stream().noneMatch(x -> x.getId().equalsIgnoreCase(fl.getId()))) facLinks.add(fl);
                }
            }
            totalExposure += computeApportionedLinkExposure(balance, nomAlloc, facLinks);
        }
        return totalExposure;
    }

    /**
     * Determines whether insurance is mandatory by resolving against CollateralTaxonomy.
     * Evaluates specific subCategory / type first, and falls back to category-level rule.
     */
    private volatile long taxonomyCacheLoadedAtMs = 0L;
    private volatile List<CollateralTaxonomy> cachedActiveTaxonomy = Collections.emptyList();

    public void invalidateTaxonomyCache() {
        this.taxonomyCacheLoadedAtMs = 0L;
        this.cachedActiveTaxonomy = Collections.emptyList();
    }

    private List<CollateralTaxonomy> getActiveTaxonomyCached() {
        long now = System.currentTimeMillis();
        if (now - taxonomyCacheLoadedAtMs < 60_000L && !cachedActiveTaxonomy.isEmpty()) {
            return cachedActiveTaxonomy;
        }
        List<CollateralTaxonomy> fresh = collateralTaxonomyRepository.findAll().stream()
                .filter(CollateralTaxonomy::isActive)
                .toList();
        cachedActiveTaxonomy = fresh;
        taxonomyCacheLoadedAtMs = now;
        return fresh;
    }

    public boolean isInsuranceMandatory(String category, String type) {
        if (category == null || category.isBlank()) return true;
        try {
            // Finding 35: ONLY active taxonomy records can determine insurance requirements
            List<CollateralTaxonomy> allTax = getActiveTaxonomyCached();
            if (allTax.isEmpty()) return true;

            Optional<CollateralTaxonomy> exactOrSpecific = CollateralTaxonomyResolver.findMatchingTaxonomy(allTax, category, type);
            if (exactOrSpecific.isPresent()) {
                return exactOrSpecific.get().isInsuranceMandatory();
            }

            // Fall back to semantic category-level check (fixing immovable/movable substring collisions)
            List<CollateralTaxonomy> catTax = allTax.stream()
                    .filter(t -> t.getCategory() != null && isCategoryMatch(t.getCategory(), category))
                    .toList();
            if (catTax.isEmpty()) return true;
            return catTax.stream().anyMatch(CollateralTaxonomy::isInsuranceMandatory);
        } catch (Exception e) {
            return true;
        }
    }

    public boolean isInsuranceMandatoryForCategory(String category) {
        return isInsuranceMandatory(category, null);
    }

    public String getMandatoryCoverageType(String category, String type) {
        if (category == null || category.isBlank()) return null;
        try {
            // Finding 35: ONLY active taxonomy records can determine mandatory coverage
            List<CollateralTaxonomy> allTax = getActiveTaxonomyCached();
            Optional<CollateralTaxonomy> matched = CollateralTaxonomyResolver.findMatchingTaxonomy(allTax, category, type);
            if (matched.isPresent()) {
                String cov = matched.get().getMandatoryCoverageType();
                if (cov != null && !cov.isBlank() && !"N/A".equalsIgnoreCase(cov.trim()) && !"None".equalsIgnoreCase(cov.trim())) {
                    return cov;
                }
                if (!matched.get().isInsuranceMandatory()) {
                    return null;
                }
            }
            // Category level fallback
            for (CollateralTaxonomy t : allTax) {
                if (t.getCategory() != null && isCategoryMatch(t.getCategory(), category)) {
                    String cov = t.getMandatoryCoverageType();
                    if (cov != null && !cov.isBlank() && !"N/A".equalsIgnoreCase(cov.trim()) && !"None".equalsIgnoreCase(cov.trim())) {
                        return cov;
                    }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private boolean isCategoryMatch(String catA, String catB) {
        return CollateralTaxonomyResolver.isCategoryMatch(catA, catB);
    }

    private boolean isSubCategoryMatch(String subA, String subB) {
        return CollateralTaxonomyResolver.isSubCategoryMatch(subA, subB);
    }

    private LocalDate parseDate(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return LocalDate.parse(s.substring(0, Math.min(10, s.length())), DATE_FMT);
        } catch (Exception e) {
            return null;
        }
    }

    private boolean isLinkActive(LoanCollateralLink l) {
        if (l == null) return false;
        String s = l.getStatus() != null ? l.getStatus().trim() : "";
        String rs = l.getRelationshipStatus() != null ? l.getRelationshipStatus().trim() : "";
        if ("Historical".equalsIgnoreCase(s) || "Released".equalsIgnoreCase(s) || "Ended".equalsIgnoreCase(s) || "Inactive".equalsIgnoreCase(s)) return false;
        if ("Historical".equalsIgnoreCase(rs) || "Released".equalsIgnoreCase(rs) || "Ended".equalsIgnoreCase(rs) || "Inactive".equalsIgnoreCase(rs)) return false;
        return true;
    }
}
