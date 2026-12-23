package com.bank.cims.service;

import com.bank.cims.model.ApprovalHierarchyConfig;
import com.bank.cims.model.ApprovalWorkflowStage;
import com.bank.cims.repository.ApprovalHierarchyConfigRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

/**
 * Single source of truth for consolidated role normalization, organizational hierarchy levels,
 * configurable multi-stage Normal/Exception workflow selection, and stage authorization.
 */
@Service
public class RoleHierarchyService {

    @Autowired
    private ApprovalHierarchyConfigRepository approvalHierarchyConfigRepository;

    private static final List<String> NEVER_APPROVES = List.of(
            "SYSADMIN", "ADMIN", "RDONLY", "AUDITOR", "AUDIT",
            "TEST_AUDIT_VIEW", "TEST_SYSADMIN", "TEST_RISK_VIEW", "TEST_COMPLIANCE_VIEW",
            "CRO", "BRO", "RO", "MAKER", "LOAN_OFFICER"
    );

    /**
     * Normalizes consolidated legacy roles into canonical CBAIMS roles:
     *   CRO / BRO / RO -> RO (Branch Maker)
     *   SRM / BRM / RM -> RM (Branch Checker)
     *   BRANCH_MANAGER -> BRMGR
     *   DISTRICT_DIRECTOR -> DISTDIR
     *   SENIOR_MANAGEMENT -> SRMGMT (District Level)
     *   HO_SEGMENT_USER / HO_USER -> HODEPT
     *   EXECUTIVE / EXEC_MGMT -> EXEC
     */
    public static String canonicalRole(String rawRole) {
        if (rawRole == null) return "";
        String r = rawRole.trim().toUpperCase(Locale.ROOT);
        if (r.endsWith("_USER") && !r.equals("HODEPT_USER") && !r.equals("HO_USER")
                && !r.equals("SEGMENT_USER") && !r.equals("HO_SEGMENT_USER")) {
            r = r.substring(0, r.length() - 5);
        }
        return switch (r) {
            case "CRO", "BRO", "RO", "MAKER", "LOAN_OFFICER" -> "RO";
            case "SRM", "BRM", "RM", "CRM" -> "RM";
            case "BRANCH_MANAGER", "BRANCH_MGR", "BRMGR" -> "BRMGR";
            case "SENIOR_MANAGEMENT", "SR_MGMT", "SRMGMT" -> "SRMGMT";
            case "DISTRICT_DIRECTOR", "DIST_DIR", "DISTDIR" -> "DISTDIR";
            case "HO_SEGMENT", "HO_SEGMENT_USER", "HO_USER", "HODEPT_USER", "SEGMENT_USER", "HODEPT" -> "HODEPT";
            case "EXECUTIVE", "EXEC_MGMT", "MANAGEMENT", "EXEC" -> "EXEC";
            case "RONLY", "READ_ONLY", "READONLY", "RDONLY" -> "RDONLY";
            default -> r;
        };
    }

    public static List<String> parseRoles(String rawCsv) {
        if (rawCsv == null || rawCsv.isBlank()) return List.of();
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (String token : rawCsv.split(",")) {
            String c = canonicalRole(token);
            if (!c.isEmpty()) {
                out.add(c);
            }
        }
        return new java.util.ArrayList<>(out);
    }

    public static String canonicalizeRoleList(String rawCsv) {
        List<String> roles = parseRoles(rawCsv);
        return roles.isEmpty() ? "" : String.join(",", roles);
    }

    /**
     * Organizational level of a canonical role: BRANCH, DISTRICT, or HEAD_OFFICE.
     */
    public static String orgLevelForRole(String role) {
        List<String> roles = parseRoles(role);
        String c = roles.isEmpty() ? canonicalRole(role) : roles.get(0);
        return switch (c) {
            case "RO", "RM", "BRMGR", "COLLDOCOFF", "MGRCOLLDOC" -> "BRANCH";
            case "DISTDIR", "SRMGMT" -> "DISTRICT";
            default -> "HEAD_OFFICE";
        };
    }

    public static boolean isDistrictScopedRole(String role) {
        String c = canonicalRole(role);
        return "DISTDIR".equals(c) || "SRMGMT".equals(c);
    }

    public static boolean isBranchScopedRole(String role) {
        String c = canonicalRole(role);
        return "RO".equals(c) || "RM".equals(c) || "BRMGR".equals(c)
                || "COLLDOCOFF".equals(c) || "MGRCOLLDOC".equals(c);
    }

    public static boolean isHeadOfficeRole(String role) {
        String c = canonicalRole(role);
        return "EXEC".equals(c) || "HODEPT".equals(c) || "RISK".equals(c) || "COMPLIANCE".equals(c);
    }

