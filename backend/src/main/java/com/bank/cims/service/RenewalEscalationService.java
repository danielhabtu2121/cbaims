package com.bank.cims.service;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

@Service
@Transactional
public class RenewalEscalationService {
    @Autowired private InsurancePolicyRepository policyRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private EscalationRuleRepository escalationRuleRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private CimsService cimsService;
    @Autowired private ConfigurationService configurationService;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private DistrictHierarchyRepository districtHierarchyRepository;

    public Map<String,Object> run() {
        int evaluated = 0, escalated = 0;
        int consolidatedReportsSent = 0;
        LocalDate today = LocalDate.now();
        List<InsurancePolicy> policies = policyRepository.findAll();

        // 1. Individual Policy Escalation Lifecycle
        for (InsurancePolicy p : policies) {
            if (!isOpenRenewal(p)) continue;
            try {
                LocalDate expiry = LocalDate.parse(p.getExpiryDate().substring(0, 10));
                long days = ChronoUnit.DAYS.between(today, expiry);
                evaluated++;
                String branchName = resolveBranchForPolicy(p);
                String districtName = resolveDistrictForPolicy(p);
                List<EscalationStage> stages = resolveQualifyingStages(p, days);
                for (EscalationStage stage : stages) {
                    if (alreadySentForStage(p.getId(), stage.code)) continue;
                    String primaryRecipient = null;
                    String bodyPrefix = "Stage [" + stage.label + "] | Branch: " + (branchName != null ? branchName : "N/A") + " | District: " + districtName + "\n";
                    String body = bodyPrefix + "Policy " + p.getPolicyNumber() + " (Insurer: " + (p.getInsurerName() != null ? p.getInsurerName() : "N/A")
                            + ", Collateral: " + (p.getCollateralId() != null ? p.getCollateralId() : "N/A")
                            + ") requires renewal escalation. Expiry: " + p.getExpiryDate() + ". "
                            + (days >= 0 ? days + " calendar days before expiry." : Math.abs(days) + " calendar days overdue.");

                    for (int ri = 0; ri < stage.roles.size(); ri++) {
                        String role = stage.roles.get(ri);
                        boolean isCopy = ri > 0;
                        List<User> recipients = resolveScopedRecipientsForRole(p, role);
                        for (User u : recipients) {
                            String recipient = u.getEmail() != null && !u.getEmail().isBlank() ? u.getEmail() : u.getPhone();
                            if (recipient == null || recipient.isBlank()) continue;
                            String channel = u.getEmail() != null && !u.getEmail().isBlank() ? "Email" : "SMS";
                            String uid = u.getId() != null ? u.getId() : u.getUsername();
                            String dk = "ESC::" + p.getId() + "::" + stage.code + "::" + today + "::" + uid + "::" + channel;
                            String subj = (isCopy ? "[CC] " : "") + "CIMS Renewal Escalation (" + stage.label + "): " + p.getPolicyNumber();
                            if (!isCopy && primaryRecipient == null) primaryRecipient = u.getUsername();
                            try {
                                Map<String, Object> escCtx = new LinkedHashMap<>();
                                escCtx.put("recipientUserId", uid);
                                escCtx.put("targetRole", role);
                                escCtx.put("targetBranch", branchName != null ? branchName : "");
                                escCtx.put("District Name", districtName);
                                escCtx.put("districtName", districtName);
                                escCtx.put("dedupeKey", dk);
                                escCtx.put("policyId", p.getId());
                                cimsService.sendNotificationAsync(channel, "RENEWAL_ESCALATION_" + stage.code, recipient, u.getFullName(), subj, body, "Insurance Policy", p.getId(), escCtx);
                                cimsService.logAudit("SYSTEM", "SYSADMIN", "RENEWAL_ESCALATION_SENT", "InsurancePolicy", p.getId(), "Stage", "", stage.code,
                                        "Escalated renewal (" + stage.label + ") to " + role + (isCopy ? " [CC]" : "") + " for " + u.getUsername());
                                escalated++;
                            } catch (Exception recEx) {
                                cimsService.logAudit("SYSTEM", "SYSADMIN", "RENEWAL_ESCALATION_ERROR", "InsurancePolicy", p.getId(), "Recipient", uid, recEx.getMessage(), "Isolated recipient escalation dispatch failure");
                            }
                        }
                    }
                }
            } catch (Exception e) {
                cimsService.logAudit("SYSTEM", "SYSADMIN", "RENEWAL_ESCALATION_ERROR", "InsurancePolicy", p.getId(), "Error", "", e.getMessage(), "Escalation evaluation failed");
            }
        }

        // 2. 15-Day Consolidated Overdue District / Area Escalation Report (Audit Finding 27)
        int overdueThreshold = configurationService.getEscalationOverdueStartDays(); // default 10 days
        int overdueInterval = configurationService.getEscalationOverdueIntervalDays(); // default 15 days

        Map<String, List<InsurancePolicy>> districtPoliciesMap = new HashMap<>();
        for (InsurancePolicy p : policies) {
            if (isTerminalStatus(p.getStatus()) || p.getExpiryDate() == null) continue;
            try {
                LocalDate expiry = LocalDate.parse(p.getExpiryDate().substring(0, 10));
                long daysOverdue = ChronoUnit.DAYS.between(expiry, today);
                if (daysOverdue >= overdueThreshold && (daysOverdue - overdueThreshold) % overdueInterval == 0) {
                    String districtName = resolveDistrictForPolicy(p);
                    districtPoliciesMap.computeIfAbsent(districtName, k -> new ArrayList<>()).add(p);
                }
            } catch (Exception ignored) {}
        }

        List<User> districtDirectors = userRepository.findByRoleIgnoreCaseAndActiveTrue("DISTDIR");
        for (Map.Entry<String, List<InsurancePolicy>> entry : districtPoliciesMap.entrySet()) {
            String districtName = entry.getKey();
            List<InsurancePolicy> overdueList = entry.getValue();
            if (overdueList.isEmpty() || alreadySentDistrictReportToday(districtName)) continue;

            double totalExposure = overdueList.stream().mapToDouble(InsurancePolicy::getInsuredAmount).sum();
            StringBuilder reportBuilder = new StringBuilder();
            reportBuilder.append("CONSOLIDATED OVERDUE INSURANCE PORTFOLIO REPORT\n");
            reportBuilder.append("District: ").append(districtName).append("\n");
            reportBuilder.append("Run Date: ").append(today).append("\n");
            reportBuilder.append("Total Qualifying Overdue Policies: ").append(overdueList.size()).append("\n");
            reportBuilder.append("Total Insured Overdue Exposure: ETB ").append(String.format(Locale.ROOT, "%,.2f", totalExposure)).append("\n\n");
            reportBuilder.append("Overdue Policy Details:\n");

            for (InsurancePolicy op : overdueList) {
                LocalDate opExpiry = LocalDate.parse(op.getExpiryDate().substring(0, 10));
                long opDaysOverdue = ChronoUnit.DAYS.between(opExpiry, today);
                reportBuilder.append("- Policy: ").append(op.getPolicyNumber())
                        .append(" | Insurer: ").append(op.getInsurerName() != null ? op.getInsurerName() : "N/A")
                        .append(" | Insured: ETB ").append(String.format(Locale.ROOT, "%,.2f", op.getInsuredAmount()))
                        .append(" | Collateral ID: ").append(op.getCollateralId() != null ? op.getCollateralId() : "N/A")
                        .append(" | Expiry: ").append(op.getExpiryDate())
                        .append(" (").append(opDaysOverdue).append(" days overdue)\n");
            }
            reportBuilder.append("\nRequired Action: Mandate borrower notification, loan review, and secure renewal submission.");

            String reportSubject = "CIMS 15-Day Consolidated Overdue Report: " + districtName + " (" + overdueList.size() + " policies)";
            String reportText = reportBuilder.toString();

            Map<String, Object> templateContext = new HashMap<>();
            templateContext.put("districtName", districtName);
            templateContext.put("District Name", districtName);
            templateContext.put("district name", districtName);
            templateContext.put("district", districtName);
            templateContext.put("overdueCount", overdueList.size());
            templateContext.put("Overdue Count", overdueList.size());
            templateContext.put("overdue count", overdueList.size());
            templateContext.put("totalExposure", String.format(Locale.ROOT, "%,.2f", totalExposure));
            templateContext.put("Total Exposure", String.format(Locale.ROOT, "%,.2f", totalExposure));
            templateContext.put("total exposure", String.format(Locale.ROOT, "%,.2f", totalExposure));
            templateContext.put("reportDate", today.toString());
            templateContext.put("Report Date", today.toString());
            templateContext.put("report date", today.toString());
            templateContext.put("remarks", reportText);
            templateContext.put("Remarks", reportText);

            try {
                List<User> scopedDirectors = districtDirectors.stream()
                        .filter(dd -> districtName.equalsIgnoreCase(dd.getDistrict())
                                || districtName.equalsIgnoreCase(resolveDistrictForBranch(dd.getBranch())))
                        .toList();
                for (User dd : scopedDirectors) {
                    String recipient = dd.getEmail() != null && !dd.getEmail().isBlank() ? dd.getEmail() : dd.getPhone();
                    if (recipient == null || recipient.isBlank()) continue;
                    String channel = dd.getEmail() != null && !dd.getEmail().isBlank() ? "Email" : "SMS";
                    String dk = "ESC_DIST_15D::" + districtName + "::" + today + "::" + dd.getId() + "::" + channel;
                    Map<String, Object> perDirectorContext = new HashMap<>(templateContext);
                    perDirectorContext.put("recipientUserId", dd.getId());
                    perDirectorContext.put("targetRole", "DISTDIR");
                    perDirectorContext.put("dedupeKey", dk);
                    cimsService.sendNotificationAsync(channel, "POST_EXPIRY_ESCALATION_15_CONSOLIDATED", recipient, dd.getFullName(), reportSubject, reportText, "DistrictHierarchy", districtName, perDirectorContext);
                }

                cimsService.logAudit("SYSTEM", "SYSADMIN", "DISTRICT_CONSOLIDATED_OVERDUE_REPORT", "DistrictHierarchy",
                        districtName, "OverdueCount", "0", String.valueOf(overdueList.size()),
                        "Dispatched 15-day consolidated overdue report for " + districtName + " with " + overdueList.size() + " policies totaling ETB " + totalExposure);
                consolidatedReportsSent++;
            } catch (Exception e) {
                cimsService.logAudit("SYSTEM", "SYSADMIN", "RENEWAL_ESCALATION_ERROR", "DistrictHierarchy",
                        districtName, "Error", "", e.getMessage(), "Consolidated district overdue report dispatch failed");
            }
        }

        return Map.of(
                "success", true,
                "evaluatedCount", evaluated,
                "escalatedCount", escalated,
                "consolidatedReportsSent", consolidatedReportsSent
        );
    }

