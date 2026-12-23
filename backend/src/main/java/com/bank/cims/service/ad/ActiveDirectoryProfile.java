package com.bank.cims.service.ad;

/**
 * Identity and directory profile attributes retrieved from Microsoft Active Directory.
 * Never holds or serializes user passwords.
 */
public record ActiveDirectoryProfile(
        String objectGuid,
        String employeeId,
        String sAMAccountName,
        String userPrincipalName,
        String displayName,
        String mail,
        String telephoneNumber,
        String department,
        String title,
        String distinguishedName,
        boolean accountDisabled
) {
    public String preferredUsername() {
        if (sAMAccountName != null && !sAMAccountName.isBlank()) {
            return sAMAccountName.trim();
        }
        if (userPrincipalName != null && userPrincipalName.contains("@")) {
            return userPrincipalName.substring(0, userPrincipalName.indexOf('@')).trim();
        }
        return userPrincipalName != null ? userPrincipalName.trim() : "";
    }
}
