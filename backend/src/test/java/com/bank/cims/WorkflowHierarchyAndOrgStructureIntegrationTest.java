package com.bank.cims;

import com.bank.cims.controller.AdminConfigController;
import com.bank.cims.controller.WorkflowController;
import com.bank.cims.dto.WorkflowActionResultDto;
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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
public class WorkflowHierarchyAndOrgStructureIntegrationTest {

    @Autowired private AdminConfigController adminConfigController;
    @Autowired private WorkflowController workflowController;
    @Autowired private WorkflowExecutionService workflowExecutionService;
    @Autowired private WorkflowAuthorizationService workflowAuthorizationService;
    @Autowired private RoleHierarchyService roleHierarchyService;
    @Autowired private DashboardService dashboardService;
    @Autowired private CimsService cimsService;

    @Autowired private UserRepository userRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private OrganizationalUnitRepository organizationalUnitRepository;
    @Autowired private UserOrgAssignmentRepository userOrgAssignmentRepository;
    @Autowired private ApprovalHierarchyConfigRepository approvalHierarchyConfigRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;
    @Autowired private ApprovalHistoryRepository approvalHistoryRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private CimsExceptionRepository cimsExceptionRepository;
    @Autowired private MandatoryDocumentRuleRepository mandatoryDocumentRuleRepository;

    private OrganizationalUnit eastDist;
    private OrganizationalUnit westDist;
    private OrganizationalUnit adamaDist;
    private Branch boleBranch;
    private Branch merkatoBranch;
    private Branch adamaBranch;
    private Branch fakeDistBranch;

    private User sysadmin;
    private User eastRoMaker;
    private User eastRmChecker;
    private User eastBrmgr;
    private User eastDistDir;
    private User eastSrmgmt;
    private User westDistDir;
    private User westRmChecker;
    private User riskOfficer;
    private Customer eastCust;

    @BeforeEach
    void setupOrgAndUsers() {
        RequestContextHolder.resetRequestAttributes();

        eastDist = saveDistrict("org-dist-aa-east", "DIST-AA-EAST", "Addis Ababa – East");
        westDist = saveDistrict("org-dist-aa-west", "DIST-AA-WEST", "Addis Ababa – West");
        adamaDist = saveDistrict("org-dist-adama", "DIST-ADAMA", "Adama");

        fakeDistBranch = new Branch();
        fakeDistBranch.setId("brn-dist-east");
        fakeDistBranch.setCode("DIST-AA-EAST");
        fakeDistBranch.setName("Addis Ababa East District");
        fakeDistBranch.setType("DistrictOffice");
        fakeDistBranch.setParentDistrictId("org-ho");
        fakeDistBranch.setCanonicalDistrictId(eastDist.getId());
        fakeDistBranch.setActive(false);
        branchRepository.save(fakeDistBranch);

        boleBranch = saveBranch("brn-bole", "BR0101", "Bole Special Branch", "CorporateCenter", eastDist.getId());
        merkatoBranch = saveBranch("brn-merkato", "BR0102", "Merkato Branch", "Branch", westDist.getId());
        adamaBranch = saveBranch("brn-adama", "BR0201", "Adama Branch", "Branch", adamaDist.getId());

        sysadmin = saveUser("usr-wf-sysadmin", "wf_sysadmin", "SYSADMIN", "Head Office", null, null, "Corporate Banking");
        eastRoMaker = saveUser("usr-wf-ro-east", "ro_east", "RO", boleBranch.getName(), eastDist.getId(), eastDist.getName(), "Corporate Banking");
        eastRmChecker = saveUser("usr-wf-rm-east", "rm_east", "RM", boleBranch.getName(), eastDist.getId(), eastDist.getName(), "Corporate Banking");
        eastBrmgr = saveUser("usr-wf-brmgr-east", "brmgr_east", "BRMGR", boleBranch.getName(), eastDist.getId(), eastDist.getName(), "Corporate Banking");
        eastDistDir = saveUser("usr-wf-distdir-east", "distdir_east", "DISTDIR", "Head Office", eastDist.getId(), eastDist.getName(), "Corporate Banking");
        eastSrmgmt = saveUser("usr-wf-srmgmt-east", "srmgmt_east", "SRMGMT", "Head Office", eastDist.getId(), eastDist.getName(), "Corporate Banking");
        westDistDir = saveUser("usr-wf-distdir-west", "distdir_west", "DISTDIR", "Head Office", westDist.getId(), westDist.getName(), "Corporate Banking");
        westRmChecker = saveUser("usr-wf-rm-west", "rm_west", "RM", merkatoBranch.getName(), westDist.getId(), westDist.getName(), "Corporate Banking");
        riskOfficer = saveUser("usr-wf-risk", "risk_ho", "RISK", "Head Office", null, null, "Corporate Banking");

        eastCust = new Customer();
        eastCust.setId("cust-wf-east-" + UUID.randomUUID().toString().substring(0, 6));
        eastCust.setCif("CIF-WFE-" + UUID.randomUUID().toString().substring(0, 6));
        eastCust.setName("East Enterprise PLC");
        eastCust.setBranch(boleBranch.getName());
        eastCust.setDistrict(eastDist.getName());
        eastCust.setSegment("Corporate Banking");
        eastCust.setStatus("Active");
        eastCust.setAuthStat("A");
        eastCust.setRecordStat("O");
        customerRepository.save(eastCust);
    }

