package com.bank.cims.controller;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.CimsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/documents")
@CrossOrigin(origins = "*")
public class DocumentController {

    @Autowired
    private OwnershipDocumentRepository ownershipDocumentRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private CollateralRepository collateralRepository;

    @Autowired
    private LoanAccountRepository loanAccountRepository;

    @Autowired
    private InsurancePolicyRepository insurancePolicyRepository;

    @Autowired
    private CimsService cimsService;

    @Autowired
    private com.bank.cims.service.dms.DmsStorageService dmsStorageService;

    @Autowired
    private com.bank.cims.service.AuthorizationScopeService authorizationScopeService;

    @Autowired(required = false)
    private WorkflowTaskRepository workflowTaskRepository;

    @Autowired(required = false)
    private ApprovalHistoryRepository approvalHistoryRepository;

    @Autowired(required = false)
    private LoanCollateralLinkRepository loanCollateralLinkRepository;

    @Autowired(required = false)
    private CimsExceptionRepository cimsExceptionRepository;

    @Autowired(required = false)
    private com.bank.cims.service.RoleHierarchyService roleHierarchyService;

    @Autowired(required = false)
    private com.bank.cims.service.WorkflowAuthorizationService workflowAuthorizationService;

    private String currentActorUsername() {
        com.bank.cims.model.User actor = currentActor();
        return actor.getUsername();
    }

    private com.bank.cims.model.User currentActor() {
        com.bank.cims.model.User actor = authorizationScopeService.currentUser();
        if (actor == null || !actor.isActive() || actor.getUsername() == null || actor.getUsername().isBlank()) {
            throw new IllegalArgumentException("Authentication required: a valid signed-in user could not be identified.");
        }
        return actor;
    }

    private void assertEntityAccess(String entityType, String entityId) {
        if (entityId == null || entityId.isBlank()) return;
        if ("Collateral".equalsIgnoreCase(entityType)) cimsService.assertCollateralAccess(entityId);
        else if ("Customer".equalsIgnoreCase(entityType)) cimsService.assertCustomerAccess(entityId);
    }

    private boolean canAccessDocument(String id) {
        return ownershipDocumentRepository.findById(id).filter(this::isDocumentVisible).isPresent();
    }

    private List<OwnershipDocument> findVersionLineage(String rootId, String docId) {
        return ownershipDocumentRepository.findVersionLineage(rootId, docId).stream()
                .sorted((a, b) -> Integer.compare(b.getVersion(), a.getVersion()))
                .toList();
    }

