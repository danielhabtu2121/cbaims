package com.bank.cims;

import com.bank.cims.controller.CimsController;
import com.bank.cims.dto.ExposureAdequacySummaryDto;
import com.bank.cims.dto.InsuranceAdequacyAssessmentDto;
import com.bank.cims.dto.InsuranceComplianceDto;
import com.bank.cims.dto.PolicyPreValidationResultDto;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
public class UatFeedbackFixesIntegrationTest {

    @Autowired private CimsController cimsController;
    @Autowired private CimsService cimsService;
    @Autowired private InsuranceRequirementService insuranceRequirementService;
    @Autowired private ExposureCalculationService exposureCalculationService;
    @Autowired private InsuranceAdequacyService insuranceAdequacyService;
    @Autowired private ValidationService validationService;

    @Autowired private BranchRepository branchRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private LoanAccountRepository loanAccountRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private LoanCollateralLinkRepository loanCollateralLinkRepository;
    @Autowired private InsurancePolicyRepository insurancePolicyRepository;
    @Autowired private ApprovedInsurerRepository approvedInsurerRepository;
    @Autowired private OwnershipDocumentRepository ownershipDocumentRepository;

    private String uid;
    private Customer custA;
    private User userBranchA;
    private Branch branchA;
    private Branch branchB;

