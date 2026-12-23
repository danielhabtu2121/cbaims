package com.bank.cims.controller;

import com.bank.cims.model.AccessRequest;
import com.bank.cims.model.OrgUnitAuthority;
import com.bank.cims.model.User;
import com.bank.cims.service.AccessRequestService;
import com.bank.cims.service.ad.ActiveDirectoryAuthService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@CrossOrigin(origins = "*")
public class AccessRequestController {

    private final AccessRequestService accessRequestService;

    @Autowired(required = false)
    private ActiveDirectoryAuthService activeDirectoryAuthService;

    public AccessRequestController(AccessRequestService accessRequestService) {
        this.accessRequestService = accessRequestService;
    }

    @GetMapping("/api/access-requests/pending")
    public ResponseEntity<List<AccessRequest>> getPendingApprovals(HttpServletRequest request) {
        User actor = requireAuthenticatedUser(request);
        return ResponseEntity.ok(accessRequestService.listPendingForApprover(actor));
    }

    @GetMapping("/api/access-requests/reference-data")
    public ResponseEntity<Map<String, Object>> getApproverReferenceData(HttpServletRequest request) {
        requireAuthenticatedUser(request);
        return ResponseEntity.ok(accessRequestService.getOnboardingReferenceData());
    }

    @GetMapping("/api/access-requests/{id}")
    public ResponseEntity<Map<String, Object>> getAccessRequestDetail(
            @PathVariable String id,
            HttpServletRequest request) {
        User actor = requireAuthenticatedUser(request);
        return ResponseEntity.ok(accessRequestService.getRequestDetail(id, actor));
    }

    @PostMapping("/api/access-requests/{id}/approve")
    public ResponseEntity<?> approveAccessRequest(
            @PathVariable String id,
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        User actor = requireAuthenticatedUser(request);
        try {
            return ResponseEntity.ok(accessRequestService.approveRequest(id, actor, body));
        } catch (AccessDeniedException e) {
            return ResponseEntity.status(403).body(Map.of("success", false, "message", e.getMessage()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", e.getMessage()));
        }
    }

    @PostMapping("/api/access-requests/{id}/reject")
    public ResponseEntity<?> rejectAccessRequest(
            @PathVariable String id,
            @RequestBody Map<String, Object> body,
            HttpServletRequest request) {
        User actor = requireAuthenticatedUser(request);
        try {
            String reason = body != null && body.get("reason") != null ? String.valueOf(body.get("reason"))
                    : (body != null && body.get("comments") != null ? String.valueOf(body.get("comments")) : null);
            AccessRequest updated = accessRequestService.rejectRequest(id, actor, reason);
            return ResponseEntity.ok(Map.of("success", true, "accessRequest", updated));
        } catch (AccessDeniedException e) {
            return ResponseEntity.status(403).body(Map.of("success", false, "message", e.getMessage()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", e.getMessage()));
        }
    }

    @PostMapping("/api/access-requests/{id}/return")
    public ResponseEntity<?> returnAccessRequest(
            @PathVariable String id,
            @RequestBody Map<String, Object> body,
            HttpServletRequest request) {
        User actor = requireAuthenticatedUser(request);
        try {
            String comments = body != null && body.get("comments") != null ? String.valueOf(body.get("comments")) : null;
            AccessRequest updated = accessRequestService.returnRequest(id, actor, comments);
            return ResponseEntity.ok(Map.of("success", true, "accessRequest", updated));
        } catch (AccessDeniedException e) {
            return ResponseEntity.status(403).body(Map.of("success", false, "message", e.getMessage()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", e.getMessage()));
        }
    }

    // --- SYSADMIN Oversight & Authority Management ---

    @GetMapping("/api/admin/access-requests")
    public ResponseEntity<List<AccessRequest>> getAllAccessRequestsAdmin(
            @RequestParam(required = false) String status) {
        return ResponseEntity.ok(accessRequestService.listAllForAdmin(status));
    }

    @PostMapping("/api/admin/access-requests/{id}/recalculate-routing")
    public ResponseEntity<?> recalculateRouting(
            @PathVariable String id,
            HttpServletRequest request) {
        User admin = requireAuthenticatedUser(request);
        return ResponseEntity.ok(Map.of("success", true, "accessRequest", accessRequestService.recalculateRouting(id, admin)));
    }

    @GetMapping("/api/admin/org-authorities")
    public ResponseEntity<List<Map<String, Object>>> getOrgAuthorities() {
        return ResponseEntity.ok(accessRequestService.listOrgUnitAuthoritiesEnriched());
    }

    @PostMapping("/api/admin/org-authorities/save")
    public ResponseEntity<?> saveOrgAuthority(
            @RequestBody Map<String, Object> payload,
            HttpServletRequest request) {
        User admin = requireAuthenticatedUser(request);
        try {
            OrgUnitAuthority saved = accessRequestService.saveOrgUnitAuthority(payload, admin.getUsername());
            return ResponseEntity.ok(saved);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", e.getMessage()));
        }
    }

    @DeleteMapping("/api/admin/org-authorities/{id}")
    public ResponseEntity<?> deleteOrgAuthority(
            @PathVariable String id,
            HttpServletRequest request) {
        User admin = requireAuthenticatedUser(request);
        accessRequestService.deactivateOrgUnitAuthority(id, admin.getUsername());
        return ResponseEntity.ok(Map.of("success", true));
    }

    @GetMapping("/api/admin/ad/status")
    public ResponseEntity<Map<String, Object>> getAdStatus() {
        if (activeDirectoryAuthService == null) {
            return ResponseEntity.ok(Map.of("enabled", false, "authMode", "LOCAL"));
        }
        return ResponseEntity.ok(activeDirectoryAuthService.getSafeDiagnostics());
    }

    @GetMapping("/api/admin/ad/search")
    public ResponseEntity<?> searchAdUsers(@RequestParam String q) {
        if (activeDirectoryAuthService == null || !activeDirectoryAuthService.isEnabled()) {
            return ResponseEntity.ok(List.of());
        }
        return ResponseEntity.ok(activeDirectoryAuthService.searchDirectoryUsers(q, 15));
    }

    private User requireAuthenticatedUser(HttpServletRequest request) {
        User authUser = (User) request.getAttribute("authenticatedUser");
        if (authUser == null || !authUser.isActive()) {
            throw new AccessDeniedException("Authenticated active user required.");
        }
        return authUser;
    }
}
