package com.bank.cims;

import com.bank.cims.controller.CimsController;
import com.bank.cims.controller.WorkflowController;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
public class UatBugFixesVerificationIntegrationTest {

    @Autowired private CimsService cimsService;
    @Autowired private CimsController cimsController;
    @Autowired private WorkflowController workflowController;
    @Autowired private WorkflowExecutionService workflowExecutionService;
    @Autowired private ReportExecutionService reportExecutionService;
    @Autowired private OutlookIntegrationService outlookIntegrationService;

    @Autowired private UserRepository userRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private BusinessSegmentRepository businessSegmentRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private LoanAccountRepository loanAccountRepository;
    @Autowired private LoanCollateralLinkRepository loanCollateralLinkRepository;
    @Autowired private InsurancePolicyRepository insurancePolicyRepository;
    @Autowired private ApprovedInsurerRepository approvedInsurerRepository;
    @Autowired private MandatoryDocumentRuleRepository mandatoryDocumentRuleRepository;
    @Autowired private CollateralTaxonomyRepository collateralTaxonomyRepository;
    @Autowired private ApprovalHierarchyConfigRepository approvalHierarchyConfigRepository;
    @Autowired private ApprovalWorkflowStageRepository approvalWorkflowStageRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private CimsExceptionRepository cimsExceptionRepository;
    @Autowired private PolicyHistoryRepository policyHistoryRepository;

    private String tag;
    private String taxCategory = "Real Estate";
    private String taxSubType = "Building";
    private Branch branchA;
    private Branch branchB;
    private User roA;
    private User rmA;
    private User roB;
    private Customer custA;
    private Customer custB;

    @BeforeEach
    void setUp() {
        tag = UUID.randomUUID().toString().substring(0, 6);

        if (businessSegmentRepository.findAll().stream().noneMatch(s -> "Corporate Banking".equalsIgnoreCase(s.getName()))) {
            BusinessSegment seg = new BusinessSegment();
            seg.setId("SEG-CORP-" + tag);
            seg.setName("Corporate Banking");
            seg.setActive(true);
            businessSegmentRepository.save(seg);
        }

        branchA = new Branch();
        branchA.setId("BR-UAT-A-" + tag);
        branchA.setCode("BR-UAT-A-" + tag);
        branchA.setName("Bole Test Branch " + tag);
        branchA.setType("Branch");
        branchA.setActive(true);
        branchRepository.save(branchA);

        branchB = new Branch();
        branchB.setId("BR-UAT-B-" + tag);
        branchB.setCode("BR-UAT-B-" + tag);
        branchB.setName("Merkato Test Branch " + tag);
        branchB.setType("Branch");
        branchB.setActive(true);
        branchRepository.save(branchB);

        roA = saveUser("ro_" + tag, "RO", branchA.getName(), "East District");
        rmA = saveUser("rm_" + tag, "RM", branchA.getName(), "East District");
        roB = saveUser("rob_" + tag, "RO", branchB.getName(), "West District");

        custA = new Customer();
        custA.setId("cust-a-" + tag);
        custA.setCif("CIF-A-" + tag);
        custA.setName("UAT Corp Customer A " + tag);
        custA.setSegment("Corporate Banking");
        custA.setBranch(branchA.getName());
        custA.setStatus("Active");
        custA.setAuthStat("A");
        custA.setRecordStat("O");
        customerRepository.save(custA);

        custB = new Customer();
        custB.setId("cust-b-" + tag);
        custB.setCif("CIF-B-" + tag);
        custB.setName("UAT Corp Customer B " + tag);
        custB.setSegment("Corporate Banking");
        custB.setBranch(branchB.getName());
        custB.setStatus("Active");
        custB.setAuthStat("A");
        custB.setRecordStat("O");
        customerRepository.save(custB);

        if (approvedInsurerRepository.findByNameIgnoreCase("Ethiopian Insurance Corporation").isEmpty()) {
            approvedInsurerRepository.save(new ApprovedInsurer("INS-" + tag, "Ethiopian Insurance Corporation", true));
        }

        CollateralTaxonomy chosenTax = collateralTaxonomyRepository.findAll().stream()
                .filter(CollateralTaxonomy::isActive)
                .filter(t -> t.getSubCategory() != null && t.getSubCategory().toLowerCase(Locale.ROOT).contains("building"))
                .findFirst()
                .or(() -> collateralTaxonomyRepository.findAll().stream().filter(CollateralTaxonomy::isActive).findFirst())
                .orElse(null);
        if (chosenTax == null) {
            CollateralTaxonomy tax = new CollateralTaxonomy();
            tax.setId("TAX-BLD-" + tag);
            tax.setCategory("Real Estate");
            tax.setSubCategory("Building");
            tax.setMandatoryCoverageType("Fire & Lightning / Property All Risk");
            tax.setInsuranceMandatory(true);
            tax.setActive(true);
            chosenTax = collateralTaxonomyRepository.save(tax);
        }
        taxCategory = chosenTax.getCategory();
        taxSubType = chosenTax.getSubCategory();

        boolean hasNormalCfg = approvalHierarchyConfigRepository.findAll().stream()
                .anyMatch(c -> c.isActive() && ("NORMAL".equalsIgnoreCase(c.getWorkflowKind()) || c.getWorkflowKind() == null));
        if (!hasNormalCfg) {
            ApprovalHierarchyConfig cfg = new ApprovalHierarchyConfig();
            cfg.setId("ah-uat-" + tag);
            cfg.setWorkflowKind("NORMAL");
            cfg.setTransactionType("ALL");
            cfg.setWorkflowName("Default Branch Maker-Checker");
            cfg.setMakerRole("RO");
            cfg.setLevel1Role("RM");
            cfg.setApprovalLevels(1);
            cfg.setActive(true);
            approvalHierarchyConfigRepository.save(cfg);

            ApprovalWorkflowStage s1 = new ApprovalWorkflowStage();
            s1.setId("st-uat-" + tag);
            s1.setWorkflowConfigId(cfg.getId());
            s1.setStageOrder(1);
            s1.setStageName("RM Review");
            s1.setApproverRole("RM");
            s1.setOrgLevel("BRANCH");
            s1.setActive(true);
            approvalWorkflowStageRepository.save(s1);
        }
    }

