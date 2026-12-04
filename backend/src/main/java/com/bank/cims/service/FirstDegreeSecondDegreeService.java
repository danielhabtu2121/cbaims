package com.bank.cims.service;

import com.bank.cims.dto.ExposureAdequacySummaryDto;
import com.bank.cims.dto.RelationshipRequestDto;
import com.bank.cims.dto.ValidationCheckItemDto;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@Transactional
public class FirstDegreeSecondDegreeService {

    private static final Logger log = LoggerFactory.getLogger(FirstDegreeSecondDegreeService.class);

    @Autowired
    private CollateralRepository collateralRepository;

    @Autowired
    private LoanCollateralLinkRepository loanCollateralLinkRepository;

    @Autowired(required = false)
    private LoanCollateralLinkHistoryRepository linkHistoryRepository;

    @Autowired
    private LoanAccountRepository loanAccountRepository;

    @Autowired
    private InsurancePolicyRepository insurancePolicyRepository;

    @Autowired
    private OwnershipDocumentRepository ownershipDocumentRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private ExposureCalculationService exposureCalculationService;

    @Autowired
    private EffectiveInsuranceService effectiveInsuranceService;

    // =========================================================================
    // 1. VALIDATION ENGINE (ENFORCES ALL 4 CORE RULES)
    // =========================================================================

    public static class SecondDegreeValidationResult {
        private boolean valid = true;
        private boolean canProceed = true;
        private List<String> errors = new ArrayList<>();
        private List<String> warnings = new ArrayList<>();
        private List<ValidationCheckItemDto> checks = new ArrayList<>();
        private double combinedExposure = 0.0;
        private double bankAssessedValuation = 0.0;
        private boolean exposureExceeded = false;
        private double excessExposure = 0.0;
        private boolean insuranceDeficiency = false;
        private String explanation;

        public boolean isValid() { return valid; }
        public void setValid(boolean valid) { this.valid = valid; }
        public boolean isCanProceed() { return canProceed; }
        public void setCanProceed(boolean canProceed) { this.canProceed = canProceed; }
        public List<String> getErrors() { return errors; }
        public void setErrors(List<String> errors) { this.errors = errors; }
        public List<String> getWarnings() { return warnings; }
        public void setWarnings(List<String> warnings) { this.warnings = warnings; }
        public List<ValidationCheckItemDto> getChecks() { return checks; }
        public void setChecks(List<ValidationCheckItemDto> checks) { this.checks = checks; }
        public double getCombinedExposure() { return combinedExposure; }
        public void setCombinedExposure(double combinedExposure) { this.combinedExposure = combinedExposure; }
        public double getBankAssessedValuation() { return bankAssessedValuation; }
        public void setBankAssessedValuation(double bankAssessedValuation) { this.bankAssessedValuation = bankAssessedValuation; }
        public boolean isExposureExceeded() { return exposureExceeded; }
        public void setExposureExceeded(boolean exposureExceeded) { this.exposureExceeded = exposureExceeded; }
        public double getExcessExposure() { return excessExposure; }
        public void setExcessExposure(double excessExposure) { this.excessExposure = excessExposure; }
        public boolean isInsuranceDeficiency() { return insuranceDeficiency; }
        public void setInsuranceDeficiency(boolean insuranceDeficiency) { this.insuranceDeficiency = insuranceDeficiency; }
        public String getExplanation() { return explanation; }
        public void setExplanation(String explanation) { this.explanation = explanation; }

        public void addCheck(ValidationCheckItemDto check) {
            this.checks.add(check);
            if (!check.isPassed()) {
                if ("HARD_STOP".equalsIgnoreCase(check.getSeverity()) || "CRITICAL".equalsIgnoreCase(check.getSeverity()) || "HIGH".equalsIgnoreCase(check.getSeverity())) {
                    this.valid = false;
                    this.canProceed = false;
                    this.errors.add(check.getMessage());
                } else {
                    this.warnings.add(check.getMessage());
                }
            }
        }
    }

