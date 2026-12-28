package com.bank.cims.service;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.PostConstruct;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Authoritative runtime source for CIMS business configuration.
 * Values are persisted in cims_system_parameters and refreshed immediately after save.
 */
@Service
public class ConfigurationService {
    @Autowired private SystemParameterRepository systemParameterRepository;
    @Autowired private ReminderScheduleRepository reminderScheduleRepository;
    @Autowired private NotificationTemplateRepository notificationTemplateRepository;
    @Autowired private HolidayCalendarRepository holidayCalendarRepository;
    @Autowired private ApprovalHierarchyConfigRepository approvalHierarchyConfigRepository;
    @Autowired private ApprovedInsurerRepository approvedInsurerRepository;
    @Autowired private MandatoryDocumentRuleRepository mandatoryDocumentRuleRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private CollateralTaxonomyRepository collateralTaxonomyRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private UserRepository userRepository;
    @Autowired @Lazy private CimsService cimsService;
    @Autowired(required = false) @Lazy private com.bank.cims.service.cbs.CbsGateway cbsGateway;
    @Autowired(required = false) @Lazy private SmsIntegrationService smsIntegrationService;

    private final Map<String, String> cache = new ConcurrentHashMap<>();

    private static final Set<String> OPTIONAL_BLANK_KEYS = Set.of(
        "notification_outlook_smtp_username",
        "notification_sms_client_id"
    );

    private static final Set<String> BOOLEAN_KEYS = Set.of(
        "password_require_special",
        "password_require_alpha",
        "password_require_digit",
        "password_require_uppercase",
        "dual_control_strict_mode",
        "approved_insurer_required",
        "mandatory_document_rules_enabled",
        "reminder_scheduler_enabled",
        "exception_scan_enabled",
        "notification_outlook_enabled",
        "notification_outlook_smtp_starttls",
        "notification_sms_enabled"
    );

    private static final Map<String,String> DEFAULTS = Map.ofEntries(
        Map.entry("session_timeout_minutes","15"),
        Map.entry("session_timeout_seconds","900"),
        Map.entry("session_retention_days","90"),
        Map.entry("password_min_length","12"),
        Map.entry("password_require_special","true"),
        Map.entry("password_require_uppercase","true"),
        Map.entry("password_require_alpha","true"),
        Map.entry("password_require_digit","true"),
        Map.entry("password_expiry_days","90"),
        Map.entry("password_history_count","5"),
        Map.entry("password_reset_token_validity_minutes","15"),
        Map.entry("max_login_failed_attempts","5"),
        Map.entry("account_lockout_duration_minutes","30"),
        Map.entry("trusted_proxies","127.0.0.1,::1,localhost"),
        Map.entry("cbs_integration_mode","REAL"),
        Map.entry("cbs_sync_mode","Manual"),
        Map.entry("cbs_sync_interval_minutes","60"),
        Map.entry("dms_integration_mode","Local_Object_Store"),
        Map.entry("default_currency","ETB"),
        Map.entry("min_coverage_adequacy_pct","100"),
        Map.entry("max_insurer_concentration_pct","30"),
        Map.entry("policy_expiry_grace_period_days","15"),
        Map.entry("minimum_policy_validity_days","364"),
        Map.entry("maximum_policy_validity_days","364"),
        Map.entry("dual_control_strict_mode","true"),
        Map.entry("approved_insurer_required","true"),
        Map.entry("mandatory_document_rules_enabled","true"),
        Map.entry("document_expiry_warning_days","30"),
        Map.entry("policy_expiring_status_days","30"),
        Map.entry("reminder_scheduler_enabled","true"),
        Map.entry("reminder_scheduler_interval_minutes","60"),
        Map.entry("reminder_continuation_interval_working_days","2"),
        Map.entry("max_reminder_notifications_per_recipient_per_day","2"),
        Map.entry("customer_notification_frequency_days","5"),
        Map.entry("customer_notification_start_days","30"),
        Map.entry("escalation_first_days_before_expiry","10"),
        Map.entry("escalation_second_days_before_expiry","5"),
        Map.entry("escalation_overdue_start_days","10"),
        Map.entry("escalation_overdue_interval_days","15"),
        Map.entry("exception_scan_enabled","true"),
        Map.entry("exception_scan_interval_minutes","60"),
        Map.entry("exception_sla_days_critical","2"),
        Map.entry("exception_sla_days_high","5"),
        Map.entry("exception_sla_days_medium","10"),
        Map.entry("exception_sla_days_low","15"),
        Map.entry("notification_max_retries","3"),
        Map.entry("notification_sms_sender_id","CBAIMS"),
        Map.entry("notification_sms_max_concat_parts","3"),
        Map.entry("charge_deduction_basis","CBS_BALANCE"),
        Map.entry("insurance_adequacy_formula_mode","TWO_TIER"),
        Map.entry("collateral_release_margin_pct","100.0")
    );

    @PostConstruct
    public void init() { ensureDefaults(); refreshCache(); }

