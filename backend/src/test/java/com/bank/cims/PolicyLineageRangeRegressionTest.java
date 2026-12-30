package com.bank.cims;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.ValidationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
public class PolicyLineageRangeRegressionTest {

    @Autowired private ValidationService validationService;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private InsurancePolicyRepository insurancePolicyRepository;
    @Autowired private InsuranceCoverageRuleRepository coverageRuleRepository;
    @Autowired private PolicyCollateralLinkRepository policyCollateralLinkRepository;

    private String tag;
    private Collateral col;
    private LocalDate eff;
    private LocalDate exp;

    @BeforeEach
    void setup() {
        tag = UUID.randomUUID().toString().substring(0, 6);
        eff = LocalDate.now().plusDays(1);
        exp = eff.plusDays(360);

        col = new Collateral();
        col.setId("col-lin-" + tag);
        col.setCode("COLLIN" + tag);
        col.setCategory("Immovable Properties");
        col.setType("Buildings - Commercial");
        col.setOwningSegment("Corporate Banking");
        col.setBranch("Bole Special Branch");
        col.setCurrency("ETB");
        col.setValuationAmount(22_500_000.0);
        col.setInsurableValue(22_500_000.0);
        col.setStatus("Active");
        col.setAuthStat("A");
        col.setRecordStat("O");
        collateralRepository.save(col);

        InsuranceCoverageRule rule = new InsuranceCoverageRule();
        rule.setId("rule-lin-" + tag);
        rule.setCollateralType("Buildings - Commercial");
        rule.setBusinessSegment("Corporate Banking");
        rule.setRequiredCoveragePercentage(100.0);
        rule.setOverInsuranceTolerancePct(10.0);
        rule.setStatus("Active");
        coverageRuleRepository.save(rule);
    }

    private InsurancePolicy savePolicy(String id, String num, double amt, String status,
                                       LocalDate start, LocalDate end,
                                       String prevId, String renewedFromId, String replacesId, String replacedById) {
        InsurancePolicy p = new InsurancePolicy();
        p.setId(id);
        p.setPolicyNumber(num);
        p.setCollateralId(col.getId());
        p.setInsurerName("Ethiopian Insurance Corporation");
        p.setCoverageType("Fire & Lightning");
        p.setInsuredAmount(amt);
        p.setPremium(95_000.0);
        p.setEffectiveDate(start.toString());
        p.setExpiryDate(end.toString());
        p.setStatus(status);
        p.setAuthStat("Active".equals(status) ? "A" : "U");
        p.setRecordStat("Active".equals(status) ? "O" : "U");
        p.setPreviousPolicyId(prevId);
        p.setRenewedFromPolicyId(renewedFromId);
        p.setReplacesPolicyId(replacesId);
        p.setReplacedByPolicyId(replacedById);
        InsurancePolicy saved = insurancePolicyRepository.save(p);

        PolicyCollateralLink link = new PolicyCollateralLink();
        link.setId("pcl-" + id);
        link.setPolicyId(saved.getId());
        link.setCollateralId(col.getId());
        link.setAllocatedInsuredAmount(amt);
        link.setAllocationPct(100.0);
        link.setBranch(col.getBranch());
        link.setStatus("Active");
        policyCollateralLinkRepository.save(link);
        return saved;
    }

    @Test
    @DisplayName("Renewing base policy excludes active child replacement pointing to it (bidirectional lineage)")
    void renewExcludesChildReplacementOnOverlappingDates() {
        InsurancePolicy basePol = savePolicy("pol-base-" + tag, "POL-BASE-" + tag, 22_500_000.0,
                "Active", eff.minusDays(30), exp.minusDays(30), null, null, null, null);

        // Child replacement still Active on overlapping dates pointing UP to basePol
        savePolicy("pol-rep-" + tag, "POL-REP-" + tag, 25_000_000.0,
                "Active", eff.minusDays(10), exp.minusDays(10),
                basePol.getId(), null, basePol.getId(), null);

        InsurancePolicy renewal = new InsurancePolicy();
        renewal.setId("pol-ren-" + tag);
        renewal.setPolicyNumber("POL-REN-" + tag);
        renewal.setCollateralId(col.getId());
        renewal.setInsurerName("Ethiopian Insurance Corporation");
        renewal.setCoverageType("Fire & Lightning");
        renewal.setInsuredAmount(22_500_000.0);
        renewal.setPremium(95_000.0);
        renewal.setEffectiveDate(eff.toString());
        renewal.setExpiryDate(exp.toString());
        renewal.setRenewedFromPolicyId(basePol.getId());
        renewal.setPreviousPolicyId(basePol.getId());

        assertDoesNotThrow(() -> validationService.validatePolicy(renewal),
                "Renewal of a policy inside the same replacement chain must not double-count child replacement");
    }