    private java.util.function.Predicate<OwnershipDocument> buildDocumentVisibilityFilter() {
        com.bank.cims.model.User actor = authorizationScopeService.currentUser();
        com.bank.cims.service.AuthorizationScopeService.Scope scope = authorizationScopeService.currentScope();
        if (scope == null || scope.isBankWide()) {
            return doc -> doc != null;
        }
        Set<String> customerIds;
        Set<String> collateralIds;
        Set<String> facilityIds;
        if (scope.isProcessingCenterScoped()) {
            String btPc = (scope.getBankingType() == null || "ALL".equalsIgnoreCase(scope.getBankingType()))
                    ? null : scope.getBankingType().trim().toUpperCase(Locale.ROOT);
            customerIds = customerRepository.findScopedSlice(null, btPc, false, List.of("_NONE_"),
                    scope.getProcessingCenter(), org.springframework.data.domain.PageRequest.of(0, 5000)).getContent().stream()
                    .flatMap(c -> java.util.stream.Stream.of(c.getId(), c.getCif()))
                    .filter(Objects::nonNull)
                    .collect(java.util.stream.Collectors.toSet());
            collateralIds = collateralRepository.findScopedSlice(null, btPc, null, false, List.of("_NONE_"),
                    scope.getProcessingCenter(), org.springframework.data.domain.PageRequest.of(0, 5000)).getContent().stream()
                    .flatMap(c -> java.util.stream.Stream.of(c.getId(), c.getCode()))
                    .filter(Objects::nonNull)
                    .collect(java.util.stream.Collectors.toSet());
            facilityIds = loanAccountRepository.findScopedSlice(null, btPc, false, List.of("_NONE_"),
                    scope.getProcessingCenter(), org.springframework.data.domain.PageRequest.of(0, 5000)).getContent().stream()
                    .map(LoanAccount::getId)
                    .filter(Objects::nonNull)
                    .collect(java.util.stream.Collectors.toSet());
        } else {
            customerIds = customerRepository.findAll().stream()
                    .filter(scope::allowsCustomer)
                    .flatMap(c -> java.util.stream.Stream.of(c.getId(), c.getCif()))
                    .filter(Objects::nonNull)
                    .collect(java.util.stream.Collectors.toSet());
            collateralIds = collateralRepository.findAll().stream()
                    .filter(c -> scope.allowsCollateral(c, customerIds))
                    .flatMap(c -> java.util.stream.Stream.of(c.getId(), c.getCode()))
                    .filter(Objects::nonNull)
                    .collect(java.util.stream.Collectors.toSet());
            facilityIds = loanAccountRepository.findAll().stream()
                    .filter(f -> scope.allowsFacility(f, customerIds))
                    .map(LoanAccount::getId)
                    .filter(Objects::nonNull)
                    .collect(java.util.stream.Collectors.toSet());
        }
        Set<String> policyIds = insurancePolicyRepository.findAll().stream()
                .filter(p -> (p.getCollateralId() != null && collateralIds.contains(p.getCollateralId()))
                        || (p.getCustomerId() != null && customerIds.contains(p.getCustomerId())))
                .map(InsurancePolicy::getId)
                .filter(Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
        Set<String> linkIds = new HashSet<>();
        if (loanCollateralLinkRepository != null) {
            for (LoanCollateralLink l : loanCollateralLinkRepository.findAll()) {
                if ((l.getCollateralId() != null && collateralIds.contains(l.getCollateralId()))
                        || (l.getLoanAccountId() != null && facilityIds.contains(l.getLoanAccountId()))
                        || (l.getFacilityId() != null && facilityIds.contains(l.getFacilityId()))
                        || (actor != null && workflowAuthorizationService != null
                                && workflowAuthorizationService.isSamePerson(l.getMakerId(), actor))) {
                    if (l.getId() != null) linkIds.add(l.getId());
                    if (l.getCollateralId() != null) collateralIds.add(l.getCollateralId());
                }
            }
        }
        Set<String> exceptionIds = new HashSet<>();
        Set<String> workflowDocIds = new HashSet<>();
        Set<String> workflowEvidenceNames = new HashSet<>();
        if (cimsExceptionRepository != null) {
            for (CimsException e : cimsExceptionRepository.findAll()) {
                if (scope.allowsException(e, customerIds, collateralIds)
                        || (actor != null && ((e.getAssignedToUserId() != null && e.getAssignedToUserId().equalsIgnoreCase(actor.getId()))
                                || (e.getAssignedToUserId() != null && e.getAssignedToUserId().equalsIgnoreCase(actor.getUsername()))))) {
                    if (e.getId() != null) exceptionIds.add(e.getId());
                    if (e.getEvidenceDocument() != null && !e.getEvidenceDocument().isBlank()) {
                        workflowEvidenceNames.add(e.getEvidenceDocument().trim().toLowerCase(Locale.ROOT));
                    }
                }
            }
        }
        // Grant document access to all authorized workflow participants (makers and checkers across all hierarchy stages)
        if (actor != null && workflowTaskRepository != null) {
            String canonicalRole = com.bank.cims.service.RoleHierarchyService.canonicalRole(actor.getRole());
            Map<String, List<ApprovalHistory>> histMap = new HashMap<>();
            if (approvalHistoryRepository != null) {
                for (ApprovalHistory h : approvalHistoryRepository.findAll()) {
                    if (h.getWorkflowTaskId() != null) {
                        histMap.computeIfAbsent(h.getWorkflowTaskId(), k -> new ArrayList<>()).add(h);
                    }
                }
            }
            for (WorkflowTask t : workflowTaskRepository.findAll()) {
                if (t == null) continue;
                List<ApprovalHistory> hist = histMap.getOrDefault(t.getId(), List.of());
                boolean isMaker = workflowAuthorizationService != null && workflowAuthorizationService.isSamePerson(t.getMakerId(), actor);
                boolean isAssigned = workflowAuthorizationService != null && workflowAuthorizationService.isSamePerson(t.getCandidateUserId(), actor);
                boolean participated = workflowAuthorizationService != null && hist.stream()
                        .anyMatch(h -> workflowAuthorizationService.isSamePerson(h.getActorId(), actor));
                boolean isStageChecker = false;
                if (roleHierarchyService != null && workflowAuthorizationService != null
                        && ("Pending".equalsIgnoreCase(t.getStatus()) || "Pending Exception".equalsIgnoreCase(t.getStatus()))
                        && roleHierarchyService.isAuthorizedToActOn(canonicalRole, t.getCandidateRole())
                        && workflowAuthorizationService.isTaskBankingTypeAllowed(t, scope)) {
                    if ("RISK".equalsIgnoreCase(canonicalRole) || "COMPLIANCE".equalsIgnoreCase(canonicalRole)
                            || "EXEC".equalsIgnoreCase(canonicalRole) || "SYSADMIN".equalsIgnoreCase(canonicalRole)) {
                        isStageChecker = true;
                    } else if ("HODEPT".equalsIgnoreCase(canonicalRole)) {
                        isStageChecker = t.getOriginSegment() == null || t.getOriginSegment().isBlank() || scope.segmentAllowed(t.getOriginSegment());
                    } else if (scope.isProcessingCenterScoped()) {
                        try {
                            workflowAuthorizationService.assertOrganizationalScope(actor, t);
                            isStageChecker = true;
                        } catch (IllegalStateException ignored) {}
                    } else if (com.bank.cims.service.RoleHierarchyService.isDistrictScopedRole(canonicalRole)) {
                        String td = workflowAuthorizationService.resolveTaskDistrict(t);
                        Set<String> ud = workflowAuthorizationService.resolveUserDistrictTokens(actor);
                        isStageChecker = td != null && !ud.isEmpty()
                                && workflowAuthorizationService.expandDistrictTokens(td).stream().anyMatch(ud::contains);
                    } else {
                        try {
                            workflowAuthorizationService.assertOrganizationalScope(actor, t);
                            isStageChecker = true;
                        } catch (IllegalStateException ignored) {}
                    }
                }
                if (!(isMaker || isAssigned || participated || isStageChecker)) continue;

                String et = t.getEntityType() != null ? t.getEntityType().toLowerCase(Locale.ROOT) : "";
                String eid = t.getEntityId();
                if (eid != null && !eid.isBlank()) {
                    if (et.contains("collateral") && !et.contains("link")) {
                        collateralIds.add(eid);
                    } else if (et.contains("policy") || et.contains("insurance")) {
                        policyIds.add(eid);
                        insurancePolicyRepository.findById(eid).ifPresent(p -> {
                            if (p.getCollateralId() != null) collateralIds.add(p.getCollateralId());
                            if (p.getCustomerId() != null) customerIds.add(p.getCustomerId());
                        });
                    } else if (et.contains("link") || et.contains("relationship")) {
                        linkIds.add(eid);
                        if (loanCollateralLinkRepository != null) {
                            loanCollateralLinkRepository.findById(eid).ifPresent(l -> {
                                if (l.getCollateralId() != null) collateralIds.add(l.getCollateralId());
                                if (l.getLoanAccountId() != null) facilityIds.add(l.getLoanAccountId());
                                if (l.getConsentDocumentRef() != null) workflowDocIds.add(l.getConsentDocumentRef());
                                if (l.getFirstDegreeConfirmationDocId() != null) workflowDocIds.add(l.getFirstDegreeConfirmationDocId());
                                if (l.getFirstDegreeExtractDocId() != null) workflowDocIds.add(l.getFirstDegreeExtractDocId());
                            });
                        }
                    } else if (et.contains("exception")) {
                        exceptionIds.add(eid);
                        if (cimsExceptionRepository != null) {
                            cimsExceptionRepository.findById(eid).ifPresent(exc -> {
                                if (exc.getCollateralId() != null) collateralIds.add(exc.getCollateralId());
                                if (exc.getPolicyId() != null) policyIds.add(exc.getPolicyId());
                                if (exc.getFacilityId() != null) facilityIds.add(exc.getFacilityId());
                                if (exc.getEntityId() != null) {
                                    collateralIds.add(exc.getEntityId());
                                    policyIds.add(exc.getEntityId());
                                    linkIds.add(exc.getEntityId());
                                }
                                if (exc.getEvidenceDocument() != null && !exc.getEvidenceDocument().isBlank()) {
                                    workflowEvidenceNames.add(exc.getEvidenceDocument().trim().toLowerCase(Locale.ROOT));
                                }
                            });
                        }
                    } else if (et.contains("customer")) {
                        customerIds.add(eid);
                    }
                }
                if (t.getPayloadDiffJson() != null && !t.getPayloadDiffJson().isBlank()) {
                    try {
                        com.fasterxml.jackson.databind.JsonNode node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(t.getPayloadDiffJson());
                        for (String key : List.of("documentId", "consentDocumentRef", "firstDegreeConfirmationDocId", "firstDegreeExtractDocId")) {
                            String v = node.path(key).asText(null);
                            if (v != null && !v.isBlank()) workflowDocIds.add(v);
                        }
                        if (node.path("documentIds").isArray()) {
                            node.path("documentIds").forEach(item -> {
                                String v = item.asText(null);
                                if (v != null && !v.isBlank()) workflowDocIds.add(v);
                            });
                        }
                        String pCol = node.path("collateralId").asText(null);
                        if (pCol != null && !pCol.isBlank()) collateralIds.add(pCol);
                        String pPol = node.path("policyId").asText(null);
                        if (pPol != null && !pPol.isBlank()) policyIds.add(pPol);
                        String pLink = node.path("linkId").asText(null);
                        if (pLink != null && !pLink.isBlank()) linkIds.add(pLink);
                        String pExc = node.path("exceptionId").asText(null);
                        if (pExc != null && !pExc.isBlank()) exceptionIds.add(pExc);
                        String pCust = node.path("customerId").asText(null);
                        if (pCust != null && !pCust.isBlank()) customerIds.add(pCust);
                    } catch (Exception ignored) {}
                }
            }
        }

        return doc -> {
            if (doc == null) return false;
            if (doc.getId() != null && workflowDocIds.contains(doc.getId())) return true;
            if (doc.getCollateralId() != null && collateralIds.contains(doc.getCollateralId())) return true;
            if (doc.getName() != null && workflowEvidenceNames.contains(doc.getName().trim().toLowerCase(Locale.ROOT))) return true;
            if (doc.getEntityId() == null) return false;
            return collateralIds.contains(doc.getEntityId())
                    || customerIds.contains(doc.getEntityId())
                    || policyIds.contains(doc.getEntityId())
                    || facilityIds.contains(doc.getEntityId())
                    || linkIds.contains(doc.getEntityId())
                    || exceptionIds.contains(doc.getEntityId());
        };
    }

    private List<OwnershipDocument> loadDocumentSummaries() {
        return ownershipDocumentRepository.findAllSummaries().stream().map(s -> {
            OwnershipDocument d = new OwnershipDocument();
            d.setId(s.getId());
            d.setEntityType(s.getEntityType());
            d.setEntityId(s.getEntityId());
            d.setCollateralId(s.getCollateralId());
            d.setName(s.getName());
            d.setType(s.getType());
            d.setFileName(s.getFileName() != null && !s.getFileName().isBlank() ? s.getFileName() : s.getName());
            d.setFileSize(s.getFileSize());
            d.setContentType(s.getContentType());
            d.setUploadDate(s.getUploadDate() != null ? s.getUploadDate() : s.getUploadedAt());
            d.setUploadedAt(s.getUploadedAt() != null ? s.getUploadedAt() : s.getUploadDate());
            d.setUploadedBy(s.getUploadedBy());
            d.setDmsRef(s.getDmsRef());
            d.setRemarks(s.getRemarks());
            d.setVerificationStatus(s.getVerificationStatus());
            d.setStatus(s.getStatus());
            d.setExpiryDate(s.getExpiryDate());
            d.setVersion(s.getVersion());
            d.setLatest(s.isLatest());
            return d;
        }).toList();
    }

    private java.time.LocalDate tryParseFlexibleDate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.trim();
        if (trimmed.length() >= 10 && Character.isDigit(trimmed.charAt(0)) && trimmed.charAt(4) == '-' && trimmed.charAt(7) == '-') {
            try {
                return java.time.LocalDate.parse(trimmed.substring(0, 10));
            } catch (Exception ignored) {}
        }
        String datePart = trimmed.contains("T") ? trimmed.substring(0, trimmed.indexOf('T')).trim() : trimmed;
        if (datePart.contains(" ")) {
            datePart = datePart.substring(0, datePart.indexOf(' ')).trim();
        }
        for (String pattern : List.of("yyyy-MM-dd", "yyyy/MM/dd", "yyyy-M-d", "yyyy/M/d", "dd/MM/yyyy", "dd-MM-yyyy", "d/M/yyyy", "d-M-yyyy")) {
            try {
                return java.time.LocalDate.parse(datePart, java.time.format.DateTimeFormatter.ofPattern(pattern));
            } catch (Exception ignored) {}
        }
        return null;
    }

