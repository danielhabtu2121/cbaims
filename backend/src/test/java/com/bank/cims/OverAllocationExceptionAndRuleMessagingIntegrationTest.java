package com.bank.cims;

import com.bank.cims.controller.GlobalExceptionHandler;
import com.bank.cims.dto.*;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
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
public class OverAllocationExceptionAndRuleMessagingIntegrationTest {

    @Autowired private RoleHierarchyService roleHierarchyService;
    @Autowired private CimsService cimsService;
    @Autowired private CollateralFacilityRelationshipService relationshipService;
    @Autowired private WorkflowExecutionService workflowExecutionService;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private LoanAccountRepository loanAccountRepository;
    @Autowired private LoanCollateralLinkRepository linkRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private BusinessSegmentRepository segmentRepository;
    @Autowired private CimsExceptionRepository exceptionRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;

    private String tag;
    private User roUser;
    private User rmUser;
    private User brmgrUser;
    private User riskUser;
    private Customer customer;
    private LoanAccount loanAccount;
    private Collateral activeCollateral;

    @BeforeEach
    void setup() {
        tag = UUID.randomUUID().toString().substring(0, 6);

        if (branchRepository.findFirstByNameIgnoreCase("Adama Branch " + tag).isEmpty()) {
            Branch b = new Branch();
            b.setId("BR-OA-" + tag);
            b.setCode("BROA-" + tag);
            b.setName("Adama Branch " + tag);
            b.setArea("Adama District");
            b.setType("Branch");
            b.setActive(true);
            branchRepository.save(b);
        }
        if (segmentRepository.findFirstByNameIgnoreCase("Corporate Banking").isEmpty()) {
            segmentRepository.save(new BusinessSegment("SEG-CORP-" + tag, "Corporate Banking", "Corporate Banking", "Medium", true));
        }

        roUser = createUser("ro_oa_" + tag, "RO", "Adama Branch " + tag, "Adama District");
        rmUser = createUser("rm_oa_" + tag, "RM", "Adama Branch " + tag, "Adama District");
        brmgrUser = createUser("brmgr_oa_" + tag, "BRMGR", "Adama Branch " + tag, "Adama District");
        riskUser = createUser("risk_oa_" + tag, "RISK", "Head Office", "Head Office");

        customer = new Customer();
        customer.setId("CUST-OA-" + tag);
        customer.setCif("CIF-OA-" + tag);
        customer.setName("Ethio Industrial PLC " + tag);
        customer.setCustomerType("Corporate");
        customer.setSegment("Corporate Banking");
        customer.setBranch("Adama Branch " + tag);
        customer.setStatus("Active");
        customer.setNationalId("NID-OA-" + tag);
        customer.setTaxIdNo("TIN-OA-" + tag);
        customer.setPhone("+251911000111");
        customerRepository.save(customer);

        loanAccount = new LoanAccount();
        loanAccount.setId("LN-OA-" + tag);
        loanAccount.setLoanReference("LN-REF-OA-" + tag);
        loanAccount.setCustomerId(customer.getId());
        loanAccount.setApprovedLimit(15_000_000.0);
        loanAccount.setOutstandingBalance(12_000_000.0);
        loanAccount.setFacilityType("Term Loan");
        loanAccount.setStatus("Active");
        loanAccount.setSegment("Corporate Banking");
        loanAccount.setBankingType("CONVENTIONAL");
        loanAccount.setBranch("Adama Branch " + tag);
        loanAccount.setRmUserId(rmUser.getUsername());
        loanAccount.setLineCurrency("ETB");
        loanAccountRepository.save(loanAccount);

        activeCollateral = new Collateral();
        activeCollateral.setId("COL-OA-" + tag);
        activeCollateral.setCode("CIMS-OA-" + tag);
        activeCollateral.setCustomerId(customer.getId());
        activeCollateral.setType("Property");
        activeCollateral.setCategory("Commercial Building");
        activeCollateral.setOwningSegment("Corporate Banking");
        activeCollateral.setBankingType("CONVENTIONAL");
        activeCollateral.setBranch("Adama Branch " + tag);
        activeCollateral.setDistrict("Adama District");
        activeCollateral.setStatus("Active");
        activeCollateral.setAuthStat("A");
        activeCollateral.setRecordStat("O");
        activeCollateral.setValuationAmount(10_000_000.0);
        activeCollateral.setEstimatedValue(10_000_000.0);
        activeCollateral.setHaircut(20.0);
        activeCollateral.setNsv(8_000_000.0);
        activeCollateral.setLimitContribution(8_000_000.0);
        activeCollateral.setCollateralRank("1st");
        activeCollateral.setValuationDate(LocalDate.now().minusDays(5).toString());
        activeCollateral.setMakerId(roUser.getUsername());
        activeCollateral.setMakerDtStamp(LocalDateTime.now().minusDays(5).toString());
        activeCollateral.setTitleDeedNumber("TD-OA-" + tag);
        activeCollateral.setLhcNumber("LHC-OA-" + tag);
        activeCollateral.setLocationAddress("Adama Woreda 01");
        collateralRepository.save(activeCollateral);
    }