    @Transactional
    public synchronized void ensureDefaults() {
        for (var e : DEFAULTS.entrySet()) {
            if (findExistingIgnoreCase(e.getKey()).isEmpty()) {
                systemParameterRepository.save(new SystemParameter(
                    e.getKey(), e.getValue(), defaultDescription(e.getKey()), canonicalParamType(e.getKey())));
            }
        }

        if (approvedInsurerRepository != null && approvedInsurerRepository.count() == 0) {
            List<ApprovedInsurer> insurers = List.of(
                new ApprovedInsurer("ins-01", "Ethiopian Insurance Corporation", true),
                new ApprovedInsurer("ins-02", "Awash Insurance Company", true),
                new ApprovedInsurer("ins-03", "Nyala Insurance Company", true),
                new ApprovedInsurer("ins-04", "Africa Insurance Company", true),
                new ApprovedInsurer("ins-05", "Nile Insurance Company", true),
                new ApprovedInsurer("ins-06", "The United Insurance Company", true),
                new ApprovedInsurer("ins-07", "Zemen Insurance Company", true)
            );
            approvedInsurerRepository.saveAll(insurers);
        }

        if (collateralTaxonomyRepository != null && collateralTaxonomyRepository.count() == 0) {
            List<CollateralTaxonomy> taxonomies = new ArrayList<>(List.of(
                new CollateralTaxonomy("tax-mat-v-1002", "Vehicle", "Vehicle", "V", "1002", "VEHICLE", true, "Comprehensive Motor Insurance (own damage + third-party liability).", "MANDATORY", null),
                new CollateralTaxonomy("tax-mat-p-1001", "Property", "Building", "P", "1001", "BUILDING", true, "Fire and Lightning insurance", "MANDATORY", null),
                new CollateralTaxonomy("tax-mat-p-1007", "Property", "Business Mortgage", "P", "1007", "BUSINESS_MORTGAGE", true, "Comprehensive all-risk insurance covering machinery, equipment, furniture, fixtures and fitments pledged under the business mortgage including theft and burglary coverage", "MANDATORY", null),
                new CollateralTaxonomy("tax-mat-m-1004", "Marketable Share", "Share Certificate", "M", "1004", "MARKETABLE_SHARE", false, "N/A", "OPTIONAL", null),
                new CollateralTaxonomy("tax-mat-m-1012", "Marketable Share", "Security Issued by Government", "M", "1012", "MARKETABLE_SHARE", false, "N/A", "OPTIONAL", null),
                new CollateralTaxonomy("tax-mat-g-4", "Guarantee", "Guarantee", "G", "4", "GUARANTEE", false, "N/A", "OPTIONAL", null),
                new CollateralTaxonomy("tax-mat-g-1006", "Guarantee", "Personal Guarantee", "G", "1006", "GUARANTEE", false, "N/A", "OPTIONAL", null),
                new CollateralTaxonomy("tax-mat-g-1011", "Guarantee", "Foreign Bank Guarantee", "G", "1011", "GUARANTEE", false, "N/A", "OPTIONAL", null),
                new CollateralTaxonomy("tax-mat-g-1010", "Guarantee", "Export Credit Guarantee(ECG)", "G", "1010", "GUARANTEE", false, "N/A", "OPTIONAL", null),
                new CollateralTaxonomy("tax-mat-g-3", "Guarantee", "Export LC", "G", "3", "GUARANTEE", false, "N/A", "OPTIONAL", null),
                new CollateralTaxonomy("tax-mat-y-mpe", "Plant and Machinery", "Machinery, Plant & Equipment (MPE)", "Y", "-", "MACHINERY", true, "All-risk comprehensive insurance covering the plant/machinery and equipment including theft and burglary coverage", "MANDATORY", null),
                new CollateralTaxonomy("tax-mat-l-metal", "Precious Metal", "Bullion, Precious Metals & Valuable Assets", "L", "-", "PRECIOUS_METAL", true, "All-risk insurance against theft, loss and damage including burglary coverage, while in Bank custody or in transit. Valuation by approved valuator required.", "BEST_PRACTICE", "Recommended Collateral Type | Not stated in the Procedure (Best practice Yes)"),
                new CollateralTaxonomy("tax-mat-2", "Cash and Cash Equivalent", "CASA Account", null, "2", "CASH_EQUIVALENT", false, "N/A", "OPTIONAL", "Recommended Collateral Type: Cash and Cash Equivalent"),
                new CollateralTaxonomy("tax-mat-5", "Cash and Cash Equivalent", "Term Deposit", null, "5", "CASH_EQUIVALENT", false, "N/A", "OPTIONAL", "Recommended Collateral Type: Cash and Cash Equivalent"),
                new CollateralTaxonomy("tax-mat-1003", "Cash and Cash Equivalent", "Cash", null, "1003", "CASH_EQUIVALENT", false, "N/A", "OPTIONAL", "Recommended Collateral Type: Cash and Cash Equivalent"),
                new CollateralTaxonomy("tax-mat-1005", "Inventory", "Merchant (Merchandise and Inventory)", null, "1005", "INVENTORY", true, "Fire, lightning, burglary and spontaneous combustion insurance", "MANDATORY", "Recommended Collateral Type: Inventory"),
                new CollateralTaxonomy("tax-mat-1008", "Clean", "Clean (Clean Loan/Unsecured)", null, "1008", "CLEAN", false, "N/A", "OPTIONAL", "Recommended Collateral Type: Clean"),
                new CollateralTaxonomy("tax-mat-1009", "Cash and Cash Equivalent", "Negotiable bill of Payment", null, "1009", "CASH_EQUIVALENT", false, "N/A", "OPTIONAL", "Recommended Collateral Type: Cash and Cash Equivalent")
            ));
            collateralTaxonomyRepository.saveAll(taxonomies);
        }

        // Preserve any custom/existing users in the database; only seed minimal defaults on a completely empty user table.
        if (userRepository != null && userRepository.count() == 0) {
            String defaultEncodedPwd = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("password123");

            User rm = new User();
            rm.setId("usr-rm");
            rm.setUsername("rm_user");
            rm.setPassword(defaultEncodedPwd);
            rm.setFullName("Relationship Manager");
            rm.setRole("RM");
            rm.setBranch("Head Office");
            rm.setSegment("Corporate Banking");
            rm.setActive(true);
            userRepository.save(rm);

            User brmgr = new User();
            brmgr.setId("usr-brmgr");
            brmgr.setUsername("brmgr_user");
            brmgr.setPassword(defaultEncodedPwd);
            brmgr.setFullName("Branch Manager");
            brmgr.setRole("BRMGR");
            brmgr.setBranch("Addis Ababa Main Branch");
            brmgr.setSegment("Corporate Banking");
            brmgr.setActive(true);
            userRepository.save(brmgr);
        }
    }

    public synchronized void refreshCache() {
        cache.clear();
        for (SystemParameter p : systemParameterRepository.findAll()) {
            if (p.getParamKey()!=null && p.getParamValue()!=null) cache.put(normalize(p.getParamKey()), p.getParamValue().trim());
        }
    }

    private String normalize(String key) { return key == null ? "" : key.trim().toLowerCase(Locale.ROOT); }

    public String getString(String key,String def){ String v=cache.get(normalize(key)); return v==null?def:v; }
    public int getInt(String key,int def){ try{return Integer.parseInt(getString(key,null));}catch(Exception e){return def;} }
    public long getLong(String key,long def){ try{return Long.parseLong(getString(key,null));}catch(Exception e){return def;} }
    public double getDouble(String key,double def){ try{return Double.parseDouble(getString(key,null));}catch(Exception e){return def;} }
    public BigDecimal getDecimal(String key,BigDecimal def){ try{return new BigDecimal(getString(key,null));}catch(Exception e){return def;} }
    public boolean getBoolean(String key,boolean def){ String v=getString(key,null); if(v==null)return def; if(Set.of("true","1","yes","y").contains(v.toLowerCase()))return true; if(Set.of("false","0","no","n").contains(v.toLowerCase()))return false; return def; }