    public SecondDegreeValidationResult validateSecondDegreeCollateral(Collateral col, List<OwnershipDocument> attachedDocs) {
        SecondDegreeValidationResult result = new SecondDegreeValidationResult();
        if (col == null) {
            result.setValid(false);
            result.setCanProceed(false);
            result.getErrors().add("Collateral object cannot be null");
            return result;
        }

        String rank = col.getCollateralRank() != null ? col.getCollateralRank().trim() : "1st";
        boolean isSecondDegree = "2nd".equalsIgnoreCase(rank);

        // If 1st degree, collateral is taken first by Dashen Bank
        if (!isSecondDegree) {
            col.setFirstDegreeInternal(true);
            result.addCheck(new ValidationCheckItemDto(
                    "VAL-RANK-1ST", "First-Degree Security", "Security Rank", true, false,
                    "Collateral is taken first by Dashen Bank (1st-Degree Charge).", null, "None"
            ));
            return result;
        }

        // Secondary always means external (another bank holds 1st degree, Dashen Bank is 2nd degree)
        col.setFirstDegreeInternal(false);

        boolean hasMandatoryHolder = col.getFirstDegreeHolderName() != null && !col.getFirstDegreeHolderName().trim().isBlank();
        if (!hasMandatoryHolder) {
            result.addCheck(new ValidationCheckItemDto(
                    "VAL-2ND-EXT-HOLDER", "1st-Degree Holding Bank Required", "Security Rank", false, false,
                    "1st-degree holding bank / financial institution name is mandatory for second-degree collateral.",
                    "firstDegreeHolderName", "HARD_STOP"
            ));
        }

        boolean hasMandatoryBalance = col.getFirstDegreeOutstandingBalance() > 0.0;
        if (!hasMandatoryBalance) {
            result.addCheck(new ValidationCheckItemDto(
                    "VAL-2ND-EXT-BAL", "1st-Degree Outstanding Balance Required", "Security Rank", false, false,
                    "1st-degree outstanding balance must be greater than zero for second-degree collateral.",
                    "firstDegreeOutstandingBalance", "HARD_STOP"
            ));
        }

        if (hasMandatoryHolder && hasMandatoryBalance) {
            result.addCheck(new ValidationCheckItemDto(
                    "VAL-RANK-2ND", "Second-Degree Security (External 1st Degree)", "Security Rank", true, false,
                    String.format(Locale.ROOT,
                            "Second-degree security recorded behind %s (1st-degree balance: ETB %,.2f).",
                            col.getFirstDegreeHolderName().trim(), col.getFirstDegreeOutstandingBalance()),
                    null, "None"
            ));
        }

        // Combined exposure metrics (informational only; never blocks submission)
        double secondDegreeExposure = 0.0;
        if (exposureCalculationService != null && col.getId() != null) {
            try {
                com.bank.cims.dto.ExposureAdequacySummaryDto expSummary = exposureCalculationService.calculateExposureAndAdequacy(col.getId());
                if (expSummary != null) {
                    secondDegreeExposure = expSummary.getTotalOutstandingExposure();
                }
            } catch (Exception ignored) {}
        }
        if (secondDegreeExposure <= 0.0) {
            List<LoanCollateralLink> links = loanCollateralLinkRepository.findByCollateralId(col.getId());
            if (col.getCode() != null && (links == null || links.isEmpty())) {
                links = loanCollateralLinkRepository.findByCollateralId(col.getCode());
            }
            if (links != null) {
                for (LoanCollateralLink l : links) {
                    if (l.isEffectiveActive() || ("Active".equalsIgnoreCase(l.getStatus()) && !"Released".equalsIgnoreCase(l.getStatus()))) {
                        String facId = l.getLoanAccountId() != null ? l.getLoanAccountId() : l.getFacilityId();
                        if (facId != null) {
                            LoanAccount fac = loanAccountRepository.findById(facId)
                                    .or(() -> loanAccountRepository.findByLoanReference(facId)).orElse(null);
                            if (fac != null && fac.getOutstandingBalance() > 0) {
                                secondDegreeExposure += fac.getOutstandingBalance();
                            }
                        }
                    }
                }
            }
        }
        if (secondDegreeExposure <= 0.0 && col.getCurrentAllocation() > 0.0) {
            secondDegreeExposure = col.getCurrentAllocation();
        }

        double firstDegreeBal = col.getFirstDegreeOutstandingBalance();
        double combinedExposure = firstDegreeBal + secondDegreeExposure;
        double bankAssessedValuation = col.getValuationAmount();

        result.setCombinedExposure(combinedExposure);
        result.setBankAssessedValuation(bankAssessedValuation);

        if (combinedExposure > bankAssessedValuation) {
            result.setExposureExceeded(true);
            result.setExcessExposure(combinedExposure - bankAssessedValuation);
        }
        if (col.getInsuredAmount() < combinedExposure) {
            result.setInsuranceDeficiency(true);
        }

        return result;
    }