    @AfterEach
    void cleanupRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    private OrganizationalUnit saveDistrict(String id, String code, String name) {
        OrganizationalUnit ou = new OrganizationalUnit();
        ou.setId(id);
        ou.setCode(code);
        ou.setName(name);
        ou.setUnitType("DISTRICT");
        ou.setParentId("org-ho");
        ou.setActive(true);
        return organizationalUnitRepository.save(ou);
    }

    private Branch saveBranch(String id, String code, String name, String type, String districtId) {
        Branch b = new Branch();
        b.setId(id);
        b.setCode(code);
        b.setName(name);
        b.setType(type);
        b.setParentDistrictId(districtId);
        b.setCanonicalDistrictId(districtId);
        b.setActive(true);
        return branchRepository.save(b);
    }

    private User saveUser(String id, String username, String role, String branch, String districtId, String districtName, String segment) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        u.setPassword("$2a$10$dummyhash");
        u.setFullName(username);
        u.setRole(role);
        u.setBranch(branch);
        u.setDistrictId(districtId);
        u.setDistrict(districtName);
        u.setSegment(segment);
        u.setSegmentIds("[\"" + segment + "\"]");
        u.setActive(true);
        return userRepository.save(u);
    }

    private void actAs(User user) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute("authenticatedUser", user);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
    }

    private Collateral createDraftCollateral(String branchName, String districtName) {
        Collateral col = new Collateral();
        col.setId("col-wf-" + UUID.randomUUID().toString().substring(0, 6));
        col.setCode("COL-WF-" + UUID.randomUUID().toString().substring(0, 6));
        col.setDescription("Workflow Verification Collateral");
        col.setCustomerId(eastCust.getId());
        col.setCategory("Immovable Properties");
        col.setType("Commercial Building");
        col.setOwningSegment("Corporate Banking");
        col.setBranch(branchName);
        col.setDistrict(districtName);
        col.setValuationAmount(5_000_000.0);
        col.setHaircut(10.0);
        col.setStatus("Draft");
        col.setAuthStat("U");
        col.setRecordStat("U");
        return collateralRepository.save(col);
    }

    @Test
    @DisplayName("1. DistrictOffice rows are excluded from operating branches and blocked from branch creation")
    void testDistrictOfficesNotTreatedAsBranches() {
        actAs(sysadmin);
        List<Branch> adminBranches = adminConfigController.getBranches();
        assertFalse(adminBranches.stream().anyMatch(b -> "DistrictOffice".equalsIgnoreCase(b.getType())));
        assertFalse(adminBranches.stream().anyMatch(b -> "brn-dist-east".equalsIgnoreCase(b.getId())));

        Branch invalid = new Branch();
        invalid.setCode("DIST-FAKE");
        invalid.setName("Fake District Branch");
        invalid.setType("DistrictOffice");
        assertThrows(IllegalArgumentException.class, () -> adminConfigController.saveBranch(invalid, sysadmin.getId(), null));
    }

    @Test
    @DisplayName("2. Consolidated role normalization (CRO/BRO -> RO Maker, SRM/BRM -> RM Checker) and SRMGMT district isolation")
    void testRoleConsolidationAndSrmgmtDistrictScope() {
        assertEquals("RO", RoleHierarchyService.canonicalRole("CRO"));
        assertEquals("RO", RoleHierarchyService.canonicalRole("BRO"));
        assertEquals("RM", RoleHierarchyService.canonicalRole("SRM"));
        assertEquals("RM", RoleHierarchyService.canonicalRole("BRM"));

        assertTrue(roleHierarchyService.isNeverApprovesRole("CRO"));
        assertTrue(roleHierarchyService.isNeverApprovesRole("BRO"));
        assertTrue(roleHierarchyService.isNeverApprovesRole("RO"));
        assertTrue(roleHierarchyService.isAuthorizedToActOn("RM", "RM"));
        assertTrue(roleHierarchyService.isAuthorizedToActOn("SRM", "RM"));
        assertTrue(roleHierarchyService.isAuthorizedToActOn("BRM", "RM"));
        assertFalse(roleHierarchyService.isAuthorizedToActOn("CRO", "RM"));
        assertFalse(roleHierarchyService.isAuthorizedToActOn("SYSADMIN", "BRMGR"));

        DashboardService.ResolvedScope srmgmtScope = dashboardService.resolveUserScope(eastSrmgmt.getId(), null, null, null);
        assertEquals("DISTRICT", srmgmtScope.scopeLevel);
        assertTrue(srmgmtScope.lockedDistrict);
        assertEquals(eastDist.getName(), srmgmtScope.effectiveDistrict);
        assertThrows(IllegalArgumentException.class, () ->
                dashboardService.resolveUserScope(eastSrmgmt.getId(), null, westDist.getName(), null));
    }

    @Test
    @DisplayName("3. Default Normal Maker-Checker Approval (RO -> RM -> Approved) & Dual Control")
    void testDefaultNormalWorkflowRoToRm() {
        actAs(eastRoMaker);
        Collateral col = createDraftCollateral(boleBranch.getName(), eastDist.getName());
        WorkflowActionResultDto sub = workflowExecutionService.submitToWorkflow(
                "Collateral", col.getId(), "COLLATERAL_REGISTRATION", eastRoMaker.getUsername(), "Initial reg", null);
        assertEquals("Pending", sub.getWorkflowStatus());
        assertEquals("RM", sub.getCandidateRole());

        // Maker cannot self-approve
        assertThrows(IllegalStateException.class, () ->
                workflowExecutionService.approveWorkflowTask(sub.getWorkflowTaskId(), eastRoMaker.getUsername(), "RO", "Self"));

        // Different branch RM cannot approve
        assertThrows(IllegalStateException.class, () ->
                workflowExecutionService.approveWorkflowTask(sub.getWorkflowTaskId(), westRmChecker.getUsername(), "RM", "Cross-branch"));

        // Same branch RM approves -> immediately Approved
        actAs(eastRmChecker);
        WorkflowActionResultDto app = workflowExecutionService.approveWorkflowTask(
                sub.getWorkflowTaskId(), eastRmChecker.getUsername(), "RM", "Verified by RM");
        assertEquals("Approved", app.getWorkflowStatus());
        assertEquals("Active", collateralRepository.findById(col.getId()).orElseThrow().getStatus());
    }

    @Test
    @DisplayName("4. Dynamic N-stage workflow (RM -> BRMGR -> DISTDIR) with strict district routing & task persistence")
    void testConfigurableMultiStageAndDistrictIsolation() {
        actAs(sysadmin);
        ApprovalHierarchyConfig cfg = new ApprovalHierarchyConfig();
        cfg.setWorkflowName("Multi-Stage Corporate Registration");
        cfg.setWorkflowKind("NORMAL");
        cfg.setTransactionType("NORMAL_MAKER_CHECKER");
        cfg.setRequestTypeScope("ALL");
        cfg.setSegmentScope("ALL");
        cfg.setMakerRole("RO");
        cfg.setSlaHours(48);
        cfg.setActive(true);
        cfg.setStages(List.of(
                new ApprovalWorkflowStage(null, null, 1, "RM Review", "RM", "BRANCH", true),
                new ApprovalWorkflowStage(null, null, 2, "Branch Manager Sign-Off", "BRMGR", "BRANCH", true),
                new ApprovalWorkflowStage(null, null, 3, "District Director Final Approval", "DISTDIR", "DISTRICT", true)
        ));
        ApprovalHierarchyConfig savedCfg = adminConfigController.saveApprovalConfig(cfg, sysadmin.getId(), null).getBody();
        assertNotNull(savedCfg);
        assertEquals(3, savedCfg.getApprovalLevels());

        // Maker submits
        actAs(eastRoMaker);
        Collateral col = createDraftCollateral(boleBranch.getName(), eastDist.getName());
        WorkflowActionResultDto sub = workflowExecutionService.submitToWorkflow(
                "Collateral", col.getId(), "COLLATERAL_REGISTRATION", eastRoMaker.getUsername(), "3-stage test", null);
        assertEquals("RM", sub.getCandidateRole());
        assertEquals(3, sub.getTotalStages());

        // Stage 1: RM approves -> moves to Stage 2 BRMGR (NOT Approved yet!)
        actAs(eastRmChecker);
        WorkflowActionResultDto s1 = workflowExecutionService.approveWorkflowTask(
                sub.getWorkflowTaskId(), eastRmChecker.getUsername(), "RM", "RM ok");
        assertEquals("Pending", s1.getWorkflowStatus());
        assertEquals("BRMGR", s1.getCandidateRole());
        assertEquals(2, s1.getCurrentStageOrder());

        // Maker still sees task; RM (prior approver) still retains visibility in tasks
        actAs(eastRoMaker);
        assertTrue(workflowController.getTasks(null, "ALL", null).getBody().stream().anyMatch(t -> t.getId().equals(sub.getWorkflowTaskId())));
        actAs(eastRmChecker);
        assertTrue(workflowController.getTasks(null, "ALL", null).getBody().stream().anyMatch(t -> t.getId().equals(sub.getWorkflowTaskId())));

        // Stage 2: BRMGR approves -> moves to Stage 3 DISTDIR (East District)
        actAs(eastBrmgr);
        WorkflowActionResultDto s2 = workflowExecutionService.approveWorkflowTask(
                sub.getWorkflowTaskId(), eastBrmgr.getUsername(), "BRMGR", "BRMGR ok");
        assertEquals("Pending", s2.getWorkflowStatus());
        assertEquals("DISTDIR", s2.getCandidateRole());
        assertEquals(eastDistDir.getUsername(), s2.getCandidateUserId());

        // West District Director MUST NOT see or approve East District task
        actAs(westDistDir);
        assertFalse(workflowController.getTasks(null, "ALL", null).getBody().stream().anyMatch(t -> t.getId().equals(sub.getWorkflowTaskId())));
        assertThrows(IllegalStateException.class, () ->
                workflowExecutionService.approveWorkflowTask(sub.getWorkflowTaskId(), westDistDir.getUsername(), "DISTDIR", "Wrong district"));

        // East District Director approves Stage 3 -> Approved
        actAs(eastDistDir);
        WorkflowActionResultDto s3 = workflowExecutionService.approveWorkflowTask(
                sub.getWorkflowTaskId(), eastDistDir.getUsername(), "DISTDIR", "District approved");
        assertEquals("Approved", s3.getWorkflowStatus());
        assertEquals("Active", collateralRepository.findById(col.getId()).orElseThrow().getStatus());
    }

    @Test
    @DisplayName("5. Exception workflow (BRMGR -> RISK) resumes normal workflow cleanly without restarting at RO")
    void testExceptionWorkflowResumesNormalWithoutRestart() {
        actAs(eastRoMaker);
        Collateral col = createDraftCollateral(boleBranch.getName(), eastDist.getName());
        col.setStatus("Pending Exception Approval");
        collateralRepository.save(col);

        CimsException exc = new CimsException();
        exc.setId("exc-wf-test-1");
        exc.setExceptionType("Missing Mandatory Document");
        exc.setEntityType("Collateral");
        exc.setEntityId(col.getId());
        exc.setCollateralId(col.getId());
        exc.setCustomerId(eastCust.getId());
        exc.setBranch(boleBranch.getName());
        exc.setDistrict(eastDist.getName());
        exc.setBusinessSegment("Corporate Banking");
        exc.setDescription("Title deed pending municipality issuance");
        exc.setStatus("Pending Exception Approval");
        cimsExceptionRepository.save(exc);

        WorkflowActionResultDto excSub = workflowExecutionService.submitExceptionToWorkflow(
                exc, "Collateral", col.getId(), eastRoMaker.getUsername(), "Waiver requested", null, "APPROVE_EXCEPTION");
        assertEquals("BRMGR", excSub.getCandidateRole());
        assertEquals(2, excSub.getTotalStages());

        WorkflowTask excTask = workflowTaskRepository.findById(excSub.getWorkflowTaskId()).orElseThrow();
        assertNotNull(excTask.getParentTaskId());
        WorkflowTask parentTask = workflowTaskRepository.findById(excTask.getParentTaskId()).orElseThrow();
        assertEquals("Pending Exception", parentTask.getStatus());

        // Exception Stage 1: BRMGR approves -> moves to RISK
        actAs(eastBrmgr);
        WorkflowActionResultDto ex1 = workflowExecutionService.approveWorkflowTask(
                excTask.getId(), eastBrmgr.getUsername(), "BRMGR", "BRMGR exception ok");
        assertEquals("Pending", ex1.getWorkflowStatus());
        assertEquals("RISK", ex1.getCandidateRole());

        // Exception Stage 2: RISK approves -> Exception Resolved AND parent resumes at RM (NOT restarted from RO, single parent task!)
        actAs(riskOfficer);
        WorkflowActionResultDto ex2 = workflowExecutionService.approveWorkflowTask(
                excTask.getId(), riskOfficer.getUsername(), "RISK", "Risk approved waiver");
        assertEquals("Approved", ex2.getWorkflowStatus());

        WorkflowTask resumedParent = workflowTaskRepository.findById(parentTask.getId()).orElseThrow();
        assertEquals("Pending", resumedParent.getStatus());
        assertEquals("RM", resumedParent.getCandidateRole());
        assertEquals(1L, workflowTaskRepository.findByEntityId(col.getId()).stream()
                .filter(t -> "Collateral".equalsIgnoreCase(t.getEntityType())).count());

        // RM completes resumed normal workflow -> Collateral Active
        actAs(eastRmChecker);
        WorkflowActionResultDto finalNormal = workflowExecutionService.approveWorkflowTask(
                resumedParent.getId(), eastRmChecker.getUsername(), "RM", "Normal RM check done");
        assertEquals("Approved", finalNormal.getWorkflowStatus());
        assertEquals("Active", collateralRepository.findById(col.getId()).orElseThrow().getStatus());
    }

    @Test
    @DisplayName("6. Return and Resubmit preserves task ID & history; Missing district officer retains task with error")
    void testReturnResubmitAndMissingDistrictApproverRetention() {
        actAs(eastRoMaker);
        Collateral col = createDraftCollateral(boleBranch.getName(), eastDist.getName());
        WorkflowActionResultDto sub = workflowExecutionService.submitToWorkflow(
                "Collateral", col.getId(), "COLLATERAL_REGISTRATION", eastRoMaker.getUsername(), "Initial", null);

        actAs(eastRmChecker);
        WorkflowActionResultDto ret = workflowExecutionService.returnWorkflowTask(
                sub.getWorkflowTaskId(), eastRmChecker.getUsername(), "RM", "Please attach clearer valuation scan");
        assertEquals("Returned", ret.getWorkflowStatus());

        actAs(eastRoMaker);
        WorkflowActionResultDto resub = workflowExecutionService.resubmitTask(
                sub.getWorkflowTaskId(), eastRoMaker.getUsername(), "Updated scan attached");
        assertEquals(sub.getWorkflowTaskId(), resub.getWorkflowTaskId());
        assertEquals("Pending", resub.getWorkflowStatus());

        List<ApprovalHistory> history = approvalHistoryRepository.findByWorkflowTaskIdOrderByDecidedAtDesc(sub.getWorkflowTaskId());
        assertTrue(history.stream().anyMatch(h -> "Returned".equalsIgnoreCase(h.getDecision())));
        assertTrue(history.stream().anyMatch(h -> "Resubmitted".equalsIgnoreCase(h.getDecision())));

        // Configure 1-stage DISTDIR rule for Adama District (which has NO DISTDIR user) -> retains task + reports assignment error
        actAs(sysadmin);
        ApprovalHierarchyConfig adamaDistCfg = new ApprovalHierarchyConfig();
        adamaDistCfg.setWorkflowName("Adama District Check");
        adamaDistCfg.setWorkflowKind("NORMAL");
        adamaDistCfg.setTransactionType("ADAMA_DIST_TEST");
        adamaDistCfg.setRequestTypeScope("ADAMA_DIST_TEST");
        adamaDistCfg.setDistrictName(adamaDist.getName());
        adamaDistCfg.setMakerRole("RO");
        adamaDistCfg.setSlaHours(24);
        adamaDistCfg.setActive(true);
        adamaDistCfg.setStages(List.of(new ApprovalWorkflowStage(null, null, 1, "District Review", "DISTDIR", "DISTRICT", true)));
        adminConfigController.saveApprovalConfig(adamaDistCfg, sysadmin.getId(), null);

        actAs(eastRoMaker);
        Collateral adamaCol = createDraftCollateral(adamaBranch.getName(), adamaDist.getName());
        WorkflowActionResultDto adamaRes = workflowExecutionService.submitToWorkflow(
                "Collateral", adamaCol.getId(), "ADAMA_DIST_TEST", eastRoMaker.getUsername(), "Adama item", null);
        assertEquals("Pending", adamaRes.getWorkflowStatus());
        assertEquals("DISTDIR", adamaRes.getCandidateRole());
        assertNull(adamaRes.getCandidateUserId());
        assertNotNull(adamaRes.getAssignmentWarning());
        assertTrue(adamaRes.getAssignmentWarning().contains("Adama"));
    }

    @Autowired private RolePermissionRepository rolePermissionRepository;

    @Test
    @DisplayName("7. Dynamic Admin workflow stage updates & RISK authorization work even with legacy duplicate RolePermission rows")
    void testDynamicAdminReassignmentAndRiskAuthorization() {
        // Seed a legacy non-approving RISK Approvals permission BEFORE an active approving permission
        // (matching V13 perm-risk-6 + V69 perm-risk-approvals) to prove assertCanApprove merges active rows.
        RolePermission legacyRiskPerm = new RolePermission();
        legacyRiskPerm.setId("perm-risk-legacy-test");
        legacyRiskPerm.setRoleCode("RISK");
        legacyRiskPerm.setScreenName("Approvals");
        legacyRiskPerm.setCanView(true);
        legacyRiskPerm.setCanCreate(false);
        legacyRiskPerm.setCanEdit(false);
        legacyRiskPerm.setCanApprove(false);
        legacyRiskPerm.setCanDelete(false);
        legacyRiskPerm.setActive(true);
        rolePermissionRepository.save(legacyRiskPerm);

        boolean hadActiveRiskApprovePerm = rolePermissionRepository.findAll().stream()
                .anyMatch(p -> p.isActive()
                        && "RISK".equalsIgnoreCase(p.getRoleCode())
                        && "Approvals".equalsIgnoreCase(p.getScreenName())
                        && p.isCanApprove());
        if (!hadActiveRiskApprovePerm) {
            RolePermission approvingRiskPerm = new RolePermission();
            approvingRiskPerm.setId("perm-risk-approvals-test");
            approvingRiskPerm.setRoleCode("RISK");
            approvingRiskPerm.setScreenName("Approvals");
            approvingRiskPerm.setCanView(true);
            approvingRiskPerm.setCanCreate(false);
            approvingRiskPerm.setCanEdit(true);
            approvingRiskPerm.setCanApprove(true);
            approvingRiskPerm.setCanDelete(false);
            approvingRiskPerm.setActive(true);
            rolePermissionRepository.save(approvingRiskPerm);
        }

        // Submit an exception initially routed to Stage 1 = BRMGR -> Stage 2 = RISK
        actAs(eastRoMaker);
        Collateral col = createDraftCollateral(boleBranch.getName(), eastDist.getName());
        col.setStatus("Pending Exception Approval");
        collateralRepository.save(col);

        CimsException exc = new CimsException();
        exc.setId("exc-wf-dyn-" + UUID.randomUUID().toString().substring(0, 6));
        exc.setExceptionType("Missing Mandatory Document");
        exc.setEntityType("Collateral");
        exc.setEntityId(col.getId());
        exc.setCollateralId(col.getId());
        exc.setCustomerId(eastCust.getId());
        exc.setBranch(boleBranch.getName());
        exc.setDistrict(eastDist.getName());
        exc.setBusinessSegment("Corporate Banking");
        exc.setDescription("Dynamic reassignment test");
        exc.setStatus("Pending Exception Approval");
        cimsExceptionRepository.save(exc);

        WorkflowActionResultDto excSub = workflowExecutionService.submitExceptionToWorkflow(
                exc, "Collateral", col.getId(), eastRoMaker.getUsername(), "Initial exception", null, "APPROVE_EXCEPTION");
        String taskId = excSub.getWorkflowTaskId();
        assertEquals("BRMGR", excSub.getCandidateRole());

        // While Stage 1 is BRMGR, RISK cannot approve Stage 1
        actAs(riskOfficer);
        IllegalStateException blockedStage1 = assertThrows(IllegalStateException.class, () ->
                workflowExecutionService.approveWorkflowTask(taskId, riskOfficer.getUsername(), "RISK", "Premature"));
        assertTrue(blockedStage1.getMessage().contains("BRMGR"));

        // Admin dynamically updates (or configures) the Missing Mandatory Document workflow: Stage 1 = RISK, Stage 2 = EXEC
        actAs(sysadmin);
        ApprovalHierarchyConfig existingExcCfg = approvalHierarchyConfigRepository.findAll().stream()
                .filter(c -> c.isActive() && "Missing Mandatory Document".equalsIgnoreCase(c.getExceptionType()))
                .findFirst().orElse(null);
        ApprovalHierarchyConfig updatedExcCfg = new ApprovalHierarchyConfig();
        if (existingExcCfg != null) {
            updatedExcCfg.setId(existingExcCfg.getId());
            updatedExcCfg.setWorkflowName(existingExcCfg.getWorkflowName());
            updatedExcCfg.setTransactionType(existingExcCfg.getTransactionType());
            updatedExcCfg.setRequestTypeScope(existingExcCfg.getRequestTypeScope());
            updatedExcCfg.setSegmentScope(existingExcCfg.getSegmentScope());
        } else {
            updatedExcCfg.setWorkflowName("Exception Approval – Missing Mandatory Document");
            updatedExcCfg.setTransactionType("EXCEPTION_MISSING_MANDATORY_DOCUMENT");
            updatedExcCfg.setRequestTypeScope("Missing Mandatory Document");
            updatedExcCfg.setSegmentScope("ALL");
        }
        updatedExcCfg.setWorkflowKind("EXCEPTION");
        updatedExcCfg.setExceptionType("Missing Mandatory Document");
        updatedExcCfg.setMakerRole("RO");
        updatedExcCfg.setSlaHours(24);
        updatedExcCfg.setActive(true);
        updatedExcCfg.setStages(List.of(
                new ApprovalWorkflowStage(null, null, 1, "Risk Stage 1 Review", "RISK", "HEAD_OFFICE", true),
                new ApprovalWorkflowStage(null, null, 2, "Executive Stage 2 Review", "EXEC", "HEAD_OFFICE", true)
        ));
        ApprovalHierarchyConfig savedExcCfg = adminConfigController.saveApprovalConfig(updatedExcCfg, sysadmin.getId(), null).getBody();
        assertNotNull(savedExcCfg);

        // Immediately, the existing in-flight task reflects Stage 1 = RISK and RISK can approve Stage 1!
        WorkflowTask syncedAfterAdmin = workflowTaskRepository.findById(taskId).orElseThrow();
        assertEquals("RISK", syncedAfterAdmin.getCandidateRole());

        actAs(riskOfficer);
        WorkflowActionResultDto riskStage1 = workflowExecutionService.approveWorkflowTask(
                taskId, riskOfficer.getUsername(), "RISK", "Risk approved dynamically updated Stage 1");
        assertEquals("Pending", riskStage1.getWorkflowStatus());
        assertEquals("EXEC", riskStage1.getCandidateRole());

        // Admin dynamically changes Stage 2 from EXEC back to BRMGR before Stage 2 decision
        actAs(sysadmin);
        ApprovalHierarchyConfig stage2UpdatePayload = new ApprovalHierarchyConfig();
        stage2UpdatePayload.setId(savedExcCfg.getId());
        stage2UpdatePayload.setWorkflowName(savedExcCfg.getWorkflowName());
        stage2UpdatePayload.setWorkflowKind("EXCEPTION");
        stage2UpdatePayload.setTransactionType(savedExcCfg.getTransactionType());
        stage2UpdatePayload.setRequestTypeScope(savedExcCfg.getRequestTypeScope());
        stage2UpdatePayload.setSegmentScope(savedExcCfg.getSegmentScope());
        stage2UpdatePayload.setExceptionType("Missing Mandatory Document");
        stage2UpdatePayload.setMakerRole("RO");
        stage2UpdatePayload.setSlaHours(24);
        stage2UpdatePayload.setActive(true);
        stage2UpdatePayload.setStages(List.of(
                new ApprovalWorkflowStage(null, null, 1, "Risk Stage 1 Review", "RISK", "HEAD_OFFICE", true),
                new ApprovalWorkflowStage(null, null, 2, "Branch Manager Final Review", "BRMGR", "BRANCH", true)
        ));
        savedExcCfg = adminConfigController.saveApprovalConfig(stage2UpdatePayload, sysadmin.getId(), null).getBody();
        assertNotNull(savedExcCfg);

        WorkflowTask syncedStage2 = workflowTaskRepository.findById(taskId).orElseThrow();
        assertEquals("BRMGR", syncedStage2.getCandidateRole());

        actAs(eastBrmgr);
        WorkflowActionResultDto brmgrStage2 = workflowExecutionService.approveWorkflowTask(
                taskId, eastBrmgr.getUsername(), "BRMGR", "BRMGR approved dynamically updated Stage 2");
        assertEquals("Approved", brmgrStage2.getWorkflowStatus());

        // Restore original BRMGR -> RISK workflow config & remove temporary test permissions
        actAs(sysadmin);
        ApprovalHierarchyConfig restorePayload = new ApprovalHierarchyConfig();
        restorePayload.setId(savedExcCfg.getId());
        restorePayload.setWorkflowName(savedExcCfg.getWorkflowName());
        restorePayload.setWorkflowKind("EXCEPTION");
        restorePayload.setTransactionType(savedExcCfg.getTransactionType());
        restorePayload.setRequestTypeScope(savedExcCfg.getRequestTypeScope());
        restorePayload.setSegmentScope(savedExcCfg.getSegmentScope());
        restorePayload.setExceptionType("Missing Mandatory Document");
        restorePayload.setMakerRole("RO");
        restorePayload.setSlaHours(24);
        restorePayload.setActive(true);
        restorePayload.setStages(List.of(
                new ApprovalWorkflowStage(null, null, 1, "Branch Manager Exception Review", "BRMGR", "BRANCH", true),
                new ApprovalWorkflowStage(null, null, 2, "Risk Exception Approval", "RISK", "HEAD_OFFICE", true)
        ));
        adminConfigController.saveApprovalConfig(restorePayload, sysadmin.getId(), null);
        rolePermissionRepository.deleteById("perm-risk-legacy-test");
        if (!hadActiveRiskApprovePerm) {
            rolePermissionRepository.deleteById("perm-risk-approvals-test");
        }
    }
}