    public double getMinimumCoverageAdequacyPct(){return getDouble("min_coverage_adequacy_pct",100);}
    public double getMaxInsurerConcentrationPct(){return getDouble("max_insurer_concentration_pct",30);}
    public int getPolicyExpiryGracePeriodDays(){return Math.max(0,getInt("policy_expiry_grace_period_days",15));}
    public int getMinimumPolicyValidityDays(){return Math.max(1,getInt("minimum_policy_validity_days",364));}
    public int getMaximumPolicyValidityDays(){return Math.max(1,getInt("maximum_policy_validity_days",364));}
    public boolean isDualControlStrictEnabled(){return getBoolean("dual_control_strict_mode",true);}
    public boolean isApprovedInsurerRequired(){return getBoolean("approved_insurer_required",true);}
    public boolean areMandatoryDocumentRulesEnabled(){return getBoolean("mandatory_document_rules_enabled",true);}
    public int getDocumentExpiryWarningDays(){return Math.max(1,getInt("document_expiry_warning_days",30));}
    public int getPolicyExpiringStatusDays(){return Math.max(1,getInt("policy_expiring_status_days",30));}
    public String getDefaultCurrency(){return getString("default_currency","ETB");}
    public int getSessionTimeoutMinutes(){return Math.max(1,getInt("session_timeout_minutes",15));}
    public int getSessionTimeoutSeconds(){return Math.max(15,getInt("session_timeout_seconds",900));}
    public int getMaxLoginFailedAttempts(){return Math.max(1,getInt("max_login_failed_attempts",5));}
    public String getCbsSyncMode(){return getString("cbs_sync_mode","Manual");}
    public int getCbsSyncIntervalMinutes(){return Math.max(1,getInt("cbs_sync_interval_minutes",60));}
    public String getDmsIntegrationMode(){return getString("dms_integration_mode","Local_Object_Store");}
    public boolean isReminderSchedulerEnabled(){return getBoolean("reminder_scheduler_enabled",true);}
    public int getReminderSchedulerIntervalMinutes(){return Math.max(1,getInt("reminder_scheduler_interval_minutes",60));}
    public int getReminderContinuationIntervalWorkingDays(){return Math.max(1,getInt("reminder_continuation_interval_working_days",2));}
    public int getMaxReminderNotificationsPerRecipientPerDay(){return Math.max(1,getInt("max_reminder_notifications_per_recipient_per_day",2));}
    public int getCustomerNotificationFrequencyDays(){return Math.max(1,getInt("customer_notification_frequency_days",5));}
    public int getCustomerNotificationStartDays(){return Math.max(1,getInt("customer_notification_start_days",30));}
    public int getEscalationFirstDaysBeforeExpiry(){return Math.max(1,getInt("escalation_first_days_before_expiry",10));}
    public int getEscalationSecondDaysBeforeExpiry(){return Math.max(1,getInt("escalation_second_days_before_expiry",5));}
    public int getEscalationOverdueStartDays(){return Math.max(1,getInt("escalation_overdue_start_days",10));}
    public int getEscalationOverdueIntervalDays(){return Math.max(1,getInt("escalation_overdue_interval_days",15));}
    public boolean isExceptionScanEnabled(){return getBoolean("exception_scan_enabled",true);}
    public int getExceptionScanIntervalMinutes(){return Math.max(1,getInt("exception_scan_interval_minutes",60));}
    public String getChargeDeductionBasis(){return getString("charge_deduction_basis","CBS_BALANCE");}
    public String getInsuranceAdequacyFormulaMode(){return getString("insurance_adequacy_formula_mode","TWO_TIER");}
    public double getCollateralReleaseMarginPct(){return getDouble("collateral_release_margin_pct",100.0);}

    public boolean isSensitiveKey(String key, String type) {
        if ("password".equalsIgnoreCase(type)) return true;
        if (key == null) return false;
        String k = key.toLowerCase();
        if (k.startsWith("password_min_") || k.startsWith("password_expiry_") || k.startsWith("password_history_") || k.startsWith("password_require_")) {
            return false;
        }
        return k.endsWith("_password") || k.equals("password") || k.contains("secret") || k.contains("credential")
                || k.contains("private_key") || k.contains("api_key");
    }

    private Optional<SystemParameter> findExistingIgnoreCase(String normalizedKey) {
        Optional<SystemParameter> exact = systemParameterRepository.findById(normalizedKey);
        if (exact.isPresent()) return exact;
        return systemParameterRepository.findAll().stream()
                .filter(p -> p.getParamKey() != null && normalize(p.getParamKey()).equals(normalizedKey))
                .findFirst();
    }

    public List<SystemParameter> getAllParameters() {
        List<SystemParameter> list = systemParameterRepository.findAll();
        Map<String, SystemParameter> deduped = new LinkedHashMap<>();
        for (SystemParameter p : list) {
            if (p.getParamKey() == null) continue;
            String normKey = normalize(p.getParamKey());
            SystemParameter existing = deduped.get(normKey);
            if (existing != null && existing.getParamKey().equals(normKey)) {
                continue; // Prefer canonical lowercase row when duplicate case variants exist
            }
            String paramType = (p.getParamType() != null && !p.getParamType().isBlank() && !"string".equalsIgnoreCase(p.getParamType()))
                    ? p.getParamType()
                    : canonicalParamType(normKey);
            SystemParameter display = new SystemParameter(normKey, p.getParamValue(),
                    (p.getDescription() != null && !p.getDescription().isBlank()) ? p.getDescription() : defaultDescription(normKey),
                    paramType);
            if (isSensitiveKey(normKey, paramType)) {
                display.setParamValue(p.getParamValue() != null && !p.getParamValue().isBlank() ? "••••••••" : "");
            }
            deduped.put(normKey, display);
        }
        List<SystemParameter> safeList = new ArrayList<>(deduped.values());
        safeList.sort(Comparator.comparing(SystemParameter::getParamKey, String.CASE_INSENSITIVE_ORDER));
        return safeList;
    }

