package com.bank.cims.service;

import com.bank.cims.dto.OwnershipDocumentSummaryDto;
import com.bank.cims.dto.PolicyPreValidationResultDto;
import com.bank.cims.dto.ValidationCheckItemDto;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class ValidationService {
    @Autowired private ApprovedInsurerRepository approvedInsurerRepository;
    @Autowired private InsurancePolicyRepository insurancePolicyRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private LoanAccountRepository loanAccountRepository;
    @Autowired private LoanCollateralLinkRepository loanCollateralLinkRepository;
    @Autowired private CollateralOwnerRepository collateralOwnerRepository;
    @Autowired private OwnershipDocumentRepository ownershipDocumentRepository;
    @Autowired private MandatoryDocumentRuleRepository mandatoryDocumentRuleRepository;
    @Autowired private CimsExceptionRepository cimsExceptionRepository;
    @Autowired(required = false) private InsuranceExceptionRepository insuranceExceptionRepository;
    @Autowired private CollateralTaxonomyRepository collateralTaxonomyRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private ConfigurationService configurationService;
    @Autowired @org.springframework.context.annotation.Lazy private EffectiveInsuranceService effectiveInsuranceService;
    @Autowired private BranchRepository branchRepository;
    @Autowired private BusinessSegmentRepository businessSegmentRepository;
    @Autowired @org.springframework.context.annotation.Lazy private FirstDegreeSecondDegreeService firstDegreeSecondDegreeService;
    @Autowired @org.springframework.context.annotation.Lazy private InsuranceCoverageRuleService insuranceCoverageRuleService;
    @Autowired @org.springframework.context.annotation.Lazy private InsuranceRequirementService insuranceRequirementService;
    @Autowired(required = false) @org.springframework.context.annotation.Lazy private PolicyCollateralAllocationService policyCollateralAllocationService;
    @Autowired(required = false) @org.springframework.context.annotation.Lazy private AuthorizationScopeService authorizationScopeService;

    private void ensurePolicyAllocationsLoaded(InsurancePolicy policy) {
        if (policy != null
                && (policy.getCollateralAllocations() == null || policy.getCollateralAllocations().isEmpty())
                && policyCollateralAllocationService != null
                && policy.getId() != null && !policy.getId().isBlank()) {
            policyCollateralAllocationService.populateAllocations(List.of(policy));
        }
    }

    public void validatePolicy(InsurancePolicy policy) {
        ensurePolicyAllocationsLoaded(policy);
        validateBasicPolicy(policy);
        validateDuplicatePolicy(policy);
        validateOverInsuranceToleranceForPolicy(policy, true);
    }

    public void validatePolicyForAmendment(InsurancePolicy policy) {
        ensurePolicyAllocationsLoaded(policy);
        validateBasicPolicy(policy);
        validateDuplicatePolicy(policy);
        validateOverInsuranceToleranceForPolicy(policy, false);
    }

    public void validatePolicyForActivation(InsurancePolicy policy) {
        validatePolicyForActivation(policy, false);
    }

    public void validatePolicyForActivation(InsurancePolicy policy, boolean isAmendment) {
        ensurePolicyAllocationsLoaded(policy);
        validateBasicPolicy(policy);
        if (policy.getCollateralId() == null || policy.getCollateralId().isBlank()) {
            throw new IllegalArgumentException("A collateral must be linked before policy activation.");
        }
        Collateral collateral = collateralRepository.findById(policy.getCollateralId())
            .or(() -> collateralRepository.findByCode(policy.getCollateralId()))
            .orElseThrow(() -> new IllegalArgumentException("Linked collateral was not found: " + policy.getCollateralId()));

        if (policy.getCustomerId() != null && !policy.getCustomerId().isBlank()) {
            boolean custMatches = false;
            if (collateral.getCustomerId() != null &&
                (policy.getCustomerId().equalsIgnoreCase(collateral.getCustomerId()) ||
                 policy.getCustomerId().trim().equalsIgnoreCase(collateral.getCustomerId().trim()))) {
                custMatches = true;
            } else if (collateralOwnerRepository != null) {
                List<CollateralOwner> owners = collateralOwnerRepository.findByCollateralId(collateral.getId());
                custMatches = owners != null && owners.stream().anyMatch(o ->
                        policy.getCustomerId().equalsIgnoreCase(o.getId()) ||
                        (o.getName() != null && o.getName().equalsIgnoreCase(policy.getCustomerId())));
            }
            if (!custMatches) {
                throw new IllegalArgumentException("Customer mismatch: Policy customer '" + policy.getCustomerId() +
                        "' does not match collateral owner/borrower '" + collateral.getCustomerId() + "'.");
            }
        }

        if (configurationService.isApprovedInsurerRequired()) {
            if (policy.getInsurerName() == null || policy.getInsurerName().isBlank()) {
                throw new IllegalArgumentException("Approved insurer is mandatory.");
            }
            String pIns = policy.getInsurerName().trim().toLowerCase();
            boolean approved = approvedInsurerRepository.findByNameIgnoreCase(policy.getInsurerName().trim())
                .map(ApprovedInsurer::isActive)
                .orElseGet(() -> approvedInsurerRepository.findAll().stream().anyMatch(i ->
                    i.isActive() && (
                        i.getName().equalsIgnoreCase(policy.getInsurerName().trim()) ||
                        pIns.contains(i.getName().toLowerCase().replace(" company", "").replace(" s.c.", "").replace(" plc", "").trim()) ||
                        i.getName().toLowerCase().contains(pIns.replace(" company", "").replace(" s.c.", "").replace(" plc", "").trim())
                    )
                ));
            if (!approved) {
                throw new IllegalArgumentException("Insurer '" + policy.getInsurerName() + "' is not an active approved insurer.");
            }
        }

        // Validate taxonomy mandatory coverage type if configured in SysAdmin
        if (effectiveInsuranceService != null) {
            String mandatoryCoverage = effectiveInsuranceService.getMandatoryCoverageType(collateral.getCategory(), collateral.getType());
            if (mandatoryCoverage != null && !mandatoryCoverage.isBlank()) {
                if (policy.getCoverageType() == null || policy.getCoverageType().isBlank()) {
                    throw new IllegalArgumentException("Coverage type is mandatory. Collateral taxonomy mandates coverage: " + mandatoryCoverage);
                }
                if (!isCoverageTypeCompatible(policy.getCoverageType(), mandatoryCoverage)) {
                    throw new IllegalArgumentException(String.format(
                        "Policy coverage type '%s' does not satisfy the mandatory coverage type '%s' configured for collateral category '%s' / type '%s'.",
                        policy.getCoverageType(), mandatoryCoverage, collateral.getCategory(), collateral.getType()));
                }
            }
        }

        validateDuplicatePolicy(policy);
        validateCoverage(policy, collateral, !isAmendment);
        validateOverInsuranceToleranceForPolicy(policy, !isAmendment);
        validatePolicyTerm(policy, collateral);
        validateMandatoryPolicyDocuments(policy, isAmendment);
    }

    public void validateCollateral(Collateral collateral) {
        validateCollateralForActivation(collateral);
    }

    public void validateCollateralBasicData(Collateral collateral) {
        if (collateral == null) throw new IllegalArgumentException("Collateral is required.");
        if (collateral.getValuationAmount() <= 0) throw new IllegalArgumentException("Collateral valuation amount must be greater than zero.");
        if (collateral.getCode() == null || collateral.getCode().isBlank()) throw new IllegalArgumentException("Collateral code is mandatory.");
        if (collateral.getCategory() == null || collateral.getCategory().isBlank()) throw new IllegalArgumentException("Collateral category is mandatory.");
        if (collateral.getCurrency() == null || collateral.getCurrency().isBlank()) throw new IllegalArgumentException("Collateral currency is mandatory.");
        
        // Ensure owning branch is active
        if (collateral.getBranch() != null && !collateral.getBranch().isBlank() && branchRepository != null) {
            branchRepository.findAll().stream()
                .filter(b -> b.getName().equalsIgnoreCase(collateral.getBranch().trim()) || b.getCode().equalsIgnoreCase(collateral.getBranch().trim()))
                .findFirst()
                .ifPresent(b -> {
                    if (!b.isActive()) throw new IllegalArgumentException("Cannot activate collateral under inactive branch: " + b.getName());
                });
        }
        
        // Ensure owning business segment is active (normalize retired V69 flat IFB label and canonicalize aliases)
        if (collateral.getOwningSegment() != null && !collateral.getOwningSegment().isBlank() && businessSegmentRepository != null) {
            String rawSeg = collateral.getOwningSegment().trim();
            String segUpper = rawSeg.toUpperCase(Locale.ROOT);
            if ("IFB".equals(segUpper) || "SEG-4".equals(segUpper) || segUpper.contains("INTEREST-FREE") || segUpper.contains("INTEREST FREE")) {
                if (collateral.getBankingType() == null || collateral.getBankingType().isBlank()
                        || "CONVENTIONAL".equalsIgnoreCase(collateral.getBankingType())) {
                    collateral.setBankingType("IFB");
                }
                List<BusinessSegment> allSegs = businessSegmentRepository.findAll();
                rawSeg = allSegs.stream()
                        .filter(s -> s.isActive() && "Corporate Banking".equalsIgnoreCase(s.getName()))
                        .map(BusinessSegment::getName)
                        .findFirst()
                        .orElseGet(() -> allSegs.stream()
                                .filter(BusinessSegment::isActive)
                                .map(BusinessSegment::getName)
                                .findFirst()
                                .orElse("Corporate Banking"));
                collateral.setOwningSegment(rawSeg);
            } else {
                String canonical = com.bank.cims.service.cbs.CbsMapper.resolveBusinessSegment(rawSeg);
                if (canonical != null && !canonical.isBlank()) {
                    collateral.setOwningSegment(canonical);
                }
            }
            resolveAndValidateActiveBusinessSegment(collateral);
        }

        validateTaxonomy(collateral);
        validateDuplicateCollateral(collateral);
        validateHaircutRange(collateral);
        validateValuationDateNotAfterRegistration(collateral);
        validateOwnership(collateral);
        validateCollateralDegree(collateral);
        validateCollateralRequiredInformation(collateral);
    }

    public void validateHaircutRange(Collateral collateral) {
        if (collateral == null) return;
        double hc = collateral.getHaircut();
        if (Double.isNaN(hc) || Double.isInfinite(hc) || hc < 0.0 || hc > 100.0) {
            throw new IllegalArgumentException(String.format(Locale.ROOT,
                    "Haircut percentage must be between 0%% and 100%% (provided: %.2f%%).", hc));
        }
    }

    public LocalDate resolveCollateralRegistrationDate(Collateral collateral) {
        if (collateral != null && collateral.getMakerDtStamp() != null && collateral.getMakerDtStamp().trim().length() >= 10) {
            try {
                return LocalDate.parse(collateral.getMakerDtStamp().trim().substring(0, 10));
            } catch (Exception ignored) {}
        }
        return LocalDate.now();
    }

    public void validateValuationDateNotAfterRegistration(Collateral collateral) {
        if (collateral == null || collateral.getValuationDate() == null || collateral.getValuationDate().isBlank()) {
            return;
        }
        LocalDate valDate = parseDate(collateral.getValuationDate(), "valuation date");
        LocalDate regDate = resolveCollateralRegistrationDate(collateral);
        if (valDate.isAfter(regDate)) {
            throw new IllegalArgumentException(String.format(Locale.ROOT,
                    "Valuation date (%s) cannot be later than the collateral registration date (%s).",
                    valDate, regDate));
        }
    }

    public void validateCollateralForActivation(Collateral collateral) {
        validateCollateralBasicData(collateral);
        if (configurationService.areMandatoryDocumentRulesEnabled()) {
            validateMandatoryDocuments(collateral);
        }
    }

    public void validateOwnership(Collateral collateral) {
        validateOwnership(collateral, null);
    }

    public void validateOwnership(Collateral collateral, List<Map<String, Object>> attachedExceptions) {
        if (collateral == null) throw new IllegalArgumentException("Collateral is required.");
        String ownerType = collateral.getOwnerType();
        if (ownerType == null || ownerType.isBlank()) {
            throw new IllegalArgumentException("Collateral ownership type is mandatory. Must be 'Borrower-owned', 'Third-party-owned', or 'Jointly-owned'.");
        }

        List<CollateralOwner> owners = collateral.getOwners();

        if ("Third-party-owned".equalsIgnoreCase(ownerType)) {
            validateThirdPartyOwnership(collateral, attachedExceptions);
        } else if ("Jointly-owned".equalsIgnoreCase(ownerType) || "Joint".equalsIgnoreCase(ownerType)) {
            if ((owners == null || owners.isEmpty()) && collateralOwnerRepository != null) {
                if (collateral.getId() != null) {
                    owners = collateralOwnerRepository.findByCollateralId(collateral.getId());
                }
                if ((owners == null || owners.isEmpty()) && collateral.getCode() != null) {
                    owners = collateralOwnerRepository.findByCollateralId(collateral.getCode());
                }
            }
            if (owners == null || owners.isEmpty()) {
                throw new IllegalArgumentException("Jointly-owned collateral requires at least two legal owner records.");
            }
            validateJointOwnership(owners);
        } else {
            // Borrower-owned
            if (owners != null && !owners.isEmpty()) {
                double total = 0;
                for (CollateralOwner o : owners) {
                    if (o.getStatus() == null || "Active".equalsIgnoreCase(o.getStatus())) {
                        if (o.getPercentage() <= 0 || o.getPercentage() > 100.0) {
                            throw new IllegalArgumentException("Ownership percentage for owner '" + o.getName() + "' must be greater than 0% and not exceed 100%.");
                        }
                        total += o.getPercentage();
                    }
                }
                if (total > 100.01) {
                    throw new IllegalArgumentException(String.format(Locale.ROOT,
                            "Borrower-owned collateral ownership validation failed: Combined ownership percentages sum to %.2f%%, which exceeds 100.00%%.", total));
                }
                if (Math.abs(total - 100.0) > 0.01) {
                    throw new IllegalArgumentException(String.format(Locale.ROOT,
                            "Borrower-owned collateral ownership validation failed: Active ownership percentages sum to %.2f%%, but must equal exactly 100.00%%.", total));
                }
            }
        }
    }

    public void validateThirdPartyOwnership(Collateral collateral) {
        validateThirdPartyOwnership(collateral, null);
    }

    public void validateThirdPartyOwnership(Collateral collateral, List<Map<String, Object>> attachedExceptions) {
        if (collateral == null) throw new IllegalArgumentException("Collateral is required.");
        List<CollateralOwner> owners = collateral.getOwners();
        if ((owners == null || owners.isEmpty()) && collateralOwnerRepository != null) {
            owners = collateralOwnerRepository.findByCollateralId(collateral.getId());
            if ((owners == null || owners.isEmpty()) && collateral.getCode() != null) {
                owners = collateralOwnerRepository.findByCollateralId(collateral.getCode());
            }
        }
        if (owners == null || owners.isEmpty()) {
            throw new IllegalArgumentException("Third-party collateral validation failed: At least one legal owner record is mandatory. No owner records provided.");
        }

        List<CollateralOwner> activeOwners = owners.stream()
                .filter(o -> o.getStatus() == null || "Active".equalsIgnoreCase(o.getStatus()))
                .toList();

        if (activeOwners.isEmpty()) {
            throw new IllegalArgumentException("Third-party collateral validation failed: At least one active legal owner is required.");
        }

        double totalPct = 0;
        for (int i = 0; i < activeOwners.size(); i++) {
            CollateralOwner o = activeOwners.get(i);
            String ownerName = o.getName() != null ? o.getName().trim() : "";
            if (ownerName.isBlank() || "Third-Party Owner".equalsIgnoreCase(ownerName) || "Borrower".equalsIgnoreCase(ownerName)) {
                throw new IllegalArgumentException(String.format(
                        "Third-party collateral validation failed: Legal owner #%d must have a valid legal name (placeholder '%s' is not allowed).", i + 1, ownerName));
            }

            String oType = o.getOwnerType() != null ? o.getOwnerType().trim() : "Individual";
            boolean isIndividual = oType.equalsIgnoreCase("Individual");
            boolean isBusiness = oType.equalsIgnoreCase("Business Organization") || oType.equalsIgnoreCase("Corporate");

            String idNum = o.getIdNumber() != null ? o.getIdNumber().trim() : "";
            String busReg = o.getBusinessRegNo() != null ? o.getBusinessRegNo().trim() : "";
            String tin = o.getTin() != null ? o.getTin().trim() : "";

            if (isIndividual && idNum.isBlank() && tin.isBlank()) {
                if (!"Verified".equalsIgnoreCase(o.getVerificationStatus())) {
                    throw new IllegalArgumentException(String.format(
                            "Third-party collateral validation failed: Individual legal owner '%s' must have National ID, Passport, or TIN.", ownerName));
                }
            } else if (isBusiness && busReg.isBlank() && tin.isBlank()) {
                if (!"Verified".equalsIgnoreCase(o.getVerificationStatus())) {
                    throw new IllegalArgumentException(String.format(
                            "Third-party collateral validation failed: Business legal owner '%s' must have Business Registration Number or TIN.", ownerName));
                }
            } else if (idNum.isBlank() && busReg.isBlank() && tin.isBlank() && !"Verified".equalsIgnoreCase(o.getVerificationStatus())) {
                throw new IllegalArgumentException(String.format(
                        "Third-party collateral validation failed: Legal owner '%s' must have valid identification.", ownerName));
            }

            // Explicit relationship to borrower
            String rel = o.getRelationshipToBorrower() != null ? o.getRelationshipToBorrower().trim() : "";
            String fallbackRel = o.getRelationship() != null ? o.getRelationship().trim() : "";
            if (fallbackRel.equalsIgnoreCase("Borrower") || fallbackRel.toLowerCase().contains("third-party") || fallbackRel.toLowerCase().contains("third party")) {
                fallbackRel = "";
            }
            if ((rel.isBlank() || "Borrower".equalsIgnoreCase(rel)) && !fallbackRel.isBlank()) {
                rel = fallbackRel;
            }
            if ((rel.isBlank() || "Borrower".equalsIgnoreCase(rel)) && ownerName.toLowerCase().contains("guarantor")) {
                rel = "Guarantor";
            }
            if (rel.isBlank()) {
                throw new IllegalArgumentException(String.format(
                        "Third-party collateral validation failed: Legal owner '%s' must have an explicitly specified relationship to borrower (cannot be blank).", ownerName));
            }
            String relLower = rel.toLowerCase();
            boolean recognized = relLower.contains("shareholder") ||
                                 relLower.contains("parent") ||
                                 relLower.contains("director") ||
                                 relLower.contains("guarantor") ||
                                 relLower.contains("spouse") ||
                                 relLower.contains("family") ||
                                 relLower.contains("partner") ||
                                 relLower.contains("pledgor") ||
                                 relLower.contains("other");
            if (!recognized) {
                throw new IllegalArgumentException(String.format(
                        "Third-party collateral validation failed: Legal owner '%s' relationship '%s' is not a permitted relationship category. Documented categories: Shareholder, Parent Company, Director, Guarantor, Spouse, Family Member, Business Partner, Other.", ownerName, rel));
            }

            // Consent and pledge reference
            String consent = o.getConsentInfo() != null ? o.getConsentInfo().trim() : "";
            String pledgeRef = o.getPledgeAgreementRef() != null ? o.getPledgeAgreementRef().trim() : "";
            if (consent.isBlank() && pledgeRef.isBlank()) {
                if ("Verified".equalsIgnoreCase(o.getVerificationStatus())) {
                    consent = "Verified Guarantee & Consent";
                } else {
                    throw new IllegalArgumentException(String.format(
                            "Third-party collateral validation failed: Legal owner '%s' must provide consent details or pledge agreement reference.", ownerName));
                }
            }

            if (o.getPercentage() <= 0 || o.getPercentage() > 100.0) {
                throw new IllegalArgumentException(String.format(
                        "Third-party collateral validation failed: Legal owner '%s' ownership percentage must be greater than 0%% and not exceed 100%%.", ownerName));
            }
            totalPct += o.getPercentage();
        }

        if (totalPct > 100.01) {
            throw new IllegalArgumentException(String.format(Locale.ROOT,
                    "Third-party collateral validation failed: Combined ownership percentages sum to %.2f%%, which exceeds 100.00%%.", totalPct));
        }
        if (Math.abs(totalPct - 100.0) > 0.01) {
            throw new IllegalArgumentException(String.format(Locale.ROOT,
                    "Third-party collateral validation failed: Active ownership percentages sum to %.2f%%, but must equal exactly 100.00%%.", totalPct));
        }

        // Validate mandatory third-party documents
        validateThirdPartyMandatoryDocuments(collateral, attachedExceptions);
    }

    public void validateThirdPartyMandatoryDocuments(Collateral collateral) {
        validateThirdPartyMandatoryDocuments(collateral, null);
    }

    public void validateThirdPartyMandatoryDocuments(Collateral collateral, List<Map<String, Object>> attachedExceptions) {
        if (!configurationService.areMandatoryDocumentRulesEnabled()) return;
        List<OwnershipDocumentSummaryDto> docs = loadCollateralDocSummaries(collateral);
        Set<OwnershipDocumentSummaryDto> attachedDocs = appendAttachedDocSummaries(docs, collateral.getDocuments());

        boolean hasPledge = docs.stream().anyMatch(d ->
                (documentBelongsToCollateral(d, collateral) || attachedDocs.contains(d)) &&
                !"Rejected".equalsIgnoreCase(d.getVerificationStatus()) &&
                !"Archived".equalsIgnoreCase(d.getStatus()) &&
                (d.getExpiryDate() == null || !parseDate(d.getExpiryDate(), "doc expiry").isBefore(LocalDate.now())) &&
                d.hasAuthenticReference(true) &&
                (docTypeMatches("Third-Party Consent and Pledge Agreement", d.getType()) ||
                 docTypeMatches("Third-Party Consent and Pledge Agreement", d.getName()))
        );

        boolean hasConsent = docs.stream().anyMatch(d ->
                (documentBelongsToCollateral(d, collateral) || attachedDocs.contains(d)) &&
                !"Rejected".equalsIgnoreCase(d.getVerificationStatus()) &&
                !"Archived".equalsIgnoreCase(d.getStatus()) &&
                (d.getExpiryDate() == null || !parseDate(d.getExpiryDate(), "doc expiry").isBefore(LocalDate.now())) &&
                d.hasAuthenticReference(true) &&
                (docTypeMatches("Letter of Consent", d.getType()) ||
                 docTypeMatches("Letter of Consent", d.getName()))
        );

        if ((!hasPledge || !hasConsent) && attachedExceptions != null && !attachedExceptions.isEmpty()) {
            boolean hasThirdPartyException = attachedExceptions.stream().anyMatch(ex -> {
                String type = String.valueOf(ex.getOrDefault("type", "")).toLowerCase(Locale.ROOT);
                String req = String.valueOf(ex.getOrDefault("failedRequirement", "")).toLowerCase(Locale.ROOT);
                String docType = String.valueOf(ex.getOrDefault("documentType", "")).toLowerCase(Locale.ROOT);
                String reason = String.valueOf(ex.getOrDefault("reason", "")).trim();
                boolean docMatch = type.contains("missing") || req.contains("consent") || req.contains("pledge") || req.contains("third")
                        || docType.contains("consent") || docType.contains("pledge") || docType.contains("third");
                return docMatch && !reason.isBlank();
            });
            if (hasThirdPartyException) {
                hasPledge = true;
                hasConsent = true;
            }
        }

        List<String> missing = new ArrayList<>();
        if (!hasPledge) missing.add("Third-Party Consent and Pledge Agreement");
        if (!hasConsent) missing.add("Letter of Consent");

        if (!missing.isEmpty()) {
            String colRef = collateral.getCode() != null ? collateral.getCode() : collateral.getId();
            throw new IllegalArgumentException(String.format(
                    "Third-party collateral cannot be activated because the following mandatory documents are missing for %s:\n• %s",
                    colRef, String.join("\n• ", missing)));
        }
    }

    public void validateCustomerIsolation(String customerId, List<String> facilityIds, String collateralId) {
        if (customerId == null || customerId.isBlank()) {
            throw new IllegalArgumentException("Customer identification is required.");
        }

        if (collateralId != null && !collateralId.isBlank()) {
            Collateral col = collateralRepository.findById(collateralId)
                    .or(() -> collateralRepository.findByCode(collateralId)).orElse(null);
            if (col != null && col.getCustomerId() != null && !col.getCustomerId().isBlank()) {
                if (!col.getCustomerId().equalsIgnoreCase(customerId)) {
                    throw new IllegalArgumentException("Customer Isolation Violation: Collateral belongs to customer " 
                            + col.getCustomerId() + ", not " + customerId);
                }
            }
        }

        if (facilityIds != null) {
            for (String facId : facilityIds) {
                if (facId == null || facId.isBlank()) continue;
                LoanAccount fac = loanAccountRepository.findById(facId)
                        .or(() -> loanAccountRepository.findByLoanReference(facId)).orElse(null);
                if (fac != null && fac.getCustomerId() != null && !fac.getCustomerId().isBlank()) {
                    if (!fac.getCustomerId().equalsIgnoreCase(customerId)) {
                        throw new IllegalArgumentException("Customer Isolation Violation: Facility " + fac.getLoanReference() 
                                + " belongs to customer " + fac.getCustomerId() + ", not " + customerId);
                    }
                }
            }
        }
    }

    public void validateAllocationOverflow(double netCollateralValue, List<Double> allocations) {
        double total = 0;
        for (Double alloc : allocations) {
            if (alloc == null || alloc <= 0) {
                throw new IllegalArgumentException("Allocation Rule Violation: Allocation amount must be greater than ETB 0.00.");
            }
            total += alloc;
        }
        if (total > netCollateralValue + 1e-6) {
            double pct = netCollateralValue > 0 ? (total / netCollateralValue) * 100.0 : 0.0;
            double excess = total - netCollateralValue;
            throw new IllegalArgumentException(String.format(Locale.ROOT,
                    "Allocation Overflow: Total allocated security of ETB %,.2f (%.1f%% of capacity, ETB %,.2f excess) exceeds net collateral value (exceeds collateral Net Security Value of ETB %,.2f). Standard allocations are capped at 100.0%%; to allocate more than 100%%, submit a Capacity Overflow Exception with business justification for RM or Branch Manager (BRMGR) approval.",
                    total, pct, excess, netCollateralValue));
        }
    }

    public void validateBorrowerLoanRelationship(Collateral col, LoanAccount loan) {
        if (col == null || loan == null) {
            throw new IllegalArgumentException("Collateral and Loan Account are required for relationship validation.");
        }
        String colCustId = col.getCustomerId();
        String loanCustId = loan.getCustomerId();

        boolean custMatches = false;
        if (colCustId != null && loanCustId != null) {
            if (colCustId.trim().equalsIgnoreCase(loanCustId.trim())) {
                custMatches = true;
            } else {
                Customer colCust = customerRepository.findById(colCustId).or(() -> customerRepository.findFirstByCifIgnoreCase(colCustId)).orElse(null);
                Customer loanCust = customerRepository.findById(loanCustId).or(() -> customerRepository.findFirstByCifIgnoreCase(loanCustId)).orElse(null);
                if (colCust != null && loanCust != null && colCust.getCif() != null && colCust.getCif().equalsIgnoreCase(loanCust.getCif())) {
                    custMatches = true;
                }
            }
        }

        if (!custMatches) {
            // Check if ownership is Third-party-owned to support explicit cross-customer third-party allocation (Section 9)
            if ("Third-party-owned".equalsIgnoreCase(col.getOwnerType())) {
                // Validate third-party legal owner and mandatory consent/pledge documents
                validateThirdPartyOwnership(col);
                // Permitted for third-party collateral when legal ownership & consent are verified
            } else {
                throw new IllegalArgumentException(
                        "Customer Isolation Violation: This facility belongs to another customer and cannot be selected for borrower-owned collateral.");
            }
        } else {
            // If ownership type is Third-party-owned, validate legal owner & consent rules:
            if ("Third-party-owned".equalsIgnoreCase(col.getOwnerType())) {
                validateThirdPartyOwnership(col);
            } else if ("Jointly-owned".equalsIgnoreCase(col.getOwnerType()) || "Joint".equalsIgnoreCase(col.getOwnerType())) {
                List<CollateralOwner> owners = col.getOwners();
                if ((owners == null || owners.isEmpty()) && collateralOwnerRepository != null) {
                    if (col.getId() != null) {
                        owners = collateralOwnerRepository.findByCollateralId(col.getId());
                    }
                    if ((owners == null || owners.isEmpty()) && col.getCode() != null) {
                        owners = collateralOwnerRepository.findByCollateralId(col.getCode());
                    }
                }
                validateJointOwnership(owners);
            }
        }
    }

    public void validateNoDuplicateActiveLink(String collateralId, String loanAccountId, String excludeLinkId) {
        if (collateralId == null || loanAccountId == null) return;
        List<LoanCollateralLink> existing = loanCollateralLinkRepository.findByCollateralIdAndLoanAccountIdAndStatus(
                collateralId, loanAccountId, "Active");
        for (LoanCollateralLink link : existing) {
            if (excludeLinkId == null || !link.getId().equalsIgnoreCase(excludeLinkId)) {
                throw new IllegalArgumentException("This facility is already linked to this collateral.");
            }
        }
    }

    public void validateJointOwnership(List<CollateralOwner> owners) {
        if (owners == null || owners.isEmpty()) {
            throw new IllegalArgumentException("Joint ownership validation failed: At least two owners are required.");
        }
        double activeSum = 0;
        int activeCount = 0;
        for (CollateralOwner o : owners) {
            if (o.getStatus() == null || "Active".equalsIgnoreCase(o.getStatus())) {
                if (o.getPercentage() <= 0 || o.getPercentage() > 100.0) {
                    throw new IllegalArgumentException("Ownership percentage for owner '" + o.getName() + "' must be greater than 0% and not exceed 100%.");
                }
                activeSum += o.getPercentage();
                activeCount++;
            }
        }
        if (activeCount < 2) {
            throw new IllegalArgumentException("Joint ownership validation failed: At least two active owners are required.");
        }
        if (activeSum > 100.01) {
            throw new IllegalArgumentException(String.format(Locale.ROOT,
                    "Joint ownership validation failed: Combined ownership percentages sum to %.2f%%, which exceeds 100.00%%.",
                    activeSum));
        }
        if (Math.abs(activeSum - 100.0) > 0.01) {
            throw new IllegalArgumentException(String.format(Locale.ROOT,
                    "Joint ownership validation failed: Active ownership percentages sum to %.2f%%, but must equal exactly 100.00%%.",
                    activeSum));
        }
    }

    public void validateCollateralRelease(String collateralId) {
        Collateral col = collateralRepository.findById(collateralId)
                .or(() -> collateralRepository.findByCode(collateralId))
                .orElseThrow(() -> new IllegalArgumentException("Collateral not found: " + collateralId));

        List<LoanCollateralLink> links = loanCollateralLinkRepository.findByCollateralId(col.getId());
        for (LoanCollateralLink link : links) {
            if ("Released".equalsIgnoreCase(link.getStatus()) || "Historical".equalsIgnoreCase(link.getStatus())) continue;
            String facId = link.getLoanAccountId() != null ? link.getLoanAccountId() : link.getFacilityId();
            if (facId != null) {
                LoanAccount fac = loanAccountRepository.findById(facId)
                        .or(() -> loanAccountRepository.findByLoanReference(facId)).orElse(null);
                if (fac != null && fac.getOutstandingBalance() > 0 && !"Closed".equalsIgnoreCase(fac.getStatus())) {
                    throw new IllegalArgumentException(String.format(Locale.ROOT,
                            "Collateral cannot be released because it remains linked to Loan %s with an outstanding secured exposure of ETB %,.2f.",
                            fac.getLoanReference(), fac.getOutstandingBalance()));
                }
            }
        }
    }

    private void validateDuplicateCollateral(Collateral collateral) {
        List<Collateral> existing = collateralRepository.findPotentialDuplicatesForCollateral(collateral);
        boolean isSecondDegree = collateral.getCollateralRank() != null && "2nd".equalsIgnoreCase(collateral.getCollateralRank().trim());

        for (Collateral c : existing) {
            if (collateral.getId() != null && collateral.getId().equalsIgnoreCase(c.getId())) continue;
            if (collateral.getCode() != null && collateral.getCode().equalsIgnoreCase(c.getCode())) {
                throw new IllegalArgumentException("Duplicate collateral code: " + collateral.getCode());
            }

            boolean cIsSecondDegree = c.getCollateralRank() != null && "2nd".equalsIgnoreCase(c.getCollateralRank().trim());

            // Check Title Deed match
            boolean titleDeedMatch = collateral.getTitleDeedNumber() != null && !collateral.getTitleDeedNumber().isBlank()
                    && collateral.getTitleDeedNumber().equalsIgnoreCase(c.getTitleDeedNumber());

            // Check Property Cert match
            boolean propertyCertMatch = collateral.getPropertyCertNumber() != null && !collateral.getPropertyCertNumber().isBlank()
                    && collateral.getPropertyCertNumber().equalsIgnoreCase(c.getPropertyCertNumber());

            if (titleDeedMatch || propertyCertMatch) {
                String matchedIdentifier = titleDeedMatch ? ("Title Deed Number '" + collateral.getTitleDeedNumber() + "'")
                        : ("Property Certificate Number '" + collateral.getPropertyCertNumber() + "'");

                if (isSecondDegree) {
                    if (cIsSecondDegree) {
                        throw new IllegalArgumentException("A second-degree charge already exists for this property asset: " + c.getCode() + " (" + matchedIdentifier + ").");
                    }
                    // 2nd degree can legally share property identifier with an existing 1st-degree record (secondary means external)
                    continue;
                } else {
                    // Current collateral is 1st degree (or unranked)
                    if (!cIsSecondDegree) {
                        throw new IllegalArgumentException("Collateral with " + matchedIdentifier + " already exists.");
                    } else {
                        throw new IllegalArgumentException("Collateral with " + matchedIdentifier + " already exists under secondary charge " + c.getCode() + ".");
                    }
                }
            }

            // Check Registration Number
            if (collateral.getRegistrationNumber() != null && !collateral.getRegistrationNumber().isBlank()
                    && collateral.getRegistrationNumber().equalsIgnoreCase(c.getRegistrationNumber())) {
                if (isSecondDegree && !cIsSecondDegree) {
                    continue;
                }
                throw new IllegalArgumentException("Collateral with Registration/VIN Number '" + collateral.getRegistrationNumber() + "' already exists.");
            }

            // Check Vehicle Plate
            if (collateral.getVehiclePlateNumber() != null && !collateral.getVehiclePlateNumber().isBlank()
                    && collateral.getVehiclePlateNumber().equalsIgnoreCase(c.getVehiclePlateNumber())) {
                if (isSecondDegree && !cIsSecondDegree) {
                    continue;
                }
                throw new IllegalArgumentException("Collateral with Vehicle Plate Number '" + collateral.getVehiclePlateNumber() + "' already exists.");
            }

            // Check Vehicle Chassis
            if (collateral.getVehicleChassisNumber() != null && !collateral.getVehicleChassisNumber().isBlank()
                    && collateral.getVehicleChassisNumber().equalsIgnoreCase(c.getVehicleChassisNumber())) {
                if (isSecondDegree && !cIsSecondDegree) {
                    continue;
                }
                throw new IllegalArgumentException("Collateral with Chassis Number '" + collateral.getVehicleChassisNumber() + "' already exists.");
            }
        }
    }

    public void validateCollateralRequiredInformation(Collateral collateral) {
        if (collateral == null) return;
        String cat = collateral.getCategory() != null ? collateral.getCategory().toLowerCase() : "";
        String type = collateral.getType() != null ? collateral.getType().toLowerCase() : "";

        List<CollateralTaxonomy> activeTaxonomies = collateralTaxonomyRepository != null
                ? collateralTaxonomyRepository.findAll().stream().filter(CollateralTaxonomy::isActive).toList()
                : Collections.emptyList();
        CollateralTaxonomyResolver.CollateralFieldProfile profile =
                CollateralTaxonomyResolver.resolveFieldProfile(collateral, activeTaxonomies);

        boolean isImmovable = profile == CollateralTaxonomyResolver.CollateralFieldProfile.BUILDING
                || profile == CollateralTaxonomyResolver.CollateralFieldProfile.LAND;
        boolean isSiteBasedMachinery = profile == CollateralTaxonomyResolver.CollateralFieldProfile.MACHINERY;
        boolean isSiteBasedStock = profile == CollateralTaxonomyResolver.CollateralFieldProfile.WAREHOUSE_RECEIPT
                || cat.contains("stock");
        boolean isVehicle = CollateralTaxonomyResolver.requiresVehicleIdentifiers(profile);

        // 4.1 Collateral Location Validation
        if (isImmovable || isSiteBasedMachinery || isSiteBasedStock) {
            boolean hasLocation = (collateral.getLocationAddress() != null && !collateral.getLocationAddress().isBlank()) ||
                    (collateral.getLocationCity() != null && !collateral.getLocationCity().isBlank()) ||
                    (collateral.getGpsCoordinates() != null && !collateral.getGpsCoordinates().isBlank()) ||
                    (collateral.getZipCode() != null && !collateral.getZipCode().isBlank());
            if (!hasLocation) {
                throw new IllegalArgumentException(String.format(
                        "Collateral Location is mandatory for %s collateral assets (Asset: %s). Location address, city, or coordinates required to match insured risk address.",
                        isImmovable ? "building / property" : (isSiteBasedMachinery ? "site-based machinery" : "site-based stock"),
                        collateral.getCode() != null ? collateral.getCode() : collateral.getId()));
            }
        }

        // GPS Coordinates validation if provided (BRD-04)
        if (collateral.getGpsCoordinates() != null && !collateral.getGpsCoordinates().isBlank()) {
            String gps = collateral.getGpsCoordinates().trim();
            String[] parts = gps.split(",");
            if (parts.length != 2) {
                throw new IllegalArgumentException("Invalid GPS coordinate format: '" + gps + "'. Expected exactly two comma-separated numerical values: 'latitude, longitude'.");
            }
            try {
                double lat = Double.parseDouble(parts[0].trim());
                double lon = Double.parseDouble(parts[1].trim());
                if (lat < -90.0 || lat > 90.0 || lon < -180.0 || lon > 180.0) {
                    throw new IllegalArgumentException("Invalid GPS coordinates range: (" + lat + ", " + lon + "). Latitude must be between -90 and 90, Longitude between -180 and 180.");
                }
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid GPS coordinate format: '" + gps + "'. Numerical latitude and longitude values required.");
            }
        }

        // 4.2 Property Certificate / LHC Number vs Vehicle Identifiers (strictly profile-isolated)
        if (isImmovable) {
            boolean hasLhc = collateral.getLhcNumber() != null && !collateral.getLhcNumber().isBlank();
            boolean hasCert = hasLhc ||
                    (collateral.getPropertyCertNumber() != null && !collateral.getPropertyCertNumber().isBlank()) ||
                    (collateral.getTitleDeedNumber() != null && !collateral.getTitleDeedNumber().isBlank()) ||
                    (collateral.getRegistrationNumber() != null && !collateral.getRegistrationNumber().isBlank());
            if (!hasCert) {
                throw new IllegalArgumentException(String.format(
                        "Property certificate number or title deed registration number is mandatory (including LHC number) for building / property collateral %s for unique identification and land authority verification (BR-16).",
                        collateral.getCode() != null ? collateral.getCode() : collateral.getId()));
            }
            if ("CIMS_WIZARD".equalsIgnoreCase(collateral.getIdentifierSource())
                    && profile == CollateralTaxonomyResolver.CollateralFieldProfile.BUILDING
                    && !hasLhc) {
                throw new IllegalArgumentException(String.format(
                        "LHC Number is mandatory for building / property collateral %s before submission.",
                        collateral.getCode() != null ? collateral.getCode() : collateral.getId()));
            }
        } else if (isVehicle) {
            boolean hasVehId = (collateral.getVehiclePlateNumber() != null && !collateral.getVehiclePlateNumber().isBlank()) ||
                    (collateral.getVehicleChassisNumber() != null && !collateral.getVehicleChassisNumber().isBlank()) ||
                    (collateral.getRegistrationNumber() != null && !collateral.getRegistrationNumber().isBlank());
            if (!hasVehId) {
                throw new IllegalArgumentException(String.format(
                        "Vehicle plate, chassis, or registration number is mandatory for vehicle collateral %s.",
                        collateral.getCode() != null ? collateral.getCode() : collateral.getId()));
            }
        }

        // 4.2b TIN requirement for Livestock / Farm Products (Credit Policy Requirement)
        boolean isLivestockOrFarm = profile == CollateralTaxonomyResolver.CollateralFieldProfile.LIVESTOCK
                || (profile == CollateralTaxonomyResolver.CollateralFieldProfile.FARM_PRODUCT && !cat.contains("coffee") && !type.contains("coffee"))
                || cat.contains("livestock") || type.contains("livestock") || cat.contains("agricultural") || type.contains("agricultural") || cat.contains("farm") || type.contains("farm");
        if (isLivestockOrFarm) {
            boolean hasTin = false;
            if (collateral.getCustomerId() != null && customerRepository != null) {
                Customer cust = customerRepository.findById(collateral.getCustomerId())
                        .or(() -> customerRepository.findFirstByCifIgnoreCase(collateral.getCustomerId()))
                        .orElse(null);
                if (cust != null && cust.getTaxIdNo() != null && !cust.getTaxIdNo().trim().isBlank()) {
                    hasTin = true;
                }
            }
            if (!hasTin && collateral.getOwners() != null) {
                for (CollateralOwner o : collateral.getOwners()) {
                    if (o.getTin() != null && !o.getTin().trim().isBlank()) {
                        hasTin = true;
                        break;
                    }
                }
            }
            if (!hasTin) {
                throw new IllegalArgumentException(String.format(
                        "Tax Identification Number (TIN) is mandatory for %s collateral assets (Asset: %s) per Credit Policy.",
                        cat.contains("livestock") || type.contains("livestock") ? "Livestock" : "Agricultural / Farm Product",
                        collateral.getCode() != null ? collateral.getCode() : collateral.getId()));
            }
        }

        // 4.2c Livestock Subtype Registration Fields (Ear tag optional; validate & auto-calc range count)
        boolean isLivestock = profile == CollateralTaxonomyResolver.CollateralFieldProfile.LIVESTOCK;
        if (isLivestock) {
            String tagSpec = collateral.getLivestockTagNumber() != null ? collateral.getLivestockTagNumber().trim() : "";
            if (!tagSpec.isBlank()) {
                Integer rangeHeadcount = parseLivestockTagRangeCount(tagSpec);
                if (rangeHeadcount != null) {
                    collateral.setLivestockQuantity(rangeHeadcount);
                }
            }
        }

        // 4.2d Farm Products / Crop (strictly FARM_PRODUCT — never Merchant/Inventory)
        boolean isFarmProduct = (profile == CollateralTaxonomyResolver.CollateralFieldProfile.FARM_PRODUCT
                && (cat.contains("farm") || type.contains("farm") || cat.contains("crop") || type.contains("crop")))
                && !isLivestock;
        if (isFarmProduct) {
            boolean hasHoldingOrReceipt = (collateral.getFarmLandHoldingCert() != null && !collateral.getFarmLandHoldingCert().isBlank())
                    || (collateral.getWarehouseReceiptNumber() != null && !collateral.getWarehouseReceiptNumber().isBlank())
                    || (collateral.getRegistrationNumber() != null && !collateral.getRegistrationNumber().isBlank());
            if (!hasHoldingOrReceipt) {
                throw new IllegalArgumentException(String.format(
                        "Land holding certificate number or warehouse receipt number is mandatory for farm products/commodity collateral %s.",
                        collateral.getCode() != null ? collateral.getCode() : collateral.getId()));
            }
        }

        // 4.2e Warehouse Receipt Subtype
        boolean isWarehouseReceipt = profile == CollateralTaxonomyResolver.CollateralFieldProfile.WAREHOUSE_RECEIPT
                || ((collateral.getWarehouseReceiptNumber() != null && !collateral.getWarehouseReceiptNumber().isBlank()) && (type.contains("warehouse") || cat.contains("warehouse")));
        if (isWarehouseReceipt) {
            if (collateral.getWarehouseReceiptNumber() == null || collateral.getWarehouseReceiptNumber().isBlank()) {
                throw new IllegalArgumentException("Warehouse receipt number is mandatory for warehouse receipt collateral " + (collateral.getCode() != null ? collateral.getCode() : collateral.getId()) + ".");
            }
            if (collateral.getWarehouseName() == null || collateral.getWarehouseName().isBlank()) {
                throw new IllegalArgumentException("Warehouse operator name is mandatory for warehouse receipt collateral " + (collateral.getCode() != null ? collateral.getCode() : collateral.getId()) + ".");
            }
        }

        // 4.2f Intellectual Property / Intangible Assets
        boolean isIp = profile == CollateralTaxonomyResolver.CollateralFieldProfile.INTELLECTUAL_PROPERTY;
        if (isIp) {
            boolean hasIpReg = (collateral.getIpRegistrationNumber() != null && !collateral.getIpRegistrationNumber().isBlank())
                    || (collateral.getRegistrationNumber() != null && !collateral.getRegistrationNumber().isBlank());
            if (!hasIpReg) {
                throw new IllegalArgumentException(String.format(
                        "Intellectual Property Authority (EIPA) registration certificate number is mandatory for IP/intangible asset %s.",
                        collateral.getCode() != null ? collateral.getCode() : collateral.getId()));
            }
        }

        // 4.2g Guarantees (Corporate or Personal)
        boolean isGuarantee = profile == CollateralTaxonomyResolver.CollateralFieldProfile.GUARANTEE;
        if (isGuarantee) {
            boolean hasGuarantor = (collateral.getGuarantorName() != null && !collateral.getGuarantorName().isBlank())
                    || (collateral.getDescription() != null && !collateral.getDescription().isBlank());
            if (!hasGuarantor) {
                throw new IllegalArgumentException(String.format(
                        "Guarantor name is mandatory for guarantee collateral %s.",
                        collateral.getCode() != null ? collateral.getCode() : collateral.getId()));
            }
            boolean isCorporate = type.contains("corporate");
            if (isCorporate) {
                boolean hasBoardRes = (collateral.getBoardResolutionRef() != null && !collateral.getBoardResolutionRef().isBlank())
                        || (collateral.getRegistrationNumber() != null && !collateral.getRegistrationNumber().isBlank());
                if (!hasBoardRes) {
                    throw new IllegalArgumentException(String.format(
                            "Board resolution / power of attorney reference is mandatory for corporate guarantee %s.",
                            collateral.getCode() != null ? collateral.getCode() : collateral.getId()));
                }
            }
        }

        // 4.3 Construction Completion Information (Strictly BUILDING profile only)
        if (CollateralTaxonomyResolver.supportsUnderConstruction(profile) && collateral.isUnderConstruction()) {
            Double completed = collateral.getConstructionCompletionPct();
            Double remaining = collateral.getConstructionRemainingPct();

            if (completed == null || completed < 0 || completed > 100) {
                throw new IllegalArgumentException("Percentage of work completed is mandatory for collateral marked Under Construction, and must be between 0% and 100%.");
            }
            if (remaining == null || remaining < 0 || remaining > 100) {
                throw new IllegalArgumentException("Percentage of work remaining is mandatory for collateral marked Under Construction, and must be between 0% and 100%.");
            }
            if (Math.abs((completed + remaining) - 100.0) > 0.01) {
                throw new IllegalArgumentException(String.format(Locale.ROOT,
                        "Construction progress inconsistency: Completed (%.1f%%) and Remaining (%.1f%%) must sum to exactly 100.0%%.",
                        completed, remaining));
            }
            if (collateral.getConstructionInspectionDate() == null || collateral.getConstructionInspectionDate().isBlank()) {
                throw new IllegalArgumentException("Engineering inspection date is mandatory for collateral marked Under Construction.");
            }
            if (collateral.getExpectedCompletionDate() == null || collateral.getExpectedCompletionDate().isBlank()) {
                throw new IllegalArgumentException("Expected completion date is mandatory for collateral marked Under Construction.");
            }
        }

        // 4.5 Bank-Assessed Value
        if (collateral.getValuationAmount() <= 0) {
            throw new IllegalArgumentException("Bank-assessed value is mandatory and must be greater than zero.");
        }
    }

    private void validateBasicPolicy(InsurancePolicy policy) {
        if (policy == null) throw new IllegalArgumentException("Insurance policy is required.");
        if (policy.getPolicyNumber() == null || policy.getPolicyNumber().isBlank()) throw new IllegalArgumentException("Policy number is mandatory.");
        if (policy.getInsuredAmount() <= 0) throw new IllegalArgumentException("Insured amount must be greater than zero.");
        if (policy.getPremium() <= 0) throw new IllegalArgumentException("Policy premium must be greater than zero.");
        if (policy.getEffectiveDate() == null || policy.getEffectiveDate().isBlank() || policy.getExpiryDate() == null || policy.getExpiryDate().isBlank()) {
            throw new IllegalArgumentException("Effective date and expiry date are mandatory.");
        }
        LocalDate eff=parseDate(policy.getEffectiveDate(),"effective date");
        LocalDate exp=parseDate(policy.getExpiryDate(),"expiry date");
        if (!exp.isAfter(eff)) throw new IllegalArgumentException("Policy expiry date must be after the effective date.");
        if (exp.isBefore(LocalDate.now())) throw new IllegalArgumentException("Expired policies cannot be registered/activated.");
        long days = ChronoUnit.DAYS.between(eff, exp);
        int maxDays = configurationService.getMaximumPolicyValidityDays();
        if (days > maxDays) {
            throw new IllegalArgumentException(String.format(Locale.ROOT,
                    "Insurance coverage period cannot exceed %d days (actual: %d days between %s and %s).", maxDays, days, eff, exp));
        }
    }

    private boolean isInactiveOrHistoricalPolicyStatus(String status) {
        if (status == null || status.isBlank()) return false;
        String s = status.trim();
        return "Cancelled".equalsIgnoreCase(s)
                || "Closed".equalsIgnoreCase(s)
                || "Rejected".equalsIgnoreCase(s)
                || "Renewed".equalsIgnoreCase(s)
                || "Replaced".equalsIgnoreCase(s);
    }

    private boolean isRenewalOrReplacementOf(InsurancePolicy candidate, InsurancePolicy other) {
        if (candidate == null || other == null) return false;
        return matchesPolicyRef(candidate.getRenewedFromPolicyId(), other)
                || matchesPolicyRef(candidate.getReplacesPolicyId(), other)
                || matchesPolicyRef(candidate.getPreviousPolicyId(), other)
                || matchesPolicyRef(other.getRenewedFromPolicyId(), candidate)
                || matchesPolicyRef(other.getReplacesPolicyId(), candidate)
                || matchesPolicyRef(other.getPreviousPolicyId(), candidate);
    }

    private void validateDuplicatePolicy(InsurancePolicy policy) {
        String incomingNumber = policy.getPolicyNumber() != null ? policy.getPolicyNumber().trim() : "";
        if (!incomingNumber.isBlank()) {
            for (InsurancePolicy p : insurancePolicyRepository.findAllByPolicyNumberTrimmedIgnoreCase(incomingNumber)) {
                if (policy.getId() != null && policy.getId().equalsIgnoreCase(p.getId())) continue;
                if (isRenewalOrReplacementOf(policy, p)) continue;
                if (isInactiveOrHistoricalPolicyStatus(p.getStatus())) continue;
                throw new IllegalArgumentException("Duplicate insurance policy number: " + policy.getPolicyNumber());
            }
        }
        String polColId = policy.getCollateralId() != null ? policy.getCollateralId().trim() : "";
        if (polColId.isBlank()) return;
        List<InsurancePolicy> existing = insurancePolicyRepository.findByCollateralId(polColId);
        for (InsurancePolicy p : existing) {
            if (policy.getId() != null && policy.getId().equalsIgnoreCase(p.getId())) continue;
            // If this is a renewal or replacement of policy 'p' (or vice versa), skip duplicate check with p
            if (policy.getRenewedFromPolicyId() != null && (policy.getRenewedFromPolicyId().equalsIgnoreCase(p.getId()) || policy.getRenewedFromPolicyId().equalsIgnoreCase(p.getPolicyNumber()))) {
                continue;
            }
            if (policy.getReplacesPolicyId() != null && (policy.getReplacesPolicyId().equalsIgnoreCase(p.getId()) || policy.getReplacesPolicyId().equalsIgnoreCase(p.getPolicyNumber()))) {
                continue;
            }
            if (p.getRenewedFromPolicyId() != null && (p.getRenewedFromPolicyId().equalsIgnoreCase(policy.getId()) || p.getRenewedFromPolicyId().equalsIgnoreCase(policy.getPolicyNumber()))) {
                continue;
            }
            if (p.getReplacesPolicyId() != null && (p.getReplacesPolicyId().equalsIgnoreCase(policy.getId()) || p.getReplacesPolicyId().equalsIgnoreCase(policy.getPolicyNumber()))) {
                continue;
            }
            // Ignore historical or inactive policy states
            if ("Cancelled".equalsIgnoreCase(p.getStatus()) || "Closed".equalsIgnoreCase(p.getStatus()) ||
                "Rejected".equalsIgnoreCase(p.getStatus()) || "Renewed".equalsIgnoreCase(p.getStatus()) ||
                "Replaced".equalsIgnoreCase(p.getStatus())) {
                continue;
            }
            // Allow multiple distinct policies for the same CIF across different collaterals,
            // assets, insurers, or layered insurance arrangements; only block exact identical
            // accidental submissions when collateral, insurer, coverage, term, and insured sum all match.
            String pColId = p.getCollateralId() != null ? p.getCollateralId().trim() : "";
            String pInsurer = p.getInsurerName() != null ? p.getInsurerName().trim() : "";
            String polInsurer = policy.getInsurerName() != null ? policy.getInsurerName().trim() : "";
            String pCoverage = p.getCoverageType() != null ? p.getCoverageType().trim() : "";
            String polCoverage = policy.getCoverageType() != null ? policy.getCoverageType().trim() : "";
            String pEff = p.getEffectiveDate() != null ? p.getEffectiveDate().trim() : "";
            String polEff = policy.getEffectiveDate() != null ? policy.getEffectiveDate().trim() : "";
            String pExp = p.getExpiryDate() != null ? p.getExpiryDate().trim() : "";
            String polExp = policy.getExpiryDate() != null ? policy.getExpiryDate().trim() : "";

            boolean exactTermAndAmountMatch = !pColId.isBlank() && pColId.equalsIgnoreCase(polColId)
                    && !pInsurer.isBlank() && pInsurer.equalsIgnoreCase(polInsurer)
                    && pCoverage.equalsIgnoreCase(polCoverage)
                    && !pEff.isBlank() && pEff.equals(polEff)
                    && !pExp.isBlank() && pExp.equals(polExp)
                    && Math.abs(p.getInsuredAmount() - policy.getInsuredAmount()) < 0.01;
            if (exactTermAndAmountMatch) {
                throw new IllegalArgumentException("An identical active or pending insurance policy already exists for this collateral, insurer, coverage period, and insured amount ("
                        + p.getPolicyNumber() + "). Use a distinct policy arrangement or update the existing policy.");
            }
        }
    }

    private void validateCoverage(InsurancePolicy policy, Collateral collateral) {
        validateCoverage(policy, collateral, true);
    }

    private void validateCoverage(InsurancePolicy policy, Collateral collateral, boolean includePendingInFlight) {
        if (effectiveInsuranceService != null && !effectiveInsuranceService.isInsuranceMandatory(collateral.getCategory(), collateral.getType())) {
            // Insurance is not mandatory for this collateral taxonomy type (voluntary policy allowed at any amount)
            return;
        }

        // Aggregate outstanding exposure across all active, distinct linked facilities (Audit Findings 17 & 19)
        double aggregateExposure = 0;
        Set<String> distinctFacilityIds = new HashSet<>();
        List<LoanCollateralLink> links = loanCollateralLinkRepository.findByCollateralId(collateral.getId());
        if (links.isEmpty() && collateral.getCode() != null) {
            links = loanCollateralLinkRepository.findByCollateralId(collateral.getCode());
        }
        for (LoanCollateralLink link : links) {
            if (!link.isEffectiveActive()) continue;
            String fId = link.getLoanAccountId() != null ? link.getLoanAccountId() : link.getFacilityId();
            if (fId != null && distinctFacilityIds.add(fId)) {
                Optional<LoanAccount> loan = loanAccountRepository.findById(fId)
                        .or(() -> loanAccountRepository.findFirstByLoanReferenceIgnoreCase(fId))
                        .or(() -> loanAccountRepository.findFirstByLineCodeIgnoreCase(fId));
                if (loan.isPresent()) {
                    aggregateExposure += Math.max(0, loan.get().getOutstandingBalance());
                }
            }
        }

        // Resolve Credit Policy coverage rule (Primary Test: Bank-assessed insurable value)
        double reqPct = 100.0;
        Double tolerancePct = null;
        if (insuranceCoverageRuleService != null) {
            Optional<InsuranceCoverageRule> ruleOpt = insuranceCoverageRuleService.resolveApplicableRule(
                    collateral.getType(), collateral.getCategory(), collateral.getOwningSegment());
            if (ruleOpt.isPresent()) {
                reqPct = ruleOpt.get().getRequiredCoveragePercentage();
                tolerancePct = ruleOpt.get().getOverInsuranceTolerancePct();
            } else if (configurationService != null) {
                reqPct = configurationService.getMinimumCoverageAdequacyPct();
            }
        } else if (configurationService != null) {
            reqPct = configurationService.getMinimumCoverageAdequacyPct();
        }
        if (tolerancePct == null) {
            tolerancePct = resolveConfiguredOverInsuranceTolerancePct(collateral);
        }

        double insurableVal = resolveInsurableBaseValue(collateral);
        double requiredCoverageAmt = insurableVal * (reqPct / 100.0);
        double effectiveInsuredAmt = resolvePolicyCoverageForCollateral(policy, collateral);
        double cumulativeInsuredAmt = resolveMaxCumulativeCoverageForCollateral(policy, collateral);

        if (effectiveInsuredAmt + 0.01 < requiredCoverageAmt && !hasApprovedUnderinsuredException(policy, collateral)) {
            double deficit = Math.max(0.0, requiredCoverageAmt - effectiveInsuredAmt);
            String maxPart = (tolerancePct != null && tolerancePct >= 0)
                    ? String.format(Locale.ROOT, " and ETB %,.2f", requiredCoverageAmt * (1.0 + tolerancePct / 100.0))
                    : "";
            String rangeMsg = maxPart.isEmpty()
                    ? String.format(Locale.ROOT, "Minimum allowed is ETB %,.2f.", requiredCoverageAmt)
                    : String.format(Locale.ROOT, "Allowed range: Min ETB %,.2f — Max ETB %,.2f.", requiredCoverageAmt, requiredCoverageAmt * (1.0 + tolerancePct / 100.0));
            throw new IllegalArgumentException(String.format(Locale.ROOT,
                "Underinsured: %s You entered ETB %,.2f (short by ETB %,.2f).",
                rangeMsg, effectiveInsuredAmt, deficit));
        }

        enforceOverInsuranceTolerance(
                resolveCoverageBreakdown(policy, collateral, includePendingInFlight),
                requiredCoverageAmt, insurableVal, tolerancePct);
    }

    private double resolveInsurableBaseValue(Collateral collateral) {
        if (collateral == null) return 0.0;
        if (collateral.getInsurableValue() != null && collateral.getInsurableValue() > 0) {
            return collateral.getInsurableValue();
        }
        if (collateral.getValuationAmount() > 0) {
            return collateral.getValuationAmount();
        }
        return collateral.getEstimatedValue() != null && collateral.getEstimatedValue() > 0
                ? collateral.getEstimatedValue()
                : 0.0;
    }

    private Double resolveConfiguredOverInsuranceTolerancePct(Collateral collateral) {
        if (insuranceCoverageRuleService != null && collateral != null) {
            Optional<InsuranceCoverageRule> ruleOpt = insuranceCoverageRuleService.resolveApplicableRule(
                    collateral.getType(), collateral.getCategory(), collateral.getOwningSegment());
            if (ruleOpt.isPresent()) {
                return ruleOpt.get().getOverInsuranceTolerancePct();
            }
        }
        return null;
    }

    private double resolveRequiredCoveragePct(Collateral collateral) {
        if (insuranceCoverageRuleService != null && collateral != null) {
            Optional<InsuranceCoverageRule> ruleOpt = insuranceCoverageRuleService.resolveApplicableRule(
                    collateral.getType(), collateral.getCategory(), collateral.getOwningSegment());
            if (ruleOpt.isPresent()) {
                return ruleOpt.get().getRequiredCoveragePercentage();
            }
        }
        return configurationService != null ? configurationService.getMinimumCoverageAdequacyPct() : 100.0;
    }

    private static final class CoverageBreakdown {
        final double thisPolicyAmount;
        final double otherPoliciesAmount;
        final List<String> otherPolicyDescriptions;

        CoverageBreakdown(double thisPolicyAmount, double otherPoliciesAmount, List<String> otherPolicyDescriptions) {
            this.thisPolicyAmount = thisPolicyAmount;
            this.otherPoliciesAmount = otherPoliciesAmount;
            this.otherPolicyDescriptions = otherPolicyDescriptions;
        }

        double total() {
            return thisPolicyAmount + otherPoliciesAmount;
        }
    }

    private void enforceOverInsuranceTolerance(CoverageBreakdown breakdown, double requiredCoverageAmt, double insurableVal, Double tolerancePct) {
        if (breakdown == null || requiredCoverageAmt <= 0 || tolerancePct == null || tolerancePct < 0) return;
        double maxAllowedAmt = requiredCoverageAmt * (1.0 + tolerancePct / 100.0);
        double totalAmt = breakdown.total();
        if (totalAmt > maxAllowedAmt + 0.01) {
            double remainingHeadroom = Math.max(0.0, maxAllowedAmt - breakdown.otherPoliciesAmount);
            if (breakdown.otherPoliciesAmount > 0.01) {
                String othersList = breakdown.otherPolicyDescriptions.isEmpty()
                        ? "existing active policy"
                        : String.join(", ", breakdown.otherPolicyDescriptions);
                String actionHint = remainingHeadroom > 0.01
                        ? String.format(Locale.ROOT, "You can enter up to ETB %,.2f for this policy — or cancel/replace the existing policy, or set start date after it expires.", remainingHeadroom)
                        : String.format(Locale.ROOT, "You can enter ETB 0.00 because existing policy coverage already fills the maximum. Cancel/replace the existing policy, or set start date after it expires.");
                throw new IllegalArgumentException(String.format(Locale.ROOT,
                        "Over-insurance: Max total allowed is ETB %,.2f (Min ETB %,.2f). Another active policy already covers ETB %,.2f (%s). %s",
                        maxAllowedAmt, requiredCoverageAmt, breakdown.otherPoliciesAmount, othersList, actionHint));
            }
            throw new IllegalArgumentException(String.format(Locale.ROOT,
                    "Over-insurance: Please enter an insured amount between Min ETB %,.2f and Max ETB %,.2f. You entered ETB %,.2f (max includes %.1f%% tolerance).",
                    requiredCoverageAmt, maxAllowedAmt, breakdown.thisPolicyAmount, tolerancePct));
        }
    }

    public void validateOverInsuranceToleranceForPolicy(InsurancePolicy policy) {
        validateOverInsuranceToleranceForPolicy(policy, true);
    }

    public void validateOverInsuranceToleranceForPolicy(InsurancePolicy policy, boolean includePendingInFlight) {
        if (policy == null) return;
        ensurePolicyAllocationsLoaded(policy);
        Collateral primaryCol = null;
        if (policy.getCollateralId() != null && !policy.getCollateralId().isBlank()) {
            primaryCol = collateralRepository.findById(policy.getCollateralId())
                    .or(() -> collateralRepository.findByCode(policy.getCollateralId()))
                    .orElse(null);
            if (primaryCol != null && (effectiveInsuranceService == null || effectiveInsuranceService.isInsuranceMandatory(primaryCol.getCategory(), primaryCol.getType()))) {
                double reqPct = resolveRequiredCoveragePct(primaryCol);
                Double tolerancePct = resolveConfiguredOverInsuranceTolerancePct(primaryCol);
                double insurableVal = resolveInsurableBaseValue(primaryCol);
                double requiredCoverageAmt = insurableVal * (reqPct / 100.0);
                CoverageBreakdown breakdown = resolveCoverageBreakdown(policy, primaryCol, includePendingInFlight);
                enforceOverInsuranceTolerance(breakdown, requiredCoverageAmt, insurableVal, tolerancePct);
            }
        }
        if (policy.getCollateralAllocations() != null) {
            for (PolicyCollateralLink alloc : policy.getCollateralAllocations()) {
                if (alloc.getCollateralId() == null || alloc.getCollateralId().isBlank()) continue;
                if (primaryCol != null && (alloc.getCollateralId().equalsIgnoreCase(primaryCol.getId())
                        || (primaryCol.getCode() != null && alloc.getCollateralId().equalsIgnoreCase(primaryCol.getCode())))) {
                    continue;
                }
                Collateral linkedCol = collateralRepository.findById(alloc.getCollateralId())
                        .or(() -> collateralRepository.findByCode(alloc.getCollateralId()))
                        .orElse(null);
                if (linkedCol != null && (effectiveInsuranceService == null || effectiveInsuranceService.isInsuranceMandatory(linkedCol.getCategory(), linkedCol.getType()))) {
                    double reqPct = resolveRequiredCoveragePct(linkedCol);
                    Double tolerancePct = resolveConfiguredOverInsuranceTolerancePct(linkedCol);
                    double insurableVal = resolveInsurableBaseValue(linkedCol);
                    double requiredCoverageAmt = insurableVal * (reqPct / 100.0);
                    CoverageBreakdown breakdown = resolveCoverageBreakdown(policy, linkedCol, includePendingInFlight);
                    enforceOverInsuranceTolerance(breakdown, requiredCoverageAmt, insurableVal, tolerancePct);
                }
            }
        }
    }

    public boolean hasApprovedUnderinsuredException(InsurancePolicy policy, Collateral collateral) {
        if (policy == null && collateral == null) return false;
        List<String> okStatuses = List.of("Approved", "Resolved", "Authorized", "Completed", "Cleared");
        if (cimsExceptionRepository != null) {
            Map<String, CimsException> candidatesById = new LinkedHashMap<>();
            java.util.function.Consumer<List<CimsException>> addAllSafely = list -> {
                if (list != null) {
                    for (CimsException item : list) {
                        if (item != null && item.getId() != null) {
                            candidatesById.putIfAbsent(item.getId(), item);
                        }
                    }
                }
            };
            if (policy != null && policy.getId() != null && !policy.getId().isBlank()) {
                addAllSafely.accept(cimsExceptionRepository.findByPolicyId(policy.getId()));
                addAllSafely.accept(cimsExceptionRepository.findByEntityTypeAndEntityId("Insurance Policy", policy.getId()));
                addAllSafely.accept(cimsExceptionRepository.findByEntityTypeAndEntityId("Policy", policy.getId()));
                addAllSafely.accept(cimsExceptionRepository.findByEntityTypeAndEntityId("Insurance", policy.getId()));
            }
            if (policy != null && policy.getPolicyNumber() != null && !policy.getPolicyNumber().isBlank()) {
                addAllSafely.accept(cimsExceptionRepository.findByEntityTypeAndEntityId("Insurance Policy", policy.getPolicyNumber()));
                addAllSafely.accept(cimsExceptionRepository.findByEntityTypeAndEntityId("Policy", policy.getPolicyNumber()));
            }
            if (collateral != null && collateral.getId() != null && !collateral.getId().isBlank()) {
                addAllSafely.accept(cimsExceptionRepository.findByCollateralId(collateral.getId()));
                addAllSafely.accept(cimsExceptionRepository.findByEntityTypeAndEntityId("Collateral", collateral.getId()));
            }
            if (collateral != null && collateral.getCode() != null && !collateral.getCode().isBlank()) {
                addAllSafely.accept(cimsExceptionRepository.findByCollateralId(collateral.getCode()));
                addAllSafely.accept(cimsExceptionRepository.findByEntityTypeAndEntityId("Collateral", collateral.getCode()));
            }
            boolean cimsMatch = candidatesById.values().stream().anyMatch(e -> {
                if (e == null || e.getStatus() == null) return false;
                boolean statusOk = okStatuses.stream().anyMatch(st -> st.equalsIgnoreCase(e.getStatus().trim()));
                if (!statusOk) return false;
                String etNorm = normalizeUnderinsuredToken(e.getExceptionType());
                String frNorm = normalizeUnderinsuredToken(e.getFailedRequirement());
                String descNorm = normalizeUnderinsuredToken(e.getDescription());
                boolean isUnderinsuredType = etNorm.contains("underinsur") || frNorm.contains("underinsur") || descNorm.contains("underinsur")
                        || etNorm.contains("coverage") || frNorm.contains("coverage") || descNorm.contains("coverageadequacy")
                        || etNorm.contains("adequacy") || frNorm.contains("adequacy")
                        || etNorm.contains("shortfall") || frNorm.contains("shortfall")
                        || etNorm.contains("deficit") || frNorm.contains("deficit")
                        || etNorm.contains("suminsured") || frNorm.contains("suminsured");
                if (!isUnderinsuredType) return false;

                if (policy != null && e.getPolicyId() != null && !e.getPolicyId().isBlank()) {
                    boolean matchesPolicyId = policy.getId() != null && e.getPolicyId().equalsIgnoreCase(policy.getId());
                    boolean matchesPolicyNum = policy.getPolicyNumber() != null && e.getPolicyId().equalsIgnoreCase(policy.getPolicyNumber());
                    boolean matchesPrevId = policy.getPreviousPolicyId() != null && e.getPolicyId().equalsIgnoreCase(policy.getPreviousPolicyId());
                    boolean matchesRenewedFrom = policy.getRenewedFromPolicyId() != null && e.getPolicyId().equalsIgnoreCase(policy.getRenewedFromPolicyId());
                    if (matchesPolicyId || matchesPolicyNum || matchesPrevId || matchesRenewedFrom) {
                        return true;
                    }
                }

                String entityType = e.getEntityType() != null ? e.getEntityType().trim() : "";
                if ("Insurance Policy".equalsIgnoreCase(entityType) || "Policy".equalsIgnoreCase(entityType) || "Insurance".equalsIgnoreCase(entityType)) {
                    if (policy != null && policy.getId() != null && e.getEntityId() != null && !e.getEntityId().isBlank()) {
                        boolean entityMatches = e.getEntityId().equalsIgnoreCase(policy.getId())
                                || (policy.getPolicyNumber() != null && e.getEntityId().equalsIgnoreCase(policy.getPolicyNumber()))
                                || (policy.getPreviousPolicyId() != null && e.getEntityId().equalsIgnoreCase(policy.getPreviousPolicyId()))
                                || (policy.getRenewedFromPolicyId() != null && e.getEntityId().equalsIgnoreCase(policy.getRenewedFromPolicyId()));
                        if (!entityMatches) {
                            return false;
                        }
                    }
                }
                return true;
            });
            if (cimsMatch) return true;
        }
        if (insuranceExceptionRepository != null && collateral != null) {
            List<InsuranceException> insExcs = new ArrayList<>();
            for (String ref : List.of(
                    collateral.getId() != null ? collateral.getId() : "",
                    collateral.getCode() != null ? collateral.getCode() : "")) {
                if (ref.isBlank()) continue;
                insExcs.addAll(insuranceExceptionRepository.findByCollateralIdAndApprovalStatus(ref, "Approved"));
                insExcs.addAll(insuranceExceptionRepository.findByCollateralIdAndApprovalStatus(ref, "APPROVED"));
                insExcs.addAll(insuranceExceptionRepository.findByCollateralIdAndApprovalStatus(ref, "Resolved"));
                insExcs.addAll(insuranceExceptionRepository.findByCollateralIdAndApprovalStatus(ref, "RESOLVED"));
            }
            String todayStr = LocalDate.now().toString();
            boolean insMatch = insExcs.stream().anyMatch(e ->
                    (e.getValidityStartDate() == null || e.getValidityStartDate().isBlank() || e.getValidityStartDate().compareTo(todayStr) <= 0)
                    && (e.getValidityEndDate() == null || e.getValidityEndDate().isBlank() || e.getValidityEndDate().compareTo(todayStr) >= 0));
            if (insMatch) return true;
        }
        return false;
    }

    private static String normalizeUnderinsuredToken(String raw) {
        if (raw == null) return "";
        return raw.toLowerCase(Locale.ROOT).replaceAll("[\\s_-]+", "");
    }

    public static String canonicalBusinessSegmentGroup(String segment) {
        if (segment == null || segment.isBlank()) return "";
        String norm = segment.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        if (norm.contains("ifb") || norm.contains("interest-free") || norm.contains("interest free")) {
            return "IFB";
        }
        if (norm.equals("corporate") || norm.equals("corporate banking")
                || norm.equals("corporate banking customers") || norm.equals("conventional corporate")
                || norm.equals("conventional corporate banking") || norm.equals("0")) {
            return "CORPORATE";
        }
        if (norm.equals("msme") || norm.equals("sme") || norm.equals("msme banking")
                || norm.equals("msme banking customers") || norm.equals("conventional msme")
                || norm.equals("conventional msme banking") || norm.equals("1")) {
            return "MSME";
        }
        if (norm.equals("retail") || norm.equals("mretail") || norm.equals("retail banking")
                || norm.equals("retail banking customers") || norm.equals("2retail banking customers")
                || norm.equals("conventional retail") || norm.equals("conventional retail banking") || norm.equals("2")) {
            return "RETAIL";
        }
        return norm.toUpperCase(Locale.ROOT);
    }

    public void resolveAndValidateActiveBusinessSegment(Collateral collateral) {
        if (collateral == null || collateral.getOwningSegment() == null || collateral.getOwningSegment().isBlank()
                || businessSegmentRepository == null) {
            return;
        }
        String requested = collateral.getOwningSegment().trim();
        List<BusinessSegment> allSegments = businessSegmentRepository.findAll();
        Optional<BusinessSegment> exactMatch = allSegments.stream()
                .filter(s -> (s.getName() != null && s.getName().equalsIgnoreCase(requested))
                        || (s.getId() != null && s.getId().equalsIgnoreCase(requested)))
                .findFirst();

        if (exactMatch.isPresent() && exactMatch.get().isActive()) {
            collateral.setOwningSegment(exactMatch.get().getName());
            return;
        }

        String requestedGroup = canonicalBusinessSegmentGroup(requested);
        if (!requestedGroup.isEmpty() && !"IFB".equals(requestedGroup)) {
            Optional<BusinessSegment> activeEquivalent = allSegments.stream()
                    .filter(BusinessSegment::isActive)
                    .filter(s -> requestedGroup.equals(canonicalBusinessSegmentGroup(s.getName())))
                    .findFirst();
            if (activeEquivalent.isPresent()) {
                collateral.setOwningSegment(activeEquivalent.get().getName());
                return;
            }
        }

        if (exactMatch.isPresent()) {
            throw new IllegalArgumentException("Cannot activate collateral under inactive business segment: " + exactMatch.get().getName());
        }
    }

    private double resolvePolicyCoverageForCollateral(InsurancePolicy policy, Collateral collateral) {
        return resolveCoverageBreakdown(policy, collateral, false).total();
    }

    private double resolveMaxCumulativeCoverageForCollateral(InsurancePolicy policy, Collateral collateral) {
        return resolveCoverageBreakdown(policy, collateral, true).total();
    }

    private CoverageBreakdown resolveCoverageBreakdown(InsurancePolicy policy, Collateral collateral, boolean includePendingInFlight) {
        double thisPolicyAmt = policy.getInsuredAmount();
        if (policy.getCollateralAllocations() != null && !policy.getCollateralAllocations().isEmpty()) {
            for (PolicyCollateralLink alloc : policy.getCollateralAllocations()) {
                if (alloc.getCollateralId() != null && (alloc.getCollateralId().equalsIgnoreCase(collateral.getId())
                        || (collateral.getCode() != null && alloc.getCollateralId().equalsIgnoreCase(collateral.getCode())))) {
                    thisPolicyAmt = alloc.getAllocatedInsuredAmount();
                    break;
                }
            }
        }
        double otherTotal = 0.0;
        List<String> otherDescriptions = new ArrayList<>();
        boolean isCandidateRenewalOrReplacement = (policy.getRenewedFromPolicyId() != null && !policy.getRenewedFromPolicyId().isBlank())
                || (policy.getReplacesPolicyId() != null && !policy.getReplacesPolicyId().isBlank());
        LocalDate polEff = tryParseDateSilently(policy.getEffectiveDate());
        LocalDate polExp = tryParseDateSilently(policy.getExpiryDate());

        if (policyCollateralAllocationService != null) {
            PolicyCollateralAllocationService.ResolvedCollateralPolicies resolved =
                    policyCollateralAllocationService.getPoliciesForCollateral(collateral.getId(), collateral.getCode());
            // Collect entire policy replacement/renewal lineage so multi-hop renewals or prior replaced policies
            // in the same chain are never double-counted against the renewal/replacement candidate itself.
            Set<String> excludedLineageIds = new HashSet<>();
            Set<String> excludedLineageNumbers = new HashSet<>();
            collectPolicyLineageRefs(policy, resolved.policies, excludedLineageIds, excludedLineageNumbers);

            String today = LocalDate.now().toString();
            for (InsurancePolicy other : resolved.policies) {
                if (policy.getId() != null && policy.getId().equalsIgnoreCase(other.getId())) continue;
                if (policy.getPolicyNumber() != null && other.getPolicyNumber() != null
                        && policy.getPolicyNumber().trim().equalsIgnoreCase(other.getPolicyNumber().trim())) continue;
                if (matchesPolicyRef(policy.getPreviousPolicyId(), other)) continue;
                if (matchesPolicyRef(policy.getRenewedFromPolicyId(), other)) continue;
                if (matchesPolicyRef(policy.getReplacesPolicyId(), other)) continue;
                if (other.getId() != null && excludedLineageIds.contains(other.getId().trim().toLowerCase(Locale.ROOT))) continue;
                if (other.getPolicyNumber() != null && excludedLineageNumbers.contains(other.getPolicyNumber().trim().toLowerCase(Locale.ROOT))) continue;
                if (policy.getId() != null && other.getReplacedByPolicyId() != null
                        && policy.getId().equalsIgnoreCase(other.getReplacedByPolicyId())) continue;
                String st = other.getStatus() != null ? other.getStatus().trim() : "";
                boolean isActiveLike = "Active".equalsIgnoreCase(st)
                        || "Approved".equalsIgnoreCase(st)
                        || "Expiring Soon".equalsIgnoreCase(st)
                        || "Expiring".equalsIgnoreCase(st);
                boolean isPendingInFlight = includePendingInFlight
                        && !isCandidateRenewalOrReplacement
                        && ("Pending Approval".equalsIgnoreCase(st)
                            || "Pending Exception Approval".equalsIgnoreCase(st)
                            || "Pending Exception".equalsIgnoreCase(st));
                if (!isActiveLike && !isPendingInFlight) continue;
                if (other.getExpiryDate() != null && other.getExpiryDate().compareTo(today) < 0) continue;

                // Do not sum non-overlapping forward policies (e.g. renewal starting after an existing policy expires)
                LocalDate otherEff = tryParseDateSilently(other.getEffectiveDate());
                LocalDate otherExp = tryParseDateSilently(other.getExpiryDate());
                // Adjacent boundary dates (starting on the day an existing policy expires) are sequential, not overlapping
                if (polEff != null && polExp != null && otherEff != null && otherExp != null) {
                    if (!polEff.isBefore(otherExp) || !polExp.isAfter(otherEff)) {
                        continue;
                    }
                }

                double otherAmt = resolved.allocatedAmountByPolicyId.getOrDefault(other.getId(), other.getInsuredAmount());
                otherTotal += otherAmt;
                String label = (other.getPolicyNumber() != null && !other.getPolicyNumber().isBlank())
                        ? other.getPolicyNumber()
                        : other.getId();
                String period = (otherEff != null && otherExp != null) ? " [" + otherEff + " to " + otherExp + "]" : "";
                otherDescriptions.add(String.format(Locale.ROOT, "%s%s: ETB %,.2f", label, period, otherAmt));
            }
        }
        return new CoverageBreakdown(thisPolicyAmt, otherTotal, otherDescriptions);
    }

    private void collectPolicyLineageRefs(InsurancePolicy policy, List<InsurancePolicy> candidates,
                                          Set<String> excludedIds, Set<String> excludedNumbers) {
        if (policy == null) return;
        Deque<String> queue = new ArrayDeque<>();
        if (policy.getId() != null && !policy.getId().isBlank()) queue.add(policy.getId().trim());
        if (policy.getPolicyNumber() != null && !policy.getPolicyNumber().isBlank()) {
            String pnum = policy.getPolicyNumber().trim();
            excludedNumbers.add(pnum.toLowerCase(Locale.ROOT));
            queue.add(pnum);
        }
        if (policy.getPreviousPolicyId() != null && !policy.getPreviousPolicyId().isBlank()) queue.add(policy.getPreviousPolicyId().trim());
        if (policy.getRenewedFromPolicyId() != null && !policy.getRenewedFromPolicyId().isBlank()) queue.add(policy.getRenewedFromPolicyId().trim());
        if (policy.getReplacesPolicyId() != null && !policy.getReplacesPolicyId().isBlank()) queue.add(policy.getReplacesPolicyId().trim());
        if (policy.getReplacedByPolicyId() != null && !policy.getReplacedByPolicyId().isBlank()) queue.add(policy.getReplacedByPolicyId().trim());

        if (candidates == null || candidates.isEmpty()) return;

        // Walk the full bidirectional lineage component (parent <-> child via previousPolicyId,
        // renewedFromPolicyId, replacesPolicyId, replacedByPolicyId) so renewing/replacing/amending
        // any policy in a chain never double-counts ancestors, descendants, or siblings of the same chain,
        // while keeping genuinely independent concurrent policies isolated.
        Set<String> visitedTokens = new HashSet<>();
        while (!queue.isEmpty()) {
            String ref = queue.poll();
            if (ref == null || ref.isBlank()) continue;
            String normRef = ref.trim().toLowerCase(Locale.ROOT);
            if (!visitedTokens.add(normRef)) continue;
            excludedIds.add(normRef);
            for (InsurancePolicy cand : candidates) {
                if (cand == null) continue;
                boolean matchesCand =
                        (cand.getId() != null && cand.getId().trim().equalsIgnoreCase(normRef))
                        || (cand.getPolicyNumber() != null && cand.getPolicyNumber().trim().equalsIgnoreCase(normRef))
                        || (cand.getPreviousPolicyId() != null && cand.getPreviousPolicyId().trim().equalsIgnoreCase(normRef))
                        || (cand.getRenewedFromPolicyId() != null && cand.getRenewedFromPolicyId().trim().equalsIgnoreCase(normRef))
                        || (cand.getReplacesPolicyId() != null && cand.getReplacesPolicyId().trim().equalsIgnoreCase(normRef))
                        || (cand.getReplacedByPolicyId() != null && cand.getReplacedByPolicyId().trim().equalsIgnoreCase(normRef));
                if (matchesCand) {
                    if (cand.getId() != null && !cand.getId().isBlank()) {
                        String cid = cand.getId().trim().toLowerCase(Locale.ROOT);
                        excludedIds.add(cid);
                        if (!visitedTokens.contains(cid)) queue.add(cand.getId().trim());
                    }
                    if (cand.getPolicyNumber() != null && !cand.getPolicyNumber().isBlank()) {
                        String cnum = cand.getPolicyNumber().trim().toLowerCase(Locale.ROOT);
                        excludedNumbers.add(cnum);
                        if (!visitedTokens.contains(cnum)) queue.add(cand.getPolicyNumber().trim());
                    }
                    if (cand.getPreviousPolicyId() != null && !cand.getPreviousPolicyId().isBlank()
                            && !visitedTokens.contains(cand.getPreviousPolicyId().trim().toLowerCase(Locale.ROOT))) {
                        queue.add(cand.getPreviousPolicyId().trim());
                    }
                    if (cand.getRenewedFromPolicyId() != null && !cand.getRenewedFromPolicyId().isBlank()
                            && !visitedTokens.contains(cand.getRenewedFromPolicyId().trim().toLowerCase(Locale.ROOT))) {
                        queue.add(cand.getRenewedFromPolicyId().trim());
                    }
                    if (cand.getReplacesPolicyId() != null && !cand.getReplacesPolicyId().isBlank()
                            && !visitedTokens.contains(cand.getReplacesPolicyId().trim().toLowerCase(Locale.ROOT))) {
                        queue.add(cand.getReplacesPolicyId().trim());
                    }
                    if (cand.getReplacedByPolicyId() != null && !cand.getReplacedByPolicyId().isBlank()
                            && !visitedTokens.contains(cand.getReplacedByPolicyId().trim().toLowerCase(Locale.ROOT))) {
                        queue.add(cand.getReplacedByPolicyId().trim());
                    }
                }
            }
        }
    }

    private boolean matchesPolicyRef(String ref, InsurancePolicy candidate) {
        if (ref == null || ref.isBlank() || candidate == null) return false;
        String trimmed = ref.trim();
        return (candidate.getId() != null && trimmed.equalsIgnoreCase(candidate.getId().trim()))
                || (candidate.getPolicyNumber() != null && trimmed.equalsIgnoreCase(candidate.getPolicyNumber().trim()));
    }

    private LocalDate tryParseDateSilently(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            String s = raw.trim();
            if (s.length() >= 10) s = s.substring(0, 10);
            return LocalDate.parse(s);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void validatePolicyTerm(InsurancePolicy policy, Collateral collateral) {
        LocalDate eff = parseDate(policy.getEffectiveDate(), "effective date");
        LocalDate exp = parseDate(policy.getExpiryDate(), "expiry date");
        long days = ChronoUnit.DAYS.between(eff, exp);
        int maxDays = configurationService.getMaximumPolicyValidityDays();
        if (days > maxDays) {
            throw new IllegalArgumentException(String.format(Locale.ROOT,
                    "Insurance coverage period cannot exceed %d days (actual: %d days between %s and %s).", maxDays, days, eff, exp));
        }

        // Cash-equivalent and non-mandatory insurance collaterals are exempt from mandatory minimum tenor checks (#17)
        boolean isCashEquivalent = collateral != null
                && CollateralTaxonomyResolver.inferFieldProfile(collateral.getCategory(), collateral.getType())
                == CollateralTaxonomyResolver.CollateralFieldProfile.CASH_EQUIVALENT;
        boolean insuranceMandatory = collateral == null || effectiveInsuranceService == null
                || effectiveInsuranceService.isInsuranceMandatory(collateral.getCategory(), collateral.getType());
        if (isCashEquivalent || !insuranceMandatory) {
            return;
        }

        // Fetch all active linked facilities
        List<LoanCollateralLink> links = loanCollateralLinkRepository.findByCollateralId(collateral.getId());
        if (links.isEmpty() && collateral.getCode() != null) {
            links = loanCollateralLinkRepository.findByCollateralId(collateral.getCode());
        }

        List<LoanAccount> activeFacilities = new ArrayList<>();
        Set<String> seenFacs = new HashSet<>();
        for (LoanCollateralLink link : links) {
            if (!link.isEffectiveActive()) continue;
            String fId = link.getLoanAccountId() != null ? link.getLoanAccountId() : link.getFacilityId();
            if (fId != null && seenFacs.add(fId)) {
                loanAccountRepository.findById(fId)
                        .or(() -> loanAccountRepository.findFirstByLoanReferenceIgnoreCase(fId))
                        .or(() -> loanAccountRepository.findFirstByLineCodeIgnoreCase(fId))
                        .ifPresent(activeFacilities::add);
            }
        }

        LocalDate latestFacilityExpiry = null;
        for (LoanAccount fac : activeFacilities) {
            if (fac.getLineExpiryDate() != null && !fac.getLineExpiryDate().isBlank()) {
                try {
                    LocalDate d = parseDate(fac.getLineExpiryDate(), "loan expiry date");
                    if (latestFacilityExpiry == null || d.isAfter(latestFacilityExpiry)) {
                        latestFacilityExpiry = d;
                    }
                } catch (Exception ignored) {}
            }
        }

        // Cap effective minimum at configured max so legacy DB values (e.g. min=365, max=364) cannot deadlock validation
        int configuredMinDays = Math.min(configurationService.getMinimumPolicyValidityDays(), maxDays);
        if (latestFacilityExpiry != null && !exp.isBefore(latestFacilityExpiry)) {
            // Policy covers through the full remaining loan maturity even when shorter than configured minDays
        } else if (!activeFacilities.isEmpty() && configuredMinDays > 0 && days < configuredMinDays) {
            throw new IllegalArgumentException("Policy validity must be at least " + configuredMinDays + " days (actual: " + days + " days).");
        }
    }

    public void validateMandatoryDocuments(Collateral collateral) {
        if (!configurationService.areMandatoryDocumentRulesEnabled()) return;
        List<MandatoryDocumentRule> rules = mandatoryDocumentRuleRepository.findAll();
        List<OwnershipDocumentSummaryDto> docs = loadCollateralDocSummaries(collateral);
        appendAttachedDocSummaries(docs, collateral.getDocuments());
        List<String> missingMandatoryDocs = new ArrayList<>();

        for (MandatoryDocumentRule rule : resolveApplicableDocumentRules(collateral, rules)) {
            if (!rule.isMandatory()) continue;

            boolean satisfied = docs.stream().anyMatch(d -> {
                if (!documentBelongsToCollateral(d, collateral)) return false;
                if ("Rejected".equalsIgnoreCase(d.getVerificationStatus()) || "Archived".equalsIgnoreCase(d.getStatus())) return false;
                
                // Must be the latest active version (Audit Finding 13)
                if (!d.isLatest()) return false;

                // If document has an expiry date, it must not be expired (Audit Finding 13)
                if (d.getExpiryDate() != null && !d.getExpiryDate().isBlank()) {
                    try {
                        LocalDate docExp = LocalDate.parse(d.getExpiryDate().substring(0, 10));
                        if (docExp.isBefore(LocalDate.now())) {
                            return false;
                        }
                    } catch (Exception ignored) {}
                }

                // 1. Exact document type matching
                boolean typeMatch = docTypeMatches(rule.getDocumentType(), d.getType()) || docTypeMatches(rule.getDocumentType(), d.getName());
                if (!typeMatch) return false;

                // 2. Actual authentic file / reference must exist (metadata record without file is not sufficient)
                return d.hasAuthenticReference(false);
            });

            if (!satisfied) {
                // Check if an APPROVED exception exists for this exact collateral and requirement
                boolean approvedExceptionExists = false;
                if (cimsExceptionRepository != null && collateral.getId() != null) {
                    List<CimsException> approvedExceptions = cimsExceptionRepository.findByCollateralIdAndStatusIn(
                            collateral.getId(), List.of("Approved", "Resolved"));
                    approvedExceptionExists = approvedExceptions.stream().anyMatch(e ->
                            docTypeMatches(rule.getDocumentType(), e.getFailedRequirement()) ||
                            (e.getDescription() != null && e.getDescription().toLowerCase().contains(rule.getDocumentType().toLowerCase()))
                    );
                }
                if (!approvedExceptionExists) {
                    missingMandatoryDocs.add(rule.getDocumentType());
                }
            }
        }

        if (!missingMandatoryDocs.isEmpty()) {
            String colRef = collateral.getCode() != null && !collateral.getCode().isBlank() ? collateral.getCode() : collateral.getId();
            StringBuilder msg = new StringBuilder("Collateral cannot be activated. Missing mandatory documents for ")
                    .append(colRef).append(":\n");
            for (String m : missingMandatoryDocs) {
                msg.append("* ").append(m).append("\n");
            }
            throw new IllegalArgumentException(msg.toString().trim());
        }
    }

    public void validateMandatoryDocumentsVerified(Collateral collateral) {
        // In the current CIMS production phase, external/government document verification is not enabled and must NOT block activation.
        // Document completeness (presence of authentic mandatory uploaded files) is validated.
        validateMandatoryDocuments(collateral);
    }

    private List<OwnershipDocumentSummaryDto> loadCollateralDocSummaries(Collateral collateral) {
        if (ownershipDocumentRepository == null || collateral == null) {
            return new ArrayList<>();
        }
        List<String> keys = new ArrayList<>(2);
        if (collateral.getId() != null && !collateral.getId().isBlank()) keys.add(collateral.getId());
        if (collateral.getCode() != null && !collateral.getCode().isBlank()) keys.add(collateral.getCode());
        return new ArrayList<>(ownershipDocumentRepository.findScanSummariesByKeysIgnoreCase(keys));
    }

    private Set<OwnershipDocumentSummaryDto> appendAttachedDocSummaries(
            List<OwnershipDocumentSummaryDto> target,
            List<OwnershipDocument> attachedDocs) {
        Set<OwnershipDocumentSummaryDto> attachedSet = Collections.newSetFromMap(new IdentityHashMap<>());
        if (attachedDocs != null) {
            for (OwnershipDocument attached : attachedDocs) {
                if (attached != null) {
                    OwnershipDocumentSummaryDto dto = OwnershipDocumentSummaryDto.fromEntity(attached);
                    target.add(dto);
                    attachedSet.add(dto);
                }
            }
        }
        return attachedSet;
    }

    public boolean documentBelongsToCollateral(OwnershipDocument d, Collateral collateral) {
        if (d == null) return false;
        return documentMatchesCollateralKeys(d.getCollateralId(), d.getEntityId(), collateral);
    }

    public boolean documentBelongsToCollateral(OwnershipDocumentSummaryDto d, Collateral collateral) {
        if (d == null) return false;
        return documentMatchesCollateralKeys(d.getCollateralId(), d.getEntityId(), collateral);
    }

    private boolean documentMatchesCollateralKeys(String docCollateralId, String docEntityId, Collateral collateral) {
        if (collateral == null) return false;
        if (same(collateral.getId(), docCollateralId) || same(collateral.getCode(), docCollateralId)) return true;
        if (same(collateral.getId(), docEntityId) || same(collateral.getCode(), docEntityId)) return true;
        return false;
    }

    public boolean docTypeMatches(String ruleDocType, String actualDocType) {
        if (ruleDocType == null || actualDocType == null) return false;
        String r = ruleDocType.trim().toLowerCase().replaceAll("[^a-z0-9]", " ").replaceAll("\\s+", " ").trim();
        String a = actualDocType.trim().toLowerCase().replaceAll("[^a-z0-9]", " ").replaceAll("\\s+", " ").trim();

        if (r.equals(a)) return true;

        // Canonical mapping per Part E rules. One confirmed file satisfies every
        // admin-rule alias in the same group.
        // Third-Party Consent / Pledge Agreement / Letter of Consent
        boolean rIsPledge = r.contains("consent") || r.contains("pledge") || r.contains("third party") || r.contains("thirdparty");
        boolean aIsPledge = a.contains("consent") || a.contains("pledge") || a.contains("third party") || a.contains("thirdparty");
        if (rIsPledge && aIsPledge) return true;

        // Title Deed / Property Ownership Certificate / LHC
        boolean rIsTitle = r.contains("title deed") || r.contains("property ownership") || r.contains("ownership cert")
                || r.contains("certificate of title") || r.contains("lhc") || r.contains("land holding");
        boolean aIsTitle = a.contains("title deed") || a.contains("property ownership") || a.contains("ownership cert")
                || a.contains("certificate of title") || a.contains("lhc") || a.contains("land holding");

        // Approved Building Plan / Cadastral / Site Plan
        boolean rIsPlan = r.contains("building plan") || r.contains("approved plan") || r.contains("cadastral") || r.contains("site plan");
        boolean aIsPlan = a.contains("building plan") || a.contains("approved plan") || a.contains("cadastral") || a.contains("site plan");

        // A combined legacy requirement (for example "Title Deed / Approved Plan /
        // Property Ownership Certificate") accepts either physical document. A
        // plan-only requirement must not be satisfied by a title deed, and a
        // title-only requirement must not be satisfied by a building plan.
        if (rIsTitle && (aIsTitle || (rIsPlan && aIsPlan))) return true;
        if (rIsPlan && aIsPlan) return true;

        // Vehicle Registration Certificate / Logbook / Libre
        boolean rIsVehicle = r.contains("vehicle") || r.contains("logbook") || r.contains("libre");
        boolean aIsVehicle = a.contains("vehicle") || a.contains("logbook") || a.contains("libre");
        if (rIsVehicle && aIsVehicle) return true;
        if (rIsVehicle != aIsVehicle && (rIsVehicle || aIsVehicle)) {
            if (a.contains("title deed") || a.contains("building") || a.contains("machinery")) return false;
        }

        // Loan Agreement / Contracts / Facility Agreement
        boolean rIsLoanAgree = r.contains("loan agreement") || r.contains("facility agreement") || r.contains("credit agreement") || (r.contains("loan") && r.contains("contract"));
        boolean aIsLoanAgree = a.contains("loan agreement") || a.contains("facility agreement") || a.contains("credit agreement") || (a.contains("loan") && a.contains("contract"));
        if (rIsLoanAgree && aIsLoanAgree) return true;

        // Registration Letters / Confirmation Letters
        boolean rIsRegLetter = r.contains("registration letter") || (r.contains("registration") && r.contains("letter"));
        boolean aIsRegLetter = a.contains("registration letter") || (a.contains("registration") && a.contains("letter"));
        if (rIsRegLetter && aIsRegLetter) return true;

        // Valuation Report
        boolean rIsVal = r.contains("valuation");
        boolean aIsVal = a.contains("valuation");
        if (rIsVal && aIsVal) return true;
        if (rIsVal != aIsVal && (rIsVal || aIsVal)) {
            if (a.contains("title deed") || a.contains("building plan") || a.contains("logbook")) return false;
        }

        // Machinery Ownership / Purchase Invoice / Bill of Sale
        boolean rIsMach = r.contains("machinery");
        boolean aIsMach = a.contains("machinery") || a.contains("purchase invoice") || a.contains("bill of sale");
        if (rIsMach && aIsMach) return true;

        // Mortgage Registration Confirmation Letter (Audit Finding 6 & 50)
        boolean rIsMortgage = r.contains("mortgage") && (r.contains("registration") || r.contains("confirmation"));
        boolean aIsMortgage = a.contains("mortgage") && (a.contains("registration") || a.contains("confirmation"));
        if (rIsMortgage && aIsMortgage) return true;

        // Collateral Custody Agreement
        boolean rIsCustody = r.contains("custody") && r.contains("agreement");
        boolean aIsCustody = a.contains("custody") && a.contains("agreement");
        if (rIsCustody && aIsCustody) return true;

        // Bill of Quantity (BOQ)
        boolean rIsBoq = r.contains("bill of quantity") || r.contains("boq");
        boolean aIsBoq = a.contains("bill of quantity") || a.contains("boq");
        if (rIsBoq && aIsBoq) return true;

        // Lease Agreement and Receipt
        boolean rIsLease = r.contains("lease");
        boolean aIsLease = a.contains("lease");
        if (rIsLease && aIsLease) return true;

        // Warehouse Receipt
        boolean rIsWh = r.contains("warehouse");
        boolean aIsWh = a.contains("warehouse");
        if (rIsWh && aIsWh) return true;

        // Intellectual Property Registration
        boolean rIsIp = r.contains("intellectual property") || r.contains("ip registration") || r.contains("patent") || r.contains("trademark");
        boolean aIsIp = a.contains("intellectual property") || a.contains("ip registration") || a.contains("patent") || a.contains("trademark");
        if (rIsIp && aIsIp) return true;

        // Livestock Ear-tag / Evidence
        boolean rIsLivestock = r.contains("livestock") || r.contains("ear tag") || r.contains("eartag");
        boolean aIsLivestock = a.contains("livestock") || a.contains("ear tag") || a.contains("eartag");
        if (rIsLivestock && aIsLivestock) return true;

        // Land Holding Certificate
        boolean rIsLand = r.contains("land holding") || r.contains("land use");
        boolean aIsLand = a.contains("land holding") || a.contains("land use");
        if (rIsLand && aIsLand) return true;

        // Purchase Document / Invoice / Bill of Sale / Customs Clearance
        boolean rIsPurchase = r.contains("purchase") || r.contains("invoice") || r.contains("customs") || r.contains("import");
        boolean aIsPurchase = a.contains("purchase") || a.contains("invoice") || a.contains("customs") || a.contains("import");
        if (rIsPurchase && aIsPurchase) return true;

        // TIN Information / Evidence
        boolean rIsTin = r.contains("tin");
        boolean aIsTin = a.contains("tin");
        if (rIsTin && aIsTin) return true;

        // Confirmation Letter from Other Financial Institution
        boolean rIsConf = (r.contains("confirmation") && (r.contains("institution") || r.contains("other") || r.contains("financial") || r.contains("bank"))) || r.contains("clearance letter");
        boolean aIsConf = (a.contains("confirmation") && (a.contains("institution") || a.contains("other") || a.contains("financial") || a.contains("bank"))) || a.contains("clearance letter");
        if (rIsConf && aIsConf) return true;

        // Registration Extract
        boolean rIsExtract = r.contains("extract") || r.contains("registry extract");
        boolean aIsExtract = a.contains("extract") || a.contains("registry extract");
        if (rIsExtract && aIsExtract) return true;

        return false;
    }

    public static Integer parseLivestockTagRangeCount(String tagSpec) {
        if (tagSpec == null || tagSpec.isBlank()) return null;
        String trimmed = tagSpec.trim();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^([A-Za-z-]*?)(\\d+)\\s*(?:through|thru|to|\\.\\.|\\s*-\\s*|–|—)\\s*([A-Za-z-]*?)(\\d+)$",
                        java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(trimmed);
        if (!m.matches()) {
            return null;
        }
        String prefix1 = m.group(1) != null ? m.group(1).replaceAll("-$", "").trim() : "";
        String prefix2 = m.group(3) != null ? m.group(3).replaceAll("-$", "").trim() : "";
        if (!prefix1.isEmpty() && !prefix2.isEmpty() && !prefix1.equalsIgnoreCase(prefix2)) {
            throw new IllegalArgumentException("Invalid livestock ear tag range '" + trimmed + "': tag prefixes '" + prefix1 + "' and '" + prefix2 + "' do not match.");
        }
        long start = Long.parseLong(m.group(2));
        long end = Long.parseLong(m.group(4));
        if (end < start) {
            throw new IllegalArgumentException("Invalid livestock ear tag range '" + trimmed + "': end tag number (" + end + ") cannot be less than start tag number (" + start + ").");
        }
        long count = (end - start) + 1;
        if (count > 100_000) {
            throw new IllegalArgumentException("Invalid livestock ear tag range '" + trimmed + "': calculated headcount (" + count + ") exceeds maximum single-batch limit.");
        }
        return (int) count;
    }

    public boolean categoryMatches(String ruleCategory, Collateral c) {
        if (c == null) return false;
        if (ruleCategory == null || ruleCategory.isBlank()
                || "All".equalsIgnoreCase(ruleCategory.trim())
                || "All Categories".equalsIgnoreCase(ruleCategory.trim())
                || "All Category".equalsIgnoreCase(ruleCategory.trim())
                || "Any".equalsIgnoreCase(ruleCategory.trim())
                || ruleCategory.toLowerCase(Locale.ROOT).trim().startsWith("all categor")) {
            return true;
        }

        String cat = (c.getCategory() == null ? "" : c.getCategory()).toLowerCase().trim();
        String typ = (c.getType() == null ? "" : c.getType()).toLowerCase().trim();
        String x = ruleCategory.toLowerCase().trim();

        // Direct or exact matrix category/type match first (so Admin rules targeting Plant & Machinery / Precious Metal / Clean / Inventory match immediately)
        if (same(ruleCategory, c.getCategory()) || same(ruleCategory, c.getType())) {
            return true;
        }

        CollateralTaxonomyResolver.CollateralFieldProfile colProfile =
                CollateralTaxonomyResolver.inferFieldProfile(c.getCategory(), c.getType());

        boolean isCatBusinessMortgage = colProfile == CollateralTaxonomyResolver.CollateralFieldProfile.BUSINESS_MORTGAGE;
        boolean isCatFinancial = colProfile == CollateralTaxonomyResolver.CollateralFieldProfile.CASH_EQUIVALENT
                || colProfile == CollateralTaxonomyResolver.CollateralFieldProfile.MARKETABLE_SHARE;
        boolean isCatClean = colProfile == CollateralTaxonomyResolver.CollateralFieldProfile.CLEAN;
        boolean isCatPreciousMetal = colProfile == CollateralTaxonomyResolver.CollateralFieldProfile.PRECIOUS_METAL;
        boolean isCatInventory = colProfile == CollateralTaxonomyResolver.CollateralFieldProfile.INVENTORY;
        boolean isCatAgricultural = colProfile == CollateralTaxonomyResolver.CollateralFieldProfile.LIVESTOCK
                || colProfile == CollateralTaxonomyResolver.CollateralFieldProfile.FARM_PRODUCT
                || colProfile == CollateralTaxonomyResolver.CollateralFieldProfile.WAREHOUSE_RECEIPT
                || colProfile == CollateralTaxonomyResolver.CollateralFieldProfile.INTELLECTUAL_PROPERTY;
        boolean isCatGuarantee = colProfile == CollateralTaxonomyResolver.CollateralFieldProfile.GUARANTEE;
        boolean isCatImmovable = colProfile == CollateralTaxonomyResolver.CollateralFieldProfile.BUILDING
                || colProfile == CollateralTaxonomyResolver.CollateralFieldProfile.LAND;
        boolean isCatMachinery = colProfile == CollateralTaxonomyResolver.CollateralFieldProfile.MACHINERY;
        boolean isCatVehicle = colProfile == CollateralTaxonomyResolver.CollateralFieldProfile.VEHICLE;

        boolean isRuleBusinessMortgage = x.contains("business mortgage");
        boolean isRuleClean = !isRuleBusinessMortgage && x.contains("clean");
        boolean isRulePreciousMetal = !isRuleBusinessMortgage && (x.contains("precious metal") || x.contains("bullion"));
        boolean isRuleInventory = !isRuleBusinessMortgage && (x.contains("inventory") || x.contains("merchandise") || x.contains("merchant"));
        boolean isRuleFinancial = !isRuleBusinessMortgage && (x.contains("financial") || x.contains("cash") || x.contains("marketable share") || x.contains("share") || x.contains("casa") || x.contains("term deposit"));
        boolean isRuleGuarantee = !isRuleBusinessMortgage && !isRuleFinancial && (x.contains("guarantee") || x.contains("export lc") || x.contains("ecg"));
        boolean isRuleAgricultural = !isRuleBusinessMortgage && !isRuleFinancial && !isRuleGuarantee && (x.contains("agricultural") || x.contains("livestock") || x.contains("farm") || x.contains("warehouse") || x.equals("other"));
        boolean isRuleMachinery = !isRuleBusinessMortgage && (x.contains("plant and machin") || x.equals("machinery") || x.contains("mpe"));
        boolean isRuleImmovable = !isRuleBusinessMortgage && !isRuleFinancial && !isRuleGuarantee && !isRuleAgricultural && !isRuleMachinery
                && (x.contains("immovable") || x.contains("real") || x.contains("building") || x.contains("land") || x.equals("property"));
        boolean isRuleMovable = !isRuleImmovable && !isRuleBusinessMortgage && !isRuleFinancial && !isRuleGuarantee && !isRuleAgricultural
                && (x.contains("movable") || x.contains("vehicle") || x.contains("machin") || x.contains("equipment"));

        if (isRuleClean) return isCatClean;
        if (isCatClean) return false;

        if (isRulePreciousMetal) return isCatPreciousMetal;
        if (isCatPreciousMetal) return false;

        if (isRuleInventory) return isCatInventory;
        if (isCatInventory) return false;

        if (isRuleBusinessMortgage) return isCatBusinessMortgage;
        if (isCatBusinessMortgage) return false;

        if (isRuleFinancial) return isCatFinancial;
        if (isCatFinancial) return false;

        if (isRuleMachinery) return isCatMachinery || (isCatBusinessMortgage);

        if (isRuleImmovable) {
            if (!isCatImmovable) return false;
            if (x.contains("under construction") || x.contains("construction in progress")) {
                return typ.contains("under construction") || cat.contains("under construction") || typ.contains("construction");
            }
            if (x.contains("leasehold") || x.contains("lease")) {
                return typ.contains("leasehold") || cat.contains("leasehold") || typ.contains("lease") || (c.getPropertyCertNumber() != null && c.getPropertyCertNumber().toLowerCase().contains("lease"));
            }
            return true;
        }
        if (isCatImmovable) return false;

        if (isRuleMovable) {
            return isCatVehicle || isCatMachinery;
        }
        if (isRuleGuarantee) {
            return isCatGuarantee;
        }
        if (isRuleAgricultural) {
            return isCatAgricultural || cat.contains("agricultural") || cat.contains("other") || cat.contains("livestock") || cat.contains("farm") || cat.contains(x) ||
                   typ.contains("agricultural") || typ.contains("other") || typ.contains("livestock") || typ.contains("farm");
        }
        return CollateralTaxonomyResolver.isCategoryMatch(ruleCategory, c.getCategory())
                || CollateralTaxonomyResolver.isCategoryMatch(ruleCategory, c.getType());
    }

    public boolean segmentMatches(String ruleSegment, String collateralSegment) {
        if (ruleSegment == null || ruleSegment.isBlank()) return true;
        String r = ruleSegment.trim().toLowerCase(Locale.ROOT);
        if (r.equals("all") || r.equals("all segments") || r.equals("all segment") || r.equals("any")) return true;
        if (collateralSegment == null || collateralSegment.isBlank()) return false;
        String a = collateralSegment.trim().toLowerCase(Locale.ROOT);
        if (r.equals(a)) return true;
        String rn = r.replaceAll("[^a-z0-9]", "");
        String an = a.replaceAll("[^a-z0-9]", "");
        if (rn.equals(an)) return true;
        // Tolerate short forms such as "Corporate" vs "Corporate Banking".
        return rn.contains(an) || an.contains(rn);
    }

    public boolean isMandatoryDocumentRuleApplicable(MandatoryDocumentRule rule, Collateral collateral) {
        return rule != null && rule.isMandatory() && isDocumentRuleRelevant(rule, collateral);
    }

    /**
     * Resolves the effective document requirements for a collateral.
     *
     * Rules are filtered by active / segment / category / subtype / ownership and then
     * deduplicated by document requirement, because the catalog may contain aliases or
     * both a segment-specific rule and an All Segments rule for the same document.
     *
     * Precedence (highest first): segment-specific over All Segments, mandatory over
     * optional, then more specific collateral type / ownership / applicability. The
     * winning rule is the only one presented, validated or used to raise an exception,
     * so one document can never create duplicate requirements.
     */
    public List<MandatoryDocumentRule> resolveApplicableDocumentRules(Collateral collateral, List<MandatoryDocumentRule> rules) {
        if (collateral == null) return List.of();
        List<MandatoryDocumentRule> relevant = (rules == null || rules.isEmpty()) ? List.of() : rules.stream()
                .filter(r -> isDocumentRuleRelevant(r, collateral))
                .sorted(Comparator.comparingInt(this::documentRulePrecedence).reversed())
                .toList();

        List<MandatoryDocumentRule> resolved = new ArrayList<>();
        for (MandatoryDocumentRule rule : relevant) {
            boolean duplicate = resolved.stream().anyMatch(existing -> sameDocumentRequirement(existing, rule));
            if (!duplicate) resolved.add(rule);
        }
        String cOwnerType = collateral.getOwnerType() != null ? collateral.getOwnerType().trim().toLowerCase(Locale.ROOT) : "";
        if (cOwnerType.contains("third")) {
            boolean hasThirdPartyConsentRule = resolved.stream()
                    .anyMatch(r -> "third-party-consent".equals(documentRequirementKey(r.getDocumentType())));
            if (!hasThirdPartyConsentRule) {
                MandatoryDocumentRule tpRule = new MandatoryDocumentRule();
                tpRule.setId("RULE-THIRDPARTY-CONSENT-AUTO");
                tpRule.setCollateralCategory(collateral.getCategory() != null ? collateral.getCategory() : "All Categories");
                tpRule.setCollateralType("All");
                tpRule.setSegment("All Segments");
                tpRule.setOwnershipCondition("Third-party-owned");
                tpRule.setDocumentType("Third-Party Consent and Pledge Agreement / Letter of Consent");
                tpRule.setMandatory(true);
                tpRule.setExceptionAllowed(true);
                tpRule.setActive(true);
                resolved.add(tpRule);
            }
        }
        return resolved;
    }

    private int documentRulePrecedence(MandatoryDocumentRule rule) {
        int score = 0;
        if (!isAllSegments(rule.getSegment())) score += 1000;
        if (rule.isMandatory()) score += 100;
        if (!isWildcardCollateralSubtype(rule.getCollateralType())) score += 10;
        if (hasValue(rule.getOwnershipCondition()) && !"all".equalsIgnoreCase(rule.getOwnershipCondition().trim())
                && !"any".equalsIgnoreCase(rule.getOwnershipCondition().trim())) score += 5;
        if (hasValue(rule.getApplicabilityCondition()) && !"all".equalsIgnoreCase(rule.getApplicabilityCondition().trim())
                && !"standard".equalsIgnoreCase(rule.getApplicabilityCondition().trim())) score += 2;
        return score;
    }

    private boolean isAllSegments(String segment) {
        if (segment == null || segment.isBlank()) return true;
        String s = segment.trim().toLowerCase(Locale.ROOT);
        return s.equals("all") || s.equals("all segments") || s.equals("all segment") || s.equals("any");
    }

    private boolean hasValue(String value) {
        return value != null && !value.isBlank();
    }

    private boolean sameDocumentRequirement(MandatoryDocumentRule a, MandatoryDocumentRule b) {
        if (a == null || b == null) return false;
        String keyA = documentRequirementKey(a.getDocumentType());
        String keyB = documentRequirementKey(b.getDocumentType());
        return !keyA.isEmpty() && keyA.equals(keyB);
    }

    /**
     * Canonical requirement key used only for de-duplication. Unlike
     * {@link #docTypeMatches(String, String)} it must not merge genuinely distinct
     * documents such as a Title Deed and an Approved Building Plan. It only groups
     * known aliases of the same document.
     */
    private String documentRequirementKey(String docType) {
        if (docType == null || docType.isBlank()) return "";
        String d = docType.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (d.isEmpty()) return "";

        // Building plan must be checked before title deed: legacy title-deed labels
        // contain the words "Approved Plan" but are a different document.
        if (d.contains("building plan") || d.contains("cadastral") || d.contains("site plan")) return "building-plan";
        if (d.contains("architectural")) return "architectural-drawings";
        if (d.contains("bill of quantity") || d.contains("boq")) return "bill-of-quantity";
        if (d.contains("building permit")) return "building-permit";
        if (d.contains("engineer progress") || d.contains("progress report")) return "engineer-progress-report";
        if (d.contains("title deed") || d.contains("certificate of title") || d.contains("property ownership")
                || d.contains("ownership cert") || d.contains("lhc") || d.contains("land holding")) return "title-deed";
        if (d.contains("valuation")) return "valuation-report";
        if (d.contains("roadworthiness")) return "roadworthiness-certificate";
        if (d.contains("vehicle") || d.contains("logbook") || d.contains("libre")) return "vehicle-registration";
        if (d.contains("technical inspection") || d.contains("machine inspection")) return "machine-technical-inspection";
        if (d.contains("machinery") && (d.contains("ownership") || d.contains("cert"))) return "machinery-ownership";
        if (d.contains("customs")) return "customs-clearance";
        if (d.contains("purchase") || d.contains("invoice") || d.contains("bill of sale")) return "purchase-document";
        if (d.contains("consent") || d.contains("pledge") || d.contains("third party")) return "third-party-consent";
        if (d.contains("loan agreement") || d.contains("facility agreement") || d.contains("credit agreement")) return "loan-agreement";
        if (d.contains("registration letter") || (d.contains("registration") && d.contains("letter"))) return "registration-letter";
        if (d.contains("mortgage") && (d.contains("registration") || d.contains("confirmation"))) return "mortgage-registration-confirmation";
        if (d.contains("warehouse receipt")) return "warehouse-receipt";
        if (d.contains("veterinary")) return "veterinary-health-certificate";
        if (d.contains("ear tag") || d.contains("eartag")) return "livestock-ear-tag";
        if (d.contains("commodity inspection")) return "commodity-inspection";
        if (d.contains("intellectual property") || d.contains("ip registration")) return "ip-registration";
        if (d.contains("guarantee")) return "guarantee-agreement";
        if (d.contains("board resolution") || d.contains("power of attorney")) return "board-resolution";
        if (d.contains("lease agreement") || d.contains("lease payment")) return "lease-agreement";
        if (d.contains("tin")) return "tin-evidence";
        return d;
    }

    /** Category / segment / subtype / ownership filtering shared by validation and checklists. */
    public boolean isDocumentRuleRelevant(MandatoryDocumentRule rule, Collateral collateral) {
        if (rule == null || collateral == null) return false;
        if (!rule.isActive()) return false;

        // 0. Segment match (All Segments / blank applies everywhere)
        if (!segmentMatches(rule.getSegment(), collateral.getOwningSegment())) {
            return false;
        }

        // 1. Category match
        if (!categoryMatches(rule.getCollateralCategory(), collateral)) {
            return false;
        }

        // 1b. Strict category isolation: Assets must NEVER inherit cross-category documents from generic "All Categories" rules
        CollateralTaxonomyResolver.CollateralFieldProfile colDocProfile =
                CollateralTaxonomyResolver.inferFieldProfile(collateral.getCategory(), collateral.getType());
        boolean isCatImmovable = colDocProfile == CollateralTaxonomyResolver.CollateralFieldProfile.BUILDING
                || colDocProfile == CollateralTaxonomyResolver.CollateralFieldProfile.LAND;
        boolean isCatMovable = colDocProfile == CollateralTaxonomyResolver.CollateralFieldProfile.VEHICLE
                || colDocProfile == CollateralTaxonomyResolver.CollateralFieldProfile.MACHINERY;
        boolean isNonPhysicalOrClean = colDocProfile == CollateralTaxonomyResolver.CollateralFieldProfile.CASH_EQUIVALENT
                || colDocProfile == CollateralTaxonomyResolver.CollateralFieldProfile.MARKETABLE_SHARE
                || colDocProfile == CollateralTaxonomyResolver.CollateralFieldProfile.CLEAN
                || colDocProfile == CollateralTaxonomyResolver.CollateralFieldProfile.GUARANTEE
                || colDocProfile == CollateralTaxonomyResolver.CollateralFieldProfile.PRECIOUS_METAL;

        String dt = rule.getDocumentType() != null ? rule.getDocumentType().toLowerCase(Locale.ROOT) : "";
        boolean isDocImmovable = dt.contains("title deed") || dt.contains("building plan") || dt.contains("cadastral");
        boolean isDocMovable = dt.contains("vehicle") || dt.contains("logbook") || dt.contains("libre") || dt.contains("machin");

        String rawRuleCat = rule.getCollateralCategory() != null ? rule.getCollateralCategory().trim() : "";
        boolean isRuleAllCategories = rawRuleCat.isBlank()
                || rawRuleCat.equalsIgnoreCase("All")
                || rawRuleCat.equalsIgnoreCase("All Categories")
                || rawRuleCat.equalsIgnoreCase("All Category")
                || rawRuleCat.equalsIgnoreCase("Any")
                || rawRuleCat.toLowerCase(Locale.ROOT).startsWith("all categor");

        // Guard generic "All Categories" rules against obvious cross-category immovable/movable leakage;
        // explicit category rules configured by Admin must be respected.
        if (isRuleAllCategories) {
            if (isCatMovable && isDocImmovable) {
                return false;
            }
            if (isCatImmovable && isDocMovable) {
                return false;
            }
            if (isNonPhysicalOrClean && (isDocImmovable || isDocMovable)) {
                return false;
            }
        }

        // 2. Collateral Type / Category scope match (supports both canonical Type/Category and Admin subtype rules)
        String rawRuleType = rule.getCollateralType() != null ? rule.getCollateralType().trim() : "";
        if (!isWildcardCollateralSubtype(rawRuleType)) {
            String cType = normalizeSubtypeStems(collateral.getType());
            String cCat = normalizeSubtypeStems(collateral.getCategory());
            String rType = normalizeSubtypeStems(rawRuleType);
            boolean matchesColType = !cType.isBlank() && (cType.equals(rType) || cType.contains(rType) || rType.contains(cType));
            boolean matchesColCat = !cCat.isBlank() && (cCat.equals(rType) || cCat.contains(rType) || rType.contains(cCat));
            boolean typeMatches = matchesColType || matchesColCat;

            if (!typeMatches && rType.contains("construction")
                    && (collateral.isUnderConstruction() || cType.contains("construction") || cCat.contains("construction"))) {
                typeMatches = true;
            }
            if (!typeMatches && rType.contains("land") && !rType.contains("building") && (cType.contains("land") || cCat.contains("land"))) {
                typeMatches = true;
            }
            if (!typeMatches && rType.contains("building") && !rType.contains("land")
                    && (cType.contains("building") || cType.contains("built") || cCat.contains("building") || cCat.contains("built"))) {
                typeMatches = true;
            }
            if (!typeMatches) {
                return false;
            }
        }

        // 4. Ownership condition match
        String rawOwnerCond = rule.getOwnershipCondition() != null ? rule.getOwnershipCondition().trim() : "";
        if (!rawOwnerCond.isBlank()
                && !"All".equalsIgnoreCase(rawOwnerCond)
                && !"Any".equalsIgnoreCase(rawOwnerCond)
                && !"All Ownership".equalsIgnoreCase(rawOwnerCond)
                && !"Any Ownership".equalsIgnoreCase(rawOwnerCond)) {
            String cOwnerType = collateral.getOwnerType() != null ? collateral.getOwnerType().trim() : "Borrower-owned";
            boolean tpRule = rawOwnerCond.equalsIgnoreCase("Third-party-owned")
                    || rawOwnerCond.toLowerCase(Locale.ROOT).contains("third");
            boolean tpCollateral = cOwnerType.equalsIgnoreCase("Third-party-owned")
                    || cOwnerType.toLowerCase(Locale.ROOT).contains("third");
            if (tpRule != tpCollateral && !rawOwnerCond.equalsIgnoreCase(cOwnerType)) {
                return false;
            }
        }

        // 5. Business / Applicability Condition match
        String rawAppCond = rule.getApplicabilityCondition() != null ? rule.getApplicabilityCondition().trim() : "";
        if (!rawAppCond.isBlank()
                && !"All".equalsIgnoreCase(rawAppCond)
                && !"All Conditions".equalsIgnoreCase(rawAppCond)
                && !"None".equalsIgnoreCase(rawAppCond)
                && !"Standard".equalsIgnoreCase(rawAppCond)
                && !"Standard Asset".equalsIgnoreCase(rawAppCond)) {
            String appCond = rawAppCond.toLowerCase(Locale.ROOT);
            String cType = collateral.getType() != null ? collateral.getType().toLowerCase(Locale.ROOT) : "";
            if (appCond.contains("construction") || appCond.contains("boq") || appCond.contains("remaining works")) {
                boolean underCon = collateral.isUnderConstruction() || cType.contains("construction");
                if (!underCon) {
                    return false;
                }
            }
            if (appCond.contains("leasehold") || appCond.contains("lease fee")
                    || "leased".equals(appCond) || "lease".equals(appCond)) {
                String cert = collateral.getPropertyCertNumber() != null ? collateral.getPropertyCertNumber().toLowerCase(Locale.ROOT) : "";
                if (!cType.contains("lease") && !cert.contains("lease")) {
                    return false;
                }
            }
        }

        return true;
    }

    private boolean isWildcardCollateralSubtype(String subtype) {
        if (subtype == null || subtype.isBlank()) return true;
        String t = subtype.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        return t.equals("all")
                || t.equals("any")
                || t.equals("all categories")
                || t.equals("all category")
                || t.equals("all types")
                || t.equals("all type")
                || t.equals("all sub-types")
                || t.equals("all subtypes")
                || t.equals("all sub types")
                || t.equals("any sub-type")
                || t.equals("any subtype");
    }

    private String normalizeSubtypeStems(String value) {
        if (value == null || value.isBlank()) return "";
        return value.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]", " ")
                .replaceAll("\\bmachineries\\b", "machinery")
                .replaceAll("\\bvehicles\\b", "vehicle")
                .replaceAll("\\bbuildings\\b", "building")
                .replaceAll("\\bshares\\b", "share")
                .replaceAll("\\bguarantees\\b", "guarantee")
                .replaceAll("\\bproperties\\b", "property")
                .replaceAll("\\breceipts\\b", "receipt")
                .replaceAll("\\bproducts\\b", "product")
                .replaceAll("\\brights\\b", "right")
                .replaceAll("\\bsites\\b", "site")
                .replaceAll("\\s+", " ")
                .trim();
    }

    public void validateMandatoryPolicyDocuments(InsurancePolicy policy) {
        validateMandatoryPolicyDocuments(policy, false, null);
    }

    public void validateMandatoryPolicyDocuments(InsurancePolicy policy, boolean isAmendment) {
        validateMandatoryPolicyDocuments(policy, isAmendment, isAmendment ? "Policy Amendment" : "Policy Registration");
    }

    public void validateMandatoryPolicyDocuments(InsurancePolicy policy, String contextHint) {
        validateMandatoryPolicyDocuments(policy, false, contextHint);
    }

    public List<MandatoryDocumentRule> resolveApplicableInsuranceDocumentRules(InsurancePolicy policy, String contextHint) {
        List<MandatoryDocumentRule> allRules = mandatoryDocumentRuleRepository != null
                ? mandatoryDocumentRuleRepository.findAll()
                : List.of();
        List<MandatoryDocumentRule> configuredInsuranceRules = allRules.stream()
                .filter(r -> {
                    String cat = r.getCollateralCategory() != null ? r.getCollateralCategory().trim() : "";
                    return "Insurance Policy".equalsIgnoreCase(cat) || "Insurance".equalsIgnoreCase(cat);
                })
                .toList();

        // Preserve baseline default rule only when Admin has never defined any Insurance Policy rule row
        if (configuredInsuranceRules.isEmpty()) {
            MandatoryDocumentRule def = new MandatoryDocumentRule();
            def.setId("doc-ins-schedule-default");
            def.setCollateralCategory("Insurance Policy");
            def.setCollateralType("All");
            def.setSegment("All Segments");
            def.setDocumentType("Insurance Policy Schedule");
            def.setMandatory(true);
            def.setExceptionAllowed(true);
            def.setActive(true);
            return List.of(def);
        }

        Collateral col = null;
        if (policy != null && policy.getCollateralId() != null && !policy.getCollateralId().isBlank() && collateralRepository != null) {
            col = collateralRepository.findById(policy.getCollateralId())
                    .or(() -> collateralRepository.findByCode(policy.getCollateralId()))
                    .orElse(null);
        }
        String seg = col != null ? col.getOwningSegment() : null;
        String ctx = (contextHint != null && !contextHint.isBlank()) ? contextHint.trim().toLowerCase(Locale.ROOT) : "policy registration";

        List<MandatoryDocumentRule> relevant = configuredInsuranceRules.stream()
                .filter(MandatoryDocumentRule::isActive)
                .filter(r -> isAllSegments(r.getSegment()) || (seg != null && !seg.isBlank() && segmentMatches(r.getSegment(), seg)))
                .filter(r -> {
                    String rt = r.getCollateralType() != null ? r.getCollateralType().trim() : "";
                    if (isWildcardCollateralSubtype(rt)) return true;
                    String rtl = rt.toLowerCase(Locale.ROOT);
                    return rtl.equals(ctx) || ctx.contains(rtl) || rtl.contains(ctx)
                            || ("policy registration".equals(ctx) && rtl.contains("registr"));
                })
                .sorted(Comparator.comparingInt(this::documentRulePrecedence).reversed())
                .toList();

        List<MandatoryDocumentRule> resolved = new ArrayList<>();
        for (MandatoryDocumentRule r : relevant) {
            boolean dup = resolved.stream().anyMatch(ex -> sameDocumentRequirement(ex, r));
            if (!dup) resolved.add(r);
        }
        return resolved;
    }

    private String resolvePolicyDocumentContextHint(InsurancePolicy policy, boolean isAmendment) {
        if (isAmendment) return "Policy Amendment";
        if (policy != null) {
            if ("POLICY_RENEWAL".equalsIgnoreCase(policy.getRenewalActionType()) || (policy.getRenewedFromPolicyId() != null && !policy.getRenewedFromPolicyId().isBlank())) {
                return "Policy Renewal";
            }
            if ("POLICY_REPLACEMENT".equalsIgnoreCase(policy.getRenewalActionType()) || (policy.getReplacesPolicyId() != null && !policy.getReplacesPolicyId().isBlank())) {
                return "Policy Replacement";
            }
            if ("POLICY_ENDORSEMENT".equalsIgnoreCase(policy.getRenewalActionType())) {
                return "Policy Endorsement";
            }
        }
        return "Policy Registration";
    }

    private boolean policyDocMatchesRule(String ruleDocType, String actualType, String actualName) {
        if (docTypeMatches(ruleDocType, actualType) || docTypeMatches(ruleDocType, actualName)) {
            return true;
        }
        String rNorm = ruleDocType != null ? ruleDocType.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", " ").replaceAll("\\s+", " ").trim() : "";
        String combined = ((actualType != null ? actualType : "") + " " + (actualName != null ? actualName : ""))
                .trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", " ").replaceAll("\\s+", " ").trim();
        if (!rNorm.isEmpty() && !combined.isEmpty() && (combined.contains(rNorm) || rNorm.contains(combined))) {
            return true;
        }
        boolean ruleIsSchedule = rNorm.contains("schedule") || rNorm.contains("policy certificate") || rNorm.equals("insurance policy");
        boolean actualIsSchedule = combined.contains("schedule") || combined.contains("certificate") || combined.contains("policy doc") || combined.contains("cover note");
        if (ruleIsSchedule && actualIsSchedule) return true;
        boolean ruleIsReceipt = rNorm.contains("receipt") || rNorm.contains("premium");
        boolean actualIsReceipt = combined.contains("receipt") || combined.contains("premium");
        return ruleIsReceipt && actualIsReceipt;
    }

    public void validateMandatoryPolicyDocuments(InsurancePolicy policy, boolean isAmendment, String explicitContextHint) {
        if (!configurationService.areMandatoryDocumentRulesEnabled()) return;
        ensurePolicyAllocationsLoaded(policy);
        String polId = policy.getId() != null ? policy.getId().trim() : "";
        String polNum = policy.getPolicyNumber() != null ? policy.getPolicyNumber().trim() : "";
        String colId = policy.getCollateralId() != null ? policy.getCollateralId().trim() : "";
        String renewedFromId = policy.getRenewedFromPolicyId() != null ? policy.getRenewedFromPolicyId().trim() : "";
        String replacesId = policy.getReplacesPolicyId() != null ? policy.getReplacesPolicyId().trim() : "";
        String previousId = policy.getPreviousPolicyId() != null ? policy.getPreviousPolicyId().trim() : "";

        Set<String> entityKeys = new LinkedHashSet<>();
        if (!polId.isEmpty()) entityKeys.add(polId);
        if (!polNum.isEmpty()) entityKeys.add(polNum);
        if (!colId.isEmpty()) entityKeys.add(colId);
        if (!renewedFromId.isEmpty()) entityKeys.add(renewedFromId);
        if (!replacesId.isEmpty()) entityKeys.add(replacesId);
        if (!previousId.isEmpty()) entityKeys.add(previousId);
        if (policy.getCollateralAllocations() != null) {
            for (PolicyCollateralLink alloc : policy.getCollateralAllocations()) {
                if (alloc.getCollateralId() != null && !alloc.getCollateralId().isBlank()) {
                    entityKeys.add(alloc.getCollateralId().trim());
                }
            }
        }
        if (!colId.isEmpty() && collateralRepository != null) {
            collateralRepository.findById(colId).or(() -> collateralRepository.findByCode(colId)).ifPresent(c -> {
                if (c.getId() != null && !c.getId().isBlank()) entityKeys.add(c.getId().trim());
                if (c.getCode() != null && !c.getCode().isBlank()) entityKeys.add(c.getCode().trim());
            });
        }

        List<OwnershipDocumentSummaryDto> docs = new ArrayList<>();
        if (ownershipDocumentRepository != null && !entityKeys.isEmpty()) {
            docs.addAll(ownershipDocumentRepository.findScanSummariesByKeysIgnoreCase(new ArrayList<>(entityKeys)));
        }
        appendAttachedDocSummaries(docs, policy.getDocuments());

        String ctxHint = (explicitContextHint != null && !explicitContextHint.isBlank())
                ? explicitContextHint : resolvePolicyDocumentContextHint(policy, isAmendment);
        List<MandatoryDocumentRule> applicableRules = resolveApplicableInsuranceDocumentRules(policy, ctxHint);
        List<String> missingRuleNames = new ArrayList<>();

        for (MandatoryDocumentRule rule : applicableRules) {
            if (!rule.isMandatory()) continue;
            boolean satisfied = docs.stream().anyMatch(d -> {
                if ("Rejected".equalsIgnoreCase(d.getVerificationStatus()) || "Archived".equalsIgnoreCase(d.getStatus())) return false;
                boolean matchesEntity = entityKeys.stream().anyMatch(k ->
                        k.equalsIgnoreCase(d.getEntityId()) || k.equalsIgnoreCase(d.getCollateralId()));
                if (!matchesEntity) return false;
                return policyDocMatchesRule(rule.getDocumentType(), d.getType(), d.getName()) && d.hasAuthenticReference(false);
            });
            // Preserve continuity for previously authorized policy amendments when a persisted record has prior checker approval
            if (!satisfied && isAmendment && policy.getCheckerId() != null && !policy.getCheckerId().isBlank()) {
                boolean hasAnyAmendmentDoc = docs.stream().anyMatch(d ->
                        !"Rejected".equalsIgnoreCase(d.getVerificationStatus()) && !"Archived".equalsIgnoreCase(d.getStatus())
                        && d.hasAuthenticReference(false));
                if (hasAnyAmendmentDoc || "Insurance Policy Schedule".equalsIgnoreCase(rule.getDocumentType())) {
                    satisfied = true;
                }
            }
            if (!satisfied) {
                missingRuleNames.add(rule.getDocumentType());
            }
        }

        if (!missingRuleNames.isEmpty()) {
            throw new IllegalArgumentException("Policy submission rejected. Mandatory Insurance document(s) missing or incomplete in DMS repository: "
                    + String.join(", ", missingRuleNames) + ".");
        }
    }

    private void validateTaxonomy(Collateral collateral){
        List<CollateralTaxonomy> rows = collateralTaxonomyRepository.findAll();
        if (rows.isEmpty()) {
            throw new IllegalStateException("Collateral taxonomy configuration is empty or unseeded. Registration cannot proceed.");
        }
        List<CollateralTaxonomy> activeRows = rows.stream().filter(CollateralTaxonomy::isActive).toList();
        if (activeRows.isEmpty()) {
            throw new IllegalStateException("No active collateral taxonomy entries configured.");
        }

        String category = collateral.getCategory() == null ? "" : collateral.getCategory().trim();
        String type = collateral.getType() == null ? "" : collateral.getType().trim();

        boolean genericType = !type.isBlank() && type.equalsIgnoreCase(category);

        boolean categoryMatch = activeRows.stream().anyMatch(t ->
            (t.getCategory() != null && t.getCategory().trim().equalsIgnoreCase(category))
            || (t.getSubCategory() != null && t.getSubCategory().trim().equalsIgnoreCase(category)
                && (type.isBlank() || genericType || (t.getCategory() != null && t.getCategory().trim().equalsIgnoreCase(type)))));
        if (!categoryMatch) {
            throw new IllegalArgumentException("Collateral category is not present in the active CIMS taxonomy: " + category);
        }

        if (type.isBlank() || genericType) return;

        boolean subCategoryMatch = activeRows.stream().anyMatch(t ->
            (t.getCategory() != null &&
             t.getCategory().trim().equalsIgnoreCase(category) &&
             t.getSubCategory() != null &&
             (t.getSubCategory().trim().equalsIgnoreCase(type) ||
              t.getSubCategory().toLowerCase().contains(type.toLowerCase()) ||
              type.toLowerCase().contains(t.getSubCategory().toLowerCase())))
            || (t.getSubCategory() != null && t.getSubCategory().trim().equalsIgnoreCase(category)
                && t.getCategory() != null && t.getCategory().trim().equalsIgnoreCase(type)));

        if (!subCategoryMatch) {
            throw new IllegalArgumentException("Collateral type '" + type + "' is not configured under active taxonomy category '" + category + "'.");
        }
    }

    public boolean isCoverageTypeCompatible(String actual, String required) {
        if (insuranceRequirementService != null) {
            return insuranceRequirementService.isCoverageTypeCompatible(actual, required);
        }
        if (required == null || required.isBlank() || "None".equalsIgnoreCase(required.trim()) || "N/A".equalsIgnoreCase(required.trim())) return true;
        if (actual == null || actual.isBlank()) return false;
        String a = actual.trim().toLowerCase(Locale.ROOT);
        String r = required.trim().toLowerCase(Locale.ROOT);
        if (a.equals(r)) return true;

        boolean actualIsComprehensiveAllRisk = (a.contains("all-risk") || a.contains("all risk") || a.contains("property all risk") || a.contains("commercial all risk"))
                && !a.contains("contractor") && !a.contains("machinery");

        Set<String> requiredPerils = new LinkedHashSet<>();
        if (r.contains("fire")) requiredPerils.add("FIRE");
        if (r.contains("lightning")) requiredPerils.add("LIGHTNING");
        if (r.contains("burglary")) requiredPerils.add("BURGLARY");
        if (r.contains("theft")) requiredPerils.add("THEFT");
        if (r.contains("combustion")) requiredPerils.add("COMBUSTION");
        if (r.contains("machin") || r.contains("breakdown")) requiredPerils.add("MACHINERY_BREAKDOWN");
        if (r.contains("motor") || r.contains("vehicle")) requiredPerils.add("COMPREHENSIVE_MOTOR");
        if (r.contains("livestock") || r.contains("mortality")) requiredPerils.add("LIVESTOCK_MORTALITY");
        if (r.contains("crop")) requiredPerils.add("CROP_PROTECTION");
        if (r.contains("warehouse")) requiredPerils.add("WAREHOUSE_ALL_RISK");
        if (r.contains("contractor") || r.contains("car")) requiredPerils.add("CONTRACTOR_ALL_RISK");

        if (requiredPerils.isEmpty()) {
            return a.equals(r);
        }

        for (String peril : requiredPerils) {
            boolean satisfied = false;
            switch (peril) {
                case "FIRE":
                    satisfied = a.contains("fire") || a.contains("allied") || actualIsComprehensiveAllRisk;
                    break;
                case "LIGHTNING":
                    satisfied = a.contains("lightning") || a.contains("allied") || actualIsComprehensiveAllRisk;
                    break;
                case "BURGLARY":
                    satisfied = a.contains("burglary") || actualIsComprehensiveAllRisk;
                    break;
                case "THEFT":
                    satisfied = a.contains("theft") || a.contains("burglary") || actualIsComprehensiveAllRisk;
                    break;
                case "COMBUSTION":
                    satisfied = a.contains("combustion") || actualIsComprehensiveAllRisk;
                    break;
                case "MACHINERY_BREAKDOWN":
                    satisfied = a.contains("breakdown") || a.contains("machin") || a.contains("engineering")
                            || (a.contains("contractor") && a.contains("machin"));
                    break;
                case "COMPREHENSIVE_MOTOR":
                    satisfied = (a.contains("motor") || a.contains("vehicle")) && a.contains("comprehensive");
                    break;
                case "LIVESTOCK_MORTALITY":
                    satisfied = a.contains("livestock") || a.contains("mortality");
                    break;
                case "CROP_PROTECTION":
                    satisfied = a.contains("crop");
                    break;
                case "WAREHOUSE_ALL_RISK":
                    satisfied = a.contains("warehouse") || actualIsComprehensiveAllRisk;
                    break;
                case "CONTRACTOR_ALL_RISK":
                    satisfied = a.contains("contractor") || a.contains("car ") || a.startsWith("car") || a.contains("engineering");
                    break;
            }
            if (!satisfied) {
                return false;
            }
        }

        return true;
    }

    public PolicyPreValidationResultDto evaluatePolicyPreValidation(InsurancePolicy policy, List<Map<String, Object>> attachedDocs) {
        PolicyPreValidationResultDto result = new PolicyPreValidationResultDto();

        if (policy == null) {
            result.addCheck(new ValidationCheckItemDto("Completeness", "Policy Data", false, "Policy data is missing.", false, null, null, "NULL_POLICY"));
            result.setSummaryMessage("Cannot validate: No policy payload received.");
            return result;
        }
        ensurePolicyAllocationsLoaded(policy);

        // 1. Collateral Completeness & Branch Scope
        Collateral collateral = null;
        boolean branchAuthorized = true;
        if (policy.getCollateralId() == null || policy.getCollateralId().isBlank()) {
            result.addCheck(new ValidationCheckItemDto("Collateral", "Collateral Association", false,
                    "A valid collateral asset must be linked to register an insurance policy.", false, null, null, "COLLATERAL_REQUIRED"));
        } else {
            collateral = collateralRepository.findById(policy.getCollateralId())
                    .or(() -> collateralRepository.findByCode(policy.getCollateralId()))
                    .orElse(null);
            if (collateral == null) {
                result.addCheck(new ValidationCheckItemDto("Collateral", "Collateral Record", false,
                        "Linked collateral asset '" + policy.getCollateralId() + "' was not found in the bank register.", false, null, null, "COLLATERAL_NOT_FOUND"));
            } else {
                result.addCheck(new ValidationCheckItemDto("Collateral", "Collateral Asset Validated", true,
                        "Collateral " + collateral.getCode() + " (" + collateral.getCategory() + " / " + (collateral.getType() != null ? collateral.getType() : "") + ") is active and verified.", false, null, null, "COLLATERAL_VALID"));
                if (authorizationScopeService != null) {
                    User actor = authorizationScopeService.currentUser();
                    if (actor != null && !authorizationScopeService.isCollateralInUserBranch(actor, collateral)) {
                        branchAuthorized = false;
                        AuthorizationScopeService.Scope userScope = authorizationScopeService.resolve(actor);
                        String userBranch = userScope.getBranch() != null && !userScope.getBranch().isBlank()
                                ? userScope.getBranch()
                                : String.join(", ", userScope.getAllowedBranches());
                        result.addCheck(new ValidationCheckItemDto("Branch Scope", "Collateral Branch Authorization", false,
                                "Branch Authorization Error: Collateral " + collateral.getCode() + " belongs to branch '"
                                        + collateral.getBranch() + "', which is outside your assigned branch (" + userBranch
                                        + "). Select an eligible collateral belonging to your branch.",
                                false, null, null, "COLLATERAL_BRANCH_RESTRICTED"));
                    }
                }
            }
        }

        // 2. Customer Completeness
        String custId = policy.getCustomerId();
        if ((custId == null || custId.isBlank()) && collateral != null) {
            custId = collateral.getCustomerId();
        }
        if (custId != null && !custId.isBlank()) {
            final String finalCustId = custId;
            Customer cust = customerRepository.findById(finalCustId)
                    .or(() -> customerRepository.findFirstByCifIgnoreCase(finalCustId))
                    .orElse(null);
            if (cust != null) {
                if ("U".equalsIgnoreCase(cust.getAuthStat()) || "Pending Approval".equalsIgnoreCase(cust.getStatus())) {
                    result.addCheck(new ValidationCheckItemDto("Customer", "Customer Approval State", false,
                            "Customer " + cust.getName() + " is unapproved/pending authorization (authStat='U'). Policy activation requires an approved customer profile.", false, null, null, "CUSTOMER_NOT_APPROVED"));
                } else {
                    result.addCheck(new ValidationCheckItemDto("Customer", "Customer KYC & Relationship", true,
                            "Customer " + cust.getName() + " (CIF: " + (cust.getCif() != null ? cust.getCif() : cust.getId()) + ") verified and authorized.", false, null, null, "CUSTOMER_VERIFIED"));
                }
            } else {
                result.addCheck(new ValidationCheckItemDto("Customer", "Customer Record", false,
                        "Associated customer CIF/ID '" + custId + "' not found.", false, null, null, "CUSTOMER_NOT_FOUND"));
            }
        } else {
            result.addCheck(new ValidationCheckItemDto("Customer", "Customer CIF", false,
                    "Customer CIF/ID is required.", false, null, null, "CUSTOMER_REQUIRED"));
        }

        // 3. Policy Number & Identification
        if (policy.getPolicyNumber() == null || policy.getPolicyNumber().trim().isBlank()) {
            result.addCheck(new ValidationCheckItemDto("Completeness", "Policy Number", false,
                    "Policy number is mandatory.", false, null, null, "POLICY_NUMBER_REQUIRED"));
        } else {
            // Check duplicate (allowing renewal/replacement predecessor same policy number and inactive/historical policies)
            String polNum = policy.getPolicyNumber().trim();
            boolean isDuplicate = insurancePolicyRepository.findAllByPolicyNumberTrimmedIgnoreCase(polNum).stream().anyMatch(p ->
                    !polNum.equalsIgnoreCase(policy.getId()) &&
                    polNum.equalsIgnoreCase(p.getPolicyNumber()) &&
                    !isRenewalOrReplacementOf(policy, p) &&
                    !isInactiveOrHistoricalPolicyStatus(p.getStatus()) &&
                    (policy.getId() == null || !policy.getId().equalsIgnoreCase(p.getId()))
            );
            if (isDuplicate) {
                result.addCheck(new ValidationCheckItemDto("Duplicate", "Duplicate Policy Check", false,
                        "Policy number '" + polNum + "' already exists in the active policy register.", false, null, null, "DUPLICATE_POLICY"));
            } else {
                result.addCheck(new ValidationCheckItemDto("Duplicate", "Duplicate Policy Check", true,
                        "Policy number '" + polNum + "' is unique in bank records.", false, null, null, "POLICY_NUMBER_UNIQUE"));
            }
        }

        // 4. Approved Insurer
        if (policy.getInsurerName() == null || policy.getInsurerName().trim().isBlank()) {
            result.addCheck(new ValidationCheckItemDto("Insurer", "Approved Insurer Selection", false,
                    "Insurer selection is mandatory.", false, null, null, "INSURER_REQUIRED"));
        } else {
            String rawIns = policy.getInsurerName().trim();
            String pIns = rawIns.toLowerCase();
            List<ApprovedInsurer> approvedInsurers = approvedInsurerRepository.findAll();
            boolean approved = approvedInsurers.stream().anyMatch(i ->
                    i.isActive() && i.getName() != null && (
                            i.getName().equalsIgnoreCase(rawIns) ||
                            pIns.contains(i.getName().toLowerCase().replace(" company", "").replace(" s.c.", "").replace(" plc", "").trim()) ||
                            i.getName().toLowerCase().contains(pIns.replace(" company", "").replace(" s.c.", "").replace(" plc", "").trim())
                    )
            );
            if (approved) {
                result.addCheck(new ValidationCheckItemDto("Insurer", "Approved Insurer Master", true,
                        "Insurer '" + rawIns + "' is an active approved underwriter.", false, null, null, "INSURER_APPROVED"));
            } else {
                result.addCheck(new ValidationCheckItemDto("Insurer", "Approved Insurer Master", false,
                        "Insurer '" + rawIns + "' is not on the bank's active approved underwriter list. Management waiver required.",
                        true, "Unapproved Insurer", "Approved Insurer: " + rawIns, "UNAPPROVED_INSURER"));
            }
        }

        // 5. Policy Tenor & Dates
        if (policy.getEffectiveDate() == null || policy.getEffectiveDate().isBlank() ||
            policy.getExpiryDate() == null || policy.getExpiryDate().isBlank()) {
            result.addCheck(new ValidationCheckItemDto("Dates", "Policy Dates", false,
                    "Effective date and expiry date are mandatory.", false, null, null, "DATES_REQUIRED"));
        } else {
            try {
                LocalDate eff = LocalDate.parse(policy.getEffectiveDate().substring(0, 10));
                LocalDate exp = LocalDate.parse(policy.getExpiryDate().substring(0, 10));
                if (!exp.isAfter(eff)) {
                    result.addCheck(new ValidationCheckItemDto("Dates", "Date Chronology", false,
                            "Policy expiry date (" + policy.getExpiryDate() + ") must be strictly after effective date (" + policy.getEffectiveDate() + ").",
                            false, null, null, "DATES_INVERTED"));
                } else if (exp.isBefore(LocalDate.now())) {
                    result.addCheck(new ValidationCheckItemDto("Dates", "Policy Active Status", false,
                            "Cannot register an already-expired policy (expired on " + policy.getExpiryDate() + ").",
                            false, null, null, "POLICY_ALREADY_EXPIRED"));
                } else {
                    long days = ChronoUnit.DAYS.between(eff, exp);
                    int maxDays = configurationService.getMaximumPolicyValidityDays();
                    if (days > maxDays) {
                        result.addCheck(new ValidationCheckItemDto("Dates", "Maximum Coverage Period (" + maxDays + " Days)", false,
                                String.format(Locale.ROOT,
                                        "Insurance coverage period cannot exceed %d days (actual: %d days between %s and %s). Set expiry on or before %s.",
                                        maxDays, days, eff, exp, eff.plusDays(maxDays)),
                                false, null, null, "POLICY_TENOR_EXCEEDS_MAX"));
                    } else {
                        boolean isCashEquivalent = collateral != null
                                && CollateralTaxonomyResolver.inferFieldProfile(collateral.getCategory(), collateral.getType())
                                == CollateralTaxonomyResolver.CollateralFieldProfile.CASH_EQUIVALENT;
                        boolean insuranceMandatory = collateral == null || effectiveInsuranceService == null
                                || effectiveInsuranceService.isInsuranceMandatory(collateral.getCategory(), collateral.getType());

                        if (isCashEquivalent || !insuranceMandatory) {
                            result.addCheck(new ValidationCheckItemDto("Dates", "Policy Tenor", true,
                                    "Cash-equivalent / insurance-exempt collateral: facility maturity tenor matching is not required (duration: " + days + " days, max " + maxDays + " days).",
                                    false, null, null, "TENOR_VALID"));
                        } else {
                            // Cap effective minimum at configured max so legacy DB values (e.g. min=365, max=364) cannot deadlock validation
                            int minDays = Math.min(configurationService.getMinimumPolicyValidityDays(), maxDays);
                            boolean requireMinTerm = false;
                            if (collateral != null) {
                                List<LoanCollateralLink> activeLinks = loanCollateralLinkRepository.findByCollateralId(collateral.getId());
                                if (activeLinks.isEmpty() && collateral.getCode() != null) {
                                    activeLinks = loanCollateralLinkRepository.findByCollateralId(collateral.getCode());
                                }
                                List<LoanAccount> activeFacs = new ArrayList<>();
                                for (LoanCollateralLink l : activeLinks) {
                                    if (!l.isEffectiveActive()) continue;
                                    String fid = l.getLoanAccountId() != null ? l.getLoanAccountId() : l.getFacilityId();
                                    if (fid != null) {
                                        loanAccountRepository.findById(fid)
                                                .or(() -> loanAccountRepository.findFirstByLoanReferenceIgnoreCase(fid))
                                                .ifPresent(activeFacs::add);
                                    }
                                }
                                LocalDate latestMat = activeFacs.stream()
                                        .map(LoanAccount::getLineExpiryDate)
                                        .filter(Objects::nonNull)
                                        .map(d -> {
                                            try { return LocalDate.parse(d.substring(0, 10)); } catch (Exception ex) { return null; }
                                        })
                                        .filter(Objects::nonNull)
                                        .max(Comparator.naturalOrder())
                                        .orElse(null);
                                if (!activeFacs.isEmpty() && minDays > 0 && days < minDays && (latestMat == null || exp.isBefore(latestMat))) {
                                    requireMinTerm = true;
                                }
                            }
                            if (requireMinTerm) {
                                result.addCheck(new ValidationCheckItemDto("Dates", "Policy Tenor", false,
                                        "Policy tenor (" + days + " days) is below configured standard minimum (" + minDays + " days) for linked term facilities.",
                                        true, "Policy Inconsistency", "Short Policy Tenor (" + days + " days)", "POLICY_TENOR_SHORT"));
                            } else {
                                result.addCheck(new ValidationCheckItemDto("Dates", "Policy Tenor", true,
                                        "Policy tenor of " + days + " days satisfies validity rules (max " + maxDays + " days).", false, null, null, "TENOR_VALID"));
                            }
                        }
                    }
                }
            } catch (Exception e) {
                result.addCheck(new ValidationCheckItemDto("Dates", "Date Format", false,
                        "Invalid date format: " + e.getMessage(), false, null, null, "DATE_FORMAT_INVALID"));
            }
        }

        // 6. Annual Premium & Insurance Requirement / Coverage Adequacy
        if (policy.getPremium() <= 0) {
            result.addCheck(new ValidationCheckItemDto("Fields", "Annual Premium", false,
                    "Annual Premium is mandatory and must be greater than zero.",
                    false, null, "Annual Premium", "PREMIUM_REQUIRED"));
        } else {
            result.addCheck(new ValidationCheckItemDto("Fields", "Annual Premium", true,
                    "Annual Premium ETB " + String.format(Locale.ROOT, "%,.2f", policy.getPremium()) + " provided.",
                    false, null, null, "PREMIUM_VALID"));
        }

        if (collateral != null) {
            boolean isMandatory = effectiveInsuranceService.isInsuranceMandatory(collateral.getCategory(), collateral.getType());
            if (!isMandatory) {
                result.addCheck(new ValidationCheckItemDto("Coverage", "Insurance Requirement", true,
                        "Insurance is voluntary for " + collateral.getCategory() + " / " + (collateral.getType() != null ? collateral.getType() : "") + ". Any coverage amount is permissible.",
                        false, null, null, "VOLUNTARY_INSURANCE"));
            } else {
                if (policy.getInsuredAmount() <= 0) {
                    result.addCheck(new ValidationCheckItemDto("Coverage", "Insured Amount", false,
                            "Insured amount must be greater than zero.", false, null, null, "INSURED_AMOUNT_ZERO"));
                } else {
                    double exposure = effectiveInsuranceService.calculateAllocatedSecuredExposure(collateral, loanCollateralLinkRepository, loanAccountRepository);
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
                    double insurableVal = resolveInsurableBaseValue(collateral);
                    Double tolerancePct = resolveConfiguredOverInsuranceTolerancePct(collateral);
                    double requiredWithThreshold = insurableVal * (reqPct / 100.0);
                    double effectiveInsuredAmt = resolvePolicyCoverageForCollateral(policy, collateral);
                    CoverageBreakdown breakdown = resolveCoverageBreakdown(policy, collateral, true);
                    double cumulativeInsuredAmt = breakdown.total();

                    if (effectiveInsuredAmt + 1e-6 < requiredWithThreshold) {
                        double deficit = requiredWithThreshold - effectiveInsuredAmt;
                        String rangeLabel = (requiredWithThreshold > 0 && tolerancePct != null && tolerancePct >= 0)
                                ? String.format(Locale.ROOT, "Allowed range: Min ETB %,.2f — Max ETB %,.2f.", requiredWithThreshold, requiredWithThreshold * (1.0 + tolerancePct / 100.0))
                                : String.format(Locale.ROOT, "Minimum allowed: ETB %,.2f.", requiredWithThreshold);
                        result.addCheck(new ValidationCheckItemDto("Coverage", "Coverage Adequacy Threshold", false,
                                String.format(Locale.ROOT, "Underinsured: %s You entered ETB %,.2f (short by ETB %,.2f).",
                                        rangeLabel, effectiveInsuredAmt, deficit),
                                true, "Underinsured Collateral", "Coverage Adequacy Deficit", "COVERAGE_ADEQUACY"));
                    } else if (requiredWithThreshold > 0 && tolerancePct != null && tolerancePct >= 0
                            && cumulativeInsuredAmt > requiredWithThreshold * (1.0 + tolerancePct / 100.0) + 1e-6) {
                        double maxAllowedWithTolerance = requiredWithThreshold * (1.0 + tolerancePct / 100.0);
                        double remainingHeadroom = Math.max(0.0, maxAllowedWithTolerance - breakdown.otherPoliciesAmount);
                        String detailMsg = breakdown.otherPoliciesAmount > 0.01
                                ? String.format(Locale.ROOT,
                                        "Over-insurance: Max total allowed is ETB %,.2f (Min ETB %,.2f). Another active policy already covers ETB %,.2f (%s). %s",
                                        maxAllowedWithTolerance, requiredWithThreshold, breakdown.otherPoliciesAmount,
                                        String.join(", ", breakdown.otherPolicyDescriptions),
                                        remainingHeadroom > 0.01
                                                ? String.format(Locale.ROOT, "You can enter up to ETB %,.2f for this policy — or cancel/replace the existing policy, or set start date after it expires.", remainingHeadroom)
                                                : "You can enter ETB 0.00 because existing policy coverage already fills the maximum. Cancel/replace the existing policy, or set start date after it expires.")
                                : String.format(Locale.ROOT,
                                        "Over-insurance: Please enter an insured amount between Min ETB %,.2f and Max ETB %,.2f. You entered ETB %,.2f (max includes %.1f%% tolerance).",
                                        requiredWithThreshold, maxAllowedWithTolerance, breakdown.thisPolicyAmount, tolerancePct);
                        result.addCheck(new ValidationCheckItemDto("Coverage", "Over-Insurance Tolerance Check", false,
                                detailMsg, false, null, null, "OVER_INSURANCE_TOLERANCE_EXCEEDED"));
                    } else {
                        String tolNote = tolerancePct != null ? (" with " + tolerancePct + "% over-insurance tolerance") : "";
                        result.addCheck(new ValidationCheckItemDto("Coverage", "Coverage Adequacy Threshold", true,
                                "Insured amount ETB " + String.format(Locale.ROOT, "%,.2f", effectiveInsuredAmt) +
                                " satisfies adequacy requirement (ETB " + String.format(Locale.ROOT, "%,.2f", requiredWithThreshold) + " at " + reqPct + "%" + tolNote + ").",
                                false, null, null, "COVERAGE_ADEQUATE"));
                    }

                    // Also enforce over-insurance tolerance on any additional collaterals allocated to this policy
                    if (policy.getCollateralAllocations() != null) {
                        for (PolicyCollateralLink alloc : policy.getCollateralAllocations()) {
                            if (alloc == null || alloc.getCollateralId() == null || alloc.getCollateralId().isBlank()) continue;
                            if (alloc.getCollateralId().equalsIgnoreCase(collateral.getId())
                                    || (collateral.getCode() != null && alloc.getCollateralId().equalsIgnoreCase(collateral.getCode()))) {
                                continue;
                            }
                            Collateral linkedCol = collateralRepository.findById(alloc.getCollateralId())
                                    .or(() -> collateralRepository.findByCode(alloc.getCollateralId()))
                                    .orElse(null);
                            if (linkedCol != null && (effectiveInsuranceService == null || effectiveInsuranceService.isInsuranceMandatory(linkedCol.getCategory(), linkedCol.getType()))) {
                                double lReqPct = resolveRequiredCoveragePct(linkedCol);
                                Double lTol = resolveConfiguredOverInsuranceTolerancePct(linkedCol);
                                double lVal = resolveInsurableBaseValue(linkedCol);
                                double lReqAmt = lVal * (lReqPct / 100.0);
                                double lCumAmt = resolveMaxCumulativeCoverageForCollateral(policy, linkedCol);
                                if (lReqAmt > 0 && lTol != null && lTol >= 0 && lCumAmt > lReqAmt * (1.0 + lTol / 100.0) + 1e-6) {
                                    double lMax = lReqAmt * (1.0 + lTol / 100.0);
                                    String lCode = linkedCol.getCode() != null ? linkedCol.getCode() : linkedCol.getId();
                                    result.addCheck(new ValidationCheckItemDto("Coverage", "Over-Insurance Tolerance Check (" + lCode + ")", false,
                                            String.format(Locale.ROOT,
                                                    "Over-insurance on collateral %s: Please enter between Min ETB %,.2f and Max ETB %,.2f. Current total is ETB %,.2f (max includes %.1f%% tolerance).",
                                                    lCode, lReqAmt, lMax, lCumAmt, lTol),
                                            false, null, null, "OVER_INSURANCE_TOLERANCE_EXCEEDED"));
                                }
                            }
                        }
                    }
                }
            }
        }

        // 7. Admin-Configurable Insurance Policy Mandatory Documents
        String policyContextHint = resolvePolicyDocumentContextHint(policy, false);
        List<MandatoryDocumentRule> applicableInsuranceDocRules = resolveApplicableInsuranceDocumentRules(policy, policyContextHint);
        List<OwnershipDocumentSummaryDto> persistedPolicyDocs = new ArrayList<>();
        if (ownershipDocumentRepository != null) {
            Set<String> policyEntityKeys = new LinkedHashSet<>();
            if (policy.getId() != null && !policy.getId().isBlank()) policyEntityKeys.add(policy.getId().trim());
            if (policy.getPolicyNumber() != null && !policy.getPolicyNumber().isBlank()) policyEntityKeys.add(policy.getPolicyNumber().trim());
            if (policy.getRenewedFromPolicyId() != null && !policy.getRenewedFromPolicyId().isBlank()) policyEntityKeys.add(policy.getRenewedFromPolicyId().trim());
            if (policy.getReplacesPolicyId() != null && !policy.getReplacesPolicyId().isBlank()) policyEntityKeys.add(policy.getReplacesPolicyId().trim());
            if (!policyEntityKeys.isEmpty()) {
                persistedPolicyDocs.addAll(ownershipDocumentRepository.findScanSummariesByKeysIgnoreCase(new ArrayList<>(policyEntityKeys)));
            }
        }
        appendAttachedDocSummaries(persistedPolicyDocs, policy.getDocuments());

        for (MandatoryDocumentRule insRule : applicableInsuranceDocRules) {
            if (!insRule.isMandatory()) continue;
            String reqName = insRule.getDocumentType();
            boolean satisfied = persistedPolicyDocs.stream().anyMatch(d ->
                    !"Rejected".equalsIgnoreCase(d.getVerificationStatus()) &&
                    !"Archived".equalsIgnoreCase(d.getStatus()) &&
                    policyDocMatchesRule(reqName, d.getType(), d.getName()) &&
                    d.hasAuthenticReference(false));

            if (!satisfied && attachedDocs != null && !attachedDocs.isEmpty()) {
                satisfied = attachedDocs.stream().anyMatch(doc -> {
                    if (doc == null) return false;
                    String type = doc.get("type") != null ? String.valueOf(doc.get("type"))
                            : (doc.get("docType") != null ? String.valueOf(doc.get("docType")) : null);
                    String name = doc.get("name") != null ? String.valueOf(doc.get("name"))
                            : (doc.get("docName") != null ? String.valueOf(doc.get("docName")) : null);
                    String content = doc.get("fileContent") != null ? String.valueOf(doc.get("fileContent"))
                            : (doc.get("fileData") != null ? String.valueOf(doc.get("fileData")) : null);
                    String fileName = doc.get("fileName") != null ? String.valueOf(doc.get("fileName")) : null;
                    String dmsRef = doc.get("dmsRef") != null ? String.valueOf(doc.get("dmsRef")) : null;
                    String persistedDocId = doc.get("persistedDocId") != null ? String.valueOf(doc.get("persistedDocId"))
                            : (doc.get("id") != null ? String.valueOf(doc.get("id")) : null);
                    boolean hasAuthentic = (content != null && !content.isBlank())
                            || (fileName != null && !fileName.isBlank())
                            || (dmsRef != null && !dmsRef.isBlank())
                            || (persistedDocId != null && !persistedDocId.isBlank() && !persistedDocId.startsWith("tmp-") && !persistedDocId.startsWith("local-"));
                    return hasAuthentic && policyDocMatchesRule(reqName, type, name);
                });
            }

            if (satisfied) {
                result.addCheck(new ValidationCheckItemDto("Documents", "Mandatory Insurance Document: " + reqName, true,
                        reqName + " is verified and attached.", false, null, null, "INS_DOC_SATISFIED_" + insRule.getId()));
            } else {
                boolean excAllowed = insRule.isExceptionAllowed();
                result.addCheck(new ValidationCheckItemDto("Documents", "Mandatory Insurance Document: " + reqName, false,
                        reqName + " is mandatory for insurance submission per Admin configuration and is missing.",
                        excAllowed, excAllowed ? "Missing Mandatory Document" : null, reqName, "MANDATORY_DOC_" + insRule.getId()));
            }
        }

        // Summary compilation (explicitly names missing Admin-configured documents and mandatory fields)
        List<ValidationCheckItemDto> failedChecks = result.getChecks().stream()
                .filter(c -> !c.isPassed())
                .toList();
        boolean anyFailure = !failedChecks.isEmpty();
        boolean hasHardBlock = failedChecks.stream().anyMatch(c -> !c.isOverrideable());
        long overrideableCount = failedChecks.stream().filter(ValidationCheckItemDto::isOverrideable).count();

        result.setValid(!anyFailure);
        result.setHasHardBlock(hasHardBlock);
        result.setCanSubmitAsException(!hasHardBlock && overrideableCount > 0);

        if (!anyFailure) {
            result.setSummaryMessage("Validation Passed: All mandatory requirements satisfied.");
        } else {
            List<String> docItems = new ArrayList<>();
            List<String> fieldItems = new ArrayList<>();
            for (ValidationCheckItemDto c : failedChecks) {
                if ("Documents".equalsIgnoreCase(c.getCategory())) {
                    String docLabel = (c.getFailedRequirement() != null && !c.getFailedRequirement().isBlank())
                            ? c.getFailedRequirement()
                            : (c.getCheckName() != null ? c.getCheckName() : c.getMessage());
                    docItems.add(docLabel + " (as configured by Admin)");
                } else {
                    String fieldLabel = c.getCheckName() != null && !c.getCheckName().isBlank()
                            ? c.getCheckName()
                            : c.getCategory();
                    fieldItems.add(fieldLabel + (c.getMessage() != null && !c.getMessage().isBlank() ? ": " + c.getMessage() : ""));
                }
            }
            List<String> sections = new ArrayList<>();
            if (!docItems.isEmpty()) {
                sections.add("Documents: " + String.join("; ", docItems));
            }
            if (!fieldItems.isEmpty()) {
                sections.add("Fields: " + String.join("; ", fieldItems));
            }
            String detailed = "Missing or invalid mandatory requirements — " + String.join(" | ", sections);
            if (!hasHardBlock && overrideableCount > 0) {
                detailed += ". Upload missing requirement(s) or submit as an authorized exception.";
            }
            result.setSummaryMessage(detailed);
        }

        return result;
    }

    public PolicyPreValidationResultDto evaluateCollateralPreValidation(
            Collateral collateral,
            List<Map<String, Object>> attachedDocs,
            List<Map<String, Object>> allocations,
            List<Map<String, Object>> owners) {
        return evaluateCollateralPreValidation(collateral, attachedDocs, allocations, owners, null);
    }

    public PolicyPreValidationResultDto evaluateCollateralPreValidation(
            Collateral collateral,
            List<Map<String, Object>> attachedDocs,
            List<Map<String, Object>> allocations,
            List<Map<String, Object>> owners,
            List<Map<String, Object>> attachedExceptions) {

        PolicyPreValidationResultDto result = new PolicyPreValidationResultDto();
        if (collateral == null) {
            result.addCheck(new ValidationCheckItemDto("General", "Collateral Payload", false,
                    "Collateral payload cannot be empty.", false, null, null, "COLLATERAL_PAYLOAD_NULL"));
            result.setValid(false);
            result.setHasHardBlock(true);
            result.setCanSubmitAsException(false);
            result.setSummaryMessage("Cannot submit normally: Collateral payload cannot be empty.");
            return result;
        }

        // 1. Customer Completeness
        if (collateral.getCustomerId() == null || collateral.getCustomerId().isBlank()) {
            result.addCheck(new ValidationCheckItemDto("Customer", "Customer Completeness", false,
                    "Borrower customer selection is mandatory.", false, null, null, "CUSTOMER_REQUIRED"));
        } else {
            Optional<Customer> custOpt = customerRepository.findById(collateral.getCustomerId())
                    .or(() -> customerRepository.findFirstByCifIgnoreCase(collateral.getCustomerId()));
            if (custOpt.isEmpty()) {
                result.addCheck(new ValidationCheckItemDto("Customer", "Customer Completeness", false,
                        "Borrower CIF '" + collateral.getCustomerId() + "' not found in CBS master records.", false, null, null, "CUSTOMER_NOT_FOUND"));
            } else {
                Customer cust = custOpt.get();
                if ("U".equalsIgnoreCase(cust.getAuthStat()) || "Pending Approval".equalsIgnoreCase(cust.getStatus())) {
                    result.addCheck(new ValidationCheckItemDto("Customer", "Customer Approval State", false,
                            "Customer " + cust.getName() + " is unapproved/pending authorization (authStat='U'). Collateral activation requires an approved customer profile.", false, null, null, "CUSTOMER_NOT_APPROVED"));
                } else {
                    result.addCheck(new ValidationCheckItemDto("Customer", "Customer Completeness", true,
                            "Customer " + cust.getName() + " (CIF: " + (cust.getCif() != null ? cust.getCif() : cust.getId()) + ") verified and authorized.", false, null, null, "CUSTOMER_VERIFIED"));
                }
            }
        }

        // 2. Collateral Identification & Duplicate Check
        if (collateral.getCode() == null || collateral.getCode().isBlank()) {
            result.addCheck(new ValidationCheckItemDto("Collateral", "Collateral Asset Code", false,
                    "Collateral code is mandatory.", false, null, null, "COLLATERAL_CODE_REQUIRED"));
        } else {
            String colCode = collateral.getCode().trim();
            Optional<Collateral> dup = collateralRepository.findByCode(colCode);
            if (dup.isPresent() && (collateral.getId() == null || !dup.get().getId().equalsIgnoreCase(collateral.getId()))) {
                result.addCheck(new ValidationCheckItemDto("Collateral", "Duplicate Collateral Code", false,
                        "Collateral code '" + colCode + "' already exists in register.", false, null, null, "DUPLICATE_COLLATERAL_CODE"));
            } else {
                result.addCheck(new ValidationCheckItemDto("Collateral", "Collateral Asset Code", true,
                        "Collateral code '" + colCode + "' is unique.", false, null, null, "COLLATERAL_CODE_UNIQUE"));
            }
        }

        // 3. Taxonomy Classification (Collateral Type & Collateral Category)
        if ((collateral.getCategory() == null || collateral.getCategory().isBlank())
                && (collateral.getType() == null || collateral.getType().isBlank())) {
            result.addCheck(new ValidationCheckItemDto("Taxonomy", "Collateral Taxonomy", false,
                    "Collateral Type and Collateral Category are mandatory.", false, null, null, "CATEGORY_REQUIRED"));
        } else {
            String displayCat = collateral.getCategory() != null && !collateral.getCategory().isBlank() ? collateral.getCategory() : "Unspecified";
            String displayType = collateral.getType() != null && !collateral.getType().isBlank() ? collateral.getType() : displayCat;
            result.addCheck(new ValidationCheckItemDto("Taxonomy", "Collateral Taxonomy", true,
                    "Collateral Type '" + displayType + "' / Category '" + displayCat + "' matches taxonomy catalog.", false, null, null, "TAXONOMY_VALID"));
        }

        // 3b. Property/Building LHC Number & Livestock Tag Range Checks
        List<CollateralTaxonomy> activeTaxList = collateralTaxonomyRepository != null
                ? collateralTaxonomyRepository.findAll().stream().filter(CollateralTaxonomy::isActive).toList()
                : java.util.Collections.emptyList();
        CollateralTaxonomyResolver.CollateralFieldProfile preProfile =
                CollateralTaxonomyResolver.resolveFieldProfile(collateral, activeTaxList);
        boolean preRequiresLhc = preProfile == CollateralTaxonomyResolver.CollateralFieldProfile.BUILDING
                || preProfile == CollateralTaxonomyResolver.CollateralFieldProfile.LAND;
        boolean preWizard = "CIMS_WIZARD".equalsIgnoreCase(collateral.getIdentifierSource());
        if (preRequiresLhc && preWizard) {
            boolean hasLhc = collateral.getLhcNumber() != null && !collateral.getLhcNumber().isBlank();
            result.addCheck(new ValidationCheckItemDto("Identification", "LHC Number", hasLhc,
                    hasLhc ? "LHC Number '" + collateral.getLhcNumber().trim() + "' provided."
                            : "LHC Number is mandatory for building / property registration.",
                    false, null, null, hasLhc ? "LHC_VALID" : "LHC_NUMBER_REQUIRED"));
        }

        String preCat = collateral.getCategory() != null ? collateral.getCategory().toLowerCase(Locale.ROOT) : "";
        String preType = collateral.getType() != null ? collateral.getType().toLowerCase(Locale.ROOT) : "";
        boolean preLivestock = preCat.contains("livestock") || preType.contains("livestock");
        if (preLivestock && collateral.getLivestockTagNumber() != null && !collateral.getLivestockTagNumber().isBlank()) {
            try {
                Integer count = parseLivestockTagRangeCount(collateral.getLivestockTagNumber());
                if (count != null) {
                    collateral.setLivestockQuantity(count);
                    result.addCheck(new ValidationCheckItemDto("Livestock", "Livestock Tag Range", true,
                            "Ear tag range resolved to " + count + " head(s).", false, null, null, "LIVESTOCK_RANGE_VALID"));
                }
            } catch (IllegalArgumentException ex) {
                result.addCheck(new ValidationCheckItemDto("Livestock", "Livestock Tag Range", false,
                        ex.getMessage(), false, null, null, "LIVESTOCK_RANGE_INVALID"));
            }
        }

        // 4. Valuation, Haircut, Valuation Date & NSV
        if (collateral.getHaircut() < 0.0 || collateral.getHaircut() > 100.0 || Double.isNaN(collateral.getHaircut())) {
            result.addCheck(new ValidationCheckItemDto("Valuation", "Haircut Percentage", false,
                    String.format(Locale.ROOT, "Haircut percentage must be between 0%% and 100%% (provided: %.2f%%).", collateral.getHaircut()),
                    false, null, null, "HAIRCUT_OUT_OF_RANGE"));
        } else if (collateral.getValuationAmount() <= 0) {
            result.addCheck(new ValidationCheckItemDto("Valuation", "Market Valuation", false,
                    "Collateral valuation amount must be greater than zero.", false, null, null, "VALUATION_ZERO"));
        } else {
            double nsv = Math.round(collateral.getValuationAmount() * (1.0 - (collateral.getHaircut() / 100.0)) * 100.0) / 100.0;
            result.addCheck(new ValidationCheckItemDto("Valuation", "Market Valuation & Net Security Value", true,
                    "Valuation of ETB " + String.format(Locale.ROOT, "%,.2f", collateral.getValuationAmount()) + " (Haircut " + collateral.getHaircut() + "%) yields Net Security Value ETB " + String.format(Locale.ROOT, "%,.2f", nsv) + ".", false, null, null, "VALUATION_VALID"));
        }

        if (collateral.getValuationDate() != null && !collateral.getValuationDate().isBlank()) {
            try {
                LocalDate valDate = parseDate(collateral.getValuationDate(), "valuation date");
                LocalDate regDate = resolveCollateralRegistrationDate(collateral);
                if (valDate.isAfter(regDate)) {
                    result.addCheck(new ValidationCheckItemDto("Valuation", "Valuation Date", false,
                            "Valuation date (" + valDate + ") cannot be later than the collateral registration date (" + regDate + ").",
                            false, null, null, "VALUATION_DATE_FUTURE"));
                }
            } catch (IllegalArgumentException ex) {
                result.addCheck(new ValidationCheckItemDto("Valuation", "Valuation Date", false,
                        ex.getMessage(), false, null, null, "VALUATION_DATE_INVALID"));
            }
        }

        // 5. Ownership Share Completeness & Legal Owner Validation
        String ownerType = collateral.getOwnerType() != null ? collateral.getOwnerType().trim() : "Borrower-owned";
        List<Map<String, Object>> ownersToCheck = owners;
        if (ownersToCheck == null && collateral.getOwners() != null && !collateral.getOwners().isEmpty()) {
            ownersToCheck = new ArrayList<>();
            for (CollateralOwner o : collateral.getOwners()) {
                Map<String, Object> om = new HashMap<>();
                om.put("percentage", o.getPercentage());
                om.put("name", o.getName() != null ? o.getName() : "Owner");
                om.put("ownerType", o.getOwnerType() != null ? o.getOwnerType() : "");
                om.put("idNumber", o.getIdNumber() != null ? o.getIdNumber() : "");
                om.put("businessRegistrationNumber", o.getBusinessRegNo() != null ? o.getBusinessRegNo() : "");
                om.put("tin", o.getTin() != null ? o.getTin() : "");
                om.put("relationshipToBorrower", o.getRelationshipToBorrower() != null ? o.getRelationshipToBorrower() : "");
                om.put("consentInfo", o.getConsentInfo() != null ? o.getConsentInfo() : "");
                om.put("pledgeAgreementRef", o.getPledgeAgreementRef() != null ? o.getPledgeAgreementRef() : "");
                om.put("status", o.getStatus() != null ? o.getStatus() : "Active");
                ownersToCheck.add(om);
            }
        }

        if ("Third-party-owned".equalsIgnoreCase(ownerType)) {
            if (ownersToCheck == null || ownersToCheck.isEmpty()) {
                result.addCheck(new ValidationCheckItemDto("Ownership", "Third-Party Legal Owner Details", false,
                        "Third-party collateral requires at least one registered legal owner with complete identity and documented borrower relationship.",
                        false, null, null, "THIRD_PARTY_OWNER_REQUIRED"));
            } else {
                double totalPct = 0;
                boolean anyOwnerInvalid = false;
                StringBuilder ownerErrMsg = new StringBuilder();

                for (Map<String, Object> o : ownersToCheck) {
                    String status = (String) o.getOrDefault("status", "Active");
                    if ("Historical".equalsIgnoreCase(status) || "Inactive".equalsIgnoreCase(status) || "Removed".equalsIgnoreCase(status)) {
                        continue;
                    }
                    String oName = (String) o.getOrDefault("name", "");
                    String oType = (String) o.getOrDefault("ownerType", "");
                    String idNum = (String) o.getOrDefault("idNumber", "");
                    String busReg = (String) o.getOrDefault("businessRegistrationNumber", "");
                    String tin = (String) o.getOrDefault("tin", "");
                    String rel = (String) o.getOrDefault("relationshipToBorrower", "");

                    if (oName.isBlank()) {
                        anyOwnerInvalid = true;
                        ownerErrMsg.append("Legal owner name is mandatory. ");
                    }
                    if ("Individual".equalsIgnoreCase(oType) && idNum.isBlank()) {
                        anyOwnerInvalid = true;
                        ownerErrMsg.append("Individual legal owner '").append(oName).append("' must have National ID. ");
                    } else if (("Corporate".equalsIgnoreCase(oType) || "Business".equalsIgnoreCase(oType)) && busReg.isBlank() && tin.isBlank()) {
                        anyOwnerInvalid = true;
                        ownerErrMsg.append("Corporate legal owner '").append(oName).append("' must have Business Reg or TIN. ");
                    } else if (idNum.isBlank() && busReg.isBlank() && tin.isBlank()) {
                        anyOwnerInvalid = true;
                        ownerErrMsg.append("Legal owner '").append(oName).append("' must have valid identification. ");
                    }
                    if (rel.isBlank()) {
                        anyOwnerInvalid = true;
                        ownerErrMsg.append("Legal owner '").append(oName).append("' must have explicit relationship to borrower. ");
                    }

                    Object p = o.get("percentage");
                    double pct = 0;
                    if (p instanceof Number) pct = ((Number) p).doubleValue();
                    else if (p instanceof String) {
                        try { pct = Double.parseDouble((String) p); } catch (Exception ignored) {}
                    }
                    totalPct += pct;
                }

                if (anyOwnerInvalid) {
                    result.addCheck(new ValidationCheckItemDto("Ownership", "Third-Party Owner Information", false,
                            ownerErrMsg.toString().trim(), false, null, null, "THIRD_PARTY_OWNER_INFO_INVALID"));
                } else {
                    result.addCheck(new ValidationCheckItemDto("Ownership", "Third-Party Owner Information", true,
                            "Legal owner details and documented borrower relationship verified.", false, null, null, "THIRD_PARTY_OWNER_INFO_VALID"));
                }

                if (Math.abs(totalPct - 100.0) > 0.05) {
                    result.addCheck(new ValidationCheckItemDto("Ownership", "Ownership Share Completeness", false,
                            "Total active legal ownership percentages sum to " + String.format(Locale.ROOT, "%.1f", totalPct) + "%, but must equal exactly 100.0%.",
                            false, null, null, "OWNERSHIP_PCT_MISMATCH"));
                } else {
                    result.addCheck(new ValidationCheckItemDto("Ownership", "Ownership Share Completeness", true,
                            "Ownership shares sum to exactly 100.0% (Valid Legal Distribution).", false, null, null, "OWNERSHIP_PCT_VALID"));
                }
            }
        } else if ("Jointly-owned".equalsIgnoreCase(ownerType) || "Joint".equalsIgnoreCase(ownerType)) {
            if (ownersToCheck == null || ownersToCheck.size() < 2) {
                result.addCheck(new ValidationCheckItemDto("Ownership", "Joint Ownership Completeness", false,
                        "Joint ownership requires at least two registered legal owners.", false, null, null, "JOINT_OWNERS_MIN_COUNT"));
            } else {
                double totalPct = 0;
                boolean invalidOwnerPct = false;
                for (Map<String, Object> o : ownersToCheck) {
                    String status = (String) o.getOrDefault("status", "Active");
                    if ("Historical".equalsIgnoreCase(status) || "Inactive".equalsIgnoreCase(status) || "Removed".equalsIgnoreCase(status)) {
                        continue;
                    }
                    double pct = 0;
                    Object p = o.get("percentage");
                    if (p instanceof Number) pct = ((Number) p).doubleValue();
                    else if (p instanceof String) {
                        try { pct = Double.parseDouble((String) p); } catch (Exception ignored) {}
                    }
                    if (pct <= 0.0 || pct > 100.0) {
                        invalidOwnerPct = true;
                    }
                    totalPct += pct;
                }
                if (invalidOwnerPct) {
                    result.addCheck(new ValidationCheckItemDto("Ownership", "Ownership Share Range", false,
                            "Each legal owner's share must be greater than 0% and not exceed 100%.",
                            false, null, null, "OWNERSHIP_PCT_RANGE"));
                } else if (totalPct > 100.05) {
                    result.addCheck(new ValidationCheckItemDto("Ownership", "Ownership Share Completeness", false,
                            "Combined active legal ownership percentages sum to " + String.format(Locale.ROOT, "%.1f", totalPct) + "%, which exceeds 100.0%.",
                            false, null, null, "OWNERSHIP_PCT_EXCEEDED"));
                } else if (Math.abs(totalPct - 100.0) > 0.05) {
                    result.addCheck(new ValidationCheckItemDto("Ownership", "Ownership Share Completeness", false,
                            "Total active legal ownership percentages sum to " + String.format(Locale.ROOT, "%.1f", totalPct) + "%, but must equal exactly 100.0%.",
                            false, null, null, "OWNERSHIP_PCT_MISMATCH"));
                } else {
                    result.addCheck(new ValidationCheckItemDto("Ownership", "Ownership Share Completeness", true,
                            "Ownership shares sum to exactly 100.0% (Valid Legal Distribution).", false, null, null, "OWNERSHIP_PCT_VALID"));
                }
            }
        } else {
            // Sole Borrower-owned
            if (ownersToCheck != null && !ownersToCheck.isEmpty()) {
                double totalPct = 0;
                for (Map<String, Object> o : ownersToCheck) {
                    String status = (String) o.getOrDefault("status", "Active");
                    if ("Historical".equalsIgnoreCase(status) || "Inactive".equalsIgnoreCase(status) || "Removed".equalsIgnoreCase(status)) continue;
                    Object p = o.get("percentage");
                    if (p instanceof Number) totalPct += ((Number) p).doubleValue();
                    else if (p instanceof String) {
                        try { totalPct += Double.parseDouble((String) p); } catch (Exception ignored) {}
                    }
                }
                if (Math.abs(totalPct - 100.0) > 0.05) {
                    result.addCheck(new ValidationCheckItemDto("Ownership", "Ownership Share Completeness", false,
                            "Total legal ownership percentages sum to " + String.format(Locale.ROOT, "%.1f", totalPct) + "%, but must equal exactly 100.0%.",
                            false, null, null, "OWNERSHIP_PCT_MISMATCH"));
                } else {
                    result.addCheck(new ValidationCheckItemDto("Ownership", "Ownership Share Completeness", true,
                            "Ownership shares sum to exactly 100.0% (Valid Legal Distribution).", false, null, null, "OWNERSHIP_PCT_VALID"));
                }
            } else {
                result.addCheck(new ValidationCheckItemDto("Ownership", "Ownership Details", true,
                        "Sole borrower legal ownership verified.", false, null, null, "SOLE_OWNERSHIP_VALID"));
            }
        }

        // 6. Allocations & Capacity
        if (allocations != null && !allocations.isEmpty()) {
            double nsv = Math.round(collateral.getValuationAmount() * (1.0 - (collateral.getHaircut() / 100.0)) * 100.0) / 100.0;
            double locationVal = (collateral.getLandValue() != null && collateral.getLandValue() > 0) ? collateral.getLandValue() : 0.0;
            double capacity = Math.round((nsv + locationVal) * 100.0) / 100.0;
            double totalAlloc = 0;
            for (Map<String, Object> a : allocations) {
                Object amt = a.get("allocatedAmount");
                if (amt instanceof Number) totalAlloc += ((Number) amt).doubleValue();
                else if (amt instanceof String) {
                    try { totalAlloc += Double.parseDouble((String) amt); } catch (Exception ignored) {}
                }
            }
            boolean hasCapacityException = attachedExceptions != null && attachedExceptions.stream().anyMatch(e ->
                    (RoleHierarchyService.isCapacityOverflowExceptionType(String.valueOf(e.getOrDefault("exceptionType", "")))
                            || RoleHierarchyService.isCapacityOverflowExceptionType(String.valueOf(e.getOrDefault("failedRequirement", "")))
                            || RoleHierarchyService.isCapacityOverflowExceptionType(String.valueOf(e.getOrDefault("documentType", ""))))
                            && e.get("reason") != null && !e.get("reason").toString().trim().isBlank());
            if (totalAlloc > capacity + 0.01) {
                double pct = capacity > 0 ? (totalAlloc / capacity) * 100.0 : 0.0;
                double excess = totalAlloc - capacity;
                if (hasCapacityException) {
                    result.addCheck(new ValidationCheckItemDto("Allocations", "Allocation Capacity (>100% Exception Requested)", true,
                            String.format(Locale.ROOT,
                                    "Allocated ETB %,.2f (%.1f%% of ETB %,.2f NSV capacity, ETB %,.2f excess). Capacity Overflow exception attached for RM or Branch Manager (BRMGR) approval.",
                                    totalAlloc, pct, capacity, excess),
                            true, "Capacity Overflow", "Collateral Capacity Overflow", "ALLOCATION_OVERFLOW"));
                } else {
                    result.addCheck(new ValidationCheckItemDto("Allocations", "Allocation Capacity", false,
                            String.format(Locale.ROOT,
                                    "Allocation Overflow: Total facility allocation (ETB %,.2f, %.1f%% of Net Security Value capacity ETB %,.2f, ETB %,.2f excess) exceeds 100%%. Reduce allocation or request a Capacity Overflow exception approved by RM or BRMGR.",
                                    totalAlloc, pct, capacity, excess),
                            true, "Capacity Overflow", "Collateral Capacity Overflow", "ALLOCATION_OVERFLOW"));
                }
            } else {
                result.addCheck(new ValidationCheckItemDto("Allocations", "Allocation Capacity", true,
                        "Allocated ETB " + String.format(Locale.ROOT, "%,.2f", totalAlloc) + " within Net Security Value capacity (ETB " + String.format(Locale.ROOT, "%,.2f", capacity) + ").", false, null, null, "ALLOCATION_VALID"));
            }
        }

        // 7. Mandatory Collateral Documents (Title Deed, Valuation Report, Vehicle Registration Book, etc.)
        if (configurationService.areMandatoryDocumentRulesEnabled()) {
            List<MandatoryDocumentRule> rules = mandatoryDocumentRuleRepository.findAll();
            List<OwnershipDocument> existingDocs = (collateral.getId() != null)
                    ? ownershipDocumentRepository.findByCollateralId(collateral.getId())
                    : Collections.emptyList();

            for (MandatoryDocumentRule rule : resolveApplicableDocumentRules(collateral, rules)) {
                if (!rule.isMandatory()) continue;

                // Check existing repo docs
                boolean satisfied = existingDocs.stream().anyMatch(d ->
                        !"Rejected".equalsIgnoreCase(d.getVerificationStatus()) &&
                        !"Archived".equalsIgnoreCase(d.getStatus()) &&
                        (docTypeMatches(rule.getDocumentType(), d.getType()) || docTypeMatches(rule.getDocumentType(), d.getName())) &&
                        ((d.getFileContent() != null && !d.getFileContent().isBlank()) || (d.getDmsRef() != null && !d.getDmsRef().isBlank()))
                );

                // Check newly attached docs
                if (!satisfied && attachedDocs != null) {
                    satisfied = attachedDocs.stream().anyMatch(d -> {
                        String type = (String) d.get("type");
                        String name = (String) d.get("name");
                        String content = (String) d.get("fileContent");
                        String fileName = (String) d.get("fileName");
                        boolean typeMatch = docTypeMatches(rule.getDocumentType(), type) || docTypeMatches(rule.getDocumentType(), name);
                        boolean hasContent = (content != null && !content.isBlank()) || (fileName != null && !fileName.isBlank());
                        return typeMatch && hasContent;
                    });
                }

                if (satisfied) {
                    result.addCheck(new ValidationCheckItemDto("Documents", "Mandatory Document: " + rule.getDocumentType(), true,
                            rule.getDocumentType() + " is verified and attached in DMS repository.", false, null, null, "DOC_SATISFIED_" + rule.getId()));
                } else {
                    boolean hasRequestedException = false;
                    if (attachedExceptions != null) {
                        hasRequestedException = attachedExceptions.stream().anyMatch(e -> {
                            String req = (String) e.get("failedRequirement");
                            String rType = (String) e.get("documentType");
                            String rId = (String) e.get("ruleId");
                            return (rId != null && rId.equalsIgnoreCase(rule.getId()))
                                    || docTypeMatches(rule.getDocumentType(), req)
                                    || docTypeMatches(rule.getDocumentType(), rType);
                        });
                    }

                    if (!rule.isExceptionAllowed()) {
                        // Hard Block: Rule does NOT allow exceptions under Admin Policy
                        result.addCheck(new ValidationCheckItemDto("Documents", "Mandatory Document: " + rule.getDocumentType(), false,
                                rule.getDocumentType() + " is mandatory and does NOT permit exceptions under Bank Admin Policy. It must be attached before submission.",
                                false, null, null, "MANDATORY_DOC_HARD_BLOCK_" + rule.getId()));
                    } else if (hasRequestedException) {
                        result.addCheck(new ValidationCheckItemDto("Documents", "Mandatory Document: " + rule.getDocumentType(), false,
                                rule.getDocumentType() + " is missing, but an authorized exception request has been submitted (Pending Checker Approval).",
                                true, "Missing Mandatory Document", rule.getDocumentType(), "MANDATORY_DOC_EXC_" + rule.getId()));
                    } else {
                        result.addCheck(new ValidationCheckItemDto("Documents", "Mandatory Document: " + rule.getDocumentType(), false,
                                rule.getDocumentType() + " is required by Admin Policy for this collateral (" + collateral.getCategory() + " / " + (collateral.getType() != null ? collateral.getType() : "Standard") + ") and must be attached or covered by an authorized exception request before submission.",
                                true, "Missing Mandatory Document", rule.getDocumentType(), "MANDATORY_DOC_" + rule.getId()));
                    }
                }
            }
        }

        // 8. First-Degree / Second-Degree Collateral Priority & Evidence Validation
        if (firstDegreeSecondDegreeService != null) {
            List<OwnershipDocument> attachedDocsList = new ArrayList<>();
            if (attachedDocs != null) {
                for (Map<String, Object> d : attachedDocs) {
                    OwnershipDocument doc = new OwnershipDocument();
                    doc.setId((String) d.get("id"));
                    doc.setName((String) d.getOrDefault("name", d.get("fileName")));
                    doc.setType((String) d.getOrDefault("type", d.get("docType")));
                    doc.setFileContent((String) d.getOrDefault("fileContent", d.get("fileData")));
                    doc.setFileName((String) d.get("fileName"));
                    attachedDocsList.add(doc);
                }
            }
            var degreeResult = firstDegreeSecondDegreeService.validateSecondDegreeCollateral(collateral, attachedDocsList);
            if (degreeResult.getChecks() != null) {
                for (ValidationCheckItemDto check : degreeResult.getChecks()) {
                    result.addCheck(check);
                }
            }
        }

        // Summary compilation
        boolean anyFailure = result.getChecks().stream().anyMatch(c -> !c.isPassed());
        boolean hasHardBlock = result.getChecks().stream().anyMatch(c -> !c.isPassed() && !c.isOverrideable());
        long overrideableCount = result.getChecks().stream().filter(c -> !c.isPassed() && c.isOverrideable()).count();

        result.setValid(!anyFailure);
        result.setHasHardBlock(hasHardBlock);
        result.setCanSubmitAsException(!hasHardBlock && overrideableCount > 0);

        if (!anyFailure) {
            result.setSummaryMessage("Validation Passed: All mandatory requirements satisfied.");
        } else if (hasHardBlock) {
            result.setSummaryMessage("Cannot submit normally: Hard policy rule violation(s) detected. Fix errors before submission.");
        } else {
            result.setSummaryMessage("Mandatory requirement(s) not satisfied. You may upload missing document(s) or submit as an authorized exception for management approval.");
        }

        return result;
    }

    public void validateCollateralDegree(Collateral collateral) {
        if (collateral == null) return;
        String rank = collateral.getCollateralRank();
        if (rank != null && ("2nd".equalsIgnoreCase(rank.trim()) || "Second-degree".equalsIgnoreCase(rank.trim()))) {
            if (firstDegreeSecondDegreeService != null) {
                var res = firstDegreeSecondDegreeService.validateSecondDegreeCollateral(collateral, null);
                if (!res.isCanProceed()) {
                    throw new IllegalArgumentException(String.join("; ", res.getErrors()));
                }
            }
        }
    }

    private LocalDate parseDate(String value,String label){try{return LocalDate.parse(value.substring(0,10));}catch(Exception e){throw new IllegalArgumentException("Invalid " + label + ". Use yyyy-MM-dd.");}}
    public boolean same(String a,String b){return a!=null&&b!=null&&a.trim().equalsIgnoreCase(b.trim());}
}