    /**
     * Strict stage authorization: a user can act on a workflow stage only when they are
     * an approver-capable role and their canonical role matches the stage's configured candidate role.
     * Consolidated roles map cleanly (SRM/BRM -> RM; CRO/BRO -> RO is blocked from approving).
     */
    public boolean isAuthorizedToActOn(String actingRole, String candidateRole) {
        if (actingRole == null || candidateRole == null) return false;
        if (isNeverApprovesRole(actingRole)) return false;

        List<String> actingRoles = parseRoles(actingRole);
        List<String> candidateRoles = parseRoles(candidateRole);
        if (actingRoles.isEmpty() || candidateRoles.isEmpty()) return false;

        return actingRoles.stream().anyMatch(candidateRoles::contains);
    }

    public boolean isNeverApprovesRole(String role) {
        if (role == null || role.isBlank()) return true;
        String raw = role.trim().toUpperCase(Locale.ROOT);
        if (NEVER_APPROVES.contains(raw) || NEVER_APPROVES.contains(canonicalRole(raw))) return true;
        return raw.contains("AUDIT") || raw.contains("SYSADMIN") || raw.contains("RDONLY")
                || raw.startsWith("TEST_RISK_VIEW") || raw.startsWith("TEST_COMPLIANCE_VIEW")
                || raw.startsWith("TEST_AUDIT_VIEW") || raw.startsWith("TEST_SYSADMIN");
    }

    /**
     * Resolves the Stage 1 checker role for a normal transaction using the Admin-configured workflows.
     */
    public String resolveApproverRole(String transactionType, String actionType) {
        ApprovalHierarchyConfig cfg = findNormalWorkflowConfig(transactionType, actionType, null, null, null);
        if (cfg != null) {
            List<ApprovalWorkflowStage> stages = resolveOrderedStages(cfg);
            if (!stages.isEmpty()) {
                return canonicalRole(stages.get(0).getApproverRole());
            }
            if (hasText(cfg.getLevel1Role())) {
                return canonicalRole(cfg.getLevel1Role());
            }
        }
        return "RM";
    }

    public ApprovalHierarchyConfig findNormalWorkflowConfig(String transactionType, String actionType,
                                                            String segment, String branch, String district) {
        List<ApprovalHierarchyConfig> allConfigs = approvalHierarchyConfigRepository.findAll();
        if (allConfigs.isEmpty()) {
            return buildDefaultNormalFallback();
        }
        List<ApprovalHierarchyConfig> activeNormals = allConfigs.stream()
                .filter(ApprovalHierarchyConfig::isActive)
                .filter(c -> !isExceptionConfig(c))
                .toList();

        if (activeNormals.isEmpty()) {
            return null;
        }

        String tt = normalize(transactionType);
        String act = normalize(actionType);

        ApprovalHierarchyConfig best = null;
        int bestScore = -1;
        for (ApprovalHierarchyConfig cfg : activeNormals) {
            int typeScore = normalTypeScore(cfg, tt, act);
            if (typeScore < 0) continue;
            int ctxScore = contextScore(cfg, segment, branch, district);
            if (ctxScore < 0) continue;
            int score = typeScore * 100 + ctxScore;
            if (score > bestScore && !resolveOrderedStages(cfg).isEmpty()) {
                best = cfg;
                bestScore = score;
            }
        }
        return best;
    }

    public ApprovalHierarchyConfig findExceptionWorkflowConfig(String exceptionType, String segment, String branch, String district) {
        List<ApprovalHierarchyConfig> allConfigs = approvalHierarchyConfigRepository.findAll();
        if (allConfigs.isEmpty()) {
            return buildDefaultExceptionFallback(exceptionType);
        }
        List<ApprovalHierarchyConfig> activeExceptions = allConfigs.stream()
                .filter(ApprovalHierarchyConfig::isActive)
                .filter(this::isExceptionConfig)
                .toList();

        ApprovalHierarchyConfig best = null;
        int bestScore = -1;
        for (ApprovalHierarchyConfig cfg : activeExceptions) {
            int typeScore = exceptionTypeScore(cfg, exceptionType);
            if (typeScore < 0) continue;
            int ctxScore = contextScore(cfg, segment, branch, district);
            if (ctxScore < 0) continue;
            int score = typeScore * 100 + ctxScore;
            if (score > bestScore && !resolveOrderedStages(cfg).isEmpty()) {
                best = cfg;
                bestScore = score;
            }
        }
        if (best == null) {
            for (ApprovalHierarchyConfig cfg : activeExceptions) {
                if (!resolveOrderedStages(cfg).isEmpty() && contextScore(cfg, segment, branch, district) >= 0) {
                    best = cfg;
                    break;
                }
            }
        }
        return best;
    }