    private List<User> resolveScopedRecipientsForRole(InsurancePolicy p, String role) {
        if (role == null || role.isBlank()) return Collections.emptyList();
        List<User> candidates = userRepository.findByRoleIgnoreCaseAndActiveTrue(role);
        if (candidates.isEmpty()) return Collections.emptyList();

        String branch = resolveBranchForPolicy(p);
        String district = resolveDistrictForPolicy(p);
        String upper = role.trim().toUpperCase(Locale.ROOT);

        if ("DISTDIR".equals(upper) || "SRMGMT".equals(upper) || "DISTRICT".equals(upper)) {
            if (district == null || district.isBlank()) return Collections.emptyList();
            return candidates.stream()
                    .filter(u -> district.equalsIgnoreCase(u.getDistrict()) || district.equalsIgnoreCase(resolveDistrictForBranch(u.getBranch())))
                    .toList();
        }

        if (List.of("BRMGR", "RM", "RO", "BRO", "CRO", "SRM", "BRM", "MAKER", "COLLDOCOFF", "MGRCOLLDOC").contains(upper)) {
            if (branch != null && !branch.isBlank()) {
                List<User> branchUsers = candidates.stream()
                        .filter(u -> branch.equalsIgnoreCase(u.getBranch()))
                        .toList();
                if (!branchUsers.isEmpty()) return branchUsers;
            }
            if ("MGRCOLLDOC".equals(upper) && district != null) {
                return candidates.stream()
                        .filter(u -> district.equalsIgnoreCase(u.getDistrict()) || district.equalsIgnoreCase(resolveDistrictForBranch(u.getBranch())))
                        .toList();
            }
            return Collections.emptyList();
        }

        return candidates;
    }