    @Test
    @DisplayName("1. Capacity Overflow exception config resolves exclusively to RM or BRMGR (single stage)")
    void roleHierarchyRoutesCapacityOverflowToRmOrBrmgr() {
        ApprovalHierarchyConfig cfg = roleHierarchyService.findExceptionWorkflowConfig(
                "Capacity Overflow", "Corporate Banking", "Adama Branch " + tag, "Adama District");
        assertNotNull(cfg);
        assertEquals("Capacity Overflow", cfg.getExceptionType());
        assertEquals(1, cfg.getApprovalLevels());

        String stage1Role = roleHierarchyService.resolveExceptionApproverRole(
                "Capacity Overflow", "Corporate Banking", "Adama Branch " + tag, "Adama District");
        assertEquals("RM,BRMGR", stage1Role);
        assertEquals("RM,BRMGR", roleHierarchyService.resolveExceptionApproverRole(
                "Allocation Overflow", "Corporate Banking", "Adama Branch " + tag, "Adama District"));

        assertTrue(roleHierarchyService.isAuthorizedToActOn("RM", stage1Role));
        assertTrue(roleHierarchyService.isAuthorizedToActOn("BRM", stage1Role));
        assertTrue(roleHierarchyService.isAuthorizedToActOn("BRMGR", stage1Role));
        assertTrue(roleHierarchyService.isAuthorizedToActOn("BRANCH_MANAGER", stage1Role));
        assertFalse(roleHierarchyService.isAuthorizedToActOn("RO", stage1Role));
        assertFalse(roleHierarchyService.isAuthorizedToActOn("AUDITOR", stage1Role));
        assertFalse(roleHierarchyService.isAuthorizedToActOn("RISK", stage1Role));
    }

