package com.bank.cims.service.ad;

import com.bank.cims.config.ActiveDirectoryProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.naming.AuthenticationException;
import javax.naming.CommunicationException;
import javax.naming.Context;
import javax.naming.NamingEnumeration;
import javax.naming.NamingException;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.SearchControls;
import javax.naming.directory.SearchResult;
import javax.naming.ldap.InitialLdapContext;
import javax.naming.ldap.LdapContext;
import javax.net.ssl.*;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.*;

/**
 * LDAPS Active Directory authentication and lookup service using JDK JNDI + configurable TrustStore.
 * Never logs or persists user credentials or service-account bind passwords.
 */
@Service
public class LdapActiveDirectoryAuthService implements ActiveDirectoryAuthService {

    private static final Logger log = LoggerFactory.getLogger(LdapActiveDirectoryAuthService.class);
    private static final int AD_ACCOUNTDISABLE_FLAG = 0x0002;
    private static final String[] USER_ATTRIBUTES = new String[]{
            "objectGUID", "employeeID", "sAMAccountName", "userPrincipalName",
            "displayName", "cn", "mail", "telephoneNumber", "department", "title",
            "distinguishedName", "userAccountControl"
    };

    private final ActiveDirectoryProperties props;
    private volatile SSLSocketFactory cachedSslSocketFactory;

    public LdapActiveDirectoryAuthService(ActiveDirectoryProperties props) {
        this.props = props;
    }

    @Override
    public boolean isEnabled() {
        return props.isEnabled();
    }

    @Override
    public String getAuthMode() {
        if (!props.isEnabled()) {
            return "LOCAL";
        }
        String mode = props.getAuthMode();
        return mode != null && !mode.isBlank() ? mode.trim().toUpperCase(Locale.ROOT) : "HYBRID";
    }

    @Override
    public AdAuthResult authenticate(String username, String password) {
        if (!props.isEnabled()) {
            return AdAuthResult.failure(AuthStatus.NOT_ENABLED, "Active Directory authentication is disabled.");
        }
        if (username == null || username.isBlank() || password == null || password.isEmpty()) {
            return AdAuthResult.failure(AuthStatus.INVALID_CREDENTIALS, "Username and password are required.");
        }
        if (props.getBindDn() == null || props.getBindDn().isBlank()
                || props.getBindPassword() == null || props.getBindPassword().isBlank()) {
            log.error("Active Directory bind configuration is incomplete; refusing AD authentication.");
            return AdAuthResult.failure(AuthStatus.UNAVAILABLE, "Active Directory service configuration is incomplete.");
        }

        String normalizedInput = normalizeUsernameInput(username.trim());
        String upnCandidate = normalizedInput.contains("@")
                ? normalizedInput
                : normalizedInput + "@" + props.getDomain();
        String shortCandidate = normalizedInput.contains("@")
                ? normalizedInput.substring(0, normalizedInput.indexOf('@'))
                : normalizedInput;

        LdapContext serviceCtx = null;
        try {
            bindThreadSslFactory();
            serviceCtx = openContext(props.getBindDn(), props.getBindPassword(), "ignore");

            ActiveDirectoryProfile profile = findSingleUser(serviceCtx, shortCandidate, upnCandidate);
            if (profile == null) {
                return AdAuthResult.failure(AuthStatus.INVALID_CREDENTIALS, "Invalid Active Directory credentials.");
            }
            if (profile.accountDisabled()) {
                return AdAuthResult.failure(AuthStatus.ACCOUNT_DISABLED,
                        "Active Directory account is disabled. Contact IT Support.");
            }
            if (profile.distinguishedName() == null || profile.distinguishedName().isBlank()) {
                return AdAuthResult.failure(AuthStatus.INVALID_CREDENTIALS, "Invalid Active Directory credentials.");
            }

            // Step 2: Verify end-user password by binding as the resolved AD distinguishedName
            LdapContext userCtx = null;
            try {
                userCtx = openContext(profile.distinguishedName(), password, "ignore");
                return AdAuthResult.success(profile);
            } catch (AuthenticationException authEx) {
                return AdAuthResult.failure(AuthStatus.INVALID_CREDENTIALS, "Invalid Active Directory credentials.");
            } finally {
                closeQuietly(userCtx);
            }
        } catch (CommunicationException commEx) {
            log.error("Active Directory server unreachable ({}): {}", props.resolvedLdapUrl(), describeCause(commEx));
            return AdAuthResult.failure(AuthStatus.UNAVAILABLE, "Active Directory server is currently unreachable.");
        } catch (AuthenticationException bindEx) {
            String cause = describeCause(bindEx);
            if (cause.contains("data 773")) {
                log.warn("Active Directory service account returned data 773 (password must change at next logon). "
                        + "Authenticating '{}' via direct user LDAPS bind instead; AD admin should still clear data 773 on CBAIMSAD to enable admin directory search.",
                        shortCandidate);
                return authenticateDirectUserBind(username.trim(), shortCandidate, upnCandidate, password);
            }
            log.error("Active Directory service-account bind failed (check CIMS_AD_BIND_DN / CIMS_AD_BIND_PASSWORD): {}", cause);
            return AdAuthResult.failure(AuthStatus.UNAVAILABLE, "Active Directory service authentication failed.");
        } catch (NamingException namingEx) {
            Throwable root = namingEx.getRootCause();
            if (root instanceof java.io.IOException || root instanceof javax.net.ssl.SSLException) {
                log.error("Active Directory TLS/network error ({}): {}", props.resolvedLdapUrl(), describeCause(namingEx));
                return AdAuthResult.failure(AuthStatus.UNAVAILABLE,
                        "Secure LDAPS connection to Active Directory failed certificate or network validation.");
            }
            log.error("Active Directory naming error during authentication: {}", describeCause(namingEx));
            return AdAuthResult.failure(AuthStatus.UNAVAILABLE, "Active Directory authentication service error.");
        } catch (Exception ex) {
            log.error("Unexpected Active Directory error: {}", describeCause(ex));
            return AdAuthResult.failure(AuthStatus.UNAVAILABLE, "Active Directory service error.");
        } finally {
            closeQuietly(serviceCtx);
            AdSslSocketFactory.clearCurrentThread();
        }
    }

