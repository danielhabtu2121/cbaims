package com.bank.cims.controller;

import com.bank.cims.model.AccessRequest;
import com.bank.cims.service.AccessRequestService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/onboarding")
@CrossOrigin(origins = "*")
public class OnboardingController {

    private final AccessRequestService accessRequestService;

    public OnboardingController(AccessRequestService accessRequestService) {
        this.accessRequestService = accessRequestService;
    }

    @GetMapping("/me")
    public ResponseEntity<?> getMyOnboardingState(HttpServletRequest request) {
        String sessionId = requireOnboardingSessionId(request);
        return ResponseEntity.ok(accessRequestService.getOnboardingContext(sessionId));
    }

    @GetMapping("/reference-data")
    public ResponseEntity<?> getReferenceData(HttpServletRequest request) {
        requireOnboardingSessionId(request);
        return ResponseEntity.ok(accessRequestService.getOnboardingReferenceData());
    }

    @PostMapping("/preview-approver")
    public ResponseEntity<?> previewApprover(
            @RequestBody(required = false) Map<String, Object> payload,
            HttpServletRequest request) {
        String sessionId = requireOnboardingSessionId(request);
        return ResponseEntity.ok(accessRequestService.previewApprover(sessionId, payload));
    }

    @PostMapping("/access-requests")
    public ResponseEntity<?> submitAccessRequest(
            @RequestBody Map<String, Object> payload,
            HttpServletRequest request) {
        String sessionId = requireOnboardingSessionId(request);
        try {
            return ResponseEntity.ok(accessRequestService.submitOrResubmitRequest(sessionId, payload));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", e.getMessage()));
        }
    }

    @PostMapping("/access-requests/{id}/cancel")
    public ResponseEntity<?> cancelAccessRequest(
            @PathVariable String id,
            @RequestBody(required = false) Map<String, Object> payload,
            HttpServletRequest request) {
        String sessionId = requireOnboardingSessionId(request);
        try {
            String comments = payload != null && payload.get("comments") != null ? String.valueOf(payload.get("comments")) : null;
            AccessRequest cancelled = accessRequestService.cancelRequest(sessionId, id, comments);
            return ResponseEntity.ok(Map.of("success", true, "accessRequest", cancelled));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", e.getMessage()));
        }
    }

    private String requireOnboardingSessionId(HttpServletRequest request) {
        Object attr = request.getAttribute("authenticatedOnboardingSessionId");
        if (attr == null || String.valueOf(attr).isBlank()) {
            throw new AccessDeniedException("A valid onboarding session token is required.");
        }
        return String.valueOf(attr);
    }
}