    @Transactional
    public synchronized SystemParameter saveParameter(SystemParameter incoming,String userId){
        if(incoming==null||incoming.getParamKey()==null||incoming.getParamKey().isBlank()) throw new IllegalArgumentException("Parameter key is mandatory.");
        if (userId != null && !userId.isBlank() && !"SYSADMIN".equalsIgnoreCase(userId)) {
            cimsService.assertUserPermission(userId, "Administration", "EDIT");
        }
        String key=normalize(incoming.getParamKey());
        Optional<SystemParameter> oldOpt=findExistingIgnoreCase(key);
        String oldKey=oldOpt.map(SystemParameter::getParamKey).orElse(key);
        String old=oldOpt.map(SystemParameter::getParamValue).orElse(null);
        String effectiveType = (incoming.getParamType() != null && !incoming.getParamType().isBlank() && !"string".equalsIgnoreCase(incoming.getParamType()))
                ? incoming.getParamType()
                : oldOpt.map(SystemParameter::getParamType).orElse(canonicalParamType(key));
        boolean sensitive = isSensitiveKey(key, effectiveType);

        String rawVal = incoming.getParamValue() == null ? "" : incoming.getParamValue().trim();
        boolean isMasked = "••••••••".equals(rawVal) || "********".equals(rawVal);

        String value;
        if (sensitive && (isMasked || rawVal.isEmpty()) && oldOpt.isPresent()) {
            value = oldOpt.get().getParamValue() == null ? "" : oldOpt.get().getParamValue();
        } else if (rawVal.isEmpty() && (sensitive || OPTIONAL_BLANK_KEYS.contains(key))) {
            value = "";
        } else if (rawVal.isEmpty()) {
            throw new IllegalArgumentException("Parameter value is mandatory.");
        } else {
            validate(key, rawVal);
            value = normalizeValue(key, rawVal);
        }

        // Remove legacy mixed/uppercase duplicate row if key casing differed (e.g. COLLATERAL_RELEASE_MARGIN_PCT)
        if (oldOpt.isPresent() && !oldKey.equals(key)) {
            systemParameterRepository.deleteById(oldKey);
        }

        SystemParameter target = (oldOpt.isPresent() && oldKey.equals(key)) ? oldOpt.get() : new SystemParameter();
        target.setParamKey(key);
        target.setParamValue(value);
        target.setParamType(canonicalParamType(key) != null && !"string".equals(canonicalParamType(key))
                ? canonicalParamType(key)
                : (effectiveType != null && !effectiveType.isBlank() ? effectiveType : "string"));
        target.setDescription(incoming.getDescription()!=null&&!incoming.getDescription().isBlank()?incoming.getDescription().trim():defaultDescription(key));
        SystemParameter saved=systemParameterRepository.save(target);
        cache.put(key,value);

        // Keep paired session timeout parameters synchronized so changes take effect system-wide
        if ("session_timeout_minutes".equals(key)) {
            int mins = parseInt(key, value);
            int syncedSecs = Math.max(15, mins * 60);
            syncCompanionParameter("session_timeout_seconds", String.valueOf(syncedSecs), "integer", userId,
                    "Auto-synced with session_timeout_minutes (" + mins + " min).");
        } else if ("session_timeout_seconds".equals(key)) {
            int secs = parseInt(key, value);
            int syncedMins = Math.max(1, (int) Math.round(secs / 60.0));
            syncCompanionParameter("session_timeout_minutes", String.valueOf(syncedMins), "integer", userId,
                    "Auto-synced with session_timeout_seconds (" + secs + " s).");
        }

        if ("cbs_integration_mode".equals(key) && cbsGateway != null) {
            cbsGateway.setMode(value.toUpperCase(Locale.ROOT));
        }
        if (key.startsWith("notification_sms_") && smsIntegrationService != null) {
            smsIntegrationService.invalidateTokenCache();
        }
        cimsService.logAudit(userId==null?"SYSADMIN":userId,"SYSADMIN","UPDATE_SYSTEM_PARAMETER","SystemParameter",key,"ParamValue",
                old==null?"<not configured>":(sensitive ? "••••••••" : old),
                sensitive ? (value.isBlank() ? "<empty>" : "••••••••") : value,
                "Runtime configuration changed; cache refreshed immediately.");

        SystemParameter response = new SystemParameter(saved.getParamKey(), saved.getParamValue(), saved.getDescription(), saved.getParamType());
        if (sensitive) {
            response.setParamValue(saved.getParamValue() != null && !saved.getParamValue().isBlank() ? "••••••••" : "");
        }
        return response;
    }

    private void syncCompanionParameter(String companionKey, String companionValue, String paramType, String userId, String note) {
        SystemParameter companion = findExistingIgnoreCase(companionKey).orElseGet(() ->
                new SystemParameter(companionKey, companionValue, defaultDescription(companionKey), paramType));
        String oldVal = companion.getParamValue();
        if (companionValue.equals(oldVal) && companionKey.equals(companion.getParamKey())) return;
        companion.setParamKey(companionKey);
        companion.setParamValue(companionValue);
        companion.setParamType(paramType);
        if (companion.getDescription() == null || companion.getDescription().isBlank()) {
            companion.setDescription(defaultDescription(companionKey));
        }
        systemParameterRepository.save(companion);
        cache.put(companionKey, companionValue);
        cimsService.logAudit(userId==null?"SYSADMIN":userId,"SYSADMIN","UPDATE_SYSTEM_PARAMETER","SystemParameter",companionKey,"ParamValue",
                oldVal==null?"<not configured>":oldVal, companionValue, note);
    }

    private String normalizeValue(String key, String value) {
        if (BOOLEAN_KEYS.contains(key)) {
            return Set.of("true","1","yes","y").contains(value.toLowerCase(Locale.ROOT)) ? "true" : "false";
        }
        return switch (key) {
            case "cbs_sync_mode" -> value.equalsIgnoreCase("Scheduled") ? "Scheduled" : "Manual";
            case "dms_integration_mode" -> (value.equalsIgnoreCase("Alfresco_DMS") || value.equalsIgnoreCase("Alfresco"))
                    ? "Alfresco_DMS" : "Local_Object_Store";
            case "cbs_integration_mode", "default_currency", "charge_deduction_basis",
                 "insurance_adequacy_formula_mode", "notification_outlook_provider",
                 "notification_sms_provider", "notification_sms_challenge_algo" -> value.toUpperCase(Locale.ROOT);
            default -> value;
        };
    }

    private String canonicalParamType(String key) {
        if (key == null) return "string";
        if (BOOLEAN_KEYS.contains(key)) return "boolean";
        if (isSensitiveKey(key, null)) return "password";
        return switch (key) {
            case "min_coverage_adequacy_pct", "max_insurer_concentration_pct", "collateral_release_margin_pct",
                 "insurance_coverage_threshold", "coverage_threshold_percentage" -> "percentage";
            case "session_timeout_minutes", "session_timeout_seconds", "session_retention_days",
                 "password_min_length", "password_expiry_days", "password_history_count",
                 "password_reset_token_validity_minutes", "max_login_failed_attempts", "account_lockout_duration_minutes",
                 "cbs_sync_interval_minutes", "policy_expiry_grace_period_days", "minimum_policy_validity_days",
                 "maximum_policy_validity_days", "document_expiry_warning_days", "policy_expiring_status_days",
                 "reminder_scheduler_interval_minutes", "reminder_continuation_interval_working_days",
                 "max_reminder_notifications_per_recipient_per_day", "customer_notification_frequency_days",
                 "customer_notification_start_days", "escalation_first_days_before_expiry",
                 "escalation_second_days_before_expiry", "escalation_overdue_start_days",
                 "escalation_overdue_interval_days", "exception_scan_interval_minutes",
                 "exception_sla_days_critical", "exception_sla_days_high", "exception_sla_days_medium",
                 "exception_sla_days_low", "notification_max_retries", "notification_outlook_smtp_port",
                 "notification_outlook_connection_timeout_ms", "notification_outlook_read_timeout_ms",
                 "notification_outlook_write_timeout_ms", "notification_sms_timeout_ms",
                 "notification_sms_max_concat_parts" -> "integer";
            case "notification_outlook_sender_email" -> "email";
            case "notification_sms_token_url", "notification_sms_api_url" -> "url";
            default -> "string";
        };
    }