    public SecondDegreeValidationResult validateSecondDegreeLink(RelationshipRequestDto req, Collateral col, LoanAccount loan) {
        SecondDegreeValidationResult result = new SecondDegreeValidationResult();
        if (req == null || col == null) {
            result.setValid(false);
            result.setCanProceed(false);
            result.getErrors().add("Relationship request and Collateral cannot be null");
            return result;
        }

        String rank = req.getCollateralRank() != null ? req.getCollateralRank().trim() : (col.getCollateralRank() != null ? col.getCollateralRank().trim() : "1st");
        boolean isSecondDegree = "2nd".equalsIgnoreCase(rank);

        if (!isSecondDegree) {
            req.setFirstDegreeInternal(true);
            result.addCheck(new ValidationCheckItemDto(
                    "VAL-RANK-1ST", "First-Degree Security", "Security Rank", true, false,
                    "Relationship holds first-degree security (taken first by Dashen Bank).", null, "None"
            ));
            return result;
        }

        // Secondary always means external (another bank holds 1st degree, Dashen Bank is 2nd degree)
        req.setFirstDegreeInternal(false);

        String holder = req.getFirstDegreeHolderName() != null ? req.getFirstDegreeHolderName().trim() : col.getFirstDegreeHolderName();
        boolean hasMandatoryHolder = holder != null && !holder.isBlank();
        if (!hasMandatoryHolder) {
            result.addCheck(new ValidationCheckItemDto(
                    "VAL-2ND-EXT-HOLDER", "1st-Degree Holding Bank Required", "Security Rank", false, false,
                    "1st-degree holding bank / financial institution name is mandatory for second-degree relationships.",
                    "firstDegreeHolderName", "HARD_STOP"
            ));
        }

        double extBal = req.getFirstDegreeOutstandingBalance() > 0 ? req.getFirstDegreeOutstandingBalance() : col.getFirstDegreeOutstandingBalance();
        boolean hasMandatoryBalance = extBal > 0.0;
        if (!hasMandatoryBalance) {
            result.addCheck(new ValidationCheckItemDto(
                    "VAL-2ND-EXT-BAL", "1st-Degree Outstanding Balance Required", "Security Rank", false, false,
                    "1st-degree outstanding balance must be greater than zero for second-degree relationships.",
                    "firstDegreeOutstandingBalance", "HARD_STOP"
            ));
        }

        if (hasMandatoryHolder && hasMandatoryBalance) {
            result.addCheck(new ValidationCheckItemDto(
                    "VAL-RANK-2ND", "Second-Degree Security (External 1st Degree)", "Security Rank", true, false,
                    String.format(Locale.ROOT, "Second-degree relationship recorded behind %s (1st-degree balance: ETB %,.2f).",
                            holder, extBal),
                    null, "None"
            ));
        }

        double existingSecondDegreeAllocations = loanCollateralLinkRepository.findByCollateralId(col.getId()).stream()
                .filter(l -> l.isEffectiveActive())
                .filter(l -> "2nd".equalsIgnoreCase(l.getCollateralRank()))
                .filter(l -> req.getId() == null || !req.getId().equalsIgnoreCase(l.getId()))
                .mapToDouble(LoanCollateralLink::getAllocatedAmount).sum();
        double totalSecondDegreeExposure = existingSecondDegreeAllocations + req.getAllocatedAmount();
        double combinedExposure = extBal + totalSecondDegreeExposure;
        double bankAssessedValuation = col.getValuationAmount();

        result.setCombinedExposure(combinedExposure);
        result.setBankAssessedValuation(bankAssessedValuation);

        if (combinedExposure > bankAssessedValuation) {
            result.setExposureExceeded(true);
            result.setExcessExposure(combinedExposure - bankAssessedValuation);
        }
        if (col.getInsuredAmount() < combinedExposure) {
            result.setInsuranceDeficiency(true);
        }

        return result;
    }

    // =========================================================================
    // 2. PROMOTION ENGINE (RULE 5: WHEN 1ST DEGREE IS RELEASED/CLOSED)
    // =========================================================================

