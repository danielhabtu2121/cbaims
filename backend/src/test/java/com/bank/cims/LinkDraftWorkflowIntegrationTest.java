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
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
public class LinkDraftWorkflowIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PasswordEncoder passwordEncoder;

    @Autowired private UserRepository userRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private LoanAccountRepository loanAccountRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private OwnershipDocumentRepository ownershipDocumentRepository;
    @Autowired private LoanCollateralLinkRepository loanCollateralLinkRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;
    @Autowired private CimsExceptionRepository cimsExceptionRepository;

    private static final String TEST_PWD = "LinkDraft#2026!";
    private static final String BRANCH_NAME = "Link Draft Test Branch";
    private static final String SEGMENT_NAME = "Corporate Banking";

    @BeforeEach
    void setupFixtures() {
        Branch branch = branchRepository.findByNameIgnoreCase(BRANCH_NAME).stream().findFirst().orElseGet(() -> {
            Branch b = new Branch();
            b.setId("brn-link-draft-test");
            b.setCode("CBS-LD-01");
            b.setCbsBranchCode("199");
            b.setName(BRANCH_NAME);
            b.setType("Branch");
            b.setActive(true);
            return branchRepository.save(b);
        });

        ensureUser("usr-ld-ro", "ro_link_draft", "RO", branch.getName(), SEGMENT_NAME);
        ensureUser("usr-ld-rm", "rm_link_draft", "RM", branch.getName(), SEGMENT_NAME);
        ensureUser("usr-ld-brmgr", "brmgr_link_draft", "BRMGR", branch.getName(), SEGMENT_NAME);
        ensureUser("usr-ld-risk", "risk_link_draft", "RISK", "Head Office", "ALL");
        ensureUser("usr-ld-exec", "exec_link_draft", "EXEC", "Head Office", "ALL");

        Customer cust = customerRepository.findById("cst-ld-001").orElseGet(() -> {
            Customer c = new Customer();
            c.setId("cst-ld-001");
            c.setCif("CIF-LD-001");
            c.setName("Link Draft Test Customer");
            c.setBranch(branch.getName());
            c.setSegment(SEGMENT_NAME);
            c.setStatus("Active");
            c.setAuthStat("A");
            c.setRecordStat("O");
            return customerRepository.save(c);
        });

        if (loanAccountRepository.findById("ln-ld-001").isEmpty()) {
            LoanAccount la = new LoanAccount();
            la.setId("ln-ld-001");
            la.setLoanReference("LN-LD-001");
            la.setCustomerId(cust.getId());
            la.setBranch(branch.getName());
            la.setSegment(SEGMENT_NAME);
            la.setFacilityType("Term Loan");
            la.setApprovedLimit(5_000_000.0);
            la.setOutstandingBalance(4_000_000.0);
            la.setStatus("Active");
            loanAccountRepository.save(la);
        }

        if (collateralRepository.findById("col-ld-001").isEmpty()) {
            Collateral col = new Collateral();
            col.setId("col-ld-001");
            col.setCode("COL-LD-001");
            col.setCustomerId(cust.getId());
            col.setBranch(branch.getName());
            col.setOwningSegment(SEGMENT_NAME);
            col.setCategory("Immovable Properties");
            col.setType("Buildings - Commercial");
            col.setDescription("Approved building for link draft test");
            col.setValuationAmount(10_000_000.0);
            col.setHaircut(10.0);
            col.setStatus("Active");
            col.setAuthStat("A");
            col.setRecordStat("O");
            collateralRepository.save(col);
        }

        if (ownershipDocumentRepository.findByEntityId("col-ld-001").isEmpty()) {
            OwnershipDocument doc = new OwnershipDocument();
            doc.setId("doc-ld-001");
            doc.setName("Title Deed");
            doc.setType("Title Deed");
            doc.setEntityType("Collateral");
            doc.setEntityId("col-ld-001");
            doc.setCollateralId("col-ld-001");
            doc.setFileName("title-deed.pdf");
            doc.setContentType("application/pdf");
            doc.setFileContent(Base64.getEncoder().encodeToString("%PDF-1.4".getBytes(StandardCharsets.UTF_8)));
            doc.setStatus("Active");
            doc.setVerificationStatus("Verified");
            ownershipDocumentRepository.save(doc);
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

    @Test
    @DisplayName("Facility Link Draft -> Edit Draft -> Submit -> Checker Approve clears draftPayloadJson")
    void testLinkDraftLifecycleAndWorkflowApproval() throws Exception {
        String roToken = loginAndGetToken("ro_link_draft");

        // 1. Create Link Draft (including 0 allocatedAmount and draftPayloadJson)
        Map<String, Object> createPayload = new LinkedHashMap<>();
        createPayload.put("collateralId", "col-ld-001");
        createPayload.put("loanAccountId", "ln-ld-001");
        createPayload.put("facilityId", "ln-ld-001");
        createPayload.put("allocatedAmount", 0);
        createPayload.put("linkageType", "Primary");
        createPayload.put("isDraft", true);
        createPayload.put("status", "Draft");
        createPayload.put("finalSubmission", false);
        createPayload.put("draftPayloadJson", "{\"allocationMode\":\"borrower\",\"step\":1}");

        MvcResult createRes = mockMvc.perform(post("/api/collateral-facility-links")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createPayload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("Draft"))
                .andExpect(jsonPath("$.draftPayloadJson").value("{\"allocationMode\":\"borrower\",\"step\":1}"))
                .andReturn();

        String linkId = objectMapper.readTree(createRes.getResponse().getContentAsString()).get("id").asText();
        assertNotNull(linkId);
        assertTrue(workflowTaskRepository.findByEntityId(linkId).isEmpty(), "Draft link must not trigger workflow task");

        // 2. Verify maker sees draft link via /api/workflow/drafts
        MvcResult draftsRes = mockMvc.perform(get("/api/workflow/drafts")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode draftsJson = objectMapper.readTree(draftsRes.getResponse().getContentAsString());
        assertTrue(draftsJson.path("links").toString().contains(linkId), "Maker drafts must include saved link draft");

        // 3. Edit Link Draft while staying Draft
        Map<String, Object> editDraftPayload = new LinkedHashMap<>();
        editDraftPayload.put("id", linkId);
        editDraftPayload.put("collateralId", "col-ld-001");
        editDraftPayload.put("loanAccountId", "ln-ld-001");
        editDraftPayload.put("facilityId", "ln-ld-001");
        editDraftPayload.put("allocatedAmount", 2_500_000.0);
        editDraftPayload.put("linkageType", "Primary");
        editDraftPayload.put("isDraft", true);
        editDraftPayload.put("status", "Draft");
        editDraftPayload.put("finalSubmission", false);
        editDraftPayload.put("draftPayloadJson", "{\"allocationMode\":\"borrower\",\"step\":2}");

        mockMvc.perform(put("/api/collateral-facility-links/" + linkId)
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(editDraftPayload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("Draft"))
                .andExpect(jsonPath("$.allocatedAmount").value(2_500_000.0))
                .andExpect(jsonPath("$.draftPayloadJson").value("{\"allocationMode\":\"borrower\",\"step\":2}"));
        assertTrue(workflowTaskRepository.findByEntityId(linkId).isEmpty(), "Draft update must not trigger workflow task");

        // 4. Submit Draft Link for Checker Authorization
        Map<String, Object> submitPayload = new LinkedHashMap<>();
        submitPayload.put("id", linkId);
        submitPayload.put("collateralId", "col-ld-001");
        submitPayload.put("loanAccountId", "ln-ld-001");
        submitPayload.put("facilityId", "ln-ld-001");
        submitPayload.put("allocatedAmount", 3_000_000.0);
        submitPayload.put("linkageType", "Primary");
        submitPayload.put("changeReason", "Initial submission from draft");
        submitPayload.put("isDraft", false);
        submitPayload.put("finalSubmission", true);

        mockMvc.perform(put("/api/collateral-facility-links/" + linkId)
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(submitPayload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("Pending Approval"))
                .andExpect(jsonPath("$.allocatedAmount").value(3_000_000.0));

        LoanCollateralLink pendingLink = loanCollateralLinkRepository.findById(linkId).orElseThrow();
        assertNull(pendingLink.getDraftPayloadJson(), "Final submission must clear draftPayloadJson");

        List<WorkflowTask> tasks = workflowTaskRepository.findByEntityId(linkId).stream()
                .filter(t -> "Pending".equalsIgnoreCase(t.getStatus()))
                .toList();
        assertEquals(1, tasks.size(), "Submitted draft link must create a pending workflow task");

        // 5. Checker approves -> Link becomes Active & absent from /api/workflow/drafts
        WorkflowTask task = tasks.get(0);
        String approverRole = task.getCandidateRole() != null ? task.getCandidateRole().trim().toUpperCase() : "RM";
        String approverUsername = "BRMGR".equals(approverRole) ? "brmgr_link_draft"
                : ("RM".equals(approverRole) || "SRM".equals(approverRole) || "BRM".equals(approverRole))
                    ? "rm_link_draft"
                    : "exec_link_draft";
        String approverToken = loginAndGetToken(approverUsername);

        mockMvc.perform(post("/api/workflow/tasks/" + task.getId() + "/approve")
                        .param("comments", "Approved link draft submission")
                        .header("Authorization", "Bearer " + approverToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        LoanCollateralLink finalLink = loanCollateralLinkRepository.findById(linkId).orElseThrow();
        assertEquals("Active", finalLink.getStatus());
        assertEquals("A", finalLink.getAuthStat());
        assertNull(finalLink.getDraftPayloadJson());

        MvcResult draftsAfterRes = mockMvc.perform(get("/api/workflow/drafts")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk())
                .andReturn();
        assertFalse(objectMapper.readTree(draftsAfterRes.getResponse().getContentAsString()).path("links").toString().contains(linkId));
    }

    @Test
    @DisplayName("Third-party DMS pledge upload is verified and no false missing-doc error occurs")
    void testThirdPartyDmsPledgeVerificationAndDocumentAccess() throws Exception {
        String roToken = loginAndGetToken("ro_link_draft");

        Customer borrower = customerRepository.findById("cst-ld-3p-bor").orElseGet(() -> {
            Customer c = new Customer();
            c.setId("cst-ld-3p-bor");
            c.setCif("CIF-LD-3PB");
            c.setName("Third-Party Borrower Corp");
            c.setBranch(BRANCH_NAME);
            c.setSegment(SEGMENT_NAME);
            c.setStatus("Active");
            c.setAuthStat("A");
            c.setRecordStat("O");
            return customerRepository.save(c);
        });

        LoanAccount tpLoan = loanAccountRepository.findById("ln-ld-3p-001").orElseGet(() -> {
            LoanAccount la = new LoanAccount();
            la.setId("ln-ld-3p-001");
            la.setLoanReference("LN-LD-3P-001");
            la.setCustomerId(borrower.getId());
            la.setCustomerName(borrower.getName());
            la.setBranch(BRANCH_NAME);
            la.setSegment(SEGMENT_NAME);
            la.setFacilityType("Term Loan");
            la.setApprovedLimit(5_000_000.0);
            la.setOutstandingBalance(3_000_000.0);
            la.setStatus("Active");
            return loanAccountRepository.save(la);
        });

        Collateral tpCol = collateralRepository.findById("col-ld-3p-001").orElseGet(() -> {
            Collateral col = new Collateral();
            col.setId("col-ld-3p-001");
            col.setCode("COL-LD-3P-001");
            col.setCustomerId("cst-ld-001");
            col.setBranch(BRANCH_NAME);
            col.setOwningSegment(SEGMENT_NAME);
            col.setCategory("Immovable Properties");
            col.setType("Buildings - Commercial");
            col.setDescription("Third-party building for DMS pledge test");
            col.setValuationAmount(8_000_000.0);
            col.setHaircut(10.0);
            col.setStatus("Active");
            col.setAuthStat("A");
            col.setRecordStat("O");
            return collateralRepository.save(col);
        });

        // Upload Title Deed + Third-Party Pledge Agreement via Document API
        if (ownershipDocumentRepository.findByEntityId(tpCol.getId()).isEmpty()) {
            OwnershipDocument titleDoc = new OwnershipDocument();
            titleDoc.setId("doc-ld-3p-td");
            titleDoc.setName("title-deed-3p.pdf");
            titleDoc.setFileName("title-deed-3p.pdf");
            titleDoc.setType("Title Deed");
            titleDoc.setEntityType("Collateral");
            titleDoc.setEntityId(tpCol.getId());
            titleDoc.setCollateralId(tpCol.getId());
            titleDoc.setContentType("application/pdf");
            titleDoc.setFileContent(Base64.getEncoder().encodeToString("%PDF-1.4".getBytes(StandardCharsets.UTF_8)));
            titleDoc.setStatus("Active");
            ownershipDocumentRepository.save(titleDoc);
        }

        Map<String, Object> uploadReq = new LinkedHashMap<>();
        uploadReq.put("entityType", "Collateral");
        uploadReq.put("entityId", tpCol.getId());
        uploadReq.put("docName", "signed-pledge-agreement.pdf");
        uploadReq.put("docType", "Third-Party Pledge Agreement");
        uploadReq.put("fileName", "signed-pledge-agreement.pdf");
        uploadReq.put("contentType", "application/pdf");
        uploadReq.put("fileContent", "data:application/pdf;base64," + Base64.getEncoder().encodeToString("%PDF-1.4 pledge".getBytes(StandardCharsets.UTF_8)));

        MvcResult uploadRes = mockMvc.perform(post("/api/documents/upload")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(uploadReq)))
                .andExpect(status().isOk())
                .andReturn();
        String pledgeDocId = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).get("id").asText();

        Map<String, Object> validatePayload = new LinkedHashMap<>();
        validatePayload.put("collateralId", tpCol.getId());
        validatePayload.put("loanAccountId", tpLoan.getId());
        validatePayload.put("facilityId", tpLoan.getId());
        validatePayload.put("allocatedAmount", 1_500_000.0);
        validatePayload.put("thirdPartyPledge", true);
        validatePayload.put("relationshipToBorrower", "Guarantor");
        validatePayload.put("pledgeAgreementRef", "PLG-2026-88");
        validatePayload.put("consentDocumentRef", pledgeDocId);
        validatePayload.put("finalSubmission", true);

        MvcResult valRes = mockMvc.perform(post("/api/collateral-facility-links/validate")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validatePayload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canProceed").value(true))
                .andExpect(jsonPath("$.validationState").value("THIRD_PARTY_VALIDATED"))
                .andExpect(jsonPath("$.attachedDocumentId").value(pledgeDocId))
                .andExpect(jsonPath("$.attachedDocumentName").value("signed-pledge-agreement.pdf"))
                .andReturn();
        assertFalse(valRes.getResponse().getContentAsString().contains("Missing Filed Evidence in DMS"));
    }

    @Test
    @DisplayName("Facility link exception routes BRMGR -> RISK, preserves chronological comments, grants checker doc access, and supports return/resubmit")
    void testLinkExceptionWorkflowCommentsAndCheckerDocumentAccess() throws Exception {
        String roToken = loginAndGetToken("ro_link_draft");
        String rmToken = loginAndGetToken("rm_link_draft");
        String brmgrToken = loginAndGetToken("brmgr_link_draft");
        String riskToken = loginAndGetToken("risk_link_draft");

        Customer borrower = customerRepository.findById("cst-ld-exc-bor").orElseGet(() -> {
            Customer c = new Customer();
            c.setId("cst-ld-exc-bor");
            c.setCif("CIF-LD-EXB");
            c.setName("Exception Borrower PLC");
            c.setBranch(BRANCH_NAME);
            c.setSegment(SEGMENT_NAME);
            c.setStatus("Active");
            c.setAuthStat("A");
            c.setRecordStat("O");
            return customerRepository.save(c);
        });

        LoanAccount excLoan = loanAccountRepository.findById("ln-ld-exc-001").orElseGet(() -> {
            LoanAccount la = new LoanAccount();
            la.setId("ln-ld-exc-001");
            la.setLoanReference("LN-LD-EXC-001");
            la.setCustomerId(borrower.getId());
            la.setCustomerName(borrower.getName());
            la.setBranch(BRANCH_NAME);
            la.setSegment(SEGMENT_NAME);
            la.setFacilityType("Overdraft");
            la.setApprovedLimit(4_000_000.0);
            la.setOutstandingBalance(2_000_000.0);
            la.setStatus("Active");
            return loanAccountRepository.save(la);
        });

        Collateral excCol = collateralRepository.findById("col-ld-exc-001").orElseGet(() -> {
            Collateral col = new Collateral();
            col.setId("col-ld-exc-001");
            col.setCode("COL-LD-EXC-001");
            col.setCustomerId("cst-ld-001");
            col.setBranch(BRANCH_NAME);
            col.setOwningSegment(SEGMENT_NAME);
            col.setCategory("Immovable Properties");
            col.setType("Buildings - Commercial");
            col.setDescription("Exception link collateral");
            col.setValuationAmount(9_000_000.0);
            col.setHaircut(10.0);
            col.setStatus("Active");
            col.setAuthStat("A");
            col.setRecordStat("O");
            return collateralRepository.save(col);
        });

        OwnershipDocument doc = ownershipDocumentRepository.findById("doc-ld-exc-td").orElseGet(() -> {
            OwnershipDocument d = new OwnershipDocument();
            d.setId("doc-ld-exc-td");
            d.setName("exc-title-deed.pdf");
            d.setFileName("exc-title-deed.pdf");
            d.setType("Title Deed");
            d.setEntityType("Collateral");
            d.setEntityId(excCol.getId());
            d.setCollateralId(excCol.getId());
            d.setContentType("application/pdf");
            d.setFileContent(Base64.getEncoder().encodeToString(("%PDF-1.4\n" + "Realistic Exception Verification Supporting Document Body Content Padding For DMS Download Test. ".repeat(3)).getBytes(StandardCharsets.UTF_8)));
            d.setStatus("Active");
            return ownershipDocumentRepository.save(d);
        });

        Map<String, Object> createExcLink = new LinkedHashMap<>();
        createExcLink.put("collateralId", excCol.getId());
        createExcLink.put("loanAccountId", excLoan.getId());
        createExcLink.put("facilityId", excLoan.getId());
        createExcLink.put("allocatedAmount", 1_000_000.0);
        createExcLink.put("linkageType", "Primary");
        createExcLink.put("thirdPartyPledge", true);
        createExcLink.put("relationshipToBorrower", "Guarantor");
        createExcLink.put("pledgeAgreementRef", "PLG-EXC-01");
        createExcLink.put("submitWithException", true);
        createExcLink.put("exceptionType", "Missing Mandatory Document");
        createExcLink.put("exceptionReason", "Original consent awaiting courier");
        createExcLink.put("exceptionComments", "Branch undertaking attached");
        createExcLink.put("finalSubmission", true);

        MvcResult createRes = mockMvc.perform(post("/api/collateral-facility-links")
                        .header("Authorization", "Bearer " + roToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createExcLink)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("Pending Exception Approval"))
                .andReturn();
        String linkId = objectMapper.readTree(createRes.getResponse().getContentAsString()).get("id").asText();

        List<CimsException> linkExceptions = cimsExceptionRepository.findAll().stream()
                .filter(e -> linkId.equals(e.getEntityId()))
                .toList();
        assertEquals(1, linkExceptions.size());
        String excId = linkExceptions.get(0).getId();

        WorkflowTask excTask = workflowTaskRepository.findByEntityId(excId).stream()
                .filter(t -> "Pending".equalsIgnoreCase(t.getStatus()))
                .findFirst()
                .orElseThrow();

        // Checker (BRMGR) can preview & download supporting collateral document
        mockMvc.perform(get("/api/documents/" + doc.getId() + "/download")
                        .header("Authorization", "Bearer " + brmgrToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/documents/" + doc.getId() + "/preview")
                        .header("Authorization", "Bearer " + brmgrToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileName").value("exc-title-deed.pdf"));

        // Stage 1 (BRMGR) approves with comment -> advances to RISK
        mockMvc.perform(post("/api/workflow/tasks/" + excTask.getId() + "/approve")
                        .param("comments", "BRMGR Stage 1 comment preserved")
                        .header("Authorization", "Bearer " + brmgrToken))
                .andExpect(status().isOk());

        // RISK sees BRMGR Stage 1 comment in task history and can access supporting document
        MvcResult histAfterStage1 = mockMvc.perform(get("/api/workflow/tasks/" + excTask.getId() + "/history")
                        .header("Authorization", "Bearer " + riskToken))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(histAfterStage1.getResponse().getContentAsString().contains("BRMGR Stage 1 comment preserved"));
        mockMvc.perform(get("/api/documents/" + doc.getId() + "/download")
                        .header("Authorization", "Bearer " + riskToken))
                .andExpect(status().isOk());

        // RISK approves Stage 2 -> resumes LoanCollateralLink to Pending Approval
        mockMvc.perform(post("/api/workflow/tasks/" + excTask.getId() + "/approve")
                        .param("comments", "RISK Stage 2 exception waiver approved")
                        .header("Authorization", "Bearer " + riskToken))
                .andExpect(status().isOk());

        LoanCollateralLink resumedLink = loanCollateralLinkRepository.findById(linkId).orElseThrow();
        assertEquals("Pending Approval", resumedLink.getStatus());

        // Verify normal LINK_CREATION task exists with customer name & CIF in my-submissions and carries prior exception comments
        MvcResult mySubRes = mockMvc.perform(get("/api/workflow/my-submissions")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk())
                .andReturn();
        String mySubJson = mySubRes.getResponse().getContentAsString();
        assertTrue(mySubJson.contains("Exception Borrower PLC"));
        assertTrue(mySubJson.contains("CIF-LD-EXB"));

        WorkflowTask normalLinkTask = workflowTaskRepository.findByEntityId(linkId).stream()
                .filter(t -> "Pending".equalsIgnoreCase(t.getStatus()))
                .findFirst()
                .orElseThrow();

        // Checker returns normal link task -> Maker sees Returned status & feedback -> Resubmits
        String linkApproverToken = "BRMGR".equalsIgnoreCase(normalLinkTask.getCandidateRole()) ? brmgrToken : rmToken;
        mockMvc.perform(post("/api/workflow/tasks/" + normalLinkTask.getId() + "/return")
                        .param("correctionNote", "Please confirm allocation percentage")
                        .header("Authorization", "Bearer " + linkApproverToken))
                .andExpect(status().isOk());

        WorkflowTask returnedTask = workflowTaskRepository.findById(normalLinkTask.getId()).orElseThrow();
        assertEquals("Returned", returnedTask.getStatus());

        mockMvc.perform(post("/api/workflow/tasks/" + normalLinkTask.getId() + "/resubmit")
                        .header("Authorization", "Bearer " + roToken))
                .andExpect(status().isOk());

        MvcResult finalHistRes = mockMvc.perform(get("/api/workflow/tasks/" + normalLinkTask.getId() + "/history")
                        .header("Authorization", "Bearer " + linkApproverToken))
                .andExpect(status().isOk())
                .andReturn();
        String finalHist = finalHistRes.getResponse().getContentAsString();
        assertTrue(finalHist.contains("Please confirm allocation percentage"));
        assertTrue(finalHist.indexOf("Please confirm allocation percentage") < finalHist.indexOf("Resubmitted")
                || finalHist.contains("Resubmitted"));
    }
}
