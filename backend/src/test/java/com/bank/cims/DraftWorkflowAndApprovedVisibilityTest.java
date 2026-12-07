package com.bank.cims;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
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

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
public class DraftWorkflowAndApprovedVisibilityTest {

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
    @Autowired private OwnershipDocumentRepository ownershipDocumentRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;

    private static final String TEST_PWD = "DraftPass#2026!";
    private static final String BRANCH_NAME = "Bole Special Branch";
    private static final String SEGMENT_NAME = "Corporate Banking";

    @BeforeEach
    void setupFixtures() {
        Branch branch = branchRepository.findByNameIgnoreCase(BRANCH_NAME).stream().findFirst().orElseGet(() -> {
            Branch b = new Branch();
            b.setId("brn-bole-draft-test");
            b.setCode("CBS-DRAFT-01");
            b.setCbsBranchCode("099");
            b.setName(BRANCH_NAME);
            b.setType("Branch");
            b.setActive(true);
            return branchRepository.save(b);
        });

        ensureUser("usr-draft-ro", "ro_draft", "RO", branch.getName(), SEGMENT_NAME);
        ensureUser("usr-draft-rm", "rm_draft", "RM", branch.getName(), SEGMENT_NAME);
        ensureUser("usr-draft-brmgr", "brmgr_draft", "BRMGR", branch.getName(), SEGMENT_NAME);
        ensureUser("usr-draft-exec", "exec_draft", "EXEC", "Head Office", "ALL");

        if (approvedInsurerRepository.findById("ins-draft-nyala").isEmpty()) {
            ApprovedInsurer ins = new ApprovedInsurer();
            ins.setId("ins-draft-nyala");
            ins.setName("Draft Test Insurance S.C.");
            ins.setActive(true);
            approvedInsurerRepository.save(ins);
        }

        Customer cust = customerRepository.findById("cst-draft-001").orElseGet(() -> {
            Customer c = new Customer();
            c.setId("cst-draft-001");
            c.setCif("CIF-DRAFT-001");
            c.setName("Draft Lifecycle Corp");
            c.setBranch(branch.getName());
            c.setSegment(SEGMENT_NAME);
            c.setStatus("Active");
            return customerRepository.save(c);
        });

        if (loanAccountRepository.findById("ln-draft-001").isEmpty()) {
            LoanAccount la = new LoanAccount();
            la.setId("ln-draft-001");
            la.setLoanReference("LN-DRAFT-001");
            la.setCustomerId(cust.getId());
            la.setBranch(branch.getName());
            la.setSegment(SEGMENT_NAME);
            la.setFacilityType("Term Loan");
            la.setApprovedLimit(5_000_000.0);
            la.setOutstandingBalance(4_000_000.0);
            la.setStatus("Active");
            loanAccountRepository.save(la);
        }
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private void ensureUser(String id, String username, String role, String branch, String segment) {
        User u = userRepository.findByUsernameIgnoreCase(username).orElseGet(User::new);
        if (u.getId() == null) u.setId(id);
        u.setUsername(username);
        u.setFullName(username.toUpperCase());
        u.setPassword(passwordEncoder.encode(TEST_PWD));
        u.setRole(role);
        u.setBranch(branch);
        u.setSegment(segment);
        u.setSegmentIds(segment);
        u.setActive(true);
        userRepository.save(u);
    }

    private String loginAndGetToken(String username) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", username, "password", TEST_PWD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    private String usernameForRole(String role) {
        String r = role == null ? "" : role.trim().toUpperCase();
        if ("RM".equals(r) || "SRM".equals(r) || "BRM".equals(r)) {
            return "rm_draft";
        }
        if ("BRMGR".equals(r)) {
            return "brmgr_draft";
        }
        return "exec_draft";
    }

