package com.bank.cims.service;

import com.bank.cims.model.UserSession;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

@Service
public class TokenService {
    private static final Logger log = LoggerFactory.getLogger(TokenService.class);
    private static final String HMAC_ALGO = "HmacSHA256";
    private static final long MAX_TOKEN_LIFETIME_MS = 12L * 60 * 60 * 1000;
    private static volatile byte[] developmentSigningKey = null;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired private ConfigurationService configurationService;
    @Autowired private SessionManagementService sessionManagementService;
    @Autowired(required = false) private com.bank.cims.repository.OnboardingSessionRepository onboardingSessionRepository;
    @Autowired private Environment environment;

    public static class TokenClaims {
        public String userId;
        public String username;
        public String role;
        public String sessionId;
        public String tokenType = "FULL_ACCESS";
        public String onboardingSessionId;
        public long iat;
        public long exp;

        public TokenClaims() {}

        public TokenClaims(String userId, String username, String role, String sessionId, long iat, long exp) {
            this.userId = userId;
            this.username = username;
            this.role = role;
            this.sessionId = sessionId;
            this.tokenType = "FULL_ACCESS";
            this.iat = iat;
            this.exp = exp;
        }
    }

    private byte[] getSecretKey() {
        String secret = System.getenv("CIMS_JWT_SECRET");
        if (secret == null || secret.isBlank()) {
            secret = configurationService != null ? configurationService.getString("jwt_secret", null) : null;
        }
        if (secret != null && !secret.isBlank()) {
            return secret.getBytes(StandardCharsets.UTF_8);
        }

        // Fail securely in production if secret is not set (SEC-10)
        if (environment != null && Arrays.asList(environment.getActiveProfiles()).contains("prod")) {
            throw new IllegalStateException("CRITICAL SECURITY CONFIGURATION ERROR: Production JWT signing secret (CIMS_JWT_SECRET) is required.");
        }

        return getOrCreateDevelopmentKey();
    }

    private byte[] getOrCreateDevelopmentKey() {
        if (developmentSigningKey == null) {
            synchronized (TokenService.class) {
                if (developmentSigningKey == null) {
                    String configuredPath = System.getenv("CIMS_JWT_SECRET_FILE");
                    Path primaryPath = configuredPath == null || configuredPath.isBlank()
                            ? Path.of(System.getProperty("user.home"), ".cims", "jwt-signing-key")
                            : Path.of(configuredPath);
                    try {
                        developmentSigningKey = loadOrCreateKeyAt(primaryPath);
                        log.info("Using persistent local JWT signing key.");
                    } catch (IOException | IllegalArgumentException | SecurityException primaryFailure) {
                        if (configuredPath != null && !configuredPath.isBlank()) {
                            throw new IllegalStateException("Unable to load or create the local JWT signing key file.", primaryFailure);
                        }
                        Path workspaceFallback = Path.of("target", ".cims", "jwt-signing-key");
                        try {
                            developmentSigningKey = loadOrCreateKeyAt(workspaceFallback);
                            log.info("Using workspace fallback local JWT signing key at {}.", workspaceFallback);
                        } catch (IOException | IllegalArgumentException | SecurityException fallbackFailure) {
                            IllegalStateException ex = new IllegalStateException("Unable to load or create the local JWT signing key file.", fallbackFailure);
                            ex.addSuppressed(primaryFailure);
                            throw ex;
                        }
                    }
                }
            }
        }
        return developmentSigningKey;
    }

