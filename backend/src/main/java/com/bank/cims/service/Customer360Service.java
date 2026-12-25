package com.bank.cims.service;

import com.bank.cims.dto.Customer360Dto;
import com.bank.cims.dto.OwnershipDocumentSummaryDto;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

@Service
public class Customer360Service {

    private static final Logger log = LoggerFactory.getLogger(Customer360Service.class);
    private static final int MAX_AUDIT_HISTORY = 500;

    @Autowired private CustomerRepository customerRepository;
    @Autowired private LoanAccountRepository loanAccountRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private CollateralOwnerRepository collateralOwnerRepository;
    @Autowired private LoanCollateralLinkRepository loanCollateralLinkRepository;
    @Autowired private InsurancePolicyRepository insurancePolicyRepository;
    @Autowired private OwnershipDocumentRepository ownershipDocumentRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;
    @Autowired private CimsExceptionRepository cimsExceptionRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private ExposureCalculationService exposureCalculationService;
    @Autowired(required = false) private AuthorizationScopeService authorizationScopeService;

    @Transactional(readOnly = true)
    public Customer360Dto getCustomer360(String customerIdOrCif) {
        if (customerIdOrCif == null || customerIdOrCif.isBlank()) {
            throw new IllegalArgumentException("Customer ID or CIF cannot be blank.");
        }

        Customer customer = customerRepository.findById(customerIdOrCif)
                .or(() -> customerRepository.findFirstByCifIgnoreCase(customerIdOrCif))
                .orElseThrow(() -> new IllegalArgumentException("Customer not found for ID or CIF: " + customerIdOrCif));

        Customer360Dto dto = new Customer360Dto();
        dto.setCustomer(customer);

        Set<String> customerKeysUpper = new LinkedHashSet<>();
        addUpperKey(customerKeysUpper, customer.getId());
        addUpperKey(customerKeysUpper, customer.getCif());
        addUpperKey(customerKeysUpper, customer.getName());

        // 1. Resolve Facilities with a single indexed query (no findAll scan)
        Map<String, LoanAccount> facilityMap = new LinkedHashMap<>();
        if (!customerKeysUpper.isEmpty()) {
            for (LoanAccount la : loanAccountRepository.findByCustomerKeysUpper(customerKeysUpper)) {
                if (la.getId() != null) {
                    facilityMap.put(la.getId(), la);
                }
            }
        }
        List<LoanAccount> facilities = new ArrayList<>(facilityMap.values());
        AuthorizationScopeService.Scope scope = null;
        if (authorizationScopeService != null && authorizationScopeService.currentUser() != null) {
            scope = authorizationScopeService.currentScope();
            if (scope.isRestricted() && !scope.isBankWide()) {
                AuthorizationScopeService.Scope activeScope = scope;
                facilities = facilities.stream()
                        .filter(f -> activeScope.allowsFacility(f, Set.of()))
                        .collect(Collectors.toList());
            }
        }
        dto.setFacilities(facilities);

        // 2. Full Relationship Traversal for Collaterals (Shared & Third-Party), batched without N+1 queries
        Map<String, Collateral> deduplicatedCollaterals = new LinkedHashMap<>();

        // (a) Directly owned collaterals
        if (!customerKeysUpper.isEmpty()) {
            for (Collateral c : collateralRepository.findByCustomerKeysUpper(customerKeysUpper)) {
                if (c.getId() != null) {
                    deduplicatedCollaterals.put(c.getId(), c);
                }
            }
        }

        // Co-owner / third-party owner records matching customer's CIF / identifiers
        Set<String> missingCollateralIds = new LinkedHashSet<>();
        if (!customerKeysUpper.isEmpty()) {
            for (CollateralOwner co : collateralOwnerRepository.findByCifKeysUpper(customerKeysUpper)) {
                if (co.getCollateralId() != null && !deduplicatedCollaterals.containsKey(co.getCollateralId())) {
                    missingCollateralIds.add(co.getCollateralId());
                }
            }
        }

        // (b) Traversal via Facility -> LoanCollateralLink -> Collateral (batched IN queries)
        Set<String> facilityIds = facilities.stream()
                .map(LoanAccount::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Set<String> facilityAccountNumbers = facilities.stream()
                .map(LoanAccount::getAccountNumber)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        Map<String, LoanCollateralLink> linkMap = new LinkedHashMap<>();
        if (!facilityIds.isEmpty()) {
            Set<String> matchedFacilityIds = new HashSet<>();
            for (LoanCollateralLink link : loanCollateralLinkRepository.findByLoanAccountIdIn(facilityIds)) {
                if (link.getId() != null) linkMap.put(link.getId(), link);
                if (link.getLoanAccountId() != null) matchedFacilityIds.add(link.getLoanAccountId());
                if (link.getCollateralId() != null && !deduplicatedCollaterals.containsKey(link.getCollateralId())) {
                    missingCollateralIds.add(link.getCollateralId());
                }
            }
            Set<String> fallbackAccountNumbers = new LinkedHashSet<>();
            for (LoanAccount fac : facilities) {
                if ((fac.getId() == null || !matchedFacilityIds.contains(fac.getId()))
                        && fac.getAccountNumber() != null && !fac.getAccountNumber().isBlank()) {
                    fallbackAccountNumbers.add(fac.getAccountNumber());
                }
            }
            if (!fallbackAccountNumbers.isEmpty()) {
                for (LoanCollateralLink link : loanCollateralLinkRepository.findByLoanAccountIdIn(fallbackAccountNumbers)) {
                    if (link.getId() != null) linkMap.put(link.getId(), link);
                    if (link.getCollateralId() != null && !deduplicatedCollaterals.containsKey(link.getCollateralId())) {
                        missingCollateralIds.add(link.getCollateralId());
                    }
                }
            }
        }

        // Batch-load all collaterals referenced via CollateralOwner or LoanCollateralLink
        if (!missingCollateralIds.isEmpty()) {
            for (Collateral c : collateralRepository.findAllById(missingCollateralIds)) {
                if (c.getId() != null) {
                    deduplicatedCollaterals.put(c.getId(), c);
                }
            }
        }

        // Batch-fetch all links for the deduplicated collaterals to display every facility secured by shared assets
        if (!deduplicatedCollaterals.isEmpty()) {
            for (LoanCollateralLink l : loanCollateralLinkRepository.findByCollateralIdIn(deduplicatedCollaterals.keySet())) {
                if (l.getId() != null) {
                    linkMap.put(l.getId(), l);
                }
            }
        }

        List<Collateral> collateralsList = new ArrayList<>(deduplicatedCollaterals.values());
        if (scope != null && scope.isRestricted() && !scope.isBankWide()) {
            Set<String> linkedToScopedFacility = new HashSet<>();
            if (scope.isProcessingCenterScoped()) {
                for (LoanCollateralLink l : linkMap.values()) {
                    if (l.getStatus() != null && "RELEASED".equalsIgnoreCase(l.getStatus().trim())) continue;
                    boolean facMatch = (l.getLoanAccountId() != null && facilityIds.contains(l.getLoanAccountId()))
                            || (l.getLoanAccountId() != null && facilityAccountNumbers.contains(l.getLoanAccountId()));
                    if (facMatch && l.getCollateralId() != null) {
                        linkedToScopedFacility.add(l.getCollateralId().trim().toLowerCase(Locale.ROOT));
                    }
                }
            }
            AuthorizationScopeService.Scope activeScope = scope;
            collateralsList = collateralsList.stream()
                    .filter(c -> activeScope.allowsCollateral(c, Set.of())
                            || (activeScope.isProcessingCenterScoped()
                                && ((c.getId() != null && linkedToScopedFacility.contains(c.getId().trim().toLowerCase(Locale.ROOT)))
                                    || (c.getCode() != null && linkedToScopedFacility.contains(c.getCode().trim().toLowerCase(Locale.ROOT))))))
                    .collect(Collectors.toList());
            Set<String> visibleColKeys = collateralsList.stream()
                    .flatMap(c -> java.util.stream.Stream.of(c.getId(), c.getCode()))
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            linkMap.entrySet().removeIf(e -> e.getValue().getCollateralId() != null && !visibleColKeys.contains(e.getValue().getCollateralId()));
        }
        dto.setCollaterals(collateralsList);
        dto.setCollateralFacilityLinks(new ArrayList<>(linkMap.values()));

        // 3. Resolve Insurance Policies via indexed customer and collateral queries (no findAll scan)
        Set<String> collateralIdsLower = new LinkedHashSet<>();
        Set<String> collateralIdsUpper = new LinkedHashSet<>();
        for (Collateral c : collateralsList) {
            addLowerAndUpperKey(collateralIdsLower, collateralIdsUpper, c.getId());
            addLowerAndUpperKey(collateralIdsLower, collateralIdsUpper, c.getCode());
        }

        Map<String, InsurancePolicy> policyMap = new LinkedHashMap<>();
        if (!customerKeysUpper.isEmpty()) {
            for (InsurancePolicy p : insurancePolicyRepository.findByCustomerKeysUpper(customerKeysUpper)) {
                if (p.getId() != null) policyMap.put(p.getId(), p);
            }
        }
        if (!collateralIdsUpper.isEmpty()) {
            for (InsurancePolicy p : insurancePolicyRepository.findByCollateralKeysUpper(collateralIdsUpper)) {
                if (p.getId() != null) policyMap.put(p.getId(), p);
            }
        }
        List<InsurancePolicy> policies = new ArrayList<>(policyMap.values());
        if (scope != null && scope.isRestricted() && !scope.isBankWide()) {
            policies = policies.stream()
                    .filter(p -> p.getCollateralId() != null && collateralIdsLower.contains(p.getCollateralId().trim().toLowerCase(Locale.ROOT)))
                    .collect(Collectors.toList());
        }
        dto.setInsurancePolicies(policies);

        // 4. Resolve Documents using summary projections (no file_content BLOB loading, no findAllSummaries scan)
        Set<String> facilityIdsUpper = new LinkedHashSet<>();
        for (String fid : facilityIds) {
            addUpperKey(facilityIdsUpper, fid);
        }

        Set<String> entityIdsForDocsUpper = new LinkedHashSet<>(customerKeysUpper);
        entityIdsForDocsUpper.addAll(facilityIdsUpper);
        entityIdsForDocsUpper.addAll(collateralIdsUpper);

        Map<String, OwnershipDocument> docMap = new LinkedHashMap<>();
        if (!collateralIdsUpper.isEmpty()) {
            for (OwnershipDocumentSummaryDto s : ownershipDocumentRepository.findSummariesByCollateralKeysUpper(collateralIdsUpper)) {
                if (s.getId() != null) docMap.put(s.getId(), toSummaryDocument(s));
            }
        }
        if (!entityIdsForDocsUpper.isEmpty()) {
            for (OwnershipDocumentSummaryDto s : ownershipDocumentRepository.findSummariesByEntityKeysUpper(entityIdsForDocsUpper)) {
                if (s.getId() != null) docMap.put(s.getId(), toSummaryDocument(s));
            }
        }
        dto.setDocuments(new ArrayList<>(docMap.values()));

        // 5. Workflow and Approvals (single indexed pending query)
        Set<String> policyIdsUpper = new LinkedHashSet<>();
        for (InsurancePolicy p : policies) {
            addUpperKey(policyIdsUpper, p.getId());
            addUpperKey(policyIdsUpper, p.getPolicyNumber());
        }

        Set<String> allEntityKeysUpper = new LinkedHashSet<>(entityIdsForDocsUpper);
        allEntityKeysUpper.addAll(policyIdsUpper);

        List<WorkflowTask> pending = allEntityKeysUpper.isEmpty()
                ? List.of()
                : workflowTaskRepository.findPendingByEntityKeysUpper(allEntityKeysUpper);
        dto.setPendingApprovals(pending);

        // 6. Exceptions (indexed lookup across customerId, entityId, collateralId)
        Map<String, CimsException> exceptionMap = new LinkedHashMap<>();
        if (!customerKeysUpper.isEmpty()) {
            for (CimsException e : cimsExceptionRepository.findByCustomerKeysUpper(customerKeysUpper)) {
                if (e.getId() != null) exceptionMap.put(e.getId(), e);
            }
        }
        if (!entityIdsForDocsUpper.isEmpty()) {
            for (CimsException e : cimsExceptionRepository.findByEntityKeysUpper(entityIdsForDocsUpper)) {
                if (e.getId() != null) exceptionMap.put(e.getId(), e);
            }
        }
        if (!collateralIdsUpper.isEmpty()) {
            for (CimsException e : cimsExceptionRepository.findByCollateralKeysUpper(collateralIdsUpper)) {
                if (e.getId() != null) exceptionMap.put(e.getId(), e);
            }
        }
        dto.setExceptions(new ArrayList<>(exceptionMap.values()));

        // 7. Audit History (indexed per customer entities instead of filtering global last 500 rows)
        List<AuditLog> audits = allEntityKeysUpper.isEmpty()
                ? List.of()
                : auditLogRepository.findRecentByEntityKeysUpper(allEntityKeysUpper, PageRequest.of(0, MAX_AUDIT_HISTORY));
        dto.setAuditHistory(audits);

        // 8. Exposure Adequacy Summary
        try {
            if (!collateralsList.isEmpty()) {
                dto.setExposureSummary(exposureCalculationService.calculateExposureAndAdequacy(collateralsList.get(0).getId()));
            }
        } catch (Exception e) {
            log.warn("Could not calculate exposure adequacy summary for customer {}: {}", customer.getId(), e.getMessage());
        }

        return dto;
    }

    private static void addUpperKey(Set<String> target, String raw) {
        if (raw != null && !raw.isBlank()) {
            target.add(raw.trim().toUpperCase(Locale.ROOT));
        }
    }

    private static void addLowerAndUpperKey(Set<String> lowerTarget, Set<String> upperTarget, String raw) {
        if (raw != null && !raw.isBlank()) {
            String trimmed = raw.trim();
            lowerTarget.add(trimmed.toLowerCase(Locale.ROOT));
            upperTarget.add(trimmed.toUpperCase(Locale.ROOT));
        }
    }

    private static OwnershipDocument toSummaryDocument(OwnershipDocumentSummaryDto s) {
        OwnershipDocument doc = new OwnershipDocument();
        doc.setId(s.getId());
        doc.setEntityType(s.getEntityType());
        doc.setEntityId(s.getEntityId());
        doc.setCollateralId(s.getCollateralId());
        doc.setName(s.getName());
        doc.setType(s.getType());
        doc.setFileName(s.getFileName());
        doc.setFileSize(s.getFileSize());
        doc.setContentType(s.getContentType());
        doc.setUploadDate(s.getUploadDate());
        doc.setUploadedAt(s.getUploadedAt());
        doc.setUploadedBy(s.getUploadedBy());
        doc.setDmsRef(s.getDmsRef());
        doc.setRemarks(s.getRemarks());
        doc.setVerificationStatus(s.getVerificationStatus());
        doc.setStatus(s.getStatus());
        doc.setExpiryDate(s.getExpiryDate());
        doc.setVersion(s.getVersion());
        doc.setLatest(s.isLatest());
        return doc;
    }
}