    public int checkAndFlagSecondDegreePromotion(String firstDegreeCollateralId, String releaseReason, String userId) {
        if (firstDegreeCollateralId == null || firstDegreeCollateralId.isBlank()) return 0;

        Collateral firstCol = collateralRepository.findById(firstDegreeCollateralId)
                .or(() -> collateralRepository.findByCode(firstDegreeCollateralId)).orElse(null);

        String lookupId = firstCol != null ? firstCol.getId() : firstDegreeCollateralId;
        String lookupCode = firstCol != null ? firstCol.getCode() : firstDegreeCollateralId;

        List<Collateral> candidates = collateralRepository.findAll().stream()
                .filter(c -> "2nd".equalsIgnoreCase(c.getCollateralRank()))
                .filter(c -> c.isFirstDegreeInternal())
                .filter(c -> lookupId.equalsIgnoreCase(c.getFirstDegreeCollateralId()) ||
                             (lookupCode != null && lookupCode.equalsIgnoreCase(c.getFirstDegreeCollateralId())))
                .collect(Collectors.toList());

        int count = 0;
        String todayStr = LocalDate.now().toString();

        for (Collateral secCol : candidates) {
            secCol.setPromotionEligible(true);
            secCol.setPromotionStatus("ELIGIBLE");
            secCol.setPromotionFlagDate(todayStr);
            secCol.setPromotionReason(String.format(
                    "Internal first-degree charge [%s] released/closed (%s). Second-degree collateral is eligible for promotion to first-degree priority.",
                    lookupCode, releaseReason != null ? releaseReason : "Facility settled / obligation cleared"
            ));

            collateralRepository.save(secCol);
            count++;

            // Audit Log
            AuditLog al = new AuditLog();
            al.setId("log-pr-" + System.currentTimeMillis() + "-" + UUID.randomUUID().toString().substring(0, 8));
            al.setTimestamp(LocalDateTime.now().toString());
            al.setUserId(userId != null ? userId : "SYSTEM");
            al.setUserName(userId != null ? userId : "SYSTEM");
            al.setRoleCode("MGRCOLLDOC");
            al.setIpAddress("127.0.0.1");
            al.setActionType("FLAG_SECOND_DEGREE_PROMOTION");
            al.setEntityType("Collateral");
            al.setEntityId(secCol.getId());
            al.setFieldName("PromotionStatus");
            al.setOldValue("NONE");
            al.setNewValue("ELIGIBLE");
            al.setComments("Flagged second-degree collateral " + secCol.getCode() + " for promotion to first-degree priority following release of " + lookupCode);
            auditLogRepository.save(al);

            // Notification
            Notification notif = new Notification();
            notif.setId("notif-pr-" + System.currentTimeMillis() + "-" + UUID.randomUUID().toString().substring(0, 8));
            notif.setChannel("Email");
            notif.setTemplateCode("COLLATERAL_PROMOTION_ELIGIBLE");
            notif.setRecipient("colldoc@cims-bank.et");
            notif.setRecipientName("Collateral Documentation Department");
            notif.setSubject("ACTION REQUIRED: Collateral Eligible for Promotion to 1st Degree (" + secCol.getCode() + ")");
            notif.setMessageBody(String.format(
                    "Internal first-degree collateral %s has been released or closed. Linked second-degree collateral %s (%s) is now eligible for promotion to first-degree priority. Please review and complete promotion.",
                    lookupCode, secCol.getCode(), secCol.getDescription()
            ));
            notif.setEntityType("Collateral");
            notif.setEntityId(secCol.getId());
            notif.setTargetRole("MGRCOLLDOC");
            notif.setTargetBranch(secCol.getBranch());
            notif.setStatus("Sent");
            notif.setSentAt(LocalDateTime.now().toString());
            notificationRepository.save(notif);
        }

        log.info("Checked promotion eligibility for first-degree collateral {}: Flagged {} second-degree records.", lookupCode, count);
        return count;
    }

