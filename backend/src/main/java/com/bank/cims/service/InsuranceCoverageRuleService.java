package com.bank.cims.service;

import com.bank.cims.model.InsuranceCoverageRule;
import com.bank.cims.model.User;
import com.bank.cims.repository.InsuranceCoverageRuleRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class InsuranceCoverageRuleService {

    private static final Logger log = LoggerFactory.getLogger(InsuranceCoverageRuleService.class);

    @Autowired
    private InsuranceCoverageRuleRepository insuranceCoverageRuleRepository;

    @Autowired
    @org.springframework.context.annotation.Lazy
    private CimsService cimsService;

    @Autowired
    private AuthorizationScopeService authorizationScopeService;

    @Autowired
    private RoleHierarchyService roleHierarchyService;

    private User requireActor() {
        User actor = authorizationScopeService.currentUser();
        if (actor == null || !actor.isActive()
                || actor.getUsername() == null || actor.getUsername().isBlank()
                || actor.getRole() == null || actor.getRole().isBlank()) {
            throw new IllegalStateException("A signed-in user with an assigned role is required for this action.");
        }
        return actor;
    }

    private void assertConfiguredApprover(User actor) {
        String configuredRole = roleHierarchyService.resolveApproverRole(
                "INSURANCE_COVERAGE_RULE", "APPROVE_COVERAGE_RULE");
        if (!roleHierarchyService.isAuthorizedToActOn(actor.getRole(), configuredRole)) {
            throw new IllegalStateException("Your role " + actor.getRole()
                    + " is not authorized to approve coverage rules routed to " + configuredRole + ".");
        }
    }

    public List<InsuranceCoverageRule> getAllRules() {
        return insuranceCoverageRuleRepository.findAll();
    }

    public List<InsuranceCoverageRule> getActiveRules() {
        return insuranceCoverageRuleRepository.findByStatus("Active");
    }

    public Optional<InsuranceCoverageRule> getRuleById(String id) {
        return insuranceCoverageRuleRepository.findById(id);
    }

    /**
     * Resolves the authoritative Credit Policy coverage rule for a given collateral type and business segment.
     * Enforces:
     * 1. Status == 'Active' and Credit Policy Approved
     * 2. Effective date boundaries: effectiveFrom <= today <= effectiveTo (Audit Finding 7)
     * 3. Canonical taxonomy alias resolution for types (Audit Finding 8)
     * 4. Strict deterministic precedence:
     *    a. Exact type + exact segment
     *    b. Canonical type + exact segment
     *    c. Exact/canonical type + 'All' segment
     *    d. 'All' type + exact segment
     *    e. Global fallback: ('All', 'All')
     */
    public Optional<InsuranceCoverageRule> resolveApplicableRule(String collateralType, String businessSegment) {
        return resolveApplicableRule(collateralType, null, businessSegment);
    }

    public Optional<InsuranceCoverageRule> resolveApplicableRule(String collateralType, String collateralCategory, String businessSegment) {
        final String type = collateralType != null && !collateralType.isBlank() ? collateralType.trim() : "All";
        final String subType = specificCollateralSubType(type);
        final String canonicalType = canonicalCollateralType(type);
        final String canonicalCategory = collateralCategory != null && !collateralCategory.isBlank()
                ? canonicalCollateralType(collateralCategory.trim()) : null;
        final String segment = businessSegment != null && !businessSegment.isBlank() ? businessSegment.trim() : "All";
        final String canonicalSeg = canonicalBusinessSegment(segment);
        final LocalDate today = LocalDate.now();

        List<InsuranceCoverageRule> rules = insuranceCoverageRuleRepository.findAll().stream()
                .filter(r -> "Active".equalsIgnoreCase(r.getStatus()))
                .filter(InsuranceCoverageRule::isCreditPolicyApproved)
                .filter(r -> isWithinEffectiveDates(r, today))
                .collect(Collectors.toList());

        // 1. Exact category OR exact type + matching segment (specific category checked first so Building vs Business Mortgage is exact)
        if (collateralCategory != null && !collateralCategory.isBlank()) {
            final String rawCat = collateralCategory.trim();
            Optional<InsuranceCoverageRule> exactCat = rules.stream()
                    .filter(r -> r.getCollateralType() != null && r.getCollateralType().equalsIgnoreCase(rawCat)
                            && isSegmentMatch(r.getBusinessSegment(), canonicalSeg, segment))
                    .findFirst();
            if (exactCat.isPresent()) return exactCat;
        }
        Optional<InsuranceCoverageRule> exact = rules.stream()
                .filter(r -> r.getCollateralType() != null && r.getCollateralType().equalsIgnoreCase(type)
                        && isSegmentMatch(r.getBusinessSegment(), canonicalSeg, segment))
                .findFirst();
        if (exact.isPresent()) return exact;

        // 2. Specific collateral sub-bucket (e.g. Commercial vs Residential Building, Business Mortgage, Commercial vs Private Vehicle) + matching segment
        if (canonicalCategory != null && !canonicalCategory.equalsIgnoreCase(canonicalType)) {
            Optional<InsuranceCoverageRule> catSeg = rules.stream()
                    .filter(r -> isTypeMatch(r.getCollateralType(), canonicalCategory, collateralCategory)
                            && isSegmentMatch(r.getBusinessSegment(), canonicalSeg, segment))
                    .findFirst();
            if (catSeg.isPresent()) return catSeg;
        }
        if (subType != null) {
            Optional<InsuranceCoverageRule> subMatch = rules.stream()
                    .filter(r -> isSpecificSubTypeMatch(r.getCollateralType(), subType)
                            && isSegmentMatch(r.getBusinessSegment(), canonicalSeg, segment))
                    .findFirst();
            if (subMatch.isPresent()) return subMatch;
        }

        // 3. Broad canonical type family + matching segment
        Optional<InsuranceCoverageRule> canonicalMatch = rules.stream()
                .filter(r -> isTypeMatch(r.getCollateralType(), canonicalType, type)
                        && isSegmentMatch(r.getBusinessSegment(), canonicalSeg, segment))
                .findFirst();
        if (canonicalMatch.isPresent()) return canonicalMatch;

        // 4. Exact category / exact type + 'All' segment
        if (collateralCategory != null && !collateralCategory.isBlank()) {
            final String rawCat = collateralCategory.trim();
            Optional<InsuranceCoverageRule> exactCatAllSeg = rules.stream()
                    .filter(r -> r.getCollateralType() != null && r.getCollateralType().equalsIgnoreCase(rawCat)
                            && "All".equalsIgnoreCase(r.getBusinessSegment()))
                    .findFirst();
            if (exactCatAllSeg.isPresent()) return exactCatAllSeg;
        }
        Optional<InsuranceCoverageRule> typeAllSeg = rules.stream()
                .filter(r -> r.getCollateralType() != null && r.getCollateralType().equalsIgnoreCase(type)
                        && "All".equalsIgnoreCase(r.getBusinessSegment()))
                .findFirst();
        if (typeAllSeg.isPresent()) return typeAllSeg;

        // 5. Category / specific sub-bucket + 'All' segment
        if (canonicalCategory != null && !canonicalCategory.equalsIgnoreCase(canonicalType)) {
            Optional<InsuranceCoverageRule> catAllSeg = rules.stream()
                    .filter(r -> isTypeMatch(r.getCollateralType(), canonicalCategory, collateralCategory)
                            && "All".equalsIgnoreCase(r.getBusinessSegment()))
                    .findFirst();
            if (catAllSeg.isPresent()) return catAllSeg;
        }
        if (subType != null) {
            Optional<InsuranceCoverageRule> subAllSeg = rules.stream()
                    .filter(r -> isSpecificSubTypeMatch(r.getCollateralType(), subType)
                            && "All".equalsIgnoreCase(r.getBusinessSegment()))
                    .findFirst();
            if (subAllSeg.isPresent()) return subAllSeg;
        }

        // 6. Broad canonical type family + 'All' segment
        Optional<InsuranceCoverageRule> canonicalTypeAllSeg = rules.stream()
                .filter(r -> isTypeMatch(r.getCollateralType(), canonicalType, type)
                        && "All".equalsIgnoreCase(r.getBusinessSegment()))
                .findFirst();
        if (canonicalTypeAllSeg.isPresent()) return canonicalTypeAllSeg;

        // 8. 'All' type with specific segment match
        Optional<InsuranceCoverageRule> allTypeSeg = rules.stream()
                .filter(r -> "All".equalsIgnoreCase(r.getCollateralType())
                        && isSegmentMatch(r.getBusinessSegment(), canonicalSeg, segment))
                .findFirst();
        if (allTypeSeg.isPresent()) return allTypeSeg;

        // 9. Global fallback ('All', 'All')
        return rules.stream()
                .filter(r -> "All".equalsIgnoreCase(r.getCollateralType()) && "All".equalsIgnoreCase(r.getBusinessSegment()))
                .findFirst();
    }

    public static String canonicalBusinessSegment(String segment) {
        if (segment == null || segment.isBlank() || segment.equalsIgnoreCase("All")) return "All";
        String s = segment.trim();
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.equals("corporate") || lower.equals("corporate banking") || lower.equals("corporate banking customers")) {
            return "Corporate Banking";
        }
        if (lower.equals("retail") || lower.equals("retail banking") || lower.equals("retail banking customers")) {
            return "Retail Banking";
        }
        if (lower.equals("sme") || lower.equals("sme banking") || lower.equals("msme") || lower.equals("msme banking")
                || lower.equals("msme banking customers")) {
            return "SME Banking";
        }
        if (lower.equals("ifb") || lower.contains("interest-free") || lower.contains("interest free")) {
            return "IFB";
        }
        return s;
    }

    private boolean isSegmentMatch(String ruleSegment, String canonicalTargetSeg, String rawTargetSeg) {
        if (ruleSegment == null) return false;
        if ("All".equalsIgnoreCase(ruleSegment) && "All".equalsIgnoreCase(canonicalTargetSeg)) return true;
        if (ruleSegment.equalsIgnoreCase(rawTargetSeg)) return true;
        String rCanonical = canonicalBusinessSegment(ruleSegment);
        return rCanonical.equalsIgnoreCase(canonicalTargetSeg);
    }

    private boolean isWithinEffectiveDates(InsuranceCoverageRule r, LocalDate today) {
        if (r.getEffectiveFrom() != null && !r.getEffectiveFrom().isBlank()) {
            try {
                LocalDate start = LocalDate.parse(r.getEffectiveFrom().substring(0, 10));
                if (start.isAfter(today)) return false; // Future-dated rule
            } catch (Exception ignored) {}
        }
        if (r.getEffectiveTo() != null && !r.getEffectiveTo().isBlank()) {
            try {
                LocalDate end = LocalDate.parse(r.getEffectiveTo().substring(0, 10));
                if (end.isBefore(today)) return false; // Expired rule
            } catch (Exception ignored) {}
        }
        return true;
    }

    private static String specificCollateralSubType(String type) {
        if (type == null || type.isBlank()) return null;
        String t = type.trim().toLowerCase(Locale.ROOT);
        if (t.contains("residential") || t.contains("villa") || t.contains("apartment") || t.contains("condominium") || t.contains("dwelling")) {
            return "Residential Building";
        }
        if (t.contains("commercial") && (t.contains("building") || t.contains("warehouse") || t.contains("office") || t.contains("factory") || t.contains("mall") || t.contains("hotel") || t.contains("property"))) {
            return "Commercial Building";
        }
        if (t.contains("warehouse") || t.contains("factory") || t.contains("industrial building") || t.contains("office building")) {
            return "Commercial Building";
        }
        if ((t.contains("vehicle") || t.contains("motor") || t.contains("truck") || t.contains("bus") || t.contains("trailer") || t.contains("van") || t.contains("pickup"))
                && (t.contains("commercial") || t.contains("truck") || t.contains("trailer") || t.contains("bus") || t.contains("heavy") || t.contains("cargo") || t.contains("van") || t.contains("pickup"))) {
            return "Commercial Vehicle";
        }
        if ((t.contains("vehicle") || t.contains("motor") || t.contains("automobile") || t.contains("car")) && t.contains("private")) {
            return "Private Vehicle";
        }
        if (t.contains("machin") || t.contains("equipment") || t.contains("plant")) {
            return "Industrial Machinery";
        }
        if (t.contains("merchandise") || t.contains("inventory") || t.contains("stock") || t.contains("goods")) {
            return "Merchandise";
        }
        return null;
    }

    private boolean isSpecificSubTypeMatch(String ruleType, String targetSubType) {
        if (ruleType == null || targetSubType == null) return false;
        String rSub = specificCollateralSubType(ruleType);
        return rSub != null && rSub.equalsIgnoreCase(targetSubType);
    }

    public static String canonicalCollateralType(String type) {
        if (type == null || type.isBlank()) return "All";
        String t = type.trim().toLowerCase(Locale.ROOT);
        if (t.equals("all")) return "All";
        if (t.contains("business mortgage")) {
            return "Business Mortgage";
        }
        if (t.contains("precious metal") || t.contains("bullion")) {
            return "Precious Metals";
        }
        if (t.contains("clean") || t.contains("unsecured")) {
            return "Clean";
        }
        if (t.contains("vehicle") || t.contains("motor") || t.contains("automobile") || t.contains("car")
                || t.contains("truck") || t.contains("trailer") || t.contains("bus") || t.contains("pickup") || t.contains("van") || t.contains("forklift")) {
            return "Vehicles";
        }
        if (t.contains("machin") || t.contains("equipment") || t.contains("plant") || t.contains("mpe") || t.contains("crane") || t.contains("loader") || t.contains("excavator") || t.contains("generator")) {
            return "Construction Machineries";
        }
        if (t.contains("building") || t.contains("property") || t.contains("real estate") || t.contains("immovable")
                || t.contains("warehouse") || t.contains("factory") || t.contains("villa") || t.contains("apartment") || t.contains("condominium") || t.contains("premises")) {
            return "Buildings";
        }
        if (t.contains("merchant") || t.contains("merchandise") || t.contains("inventory") || t.contains("stock") || t.contains("goods")) {
            return "Merchandise";
        }
        return type.trim();
    }

    private boolean isTypeMatch(String ruleType, String canonicalTarget, String rawTarget) {
        if (ruleType == null) return false;
        if (ruleType.equalsIgnoreCase(rawTarget)) return true;
        String rCanonical = canonicalCollateralType(ruleType);
        return rCanonical.equalsIgnoreCase(canonicalTarget);
    }

    /**
     * Saves coverage rule under maker-checker dual control (Audit Finding 9).
     * New or modified rules enter 'Pending Approval' unless approved by a distinct checker.
     */
    @Transactional
    public InsuranceCoverageRule saveRule(InsuranceCoverageRule rule, String userId, String userRole) {
        User actor = requireActor();
        final String effectiveUser = actor.getUsername();
        final String effectiveRole = actor.getRole();
        if (rule.getRequiredCoveragePercentage() <= 0) {
            throw new IllegalArgumentException("Required coverage percentage must be greater than 0%.");
        }
        if (rule.getOverInsuranceTolerancePct() < 0) {
            throw new IllegalArgumentException("Over-insurance tolerance percentage cannot be negative.");
        }
        if (rule.getCollateralType() == null || rule.getCollateralType().isBlank()) {
            throw new IllegalArgumentException("Collateral type is mandatory for coverage rules.");
        }
        rule.setCollateralType(rule.getCollateralType().trim());
        if (rule.getBusinessSegment() == null || rule.getBusinessSegment().isBlank() || "ALL".equalsIgnoreCase(rule.getBusinessSegment().trim())) {
            rule.setBusinessSegment("All");
        } else {
            rule.setBusinessSegment(rule.getBusinessSegment().trim());
        }
        if (rule.getEffectiveTo() != null && rule.getEffectiveTo().isBlank()) {
            rule.setEffectiveTo(null);
        }

        String now = LocalDateTime.now().toString();
        InsuranceCoverageRule existing = (rule.getId() != null && !rule.getId().isBlank())
                ? insuranceCoverageRuleRepository.findById(rule.getId().trim()).orElse(null)
                : null;
        boolean isNew = (existing == null);
        String oldStatus = isNew ? "None" : existing.getStatus();

        boolean isSysAdmin = "SYSADMIN".equalsIgnoreCase(effectiveRole);
        boolean adminDirectActivate = isSysAdmin
                && !"Pending Approval".equalsIgnoreCase(rule.getStatus());
        String targetStatus;
        boolean targetApproved;
        if (adminDirectActivate) {
            targetStatus = "Inactive".equalsIgnoreCase(rule.getStatus()) ? "Inactive" : "Active";
            targetApproved = "Active".equalsIgnoreCase(targetStatus);
        } else {
            targetStatus = "Pending Approval";
            targetApproved = false;
        }

        if (isNew) {
            if (rule.getId() == null || rule.getId().isBlank()) {
                rule.setId("cov-rule-" + UUID.randomUUID().toString().substring(0, 8));
            } else {
                rule.setId(rule.getId().trim());
            }
            rule.setCreatedAt(now);
            rule.setMakerId(effectiveUser);
            if (rule.getEffectiveFrom() == null || rule.getEffectiveFrom().isBlank()) {
                rule.setEffectiveFrom(LocalDate.now().toString());
            }
        } else {
            rule.setId(existing.getId());
            rule.setCreatedAt(existing.getCreatedAt());
            rule.setMakerId(existing.getMakerId() != null ? existing.getMakerId() : effectiveUser);
            if (rule.getEffectiveFrom() == null || rule.getEffectiveFrom().isBlank()) {
                rule.setEffectiveFrom(existing.getEffectiveFrom());
            }
        }
        rule.setStatus(targetStatus);
        rule.setCreditPolicyApproved(targetApproved);
        if (targetApproved) {
            rule.setCheckerId(effectiveUser);
            rule.setApprovedBy(effectiveUser);
            rule.setApprovedAt(now);
        } else {
            rule.setCheckerId(null);
            rule.setApprovedBy(null);
            rule.setApprovedAt(null);
        }
        rule.setUpdatedAt(now);

        InsuranceCoverageRule saved = insuranceCoverageRuleRepository.save(rule);
        cimsService.logAudit(effectiveUser, effectiveRole, isSysAdmin ? "SAVE_COVERAGE_RULE" : "SUBMIT_COVERAGE_RULE",
                "InsuranceCoverageRule", saved.getId(), "Status", oldStatus, saved.getStatus(),
                String.format("Saved Credit Policy coverage rule: %s / %s (Required %.1f%%, Over-Insurance Tolerance +%.1f%%) [%s].",
                        saved.getCollateralType(), saved.getBusinessSegment(), saved.getRequiredCoveragePercentage(),
                        saved.getOverInsuranceTolerancePct(), saved.getStatus()));
        return saved;
    }

    @Transactional
    public InsuranceCoverageRule approveCoverageRule(String ruleId, String checkerId, String checkerRole) {
        User actor = requireActor();
        boolean isSysAdmin = "SYSADMIN".equalsIgnoreCase(actor.getRole());
        if (!isSysAdmin) {
            assertConfiguredApprover(actor);
        }
        final String effectiveChecker = actor.getUsername();
        InsuranceCoverageRule rule = insuranceCoverageRuleRepository.findById(ruleId)
                .orElseThrow(() -> new IllegalArgumentException("Coverage rule not found: " + ruleId));

        if (!isSysAdmin && effectiveChecker.equalsIgnoreCase(rule.getMakerId())) {
            throw new IllegalStateException("Dual Control Violation: Maker (" + rule.getMakerId() + ") cannot approve their own Credit Policy coverage rule.");
        }

        String now = LocalDateTime.now().toString();
        rule.setStatus("Active");
        rule.setCreditPolicyApproved(true);
        rule.setCheckerId(effectiveChecker);
        rule.setApprovedBy(effectiveChecker);
        rule.setApprovedAt(now);
        rule.setUpdatedAt(now);

        InsuranceCoverageRule saved = insuranceCoverageRuleRepository.save(rule);
        cimsService.logAudit(effectiveChecker, actor.getRole(), "APPROVE_COVERAGE_RULE",
                "InsuranceCoverageRule", saved.getId(), "Status", "Pending Approval", "Active",
                "Approved Credit Policy coverage rule: " + saved.getCollateralType() + " / " + saved.getBusinessSegment());
        return saved;
    }

    @Transactional
    public InsuranceCoverageRule rejectCoverageRule(String ruleId, String checkerId, String checkerRole, String reason) {
        User actor = requireActor();
        assertConfiguredApprover(actor);
        final String effectiveChecker = actor.getUsername();
        InsuranceCoverageRule rule = insuranceCoverageRuleRepository.findById(ruleId)
                .orElseThrow(() -> new IllegalArgumentException("Coverage rule not found: " + ruleId));

        if (effectiveChecker.equalsIgnoreCase(rule.getMakerId())) {
            throw new IllegalStateException("Dual Control Violation: Maker (" + rule.getMakerId() + ") cannot reject their own Credit Policy coverage rule.");
        }

        String now = LocalDateTime.now().toString();
        rule.setStatus("Rejected");
        rule.setCreditPolicyApproved(false);
        rule.setCheckerId(effectiveChecker);
        rule.setUpdatedAt(now);

        InsuranceCoverageRule saved = insuranceCoverageRuleRepository.save(rule);
        cimsService.logAudit(effectiveChecker, actor.getRole(), "REJECT_COVERAGE_RULE",
                "InsuranceCoverageRule", saved.getId(), "Status", "Pending Approval", "Rejected",
                "Rejected Credit Policy coverage rule: " + (reason != null ? reason : "Rejected by checker"));
        return saved;
    }

    @Transactional
    public InsuranceCoverageRule toggleRuleStatus(String id, String userId, String userRole) {
        User actor = requireActor();
        final String effectiveUser = actor.getUsername();
        InsuranceCoverageRule rule = insuranceCoverageRuleRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Coverage rule not found: " + id));

        String oldStatus = rule.getStatus();
        String newStatus = "Active".equalsIgnoreCase(oldStatus) ? "Inactive" : "Active";
        if ("Active".equalsIgnoreCase(newStatus)) {
            boolean isSysAdmin = "SYSADMIN".equalsIgnoreCase(actor.getRole());
            if (!isSysAdmin) {
                assertConfiguredApprover(actor);
                if (effectiveUser.equalsIgnoreCase(rule.getMakerId())) {
                    throw new IllegalStateException("Dual Control Violation: Maker cannot activate their own Credit Policy coverage rule.");
                }
            }
            rule.setCreditPolicyApproved(true);
            rule.setCheckerId(effectiveUser);
            rule.setApprovedBy(effectiveUser);
            rule.setApprovedAt(LocalDateTime.now().toString());
        } else {
            rule.setCreditPolicyApproved(false);
        }
        rule.setStatus(newStatus);
        rule.setUpdatedAt(LocalDateTime.now().toString());
        InsuranceCoverageRule saved = insuranceCoverageRuleRepository.save(rule);

        cimsService.logAudit(effectiveUser, actor.getRole(), "TOGGLE_RULE_STATUS",
                "InsuranceCoverageRule", saved.getId(), "Status", oldStatus, newStatus,
                "Toggled coverage rule status to " + newStatus);
        return saved;
    }
}