    public void validate(String key,String value){
        if (BOOLEAN_KEYS.contains(key)) {
            if (!value.matches("(?i)(true|false|1|0|yes|no|y|n)")) {
                throw new IllegalArgumentException(key + " must be boolean (true or false).");
            }
            return;
        }
        switch(key){
            case "min_coverage_adequacy_pct","max_insurer_concentration_pct" -> {
                double v=parseDouble(key,value);
                if(v<=0||v>100) throw new IllegalArgumentException(key+" must be greater than 0 and no more than 100.");
            }
            case "collateral_release_margin_pct" -> {
                double v=parseDouble(key,value);
                if(v<=0||v>200) throw new IllegalArgumentException(key+" must be greater than 0 and no more than 200.");
            }
            case "policy_expiry_grace_period_days" -> {
                int parsed = parseInt(key,value);
                if(parsed<0) throw new IllegalArgumentException(key+" must be greater than zero (or 0 to disable).");
            }
            case "password_history_count","notification_max_retries" -> {
                int parsed = parseInt(key,value);
                if(parsed<0) throw new IllegalArgumentException(key+" must be zero or greater.");
            }
            case "session_timeout_seconds" -> {
                int parsed = parseInt(key,value);
                if(parsed<15) throw new IllegalArgumentException("session_timeout_seconds must be at least 15 seconds.");
            }
            case "password_min_length" -> {
                int parsed = parseInt(key,value);
                if(parsed<6||parsed>128) throw new IllegalArgumentException("password_min_length must be between 6 and 128 characters.");
            }
            case "notification_outlook_smtp_port" -> {
                int parsed = parseInt(key,value);
                if(parsed<1||parsed>65535) throw new IllegalArgumentException("notification_outlook_smtp_port must be between 1 and 65535.");
            }
            case "notification_outlook_connection_timeout_ms","notification_outlook_read_timeout_ms","notification_outlook_write_timeout_ms","notification_sms_timeout_ms" -> {
                int parsed = parseInt(key,value);
                if(parsed<1000||parsed>120000) throw new IllegalArgumentException(key+" must be between 1000 and 120000 ms.");
            }
            case "notification_sms_max_concat_parts" -> {
                int parsed = parseInt(key,value);
                if(parsed<1||parsed>10) throw new IllegalArgumentException("notification_sms_max_concat_parts must be between 1 and 10.");
            }
            case "minimum_policy_validity_days","maximum_policy_validity_days","session_timeout_minutes","session_retention_days",
                 "max_login_failed_attempts","account_lockout_duration_minutes","password_expiry_days",
                 "password_reset_token_validity_minutes","cbs_sync_interval_minutes","reminder_scheduler_interval_minutes",
                 "reminder_continuation_interval_working_days","max_reminder_notifications_per_recipient_per_day",
                 "customer_notification_frequency_days","customer_notification_start_days","escalation_first_days_before_expiry",
                 "escalation_second_days_before_expiry","escalation_overdue_start_days","escalation_overdue_interval_days",
                 "document_expiry_warning_days","policy_expiring_status_days","exception_scan_interval_minutes",
                 "exception_sla_days_critical","exception_sla_days_high","exception_sla_days_medium","exception_sla_days_low" -> {
                int parsed = parseInt(key,value);
                if(parsed<=0) throw new IllegalArgumentException(key+" must be greater than zero.");
                if("minimum_policy_validity_days".equals(key)){
                    int max=getMaximumPolicyValidityDays();
                    if(parsed>max) throw new IllegalArgumentException("minimum_policy_validity_days ("+parsed+") cannot exceed maximum_policy_validity_days ("+max+"). Increase maximum_policy_validity_days first.");
                } else if("maximum_policy_validity_days".equals(key)){
                    int min=getMinimumPolicyValidityDays();
                    if(parsed<min) throw new IllegalArgumentException("maximum_policy_validity_days ("+parsed+") cannot be less than minimum_policy_validity_days ("+min+"). Lower minimum_policy_validity_days first.");
                }
            }
            case "cbs_sync_mode" -> { if(!value.equalsIgnoreCase("Manual")&&!value.equalsIgnoreCase("Scheduled")) throw new IllegalArgumentException("CBS sync mode must be Manual or Scheduled."); }
            case "cbs_integration_mode" -> { if(!value.equalsIgnoreCase("REAL")&&!value.equalsIgnoreCase("SIMULATOR")) throw new IllegalArgumentException("CBS integration mode must be REAL or SIMULATOR."); }
            case "dms_integration_mode" -> { if(!value.equalsIgnoreCase("Local_Object_Store")&&!value.equalsIgnoreCase("Alfresco_DMS")&&!value.equalsIgnoreCase("Alfresco")) throw new IllegalArgumentException("DMS integration mode must be Local_Object_Store or Alfresco_DMS."); }
            case "charge_deduction_basis" -> { if(!value.equalsIgnoreCase("CBS_BALANCE")&&!value.equalsIgnoreCase("REGISTERED_MORTGAGE_AMOUNT")) throw new IllegalArgumentException("charge_deduction_basis must be CBS_BALANCE or REGISTERED_MORTGAGE_AMOUNT."); }
            case "insurance_adequacy_formula_mode" -> { if(!value.equalsIgnoreCase("TWO_TIER")&&!value.equalsIgnoreCase("SINGLE_TIER_ASSET")&&!value.equalsIgnoreCase("SINGLE_TIER_EXPOSURE")) throw new IllegalArgumentException("insurance_adequacy_formula_mode must be TWO_TIER, SINGLE_TIER_ASSET, or SINGLE_TIER_EXPOSURE."); }
            case "notification_outlook_provider" -> { if(!value.equalsIgnoreCase("OFFICE365_SMTP")) throw new IllegalArgumentException("Only OFFICE365_SMTP is supported for email dispatch."); }
            case "notification_sms_provider" -> {
                Set<String> allowed = Set.of("DASHEN_DATAPOWER","ETHIO_TELECOM_REST","TWILIO_REST","HTTP_GATEWAY","SIMULATOR");
                if(!allowed.contains(value.toUpperCase(Locale.ROOT))) throw new IllegalArgumentException("SMS provider must be one of: "+String.join(", ",allowed)+".");
            }
            case "notification_sms_phone_format" -> { if(!Set.of("+251","251","09").contains(value)) throw new IllegalArgumentException("Phone format must be +251, 251, or 09."); }
            case "notification_sms_challenge_algo" -> { if(!Set.of("S256","PLAIN").contains(value.toUpperCase(Locale.ROOT))) throw new IllegalArgumentException("OAuth challenge algorithm must be S256 or PLAIN."); }
            case "notification_outlook_sender_email" -> { if(!value.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) throw new IllegalArgumentException("Sender email must be a valid email address."); }
            case "notification_sms_token_url","notification_sms_api_url" -> { if(!value.matches("^https?://\\S+$")) throw new IllegalArgumentException(key+" must start with http:// or https://."); }
            case "default_currency" -> { if(!value.matches("[A-Za-z]{3}")) throw new IllegalArgumentException("Default currency must be a three-letter code."); }
            default -> { if(value.length()>4000) throw new IllegalArgumentException("Parameter value is too long."); }
        }
    }
    private int parseInt(String k,String v){try{return Integer.parseInt(v);}catch(Exception e){throw new IllegalArgumentException(k+" must be a whole number.");}}
    private double parseDouble(String k,String v){try{return Double.parseDouble(v);}catch(Exception e){throw new IllegalArgumentException(k+" must be numeric.");}}

