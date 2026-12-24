package com.bank.cims.config;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

@Configuration
@ConfigurationProperties(prefix = "cims.ad")
public class ActiveDirectoryProperties {

    private boolean enabled = false;
    private String authMode = "LOCAL"; // LOCAL, HYBRID, AD
    private String url = "ldaps://10.40.30.114:636";
    private String host = "10.40.30.114";
    private int port = 636;
    private String protocol = "ldaps";
    private String domain = "dashenbank.local";
    private String baseDn = "DC=dashenbank,DC=local";
    private String userSearchBase = "DC=dashenbank,DC=local";
    private String bindDn = "CN=CBAIMSAD,OU=Service User,OU=Dashen Head Office,OU=Dashen Bank,DC=dashenbank,DC=local";
    private String bindPassword = "";
    private String userSearchFilter = "(&(objectClass=user)(objectCategory=person)(|(sAMAccountName={0})(userPrincipalName={0})))";
    private int connectTimeoutMs = 5000;
    private int readTimeoutMs = 5000;
    private Ssl ssl = new Ssl();

    private final Environment environment;

    public ActiveDirectoryProperties(Environment environment) {
        this.environment = environment;
    }

    @PostConstruct
    public void validateSecurityConfiguration() {
        boolean isProd = environment != null && environment.acceptsProfiles(Profiles.of("prod"));
        if (enabled && isProd) {
            if (ssl.isTrustAllForNonProdOnly()) {
                throw new IllegalStateException("SECURITY VIOLATION: cims.ad.ssl.trust-all-for-non-prod-only cannot be true in production.");
            }
            if (!ssl.isVerifyHostname()) {
                throw new IllegalStateException("SECURITY VIOLATION: cims.ad.ssl.verify-hostname must be true in production.");
            }
        }
    }

    public static class Ssl {
        private String trustStorePath = "";
        private String trustStorePassword = "";
        private String trustStoreType = "PKCS12";
        private boolean verifyHostname = true;
        private boolean trustAllForNonProdOnly = false;

        public String getTrustStorePath() { return trustStorePath; }
        public void setTrustStorePath(String trustStorePath) { this.trustStorePath = trustStorePath; }
        public String getTrustStorePassword() { return trustStorePassword; }
        public void setTrustStorePassword(String trustStorePassword) { this.trustStorePassword = trustStorePassword; }
        public String getTrustStoreType() { return trustStoreType; }
        public void setTrustStoreType(String trustStoreType) { this.trustStoreType = trustStoreType; }
        public boolean isVerifyHostname() { return verifyHostname; }
        public void setVerifyHostname(boolean verifyHostname) { this.verifyHostname = verifyHostname; }
        public boolean isTrustAllForNonProdOnly() { return trustAllForNonProdOnly; }
        public void setTrustAllForNonProdOnly(boolean trustAllForNonProdOnly) { this.trustAllForNonProdOnly = trustAllForNonProdOnly; }
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getAuthMode() { return authMode; }
    public void setAuthMode(String authMode) { this.authMode = authMode; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public String getHost() { return host; }
    public void setHost(String host) { this.host = host; }
    public int getPort() { return port; }
    public void setPort(int port) { this.port = port; }
    public String getProtocol() { return protocol; }
    public void setProtocol(String protocol) { this.protocol = protocol; }
    public String getDomain() { return domain; }
    public void setDomain(String domain) { this.domain = domain; }
    public String getBaseDn() { return baseDn; }
    public void setBaseDn(String baseDn) { this.baseDn = baseDn; }
    public String getUserSearchBase() { return userSearchBase; }
    public void setUserSearchBase(String userSearchBase) { this.userSearchBase = userSearchBase; }
    public String getBindDn() { return bindDn; }
    public void setBindDn(String bindDn) { this.bindDn = bindDn; }
    public String getBindPassword() { return bindPassword; }
    public void setBindPassword(String bindPassword) { this.bindPassword = bindPassword; }
    public String getUserSearchFilter() { return userSearchFilter; }
    public void setUserSearchFilter(String userSearchFilter) { this.userSearchFilter = userSearchFilter; }
    public int getConnectTimeoutMs() { return connectTimeoutMs; }
    public void setConnectTimeoutMs(int connectTimeoutMs) { this.connectTimeoutMs = connectTimeoutMs; }
    public int getReadTimeoutMs() { return readTimeoutMs; }
    public void setReadTimeoutMs(int readTimeoutMs) { this.readTimeoutMs = readTimeoutMs; }
    public Ssl getSsl() { return ssl; }
    public void setSsl(Ssl ssl) { this.ssl = ssl; }

    public String resolvedLdapUrl() {
        if (url != null && !url.isBlank()) {
            return url.trim();
        }
        String proto = (protocol != null && !protocol.isBlank()) ? protocol.trim() : "ldaps";
        String targetHost = (host != null && !host.isBlank()) ? host.trim() : "10.40.30.114";
        int targetPort = port > 0 ? port : 636;
        return proto + "://" + targetHost + ":" + targetPort;
    }
}