    private User saveUser(String username, String role, String branch, String district) {
        User u = new User();
        u.setId("usr-" + UUID.randomUUID().toString().substring(0, 8));
        u.setUsername(username);
        u.setPassword("password123");
        u.setFullName(username + " Full Name");
        u.setEmail(username + "@dashenbank.et");
        u.setRole(role);
        u.setBranch(branch);
        u.setDistrict(district);
        u.setSegment("Corporate Banking");
        u.setSegmentIds("Corporate Banking,MSME Banking,Retail Banking");
        u.setBankingType("ALL");
        u.setActive(true);
        return userRepository.save(u);
    }

    private void actAs(User u) {
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                u.getUsername(),
                "N/A",
                List.of(new SimpleGrantedAuthority("ROLE_" + u.getRole()))
        );
        auth.setDetails(u);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private Collateral createApprovedCollateral(String id, String code, Customer owner, String branchName) {
        Collateral col = new Collateral();
        col.setId(id);
        col.setCode(code);
        col.setType(taxSubType);
        col.setCategory(taxCategory);
        col.setDescription("UAT Commercial Building " + code);
        col.setCustomerId(owner.getId());
        col.setBranch(branchName);
        col.setOwningSegment("Corporate Banking");
        col.setValuationAmount(10_000_000.0);
        col.setInsurableValue(10_000_000.0);
        col.setHaircut(20.0);
        col.setStatus("Active");
        col.setAuthStat("A");
        col.setRecordStat("O");
        return collateralRepository.save(col);
    }

    private LoanAccount createFacility(String id, String ref, Customer owner, double balance) {
        LoanAccount la = new LoanAccount();
        la.setId(id);
        la.setLoanReference(ref);
        la.setLineCode("LINE-" + ref);
        la.setAccountNumber("ACC-" + ref);
        la.setCustomerId(owner.getId());
        la.setFacilityType("Term Loan");
        la.setLineCurrency("ETB");
        la.setApprovedLimit(balance * 1.2);
        la.setOutstandingBalance(balance);
        la.setBranch(owner.getBranch());
        la.setSegment(owner.getSegment());
        la.setStatus("Active");
        la.setAuthStat("A");
        la.setRecordStat("O");
        return loanAccountRepository.save(la);
    }

