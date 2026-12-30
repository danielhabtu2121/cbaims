package com.bank.cims;

import com.bank.cims.dto.CollateralCandidateDto;
import com.bank.cims.dto.CollateralFacilityLinkDto;
import com.bank.cims.dto.CrossBranchCollateralSummaryDto;
import com.bank.cims.dto.InsuranceAdequacyAssessmentDto;
import com.bank.cims.dto.PolicyPreValidationResultDto;
import com.bank.cims.dto.PreReleaseImpactAssessmentDto;
import com.bank.cims.dto.RelationshipRequestDto;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.request.RequestContextHolder;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
public class UatFeedbackBatchIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PasswordEncoder passwordEncoder;

    @Autowired private UserRepository userRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private LoanAccountRepository loanAccountRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private InsurancePolicyRepository insurancePolicyRepository;
    @Autowired private ApprovedInsurerRepository approvedInsurerRepository;
    @Autowired private MandatoryDocumentRuleRepository mandatoryDocumentRuleRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;
    @Autowired private CollateralReleaseRequestRepository releaseRequestRepository;
    @Autowired private LoanCollateralLinkRepository linkRepository;
    @Autowired private PolicyCollateralLinkRepository policyCollateralLinkRepository;
    @Autowired private PolicyHistoryRepository policyHistoryRepository;
    @Autowired private CimsExceptionRepository cimsExceptionRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private CollateralTaxonomyRepository collateralTaxonomyRepository;

    @Autowired private ValidationService validationService;
    @Autowired private EffectiveInsuranceService effectiveInsuranceService;
    @Autowired private InsuranceAdequacyService insuranceAdequacyService;
    @Autowired private EarlyCollateralReleaseService earlyCollateralReleaseService;
    @Autowired private CollateralFacilityRelationshipService relationshipService;
    @Autowired private ReportExecutionService reportExecutionService;
    @Autowired private DashboardService dashboardService;

    private static final String PWD = "UatTest#2026!";
    private static final String BRANCH_A = "UAT Bole Branch";
    private static final String BRANCH_B = "UAT Adama Branch";
    private static final String SEG = "Corporate Banking";
    private static int ipSeq = 10;

    @BeforeEach
    void setupFixtures() {
        ensureBranch("brn-uat-a", "UAT-A", "901", BRANCH_A);
        ensureBranch("brn-uat-b", "UAT-B", "902", BRANCH_B);

        ensureUser("usr-uat-ro", "uat_ro", "RO", BRANCH_A, SEG);
        ensureUser("usr-uat-rm", "uat_rm", "RM", BRANCH_A, SEG);
        ensureUser("usr-uat-brmgr", "uat_brmgr", "BRMGR", BRANCH_A, SEG);
        ensureUser("usr-uat-risk", "uat_risk", "RISK", "Head Office", "ALL");
        ensureUser("usr-uat-admin", "uat_admin", "SYSADMIN", "Head Office", "ALL");
        ensureUser("usr-uat-rob", "uat_ro_b", "RO", BRANCH_B, SEG);
        ensureUser("usr-uat-rmb", "uat_rm_b", "RM", BRANCH_B, SEG);

        if (approvedInsurerRepository.findById("ins-uat-test").isEmpty()) {
            ApprovedInsurer ins = new ApprovedInsurer();
            ins.setId("ins-uat-test");
            ins.setName("UAT National Insurance S.C.");
            ins.setActive(true);
            approvedInsurerRepository.save(ins);
        }

        ensureCustomer("cst-uat-a", "CIF-UAT-A1", "UAT Borrower Alpha", BRANCH_A, SEG);
        ensureCustomer("cst-uat-b", "CIF-UAT-B1", "UAT Borrower Beta", BRANCH_B, SEG);
    }

    @AfterEach
    void cleanupRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    private void ensureBranch(String id, String code, String cbsCode, String name) {
        if (branchRepository.findByNameIgnoreCase(name).isEmpty()) {
            Branch b = new Branch();
            b.setId(id);
            b.setCode(code);
            b.setCbsBranchCode(cbsCode);
            b.setName(name);
            b.setType("Branch");
            b.setActive(true);
            branchRepository.save(b);
        }
    }

    private void ensureUser(String id, String username, String role, String branch, String seg) {
        User u = userRepository.findByUsernameIgnoreCase(username).orElseGet(User::new);
        if (u.getId() == null) u.setId(id);
        u.setUsername(username);
        u.setFullName(username.toUpperCase());
        u.setPassword(passwordEncoder.encode(PWD));
        u.setRole(role);
        u.setBranch(branch);
        u.setSegment(seg);
        u.setSegmentIds(seg);
        u.setActive(true);
        userRepository.save(u);
    }

    private void ensureCustomer(String id, String cif, String name, String branch, String seg) {
        if (customerRepository.findById(id).isEmpty()) {
            Customer c = new Customer();
            c.setId(id);
            c.setCif(cif);
            c.setName(name);
            c.setBranch(branch);
            c.setSegment(seg);
            c.setStatus("Active");
            customerRepository.save(c);
        }
    }

    private String login(String username) throws Exception {
        String ip = "10.88." + ((ipSeq / 200) + 1) + "." + ((ipSeq++ % 200) + 1);
        MvcResult res = mockMvc.perform(post("/api/auth/login")
                        .with(r -> {
                            r.setRemoteAddr(ip);
                            return r;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", username, "password", PWD))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    @Test
    @DisplayName("#1, #9, #15, #16: Configurable Insurance Policy Doc Rules & Validation Parity")
    void testConfigurableInsuranceDocumentRulesAndValidation() throws Exception {
        String adminToken = login("uat_admin");

        Collateral col = new Collateral();
        col.setId("col-uat-doc-" + UUID.randomUUID().toString().substring(0, 6));
        col.setCode("COL-UATD-" + System.nanoTime() % 10000);
        col.setCustomerId("cst-uat-a");
        col.setType("Property");
        col.setCategory("Building & CDT");
        col.setValuationAmount(1_000_000);
        col.setInsurableValue(1_000_000.0);
        col.setHaircut(10);
        col.setBranch(BRANCH_A);
        col.setOwningSegment(SEG);
        col.setStatus("Active");
        col.setAuthStat("A");
        col.setRecordStat("O");
        collateralRepository.save(col);

        MandatoryDocumentRule customRule = new MandatoryDocumentRule();
        customRule.setId("doc-rule-uat-ins-" + UUID.randomUUID().toString().substring(0, 6));
        customRule.setCollateralCategory("Insurance Policy");
        customRule.setSegment("All Segments");
        customRule.setDocumentType("Tax Clearance Certificate");
        customRule.setMandatory(true);
        customRule.setExceptionAllowed(false);
        customRule.setActive(true);
        mandatoryDocumentRuleRepository.save(customRule);

        MandatoryDocumentRule optionalRule = new MandatoryDocumentRule();
        optionalRule.setId("doc-rule-uat-opt-" + UUID.randomUUID().toString().substring(0, 6));
        optionalRule.setCollateralCategory("Insurance Policy");
        optionalRule.setSegment("All Segments");
        optionalRule.setDocumentType("Optional Broker Slip");
        optionalRule.setMandatory(false);
        optionalRule.setExceptionAllowed(true);
        optionalRule.setActive(true);
        mandatoryDocumentRuleRepository.save(optionalRule);

        try {
            InsurancePolicy pol = new InsurancePolicy();
            pol.setPolicyNumber("POL-DOC-" + System.nanoTime() % 100000);
            pol.setCollateralId(col.getId());
            pol.setCustomerId("cst-uat-a");
            pol.setInsurerName("UAT National Insurance S.C.");
            pol.setCoverageType("Fire and Lightning insurance");
            pol.setInsuredAmount(1_000_000);
            pol.setPremium(0); // Intentionally missing to verify explicit field naming alongside doc rule
            pol.setEffectiveDate(LocalDate.now().toString());
            pol.setExpiryDate(LocalDate.now().plusDays(364).toString());

            // Attach only Schedule -> must name missing configured "Tax Clearance Certificate" AND "Annual Premium"
            Map<String, Object> schedOnly = Map.of(
                    "type", "Insurance Policy Schedule",
                    "name", "Policy Schedule",
                    "fileName", "schedule.pdf",
                    "fileSize", 1024
            );

            MvcResult missingRes = mockMvc.perform(post("/api/policies/pre-validate")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("policy", pol, "documents", List.of(schedOnly)))))
                    .andExpect(status().isOk())
                    .andReturn();
            PolicyPreValidationResultDto missingDto = objectMapper.readValue(
                    missingRes.getResponse().getContentAsString(), PolicyPreValidationResultDto.class);
            assertFalse(missingDto.isValid(), "Missing configured Admin insurance rule must block normal validation");
            assertTrue(missingDto.isHasHardBlock());
            assertTrue(missingDto.getSummaryMessage().contains("Tax Clearance Certificate"),
                    "Hard block summary must name exact configured doc, got: " + missingDto.getSummaryMessage());
            assertTrue(missingDto.getSummaryMessage().contains("Annual Premium"),
                    "Hard block summary must name exact missing field, got: " + missingDto.getSummaryMessage());
            assertFalse(missingDto.getSummaryMessage().contains("Optional Broker Slip"),
                    "Optional rule must never block submission");

            // Fix premium & attach Schedule + Tax Clearance (skipping optional slip) -> must pass even without Collateral docs!
            pol.setPremium(5_000);
            Map<String, Object> taxDoc = Map.of(
                    "type", "Tax Clearance Certificate",
                    "name", "Tax Clearance 2026",
                    "fileName", "tax_clearance.pdf",
                    "fileSize", 2048
            );
            MvcResult validRes = mockMvc.perform(post("/api/policies/pre-validate")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("policy", pol, "documents", List.of(schedOnly, taxDoc)))))
                    .andExpect(status().isOk())
                    .andReturn();
            PolicyPreValidationResultDto validDto = objectMapper.readValue(
                    validRes.getResponse().getContentAsString(), PolicyPreValidationResultDto.class);
            assertTrue(validDto.isValid(), "Uploading all Admin-configured insurance docs must satisfy pre-validation: " + validDto.getSummaryMessage());
        } finally {
            mandatoryDocumentRuleRepository.deleteById(customRule.getId());
            mandatoryDocumentRuleRepository.deleteById(optionalRule.getId());
        }
    }

    @Test
    @DisplayName("#2: 100% Coverage Not Underinsured, Expired/Rejected Ignored, Report Parity")
    void testCoverageAdequacyParityWith100PctAndExcludedPolicies() {
        Collateral col = new Collateral();
        col.setId("col-uat-adeq-" + UUID.randomUUID().toString().substring(0, 6));
        col.setCode("COL-ADEQ-" + System.nanoTime() % 10000);
        col.setCustomerId("cst-uat-a");
        col.setType("Property");
        col.setCategory("Building & CDT");
        col.setValuationAmount(1_000_000);
        col.setInsurableValue(1_000_000.0);
        col.setHaircut(10);
        col.setBranch(BRANCH_A);
        col.setOwningSegment(SEG);
        col.setStatus("Active");
        col.setAuthStat("A");
        col.setRecordStat("O");
        collateralRepository.save(col);

        // Add Expired + Rejected + Cancelled policies -> must NOT count toward active insured coverage
        InsurancePolicy expiredPol = new InsurancePolicy();
        expiredPol.setId("pol-exp-" + UUID.randomUUID().toString().substring(0, 6));
        expiredPol.setPolicyNumber("POL-EXP-" + System.nanoTime() % 100000);
        expiredPol.setCollateralId(col.getId());
        expiredPol.setCustomerId("cst-uat-a");
        expiredPol.setInsurerName("UAT National Insurance S.C.");
        expiredPol.setCoverageType("Fire and Lightning insurance");
        expiredPol.setInsuredAmount(1_000_000);
        expiredPol.setEffectiveDate(LocalDate.now().minusDays(400).toString());
        expiredPol.setExpiryDate(LocalDate.now().minusDays(40).toString());
        expiredPol.setStatus("Active"); // stale status despite expired date
        insurancePolicyRepository.save(expiredPol);

        InsurancePolicy rejectedPol = new InsurancePolicy();
        rejectedPol.setId("pol-rej-" + UUID.randomUUID().toString().substring(0, 6));
        rejectedPol.setPolicyNumber("POL-REJ-" + System.nanoTime() % 100000);
        rejectedPol.setCollateralId(col.getId());
        rejectedPol.setCustomerId("cst-uat-a");
        rejectedPol.setInsurerName("UAT National Insurance S.C.");
        rejectedPol.setCoverageType("Fire and Lightning insurance");
        rejectedPol.setInsuredAmount(1_000_000);
        rejectedPol.setEffectiveDate(LocalDate.now().toString());
        rejectedPol.setExpiryDate(LocalDate.now().plusDays(300).toString());
        rejectedPol.setStatus("Rejected");
        insurancePolicyRepository.save(rejectedPol);

        List<InsurancePolicy> colPoliciesNone = insurancePolicyRepository.findByCollateralId(col.getId());
        EffectiveInsuranceService.CollateralProtectionResult noneActive =
                effectiveInsuranceService.evaluateCollateral(col, Collections.emptyList(), Collections.emptyList(), colPoliciesNone, LocalDate.now(), Collections.emptyMap());
        assertEquals(0.0, noneActive.effectiveInsurance, 0.01);
        assertEquals("Uninsured", noneActive.adequacyStatus);

        // Now add valid Active policy covering exact 100% of insurable value
        InsurancePolicy validPol = new InsurancePolicy();
        validPol.setId("pol-act-" + UUID.randomUUID().toString().substring(0, 6));
        validPol.setPolicyNumber("POL-ACT-" + System.nanoTime() % 100000);
        validPol.setCollateralId(col.getId());
        validPol.setCustomerId("cst-uat-a");
        validPol.setInsurerName("UAT National Insurance S.C.");
        validPol.setCoverageType("Fire and Lightning insurance");
        validPol.setInsuredAmount(1_000_000);
        validPol.setEffectiveDate(LocalDate.now().minusDays(1).toString());
        validPol.setExpiryDate(LocalDate.now().plusDays(300).toString());
        validPol.setStatus("Active");
        validPol.setAuthStat("A");
        insurancePolicyRepository.save(validPol);

        List<InsurancePolicy> colPoliciesValid = insurancePolicyRepository.findByCollateralId(col.getId());
        EffectiveInsuranceService.CollateralProtectionResult fullCoverage =
                effectiveInsuranceService.evaluateCollateral(col, Collections.emptyList(), Collections.emptyList(), colPoliciesValid, LocalDate.now(), Collections.emptyMap());
        assertEquals(1_000_000.0, fullCoverage.effectiveInsurance, 0.01);
        assertEquals(0.0, fullCoverage.insuranceGap, 0.01);
        assertEquals("Adequate", fullCoverage.adequacyStatus);

        InsuranceAdequacyAssessmentDto adeq = insuranceAdequacyService.evaluateAdequacy(col.getId());
        assertEquals("Adequate", adeq.getOverallAdequacyStatus(), "100% coverage must be Adequate, never Underinsured");

        // Verify underinsured/uninsured report does NOT flag this 100% covered collateral
        List<Map<String, Object>> reportRows = reportExecutionService.generateReportData("underinsured", null, null);
        assertFalse(reportRows.stream().anyMatch(r -> col.getCode().equals(r.get("CollateralCode"))),
                "Underinsured report must use same calculation and exclude 100%-covered collateral");
    }

    @Test
    @DisplayName("#4 & #19: Optional ESG Risk Review (Reject -> Maker Resubmit -> Risk Approve -> Preserved Checker -> Missing Risk Guard)")
    void testOptionalEsgRiskReviewWorkflow() throws Exception {
        String roToken = login("uat_ro");
        String rmToken = login("uat_rm");
        String riskToken = login("uat_risk");

        CollateralTaxonomy bldgTax = collateralTaxonomyRepository.findAll().stream()
                .filter(t -> t.isActive() && ((t.getCategory() != null && t.getCategory().toLowerCase().contains("building"))
                        || (t.getSubCategory() != null && t.getSubCategory().toLowerCase().contains("building"))))
                .findFirst().orElseThrow(() -> new IllegalStateException("Expected active building taxonomy"));
        String bldgType = bldgTax.getSubCategory() != null && !bldgTax.getSubCategory().isBlank() ? bldgTax.getSubCategory() : "Property";
        String bldgCat = bldgTax.getCategory();

        String colCode = "COL-ESG-" + System.nanoTime() % 10000;
        Map<String, Object> colPayload = new HashMap<>();
        colPayload.put("code", colCode);
        colPayload.put("customerId", "cst-uat-a");
        colPayload.put("type", bldgType);
        colPayload.put("category", bldgCat);
        colPayload.put("description", "Commercial Complex for ESG Review");
        colPayload.put("locationCity", "Addis Ababa");
        colPayload.put("locationAddress", "Bole Subcity");
        colPayload.put("valuationAmount", 2_000_000);
        colPayload.put("insurableValue", 1_800_000);
        colPayload.put("haircut", 20);
        colPayload.put("titleDeedNumber", "TD-ESG-001");
        colPayload.put("valuationDate", LocalDate.now().toString());
        colPayload.put("branch", BRANCH_A);
        colPayload.put("owningSegment", SEG);
        colPayload.put("requiresEsgReview", true);
        colPayload.put("status", "Pending Approval");

        List<Map<String, Object>> esgDocs = List.of(
                Map.of("type", "Title Deed / Property Ownership Certificate", "name", "Title Deed", "fileName", "esg_deed.pdf", "fileSize", 1024),
                Map.of("type", "Valuation Report", "name", "Valuation Report", "fileName", "esg_val.pdf", "fileSize", 1024)
        );

        MvcResult regRes = mockMvc.perform(post("/api/collateral/register-with-allocations")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "collateral", colPayload,
                                "allocations", List.of(),
                                "documents", esgDocs,
                                "exceptions", List.of(),
                                "isDraft", false
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        Collateral createdCol = objectMapper.convertValue(
                objectMapper.readTree(regRes.getResponse().getContentAsString()).get("collateral"), Collateral.class);
        assertTrue(createdCol.isRequiresEsgReview());

        List<WorkflowTask> tasks = workflowTaskRepository.findByEntityId(createdCol.getId());
        assertFalse(tasks.isEmpty());
        WorkflowTask task = tasks.get(0);
        assertEquals("RISK", task.getCandidateRole());
        assertEquals("PENDING_RISK_REVIEW", task.getEsgReviewStatus());
        String preservedRole = task.getPreservedCheckerRole();
        assertNotNull(preservedRole);

        // Normal checker (RM) must NOT be allowed to approve before RISK approves
        mockMvc.perform(post("/api/workflow/tasks/" + task.getId() + "/approve")
                        .param("comments", "Attempt premature checker approval")
                        .header("Authorization", "Bearer " + rmToken))
                .andExpect(status().is4xxClientError());

        // RISK rejects -> returns to original maker for correction
        mockMvc.perform(post("/api/workflow/tasks/" + task.getId() + "/reject")
                        .param("comments", "Attach environmental clearance memo")
                        .header("Authorization", "Bearer " + riskToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        WorkflowTask afterRiskReject = workflowTaskRepository.findById(task.getId()).orElseThrow();
        assertEquals("Returned", afterRiskReject.getStatus());
        assertEquals("RETURNED_TO_MAKER", afterRiskReject.getEsgReviewStatus());

        // Maker updates/resubmits -> re-enters PENDING_RISK_REVIEW
        mockMvc.perform(post("/api/workflow/tasks/" + task.getId() + "/resubmit")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        WorkflowTask afterResubmit = workflowTaskRepository.findById(task.getId()).orElseThrow();
        assertEquals("RISK", afterResubmit.getCandidateRole());
        assertEquals("PENDING_RISK_REVIEW", afterResubmit.getEsgReviewStatus());

        // RISK approves -> routes to preserved normal checker (NOT bypassed, NOT overwritten)
        mockMvc.perform(post("/api/workflow/tasks/" + task.getId() + "/approve")
                        .param("comments", "ESG compliance cleared")
                        .header("Authorization", "Bearer " + riskToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        WorkflowTask afterRisk = workflowTaskRepository.findById(task.getId()).orElseThrow();
        assertEquals(preservedRole, afterRisk.getCandidateRole());
        assertEquals("APPROVED", afterRisk.getEsgReviewStatus());
        assertEquals("uat_risk", afterRisk.getEsgReviewedBy());

        // Preserved Checker completes approval (either RM or BRMGR depending on configured stage 1)
        String checkerToken = "BRMGR".equalsIgnoreCase(preservedRole) ? login("uat_brmgr") : rmToken;
        mockMvc.perform(post("/api/workflow/tasks/" + task.getId() + "/approve")
                        .param("comments", "Checker approved after ESG")
                        .header("Authorization", "Bearer " + checkerToken))
                .andExpect(status().isOk());

        Collateral activeCol = collateralRepository.findById(createdCol.getId()).orElseThrow();
        assertEquals("Active", activeCol.getStatus());

        // Verify Audit trail recorded ESG review
        assertTrue(auditLogRepository.findAll().stream()
                .anyMatch(a -> createdCol.getId().equals(a.getEntityId()) && a.getActionType() != null && a.getActionType().contains("ESG")));

        // Verify Missing RISK user never auto-bypasses ESG stage
        User riskUser = userRepository.findByUsernameIgnoreCase("uat_risk").orElseThrow();
        boolean prevActive = riskUser.isActive();
        // Temporarily deactivate all RISK users
        List<User> allRiskUsers = userRepository.findAll().stream()
                .filter(u -> "RISK".equalsIgnoreCase(u.getRole()) && u.isActive())
                .toList();
        try {
            allRiskUsers.forEach(u -> { u.setActive(false); userRepository.save(u); });
            Collateral colNoRisk = new Collateral();
            colNoRisk.setId("col-no-risk-" + UUID.randomUUID().toString().substring(0, 6));
            colNoRisk.setCode("COL-NRISK-" + System.nanoTime() % 10000);
            colNoRisk.setCustomerId("cst-uat-a");
            colNoRisk.setType(bldgType);
            colNoRisk.setCategory(bldgCat);
            colNoRisk.setLocationCity("Addis Ababa");
            colNoRisk.setLocationAddress("Bole");
            colNoRisk.setValuationAmount(1_000_000);
            colNoRisk.setInsurableValue(900_000.0);
            colNoRisk.setHaircut(15);
            colNoRisk.setTitleDeedNumber("TD-NRISK-001");
            colNoRisk.setValuationDate(LocalDate.now().toString());
            colNoRisk.setBranch(BRANCH_A);
            colNoRisk.setOwningSegment(SEG);
            colNoRisk.setRequiresEsgReview(true);
            colNoRisk.setStatus("Pending Approval");
            mockMvc.perform(post("/api/collateral/register-with-allocations")
                            .header("Authorization", "Bearer " + roToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "collateral", colNoRisk,
                                    "allocations", List.of(),
                                    "documents", esgDocs,
                                    "exceptions", List.of(),
                                    "isDraft", false
                            ))))
                    .andExpect(status().isOk());

            WorkflowTask noRiskTask = workflowTaskRepository.findByEntityId(colNoRisk.getId()).get(0);
            assertEquals("RISK", noRiskTask.getCandidateRole(), "Must stay assigned to RISK even when no active RISK user exists");
            assertNull(noRiskTask.getCandidateUserId());
            assertEquals("PENDING_RISK_REVIEW", noRiskTask.getEsgReviewStatus());
            assertNotNull(noRiskTask.getAssignedApproverName());
        } finally {
            allRiskUsers.forEach(u -> { u.setActive(true); userRepository.save(u); });
            riskUser.setActive(prevActive);
            userRepository.save(riskUser);
        }
    }

    @Test
    @DisplayName("#5: Cross-Branch Discovery Visibility Restriction & Scope Protection")
    void testCrossBranchDiscoveryAndMasking() throws Exception {
        String roAToken = login("uat_ro");

        Collateral colB = new Collateral();
        colB.setId("col-uat-xb-" + UUID.randomUUID().toString().substring(0, 6));
        colB.setCode("COL-XB-" + System.nanoTime() % 10000);
        colB.setCustomerId("cst-uat-b");
        colB.setType("Property");
        colB.setCategory("Building & CDT");
        colB.setValuationAmount(2_000_000);
        colB.setHaircut(20); // NSV = 1,600,000
        colB.setBranch(BRANCH_B);
        colB.setOwningSegment(SEG);
        colB.setStatus("Active");
        colB.setAuthStat("A");
        colB.setRecordStat("O");
        collateralRepository.save(colB);

        LoanAccount facA = new LoanAccount();
        facA.setId("ln-uat-xb-a-" + UUID.randomUUID().toString().substring(0, 6));
        facA.setLoanReference("LN-XB-A-" + System.nanoTime() % 10000);
        facA.setCustomerId("cst-uat-a");
        facA.setBranch(BRANCH_A);
        facA.setSegment(SEG);
        facA.setFacilityType("Term Loan");
        facA.setApprovedLimit(1_000_000);
        facA.setOutstandingBalance(800_000);
        facA.setStatus("Active");
        loanAccountRepository.save(facA);

        // 1. Out-of-branch full detail access must be denied
        mockMvc.perform(get("/api/collateral/" + colB.getId())
                        .header("Authorization", "Bearer " + roAToken))
                .andExpect(status().is4xxClientError());

        // 2. Cross-branch discovery endpoint returns restricted 4-field summary
        MvcResult discRes = mockMvc.perform(get("/api/collaterals/cross-branch-discovery")
                        .param("query", colB.getCode())
                        .header("Authorization", "Bearer " + roAToken))
                .andExpect(status().isOk())
                .andReturn();
        List<CrossBranchCollateralSummaryDto> summaries = Arrays.asList(
                objectMapper.readValue(discRes.getResponse().getContentAsString(), CrossBranchCollateralSummaryDto[].class));
        CrossBranchCollateralSummaryDto match = summaries.stream()
                .filter(s -> colB.getCode().equals(s.getCode()))
                .findFirst()
                .orElseThrow();
        assertFalse(match.isInOwnScope());
        assertEquals(BRANCH_B, match.getRegisteredBranch());
        assertEquals(1_600_000.0, match.getAvailableValue(), 0.01);

        // 3. Eligible collaterals for facility masks out-of-branch owner & customer info
        MvcResult candRes = mockMvc.perform(get("/api/facilities/" + facA.getId() + "/eligible-collaterals")
                        .param("includeCrossBranch", "true")
                        .header("Authorization", "Bearer " + roAToken))
                .andExpect(status().isOk())
                .andReturn();
        List<CollateralCandidateDto> cands = Arrays.asList(
                objectMapper.readValue(candRes.getResponse().getContentAsString(), CollateralCandidateDto[].class));
        CollateralCandidateDto masked = cands.stream()
                .filter(c -> colB.getId().equals(c.getId()))
                .findFirst()
                .orElseThrow();
        assertTrue(masked.isCrossBranchRestricted());
        assertNull(masked.getCustomerId());
        assertNull(masked.getCustomerName());
        assertNull(masked.getLegalOwnerNames());
        assertEquals(0.0, masked.getNetCollateralValue(), 0.01);
        assertEquals(1_600_000.0, masked.getAvailableCapacity(), 0.01);
    }

    @Test
    @DisplayName("#6A, #6B, #6C: Release Without DMS Block, Custom Maker Reason, Return & Resubmit")
    void testCollateralReleaseNoDmsAndReturnResubmit() throws Exception {
        String roToken = login("uat_ro");
        String rmToken = login("uat_rm");

        Collateral col = new Collateral();
        col.setId("col-uat-rel-" + UUID.randomUUID().toString().substring(0, 6));
        col.setCode("COL-REL-" + System.nanoTime() % 10000);
        col.setCustomerId("cst-uat-a");
        col.setType("Property");
        col.setCategory("Building & CDT");
        col.setValuationAmount(1_000_000);
        col.setHaircut(10);
        col.setBranch(BRANCH_A);
        col.setOwningSegment(SEG);
        col.setStatus("Active");
        col.setAuthStat("A");
        col.setRecordStat("O");
        collateralRepository.save(col);

        // Pre-release impact check must pass without requiring a DMS release document
        PreReleaseImpactAssessmentDto impact = earlyCollateralReleaseService.performPreReleaseImpactAssessment(col.getId(), null);
        assertTrue(impact.isConditionEReleaseDocumentsFiled(), "Unsupported DMS release doc blocking must be removed");
        assertTrue(impact.isCanProceedWithRelease());

        // Submit release with custom maker reason
        MvcResult createRel = mockMvc.perform(post("/api/collateral-release/requests")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "collateralId", col.getId(),
                                "reason", "Collateral substitution approved by Credit"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        CollateralReleaseRequest relReq = objectMapper.readValue(createRel.getResponse().getContentAsString(), CollateralReleaseRequest.class);
        assertEquals("Collateral substitution approved by Credit", relReq.getReason());

        WorkflowTask task = workflowTaskRepository.findByEntityId(relReq.getId()).get(0);

        // RM returns release request for correction
        mockMvc.perform(post("/api/workflow/tasks/" + task.getId() + "/return")
                        .param("correctionNote", "Include substitute collateral reference")
                        .header("Authorization", "Bearer " + rmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        assertEquals("Returned", workflowTaskRepository.findById(task.getId()).orElseThrow().getStatus());

        Collateral colAfterReturn = collateralRepository.findById(col.getId()).orElseThrow();
        assertNotEquals("Draft", colAfterReturn.getStatus(), "Returned release must not regress collateral status to Draft");

        // Maker edits reason and resubmits via PUT /api/collateral-release/requests/{id}
        mockMvc.perform(put("/api/collateral-release/requests/" + relReq.getId())
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "reason", "Substitution completed with COL-SUB-991"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reason").value("Substitution completed with COL-SUB-991"))
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));

        WorkflowTask resubmitted = workflowTaskRepository.findById(task.getId()).orElseThrow();
        assertEquals("Pending", resubmitted.getStatus());

        // Checker approves resubmitted release
        String checkerToken = "BRMGR".equalsIgnoreCase(resubmitted.getCandidateRole()) ? login("uat_brmgr") : rmToken;
        mockMvc.perform(post("/api/workflow/tasks/" + task.getId() + "/approve")
                        .param("comments", "Approved after correction")
                        .header("Authorization", "Bearer " + checkerToken))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("#7: Facility Allows Only One Primary Collateral Linkage")
    void testFacilityPrimarySecondaryRule() throws Exception {
        String roToken = login("uat_ro");

        LoanAccount fac = new LoanAccount();
        fac.setId("ln-uat-prim-" + UUID.randomUUID().toString().substring(0, 6));
        fac.setLoanReference("LN-PRIM-" + System.nanoTime() % 10000);
        fac.setCustomerId("cst-uat-a");
        fac.setBranch(BRANCH_A);
        fac.setSegment(SEG);
        fac.setFacilityType("Term Loan");
        fac.setApprovedLimit(2_000_000);
        fac.setOutstandingBalance(1_500_000);
        fac.setStatus("Active");
        loanAccountRepository.save(fac);

        Collateral c1 = new Collateral();
        c1.setId("col-p1-" + UUID.randomUUID().toString().substring(0, 6));
        c1.setCode("COL-P1-" + System.nanoTime() % 10000);
        c1.setCustomerId("cst-uat-a");
        c1.setType("Property");
        c1.setCategory("Building & CDT");
        c1.setValuationAmount(1_000_000);
        c1.setHaircut(10);
        c1.setBranch(BRANCH_A);
        c1.setOwningSegment(SEG);
        c1.setStatus("Active");
        c1.setAuthStat("A");
        c1.setRecordStat("O");
        collateralRepository.save(c1);

        Collateral c2 = new Collateral();
        c2.setId("col-p2-" + UUID.randomUUID().toString().substring(0, 6));
        c2.setCode("COL-P2-" + System.nanoTime() % 10000);
        c2.setCustomerId("cst-uat-a");
        c2.setType("Property");
        c2.setCategory("Building & CDT");
        c2.setValuationAmount(1_000_000);
        c2.setHaircut(10);
        c2.setBranch(BRANCH_A);
        c2.setOwningSegment(SEG);
        c2.setStatus("Active");
        c2.setAuthStat("A");
        c2.setRecordStat("O");
        collateralRepository.save(c2);

        // Link 1st Collateral as Primary
        RelationshipRequestDto req1 = new RelationshipRequestDto();
        req1.setCollateralId(c1.getId());
        req1.setLoanAccountId(fac.getId());
        req1.setAllocatedAmount(500_000);
        req1.setLinkageType("Primary");
        req1.setEffectiveDate(LocalDate.now().toString());
        req1.setFinalSubmission(true);
        mockMvc.perform(post("/api/collateral-facility-links")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.linkageType").value("Primary"));

        // Attempting 2nd Primary Collateral on the SAME facility must fail
        RelationshipRequestDto req2Primary = new RelationshipRequestDto();
        req2Primary.setCollateralId(c2.getId());
        req2Primary.setLoanAccountId(fac.getId());
        req2Primary.setAllocatedAmount(500_000);
        req2Primary.setLinkageType("Primary");
        req2Primary.setEffectiveDate(LocalDate.now().toString());
        req2Primary.setFinalSubmission(true);
        mockMvc.perform(post("/api/collateral-facility-links")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req2Primary)))
                .andExpect(status().isBadRequest());

        // Linking 2nd Collateral as Secondary on the same facility must succeed
        req2Primary.setLinkageType("Secondary");
        mockMvc.perform(post("/api/collateral-facility-links")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req2Primary)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.linkageType").value("Secondary"));
    }

    @Test
    @DisplayName("#10, #11, #12, #13, #17, #18: Haircut<=100%, IP Location, Multi-CIF, 364-Day Cap, Cash-Equiv Tenor, Same-No Renewal")
    void testValidationRulesAndPolicyRenewal() throws Exception {
        String roToken = login("uat_ro");
        String rmToken = login("uat_rm");

        // #10 Haircut > 100% rejected on collateral creation
        Collateral badHaircut = new Collateral();
        badHaircut.setCode("COL-BADHC-" + System.nanoTime() % 10000);
        badHaircut.setCustomerId("cst-uat-a");
        badHaircut.setType("Vehicle");
        badHaircut.setCategory("Commercial Truck");
        badHaircut.setLocationCity("Addis Ababa");
        badHaircut.setLocationAddress("Bole");
        badHaircut.setValuationAmount(500_000);
        badHaircut.setHaircut(105);
        badHaircut.setValuationDate(LocalDate.now().toString());
        badHaircut.setBranch(BRANCH_A);
        badHaircut.setOwningSegment(SEG);
        mockMvc.perform(post("/api/collateral/register-with-allocations")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "collateral", badHaircut,
                                "allocations", List.of(),
                                "documents", List.of(),
                                "exceptions", List.of(),
                                "isDraft", false
                        ))))
                .andExpect(status().isBadRequest());

        // #12 Intellectual Property registers without Location
        CollateralTaxonomy createdIpTax = null;
        CollateralTaxonomy ipTax = collateralTaxonomyRepository.findAll().stream()
                .filter(t -> t.isActive() && ((t.getCategory() != null && t.getCategory().toLowerCase().contains("intellectual"))
                        || (t.getSubCategory() != null && t.getSubCategory().toLowerCase().contains("intellectual"))))
                .findFirst().orElse(null);
        if (ipTax == null) {
            createdIpTax = new CollateralTaxonomy();
            createdIpTax.setId("tax-uat-ip-" + UUID.randomUUID().toString().substring(0, 6));
            createdIpTax.setCategory("Intangible Assets");
            createdIpTax.setSubCategory("Intellectual Property");
            createdIpTax.setFieldProfile("INTELLECTUAL_PROPERTY");
            createdIpTax.setInsuranceMandatory(false);
            createdIpTax.setMandatoryCoverageType("N/A");
            createdIpTax.setActive(true);
            ipTax = collateralTaxonomyRepository.save(createdIpTax);
        }
        try {
            String ipType = ipTax.getCategory();
            String ipCat = ipTax.getSubCategory() != null && !ipTax.getSubCategory().isBlank() ? ipTax.getSubCategory() : "Intellectual Property";

            Collateral ipCol = new Collateral();
            ipCol.setId("col-ip-" + UUID.randomUUID().toString().substring(0, 6));
            ipCol.setCode("COL-IP-" + System.nanoTime() % 10000);
            ipCol.setCustomerId("cst-uat-a");
            ipCol.setType(ipType);
            ipCol.setCategory(ipCat);
            ipCol.setIpRegistrationNumber("ET-PAT-2026-009");
            ipCol.setValuationAmount(400_000);
            ipCol.setValuationDate(LocalDate.now().toString());
            ipCol.setHaircut(25);
            ipCol.setBranch(BRANCH_A);
            ipCol.setOwningSegment(SEG);
            ipCol.setStatus("Pending Approval");
            List<Map<String, Object>> ipDocs = List.of(
                    Map.of("type", "Intellectual Property Rights Registration Certificate", "name", "IP Cert", "fileName", "ip_cert.pdf", "fileSize", 1024),
                    Map.of("type", "Intellectual Property Registration Certificate", "name", "IP Extract", "fileName", "ip_extract.pdf", "fileSize", 1024),
                    Map.of("type", "Valuation Report", "name", "IP Valuation", "fileName", "ip_val.pdf", "fileSize", 1024)
            );
            mockMvc.perform(post("/api/collateral/register-with-allocations")
                            .header("Authorization", "Bearer " + roToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "collateral", ipCol,
                                    "allocations", List.of(),
                                    "documents", ipDocs,
                                    "exceptions", List.of(),
                                    "isDraft", false
                            ))))
                    .andExpect(status().isOk());
        } finally {
            if (createdIpTax != null) {
                collateralTaxonomyRepository.deleteById(createdIpTax.getId());
            }
        }

        // #17 Cash-equivalent exempt from linked facility maturity tenor block
        LoanAccount longLoan = new LoanAccount();
        longLoan.setId("ln-uat-long-" + UUID.randomUUID().toString().substring(0, 6));
        longLoan.setLoanReference("LN-LONG-" + System.nanoTime() % 10000);
        longLoan.setCustomerId("cst-uat-a");
        longLoan.setBranch(BRANCH_A);
        longLoan.setSegment(SEG);
        longLoan.setFacilityType("Term Loan");
        longLoan.setLineExpiryDate(LocalDate.now().plusYears(3).toString());
        longLoan.setApprovedLimit(1_000_000);
        longLoan.setOutstandingBalance(800_000);
        longLoan.setStatus("Active");
        loanAccountRepository.save(longLoan);

        Collateral cashCol = new Collateral();
        cashCol.setId("col-cash-" + UUID.randomUUID().toString().substring(0, 6));
        cashCol.setCode("COL-CASH-" + System.nanoTime() % 10000);
        cashCol.setCustomerId("cst-uat-a");
        cashCol.setType("Cash Deposit / Fixed Deposit Receipt");
        cashCol.setCategory("Blocked Cash");
        cashCol.setValuationAmount(1_000_000);
        cashCol.setInsurableValue(0.0);
        cashCol.setHaircut(0);
        cashCol.setBranch(BRANCH_A);
        cashCol.setOwningSegment(SEG);
        cashCol.setStatus("Active");
        cashCol.setAuthStat("A");
        cashCol.setRecordStat("O");
        collateralRepository.save(cashCol);

        LoanCollateralLink cashLink = new LoanCollateralLink();
        cashLink.setId("lnk-cash-" + UUID.randomUUID().toString().substring(0, 6));
        cashLink.setCollateralId(cashCol.getId());
        cashLink.setLoanAccountId(longLoan.getId());
        cashLink.setFacilityId(longLoan.getId());
        cashLink.setCustomerId("cst-uat-a");
        cashLink.setAllocatedAmount(800_000);
        cashLink.setLinkageType("Primary");
        cashLink.setStatus("Active");
        linkRepository.save(cashLink);

        InsurancePolicy cashPol = new InsurancePolicy();
        cashPol.setPolicyNumber("POL-CASH-" + System.nanoTime() % 100000);
        cashPol.setCollateralId(cashCol.getId());
        cashPol.setCustomerId("cst-uat-a");
        cashPol.setInsurerName("UAT National Insurance S.C.");
        cashPol.setCoverageType("Fire and Lightning insurance");
        cashPol.setInsuredAmount(100_000);
        cashPol.setPremium(1_000);
        cashPol.setEffectiveDate(LocalDate.now().toString());
        cashPol.setExpiryDate(LocalDate.now().plusDays(180).toString()); // earlier than 3-year loan maturity
        assertDoesNotThrow(() -> validationService.validatePolicy(cashPol),
                "Cash-equivalent collateral must be exempt from facility maturity tenor blocking");
        PolicyPreValidationResultDto cashPreVal = validationService.evaluatePolicyPreValidation(
                cashPol,
                List.of(Map.of("type", "Insurance Policy Schedule", "name", "Schedule", "fileName", "sched.pdf", "fileSize", 1024)));
        assertTrue(cashPreVal.getChecks().stream().noneMatch(c -> "POLICY_EXPIRY_BEFORE_MATURITY".equals(c.getCode())),
                "Cash-equivalent pre-validation must not flag facility maturity tenor block");

        // #13 > 364 days (including 365 leap-year boundary) must fail
        InsurancePolicy over364 = new InsurancePolicy();
        over364.setPolicyNumber("POL-365-" + System.nanoTime() % 100000);
        over364.setCollateralId(cashCol.getId());
        over364.setCustomerId("cst-uat-a");
        over364.setInsurerName("UAT National Insurance S.C.");
        over364.setCoverageType("Fire and Lightning insurance");
        over364.setInsuredAmount(100_000);
        over364.setPremium(1_000);
        over364.setEffectiveDate("2028-02-28");
        over364.setExpiryDate("2029-02-27"); // 2028 is leap year -> 365 days!
        IllegalArgumentException capEx = assertThrows(IllegalArgumentException.class,
                () -> validationService.validatePolicy(over364));
        assertTrue(capEx.getMessage().contains("364"), "Unexpected message: " + capEx.getMessage());

        // Exact 364 days across leap year passes
        over364.setExpiryDate("2029-02-26"); // 364 days
        assertDoesNotThrow(() -> validationService.validatePolicy(over364));

        // #11 Multiple policies under the same CIF allowed + #18 Renewal with same policy number succeeds
        Collateral colProp = new Collateral();
        colProp.setId("col-prop-cif-" + UUID.randomUUID().toString().substring(0, 6));
        colProp.setCode("COL-PROP-" + System.nanoTime() % 10000);
        colProp.setCustomerId("cst-uat-a");
        colProp.setType("Property");
        colProp.setCategory("Building & CDT");
        colProp.setValuationAmount(1_000_000);
        colProp.setInsurableValue(1_000_000.0);
        colProp.setHaircut(10);
        colProp.setBranch(BRANCH_A);
        colProp.setOwningSegment(SEG);
        colProp.setStatus("Active");
        colProp.setAuthStat("A");
        colProp.setRecordStat("O");
        collateralRepository.save(colProp);

        InsurancePolicy existingActive = new InsurancePolicy();
        existingActive.setId("pol-cif-1-" + UUID.randomUUID().toString().substring(0, 6));
        existingActive.setPolicyNumber("POL-MULTI-001-" + System.nanoTime() % 10000);
        existingActive.setCollateralId(colProp.getId());
        existingActive.setCustomerId("cst-uat-a");
        existingActive.setInsurerName("UAT National Insurance S.C.");
        existingActive.setCoverageType("Fire and Lightning insurance");
        existingActive.setInsuredAmount(500_000);
        existingActive.setPremium(2_500);
        existingActive.setEffectiveDate(LocalDate.now().toString());
        existingActive.setExpiryDate(LocalDate.now().plusDays(300).toString());
        existingActive.setStatus("Active");
        existingActive.setAuthStat("A");
        insurancePolicyRepository.save(existingActive);

        // Second legitimate policy under same CIF validates cleanly
        InsurancePolicy secondUnderSameCif = new InsurancePolicy();
        secondUnderSameCif.setPolicyNumber("POL-MULTI-002-" + System.nanoTime() % 10000);
        secondUnderSameCif.setCollateralId(colProp.getId());
        secondUnderSameCif.setCustomerId("cst-uat-a");
        secondUnderSameCif.setInsurerName("UAT National Insurance S.C.");
        secondUnderSameCif.setCoverageType("Fire and Lightning insurance");
        secondUnderSameCif.setInsuredAmount(500_000);
        secondUnderSameCif.setPremium(2_500);
        secondUnderSameCif.setEffectiveDate(LocalDate.now().toString());
        secondUnderSameCif.setExpiryDate(LocalDate.now().plusDays(364).toString());
        assertDoesNotThrow(() -> validationService.validatePolicy(secondUnderSameCif));

        // #18 Renewal keeping exact same policyNumber with <= 364 days succeeds & moves predecessor to Renewed
        Map<String, Object> renewBody = Map.of(
                "policyNumber", existingActive.getPolicyNumber(),
                "insuredAmount", 1_000_000,
                "premium", 4_500,
                "effectiveDate", LocalDate.now().toString(),
                "expiryDate", LocalDate.now().plusDays(364).toString(),
                "documents", List.of(Map.of(
                        "type", "Insurance Policy Schedule",
                        "name", "Renewed Policy Schedule",
                        "fileName", "renewed_schedule.pdf",
                        "fileSize", 1024
                ))
        );
        MvcResult renewRes = mockMvc.perform(post("/api/policies/" + existingActive.getId() + "/renew")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(renewBody)))
                .andExpect(status().isOk())
                .andReturn();
        InsurancePolicy renewed = objectMapper.convertValue(
                objectMapper.readTree(renewRes.getResponse().getContentAsString()).get("policy"),
                InsurancePolicy.class);
        assertEquals(existingActive.getPolicyNumber(), renewed.getPolicyNumber());
        assertEquals(existingActive.getId(), renewed.getRenewedFromPolicyId());

        // Approve the renewal via checker and ensure old policy becomes Renewed and new becomes Active (no duplicate active rows!)
        WorkflowTask renewTask = workflowTaskRepository.findByEntityId(renewed.getId()).get(0);
        String renewCheckerToken = "BRMGR".equalsIgnoreCase(renewTask.getCandidateRole()) ? login("uat_brmgr") : rmToken;
        mockMvc.perform(post("/api/workflow/tasks/" + renewTask.getId() + "/approve")
                        .param("comments", "Renewal approved with same insurer number")
                        .header("Authorization", "Bearer " + renewCheckerToken))
                .andExpect(status().isOk());

        assertEquals("Renewed", insurancePolicyRepository.findById(existingActive.getId()).orElseThrow().getStatus());
        assertEquals("Active", insurancePolicyRepository.findById(renewed.getId()).orElseThrow().getStatus());
    }

    @Test
    @DisplayName("Renewal: Same insurer with changed policy number AND switching to different insurer")
    void testRenewalWithDifferentInsurerAndChangedPolicyNumber() throws Exception {
        String roToken = login("uat_ro");
        String rmToken = login("uat_rm");

        if (approvedInsurerRepository.findById("ins-uat-nyala").isEmpty()) {
            ApprovedInsurer altIns = new ApprovedInsurer();
            altIns.setId("ins-uat-nyala");
            altIns.setName("UAT Nyala Insurance S.C.");
            altIns.setActive(true);
            approvedInsurerRepository.save(altIns);
        }

        Collateral col = new Collateral();
        col.setId("col-ren-ins-" + UUID.randomUUID().toString().substring(0, 6));
        col.setCode("COL-RENINS-" + System.nanoTime() % 10000);
        col.setCustomerId("cst-uat-a");
        col.setType("Property");
        col.setCategory("Building & CDT");
        col.setValuationAmount(1_000_000);
        col.setInsurableValue(1_000_000.0);
        col.setHaircut(10);
        col.setBranch(BRANCH_A);
        col.setOwningSegment(SEG);
        col.setStatus("Active");
        col.setAuthStat("A");
        col.setRecordStat("O");
        collateralRepository.save(col);

        InsurancePolicy p1 = new InsurancePolicy();
        p1.setId("pol-ren-base-" + UUID.randomUUID().toString().substring(0, 6));
        p1.setPolicyNumber("POL-REN-BASE-" + System.nanoTime() % 10000);
        p1.setCollateralId(col.getId());
        p1.setCustomerId("cst-uat-a");
        p1.setInsurerId("ins-uat-test");
        p1.setInsurerName("UAT National Insurance S.C.");
        p1.setCoverageType("Fire and Lightning insurance");
        p1.setInsuredAmount(1_000_000);
        p1.setPremium(4_500);
        p1.setEffectiveDate(LocalDate.now().minusDays(300).toString());
        p1.setExpiryDate(LocalDate.now().plusDays(15).toString());
        p1.setStatus("Active");
        p1.setAuthStat("A");
        insurancePolicyRepository.save(p1);

        List<Map<String, Object>> schedDocs = List.of(Map.of(
                "type", "Insurance Policy Schedule",
                "name", "Renewal Schedule",
                "fileName", "ren_sched.pdf",
                "fileSize", 1024
        ));

        // Scenario A: Same insurer + changed policy number
        String changedNum = "POL-REN-NEW-" + System.nanoTime() % 10000;
        MvcResult renA = mockMvc.perform(post("/api/policies/" + p1.getId() + "/renew")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "policyNumber", changedNum,
                                "insurerId", "ins-uat-test",
                                "insurerName", "UAT National Insurance S.C.",
                                "insuredAmount", 1_000_000,
                                "premium", 4_800,
                                "effectiveDate", LocalDate.now().plusDays(15).toString(),
                                "expiryDate", LocalDate.now().plusDays(379).toString(),
                                "documents", schedDocs
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        InsurancePolicy p2 = objectMapper.convertValue(
                objectMapper.readTree(renA.getResponse().getContentAsString()).get("policy"), InsurancePolicy.class);
        assertEquals(changedNum, p2.getPolicyNumber());
        assertEquals("UAT National Insurance S.C.", p2.getInsurerName());

        WorkflowTask taskA = workflowTaskRepository.findByEntityId(p2.getId()).get(0);
        String checkerTokenA = "BRMGR".equalsIgnoreCase(taskA.getCandidateRole()) ? login("uat_brmgr") : rmToken;
        mockMvc.perform(post("/api/workflow/tasks/" + taskA.getId() + "/approve")
                        .param("comments", "Same insurer new number approved")
                        .header("Authorization", "Bearer " + checkerTokenA))
                .andExpect(status().isOk());
        assertEquals("Active", insurancePolicyRepository.findById(p2.getId()).orElseThrow().getStatus());

        // Scenario B: Different insurer selected on renewal of p2
        String switchedNum = "POL-REN-NYALA-" + System.nanoTime() % 10000;
        MvcResult renB = mockMvc.perform(post("/api/policies/" + p2.getId() + "/renew")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "policyNumber", switchedNum,
                                "insurerId", "ins-uat-nyala",
                                "insurerName", "UAT Nyala Insurance S.C.",
                                "insuredAmount", 1_000_000,
                                "premium", 5_100,
                                "effectiveDate", LocalDate.now().plusDays(379).toString(),
                                "expiryDate", LocalDate.now().plusDays(740).toString(),
                                "documents", schedDocs
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        InsurancePolicy p3 = objectMapper.convertValue(
                objectMapper.readTree(renB.getResponse().getContentAsString()).get("policy"), InsurancePolicy.class);
        assertEquals("ins-uat-nyala", p3.getInsurerId());
        assertEquals("UAT Nyala Insurance S.C.", p3.getInsurerName());
        assertEquals(switchedNum, p3.getPolicyNumber());

        WorkflowTask taskB = workflowTaskRepository.findByEntityId(p3.getId()).get(0);
        String checkerTokenB = "BRMGR".equalsIgnoreCase(taskB.getCandidateRole()) ? login("uat_brmgr") : rmToken;
        mockMvc.perform(post("/api/workflow/tasks/" + taskB.getId() + "/approve")
                        .param("comments", "Switched insurer renewal approved")
                        .header("Authorization", "Bearer " + checkerTokenB))
                .andExpect(status().isOk());

        InsurancePolicy finalP3 = insurancePolicyRepository.findById(p3.getId()).orElseThrow();
        assertEquals("Active", finalP3.getStatus());
        assertEquals("ins-uat-nyala", finalP3.getInsurerId());
        assertEquals("UAT Nyala Insurance S.C.", finalP3.getInsurerName());
        assertEquals("Renewed", insurancePolicyRepository.findById(p2.getId()).orElseThrow().getStatus());
    }

    @Test
    @DisplayName("Consolidated Issue 1: Release Security validate returns activeLoans cleanly, prevents duplicates, and enforces Maker-Checker with Reject/Approve")
    void testReleaseSecurityValidationRejectionAndApprovalWorkflow() throws Exception {
        String roToken = login("uat_ro");
        String rmToken = login("uat_rm");

        Collateral col = new Collateral();
        col.setId("col-rel-uat-" + UUID.randomUUID().toString().substring(0, 6));
        col.setCode("COL-RELUAT-" + System.nanoTime() % 10000);
        col.setCustomerId("cst-uat-a");
        col.setType("Property");
        col.setCategory("Commercial Building");
        col.setValuationAmount(10_000_000);
        col.setInsurableValue(8_000_000.0);
        col.setHaircut(20);
        col.setBranch(BRANCH_A);
        col.setOwningSegment(SEG);
        col.setStatus("Active");
        col.setAuthStat("A");
        col.setRecordStat("O");
        collateralRepository.save(col);

        LoanAccount loan = new LoanAccount();
        loan.setId("fac-rel-uat-" + UUID.randomUUID().toString().substring(0, 6));
        loan.setLoanReference("LN-REL-" + System.nanoTime() % 10000);
        loan.setCustomerId("cst-uat-a");
        loan.setFacilityType("Term Loan");
        loan.setApprovedLimit(5_000_000);
        loan.setOutstandingBalance(2_500_000);
        loan.setBranch(BRANCH_A);
        loan.setSegment(SEG);
        loan.setRmUserId("uat_rm");
        loan.setStatus("Active");
        loanAccountRepository.save(loan);

        LoanCollateralLink link = new LoanCollateralLink();
        link.setId("lnk-rel-uat-" + UUID.randomUUID().toString().substring(0, 6));
        link.setCollateralId(col.getId());
        link.setLoanAccountId(loan.getId());
        link.setFacilityId(loan.getId());
        link.setAllocatedAmount(5_000_000);
        link.setLinkageType("Primary");
        link.setStatus("Active");
        link.setAuthStat("A");
        link.setRecordStat("O");
        linkRepository.save(link);

        // 1. Validate release while loan has balance -> canRelease=false AND activeLoans populated (not null)
        MvcResult blockedValRes = mockMvc.perform(get("/api/collateral/validate-release")
                        .param("collateralId", col.getId())
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode blockedJson = objectMapper.readTree(blockedValRes.getResponse().getContentAsString());
        assertFalse(blockedJson.get("canRelease").asBoolean());
        assertTrue(blockedJson.get("activeLoans").isArray());
        assertTrue(blockedJson.get("activeLoans").toString().contains(loan.getLoanReference()));
        assertTrue(blockedJson.get("pendingExposure").asDouble() > 0);

        // Settle loan balance
        loan.setOutstandingBalance(0.0);
        loan.setStatus("Closed");
        loanAccountRepository.save(loan);

        // 2. Submit release via /api/collateral/{id}/request-release with explicit maker reason
        MvcResult reqRes = mockMvc.perform(post("/api/collateral/" + col.getId() + "/request-release")
                        .param("reason", "Collateral substitution approved by Credit Committee")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode reqJson = objectMapper.readTree(reqRes.getResponse().getContentAsString());
        String taskId = reqJson.get("workflowTaskId").asText();
        String relReqId = reqJson.get("releaseRequestId").asText();
        assertNotNull(taskId);
        assertEquals("Release Pending", collateralRepository.findById(col.getId()).orElseThrow().getStatus());
        assertEquals("Collateral substitution approved by Credit Committee",
                releaseRequestRepository.findById(relReqId).orElseThrow().getReason());

        // 3. Duplicate pending release must be blocked across both endpoints
        mockMvc.perform(post("/api/collateral/" + col.getId() + "/request-release")
                        .param("reason", "Duplicate attempt")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().is4xxClientError());

        // 4. Maker self-approval blocked
        mockMvc.perform(post("/api/workflow/tasks/" + taskId + "/approve")
                        .param("comments", "Self approve attempt")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().is4xxClientError());

        // 5. Checker rejects release -> collateral returns to Active (unreleased), request is REJECTED
        mockMvc.perform(post("/api/workflow/tasks/" + taskId + "/reject")
                        .param("comments", "Hold collateral pending audit clearance")
                        .header("Authorization", "Bearer " + rmToken))
                .andExpect(status().isOk());

        Collateral afterReject = collateralRepository.findById(col.getId()).orElseThrow();
        assertEquals("Active", afterReject.getStatus());
        assertNull(afterReject.getActiveReleaseRequestId());
        assertEquals("REJECTED", releaseRequestRepository.findById(relReqId).orElseThrow().getStatus());

        // 6. Maker re-submits -> Checker approves -> ReleaseRequest becomes APPROVED
        MvcResult reqRes2 = mockMvc.perform(post("/api/collateral/" + col.getId() + "/request-release")
                        .param("reason", "Audit clearance received; borrower requested release")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk())
                .andReturn();
        String taskId2 = objectMapper.readTree(reqRes2.getResponse().getContentAsString()).get("workflowTaskId").asText();
        String relReqId2 = objectMapper.readTree(reqRes2.getResponse().getContentAsString()).get("releaseRequestId").asText();

        mockMvc.perform(post("/api/workflow/tasks/" + taskId2 + "/approve")
                        .param("comments", "Release authorized by checker")
                        .header("Authorization", "Bearer " + rmToken))
                .andExpect(status().isOk());
        assertEquals("APPROVED", releaseRequestRepository.findById(relReqId2).orElseThrow().getStatus());
    }

    @Test
    @DisplayName("Consolidated Issues 2 & 6: Underinsured report excludes 100%-covered assets & Branch/RM/Combined compliance reports return scoped data")
    void testUnderinsuredAndBranchRmComplianceReports() throws Exception {
        String roToken = login("uat_ro");

        // Ensure branch_ro user has home segment "Head Office" (simulating real AD/branch user profile)
        User branchRo = userRepository.findByUsernameIgnoreCase("uat_ro").orElseThrow();
        branchRo.setSegment("Head Office");
        userRepository.save(branchRo);

        Collateral fullyCoveredCol = new Collateral();
        fullyCoveredCol.setId("col-cov-ok-" + UUID.randomUUID().toString().substring(0, 6));
        fullyCoveredCol.setCode("COL-COV100-" + System.nanoTime() % 10000);
        fullyCoveredCol.setCustomerId("cst-uat-a");
        fullyCoveredCol.setType("Property");
        fullyCoveredCol.setCategory("Commercial Building");
        fullyCoveredCol.setValuationAmount(10_000_000);
        fullyCoveredCol.setInsurableValue(8_000_000.0);
        fullyCoveredCol.setHaircut(20);
        fullyCoveredCol.setBranch(BRANCH_A);
        fullyCoveredCol.setOwningSegment(SEG);
        fullyCoveredCol.setStatus("Active");
        fullyCoveredCol.setAuthStat("A");
        fullyCoveredCol.setRecordStat("O");
        collateralRepository.save(fullyCoveredCol);

        LoanAccount rmLoan = new LoanAccount();
        rmLoan.setId("fac-rpt-rm-" + UUID.randomUUID().toString().substring(0, 6));
        rmLoan.setLoanReference("LN-RPTRM-" + System.nanoTime() % 10000);
        rmLoan.setCustomerId("cst-uat-a");
        rmLoan.setFacilityType("Overdraft");
        rmLoan.setApprovedLimit(5_000_000);
        rmLoan.setOutstandingBalance(4_000_000);
        rmLoan.setBranch(BRANCH_A);
        rmLoan.setSegment(SEG);
        rmLoan.setRmUserId("uat_rm");
        rmLoan.setStatus("Active");
        loanAccountRepository.save(rmLoan);

        LoanCollateralLink rmLink = new LoanCollateralLink();
        rmLink.setId("lnk-rpt-" + UUID.randomUUID().toString().substring(0, 6));
        rmLink.setCollateralId(fullyCoveredCol.getId());
        rmLink.setLoanAccountId(rmLoan.getId());
        rmLink.setFacilityId(rmLoan.getId());
        rmLink.setAllocatedAmount(4_000_000);
        rmLink.setStatus("Active");
        rmLink.setAuthStat("A");
        rmLink.setRecordStat("O");
        linkRepository.save(rmLink);

        // Two active policies summing to 8,000,000 (100% of insurable value, >= 4M exposure), plus an Expired policy (ignored)
        InsurancePolicy act1 = new InsurancePolicy();
        act1.setId("pol-ok1-" + UUID.randomUUID().toString().substring(0, 6));
        act1.setPolicyNumber("POL-OK1-" + System.nanoTime() % 10000);
        act1.setCollateralId(fullyCoveredCol.getId());
        act1.setCustomerId("cst-uat-a");
        act1.setInsurerName("UAT National Insurance S.C.");
        act1.setCoverageType("Fire and Lightning insurance");
        act1.setInsuredAmount(5_000_000);
        act1.setPremium(20_000);
        act1.setEffectiveDate(LocalDate.now().minusDays(20).toString());
        act1.setExpiryDate(LocalDate.now().plusDays(15).toString());
        act1.setStatus("Expiring");
        act1.setAuthStat("A");
        act1.setRecordStat("O");
        insurancePolicyRepository.save(act1);

        InsurancePolicy act2 = new InsurancePolicy();
        act2.setId("pol-ok2-" + UUID.randomUUID().toString().substring(0, 6));
        act2.setPolicyNumber("POL-OK2-" + System.nanoTime() % 10000);
        act2.setCollateralId(fullyCoveredCol.getId());
        act2.setCustomerId("cst-uat-a");
        act2.setInsurerName("UAT National Insurance S.C.");
        act2.setCoverageType("Fire and Lightning insurance");
        act2.setInsuredAmount(3_000_000);
        act2.setPremium(12_000);
        act2.setEffectiveDate(LocalDate.now().minusDays(10).toString());
        act2.setExpiryDate(LocalDate.now().plusDays(200).toString());
        act2.setStatus("Active");
        act2.setAuthStat("A");
        act2.setRecordStat("O");
        insurancePolicyRepository.save(act2);

        InsurancePolicy expiredPol = new InsurancePolicy();
        expiredPol.setId("pol-exp-" + UUID.randomUUID().toString().substring(0, 6));
        expiredPol.setPolicyNumber("POL-EXP-" + System.nanoTime() % 10000);
        expiredPol.setCollateralId(fullyCoveredCol.getId());
        expiredPol.setCustomerId("cst-uat-a");
        expiredPol.setInsurerName("UAT National Insurance S.C.");
        expiredPol.setCoverageType("Fire and Lightning insurance");
        expiredPol.setInsuredAmount(9_000_000);
        expiredPol.setPremium(30_000);
        expiredPol.setEffectiveDate(LocalDate.now().minusDays(400).toString());
        expiredPol.setExpiryDate(LocalDate.now().minusDays(40).toString());
        expiredPol.setStatus("Expired");
        expiredPol.setAuthStat("A");
        expiredPol.setRecordStat("O");
        insurancePolicyRepository.save(expiredPol);

        // Genuine underinsured collateral in BRANCH_A
        Collateral underCol = new Collateral();
        underCol.setId("col-und-" + UUID.randomUUID().toString().substring(0, 6));
        underCol.setCode("COL-UND-" + System.nanoTime() % 10000);
        underCol.setCustomerId("cst-uat-a");
        underCol.setType("Property");
        underCol.setCategory("Building");
        underCol.setValuationAmount(5_000_000);
        underCol.setInsurableValue(4_000_000.0);
        underCol.setHaircut(10);
        underCol.setBranch(BRANCH_A);
        underCol.setOwningSegment(SEG);
        underCol.setStatus("Active");
        underCol.setAuthStat("A");
        underCol.setRecordStat("O");
        collateralRepository.save(underCol);

        // Hidden cross-branch collateral in BRANCH_B must not leak to BRANCH_A user
        Collateral branchBCol = new Collateral();
        branchBCol.setId("col-brb-" + UUID.randomUUID().toString().substring(0, 6));
        branchBCol.setCode("COL-BRB-" + System.nanoTime() % 10000);
        branchBCol.setCustomerId("cst-uat-b");
        branchBCol.setType("Property");
        branchBCol.setCategory("Commercial Building");
        branchBCol.setValuationAmount(5_000_000);
        branchBCol.setInsurableValue(5_000_000.0);
        branchBCol.setHaircut(10);
        branchBCol.setBranch(BRANCH_B);
        branchBCol.setOwningSegment(SEG);
        branchBCol.setStatus("Active");
        branchBCol.setAuthStat("A");
        branchBCol.setRecordStat("O");
        collateralRepository.save(branchBCol);

        // RPT-03 must NOT contain fullyCoveredCol or branchBCol, and MUST contain underCol
        MvcResult r3Res = mockMvc.perform(get("/api/reports/data")
                        .param("reportType", "RPT-03")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk())
                .andReturn();
        String r3Body = r3Res.getResponse().getContentAsString();
        assertFalse(r3Body.contains(fullyCoveredCol.getCode()), "100%-covered collateral must not appear in RPT-03");
        assertTrue(r3Body.contains(underCol.getCode()), "Genuinely uninsured/underinsured collateral must appear in RPT-03");
        assertFalse(r3Body.contains(branchBCol.getCode()), "Other branch collateral must stay scoped out");

        // RPT-12 Branch-Wise, RPT-13 RM-Wise, RPT-14 Combined must return BRANCH_A and RM data (not wiped out by Head Office segment)
        MvcResult r12Res = mockMvc.perform(get("/api/reports/data")
                        .param("reportType", "RPT-12")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk())
                .andReturn();
        String r12Body = r12Res.getResponse().getContentAsString();
        assertTrue(r12Body.contains(BRANCH_A));
        assertFalse(r12Body.contains(BRANCH_B));

        MvcResult r13Res = mockMvc.perform(get("/api/reports/data")
                        .param("reportType", "RPT-13")
                        .param("rm", "uat_rm")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(r13Res.getResponse().getContentAsString().contains("uat_rm"));

        MvcResult r14Res = mockMvc.perform(get("/api/reports/data")
                        .param("reportType", "RPT-14")
                        .param("branch", BRANCH_A)
                        .param("rm", "uat_rm")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk())
                .andReturn();
        String r14Body = r14Res.getResponse().getContentAsString();
        assertTrue(r14Body.contains(BRANCH_A));
        assertTrue(r14Body.contains("uat_rm"));

        // Restore uat_ro segment
        branchRo.setSegment(SEG);
        userRepository.save(branchRo);
    }

    @Test
    @DisplayName("Consolidated Issues 3, 4 & 7: Underinsured Exception BRMGR->RM flow, Policy Cancellation, and Lineage Renewal Over-Insurance")
    void testUnderinsuredExceptionCancellationAndLineageRenewal() throws Exception {
        String roToken = login("uat_ro");
        String brmgrToken = login("uat_brmgr");
        String rmToken = login("uat_rm");
        String riskToken = login("uat_risk");

        Collateral col = new Collateral();
        col.setId("col-exc-can-" + UUID.randomUUID().toString().substring(0, 6));
        col.setCode("COL-EXCCAN-" + System.nanoTime() % 10000);
        col.setCustomerId("cst-uat-a");
        col.setType("Property");
        col.setCategory("Commercial Building");
        col.setValuationAmount(10_000_000);
        col.setInsurableValue(10_000_000.0);
        col.setHaircut(10);
        col.setBranch(BRANCH_A);
        col.setOwningSegment(SEG);
        col.setStatus("Active");
        col.setAuthStat("A");
        col.setRecordStat("O");
        collateralRepository.save(col);

        List<Map<String, Object>> docPayload = List.of(Map.of(
                "type", "Insurance Policy Schedule",
                "name", "Policy Schedule",
                "fileName", "sched.pdf",
                "fileSize", 1024
        ));

        // Issue 3A: Genuine Sum Insured allocation overflow (10M allocated on 1M policy) must remain rejected
        Map<String, Object> overflowPolicyMap = new LinkedHashMap<>();
        overflowPolicyMap.put("policyNumber", "POL-OVF-" + System.nanoTime() % 10000);
        overflowPolicyMap.put("collateralId", col.getId());
        overflowPolicyMap.put("customerId", "cst-uat-a");
        overflowPolicyMap.put("insurerId", "ins-uat-test");
        overflowPolicyMap.put("insurerName", "UAT National Insurance S.C.");
        overflowPolicyMap.put("coverageType", "Fire and Lightning insurance");
        overflowPolicyMap.put("insuredAmount", 1_000_000);
        overflowPolicyMap.put("premium", 5_000);
        overflowPolicyMap.put("effectiveDate", LocalDate.now().toString());
        overflowPolicyMap.put("expiryDate", LocalDate.now().plusDays(360).toString());
        overflowPolicyMap.put("collateralAllocations", List.of(Map.of("collateralId", col.getId(), "allocatedInsuredAmount", 10_000_000)));
        Map<String, Object> overflowExcPayload = Map.of(
                "policy", overflowPolicyMap,
                "collateralId", col.getId(),
                "exceptionType", "Underinsured Collateral",
                "failedRequirement", "Coverage Adequacy Deficit",
                "reason", "Customer partial cover",
                "comments", "Overflow mismatch test",
                "documents", docPayload
        );
        MvcResult ovfRes = mockMvc.perform(post("/api/policies/submit-exception-request")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(overflowExcPayload)))
                .andExpect(status().is4xxClientError())
                .andReturn();
        assertTrue(ovfRes.getResponse().getContentAsString().contains("Allocation overflow"));

        // Issue 3B: Valid Underinsured Exception (1M Sum Insured & 1M allocated) approves cleanly through BRMGR -> RISK -> RM
        String excPolNum = "POL-UEXC-" + System.nanoTime() % 10000;
        Map<String, Object> validPolicyMap = new LinkedHashMap<>();
        validPolicyMap.put("policyNumber", excPolNum);
        validPolicyMap.put("collateralId", col.getId());
        validPolicyMap.put("customerId", "cst-uat-a");
        validPolicyMap.put("insurerId", "ins-uat-test");
        validPolicyMap.put("insurerName", "UAT National Insurance S.C.");
        validPolicyMap.put("coverageType", "Fire and Lightning insurance");
        validPolicyMap.put("insuredAmount", 1_000_000);
        validPolicyMap.put("premium", 5_000);
        validPolicyMap.put("effectiveDate", LocalDate.now().toString());
        validPolicyMap.put("expiryDate", LocalDate.now().plusDays(360).toString());
        validPolicyMap.put("collateralAllocations", List.of(Map.of("collateralId", col.getId(), "allocatedInsuredAmount", 1_000_000)));
        Map<String, Object> validExcPayload = Map.of(
                "policy", validPolicyMap,
                "collateralId", col.getId(),
                "exceptionType", "Underinsured Collateral",
                "failedRequirement", "Coverage Adequacy Deficit",
                "reason", "Partial coverage approved by committee",
                "comments", "Temporary waiver while second policy is issued",
                "documents", docPayload
        );
        MvcResult excSubRes = mockMvc.perform(post("/api/policies/submit-exception-request")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validExcPayload)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode excJson = objectMapper.readTree(excSubRes.getResponse().getContentAsString());
        String excId = excJson.get("exceptionId").asText();
        String polId = excJson.get("policyId").asText();

        WorkflowTask excTask = workflowTaskRepository.findByEntityId(excId).get(0);
        // Stage 1: BRMGR approves
        mockMvc.perform(post("/api/workflow/tasks/" + excTask.getId() + "/approve")
                        .param("comments", "BRMGR concurs with exception")
                        .header("Authorization", "Bearer " + brmgrToken))
                .andExpect(status().isOk());
        // Stage 2 (if exception workflow configured BRMGR -> RISK)
        WorkflowTask excTaskAfter1 = workflowTaskRepository.findById(excTask.getId()).orElseThrow();
        if ("Pending".equalsIgnoreCase(excTaskAfter1.getStatus())) {
            String nextToken = "RM".equalsIgnoreCase(excTaskAfter1.getCandidateRole()) ? rmToken : riskToken;
            mockMvc.perform(post("/api/workflow/tasks/" + excTask.getId() + "/approve")
                            .param("comments", "Exception cleared")
                            .header("Authorization", "Bearer " + nextToken))
                    .andExpect(status().isOk());
        }
        // Resumed parent policy task approved by RM without any Allocation Overflow
        WorkflowTask parentPolTask = workflowTaskRepository.findByEntityId(polId).stream()
                .filter(t -> "Insurance Policy".equalsIgnoreCase(t.getEntityType()))
                .findFirst().orElseThrow();
        String polCheckerToken = "BRMGR".equalsIgnoreCase(parentPolTask.getCandidateRole()) ? brmgrToken : rmToken;
        mockMvc.perform(post("/api/workflow/tasks/" + parentPolTask.getId() + "/approve")
                        .param("comments", "RM final authorization after exception clearance")
                        .header("Authorization", "Bearer " + polCheckerToken))
                .andExpect(status().isOk());
        assertEquals("Active", insurancePolicyRepository.findById(polId).orElseThrow().getStatus());

        // Issue 4: Cancel the active policy and approve cancellation -> Cancelled + links Cancelled + PolicyHistory preserved
        MvcResult canRes = mockMvc.perform(post("/api/policies/" + polId + "/cancel")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "reason", "Customer replaced insurance policy",
                                "documents", docPayload
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String canTaskId = objectMapper.readTree(canRes.getResponse().getContentAsString()).get("workflowTaskId").asText();
        WorkflowTask canTask = workflowTaskRepository.findById(canTaskId).orElseThrow();
        String canCheckerToken = "BRMGR".equalsIgnoreCase(canTask.getCandidateRole()) ? brmgrToken : rmToken;
        mockMvc.perform(post("/api/workflow/tasks/" + canTaskId + "/approve")
                        .param("comments", "Policy cancellation approved")
                        .header("Authorization", "Bearer " + canCheckerToken))
                .andExpect(status().isOk());
        InsurancePolicy cancelledPol = insurancePolicyRepository.findById(polId).orElseThrow();
        assertEquals("Cancelled", cancelledPol.getStatus());
        assertTrue(policyHistoryRepository.findByPolicyIdOrderByTimestampAsc(polId).stream()
                .anyMatch(h -> "CANCELLATION_APPROVED".equalsIgnoreCase(h.getEventType())));
        // Cancelling an already-cancelled policy must fail cleanly
        mockMvc.perform(post("/api/policies/" + polId + "/cancel")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Duplicate cancel"))))
                .andExpect(status().is4xxClientError());

        // Issue 7: Renewal of active replacement policy excludes itself & its replaced predecessor chain even if dates overlap
        InsurancePolicy legacyOrig = new InsurancePolicy();
        legacyOrig.setId("pol-leg-" + UUID.randomUUID().toString().substring(0, 6));
        legacyOrig.setPolicyNumber("POL-ORIG-" + System.nanoTime() % 10000);
        legacyOrig.setCollateralId(col.getId());
        legacyOrig.setCustomerId("cst-uat-a");
        legacyOrig.setInsurerId("ins-uat-test");
        legacyOrig.setInsurerName("UAT National Insurance S.C.");
        legacyOrig.setCoverageType("Fire and Lightning insurance");
        legacyOrig.setInsuredAmount(10_000_000);
        legacyOrig.setPremium(40_000);
        legacyOrig.setEffectiveDate(LocalDate.now().minusDays(200).toString());
        legacyOrig.setExpiryDate(LocalDate.now().plusDays(100).toString());
        legacyOrig.setStatus("Active");
        legacyOrig.setAuthStat("A");
        insurancePolicyRepository.save(legacyOrig);

        InsurancePolicy repPol = new InsurancePolicy();
        repPol.setId("pol-rep-" + UUID.randomUUID().toString().substring(0, 6));
        repPol.setPolicyNumber("POL-REP-" + System.nanoTime() % 10000);
        repPol.setCollateralId(col.getId());
        repPol.setCustomerId("cst-uat-a");
        repPol.setInsurerId("ins-uat-test");
        repPol.setInsurerName("UAT National Insurance S.C.");
        repPol.setCoverageType("Fire and Lightning insurance");
        repPol.setInsuredAmount(10_000_000);
        repPol.setPremium(40_000);
        repPol.setReplacesPolicyId(legacyOrig.getId());
        repPol.setPreviousPolicyId(legacyOrig.getId());
        repPol.setEffectiveDate(LocalDate.now().minusDays(10).toString());
        repPol.setExpiryDate(LocalDate.now().plusDays(350).toString());
        repPol.setStatus("Active");
        repPol.setAuthStat("A");
        insurancePolicyRepository.save(repPol);

        // Renewing repPol with a new number & overlapping effectiveDate excludes both repPol AND legacyOrig in its chain
        mockMvc.perform(post("/api/policies/" + repPol.getId() + "/renew")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "policyNumber", "POL-REN-CHAIN-" + System.nanoTime() % 10000,
                                "insuredAmount", 10_000_000,
                                "premium", 42_000,
                                "effectiveDate", LocalDate.now().toString(),
                                "expiryDate", LocalDate.now().plusDays(364).toString(),
                                "documents", docPayload
                        ))))
                .andExpect(status().isOk());
    }
}
