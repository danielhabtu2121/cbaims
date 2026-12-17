package com.bank.cims;

import com.bank.cims.controller.CimsController;
import com.bank.cims.controller.DocumentController;
import com.bank.cims.dto.*;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
public class UatRound2FixesIntegrationTest {

    @Autowired private ValidationService validationService;
    @Autowired private CimsService cimsService;
    @Autowired private CollateralFacilityRelationshipService relationshipService;
    @Autowired private InsuranceAdequacyService insuranceAdequacyService;
    @Autowired private WorkflowExecutionService workflowExecutionService;
    @Autowired private ReportExecutionService reportExecutionService;
    @Autowired private Customer360Service customer360Service;
    @Autowired private DashboardService dashboardService;
    @Autowired private CimsController cimsController;
    @Autowired private DocumentController documentController;

    @Autowired private CustomerRepository customerRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private LoanAccountRepository loanAccountRepository;
    @Autowired private LoanCollateralLinkRepository linkRepository;
    @Autowired private InsurancePolicyRepository policyRepository;
    @Autowired private PolicyCollateralLinkRepository policyCollateralLinkRepository;
    @Autowired private OwnershipDocumentRepository documentRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private BusinessSegmentRepository businessSegmentRepository;
    @Autowired private ApprovedInsurerRepository approvedInsurerRepository;
    @Autowired private InsuranceCoverageRuleRepository coverageRuleRepository;
    @Autowired private CimsExceptionRepository cimsExceptionRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;
    @Autowired private ApprovalHierarchyConfigRepository approvalHierarchyConfigRepository;
    @Autowired private MandatoryDocumentRuleRepository mandatoryDocumentRuleRepository;

    private String tag;
    private User makerEast;
    private User checkerEast;
    private User distDirEast;
    private User distDirWest;
    private Customer custEast;
    private LoanAccount loanEast1;
    private LoanAccount loanEast2;
    private Collateral colEast;
    private Collateral colWest;

    @BeforeEach
    void setupFixtures() {
        tag = UUID.randomUUID().toString().substring(0, 6);

        saveBranchIfMissing("BR-EAST-" + tag, "Bole Branch " + tag, "Addis Ababa East");
        saveBranchIfMissing("BR-WEST-" + tag, "Kirkos Branch " + tag, "Addis Ababa West");
        saveSegmentIfMissing("SEG-CORP-" + tag, "Corporate Banking", true);

        if (approvedInsurerRepository.findByNameIgnoreCase("Ethiopian Insurance Corporation").isEmpty()) {
            approvedInsurerRepository.save(new ApprovedInsurer("INS-" + tag, "Ethiopian Insurance Corporation", true));
        }
        if (approvedInsurerRepository.findByNameIgnoreCase("Awash Insurance Company").isEmpty()) {
            approvedInsurerRepository.save(new ApprovedInsurer("INS-AW-" + tag, "Awash Insurance Company", true));
        }
        boolean hasTitleDeedRule = mandatoryDocumentRuleRepository.findAll().stream()
                .anyMatch(r -> r.getDocumentType() != null && r.getDocumentType().toLowerCase().contains("title deed"));
        if (!hasTitleDeedRule) {
            MandatoryDocumentRule rule = new MandatoryDocumentRule();
            rule.setId("MDR-TD-" + tag);
            rule.setCollateralCategory("Immovable Properties");
            rule.setCollateralType("Commercial Building");
            rule.setDocumentType("Title Deed / Property Ownership Certificate");
            rule.setMandatory(true);
            rule.setActive(true);
            mandatoryDocumentRuleRepository.save(rule);
        }

        makerEast = createUser("ro_east_" + tag, "RO", "Bole Branch " + tag, "Addis Ababa East", "Corporate Banking");
        checkerEast = createUser("rm_east_" + tag, "RM", "Bole Branch " + tag, "Addis Ababa East", "Corporate Banking");
        distDirEast = createUser("distdir_east_" + tag, "DISTDIR", "Addis Ababa East District", "Addis Ababa East", "All");
        distDirWest = createUser("distdir_west_" + tag, "DISTDIR", "Addis Ababa West District", "Addis Ababa West", "All");

        custEast = new Customer();
        custEast.setId("CUST-E-" + tag);
        custEast.setCif("CIF-E-" + tag);
        custEast.setName("Dashen Corporate Client " + tag);
        custEast.setCustomerType("Corporate");
        custEast.setSegment("Corporate Banking");
        custEast.setBranch("Bole Branch " + tag);
        custEast.setBankingType("CONVENTIONAL");
        custEast.setStatus("Active");
        custEast.setAuthStat("A");
        custEast.setRecordStat("O");
        customerRepository.save(custEast);

        Customer custWest = new Customer();
        custWest.setId("CUST-W-" + tag);
        custWest.setCif("CIF-W-" + tag);
        custWest.setName("West District Client " + tag);
        custWest.setCustomerType("Corporate");
        custWest.setSegment("Corporate Banking");
        custWest.setBranch("Kirkos Branch " + tag);
        custWest.setBankingType("CONVENTIONAL");
        custWest.setStatus("Active");
        custWest.setAuthStat("A");
        custWest.setRecordStat("O");
        customerRepository.save(custWest);

        loanEast1 = saveLoan("LN-E1-" + tag, custEast.getId(), "Bole Branch " + tag, "Addis Ababa East", 3_000_000.0, 2_000_000.0);
        loanEast2 = saveLoan("LN-E2-" + tag, custEast.getId(), "Bole Branch " + tag, "Addis Ababa East", 3_000_000.0, 1_500_000.0);

        colEast = new Collateral();
        colEast.setId("COL-E-" + tag);
        colEast.setCode("CIMS-E-" + tag);
        colEast.setCustomerId(custEast.getId());
        colEast.setCategory("Immovable Properties");
        colEast.setType("Commercial Building");
        colEast.setOwningSegment("Corporate Banking");
        colEast.setBankingType("CONVENTIONAL");
        colEast.setBranch("Bole Branch " + tag);
        colEast.setDistrict("Addis Ababa East");
        colEast.setStatus("Active");
        colEast.setAuthStat("A");
        colEast.setRecordStat("O");
        colEast.setValuationAmount(8_000_000.0);
        colEast.setLandValue(2_000_000.0);
        colEast.setInsurableValue(6_000_000.0);
        colEast.setHaircut(20.0);
        colEast.setNsv(6_400_000.0);
        colEast.setTitleDeedNumber("TD-" + tag);
        colEast.setLhcNumber("LHC-" + tag);
        collateralRepository.save(colEast);

        colWest = new Collateral();
        colWest.setId("COL-W-" + tag);
        colWest.setCode("CIMS-W-" + tag);
        colWest.setCustomerId(custWest.getId());
        colWest.setCategory("Immovable Properties");
        colWest.setType("Commercial Building");
        colWest.setOwningSegment("Corporate Banking");
        colWest.setBankingType("CONVENTIONAL");
        colWest.setBranch("Kirkos Branch " + tag);
        colWest.setDistrict("Addis Ababa West");
        colWest.setStatus("Active");
        colWest.setAuthStat("A");
        colWest.setRecordStat("O");
        colWest.setValuationAmount(5_000_000.0);
        colWest.setInsurableValue(4_000_000.0);
        colWest.setHaircut(20.0);
        colWest.setNsv(4_000_000.0);
        colWest.setLhcNumber("LHC-W-" + tag);
        collateralRepository.save(colWest);

        // Attach mandatory collateral docs so policy activation validation passes cleanly
        saveDoc("DOC-TD-E-" + tag, "Collateral", colEast.getId(), colEast.getId(),
                "Title Deed Certificate", "Title Deed / Property Ownership Certificate", "deed-east.pdf", null);
        saveDoc("DOC-BP-E-" + tag, "Collateral", colEast.getId(), colEast.getId(),
                "Building Plan", "Approved Building Plan", "plan-east.pdf", null);

        SecurityContextHolder.clearContext();
    }

