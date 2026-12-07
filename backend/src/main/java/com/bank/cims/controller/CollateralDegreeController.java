package com.bank.cims.controller;

import com.bank.cims.model.Collateral;
import com.bank.cims.model.User;
import com.bank.cims.service.AuthorizationScopeService;
import com.bank.cims.service.FirstDegreeSecondDegreeService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class CollateralDegreeController {

    @Autowired
    private FirstDegreeSecondDegreeService degreeService;

    @Autowired
    private AuthorizationScopeService authorizationScopeService;

    private User currentActor() {
        User actor = authorizationScopeService.currentUser();
        if (actor == null || !actor.isActive()
                || actor.getUsername() == null || actor.getUsername().isBlank()
                || actor.getRole() == null || actor.getRole().isBlank()) {
            throw new IllegalArgumentException("Authentication required: a valid signed-in user with an assigned role could not be identified.");
        }
        return actor;
    }

    // --- Validate Second-Degree Collateral (Pre-Validation / Submission) ---
    @PostMapping({"/collaterals/second-degree/validate", "/collateral/second-degree/validate"})
    public ResponseEntity<FirstDegreeSecondDegreeService.SecondDegreeValidationResult> validateSecondDegree(
            @RequestBody Collateral collateral) {
        return ResponseEntity.ok(degreeService.validateSecondDegreeCollateral(collateral, collateral.getDocuments()));
    }

    private static final java.util.Set<String> PROMOTION_ROLES = java.util.Set.of(
            "MGRCOLLDOC", "BRMGR", "DISTDIR", "HODEPT", "SRMGMT", "EXEC"
    );

    private static final java.util.Set<String> BALANCE_REFRESH_ROLES = java.util.Set.of(
            "RO", "CRO", "MGRCOLLDOC", "COLLDOCOFF", "BRMGR", "DISTDIR", "SYSADMIN", "ADMIN"
    );

    // --- Retired Internal Second-Degree Auto-Promotion Endpoints ---
    @PostMapping({"/collaterals/{id}/promote", "/collateral/{id}/promote"})
    public ResponseEntity<?> promoteCollateral(
            @PathVariable String id,
            @RequestBody(required = false) Map<String, String> payload,
            @RequestParam(required = false) String role,
            @RequestParam(required = false) String userId,
            @RequestHeader(value = "X-User-Role", required = false) String roleHeader) {
        User actor = currentActor();
        String effRole = com.bank.cims.service.RoleHierarchyService.canonicalRole(actor.getRole());
        if (!PROMOTION_ROLES.contains(effRole)) {
            return ResponseEntity.status(403).body(Map.of(
                    "success", false,
                    "message", "Access Denied: Promoting a collateral rank requires Manager role authorization (MGRCOLLDOC / BRMGR)."
            ));
        }
        return ResponseEntity.badRequest().body(Map.of(
                "success", false,
                "message", "Internal second-degree collateral promotion is retired: all 1st-degree collateral is held by Dashen Bank and all 2nd-degree collateral is external."
        ));
    }

    // --- Refresh First-Degree Balance (External 1st-Degree Senior Charge Balance) ---
    @PostMapping({"/collaterals/{id}/refresh-first-degree-balance", "/collateral/{id}/refresh-first-degree-balance"})
    public ResponseEntity<?> refreshFirstDegreeBalance(
            @PathVariable String id,
            @RequestBody(required = false) Map<String, Object> payload,
            @RequestParam(required = false) String role,
            @RequestParam(required = false) String userId,
            @RequestHeader(value = "X-User-Role", required = false) String roleHeader) {
        try {
            User actor = currentActor();
            userId = actor.getUsername();
            String effRole = com.bank.cims.service.RoleHierarchyService.canonicalRole(actor.getRole());
            if (!BALANCE_REFRESH_ROLES.contains(effRole)) {
                return ResponseEntity.status(403).body(Map.of(
                        "success", false,
                        "message", "Access Denied: Updating first-degree balance requires authorized role (RO / MGRCOLLDOC / COLLDOCOFF)."
                ));
            }

            Double newBalance = null;
            String asOfDate = null;
            if (payload != null) {
                if (payload.containsKey("outstandingBalance")) {
                    newBalance = Double.valueOf(payload.get("outstandingBalance").toString());
                } else if (payload.containsKey("balance")) {
                    newBalance = Double.valueOf(payload.get("balance").toString());
                }
                if (payload.containsKey("asOfDate")) {
                    asOfDate = (String) payload.get("asOfDate");
                }
            }
            Collateral updated = degreeService.refreshFirstDegreeBalance(id, newBalance, asOfDate, userId);
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", "First-degree debt balance refreshed successfully for collateral " + updated.getCode() + ".",
                    "collateral", updated
            ));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", e.getMessage()));
        }
    }

    // --- Degree Relationship & Exposure Details ---
    @GetMapping({"/collaterals/{id}/degree-details", "/collateral/{id}/degree-details"})
    public ResponseEntity<?> getDegreeDetails(@PathVariable String id) {
        try {
            return ResponseEntity.ok(degreeService.getDegreeDetails(id));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    // --- Retired Second-Degree Link Auto-Promotion Endpoint ---
    @PostMapping({"/relationships/{linkId}/promote", "/collateral-facility-links/{linkId}/promote"})
    public ResponseEntity<?> promoteLink(
            @PathVariable String linkId,
            @RequestBody(required = false) Map<String, String> payload,
            @RequestParam(required = false) String role,
            @RequestParam(required = false) String userId,
            @RequestHeader(value = "X-User-Role", required = false) String roleHeader) {
        User actor = currentActor();
        String effRole = com.bank.cims.service.RoleHierarchyService.canonicalRole(actor.getRole());
        if (!PROMOTION_ROLES.contains(effRole)) {
            return ResponseEntity.status(403).body(Map.of(
                    "success", false,
                    "message", "Access Denied: Promoting a relationship link rank requires Manager role authorization (MGRCOLLDOC / BRMGR)."
            ));
        }
        return ResponseEntity.badRequest().body(Map.of(
                "success", false,
                "message", "Internal second-degree relationship promotion is retired: secondary charges are always external."
        ));
    }

    // --- List Collaterals Eligible for Promotion (retired; returns empty list) ---
    @GetMapping({"/collaterals/promotion-eligible", "/collateral/promotion-eligible"})
    public ResponseEntity<List<Collateral>> getPromotionEligibleCollaterals() {
        return ResponseEntity.ok(List.of());
    }
}