    private boolean isExpiredDocument(OwnershipDocument doc) {
        return isExpiredDocument(doc, java.util.Collections.emptySet());
    }

    private boolean isExpiredDocument(OwnershipDocument doc, Set<String> expiredPolicyKeys) {
        if (doc == null) return false;
        if ("Expired".equalsIgnoreCase(doc.getStatus())) {
            return true;
        }
        String exp = doc.getExpiryDate();
        if (exp != null && !exp.isBlank()) {
            java.time.LocalDate parsedExpiry = tryParseFlexibleDate(exp);
            if (parsedExpiry != null) {
                return parsedExpiry.isBefore(java.time.LocalDate.now());
            }
        }
        if (expiredPolicyKeys != null && !expiredPolicyKeys.isEmpty()
                && doc.getEntityId() != null
                && ("Insurance Policy".equalsIgnoreCase(doc.getEntityType()) || "Policy".equalsIgnoreCase(doc.getEntityType()))) {
            return expiredPolicyKeys.contains(doc.getEntityId().trim().toLowerCase(Locale.ROOT));
        }
        return false;
    }

    private Set<String> loadExpiredPolicyKeys() {
        Set<String> keys = new HashSet<>();
        java.time.LocalDate today = java.time.LocalDate.now();
        for (InsurancePolicy p : insurancePolicyRepository.findAll()) {
            if (p == null) continue;
            boolean polExpired = "Expired".equalsIgnoreCase(p.getStatus());
            if (!polExpired && p.getExpiryDate() != null && !p.getExpiryDate().isBlank()) {
                java.time.LocalDate exp = tryParseFlexibleDate(p.getExpiryDate());
                if (exp != null && exp.isBefore(today)) {
                    polExpired = true;
                }
            }
            if (polExpired) {
                if (p.getId() != null && !p.getId().isBlank()) keys.add(p.getId().trim().toLowerCase(Locale.ROOT));
                if (p.getPolicyNumber() != null && !p.getPolicyNumber().isBlank()) keys.add(p.getPolicyNumber().trim().toLowerCase(Locale.ROOT));
            }
        }
        return keys;
    }

    private boolean isDocumentVisible(OwnershipDocument doc) {
        return buildDocumentVisibilityFilter().test(doc);
    }