    private void saveBranchIfMissing(String code, String name, String district) {
        if (branchRepository.findByNameIgnoreCase(name).isEmpty()) {
            Branch b = new Branch();
            b.setId("br-" + UUID.randomUUID().toString().substring(0, 8));
            b.setCode(code);
            b.setName(name);
            b.setParentDistrictId(district);
            b.setCanonicalDistrictId(district);
            b.setActive(true);
            b.setBankingMode("HYBRID");
            branchRepository.save(b);
        }
    }

    private void saveSegmentIfMissing(String id, String name, boolean active) {
        boolean exists = businessSegmentRepository.findAll().stream()
                .anyMatch(s -> s.getName() != null && s.getName().equalsIgnoreCase(name));
        if (!exists) {
            businessSegmentRepository.save(new BusinessSegment(id, name, name, "Corporate", active));
        }
    }

    private LoanAccount saveLoan(String id, String customerId, String branch, String district, double limit, double outBal) {
        LoanAccount l = new LoanAccount();
        l.setId(id);
        l.setLineCode("LC-" + id);
        l.setLoanReference("REF-" + id);
        l.setCustomerId(customerId);
        l.setFacilityType("Term Loan");
        l.setSegment("Corporate Banking");
        l.setBankingType("CONVENTIONAL");
        l.setBranch(branch);
        l.setDistrict(district);
        l.setApprovedLimit(limit);
        l.setOutstandingBalance(outBal);
        l.setAvailableAmount(Math.max(0, limit - outBal));
        l.setStatus("Active");
        l.setLineExpiryDate(LocalDate.now().plusYears(2).toString());
        return loanAccountRepository.save(l);
    }

    private User createUser(String username, String role, String branch, String district, String segment) {
        User u = new User();
        u.setId("usr-" + UUID.randomUUID().toString().substring(0, 8));
        u.setUsername(username);
        u.setFullName("Test " + username);
        u.setEmail(username + "@dashenbank.com");
        u.setPassword("$2a$10$dummyhashfordevelopmenttesting12345678901234567890");
        u.setRole(role);
        u.setBranch(branch);
        u.setDistrict(district);
        u.setSegment(segment);
        u.setBankingType("CONVENTIONAL");
        u.setActive(true);
        return userRepository.save(u);
    }

    private OwnershipDocument saveDoc(String id, String entityType, String entityId, String collateralId,
                                      String name, String type, String fileName, String expiryDate) {
        OwnershipDocument d = new OwnershipDocument();
        d.setId(id);
        d.setEntityType(entityType);
        d.setEntityId(entityId);
        d.setCollateralId(collateralId);
        d.setName(name);
        d.setType(type);
        d.setFileName(fileName);
        d.setFileSize(20480L);
        d.setContentType("application/pdf");
        d.setFileContent("data:application/pdf;base64,JVBERi0xLjQK");
        d.setStatus("Active");
        d.setVerificationStatus("Verified");
        d.setUploadDate(LocalDateTime.now().toString());
        d.setUploadedAt(LocalDateTime.now().toString());
        d.setExpiryDate(expiryDate);
        d.setLatest(true);
        return documentRepository.save(d);
    }