    private byte[] loadOrCreateKeyAt(Path keyPath) throws IOException {
        Path parent = keyPath.getParent();
        if (parent != null) Files.createDirectories(parent);
        if (Files.exists(keyPath)) {
            return readDevelopmentKey(keyPath);
        }
        byte[] generatedKey = new byte[32];
        new SecureRandom().nextBytes(generatedKey);
        String encodedKey = Base64.getEncoder().encodeToString(generatedKey);
        try {
            Files.writeString(keyPath, encodedKey, StandardCharsets.US_ASCII,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            return generatedKey;
        } catch (FileAlreadyExistsException concurrentCreation) {
            return readDevelopmentKey(keyPath);
        }
    }

    private byte[] readDevelopmentKey(Path keyPath) throws IOException {
        byte[] key = Base64.getDecoder().decode(Files.readString(keyPath, StandardCharsets.US_ASCII).trim());
        if (key.length < 32) {
            throw new IllegalArgumentException("The local JWT signing key must contain at least 32 bytes.");
        }
        return key;
    }

    public String generateToken(String userId, String username, String role, String sessionId) {
        int timeoutMinutes = 15;
        try {
            if (configurationService != null) {
                timeoutMinutes = configurationService.getInt("session_timeout_minutes", 15);
            }
        } catch (Exception e) {
            timeoutMinutes = 15;
        }

        long now = System.currentTimeMillis();
        long exp = now + MAX_TOKEN_LIFETIME_MS;

        TokenClaims claims = new TokenClaims(userId, username, role, sessionId, now, exp);
        try {
            String payloadJson = objectMapper.writeValueAsString(claims);
            String payloadBase64 = Base64.getUrlEncoder().withoutPadding().encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
            String signature = sign(payloadBase64);
            return "cims_tkn." + payloadBase64 + "." + signature;
        } catch (Exception e) {
            log.error("Failed to generate token", e);
            throw new RuntimeException("Unable to establish your session right now. Please try again.");
        }
    }

    public String generateToken(String userId, String username, String role) {
        return generateToken(userId, username, role, null);
    }

    public String generateOnboardingToken(String adObjectGuid, String adUsername, String onboardingSessionId) {
        long now = System.currentTimeMillis();
        long exp = now + (30L * 60L * 1000L);
        TokenClaims claims = new TokenClaims();
        claims.userId = adObjectGuid;
        claims.username = adUsername;
        claims.role = "ONBOARDING";
        claims.tokenType = "ONBOARDING_ONLY";
        claims.onboardingSessionId = onboardingSessionId;
        claims.iat = now;
        claims.exp = exp;
        try {
            String payloadJson = objectMapper.writeValueAsString(claims);
            String payloadBase64 = Base64.getUrlEncoder().withoutPadding().encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
            String signature = sign(payloadBase64);
            return "cims_tkn." + payloadBase64 + "." + signature;
        } catch (Exception e) {
            log.error("Failed to generate onboarding token", e);
            throw new RuntimeException("Unable to start your onboarding session right now. Please try again.");
        }
    }

    public TokenClaims validateAndExtract(String token) {
        return validateAndExtract(token, true);
    }

    public TokenClaims validateAndExtract(String token, boolean touchSession) {
        if (token == null || token.isBlank()) return null;
        String cleanToken = token.trim();
        if (cleanToken.startsWith("Bearer ")) {
            cleanToken = cleanToken.substring(7).trim();
        }

        if (!cleanToken.startsWith("cims_tkn.")) {
            return null;
        }

        String[] parts = cleanToken.split("\\.");
        if (parts.length != 3) {
            return null;
        }

        String payloadBase64 = parts[1];
        String claimedSignature = parts[2];

        try {
            String expectedSignature = sign(payloadBase64);
            if (!MessageDigest.isEqual(
                    expectedSignature.getBytes(StandardCharsets.UTF_8),
                    claimedSignature.getBytes(StandardCharsets.UTF_8))) {
                log.warn("Invalid token signature detected");
                return null;
            }

            byte[] decodedBytes = Base64.getUrlDecoder().decode(payloadBase64);
            TokenClaims claims = objectMapper.readValue(decodedBytes, TokenClaims.class);

            if (System.currentTimeMillis() > claims.exp) {
                log.info("Token absolute lifetime expired for user: {}", claims.username);
                return null;
            }

            if ("ONBOARDING_ONLY".equalsIgnoreCase(claims.tokenType)) {
                if (claims.onboardingSessionId == null || claims.onboardingSessionId.isBlank() || onboardingSessionRepository == null) {
                    return null;
                }
                com.bank.cims.model.OnboardingSession onb = onboardingSessionRepository
                        .findByIdAndRevokedFalse(claims.onboardingSessionId)
                        .orElse(null);
                if (onb == null || onb.getExpiresAt() == null || onb.getExpiresAt().isBefore(java.time.LocalDateTime.now())) {
                    log.warn("Onboarding session {} is revoked or expired.", claims.onboardingSessionId);
                    return null;
                }
                return claims;
            }

            // SEC-02 & SEC-03: Validate against persistent server-enforced session if session ID is present
            if (claims.sessionId != null && !claims.sessionId.isBlank()) {
                UserSession sess = (sessionManagementService == null) ? null
                        : (touchSession
                        ? sessionManagementService.validateAndTouchSession(claims.sessionId)
                        : sessionManagementService.validateSessionWithoutTouch(claims.sessionId));
                if (sess == null) {
                    log.warn("Session {} for user {} is revoked, expired, or deactivated.", claims.sessionId, claims.username);
                    return null;
                }
            }

            return claims;
        } catch (Exception e) {
            log.warn("Token parsing error: {}", e.getMessage());
            return null;
        }
    }

    public void invalidateToken(String token) {
        if (token == null || token.isBlank()) return;
        TokenClaims claims = extractWithoutSessionCheck(token);
        if (claims != null && "ONBOARDING_ONLY".equalsIgnoreCase(claims.tokenType)
                && claims.onboardingSessionId != null && onboardingSessionRepository != null) {
            onboardingSessionRepository.findById(claims.onboardingSessionId).ifPresent(s -> {
                s.setRevoked(true);
                onboardingSessionRepository.save(s);
            });
            return;
        }
        if (claims != null && claims.sessionId != null && sessionManagementService != null) {
            sessionManagementService.revokeSession(claims.sessionId, "LOGOUT", claims.userId);
        }
    }

    public TokenClaims extractWithoutSessionCheck(String token) {
        if (token == null || token.isBlank()) return null;
        String cleanToken = token.trim();
        if (cleanToken.startsWith("Bearer ")) cleanToken = cleanToken.substring(7).trim();
        if (!cleanToken.startsWith("cims_tkn.")) return null;
        String[] parts = cleanToken.split("\\.");
        if (parts.length != 3) return null;
        try {
            byte[] decodedBytes = Base64.getUrlDecoder().decode(parts[1]);
            return objectMapper.readValue(decodedBytes, TokenClaims.class);
        } catch (Exception e) {
            return null;
        }
    }

    private String sign(String data) throws Exception {
        Mac mac = Mac.getInstance(HMAC_ALGO);
        SecretKeySpec keySpec = new SecretKeySpec(getSecretKey(), HMAC_ALGO);
        mac.init(keySpec);
        byte[] hmacBytes = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hmacBytes);
    }
}