    private String resolveBranchForPolicy(InsurancePolicy p) {
        if (p.getCollateralId() != null) {
            Optional<Collateral> colOpt = collateralRepository.findById(p.getCollateralId());
            if (colOpt.isPresent() && colOpt.get().getBranch() != null && !colOpt.get().getBranch().isBlank()) {
                return colOpt.get().getBranch().trim();
            }
        }
        return null;
    }

    private String resolveDistrictForBranch(String branch) {
        if (branch == null || branch.isBlank()) return null;
        for (DistrictHierarchy dh : districtHierarchyRepository.findAll()) {
            if (dh.getBranchName() != null && dh.getBranchName().trim().equalsIgnoreCase(branch.trim())) {
                return dh.getDistrictName();
            }
        }
        return null;
    }

    private String resolveDistrictForPolicy(InsurancePolicy p) {
        if (p.getCollateralId() != null) {
            Optional<Collateral> colOpt = collateralRepository.findById(p.getCollateralId());
            if (colOpt.isPresent() && colOpt.get().getBranch() != null) {
                String branch = colOpt.get().getBranch().trim();
                String d = resolveDistrictForBranch(branch);
                if (d != null) return d;
            }
        }
        return "Central District";
    }

    private boolean isOpenRenewal(InsurancePolicy p) {
        if (p == null || p.getExpiryDate() == null || isTerminalStatus(p.getStatus())) return false;
        String rcs = p.getRenewalCaseStatus() != null ? p.getRenewalCaseStatus().trim().toUpperCase(Locale.ROOT) : "";
        if (Set.of("RENEWED", "REPLACED", "CANCELLED", "RESOLVED").contains(rcs)) return false;
        String s = p.getStatus() != null ? p.getStatus().trim().toLowerCase(Locale.ROOT) : "";
        return s.equals("active") || s.equals("expiring") || s.equals("expiring soon")
                || s.equals("expired") || s.equals("lapsed") || s.equals("overdue")
                || s.equals("pending renewal") || s.equals("underinsured") || s.equals("approved");
    }

