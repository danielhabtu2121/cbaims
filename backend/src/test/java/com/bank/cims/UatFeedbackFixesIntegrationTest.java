package com.bank.cims;

import com.bank.cims.dto.*;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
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
public class UatFeedbackFixesIntegrationTest {

    @Autowired private ValidationService validationService;
    @Autowired private CimsService cimsService;
    @Autowired private CollateralFacilityRelationshipService relationshipService;
    @Autowired private EarlyCollateralReleaseService earlyCollateralReleaseService;
    @Autowired private WorkflowAuthorizationService workflowAuthorizationService;
    @Autowired private WorkflowExecutionService workflowExecutionService;
    @Autowired private RoleHierarchyService roleHierarchyService;
    @Autowired private ReportExecutionService reportExecutionService;
    @Autowired private SessionManagementService sessionManagementService;
    @Autowired private TokenService tokenService;

    @Autowired private CustomerRepository customerRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private LoanAccountRepository loanAccountRepository;
    @Autowired private LoanCollateralLinkRepository linkRepository;
    @Autowired private InsurancePolicyRepository policyRepository;
    @Autowired private OwnershipDocumentRepository documentRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private DelegationRepository delegationRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;
    @Autowired private ApprovalHierarchyConfigRepository approvalHierarchyConfigRepository;
    @Autowired private UserSessionRepository userSessionRepository;

    private User branch1Maker;
    private User branch1Rm;
    private User branch1Brmgr;
    private User branch2Maker;
    private Customer custBole;
    private LoanAccount loanBole;
    private Collateral activeColBole;
    private Collateral activeColKirkos;

