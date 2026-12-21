package com.bank.cims;

import com.bank.cims.controller.GlobalExceptionHandler;
import com.bank.cims.dto.OwnershipDocumentSummaryDto;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
public class InsuranceLifecycleEndToEndIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private UserRepository userRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private BusinessSegmentRepository segmentRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private ApprovedInsurerRepository approvedInsurerRepository;
    @Autowired private InsurancePolicyRepository policyRepository;
    @Autowired private PolicyCollateralLinkRepository policyCollateralLinkRepository;
    @Autowired private OwnershipDocumentRepository documentRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;
    @Autowired private InsuranceCoverageRuleRepository coverageRuleRepository;

    private String tag;
    private String branchName;
    private String makerToken;
    private String checkerToken;
    private User makerUser;
    private User checkerUser;
    private Customer customer;
    private Collateral collateral;
    private ApprovedInsurer insurer;

    @BeforeEach
    void setUp() throws Exception {
        tag = UUID.randomUUID().toString().substring(0, 6);
        branchName = "Bole E2E Branch " + tag;

        Branch branch = new Branch();
        branch.setId("BR-E2E-" + tag);
        branch.setCode("BE2E-" + tag);
        branch.setName(branchName);
        branch.setArea("Addis Ababa East");
        branch.setType("Branch");
        branch.setActive(true);
        branchRepository.save(branch);

        if (segmentRepository.findFirstByNameIgnoreCase("Corporate Banking").isEmpty()) {
            segmentRepository.save(new BusinessSegment("SEG-CORP-" + tag, "Corporate Banking", "Corporate Banking", "Medium", true));
        }

        makerUser = createUser("ro_ins_" + tag, "RO");
        checkerUser = createUser("rm_ins_" + tag, "RM");
        makerToken = login(makerUser.getUsername(), "Pass@123456!");
        checkerToken = login(checkerUser.getUsername(), "Pass@123456!");

        insurer = approvedInsurerRepository.findByNameIgnoreCase("Ethiopian Insurance Corporation")
                .orElseGet(() -> {
                    ApprovedInsurer i = new ApprovedInsurer();
                    i.setId("INS-EIC-" + tag);
                    i.setName("Ethiopian Insurance Corporation");
                    i.setActive(true);
                    return approvedInsurerRepository.save(i);
                });

        customer = new Customer();
        customer.setId("CUST-E2E-" + tag);
        customer.setCif("CIF-E2E-" + tag);
        customer.setName("E2E Insurance Customer " + tag);
        customer.setSegment("Corporate Banking");
        customer.setBranch(branchName);
        customer.setStatus("Active");
        customer.setAuthStat("A");
        customer.setRecordStat("O");
        customerRepository.save(customer);

        collateral = new Collateral();
        collateral.setId("COL-E2E-" + tag);
        collateral.setCode("CCOL-E2E-" + tag);
        collateral.setDescription("E2E Commercial Building " + tag);
        collateral.setCustomerId(customer.getId());
        collateral.setCategory("Immovable Properties");
        collateral.setType("Commercial/Residential/Mixed-use Buildings");
        collateral.setCurrency("ETB");
        collateral.setValuationAmount(6_000_000.0);
        collateral.setInsurableValue(6_000_000.0);
        collateral.setHaircut(20.0);
        collateral.setBranch(branchName);
        collateral.setOwningSegment("Corporate Banking");
        collateral.setStatus("Active");
        collateral.setAuthStat("A");
        collateral.setRecordStat("O");
        collateralRepository.save(collateral);
    }

    private User createUser(String username, String role) {
        User u = new User();
        u.setId("usr-" + username);
        u.setUsername(username);
        u.setPassword(passwordEncoder.encode("Pass@123456!"));
        u.setFullName(username);
        u.setEmail(username + "@dashenbanksc.com");
        u.setRole(role);
        u.setBranch(branchName);
        u.setDistrict("Addis Ababa East");
        u.setSegment("Corporate Banking");
        u.setBankingType("ALL");
        u.setActive(true);
        return userRepository.save(u);
    }

    private String login(String username, String password) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of("identifier", username, "password", password));
        MvcResult res = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
        assertEquals(200, res.getResponse().getStatus(), "Login failed: " + res.getResponse().getContentAsString());
        return objectMapper.readTree(res.getResponse().getContentAsString()).path("token").asText();
    }

    private InsurancePolicy createPolicy(String idSuffix, String status, LocalDate eff, LocalDate exp, double insuredAmount) {
        InsurancePolicy p = new InsurancePolicy();
        p.setId("POL-" + idSuffix + "-" + tag);
        p.setPolicyNumber("PN-" + idSuffix + "-" + tag);
        p.setCollateralId(collateral.getId());
        p.setCustomerId(customer.getId());
        p.setInsurerId(insurer.getId());
        p.setInsurerName(insurer.getName());
        p.setCoverageType("Fire & Allied Perils");
        p.setInsuredAmount(insuredAmount);
        p.setPremium(25_000.0);
        p.setEffectiveDate(eff.toString());
        p.setExpiryDate(exp.toString());
        p.setStatus(status);
        p.setAuthStat("A");
        p.setRecordStat("O");
        p.setOnceAuth("Y");
        p.setMakerId(makerUser.getUsername());
        p.setCheckerId(checkerUser.getUsername());
        p.setVersion(1);
        p = policyRepository.save(p);

        PolicyCollateralLink link = new PolicyCollateralLink();
        link.setId("PCL-" + idSuffix + "-" + tag);
        link.setPolicyId(p.getId());
        link.setCollateralId(collateral.getId());
        link.setAllocatedInsuredAmount(insuredAmount);
        link.setAllocationPct(100.0);
        link.setBranch(branchName);
        link.setStatus("Active");
        policyCollateralLinkRepository.save(link);
        return p;
    }

    private OwnershipDocument attachScheduleDoc(String entityId, String type, String name) {
        OwnershipDocument doc = new OwnershipDocument();
        doc.setId("DOC-" + UUID.randomUUID().toString().substring(0, 8));
        doc.setEntityType("Insurance Policy");
        doc.setEntityId(entityId);
        doc.setCollateralId(collateral.getId());
        doc.setType(type);
        doc.setName(name);
        doc.setFileName("doc.pdf");
        doc.setFileSize(204_800L);
        doc.setContentType("application/pdf");
        doc.setFileContent("data:application/pdf;base64,JVBERi0xLjQK");
        doc.setStatus("Active");
        doc.setVerificationStatus("Pending Verification");
        doc.setUploadDate(LocalDate.now().toString());
        doc.setVersion(1);
        return documentRepository.save(doc);
    }

    private JsonNode approveTaskHttp(String taskId, String comments, int expectedStatus) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/workflow/tasks/" + taskId + "/approve")
                        .header("Authorization", "Bearer " + checkerToken)
                        .param("comments", comments))
                .andReturn();
        assertEquals(expectedStatus, res.getResponse().getStatus(), "Approve response: " + res.getResponse().getContentAsString());
        String body = res.getResponse().getContentAsString();
        assertFalse(body.isBlank(), "Workflow approve must never return empty body");
        return objectMapper.readTree(body);
    }

    private JsonNode rejectTaskHttp(String taskId, String comments, int expectedStatus) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/workflow/tasks/" + taskId + "/reject")
                        .header("Authorization", "Bearer " + checkerToken)
                        .param("comments", comments))
                .andReturn();
        assertEquals(expectedStatus, res.getResponse().getStatus(), "Reject response: " + res.getResponse().getContentAsString());
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    @Test
    @DisplayName("1. Jackson deserializes formatted fileSize strings like '0.37 MB', '512 KB', nulls, and numbers cleanly")
    void testOwnershipDocumentFlexibleFileSizeDeserialization() throws Exception {
        String json = """
                {
                  "policyNumber": "PN-JACKSON-01",
                  "insuredAmount": 6000000,
                  "premium": 20000,
                  "documents": [
                    { "name": "D1", "type": "Policy Renewal Schedule", "fileSize": "0.37 MB" },
                    { "name": "D2", "type": "Policy Schedule", "fileSize": "512 KB" },
                    { "name": "D3", "type": "Policy Schedule", "fileSize": "102,400" },
                    { "name": "D4", "type": "Policy Schedule", "fileSize": null },
                    { "name": "D5", "type": "Policy Schedule", "fileSize": 204800 }
                  ]
                }
                """;
        InsurancePolicy parsed = objectMapper.readValue(json, InsurancePolicy.class);
        assertEquals(5, parsed.getDocuments().size());
        assertEquals(Math.round(0.37 * 1024.0 * 1024.0), parsed.getDocuments().get(0).getFileSize());
        assertEquals(512L * 1024L, parsed.getDocuments().get(1).getFileSize());
        assertEquals(102400L, parsed.getDocuments().get(2).getFileSize());
        assertEquals(0L, parsed.getDocuments().get(3).getFileSize());
        assertEquals(204800L, parsed.getDocuments().get(4).getFileSize());

        OwnershipDocumentSummaryDto summary = objectMapper.readValue("{\"fileSize\":\"0.37 MB\"}", OwnershipDocumentSummaryDto.class);
        assertEquals(Math.round(0.37 * 1024.0 * 1024.0), summary.getFileSize());
    }

    @Test
    @DisplayName("2. Expired policy renewal succeeds through HTTP both WITH formatted '0.37 MB' doc and WITHOUT doc")
    void testExpiredPolicyRenewalWithAndWithoutDocumentsHttp() throws Exception {
        InsurancePolicy expired = createPolicy("EXP1", "Expired", LocalDate.now().minusYears(1), LocalDate.now().minusDays(2), 6_000_000.0);
        attachScheduleDoc(expired.getId(), "Insurance Policy Schedule", "Original Schedule");

        // Renewal WITH "0.37 MB" string fileSize
        Map<String, Object> withDocPayload = new LinkedHashMap<>();
        withDocPayload.put("policyNumber", "PN-REN-DOC-" + tag);
        withDocPayload.put("newAmount", 6_000_000.0);
        withDocPayload.put("newPremium", 26_000.0);
        withDocPayload.put("newEffectiveDate", LocalDate.now().toString());
        withDocPayload.put("newExpiryDate", LocalDate.now().plusYears(1).toString());
        withDocPayload.put("documents", List.of(Map.of(
                "name", "Renewal Schedule",
                "type", "Policy Renewal Schedule",
                "fileName", "renewal.pdf",
                "fileSize", "0.37 MB",
                "fileContent", "data:application/pdf;base64,JVBERi0xLjQK"
        )));

        MvcResult renRes = mockMvc.perform(post("/api/policies/" + expired.getId() + "/renew")
                        .header("Authorization", "Bearer " + makerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(withDocPayload)))
                .andReturn();
        assertEquals(200, renRes.getResponse().getStatus(), renRes.getResponse().getContentAsString());
        JsonNode renJson = objectMapper.readTree(renRes.getResponse().getContentAsString());
        assertTrue(renJson.path("success").asBoolean());
        String newPolId = renJson.path("newPolicyId").asText();
        String taskId = renJson.path("workflowTaskId").asText();

        JsonNode approveJson = approveTaskHttp(taskId, "Verified renewal with document", 200);
        assertTrue(approveJson.path("success").asBoolean());
        assertEquals("Active", policyRepository.findById(newPolId).orElseThrow().getStatus());
        assertEquals("Renewed", policyRepository.findById(expired.getId()).orElseThrow().getStatus());

        // Renewal WITHOUT newly attached document (predecessor already has Schedule in DMS)
        InsurancePolicy expired2 = createPolicy("EXP2", "Expired", LocalDate.now().minusYears(1), LocalDate.now().minusDays(5), 6_000_000.0);
        attachScheduleDoc(expired2.getId(), "Insurance Policy Schedule", "Prior Schedule");
        Map<String, Object> noDocPayload = Map.of(
                "newPolicyNumber", "PN-REN-NODOC-" + tag,
                "newAmount", 6_000_000.0,
                "newPremium", 26_000.0,
                "newExpiryDate", LocalDate.now().plusYears(1).toString()
        );
        MvcResult renNoDocRes = mockMvc.perform(post("/api/policies/" + expired2.getId() + "/renew")
                        .header("Authorization", "Bearer " + makerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(noDocPayload)))
                .andReturn();
        assertEquals(200, renNoDocRes.getResponse().getStatus(), renNoDocRes.getResponse().getContentAsString());
        JsonNode renNoDocJson = objectMapper.readTree(renNoDocRes.getResponse().getContentAsString());
        assertTrue(renNoDocJson.path("success").asBoolean());
        approveTaskHttp(renNoDocJson.path("workflowTaskId").asText(), "Approved using prior schedule on file", 200);
        assertEquals("Active", policyRepository.findById(renNoDocJson.path("newPolicyId").asText()).orElseThrow().getStatus());
    }

    @Test
    @DisplayName("3. Amendment authorizes cleanly with 'Policy Amendment Document', keeps non-blank insurerId, and syncs allocation link")
    void testPolicyAmendmentAuthorizationAndAllocationSyncHttp() throws Exception {
        InsurancePolicy active = createPolicy("AMD1", "Active", LocalDate.now().minusDays(5), LocalDate.now().plusYears(1), 6_000_000.0);
        Map<String, Object> amendPayload = new LinkedHashMap<>();
        amendPayload.put("policy", Map.of(
                "insurerId", "",
                "insurerName", insurer.getName(),
                "coverageType", "Fire & Allied Perils",
                "insuredAmount", 6_400_000.0,
                "premium", 29_000.0,
                "effectiveDate", active.getEffectiveDate(),
                "expiryDate", active.getExpiryDate()
        ));
        amendPayload.put("reason", "Upward revaluation amendment \"v2\"");
        amendPayload.put("documents", List.of(Map.of(
                "name", "Amendment Memo",
                "type", "Policy Amendment Document",
                "fileName", "amendment.pdf",
                "fileSize", "0.25 MB",
                "fileContent", "data:application/pdf;base64,JVBERi0xLjQK"
        )));

        MvcResult res = mockMvc.perform(post("/api/policies/" + active.getId() + "/amend")
                        .header("Authorization", "Bearer " + makerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(amendPayload)))
                .andReturn();
        assertEquals(200, res.getResponse().getStatus(), res.getResponse().getContentAsString());
        JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
        assertTrue(json.path("success").asBoolean());

        approveTaskHttp(json.path("workflowTaskId").asText(), "Authorized amendment", 200);

        InsurancePolicy updated = policyRepository.findById(active.getId()).orElseThrow();
        assertEquals("Active", updated.getStatus());
        assertEquals(6_400_000.0, updated.getInsuredAmount(), 0.01);
        assertEquals(2, updated.getVersion());
        assertEquals(insurer.getId(), updated.getInsurerId(), "Blank insurerId must not wipe existing insurerId");
        objectMapper.readTree(updated.getHistoryJson());

        PolicyCollateralLink link = policyCollateralLinkRepository.findByPolicyId(active.getId()).get(0);
        assertEquals(6_400_000.0, link.getAllocatedInsuredAmount(), 0.01, "Allocation link must stay synced with amended insured amount");
    }

    @Test
    @DisplayName("4. Cancellation works for Expiring Soon and Overdue policies, rejects duplicates cleanly, and rolls back on checker reject")
    void testCancellationExpiringSoonAndOverdueHttp() throws Exception {
        InsurancePolicy expiringSoon = createPolicy("EXPS", "Expiring Soon", LocalDate.now().minusMonths(11), LocalDate.now().plusDays(15), 6_000_000.0);
        MvcResult cancelRes = mockMvc.perform(post("/api/policies/" + expiringSoon.getId() + "/cancel")
                        .header("Authorization", "Bearer " + makerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Facility settled early"))))
                .andReturn();
        assertEquals(200, cancelRes.getResponse().getStatus(), cancelRes.getResponse().getContentAsString());
        JsonNode cancelJson = objectMapper.readTree(cancelRes.getResponse().getContentAsString());

        // Duplicate cancellation returns explicit structured 400 JSON with both error and message
        MvcResult dupRes = mockMvc.perform(post("/api/policies/" + expiringSoon.getId() + "/cancel")
                        .header("Authorization", "Bearer " + makerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Duplicate"))))
                .andReturn();
        assertEquals(400, dupRes.getResponse().getStatus());
        JsonNode dupJson = objectMapper.readTree(dupRes.getResponse().getContentAsString());
        assertFalse(dupJson.path("success").asBoolean());
        assertFalse(dupJson.path("error").asText().isBlank());
        assertFalse(dupJson.path("message").asText().isBlank());

        approveTaskHttp(cancelJson.path("workflowTaskId").asText(), "Approved cancellation", 200);
        assertEquals("Cancelled", policyRepository.findById(expiringSoon.getId()).orElseThrow().getStatus());
        assertEquals("Cancelled", policyCollateralLinkRepository.findByPolicyId(expiringSoon.getId()).get(0).getStatus());

        // Overdue cancellation rejected by checker restores Overdue status
        InsurancePolicy overdue = createPolicy("OVR", "Overdue", LocalDate.now().minusYears(1), LocalDate.now().minusDays(20), 6_000_000.0);
        MvcResult ovrCancel = mockMvc.perform(post("/api/policies/" + overdue.getId() + "/cancel")
                        .header("Authorization", "Bearer " + makerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Requesting cancel"))))
                .andReturn();
        assertEquals(200, ovrCancel.getResponse().getStatus(), ovrCancel.getResponse().getContentAsString());
        rejectTaskHttp(objectMapper.readTree(ovrCancel.getResponse().getContentAsString()).path("workflowTaskId").asText(), "Keep active pending settlement", 200);
        assertEquals("Overdue", policyRepository.findById(overdue.getId()).orElseThrow().getStatus());
    }

    @Test
    @DisplayName("5. Endorsement, Replacement, Closure, and Reopen all succeed end-to-end through HTTP")
    void testEndorseReplaceCloseReopenHttp() throws Exception {
        InsurancePolicy base = createPolicy("FULL", "Active", LocalDate.now().minusDays(10), LocalDate.now().plusYears(1), 6_000_000.0);
        attachScheduleDoc(base.getId(), "Insurance Policy Schedule", "Base Schedule");

        // Endorse
        MvcResult endRes = mockMvc.perform(post("/api/policies/" + base.getId() + "/endorse")
                        .header("Authorization", "Bearer " + makerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "endorsementNo", "END-E2E-" + tag,
                                "description", "Sole loss payee clause",
                                "effectiveDate", LocalDate.now().toString()
                        ))))
                .andReturn();
        assertEquals(200, endRes.getResponse().getStatus(), endRes.getResponse().getContentAsString());
        approveTaskHttp(objectMapper.readTree(endRes.getResponse().getContentAsString()).path("workflowTaskId").asText(), "Approved endorsement", 200);
        assertEquals(1, policyRepository.findById(base.getId()).orElseThrow().getEndorsementCount());

        // Close & Reopen
        MvcResult closeRes = mockMvc.perform(post("/api/policies/" + base.getId() + "/close")
                        .header("Authorization", "Bearer " + makerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Temporary closure"))))
                .andReturn();
        assertEquals(200, closeRes.getResponse().getStatus(), closeRes.getResponse().getContentAsString());
        approveTaskHttp(objectMapper.readTree(closeRes.getResponse().getContentAsString()).path("workflowTaskId").asText(), "Approved close", 200);
        assertEquals("Closed", policyRepository.findById(base.getId()).orElseThrow().getStatus());

        MvcResult reopenRes = mockMvc.perform(post("/api/policies/" + base.getId() + "/reopen")
                        .header("Authorization", "Bearer " + makerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Loan renewed"))))
                .andReturn();
        assertEquals(200, reopenRes.getResponse().getStatus(), reopenRes.getResponse().getContentAsString());
        approveTaskHttp(objectMapper.readTree(reopenRes.getResponse().getContentAsString()).path("workflowTaskId").asText(), "Approved reopen", 200);
        assertEquals("Active", policyRepository.findById(base.getId()).orElseThrow().getStatus());

        // Replace
        MvcResult repRes = mockMvc.perform(post("/api/policies/" + base.getId() + "/replace")
                        .header("Authorization", "Bearer " + makerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "reason", "Insurer switch",
                                "replacement", Map.of(
                                        "policyNumber", "PN-REPL-" + tag,
                                        "insurerName", insurer.getName(),
                                        "coverageType", "Fire & Allied Perils",
                                        "insuredAmount", 6_000_000.0,
                                        "premium", 27_000.0,
                                        "effectiveDate", LocalDate.now().toString(),
                                        "expiryDate", LocalDate.now().plusYears(1).toString()
                                )
                        ))))
                .andReturn();
        assertEquals(200, repRes.getResponse().getStatus(), repRes.getResponse().getContentAsString());
        JsonNode repJson = objectMapper.readTree(repRes.getResponse().getContentAsString());
        approveTaskHttp(repJson.path("workflowTaskId").asText(), "Approved replacement", 200);
        assertEquals("Active", policyRepository.findById(repJson.path("replacementPolicyId").asText()).orElseThrow().getStatus());
        assertEquals("Replaced", policyRepository.findById(base.getId()).orElseThrow().getStatus());
    }

    @Test
    @DisplayName("6. GlobalExceptionHandler translates technical exceptions to structured rule messages without raw SQL")
    void testGlobalExceptionHandlerStructuredErrors() {
        ResponseEntity<Map<String, Object>> ad = GlobalExceptionHandler.toReadableErrorResponse(
                new AccessDeniedException("Role not allowed"), HttpStatus.CONFLICT, "fallback", "TEST");
        assertEquals(403, ad.getStatusCode().value());
        assertEquals("Role not allowed", ad.getBody().get("error"));
        assertEquals("Role not allowed", ad.getBody().get("message"));

        ResponseEntity<Map<String, Object>> di = GlobalExceptionHandler.toReadableErrorResponse(
                new DataIntegrityViolationException("ERROR: duplicate key value violates unique constraint"),
                HttpStatus.INTERNAL_SERVER_ERROR, "fallback", "TEST");
        assertEquals(400, di.getStatusCode().value());
        assertTrue(di.getBody().get("message").toString().contains("Duplicate Identifier Rule Violation"));

        ResponseEntity<Map<String, Object>> ol = GlobalExceptionHandler.toReadableErrorResponse(
                new OptimisticLockingFailureException("Batch update returned unexpected row count"),
                HttpStatus.INTERNAL_SERVER_ERROR, "fallback", "TEST");
        assertEquals(409, ol.getStatusCode().value());
        assertTrue(ol.getBody().get("message").toString().contains("Concurrent Modification Conflict"));
    }

    @Test
    @DisplayName("7. Over-insurance tolerance explains overlapping policies, remaining headroom, and ignores non-overlapping forward renewals")
    void testOverInsuranceToleranceBreakdownAndNonOverlappingForwardRenewal() throws Exception {
        InsuranceCoverageRule rule = new InsuranceCoverageRule();
        rule.setId("ICR-TOL-" + tag);
        rule.setCollateralType("Commercial/Residential/Mixed-use Buildings");
        rule.setBusinessSegment("Corporate Banking");
        rule.setRequiredCoveragePercentage(100.0);
        rule.setOverInsuranceTolerancePct(10.0);
        rule.setStatus("Active");
        coverageRuleRepository.save(rule);

        // Collateral insurable base is 6,000,000 -> required 6,000,000, max allowed 6,600,000 (+10%)
        InsurancePolicy existingActive = createPolicy("OV1", "Active", LocalDate.now().minusMonths(6), LocalDate.now().plusDays(15), 6_000_000.0);

        // Overlapping policy pushes cumulative over 6,600,000 -> message must name existingActive and show headroom
        InsurancePolicy expired = createPolicy("OVEXP", "Expired", LocalDate.now().minusYears(1), LocalDate.now().minusDays(2), 6_000_000.0);
        MvcResult overlapRes = mockMvc.perform(post("/api/policies/" + expired.getId() + "/renew")
                        .header("Authorization", "Bearer " + makerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "policyNumber", "PN-OVLAP-" + tag,
                                "newAmount", 6_000_000.0,
                                "newPremium", 25_000.0,
                                "newEffectiveDate", LocalDate.now().toString(),
                                "newExpiryDate", LocalDate.now().plusYears(1).toString()
                        ))))
                .andReturn();
        assertEquals(400, overlapRes.getResponse().getStatus());
        String overlapMsg = objectMapper.readTree(overlapRes.getResponse().getContentAsString()).path("message").asText();
        assertTrue(overlapMsg.contains("Max total allowed is ETB 6,600,000.00"), "Expected max allowed wording: " + overlapMsg);
        assertTrue(overlapMsg.contains("Min ETB 6,000,000.00"), "Expected min allowed wording: " + overlapMsg);
        assertTrue(overlapMsg.contains(existingActive.getPolicyNumber()), "Expected overlapping policy number: " + overlapMsg);
        assertTrue(overlapMsg.contains("600,000.00"), "Expected remaining headroom ETB 600,000.00: " + overlapMsg);

        // Non-overlapping forward renewal starting AFTER existingActive expires must NOT double-count
        MvcResult forwardRes = mockMvc.perform(post("/api/policies/" + existingActive.getId() + "/renew")
                        .header("Authorization", "Bearer " + makerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "policyNumber", "PN-FWD-" + tag,
                                "newAmount", 6_300_000.0,
                                "newPremium", 26_000.0,
                                "newEffectiveDate", LocalDate.now().plusDays(16).toString(),
                                "newExpiryDate", LocalDate.now().plusYears(1).plusDays(16).toString()
                        ))))
                .andReturn();
        assertEquals(200, forwardRes.getResponse().getStatus(), forwardRes.getResponse().getContentAsString());

        // Single standalone amount above 6,600,000 gives explicit allowed range
        InsurancePolicy standalone = createPolicy("OVSTD", "Active", LocalDate.now().minusMonths(1), LocalDate.now().plusMonths(11), 6_000_000.0);
        MvcResult rangeRes = mockMvc.perform(post("/api/policies/" + standalone.getId() + "/amend")
                        .header("Authorization", "Bearer " + makerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "reason", "Testing tolerance message",
                                "policy", Map.of(
                                        "insuredAmount", 7_000_000.0,
                                        "premium", 30_000.0,
                                        "effectiveDate", standalone.getEffectiveDate(),
                                        "expiryDate", standalone.getExpiryDate()
                                )
                        ))))
                .andReturn();
        assertEquals(400, rangeRes.getResponse().getStatus());
        String rangeMsg = objectMapper.readTree(rangeRes.getResponse().getContentAsString()).path("message").asText();
        assertTrue(rangeMsg.contains("Max total allowed is ETB 6,600,000.00"), "Expected clear max allowed wording: " + rangeMsg);
        assertTrue(rangeMsg.contains("Min ETB 6,000,000.00"), "Expected clear min allowed wording: " + rangeMsg);
    }
}