    @Test
    @DisplayName("2. Collateral registration >100% rejects without exception and succeeds with RM exception approval")
    void registrationOver100PctRejectedWithoutExceptionThenApprovedByRm() {
        actAs(roUser);

        Collateral col = new Collateral();
        col.setId("COL-REG-OA-" + tag);
        col.setCode("CIMS-REG-OA-" + tag);
        col.setCustomerId(customer.getId());
        col.setType("Vehicle");
        col.setCategory("Vehicle");
        col.setOwnerType("Borrower-owned");
        col.setOwningSegment("Corporate Banking");
        col.setBankingType("CONVENTIONAL");
        col.setBranch("Adama Branch " + tag);
        col.setDistrict("Adama District");
        col.setValuationAmount(10_000_000.0);
        col.setHaircut(20.0); // NSV = 8,000,000.0
        col.setValuationDate(LocalDate.now().minusDays(2).toString());
        col.setVehiclePlateNumber("ET-OA-" + tag);
        col.setVehicleChassisNumber("CHS-OA-" + tag);
        col.setVehicleEngineNumber("ENG-OA-" + tag);
        col.setVehicleYear(2024);

        List<Map<String, Object>> overAllocations = List.of(Map.of(
                "facilityId", loanAccount.getId(),
                "allocatedAmount", 10_000_000.0 // 125% of 8M NSV
        ));

        // Attach mandatory documents if configured via simple map so doc check passes
        List<Map<String, Object>> docs = List.of(
                Map.of("type", "Libre / Vehicle Ownership Book", "name", "Libre Book", "fileName", "libre.pdf", "fileContent", "ZHVtbXk=", "isMandatory", true),
                Map.of("type", "Valuation Report", "name", "Valuation Report", "fileName", "val.pdf", "fileContent", "ZHVtbXk=", "isMandatory", true),
                Map.of("type", "Title Deed / Property Ownership Certificate", "name", "Ownership Doc", "fileName", "doc.pdf", "fileContent", "ZHVtbXk=", "isMandatory", true)
        );

        // A. Without Capacity Overflow exception -> explicit rule violation
        IllegalArgumentException blocked = assertThrows(IllegalArgumentException.class, () ->
                cimsService.registerCollateralWithAllocations(col, overAllocations, docs, List.of(), false, roUser.getUsername()));
        assertTrue(blocked.getMessage().contains("Allocation Overflow"), "Expected Allocation Overflow, got: " + blocked.getMessage());
        assertTrue(blocked.getMessage().contains("125.0%"), "Expected explicit percentage, got: " + blocked.getMessage());
        assertTrue(blocked.getMessage().contains("RM") && blocked.getMessage().contains("BRMGR"),
                "Expected explicit RM/BRMGR exception guidance, got: " + blocked.getMessage());

        // B. With Capacity Overflow exception -> Pending Exception Approval routed to RM,BRMGR
        List<Map<String, Object>> capExceptions = List.of(Map.of(
                "exceptionType", "Capacity Overflow",
                "failedRequirement", "Collateral Capacity Overflow",
                "reason", "Borrower holds cash margin & confirmed export receivables backing 125% security allocation.",
                "comments", "RM credit memo signed",
                "validityDays", 60
        ));
        Map<String, Object> regResult = cimsService.registerCollateralWithAllocations(
                col, overAllocations, docs, capExceptions, false, roUser.getUsername());
        assertEquals("EXCEPTION_BASED", regResult.get("submissionType"));
        String wfTaskId = String.valueOf(regResult.get("workflowTaskId"));
        WorkflowTask excTask = workflowTaskRepository.findById(wfTaskId).orElseThrow();
        assertEquals("RM,BRMGR", excTask.getCandidateRole());

        // Unauthorized role (RISK) cannot approve RM/BRMGR Capacity Overflow stage
        actAs(riskUser);
        assertThrows(IllegalStateException.class, () ->
                workflowExecutionService.approveWorkflowTask(excTask.getId(), riskUser.getUsername(), "RISK", "Should fail"));

        // RM approves the Capacity Overflow exception
        actAs(rmUser);
        WorkflowActionResultDto excApproved = workflowExecutionService.approveWorkflowTask(
                excTask.getId(), rmUser.getUsername(), "RM", "Approved 125% allocation under RM exception authority.");
        assertTrue(excApproved.isSuccess());
        assertEquals("Approved", excApproved.getWorkflowStatus());

        // Resumed normal collateral registration task completes activation cleanly
        WorkflowTask resumedNormal = workflowTaskRepository.findByEntityId(col.getId()).stream()
                .filter(t -> "Collateral".equalsIgnoreCase(t.getEntityType()) && "Pending".equalsIgnoreCase(t.getStatus()))
                .findFirst().orElseThrow();
        workflowExecutionService.approveWorkflowTask(
                resumedNormal.getId(), rmUser.getUsername(), "RM", "Normal registration approved after Capacity Overflow waiver.");

        Collateral saved = collateralRepository.findById(col.getId()).orElseThrow();
        assertEquals("Active", saved.getStatus());
        assertEquals(125.0, Math.round(saved.getUtilizationPercentage() * 10.0) / 10.0);
    }

