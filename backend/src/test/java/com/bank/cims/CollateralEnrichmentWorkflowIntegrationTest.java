package com.bank.cims;

import com.bank.cims.dto.CbsEnrichmentRequestDto;
import com.bank.cims.dto.WorkflowActionResultDto;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.CbsEnrichmentService;
import com.bank.cims.service.WorkflowExecutionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
public class CollateralEnrichmentWorkflowIntegrationTest {

    @Autowired private CbsEnrichmentService enrichmentService;
    @Autowired private WorkflowExecutionService workflowExecutionService;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;
    @Autowired private CbsCollateralProvenanceLogRepository provenanceLogRepository;
    @Autowired private ApprovalHierarchyConfigRepository approvalHierarchyConfigRepository;
    @Autowired private ApprovalWorkflowStageRepository approvalWorkflowStageRepository;

    private String tag;
    private Branch branch;
    private User ro;
    private User rm;
    private Collateral col;

    @BeforeEach
    void setup() {
        tag = UUID.randomUUID().toString().substring(0, 6);

        branch = new Branch();
        branch.setId("brn-enr-" + tag);
        branch.setCode("BREN" + tag.substring(0, 3).toUpperCase(Locale.ROOT));
        branch.setCbsBranchCode(branch.getCode());
        branch.setName("Enrich Test Branch " + tag);
        branch.setType("Branch");
        branch.setActive(true);
        branchRepository.save(branch);

        ro = saveUser("ro_enr_" + tag, "RO", branch.getName());
        rm = saveUser("rm_enr_" + tag, "RM", branch.getName());

        boolean hasNormalCfg = approvalHierarchyConfigRepository.findAll().stream()
                .anyMatch(c -> c.isActive() && ("NORMAL".equalsIgnoreCase(c.getWorkflowKind()) || c.getWorkflowKind() == null));
        if (!hasNormalCfg) {
            ApprovalHierarchyConfig cfg = new ApprovalHierarchyConfig();
            cfg.setId("ah-enr-norm-" + tag);
            cfg.setWorkflowKind("NORMAL");
            cfg.setTransactionType("NORMAL_MAKER_CHECKER");
            cfg.setRequestTypeScope("ALL");
            cfg.setWorkflowName("Normal Maker-Checker Approval");
            cfg.setMakerRole("RO");
            cfg.setLevel1Role("RM");
            cfg.setApprovalLevels(1);
            cfg.setActive(true);
            approvalHierarchyConfigRepository.save(cfg);

            ApprovalWorkflowStage s1 = new ApprovalWorkflowStage();
            s1.setId("st-enr-1-" + tag);
            s1.setWorkflowConfigId(cfg.getId());
            s1.setStageOrder(1);
            s1.setStageName("RM Checker Review");
            s1.setApproverRole("RM");
            s1.setOrgLevel("BRANCH");
            s1.setActive(true);
            approvalWorkflowStageRepository.save(s1);
        }

        Customer cust = new Customer();
        cust.setId("cst-enr-" + tag);
        cust.setCif("CIF-ENR-" + tag);
        cust.setName("Enrich Borrower " + tag);
        cust.setCustomerType("Corporate");
        cust.setSegment("Corporate Banking");
        cust.setBranch(branch.getName());
        cust.setStatus("Active");
        cust.setAuthStat("A");
        cust.setRecordStat("O");
        customerRepository.save(cust);

        col = new Collateral();
        col.setId("col-enr-" + tag);
        col.setCode("COL-ENR-" + tag);
        col.setCustomerId(cust.getId());
        col.setDescription("Initial CBS Description");
        col.setType("Building");
        col.setCategory("Commercial Building");
        col.setOwnerType("Borrower-owned");
        col.setOriginType("CBS_IMPORTED");
        col.setEnrichmentStatus("PENDING_ENRICHMENT");
        col.setDataQualityStatus("INCOMPLETE");
        col.setBranch(branch.getCode());
        col.setOwningSegment("Corporate Banking");
        col.setValuationAmount(1_000_000.0);
        col.setStatus("Active");
        col.setAuthStat("A");
        col.setRecordStat("O");

        CollateralOwner existingOwner = new CollateralOwner();
        existingOwner.setId("own-enr-" + tag);
        existingOwner.setCollateralId(col.getId());
        existingOwner.setName("Original Owner");
        existingOwner.setPercentage(100.0);
        existingOwner.setRelationship("Borrower");
        col.getOwners().add(existingOwner);

        col = collateralRepository.saveAndFlush(col);
    }