    private void actAs(User u) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        u.getUsername(), null, List.of(new SimpleGrantedAuthority("ROLE_" + u.getRole()))));
    }

    @Test
    @DisplayName("#1: Approved Underinsured Exception from BRMGR stage remains valid at RM stage")
    void testUnderinsuredExceptionPersistsAcrossApprovalStages() {
        InsurancePolicy underPol = new InsurancePolicy();
        underPol.setId("POL-U-" + tag);
        underPol.setPolicyNumber("POL-NUM-U-" + tag);
        underPol.setCollateralId(colEast.getId());
        underPol.setCustomerId(custEast.getId());
        underPol.setInsurerName("Ethiopian Insurance Corporation");
        underPol.setCoverageType("Fire & Allied Perils");
        underPol.setInsuredAmount(3_000_000.0); // Underinsured vs 6,000,000
        underPol.setPremium(15_000.0);
        underPol.setEffectiveDate(LocalDate.now().minusDays(2).toString());
        underPol.setExpiryDate(LocalDate.now().plusYears(1).toString());
        underPol.setStatus("Pending Approval");
        policyRepository.save(underPol);

        // Before exception approval, validation fails
        assertThrows(IllegalArgumentException.class, () -> validationService.validatePolicyForActivation(underPol));

        // Simulate BRMGR approving Underinsured CimsException associated with collateral & policy
        CimsException exc = new CimsException();
        exc.setId("EXC-U-" + tag);
        exc.setExceptionType("Underinsured Collateral");
        exc.setEntityType("Collateral");
        exc.setEntityId(colEast.getId());
        exc.setCollateralId(colEast.getId());
        exc.setPolicyId(underPol.getId());
        exc.setFailedRequirement("Coverage Adequacy Threshold");
        exc.setDescription("Temporary underinsured waiver authorized by BRMGR");
        exc.setStatus("Approved");
        exc.setResolvedBy("brmgr_user");
        exc.setResolvedAt(LocalDateTime.now().toString());
        cimsExceptionRepository.save(exc);

        // RM authorization stage now passes cleanly without repeating underinsured error
        assertTrue(validationService.hasApprovedUnderinsuredException(underPol, colEast));
        assertDoesNotThrow(() -> validationService.validatePolicyForActivation(underPol));
        assertTrue(insuranceAdequacyService.evaluateAdequacy(colEast.getId()).isHasActiveException());
    }

    @Test
    @DisplayName("#2: System automatically sets first facility link Primary and subsequent links Secondary")
    void testAutomaticPrimarySecondaryFacilityLinkage() {
        actAs(makerEast);

        RelationshipRequestDto req1 = new RelationshipRequestDto();
        req1.setCollateralId(colEast.getId());
        req1.setLoanAccountId(loanEast1.getId());
        req1.setAllocatedAmount(1_000_000.0);
        req1.setLinkageType("Secondary"); // Manual hint ignored
        req1.setEffectiveDate(LocalDate.now().toString());
        CollateralFacilityLinkDto link1 = relationshipService.createRelationship(req1, makerEast.getUsername());
        assertEquals("Primary", link1.getLinkageType(), "First live facility link must automatically be Primary");

        RelationshipRequestDto req2 = new RelationshipRequestDto();
        req2.setCollateralId(colEast.getId());
        req2.setLoanAccountId(loanEast2.getId());
        req2.setAllocatedAmount(1_000_000.0);
        req2.setLinkageType("Primary"); // Attempt duplicate Primary
        req2.setEffectiveDate(LocalDate.now().toString());
        CollateralFacilityLinkDto link2 = relationshipService.createRelationship(req2, makerEast.getUsername());
        assertEquals("Secondary", link2.getLinkageType(), "Second facility link must automatically become Secondary");
    }

    @Test
    @DisplayName("#3: Collateral 360 returns attached title deeds, document summaries include fileName/uploadDate, and checklist matches")
    void testCollateral360ReturnsAttachedDocumentsAndMetadata() {
        actAs(makerEast);
        Collateral360Dto dto = cimsService.getCollateral360(colEast.getId());
        assertNotNull(dto.getCollateral());
        assertEquals("TD-" + tag, dto.getCollateral().getTitleDeedNumber());
        assertEquals("LHC-" + tag, dto.getCollateral().getLhcNumber());
        assertFalse(dto.getDocuments().isEmpty(), "Collateral 360 must return attached documents");
        assertTrue(dto.getDocuments().stream().anyMatch(d -> "deed-east.pdf".equals(d.getFileName())));
        assertTrue(dto.getDocuments().stream().allMatch(d -> d.getUploadDate() != null && !d.getUploadDate().isBlank()));
        assertTrue(dto.getDocumentChecklist().stream().anyMatch(item ->
                item.getDocumentType() != null && item.getDocumentType().contains("Title Deed") && item.isSatisfied()));
    }

    @Test
    @DisplayName("#4: Enforces configured Over-Insurance Tolerance on registration and amendment")
    void testOverInsuranceToleranceEnforced() {
        InsuranceCoverageRule rule = new InsuranceCoverageRule();
        rule.setId("RULE-OV-" + tag);
        rule.setCollateralType("Commercial Building");
        rule.setBusinessSegment("Corporate Banking");
        rule.setRequiredCoveragePercentage(100.0);
        rule.setOverInsuranceTolerancePct(10.0);
        rule.setStatus("Active");
        rule.setCreditPolicyApproved(true);
        coverageRuleRepository.save(rule);

        // Max allowed = 6,000,000 * 1.10 = 6,600,000
        InsurancePolicy okPolicy = new InsurancePolicy();
        okPolicy.setId("POL-OK-" + tag);
        okPolicy.setPolicyNumber("POL-NUM-OK-" + tag);
        okPolicy.setCollateralId(colEast.getId());
        okPolicy.setCustomerId(custEast.getId());
        okPolicy.setInsurerName("Ethiopian Insurance Corporation");
        okPolicy.setCoverageType("Fire & Allied Perils");
        okPolicy.setInsuredAmount(6_500_000.0); // Within 10% tolerance
        okPolicy.setPremium(25_000.0);
        okPolicy.setEffectiveDate(LocalDate.now().minusDays(1).toString());
        okPolicy.setExpiryDate(LocalDate.now().plusYears(1).toString());
        assertDoesNotThrow(() -> validationService.validatePolicyForActivation(okPolicy));

        InsurancePolicy excessPolicy = new InsurancePolicy();
        excessPolicy.setId("POL-EX-" + tag);
        excessPolicy.setPolicyNumber("POL-NUM-EX-" + tag);
        excessPolicy.setCollateralId(colEast.getId());
        excessPolicy.setCustomerId(custEast.getId());
        excessPolicy.setInsurerName("Ethiopian Insurance Corporation");
        excessPolicy.setCoverageType("Fire & Allied Perils");
        excessPolicy.setInsuredAmount(7_000_000.0); // > 10% tolerance
        excessPolicy.setPremium(30_000.0);
        excessPolicy.setEffectiveDate(LocalDate.now().minusDays(1).toString());
        excessPolicy.setExpiryDate(LocalDate.now().plusYears(1).toString());

        IllegalArgumentException valEx = assertThrows(IllegalArgumentException.class,
                () -> validationService.validatePolicy(excessPolicy));
        assertTrue(valEx.getMessage().toLowerCase().contains("tolerance"));
        assertThrows(IllegalArgumentException.class,
                () -> validationService.validatePolicyForActivation(excessPolicy));

        PolicyPreValidationResultDto pre = validationService.evaluatePolicyPreValidation(excessPolicy, List.of());
        assertTrue(pre.getChecks().stream().anyMatch(c -> "OVER_INSURANCE_TOLERANCE_EXCEEDED".equals(c.getCode()) && !c.isPassed()));
    }

    @Test
    @DisplayName("#5: District Directors are isolated strictly to their assigned district across lists, search, 360, Customer 360, and reports")
    void testDistrictDirectorIsolationAcrossTwoDistricts() {
        // East District Director
        actAs(distDirEast);
        MockHttpServletRequest reqEast = new MockHttpServletRequest();
        reqEast.setAttribute("authenticatedUser", distDirEast);
        ResponseEntity<Page<Collateral>> pagedEast = cimsController.getPagedCollaterals(0, 50, "CIMS-", null, null, false, reqEast);
        assertTrue(pagedEast.getBody().getContent().stream().anyMatch(c -> colEast.getId().equals(c.getId())));
        assertFalse(pagedEast.getBody().getContent().stream().anyMatch(c -> colWest.getId().equals(c.getId())),
                "East DISTDIR must never see West District collateral");

        IllegalStateException eastEx = assertThrows(IllegalStateException.class, () -> cimsService.getCollateral360(colWest.getId()));
        assertTrue(eastEx.getMessage().toLowerCase().contains("access denied"));
        EnterpriseSearchResponseDto searchEast = dashboardService.performEnterpriseGlobalSearch("CIMS-", distDirEast.getUsername(), null, null, null);
        assertFalse(searchEast.getCollaterals().stream().anyMatch(item -> colWest.getId().equals(item.getId())));

        List<Map<String, Object>> rptEast = reportExecutionService.generateReportData("RPT-01", null, null);
        assertFalse(rptEast.stream().anyMatch(row -> colWest.getId().equals(row.get("collateralId"))));

        // West District Director
        actAs(distDirWest);
        MockHttpServletRequest reqWest = new MockHttpServletRequest();
        reqWest.setAttribute("authenticatedUser", distDirWest);
        ResponseEntity<Page<Collateral>> pagedWest = cimsController.getPagedCollaterals(0, 50, "CIMS-", null, null, false, reqWest);
        assertTrue(pagedWest.getBody().getContent().stream().anyMatch(c -> colWest.getId().equals(c.getId())));
        assertFalse(pagedWest.getBody().getContent().stream().anyMatch(c -> colEast.getId().equals(c.getId())),
                "West DISTDIR must never see East District collateral");
        IllegalStateException westEx = assertThrows(IllegalStateException.class, () -> cimsService.getCollateral360(colEast.getId()));
        assertTrue(westEx.getMessage().toLowerCase().contains("access denied"));
        assertTrue(customer360Service.getCustomer360(custEast.getId()).getCollaterals().isEmpty(),
                "West DISTDIR must not see East Customer 360 collaterals");
    }

    @Test
    @DisplayName("#6 & #7: Policy renewal accepts formatted UI fileSize strings safely and handles renewal with and without documents as JSON")
    void testPolicyRenewalFileSizeDeserializationAndWithoutDocs() {
        actAs(makerEast);
        InsurancePolicy expiredPol = new InsurancePolicy();
        expiredPol.setId("POL-EXP-" + tag);
        expiredPol.setPolicyNumber("POL-NUM-EXP-" + tag);
        expiredPol.setCollateralId(colEast.getId());
        expiredPol.setCustomerId(custEast.getId());
        expiredPol.setInsurerName("Ethiopian Insurance Corporation");
        expiredPol.setCoverageType("Fire & Allied Perils");
        expiredPol.setInsuredAmount(6_000_000.0);
        expiredPol.setPremium(20_000.0);
        expiredPol.setEffectiveDate(LocalDate.now().minusYears(1).minusDays(5).toString());
        expiredPol.setExpiryDate(LocalDate.now().minusDays(2).toString());
        expiredPol.setStatus("Expired");
        expiredPol.setAuthStat("A");
        expiredPol.setRecordStat("O");
        policyRepository.save(expiredPol);

        // Case A: With document containing formatted "0.37 MB" fileSize (Issue #6)
        Map<String, Object> docWithFormattedSize = new LinkedHashMap<>();
        docWithFormattedSize.put("name", "Renewal Schedule");
        docWithFormattedSize.put("type", "Policy Renewal Schedule");
        docWithFormattedSize.put("fileName", "renewal.pdf");
        docWithFormattedSize.put("fileSize", "0.37 MB");
        docWithFormattedSize.put("fileContent", "data:application/pdf;base64,JVBERi0xLjQK");

        Map<String, Object> payloadWithDoc = new LinkedHashMap<>();
        payloadWithDoc.put("policyNumber", "POL-REN-A-" + tag);
        payloadWithDoc.put("newAmount", 6_000_000.0);
        payloadWithDoc.put("newPremium", 22_000.0);
        payloadWithDoc.put("newExpiryDate", LocalDate.now().plusYears(1).toString());
        payloadWithDoc.put("documents", List.of(docWithFormattedSize));

        ResponseEntity<Map<String, Object>> respWithDoc = cimsController.renewPolicyPath(
                expiredPol.getId(), payloadWithDoc, null, null, null, makerEast.getUsername());
        assertEquals(200, respWithDoc.getStatusCode().value());
        assertEquals(Boolean.TRUE, respWithDoc.getBody().get("success"));

        // Case B: Expired policy renewal without documents returns structured JSON (Issue #7)
        InsurancePolicy expiredPol2 = new InsurancePolicy();
        expiredPol2.setId("POL-EXP2-" + tag);
        expiredPol2.setPolicyNumber("POL-NUM-EXP2-" + tag);
        expiredPol2.setCollateralId(colEast.getId());
        expiredPol2.setCustomerId(custEast.getId());
        expiredPol2.setInsurerName("Awash Insurance Company");
        expiredPol2.setCoverageType("Fire & Allied Perils");
        expiredPol2.setInsuredAmount(6_000_000.0);
        expiredPol2.setPremium(20_000.0);
        expiredPol2.setEffectiveDate(LocalDate.now().minusYears(1).minusDays(5).toString());
        expiredPol2.setExpiryDate(LocalDate.now().minusDays(2).toString());
        expiredPol2.setStatus("Expired");
        expiredPol2.setAuthStat("A");
        expiredPol2.setRecordStat("O");
        policyRepository.save(expiredPol2);

        Map<String, Object> payloadNoDocs = new LinkedHashMap<>();
        payloadNoDocs.put("policyNumber", "POL-REN-B-" + tag);
        payloadNoDocs.put("newAmount", 6_000_000.0);
        payloadNoDocs.put("newPremium", 22_000.0);
        payloadNoDocs.put("newExpiryDate", LocalDate.now().plusYears(1).toString());
        ResponseEntity<Map<String, Object>> respNoDocs = cimsController.renewPolicyPath(
                expiredPol2.getId(), payloadNoDocs, null, null, null, makerEast.getUsername());
        assertEquals(200, respNoDocs.getStatusCode().value());
        assertEquals(Boolean.TRUE, respNoDocs.getBody().get("success"));
    }

    @Test
    @DisplayName("#8: DMS excludes expired documents from active search while preserving today-expiring and Expired view access")
    void testDmsExcludesExpiredDocumentsFromActiveSearch() {
        actAs(makerEast);
        saveDoc("DOC-EXP-OLD-" + tag, "Collateral", colEast.getId(), colEast.getId(),
                "ExpiredDoc " + tag, "Valuation Report", "expired.pdf", LocalDate.now().minusDays(1).toString());
        saveDoc("DOC-EXP-TODAY-" + tag, "Collateral", colEast.getId(), colEast.getId(),
                "TodayDoc " + tag, "Valuation Report", "today.pdf", LocalDate.now().toString());
        saveDoc("DOC-EXP-FUT-" + tag, "Collateral", colEast.getId(), colEast.getId(),
                "FutureDoc " + tag, "Valuation Report", "future.pdf", LocalDate.now().plusDays(30).toString());

        ResponseEntity<List<OwnershipDocument>> activeSearch = documentController.searchDocuments(
                null, null, null, colEast.getId(), null, null, null, null, null, null, null,
                null, null, null, null, null);
        List<String> activeIds = activeSearch.getBody().stream().map(OwnershipDocument::getId).toList();
        assertFalse(activeIds.contains("DOC-EXP-OLD-" + tag), "Expired document must be excluded from active DMS search");
        assertTrue(activeIds.contains("DOC-EXP-TODAY-" + tag), "Document expiring today must still be active");
        assertTrue(activeIds.contains("DOC-EXP-FUT-" + tag), "Future-dated document must be returned");

        ResponseEntity<List<OwnershipDocument>> expiredView = documentController.searchDocuments(
                null, null, null, colEast.getId(), null, null, null, null, null, null, null,
                null, "Expired", null, null, null);
        assertTrue(expiredView.getBody().stream().anyMatch(d -> ("DOC-EXP-OLD-" + tag).equals(d.getId())),
                "Expired document must remain accessible in Expired view");
    }

    @Test
    @DisplayName("#9 & #10: Policy Amendment applies only after checker approval and Policy Cancellation cleans links and coverage")
    void testPolicyAmendmentAndCancellationWorkflows() throws Exception {
        InsurancePolicy activePol = new InsurancePolicy();
        activePol.setId("POL-ACT-" + tag);
        activePol.setPolicyNumber("POL-NUM-ACT-" + tag);
        activePol.setCollateralId(colEast.getId());
        activePol.setCustomerId(custEast.getId());
        activePol.setInsurerName("Ethiopian Insurance Corporation");
        activePol.setCoverageType("Fire & Allied Perils");
        activePol.setInsuredAmount(6_000_000.0);
        activePol.setPremium(24_000.0);
        activePol.setEffectiveDate(LocalDate.now().minusDays(10).toString());
        activePol.setExpiryDate(LocalDate.now().plusYears(1).toString());
        activePol.setStatus("Active");
        activePol.setAuthStat("A");
        activePol.setRecordStat("O");
        policyRepository.save(activePol);

        PolicyCollateralLink pcl = new PolicyCollateralLink();
        pcl.setId("PCL-" + tag);
        pcl.setPolicyId(activePol.getId());
        pcl.setCollateralId(colEast.getId());
        pcl.setAllocatedInsuredAmount(6_000_000.0);
        pcl.setStatus("Active");
        policyCollateralLinkRepository.save(pcl);

        // #9: Maker amends with multiline reason containing quotes & backslashes
        actAs(makerEast);
        InsurancePolicy patch = new InsurancePolicy();
        patch.setInsuredAmount(6_400_000.0);
        patch.setPremium(26_000.0);
        Map<String, Object> amendResp = cimsService.amendPolicy(
                activePol.getId(), patch, "Revised valuation\nRef \"A\" \\ 2026", makerEast.getUsername());
        assertEquals(Boolean.TRUE, amendResp.get("success"));
        InsurancePolicy pendingPol = policyRepository.findById(activePol.getId()).orElseThrow();
        assertEquals(6_000_000.0, pendingPol.getInsuredAmount(), 0.01, "Live insured amount must not change before checker approval");

        // Advance/approve workflow stages as Checker
        String amendTaskId = (String) amendResp.get("workflowTaskId");
        approveAllPendingStages(amendTaskId, "Approved\nChecked \"ok\"");

        InsurancePolicy amendedPol = policyRepository.findById(activePol.getId()).orElseThrow();
        assertEquals("Active", amendedPol.getStatus());
        assertEquals(6_400_000.0, amendedPol.getInsuredAmount(), 0.01);
        assertEquals(2, amendedPol.getVersion());
        // History JSON must parse validly without JSON.parse error
        new ObjectMapper().readTree(amendedPol.getHistoryJson());

        // #10: Maker cancels policy and checker authorizes cancellation
        actAs(makerEast);
        ResponseEntity<Map<String, Object>> cancelResp = cimsController.cancelPolicy(
                activePol.getId(), Map.of("reason", "Facility settled and policy cancelled"), null, makerEast.getUsername());
        assertEquals(200, cancelResp.getStatusCode().value());
        assertEquals(Boolean.TRUE, cancelResp.getBody().get("success"));
        String cancelTaskId = (String) cancelResp.getBody().get("workflowTaskId");

        // Concurrent cancel attempt returns structured 400 JSON instead of unhandled 500
        ResponseEntity<Map<String, Object>> duplicateCancel = cimsController.cancelPolicy(
                activePol.getId(), Map.of("reason", "Duplicate"), null, makerEast.getUsername());
        assertEquals(400, duplicateCancel.getStatusCode().value());
        assertEquals(Boolean.FALSE, duplicateCancel.getBody().get("success"));

        approveAllPendingStages(cancelTaskId, "Confirmed policy cancellation");

        InsurancePolicy cancelledPol = policyRepository.findById(activePol.getId()).orElseThrow();
        assertEquals("Cancelled", cancelledPol.getStatus());
        PolicyCollateralLink cancelledLink = policyCollateralLinkRepository.findById(pcl.getId()).orElseThrow();
        assertEquals("Cancelled", cancelledLink.getStatus());
        assertEquals("Uninsured", insuranceAdequacyService.evaluateAdequacy(colEast.getId()).getOverallAdequacyStatus());
    }

    @Test
    @DisplayName("#11: Corporate segment resolves active Corporate Banking canonical segment while blocking genuinely inactive segments")
    void testCorporateSegmentCanonicalValidation() {
        Collateral corpCol = new Collateral();
        corpCol.setId("COL-CORP-" + tag);
        corpCol.setCode("CIMS-CORP-" + tag);
        corpCol.setOwningSegment("Corporate");
        corpCol.setBankingType("CONVENTIONAL");
        corpCol.setCategory("Immovable Properties");
        corpCol.setCurrency("ETB");
        corpCol.setValuationAmount(1_000_000.0);

        assertDoesNotThrow(() -> validationService.resolveAndValidateActiveBusinessSegment(corpCol));
        assertEquals("Corporate Banking", corpCol.getOwningSegment());

        saveSegmentIfMissing("SEG-INACTIVE-" + tag, "Inactive Niche Segment " + tag, false);
        Collateral badCol = new Collateral();
        badCol.setOwningSegment("Inactive Niche Segment " + tag);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> validationService.resolveAndValidateActiveBusinessSegment(badCol));
        assertTrue(ex.getMessage().toLowerCase().contains("inactive business segment"));
    }

    @Test
    @DisplayName("#12: DMS active document search strictly excludes expired documents across ISO, slash, and expired-policy links")
    void testDmsActiveSearchStrictlyExcludesExpiredIncludingSlashAndPolicyExpiry() {
        // Seed active vs expired documents with DB status="Active"
        OwnershipDocument validDoc = saveDoc("DOC-VAL-" + tag, "Collateral", colEast.getId(), colEast.getId(),
                "Current Valuation Report", "Valuation Report", "val-current.pdf", LocalDate.now().plusYears(1).toString());
        OwnershipDocument isoExpired = saveDoc("DOC-EXP-ISO-" + tag, "Collateral", colEast.getId(), colEast.getId(),
                "Old ISO Expired Doc", "Valuation Report", "old-iso.pdf", LocalDate.now().minusDays(10).toString());
        OwnershipDocument slashYmdExpired = saveDoc("DOC-EXP-SYMD-" + tag, "Collateral", colEast.getId(), colEast.getId(),
                "Old Slash YMD Expired Doc", "Valuation Report", "old-symd.pdf", "2025/06/15");
        OwnershipDocument slashDmyExpired = saveDoc("DOC-EXP-SDMY-" + tag, "Collateral", colEast.getId(), colEast.getId(),
                "Old Slash DMY Expired Doc", "Valuation Report", "old-sdmy.pdf", "15/06/2025");

        InsurancePolicy expiredPol = new InsurancePolicy();
        expiredPol.setId("POL-EXP-DOC-" + tag);
        expiredPol.setPolicyNumber("PN-EXP-DOC-" + tag);
        expiredPol.setCollateralId(colEast.getId());
        expiredPol.setCustomerId(custEast.getId());
        expiredPol.setInsurerName("Ethiopian Insurance Corporation");
        expiredPol.setCoverageType("Fire & Allied Perils");
        expiredPol.setInsuredAmount(6_000_000.0);
        expiredPol.setPremium(20_000.0);
        expiredPol.setEffectiveDate(LocalDate.now().minusYears(2).toString());
        expiredPol.setExpiryDate(LocalDate.now().minusMonths(2).toString());
        expiredPol.setStatus("Expired");
        policyRepository.save(expiredPol);

        OwnershipDocument expiredPolDocNoDate = saveDoc("DOC-EXP-POL-" + tag, "Insurance Policy", expiredPol.getId(), colEast.getId(),
                "Expired Policy Cover Note", "Insurance Policy Schedule", "exp-pol.pdf", null);

        actAs(makerEast);
        ResponseEntity<List<OwnershipDocument>> searchActive = documentController.searchDocuments(
                null, null, null, colEast.getId(), null, null, null,
                null, null, null, null, null, "Active", null, null, false);
        assertEquals(200, searchActive.getStatusCode().value());
        Set<String> activeSearchIds = new HashSet<>();
        searchActive.getBody().forEach(d -> activeSearchIds.add(d.getId()));
        assertTrue(activeSearchIds.contains(validDoc.getId()), "Active unexpired doc must appear");
        assertFalse(activeSearchIds.contains(isoExpired.getId()), "ISO expired doc must not appear in Active search");
        assertFalse(activeSearchIds.contains(slashYmdExpired.getId()), "YYYY/MM/DD expired doc must not appear in Active search");
        assertFalse(activeSearchIds.contains(slashDmyExpired.getId()), "DD/MM/YYYY expired doc must not appear in Active search");
        assertFalse(activeSearchIds.contains(expiredPolDocNoDate.getId()), "Doc of expired policy must not appear in Active search");

        ResponseEntity<List<OwnershipDocument>> getActive = documentController.getDocuments(
                null, null, "Verified", true, false);
        Set<String> verifiedGetIds = new HashSet<>();
        getActive.getBody().forEach(d -> verifiedGetIds.add(d.getId()));
        assertTrue(verifiedGetIds.contains(validDoc.getId()));
        assertFalse(verifiedGetIds.contains(isoExpired.getId()));
        assertFalse(verifiedGetIds.contains(slashYmdExpired.getId()));
        assertFalse(verifiedGetIds.contains(slashDmyExpired.getId()));

        ResponseEntity<List<OwnershipDocument>> searchExpired = documentController.searchDocuments(
                null, null, null, colEast.getId(), null, null, null,
                null, null, null, null, null, "Expired", null, null, null);
        Set<String> expiredIds = new HashSet<>();
        searchExpired.getBody().forEach(d -> expiredIds.add(d.getId()));
        assertTrue(expiredIds.contains(isoExpired.getId()));
        assertTrue(expiredIds.contains(slashYmdExpired.getId()));
        assertTrue(expiredIds.contains(slashDmyExpired.getId()));
        assertTrue(expiredIds.contains(expiredPolDocNoDate.getId()));
    }

    @Test
    @DisplayName("#13: Policy endorsement, reopen, return/reject restoration, and multi-collateral renewal preserve integrity")
    void testPolicyEndorsementReopenReturnRejectAndMultiCollateralRenewal() {
        Collateral colEast2 = new Collateral();
        colEast2.setId("COL-E2-" + tag);
        colEast2.setCode("CIMS-E2-" + tag);
        colEast2.setCustomerId(custEast.getId());
        colEast2.setCategory("Immovable Properties");
        colEast2.setType("Commercial Building");
        colEast2.setOwningSegment("Corporate Banking");
        colEast2.setBankingType("CONVENTIONAL");
        colEast2.setBranch("Bole Branch " + tag);
        colEast2.setDistrict("Addis Ababa East");
        colEast2.setStatus("Active");
        colEast2.setAuthStat("A");
        colEast2.setRecordStat("O");
        colEast2.setValuationAmount(5_000_000.0);
        colEast2.setInsurableValue(4_000_000.0);
        colEast2.setHaircut(20.0);
        colEast2.setNsv(4_000_000.0);
        collateralRepository.save(colEast2);

        InsurancePolicy multiPol = new InsurancePolicy();
        multiPol.setId("POL-MULTI-" + tag);
        multiPol.setPolicyNumber("PN-MULTI-" + tag);
        multiPol.setCollateralId(colEast.getId());
        multiPol.setCustomerId(custEast.getId());
        multiPol.setInsurerName("Ethiopian Insurance Corporation");
        multiPol.setCoverageType("Fire & Allied Perils");
        multiPol.setInsuredAmount(10_000_000.0);
        multiPol.setPremium(35_000.0);
        multiPol.setEffectiveDate(LocalDate.now().toString());
        multiPol.setExpiryDate(LocalDate.now().plusYears(1).toString());
        PolicyCollateralLink alloc1 = new PolicyCollateralLink();
        alloc1.setCollateralId(colEast.getId());
        alloc1.setAllocatedInsuredAmount(6_000_000.0);
        PolicyCollateralLink alloc2 = new PolicyCollateralLink();
        alloc2.setCollateralId(colEast2.getId());
        alloc2.setAllocatedInsuredAmount(4_000_000.0);
        multiPol.setCollateralAllocations(List.of(alloc1, alloc2));

        saveDoc("DOC-POL-SCHED-M-" + tag, "Insurance Policy", multiPol.getId(), colEast.getId(),
                "Master Policy Schedule", "Insurance Policy Schedule", "master-sched.pdf", LocalDate.now().plusYears(1).toString());

        actAs(makerEast);
        Map<String, Object> regRes = cimsService.registerInsurancePolicy(multiPol, null, false, makerEast.getUsername());
        approveAllPendingStages((String) regRes.get("workflowTaskId"), "Approve multi-collateral policy");

        // 1. Endorsement keeps live policy Active while pending, and rejecting endorsement restores Active without incrementing count
        actAs(makerEast);
        Map<String, Object> endRes = cimsService.endorsePolicy(multiPol.getId(), "END-REJ-" + tag,
                "Test endorsement rejection", LocalDate.now().toString(), null, null, makerEast.getUsername());
        InsurancePolicy whileEndPending = policyRepository.findById(multiPol.getId()).orElseThrow();
        assertEquals("Active", whileEndPending.getStatus(), "Active policy must stay Active while endorsement is under review");
        assertEquals(0, whileEndPending.getEndorsementCount(), "Endorsement count must remain 0 until approved");

        actAs(checkerEast);
        workflowExecutionService.rejectWorkflowTask((String) endRes.get("workflowTaskId"), checkerEast.getUsername(), "RM", "Rejected endorsement");
        InsurancePolicy afterEndRej = policyRepository.findById(multiPol.getId()).orElseThrow();
        assertEquals("Active", afterEndRej.getStatus(), "Rejected endorsement must leave policy Active");
        assertEquals("A", afterEndRej.getAuthStat());
        assertEquals(0, afterEndRej.getEndorsementCount());

        // 2. Returning an amendment preserves Active status instead of turning policy into Draft
        actAs(makerEast);
        InsurancePolicy amdReq = new InsurancePolicy();
        amdReq.setInsuredAmount(10_500_000.0);
        amdReq.setPremium(36_000.0);
        Map<String, Object> amdRes = cimsService.amendPolicy(multiPol.getId(), amdReq, "Minor adjustment", makerEast.getUsername());
        actAs(checkerEast);
        workflowExecutionService.returnWorkflowTask((String) amdRes.get("workflowTaskId"), checkerEast.getUsername(), "RM", "Please clarify clause");
        InsurancePolicy afterAmdReturn = policyRepository.findById(multiPol.getId()).orElseThrow();
        assertEquals("Active", afterAmdReturn.getStatus(), "Returned amendment must restore Active status, not Draft");
        assertEquals("A", afterAmdReturn.getAuthStat());

        // 3. Rejecting Reopen restores Closed status instead of Rejected
        actAs(makerEast);
        Map<String, Object> closeRes = cimsService.closePolicy(multiPol.getId(), "Temporary close", makerEast.getUsername());
        approveAllPendingStages((String) closeRes.get("workflowTaskId"), "Approve closure");
        assertEquals("Closed", policyRepository.findById(multiPol.getId()).orElseThrow().getStatus());

        actAs(makerEast);
        Map<String, Object> reopenReq = cimsService.reopenPolicy(multiPol.getId(), "Reopen attempt", makerEast.getUsername());
        actAs(checkerEast);
        workflowExecutionService.rejectWorkflowTask((String) reopenReq.get("workflowTaskId"), checkerEast.getUsername(), "RM", "Not authorized yet");
        InsurancePolicy afterReopenReject = policyRepository.findById(multiPol.getId()).orElseThrow();
        assertEquals("Closed", afterReopenReject.getStatus(), "Rejected reopen must restore Closed status");
        assertEquals("A", afterReopenReject.getAuthStat());

        // Approve reopen back to Active so we can test multi-collateral renewal
        actAs(makerEast);
        Map<String, Object> reopenOk = cimsService.reopenPolicy(multiPol.getId(), "Authorized reopen", makerEast.getUsername());
        approveAllPendingStages((String) reopenOk.get("workflowTaskId"), "Approve reopen");
        assertEquals("Active", policyRepository.findById(multiPol.getId()).orElseThrow().getStatus());

        // 4. Rejecting a renewal clears PENDING_RENEWAL on predecessor; approving renewal preserves both collateral allocations!
        actAs(makerEast);
        InsurancePolicy renBad = new InsurancePolicy();
        renBad.setPolicyNumber("PN-MULTI-REN-BAD-" + tag);
        renBad.setInsuredAmount(10_000_000.0);
        renBad.setPremium(35_000.0);
        renBad.setExpiryDate(LocalDate.now().plusYears(2).toString());
        Map<String, Object> renBadRes = cimsService.renewPolicy(multiPol.getId(), renBad, makerEast.getUsername());
        actAs(checkerEast);
        workflowExecutionService.rejectWorkflowTask((String) renBadRes.get("workflowTaskId"), checkerEast.getUsername(), "RM", "Wrong policy number");
        assertEquals("NONE", policyRepository.findById(multiPol.getId()).orElseThrow().getRenewalCaseStatus());

        actAs(makerEast);
        InsurancePolicy renGood = new InsurancePolicy();
        renGood.setPolicyNumber("PN-MULTI-REN-OK-" + tag);
        renGood.setInsuredAmount(12_000_000.0);
        renGood.setPremium(40_000.0);
        renGood.setExpiryDate(LocalDate.now().plusYears(2).toString());
        Map<String, Object> renGoodRes = cimsService.renewPolicy(multiPol.getId(), renGood, makerEast.getUsername());
        String newPolId = (String) renGoodRes.get("newPolicyId");
        approveAllPendingStages((String) renGoodRes.get("workflowTaskId"), "Approve multi-collateral renewal");

        List<PolicyCollateralLink> newAllocs = policyCollateralLinkRepository.findByPolicyId(newPolId);
        assertEquals(2, newAllocs.size(), "Renewed policy must preserve all covered collateral allocations");
        double totalNewAlloc = newAllocs.stream().mapToDouble(PolicyCollateralLink::getAllocatedInsuredAmount).sum();
        assertEquals(12_000_000.0, totalNewAlloc, 0.01, "Scaled multi-collateral allocations must match new insured amount");
    }

    private void approveAllPendingStages(String taskId, String comments) {
        for (int i = 0; i < 5; i++) {
            WorkflowTask task = workflowTaskRepository.findById(taskId).orElseThrow();
            if (!"Pending".equalsIgnoreCase(task.getStatus())) break;
            String roleToken = task.getCandidateRole() != null ? task.getCandidateRole().split(",")[0].trim() : "RM";
            User tempApprover = createUser("chk_" + i + "_" + UUID.randomUUID().toString().substring(0, 5),
                    roleToken, "Bole Branch " + tag, "Addis Ababa East", "Corporate Banking");
            actAs(tempApprover);
            workflowExecutionService.approveWorkflowTask(taskId, tempApprover.getUsername(), tempApprover.getRole(), comments);
        }
    }
}