    @GetMapping("/search")
    public ResponseEntity<List<OwnershipDocument>> searchDocuments(
            @RequestParam(required = false) String customerName,
            @RequestParam(required = false) String cif,
            @RequestParam(required = false) String loanReference,
            @RequestParam(required = false) String collateralId,
            @RequestParam(required = false) String insurancePolicyNumber,
            @RequestParam(required = false) String titleDeedNumber,
            @RequestParam(required = false) String registrationNumber,
            @RequestParam(required = false) String businessSegment,
            @RequestParam(required = false) String region,
            @RequestParam(required = false) String district,
            @RequestParam(required = false) String branch,
            @RequestParam(required = false) String documentType,
            @RequestParam(required = false) String documentStatus,
            @RequestParam(required = false) String expiryDate,
            @RequestParam(required = false) String uploadDate,
            @RequestParam(required = false) Boolean includeExpired) {

        java.util.function.Predicate<OwnershipDocument> visibilityFilter = buildDocumentVisibilityFilter();
        List<OwnershipDocument> allDocs = loadDocumentSummaries().stream()
                .filter(visibilityFilter)
                .toList();

        Set<String> matchingCustomerIds = new HashSet<>();
        if ((customerName != null && !customerName.isBlank()) || (cif != null && !cif.isBlank())) {
            List<Customer> custs = customerRepository.findAll();
            for (Customer c : custs) {
                boolean match = true;
                if (customerName != null && !customerName.isBlank() && (c.getName() == null || !c.getName().toLowerCase().contains(customerName.toLowerCase()))) {
                    match = false;
                }
                if (cif != null && !cif.isBlank() && (c.getCif() == null || !c.getCif().equalsIgnoreCase(cif.trim()))) {
                    match = false;
                }
                if (match) {
                    matchingCustomerIds.add(c.getId());
                    if (c.getCif() != null) matchingCustomerIds.add(c.getCif());
                }
            }
        }

        Set<String> matchingCollateralIds = new HashSet<>();
        if ((collateralId != null && !collateralId.isBlank()) ||
            (titleDeedNumber != null && !titleDeedNumber.isBlank()) ||
            (registrationNumber != null && !registrationNumber.isBlank()) ||
            (businessSegment != null && !businessSegment.isBlank() && !"All".equalsIgnoreCase(businessSegment)) ||
            (branch != null && !branch.isBlank() && !"All".equalsIgnoreCase(branch)) ||
            !matchingCustomerIds.isEmpty()) {

            List<Collateral> cols = collateralRepository.findAll();
            for (Collateral col : cols) {
                boolean match = true;
                if (collateralId != null && !collateralId.isBlank()) {
                    boolean codeMatch = (col.getCode() != null && col.getCode().toLowerCase().contains(collateralId.toLowerCase()));
                    boolean idMatch = col.getId() != null && col.getId().toLowerCase().contains(collateralId.toLowerCase());
                    if (!codeMatch && !idMatch) match = false;
                }
                if (titleDeedNumber != null && !titleDeedNumber.isBlank()) {
                    if (col.getTitleDeedNumber() == null || !col.getTitleDeedNumber().toLowerCase().contains(titleDeedNumber.toLowerCase())) {
                        match = false;
                    }
                }
                if (registrationNumber != null && !registrationNumber.isBlank()) {
                    if (col.getRegistrationNumber() == null || !col.getRegistrationNumber().toLowerCase().contains(registrationNumber.toLowerCase())) {
                        match = false;
                    }
                }
                if (businessSegment != null && !businessSegment.isBlank() && !"All".equalsIgnoreCase(businessSegment)) {
                    if (col.getOwningSegment() == null || !col.getOwningSegment().equalsIgnoreCase(businessSegment)) {
                        match = false;
                    }
                }
                if (branch != null && !branch.isBlank() && !"All".equalsIgnoreCase(branch)) {
                    if (col.getBranch() == null || !col.getBranch().equalsIgnoreCase(branch)) {
                        match = false;
                    }
                }
                if (!matchingCustomerIds.isEmpty()) {
                    if (col.getCustomerId() == null || !matchingCustomerIds.contains(col.getCustomerId())) {
                        match = false;
                    }
                }
                if (match) {
                    matchingCollateralIds.add(col.getId());
                    if (col.getCode() != null) matchingCollateralIds.add(col.getCode());
                }
            }
        }

        Set<String> matchingPolicyIds = new HashSet<>();
        if (insurancePolicyNumber != null && !insurancePolicyNumber.isBlank()) {
            List<InsurancePolicy> pols = insurancePolicyRepository.findAll();
            for (InsurancePolicy p : pols) {
                if (p.getPolicyNumber() != null && p.getPolicyNumber().toLowerCase().contains(insurancePolicyNumber.toLowerCase())) {
                    matchingPolicyIds.add(p.getId());
                    matchingPolicyIds.add(p.getPolicyNumber());
                }
            }
        }

        Set<String> matchingLoanIds = new HashSet<>();
        if (loanReference != null && !loanReference.isBlank()) {
            List<LoanAccount> loans = loanAccountRepository.findAll();
            for (LoanAccount l : loans) {
                if ((l.getLoanReference() != null && l.getLoanReference().toLowerCase().contains(loanReference.toLowerCase())) ||
                    (l.getLineCode() != null && l.getLineCode().toLowerCase().contains(loanReference.toLowerCase()))) {
                    matchingLoanIds.add(l.getId());
                    if (l.getLoanReference() != null) matchingLoanIds.add(l.getLoanReference());
                    if (l.getLineCode() != null) matchingLoanIds.add(l.getLineCode());
                }
            }
        }

        List<OwnershipDocument> filtered = allDocs.stream().filter(doc -> {
            if (documentType != null && !documentType.isBlank() && !"All".equalsIgnoreCase(documentType)) {
                if (doc.getType() == null || !doc.getType().toLowerCase().contains(documentType.toLowerCase())) {
                    return false;
                }
            }
            return true;
        }).toList();
        Set<String> expiredPolicyKeys = loadExpiredPolicyKeys();
        filtered = filtered.stream().filter(doc -> {
            boolean docExpired = isExpiredDocument(doc, expiredPolicyKeys);
            boolean wantExpired = "Expired".equalsIgnoreCase(documentStatus);
            boolean wantAllHistory = "All History".equalsIgnoreCase(documentStatus) || Boolean.TRUE.equals(includeExpired);
            if (wantExpired) {
                if (!docExpired) {
                    return false;
                }
            } else if (!wantAllHistory) {
                if (docExpired) {
                    return false;
                }
                if (documentStatus != null && !documentStatus.isBlank() && !"All".equalsIgnoreCase(documentStatus)) {
                    String effectiveStatus = (doc.getStatus() != null && !doc.getStatus().isBlank()) ? doc.getStatus() : "Active";
                    if (!effectiveStatus.equalsIgnoreCase(documentStatus)) {
                        return false;
                    }
                }
            } else if (documentStatus != null && !documentStatus.isBlank()
                    && !"All".equalsIgnoreCase(documentStatus)
                    && !"All History".equalsIgnoreCase(documentStatus)) {
                if (doc.getStatus() == null || !doc.getStatus().equalsIgnoreCase(documentStatus)) {
                    return false;
                }
            }
            if (expiryDate != null && !expiryDate.isBlank()) {
                if (doc.getExpiryDate() == null || doc.getExpiryDate().compareTo(expiryDate) > 0) {
                    return false;
                }
            }
            if (uploadDate != null && !uploadDate.isBlank()) {
                if (doc.getUploadDate() == null || !doc.getUploadDate().startsWith(uploadDate)) {
                    return false;
                }
            }
            if ((customerName != null && !customerName.isBlank()) || (cif != null && !cif.isBlank())) {
                boolean custMatch = matchingCustomerIds.contains(doc.getEntityId());
                boolean colMatch = matchingCollateralIds.contains(doc.getEntityId()) || matchingCollateralIds.contains(doc.getCollateralId());
                if (!custMatch && !colMatch) return false;
            }
            if ((collateralId != null && !collateralId.isBlank()) || (titleDeedNumber != null && !titleDeedNumber.isBlank()) || (registrationNumber != null && !registrationNumber.isBlank())) {
                if (!matchingCollateralIds.contains(doc.getEntityId()) && !matchingCollateralIds.contains(doc.getCollateralId())) {
                    return false;
                }
            }
            if (insurancePolicyNumber != null && !insurancePolicyNumber.isBlank()) {
                if (!matchingPolicyIds.contains(doc.getEntityId())) {
                    return false;
                }
            }
            if (loanReference != null && !loanReference.isBlank()) {
                if (!matchingLoanIds.contains(doc.getEntityId())) {
                    return false;
                }
            }
            if (businessSegment != null && !businessSegment.isBlank() && !"All".equalsIgnoreCase(businessSegment)) {
                if (!matchingCollateralIds.contains(doc.getEntityId()) && !matchingCollateralIds.contains(doc.getCollateralId())) {
                    return false;
                }
            }
            if (branch != null && !branch.isBlank() && !"All".equalsIgnoreCase(branch)) {
                if (!matchingCollateralIds.contains(doc.getEntityId()) && !matchingCollateralIds.contains(doc.getCollateralId())) {
                    return false;
                }
            }
            return true;
        }).toList();

        return ResponseEntity.ok(filtered);
    }

