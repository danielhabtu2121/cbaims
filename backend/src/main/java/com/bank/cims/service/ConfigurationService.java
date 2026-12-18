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

    private final Map<String, String> cache = new ConcurrentHashMap<>();

    private static final Map<String,String> DEFAULTS = Map.ofEntries(
        Map.entry("session_timeout_minutes","15"),
        Map.entry("session_timeout_seconds","900"),
        Map.entry("password_min_length","12"),
        Map.entry("password_require_special","true"),
        Map.entry("password_require_uppercase","true"),
        Map.entry("password_require_alpha","true"),
        Map.entry("password_require_digit","true"),
        Map.entry("max_login_failed_attempts","5"),
        Map.entry("cbs_sync_mode","Manual"),
        Map.entry("cbs_sync_interval_minutes","60"),
        Map.entry("dms_integration_mode","Local_Object_Store"),
        Map.entry("default_currency","ETB"),
        Map.entry("min_coverage_adequacy_pct","100"),
        Map.entry("max_insurer_concentration_pct","30"),
        Map.entry("policy_expiry_grace_period_days","15"),
        Map.entry("minimum_policy_validity_days","365"),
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
        Map.entry("charge_deduction_basis","CBS_BALANCE"),
        Map.entry("insurance_adequacy_formula_mode","TWO_TIER"),
        Map.entry("collateral_release_margin_pct","100.0"),
        Map.entry("password_expiry_days","90"),
        Map.entry("password_history_count","5"),
        Map.entry("trusted_proxies","127.0.0.1,::1,localhost")
    );

    @PostConstruct
    public void init() { ensureDefaults(); refreshCache(); }

    @Transactional
    public synchronized void ensureDefaults() {
        for (var e : DEFAULTS.entrySet()) {
            if (systemParameterRepository.findById(e.getKey()).isEmpty()) {
                systemParameterRepository.save(new SystemParameter(e.getKey(), e.getValue(), defaultDescription(e.getKey())));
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
                new CollateralTaxonomy("tax-1", "Immovable Properties", "Commercial/Residential/Mixed-use Buildings", "P", "1001", "BUILDING", true, "Fire & Lightning", "MANDATORY", null),
                new CollateralTaxonomy("tax-1b", "Immovable Properties", "Buildings - Commercial", "P", "1001", "BUILDING", true, "Fire & Lightning", "MANDATORY", null),
                new CollateralTaxonomy("tax-1c", "Immovable Properties", "Building", "P", "1001", "BUILDING", true, "Fire & Lightning", "MANDATORY", null),
                new CollateralTaxonomy("tax-1d", "Immovable Properties", "Commercial Building", "P", "1001", "BUILDING", true, "Fire & Lightning", "MANDATORY", null),
                new CollateralTaxonomy("tax-2", "Movable Properties", "Vehicles & Construction Machinery", "V", "1002", "VEHICLE", true, "Comprehensive Motor / All-Risk", "MANDATORY", null),
                new CollateralTaxonomy("tax-2b", "Movable Properties", "Vehicles/Automobiles", "V", "1002", "VEHICLE", true, "Comprehensive Motor / All-Risk", "MANDATORY", null),
                new CollateralTaxonomy("tax-3", "Business Mortgages", "Industrial/Office Machinery & Furniture", "P", "1007", "BUSINESS_MORTGAGE", true, "Fire, Lightning & Burglary", "MANDATORY", null),
                new CollateralTaxonomy("tax-4", "Financial Assets", "Marketable Shares, Bills, Cash", null, null, "CASH_EQUIVALENT", false, "None", "OPTIONAL", null),
                new CollateralTaxonomy("tax-5", "Agricultural/Other", "Livestock, Farm Products, Warehouse Receipts", null, null, "FARM_PRODUCT", true, "Fire, Theft & Combustion", "MANDATORY", null),
                new CollateralTaxonomy("tax-6", "Guarantees", "Personal / Corporate Guarantee", "G", "1006", "GUARANTEE", false, "None", "OPTIONAL", null),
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
                new CollateralTaxonomy("tax-mat-y-mpe", "Plant and Machinery", "Machinery, Plant & Equipment (MPE)", "Y", null, "MACHINERY", true, "All-risk comprehensive insurance covering the plant/machinery and equipment including theft and burglary coverage", "MANDATORY", null),
                new CollateralTaxonomy("tax-mat-l-metal", "Precious Metal", "Bullion, Precious Metals & Valuable Assets", "L", null, "PRECIOUS_METAL", true, "All-risk insurance against theft, loss and damage including burglary coverage, while in Bank custody or in transit. Valuation by approved valuator required.", "BEST_PRACTICE", "Recommended Collateral Type | Not stated in the Procedure (Best practice Yes)"),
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
    public int getMinimumPolicyValidityDays(){return Math.max(1,getInt("minimum_policy_validity_days",365));}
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

    public List<SystemParameter> getAllParameters() {
        List<SystemParameter> list = systemParameterRepository.findAll();
        List<SystemParameter> safeList = new ArrayList<>(list.size());
        for (SystemParameter p : list) {
            SystemParameter display = new SystemParameter(p.getParamKey(), p.getParamValue(), p.getDescription(), p.getParamType());
            if (isSensitiveKey(p.getParamKey(), p.getParamType())) {
                display.setParamValue(p.getParamValue() != null && !p.getParamValue().isBlank() ? "••••••••" : "");
            }
            safeList.add(display);
        }
        safeList.sort(Comparator.comparing(SystemParameter::getParamKey, String.CASE_INSENSITIVE_ORDER));
        return safeList;
    }

    @Transactional
    public synchronized SystemParameter saveParameter(SystemParameter incoming,String userId){
        if(incoming==null||incoming.getParamKey()==null||incoming.getParamKey().isBlank()) throw new IllegalArgumentException("Parameter key is mandatory.");
        if(incoming.getParamValue()==null||incoming.getParamValue().isBlank()) throw new IllegalArgumentException("Parameter value is mandatory.");
        if (userId != null && !userId.isBlank() && !"SYSADMIN".equalsIgnoreCase(userId)) {
            cimsService.assertUserPermission(userId, "Administration", "EDIT");
        }
        String key=normalize(incoming.getParamKey()), value=incoming.getParamValue().trim();
        Optional<SystemParameter> oldOpt=systemParameterRepository.findById(key);
        String old=oldOpt.map(SystemParameter::getParamValue).orElse(null);

        boolean isMasked = "••••••••".equals(value) || "********".equals(value);
        if (isMasked && oldOpt.isPresent() && isSensitiveKey(key, incoming.getParamType())) {
            value = oldOpt.get().getParamValue();
        } else {
            validate(key,value);
        }

        SystemParameter target=oldOpt.orElseGet(SystemParameter::new);
        target.setParamKey(key); target.setParamValue(value);
        if (incoming.getParamType() != null && !incoming.getParamType().isBlank()) {
            target.setParamType(incoming.getParamType());
        }
        target.setDescription(incoming.getDescription()!=null&&!incoming.getDescription().isBlank()?incoming.getDescription().trim():defaultDescription(key));
        SystemParameter saved=systemParameterRepository.save(target);
        cache.put(key,value);
        if ("cbs_integration_mode".equals(key) && cbsGateway != null) {
            cbsGateway.setMode(value.toUpperCase());
        }
        boolean sensitive = isSensitiveKey(key, incoming.getParamType());
        cimsService.logAudit(userId==null?"SYSADMIN":userId,"SYSADMIN","UPDATE_SYSTEM_PARAMETER","SystemParameter",key,"ParamValue",
                old==null?"<not configured>":(sensitive ? "••••••••" : old),
                sensitive ? "••••••••" : value,
                "Runtime configuration changed; cache refreshed immediately.");
        return saved;
    }

    public void validate(String key,String value){
        switch(key){
            case "min_coverage_adequacy_pct","max_insurer_concentration_pct" -> { double v=parseDouble(key,value); if(v<=0||v>100)throw new IllegalArgumentException(key+" must be greater than 0 and no more than 100."); }
            case "collateral_release_margin_pct" -> { double v=parseDouble(key,value); if(v<=0||v>200)throw new IllegalArgumentException(key+" must be greater than 0 and no more than 200."); }
            case "policy_expiry_grace_period_days","minimum_policy_validity_days","session_timeout_minutes","session_timeout_seconds","password_min_length","max_login_failed_attempts","password_expiry_days","password_history_count","cbs_sync_interval_minutes","reminder_scheduler_interval_minutes","reminder_continuation_interval_working_days","max_reminder_notifications_per_recipient_per_day","customer_notification_frequency_days","customer_notification_start_days","escalation_first_days_before_expiry","escalation_second_days_before_expiry","escalation_overdue_start_days","escalation_overdue_interval_days","document_expiry_warning_days","policy_expiring_status_days","exception_scan_interval_minutes" -> { if(parseInt(key,value)<=0)throw new IllegalArgumentException(key+" must be greater than zero."); }
            case "password_require_special","dual_control_strict_mode","approved_insurer_required","mandatory_document_rules_enabled","reminder_scheduler_enabled","exception_scan_enabled" -> { if(!value.matches("(?i)(true|false|1|0|yes|no|y|n)"))throw new IllegalArgumentException(key+" must be boolean."); }
            case "cbs_sync_mode" -> { if(!value.equalsIgnoreCase("Manual")&&!value.equalsIgnoreCase("Scheduled"))throw new IllegalArgumentException("CBS sync mode must be Manual or Scheduled."); }
            case "cbs_integration_mode" -> { if(!value.equalsIgnoreCase("REAL")&&!value.equalsIgnoreCase("SIMULATOR"))throw new IllegalArgumentException("CBS integration mode must be REAL or SIMULATOR."); }
            case "default_currency" -> { if(!value.matches("[A-Za-z]{3}"))throw new IllegalArgumentException("Default currency must be a three-letter code."); }
            default -> { if(value.length()>4000)throw new IllegalArgumentException("Parameter value is too long."); }
        }
    }
    private int parseInt(String k,String v){try{return Integer.parseInt(v);}catch(Exception e){throw new IllegalArgumentException(k+" must be a whole number.");}}
    private double parseDouble(String k,String v){try{return Double.parseDouble(v);}catch(Exception e){throw new IllegalArgumentException(k+" must be numeric.");}}

    private String defaultDescription(String k){
        return switch(k){
            case "min_coverage_adequacy_pct"->"Minimum insurance coverage adequacy threshold.";
            case "session_timeout_seconds"->"Session idle inactivity timeout in seconds (default 900s / 15 minutes).";
            case "max_insurer_concentration_pct"->"Maximum permitted insurer concentration.";
            case "policy_expiry_grace_period_days"->"Grace period after policy expiry.";
            case "minimum_policy_validity_days"->"Minimum policy validity for normal/general lending.";
            case "dual_control_strict_mode"->"Enforce maker/checker segregation of duties.";
            case "approved_insurer_required"->"Block policy activation for insurers outside the approved list.";
            case "mandatory_document_rules_enabled"->"Enforce configured mandatory ownership documents.";
            case "document_expiry_warning_days"->"Warn on ownership documents approaching expiry.";
            case "policy_expiring_status_days"->"Days before expiry when policy status becomes Expiring.";
            case "reminder_scheduler_enabled"->"Enable automatic policy expiry reminder processing.";
            case "reminder_scheduler_interval_minutes"->"Minimum interval between automatic reminder runs.";
            case "reminder_continuation_interval_working_days"->"Working-day cadence after the third reminder.";
            case "max_reminder_notifications_per_recipient_per_day"->"Maximum reminder notifications to one recipient per day.";
            case "customer_notification_frequency_days"->"Customer reminder frequency after the initial reminder window.";
            case "customer_notification_start_days"->"Customer reminders begin this many days before expiry.";
            case "escalation_first_days_before_expiry"->"First renewal escalation threshold.";
            case "escalation_second_days_before_expiry"->"Second renewal escalation threshold.";
            case "escalation_overdue_start_days"->"Days overdue before district/area escalation begins.";
            case "escalation_overdue_interval_days"->"Repeat overdue escalation interval.";
            default->"CIMS system configuration parameter.";
        };
    }

    public Map<String,Object> getEffectiveConfiguration(){
        Map<String,Object> r=new LinkedHashMap<>();
        r.put("minCoverageAdequacyPct",getMinimumCoverageAdequacyPct());
        r.put("maxInsurerConcentrationPct",getMaxInsurerConcentrationPct());
        r.put("policyExpiryGracePeriodDays",getPolicyExpiryGracePeriodDays());
        r.put("minimumPolicyValidityDays",getMinimumPolicyValidityDays());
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

    public Map<String,String> getConfigurationUsageMap(){
        Map<String,String> m=new LinkedHashMap<>();
        m.put("min_coverage_adequacy_pct","Collateral coverage calculation, underinsurance exceptions, dashboard and policy validation");
        m.put("max_insurer_concentration_pct","Portfolio insurer concentration exception scan");
        m.put("minimum_policy_validity_days","Policy activation validation for normal/general lending");
        m.put("policy_expiry_grace_period_days","Expired policy severity and exception description");
        m.put("document_expiry_warning_days","Ownership document expiry monitoring");
        m.put("reminder_continuation_interval_working_days","Expiry reminder cadence after 20 working days");
        m.put("max_reminder_notifications_per_recipient_per_day","Reminder throttling");
        m.put("customer_notification_frequency_days","Customer expiry notification cadence");
        m.put("escalation_first_days_before_expiry","First renewal escalation");
        m.put("escalation_second_days_before_expiry","Second renewal escalation");
        m.put("escalation_overdue_start_days","Overdue escalation start");
        m.put("escalation_overdue_interval_days","Repeated overdue escalation");
        m.put("dual_control_strict_mode","Maker-checker approval enforcement");
        m.put("approved_insurer_required","Approved insurer validation");
        m.put("mandatory_document_rules_enabled","Collateral/policy activation document validation");
        m.put("default_currency","Runtime default currency for CBS-derived and native monetary records");
        m.put("cbs_sync_mode","CBS simulator synchronization scheduler");
        m.put("cbs_sync_interval_minutes","CBS simulator synchronization frequency");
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
