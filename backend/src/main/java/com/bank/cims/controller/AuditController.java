package com.bank.cims.controller;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.AuthorizationScopeService;
import com.bank.cims.service.CimsService;
import com.bank.cims.service.RoleHierarchyService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/audit")
@CrossOrigin(origins = "*")
public class AuditController {

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private CimsService cimsService;

    @Autowired(required = false)
    private AuthorizationScopeService authorizationScopeService;

    @Autowired(required = false)
    private UserRepository userRepository;

    @Autowired(required = false)
    private CustomerRepository customerRepository;

    @Autowired(required = false)
    private CollateralRepository collateralRepository;

    @Autowired(required = false)
    private LoanAccountRepository loanAccountRepository;

    @Autowired(required = false)
    private InsurancePolicyRepository insurancePolicyRepository;

    @Autowired(required = false)
    private WorkflowTaskRepository workflowTaskRepository;

    @Autowired(required = false)
    private CimsExceptionRepository cimsExceptionRepository;

    private static final List<String> AUTHORIZED_AUDIT_ROLES = List.of(
            "AUDITOR", "COMPLIANCE", "RISK", "SYSADMIN", "SRMGMT", "EXEC", "DISTDIR"
    );

    @GetMapping
    public ResponseEntity<?> getAuditLogs(
            @RequestParam(required = false) String entityType,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String actionType,
            HttpServletRequest request) {

        // SEC-18: Explicit authorization check for audit inspection
        User authUser = (User) request.getAttribute("authenticatedUser");
        if (authUser == null) {
            return ResponseEntity.status(401).body(List.of());
        }

        String role = RoleHierarchyService.canonicalRole(authUser.getRole());
        boolean isAuthorizedRole = AUTHORIZED_AUDIT_ROLES.contains(role);

        if (!isAuthorizedRole) {
            try {
                cimsService.assertUserPermission(authUser.getUsername(), "Audit Trail", "VIEW");
            } catch (Exception e) {
                return ResponseEntity.status(403).body(List.of());
            }
        }

        AuthorizationScopeService.Scope scope = authorizationScopeService != null
                ? authorizationScopeService.resolve(authUser)
                : null;
        boolean restrictToScope = scope != null && !scope.isBankWide()
                && (scope.isRestricted() || RoleHierarchyService.isDistrictScopedRole(role));

        Set<String> allowedActorTokens = new HashSet<>();
        Set<String> visibleEntityIds = new HashSet<>();
        if (restrictToScope) {
            allowedActorTokens.add(authUser.getId() != null ? authUser.getId().trim().toLowerCase(Locale.ROOT) : "");
            allowedActorTokens.add(authUser.getUsername() != null ? authUser.getUsername().trim().toLowerCase(Locale.ROOT) : "");
            if (userRepository != null) {
                for (User u : userRepository.findAll()) {
                    if (isUserWithinScope(u, scope)) {
                        if (u.getId() != null) allowedActorTokens.add(u.getId().trim().toLowerCase(Locale.ROOT));
                        if (u.getUsername() != null) allowedActorTokens.add(u.getUsername().trim().toLowerCase(Locale.ROOT));
                    }
                }
            }
            Set<String> visibleCustIds = new HashSet<>();
            Set<String> visibleColIds = new HashSet<>();
            if (scope.isProcessingCenterScoped()) {
                String btPc = (scope.getBankingType() == null || "ALL".equalsIgnoreCase(scope.getBankingType()))
                        ? null : scope.getBankingType().trim().toUpperCase(Locale.ROOT);
                if (customerRepository != null) {
                    for (Customer c : customerRepository.findScopedSlice(null, btPc, false, List.of("_NONE_"),
                            scope.getProcessingCenter(), org.springframework.data.domain.PageRequest.of(0, 5000)).getContent()) {
                        if (c.getId() != null) { visibleCustIds.add(c.getId()); visibleEntityIds.add(c.getId()); }
                        if (c.getCif() != null) { visibleCustIds.add(c.getCif()); visibleEntityIds.add(c.getCif()); }
                    }
                }
                if (collateralRepository != null) {
                    for (Collateral c : collateralRepository.findScopedSlice(null, btPc, null, false, List.of("_NONE_"),
                            scope.getProcessingCenter(), org.springframework.data.domain.PageRequest.of(0, 5000)).getContent()) {
                        if (c.getId() != null) { visibleColIds.add(c.getId()); visibleEntityIds.add(c.getId()); }
                        if (c.getCode() != null) { visibleColIds.add(c.getCode()); visibleEntityIds.add(c.getCode()); }
                    }
                }
            } else {
                if (customerRepository != null) {
                    for (Customer c : customerRepository.findAll()) {
                        if (scope.allowsCustomer(c)) {
                            if (c.getId() != null) visibleCustIds.add(c.getId());
                            if (c.getCif() != null) visibleCustIds.add(c.getCif());
                            visibleEntityIds.add(c.getId());
                            if (c.getCif() != null) visibleEntityIds.add(c.getCif());
                        }
                    }
                }
                if (collateralRepository != null) {
                    for (Collateral c : collateralRepository.findAll()) {
                        if (scope.allowsCollateral(c, visibleCustIds)) {
                            if (c.getId() != null) { visibleColIds.add(c.getId()); visibleEntityIds.add(c.getId()); }
                            if (c.getCode() != null) { visibleColIds.add(c.getCode()); visibleEntityIds.add(c.getCode()); }
                        }
                    }
                }
            }
            if (loanAccountRepository != null) {
                for (LoanAccount f : loanAccountRepository.findAll()) {
                    if (scope.allowsFacility(f, visibleCustIds)) {
                        if (f.getId() != null) visibleEntityIds.add(f.getId());
                        if (f.getLoanReference() != null) visibleEntityIds.add(f.getLoanReference());
                    }
                }
            }
            if (insurancePolicyRepository != null) {
                for (InsurancePolicy p : insurancePolicyRepository.findAll()) {
                    if ((p.getCollateralId() != null && visibleColIds.contains(p.getCollateralId()))
                            || (p.getCustomerId() != null && visibleCustIds.contains(p.getCustomerId()))) {
                        if (p.getId() != null) visibleEntityIds.add(p.getId());
                        if (p.getPolicyNumber() != null) visibleEntityIds.add(p.getPolicyNumber());
                    }
                }
            }
            if (cimsExceptionRepository != null) {
                for (CimsException ex : cimsExceptionRepository.findAll()) {
                    if (scope.allowsException(ex, visibleCustIds, visibleColIds) && ex.getId() != null) {
                        visibleEntityIds.add(ex.getId());
                    }
                }
            }
            if (workflowTaskRepository != null) {
                for (WorkflowTask t : workflowTaskRepository.findAll()) {
                    boolean inScope = (t.getEntityId() != null && visibleEntityIds.contains(t.getEntityId()))
                            || (t.getOriginDistrict() != null && scope.districtAllowed(t.getOriginDistrict()))
                            || (t.getOriginBranch() != null && scope.branchAllowed(t.getOriginBranch()));
                    if (inScope && t.getId() != null) visibleEntityIds.add(t.getId());
                }
            }
            if (scope.getDistrict() != null) visibleEntityIds.add(scope.getDistrict());
            visibleEntityIds.addAll(scope.getAllowedDistricts());
            visibleEntityIds.addAll(scope.getAllowedBranches());
        }

        // SEC-18: Apply query filters accurately + district isolation
        List<AuditLog> allLogs = auditLogRepository.findTop500ByOrderByTimestampDesc();
        List<AuditLog> filtered = allLogs.stream()
                .filter(log -> entityType == null || entityType.isBlank() || "ALL".equalsIgnoreCase(entityType) || (log.getEntityType() != null && log.getEntityType().equalsIgnoreCase(entityType)))
                .filter(log -> userId == null || userId.isBlank() || "ALL".equalsIgnoreCase(userId) || (log.getUserId() != null && log.getUserId().equalsIgnoreCase(userId)))
                .filter(log -> actionType == null || actionType.isBlank() || "ALL".equalsIgnoreCase(actionType) || (log.getActionType() != null && log.getActionType().equalsIgnoreCase(actionType)))
                .filter(log -> {
                    if (!restrictToScope) return true;
                    String logEid = log.getEntityId() != null ? log.getEntityId().trim() : "";
                    if (!logEid.isEmpty() && (visibleEntityIds.contains(logEid) || visibleEntityIds.contains(logEid.toLowerCase(Locale.ROOT)))) {
                        return true;
                    }
                    String logActor = log.getUserId() != null ? log.getUserId().trim().toLowerCase(Locale.ROOT) : "";
                    if (!logActor.isEmpty() && allowedActorTokens.contains(logActor)) {
                        return true;
                    }
                    return scope.districtAllowed(logEid) || scope.branchAllowed(logEid);
                })
                .collect(Collectors.toList());

        return ResponseEntity.ok(filtered);
    }

    private boolean isUserWithinScope(User u, AuthorizationScopeService.Scope scope) {
        if (u == null || scope == null) return false;
        if (scope.isProcessingCenterScoped()) {
            return u.getProcessingCenter() != null && !u.getProcessingCenter().isBlank()
                    && scope.processingCenterAllowed(u.getProcessingCenter());
        }
        if (!scope.getAllowedDistricts().isEmpty()) {
            if (u.getDistrictId() != null && scope.districtAllowed(u.getDistrictId())) return true;
            if (u.getDistrict() != null && scope.districtAllowed(u.getDistrict())) return true;
        }
        if (!scope.getAllowedBranches().isEmpty() && u.getBranch() != null && scope.branchAllowed(u.getBranch())) {
            return true;
        }
        return false;
    }
}