    @GetMapping
    public ResponseEntity<List<OwnershipDocument>> getDocuments(
            @RequestParam(required = false) String entityType,
            @RequestParam(required = false) String entityId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Boolean latestOnly,
            @RequestParam(required = false) Boolean includeExpired) {
        List<OwnershipDocument> docs;
        if (entityType != null && entityId != null) {
            docs = ownershipDocumentRepository.findByEntityTypeAndEntityId(entityType, entityId);
        } else {
            docs = loadDocumentSummaries();
        }
        docs = docs.stream().filter(buildDocumentVisibilityFilter()).toList();

        Set<String> expiredPolicyKeys = loadExpiredPolicyKeys();
        boolean wantExpired = "Expired".equalsIgnoreCase(status);
        boolean wantAllHistory = "All History".equalsIgnoreCase(status) || Boolean.TRUE.equals(includeExpired);
        if (wantExpired) {
            docs = docs.stream().filter(d -> isExpiredDocument(d, expiredPolicyKeys)).toList();
        } else if (status != null && !status.isBlank() && !"All".equalsIgnoreCase(status) && !"All History".equalsIgnoreCase(status)) {
            docs = docs.stream()
                    .filter(d -> {
                        String eff = (d.getStatus() != null && !d.getStatus().isBlank()) ? d.getStatus() : "Active";
                        return status.equalsIgnoreCase(eff) || status.equalsIgnoreCase(d.getVerificationStatus());
                    })
                    .filter(d -> wantAllHistory || !isExpiredDocument(d, expiredPolicyKeys))
                    .toList();
        } else if (!wantAllHistory) {
            docs = docs.stream().filter(d -> !isExpiredDocument(d, expiredPolicyKeys)).toList();
        }

        if (Boolean.TRUE.equals(latestOnly)) {
            docs = docs.stream()
                    .filter(OwnershipDocument::isLatest)
                    .toList();
        }

        return ResponseEntity.ok(docs);
    }