    public List<ApprovalWorkflowStage> resolveOrderedStages(ApprovalHierarchyConfig cfg) {
        if (cfg == null) return List.of();
        List<ApprovalWorkflowStage> stages = cfg.resolveOrderedActiveStages();
        for (ApprovalWorkflowStage s : stages) {
            if (s.getApproverRole() != null) {
                s.setApproverRole(canonicalizeRoleList(s.getApproverRole()));
            }
            if (s.getOrgLevel() == null || s.getOrgLevel().isBlank()) {
                s.setOrgLevel(orgLevelForRole(s.getApproverRole()));
            }
        }
        return stages;
    }

    public String resolveExceptionApproverRole(String exceptionType, String segment, String branch, String district) {
        return resolveConfiguredExceptionRole(exceptionType, segment, branch, district, 1);
    }

    public String resolveConfiguredExceptionRole(String exceptionType, String segment, String branch, String district, int level) {
        ApprovalHierarchyConfig cfg = findExceptionWorkflowConfig(exceptionType, segment, branch, district);
        if (cfg != null) {
            List<ApprovalWorkflowStage> stages = resolveOrderedStages(cfg);
            int idx = Math.max(0, level - 1);
            if (idx < stages.size()) {
                return stages.get(idx).getApproverRole();
            }
        }
        if (isCapacityOverflowExceptionType(exceptionType)) {
            return level <= 1 ? "RM,BRMGR" : null;
        }
        return level <= 1 ? "BRMGR" : "RISK";
    }

    public static boolean isCapacityOverflowExceptionType(String exceptionType) {
        if (exceptionType == null || exceptionType.isBlank()) return false;
        String n = exceptionType.toLowerCase(Locale.ROOT)
                .replace("_", " ").replace("-", " ").replace("%", " ")
                .replaceAll("\\s+", " ").trim();
        return n.contains("capacity overflow")
                || n.contains("allocation overflow")
                || n.contains("over allocation")
                || n.contains("over 100")
                || n.contains("excess allocation");
    }

    public String findConfiguredExceptionRole(String exceptionType, String segment, String branch, String district, int level) {
        ApprovalHierarchyConfig cfg = findExceptionWorkflowConfig(exceptionType, segment, branch, district);
        if (cfg == null) return null;
        List<ApprovalWorkflowStage> stages = resolveOrderedStages(cfg);
        int idx = Math.max(0, level - 1);
        return idx < stages.size() ? stages.get(idx).getApproverRole() : null;
    }

    private boolean isExceptionConfig(ApprovalHierarchyConfig cfg) {
        if ("EXCEPTION".equalsIgnoreCase(cfg.getWorkflowKind())) return true;
        if (hasText(cfg.getExceptionType())) return true;
        String tx = normalize(cfg.getTransactionType());
        return tx.contains("exception");
    }

    private int normalTypeScore(ApprovalHierarchyConfig cfg, String tt, String act) {
        String reqScope = normalize(cfg.getRequestTypeScope());
        String cfgTx = normalize(cfg.getTransactionType());
        String wfName = normalize(cfg.getWorkflowName());

        if (!tt.isEmpty() && (tt.equals(cfgTx) || tt.equals(reqScope))) return 100;
        if (!act.isEmpty() && (act.equals(cfgTx) || act.equals(reqScope))) return 95;
        if (!reqScope.isEmpty() && !"all".equals(reqScope)) {
            if ((!tt.isEmpty() && (tt.contains(reqScope) || reqScope.contains(tt)))
                    || (!act.isEmpty() && (act.contains(reqScope) || reqScope.contains(act)))) {
                return 80;
            }
            return -1;
        }
        if ("all".equals(reqScope) || "normal maker checker".equals(cfgTx) || "normal maker–checker approval".equals(wfName)) {
            return 50;
        }
        if (!cfgTx.isEmpty() && ((!tt.isEmpty() && (tt.startsWith(cfgTx) || tt.contains(cfgTx)))
                || (!act.isEmpty() && (act.startsWith(cfgTx) || act.contains(cfgTx))))) {
            return 70;
        }
        // Generic fallback for any active normal rule if single rule configured
        return 20;
    }

    private int exceptionTypeScore(ApprovalHierarchyConfig cfg, String exceptionType) {
        String exc = normalize(exceptionType);
        String cfgType = normalize(cfg.getExceptionType());
        if (!cfgType.isEmpty()) {
            if ("all".equals(cfgType)) return 30;
            if (cfgType.equals(exc)) return 100;
            if (isCapacityOverflowExceptionType(exceptionType) && isCapacityOverflowExceptionType(cfg.getExceptionType())) return 95;
            if (!exc.isEmpty() && (cfgType.contains(exc) || exc.contains(cfgType))) return 60;
            return -1;
        }
        String cfgTx = normalize(cfg.getTransactionType());
        if (cfgTx.isEmpty()) return -1;
        if (isCapacityOverflowExceptionType(exceptionType) && isCapacityOverflowExceptionType(cfgTx)) return 90;
        if (!exc.isEmpty() && (cfgTx.equals(exc) || cfgTx.contains(exc) || exc.contains(cfgTx))) return 50;
        if (cfgTx.contains("exception")) return 10;
        return -1;
    }

