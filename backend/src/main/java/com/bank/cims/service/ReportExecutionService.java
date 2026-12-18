package com.bank.cims.service;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.dms.DmsStorageProvider;
import com.bank.cims.service.dms.DmsStoreResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

@Service
@Transactional
public class ReportExecutionService {

    private static final Logger log = LoggerFactory.getLogger(ReportExecutionService.class);

    @Autowired private CollateralRepository collateralRepository;
    @Autowired private InsurancePolicyRepository insurancePolicyRepository;
    @Autowired private LoanAccountRepository loanAccountRepository;
    @Autowired private LoanCollateralLinkRepository loanCollateralLinkRepository;
    @Autowired private CimsExceptionRepository exceptionRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private OwnershipDocumentRepository ownershipDocumentRepository;
    @Autowired private ApprovedInsurerRepository approvedInsurerRepository;
    @Autowired private CollateralReleaseRequestRepository releaseRequestRepository;
    @Autowired private ScheduledReportRepository scheduledReportRepository;
    @Autowired(required = false) private CustomerRepository customerRepository;
    @Autowired(required = false) private PolicyHistoryRepository policyHistoryRepository;
    @Autowired(required = false) private WorkflowTaskRepository workflowTaskRepository;
    @Autowired(required = false) private UserRepository userRepository;
    @Autowired(required = false) private BranchRepository branchRepository;
    @Autowired private CimsService cimsService;
    @Autowired private NotificationService notificationService;
    @Autowired(required = false) private EffectiveInsuranceService effectiveInsuranceService;
    @Autowired(required = false) private PolicyCollateralAllocationService policyCollateralAllocationService;
    @Autowired(required = false) private AuthorizationScopeService authorizationScopeService;

    @Autowired
    @Qualifier("localObjectStoreProvider")
    private DmsStorageProvider dmsStorageProvider;

    public static class ReportExecutionResult {
        private boolean success;
        private String reportType;
        private String format;
        private int rowCount;
        private String artifactRef;
        private String artifactPath;
        private String fileName;
        private String executionStatus;
        private String deliveryStatus;
        private String errorMessage;
        private List<Map<String, Object>> data;

        public boolean isSuccess() { return success; }
        public void setSuccess(boolean success) { this.success = success; }
        public String getReportType() { return reportType; }
        public void setReportType(String reportType) { this.reportType = reportType; }
        public String getFormat() { return format; }
        public void setFormat(String format) { this.format = format; }
        public int getRowCount() { return rowCount; }
        public void setRowCount(int rowCount) { this.rowCount = rowCount; }
        public String getArtifactRef() { return artifactRef; }
        public void setArtifactRef(String artifactRef) { this.artifactRef = artifactRef; }
        public String getArtifactPath() { return artifactPath; }
        public void setArtifactPath(String artifactPath) { this.artifactPath = artifactPath; }
        public String getFileName() { return fileName; }
        public void setFileName(String fileName) { this.fileName = fileName; }
        public String getExecutionStatus() { return executionStatus; }
        public void setExecutionStatus(String executionStatus) { this.executionStatus = executionStatus; }
        public String getDeliveryStatus() { return deliveryStatus; }
        public void setDeliveryStatus(String deliveryStatus) { this.deliveryStatus = deliveryStatus; }
        public String getErrorMessage() { return errorMessage; }
        public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
        public List<Map<String, Object>> getData() { return data; }
        public void setData(List<Map<String, Object>> data) { this.data = data; }
    }