    @Test
    @DisplayName("Amending a policy excludes its lineage and ignores unrelated Pending Approval submissions")
    void amendExcludesLineageAndPendingInFlight() {
        InsurancePolicy oldPol = savePolicy("pol-old-" + tag, "POL-OLD-" + tag, 22_500_000.0,
                "Active", eff.minusDays(30), exp.minusDays(30), null, null, null, null);
        InsurancePolicy currentPol = savePolicy("pol-cur-" + tag, "POL-CUR-" + tag, 22_500_000.0,
                "Active", eff, exp, oldPol.getId(), oldPol.getId(), null, null);

        // Unrelated Pending Approval submission on the same collateral (distinct insurer/dates so it
        // exercises pending over-insurance exclusion rather than exact duplicate detection)
        InsurancePolicy pend = savePolicy("pol-pend-" + tag, "POL-PEND-" + tag, 22_500_000.0,
                "Pending Approval", eff.plusDays(2), exp.plusDays(2), null, null, null, null);
        pend.setInsurerName("Nyala Insurance S.C.");
        insurancePolicyRepository.save(pend);

        assertDoesNotThrow(() -> validationService.validatePolicyForAmendment(currentPol));
    }

    @Test
    @DisplayName("Genuinely independent overlapping Active policy still blocks over-insurance")
    void independentOverlappingActivePolicyStillBlocks() {
        savePolicy("pol-ind-" + tag, "POL-IND-" + tag, 22_500_000.0,
                "Active", eff, exp, null, null, null, null);

        InsurancePolicy second = new InsurancePolicy();
        second.setId("pol-sec-" + tag);
        second.setPolicyNumber("POL-SEC-" + tag);
        second.setCollateralId(col.getId());
        second.setInsurerName("Ethiopian Insurance Corporation");
        second.setCoverageType("Fire & Lightning");
        second.setInsuredAmount(22_500_000.0);
        second.setPremium(95_000.0);
        second.setEffectiveDate(eff.plusDays(10).toString());
        second.setExpiryDate(exp.toString());

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> validationService.validatePolicy(second));
        assertTrue(ex.getMessage().contains("Over-insurance"), ex.getMessage());
        assertTrue(ex.getMessage().contains("POL-IND-" + tag), ex.getMessage());
    }

    @Test
    @DisplayName("Adjacent boundary renewal starting on existing policy expiry date succeeds")
    void adjacentBoundaryRenewalSucceeds() {
        savePolicy("pol-seq-" + tag, "POL-SEQ-" + tag, 22_500_000.0,
                "Active", eff.minusDays(360), eff, null, null, null, null);

        InsurancePolicy nextTerm = new InsurancePolicy();
        nextTerm.setId("pol-nxt-" + tag);
        nextTerm.setPolicyNumber("POL-NXT-" + tag);
        nextTerm.setCollateralId(col.getId());
        nextTerm.setInsurerName("Ethiopian Insurance Corporation");
        nextTerm.setCoverageType("Fire & Lightning");
        nextTerm.setInsuredAmount(22_500_000.0);
        nextTerm.setPremium(95_000.0);
        nextTerm.setEffectiveDate(eff.toString());
        nextTerm.setExpiryDate(exp.toString());

        assertDoesNotThrow(() -> validationService.validatePolicy(nextTerm));
    }
}