    public Collateral promoteToFirstDegree(String collateralId, String reviewNotes, String userId) {
        Collateral col = collateralRepository.findById(collateralId)
                .or(() -> collateralRepository.findByCode(collateralId))
                .orElseThrow(() -> new IllegalArgumentException("Collateral not found: " + collateralId));

        if (!"2nd".equalsIgnoreCase(col.getCollateralRank())) {
            throw new IllegalStateException("Collateral " + col.getCode() + " is already rank '" + col.getCollateralRank() + "' and cannot be promoted.");
        }

        col.setCollateralRank("1st");
        col.setPromotionEligible(false);
        col.setPromotionStatus("PROMOTED");
        col.setPromotionReviewNotes(reviewNotes != null ? reviewNotes : "Formally promoted to first-degree priority following verification of prior charge discharge.");
        col.setPromotionReviewedBy(userId != null ? userId : "MGRCOLLDOC");
        col.setPromotionReviewedAt(LocalDateTime.now().toString());

        // Update charge priority metadata
        col.setFirstDegreeHolderName("Dashen Bank S.C.");
        col.setFirstDegreeOutstandingBalance(0.0);
        col.setBankNotedAsSecondMortgagee(false);

        collateralRepository.save(col);

        // Update all associated second-degree links to first-degree
        List<LoanCollateralLink> links = loanCollateralLinkRepository.findByCollateralId(col.getId());
        if (links.isEmpty() && col.getCode() != null) {
            links = loanCollateralLinkRepository.findByCollateralId(col.getCode());
        }
        for (LoanCollateralLink link : links) {
            if ("2nd".equalsIgnoreCase(link.getCollateralRank())) {
                link.setCollateralRank("1st");
                link.setFirstDegreeHolderName("Dashen Bank S.C.");
                link.setFirstDegreeOutstandingBalance(0.0);
                link.setBankNotedAsSecondMortgagee(false);
                link.setChangeReason("Promoted to first-degree priority following discharge of prior charge.");
                loanCollateralLinkRepository.save(link);

                if (linkHistoryRepository != null) {
                    LoanCollateralLinkHistory hist = new LoanCollateralLinkHistory();
                    hist.setId("hist-" + System.currentTimeMillis() + "-" + UUID.randomUUID().toString().substring(0, 8));
                    hist.setLinkId(link.getId());
                    hist.setCollateralId(link.getCollateralId());
                    hist.setLoanAccountId(link.getLoanAccountId());
                    hist.setFacilityId(link.getFacilityId());
                    hist.setCustomerId(link.getCustomerId());
                    hist.setPreviousAllocatedAmount(link.getAllocatedAmount());
                    hist.setNewAllocatedAmount(link.getAllocatedAmount());
                    hist.setPreviousStatus("2nd");
                    hist.setNewStatus("1st");
                    hist.setCollateralRank("1st");
                    hist.setActionType("RANK_PROMOTION");
                    hist.setChangeReason(link.getChangeReason());
                    hist.setMakerId(userId != null ? userId : "MGRCOLLDOC");
                    hist.setMakerDtStamp(LocalDateTime.now().toString());
                    hist.setAuthStat("A");
                    linkHistoryRepository.save(hist);
                }
            }
        }

        // Audit Log
        AuditLog al = new AuditLog();
        al.setId("log-pm-" + System.currentTimeMillis() + "-" + UUID.randomUUID().toString().substring(0, 8));
        al.setTimestamp(LocalDateTime.now().toString());
        al.setUserId(userId != null ? userId : "MGRCOLLDOC");
        al.setUserName(userId != null ? userId : "MGRCOLLDOC");
        al.setRoleCode("MGRCOLLDOC");
        al.setIpAddress("127.0.0.1");
        al.setActionType("PROMOTE_COLLATERAL_TO_FIRST_DEGREE");
        al.setEntityType("Collateral");
        al.setEntityId(col.getId());
        al.setFieldName("CollateralRank");
        al.setOldValue("2nd");
        al.setNewValue("1st");
        al.setComments(String.format("Promoted collateral %s to first-degree priority. Notes: %s", col.getCode(), reviewNotes));
        auditLogRepository.save(al);

        // Recalculate downstream exposure
        exposureCalculationService.calculateExposureAndAdequacy(col.getId());

        return col;
    }

    public LoanCollateralLink promoteLinkToFirstDegree(String linkId, String reviewNotes, String userId) {
        LoanCollateralLink link = loanCollateralLinkRepository.findById(linkId)
                .orElseThrow(() -> new IllegalArgumentException("Link not found: " + linkId));

        if (!"2nd".equalsIgnoreCase(link.getCollateralRank())) {
            throw new IllegalStateException("Link " + link.getId() + " is already rank '" + link.getCollateralRank() + "' and cannot be promoted.");
        }

        link.setCollateralRank("1st");
        link.setFirstDegreeHolderName("Dashen Bank S.C.");
        link.setFirstDegreeOutstandingBalance(0.0);
        link.setBankNotedAsSecondMortgagee(false);
        link.setChangeReason("Promoted to first-degree priority. Notes: " + (reviewNotes != null ? reviewNotes : "Prior charge discharged"));
        loanCollateralLinkRepository.save(link);

        if (linkHistoryRepository != null) {
            LoanCollateralLinkHistory hist = new LoanCollateralLinkHistory();
            hist.setId("hist-" + System.currentTimeMillis() + "-" + UUID.randomUUID().toString().substring(0, 8));
            hist.setLinkId(link.getId());
            hist.setCollateralId(link.getCollateralId());
            hist.setLoanAccountId(link.getLoanAccountId());
            hist.setFacilityId(link.getFacilityId());
            hist.setCustomerId(link.getCustomerId());
            hist.setPreviousAllocatedAmount(link.getAllocatedAmount());
            hist.setNewAllocatedAmount(link.getAllocatedAmount());
            hist.setPreviousStatus("2nd");
            hist.setNewStatus("1st");
            hist.setCollateralRank("1st");
            hist.setActionType("RANK_PROMOTION");
            hist.setChangeReason(link.getChangeReason());
            hist.setMakerId(userId != null ? userId : "MGRCOLLDOC");
            hist.setMakerDtStamp(LocalDateTime.now().toString());
            hist.setAuthStat("A");
            linkHistoryRepository.save(hist);
        }

        AuditLog al = new AuditLog();
        al.setId("log-plm-" + System.currentTimeMillis() + "-" + UUID.randomUUID().toString().substring(0, 8));
        al.setTimestamp(LocalDateTime.now().toString());
        al.setUserId(userId != null ? userId : "MGRCOLLDOC");
        al.setUserName(userId != null ? userId : "MGRCOLLDOC");
        al.setRoleCode("MGRCOLLDOC");
        al.setIpAddress("127.0.0.1");
        al.setActionType("PROMOTE_LINK_TO_FIRST_DEGREE");
        al.setEntityType("LoanCollateralLink");
        al.setEntityId(link.getId());
        al.setFieldName("CollateralRank");
        al.setOldValue("2nd");
        al.setNewValue("1st");
        al.setComments(String.format("Promoted link %s to first-degree priority. Notes: %s", link.getId(), reviewNotes));
        auditLogRepository.save(al);

        return link;
    }