    @Test
    @DisplayName("3. Facility link >100% fails without exception, passes pre-validation with waiver, and activates after BRMGR approval")
    void relationshipLinkOver100PctRejectedWithoutExceptionThenApprovedByBrmgr() {
        actAs(roUser);

        RelationshipRequestDto req = new RelationshipRequestDto();
        req.setCollateralId(activeCollateral.getId());
        req.setLoanAccountId(loanAccount.getId());
        req.setFacilityId(loanAccount.getId());
        req.setAllocatedAmount(12_000_000.0); // 150% of 8M NSV
        req.setLinkageType("Primary");
        req.setUserId(roUser.getUsername());
        req.setChangeReason("Link over 100% allocation");

        // Pre-validation without exception blocks
        RelationshipValidationResultDto preNoExc = relationshipService.validateRelationship(req);
        assertFalse(preNoExc.isCanProceed());
        ValidationCheckItemDto capCheck = preNoExc.getChecks().stream()
                .filter(c -> "VAL-REL-CAPACITY".equals(c.getRuleKey()))
                .findFirst().orElseThrow();
        assertTrue(capCheck.isOverrideable());
        assertEquals("Capacity Overflow", capCheck.getExceptionType());

        // Create without exception -> rejected with explicit rule & RM/BRMGR guidance
        IllegalArgumentException blocked = assertThrows(IllegalArgumentException.class, () ->
                relationshipService.createRelationship(req, roUser.getUsername()));
        assertTrue(blocked.getMessage().contains("Allocation Overflow"));
        assertTrue(blocked.getMessage().contains("150.0%"));
        assertTrue(blocked.getMessage().contains("RM") && blocked.getMessage().contains("BRMGR"));

        // Submit WITH justified Capacity Overflow exception
        req.setSubmitWithException(true);
        req.setExceptionType("Capacity Overflow");
        req.setExceptionReason("Branch credit committee endorsed 150% facility allocation against commercial building.");
        req.setExceptionComments("Supplementary corporate guarantee held.");

        RelationshipValidationResultDto preWithExc = relationshipService.validateRelationship(req);
        assertTrue(preWithExc.isCanProceed());

        CollateralFacilityLinkDto created = relationshipService.createRelationship(req, roUser.getUsername());
        assertEquals("Pending Exception Approval", created.getStatus());

        CimsException exc = exceptionRepository.findByEntityTypeAndEntityId("LoanCollateralLink", created.getId())
                .stream().findFirst().orElseThrow();
        assertEquals("Capacity Overflow", exc.getExceptionType());
        assertEquals("RM,BRMGR", exc.getAssignedToRole());

        WorkflowTask excTask = workflowTaskRepository.findByEntityId(exc.getId()).stream()
                .filter(t -> "Pending".equalsIgnoreCase(t.getStatus()))
                .findFirst().orElseThrow();
        assertEquals("RM,BRMGR", excTask.getCandidateRole());

        // Branch Manager (BRMGR) approves the Capacity Overflow exception
        actAs(brmgrUser);
        WorkflowActionResultDto excRes = workflowExecutionService.approveWorkflowTask(
                excTask.getId(), brmgrUser.getUsername(), "BRMGR", "BRMGR approves >100% capacity allocation.");
        assertTrue(excRes.isSuccess());

        // Resumed link creation task -> checker approval activates with 150% collateral utilization
        WorkflowTask linkTask = workflowTaskRepository.findByEntityId(created.getId()).stream()
                .filter(t -> "LoanCollateralLink".equalsIgnoreCase(t.getEntityType()) && "Pending".equalsIgnoreCase(t.getStatus()))
                .findFirst().orElseThrow();
        actAs(rmUser);
        workflowExecutionService.approveWorkflowTask(
                linkTask.getId(), rmUser.getUsername(), "RM", "Final link authorization after BRMGR exception approval.");

        LoanCollateralLink activeLink = linkRepository.findById(created.getId()).orElseThrow();
        assertEquals("Active", activeLink.getStatus());
        Collateral reloaded = collateralRepository.findById(activeCollateral.getId()).orElseThrow();
        assertEquals(150.0, Math.round(reloaded.getUtilizationPercentage() * 10.0) / 10.0);
    }

    @Test
    @DisplayName("4. Updating active link >100% requires and honors RM/BRMGR exception workflow")
    void updateActiveRelationshipOver100PctWithExceptionRoutesToRmOrBrmgr() {
        actAs(roUser);
        RelationshipRequestDto initReq = new RelationshipRequestDto();
        initReq.setCollateralId(activeCollateral.getId());
        initReq.setLoanAccountId(loanAccount.getId());
        initReq.setFacilityId(loanAccount.getId());
        initReq.setAllocatedAmount(4_000_000.0); // 50%
        initReq.setLinkageType("Primary");
        initReq.setChangeReason("Initial 50% facility allocation");
        CollateralFacilityLinkDto linkDto = relationshipService.createRelationship(initReq, roUser.getUsername());
        assertEquals("Pending Approval", linkDto.getStatus());

        // Checker RM approves the initial 50% link so it becomes Active
        WorkflowTask initTask = workflowTaskRepository.findByEntityId(linkDto.getId()).stream()
                .filter(t -> "Pending".equalsIgnoreCase(t.getStatus()))
                .findFirst().orElseThrow();
        actAs(rmUser);
        workflowExecutionService.approveWorkflowTask(initTask.getId(), rmUser.getUsername(), "RM", "Approve initial 50% link");
        assertEquals("Active", linkRepository.findById(linkDto.getId()).orElseThrow().getStatus());

        // Maker RO tries updating allocation to 130% without exception -> blocked
        actAs(roUser);
        RelationshipRequestDto updateReq = new RelationshipRequestDto();
        updateReq.setCollateralId(activeCollateral.getId());
        updateReq.setLoanAccountId(loanAccount.getId());
        updateReq.setAllocatedAmount(10_400_000.0); // 130% of 8M NSV
        updateReq.setChangeReason("Increase facility security share");

        assertThrows(IllegalArgumentException.class, () ->
                relationshipService.updateRelationship(linkDto.getId(), updateReq, roUser.getUsername()));

        // Submit update WITH exception -> Pending Exception Approval routed to RM,BRMGR
        updateReq.setSubmitWithException(true);
        updateReq.setExceptionType("Capacity Overflow");
        updateReq.setExceptionReason("Approved seasonal working capital line expansion.");
        CollateralFacilityLinkDto updated = relationshipService.updateRelationship(linkDto.getId(), updateReq, roUser.getUsername());
        assertEquals("Pending Exception Approval", updated.getStatus());

        CimsException exc = exceptionRepository.findByEntityTypeAndEntityId("LoanCollateralLink", linkDto.getId())
                .stream().findFirst().orElseThrow();
        assertEquals("Capacity Overflow", exc.getExceptionType());
        assertEquals("RM,BRMGR", exc.getAssignedToRole());
    }