    private User saveUser(String username, String role, String branchName) {
        User u = new User();
        u.setId("usr-" + UUID.randomUUID().toString().substring(0, 8));
        u.setUsername(username);
        u.setPassword("password123");
        u.setFullName(username.toUpperCase(Locale.ROOT));
        u.setRole(role);
        u.setBranch(branchName);
        u.setSegment("Corporate Banking");
        u.setSegmentIds("Corporate Banking");
        u.setBankingType("CONVENTIONAL");
        u.setActive(true);
        return userRepository.save(u);
    }

    private void actAs(User u) {
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                u.getUsername(), "N/A", List.of(new SimpleGrantedAuthority("ROLE_" + u.getRole())));
        auth.setDetails(u);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    @DisplayName("Draft enrichment saves fields & merges existing owner cleanly without creating a workflow task")
    void testDraftSavePersistsDataAndMergesOwnersWithoutOrphanCrash() {
        actAs(ro);
        CbsEnrichmentRequestDto req = new CbsEnrichmentRequestDto();
        req.setDescription("Updated CBS Building Description");
        req.setGpsCoordinates("9.0227, 38.7468");
        req.setTitleDeedNumber("TD-ENR-" + tag);
        req.setValuationAmount(2_500_000.0);
        req.setBranch(branch.getCode());
        req.setOwningSegment("Corporate Banking");
        req.setChangeReason("Completed title deed and GPS coordinates");
        req.setSubmitForChecker(false);

        CollateralOwner updatedOwner = new CollateralOwner();
        updatedOwner.setId("own-enr-" + tag);
        updatedOwner.setName("Updated Legal Owner");
        updatedOwner.setPercentage(100.0);
        updatedOwner.setRelationship("Borrower");

        CollateralOwner blankPlaceholder = new CollateralOwner();
        blankPlaceholder.setId("");
        blankPlaceholder.setName("   ");
        req.setOwners(List.of(updatedOwner, blankPlaceholder));

        Collateral saved = enrichmentService.enrichCollateral(col.getId(), req, ro.getUsername());
        assertEquals("DRAFT", saved.getEnrichmentStatus());
        assertEquals("Updated CBS Building Description", saved.getDescription());
        assertEquals("9.0227, 38.7468", saved.getGpsCoordinates());
        assertEquals("TD-ENR-" + tag, saved.getTitleDeedNumber());
        assertEquals(2_500_000.0, saved.getValuationAmount());
        assertEquals(1, saved.getOwners().size());
        assertEquals("own-enr-" + tag, saved.getOwners().get(0).getId());
        assertEquals("Updated Legal Owner", saved.getOwners().get(0).getName());

        List<WorkflowTask> tasks = workflowTaskRepository.findByEntityId(col.getId());
        assertTrue(tasks.isEmpty(), "Draft save must not create a workflow approval task");
    }