    /**
     * Executes scheduled report, generates actual file artifact, stores in DMS vault,
     * updates scheduled report record, dispatches notification, and audits.
     */
    public ReportExecutionResult executeScheduledReport(ScheduledReport report, String actor) {
        ReportExecutionResult result = new ReportExecutionResult();
        result.setReportType(report.getReportType());
        result.setFormat(report.getFormat() != null ? report.getFormat() : "CSV");

        try {
            // 1. Gather actual report data
            List<Map<String, Object>> rows = generateReportData(report.getReportType(), null, null);
            result.setData(rows);
            result.setRowCount(rows.size());

            // 2. Generate file content (CSV / Tabular formatted report)
            byte[] fileBytes = renderReportBytes(report.getReportType(), rows, result.getFormat());
            String ext = "PDF".equalsIgnoreCase(result.getFormat()) ? "pdf" : ("EXCEL".equalsIgnoreCase(result.getFormat()) ? "xlsx" : "csv");
            String fileName = "Report_" + sanitizeReportCode(report.getReportType()) + "_" + LocalDate.now() + "." + ext;
            String contentType = "PDF".equalsIgnoreCase(result.getFormat()) ? "application/pdf" : ("EXCEL".equalsIgnoreCase(result.getFormat()) ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" : "text/csv");

            // 3. Persist file artifact into DMS Vault
            String docId = "doc-rep-" + UUID.randomUUID().toString().substring(0, 8);
            Map<String, String> meta = Map.of(
                    "reportType", report.getReportType(),
                    "format", result.getFormat(),
                    "scheduleId", report.getId(),
                    "rowCount", String.valueOf(rows.size())
            );
            DmsStoreResult dmsResult = dmsStorageProvider.storeDocument(docId, fileName, contentType, fileBytes, meta);
            String filePath = "./cims_dms_vault/" + dmsResult.getFileName();

            result.setSuccess(true);
            result.setExecutionStatus("GENERATION_SUCCESS");
            result.setArtifactRef(dmsResult.getDmsRef());
            result.setArtifactPath(filePath);
            result.setFileName(fileName);

            // 4. Update ScheduledReport entity
            report.setLastRunAt(LocalDateTime.now());
            report.setLastExecutionStatus("GENERATION_SUCCESS");
            report.setLastArtifactPath(filePath);
            report.setLastArtifactRef(dmsResult.getDmsRef());

            // 5. Real notification delivery
            String recipients = report.getRecipients() != null ? report.getRecipients() : "";
            if (!recipients.isBlank()) {
                String subject = "Scheduled CBAIMS Report: " + report.getReportType() + " (" + result.getFormat() + ")";
                String body = "The scheduled report [" + report.getReportType() + "] was generated (" + rows.size() + " records) and stored in DMS vault at: " + filePath + " [Ref: " + dmsResult.getDmsRef() + "].";
                int attempted = 0;
                int sentCount = 0;
                for (String r : recipients.split(",")) {
                    String clean = r.trim();
                    if (!clean.isBlank()) {
                        attempted++;
                        Notification n = notificationService.sendNotification(clean.contains("@") ? "Email" : "SMS", "SCHEDULED_REPORT", clean, clean, subject, body, "Report", report.getId(), Map.of("ArtifactRef", dmsResult.getDmsRef(), "FilePath", filePath));
                        if (n != null && "Sent".equalsIgnoreCase(n.getStatus())) {
                            sentCount++;
                        }
                    }
                }
                String deliveryStatus = attempted == 0 ? "DELIVERY_PENDING"
                        : (sentCount == attempted ? "DELIVERED" : (sentCount > 0 ? "PARTIAL_DELIVERY" : "DELIVERY_FAILED"));
                result.setDeliveryStatus(deliveryStatus);
                report.setLastDeliveryStatus(deliveryStatus + " (" + sentCount + "/" + attempted + ")");
            } else {
                result.setDeliveryStatus("DELIVERY_PENDING");
                report.setLastDeliveryStatus("DELIVERY_PENDING");
            }

            scheduledReportRepository.save(report);

            // 6. Audit report execution
            cimsService.logAudit(actor != null ? actor : "SYSTEM", "SYSADMIN", "EXECUTE_SCHEDULED_REPORT", "ScheduledReport",
                    report.getId(), "ArtifactRef", "", dmsResult.getDmsRef(),
                    "Generated report " + report.getReportType() + " (" + rows.size() + " records, " + result.getFormat() + ") stored in DMS vault: " + filePath);

        } catch (Exception e) {
            log.error("Failed executing scheduled report: {}", report.getId(), e);
            result.setSuccess(false);
            result.setExecutionStatus("GENERATION_FAILED");
            result.setErrorMessage(e.getMessage());
            report.setLastExecutionStatus("GENERATION_FAILED");
            report.setLastErrorMessage(e.getMessage());
            scheduledReportRepository.save(report);

            cimsService.logAudit(actor != null ? actor : "SYSTEM", "SYSADMIN", "SCHEDULED_REPORT_ERROR", "ScheduledReport",
                    report.getId(), "Error", "", e.getMessage(), "Report generation failed: " + e.getMessage());
        }

        return result;
    }

    /**
     * Query real underlying records based on report type and organizational scope.
     */
    public List<Map<String, Object>> generateReportData(String reportType, String filterSegment, String filterBranch) {
        return generateReportData(reportType, filterSegment, filterBranch, null, null, null, null);
    }

    public List<Map<String, Object>> generateReportData(
            String reportType, String filterSegment, String filterBranch,
            String filterRm, String dateFrom, String dateTo, String complianceStatusFilter) {
        String type = (reportType != null ? reportType.toLowerCase(Locale.ROOT) : "");
        List<Map<String, Object>> results = new ArrayList<>();
        AuthorizationScopeService.Scope scope = (authorizationScopeService != null && authorizationScopeService.currentUser() != null)
                ? authorizationScopeService.currentScope()
                : null;
        boolean enforceScope = scope != null && !scope.isBankWide();

        if (type.contains("cross") || type.contains("rpt-11")) {
            // RPT-11: Cross-Collateral & Multi-Facility Relationship Report
            List<Collateral> cols = collateralRepository.findAll();
            Map<String, Collateral> colByKey = new HashMap<>();
            for (Collateral c : cols) {
                if (c.getId() != null) colByKey.put(c.getId().trim().toLowerCase(Locale.ROOT), c);
                if (c.getCode() != null) colByKey.put(c.getCode().trim().toLowerCase(Locale.ROOT), c);
            }
            Map<String, LoanAccount> facByKey = new HashMap<>();
            for (LoanAccount f : loanAccountRepository.findAll()) {
                if (f.getId() != null) facByKey.put(f.getId().trim().toLowerCase(Locale.ROOT), f);
                if (f.getLoanReference() != null) facByKey.put(f.getLoanReference().trim().toLowerCase(Locale.ROOT), f);
                if (f.getLineCode() != null) facByKey.put(f.getLineCode().trim().toLowerCase(Locale.ROOT), f);
            }
            Map<String, Customer> custByKey = buildCustomerLookup();

            List<LoanCollateralLink> activeLinks = loanCollateralLinkRepository.findAll().stream()
                    .filter(l -> l != null && l.getStatus() != null
                            && !"Released".equalsIgnoreCase(l.getStatus())
                            && !"Historical".equalsIgnoreCase(l.getStatus())
                            && !"Rejected".equalsIgnoreCase(l.getStatus()))
                    .toList();

            Map<String, List<LoanCollateralLink>> byCollateral = new LinkedHashMap<>();
            Map<String, List<LoanCollateralLink>> byFacility = new LinkedHashMap<>();
            for (LoanCollateralLink l : activeLinks) {
                Collateral c = l.getCollateralId() != null ? colByKey.get(l.getCollateralId().trim().toLowerCase(Locale.ROOT)) : null;
                String facKey = l.getFacilityId() != null ? l.getFacilityId() : l.getLoanAccountId();
                LoanAccount fac = facKey != null ? facByKey.get(facKey.trim().toLowerCase(Locale.ROOT)) : null;
                if (c != null) byCollateral.computeIfAbsent(c.getId(), k -> new ArrayList<>()).add(l);
                if (fac != null) byFacility.computeIfAbsent(fac.getId(), k -> new ArrayList<>()).add(l);
            }

            for (LoanCollateralLink l : activeLinks) {
                Collateral c = l.getCollateralId() != null ? colByKey.get(l.getCollateralId().trim().toLowerCase(Locale.ROOT)) : null;
                String facKey = l.getFacilityId() != null ? l.getFacilityId() : l.getLoanAccountId();
                LoanAccount fac = facKey != null ? facByKey.get(facKey.trim().toLowerCase(Locale.ROOT)) : null;
                if (c == null && fac == null) continue;

                int colFacCount = c != null ? byCollateral.getOrDefault(c.getId(), List.of()).size() : 0;
                int facColCount = fac != null ? byFacility.getOrDefault(fac.getId(), List.of()).size() : 0;
                if (colFacCount <= 1 && facColCount <= 1) continue;

                if (enforceScope) {
                    boolean allowed = (c != null && scope.allowsCollateral(c, Set.of()))
                            || (fac != null && scope.allowsFacility(fac, Set.of()));
                    if (!allowed) continue;
                }
                String effectiveBranch = c != null && c.getBranch() != null ? c.getBranch() : (fac != null ? fac.getBranch() : "N/A");
                String effectiveSegment = c != null && c.getOwningSegment() != null ? c.getOwningSegment() : (fac != null ? fac.getSegment() : "N/A");
                if (filterBranch != null && !"All".equalsIgnoreCase(filterBranch) && !filterBranch.equalsIgnoreCase(effectiveBranch)) continue;
                if (filterSegment != null && !"All".equalsIgnoreCase(filterSegment)
                        && !ValidationService.canonicalBusinessSegmentGroup(filterSegment).equals(ValidationService.canonicalBusinessSegmentGroup(effectiveSegment))) continue;

                String pattern = (colFacCount > 1 && facColCount > 1)
                        ? "Many-to-Many Cross-Collateral"
                        : (colFacCount > 1 ? "Collateral Securing Multiple Facilities" : "Facility Supported by Multiple Collaterals");
                if (complianceStatusFilter != null && !"All".equalsIgnoreCase(complianceStatusFilter)
                        && !pattern.toLowerCase(Locale.ROOT).contains(complianceStatusFilter.trim().toLowerCase(Locale.ROOT))) {
                    continue;
                }

                String custKey = fac != null && fac.getCustomerId() != null ? fac.getCustomerId() : (c != null ? c.getCustomerId() : null);
                Customer cust = custKey != null ? custByKey.get(custKey.trim().toLowerCase(Locale.ROOT)) : null;

                Map<String, Object> row = new LinkedHashMap<>();
                row.put("RelationshipId", l.getId());
                row.put("RelationshipPattern", pattern);
                row.put("CollateralCode", c != null ? c.getCode() : l.getCollateralId());
                row.put("CollateralType", c != null && c.getType() != null ? c.getType() : "N/A");
                row.put("CollateralCategory", c != null ? c.getCategory() : "N/A");
                row.put("SecurityRank", c != null && "2nd".equalsIgnoreCase(c.getCollateralRank()) ? "2nd-Degree" : "1st-Degree");
                row.put("FacilityRef", fac != null ? (fac.getLoanReference() != null ? fac.getLoanReference() : fac.getId()) : facKey);
                row.put("FacilityType", fac != null ? fac.getFacilityType() : "N/A");
                row.put("CustomerName", cust != null ? cust.getName() : (custKey != null ? custKey : "N/A"));
                row.put("Cif", cust != null && cust.getCif() != null ? cust.getCif() : custKey);
                row.put("LinkageType", l.getLinkageType() != null ? l.getLinkageType() : "Primary");
                row.put("CollateralFacilitiesCount", colFacCount);
                row.put("FacilityCollateralsCount", facColCount);
                row.put("AllocatedAmount", l.getAllocatedAmount());
                row.put("FacilityOutstanding", fac != null ? fac.getOutstandingBalance() : 0.0);
                row.put("CollateralMarketValue", c != null ? c.getValuationAmount() : 0.0);
                row.put("Segment", effectiveSegment);
                row.put("Branch", effectiveBranch);
                row.put("Status", l.getStatus());
                results.add(row);
            }
            return results;
        }

        if (type.contains("branch-compliance") || type.contains("branch_compliance") || type.contains("branch compliance") || type.contains("rpt-12")) {
            return generateComplianceReport(scope, enforceScope, true, filterSegment, filterBranch, filterRm, dateFrom, dateTo, complianceStatusFilter);
        }

        if (type.contains("rm-compliance") || type.contains("rm_compliance") || type.contains("rm compliance") || type.contains("rpt-13")) {
            return generateComplianceReport(scope, enforceScope, false, filterSegment, filterBranch, filterRm, dateFrom, dateTo, complianceStatusFilter);
        }

        if (type.contains("coverage") || type.contains("rpt-01")) {
            // RPT-01: Collateral Insurance Coverage
            List<Collateral> cols = collateralRepository.findAll();
            List<LoanAccount> allLoans = loanAccountRepository.findAll();
            Map<String, LoanAccount> loansById = allLoans.stream().filter(f -> f.getId() != null)
                    .collect(Collectors.toMap(LoanAccount::getId, f -> f, (a, b) -> a));
            List<LoanCollateralLink> allLinks = loanCollateralLinkRepository.findAll();
            Map<String, List<LoanCollateralLink>> linksByFac = new HashMap<>();
            for (LoanCollateralLink l : allLinks) {
                if (l.getLoanAccountId() != null) linksByFac.computeIfAbsent(l.getLoanAccountId(), k -> new ArrayList<>()).add(l);
            }
            for (Collateral c : cols) {
                if (enforceScope && !scope.allowsCollateral(c, Set.of())) continue;
                if (filterBranch != null && !"All".equalsIgnoreCase(filterBranch) && !filterBranch.equalsIgnoreCase(c.getBranch())) continue;
                if (filterSegment != null && !"All".equalsIgnoreCase(filterSegment)
                        && !ValidationService.canonicalBusinessSegmentGroup(filterSegment).equals(ValidationService.canonicalBusinessSegmentGroup(c.getOwningSegment()))) continue;
                double effectiveInsured = c.getInsuredAmount();
                double requiredCov = c.getValuationAmount();
                double gap = Math.max(0.0, requiredCov - effectiveInsured);
                double covPct = requiredCov > 0 ? (effectiveInsured / requiredCov) * 100.0 : 100.0;
                if (effectiveInsuranceService != null) {
                    List<LoanCollateralLink> colLinks = allLinks.stream()
                            .filter(l -> c.getId().equals(l.getCollateralId()) || (c.getCode() != null && c.getCode().equals(l.getCollateralId())))
                            .toList();
                    List<LoanAccount> colFacs = colLinks.stream()
                            .map(l -> loansById.get(l.getLoanAccountId()))
                            .filter(Objects::nonNull).toList();
                    List<InsurancePolicy> colPols = policyCollateralAllocationService != null
                            ? policyCollateralAllocationService.getPoliciesForCollateral(c.getId(), c.getCode()).policies
                            : insurancePolicyRepository.findByCollateralId(c.getId());
                    EffectiveInsuranceService.CollateralProtectionResult eval =
                            effectiveInsuranceService.evaluateCollateral(c, colLinks, colFacs, colPols, LocalDate.now(), linksByFac);
                    effectiveInsured = eval.effectiveInsurance;
                    requiredCov = eval.insuranceRequired;
                    gap = eval.insuranceGap;
                    covPct = eval.coveragePercentage;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("CollateralCode", c.getCode());
                row.put("CollateralType", c.getType() != null ? c.getType() : "N/A");
                row.put("CollateralCategory", c.getCategory() != null ? c.getCategory() : "N/A");
                row.put("Type", c.getType());
                row.put("SecurityRank", "2nd".equalsIgnoreCase(c.getCollateralRank()) ? "2nd-Degree" : "1st-Degree");
                row.put("OwnershipBreakdown", formatOwnershipBreakdown(c));
                row.put("Branch", c.getBranch() != null ? c.getBranch() : "N/A");
                row.put("ValuationAmount", c.getValuationAmount());
                row.put("RequiredCoverage", requiredCov);
                row.put("InsuredAmount", effectiveInsured);
                row.put("CoveragePct", Math.round(covPct * 10.0) / 10.0);
                row.put("CoverageGap", gap);
                row.put("Status", c.getStatus());
                results.add(row);
            }
        } else if (type.contains("expiry") || type.contains("renewal") || type.contains("rpt-02")) {
            // RPT-02: Policy Expiry & Renewal Tracking (including Renewal Completion Date & Turnaround Time)
            LocalDate today = LocalDate.now();
            List<InsurancePolicy> policies = insurancePolicyRepository.findAll();
            Map<String, InsurancePolicy> childRenewalByParentId = new HashMap<>();
            for (InsurancePolicy cand : policies) {
                String parentId = cand.getRenewedFromPolicyId() != null && !cand.getRenewedFromPolicyId().isBlank()
                        ? cand.getRenewedFromPolicyId()
                        : cand.getPreviousPolicyId();
                if (parentId != null && !parentId.isBlank()) {
                    childRenewalByParentId.putIfAbsent(parentId.trim().toLowerCase(Locale.ROOT), cand);
                }
            }
            Map<String, List<WorkflowTask>> policyTasksByEntity = new HashMap<>();
            if (workflowTaskRepository != null) {
                for (WorkflowTask wt : workflowTaskRepository.findAll()) {
                    if (wt.getEntityId() != null && wt.getActionType() != null && wt.getActionType().toUpperCase(Locale.ROOT).contains("RENEWAL")) {
                        policyTasksByEntity.computeIfAbsent(wt.getEntityId().trim().toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(wt);
                    }
                }
            }
            Map<String, Collateral> colsByKey = new HashMap<>();
            for (Collateral c : collateralRepository.findAll()) {
                if (c.getId() != null) colsByKey.put(c.getId().trim().toLowerCase(Locale.ROOT), c);
                if (c.getCode() != null) colsByKey.put(c.getCode().trim().toLowerCase(Locale.ROOT), c);
            }
            for (InsurancePolicy p : policies) {
                Collateral linkedCol = p.getCollateralId() != null ? colsByKey.get(p.getCollateralId().trim().toLowerCase(Locale.ROOT)) : null;
                if (enforceScope) {
                    if (linkedCol == null || !scope.allowsCollateral(linkedCol, Set.of())) continue;
                }
                if (filterBranch != null && !"All".equalsIgnoreCase(filterBranch) && (linkedCol == null || !filterBranch.equalsIgnoreCase(linkedCol.getBranch()))) continue;
                if (filterSegment != null && !"All".equalsIgnoreCase(filterSegment) && (linkedCol == null || !ValidationService.canonicalBusinessSegmentGroup(filterSegment).equals(ValidationService.canonicalBusinessSegmentGroup(linkedCol.getOwningSegment())))) continue;
                if (p.getExpiryDate() == null) continue;
                try {
                    LocalDate exp = LocalDate.parse(p.getExpiryDate().substring(0, 10));
                    long days = ChronoUnit.DAYS.between(today, exp);

                    // Determine renewal start, completion date, and turnaround time ONLY when renewal workflow actually completed
                    InsurancePolicy completedRenewalTarget = null;
                    if (p.getRenewedFromPolicyId() != null && !p.getRenewedFromPolicyId().isBlank()) {
                        completedRenewalTarget = p;
                    } else if ("Renewed".equalsIgnoreCase(p.getStatus()) && p.getId() != null) {
                        completedRenewalTarget = childRenewalByParentId.get(p.getId().trim().toLowerCase(Locale.ROOT));
                    } else if ("PENDING_RENEWAL".equalsIgnoreCase(p.getRenewalCaseStatus()) || "Pending Renewal".equalsIgnoreCase(p.getStatus())) {
                        completedRenewalTarget = childRenewalByParentId.get(p.getId().trim().toLowerCase(Locale.ROOT));
                    }

                    String renewalStartDate = null;
                    String renewalCompletionDate = null;
                    Double turnaroundDays = null;
                    String turnaroundLabel = "—";
                    if (completedRenewalTarget != null) {
                        renewalStartDate = resolveRenewalStartTimestamp(completedRenewalTarget, policyTasksByEntity);
                        boolean renewalFinished = "A".equalsIgnoreCase(completedRenewalTarget.getAuthStat())
                                && ("Active".equalsIgnoreCase(completedRenewalTarget.getStatus())
                                    || "Approved".equalsIgnoreCase(completedRenewalTarget.getStatus())
                                    || "Renewed".equalsIgnoreCase(p.getStatus()));
                        if (renewalFinished) {
                            renewalCompletionDate = resolveRenewalCompletionTimestamp(completedRenewalTarget, p, policyTasksByEntity);
                            if (renewalStartDate != null && renewalCompletionDate != null) {
                                LocalDateTime startTs = parseFlexibleDateTime(renewalStartDate);
                                LocalDateTime endTs = parseFlexibleDateTime(renewalCompletionDate);
                                if (startTs != null && endTs != null && !endTs.isBefore(startTs)) {
                                    long minutes = ChronoUnit.MINUTES.between(startTs, endTs);
                                    turnaroundDays = Math.round((minutes / 1440.0) * 100.0) / 100.0;
                                    turnaroundLabel = formatTurnaroundDuration(minutes);
                                }
                            }
                        } else {
                            turnaroundLabel = "Pending";
                        }
                    }

                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("PolicyId", p.getId());
                    row.put("PolicyNumber", p.getPolicyNumber());
                    row.put("Insurer", p.getInsurerName() != null ? p.getInsurerName() : "N/A");
                    row.put("CollateralCode", linkedCol != null ? linkedCol.getCode() : p.getCollateralId());
                    row.put("InsuredAmount", p.getInsuredAmount());
                    row.put("ExpiryDate", p.getExpiryDate());
                    row.put("DaysUntilExpiry", days);
                    row.put("RenewalStatus", "Renewed".equalsIgnoreCase(p.getStatus()) ? "RENEWED"
                            : (days < 0 ? "EXPIRED" : (days <= 30 ? "EXPIRING_30D" : (days <= 60 ? "EXPIRING_60D" : "ACTIVE"))));
                    row.put("RenewalStartDate", renewalStartDate != null ? renewalStartDate : "");
                    row.put("RenewalCompletionDate", renewalCompletionDate != null ? renewalCompletionDate : "");
                    row.put("TurnaroundDays", turnaroundDays);
                    row.put("TurnaroundTime", turnaroundLabel);
                    row.put("Branch", linkedCol != null ? linkedCol.getBranch() : "N/A");
                    row.put("Segment", linkedCol != null ? linkedCol.getOwningSegment() : "N/A");
                    row.put("Status", p.getStatus());
                    results.add(row);
                } catch (Exception ignored) {}
            }
        } else if (type.contains("uninsured") || type.contains("underinsured") || type.contains("rpt-03")) {
            // RPT-03: Underinsured & Uninsured Collateral (uses authoritative EffectiveInsuranceService + policy allocations)
            List<Collateral> cols = collateralRepository.findAll();
            List<LoanAccount> allLoans = loanAccountRepository.findAll();
            Map<String, LoanAccount> loansById = allLoans.stream().filter(f -> f.getId() != null)
                    .collect(Collectors.toMap(LoanAccount::getId, f -> f, (a, b) -> a));
            List<LoanCollateralLink> allLinks = loanCollateralLinkRepository.findAll();
            Map<String, List<LoanCollateralLink>> linksByFac = new HashMap<>();
            for (LoanCollateralLink l : allLinks) {
                if (l.getLoanAccountId() != null) linksByFac.computeIfAbsent(l.getLoanAccountId(), k -> new ArrayList<>()).add(l);
            }
            for (Collateral c : cols) {
                if (enforceScope && !scope.allowsCollateral(c, Set.of())) continue;
                if (filterBranch != null && !"All".equalsIgnoreCase(filterBranch) && !filterBranch.equalsIgnoreCase(c.getBranch())) continue;
                if (filterSegment != null && !"All".equalsIgnoreCase(filterSegment)
                        && !ValidationService.canonicalBusinessSegmentGroup(filterSegment).equals(ValidationService.canonicalBusinessSegmentGroup(c.getOwningSegment()))) continue;
                String colStat = c.getStatus() != null ? c.getStatus().trim() : "";
                if ("Draft".equalsIgnoreCase(colStat) || "Rejected".equalsIgnoreCase(colStat) || "Released".equalsIgnoreCase(colStat) || "Cancelled".equalsIgnoreCase(colStat)) {
                    continue;
                }
                double effectiveInsured = c.getInsuredAmount();
                double requiredCov = (c.getInsurableValue() != null && c.getInsurableValue() > 0)
                        ? c.getInsurableValue()
                        : c.getValuationAmount();
                boolean isDeficient;
                String defType;
                double shortfall;
                if (effectiveInsuranceService != null) {
                    List<LoanCollateralLink> colLinks = allLinks.stream()
                            .filter(l -> c.getId().equals(l.getCollateralId()) || (c.getCode() != null && c.getCode().equals(l.getCollateralId())))
                            .toList();
                    List<LoanAccount> colFacs = colLinks.stream()
                            .map(l -> loansById.get(l.getLoanAccountId()))
                            .filter(Objects::nonNull).toList();
                    List<InsurancePolicy> colPols;
                    Map<String, Double> allocByPolicy = null;
                    if (policyCollateralAllocationService != null) {
                        PolicyCollateralAllocationService.ResolvedCollateralPolicies resolved =
                                policyCollateralAllocationService.getPoliciesForCollateral(c.getId(), c.getCode());
                        colPols = resolved.policies;
                        allocByPolicy = resolved.allocatedAmountByPolicyId;
                    } else {
                        colPols = insurancePolicyRepository.findByCollateralId(c.getId());
                    }
                    EffectiveInsuranceService.CollateralProtectionResult eval =
                            effectiveInsuranceService.evaluateCollateral(c, colLinks, colFacs, colPols, LocalDate.now(), linksByFac);
                    if (allocByPolicy != null && !allocByPolicy.isEmpty()) {
                        EffectiveInsuranceService.PolicyCategorizationResult allocCat =
                                effectiveInsuranceService.categorizePoliciesWithAllocations(colPols, allocByPolicy, LocalDate.now(), 30);
                        effectiveInsured = allocCat.totalActiveSumInsured;
                        requiredCov = eval.insuranceRequired;
                    } else {
                        effectiveInsured = eval.effectiveInsurance;
                        requiredCov = eval.insuranceRequired;
                    }
                    if (!eval.isMandatory || requiredCov <= 0.0) {
                        continue;
                    }
                    shortfall = Math.max(0.0, requiredCov - effectiveInsured);
                    isDeficient = shortfall > 0.01;
                    defType = effectiveInsured <= 0.0 ? "UNINSURED" : "UNDERINSURED";
                } else {
                    shortfall = Math.max(0.0, requiredCov - effectiveInsured);
                    isDeficient = effectiveInsured <= 0.0 || shortfall > 0.01;
                    defType = effectiveInsured <= 0.0 ? "UNINSURED" : "UNDERINSURED";
                }
                if (isDeficient) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("CollateralCode", c.getCode());
                    row.put("CollateralType", c.getType() != null ? c.getType() : "N/A");
                row.put("CollateralCategory", c.getCategory() != null ? c.getCategory() : "N/A");
                row.put("Type", c.getType());
                    row.put("Branch", c.getBranch() != null ? c.getBranch() : "N/A");
                    row.put("ValuationAmount", c.getValuationAmount());
                    row.put("RequiredCoverage", requiredCov);
                    row.put("InsuredAmount", effectiveInsured);
                    row.put("DeficiencyType", defType);
                    row.put("ShortfallAmount", shortfall);
                    row.put("Status", c.getStatus());
                    results.add(row);
                }
            }
        } else if (type.contains("loan") || type.contains("credit") || type.contains("rpt-04")) {
            // RPT-04: Outstanding Loans vs Collateral Insurance
            List<LoanAccount> facs = loanAccountRepository.findAll();
            for (LoanAccount fac : facs) {
                if (enforceScope && !scope.allowsFacility(fac, Set.of())) continue;
                if (filterBranch != null && !"All".equalsIgnoreCase(filterBranch) && !filterBranch.equalsIgnoreCase(fac.getBranch())) continue;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("FacilityRef", fac.getLoanReference());
                row.put("CustomerId", fac.getCustomerId());
                row.put("Branch", fac.getBranch() != null ? fac.getBranch() : "N/A");
                row.put("OutstandingBalance", fac.getOutstandingBalance());
                row.put("ApprovedLimit", fac.getApprovedLimit());
                row.put("Status", fac.getStatus());
                results.add(row);
            }
        } else if (type.contains("exception") || type.contains("breach") || type.contains("rpt-05")) {
            // RPT-05: Exception Register
            List<CimsException> exList = exceptionRepository.findAll();
            for (CimsException ex : exList) {
                if (enforceScope && !scope.allowsException(ex, Set.of(), Set.of())) continue;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("ExceptionId", ex.getId());
                row.put("Type", ex.getExceptionType());
                row.put("Severity", ex.getSeverity());
                row.put("Status", ex.getStatus());
                row.put("Description", ex.getDescription());
                row.put("DetectedAt", ex.getDetectedAt());
                results.add(row);
            }
        } else if (type.contains("maker") || type.contains("checker") || type.contains("dual") || type.contains("rpt-06")) {
            // RPT-06: Maker-Checker Dual Control Audit
            List<AuditLog> logs = auditLogRepository.findAll().stream()
                    .filter(a -> !enforceScope || scope.getAllowedBranches().isEmpty()
                            || (a.getUserId() != null && a.getUserId().equalsIgnoreCase(scope.getUserId())))
                    .filter(a -> a.getActionType() != null && (a.getActionType().contains("APPROVE") || a.getActionType().contains("RETURN") || a.getActionType().contains("REJECT") || a.getActionType().contains("SUBMIT")))
                    .limit(100)
                    .toList();
            for (AuditLog l : logs) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("AuditId", l.getId());
                row.put("Timestamp", l.getTimestamp());
                row.put("Action", l.getActionType());
                row.put("User", l.getUserId() != null ? l.getUserId() : l.getUserName());
                row.put("Role", l.getRoleCode());
                row.put("Entity", l.getEntityType() + " [" + l.getEntityId() + "]");
                row.put("Comments", l.getComments());
                results.add(row);
            }
        } else if (type.contains("insurer") || type.contains("concentration") || type.contains("rpt-07")) {
            // RPT-07: Insurer Exposure Concentration
            List<ApprovedInsurer> insurers = approvedInsurerRepository.findAll();
            List<InsurancePolicy> policies = insurancePolicyRepository.findAll();
            if (enforceScope) {
                Set<String> visibleColKeys = collateralRepository.findAll().stream()
                        .filter(c -> scope.allowsCollateral(c, Set.of()))
                        .flatMap(c -> java.util.stream.Stream.of(c.getId(), c.getCode()))
                        .filter(Objects::nonNull)
                        .map(s -> s.trim().toLowerCase(Locale.ROOT))
                        .collect(Collectors.toSet());
                policies = policies.stream()
                        .filter(p -> p.getCollateralId() != null && visibleColKeys.contains(p.getCollateralId().trim().toLowerCase(Locale.ROOT)))
                        .toList();
            }
            double totalInsuredAll = policies.stream().mapToDouble(InsurancePolicy::getInsuredAmount).sum();
            for (ApprovedInsurer ins : insurers) {
                double insExposure = policies.stream()
                        .filter(p -> ins.getName().equalsIgnoreCase(p.getInsurerName()))
                        .mapToDouble(InsurancePolicy::getInsuredAmount).sum();
                double sharePct = totalInsuredAll > 0 ? (insExposure / totalInsuredAll) * 100.0 : 0.0;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("InsurerName", ins.getName());
                row.put("Status", ins.isActive() ? "Active" : "Inactive");
                row.put("ActiveExposure", insExposure);
                row.put("MarketSharePct", Math.round(sharePct * 10.0) / 10.0);
                row.put("NbeLimitStatus", sharePct <= 25.0 ? "COMPLIANT" : "BREACH");
                results.add(row);
            }
        } else if (type.contains("release") || type.contains("rpt-08")) {
            // RPT-08: Collateral Release Audit Report
            List<CollateralReleaseRequest> releases = releaseRequestRepository.findAll();
            Set<String> visibleColKeys = null;
            if (enforceScope) {
                visibleColKeys = collateralRepository.findAll().stream()
                        .filter(c -> scope.allowsCollateral(c, Set.of()))
                        .flatMap(c -> java.util.stream.Stream.of(c.getId(), c.getCode()))
                        .filter(Objects::nonNull)
                        .map(s -> s.trim().toLowerCase(Locale.ROOT))
                        .collect(Collectors.toSet());
            }
            for (CollateralReleaseRequest rel : releases) {
                if (enforceScope && (rel.getCollateralId() == null || !visibleColKeys.contains(rel.getCollateralId().trim().toLowerCase(Locale.ROOT)))) continue;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("ReleaseRequestId", rel.getId());
                row.put("CollateralId", rel.getCollateralId());
                row.put("Status", rel.getStatus());
                row.put("Requester", rel.getRequesterId());
                row.put("Approver", rel.getApproverId());
                row.put("DecisionDate", rel.getDecisionDate());
                row.put("CbsStatus", rel.getCbsUpdateStatus());
                results.add(row);
            }
        } else {
            // Default: General Collateral Register
            List<Collateral> cols = collateralRepository.findAll();
            for (Collateral c : cols) {
                if (enforceScope && !scope.allowsCollateral(c, Set.of())) continue;
                if (filterBranch != null && !"All".equalsIgnoreCase(filterBranch) && !filterBranch.equalsIgnoreCase(c.getBranch())) continue;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("CollateralCode", c.getCode());
                row.put("CollateralType", c.getType() != null ? c.getType() : "N/A");
                row.put("CollateralCategory", c.getCategory() != null ? c.getCategory() : "N/A");
                row.put("Type", c.getType());
                row.put("Branch", c.getBranch());
                row.put("Valuation", c.getValuationAmount());
                row.put("InsuredAmount", c.getInsuredAmount());
                row.put("Rank", c.getCollateralRank());
                row.put("OwnershipBreakdown", formatOwnershipBreakdown(c));
                row.put("Status", c.getStatus());
                results.add(row);
            }
        }

        return results;
    }

    private Map<String, Customer> buildCustomerLookup() {
        Map<String, Customer> map = new HashMap<>();
        if (customerRepository != null) {
            for (Customer cust : customerRepository.findAll()) {
                if (cust.getId() != null) map.put(cust.getId().trim().toLowerCase(Locale.ROOT), cust);
                if (cust.getCif() != null) map.put(cust.getCif().trim().toLowerCase(Locale.ROOT), cust);
            }
        }
        return map;
    }

    private String formatOwnershipBreakdown(Collateral c) {
        if (c == null || c.getOwners() == null || c.getOwners().isEmpty()) {
            return (c != null && c.getOwnerType() != null ? c.getOwnerType() : "Borrower-owned") + " (100%)";
        }
        List<String> parts = new ArrayList<>();
        for (CollateralOwner o : c.getOwners()) {
            if (o.getStatus() == null || "Active".equalsIgnoreCase(o.getStatus())) {
                parts.add(String.format(Locale.ROOT, "%s (%.1f%%)", o.getName() != null ? o.getName() : "Owner", o.getPercentage()));
            }
        }
        return parts.isEmpty() ? "Borrower (100%)" : String.join("; ", parts);
    }

    private String resolveRenewalStartTimestamp(InsurancePolicy renewalPolicy, Map<String, List<WorkflowTask>> tasksByEntity) {
        if (renewalPolicy.getMakerDtStamp() != null && !renewalPolicy.getMakerDtStamp().isBlank()) {
            return renewalPolicy.getMakerDtStamp();
        }
        List<WorkflowTask> tasks = renewalPolicy.getId() != null
                ? tasksByEntity.getOrDefault(renewalPolicy.getId().trim().toLowerCase(Locale.ROOT), List.of())
                : List.of();
        for (WorkflowTask wt : tasks) {
            if (wt.getSubmittedAt() != null && !wt.getSubmittedAt().isBlank()) return wt.getSubmittedAt();
        }
        return null;
    }

    private String resolveRenewalCompletionTimestamp(InsurancePolicy renewalPolicy, InsurancePolicy previousPolicy, Map<String, List<WorkflowTask>> tasksByEntity) {
        if (renewalPolicy.getCheckerDtStamp() != null && !renewalPolicy.getCheckerDtStamp().isBlank()) {
            return renewalPolicy.getCheckerDtStamp();
        }
        if (previousPolicy != null && previousPolicy.getResolvedAt() != null && !previousPolicy.getResolvedAt().isBlank()) {
            return previousPolicy.getResolvedAt();
        }
        List<WorkflowTask> tasks = renewalPolicy.getId() != null
                ? tasksByEntity.getOrDefault(renewalPolicy.getId().trim().toLowerCase(Locale.ROOT), List.of())
                : List.of();
        for (WorkflowTask wt : tasks) {
            if ("Approved".equalsIgnoreCase(wt.getStatus()) && wt.getCompletedAt() != null && !wt.getCompletedAt().isBlank()) {
                return wt.getCompletedAt();
            }
        }
        if (policyHistoryRepository != null && renewalPolicy.getId() != null) {
            for (PolicyHistory ph : policyHistoryRepository.findByPolicyIdOrderByTimestampDesc(renewalPolicy.getId())) {
                if ("RENEWAL_APPROVED".equalsIgnoreCase(ph.getEventType()) && ph.getTimestamp() != null) {
                    return ph.getTimestamp();
                }
            }
        }
        return null;
    }

    private LocalDateTime parseFlexibleDateTime(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String clean = raw.trim();
        try {
            return LocalDateTime.parse(clean.replace(" ", "T"));
        } catch (Exception ignored) {}
        if (clean.length() >= 19) {
            try {
                return LocalDateTime.parse(clean.substring(0, 19).replace(" ", "T"));
            } catch (Exception ignored) {}
        }
        if (clean.length() >= 10) {
            try {
                return LocalDate.parse(clean.substring(0, 10)).atStartOfDay();
            } catch (Exception ignored) {}
        }
        return null;
    }

    private String formatTurnaroundDuration(long totalMinutes) {
        if (totalMinutes < 60) {
            return totalMinutes + " min";
        }
        long days = totalMinutes / 1440;
        long hours = (totalMinutes % 1440) / 60;
        if (days == 0) {
            return hours + " hr(s)";
        }
        return days + "d " + hours + "h";
    }

    private List<Map<String, Object>> generateComplianceReport(
            AuthorizationScopeService.Scope scope,
            boolean enforceScope,
            boolean byBranch,
            String filterSegment,
            String filterBranch,
            String filterRm,
            String dateFrom,
            String dateTo,
            String complianceStatusFilter) {
        LocalDate today = LocalDate.now();
        LocalDate fromDate = null;
        LocalDate toDate = null;
        try { if (dateFrom != null && !dateFrom.isBlank()) fromDate = LocalDate.parse(dateFrom.trim().substring(0, 10)); } catch (Exception ignored) {}
        try { if (dateTo != null && !dateTo.isBlank()) toDate = LocalDate.parse(dateTo.trim().substring(0, 10)); } catch (Exception ignored) {}

        Map<String, LoanAccount> loansById = new HashMap<>();
        for (LoanAccount f : loanAccountRepository.findAll()) {
            if (f.getId() != null) loansById.put(f.getId().trim().toLowerCase(Locale.ROOT), f);
            if (f.getLoanReference() != null) loansById.put(f.getLoanReference().trim().toLowerCase(Locale.ROOT), f);
        }
        List<LoanCollateralLink> allLinks = loanCollateralLinkRepository.findAll();
        Map<String, List<LoanCollateralLink>> linksByFac = new HashMap<>();
        Map<String, List<LoanCollateralLink>> linksByCol = new HashMap<>();
        for (LoanCollateralLink l : allLinks) {
            if (l.getLoanAccountId() != null) linksByFac.computeIfAbsent(l.getLoanAccountId(), k -> new ArrayList<>()).add(l);
            if (l.getCollateralId() != null) linksByCol.computeIfAbsent(l.getCollateralId().trim().toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(l);
        }
        Map<String, String> rmDisplayNames = new HashMap<>();
        if (userRepository != null) {
            for (User u : userRepository.findAll()) {
                if (u.getUsername() != null) {
                    rmDisplayNames.put(u.getUsername().trim().toLowerCase(Locale.ROOT),
                            u.getFullName() != null && !u.getFullName().isBlank() ? u.getFullName() : u.getUsername());
                }
            }
        }
        Map<String, List<CimsException>> openExcByCol = new HashMap<>();
        for (CimsException ex : exceptionRepository.findAll()) {
            if ("Resolved".equalsIgnoreCase(ex.getStatus()) || "Rejected".equalsIgnoreCase(ex.getStatus())) continue;
            if (ex.getCollateralId() != null) {
                openExcByCol.computeIfAbsent(ex.getCollateralId().trim().toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(ex);
            } else if (ex.getEntityId() != null) {
                openExcByCol.computeIfAbsent(ex.getEntityId().trim().toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(ex);
            }
        }

        Map<String, List<Collateral>> grouped = new LinkedHashMap<>();
        for (Collateral c : collateralRepository.findAll()) {
            if (enforceScope && !scope.allowsCollateral(c, Set.of())) continue;
            String cStat = c.getStatus() != null ? c.getStatus().trim() : "";
            if ("Draft".equalsIgnoreCase(cStat) || "Rejected".equalsIgnoreCase(cStat) || "Released".equalsIgnoreCase(cStat) || "Cancelled".equalsIgnoreCase(cStat)) continue;
            if (filterBranch != null && !"All".equalsIgnoreCase(filterBranch) && !filterBranch.equalsIgnoreCase(c.getBranch())) continue;
            if (filterSegment != null && !"All".equalsIgnoreCase(filterSegment)
                    && !ValidationService.canonicalBusinessSegmentGroup(filterSegment).equals(ValidationService.canonicalBusinessSegmentGroup(c.getOwningSegment()))) continue;

            if (fromDate != null || toDate != null) {
                LocalDate colDate = null;
                try {
                    String rawDt = c.getMakerDtStamp() != null ? c.getMakerDtStamp() : c.getValuationDate();
                    if (rawDt != null && rawDt.length() >= 10) colDate = LocalDate.parse(rawDt.substring(0, 10));
                } catch (Exception ignored) {}
                if (colDate != null) {
                    if (fromDate != null && colDate.isBefore(fromDate)) continue;
                    if (toDate != null && colDate.isAfter(toDate)) continue;
                }
            }

            if (byBranch) {
                String branchKey = c.getBranch() != null && !c.getBranch().isBlank() ? c.getBranch().trim() : "Unassigned";
                grouped.computeIfAbsent(branchKey, k -> new ArrayList<>()).add(c);
            } else {
                String assignedRm = resolveAssignedRm(c, linksByCol, loansById);
                if (filterRm != null && !"All".equalsIgnoreCase(filterRm) && !filterRm.equalsIgnoreCase(assignedRm)) continue;
                grouped.computeIfAbsent(assignedRm, k -> new ArrayList<>()).add(c);
            }
        }

        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, List<Collateral>> entry : grouped.entrySet()) {
            String groupKey = entry.getKey();
            List<Collateral> groupCols = entry.getValue();
            int totalCols = groupCols.size();
            int reqCols = 0;
            int adequateCount = 0;
            int underinsuredCount = 0;
            int uninsuredCount = 0;
            int activePolCount = 0;
            int expiringPolCount = 0;
            int expiredPolCount = 0;
            int openExcCount = 0;
            double totalMarketVal = 0.0;
            double totalReq = 0.0;
            double totalAct = 0.0;
            double totalExposure = 0.0;
            Set<String> custIds = new HashSet<>();
            Set<String> branchesSeen = new LinkedHashSet<>();

            for (Collateral c : groupCols) {
                if (c.getCustomerId() != null) custIds.add(c.getCustomerId());
                if (c.getBranch() != null) branchesSeen.add(c.getBranch());
                totalMarketVal += c.getValuationAmount();
                openExcCount += openExcByCol.getOrDefault(c.getId() != null ? c.getId().trim().toLowerCase(Locale.ROOT) : "", List.of()).size();

                List<LoanCollateralLink> colLinks = c.getId() != null ? linksByCol.getOrDefault(c.getId().trim().toLowerCase(Locale.ROOT), List.of()) : List.of();
                List<LoanAccount> colFacs = colLinks.stream()
                        .map(l -> loansById.get((l.getFacilityId() != null ? l.getFacilityId() : l.getLoanAccountId() != null ? l.getLoanAccountId() : "").trim().toLowerCase(Locale.ROOT)))
                        .filter(Objects::nonNull).toList();
                List<InsurancePolicy> colPols = policyCollateralAllocationService != null
                        ? policyCollateralAllocationService.getPoliciesForCollateral(c.getId(), c.getCode()).policies
                        : insurancePolicyRepository.findByCollateralId(c.getId());

                if (effectiveInsuranceService != null) {
                    EffectiveInsuranceService.CollateralProtectionResult eval =
                            effectiveInsuranceService.evaluateCollateral(c, colLinks, colFacs, colPols, today, linksByFac);
                    totalExposure += eval.totalAllocatedSecuredExposure;
                    totalReq += eval.insuranceRequired;
                    totalAct += eval.effectiveInsurance;
                    if (eval.isMandatory || eval.insuranceRequired > 0) {
                        reqCols++;
                        if ("Adequate".equalsIgnoreCase(eval.adequacyStatus)) adequateCount++;
                        else if ("Underinsured".equalsIgnoreCase(eval.adequacyStatus)) underinsuredCount++;
                        else uninsuredCount++;
                    }
                    EffectiveInsuranceService.PolicyCategorizationResult cat =
                            effectiveInsuranceService.categorizePolicies(colPols, today, 30);
                    activePolCount += cat.activeValidPolicies.size();
                    expiringPolCount += cat.expiring30DaysPolicies.size();
                    expiredPolCount += cat.expiredPolicies.size();
                }
            }

            double gap = Math.max(0.0, totalReq - totalAct);
            double compRate = reqCols > 0 ? Math.round(((double) adequateCount / reqCols) * 1000.0) / 10.0 : 100.0;
            String compStatus = (uninsuredCount == 0 && underinsuredCount == 0 && expiredPolCount == 0 && openExcCount == 0)
                    ? "Compliant"
                    : (compRate >= 80.0 ? "Partial Gap" : "Critical Non-Compliance");

            if (complianceStatusFilter != null && !"All".equalsIgnoreCase(complianceStatusFilter)
                    && !compStatus.toLowerCase(Locale.ROOT).contains(complianceStatusFilter.trim().toLowerCase(Locale.ROOT))) {
                continue;
            }

            Map<String, Object> row = new LinkedHashMap<>();
            if (byBranch) {
                row.put("Branch", groupKey);
            } else {
                row.put("RmUsername", groupKey);
                row.put("RelationshipManager", "Unassigned".equals(groupKey) ? "Unassigned"
                        : rmDisplayNames.getOrDefault(groupKey.trim().toLowerCase(Locale.ROOT), groupKey));
                row.put("Branch", branchesSeen.isEmpty() ? "N/A" : String.join(", ", branchesSeen));
            }
            row.put("Customers", custIds.size());
            row.put("TotalCollaterals", totalCols);
            row.put("InsuranceRequiredAssets", reqCols);
            row.put("AdequatelyInsured", adequateCount);
            row.put("Underinsured", underinsuredCount);
            row.put("Uninsured", uninsuredCount);
            row.put("ActivePolicies", activePolCount);
            row.put("ExpiringWithin30Days", expiringPolCount);
            row.put("ExpiredPolicies", expiredPolCount);
            row.put("OpenExceptions", openExcCount);
            row.put("TotalExposure", totalExposure);
            row.put("MarketValue", totalMarketVal);
            row.put("InsuranceRequired", totalReq);
            row.put("ActiveInsurance", totalAct);
            row.put("InsuranceGap", gap);
            row.put("ComplianceRatePct", compRate);
            row.put("ComplianceStatus", compStatus);
            out.add(row);
        }
        return out;
    }

    private String resolveAssignedRm(Collateral c, Map<String, List<LoanCollateralLink>> linksByCol, Map<String, LoanAccount> loansById) {
        if (c == null) return "Unassigned";
        List<LoanCollateralLink> colLinks = new ArrayList<>();
        if (c.getId() != null) colLinks.addAll(linksByCol.getOrDefault(c.getId().trim().toLowerCase(Locale.ROOT), List.of()));
        if (c.getCode() != null && !c.getCode().equalsIgnoreCase(c.getId())) {
            colLinks.addAll(linksByCol.getOrDefault(c.getCode().trim().toLowerCase(Locale.ROOT), List.of()));
        }
        for (LoanCollateralLink l : colLinks) {
            if ("Released".equalsIgnoreCase(l.getStatus()) || "Historical".equalsIgnoreCase(l.getStatus()) || "Rejected".equalsIgnoreCase(l.getStatus())) {
                continue;
            }
            String fid = l.getFacilityId() != null ? l.getFacilityId() : l.getLoanAccountId();
            if (fid != null) {
                LoanAccount fac = loansById.get(fid.trim().toLowerCase(Locale.ROOT));
                if (fac != null && fac.getRmUserId() != null && !fac.getRmUserId().isBlank()) {
                    return fac.getRmUserId().trim();
                }
            }
        }
        return "Unassigned";
    }

    /**
     * Renders dataset into formatted CSV or Tabular text bytes.
     */
    private byte[] renderReportBytes(String reportTitle, List<Map<String, Object>> rows, String format) {
        StringBuilder sb = new StringBuilder();
        sb.append("# CBAIMS ENTERPRISE REPORT ARTIFACT\n");
        sb.append("# Title: ").append(reportTitle).append("\n");
        sb.append("# Generated At: ").append(LocalDateTime.now()).append("\n");
        sb.append("# Classification: STRICTLY CONFIDENTIAL\n");
        sb.append("# Total Records: ").append(rows.size()).append("\n\n");

        if (rows.isEmpty()) {
            sb.append("No records found matching criteria.\n");
            return sb.toString().getBytes(StandardCharsets.UTF_8);
        }

        List<String> headers = new ArrayList<>(rows.get(0).keySet());
        sb.append(String.join(",", headers)).append("\n");

        for (Map<String, Object> row : rows) {
            List<String> values = new ArrayList<>();
            for (String h : headers) {
                Object val = row.get(h);
                String s = val != null ? val.toString().replace("\"", "\"\"") : "";
                if (s.contains(",") || s.contains("\n") || s.contains("\"")) {
                    s = "\"" + s + "\"";
                }
                values.add(s);
            }
            sb.append(String.join(",", values)).append("\n");
        }

        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private String sanitizeReportCode(String input) {
        if (input == null) return "GENERAL";
        return input.replaceAll("[^a-zA-Z0-9_-]", "_");
    }
}