    // =========================================================================
    // 3. BALANCE REFRESH ENGINE (PERIODIC REFRESH FOR EXTERNAL & CBS SYNC FOR INTERNAL)
    // =========================================================================

    public Collateral refreshFirstDegreeBalance(String collateralId, Double newBalance, String asOfDate, String userId) {
        Collateral col = collateralRepository.findById(collateralId)
                .or(() -> collateralRepository.findByCode(collateralId))
                .orElseThrow(() -> new IllegalArgumentException("Collateral not found: " + collateralId));

        if (!"2nd".equalsIgnoreCase(col.getCollateralRank())) {
            throw new IllegalStateException("Balance refresh is only applicable to second-degree collateral records.");
        }

        double priorBal = col.getFirstDegreeOutstandingBalance();
        String priorDate = col.getFirstDegreeBalanceAsOfDate();

        if (col.isFirstDegreeInternal()) {
            // Retrieve latest CBS balance from linked first-degree collateral facilities
            if (col.getFirstDegreeCollateralId() != null) {
                Collateral firstCol = collateralRepository.findById(col.getFirstDegreeCollateralId())
                        .or(() -> collateralRepository.findByCode(col.getFirstDegreeCollateralId())).orElse(null);
                if (firstCol != null) {
                    List<LoanCollateralLink> links = loanCollateralLinkRepository.findByCollateralId(firstCol.getId());
                    double resolvedBal = 0.0;
                    String facRef = col.getFirstDegreeFacilityRef();
                    Set<String> processedFacIds = new HashSet<>();
                    for (LoanCollateralLink l : links) {
                        if ("Active".equalsIgnoreCase(l.getStatus()) || "Active".equalsIgnoreCase(l.getRelationshipStatus())) {
                            String facId = l.getLoanAccountId() != null ? l.getLoanAccountId() : l.getFacilityId();
                            if (facId != null && processedFacIds.add(facId)) {
                                LoanAccount fac = loanAccountRepository.findById(facId).or(() -> loanAccountRepository.findByLoanReference(facId)).orElse(null);
                                if (fac != null) {
                                    resolvedBal += fac.getOutstandingBalance();
                                    if (facRef == null || facRef.isBlank()) {
                                        facRef = fac.getLoanReference();
                                    }
                                }
                            }
                        }
                    }
                    col.setFirstDegreeOutstandingBalance(resolvedBal);
                    if (facRef != null) col.setFirstDegreeFacilityRef(facRef);
                    col.setFirstDegreeBalanceAsOfDate(LocalDate.now().toString());
                }
            }
        } else {
            // External: captured manually with updated 'as of' date
            if (newBalance == null || newBalance < 0) {
                throw new IllegalArgumentException("External first-degree balance must be greater than or equal to zero.");
            }
            col.setFirstDegreeOutstandingBalance(newBalance);
            col.setFirstDegreeBalanceAsOfDate(asOfDate != null && !asOfDate.isBlank() ? asOfDate : LocalDate.now().toString());
        }

        collateralRepository.save(col);

        // Audit Log
        AuditLog al = new AuditLog();
        al.setId("log-rf-" + System.currentTimeMillis() + "-" + UUID.randomUUID().toString().substring(0, 8));
        al.setTimestamp(LocalDateTime.now().toString());
        al.setUserId(userId != null ? userId : "CRO_USER");
        al.setUserName(userId != null ? userId : "CRO_USER");
        al.setRoleCode("CRO");
        al.setIpAddress("127.0.0.1");
        al.setActionType("REFRESH_FIRST_DEGREE_BALANCE");
        al.setEntityType("Collateral");
        al.setEntityId(col.getId());
        al.setFieldName("FirstDegreeOutstandingBalance");
        al.setOldValue(String.valueOf(priorBal));
        al.setNewValue(String.valueOf(col.getFirstDegreeOutstandingBalance()));
        al.setComments(String.format("Refreshed first-degree balance from ETB %,.2f (as of %s) to ETB %,.2f (as of %s) for %s collateral %s",
                priorBal, priorDate, col.getFirstDegreeOutstandingBalance(), col.getFirstDegreeBalanceAsOfDate(),
                col.isFirstDegreeInternal() ? "internal" : "external", col.getCode()));
        auditLogRepository.save(al);

        // Recalculate downstream exposures and insurance checks
        exposureCalculationService.calculateExposureAndAdequacy(col.getId());

        return col;
    }