    @Test
    @DisplayName("5. GlobalExceptionHandler returns explicit rule messages instead of raw SQL/generic errors")
    void globalExceptionHandlerReturnsExplicitStructuredRuleMessages() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<Map<String, Object>> bad = handler.badRequest(new IllegalArgumentException("Allocation Overflow rule failed"));
        assertEquals(400, bad.getStatusCode().value());
        assertEquals(Boolean.FALSE, bad.getBody().get("success"));
        assertEquals("Allocation Overflow rule failed", bad.getBody().get("message"));
        assertEquals(bad.getBody().get("error"), bad.getBody().get("message"));
        assertEquals("VALIDATION_RULE_VIOLATION", bad.getBody().get("ruleCode"));

        ResponseEntity<Map<String, Object>> optLock = handler.optimisticLock(
                new OptimisticLockingFailureException("Batch update returned unexpected row count from update [0]; actual row count: 0"));
        assertEquals(409, optLock.getStatusCode().value());
        assertTrue(String.valueOf(optLock.getBody().get("message")).contains("Concurrent Modification Conflict"));
        assertFalse(String.valueOf(optLock.getBody().get("message")).contains("row count"));

        ResponseEntity<Map<String, Object>> dupKey = handler.dataIntegrity(
                new DataIntegrityViolationException("ERROR: duplicate key value violates unique constraint \"uk_code\""));
        assertEquals(400, dupKey.getStatusCode().value());
        assertTrue(String.valueOf(dupKey.getBody().get("message")).contains("Duplicate Identifier Rule Violation"));
        assertFalse(String.valueOf(dupKey.getBody().get("message")).contains("uk_code"));

        ResponseEntity<Map<String, Object>> overflow = handler.dataIntegrity(
                new DataIntegrityViolationException("ERROR: numeric field overflow"));
        assertTrue(String.valueOf(overflow.getBody().get("message")).contains("Field Capacity / Numeric Precision Rule Violation"));

        ResponseEntity<Map<String, Object>> sqlLeak = handler.generic(
                new RuntimeException("org.hibernate.exception.SQLGrammarException: relation missing"));
        assertEquals(500, sqlLeak.getStatusCode().value());
        assertFalse(String.valueOf(sqlLeak.getBody().get("message")).contains("org.hibernate"));
        assertTrue(String.valueOf(sqlLeak.getBody().get("message")).contains("System Validation Error"));
    }

    private User createUser(String username, String role, String branch, String district) {
        User u = new User();
        u.setId("usr-" + username);
        u.setUsername(username);
        u.setPassword("password123");
        u.setFullName(username.toUpperCase(Locale.ROOT));
        u.setRole(role);
        u.setBranch(branch);
        u.setDistrict(district);
        u.setSegment("Corporate Banking");
        u.setSegmentIds("Corporate Banking,MSME Banking,Retail Banking");
        u.setBankingType("ALL");
        u.setActive(true);
        return userRepository.save(u);
    }

    private void actAs(User user) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        user.getUsername(),
                        "N/A",
                        List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole()))));
    }
}