    @Test
    @DisplayName("Submitting enrichment creates COLLATERAL_ENRICHMENT WorkflowTask routed to RM and keeps CBS collateral Active")
    void testSubmitEnrichmentCreatesWorkflowTaskAndApproveUpdatesStatus() {
        actAs(ro);
        CbsEnrichmentRequestDto req = new CbsEnrichmentRequestDto();
        req.setDescription("Ready for RM Review");
        req.setGpsCoordinates("9.0101, 38.7501");
        req.setTitleDeedNumber("TD-SUB-" + tag);
        req.setValuationAmount(3_000_000.0);
        req.setBranch(branch.getCode());
        req.setOwningSegment("Corporate Banking");
        req.setChangeReason("Enriched CBS data ready for checker verification");
        req.setSubmitForChecker(true);

        Collateral submitted = enrichmentService.enrichCollateral(col.getId(), req, ro.getUsername());
        assertEquals("PENDING_CHECKER", submitted.getEnrichmentStatus());
        assertEquals("UNDER_REVIEW", submitted.getDataQualityStatus());
        assertEquals("Active", submitted.getStatus(), "Active CBS collateral must stay Active during enrichment review");
        assertEquals("A", submitted.getAuthStat(), "Active CBS collateral authStat must remain A");
        assertEquals("O", submitted.getRecordStat(), "Active CBS collateral recordStat must remain O");

        List<WorkflowTask> tasks = workflowTaskRepository.findByEntityId(col.getId()).stream()
                .filter(t -> "COLLATERAL_ENRICHMENT".equalsIgnoreCase(t.getActionType()))
                .toList();
        assertEquals(1, tasks.size(), "Submitting enrichment must create a WorkflowTask");
        WorkflowTask task = tasks.get(0);
        assertEquals("Pending", task.getStatus());
        assertEquals("RM", task.getCandidateRole());
        assertNotNull(task.getPayloadDiffJson());
        assertTrue(task.getPayloadDiffJson().contains("Ready for RM Review"));

        actAs(rm);
        WorkflowActionResultDto approveRes = workflowExecutionService.approveWorkflowTask(
                task.getId(), rm.getUsername(), "RM", "Verified title deed and valuation");
        assertTrue(approveRes.isSuccess());

        Collateral approved = collateralRepository.findById(col.getId()).orElseThrow();
        assertEquals("APPROVED", approved.getEnrichmentStatus());
        assertEquals("Active", approved.getStatus());
        assertEquals("A", approved.getAuthStat());
        assertEquals(rm.getUsername(), approved.getCheckerId());
        assertTrue(provenanceLogRepository.findByCollateralIdOrderByChangedAtDesc(col.getId()).stream()
                .anyMatch(p -> "ENRICHMENT_APPROVAL".equals(p.getFieldName())));
    }

    @Test
    @DisplayName("Returning or rejecting COLLATERAL_ENRICHMENT task preserves Active CBS collateral status")
    void testReturnAndRejectPreserveActiveCollateral() {
        actAs(ro);
        Collateral submitted = enrichmentService.submitForChecker(col.getId(), ro.getUsername());
        WorkflowTask task = workflowTaskRepository.findByEntityId(submitted.getId()).stream()
                .filter(t -> "COLLATERAL_ENRICHMENT".equalsIgnoreCase(t.getActionType()))
                .findFirst().orElseThrow();

        actAs(rm);
        workflowExecutionService.returnWorkflowTask(task.getId(), rm.getUsername(), "RM", "Fix GPS coordinate format");
        Collateral returned = collateralRepository.findById(col.getId()).orElseThrow();
        assertEquals("RETURNED", returned.getEnrichmentStatus());
        assertEquals("Active", returned.getStatus(), "Returning enrichment must not downgrade Active CBS collateral to Draft");
        assertEquals("A", returned.getAuthStat());

        // Resubmit and permanently reject enrichment
        actAs(ro);
        workflowExecutionService.resubmitTask(task.getId(), ro.getUsername(), "Resubmitted");
        actAs(rm);
        workflowExecutionService.rejectWorkflowTask(task.getId(), rm.getUsername(), "RM", "Duplicate valuation report");
        Collateral rejected = collateralRepository.findById(col.getId()).orElseThrow();
        assertEquals("REJECTED", rejected.getEnrichmentStatus());
        assertEquals("Active", rejected.getStatus(), "Rejecting enrichment must not deactivate Active CBS collateral");
        assertEquals("A", rejected.getAuthStat());
    }
}