    // =========================================================================
    // 4. DETAILED DEGREE RELATIONSHIP RETRIEVAL
    // =========================================================================

    public Map<String, Object> getDegreeDetails(String collateralId) {
        Collateral col = collateralRepository.findById(collateralId)
                .or(() -> collateralRepository.findByCode(collateralId))
                .orElseThrow(() -> new IllegalArgumentException("Collateral not found: " + collateralId));

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("collateralId", col.getId());
        map.put("collateralCode", col.getCode());
        map.put("description", col.getDescription());
        map.put("category", col.getCategory());
        map.put("valuationAmount", col.getValuationAmount());
        map.put("haircut", col.getHaircut());
        map.put("nsv", col.getNsv());
        map.put("collateralRank", col.getCollateralRank());
        map.put("isFirstDegreeInternal", col.isFirstDegreeInternal());
        map.put("firstDegreeCollateralId", col.getFirstDegreeCollateralId());
        map.put("firstDegreeHolderName", col.getFirstDegreeHolderName());
        map.put("firstDegreeFacilityRef", col.getFirstDegreeFacilityRef());
        map.put("firstDegreeOutstandingBalance", col.getFirstDegreeOutstandingBalance());
        map.put("firstDegreeBalanceAsOfDate", col.getFirstDegreeBalanceAsOfDate());
        map.put("registeredMortgageAmount", col.getRegisteredMortgageAmount());
        map.put("mortgageRegistrationNumber", col.getMortgageRegistrationNumber());
        map.put("mortgageRegistrationDate", col.getMortgageRegistrationDate());
        map.put("firstDegreePolicyNumber", col.getFirstDegreePolicyNumber());
        map.put("firstDegreeInsurer", col.getFirstDegreeInsurer());
        map.put("firstDegreePolicyExpiry", col.getFirstDegreePolicyExpiry());
        map.put("bankNotedAsSecondMortgagee", col.isBankNotedAsSecondMortgagee());
        map.put("promotionEligible", col.isPromotionEligible());
        map.put("promotionStatus", col.getPromotionStatus());
        map.put("promotionReason", col.getPromotionReason());
        map.put("promotionFlagDate", col.getPromotionFlagDate());

        // Stale balance calculation for external charges
        boolean isStale = false;
        long daysSinceRefresh = 0;
        if (!col.isFirstDegreeInternal() && col.getFirstDegreeBalanceAsOfDate() != null && !col.getFirstDegreeBalanceAsOfDate().isBlank()) {
            try {
                LocalDate asOf = LocalDate.parse(col.getFirstDegreeBalanceAsOfDate().trim().substring(0, 10));
                daysSinceRefresh = java.time.temporal.ChronoUnit.DAYS.between(asOf, LocalDate.now());
                isStale = (daysSinceRefresh > 90);
            } catch (Exception ignored) {}
        }
        map.put("isBalanceStale", isStale);
        map.put("daysSinceRefresh", daysSinceRefresh);
        map.put("staleThresholdDays", 90);

        // Downstream calculation
        ExposureAdequacySummaryDto exp = exposureCalculationService.calculateExposureAndAdequacy(col.getId());
        map.put("combinedExposure", exp.getCombinedExposure());
        map.put("secondDegreeExposure", exp.getSecondDegreeExposure());
        map.put("exposureWarning", exp.isExposureWarning());
        map.put("exposureWarningMessage", exp.getExposureWarningMessage());
        map.put("requiredInsuranceAmount", exp.getRequiredInsuranceAmount());
        map.put("currentInsuredAmount", exp.getCurrentInsuredAmount());
        map.put("insuranceGap", exp.getInsuranceGap());
        map.put("adequacyStatus", exp.getAdequacyStatus());

        // Supporting evidence documents
        List<OwnershipDocument> docs = ownershipDocumentRepository.findByCollateralId(col.getId());
        map.put("documents", docs);

        // If internal first-degree, fetch parent details
        if (col.getFirstDegreeCollateralId() != null) {
            collateralRepository.findById(col.getFirstDegreeCollateralId())
                    .or(() -> collateralRepository.findByCode(col.getFirstDegreeCollateralId()))
                    .ifPresent(parent -> {
                        Map<String, Object> pMap = new HashMap<>();
                        pMap.put("id", parent.getId());
                        pMap.put("code", parent.getCode());
                        pMap.put("description", parent.getDescription());
                        pMap.put("status", parent.getStatus());
                        pMap.put("valuationAmount", parent.getValuationAmount());
                        map.put("linkedFirstDegreeCollateral", pMap);
                    });
        }

        return map;
    }