    private String defaultDescription(String k){
        return switch(k){
            case "session_timeout_minutes"->"Session idle timeout in minutes (auto-syncs with session_timeout_seconds).";
            case "session_timeout_seconds"->"Session idle inactivity timeout in seconds (auto-syncs with session_timeout_minutes).";
            case "session_retention_days"->"Days to retain expired sessions before automated purge.";
            case "password_min_length"->"Minimum character length for local user passwords (6–128).";
            case "password_require_alpha"->"Require at least one alphabetic character in local passwords.";
            case "password_require_digit"->"Require at least one numeric digit in local passwords.";
            case "password_require_uppercase"->"Require at least one uppercase letter in local passwords.";
            case "password_require_special"->"Require at least one special character in local passwords.";
            case "password_expiry_days"->"Days before local passwords expire and require rotation.";
            case "password_history_count"->"Previous passwords remembered to block reuse (0 disables history).";
            case "password_reset_token_validity_minutes"->"Validity duration in minutes for password reset tokens.";
            case "max_login_failed_attempts"->"Failed login attempts allowed before locking an account.";
            case "account_lockout_duration_minutes"->"Duration in minutes a locked account remains blocked.";
            case "trusted_proxies"->"Comma-separated reverse proxy IPs trusted for X-Forwarded-For.";
            case "cbs_integration_mode"->"Active Core Banking adapter (REAL or SIMULATOR).";
            case "cbs_sync_mode"->"CBS synchronization trigger mode (Manual or Scheduled).";
            case "cbs_sync_interval_minutes"->"Interval in minutes between scheduled CBS sync runs.";
            case "dms_integration_mode"->"Active document storage backend (Local_Object_Store or Alfresco_DMS).";
            case "default_currency"->"Three-letter ISO default currency code (e.g. ETB).";
            case "charge_deduction_basis"->"Senior charge basis for 2nd-degree collateral capacity calculations.";
            case "insurance_adequacy_formula_mode"->"Formula used to evaluate collateral insurance adequacy.";
            case "collateral_release_margin_pct"->"Required remaining security margin (%) for early collateral release (1–200).";
            case "min_coverage_adequacy_pct"->"Minimum insurance coverage adequacy threshold (%).";
            case "max_insurer_concentration_pct"->"Maximum permitted portfolio share per insurer (%).";
            case "policy_expiry_grace_period_days"->"Grace period in days after policy expiry (0 disables grace).";
            case "minimum_policy_validity_days"->"Minimum policy validity duration in days for linked term facilities.";
            case "maximum_policy_validity_days"->"Maximum permitted insurance coverage period in days (default 364 days).";
            case "dual_control_strict_mode"->"Enforce maker/checker segregation of duties.";
            case "approved_insurer_required"->"Block policy activation for insurers outside the approved list.";
            case "mandatory_document_rules_enabled"->"Enforce configured mandatory ownership documents.";
            case "document_expiry_warning_days"->"Days before document expiry to raise warning alerts.";
            case "policy_expiring_status_days"->"Days before expiry when policy status becomes Expiring.";
            case "reminder_scheduler_enabled"->"Enable automatic policy expiry reminder processing.";
            case "reminder_scheduler_interval_minutes"->"Minimum interval in minutes between automatic reminder runs.";
            case "reminder_continuation_interval_working_days"->"Working-day cadence parameter (schedule rules in Reminder Schedules tab take precedence).";
            case "max_reminder_notifications_per_recipient_per_day"->"Maximum reminder notifications to one recipient per day.";
            case "customer_notification_frequency_days"->"Customer reminder frequency parameter (schedule rules in Reminder Schedules tab take precedence).";
            case "customer_notification_start_days"->"Customer reminder lead window parameter (schedule rules in Reminder Schedules tab take precedence).";
            case "escalation_first_days_before_expiry"->"First renewal escalation threshold in days before expiry.";
            case "escalation_second_days_before_expiry"->"Second renewal escalation threshold in days before expiry.";
            case "escalation_overdue_start_days"->"Days overdue before district/area escalation begins.";
            case "escalation_overdue_interval_days"->"Repeat overdue escalation interval in days.";
            case "exception_scan_enabled"->"Enable automatic background exception scanning.";
            case "exception_scan_interval_minutes"->"Interval in minutes between background exception scans.";
            case "exception_sla_days_critical"->"SLA target days for Critical severity exceptions.";
            case "exception_sla_days_high"->"SLA target days for High severity exceptions.";
            case "exception_sla_days_medium"->"SLA target days for Medium severity exceptions.";
            case "exception_sla_days_low"->"SLA target days for Low severity exceptions.";
            case "notification_max_retries"->"Maximum retry attempts for failed outbound notifications.";
            case "notification_sms_sender_id"->"Sender ID tag attached to outbound SMS metadata.";
            case "notification_sms_max_concat_parts"->"Maximum concatenated SMS segments allowed per message (1–10).";
            default->"CIMS system configuration parameter.";
        };
    }

    public Map<String,Object> getEffectiveConfiguration(){
        Map<String,Object> r=new LinkedHashMap<>();
        r.put("minCoverageAdequacyPct",getMinimumCoverageAdequacyPct());
        r.put("maxInsurerConcentrationPct",getMaxInsurerConcentrationPct());
        r.put("policyExpiryGracePeriodDays",getPolicyExpiryGracePeriodDays());
        r.put("minimumPolicyValidityDays",getMinimumPolicyValidityDays());
        r.put("maximumPolicyValidityDays",getMaximumPolicyValidityDays());
        r.put("dualControlStrictMode",isDualControlStrictEnabled());
        r.put("approvedInsurerRequired",isApprovedInsurerRequired());
        r.put("mandatoryDocumentRulesEnabled",areMandatoryDocumentRulesEnabled());
        r.put("documentExpiryWarningDays",getDocumentExpiryWarningDays());
        r.put("policyExpiringStatusDays",getPolicyExpiringStatusDays());
        r.put("defaultCurrency",getDefaultCurrency());
        r.put("reminderSchedulerEnabled",isReminderSchedulerEnabled());
        r.put("reminderSchedulerIntervalMinutes",getReminderSchedulerIntervalMinutes());
        r.put("reminderContinuationIntervalWorkingDays",getReminderContinuationIntervalWorkingDays());
        r.put("maxReminderNotificationsPerRecipientPerDay",getMaxReminderNotificationsPerRecipientPerDay());
        r.put("customerNotificationFrequencyDays",getCustomerNotificationFrequencyDays());
        r.put("customerNotificationStartDays",getCustomerNotificationStartDays());
        r.put("escalationFirstDaysBeforeExpiry",getEscalationFirstDaysBeforeExpiry());
        r.put("escalationSecondDaysBeforeExpiry",getEscalationSecondDaysBeforeExpiry());
        r.put("escalationOverdueStartDays",getEscalationOverdueStartDays());
        r.put("escalationOverdueIntervalDays",getEscalationOverdueIntervalDays());
        r.put("exceptionScanEnabled",isExceptionScanEnabled());
        r.put("exceptionScanIntervalMinutes",getExceptionScanIntervalMinutes());
        r.put("cachedParameterCount",cache.size());
        return r;
    }