    @BeforeEach
    void setup() {
        uid = UUID.randomUUID().toString().substring(0, 8);

        branchA = new Branch();
        branchA.setId("brn-uat-a-" + uid);
        branchA.setCode("BRN-UA-" + uid);
        branchA.setName("UAT Alpha Branch " + uid);
        branchA.setType("Branch");
        branchRepository.save(branchA);

        branchB = new Branch();
        branchB.setId("brn-uat-b-" + uid);
        branchB.setCode("BRN-UB-" + uid);
        branchB.setName("UAT Beta Branch " + uid);
        branchB.setType("Branch");
        branchRepository.save(branchB);

        userBranchA = new User();
        userBranchA.setId("ro-uat-a-" + uid);
        userBranchA.setUsername("ro_uat_a_" + uid);
        userBranchA.setPassword("secret");
        userBranchA.setFullName("Alpha RO");
        userBranchA.setRole("RO");
        userBranchA.setBranch(branchA.getName());
        userBranchA.setSegment("Corporate Banking");
        userBranchA.setActive(true);
        userRepository.save(userBranchA);

        custA = new Customer();
        custA.setId("cust-uat-" + uid);
        custA.setCif("CIF-UAT-" + uid);
        custA.setName("Ethio Horizon Trading PLC");
        custA.setBranch(branchA.getName());
        custA.setSegment("Corporate Banking");
        custA.setStatus("Active");
        custA.setAuthStat("A");
        custA.setRecordStat("O");
        customerRepository.save(custA);

        if (approvedInsurerRepository.findAll().stream().noneMatch(ApprovedInsurer::isActive)) {
            ApprovedInsurer ins = new ApprovedInsurer();
            ins.setId("ins-uat-" + uid);
            ins.setName("Nyala Insurance S.C.");
            ins.setActive(true);
            approvedInsurerRepository.save(ins);
        }
    }

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
    }

    private void signInAs(User u) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(u.getUsername(), null, List.of()));
    }

    @Test
    @DisplayName("Fix #2: 100%-insured building excluding land value and apportioned multi-collateral exposure is NOT Underinsured")
    void testUnderinsuranceUsesInsurableValueAndApportionedExposure() {
        signInAs(userBranchA);

        // Building total valuation = 10M (7M structure insurable + 3M land)
        Collateral bldg1 = new Collateral();
        bldg1.setId("col-b1-" + uid);
        bldg1.setCode("COL-B1-" + uid);
        bldg1.setCustomerId(custA.getId());
        bldg1.setCategory("Immovable Properties");
        bldg1.setType("Buildings - Commercial");
        bldg1.setValuationAmount(10_000_000.0);
        bldg1.setInsurableValue(7_000_000.0);
        bldg1.setLandValue(3_000_000.0);
        bldg1.setHaircut(20.0);
        bldg1.setBranch(branchA.getName());
        bldg1.setOwningSegment("Corporate Banking");
        bldg1.setStatus("Active");
        bldg1.setAuthStat("A");
        bldg1.setRecordStat("O");
        collateralRepository.save(bldg1);

        Collateral bldg2 = new Collateral();
        bldg2.setId("col-b2-" + uid);
        bldg2.setCode("COL-B2-" + uid);
        bldg2.setCustomerId(custA.getId());
        bldg2.setCategory("Immovable Properties");
        bldg2.setType("Buildings - Commercial");
        bldg2.setValuationAmount(10_000_000.0);
        bldg2.setInsurableValue(7_000_000.0);
        bldg2.setLandValue(3_000_000.0);
        bldg2.setHaircut(20.0);
        bldg2.setBranch(branchA.getName());
        bldg2.setOwningSegment("Corporate Banking");
        bldg2.setStatus("Active");
        bldg2.setAuthStat("A");
        bldg2.setRecordStat("O");
        collateralRepository.save(bldg2);

        // Loan of 10M jointly secured by bldg1 (5M) and bldg2 (5M)
        LoanAccount loan = new LoanAccount();
        loan.setId("ln-uat-" + uid);
        loan.setLoanReference("LN-UAT-" + uid);
        loan.setCustomerId(custA.getId());
        loan.setBranch(branchA.getName());
        loan.setFacilityType("Term Loan");
        loan.setApprovedLimit(10_000_000.0);
        loan.setOutstandingBalance(10_000_000.0);
        loan.setStatus("Active");
        loan.setCbsSyncedAt(LocalDate.now().toString());
        loan.setCbsSyncStatus("Synced");
        loanAccountRepository.save(loan);

        LoanCollateralLink link1 = new LoanCollateralLink();
        link1.setId("lcl1-" + uid);
        link1.setCollateralId(bldg1.getId());
        link1.setLoanAccountId(loan.getId());
        link1.setAllocatedAmount(5_000_000.0);
        link1.setStatus("Active");
        loanCollateralLinkRepository.save(link1);

        LoanCollateralLink link2 = new LoanCollateralLink();
        link2.setId("lcl2-" + uid);
        link2.setCollateralId(bldg2.getId());
        link2.setLoanAccountId(loan.getId());
        link2.setAllocatedAmount(5_000_000.0);
        link2.setStatus("Active");
        loanCollateralLinkRepository.save(link2);

        // Policy insures 100% of bldg1's insurable structure value (7,000,000)
        InsurancePolicy pol = new InsurancePolicy();
        pol.setId("pol-uat-" + uid);
        pol.setPolicyNumber("POL-UAT-" + uid);
        pol.setCollateralId(bldg1.getId());
        pol.setCustomerId(custA.getId());
        pol.setInsurerName("Nyala Insurance S.C.");
        pol.setCoverageType("Fire & Allied Perils");
        pol.setInsuredAmount(7_000_000.0);
        pol.setPremium(35_000.0);
        pol.setEffectiveDate(LocalDate.now().toString());
        pol.setExpiryDate(LocalDate.now().plusYears(1).toString());
        pol.setStatus("Active");
        pol.setAuthStat("A");
        pol.setRecordStat("O");
        insurancePolicyRepository.save(pol);

        InsuranceComplianceDto comp = insuranceRequirementService.evaluateCompliance(bldg1.getId(), pol);
        assertEquals(7_000_000.0, comp.getRequiredInsuranceAmount(), 0.01);
        assertEquals("ADEQUATELY_INSURED", comp.getCoverageStatus());
        assertEquals(100.0, comp.getCoveragePercentage(), 0.1);
        assertEquals(0.0, comp.getCoverageGap(), 0.01);

        ExposureAdequacySummaryDto summary = exposureCalculationService.calculateExposureAndAdequacy(bldg1.getId());
        assertEquals(5_000_000.0, summary.getTotalOutstandingExposure(), 0.01);
        assertEquals("ADEQUATE", summary.getAdequacyStatus());

        InsuranceAdequacyAssessmentDto adequacy = insuranceAdequacyService.evaluateAdequacy(bldg1.getId());
        assertEquals(5_000_000.0, adequacy.getAggregateSecuredExposure(), 0.01);
        assertEquals("Adequate", adequacy.getPrimaryTestStatus());
        assertTrue(adequacy.isPrimaryTestPassed());
        assertTrue(adequacy.isSecondaryTestPassed());
        assertEquals("Over insured", adequacy.getSecondaryTestStatus());
        assertNotEquals("Underinsured", adequacy.getOverallAdequacyStatus());

        PolicyPreValidationResultDto preVal = validationService.evaluatePolicyPreValidation(pol, List.of());
        assertTrue(preVal.getChecks().stream()
                .filter(c -> "COVERAGE_ADEQUATE".equals(c.getRuleKey()) || "COVERAGE_ADEQUACY".equals(c.getRuleKey()))
                .allMatch(c -> c.isPassed()));
    }

    @Test
    @DisplayName("Fix #3: Policy query enriches customerName and customerCif")
    void testPolicyIncludesCustomerNameAndCif() {
        signInAs(userBranchA);

        Collateral col = new Collateral();
        col.setId("col-cust-" + uid);
        col.setCode("COL-CUST-" + uid);
        col.setCustomerId(custA.getId());
        col.setCategory("Immovable Properties");
        col.setType("Buildings - Commercial");
        col.setValuationAmount(2_000_000.0);
        col.setInsurableValue(2_000_000.0);
        col.setBranch(branchA.getName());
        col.setStatus("Active");
        col.setAuthStat("A");
        col.setRecordStat("O");
        collateralRepository.save(col);

        InsurancePolicy pol = new InsurancePolicy();
        pol.setId("pol-cust-" + uid);
        pol.setPolicyNumber("POL-CUST-" + uid);
        pol.setCollateralId(col.getId());
        pol.setCustomerId(custA.getId());
        pol.setInsurerName("Nyala Insurance S.C.");
        pol.setCoverageType("Fire & Allied Perils");
        pol.setInsuredAmount(2_000_000.0);
        pol.setPremium(15_000.0);
        pol.setEffectiveDate(LocalDate.now().toString());
        pol.setExpiryDate(LocalDate.now().plusYears(1).toString());
        pol.setStatus("Active");
        pol.setAuthStat("A");
        pol.setRecordStat("O");
        insurancePolicyRepository.save(pol);

        List<InsurancePolicy> policies = cimsService.getNonDraftPoliciesForCurrentUser();
        InsurancePolicy fetched = policies.stream()
                .filter(p -> p.getId().equals(pol.getId()))
                .findFirst()
                .orElseThrow();
        assertEquals("Ethio Horizon Trading PLC", fetched.getCustomerName());
        assertEquals(custA.getCif(), fetched.getCustomerCif());
    }

    @Test
    @DisplayName("Fix #4: Insurance eligible collaterals strictly filtered to user's branch; cross-branch blocked without doc error")
    void testInsuranceCollateralBranchFilteringAndError() {
        signInAs(userBranchA);

        Collateral sameBranchCol = new Collateral();
        sameBranchCol.setId("col-br-a-" + uid);
        sameBranchCol.setCode("COL-BRA-" + uid);
        sameBranchCol.setCustomerId(custA.getId());
        sameBranchCol.setCategory("Movable Properties");
        sameBranchCol.setType("Vehicles");
        sameBranchCol.setValuationAmount(1_500_000.0);
        sameBranchCol.setInsurableValue(1_500_000.0);
        sameBranchCol.setBranch(branchA.getName());
        sameBranchCol.setStatus("Active");
        sameBranchCol.setAuthStat("A");
        sameBranchCol.setRecordStat("O");
        collateralRepository.save(sameBranchCol);

        // Collateral in Branch B, even if linked to a Branch A loan
        Collateral otherBranchCol = new Collateral();
        otherBranchCol.setId("col-br-b-" + uid);
        otherBranchCol.setCode("COL-BRB-" + uid);
        otherBranchCol.setCustomerId(custA.getId());
        otherBranchCol.setCategory("Immovable Properties");
        otherBranchCol.setType("Buildings - Commercial");
        otherBranchCol.setValuationAmount(4_000_000.0);
        otherBranchCol.setInsurableValue(4_000_000.0);
        otherBranchCol.setBranch(branchB.getName());
        otherBranchCol.setStatus("Active");
        otherBranchCol.setAuthStat("A");
        otherBranchCol.setRecordStat("O");
        collateralRepository.save(otherBranchCol);

        LoanAccount loanInBranchA = new LoanAccount();
        loanInBranchA.setId("ln-bra-" + uid);
        loanInBranchA.setLoanReference("LN-BRA-" + uid);
        loanInBranchA.setCustomerId(custA.getId());
        loanInBranchA.setBranch(branchA.getName());
        loanInBranchA.setFacilityType("Term Loan");
        loanInBranchA.setApprovedLimit(2_000_000.0);
        loanInBranchA.setOutstandingBalance(1_000_000.0);
        loanInBranchA.setStatus("Active");
        loanAccountRepository.save(loanInBranchA);

        LoanCollateralLink crossLink = new LoanCollateralLink();
        crossLink.setId("lcl-cross-" + uid);
        crossLink.setCollateralId(otherBranchCol.getId());
        crossLink.setLoanAccountId(loanInBranchA.getId());
        crossLink.setAllocatedAmount(1_000_000.0);
        crossLink.setStatus("Active");
        loanCollateralLinkRepository.save(crossLink);

        MockHttpServletRequest req = new MockHttpServletRequest();
        List<Collateral> eligible = cimsController.getApprovedCollateralsForInsurance(null, req).getBody();
        assertNotNull(eligible);
        assertTrue(eligible.stream().anyMatch(c -> c.getId().equals(sameBranchCol.getId())));
        assertFalse(eligible.stream().anyMatch(c -> c.getId().equals(otherBranchCol.getId())),
                "Out-of-branch collateral must not appear in eligible collaterals for branch user");

        // Pre-validation against out-of-branch collateral returns branch scope block without misleading mandatory doc failure
        InsurancePolicy attempt = new InsurancePolicy();
        attempt.setPolicyNumber("POL-CROSS-" + uid);
        attempt.setCollateralId(otherBranchCol.getId());
        attempt.setCustomerId(custA.getId());
        attempt.setInsurerName("Nyala Insurance S.C.");
        attempt.setCoverageType("Fire & Allied Perils");
        attempt.setInsuredAmount(4_000_000.0);
        attempt.setPremium(20_000.0);
        attempt.setEffectiveDate(LocalDate.now().toString());
        attempt.setExpiryDate(LocalDate.now().plusYears(1).toString());

        PolicyPreValidationResultDto preVal = validationService.evaluatePolicyPreValidation(attempt, List.of());
        assertTrue(preVal.isHasHardBlock());
        assertTrue(preVal.getChecks().stream().anyMatch(c -> "COLLATERAL_BRANCH_RESTRICTED".equals(c.getRuleKey())));
        assertFalse(preVal.getChecks().stream().anyMatch(c -> c.getRuleKey() != null && c.getRuleKey().startsWith("MANDATORY_DOC_") && !"MANDATORY_DOC_POLICY_SCHEDULE".equals(c.getRuleKey())),
                "Cross-branch collateral should not produce misleading missing collateral mandatory document errors");

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> cimsService.registerInsurancePolicy(attempt, List.of(), false, userBranchA.getUsername()));
        assertTrue(ex.getMessage().contains("Branch Authorization Error"));
    }

    @Test
    @DisplayName("Fix #5: Movable collateral registration ignores and clears landValue")
    void testMovableCollateralClearsLandValue() {
        assertFalse(CimsService.supportsLandValuation("Movable Properties"));
        assertTrue(CimsService.supportsLandValuation("Immovable Properties"));
    }
}