    private List<Map<String, Object>> dummyScheduleDocs() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("name", "Insurance Policy Schedule");
        doc.put("type", "Insurance Policy Schedule");
        doc.put("fileName", "schedule.pdf");
        doc.put("fileSize", "0.45 MB");
        doc.put("contentType", "application/pdf");
        doc.put("fileContent", "JVBERi0xLjQKJSBkdW1teQ==");
        return List.of(doc);
    }

    // =========================================================================
    // ISSUE 1: Collateral Registration Facility Linkage (Unselected vs Selected)
    // =========================================================================

    @Test
    @DisplayName("Issue 1: Registering collateral without selecting facilities creates zero links and checker payload stays unlinked")
    void issue1_collateralRegistrationWithoutAndWithFacilities() {
        LoanAccount existingFac1 = createFacility("fac-1-" + tag, "LN-EX1-" + tag, custA, 4_000_000.0);
        LoanAccount existingFac2 = createFacility("fac-2-" + tag, "LN-EX2-" + tag, custA, 3_000_000.0);

        actAs(roA);

        // 1A. Register collateral WITHOUT selecting any facility (allocations = [])
        Collateral unlinkedCol = new Collateral();
        unlinkedCol.setId("col-unlinked-" + tag);
        unlinkedCol.setCode("COL-UNL-" + tag);
        unlinkedCol.setType(taxSubType);
        unlinkedCol.setCategory(taxCategory);
        unlinkedCol.setCustomerId(custA.getId());
        unlinkedCol.setBranch(branchA.getName());
        unlinkedCol.setOwningSegment("Corporate Banking");
        unlinkedCol.setValuationAmount(10_000_000.0);
        unlinkedCol.setHaircut(20.0);
        unlinkedCol.setLocationAddress("Bole Sub-City, Woreda 03");
        unlinkedCol.setLocationCity("Addis Ababa");
        unlinkedCol.setTitleDeedNumber("TD-" + tag);

        Map<String, Object> resUnlinked = cimsService.registerCollateralWithAllocations(
                unlinkedCol, Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), false, roA.getUsername());
        assertEquals(Boolean.TRUE, resUnlinked.get("success"));
        assertTrue(loanCollateralLinkRepository.findByCollateralId(unlinkedCol.getId()).isEmpty(),
                "Unselected facility registration must create zero LoanCollateralLink records");

        // Checker task payload must NOT inject existing customer facilities
        String unlinkedTaskId = String.valueOf(resUnlinked.get("workflowTaskId"));
        actAs(rmA);
        ResponseEntity<List<WorkflowTask>> tasksResp = workflowController.getTasks(rmA.getUsername(), null, "Pending");
        WorkflowTask checkerTask = tasksResp.getBody().stream()
                .filter(t -> unlinkedTaskId.equals(t.getId()))
                .findFirst()
                .orElseThrow();
        String diff = checkerTask.getPayloadDiffJson() != null ? checkerTask.getPayloadDiffJson() : "";
        assertFalse(diff.contains(existingFac1.getId()), "Checker payload must not auto-attach existing borrower facilities");
        assertFalse(diff.contains(existingFac2.getId()), "Checker payload must not auto-attach existing borrower facilities");

        // 1B. Register collateral WITH 1 selected facility -> only that facility is linked
        actAs(roA);
        Collateral oneLinkCol = new Collateral();
        oneLinkCol.setId("col-1lnk-" + tag);
        oneLinkCol.setCode("COL-1L-" + tag);
        oneLinkCol.setType(taxSubType);
        oneLinkCol.setCategory(taxCategory);
        oneLinkCol.setCustomerId(custA.getId());
        oneLinkCol.setBranch(branchA.getName());
        oneLinkCol.setOwningSegment("Corporate Banking");
        oneLinkCol.setValuationAmount(10_000_000.0);
        oneLinkCol.setHaircut(20.0);
        oneLinkCol.setLocationAddress("Bole Sub-City, Woreda 03");
        oneLinkCol.setLocationCity("Addis Ababa");
        oneLinkCol.setTitleDeedNumber("TD-1L-" + tag);

        Map<String, Object> alloc1 = Map.of(
                "facilityId", existingFac1.getId(),
                "allocatedAmount", 3_500_000.0,
                "linkageType", "Primary"
        );
        cimsService.registerCollateralWithAllocations(
                oneLinkCol, List.of(alloc1), Collections.emptyList(), Collections.emptyList(), false, roA.getUsername());
        List<LoanCollateralLink> savedOne = loanCollateralLinkRepository.findByCollateralId(oneLinkCol.getId());
        assertEquals(1, savedOne.size());
        assertEquals(existingFac1.getId(), savedOne.get(0).getLoanAccountId());

        // 1C. Register collateral WITH multiple selected facilities -> both allocations saved
        Collateral multiLinkCol = new Collateral();
        multiLinkCol.setId("col-mlnk-" + tag);
        multiLinkCol.setCode("COL-ML-" + tag);
        multiLinkCol.setType(taxSubType);
        multiLinkCol.setCategory(taxCategory);
        multiLinkCol.setCustomerId(custA.getId());
        multiLinkCol.setBranch(branchA.getName());
        multiLinkCol.setOwningSegment("Corporate Banking");
        multiLinkCol.setValuationAmount(10_000_000.0);
        multiLinkCol.setHaircut(20.0);
        multiLinkCol.setLocationAddress("Bole Sub-City, Woreda 03");
        multiLinkCol.setLocationCity("Addis Ababa");
        multiLinkCol.setTitleDeedNumber("TD-ML-" + tag);

        Map<String, Object> alloc2 = Map.of(
                "facilityId", existingFac2.getId(),
                "allocatedAmount", 2_500_000.0,
                "linkageType", "Secondary"
        );
        cimsService.registerCollateralWithAllocations(
                multiLinkCol, List.of(alloc1, alloc2), Collections.emptyList(), Collections.emptyList(), false, roA.getUsername());
        List<LoanCollateralLink> savedMulti = loanCollateralLinkRepository.findByCollateralId(multiLinkCol.getId());
        assertEquals(2, savedMulti.size());
    }

    // =========================================================================
    // ISSUE 2: Policy Amendment Authorization, JSON Resilience, Reject & Rollback
    // =========================================================================

    @Test
    @DisplayName("Issue 2: Policy amendment authorizes cleanly, rejects/returns cleanly, and rolls back on invalid payload")
    void issue2_policyAmendmentApproveRejectReturnAndFailureSafety() {
        Collateral col = createApprovedCollateral("col-amd-" + tag, "COL-AMD-" + tag, custA, branchA.getName());

        InsurancePolicy base = new InsurancePolicy();
        base.setId("pol-amd-" + tag);
        base.setPolicyNumber("POL-AMD-" + tag);
        base.setCollateralId(col.getId());
        base.setCustomerId(custA.getId());
        base.setInsurerId("INS-" + tag);
        base.setInsurerName("Ethiopian Insurance Corporation");
        base.setCoverageType("Fire & Lightning / Property All Risk");
        base.setInsuredAmount(9_000_000.0);
        base.setPremium(40_000.0);
        base.setEffectiveDate(LocalDate.now().minusDays(30).toString());
        base.setExpiryDate(LocalDate.now().plusDays(180).toString());
        base.setStatus("Active");
        base.setAuthStat("A");
        base.setRecordStat("O");
        base.setVersion(1);
        insurancePolicyRepository.save(base);

        actAs(roA);
        InsurancePolicy amendedInput = new InsurancePolicy();
        amendedInput.setInsurerName("Ethiopian Insurance Corporation");
        amendedInput.setCoverageType("Fire & Lightning / Property All Risk");
        amendedInput.setInsuredAmount(10_000_000.0);
        amendedInput.setPremium(52_000.0);
        amendedInput.setEffectiveDate(LocalDate.now().toString());
        amendedInput.setExpiryDate(LocalDate.now().plusDays(250).toString());

        Map<String, Object> amendRes = cimsService.amendPolicy(
                base.getId(), amendedInput, dummyScheduleDocs(),
                "Increase sum insured\nLine 2 \"quoted\" note", roA.getUsername());
        String taskId = String.valueOf(amendRes.get("workflowTaskId"));
        assertNotNull(taskId);

        // Checker authorizes amendment
        actAs(rmA);
        var approveRes = workflowExecutionService.approveWorkflowTask(taskId, rmA.getUsername(), rmA.getRole(), "Amendment approved");
        assertTrue(approveRes.isSuccess());
        assertEquals("Active", approveRes.getEntityStatus());

        InsurancePolicy updated = insurancePolicyRepository.findById(base.getId()).orElseThrow();
        assertEquals(2, updated.getVersion());
        assertEquals(10_000_000.0, updated.getInsuredAmount(), 0.01);
        assertEquals(52_000.0, updated.getPremium(), 0.01);
        assertEquals("Active", updated.getStatus());
        assertFalse(policyHistoryRepository.findByPolicyIdOrderByTimestampDesc(base.getId()).isEmpty());

        // Repeated authorization must not duplicate amendment
        assertThrows(IllegalStateException.class, () ->
                workflowExecutionService.approveWorkflowTask(taskId, rmA.getUsername(), rmA.getRole(), "Duplicate try"));

        // Corrupt JSON payload failure leaves policy unmutated
        actAs(roA);
        Map<String, Object> amend2 = cimsService.amendPolicy(
                base.getId(), amendedInput, dummyScheduleDocs(), "Second amendment for reject/failure test", roA.getUsername());
        String taskId2 = String.valueOf(amend2.get("workflowTaskId"));
        WorkflowTask badTask = workflowTaskRepository.findById(taskId2).orElseThrow();
        String originalValidPayload = badTask.getPayloadDiffJson();
        badTask.setPayloadDiffJson("{invalid json");
        workflowTaskRepository.save(badTask);

        actAs(rmA);
        assertThrows(IllegalStateException.class, () ->
                workflowExecutionService.approveWorkflowTask(taskId2, rmA.getUsername(), rmA.getRole(), "Should fail cleanly"));

        // Restore valid JSON and test Reject preserves original v2 values
        badTask.setPayloadDiffJson(originalValidPayload);
        workflowTaskRepository.save(badTask);
        var rejectRes = workflowExecutionService.rejectWorkflowTask(taskId2, rmA.getUsername(), rmA.getRole(), "Rejected amendment");
        assertTrue(rejectRes.isSuccess());
        InsurancePolicy afterReject = insurancePolicyRepository.findById(base.getId()).orElseThrow();
        assertEquals(2, afterReject.getVersion());
        assertEquals("Active", afterReject.getStatus());

        // Return amendment to maker for correction -> leaves policy v2 intact and sets task Returned
        actAs(roA);
        Map<String, Object> amend3 = cimsService.amendPolicy(
                base.getId(), amendedInput, dummyScheduleDocs(), "Third amendment for return flow test", roA.getUsername());
        String taskId3 = String.valueOf(amend3.get("workflowTaskId"));
        actAs(rmA);
        var returnRes = workflowExecutionService.returnWorkflowTask(taskId3, rmA.getUsername(), rmA.getRole(), "Attach revised schedule");
        assertTrue(returnRes.isSuccess());
        WorkflowTask returnedTask = workflowTaskRepository.findById(taskId3).orElseThrow();
        assertEquals("Returned", returnedTask.getStatus());
        InsurancePolicy afterReturn = insurancePolicyRepository.findById(base.getId()).orElseThrow();
        assertEquals(2, afterReturn.getVersion());
        assertEquals("Active", afterReturn.getStatus());
    }

    // =========================================================================
    // ISSUE 3A / 3B / 3C: Renewal Deserialization, Overdue Renewal & Status
    // =========================================================================

    @Test
    @DisplayName("Issue 3: Overdue 21-day policy displays Expired effectiveStatus while preserving workflow states and renewing with string fileSize")
    void issue3_overdueStatusDeserializationAndRenewal() {
        Collateral col = createApprovedCollateral("col-ren-" + tag, "COL-REN-" + tag, custA, branchA.getName());

        // Policy 21 days overdue while persisted DB status is still 'Active'
        InsurancePolicy overduePol = new InsurancePolicy();
        overduePol.setId("pol-ov21-" + tag);
        overduePol.setPolicyNumber("POL-OV21-" + tag);
        overduePol.setCollateralId(col.getId());
        overduePol.setCustomerId(custA.getId());
        overduePol.setInsurerId("INS-" + tag);
        overduePol.setInsurerName("Ethiopian Insurance Corporation");
        overduePol.setCoverageType("Fire & Lightning / Property All Risk");
        overduePol.setInsuredAmount(10_000_000.0);
        overduePol.setPremium(45_000.0);
        overduePol.setEffectiveDate(LocalDate.now().minusDays(385).toString());
        overduePol.setExpiryDate(LocalDate.now().minusDays(21).toString());
        overduePol.setStatus("Active");
        overduePol.setAuthStat("A");
        overduePol.setRecordStat("O");
        overduePol.setVersion(1);
        insurancePolicyRepository.save(overduePol);

        // Policy approaching expiry (10 days left)
        InsurancePolicy expiringPol = new InsurancePolicy();
        expiringPol.setId("pol-exp-" + tag);
        expiringPol.setPolicyNumber("POL-EXP-" + tag);
        expiringPol.setCollateralId(col.getId());
        expiringPol.setCustomerId(custA.getId());
        expiringPol.setInsurerId("INS-" + tag);
        expiringPol.setInsurerName("Ethiopian Insurance Corporation");
        expiringPol.setCoverageType("Fire & Lightning / Property All Risk");
        expiringPol.setInsuredAmount(10_000_000.0);
        expiringPol.setPremium(45_000.0);
        expiringPol.setEffectiveDate(LocalDate.now().minusDays(350).toString());
        expiringPol.setExpiryDate(LocalDate.now().plusDays(10).toString());
        expiringPol.setStatus("Active");
        expiringPol.setAuthStat("A");
        expiringPol.setRecordStat("O");
        insurancePolicyRepository.save(expiringPol);

        cimsService.enrichPoliciesCustomerMetadata(List.of(overduePol, expiringPol));
        // Overdue policy must NOT be presented as Active via effectiveStatus/validityStatus, while DB status stays intact
        assertEquals("Active", overduePol.getStatus());
        assertEquals("Expired", overduePol.getEffectiveStatus());
        assertEquals("Expired", overduePol.getValidityStatus());
        assertEquals(Boolean.TRUE, overduePol.getOverdue());
        assertEquals(-21, overduePol.getDaysToExpiry());

        assertEquals("Expiring", expiringPol.getEffectiveStatus());
        assertEquals("Approaching Expiry", expiringPol.getValidityStatus());
        assertEquals(Boolean.FALSE, expiringPol.getOverdue());

        // Pending amendment state must remain preserved in effectiveStatus while validityStatus reports Expired
        overduePol.setRenewalCaseStatus("AMENDMENT_PENDING");
        overduePol.setStatus("Pending Approval");
        cimsService.enrichPoliciesCustomerMetadata(List.of(overduePol));
        assertEquals("Amendment Pending", overduePol.getEffectiveStatus());
        assertEquals("Amendment Pending", overduePol.getWorkflowStatus());
        assertEquals("Expired", overduePol.getValidityStatus());
        overduePol.setRenewalCaseStatus("NONE");
        overduePol.setStatus("Active");
        insurancePolicyRepository.save(overduePol);

        // Renew the 21-day overdue policy via Controller with string fileSize ("0.45 MB") -> tests long deserialization
        actAs(roA);
        Map<String, Object> renewPayload = new LinkedHashMap<>();
        renewPayload.put("policyNumber", "POL-REN-NEW-" + tag);
        renewPayload.put("insuredAmount", 10_000_000.0);
        renewPayload.put("premium", 48_000.0);
        renewPayload.put("effectiveDate", LocalDate.now().toString());
        renewPayload.put("expiryDate", LocalDate.now().plusDays(364).toString());
        renewPayload.put("documents", dummyScheduleDocs());

        ResponseEntity<Map<String, Object>> renewResp = cimsController.renewPolicyPath(
                overduePol.getId(), renewPayload, null, null, null, null, null, roA.getUsername());
        assertEquals(200, renewResp.getStatusCode().value());
        String renTaskId = String.valueOf(renewResp.getBody().get("workflowTaskId"));
        String newPolicyId = String.valueOf(renewResp.getBody().get("newPolicyId"));

        // Old overdue policy should now reflect Pending Renewal workflow state while remaining Expired in validityStatus
        InsurancePolicy pendingRenOld = insurancePolicyRepository.findById(overduePol.getId()).orElseThrow();
        cimsService.enrichPoliciesCustomerMetadata(List.of(pendingRenOld));
        assertEquals("Pending Renewal", pendingRenOld.getEffectiveStatus());
        assertEquals("Expired", pendingRenOld.getValidityStatus());

        // Checker approves renewal -> old becomes Renewed, new becomes Active
        actAs(rmA);
        var renApprove = workflowExecutionService.approveWorkflowTask(renTaskId, rmA.getUsername(), rmA.getRole(), "Renewal approved");
        assertTrue(renApprove.isSuccess());
        assertEquals("Renewed", insurancePolicyRepository.findById(overduePol.getId()).orElseThrow().getStatus());
        InsurancePolicy activatedNew = insurancePolicyRepository.findById(newPolicyId).orElseThrow();
        cimsService.enrichPoliciesCustomerMetadata(List.of(activatedNew));
        assertEquals("Active", activatedNew.getStatus());
        assertEquals("Active", activatedNew.getEffectiveStatus());
        assertEquals("Valid", activatedNew.getValidityStatus());
    }

    // =========================================================================
    // ISSUE 4: Underinsured & Uninsured Reports + Branch Scope Isolation
    // =========================================================================

    @Test
    @DisplayName("Issue 4: Underinsured and uninsured records appear in RPT-03 & Compliance Reports even with legacy exceptions, respecting branch isolation")
    void issue4_underinsuredAndUninsuredReportsAndScopeIsolation() {
        Collateral uninsuredColA = createApprovedCollateral("col-unins-" + tag, "COL-UNI-" + tag, custA, branchA.getName());
        Collateral underinsColA = createApprovedCollateral("col-und-" + tag, "COL-UND-" + tag, custA, branchA.getName());
        Collateral uninsuredColB = createApprovedCollateral("col-unins-b-" + tag, "COL-UNB-" + tag, custB, branchB.getName());

        // Underinsured policy covering only 4M out of 10M valuation
        InsurancePolicy underPol = new InsurancePolicy();
        underPol.setId("pol-und-" + tag);
        underPol.setPolicyNumber("POL-UND-" + tag);
        underPol.setCollateralId(underinsColA.getId());
        underPol.setCustomerId(custA.getId());
        underPol.setInsurerId("INS-" + tag);
        underPol.setInsurerName("Ethiopian Insurance Corporation");
        underPol.setCoverageType("Fire & Lightning / Property All Risk");
        underPol.setInsuredAmount(4_000_000.0);
        underPol.setPremium(18_000.0);
        underPol.setEffectiveDate(LocalDate.now().minusDays(10).toString());
        underPol.setExpiryDate(LocalDate.now().plusDays(300).toString());
        underPol.setStatus("Active");
        underPol.setAuthStat("A");
        underPol.setRecordStat("O");
        insurancePolicyRepository.save(underPol);

        // Add a legacy Resolved coverage exception on underinsColA (previously caused RPT-03 to skip it!)
        CimsException legacyExc = new CimsException();
        legacyExc.setId("exc-leg-" + tag);
        legacyExc.setExceptionType("Underinsured Collateral");
        legacyExc.setFailedRequirement("Coverage adequacy");
        legacyExc.setEntityType("Collateral");
        legacyExc.setEntityId(underinsColA.getId());
        legacyExc.setCollateralId(underinsColA.getId());
        legacyExc.setDescription("Legacy resolved coverage exception");
        legacyExc.setStatus("Resolved");
        cimsExceptionRepository.save(legacyExc);

        actAs(roA);
        List<Map<String, Object>> rpt3Rows = reportExecutionService.generateReportData("RPT-03", "All", "All");
        assertTrue(rpt3Rows.stream().anyMatch(r -> uninsuredColA.getCode().equals(r.get("CollateralCode"))
                && "UNINSURED".equals(r.get("DeficiencyType"))),
                "Uninsured collateral in Branch A must appear in RPT-03");
        assertTrue(rpt3Rows.stream().anyMatch(r -> underinsColA.getCode().equals(r.get("CollateralCode"))
                && "UNDERINSURED".equals(r.get("DeficiencyType"))
                && String.valueOf(r.get("PolicyNumbers")).contains(underPol.getPolicyNumber())),
                "Underinsured collateral in Branch A must appear in RPT-03 even with a legacy resolved exception");
        assertFalse(rpt3Rows.stream().anyMatch(r -> uninsuredColB.getCode().equals(r.get("CollateralCode"))),
                "Branch A user must NOT see Branch B records in RPT-03");

        // RPT-12 Branch-Wise Compliance Report must count both uninsured and underinsured accurately
        List<Map<String, Object>> rpt12Rows = reportExecutionService.generateReportData("RPT-12", "All", "All");
        Map<String, Object> branchARow = rpt12Rows.stream()
                .filter(r -> branchA.getName().equalsIgnoreCase(String.valueOf(r.get("Branch"))))
                .findFirst()
                .orElseThrow();
        assertTrue(((Number) branchARow.get("Uninsured")).intValue() >= 1);
        assertTrue(((Number) branchARow.get("Underinsured")).intValue() >= 1);
        assertFalse(rpt12Rows.stream().anyMatch(r -> branchB.getName().equalsIgnoreCase(String.valueOf(r.get("Branch")))));
    }

    // =========================================================================
    // ISSUE 5: Outlook Notification Single Greeting & Clean Business Reference
    // =========================================================================

    @Test
    @DisplayName("Issue 5: Decision emails have one greeting only and never double-prefix col-col- or pol-pol-")
    void issue5_notificationGreetingAndReferenceFormatting() {
        Collateral col = createApprovedCollateral("col-col-344038-" + tag, "COL-344038-" + tag, custA, branchA.getName());

        actAs(roA);
        var wfRes = workflowExecutionService.submitToWorkflow(
                "Collateral", col.getId(), "COLLATERAL_REGISTRATION", roA.getUsername(), "Initial submission", null);

        actAs(rmA);
        workflowExecutionService.rejectWorkflowTask(
                wfRes.getWorkflowTaskId(), rmA.getUsername(), rmA.getRole(), "test reject");

        List<Notification> makerNotifs = notificationRepository.findAll().stream()
                .filter(n -> roA.getEmail().equalsIgnoreCase(n.getRecipient()))
                .toList();
        assertFalse(makerNotifs.isEmpty());
        Notification latest = makerNotifs.get(makerNotifs.size() - 1);

        String subj = String.valueOf(latest.getSubject());
        String body = String.valueOf(latest.getMessageBody());
        assertFalse(subj.toLowerCase(Locale.ROOT).contains("col-col-"), "Subject must not contain col-col- prefix");
        assertFalse(body.toLowerCase(Locale.ROOT).contains("col-col-"), "Body must not contain col-col- prefix");
        assertTrue(subj.contains(col.getCode()), "Subject should display Collateral business code");
        assertTrue(body.contains(col.getCode()), "Body should display Collateral business code");

        String html = outlookIntegrationService.generateOutlookHtml(
                latest.getRecipientName(), subj, body, latest.getEntityType(), latest.getEntityId());
        int dearCount = html.toLowerCase(Locale.ROOT).split("dear ", -1).length - 1;
        assertEquals(1, dearCount, "HTML email body must contain exactly one 'Dear ...' greeting");
        assertFalse(html.toLowerCase(Locale.ROOT).contains("col-col-"), "HTML email must not contain col-col- prefix");
    }
}
