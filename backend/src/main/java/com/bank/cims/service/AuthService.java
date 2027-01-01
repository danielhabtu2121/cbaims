package com.bank.cims.service;

import com.bank.cims.model.AccessRequest;
import com.bank.cims.model.OnboardingSession;
import com.bank.cims.model.PasswordHistory;
import com.bank.cims.model.RolePermission;
import com.bank.cims.model.User;
import com.bank.cims.model.UserSession;
import com.bank.cims.repository.AccessRequestRepository;
import com.bank.cims.repository.BranchRepository;
import com.bank.cims.repository.OnboardingSessionRepository;
import com.bank.cims.repository.PasswordHistoryRepository;
import com.bank.cims.repository.RolePermissionRepository;
import com.bank.cims.repository.UserRepository;
import com.bank.cims.service.ad.ActiveDirectoryAuthService;
import com.bank.cims.service.ad.ActiveDirectoryProfile;
import com.bank.cims.service.ad.AdServiceUnavailableException;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class AuthService {
    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private TokenService tokenService;
    @Autowired private CimsService cimsService;
    @Autowired private ConfigurationService configurationService;
    @Autowired private SessionManagementService sessionManagementService;
    @Autowired private PasswordHistoryRepository passwordHistoryRepository;
    @Autowired private AuthorizationScopeService authorizationScopeService;
    @Autowired private BranchRepository branchRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    @Autowired(required = false) private ActiveDirectoryAuthService activeDirectoryAuthService;
    @Autowired(required = false) private OnboardingSessionRepository onboardingSessionRepository;
    @Autowired(required = false) private AccessRequestRepository accessRequestRepository;

    @PostConstruct
    @Transactional
    public void upgradeLegacyPlaintextPasswords() {
        try {
            List<User> all = userRepository.findAll();
            int upgraded = 0;
            for (User u : all) {
                String pwd = u.getPassword();
                if (pwd != null && !pwd.isBlank() && !pwd.startsWith("$2a$") && !pwd.startsWith("$2b$") && !pwd.startsWith("$2y$")) {
                    u.setPassword(passwordEncoder.encode(pwd));
                    userRepository.save(u);
                    upgraded++;
                }
            }
            if (upgraded > 0) {
                log.info("Secure Authentication: Upgraded {} legacy plaintext password(s) to BCrypt hashes.", upgraded);
            }
        } catch (Exception e) {
            log.warn("Password upgrade scan skipped during initialization: {}", e.getMessage());
        }
    }

    public Map<String, Object> authenticate(String identifier, String suppliedPassword, String clientIp, String userAgent) {
        if (identifier == null || identifier.isBlank() || suppliedPassword == null || suppliedPassword.isBlank()) {
            throw new IllegalArgumentException("Username/email and password are required.");
        }

        String cleanIdentifier = identifier.trim();
        Optional<User> opt = userRepository.findByUsernameIgnoreCase(cleanIdentifier)
                .or(() -> userRepository.findByAdUsernameIgnoreCase(cleanIdentifier))
                .or(() -> userRepository.findByEmailIgnoreCase(cleanIdentifier));

        boolean adEnabled = activeDirectoryAuthService != null && activeDirectoryAuthService.isEnabled();
        boolean existingIsLocal = opt.isPresent()
                && !"ACTIVE_DIRECTORY".equalsIgnoreCase(opt.get().getAuthSource())
                && (opt.get().getAdObjectGuid() == null || opt.get().getAdObjectGuid().isBlank());

        if (existingIsLocal) {
            return authenticateLocalUser(opt.get(), suppliedPassword, clientIp, userAgent);
        }

        if (!adEnabled) {
            if (opt.isPresent()) {
                cimsService.logAudit(opt.get().getId(), opt.get().getRole(), "USER_LOGIN_FAILED", "User", opt.get().getId(),
                        "AuthSource", "ACTIVE_DIRECTORY", "ADDisabled", "AD login rejected: AD is disabled (" + clientIp + ")");
                throw new AdServiceUnavailableException("Active Directory authentication is currently disabled.");
            }
            // Security requirement: constant-time failure and generic error message to avoid username enumeration
            passwordEncoder.matches("dummy", "$2a$10$N.zmdr9k7uOCQb376NoUnuTJ8iAt6Z5EHsM8lE9lBOsl7iKTVKIUi");
            cimsService.logAudit("ANONYMOUS", "UNKNOWN", "USER_LOGIN_FAILED", "User", "N/A", "Identifier", maskIdentifier(cleanIdentifier), "Failed", "Failed login: account not found (" + clientIp + ")");
            throw new IllegalArgumentException("Invalid username/email or password.");
        }

        return authenticateWithActiveDirectory(cleanIdentifier, suppliedPassword, opt.orElse(null), clientIp, userAgent);
    }

    private Map<String, Object> authenticateLocalUser(User user, String suppliedPassword, String clientIp, String userAgent) {
        if (!user.isActive()) {
            cimsService.logAudit(user.getId(), user.getRole(), "USER_LOGIN_FAILED", "User", user.getId(), "Status", "Inactive", "Blocked", "Login blocked: user account is deactivated (" + clientIp + ")");
            throw new IllegalStateException("Account is inactive. Please contact the System Administrator.");
        }

        // Account Lockout check (SEC-09)
        LocalDateTime now = LocalDateTime.now();
        if (user.getLockedUntil() != null) {
            if (user.getLockedUntil().isAfter(now)) {
                long minutesRemaining = ChronoUnit.MINUTES.between(now, user.getLockedUntil()) + 1;
                cimsService.logAudit(user.getId(), user.getRole(), "USER_LOGIN_FAILED", "User", user.getId(), "Lockout", "Locked", "Blocked", "Login blocked: account locked for " + minutesRemaining + " more minute(s) (" + clientIp + ")");
                throw new IllegalStateException("Account is temporarily locked due to multiple failed login attempts. Please try again after " + minutesRemaining + " minute(s) or contact the System Administrator.");
            } else {
                user.setLockedUntil(null);
                user.setFailedAttempts(0);
            }
        }

        boolean passwordMatch = false;
        String currentHash = user.getPassword();

        if (currentHash != null && (currentHash.startsWith("$2a$") || currentHash.startsWith("$2b$") || currentHash.startsWith("$2y$"))) {
            passwordMatch = passwordEncoder.matches(suppliedPassword, currentHash);
        } else if (currentHash != null && currentHash.equals(suppliedPassword)) {
            user.setPassword(passwordEncoder.encode(suppliedPassword));
            passwordMatch = true;
        }

        if (!passwordMatch) {
            int currentAttempts = (user.getFailedAttempts() != null ? user.getFailedAttempts() : 0) + 1;
            user.setFailedAttempts(currentAttempts);

            int maxAttempts = configurationService.getInt("max_login_failed_attempts", 6);
            int lockoutMinutes = configurationService.getInt("account_lockout_duration_minutes", 30);

            if (currentAttempts >= maxAttempts) {
                user.setLockedUntil(now.plusMinutes(lockoutMinutes));
                userRepository.save(user);
                cimsService.logAudit(user.getId(), user.getRole(), "ACCOUNT_LOCKED", "User", user.getId(), "Status", "Active", "Locked", "Account locked for " + lockoutMinutes + " minutes after " + currentAttempts + " failed login attempts (" + clientIp + ")");
                throw new IllegalStateException("Account has been locked due to " + currentAttempts + " consecutive failed login attempts. Please try again after " + lockoutMinutes + " minutes or contact your Administrator.");
            } else {
                userRepository.save(user);
                int remainingAttempts = maxAttempts - currentAttempts;
                cimsService.logAudit(user.getId(), user.getRole(), "USER_LOGIN_FAILED", "User", user.getId(), "Attempts", String.valueOf(currentAttempts - 1), String.valueOf(currentAttempts), "Failed login attempt (" + currentAttempts + "/" + maxAttempts + ") (" + clientIp + ")");
                throw new IllegalArgumentException("Invalid username/email or password. " + remainingAttempts + " attempt(s) remaining before account lockout.");
            }
        }

        // Authentication Success: reset failed attempts & record last login
        user.setFailedAttempts(0);
        user.setLockedUntil(null);
        user.setLastLoginAt(now);

        // SEC-05: Password expiry tracking
        int expiryDays = configurationService.getInt("password_expiry_days", 90);
        LocalDateTime changedAt = user.getPasswordChangedAt() != null ? user.getPasswordChangedAt() : user.getLastLoginAt();
        if (changedAt != null && expiryDays > 0) {
            long daysSinceChange = ChronoUnit.DAYS.between(changedAt, now);
            if (daysSinceChange >= expiryDays) {
                user.setPasswordExpired(true);
            } else {
                user.setPasswordExpiryDate(changedAt.plusDays(expiryDays));
            }
        }
        userRepository.save(user);

        return issueFullLoginResponse(user, clientIp, userAgent, false);
    }

    private Map<String, Object> authenticateWithActiveDirectory(
            String cleanIdentifier,
            String suppliedPassword,
            User preMatchedUser,
            String clientIp,
            String userAgent) {
        LocalDateTime now = LocalDateTime.now();
        if (preMatchedUser != null) {
            if (!preMatchedUser.isActive()) {
                cimsService.logAudit(preMatchedUser.getId(), preMatchedUser.getRole(), "USER_LOGIN_FAILED", "User",
                        preMatchedUser.getId(), "Status", "Inactive", "Blocked",
                        "AD login blocked: CBAIMS user account is deactivated (" + clientIp + ")");
                throw new IllegalStateException("Account is inactive. Please contact the System Administrator.");
            }
            if (preMatchedUser.getLockedUntil() != null && preMatchedUser.getLockedUntil().isAfter(now)) {
                long minutesRemaining = ChronoUnit.MINUTES.between(now, preMatchedUser.getLockedUntil()) + 1;
                throw new IllegalStateException("Account is temporarily locked. Please try again after " + minutesRemaining + " minute(s) or contact the System Administrator.");
            }
        }

        ActiveDirectoryAuthService.AdAuthResult adResult = activeDirectoryAuthService.authenticate(cleanIdentifier, suppliedPassword);
        if (adResult.status() == ActiveDirectoryAuthService.AuthStatus.UNAVAILABLE
                || adResult.status() == ActiveDirectoryAuthService.AuthStatus.NOT_ENABLED) {
            cimsService.logAudit("ANONYMOUS", "UNKNOWN", "AD_LOGIN_UNAVAILABLE", "User", "N/A",
                    "Identifier", maskIdentifier(cleanIdentifier), "Unavailable",
                    "Active Directory unavailable (" + clientIp + "): " + adResult.message());
            throw new AdServiceUnavailableException(adResult.message());
        }
        if (adResult.status() == ActiveDirectoryAuthService.AuthStatus.ACCOUNT_DISABLED) {
            cimsService.logAudit("ANONYMOUS", "UNKNOWN", "USER_LOGIN_FAILED", "User", "N/A",
                    "Identifier", maskIdentifier(cleanIdentifier), "DisabledInAD",
                    "AD account disabled (" + clientIp + ")");
            throw new IllegalStateException(adResult.message());
        }
        if (adResult.status() != ActiveDirectoryAuthService.AuthStatus.SUCCESS || adResult.profile() == null) {
            cimsService.logAudit("ANONYMOUS", "UNKNOWN", "USER_LOGIN_FAILED", "User", "N/A",
                    "Identifier", maskIdentifier(cleanIdentifier), "Failed",
                    "Failed Active Directory authentication (" + clientIp + ")");
            throw new IllegalArgumentException("Invalid Active Directory username or password.");
        }

        ActiveDirectoryProfile profile = adResult.profile();
        Optional<User> matched = resolveAdMappedUser(profile);

        if (matched.isPresent()) {
            User user = matched.get();
            if (user.getAdObjectGuid() != null && !user.getAdObjectGuid().isBlank()
                    && !user.getAdObjectGuid().equalsIgnoreCase(profile.objectGuid())) {
                cimsService.logAudit(user.getId(), user.getRole(), "AD_IDENTITY_CONFLICT", "User", user.getId(),
                        "adObjectGuid", user.getAdObjectGuid(), profile.objectGuid(),
                        "Blocked conflicting AD objectGUID for account " + user.getUsername());
                throw new IllegalStateException("Active Directory identity conflict detected for this account. Contact the System Administrator.");
            }
            if (!user.isActive()) {
                cimsService.logAudit(user.getId(), user.getRole(), "USER_LOGIN_FAILED", "User", user.getId(),
                        "Status", "Inactive", "Blocked",
                        "AD login blocked: CBAIMS user account is deactivated (" + clientIp + ")");
                throw new IllegalStateException("Account is inactive. Please contact the System Administrator.");
            }
            if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(now)) {
                long minutesRemaining = ChronoUnit.MINUTES.between(now, user.getLockedUntil()) + 1;
                throw new IllegalStateException("Account is temporarily locked. Please try again after " + minutesRemaining + " minute(s).");
            }

            if (user.getAdObjectGuid() == null || user.getAdObjectGuid().isBlank()) {
                user.setAdObjectGuid(profile.objectGuid());
                cimsService.logAudit(user.getId(), user.getRole(), "AD_IDENTITY_LINKED", "User", user.getId(),
                        "adObjectGuid", "None", profile.objectGuid(),
                        "Linked existing user account to Active Directory identity");
            }
            if (user.getEmployeeId() == null && profile.employeeId() != null && !profile.employeeId().isBlank()) {
                user.setEmployeeId(profile.employeeId());
            }
            if (user.getAdUsername() == null || user.getAdUsername().isBlank()) {
                user.setAdUsername(profile.preferredUsername());
            }
            user.setAuthSource("ACTIVE_DIRECTORY");
            user.setFailedAttempts(0);
            user.setLockedUntil(null);
            user.setLastLoginAt(now);
            user.setLastAdSyncAt(now);
            user.setPasswordExpired(false);
            userRepository.save(user);

            return issueFullLoginResponse(user, clientIp, userAgent, true);
        }

        // Valid AD employee without an approved CBAIMS account -> issue isolated ONBOARDING_ONLY session
        return issueOnboardingResponse(profile, clientIp, userAgent);
    }

    private Optional<User> resolveAdMappedUser(ActiveDirectoryProfile profile) {
        if (profile == null) return Optional.empty();
        if (profile.objectGuid() != null && !profile.objectGuid().isBlank()) {
            Optional<User> byGuid = userRepository.findByAdObjectGuid(profile.objectGuid().trim());
            if (byGuid.isPresent()) return byGuid;
        }
        if (profile.employeeId() != null && !profile.employeeId().isBlank()) {
            Optional<User> byEmpId = userRepository.findByEmployeeIdIgnoreCase(profile.employeeId().trim());
            if (byEmpId.isPresent()) return byEmpId;
        }
        String sam = profile.preferredUsername();
        if (sam != null && !sam.isBlank()) {
            Optional<User> byAdUser = userRepository.findByAdUsernameIgnoreCase(sam);
            if (byAdUser.isPresent()) return byAdUser;
            // Allow linking pre-created AD accounts where username matches sAMAccountName and authSource=ACTIVE_DIRECTORY
            Optional<User> byUsername = userRepository.findByUsernameIgnoreCase(sam);
            if (byUsername.isPresent() && "ACTIVE_DIRECTORY".equalsIgnoreCase(byUsername.get().getAuthSource())) {
                return byUsername;
            }
        }
        return Optional.empty();
    }

    private Map<String, Object> issueFullLoginResponse(User user, String clientIp, String userAgent, boolean adAuthenticated) {
        int timeoutMinutes = configurationService.getSessionTimeoutMinutes();
        int timeoutSeconds = configurationService.getSessionTimeoutSeconds();
        UserSession serverSession = sessionManagementService.createSession(user, clientIp, userAgent, timeoutMinutes, timeoutSeconds);

        String token = tokenService.generateToken(user.getId(), user.getUsername(), user.getRole(), serverSession.getId());

        cimsService.logAudit(user.getId(), user.getRole(), "USER_LOGIN", "User", user.getId(), "Session",
                "LoggedOut", "LoggedIn", (adAuthenticated ? "Successful AD authentication (" : "Successful user authentication (") + clientIp + ")");

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", true);
        response.put("status", "AUTHENTICATED");
        response.put("onboardingRequired", false);
        response.put("authSource", adAuthenticated ? "ACTIVE_DIRECTORY" : (user.getAuthSource() != null ? user.getAuthSource() : "LOCAL"));
        response.put("token", token);
        response.put("sessionId", serverSession.getId());
        response.put("user", safeUser(user));
        response.put("sessionTimeoutMinutes", timeoutMinutes);
        response.put("sessionTimeoutSeconds", timeoutSeconds);
        response.put("passwordExpired", !adAuthenticated && user.isPasswordExpired());
        if (!adAuthenticated && user.isPasswordExpired()) {
            response.put("passwordWarning", "Your password has expired per bank policy. Please change your password.");
        }
        return response;
    }

    private Map<String, Object> issueOnboardingResponse(ActiveDirectoryProfile profile, String clientIp, String userAgent) {
        if (onboardingSessionRepository == null) {
            throw new IllegalStateException("Onboarding session service is not initialized.");
        }
        LocalDateTime now = LocalDateTime.now();
        List<OnboardingSession> existingSessions = onboardingSessionRepository.findByAdObjectGuidAndRevokedFalse(profile.objectGuid());
        for (OnboardingSession existing : existingSessions) {
            existing.setRevoked(true);
        }
        if (!existingSessions.isEmpty()) {
            onboardingSessionRepository.saveAll(existingSessions);
        }

        OnboardingSession session = new OnboardingSession();
        session.setId("onb-" + UUID.randomUUID().toString().substring(0, 12));
        session.setAdObjectGuid(profile.objectGuid());
        session.setEmployeeId(profile.employeeId());
        session.setAdUsername(profile.preferredUsername());
        session.setFullName(profile.displayName() != null && !profile.displayName().isBlank()
                ? profile.displayName() : profile.preferredUsername());
        session.setEmail(profile.mail());
        session.setPhone(profile.telephoneNumber());
        session.setAdRawDepartment(profile.department());
        session.setAdRawTitle(profile.title());
        session.setClientIp(clientIp);
        session.setUserAgent(userAgent != null && userAgent.length() > 255 ? userAgent.substring(0, 255) : userAgent);
        session.setCreatedAt(now);
        session.setExpiresAt(now.plusMinutes(30));
        session.setRevoked(false);
        onboardingSessionRepository.save(session);

        String onboardingToken = tokenService.generateOnboardingToken(
                profile.objectGuid(), profile.preferredUsername(), session.getId());

        AccessRequest latestReq = null;
        if (accessRequestRepository != null) {
            List<AccessRequest> history = accessRequestRepository.findByAdObjectGuidOrderByCreatedAtDesc(profile.objectGuid());
            if (!history.isEmpty()) {
                latestReq = history.get(0);
            }
        }

        String flowStatus = (latestReq != null && ("PENDING_APPROVAL".equalsIgnoreCase(latestReq.getStatus())
                || "RETURNED".equalsIgnoreCase(latestReq.getStatus())))
                ? "PENDING_APPROVAL"
                : "ACCESS_REQUIRED";

        cimsService.logAudit(profile.preferredUsername(), "ONBOARDING", "AD_ONBOARDING_AUTHENTICATED",
                "OnboardingSession", session.getId(), "Status", "None", flowStatus,
                "AD employee authenticated without active CBAIMS account (" + clientIp + ")");

        Map<String, Object> adProfileMap = new LinkedHashMap<>();
        adProfileMap.put("adObjectGuid", profile.objectGuid());
        adProfileMap.put("employeeId", profile.employeeId());
        adProfileMap.put("username", profile.preferredUsername());
        adProfileMap.put("fullName", session.getFullName());
        adProfileMap.put("email", profile.mail());
        adProfileMap.put("phone", profile.telephoneNumber());
        adProfileMap.put("department", profile.department());
        adProfileMap.put("title", profile.title());

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", true);
        response.put("status", flowStatus);
        response.put("onboardingRequired", true);
        response.put("onboardingToken", onboardingToken);
        response.put("onboardingSessionId", session.getId());
        response.put("sessionTimeoutSeconds", 1800);
        response.put("adProfile", adProfileMap);
        response.put("accessRequest", latestReq);
        return response;
    }

    @Transactional
    public Map<String, Object> forgotPassword(String identifier, String clientIp) {
        if (identifier == null || identifier.isBlank()) {
            throw new IllegalArgumentException("Username or corporate email is required.");
        }
        String cleanIdentifier = identifier.trim();
        Optional<User> opt = userRepository.findByUsernameIgnoreCase(cleanIdentifier);
        if (opt.isEmpty()) {
            opt = userRepository.findByEmailIgnoreCase(cleanIdentifier);
        }

        if (opt.isPresent()) {
            User user = opt.get();
            if ("ACTIVE_DIRECTORY".equalsIgnoreCase(user.getAuthSource())) {
                cimsService.logAudit(user.getId(), user.getRole(), "PASSWORD_RESET_BLOCKED_AD", "User", user.getId(),
                        "AuthSource", "ACTIVE_DIRECTORY", "Blocked", "Local password reset rejected for AD-linked user (" + clientIp + ")");
                throw new IllegalStateException("Password reset is managed by Active Directory. Please use corporate domain self-service or contact IT Support.");
            }
            int validityMinutes = configurationService.getInt("password_reset_token_validity_minutes", 15);

            // SEC-08: Cryptographically secure random token, store only SHA-256 hash in database
            byte[] randomBytes = new byte[32];
            new SecureRandom().nextBytes(randomBytes);
            String rawToken = HexFormat.of().formatHex(randomBytes);
            String hashedToken = hashToken(rawToken);

            user.setResetToken(hashedToken);
            user.setResetTokenExpiry(LocalDateTime.now().plusMinutes(validityMinutes));
            userRepository.save(user);

            cimsService.logAudit(user.getId(), user.getRole(), "PASSWORD_RESET_REQUESTED", "User", user.getId(),
                    "ResetToken", "***", "HashedTokenStored", "Password reset requested (" + clientIp + ")");

            // In local/test mode, log delivery simulation for testing without exposing token in response
            log.info("Reset Token generated for user {} (expires in {} mins): {}", user.getUsername(), validityMinutes, rawToken);
        }

        // SEC-08: Banking standard: ALWAYS return generic response to avoid disclosing account existence
        // simulationResetToken is NEVER returned in the API response
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", true);
        response.put("message", "If an account matches that username or corporate email, password recovery instructions have been dispatched.");
        return response;
    }

    @Transactional
    public Map<String, Object> resetPassword(String rawToken, String newPassword, String clientIp) {
        if (rawToken == null || rawToken.isBlank() || newPassword == null || newPassword.isBlank()) {
            throw new IllegalArgumentException("Reset token and new password are required.");
        }

        // SEC-08: Hash incoming token and match against stored hash
        String hashedToken = hashToken(rawToken.trim());
        Optional<User> opt = userRepository.findByResetToken(hashedToken);
        if (opt.isEmpty()) {
            throw new IllegalArgumentException("Invalid or expired password reset token.");
        }

        User user = opt.get();
        if ("ACTIVE_DIRECTORY".equalsIgnoreCase(user.getAuthSource())) {
            throw new IllegalStateException("Password reset is managed by Active Directory. Local password reset is disabled for AD-linked users.");
        }
        if (user.getResetTokenExpiry() == null || user.getResetTokenExpiry().isBefore(LocalDateTime.now())) {
            throw new IllegalArgumentException("Password reset token has expired. Please request a new one.");
        }

        // SEC-04: Enforce complexity
        validatePasswordPolicy(newPassword);

        // SEC-06: Enforce password history
        validatePasswordHistory(user, newPassword);

        // Save old password into password history
        passwordHistoryRepository.save(new PasswordHistory(UUID.randomUUID().toString(), user.getId(), user.getPassword()));

        user.setPassword(passwordEncoder.encode(newPassword));
        user.setResetToken(null);
        user.setResetTokenExpiry(null);
        user.setFailedAttempts(0);
        user.setLockedUntil(null);
        user.setPasswordChangedAt(LocalDateTime.now());
        user.setPasswordExpired(false);
        userRepository.save(user);

        // SEC-03: Invalidate all active user sessions upon reset
        sessionManagementService.revokeAllUserSessions(user.getId(), "PASSWORD_RESET");

        cimsService.logAudit(user.getId(), user.getRole(), "PASSWORD_RESET_COMPLETED", "User", user.getId(),
                "Password", "***", "***", "Password successfully reset via token (" + clientIp + ")");

        return Map.of("success", true, "message", "Password has been reset successfully. You may now log in with your new password.");
    }

    @Transactional
    public Map<String, Object> changePassword(String authenticatedUserId, String currentPassword, String newPassword, String clientIp) {
        if (authenticatedUserId == null || authenticatedUserId.isBlank()) {
            throw new IllegalArgumentException("Authenticated user identity is required.");
        }
        if (currentPassword == null || currentPassword.isBlank()) {
            throw new IllegalArgumentException("Current password is required.");
        }
        if (newPassword == null || newPassword.isBlank()) {
            throw new IllegalArgumentException("New password is required.");
        }

        User user = userRepository.findById(authenticatedUserId.trim())
                .or(() -> userRepository.findByUsername(authenticatedUserId.trim()))
                .orElseThrow(() -> new IllegalArgumentException("Signed-in user account could not be found."));

        if ("ACTIVE_DIRECTORY".equalsIgnoreCase(user.getAuthSource()) || user.getPassword() == null) {
            throw new IllegalStateException("Password changes for Active Directory accounts must be performed through your corporate domain credentials.");
        }

        // SEC-07: STRICTLY VERIFY CURRENT PASSWORD (cannot be bypassed)
        boolean matches = passwordEncoder.matches(currentPassword, user.getPassword());
        if (!matches) {
            throw new IllegalArgumentException("Current password does not match.");
        }

        // SEC-04: Complexity validation
        validatePasswordPolicy(newPassword);

        // SEC-06: History validation
        validatePasswordHistory(user, newPassword);

        // Record old password into history
        passwordHistoryRepository.save(new PasswordHistory(UUID.randomUUID().toString(), user.getId(), user.getPassword()));

        user.setPassword(passwordEncoder.encode(newPassword));
        user.setPasswordChangedAt(LocalDateTime.now());
        user.setPasswordExpired(false);
        userRepository.save(user);

        // SEC-03: Invalidate all active sessions for this user upon password change
        sessionManagementService.revokeAllUserSessions(user.getId(), "PASSWORD_CHANGED");

        cimsService.logAudit(user.getId(), user.getRole(), "CHANGE_PASSWORD", "User", user.getId(),
                "Password", "***", "***", "Password changed successfully (" + clientIp + ")");
        return Map.of("success", true, "message", "Password updated successfully. Other active sessions have been terminated.");
    }

    public void logout(String token, String userId, String clientIp) {
        if (token != null) {
            tokenService.invalidateToken(token);
        }
        String actor = (userId != null && !userId.isBlank()) ? userId : "CURRENT_USER";
        cimsService.logAudit(actor, "USER", "USER_LOGOUT", "User", actor, "Session", "LoggedIn", "LoggedOut", "User logged out (" + clientIp + ")");
    }

    public void validatePasswordHistory(User user, String newPassword) {
        int historyCount = configurationService.getInt("password_history_count", 4);
        if (historyCount <= 0) return;

        // Check against current password
        if (passwordEncoder.matches(newPassword, user.getPassword())) {
            throw new IllegalArgumentException("New password cannot be the same as your current password.");
        }

        // Check against previous N historical passwords
        List<PasswordHistory> history = passwordHistoryRepository.findByUserIdOrderByCreatedAtDesc(user.getId());
        int checkLimit = Math.min(historyCount, history.size());
        for (int i = 0; i < checkLimit; i++) {
            PasswordHistory ph = history.get(i);
            if (passwordEncoder.matches(newPassword, ph.getPasswordHash())) {
                throw new IllegalArgumentException("New password cannot be the same as any of your previous " + historyCount + " passwords.");
            }
        }
    }

    public void validatePasswordPolicy(String password) {
        int minLength = configurationService.getInt("password_min_length", 12);
        boolean requireSpecial = configurationService.getBoolean("password_require_special", true);
        boolean requireUpper = configurationService.getBoolean("password_require_uppercase", true);
        boolean requireAlpha = configurationService.getBoolean("password_require_alpha", true);
        boolean requireDigit = configurationService.getBoolean("password_require_digit", true);

        List<String> violations = new ArrayList<>();
        if (password.length() < minLength) {
            violations.add("must be at least " + minLength + " characters long");
        }
        if (requireAlpha && !password.matches(".*[A-Za-z].*")) {
            violations.add("must contain at least one alphabetic character (A-Z, a-z)");
        }
        if (requireSpecial && !password.matches(".*[^A-Za-z0-9].*")) {
            violations.add("must contain at least one special character (!@#$%^&*...)");
        }
        if (requireUpper && !password.matches(".*[A-Z].*")) {
            violations.add("must contain at least one uppercase letter (A-Z)");
        }
        if (requireDigit && !password.matches(".*[0-9].*")) {
            violations.add("must contain at least one numerical digit (0-9)");
        }

        if (!violations.isEmpty()) {
            throw new IllegalArgumentException("Password does not meet bank security policy requirements: " + String.join(", ", violations) + ".");
        }
    }

    public Map<String, Object> getPasswordPolicy() {
        Map<String, Object> policy = new LinkedHashMap<>();
        policy.put("minLength", configurationService.getInt("password_min_length", 12));
        policy.put("requireSpecial", configurationService.getBoolean("password_require_special", true));
        policy.put("requireUppercase", configurationService.getBoolean("password_require_uppercase", true));
        policy.put("requireAlpha", configurationService.getBoolean("password_require_alpha", true));
        policy.put("requireDigit", configurationService.getBoolean("password_require_digit", true));
        policy.put("maxFailedAttempts", configurationService.getInt("max_login_failed_attempts", 6));
        policy.put("lockoutDurationMinutes", configurationService.getInt("account_lockout_duration_minutes", 30));
        policy.put("sessionTimeoutMinutes", configurationService.getInt("session_timeout_minutes", 15));
        policy.put("sessionTimeoutSeconds", configurationService.getSessionTimeoutSeconds());
        policy.put("passwordExpiryDays", configurationService.getInt("password_expiry_days", 90));
        policy.put("passwordHistoryCount", configurationService.getInt("password_history_count", 4));
        policy.put("adEnabled", activeDirectoryAuthService != null && activeDirectoryAuthService.isEnabled());
        policy.put("adAuthMode", activeDirectoryAuthService != null ? activeDirectoryAuthService.getAuthMode() : "LOCAL");
        return policy;
    }

    public static String hashToken(String rawToken) {
        if (rawToken == null) return null;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            throw new RuntimeException("Unable to complete authentication processing.");
        }
    }

    public Map<String, Object> safeUser(User u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.getId());
        m.put("userId", u.getId());
        m.put("username", u.getUsername());
        m.put("fullName", u.getFullName());
        m.put("name", u.getFullName());
        m.put("email", u.getEmail());
        m.put("phone", u.getPhone());
        String canonRoleList = RoleHierarchyService.canonicalizeRoleList(u.getRole());
        String normRole = !canonRoleList.isBlank() ? canonRoleList : RoleHierarchyService.canonicalRole(u.getRole());
        m.put("role", normRole);
        m.put("roleName", roleDisplayName(normRole));
        m.put("branch", u.getBranch());
        m.put("segment", u.getSegment());
        m.put("bankingType", u.getBankingType());
        m.put("processingCenter", u.getProcessingCenter());
        m.put("district", u.getDistrictId() != null && !u.getDistrictId().isBlank() ? u.getDistrictId() : u.getDistrict());
        m.put("districtName", u.getDistrict());
        m.put("districtId", u.getDistrictId());
        m.put("authSource", u.getAuthSource() != null && !u.getAuthSource().isBlank() ? u.getAuthSource() : "LOCAL");
        m.put("employeeId", u.getEmployeeId());
        m.put("adUsername", u.getAdUsername());
        m.put("adObjectGuid", u.getAdObjectGuid());
        m.put("active", u.isActive());
        m.put("passwordExpired", u.isPasswordExpired());
        m.put("passwordExpiryDate", u.getPasswordExpiryDate() != null ? u.getPasswordExpiryDate().toString() : null);
        m.put("segmentIds", parseSegmentIds(u.getSegmentIds()));
        String branchCode = null;
        try {
            if (u.getBranch() != null && !u.getBranch().isBlank()) {
                branchCode = branchRepository.findFirstByNameIgnoreCase(u.getBranch())
                        .or(() -> branchRepository.findFirstByCodeIgnoreCase(u.getBranch()))
                        .filter(b -> !"DistrictOffice".equalsIgnoreCase(b.getType()))
                        .map(b -> b.getCode())
                        .orElse(null);
            }
        } catch (Exception ignored) { }
        m.put("branchCode", branchCode);
        List<String> parsedRoles = RoleHierarchyService.parseRoles(normRole);
        m.put("isAdmin", parsedRoles.stream().anyMatch(r -> r.contains("SYSADMIN") || r.equals("ADMIN") || r.endsWith("_ADMIN"))
                || normRole.contains("SYSADMIN"));

        // Authoritative scope resolved from persisted assignment, not from the client.
        AuthorizationScopeService.Scope scope = authorizationScopeService.resolve(u);
        m.put("allowedSegments", new ArrayList<>(scope.getAllowedSegments()));
        m.put("allowedBranches", new ArrayList<>(scope.getAllowedBranches()));
        m.put("allowedDistricts", new ArrayList<>(scope.getAllowedDistricts()));
        m.put("bankWide", scope.isBankWide());
        m.put("readOnly", scope.isReadOnly());
        m.put("scopeRestricted", scope.isRestricted());

        try {
            List<String> lookupRoles = !parsedRoles.isEmpty() ? parsedRoles : List.of(normRole);
            Map<String, RolePermission> mergedPerms = new LinkedHashMap<>();
            for (String rCode : lookupRoles) {
                for (RolePermission p : rolePermissionRepository.findByRoleCodeIgnoreCase(rCode)) {
                    if (p != null && p.isActive()) {
                        String key = (rCode + "::" + p.getScreenName()).toUpperCase(Locale.ROOT);
                        mergedPerms.putIfAbsent(key, p);
                    }
                }
            }
            if (mergedPerms.isEmpty() && u.getRole() != null && !u.getRole().equalsIgnoreCase(normRole)) {
                for (RolePermission p : rolePermissionRepository.findByRoleCodeIgnoreCase(u.getRole())) {
                    if (p != null && p.isActive()) {
                        mergedPerms.putIfAbsent((u.getRole() + "::" + p.getScreenName()).toUpperCase(Locale.ROOT), p);
                    }
                }
            }
            m.put("permissions", new ArrayList<>(mergedPerms.values()));
        } catch (Exception ignored) {
            m.put("permissions", List.of());
        }
        return m;
    }

    private List<String> parseSegmentIds(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        try {
            return objectMapper.readValue(raw, new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {});
        } catch (Exception ignored) {
            String cleaned = raw.replace("[", "").replace("]", "").replace("\"", "");
            return Arrays.stream(cleaned.split(",")).map(String::trim).filter(s -> !s.isBlank()).toList();
        }
    }

    private String roleDisplayName(String role) {
        if (role == null || role.isBlank()) return "Bank User";
        List<String> roles = RoleHierarchyService.parseRoles(role);
        if (roles.size() > 1) {
            return roles.stream().map(this::singleRoleDisplayName).distinct().collect(java.util.stream.Collectors.joining(" / "));
        }
        return singleRoleDisplayName(roles.isEmpty() ? role : roles.get(0));
    }

    private String singleRoleDisplayName(String role) {
        if (role == null) return "Bank User";
        return switch (RoleHierarchyService.canonicalRole(role)) {
            case "SYSADMIN" -> "System Administrator";
            case "EXEC" -> "Executive Management";
            case "SRMGMT" -> "Senior Management (District)";
            case "HODEPT" -> "Head Office Department";
            case "DISTDIR" -> "District Director";
            case "BRMGR" -> "Branch Manager";
            case "RO" -> "Relationship Officer (Maker)";
            case "RM" -> "Relationship Manager (Checker)";
            case "MGRCOLLDOC" -> "Manager Collateral & Documentation";
            case "COLLDOCOFF" -> "Collateral & Documentation Officer";
            case "RISK" -> "Risk Management Officer";
            case "COMPLIANCE" -> "Compliance Officer";
            case "AUDITOR", "AUDIT" -> "Internal Auditor";
            case "RDONLY" -> "Read Only Inspector";
            default -> role;
        };
    }

    private String maskIdentifier(String id) {
        if (id == null || id.length() <= 3) return "***";
        return id.substring(0, 2) + "***" + id.substring(id.length() - 1);
    }
}