    @Override
    public List<ActiveDirectoryProfile> searchDirectoryUsers(String query, int maxResults) {
        if (!props.isEnabled() || query == null || query.isBlank()) {
            return List.of();
        }
        int limit = Math.max(1, Math.min(maxResults, 25));
        LdapContext serviceCtx = null;
        try {
            bindThreadSslFactory();
            serviceCtx = openContext(props.getBindDn(), props.getBindPassword());

            SearchControls controls = new SearchControls();
            controls.setSearchScope(SearchControls.SUBTREE_SCOPE);
            controls.setReturningAttributes(USER_ATTRIBUTES);
            controls.setCountLimit(limit);
            controls.setTimeLimit(props.getReadTimeoutMs());

            String q = escapeLdapFilterValue(query.trim());
            String filter = String.format(
                    "(&(objectClass=user)(objectCategory=person)(|(sAMAccountName=*%s*)(displayName=*%s*)(mail=*%s*)(employeeID=%s)))",
                    q, q, q, q);

            String searchBase = props.getUserSearchBase() != null && !props.getUserSearchBase().isBlank()
                    ? props.getUserSearchBase() : props.getBaseDn();
            NamingEnumeration<SearchResult> results = serviceCtx.search(searchBase, filter, controls);
            List<ActiveDirectoryProfile> profiles = new ArrayList<>();
            while (results.hasMore()) {
                SearchResult sr = results.next();
                profiles.add(mapProfile(sr.getAttributes(), sr.getNameInNamespace()));
            }
            return profiles;
        } catch (Exception ex) {
            log.warn("AD directory search failed: {}", ex.getMessage());
            return List.of();
        } finally {
            closeQuietly(serviceCtx);
            AdSslSocketFactory.clearCurrentThread();
        }
    }

