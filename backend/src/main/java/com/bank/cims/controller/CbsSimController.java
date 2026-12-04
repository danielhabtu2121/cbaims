package com.bank.cims.controller;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.AuthorizationScopeService;
import com.bank.cims.service.CbsSyncService;
import com.bank.cims.service.cbs.CbsSyncException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class CbsSimController {

    @Autowired
    private CbsCustomerRepository cbsCustomerRepository;

    @Autowired
    private CbsFacilityRepository cbsFacilityRepository;

    @Autowired
    private CbsCollateralRepository cbsCollateralRepository;

    @Autowired
    private CbsAccCollLinkDtlsRepository cbsAccCollLinkDtlsRepository;

    @Autowired
    private CbsSyncLogRepository cbsSyncLogRepository;

    @Autowired(required = false)
    private BranchRepository branchRepository;

    @Autowired
    private CbsSyncService cbsSyncService;

    @Autowired
    private AuthorizationScopeService authorizationScopeService;

    private String currentActorUsername() {
        if (authorizationScopeService == null) {
            return "SYSTEM";
        }
        User actor = authorizationScopeService.currentUser();
        if (actor == null || !actor.isActive()
                || actor.getUsername() == null || actor.getUsername().isBlank()) {
            throw new IllegalArgumentException("Authentication required: a valid signed-in user could not be identified.");
        }
        return actor.getUsername();
    }

    // --- CBS Customers ---
    @GetMapping("/cbs-sim/branches")
    public List<Branch> getSimulatorBranches() {
        if (branchRepository == null) {
            return List.of();
        }
        Map<String, Branch> deduplicated = new LinkedHashMap<>();
        List<Branch> sorted = branchRepository.findAll().stream()
                .filter(Branch::isActive)
                .filter(b -> b.getType() == null || !"DistrictOffice".equalsIgnoreCase(b.getType().trim()))
                .filter(b -> b.getName() != null && !b.getName().isBlank())
                .sorted(Comparator
                        .comparing((Branch b) -> b.getCanonicalDistrictId() != null && !b.getCanonicalDistrictId().isBlank() ? 0 : 1)
                        .thenComparing(b -> b.getName().trim(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(b -> b.getCode() != null ? b.getCode() : ""))
                .toList();
        for (Branch branch : sorted) {
            deduplicated.putIfAbsent(branch.getName().trim().toLowerCase(Locale.ROOT), branch);
        }
        return new ArrayList<>(deduplicated.values());
    }

    @GetMapping("/cbs-sim/customers")
    public ResponseEntity<List<CbsCustomer>> getCbsCustomers() {
        return ResponseEntity.ok(cbsCustomerRepository.findAll());
    }

    public ResponseEntity<?> saveCbsCustomer(CbsCustomer customer) {
        return saveCbsCustomer(customer, false);
    }

    @PostMapping("/cbs-sim/customers")
    public ResponseEntity<?> saveCbsCustomer(
            @RequestBody CbsCustomer customer,
            @RequestParam(required = false, defaultValue = "false") boolean autoSync) {
        if (customer.getCif() == null || customer.getCif().trim().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Customer CIF is required."));
        }
        String cleanCif = customer.getCif().trim();
        customer.setCif(cleanCif);

        if (customer.getFullName() == null || customer.getFullName().trim().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Customer Full Name is required."));
        }

        // Uniqueness check for new customer
        if (customer.getId() == null || customer.getId().isBlank()) {
            if (cbsCustomerRepository.findByCifIgnoreCase(cleanCif).isPresent()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Customer with CIF " + cleanCif + " already exists."));
            }
            customer.setId("cbs-cust-" + UUID.randomUUID().toString().substring(0, 8));
        }

        if (customer.getCustomerType() == null || customer.getCustomerType().isBlank()) {
            customer.setCustomerType("Individual");
        }
        if (customer.getBusinessSegment() == null || customer.getBusinessSegment().isBlank()) {
            customer.setBusinessSegment("Retail Banking");
        }
        if (customer.getBranch() == null || customer.getBranch().isBlank()) {
            customer.setBranch("Main Branch");
        }
        if (customer.getCustomerStatus() == null || customer.getCustomerStatus().isBlank()) {
            customer.setCustomerStatus("Active");
        }
        if (customer.getPhone() == null) {
            customer.setPhone("");
        }

        customer.setSyncStatus("Not Synced");
        CbsCustomer saved = cbsCustomerRepository.save(customer);
        if (autoSync) {
            cbsSyncService.syncCustomerFromCbs(saved.getCif(), currentActorUsername(), true);
            saved = cbsCustomerRepository.findById(saved.getId()).orElse(saved);
        }
        return ResponseEntity.ok(saved);
    }

    // --- CBS Facilities ---
    @GetMapping("/cbs-sim/facilities")
    public ResponseEntity<List<CbsFacility>> getCbsFacilities() {
        return ResponseEntity.ok(cbsFacilityRepository.findAll());
    }

    public ResponseEntity<?> saveCbsFacility(CbsFacility facility) {
        return saveCbsFacility(facility, false);
    }

    @PostMapping("/cbs-sim/facilities")
    public ResponseEntity<?> saveCbsFacility(
            @RequestBody CbsFacility facility,
            @RequestParam(required = false, defaultValue = "false") boolean autoSync) {
        if (facility.getCustomerCif() == null || facility.getCustomerCif().trim().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Customer CIF is required for facility."));
        }
        String cleanCif = facility.getCustomerCif().trim();
        facility.setCustomerCif(cleanCif);

        // Realistic foreign validation: Customer CIF must exist in CBS
        if (cbsCustomerRepository.findByCifIgnoreCase(cleanCif).isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Customer CIF '" + cleanCif + "' does not exist in CBS. Register the customer first."));
        }

        if (facility.getLoanRefNo() == null || facility.getLoanRefNo().trim().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Loan Reference Number is required."));
        }
        String cleanLoanRef = facility.getLoanRefNo().trim();
        facility.setLoanRefNo(cleanLoanRef);

        if (facility.getApprovedLimit() < 0) {
            return ResponseEntity.badRequest().body(Map.of("error", "Approved Limit cannot be negative."));
        }
        if (facility.getOutstandingAmount() < 0) {
            return ResponseEntity.badRequest().body(Map.of("error", "Outstanding Amount cannot be negative."));
        }

        if (facility.getId() == null || facility.getId().isBlank()) {
            if (cbsFacilityRepository.findByLoanRefNo(cleanLoanRef).isPresent()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Facility with Loan Reference " + cleanLoanRef + " already exists."));
            }
            facility.setId("cbs-fac-" + UUID.randomUUID().toString().substring(0, 8));
        }

        if (facility.getLineCode() == null || facility.getLineCode().isBlank()) {
            facility.setLineCode("FAC-" + cleanLoanRef);
        }
        if (facility.getFacilityType() == null || facility.getFacilityType().isBlank()) {
            facility.setFacilityType("Term Loan");
        }
        String[] resolvedOrg = resolveInheritedOrg(facility.getCustomerCif(), facility.getBranch(), facility.getBusinessSegment());
        facility.setBranch(resolvedOrg[0]);
        facility.setBusinessSegment(resolvedOrg[1]);
        if (facility.getLineStartDate() == null || facility.getLineStartDate().isBlank()) {
            facility.setLineStartDate("2026-01-01");
        }
        if (facility.getLineExpiryDate() == null || facility.getLineExpiryDate().isBlank()) {
            facility.setLineExpiryDate("2029-01-01");
        }
        if (facility.getLimitStatus() == null || facility.getLimitStatus().isBlank()) {
            facility.setLimitStatus("Active");
        }

        facility.setAvailableAmount(Math.max(0, facility.getApprovedLimit() - facility.getOutstandingAmount()));
        facility.setSyncStatus("Not Synced");
        CbsFacility saved = cbsFacilityRepository.save(facility);
        if (autoSync) {
            cbsSyncService.syncFacilityFromCbs(saved.getLoanRefNo(), currentActorUsername(), true);
            saved = cbsFacilityRepository.findById(saved.getId()).orElse(saved);
        }
        return ResponseEntity.ok(saved);
    }

    // --- CBS Collaterals ---
    @GetMapping("/cbs-sim/collaterals")
    public ResponseEntity<List<CbsCollateral>> getCbsCollaterals() {
        return ResponseEntity.ok(cbsCollateralRepository.findAll());
    }

    public ResponseEntity<?> saveCbsCollateral(CbsCollateral collateral) {
        return saveCbsCollateral(collateral, false);
    }

    @PostMapping("/cbs-sim/collaterals")
    public ResponseEntity<?> saveCbsCollateral(
            @RequestBody CbsCollateral collateral,
            @RequestParam(required = false, defaultValue = "false") boolean autoSync) {
        if (collateral.getCustomerCif() == null || collateral.getCustomerCif().trim().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Customer CIF is required for collateral."));
        }
        String cleanCif = collateral.getCustomerCif().trim();
        collateral.setCustomerCif(cleanCif);

        // Realistic foreign validation: Customer CIF must exist in CBS
        if (cbsCustomerRepository.findByCifIgnoreCase(cleanCif).isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Customer CIF '" + cleanCif + "' does not exist in CBS. Register the customer first."));
        }

        if (collateral.getCollateralCode() == null || collateral.getCollateralCode().trim().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Collateral Code is required."));
        }
        String cleanCode = collateral.getCollateralCode().trim();
        collateral.setCollateralCode(cleanCode);

        if (collateral.getCollateralValue() < 0) {
            return ResponseEntity.badRequest().body(Map.of("error", "Collateral Value cannot be negative."));
        }
        if (collateral.getHaircut() < 0 || collateral.getHaircut() > 100) {
            return ResponseEntity.badRequest().body(Map.of("error", "Haircut percentage must be between 0 and 100."));
        }

        if (collateral.getId() == null || collateral.getId().isBlank()) {
            if (cbsCollateralRepository.findByCollateralCode(cleanCode).isPresent()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Collateral with Code " + cleanCode + " already exists."));
            }
            collateral.setId("cbs-col-" + UUID.randomUUID().toString().substring(0, 8));
        }

        if (collateral.getDescription() == null || collateral.getDescription().isBlank()) {
            collateral.setDescription("Pledged Collateral Asset " + cleanCode);
        }
        if (collateral.getCategory() == null || collateral.getCategory().isBlank()) {
            collateral.setCategory("Immovable Properties");
        }
        if (collateral.getCollateralType() == null || collateral.getCollateralType().isBlank()) {
            collateral.setCollateralType("Building");
        }
        if (collateral.getOwnershipType() == null || collateral.getOwnershipType().isBlank()) {
            collateral.setOwnershipType("Borrower-owned");
        }
        if (collateral.getCurrency() == null || collateral.getCurrency().isBlank()) {
            collateral.setCurrency("ETB");
        }
        String[] resolvedOrg = resolveInheritedOrg(collateral.getCustomerCif(), collateral.getBranch(), collateral.getBusinessSegment());
        collateral.setBranch(resolvedOrg[0]);
        collateral.setBusinessSegment(resolvedOrg[1]);
        if (collateral.getStartDate() == null || collateral.getStartDate().isBlank()) {
            collateral.setStartDate("2026-01-01");
        }
        if (collateral.getLinkageType() == null || collateral.getLinkageType().isBlank()) {
            collateral.setLinkageType("Primary");
        }

        collateral.setLimitContribution(collateral.getCollateralValue() * (1.0 - (collateral.getHaircut() / 100.0)));
        collateral.setSyncStatus("Not Synced");
        CbsCollateral saved = cbsCollateralRepository.save(collateral);
        if (autoSync) {
            cbsSyncService.syncCollateralFromCbs(saved.getCollateralCode(), currentActorUsername(), true);
            saved = cbsCollateralRepository.findById(saved.getId()).orElse(saved);
        }
        return ResponseEntity.ok(saved);
    }

    private String[] resolveInheritedOrg(String customerCif, String rawBranch, String rawSegment) {
        CbsCustomer matched = (customerCif != null && !customerCif.isBlank())
                ? cbsCustomerRepository.findByCifIgnoreCase(customerCif.trim()).orElse(null)
                : null;
        String resolvedBranch = (rawBranch != null && !rawBranch.isBlank()) ? rawBranch.trim()
                : (matched != null && matched.getBranch() != null && !matched.getBranch().isBlank()
                ? matched.getBranch()
                : "Main Branch");
        String resolvedSegment = (rawSegment != null && !rawSegment.isBlank()) ? rawSegment.trim()
                : (matched != null && matched.getBusinessSegment() != null && !matched.getBusinessSegment().isBlank()
                ? matched.getBusinessSegment()
                : "Corporate Banking");
        return new String[]{resolvedBranch, resolvedSegment};
    }

    // --- CBS Linkages ---
    @GetMapping("/cbs-sim/links")
    public ResponseEntity<List<CbsAccCollLinkDtls>> getCbsLinks() {
        return ResponseEntity.ok(cbsAccCollLinkDtlsRepository.findAll());
    }

    @PostMapping("/cbs-sim/links")
    public ResponseEntity<?> saveCbsLink(@RequestBody CbsAccCollLinkDtls link) {
        if (link.getAccountNumber() == null || link.getAccountNumber().trim().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Account number / loan reference is required for linkage."));
        }
        if (link.getLinkedReferenceNo() == null || link.getLinkedReferenceNo().trim().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Linked reference / collateral code is required for linkage."));
        }
        if (link.getId() == null || link.getId().isBlank()) {
            link.setId("cbs-lnk-" + UUID.randomUUID().toString().substring(0, 8));
        }
        link.setSyncStatus("Not Synced");
        return ResponseEntity.ok(cbsAccCollLinkDtlsRepository.save(link));
    }

    // --- Sync Engine Endpoints (Forward to Authoritative CbsSyncService) ---
    public ResponseEntity<?> syncEntity(String entityType, String id, String userId) {
        return syncEntity(entityType, id, userId, null);
    }

    @PostMapping("/cbs-integration/sync/{entityType}/{id}")
    public ResponseEntity<?> syncEntity(
            @PathVariable String entityType,
            @PathVariable String id,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String source) {
        userId = currentActorUsername();
        boolean forceSimulator = "SIMULATOR".equalsIgnoreCase(source);

        try {
            if ("Customer".equalsIgnoreCase(entityType)) {
                return ResponseEntity.ok(cbsSyncService.syncCustomerFromCbs(id, userId, forceSimulator));
            } else if ("Facility".equalsIgnoreCase(entityType) || "Loan".equalsIgnoreCase(entityType)) {
                return ResponseEntity.ok(cbsSyncService.syncFacilityFromCbs(id, userId, forceSimulator));
            } else if ("Collateral".equalsIgnoreCase(entityType)) {
                return ResponseEntity.ok(cbsSyncService.syncCollateralFromCbs(id, userId, forceSimulator));
            }
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "Unknown entity type: " + entityType));
        } catch (Exception e) {
            return buildErrorResponse(e);
        }
    }

    public ResponseEntity<?> syncAll(String userId) {
        return syncAll(userId, null);
    }

    @PostMapping("/cbs-integration/sync-all")
    public ResponseEntity<?> syncAll(
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String source) {
        userId = currentActorUsername();
        boolean forceSimulator = "SIMULATOR".equalsIgnoreCase(source);
        try {
            return ResponseEntity.ok(cbsSyncService.syncAllFromCbs(userId, forceSimulator));
        } catch (Exception e) {
            return buildErrorResponse(e);
        }
    }

    private ResponseEntity<Map<String, Object>> buildErrorResponse(Exception e) {
        Throwable root = e;
        while (root.getCause() != null && !(root instanceof CbsSyncException)) {
            root = root.getCause();
        }

        if (root instanceof CbsSyncException cbsEx) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", false);
            body.put("failingView", cbsEx.getFailingView() != null ? cbsEx.getFailingView() : "N/A");
            body.put("message", cbsEx.getMessage());

            if (cbsEx.getErrorCode() == CbsSyncException.ErrorCode.SOURCE_TIMEOUT) {
                body.put("status", 504);
                body.put("errorCategory", "CBS_QUERY_TIMEOUT");
                return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT).body(body);
            } else if (cbsEx.getErrorCode() == CbsSyncException.ErrorCode.SOURCE_NOT_AVAILABLE) {
                body.put("status", 502);
                body.put("errorCategory", "CBS_UNAVAILABLE");
                return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(body);
            } else if (cbsEx.getErrorCode() == CbsSyncException.ErrorCode.SOURCE_AUTHENTICATION_ERROR) {
                body.put("status", 502);
                body.put("errorCategory", "CBS_AUTHENTICATION_ERROR");
                return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(body);
            } else if (cbsEx.getErrorCode() == CbsSyncException.ErrorCode.SCHEMA_MISMATCH) {
                body.put("status", 502);
                body.put("errorCategory", "CBS_SCHEMA_MISMATCH");
                return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(body);
            } else if (cbsEx.getErrorCode() == CbsSyncException.ErrorCode.SOURCE_VALIDATION_ERROR) {
                body.put("status", 400);
                body.put("errorCategory", "VALIDATION_ERROR");
                return ResponseEntity.badRequest().body(body);
            } else {
                body.put("status", 502);
                body.put("errorCategory", "CBS_QUERY_FAILED");
                return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(body);
            }
        }

        Map<String, Object> generic = new LinkedHashMap<>();
        generic.put("success", false);
        generic.put("status", 500);
        generic.put("errorCategory", "INTERNAL_ERROR");
        generic.put("message", e.getMessage() != null ? e.getMessage() : "Unknown synchronization error");
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(generic);
    }

    @GetMapping("/cbs-sim/sync-logs")
    public ResponseEntity<List<CbsSyncLog>> getSyncLogs() {
        return ResponseEntity.ok(cbsSyncLogRepository.findAllByOrderByTimestampDesc());
    }
}
