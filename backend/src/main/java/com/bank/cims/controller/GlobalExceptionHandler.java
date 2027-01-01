package com.bank.cims.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> badRequest(IllegalArgumentException e) {
        if (e.getMessage() != null && e.getMessage().toLowerCase(Locale.ROOT).contains("access denied")) {
            return build(HttpStatus.FORBIDDEN, e.getMessage(), "ACCESS_DENIED",
                    "Verify your branch, district, segment, or banking-type organizational scope.");
        }
        log.warn("Bad request validation rule: {}", e.getMessage());
        return build(HttpStatus.BAD_REQUEST, e.getMessage(), "VALIDATION_RULE_VIOLATION",
                "Review the business rule details above and correct the highlighted inputs or submit an authorized exception request.");
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, Object>> conflict(IllegalStateException e) {
        log.warn("Conflict / state rule violation: {}", e.getMessage());
        return build(HttpStatus.CONFLICT, e.getMessage(), "STATE_OR_AUTHORIZATION_RULE",
                "Verify record workflow state, maker-checker segregation, and organizational scope.");
    }

    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> forbidden(org.springframework.security.access.AccessDeniedException e) {
        String msg = hasText(e.getMessage())
                ? e.getMessage()
                : "Access Denied: Your role or organizational scope is not permitted to perform this action.";
        return build(HttpStatus.FORBIDDEN, msg, "ACCESS_DENIED",
                "Switch to an authorized role/branch or request System Administrator role assignment.");
    }

    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> responseStatus(org.springframework.web.server.ResponseStatusException e) {
        HttpStatus status = HttpStatus.resolve(e.getStatusCode().value());
        String reason = hasText(e.getReason()) ? e.getReason() : e.getMessage();
        return build(status != null ? status : HttpStatus.BAD_REQUEST, reason, "REQUEST_REJECTED", null);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Map<String, Object>> missingParameter(MissingServletRequestParameterException e) {
        log.warn("Missing required request parameter '{}'", e.getParameterName());
        return build(HttpStatus.BAD_REQUEST,
                "A required input value is missing. Please complete all required fields and try again.",
                "MISSING_PARAMETER",
                "Complete all mandatory fields and resubmit.");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> typeMismatch(MethodArgumentTypeMismatchException e) {
        log.warn("Parameter type mismatch on '{}' for value '{}'", e.getName(), e.getValue());
        return build(HttpStatus.BAD_REQUEST,
                "One of the entered values is not in a valid format. Please verify your entries and try again.",
                "INVALID_PARAMETER_FORMAT",
                "Check numeric fields, dates, and selections before resubmitting.");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> unreadableBody(HttpMessageNotReadableException e) {
        log.warn("Unreadable request body: {}", e.getMessage());
        return build(HttpStatus.BAD_REQUEST,
                "Submitted data could not be processed. Check numeric values, date formats, and required selections.",
                "MALFORMED_PAYLOAD",
                "Verify field entries and date formats before resubmitting.");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> methodArgNotValid(MethodArgumentNotValidException e) {
        String details = e.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getDefaultMessage() != null && !fe.getDefaultMessage().isBlank()
                        ? fe.getDefaultMessage()
                        : "Invalid input")
                .distinct()
                .collect(Collectors.joining("; "));
        String msg = hasText(details)
                ? details
                : "Submitted form data failed validation checks. Please review highlighted inputs.";
        return build(HttpStatus.BAD_REQUEST, msg, "FIELD_VALIDATION_FAILED",
                "Correct the highlighted fields and retry.");
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<Map<String, Object>> optimisticLock(OptimisticLockingFailureException e) {
        log.warn("Optimistic lock / batch row mismatch: {}", e.getMessage());
        return build(HttpStatus.CONFLICT,
                "Concurrent Modification Conflict: Another transaction or sync job updated this record while your changes were being saved.",
                "CONCURRENT_UPDATE_CONFLICT",
                "Refresh the latest record state from the server and reapply your update.");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, Object>> dataIntegrity(DataIntegrityViolationException e) {
        String translated = translateTechnicalMessage(e);
        log.warn("Data integrity violation translated to explicit rule: {}", e.getMostSpecificCause() != null ? e.getMostSpecificCause().getMessage() : e.getMessage());
        return build(HttpStatus.BAD_REQUEST, translated, "DATA_INTEGRITY_RULE",
                "Check duplicate identifiers, referenced records, and numeric/text limits.");
    }

    @ExceptionHandler(TransactionSystemException.class)
    public ResponseEntity<Map<String, Object>> transactionSystem(TransactionSystemException e) {
        Throwable root = e.getMostSpecificCause();
        log.warn("Transaction system exception: {}", root != null ? root.getMessage() : e.getMessage());
        if (root instanceof IllegalArgumentException iae) {
            return badRequest(iae);
        }
        if (root instanceof IllegalStateException ise) {
            return conflict(ise);
        }
        String translated = translateTechnicalMessage(e);
        return build(HttpStatus.BAD_REQUEST, translated, "TRANSACTION_RULE_VIOLATION",
                "Verify all mandatory fields and linked records before retrying.");
    }

    @ExceptionHandler({MaxUploadSizeExceededException.class, MultipartException.class})
    public ResponseEntity<Map<String, Object>> uploadSizeExceeded(Exception e) {
        log.warn("Upload size limit error: {}", e.getMessage());
        return build(HttpStatus.PAYLOAD_TOO_LARGE,
                "The uploaded file exceeds the maximum allowed size. Please upload a smaller file and try again.",
                "UPLOAD_SIZE_LIMIT",
                "Reduce file size or split attachments before retrying.");
    }

    @ExceptionHandler({org.springframework.web.servlet.resource.NoResourceFoundException.class, org.springframework.web.servlet.NoHandlerFoundException.class})
    public ResponseEntity<Map<String, Object>> notFound(Exception e) {
        return build(HttpStatus.NOT_FOUND, "The requested resource could not be found.", "NOT_FOUND", null);
    }

    private static final String GENERIC_TECHNICAL_FALLBACK =
            "We could not process your request due to a temporary system or data validation issue. Please review your entries and try again.";

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> generic(Exception e) {
        String ref = java.util.UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        log.error("Unhandled exception [ref={}] caught by GlobalExceptionHandler: ", ref, e);
        String msg = translateTechnicalMessage(e);
        if (!hasText(msg) || isLikelyTechnicalMessage(msg) || GENERIC_TECHNICAL_FALLBACK.equals(msg)) {
            msg = "System Validation Error: We could not complete your request due to an unexpected processing issue. Please try again or contact support (Reference: " + ref + ").";
        }
        return build(HttpStatus.INTERNAL_SERVER_ERROR, msg, "SYSTEM_ERROR",
                "Please refresh the page and retry, or share the reference code with IT Support.");
    }

    public static ResponseEntity<Map<String, Object>> buildErrorResponse(
            HttpStatus status, String message, String ruleCode, String remediation) {
        String safeMessage = hasText(message) ? message.trim() : status.getReasonPhrase();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("timestamp", LocalDateTime.now().toString());
        m.put("status", status.value());
        m.put("success", false);
        m.put("error", safeMessage);
        m.put("message", safeMessage);
        if (hasText(ruleCode)) m.put("ruleCode", ruleCode);
        if (hasText(remediation)) m.put("remediation", remediation);
        return ResponseEntity.status(status).body(m);
    }

    public static ResponseEntity<Map<String, Object>> toReadableErrorResponse(
            Throwable e, HttpStatus defaultStatus, String defaultMessage, String ruleCode) {
        if (e instanceof IllegalArgumentException iae) {
            if (iae.getMessage() != null && iae.getMessage().toLowerCase(Locale.ROOT).contains("access denied")) {
                return buildErrorResponse(HttpStatus.FORBIDDEN, iae.getMessage(), "ACCESS_DENIED",
                        "Verify your branch, district, segment, or banking-type organizational scope.");
            }
            return buildErrorResponse(HttpStatus.BAD_REQUEST,
                    hasText(iae.getMessage()) ? iae.getMessage() : defaultMessage,
                    hasText(ruleCode) ? ruleCode : "VALIDATION_RULE_VIOLATION", null);
        }
        if (e instanceof IllegalStateException ise) {
            HttpStatus st = defaultStatus != null ? defaultStatus : HttpStatus.CONFLICT;
            return buildErrorResponse(st,
                    hasText(ise.getMessage()) ? ise.getMessage() : defaultMessage,
                    hasText(ruleCode) ? ruleCode : "STATE_OR_AUTHORIZATION_RULE", null);
        }
        if (e instanceof org.springframework.security.access.AccessDeniedException ade) {
            return buildErrorResponse(HttpStatus.FORBIDDEN,
                    hasText(ade.getMessage()) ? ade.getMessage() : "Access Denied: Your role or organizational scope is not permitted to perform this action.",
                    "ACCESS_DENIED", null);
        }
        if (e instanceof OptimisticLockingFailureException) {
            return buildErrorResponse(HttpStatus.CONFLICT,
                    "Concurrent Modification Conflict: Another transaction updated this record while your changes were being saved. Refresh and retry.",
                    "CONCURRENT_UPDATE_CONFLICT", null);
        }
        if (e instanceof DataIntegrityViolationException || e instanceof TransactionSystemException) {
            String translated = resolveReadableMessage(e);
            return buildErrorResponse(HttpStatus.BAD_REQUEST,
                    hasText(translated) ? translated : defaultMessage,
                    "DATA_INTEGRITY_RULE", null);
        }
        String translated = resolveReadableMessage(e);
        return buildErrorResponse(
                defaultStatus != null ? defaultStatus : HttpStatus.INTERNAL_SERVER_ERROR,
                hasText(translated) ? translated : defaultMessage,
                hasText(ruleCode) ? ruleCode : "SYSTEM_RULE_ERROR", null);
    }

    private ResponseEntity<Map<String, Object>> build(HttpStatus status, String message, String ruleCode, String remediation) {
        return buildErrorResponse(status, message, ruleCode, remediation);
    }

    public static String resolveReadableMessage(Throwable t) {
        if (t == null) return "";
        Throwable root = t;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        if (root instanceof IllegalArgumentException || root instanceof IllegalStateException) {
            if (hasText(root.getMessage())) return root.getMessage().trim();
        }
        String raw = hasText(root.getMessage()) ? root.getMessage() : (t.getMessage() != null ? t.getMessage() : "");
        String low = raw.toLowerCase(Locale.ROOT);

        if (low.contains("batch update returned unexpected row count")) {
            return "Concurrent Modification Conflict: Another change updated this record before yours could be saved. Please refresh the record and try again.";
        }
        if (low.contains("duplicate key") || low.contains("unique constraint") || low.contains("unique index")) {
            return "Duplicate Identifier Rule Violation: A record with the same unique code, policy number, or reference already exists.";
        }
        if (low.contains("numeric field overflow") || low.contains("value too long")) {
            return "Field Capacity / Numeric Precision Rule Violation: One of the entered amounts or text fields exceeds the maximum allowed length.";
        }
        if (low.contains("violates foreign key") || low.contains("referential integrity")) {
            return "A linked customer, facility, collateral, or parent record could not be found or is still in use.";
        }
        if (low.contains("null value in column") || low.contains("not-null property")) {
            return "A mandatory field is missing. Please complete all required fields and try again.";
        }
        if (low.contains("hikari") || low.contains("unable to acquire jdbc connection") || low.contains("connection timed out")) {
            return "The system is experiencing temporary database load. Please wait a few seconds and try again.";
        }
        if (!hasText(raw) || isLikelyTechnicalMessage(raw)) {
            return GENERIC_TECHNICAL_FALLBACK;
        }
        return raw;
    }

    private static boolean isLikelyTechnicalMessage(String raw) {
        if (!hasText(raw)) return true;
        String low = raw.toLowerCase(Locale.ROOT);
        return low.contains("org.hibernate")
                || low.contains("org.springframework")
                || low.contains("com.bank.cims")
                || low.contains("psqlexception")
                || low.contains("sqlexception")
                || low.contains("jdbc")
                || low.contains("sql")
                || low.contains("check constraint")
                || low.contains("does not exist")
                || low.contains("invalid input syntax")
                || low.contains("cannot invoke")
                || low.contains("nullpointer")
                || low.contains("entitynotfound")
                || low.contains("unable to find")
                || low.contains("indexoutofbounds")
                || low.contains("numberformatexception")
                || low.contains("jsonprocessing")
                || low.contains("jackson");
    }

    private String translateTechnicalMessage(Throwable t) {
        return resolveReadableMessage(t);
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }
}