    public List<Collateral> getPromotionEligibleCollaterals() {
        return collateralRepository.findAll().stream()
                .filter(c -> "2nd".equalsIgnoreCase(c.getCollateralRank()) && (c.isPromotionEligible() || "ELIGIBLE".equalsIgnoreCase(c.getPromotionStatus())))
                .collect(Collectors.toList());
    }

    /**
     * Finding 39: Scheduled/periodic first-degree balance review & refresh control.
     * For internal 1st-degree collaterals: automatically refreshes balances from live linked CBS facilities.
     * For external 1st-degree collaterals: inspects balance age. If > 90 days, raises warning/escalation
     * and flags the balance as stale.
     */
    public Map<String, Object> runPeriodicFirstDegreeBalanceReview(String triggeredBy) {
        List<Collateral> all2nd = collateralRepository.findAll().stream()
                .filter(c -> "2nd".equalsIgnoreCase(c.getCollateralRank()) && !"Released".equalsIgnoreCase(c.getStatus()) && !"Ended".equalsIgnoreCase(c.getStatus()))
                .toList();

        int internalRefreshed = 0;
        int externalStaleCount = 0;
        int totalReviewed = all2nd.size();
        List<String> staleExternalCollaterals = new ArrayList<>();

        for (Collateral col : all2nd) {
            try {
                if (col.isFirstDegreeInternal()) {
                    refreshFirstDegreeBalance(col.getId(), null, LocalDate.now().toString(), triggeredBy != null ? triggeredBy : "SYSTEM");
                    internalRefreshed++;
                } else {
                    boolean isStale = false;
                    long daysOld = 999;
                    if (col.getFirstDegreeBalanceAsOfDate() == null || col.getFirstDegreeBalanceAsOfDate().isBlank()) {
                        isStale = true;
                    } else {
                        try {
                            LocalDate asOf = LocalDate.parse(col.getFirstDegreeBalanceAsOfDate().substring(0, 10));
                            daysOld = java.time.temporal.ChronoUnit.DAYS.between(asOf, LocalDate.now());
                            if (daysOld > 90) {
                                isStale = true;
                            }
                        } catch (Exception e) {
                            isStale = true;
                        }
                    }

                    if (isStale) {
                        externalStaleCount++;
                        staleExternalCollaterals.add(col.getCode() + " (" + (col.getFirstDegreeHolderName() != null ? col.getFirstDegreeHolderName() : "External") + ", " + daysOld + " days old)");
                        Notification notif = new Notification();
                        notif.setId("notif-stale-1st-" + col.getId() + "-" + System.currentTimeMillis());
                        notif.setChannel("In-App");
                        notif.setRecipient("cro@cims-bank.et");
                        notif.setRecipientName("Credit Risk Officer");
                        notif.setSubject("Stale External 1st-Degree Mortgage Balance: " + col.getCode());
                        notif.setMessageBody(String.format("Action Required: External first-degree mortgage balance on collateral %s (Primary Mortgagee: %s) has not been refreshed for %d days (as of %s). Balance must be confirmed with the primary mortgagee.",
                                col.getCode(), col.getFirstDegreeHolderName() != null ? col.getFirstDegreeHolderName() : "External Bank", daysOld, col.getFirstDegreeBalanceAsOfDate()));
                        notif.setStatus("Pending");
                        notif.setEntityType("Collateral");
                        notif.setEntityId(col.getId());
                        notif.setTargetRole("CRO");
                        notif.setTargetBranch(col.getBranch());
                        notificationRepository.save(notif);
                    }
                }
            } catch (Exception e) {
                log.error("Error in periodic 1st-degree balance review for collateral {}: {}", col.getId(), e.getMessage());
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("totalReviewed", totalReviewed);
        result.put("internalRefreshed", internalRefreshed);
        result.put("externalStaleCount", externalStaleCount);
        result.put("staleExternalCollaterals", staleExternalCollaterals);
        result.put("reviewedAt", LocalDateTime.now().toString());
        return result;
    }
}