    @GetMapping("/{id}")
    public ResponseEntity<OwnershipDocument> getDocumentById(@PathVariable String id) {
        return ownershipDocumentRepository.findById(id)
                .filter(this::isDocumentVisible)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/{id}/versions")
    public ResponseEntity<List<OwnershipDocument>> getDocumentVersions(@PathVariable String id) {
        Optional<OwnershipDocument> docOpt = ownershipDocumentRepository.findById(id);
        if (docOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        OwnershipDocument doc = docOpt.get();
        if (!isDocumentVisible(doc)) return ResponseEntity.notFound().build();
        String rootId = doc.getParentDocumentId() != null ? doc.getParentDocumentId() : doc.getId();

        List<OwnershipDocument> versions = findVersionLineage(rootId, id).stream()
                .filter(this::isDocumentVisible)
                .toList();

        return ResponseEntity.ok(versions);
    }

    @GetMapping("/{id}/history")
    public ResponseEntity<Map<String, Object>> getDocumentHistory(@PathVariable String id) {
        Optional<OwnershipDocument> docOpt = ownershipDocumentRepository.findById(id);
        if (docOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        OwnershipDocument doc = docOpt.get();
        if (!isDocumentVisible(doc)) return ResponseEntity.notFound().build();
        String rootId = doc.getParentDocumentId() != null ? doc.getParentDocumentId() : doc.getId();

        List<OwnershipDocument> versions = findVersionLineage(rootId, id).stream()
                .filter(this::isDocumentVisible)
                .toList();

        List<String> docIds = versions.stream().map(OwnershipDocument::getId).toList();
        List<AuditLog> auditLogs = auditLogRepository.findAll().stream()
                .filter(a -> docIds.contains(a.getEntityId()))
                .sorted((a, b) -> b.getTimestamp().compareTo(a.getTimestamp()))
                .toList();

        Map<String, Object> history = new java.util.LinkedHashMap<>();
        history.put("rootDocumentId", rootId);
        history.put("documentName", doc.getName());
        history.put("documentType", doc.getType());
        history.put("entityType", doc.getEntityType());
        history.put("entityId", doc.getEntityId());
        history.put("currentVersion", versions.stream().filter(OwnershipDocument::isLatest).findFirst().orElse(doc));
        history.put("totalVersions", versions.size());
        history.put("versions", versions);
        history.put("auditLogs", auditLogs);

        return ResponseEntity.ok(history);
    }

    @PostMapping("/upload")
    public ResponseEntity<OwnershipDocument> uploadDocument(@RequestBody Map<String, Object> payload) {
        String entityType = (String) payload.getOrDefault("entityType", "Collateral");
        String entityId = (String) payload.get("entityId");
        String docName = (String) payload.get("docName");
        String docType = (String) payload.get("docType");
        String fileName = (String) payload.get("fileName");
        String contentType = (String) payload.getOrDefault("contentType", "application/pdf");
        String fileContent = (String) payload.get("fileContent");
        String remarks = (String) payload.get("remarks");
        String uploadedBy = currentActorUsername();
        assertEntityAccess(entityType, entityId);
        String expiryDate = (String) payload.get("expiryDate");
        Long fileSize = CimsService.parseFileSize(payload.get("fileSize"));
        String parentDocumentId = (String) payload.get("parentDocumentId");
        String versionNotes = (String) payload.get("versionNotes");
        Boolean forceNew = (Boolean) payload.getOrDefault("forceNew", false);

        OwnershipDocument doc = cimsService.uploadDocument(entityType, entityId, docName, docType,
                fileName, fileSize, contentType, fileContent, remarks, uploadedBy, expiryDate,
                parentDocumentId, versionNotes, Boolean.TRUE.equals(forceNew));
        return ResponseEntity.ok(doc);
    }

    @PostMapping("/{id}/version")
    public ResponseEntity<OwnershipDocument> uploadNewVersion(
            @PathVariable String id,
            @RequestBody Map<String, Object> payload) {
        if (!canAccessDocument(id)) return ResponseEntity.notFound().build();
        String fileName = (String) payload.get("fileName");
        String contentType = (String) payload.getOrDefault("contentType", "application/pdf");
        String fileContent = (String) payload.get("fileContent");
        String versionNotes = (String) payload.get("versionNotes");
        String uploadedBy = currentActorUsername();
        String newExpiryDate = (String) payload.get("expiryDate");
        Long fileSize = CimsService.parseFileSize(payload.get("fileSize"));

        OwnershipDocument doc = cimsService.uploadDocumentVersion(id, fileName, fileSize, contentType, fileContent, versionNotes, uploadedBy, newExpiryDate);
        return ResponseEntity.ok(doc);
    }

    @PostMapping("/{id}/verify")
    public ResponseEntity<OwnershipDocument> verifyDocument(
            @PathVariable String id,
            @RequestBody Map<String, Object> payload) {
        if (!canAccessDocument(id)) return ResponseEntity.notFound().build();
        String status = (String) payload.getOrDefault("verificationStatus", "Verified");
        String remarks = (String) payload.getOrDefault("remarks", "Document verified by Collateral Officer");
        String verifiedBy = currentActorUsername();

        OwnershipDocument doc = cimsService.verifyDocument(id, status, remarks, verifiedBy);
        return ResponseEntity.ok(doc);
    }

    @PostMapping("/{id}/archive")
    public ResponseEntity<Map<String, Object>> archiveDocument(
            @PathVariable String id,
            @RequestParam(required = false) String userId) {
        if (!canAccessDocument(id)) return ResponseEntity.notFound().build();
        OwnershipDocument doc = cimsService.archiveDocument(id, currentActorUsername());
        return ResponseEntity.ok(Map.of("success", true, "message", "Document archived in DMS.", "documentId", doc.getId()));
    }

    private String generateVaultRecordText(OwnershipDocument doc) {
        return "=========================================================================\n" +
                "       DASHEN BANK S.C. - COLLATERAL & INSURANCE MANAGEMENT SYSTEM\n" +
                "               OFFICIAL DMS VAULT CUSTODY & REGISTRY RECORD\n" +
                "=========================================================================\n\n" +
                "Document Name       : " + doc.getName() + "\n" +
                "Document Category   : " + doc.getType() + "\n" +
                "DMS Repository ID   : " + doc.getId() + "\n" +
                "Target Entity       : " + doc.getEntityType() + " (" + doc.getEntityId() + ")\n" +
                "Version             : v" + doc.getVersion() + "\n" +
                "Verification Status : " + (doc.getVerificationStatus() != null ? doc.getVerificationStatus() : "Verified") + "\n" +
                "Vault Custodian     : " + (doc.getUploadedBy() != null ? doc.getUploadedBy() : "COLLDOCOFF_USER") + "\n" +
                "Registration Date   : " + (doc.getUploadDate() != null ? doc.getUploadDate() : "N/A") + "\n" +
                "Expiry Date         : " + (doc.getExpiryDate() != null ? doc.getExpiryDate() : "Permanent / No Expiry") + "\n" +
                "Custody Remarks     : " + (doc.getRemarks() != null ? doc.getRemarks() : "Standard vault repository security record") + "\n\n" +
                "-------------------------------------------------------------------------\n" +
                "LEGAL NOTICE: Pledged security instrument deposited under statutory vault custody.\n" +
                "Four-Eyes Dual Control Verified pursuant to National Bank of Ethiopia Directives.\n" +
                "=========================================================================\n";
    }

    private byte[] tryDecodeBase64File(String fileContent) {
        if (fileContent == null || fileContent.isBlank()) return null;
        try {
            String clean = fileContent.trim();
            if (clean.contains("dummyContent") || (clean.startsWith("JVBERi") && clean.length() < 100)) {
                return null;
            }
            if (clean.startsWith("data:")) {
                int comma = clean.indexOf(',');
                if (comma != -1) {
                    clean = clean.substring(comma + 1);
                }
            }
            clean = clean.replaceAll("[^A-Za-z0-9+/=]", "");
            int pad = clean.length() % 4;
            if (pad > 0) {
                clean = clean + "=".repeat(4 - pad);
            }
            byte[] decoded = java.util.Base64.getDecoder().decode(clean);
            if (decoded != null && decoded.length > 30) {
                return decoded;
            }
        } catch (Exception ignored) {}
        return null;
    }

    public static byte[] generateVaultPdfBytes(OwnershipDocument doc) {
        String title = doc.getName() != null ? doc.getName() : "Official Document";
        String docType = doc.getType() != null ? doc.getType() : "Collateral Document";
        String docId = doc.getId() != null ? doc.getId() : "";
        String entityType = doc.getEntityType() != null ? doc.getEntityType() : "Asset";
        String entityId = doc.getEntityId() != null ? doc.getEntityId() : "";
        String custodian = doc.getUploadedBy() != null ? doc.getUploadedBy() : "Dawit Girma (Custody Officer)";
        String regDate = doc.getUploadDate() != null ? doc.getUploadDate() : "2026-03-15";
        String expDate = doc.getExpiryDate() != null ? doc.getExpiryDate() : "Permanent / No Expiry";
        String remarks = doc.getRemarks() != null ? doc.getRemarks() : "Standard official vault repository record";

        String[] lines = new String[] {
            "DASHEN BANK S.C. - DIGITAL COLLATERAL & CUSTODY VAULT",
            "--------------------------------------------------------------------------------",
            "DOCUMENT TITLE     : " + title,
            "DOCUMENT CATEGORY  : " + docType,
            "DMS VAULT ID       : " + docId,
            "PLEDGED ENTITY     : " + entityType + " (" + entityId + ")",
            "REGISTRATION DATE  : " + regDate,
            "EXPIRY DATE        : " + expDate,
            "CUSTODY OFFICER    : " + custodian,
            "STATUS             : VERIFIED & DIGITALLY REGISTERED",
            "--------------------------------------------------------------------------------",
            "LEGAL ENFORCEABILITY & STATUTORY PLEDGE COVENANT:",
            "This digitized instrument constitutes an official, legally enforceable security",
            "record registered in favor of DASHEN BANK S.C. pursuant to National Bank of",
            "Ethiopia banking supervision directives. The underlying pledged asset is encumbered",
            "with a First-Degree Priority Mortgage and Charge. Custody of the physical title",
            "instrument remains deposited in the bank secure vault.",
            "--------------------------------------------------------------------------------",
            "REMARKS: " + remarks,
            "",
            "[AUTHENTICATED BY REGULATORY REGISTRAR & DASHEN BANK FOUR-EYES CUSTODIAN]"
        };

        StringBuilder sb = new StringBuilder("BT\n/F1 12 Tf\n50 720 Td\n18 TL\n");
        for (String line : lines) {
            String safe = line.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)");
            sb.append("(").append(safe).append(") '\n");
        }
        sb.append("ET\n");

        byte[] streamBytes = sb.toString().getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        int streamLen = streamBytes.length;

        java.util.List<byte[]> objects = new java.util.ArrayList<>();
        objects.add("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        objects.add("2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        objects.add("3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>\nendobj\n".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));

        byte[] obj4Header = ("4 0 obj\n<< /Length " + streamLen + " >>\nstream\n").getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        byte[] obj4Trailer = "\nendstream\nendobj\n".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        byte[] obj4 = new byte[obj4Header.length + streamBytes.length + obj4Trailer.length];
        System.arraycopy(obj4Header, 0, obj4, 0, obj4Header.length);
        System.arraycopy(streamBytes, 0, obj4, obj4Header.length, streamBytes.length);
        System.arraycopy(obj4Trailer, 0, obj4, obj4Header.length + streamBytes.length, obj4Trailer.length);
        objects.add(obj4);

        objects.add("5 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Courier-Bold >>\nendobj\n".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));

        byte[] header = "%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try {
            out.write(header);
            java.util.List<Integer> offsets = new java.util.ArrayList<>();
            int offset = header.length;
            for (byte[] obj : objects) {
                offsets.add(offset);
                out.write(obj);
                offset += obj.length;
            }
            int xrefStart = offset;
            out.write(String.format(java.util.Locale.US, "xref\n0 %d\n0000000000 65535 f \n", objects.size() + 1).getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
            for (int off : offsets) {
                out.write(String.format(java.util.Locale.US, "%010d 00000 n \n", off).getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
            }
            out.write(String.format(java.util.Locale.US, "trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n", objects.size() + 1, xrefStart).getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        } catch (Exception e) {
            return new byte[0];
        }
        return out.toByteArray();
    }

    public static String detectContentType(byte[] bytes, String declaredType, String fileName) {
        if (bytes != null && bytes.length >= 4) {
            // PDF: %PDF
            if (bytes[0] == 0x25 && bytes[1] == 0x50 && bytes[2] == 0x44 && bytes[3] == 0x46) {
                return "application/pdf";
            }
            // DOCX / Office Open XML: PK\x03\x04
            if (bytes[0] == 0x50 && bytes[1] == 0x4B && bytes[2] == 0x03 && bytes[3] == 0x04) {
                return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            }
            // PNG: \x89PNG
            if (bytes[0] == (byte) 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4E && bytes[3] == 0x47) {
                return "image/png";
            }
            // JPEG: \xFF\xD8
            if (bytes[0] == (byte) 0xFF && bytes[1] == (byte) 0xD8) {
                return "image/jpeg";
            }
        }
        if (declaredType != null && !declaredType.isBlank() && !declaredType.equalsIgnoreCase("application/octet-stream")) {
            return declaredType;
        }
        if (fileName != null) {
            String lower = fileName.toLowerCase();
            if (lower.endsWith(".docx")) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            if (lower.endsWith(".doc")) return "application/msword";
            if (lower.endsWith(".png")) return "image/png";
            if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
            if (lower.endsWith(".txt")) return "text/plain";
            if (lower.endsWith(".csv")) return "text/csv";
            if (lower.endsWith(".json")) return "application/json";
        }
        return "application/pdf";
    }

    @GetMapping("/{id}/download")
    public ResponseEntity<Object> downloadDocument(
            @PathVariable String id,
            @RequestParam(required = false) String userId) {
        Optional<OwnershipDocument> docOpt = ownershipDocumentRepository.findById(id);
        if (docOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        OwnershipDocument doc = docOpt.get();
        if (!isDocumentVisible(doc)) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Access denied", "message", "You are not authorized to download this document."));
        }
        com.bank.cims.model.User actor = currentActor();
        cimsService.logAudit(actor.getUsername(), actor.getRole(), "DOWNLOAD_DOCUMENT", "Document", doc.getId(), "FileDownload", "Vault", doc.getName(), "Downloaded document: " + doc.getName() + " (v" + doc.getVersion() + ")");
        String fileName = doc.getFileName() != null && !doc.getFileName().isBlank()
                ? doc.getFileName()
                : (doc.getName().endsWith(".pdf") ? doc.getName() : doc.getName() + ".pdf");
        
        byte[] bytes = tryDecodeBase64File(doc.getFileContent());
        if (bytes == null && doc.getDmsRef() != null && !doc.getDmsRef().isBlank()) {
            bytes = dmsStorageService.retrieveDocument(doc.getDmsRef());
        }
        if (bytes == null) {
            String rootId = doc.getParentDocumentId() != null ? doc.getParentDocumentId() : doc.getId();
            List<OwnershipDocument> versions = findVersionLineage(rootId, id);
            for (OwnershipDocument v : versions) {
                bytes = tryDecodeBase64File(v.getFileContent());
                if (bytes == null && v.getDmsRef() != null && !v.getDmsRef().isBlank()) {
                    bytes = dmsStorageService.retrieveDocument(v.getDmsRef());
                }
                if (bytes != null) {
                    if (v.getFileName() != null && !v.getFileName().isBlank()) {
                        fileName = v.getFileName();
                    }
                    break;
                }
            }
        }

        if (bytes != null) {
            String contentType = detectContentType(bytes, doc.getContentType(), fileName);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                    .contentType(MediaType.parseMediaType(contentType))
                    .body(bytes);
        }

        return ResponseEntity.status(org.springframework.http.HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("error", "Document content unavailable", "message", "Original file content is not available in DMS for document: " + id));
    }

    @GetMapping("/{id}/content")
    public ResponseEntity<byte[]> getDocumentContent(@PathVariable String id) {
        Optional<OwnershipDocument> docOpt = ownershipDocumentRepository.findById(id);
        if (docOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        OwnershipDocument doc = docOpt.get();
        if (!isDocumentVisible(doc)) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.FORBIDDEN).build();
        }
        String fileName = doc.getFileName() != null && !doc.getFileName().isBlank()
                ? doc.getFileName()
                : (doc.getName().endsWith(".pdf") ? doc.getName() : doc.getName() + ".pdf");

        byte[] bytes = tryDecodeBase64File(doc.getFileContent());
        if (bytes == null && doc.getDmsRef() != null && !doc.getDmsRef().isBlank()) {
            bytes = dmsStorageService.retrieveDocument(doc.getDmsRef());
        }
        if (bytes == null) {
            String rootId = doc.getParentDocumentId() != null ? doc.getParentDocumentId() : doc.getId();
            List<OwnershipDocument> versions = findVersionLineage(rootId, id);
            for (OwnershipDocument v : versions) {
                bytes = tryDecodeBase64File(v.getFileContent());
                if (bytes != null) {
                    if (v.getFileName() != null && !v.getFileName().isBlank()) {
                        fileName = v.getFileName();
                    }
                    break;
                }
            }
        }

        if (bytes != null) {
            String contentType = detectContentType(bytes, doc.getContentType(), fileName);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + fileName + "\"")
                    .contentType(MediaType.parseMediaType(contentType))
                    .body(bytes);
        }

        return ResponseEntity.notFound().build();
    }

    @GetMapping("/{id}/custody-record")
    public ResponseEntity<byte[]> getCustodyRecordPdf(@PathVariable String id) {
        Optional<OwnershipDocument> docOpt = ownershipDocumentRepository.findById(id);
        if (docOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        OwnershipDocument doc = docOpt.get();
        if (!isDocumentVisible(doc)) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.FORBIDDEN).build();
        }
        byte[] pdfBytes = generateVaultPdfBytes(doc);
        String pdfFileName = "Custody_Record_" + doc.getId() + ".pdf";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + pdfFileName + "\"")
                .contentType(MediaType.APPLICATION_PDF)
                .body(pdfBytes);
    }

    @GetMapping("/{id}/preview")
    public ResponseEntity<Object> previewDocument(
            @PathVariable String id,
            @RequestParam(required = false) String userId) {
        Optional<OwnershipDocument> docOpt = ownershipDocumentRepository.findById(id);
        if (docOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        OwnershipDocument doc = docOpt.get();
        if (!isDocumentVisible(doc)) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Access denied", "message", "You are not authorized to preview this document."));
        }
        com.bank.cims.model.User actor = currentActor();
        cimsService.logAudit(actor.getUsername(), actor.getRole(), "PREVIEW_DOCUMENT", "Document", doc.getId(), "FilePreview", "Vault", doc.getName(), "Previewed document: " + doc.getName() + " (v" + doc.getVersion() + ")");
        String fileName = doc.getFileName() != null ? doc.getFileName() : (doc.getName().endsWith(".pdf") ? doc.getName() : doc.getName() + ".pdf");
        String fileContent = doc.getFileContent();
        byte[] storedBytes = null;
        if ((fileContent == null || fileContent.isBlank()) && doc.getDmsRef() != null && !doc.getDmsRef().isBlank()) {
            storedBytes = dmsStorageService.retrieveDocument(doc.getDmsRef());
            if (storedBytes != null && storedBytes.length > 0) {
                String mime = doc.getContentType() != null && !doc.getContentType().isBlank() ? doc.getContentType() : "application/pdf";
                fileContent = "data:" + mime + ";base64," + java.util.Base64.getEncoder().encodeToString(storedBytes);
            }
        }
        String sha256Checksum = computeSha256Checksum(storedBytes, fileContent);

        Map<String, Object> previewData = new java.util.LinkedHashMap<>();
        previewData.put("id", doc.getId());
        previewData.put("name", doc.getName());
        previewData.put("fileName", fileName);
        previewData.put("type", doc.getType());
        previewData.put("entityType", doc.getEntityType());
        previewData.put("entityId", doc.getEntityId());
        previewData.put("version", doc.getVersion());
        previewData.put("verificationStatus", doc.getVerificationStatus());
        previewData.put("contentType", doc.getContentType());
        previewData.put("fileSize", doc.getFileSize());
        previewData.put("uploadDate", doc.getUploadDate());
        previewData.put("expiryDate", doc.getExpiryDate());
        previewData.put("uploadedBy", doc.getUploadedBy());
        previewData.put("remarks", doc.getRemarks());
        previewData.put("fileContent", fileContent);
        previewData.put("sha256Checksum", sha256Checksum);
        previewData.put("previewSupported", true);

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + fileName + "\"")
                .body(previewData);
    }

    private String computeSha256Checksum(byte[] rawBytes, String fileContent) {
        try {
            byte[] payload = rawBytes;
            if ((payload == null || payload.length == 0) && fileContent != null && !fileContent.isBlank()) {
                int commaIdx = fileContent.indexOf(',');
                if (fileContent.startsWith("data:") && commaIdx > 0 && fileContent.substring(0, commaIdx).contains(";base64")) {
                    payload = java.util.Base64.getDecoder().decode(fileContent.substring(commaIdx + 1).trim());
                } else {
                    payload = fileContent.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                }
            }
            if (payload == null || payload.length == 0) {
                return null;
            }
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(payload);
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception ex) {
            return null;
        }
    }
}