    public Map<String,String> getActiveEnvOverrides(){
        Map<String,String> overrides = new LinkedHashMap<>();
        recordEnvOverride(overrides, "notification_outlook_smtp_host", "CBAIMS_SMTP_HOST");
        recordEnvOverride(overrides, "notification_outlook_smtp_port", "CBAIMS_SMTP_PORT");
        recordEnvOverride(overrides, "notification_outlook_smtp_starttls", "CBAIMS_SMTP_STARTTLS");
        recordEnvOverride(overrides, "notification_outlook_smtp_username", "CBAIMS_SMTP_USERNAME", "CBAIMS_EMAIL_USERNAME");
        recordEnvOverride(overrides, "notification_outlook_smtp_password", "CBAIMS_SMTP_PASSWORD", "CBAIMS_EMAIL_PASSWORD");
        recordEnvOverride(overrides, "notification_sms_token_url", "CBAIMS_SMS_TOKEN_URL");
        recordEnvOverride(overrides, "notification_sms_api_url", "CBAIMS_SMS_API_URL");
        recordEnvOverride(overrides, "notification_sms_scope", "CBAIMS_SMS_SCOPE");
        recordEnvOverride(overrides, "notification_sms_client_id", "CBAIMS_SMS_CLIENT_ID");
        recordEnvOverride(overrides, "notification_sms_client_secret", "CBAIMS_SMS_CLIENT_SECRET");
        return overrides;
    }

    private void recordEnvOverride(Map<String,String> map, String paramKey, String... envNames) {
        for (String env : envNames) {
            String v = System.getenv(env);
            if (v != null && !v.isBlank()) {
                map.put(paramKey, env);
                return;
            }
        }
    }

    public Map<String,String> getConfigurationUsageMap(){
        Map<String,String> m=new LinkedHashMap<>();
        m.put("min_coverage_adequacy_pct","Collateral coverage calculation, underinsurance exceptions, dashboard and policy validation");
        m.put("max_insurer_concentration_pct","Portfolio insurer concentration exception scan and dashboard limit");
        m.put("minimum_policy_validity_days","Policy activation and pre-validation minimum validity check (capped at maximum_policy_validity_days)");
        m.put("maximum_policy_validity_days","Policy registration, renewal, amendment, and pre-validation maximum coverage period cap");
        m.put("policy_expiry_grace_period_days","Expired policy severity and exception description");
        m.put("policy_expiring_status_days","Days before expiry when policies transition to Expiring and appear in dashboard alerts");
        m.put("insurance_adequacy_formula_mode","Determines whether adequacy enforces asset test, exposure test, or both (TWO_TIER)");
        m.put("collateral_release_margin_pct","Minimum remaining security coverage (%) enforced during early collateral release");
        m.put("charge_deduction_basis","Senior charge basis used to compute 2nd-degree collateral capacity");
        m.put("document_expiry_warning_days","Ownership document expiry monitoring and dashboard alerts");
        m.put("reminder_scheduler_enabled","Turns the background policy reminder & escalation scheduler on or off");
        m.put("reminder_scheduler_interval_minutes","Minimum interval between scheduled reminder runs");
        m.put("max_reminder_notifications_per_recipient_per_day","Daily per-recipient reminder throttling cap");
        m.put("reminder_continuation_interval_working_days","Stored for reference; active reminder cadence is configured under Admin -> Reminder Schedules");
        m.put("customer_notification_start_days","Stored for reference; active reminder triggers are configured under Admin -> Reminder Schedules");
        m.put("customer_notification_frequency_days","Stored for reference; active reminder cadence is configured under Admin -> Reminder Schedules");
        m.put("escalation_first_days_before_expiry","First renewal escalation trigger before policy expiry");
        m.put("escalation_second_days_before_expiry","Second renewal escalation trigger before policy expiry");
        m.put("escalation_overdue_start_days","Days past expiry before consolidated overdue district escalation starts");
        m.put("escalation_overdue_interval_days","Repeat interval (days) for overdue district escalation reports");
        m.put("exception_scan_enabled","Turns automatic background exception scanning on or off");
        m.put("exception_scan_interval_minutes","Minutes between background exception scans and 1st-degree balance reviews");
        m.put("exception_sla_days_critical","SLA due date offset for Critical exceptions");
        m.put("exception_sla_days_high","SLA due date offset for High exceptions");
        m.put("exception_sla_days_medium","SLA due date offset for Medium exceptions");
        m.put("exception_sla_days_low","SLA due date offset for Low exceptions");
        m.put("dual_control_strict_mode","Maker-checker approval enforcement across workflows");
        m.put("approved_insurer_required","Blocks policy activation for insurers outside the approved list");
        m.put("mandatory_document_rules_enabled","Enforces configured mandatory ownership & policy documents");
        m.put("default_currency","Runtime default currency for CBS-derived and native monetary records");
        m.put("cbs_integration_mode","Switches the active Core Banking adapter immediately between REAL and SIMULATOR");
        m.put("cbs_sync_mode","Controls Manual vs Scheduled CBS synchronization");
        m.put("cbs_sync_interval_minutes","Frequency in minutes for Scheduled CBS synchronization");
        m.put("dms_integration_mode","Selects active document storage provider (Local_Object_Store or Alfresco_DMS)");
        m.put("session_timeout_minutes","Idle session timeout in minutes (auto-syncs session_timeout_seconds immediately)");
        m.put("session_timeout_seconds","Idle session timeout in seconds enforced on server & client (auto-syncs session_timeout_minutes)");
        m.put("session_retention_days","Retention window in days before expired sessions are purged");
        m.put("max_login_failed_attempts","Failed login threshold before local account lockout");
        m.put("account_lockout_duration_minutes","Duration a locked local account remains blocked");
        m.put("password_min_length","Local password minimum length enforced on creation and reset");
        m.put("password_require_alpha","Local password alphabetic requirement");
        m.put("password_require_digit","Local password digit requirement");
        m.put("password_require_uppercase","Local password uppercase requirement");
        m.put("password_require_special","Local password special character requirement");
        m.put("password_expiry_days","Local password rotation period in days");
        m.put("password_history_count","Number of previous local passwords prevented from reuse");
        m.put("password_reset_token_validity_minutes","Password reset token expiration window in minutes");
        m.put("trusted_proxies","Trusted reverse proxy IPs allowed to supply X-Forwarded-For client IP");
        m.put("notification_max_retries","Maximum retry attempts for failed Email/SMS notifications");
        m.put("notification_outlook_enabled","Enables or disables outbound Email dispatch via SMTP");
        m.put("notification_outlook_smtp_host","SMTP relay host (overridden if CBAIMS_SMTP_HOST env var is set)");
        m.put("notification_outlook_smtp_port","SMTP port (overridden if CBAIMS_SMTP_PORT env var is set; internal relay 10.40.30.112 uses 25)");
        m.put("notification_outlook_smtp_starttls","Enforce STARTTLS on external SMTP (auto-disabled for internal relay 10.40.30.112)");
        m.put("notification_outlook_smtp_username","SMTP username (overridden if CBAIMS_SMTP_USERNAME env var is set)");
        m.put("notification_outlook_smtp_password","SMTP password (overridden if CBAIMS_SMTP_PASSWORD env var is set)");
        m.put("notification_sms_enabled","Enables or disables outbound SMS dispatch");
        m.put("notification_sms_provider","SMS provider adapter (only DASHEN_DATAPOWER sends live HTTP; others simulate)");
        m.put("notification_sms_token_url","DataPower OAuth 2.0 token URL (overridden if CBAIMS_SMS_TOKEN_URL env var is set)");
        m.put("notification_sms_api_url","DataPower SMS send URL (overridden if CBAIMS_SMS_API_URL env var is set)");
        m.put("notification_sms_scope","OAuth 2.0 scope (overridden if CBAIMS_SMS_SCOPE env var is set)");
        m.put("notification_sms_client_id","OAuth 2.0 client ID (overridden if CBAIMS_SMS_CLIENT_ID env var is set)");
        m.put("notification_sms_client_secret","OAuth 2.0 client secret (overridden if CBAIMS_SMS_CLIENT_SECRET env var is set)");
        m.put("notification_sms_challenge_algo","OAuth 2.0 code_challenge_method sent to token endpoint");
        m.put("notification_sms_phone_format","Normalization format applied to Ethiopian phone numbers (+251, 251, or 09)");
        m.put("notification_sms_timeout_ms","HTTP connection/read timeout for SMS API calls");
        m.put("notification_sms_max_concat_parts","Max allowed multi-part SMS segments per message");
        return m;
    }

