package com.bank.cims.service.ad;

import java.util.List;
import java.util.Map;

public interface ActiveDirectoryAuthService {

    enum AuthStatus {
        SUCCESS,
        INVALID_CREDENTIALS,
        ACCOUNT_DISABLED,
        UNAVAILABLE,
        NOT_ENABLED
    }

    record AdAuthResult(
            AuthStatus status,
            ActiveDirectoryProfile profile,
            String message
    ) {
        public static AdAuthResult success(ActiveDirectoryProfile profile) {
            return new AdAuthResult(AuthStatus.SUCCESS, profile, "Authenticated against Active Directory");
        }

        public static AdAuthResult failure(AuthStatus status, String message) {
            return new AdAuthResult(status, null, message);
        }
    }

    boolean isEnabled();

    /**
     * One of LOCAL, HYBRID, AD.
     */
    String getAuthMode();

    AdAuthResult authenticate(String username, String password);

    List<ActiveDirectoryProfile> searchDirectoryUsers(String query, int maxResults);

    Map<String, Object> getSafeDiagnostics();
}