    private List<String> approveAllPendingTasksAndCollectApproverUsernames(String entityId) throws Exception {
        List<String> approverUsernames = new ArrayList<>();
        for (int guard = 0; guard < 10; guard++) {
            List<WorkflowTask> pending = workflowTaskRepository.findByEntityId(entityId).stream()
                    .filter(t -> "Pending".equalsIgnoreCase(t.getStatus()))
                    .toList();
            if (pending.isEmpty()) break;
            WorkflowTask task = pending.get(0);
            String approverUsername = usernameForRole(task.getCandidateRole());
            approverUsernames.add(approverUsername);
            String approverToken = loginAndGetToken(approverUsername);
            mockMvc.perform(post("/api/workflow/tasks/" + task.getId() + "/approve")
                            .param("comments", "Verified and approved")
                            .header("Authorization", "Bearer " + approverToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
        }
        return approverUsernames;
    }

    @Test
    @DisplayName("Collateral Draft -> Re-login -> Edit -> Submit -> My Submissions for Maker/Checkers -> Approved Listing & Insurance Link Guard")
    void testCollateralDraftLifecycleSubmissionsAndApprovedEnforcement() throws Exception {
        String roToken = loginAndGetToken("ro_draft");
        String colId = "col-draft-e2e-1";
        String sampleBase64 = Base64.getEncoder().encodeToString("%PDF-1.4 sample title deed".getBytes(StandardCharsets.UTF_8));

        // 1. Save incomplete collateral draft
        Map<String, Object> draftCol = new LinkedHashMap<>();
        draftCol.put("id", colId);
        draftCol.put("code", "COL-DRFT-01");
        draftCol.put("customerId", "cst-draft-001");
        draftCol.put("branch", BRANCH_NAME);
        draftCol.put("owningSegment", SEGMENT_NAME);
        draftCol.put("category", "Immovable Properties");
        draftCol.put("type", "Buildings - Commercial");
        draftCol.put("description", "Initial commercial building draft");
        draftCol.put("valuationAmount", 8_000_000.0);
        draftCol.put("status", "Draft");
        draftCol.put("draftPayloadJson", "{\"currentStep\":1,\"note\":\"step1\"}");

        Map<String, Object> initialDoc = new LinkedHashMap<>();
        initialDoc.put("name", "Title Deed");
        initialDoc.put("type", "Title Deed");
        initialDoc.put("fileName", "title-deed-draft.pdf");
        initialDoc.put("fileContent", sampleBase64);
        initialDoc.put("fileSize", 1024);

        mockMvc.perform(post("/api/collateral/register-with-allocations")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "collateral", draftCol,
                                "allocations", List.of(),
                                "documents", List.of(initialDoc),
                                "isDraft", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.collateral.status").value("Draft"))
                .andExpect(jsonPath("$.collateral.draftPayloadJson").isNotEmpty());

        assertTrue(workflowTaskRepository.findByEntityId(colId).isEmpty(), "Saving draft must NOT trigger approval workflow");

        // Verify draft persists across logout / re-login and does NOT appear in My Submissions or approved endpoints
        String roReloginToken = loginAndGetToken("ro_draft");
        String draftsResp = mockMvc.perform(get("/api/workflow/drafts")
                        .header("Authorization", "Bearer " + roReloginToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(draftsResp.contains("COL-DRFT-01"), "Saved draft must remain available after re-login");

        String subsBeforeSubmit = mockMvc.perform(get("/api/workflow/my-submissions")
                        .header("Authorization", "Bearer " + roReloginToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertFalse(subsBeforeSubmit.contains(colId), "Draft must NOT appear under My Submissions");

        String pagedDuringDraft = mockMvc.perform(get("/api/collaterals/paged?page=0&size=50&q=COL-DRFT-01")
                        .header("Authorization", "Bearer " + roReloginToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertFalse(pagedDuringDraft.contains("COL-DRFT-01"), "Draft collateral must not appear in Collateral page");

        String eligibleDuringDraft = mockMvc.perform(get("/api/insurance/eligible-collaterals")
                        .header("Authorization", "Bearer " + roReloginToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertFalse(eligibleDuringDraft.contains("COL-DRFT-01"), "Draft collateral must not appear in insurance selection endpoint");

        // Backend enforcement: cannot link policy to Draft collateral
        Map<String, Object> illegalPol = new LinkedHashMap<>();
        illegalPol.put("policyNumber", "POL-ILLEGAL-DRAFT");
        illegalPol.put("collateralId", colId);
        illegalPol.put("insurerId", "ins-draft-nyala");
        illegalPol.put("insurerName", "Draft Test Insurance S.C.");
        illegalPol.put("coverageType", "Fire & Allied Perils");
        illegalPol.put("insuredAmount", 8_000_000.0);
        illegalPol.put("premium", 25_000.0);
        illegalPol.put("effectiveDate", LocalDate.now().toString());
        illegalPol.put("expiryDate", LocalDate.now().plusYears(1).toString());

        mockMvc.perform(post("/api/policies/register")
                        .header("Authorization", "Bearer " + roReloginToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("policy", illegalPol, "documents", List.of(), "isDraft", false))))
                .andExpect(status().isBadRequest());

        List<OwnershipDocument> savedDocs = ownershipDocumentRepository.findByEntityId(colId);
        assertEquals(1, savedDocs.size());
        String keptDocId = savedDocs.get(0).getId();

        // 2. Reopen & update draft, preserving kept DMS document
        draftCol.put("description", "Edited commercial building draft");
        draftCol.put("valuationAmount", 9_500_000.0);
        draftCol.put("collateralRank", "1st");
        draftCol.put("location", "Bole Subcity, Addis Ababa");
        draftCol.put("locationAddress", "Bole Road, Plot 42");
        draftCol.put("locationCity", "Addis Ababa");
        draftCol.put("titleDeedNumber", "TD-DRAFT-9901");
        draftCol.put("draftPayloadJson", "{\"currentStep\":2,\"note\":\"updated\"}");

        Map<String, Object> keptDocRef = Map.of("id", keptDocId, "name", "Title Deed", "type", "Title Deed", "fileName", "title-deed-draft.pdf");

        mockMvc.perform(post("/api/collateral/register-with-allocations")
                        .header("Authorization", "Bearer " + roReloginToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "collateral", draftCol,
                                "allocations", List.of(Map.of("loanAccountId", "ln-draft-001", "allocatedAmount", 4_000_000.0, "linkageType", "Primary")),
                                "documents", List.of(keptDocRef),
                                "isDraft", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.collateral.description").value("Edited commercial building draft"));
        assertTrue(workflowTaskRepository.findByEntityId(colId).isEmpty());

        // 3. Submit draft for approval
        draftCol.put("status", "Pending Approval");
        draftCol.remove("draftPayloadJson");

        MvcResult submitRes = mockMvc.perform(post("/api/collateral/register-with-allocations")
                        .header("Authorization", "Bearer " + roReloginToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "collateral", draftCol,
                                "allocations", List.of(Map.of("loanAccountId", "ln-draft-001", "allocatedAmount", 4_000_000.0, "linkageType", "Primary")),
                                "documents", List.of(keptDocRef),
                                "isDraft", false
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.collateral.status").value("Pending Approval"))
                .andExpect(jsonPath("$.workflowTaskId").isNotEmpty())
                .andReturn();

        JsonNode submitJson = objectMapper.readTree(submitRes.getResponse().getContentAsString());
        String colTaskId = submitJson.path("workflowTaskId").asText();

        // Pending Approval MUST appear on Collateral List (non-draft) while Insurance eligible list stays approved-only
        String pagedWhilePending = mockMvc.perform(get("/api/collaterals/paged?page=0&size=50&q=COL-DRFT-01")
                        .header("Authorization", "Bearer " + roReloginToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(pagedWhilePending.contains("COL-DRFT-01"), "Non-draft pending collateral must appear on Collateral List");

        String eligibleWhilePending = mockMvc.perform(get("/api/insurance/eligible-collaterals")
                        .header("Authorization", "Bearer " + roReloginToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertFalse(eligibleWhilePending.contains("COL-DRFT-01"), "Pending collateral must NOT be eligible for insurance linking");

        mockMvc.perform(post("/api/policies/register")
                        .header("Authorization", "Bearer " + roReloginToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("policy", illegalPol, "documents", List.of(), "isDraft", false))))
                .andExpect(status().isBadRequest());

        // Pending submission appears in My Submissions for Maker
        String makerPendingSubs = mockMvc.perform(get("/api/workflow/my-submissions")
                        .header("Authorization", "Bearer " + roReloginToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(makerPendingSubs.contains(colTaskId));

        // 4. Checker(s) approve -> final Active / Approved state
        List<String> approvers = approveAllPendingTasksAndCollectApproverUsernames(colId);
        assertFalse(approvers.isEmpty());

        Collateral finalCol = collateralRepository.findById(colId).orElseThrow();
        assertEquals("Active", finalCol.getStatus());
        assertEquals("A", finalCol.getAuthStat());

        // Retained in My Submissions with Approved status for BOTH Maker AND all involved Checkers
        String makerFinalSubs = mockMvc.perform(get("/api/workflow/my-submissions")
                        .header("Authorization", "Bearer " + roReloginToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(makerFinalSubs.contains(colTaskId) && makerFinalSubs.contains("\"status\":\"Approved\""),
                "Maker must continue seeing approved submission under My Submissions");

        for (String checkerUsername : approvers) {
            String checkerToken = loginAndGetToken(checkerUsername);
            String checkerSubs = mockMvc.perform(get("/api/workflow/my-submissions")
                            .header("Authorization", "Bearer " + checkerToken))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertTrue(checkerSubs.contains(colTaskId) && checkerSubs.contains("\"status\":\"Approved\""),
                    "Involved checker " + checkerUsername + " must continue seeing approved submission under My Submissions");
        }

        // Now appears in /api/collaterals/paged AND /api/insurance/eligible-collaterals
        String pagedAfterApproval = mockMvc.perform(get("/api/collaterals/paged?page=0&size=50&q=COL-DRFT-01")
                        .header("Authorization", "Bearer " + roReloginToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(pagedAfterApproval.contains("COL-DRFT-01"));

        String eligibleAfterApproval = mockMvc.perform(get("/api/insurance/eligible-collaterals")
                        .header("Authorization", "Bearer " + roReloginToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(eligibleAfterApproval.contains("COL-DRFT-01"));
    }

    @Test
    @DisplayName("Insurance Policy Draft -> Edit -> Submit -> Final Approval & My Submissions / Approved Policy Listing")
    void testPolicyDraftLifecycleSubmissionsAndApprovedListing() throws Exception {
        String roToken = loginAndGetToken("ro_draft");

        Collateral approvedCol = new Collateral();
        approvedCol.setId("col-pol-draft-host");
        approvedCol.setCode("COL-POL-HOST");
        approvedCol.setCustomerId("cst-draft-001");
        approvedCol.setBranch(BRANCH_NAME);
        approvedCol.setOwningSegment(SEGMENT_NAME);
        approvedCol.setCategory("Immovable Properties");
        approvedCol.setType("Buildings - Commercial");
        approvedCol.setOwnerType("Borrower-owned");
        approvedCol.setValuationAmount(10_000_000.0);
        approvedCol.setInsurableValue(10_000_000.0);
        approvedCol.setLimitContribution(10_000_000.0);
        approvedCol.setStatus("Active");
        approvedCol.setAuthStat("A");
        collateralRepository.save(approvedCol);

        // 1. Save partial policy draft
        Map<String, Object> polDraftPayload = new LinkedHashMap<>();
        polDraftPayload.put("collateralId", approvedCol.getId());
        polDraftPayload.put("customerId", "cst-draft-001");
        polDraftPayload.put("insurerId", "ins-draft-nyala");
        polDraftPayload.put("insurerName", "Draft Test Insurance S.C.");
        polDraftPayload.put("coverageType", "Fire & Allied Perils");
        polDraftPayload.put("insuredAmount", 0.0);
        polDraftPayload.put("premium", 0.0);
        polDraftPayload.put("status", "Draft");
        polDraftPayload.put("draftPayloadJson", "{\"wizardStep\":4}");

        MvcResult draftRes = mockMvc.perform(post("/api/policies/register")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "policy", polDraftPayload,
                                "documents", List.of(),
                                "isDraft", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.policy.status").value("Draft"))
                .andReturn();

        JsonNode draftJson = objectMapper.readTree(draftRes.getResponse().getContentAsString());
        String polId = draftJson.path("policy").path("id").asText();
        assertTrue(workflowTaskRepository.findByEntityId(polId).isEmpty(), "Policy draft must not trigger workflow");

        String policiesWhileDraft = mockMvc.perform(get("/api/policies/approved")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertFalse(policiesWhileDraft.contains(polId));

        // 2. Edit saved draft with full values and schedule doc
        String pdfBase64 = Base64.getEncoder().encodeToString("%PDF-1.4 policy schedule".getBytes(StandardCharsets.UTF_8));
        polDraftPayload.put("id", polId);
        polDraftPayload.put("policyNumber", "POL-DRFT-EDIT-001");
        polDraftPayload.put("insuredAmount", 10_000_000.0);
        polDraftPayload.put("premium", 42_000.0);
        polDraftPayload.put("effectiveDate", LocalDate.now().toString());
        polDraftPayload.put("expiryDate", LocalDate.now().plusYears(1).toString());
        polDraftPayload.put("draftPayloadJson", "{\"wizardStep\":5}");

        Map<String, Object> schedDoc = Map.of(
                "name", "Policy Schedule",
                "type", "Insurance Policy Schedule",
                "fileName", "schedule-draft.pdf",
                "fileContent", "data:application/pdf;base64," + pdfBase64,
                "fileSize", 2048
        );

        mockMvc.perform(post("/api/policies/register")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "policy", polDraftPayload,
                                "documents", List.of(schedDoc),
                                "isDraft", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.policy.policyNumber").value("POL-DRFT-EDIT-001"))
                .andExpect(jsonPath("$.policy.status").value("Draft"));

        List<OwnershipDocument> polDocs = ownershipDocumentRepository.findByEntityId(polId);
        assertEquals(1, polDocs.size());
        assertTrue(workflowTaskRepository.findByEntityId(polId).isEmpty());

        // 3. Submit draft
        polDraftPayload.put("status", "Pending Approval");
        polDraftPayload.remove("draftPayloadJson");
        Map<String, Object> keptPolDoc = Map.of(
                "id", polDocs.get(0).getId(),
                "name", "Policy Schedule",
                "type", "Insurance Policy Schedule",
                "fileName", "schedule-draft.pdf"
        );

        MvcResult submitPolRes = mockMvc.perform(post("/api/policies/register")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "policy", polDraftPayload,
                                "documents", List.of(keptPolDoc),
                                "isDraft", false
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.policy.status").value("Pending Approval"))
                .andExpect(jsonPath("$.workflowTaskId").isNotEmpty())
                .andReturn();

        String polTaskId = objectMapper.readTree(submitPolRes.getResponse().getContentAsString()).path("workflowTaskId").asText();

        String policiesWhilePending = mockMvc.perform(get("/api/policies/approved")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertFalse(policiesWhilePending.contains("POL-DRFT-EDIT-001"), "Pending policy must NOT appear in /policies/approved");

        String nonDraftPoliciesWhilePending = mockMvc.perform(get("/api/policies")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(nonDraftPoliciesWhilePending.contains("POL-DRFT-EDIT-001"), "Non-draft pending policy MUST appear in Insurance Policy List (/policies)");

        // Records submitted for approval/exception cannot be saved back as Draft
        polDraftPayload.put("status", "Draft");
        mockMvc.perform(post("/api/policies/register")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "policy", polDraftPayload,
                                "documents", List.of(keptPolDoc),
                                "isDraft", true
                        ))))
                .andExpect(status().isBadRequest());

        // 4. Approve all stages -> retained in My Submissions for Maker & Checker + visible in approved policies
        List<String> approvers = approveAllPendingTasksAndCollectApproverUsernames(polId);
        assertFalse(approvers.isEmpty());

        InsurancePolicy finalPol = insurancePolicyRepository.findById(polId).orElseThrow();
        assertEquals("Active", finalPol.getStatus());
        assertEquals("A", finalPol.getAuthStat());
        assertNull(finalPol.getDraftPayloadJson());

        String policiesAfterApproval = mockMvc.perform(get("/api/policies/approved")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(policiesAfterApproval.contains("POL-DRFT-EDIT-001"), "Approved policy must appear on Insurance Policy page");

        String checkerToken = loginAndGetToken(approvers.get(0));
        String checkerSubs = mockMvc.perform(get("/api/workflow/my-submissions")
                        .header("Authorization", "Bearer " + checkerToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(checkerSubs.contains(polTaskId) && checkerSubs.contains("\"status\":\"Approved\""),
                "Checker must retain final Approved submission record under My Submissions");
    }

    @Autowired private MandatoryDocumentRuleRepository mandatoryDocumentRuleRepository;
    @Autowired private com.bank.cims.service.ValidationService validationService;

    @Test
    @DisplayName("Category isolation prevents Movable Properties rules leaking to Business Mortgages & blocks missing mandatory doc")
    void testCategoryIsolationAndMandatoryDocBlocking() throws Exception {
        String roToken = loginAndGetToken("ro_draft");

        MandatoryDocumentRule movableRule = new MandatoryDocumentRule();
        movableRule.setId("rule-movable-libre-test");
        movableRule.setCollateralCategory("Movable Properties");
        movableRule.setCollateralType("Vehicles");
        movableRule.setDocumentType("Vehicle Ownership Libre Booklet");
        movableRule.setSegment("All Segments");
        movableRule.setMandatory(true);
        movableRule.setExceptionAllowed(true);
        movableRule.setActive(true);
        mandatoryDocumentRuleRepository.save(movableRule);

        // Business Mortgages (Industrial Machinery) must NOT inherit Movable Properties rules
        Collateral bizCol = new Collateral();
        bizCol.setCategory("Business Mortgages");
        bizCol.setType("Industrial Machinery");
        bizCol.setOwningSegment(SEGMENT_NAME);
        assertFalse(validationService.isDocumentRuleRelevant(movableRule, bizCol),
                "Movable Properties rule must NOT apply to Business Mortgages");

        // Missing mandatory document on Movable Properties / Vehicles must BLOCK submission without exception
        Map<String, Object> blockedCol = new LinkedHashMap<>();
        blockedCol.put("code", "COL-MAND-BLK-01");
        blockedCol.put("customerId", "cst-draft-001");
        blockedCol.put("branch", BRANCH_NAME);
        blockedCol.put("owningSegment", SEGMENT_NAME);
        blockedCol.put("category", "Movable Properties");
        blockedCol.put("type", "Vehicles");
        blockedCol.put("ownerType", "Borrower-owned");
        blockedCol.put("collateralRank", "1st");
        blockedCol.put("valuationAmount", 2_000_000.0);
        blockedCol.put("vehiclePlateNumber", "AA-2-99881");
        blockedCol.put("vehicleChassisNumber", "CHS-99881-ET");
        blockedCol.put("description", "Commercial Vehicle without Libre");

        mockMvc.perform(post("/api/collateral/register-with-allocations")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "collateral", blockedCol,
                                "allocations", List.of(),
                                "documents", List.of(),
                                "isDraft", false
                        ))))
                .andExpect(status().isBadRequest());

        // Exception submission routes to Pending Exception Approval and rejects saving back as Draft
        Map<String, Object> excReq = new LinkedHashMap<>();
        excReq.put("collateral", blockedCol);
        excReq.put("exceptionType", "Missing Mandatory Document");
        excReq.put("failedRequirement", "Vehicle Ownership Libre Booklet");
        excReq.put("reason", "Original Libre at licensing authority");
        excReq.put("comments", "Will submit within 14 days");
        excReq.put("documents", List.of());

        MvcResult excRes = mockMvc.perform(post("/api/collateral/submit-exception-request")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(excReq)))
                .andDo(res -> {
                    if (res.getResponse().getStatus() != 200) {
                        fail("Expected 200 on submit-exception-request but got " + res.getResponse().getStatus()
                                + ": " + res.getResponse().getContentAsString());
                    }
                })
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.collateral.status").value("Pending Exception Approval"))
                .andReturn();

        String excColId = objectMapper.readTree(excRes.getResponse().getContentAsString()).path("collateral").path("id").asText();
        blockedCol.put("id", excColId);
        blockedCol.put("status", "Draft");
        mockMvc.perform(post("/api/collateral/register-with-allocations")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "collateral", blockedCol,
                                "allocations", List.of(),
                                "documents", List.of(),
                                "isDraft", true
                        ))))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Draft owner edits draft repeatedly, uploads documents, and submits 2nd-degree collateral without mortgage priority errors")
    void testDraftOwnerEditUploadAndSecondDegreeSubmission() throws Exception {
        String roToken = loginAndGetToken("ro_draft");

        // 1. Save initial collateral draft (no docs yet)
        Map<String, Object> draftCol = new LinkedHashMap<>();
        draftCol.put("code", "COL-2ND-DRAFT-01");
        draftCol.put("customerId", "cst-draft-001");
        draftCol.put("branch", BRANCH_NAME);
        draftCol.put("owningSegment", SEGMENT_NAME);
        draftCol.put("category", "Immovable Properties");
        draftCol.put("type", "Buildings - Commercial");
        draftCol.put("ownerType", "Borrower-owned");
        draftCol.put("collateralRank", "2nd");
        draftCol.put("firstDegreeHolderName", "Awash Bank S.C.");
        draftCol.put("firstDegreeOutstandingBalance", 1_500_000.0);
        draftCol.put("valuationAmount", 6_000_000.0);
        draftCol.put("locationAddress", "Bole, Addis Ababa");
        draftCol.put("titleDeedNumber", "TD-2ND-DRAFT-001");
        draftCol.put("description", "Commercial Building Second Degree");

        MvcResult save1 = mockMvc.perform(post("/api/collateral/register-with-allocations")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "collateral", draftCol,
                                "allocations", List.of(),
                                "documents", List.of(),
                                "isDraft", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.collateral.status").value("Draft"))
                .andReturn();
        String colId = objectMapper.readTree(save1.getResponse().getContentAsString()).path("collateral").path("id").asText();

        // Owner sees own draft
        String draftsJson = mockMvc.perform(get("/api/workflow/drafts")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(draftsJson.contains(colId));

        // 2. Reopen draft, upload a document while editing draft, save draft again
        draftCol.put("id", colId);
        draftCol.put("description", "Commercial Building Second Degree Updated");
        Map<String, Object> uploadedDoc = new LinkedHashMap<>();
        uploadedDoc.put("name", "Title Deed / Ownership Certificate");
        uploadedDoc.put("type", "Title Deed / Ownership Certificate");
        uploadedDoc.put("fileName", "deed-2nd.pdf");
        uploadedDoc.put("fileContent", java.util.Base64.getEncoder().encodeToString("%PDF-1.4\n1 0 obj<<>>endobj\n%%EOF".getBytes()));
        uploadedDoc.put("fileSize", 512);

        MvcResult save2 = mockMvc.perform(post("/api/collateral/register-with-allocations")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "collateral", draftCol,
                                "allocations", List.of(),
                                "documents", List.of(uploadedDoc),
                                "isDraft", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documents[0].fileName").value("deed-2nd.pdf"))
                .andReturn();
        String persistedDocId = objectMapper.readTree(save2.getResponse().getContentAsString()).path("documents").get(0).path("id").asText();

        // 3. Pre-validate 2nd-degree collateral with only mandatory fields (holder + balance) -> no hard block!
        Map<String, Object> keptDoc = new LinkedHashMap<>();
        keptDoc.put("id", persistedDocId);
        keptDoc.put("name", "Title Deed / Ownership Certificate");
        keptDoc.put("type", "Title Deed / Ownership Certificate");
        keptDoc.put("fileName", "deed-2nd.pdf");
        keptDoc.put("fileSize", 512);

        mockMvc.perform(post("/api/collateral/pre-validate")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "collateral", draftCol,
                                "allocations", List.of(),
                                "documents", List.of(keptDoc),
                                "exceptions", List.of()
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasHardBlock").value(false));

        // 4. Submit 2nd-degree draft without any Mortgage Priority Errors
        mockMvc.perform(post("/api/collateral/register-with-allocations")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "collateral", draftCol,
                                "allocations", List.of(),
                                "documents", List.of(keptDoc),
                                "isDraft", false
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.collateral.status").value("Pending Approval"))
                .andExpect(jsonPath("$.collateral.collateralRank").value("2nd"))
                .andExpect(jsonPath("$.collateral.firstDegreeInternal").value(false));
    }
}