    private boolean isTerminalStatus(String status) {
        if (status == null || status.isBlank()) return false;
        String s = status.trim();
        return "Cancelled".equalsIgnoreCase(s) || "Closed".equalsIgnoreCase(s)
                || "Renewed".equalsIgnoreCase(s) || "Replaced".equalsIgnoreCase(s) || "Draft".equalsIgnoreCase(s);
    }

    private List<EscalationStage> resolveQualifyingStages(InsurancePolicy p, long days) {
        List<EscalationStage> stages = new ArrayList<>();
        List<EscalationRule> activeRules = escalationRuleRepository.findAll().stream()
                .filter(EscalationRule::isActive)
                .sorted((a, b) -> Integer.compare(b.getDaysBeforeExpiry(), a.getDaysBeforeExpiry()))
                .toList();

        if (!activeRules.isEmpty()) {
            for (EscalationRule r : activeRules) {
                if (days <= r.getDaysBeforeExpiry() && days >= 0 && r.getEscalationRole() != null && !r.getEscalationRole().isBlank()) {
                    stages.add(new EscalationStage("RULE_" + r.getDaysBeforeExpiry(), r.getEscalationRole(), List.of(r.getEscalationRole())));
                }
            }
        } else {
            // BRD escalation stages:
            // Stage 1: 10 calendar days before expiry -> RM + copy RO
            // Stage 2: 5 days later (5 cal days before) -> Branch Manager / Collateral Credit Manager
            int first = configurationService.getEscalationFirstDaysBeforeExpiry();
            int second = configurationService.getEscalationSecondDaysBeforeExpiry();
            if (days <= first && days >= 0) {
                stages.add(new EscalationStage("FIRST_10D", "10d Pre-Expiry (RM + CC RO)", List.of("RM", "RO")));
            }
            if (days <= second && days >= 0) {
                stages.add(new EscalationStage("SECOND_5D", "5d Pre-Expiry (BM / CCM)", List.of("BRMGR", "MGRCOLLDOC")));
            }
        }

        // Stage 3: > 10 calendar days overdue -> District Business / Area Manager + copy Branch Manager
        int overdueStart = configurationService.getEscalationOverdueStartDays();
        int overdueInterval = configurationService.getEscalationOverdueIntervalDays();
        if (days < -overdueStart && overdueInterval > 0) {
            long overdueDays = Math.abs(days);
            long cycleNumber = (overdueDays - overdueStart) / overdueInterval;
            stages.add(new EscalationStage("OVERDUE_CYCLE_" + cycleNumber, "Overdue >" + overdueStart + "d (District/Area Mgr + CC BM)", List.of("DISTDIR", "SRMGMT", "BRMGR")));
        }

        return stages;
    }

    private boolean alreadySentForStage(String policyId, String stage) {
        String today = LocalDate.now().toString();
        List<AuditLog> logs = auditLogRepository.findByActionTypeAndEntityId("RENEWAL_ESCALATION_SENT", policyId);
        return logs.stream().anyMatch(a -> {
            if (a.getNewValue() == null || !a.getNewValue().contains(stage)) return false;
            if (stage.startsWith("OVERDUE")) {
                return a.getTimestamp() != null && a.getTimestamp().startsWith(today);
            }
            // Enforce max 1 per day even on any retry and prevent repeating one-time pre-expiry stage
            return true;
        });
    }

    private boolean alreadySentToday(String policyId, String stage) {
        String today = LocalDate.now().toString();
        return auditLogRepository.findByActionTypeAndEntityId("RENEWAL_ESCALATION_SENT", policyId).stream()
                .anyMatch(a -> a.getTimestamp() != null && a.getTimestamp().startsWith(today) && a.getNewValue() != null && a.getNewValue().contains(stage));
    }

    private boolean alreadySentDistrictReportToday(String districtName) {
        String today = LocalDate.now().toString();
        return auditLogRepository.findByActionTypeAndEntityId("DISTRICT_CONSOLIDATED_OVERDUE_REPORT", districtName).stream()
                .anyMatch(a -> a.getTimestamp() != null && a.getTimestamp().startsWith(today));
    }

    private record EscalationStage(String code, String label, List<String> roles) {}
}