    @Override
    public Map<String, Object> getSafeDiagnostics() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("enabled", props.isEnabled());
        info.put("authMode", getAuthMode());
        info.put("url", props.resolvedLdapUrl());
        info.put("domain", props.getDomain());
        info.put("baseDn", props.getBaseDn());
        info.put("userSearchBase", props.getUserSearchBase());
        info.put("bindDnConfigured", props.getBindDn() != null && !props.getBindDn().isBlank());
        info.put("bindPasswordConfigured", props.getBindPassword() != null && !props.getBindPassword().isBlank());
        info.put("verifyHostname", props.getSsl().isVerifyHostname());
        info.put("trustStoreConfigured", props.getSsl().getTrustStorePath() != null && !props.getSsl().getTrustStorePath().isBlank());
        info.put("trustAllForNonProdOnly", props.getSsl().isTrustAllForNonProdOnly());
        return info;
    }

    private AdAuthResult authenticateDirectUserBind(String rawInput, String shortCandidate, String upnCandidate, String password) {
        // Binds directly as the employee's own AD credentials over LDAPS (zero service-account privilege bypass;
        // AD still enforces wrong-password, disabled, locked, and expired checks directly).
        String directPrincipal = (rawInput.contains("@") || rawInput.contains("\\"))
                ? rawInput
                : upnCandidate;
        LdapContext userCtx = null;
        try {
            userCtx = openContext(directPrincipal, password, "ignore");
            ActiveDirectoryProfile profile = findSingleUser(userCtx, shortCandidate, upnCandidate);
            if (profile == null) {
                log.warn("Direct AD bind succeeded for '{}', but self-lookup returned no entry under search base '{}'.",
                        shortCandidate, props.getUserSearchBase());
                return AdAuthResult.failure(AuthStatus.UNAVAILABLE, "Unable to read Active Directory profile after sign-in.");
            }
            if (profile.accountDisabled()) {
                return AdAuthResult.failure(AuthStatus.ACCOUNT_DISABLED,
                        "Active Directory account is disabled. Contact IT Support.");
            }
            return AdAuthResult.success(profile);
        } catch (AuthenticationException authEx) {
            String cause = describeCause(authEx);
            if (cause.contains("data 533")) {
                return AdAuthResult.failure(AuthStatus.ACCOUNT_DISABLED,
                        "Active Directory account is disabled. Contact IT Support.");
            }
            if (cause.contains("data 773")) {
                return AdAuthResult.failure(AuthStatus.INVALID_CREDENTIALS,
                        "Your Active Directory password must be changed before signing in.");
            }
            if (cause.contains("data 775")) {
                return AdAuthResult.failure(AuthStatus.INVALID_CREDENTIALS,
                        "Your Active Directory account is locked. Contact IT Support.");
            }
            return AdAuthResult.failure(AuthStatus.INVALID_CREDENTIALS, "Invalid Active Directory username or password.");
        } catch (CommunicationException commEx) {
            log.error("Active Directory server unreachable during direct bind ({}): {}", props.resolvedLdapUrl(), describeCause(commEx));
            return AdAuthResult.failure(AuthStatus.UNAVAILABLE, "Active Directory server is currently unreachable.");
        } catch (NamingException namingEx) {
            log.error("Active Directory error during direct user bind/lookup for '{}': {}", shortCandidate, describeCause(namingEx));
            return AdAuthResult.failure(AuthStatus.UNAVAILABLE, "Active Directory authentication service error.");
        }
    }

    private ActiveDirectoryProfile findSingleUser(LdapContext ctx, String shortCandidate, String upnCandidate) throws NamingException {
        SearchControls controls = new SearchControls();
        controls.setSearchScope(SearchControls.SUBTREE_SCOPE);
        controls.setReturningAttributes(USER_ATTRIBUTES);
        controls.setCountLimit(2);
        controls.setTimeLimit(props.getReadTimeoutMs());

        String escapedShort = escapeLdapFilterValue(shortCandidate);
        String escapedUpn = escapeLdapFilterValue(upnCandidate);
        String filter = String.format(
                "(&(objectClass=user)(objectCategory=person)(|(sAMAccountName=%s)(userPrincipalName=%s)(sAMAccountName=%s)))",
                escapedShort, escapedUpn, escapedUpn);

        String searchBase = props.getUserSearchBase() != null && !props.getUserSearchBase().isBlank()
                ? props.getUserSearchBase() : props.getBaseDn();
        NamingEnumeration<SearchResult> results = ctx.search(searchBase, filter, controls);
        try {
            if (!results.hasMore()) {
                return null;
            }
            SearchResult match = results.next();
            try {
                if (results.hasMore()) {
                    log.warn("Ambiguous Active Directory lookup for identifier '{}'; rejecting authentication.", shortCandidate);
                    throw new IllegalStateException("Ambiguous directory account match.");
                }
            } catch (javax.naming.PartialResultException ignored) {
                // Ignore trailing AD referrals (e.g., DomainDnsZones on blocked port 389) after a unique user match
            }
            return mapProfile(match.getAttributes(), match.getNameInNamespace());
        } catch (javax.naming.PartialResultException ignored) {
            return null;
        }
    }

    private LdapContext openContext(String principal, String credentials) throws NamingException {
        return openContext(principal, credentials, "ignore");
    }

    private LdapContext openContext(String principal, String credentials, String referralMode) throws NamingException {
        Hashtable<String, Object> env = new Hashtable<>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.ldap.LdapCtxFactory");
        env.put(Context.PROVIDER_URL, props.resolvedLdapUrl());
        env.put(Context.SECURITY_AUTHENTICATION, "simple");
        env.put(Context.SECURITY_PRINCIPAL, principal);
        env.put(Context.SECURITY_CREDENTIALS, credentials);
        env.put(Context.REFERRAL, referralMode != null ? referralMode : "ignore");
        env.put("com.sun.jndi.ldap.connect.timeout", String.valueOf(props.getConnectTimeoutMs()));
        env.put("com.sun.jndi.ldap.read.timeout", String.valueOf(props.getReadTimeoutMs()));
        env.put("java.naming.ldap.attributes.binary", "objectGUID");
        if (props.resolvedLdapUrl().toLowerCase(Locale.ROOT).startsWith("ldaps://")) {
            env.put("java.naming.ldap.factory.socket", AdSslSocketFactory.class.getName());
        }
        return new InitialLdapContext(env, null);
    }

    private void bindThreadSslFactory() throws Exception {
        if (!props.resolvedLdapUrl().toLowerCase(Locale.ROOT).startsWith("ldaps://")) {
            return;
        }
        SSLSocketFactory factory = getOrCreateSslSocketFactory();
        AdSslSocketFactory.bindForCurrentThread(factory, props.getSsl().isVerifyHostname() && !props.getSsl().isTrustAllForNonProdOnly());
    }

    private SSLSocketFactory getOrCreateSslSocketFactory() throws Exception {
        if (cachedSslSocketFactory != null) {
            return cachedSslSocketFactory;
        }
        synchronized (this) {
            if (cachedSslSocketFactory != null) {
                return cachedSslSocketFactory;
            }
            SSLContext sslContext = SSLContext.getInstance("TLSv1.2");
            if (props.getSsl().isTrustAllForNonProdOnly()) {
                log.warn("NON-PRODUCTION OVERRIDE ACTIVE: cims.ad.ssl.trust-all-for-non-prod-only=true. Do not use in production.");
                // Must extend X509ExtendedTrustManager so JDK 17 does not wrap it in AbstractTrustManagerWrapper
                // and force LDAPS IP-vs-SAN hostname verification when non-prod trust-all is explicitly enabled.
                TrustManager[] trustAll = new TrustManager[]{new X509ExtendedTrustManager() {
                    @Override public void checkClientTrusted(X509Certificate[] chain, String authType) {}
                    @Override public void checkServerTrusted(X509Certificate[] chain, String authType) {}
                    @Override public void checkClientTrusted(X509Certificate[] chain, String authType, java.net.Socket socket) {}
                    @Override public void checkServerTrusted(X509Certificate[] chain, String authType, java.net.Socket socket) {}
                    @Override public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {}
                    @Override public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {}
                    @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                }};
                sslContext.init(null, trustAll, new SecureRandom());
            } else if (props.getSsl().getTrustStorePath() != null && !props.getSsl().getTrustStorePath().isBlank()) {
                KeyStore ts = loadCustomTrustStore(
                        props.getSsl().getTrustStorePath().trim(),
                        props.getSsl().getTrustStorePassword(),
                        props.getSsl().getTrustStoreType());
                TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                tmf.init(ts);
                sslContext.init(null, tmf.getTrustManagers(), new SecureRandom());
            } else {
                TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                tmf.init((KeyStore) null);
                sslContext.init(null, tmf.getTrustManagers(), new SecureRandom());
            }
            cachedSslSocketFactory = sslContext.getSocketFactory();
            return cachedSslSocketFactory;
        }
    }

    private KeyStore loadCustomTrustStore(String pathStr, String password, String type) throws Exception {
        Path path = Path.of(pathStr);
        if (!Files.exists(path)) {
            log.error("AD truststore file not found at configured path: {}", pathStr);
            throw new IllegalStateException("Active Directory secure connection configuration is invalid. Please contact IT Support.");
        }
        String lower = pathStr.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".crt") || lower.endsWith(".cer") || lower.endsWith(".pem")) {
            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            ks.load(null, null);
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            try (InputStream is = Files.newInputStream(path)) {
                Collection<? extends Certificate> certs = cf.generateCertificates(is);
                int i = 0;
                for (Certificate cert : certs) {
                    ks.setCertificateEntry("ad-ca-" + (++i), cert);
                }
            }
            return ks;
        }
        KeyStore ks = KeyStore.getInstance(type != null && !type.isBlank() ? type : "PKCS12");
        char[] pwdChars = password != null ? password.toCharArray() : new char[0];
        try (InputStream is = Files.newInputStream(path)) {
            ks.load(is, pwdChars);
        }
        return ks;
    }

    private ActiveDirectoryProfile mapProfile(Attributes attrs, String fallbackDn) throws NamingException {
        String objectGuid = parseObjectGuid(attrs.get("objectGUID"));
        String employeeId = attrString(attrs, "employeeID");
        String sAM = attrString(attrs, "sAMAccountName");
        String upn = attrString(attrs, "userPrincipalName");
        String displayName = attrString(attrs, "displayName");
        if (displayName == null || displayName.isBlank()) {
            displayName = attrString(attrs, "cn");
        }
        String mail = attrString(attrs, "mail");
        String phone = attrString(attrs, "telephoneNumber");
        String department = attrString(attrs, "department");
        String title = attrString(attrs, "title");
        String dn = attrString(attrs, "distinguishedName");
        if (dn == null || dn.isBlank()) {
            dn = fallbackDn;
        }
        boolean disabled = false;
        String uacStr = attrString(attrs, "userAccountControl");
        if (uacStr != null && !uacStr.isBlank()) {
            try {
                int uac = Integer.parseInt(uacStr.trim());
                disabled = (uac & AD_ACCOUNTDISABLE_FLAG) != 0;
            } catch (NumberFormatException ignored) {
            }
        }
        if ((objectGuid == null || objectGuid.isBlank()) && sAM != null && !sAM.isBlank()) {
            objectGuid = UUID.nameUUIDFromBytes(("AD-SAM:" + sAM.toLowerCase(Locale.ROOT)).getBytes()).toString();
        }
        return new ActiveDirectoryProfile(
                objectGuid,
                employeeId,
                sAM,
                upn,
                displayName != null ? displayName : sAM,
                mail,
                phone,
                department,
                title,
                dn,
                disabled
        );
    }

    private String attrString(Attributes attrs, String name) throws NamingException {
        if (attrs == null) return null;
        Attribute attr = attrs.get(name);
        if (attr == null || attr.get() == null) return null;
        return String.valueOf(attr.get()).trim();
    }

    public static String parseObjectGuid(Attribute guidAttr) throws NamingException {
        if (guidAttr == null || guidAttr.get() == null) return null;
        Object raw = guidAttr.get();
        if (raw instanceof byte[] bytes && bytes.length == 16) {
            return String.format(
                    "%02x%02x%02x%02x-%02x%02x-%02x%02x-%02x%02x-%02x%02x%02x%02x%02x%02x",
                    bytes[3] & 0xff, bytes[2] & 0xff, bytes[1] & 0xff, bytes[0] & 0xff,
                    bytes[5] & 0xff, bytes[4] & 0xff,
                    bytes[7] & 0xff, bytes[6] & 0xff,
                    bytes[8] & 0xff, bytes[9] & 0xff,
                    bytes[10] & 0xff, bytes[11] & 0xff, bytes[12] & 0xff, bytes[13] & 0xff, bytes[14] & 0xff, bytes[15] & 0xff
            );
        }
        return String.valueOf(raw).trim();
    }

    private String normalizeUsernameInput(String raw) {
        if (raw.contains("\\")) {
            return raw.substring(raw.indexOf('\\') + 1).trim();
        }
        return raw;
    }

    public static String escapeLdapFilterValue(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\5c");
                case '*' -> sb.append("\\2a");
                case '(' -> sb.append("\\28");
                case ')' -> sb.append("\\29");
                case '\u0000' -> sb.append("\\00");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String describeCause(Throwable t) {
        if (t == null) return "unknown";
        StringBuilder sb = new StringBuilder();
        Throwable cur = t;
        int depth = 0;
        while (cur != null && depth < 6) {
            if (depth > 0) sb.append(" <- ");
            sb.append(cur.getClass().getSimpleName());
            if (cur.getMessage() != null && !cur.getMessage().isBlank()) {
                sb.append(": ").append(cur.getMessage());
            }
            Throwable next = (cur instanceof NamingException ne && ne.getRootCause() != null)
                    ? ne.getRootCause()
                    : cur.getCause();
            if (next == cur) break;
            cur = next;
            depth++;
        }
        return sb.toString();
    }

    private void closeQuietly(LdapContext ctx) {
        if (ctx != null) {
            try {
                ctx.close();
            } catch (Exception ignored) {
            }
        }
    }
}