    @BeforeEach
    void setupFixtures() {
        String tag = UUID.randomUUID().toString().substring(0, 6);

        branch1Maker = createUser("ro_bole_" + tag, "RO", "Bole Branch", "Addis Ababa East", "Corporate Banking");
        branch1Rm = createUser("rm_bole_" + tag, "RM", "Bole Branch", "Addis Ababa East", "Corporate Banking");
        branch1Brmgr = createUser("brmgr_bole_" + tag, "BRMGR", "Bole Branch", "Addis Ababa East", "Corporate Banking");
        branch2Maker = createUser("ro_kirkos_" + tag, "RO", "Kirkos Branch", "Addis Ababa West", "Corporate Banking");

        custBole = new Customer();
        custBole.setId("CUST-UAT-" + tag);
        custBole.setCif("CIF-UAT-" + tag);
        custBole.setName("Abyssinia Logistics PLC " + tag);
        custBole.setCustomerType("Corporate");
        custBole.setSegment("Corporate Banking");
        custBole.setBranch("Bole Branch");
        custBole.setRiskRating("Low");
        custBole.setTaxIdNo("TIN-" + tag);
        customerRepository.save(custBole);

        loanBole = new LoanAccount();
        loanBole.setId("LN-UAT-" + tag);
        loanBole.setLineCode("LINE-UAT-" + tag);
        loanBole.setLoanReference("REF-UAT-" + tag);
        loanBole.setCustomerId(custBole.getId());
        loanBole.setFacilityType("Term Loan");
        loanBole.setSegment("Corporate Banking");
        loanBole.setBranch("Bole Branch");
        loanBole.setApprovedLimit(5_000_000.0);
        loanBole.setOutstandingBalance(2_000_000.0);
        loanBole.setStatus("Active");
        loanBole.setLineExpiryDate(LocalDate.now().plusYears(2).toString());
        loanAccountRepository.save(loanBole);

        activeColBole = new Collateral();
        activeColBole.setId("COL-BOLE-" + tag);
        activeColBole.setCode("CIMS-BOLE-" + tag);
        activeColBole.setCustomerId(custBole.getId());
        activeColBole.setCategory("Immovable Properties");
        activeColBole.setType("Commercial Building");
        activeColBole.setOwningSegment("Corporate Banking");
        activeColBole.setBranch("Bole Branch");
        activeColBole.setStatus("Active");
        activeColBole.setAuthStat("A");
        activeColBole.setRecordStat("O");
        activeColBole.setValuationAmount(8_000_000.0);
        activeColBole.setLandValue(2_000_000.0);
        activeColBole.setInsurableValue(6_000_000.0);
        activeColBole.setHaircut(20.0);
        activeColBole.setNsv(6_400_000.0);
        activeColBole.setPropertyCertNumber("CERT-" + tag);
        activeColBole.setLhcNumber("LHC-" + tag);
        activeColBole.setEsgScreeningStatus("Completed");
        activeColBole.setEsgExclusionFlag(false);
        activeColBole.setEmcrStatus("Registered");
        activeColBole.setEmcrRegistrationNumber("EMCR-" + tag);
        collateralRepository.save(activeColBole);

        activeColKirkos = new Collateral();
        activeColKirkos.setId("COL-KIRK-" + tag);
        activeColKirkos.setCode("CIMS-KIRK-" + tag);
        activeColKirkos.setCustomerId(custBole.getId());
        activeColKirkos.setCategory("Movable Properties");
        activeColKirkos.setType("Vehicles / Fleet");
        activeColKirkos.setOwningSegment("Corporate Banking");
        activeColKirkos.setBranch("Kirkos Branch");
        activeColKirkos.setStatus("Active");
        activeColKirkos.setAuthStat("A");
        activeColKirkos.setRecordStat("O");
        activeColKirkos.setValuationAmount(2_500_000.0);
        activeColKirkos.setInsurableValue(2_500_000.0);
        activeColKirkos.setVehiclePlateNumber("AA-3-B9981");
        activeColKirkos.setVehicleChassisNumber("CHS-KIRK-" + tag);
        collateralRepository.save(activeColKirkos);

        SecurityContextHolder.clearContext();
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

    private void actAs(User u) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        u.getUsername(), null, List.of(new SimpleGrantedAuthority("ROLE_" + u.getRole()))));
    }

    @Test
    @DisplayName("#1: ESG and EMCR checks fail when missing on wizard collateral and facility link")
    void testEsgAndEmcrValidationOnCollateralAndLink() {
        actAs(branch1Maker);
        Collateral movable = new Collateral();
        movable.setId("COL-ESG-" + UUID.randomUUID().toString().substring(0, 6));
        movable.setCode("CIMS-ESG-01");
        movable.setCustomerId(custBole.getId());
        movable.setCategory("Movable Properties");
        movable.setType("Machinery & Equipment");
        movable.setOwningSegment("Corporate Banking");
        movable.setBranch("Bole Branch");
        movable.setIdentifierSource("CIMS_WIZARD");
        movable.setValuationAmount(1_000_000.0);
        movable.setEsgScreeningStatus("Pending");
        movable.setEmcrStatus("Pending");

        PolicyPreValidationResultDto pre = validationService.evaluateCollateralPreValidation(movable, List.of(), List.of(), List.of());
        assertFalse(pre.isValid(), "Missing ESG & EMCR should block pre-validation");
        assertTrue(pre.getChecks().stream().anyMatch(c -> !c.isPassed()
                && (c.getCode().contains("ESG") || c.getCode().contains("EMCR"))));

        // Facility linking validation also checks ESG & EMCR
        Collateral incompleteCol = new Collateral();
        incompleteCol.setId("COL-NOESG-" + UUID.randomUUID().toString().substring(0, 6));
        incompleteCol.setCode("CIMS-NOESG-01");
        incompleteCol.setCustomerId(custBole.getId());
        incompleteCol.setCategory("Movable Properties");
        incompleteCol.setType("Vehicles / Fleet");
        incompleteCol.setOwningSegment("Corporate Banking");
        incompleteCol.setBranch("Bole Branch");
        incompleteCol.setStatus("Active");
        incompleteCol.setAuthStat("A");
        incompleteCol.setValuationAmount(1_200_000.0);
        incompleteCol.setVehiclePlateNumber("AA-2-1122");
        incompleteCol.setVehicleChassisNumber("CHS-1122");
        incompleteCol.setEsgScreeningStatus("Pending");
        incompleteCol.setEmcrStatus("Pending");
        collateralRepository.save(incompleteCol);

        RelationshipRequestDto req = new RelationshipRequestDto();
        req.setCollateralId(incompleteCol.getId());
        req.setLoanAccountId(loanBole.getId());
        req.setAllocatedAmount(500_000.0);
        req.setCollateralRank("1st");
        req.setPledgeAgreementRef("DOC-PLEDGE-01");

        RelationshipValidationResultDto relVal = relationshipService.validateRelationship(req);
        assertFalse(relVal.isValid());
        assertTrue(relVal.getChecks().stream().anyMatch(c -> "VAL-REL-ESG-EMCR".equals(c.getCode()) && !c.isPassed()));
    }

    @Test
    @DisplayName("#2: Third-party collateral checklist includes Third-Party Consent & Pledge Agreement and enforces upload")
    void testThirdPartyMandatoryDocumentsChecklistAndValidation() {
        Collateral tpCol = new Collateral();
        tpCol.setId("COL-TP-" + UUID.randomUUID().toString().substring(0, 6));
        tpCol.setCode("CIMS-TP-01");
        tpCol.setCustomerId(custBole.getId());
        tpCol.setCategory("Immovable Properties");
        tpCol.setType("Commercial Building");
        tpCol.setOwnerType("Third-Party Owned");
        CollateralOwner tpOwner = new CollateralOwner();
        tpOwner.setName("Third Party Owner PLC");
        tpOwner.setIdNumber("ID-TP-01");
        tpOwner.setPercentage(100.0);
        tpCol.setOwners(List.of(tpOwner));
        tpCol.setPropertyCertNumber("CERT-TP-01");
        tpCol.setLhcNumber("LHC-TP-01");

        List<MandatoryDocumentRule> rules = validationService.resolveApplicableDocumentRules(tpCol, List.of());
        assertTrue(rules.stream().anyMatch(r -> r.getDocumentType() != null && r.getDocumentType().toLowerCase().contains("third-party consent")));

        // Fails without third-party consent & pledge agreement document
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                validationService.validateThirdPartyMandatoryDocuments(tpCol, List.of()));
        assertTrue(ex.getMessage().toLowerCase().contains("third-party"));
    }

    @Test
    @DisplayName("#3: Registering collateral without facility selection does not auto-link borrower's existing loan")
    void testNoAutomaticFacilityLinkingOnRegistration() {
        actAs(branch1Maker);
        Collateral col = new Collateral();
        col.setId("COL-NOLINK-" + UUID.randomUUID().toString().substring(0, 6));
        col.setCode("CIMS-NOLINK-" + UUID.randomUUID().toString().substring(0, 4));
        col.setCustomerId(custBole.getId());
        col.setCategory("Immovable Properties");
        col.setType("Residential Building");
        col.setOwningSegment("Corporate Banking");
        col.setBranch("Bole Branch");
        col.setOwnerType("Borrower-Owned");
        col.setValuationAmount(4_000_000.0);
        col.setLandValue(1_000_000.0);
        col.setInsurableValue(3_000_000.0);
        col.setHaircut(20.0);
        col.setLocationAddress("Bole Subcity, Woreda 03");
        col.setLocationCity("Addis Ababa");
        col.setLhcNumber("LHC-NL-01");
        col.setPropertyCertNumber("CERT-NL-01");
        col.setEsgScreeningStatus("Completed");
        col.setEsgExclusionFlag(false);

        OwnershipDocument titleDoc = new OwnershipDocument();
        titleDoc.setName("Title Deed");
        titleDoc.setType("Title Deed / Ownership Certificate");
        titleDoc.setStatus("Uploaded");
        col.setDocuments(List.of(titleDoc));

        Map<String, Object> result = cimsService.registerCollateralWithAllocations(col, List.of(), branch1Maker.getUsername());
        assertEquals(true, result.get("success"));
        assertTrue(linkRepository.findByCollateralId(col.getId()).isEmpty(),
                "Collateral registered without allocations must remain unlinked");
    }

    @Test
    @DisplayName("#4: Joint ownership requires borrower + 2nd legal owner and validates total share percentage")
    void testJointOwnershipValidation() {
        Collateral jointCol = new Collateral();
        jointCol.setId("COL-JOINT-" + UUID.randomUUID().toString().substring(0, 6));
        jointCol.setCustomerId(custBole.getId());
        jointCol.setOwnerType("Jointly-owned");

        CollateralOwner owner1 = new CollateralOwner();
        owner1.setName(custBole.getName());
        owner1.setIdNumber(custBole.getCif());
        owner1.setPercentage(60.0);

        CollateralOwner owner2 = new CollateralOwner();
        owner2.setName("Co-Owner Spouse");
        owner2.setIdNumber("ID-998877");
        owner2.setPercentage(40.0);

        jointCol.setOwners(List.of(owner1, owner2));
        assertDoesNotThrow(() -> validationService.validateOwnership(jointCol, List.of()));

        // Only 1 owner fails
        jointCol.setOwners(List.of(owner1));
        assertThrows(IllegalArgumentException.class, () -> validationService.validateOwnership(jointCol, List.of()));
    }

    @Test
    @DisplayName("#9: Mandatory LHC number is enforced on Immovable Property registration")
    void testLhcNumberMandatoryForImmovableCollateral() {
        Collateral col = new Collateral();
        col.setId("COL-LHC-" + UUID.randomUUID().toString().substring(0, 6));
        col.setCode("CIMS-LHC-01");
        col.setCustomerId(custBole.getId());
        col.setCategory("Immovable Properties");
        col.setType("Commercial Building");
        col.setIdentifierSource("CIMS_WIZARD");
        col.setPropertyCertNumber("CERT-ONLY-01");
        col.setLhcNumber(null);
        col.setEsgScreeningStatus("Completed");

        PolicyPreValidationResultDto pre = validationService.evaluateCollateralPreValidation(col, List.of(), List.of(), List.of());
        assertFalse(pre.isValid());
        assertTrue(pre.getChecks().stream().anyMatch(c -> !c.isPassed() && c.getCode().contains("LHC")));

        assertThrows(IllegalArgumentException.class, () ->
                validationService.validateCollateralRequiredInformation(col));
    }

    @Test
    @DisplayName("#10: RO branch-level visibility blocks cross-branch collateral access across repository & services")
    void testBranchLevelCollateralVisibilityRestriction() {
        actAs(branch1Maker); // Bole Branch RO
        Page<Collateral> visiblePage = collateralRepository.findPaged(
                "", "Corporate Banking", "", true, List.of("BOLE BRANCH"), false, true, PageRequest.of(0, 50));
        List<String> ids = visiblePage.getContent().stream().map(Collateral::getId).toList();
        assertTrue(ids.contains(activeColBole.getId()));
        assertFalse(ids.contains(activeColKirkos.getId()), "Bole RO must not see Kirkos collateral in paged list");

        assertThrows(IllegalStateException.class, () ->
                cimsService.assertCollateralAccess(activeColKirkos.getId()),
                "Bole RO must be denied direct access to Kirkos collateral");
    }

    @Test
    @DisplayName("#11 & #12: Collateral release requires explicit reason and passes Condition E automatically when loan is settled")
    void testCollateralReleaseReasonAndSettledConditionE() {
        actAs(branch1Maker);
        assertThrows(IllegalArgumentException.class, () ->
                cimsService.requestCollateralRelease(activeColBole.getId(), "   ", branch1Maker.getUsername()));

        // Settled loan attached to activeColBole
        loanBole.setOutstandingBalance(0.0);
        loanBole.setStatus("Settled");
        loanAccountRepository.save(loanBole);

        LoanCollateralLink link = new LoanCollateralLink();
        link.setId("LNK-SET-" + UUID.randomUUID().toString().substring(0, 6));
        link.setCollateralId(activeColBole.getId());
        link.setLoanAccountId(loanBole.getId());
        link.setAllocatedAmount(1_000_000.0);
        link.setLinkedAmount(1_000_000.0);
        link.setStatus("Active");
        link.setAuthStat("A");
        linkRepository.save(link);

        PreReleaseImpactAssessmentDto assessment = earlyCollateralReleaseService.performPreReleaseImpactAssessment(
                activeColBole.getId(), List.of(loanBole.getId()));
        assertTrue(assessment.isConditionEReleaseDocumentsFiled(),
                "Settled facility release must not be blocked by missing Release Authorization Document");
    }

    @Test
    @DisplayName("#7 & #26: Draft and Rejected collateral/policy deletion enforces ownership, protects Active records, and preserves AuditLog")
    void testDraftAndRejectedDeletionAndAuditPreservation() {
        actAs(branch1Maker);

        Collateral draftCol = new Collateral();
        draftCol.setId("COL-DRF-" + UUID.randomUUID().toString().substring(0, 6));
        draftCol.setCode("CIMS-DRF-01");
        draftCol.setCustomerId(custBole.getId());
        draftCol.setCategory("Movable Properties");
        draftCol.setType("Machinery");
        draftCol.setBranch("Bole Branch");
        draftCol.setStatus("Draft");
        draftCol.setAuthStat("U");
        draftCol.setMakerId(branch1Maker.getUsername());
        collateralRepository.save(draftCol);

        // Unauthorized user cannot delete another maker's draft
        actAs(branch2Maker);
        assertThrows(RuntimeException.class, () ->
                cimsService.deleteCollateralDraft(draftCol.getId(), branch2Maker.getUsername()));

        // Owner deletes draft cleanly
        actAs(branch1Maker);
        Map<String, Object> delDraftRes = cimsService.deleteCollateralDraft(draftCol.getId(), branch1Maker.getUsername());
        assertEquals(true, delDraftRes.get("success"));
        assertTrue(collateralRepository.findById(draftCol.getId()).isEmpty());

        // Active collateral cannot be deleted as Rejected or Draft
        assertThrows(RuntimeException.class, () ->
                cimsService.deleteRejectedCollateral(activeColBole.getId(), branch1Maker.getUsername()));

        // Rejected policy deletion preserves audit trail
        InsurancePolicy rejPol = new InsurancePolicy();
        rejPol.setId("POL-REJ-" + UUID.randomUUID().toString().substring(0, 6));
        rejPol.setPolicyNumber("POL-NUM-REJ-" + UUID.randomUUID().toString().substring(0, 4));
        rejPol.setCollateralId(activeColBole.getId());
        rejPol.setCustomerId(custBole.getId());
        rejPol.setInsurerName("Awash Insurance Company");
        rejPol.setCoverageType("Fire & Allied Perils");
        rejPol.setInsuredAmount(6_000_000.0);
        rejPol.setStatus("Rejected");
        rejPol.setAuthStat("R");
        rejPol.setMakerId(branch1Maker.getUsername());
        policyRepository.save(rejPol);

        Map<String, Object> delPolRes = cimsService.deleteRejectedPolicy(rejPol.getId(), branch1Maker.getUsername());
        assertEquals(true, delPolRes.get("success"));
        assertTrue(policyRepository.findById(rejPol.getId()).isEmpty());
        assertTrue(auditLogRepository.findAll().stream()
                .anyMatch(a -> "DELETE_REJECTED_POLICY".equals(a.getActionType()) && rejPol.getId().equals(a.getEntityId())));
    }

    @Test
    @DisplayName("#19: Multi-role approval stage allows any assigned role to authorize stage sequentially without duplicate actor")
    void testMultiRoleApprovalStageAuthorization() {
        assertTrue(roleHierarchyService.isAuthorizedToActOn("RM", "RM,BRMGR"));
        assertTrue(roleHierarchyService.isAuthorizedToActOn("BRMGR", "RM,BRMGR"));
        assertFalse(roleHierarchyService.isAuthorizedToActOn("RO", "RM,BRMGR"));
        assertFalse(roleHierarchyService.isAuthorizedToActOn("RISK", "RM,BRMGR"));

        ApprovalHierarchyConfig multiCfg = new ApprovalHierarchyConfig();
        multiCfg.setId("ah-multi-" + UUID.randomUUID().toString().substring(0, 6));
        multiCfg.setWorkflowName("Bole Multi-Role Collateral Review");
        multiCfg.setWorkflowKind("NORMAL");
        multiCfg.setTransactionType("COLLATERAL_REG_MULTI_" + UUID.randomUUID().toString().substring(0, 4));
        multiCfg.setRequestTypeScope("COLLATERAL_REGISTRATION");
        multiCfg.setSegmentScope("Corporate Banking");
        multiCfg.setBranchCode("Bole Branch");
        multiCfg.setMakerRole("RO");
        multiCfg.setApprovalLevels(2);
        multiCfg.setLevel1Role("RM,BRMGR");
        multiCfg.setLevel2Role("EXEC");
        multiCfg.setSlaHours(24);
        multiCfg.setActive(true);
        multiCfg.setStages(new ArrayList<>(List.of(
                new ApprovalWorkflowStage("st-m1-" + UUID.randomUUID().toString().substring(0, 4), multiCfg.getId(), 1, "Branch Checker Review", "RM,BRMGR", "BRANCH", true),
                new ApprovalWorkflowStage("st-m2-" + UUID.randomUUID().toString().substring(0, 4), multiCfg.getId(), 2, "Executive Review", "EXEC", "HEAD_OFFICE", true)
        )));
        approvalHierarchyConfigRepository.saveAndFlush(multiCfg);

        WorkflowTask task = new WorkflowTask();
        task.setId("TSK-MULTI-" + UUID.randomUUID().toString().substring(0, 6));
        task.setEntityType("Collateral");
        task.setEntityId(activeColBole.getId());
        task.setActionType("COLLATERAL_REGISTRATION");
        task.setWorkflowConfigId(multiCfg.getId());
        task.setWorkflowKind("NORMAL");
        task.setMakerId(branch1Maker.getUsername());
        task.setStatus("Pending");
        task.setCurrentStageOrder(1);
        task.setTotalStages(2);
        task.setCandidateRole("RM,BRMGR");
        task.setOriginBranch("Bole Branch");
        task.setOriginSegment("Corporate Banking");
        workflowTaskRepository.saveAndFlush(task);

        // Either RM or BRMGR in Bole Branch is authorized to approve Stage 1
        assertDoesNotThrow(() -> workflowAuthorizationService.assertCanApprove(branch1Rm.getUsername(), task.getId()));
        assertDoesNotThrow(() -> workflowAuthorizationService.assertCanApprove(branch1Brmgr.getUsername(), task.getId()));
        // Maker cannot self-approve
        assertThrows(IllegalStateException.class, () ->
                workflowAuthorizationService.assertCanApprove(branch1Maker.getUsername(), task.getId()));
    }

    @Test
    @DisplayName("#20: Active date-bounded delegation authorizes delegate on delegator's stage task")
    void testDelegationAuthorizationAndDateEnforcement() {
        User branch1OtherRm = createUser("rm2_bole_" + UUID.randomUUID().toString().substring(0, 4),
                "RM", "Bole Branch", "Addis Ababa East", "Corporate Banking");

        Delegation activeDel = new Delegation();
        activeDel.setId("DEL-ACT-" + UUID.randomUUID().toString().substring(0, 6));
        activeDel.setDelegatorId(branch1Brmgr.getUsername());
        activeDel.setDelegateId(branch1OtherRm.getUsername());
        activeDel.setStartDate(LocalDate.now().minusDays(1).toString());
        activeDel.setEndDate(LocalDate.now().plusDays(5).toString());
        activeDel.setReason("Leave cover");
        activeDel.setStatus("Active");
        delegationRepository.save(activeDel);

        ApprovalHierarchyConfig brmgrCfg = new ApprovalHierarchyConfig();
        brmgrCfg.setId("ah-brmgr-" + UUID.randomUUID().toString().substring(0, 6));
        brmgrCfg.setWorkflowName("Bole Branch Manager Single Stage");
        brmgrCfg.setWorkflowKind("NORMAL");
        brmgrCfg.setTransactionType("COLLATERAL_REG_BRMGR_" + UUID.randomUUID().toString().substring(0, 4));
        brmgrCfg.setRequestTypeScope("COLLATERAL_REGISTRATION");
        brmgrCfg.setSegmentScope("Corporate Banking");
        brmgrCfg.setBranchCode("Bole Branch");
        brmgrCfg.setMakerRole("RO");
        brmgrCfg.setApprovalLevels(1);
        brmgrCfg.setLevel1Role("BRMGR");
        brmgrCfg.setSlaHours(24);
        brmgrCfg.setActive(true);
        brmgrCfg.setStages(new ArrayList<>(List.of(
                new ApprovalWorkflowStage("st-bm-" + UUID.randomUUID().toString().substring(0, 4), brmgrCfg.getId(), 1, "Branch Manager Review", "BRMGR", "BRANCH", true)
        )));
        approvalHierarchyConfigRepository.saveAndFlush(brmgrCfg);

        WorkflowTask brmgrTask = new WorkflowTask();
        brmgrTask.setId("TSK-DEL-" + UUID.randomUUID().toString().substring(0, 6));
        brmgrTask.setEntityType("Collateral");
        brmgrTask.setEntityId(activeColBole.getId());
        brmgrTask.setActionType("COLLATERAL_REGISTRATION");
        brmgrTask.setWorkflowConfigId(brmgrCfg.getId());
        brmgrTask.setWorkflowKind("NORMAL");
        brmgrTask.setMakerId(branch1Maker.getUsername());
        brmgrTask.setStatus("Pending");
        brmgrTask.setCurrentStageOrder(1);
        brmgrTask.setTotalStages(1);
        brmgrTask.setCandidateRole("BRMGR");
        brmgrTask.setOriginBranch("Bole Branch");
        brmgrTask.setOriginSegment("Corporate Banking");
        workflowTaskRepository.saveAndFlush(brmgrTask);

        // RM directly cannot approve BRMGR stage, EXCEPT with active delegation from BRMGR!
        assertDoesNotThrow(() -> workflowAuthorizationService.assertCanApprove(branch1OtherRm.getUsername(), brmgrTask.getId()));

        // Expired delegation rejects RM acting on BRMGR stage
        activeDel.setEndDate(LocalDate.now().minusDays(1).toString());
        delegationRepository.save(activeDel);
        assertThrows(IllegalStateException.class, () ->
                workflowAuthorizationService.assertCanApprove(branch1OtherRm.getUsername(), brmgrTask.getId()));
    }

    @Test
    @DisplayName("#22: Facility search matches Customer Name in paged backend query")
    void testFacilitySearchByCustomerName() {
        Page<LoanAccount> res = loanAccountRepository.findPaged(
                "Abyssinia Logistics", "", true, List.of("BOLE BRANCH"), PageRequest.of(0, 20));
        assertTrue(res.getContent().stream().anyMatch(f -> loanBole.getId().equals(f.getId())),
                "Facility paged query must find loans by linked customer name");
    }

    @Test
    @DisplayName("#18: 100%-insured collateral is never classified as Underinsured in RPT-03 report")
    void testRpt03UnderinsuredReportDoesNotFlagFullyInsuredCollateral() {
        InsurancePolicy fullPolicy = new InsurancePolicy();
        fullPolicy.setId("POL-FULL-" + UUID.randomUUID().toString().substring(0, 6));
        fullPolicy.setPolicyNumber("POL-FULL-NUM-" + UUID.randomUUID().toString().substring(0, 4));
        fullPolicy.setCollateralId(activeColBole.getId());
        fullPolicy.setCustomerId(custBole.getId());
        fullPolicy.setInsurerName("Ethiopian Insurance Corporation");
        fullPolicy.setCoverageType("Fire & Allied Perils");
        fullPolicy.setInsuredAmount(6_000_000.0); // 100% of 6,000,000 insurable value
        fullPolicy.setEffectiveDate(LocalDate.now().minusDays(10).toString());
        fullPolicy.setExpiryDate(LocalDate.now().plusYears(1).toString());
        fullPolicy.setStatus("Active");
        fullPolicy.setAuthStat("A");
        fullPolicy.setRecordStat("O");
        policyRepository.save(fullPolicy);

        List<Map<String, Object>> rptRows = reportExecutionService.generateReportData("RPT-03", null, null);
        boolean flagged = rptRows.stream().anyMatch(row ->
                activeColBole.getId().equals(row.get("collateralId")) || activeColBole.getCode().equals(row.get("collateralCode")));
        assertFalse(flagged, "100%-insured collateral must not appear on Underinsured & Uninsured RPT-03 report");
    }

    @Test
    @DisplayName("#25: Server session idle timeout after 60 seconds rejects expired token cleanly")
    void testSixtySecondInactivitySessionExpiry() {
        UserSession session = sessionManagementService.createSession(
                branch1Maker, "127.0.0.1", "JUnit", 1, 60);
        assertEquals(60, session.getIdleTimeoutSeconds());
        String token = tokenService.generateToken(
                branch1Maker.getId(), branch1Maker.getUsername(), branch1Maker.getRole(), session.getId());

        // Valid before 60s expiry (without touching)
        assertNotNull(tokenService.validateAndExtract(token, false));

        // Simulate 61s of inactivity
        session.setExpiresAt(LocalDateTime.now().minusSeconds(2));
        userSessionRepository.saveAndFlush(session);
        assertNull(tokenService.validateAndExtract(token, false),
                "Expired 60-second inactivity session token must be rejected");
    }
}