    private int contextScore(ApprovalHierarchyConfig cfg, String segment, String branch, String district) {
        int score = 0;
        if (hasText(cfg.getSegmentScope()) && !"ALL".equalsIgnoreCase(cfg.getSegmentScope().trim())) {
            if (!matchesContext(cfg.getSegmentScope(), segment)) return -1;
            score += 5;
        }
        if (hasText(cfg.getBranchCode())) {
            if (!matchesContext(cfg.getBranchCode(), branch)) return -1;
            score += 4;
        }
        if (hasText(cfg.getDistrictName())) {
            if (!matchesContext(cfg.getDistrictName(), district) && !matchesContext(cfg.getDistrictName(), branch)) return -1;
            score += 3;
        }
        if (hasText(cfg.getHoDepartment())) {
            if (!matchesContext(cfg.getHoDepartment(), segment)) return -1;
            score += 2;
        }
        return score;
    }

    private ApprovalHierarchyConfig buildDefaultNormalFallback() {
        ApprovalHierarchyConfig cfg = new ApprovalHierarchyConfig();
        cfg.setId("ah-normal-default");
        cfg.setWorkflowName("Normal Maker–Checker Approval");
        cfg.setWorkflowKind("NORMAL");
        cfg.setTransactionType("NORMAL_MAKER_CHECKER");
        cfg.setRequestTypeScope("ALL");
        cfg.setSegmentScope("ALL");
        cfg.setMakerRole("RO");
        cfg.setApprovalLevels(1);
        cfg.setLevel1Role("RM");
        cfg.setBulkApproveAllowed(true);
        cfg.setSlaHours(24);
        cfg.setActive(true);
        cfg.setStages(List.of(new ApprovalWorkflowStage(
                "st-normal-1", cfg.getId(), 1, "Relationship Manager Checker Review", "RM", "BRANCH", true
        )));
        return cfg;
    }

    private ApprovalHierarchyConfig buildDefaultExceptionFallback(String exceptionType) {
        if (isCapacityOverflowExceptionType(exceptionType)) {
            ApprovalHierarchyConfig cap = new ApprovalHierarchyConfig();
            cap.setId("ah-exc-capacity-overflow");
            cap.setWorkflowName("Exception Approval – Capacity Overflow (>100% Allocation)");
            cap.setWorkflowKind("EXCEPTION");
            cap.setTransactionType("EXCEPTION_CAPACITY_OVERFLOW");
            cap.setExceptionType("Capacity Overflow");
            cap.setMakerRole("RO");
            cap.setApprovalLevels(1);
            cap.setLevel1Role("RM,BRMGR");
            cap.setSlaHours(24);
            cap.setActive(true);
            cap.setStages(List.of(
                    new ApprovalWorkflowStage("st-exc-cap-1", cap.getId(), 1, "Over-100% Allocation Exception Approval (RM / Branch Manager)", "RM,BRMGR", "BRANCH", true)
            ));
            return cap;
        }
        ApprovalHierarchyConfig cfg = new ApprovalHierarchyConfig();
        cfg.setId("ah-exc-fallback");
        cfg.setWorkflowName("Exception Approval" + (hasText(exceptionType) ? " – " + exceptionType : ""));
        cfg.setWorkflowKind("EXCEPTION");
        cfg.setTransactionType("EXCEPTION_APPROVAL");
        cfg.setExceptionType(exceptionType);
        cfg.setMakerRole("RO");
        cfg.setApprovalLevels(2);
        cfg.setLevel1Role("BRMGR");
        cfg.setLevel2Role("RISK");
        cfg.setSlaHours(24);
        cfg.setActive(true);
        cfg.setStages(List.of(
                new ApprovalWorkflowStage("st-exc-fb-1", cfg.getId(), 1, "Branch Manager Exception Review", "BRMGR", "BRANCH", true),
                new ApprovalWorkflowStage("st-exc-fb-2", cfg.getId(), 2, "Risk Exception Approval", "RISK", "HEAD_OFFICE", true)
        ));
        return cfg;
    }

    private boolean matchesContext(String configured, String actual) {
        if (actual == null || actual.isBlank()) return false;
        String a = normalize(actual);
        String c = normalize(configured);
        return a.equals(c) || a.contains(c) || c.contains(a);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private String normalize(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replace("_", " ").replace("proc ", "").replaceAll("[–-]+", " ").replaceAll("\\s+", " ").trim();
    }
}