    public Map<String,Object> checkConfigurationHealth(){
        List<String> healthy=new ArrayList<>(), warnings=new ArrayList<>();
        for(String k:DEFAULTS.keySet()){
            if(cache.containsKey(k)) healthy.add(k+" = "+cache.get(k)); else warnings.add("Missing parameter: "+k);
            if(cache.containsKey(k)){try{validate(k,cache.get(k));}catch(Exception e){warnings.add(e.getMessage());}}
        }
        if(reminderScheduleRepository.count()==0) warnings.add("No reminder schedule is configured."); else healthy.add("Reminder schedules configured: "+reminderScheduleRepository.count());
        if(notificationTemplateRepository.count()==0) warnings.add("No notification templates are configured."); else healthy.add("Notification templates configured: "+notificationTemplateRepository.count());
        if(holidayCalendarRepository.count()==0) warnings.add("Holiday calendar is empty; only weekends will be excluded."); else healthy.add("Holiday calendar configured: "+holidayCalendarRepository.count());
        if(approvalHierarchyConfigRepository.count()==0) warnings.add("No approval hierarchy configuration exists."); else healthy.add("Approval hierarchies configured: "+approvalHierarchyConfigRepository.count());
        if(approvedInsurerRepository.count()==0 && isApprovedInsurerRequired()) warnings.add("Approved insurer list is empty while approved_insurer_required=true.");
        if(mandatoryDocumentRuleRepository.count()==0 && areMandatoryDocumentRulesEnabled()) warnings.add("Mandatory document enforcement is enabled but no document rules exist.");
        if(rolePermissionRepository.count()==0) warnings.add("Role permission matrix is empty.");

        // Finding 35: Admin health check validates taxonomy rules vs live collateral
        if(collateralTaxonomyRepository != null) {
            List<CollateralTaxonomy> allTax = collateralTaxonomyRepository.findAll();
            if (allTax.isEmpty()) {
                warnings.add("Collateral taxonomy is empty; live assets cannot determine insurance mandates.");
            } else {
                // Check for duplicate/conflicting active taxonomy definitions
                Map<String, Long> activeCounts = allTax.stream()
                        .filter(CollateralTaxonomy::isActive)
                        .collect(java.util.stream.Collectors.groupingBy(
                                t -> (t.getCategory() != null ? t.getCategory().trim().toLowerCase() : "") + "||" +
                                     (t.getSubCategory() != null ? t.getSubCategory().trim().toLowerCase() : ""),
                                java.util.stream.Collectors.counting()));
                activeCounts.forEach((key, count) -> {
                    if (count > 1) {
                        String[] parts = key.split("\\|\\|");
                        warnings.add("Conflicting active taxonomy rules detected for Category '" + (parts.length > 0 ? parts[0] : "") +
                                "' / SubCategory '" + (parts.length > 1 ? parts[1] : "") + "' (" + count + " active rules).");
                    }
                });

                // Check live collaterals for references to deactivated or missing taxonomy entries
                if (collateralRepository != null) {
                    List<Collateral> liveCols = collateralRepository.findAll().stream()
                            .filter(c -> "Active".equalsIgnoreCase(c.getStatus()) || "Pending Approval".equalsIgnoreCase(c.getStatus()))
                            .toList();
                    int liveInactiveRef = 0;
                    for (Collateral c : liveCols) {
                        String cat = c.getCategory() != null ? c.getCategory().trim().toLowerCase() : "";
                        String typ = c.getType() != null ? c.getType().trim().toLowerCase() : "";
                        boolean matchesActive = allTax.stream().anyMatch(t -> t.isActive() &&
                                (t.getCategory() != null && t.getCategory().trim().equalsIgnoreCase(cat)) &&
                                (typ.isBlank() || (t.getSubCategory() != null && (t.getSubCategory().trim().equalsIgnoreCase(typ) ||
                                 t.getSubCategory().toLowerCase().contains(typ) || typ.contains(t.getSubCategory().toLowerCase())))));

                        if (!matchesActive) {
                            boolean matchesInactive = allTax.stream().anyMatch(t -> !t.isActive() &&
                                    (t.getCategory() != null && t.getCategory().trim().equalsIgnoreCase(cat)));
                            if (matchesInactive) {
                                liveInactiveRef++;
                                warnings.add("Collateral " + c.getCode() + " references a DEACTIVATED taxonomy category/type ('" +
                                        c.getCategory() + "' / '" + c.getType() + "'). Live collateral requires an active taxonomy rule.");
                            } else {
                                warnings.add("Collateral " + c.getCode() + " references an UNCONFIGURED/MISSING taxonomy rule ('" +
                                        c.getCategory() + "' / '" + c.getType() + "').");
                            }
                        }
                    }
                    if (liveInactiveRef == 0 && activeCounts.values().stream().noneMatch(c -> c > 1)) {
                        healthy.add("All live collaterals map to active taxonomy rules without conflicts.");
                    }
                }
            }
        }

        Map<String,Object> h=new LinkedHashMap<>(); h.put("status",warnings.isEmpty()?"HEALTHY":"WARNING"); h.put("healthyCount",healthy.size()); h.put("warningCount",warnings.size()); h.put("healthyChecks",healthy); h.put("warnings",warnings); h.put("effectiveConfiguration",getEffectiveConfiguration()); h.put("usageMap",getConfigurationUsageMap()); return h;
    }
}
