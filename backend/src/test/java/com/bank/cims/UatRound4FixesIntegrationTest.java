package com.bank.cims;

import com.bank.cims.controller.CbsEnrichmentController;
import com.bank.cims.controller.CimsController;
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
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
public class UatRound4FixesIntegrationTest {

    @Autowired private AuthorizationScopeService authorizationScopeService;
    @Autowired private InsuranceCoverageRuleService insuranceCoverageRuleService;
    @Autowired private ValidationService validationService;
    @Autowired private CimsService cimsService;
    @Autowired private WorkflowExecutionService workflowExecutionService;
    @Autowired private CimsController cimsController;
    @Autowired private CbsEnrichmentController cbsEnrichmentController;

    @Autowired private UserRepository userRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private OrganizationalUnitRepository organizationalUnitRepository;
    @Autowired private BusinessSegmentRepository businessSegmentRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private ApprovedInsurerRepository approvedInsurerRepository;
    @Autowired private MandatoryDocumentRuleRepository mandatoryDocumentRuleRepository;
    @Autowired private InsurancePolicyRepository insurancePolicyRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;
    @Autowired private ApprovalHierarchyConfigRepository approvalHierarchyConfigRepository;
    @Autowired private ApprovalWorkflowStageRepository approvalWorkflowStageRepository;

    private String tag;
    private User sysAdmin;

    @BeforeEach
    void setup() {
        tag = UUID.randomUUID().toString().substring(0, 6);

        sysAdmin = saveUser("sysadmin_" + tag, "SYSADMIN", "Head Office", "", "All", "ALL");

        saveSegmentIfMissing("SEG-CORP-" + tag, "Corporate Banking");
        saveSegmentIfMissing("SEG-MSME-" + tag, "MSME Banking");

        if (approvedInsurerRepository.findByNameIgnoreCase("Ethiopian Insurance Corporation").isEmpty()) {
            approvedInsurerRepository.save(new ApprovedInsurer("INS-" + tag, "Ethiopian Insurance Corporation", true));
        }
        boolean hasScheduleRule = mandatoryDocumentRuleRepository.findAll().stream()
                .anyMatch(r -> r.getDocumentType() != null && r.getDocumentType().toLowerCase().contains("policy schedule"));
        if (!hasScheduleRule) {
            MandatoryDocumentRule scheduleRule = new MandatoryDocumentRule();
            scheduleRule.setId("MDR-POL-" + tag);
            scheduleRule.setCollateralCategory("Insurance Policy");
            scheduleRule.setCollateralType("All");
            scheduleRule.setDocumentType("Insurance Policy Schedule");
            scheduleRule.setMandatory(true);
            scheduleRule.setActive(true);
            mandatoryDocumentRuleRepository.save(scheduleRule);
        }

        boolean hasNormalCfg = approvalHierarchyConfigRepository.findAll().stream()
                .anyMatch(c -> c.isActive() && ("NORMAL".equalsIgnoreCase(c.getWorkflowKind()) || c.getWorkflowKind() == null));
        if (!hasNormalCfg) {
            ApprovalHierarchyConfig normalCfg = new ApprovalHierarchyConfig();
            normalCfg.setId("ah-normal-default-" + tag);
            normalCfg.setWorkflowKind("NORMAL");
            normalCfg.setTransactionType("ALL");
            normalCfg.setWorkflowName("Default Maker-Checker Authorization");
            normalCfg.setMakerRole("RO");
            normalCfg.setLevel1Role("RM");
            normalCfg.setApprovalLevels(1);
            normalCfg.setActive(true);
            approvalHierarchyConfigRepository.save(normalCfg);

            ApprovalWorkflowStage normalStage1 = new ApprovalWorkflowStage();
            normalStage1.setId("st-normal-1-" + tag);
            normalStage1.setWorkflowConfigId(normalCfg.getId());
            normalStage1.setStageOrder(1);
            normalStage1.setStageName("Relationship Manager Checker Review");
            normalStage1.setApproverRole("RM");
            normalStage1.setOrgLevel("BRANCH");
            normalStage1.setActive(true);
            approvalWorkflowStageRepository.save(normalStage1);
        }
    }

    private void saveSegmentIfMissing(String id, String name) {
        if (businessSegmentRepository.findAll().stream().noneMatch(s -> name.equalsIgnoreCase(s.getName()))) {
            BusinessSegment seg = new BusinessSegment();
            seg.setId(id);
            seg.setName(name);
            seg.setActive(true);
            businessSegmentRepository.save(seg);
        }
    }

    private User saveUser(String username, String role, String branch, String district, String segment, String bankingType) {
        User u = new User();
        u.setId("usr-" + UUID.randomUUID().toString().substring(0, 8));
        u.setUsername(username);
        u.setPassword("password123");
        u.setFullName(username.toUpperCase(Locale.ROOT));
        u.setRole(role);
        u.setBranch(branch);
        u.setDistrict(district);
        u.setSegment(segment);
        u.setSegmentIds("Corporate Banking,MSME Banking,Retail Banking");
        u.setBankingType(bankingType);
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

    private Branch saveBranch(String id, String code, String name, String type, String canonDist, String parentDist, boolean active) {
        Branch b = new Branch();
        b.setId(id);
        b.setCode(code);
        b.setCbsBranchCode(code);
        b.setName(name);
        b.setType(type);
        b.setCanonicalDistrictId(canonDist);
        b.setParentDistrictId(parentDist);
        b.setActive(active);
        return branchRepository.save(b);
    }

    private OrganizationalUnit saveOrgUnit(String id, String code, String name, String type, String parentId) {
        OrganizationalUnit ou = new OrganizationalUnit();
        ou.setId(id);
        ou.setCode(code);
        ou.setName(name);
        ou.setUnitType(type);
        ou.setParentId(parentId);
        ou.setActive(true);
        return organizationalUnitRepository.save(ou);
    }

    private Customer saveCustomer(String id, String name, String cif, String segment, String branch) {
        Customer c = new Customer();
        c.setId(id);
        c.setCif(cif);
        c.setName(name);
        c.setCustomerType("Corporate");
        c.setSegment(segment);
        c.setBranch(branch);
        c.setBankingType("CONVENTIONAL");
        c.setStatus("Active");
        c.setAuthStat("A");
        c.setRecordStat("O");
        return customerRepository.save(c);
    }

    @Test
    @DisplayName("UAT4 #1: District Director remains strictly isolated even with deactivated DistrictOffice parent_district_id='org-ho' and stale collateral districts")
    void testDistrictDirectorIsolationWithSeededDistrictOfficesAndOrgHo() {
        saveOrgUnit("org-ho-" + tag, "HO-" + tag, "Head Office", "HEAD_OFFICE", null);
        saveOrgUnit("org-dist-east-" + tag, "DIST-E-" + tag, "District East " + tag, "DISTRICT", "org-ho-" + tag);
        saveOrgUnit("org-dist-west-" + tag, "DIST-W-" + tag, "District West " + tag, "DISTRICT", "org-ho-" + tag);
        saveOrgUnit("org-dist-south-" + tag, "DIST-S-" + tag, "District South " + tag, "DISTRICT", "org-ho-" + tag);
        saveOrgUnit("org-dist-sw-" + tag, "DIST-SW-" + tag, "District South West " + tag, "DISTRICT", "org-ho-" + tag);

        // Mirror V73: deactivated DistrictOffice branches whose parent_district_id = org-ho
        saveBranch("brn-do-e-" + tag, "DIST-DO-E-" + tag, "East District Office " + tag,
                "DistrictOffice", "org-dist-east-" + tag, "org-ho", false);
        saveBranch("brn-do-w-" + tag, "DIST-DO-W-" + tag, "West District Office " + tag,
                "DistrictOffice", "org-dist-west-" + tag, "org-ho", false);

        Branch brEast = saveBranch("brn-e-" + tag, "BRE-" + tag, "Bole East Branch " + tag,
                "Branch", "org-dist-east-" + tag, "org-dist-east-" + tag, true);
        Branch brWest = saveBranch("brn-w-" + tag, "BRW-" + tag, "Mercato West Branch " + tag,
                "Branch", "org-dist-west-" + tag, "org-dist-west-" + tag, true);

        User distDirEast = saveUser("distdir_e_" + tag, "DISTDIR", "Head Office", "District East " + tag, "All", "ALL");
        User distDirSouth = saveUser("distdir_s_" + tag, "DISTDIR", "Head Office", "District South " + tag, "All", "ALL");

        Customer custEast = saveCustomer("CUST-E-" + tag, "East Borrower " + tag, "CIF-E-" + tag, "Corporate Banking", brEast.getName());
        Customer custWest = saveCustomer("CUST-W-" + tag, "West Borrower " + tag, "CIF-W-" + tag, "Corporate Banking", brWest.getName());

        Collateral colEast = new Collateral();
        colEast.setId("COL-E-" + tag);
        colEast.setCode("COL-E-" + tag);
        colEast.setCustomerId(custEast.getId());
        colEast.setCategory("Immovable Properties");
        colEast.setType("Commercial Building");
        colEast.setOwningSegment("Corporate Banking");
        colEast.setBankingType("CONVENTIONAL");
        colEast.setBranch(brEast.getName());
        colEast.setDistrict("District East " + tag);
        colEast.setValuationAmount(5_000_000.0);
        colEast.setStatus("Active");
        colEast.setAuthStat("A");
        colEast.setRecordStat("O");
        collateralRepository.save(colEast);

        // West collateral — even if it has a stale/mismatched district matching East, its real branch is brWest!
        Collateral colWestStaleDistrict = new Collateral();
        colWestStaleDistrict.setId("COL-W-" + tag);
        colWestStaleDistrict.setCode("COL-W-" + tag);
        colWestStaleDistrict.setCustomerId(custWest.getId());
        colWestStaleDistrict.setCategory("Immovable Properties");
        colWestStaleDistrict.setType("Commercial Building");
        colWestStaleDistrict.setOwningSegment("Corporate Banking");
        colWestStaleDistrict.setBankingType("CONVENTIONAL");
        colWestStaleDistrict.setBranch(brWest.getName());
        colWestStaleDistrict.setDistrict("District East " + tag);
        colWestStaleDistrict.setValuationAmount(7_000_000.0);
        colWestStaleDistrict.setStatus("Active");
        colWestStaleDistrict.setAuthStat("A");
        colWestStaleDistrict.setRecordStat("O");
        collateralRepository.save(colWestStaleDistrict);

        AuthorizationScopeService.Scope eastScope = authorizationScopeService.resolve(distDirEast);
        assertFalse(eastScope.getAllowedDistricts().contains("org-ho"), "DISTDIR must never include org-ho");
        assertTrue(eastScope.branchAllowed(brEast.getName()));
        assertFalse(eastScope.branchAllowed(brWest.getName()), "East DISTDIR must never include West branch");

        AuthorizationScopeService.Scope southScope = authorizationScopeService.resolve(distDirSouth);
        assertFalse(southScope.getAllowedDistricts().contains("org-dist-sw-" + tag),
                "District South must not substring-match District South West");

        actAs(distDirEast);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute("authenticatedUser", distDirEast);
        ResponseEntity<Page<Collateral>> paged = cimsController.getPagedCollaterals(0, 50, tag, null, null, false, req);
        assertTrue(paged.getBody().getContent().stream().anyMatch(c -> colEast.getId().equals(c.getId())));
        assertFalse(paged.getBody().getContent().stream().anyMatch(c -> colWestStaleDistrict.getId().equals(c.getId())),
                "East DISTDIR must never see West branch collateral in /collaterals/paged");

        ResponseEntity<List<Collateral>> allCols = cimsController.getAllCollateral(null, false, req);
        assertFalse(allCols.getBody().stream().anyMatch(c -> colWestStaleDistrict.getId().equals(c.getId())),
                "East DISTDIR must never see West branch collateral in /collaterals");

        Map<String, Object> state = cimsService.getAuthorizedState();
        @SuppressWarnings("unchecked")
        List<Collateral> stateCols = (List<Collateral>) state.get("collaterals");
        assertFalse(stateCols.stream().anyMatch(c -> colWestStaleDistrict.getId().equals(c.getId())),
                "East DISTDIR must never see West branch collateral in /state");

        ResponseEntity<Map<String, Object>> cbsOverview = cbsEnrichmentController.getCollateralOverview(0, 50, tag, null, null, null, null);
        @SuppressWarnings("unchecked")
        List<Collateral> overviewCols = (List<Collateral>) cbsOverview.getBody().get("content");
        assertFalse(overviewCols.stream().anyMatch(c -> colWestStaleDistrict.getId().equals(c.getId())),
                "East DISTDIR must never see West branch collateral in CBS overview");
    }

    @Test
    @DisplayName("UAT4 #2: SysAdmin coverage rule updates stay Active & Approved and enforce over-insurance tolerance across single, cumulative, and multi-collateral allocations")
    void testSysAdminCoverageRuleSaveAndBlockingToleranceEnforcement() {
        actAs(sysAdmin);

        // Create brand new rule with caller-generated slug ID (exact AdminPortal flow)
        InsuranceCoverageRule newRule = new InsuranceCoverageRule();
        newRule.setId("cov-rule-wh-" + tag);
        newRule.setCollateralType("Warehouse");
        newRule.setBusinessSegment("MSME Banking");
        newRule.setRequiredCoveragePercentage(100.0);
        newRule.setOverInsuranceTolerancePct(5.0);
        newRule.setStatus("Active");
        newRule.setCreditPolicyApproved(true);

        InsuranceCoverageRule savedRule = insuranceCoverageRuleService.saveRule(newRule, sysAdmin.getUsername(), sysAdmin.getRole());
        assertEquals("Active", savedRule.getStatus());
        assertTrue(savedRule.isCreditPolicyApproved());
        assertEquals(5.0, savedRule.getOverInsuranceTolerancePct());

        // MSME Banking Warehouse collateral resolves the newly saved 5% tolerance rule
        Optional<InsuranceCoverageRule> resolved = insuranceCoverageRuleService.resolveApplicableRule(
                "Warehouse", "Immovable Properties", "MSME Banking");
        assertTrue(resolved.isPresent());
        assertEquals(5.0, resolved.get().getOverInsuranceTolerancePct());

        Branch br = saveBranch("brn-tol-" + tag, "BRT-" + tag, "Tol Branch " + tag,
                "Branch", "District East " + tag, "District East " + tag, true);
        User maker = saveUser("ro_tol_" + tag, "RO", br.getName(), "District East " + tag, "MSME Banking", "CONVENTIONAL");
        Customer cust = saveCustomer("CUST-TOL-" + tag, "Tol Borrower " + tag, "CIF-TOL-" + tag, "MSME Banking", br.getName());

        Collateral col1 = new Collateral();
        col1.setId("COL-T1-" + tag);
        col1.setCode("COL-T1-" + tag);
        col1.setCustomerId(cust.getId());
        col1.setCategory("Immovable Properties");
        col1.setType("Warehouse");
        col1.setOwningSegment("MSME Banking");
        col1.setBankingType("CONVENTIONAL");
        col1.setBranch(br.getName());
        col1.setValuationAmount(1_000_000.0);
        col1.setInsurableValue(1_000_000.0);
        col1.setStatus("Active");
        col1.setAuthStat("A");
        col1.setRecordStat("O");
        collateralRepository.save(col1);

        Collateral col2 = new Collateral();
        col2.setId("COL-T2-" + tag);
        col2.setCode("COL-T2-" + tag);
        col2.setCustomerId(cust.getId());
        col2.setCategory("Immovable Properties");
        col2.setType("Warehouse");
        col2.setOwningSegment("MSME Banking");
        col2.setBankingType("CONVENTIONAL");
        col2.setBranch(br.getName());
        col2.setValuationAmount(1_000_000.0);
        col2.setInsurableValue(1_000_000.0);
        col2.setStatus("Active");
        col2.setAuthStat("A");
        col2.setRecordStat("O");
        collateralRepository.save(col2);

        actAs(maker);
        // Max allowed for col1 = 1,000,000 * 1.05 = 1,050,000
        InsurancePolicy excessSingle = new InsurancePolicy();
        excessSingle.setPolicyNumber("POL-TOL-EX-" + tag);
        excessSingle.setCollateralId(col1.getId());
        excessSingle.setCustomerId(cust.getId());
        excessSingle.setInsurerName("Ethiopian Insurance Corporation");
        excessSingle.setCoverageType("Fire & Allied Perils");
        excessSingle.setInsuredAmount(1_100_000.0);
        excessSingle.setPremium(15_000.0);
        excessSingle.setEffectiveDate(LocalDate.now().toString());
        excessSingle.setExpiryDate(LocalDate.now().plusYears(1).toString());

        IllegalArgumentException singleEx = assertThrows(IllegalArgumentException.class,
                () -> validationService.validatePolicy(excessSingle));
        assertTrue(singleEx.getMessage().toLowerCase().contains("tolerance"));
        PolicyPreValidationResultDto preExcess = validationService.evaluatePolicyPreValidation(excessSingle, List.of());
        assertTrue(preExcess.getChecks().stream().anyMatch(c -> "OVER_INSURANCE_TOLERANCE_EXCEEDED".equals(c.getCode()) && !c.isPassed()));

        // Pending Approval policy of 600k + second policy of 500k = 1.1M (> 1.05M) must also be blocked!
        InsurancePolicy pendingFirst = new InsurancePolicy();
        pendingFirst.setId("POL-T1-" + tag);
        pendingFirst.setPolicyNumber("POL-T1-" + tag);
        pendingFirst.setCollateralId(col1.getId());
        pendingFirst.setCustomerId(cust.getId());
        pendingFirst.setInsurerName("Ethiopian Insurance Corporation");
        pendingFirst.setCoverageType("Fire & Allied Perils");
        pendingFirst.setInsuredAmount(600_000.0);
        pendingFirst.setPremium(8_000.0);
        pendingFirst.setEffectiveDate(LocalDate.now().toString());
        pendingFirst.setExpiryDate(LocalDate.now().plusYears(1).toString());
        pendingFirst.setStatus("Pending Approval");
        insurancePolicyRepository.save(pendingFirst);

        InsurancePolicy secondPolicy = new InsurancePolicy();
        secondPolicy.setPolicyNumber("POL-T2-" + tag);
        secondPolicy.setCollateralId(col1.getId());
        secondPolicy.setCustomerId(cust.getId());
        secondPolicy.setInsurerName("Ethiopian Insurance Corporation");
        secondPolicy.setCoverageType("Fire & Allied Perils");
        secondPolicy.setInsuredAmount(500_000.0);
        secondPolicy.setPremium(7_000.0);
        secondPolicy.setEffectiveDate(LocalDate.now().toString());
        secondPolicy.setExpiryDate(LocalDate.now().plusYears(1).toString());
        assertThrows(IllegalArgumentException.class, () -> validationService.validatePolicy(secondPolicy),
                "Cumulative Pending Approval + new policy exceeding over-insurance tolerance must be blocked");

        // Multi-collateral policy where col2 allocation exceeds 5% tolerance must be blocked too!
        InsurancePolicy multiExcess = new InsurancePolicy();
        multiExcess.setPolicyNumber("POL-MULTI-TOL-" + tag);
        multiExcess.setCollateralId(col2.getId());
        multiExcess.setCustomerId(cust.getId());
        multiExcess.setInsurerName("Ethiopian Insurance Corporation");
        multiExcess.setCoverageType("Fire & Allied Perils");
        multiExcess.setInsuredAmount(1_200_000.0);
        multiExcess.setPremium(18_000.0);
        multiExcess.setEffectiveDate(LocalDate.now().toString());
        multiExcess.setExpiryDate(LocalDate.now().plusYears(1).toString());
        PolicyCollateralLink alloc2 = new PolicyCollateralLink();
        alloc2.setCollateralId(col2.getId());
        alloc2.setAllocatedInsuredAmount(1_200_000.0);
        multiExcess.setCollateralAllocations(List.of(alloc2));
        PolicyPreValidationResultDto multiPre = validationService.evaluatePolicyPreValidation(multiExcess, List.of());
        assertTrue(multiPre.getChecks().stream().anyMatch(c -> "OVER_INSURANCE_TOLERANCE_EXCEEDED".equals(c.getCode()) && !c.isPassed()));
    }

    @Test
    @DisplayName("UAT4 #3: Underinsured policy exception approved by BRMGR allows RM final authorization without underinsured error")
    void testUnderinsuredExceptionBrmgrThenRmAuthorizationSucceeds() {
        Branch br = saveBranch("brn-exc-" + tag, "BREX-" + tag, "Exc Branch " + tag,
                "Branch", "District East " + tag, "District East " + tag, true);

        User ro = saveUser("ro_exc_" + tag, "RO", br.getName(), "District East " + tag, "Corporate Banking", "CONVENTIONAL");
        User rm = saveUser("rm_exc_" + tag, "RM", br.getName(), "District East " + tag, "Corporate Banking", "CONVENTIONAL");
        User brmgr = saveUser("brmgr_exc_" + tag, "BRMGR", br.getName(), "District East " + tag, "Corporate Banking", "CONVENTIONAL");

        // Configure single-stage BRMGR exception approval workflow (as configured in UAT)
        ApprovalHierarchyConfig excCfg = approvalHierarchyConfigRepository.findAll().stream()
                .filter(c -> c.isActive()
                        && "EXCEPTION".equalsIgnoreCase(c.getWorkflowKind())
                        && c.getExceptionType() != null
                        && c.getExceptionType().toLowerCase(Locale.ROOT).contains("underinsur"))
                .findFirst()
                .orElseGet(() -> {
                    ApprovalHierarchyConfig c = new ApprovalHierarchyConfig();
                    c.setId("ah-exc-underinsured-" + tag);
                    c.setWorkflowKind("EXCEPTION");
                    c.setTransactionType("EXCEPTION_UNDERINSURED");
                    c.setExceptionType("Underinsured Collateral");
                    c.setWorkflowName("Underinsured Exception");
                    c.setMakerRole("RO");
                    c.setLevel1Role("BRMGR");
                    c.setApprovalLevels(1);
                    c.setActive(true);
                    return approvalHierarchyConfigRepository.save(c);
                });
        List<ApprovalWorkflowStage> existingStages = approvalWorkflowStageRepository.findByWorkflowConfigIdOrderByStageOrderAsc(excCfg.getId());
        for (ApprovalWorkflowStage st : existingStages) {
            if (st.getStageOrder() > 1) {
                st.setActive(false);
                approvalWorkflowStageRepository.save(st);
            }
        }
        if (existingStages.isEmpty()) {
            ApprovalWorkflowStage s1 = new ApprovalWorkflowStage();
            s1.setId("st-exc-u-" + tag);
            s1.setWorkflowConfigId(excCfg.getId());
            s1.setStageOrder(1);
            s1.setStageName("Branch Manager Exception Approval");
            s1.setApproverRole("BRMGR");
            s1.setOrgLevel("BRANCH");
            s1.setActive(true);
            approvalWorkflowStageRepository.save(s1);
        }

        Customer cust = saveCustomer("CUST-EXC-" + tag, "Exc Borrower " + tag, "CIF-EXC-" + tag, "Corporate Banking", br.getName());

        Collateral col = new Collateral();
        col.setId("COL-EXC-" + tag);
        col.setCode("COL-EXC-" + tag);
        col.setCustomerId(cust.getId());
        col.setCategory("Immovable Properties");
        col.setType("Commercial Building");
        col.setOwningSegment("Corporate Banking");
        col.setBankingType("CONVENTIONAL");
        col.setBranch(br.getName());
        col.setDistrict("District East " + tag);
        col.setValuationAmount(2_000_000.0);
        col.setInsurableValue(2_000_000.0);
        col.setStatus("Active");
        col.setAuthStat("A");
        col.setRecordStat("O");
        collateralRepository.save(col);

        actAs(ro);
        InsurancePolicy draftPol = new InsurancePolicy();
        draftPol.setPolicyNumber("POL-UND-EX-" + tag);
        draftPol.setCollateralId(col.getId());
        draftPol.setCustomerId(cust.getId());
        draftPol.setInsurerName("Ethiopian Insurance Corporation");
        draftPol.setCoverageType("Fire & Allied Perils");
        draftPol.setInsuredAmount(1_000_000.0); // 50% of 2M -> Underinsured!
        draftPol.setPremium(12_000.0);
        draftPol.setEffectiveDate(LocalDate.now().toString());
        draftPol.setExpiryDate(LocalDate.now().plusYears(1).toString());

        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("name", "Schedule.pdf");
        doc.put("type", "Insurance Policy Schedule");
        doc.put("fileName", "schedule.pdf");
        doc.put("fileSize", 102400);
        doc.put("fileContent", "data:application/pdf;base64,JVBERi0xLjQK");

        EntryTimeExceptionRequest req = new EntryTimeExceptionRequest();
        req.setPolicy(draftPol);
        req.setExceptionType("Under-insured Collateral"); // Includes hyphen variant!
        req.setFailedRequirement("Coverage Adequacy Deficit");
        req.setReason("Partial self-retention approved by Credit Committee.");
        req.setComments("Proceed under BRMGR waiver.");
        req.setDocuments(List.of(doc));

        Map<String, Object> subRes = cimsService.submitEntryTimeException(req, ro.getUsername());
        String excTaskId = (String) subRes.get("workflowTaskId");
        String polId = (String) subRes.get("policyId");

        // Parent policy task must be paused in Pending Exception (not yet Pending for RM)
        List<WorkflowTask> parentTasks = workflowTaskRepository.findByEntityId(polId).stream()
                .filter(t -> "Insurance Policy".equalsIgnoreCase(t.getEntityType()))
                .toList();
        assertEquals(1, parentTasks.size());
        WorkflowTask parentTask = parentTasks.get(0);
        assertEquals("Pending Exception", parentTask.getStatus());

        // Step 1: BRMGR approves the exception
        actAs(brmgr);
        WorkflowActionResultDto excApprove = workflowExecutionService.approveWorkflowTask(
                excTaskId, brmgr.getUsername(), "BRMGR", "Approved under-insurance waiver");
        assertTrue(excApprove.isSuccess());

        // Parent task resumes to Pending for RM
        WorkflowTask resumedParent = workflowTaskRepository.findById(parentTask.getId()).orElseThrow();
        assertEquals("Pending", resumedParent.getStatus());
        assertEquals("RM", resumedParent.getCandidateRole());

        // Step 2: RM authorizes the resumed Insurance Policy -> must succeed without Underinsured error!
        actAs(rm);
        WorkflowActionResultDto rmApprove = assertDoesNotThrow(() ->
                workflowExecutionService.approveWorkflowTask(resumedParent.getId(), rm.getUsername(), "RM", "Final RM authorization"));
        assertTrue(rmApprove.isSuccess());

        InsurancePolicy activated = insurancePolicyRepository.findById(polId).orElseThrow();
        assertEquals("Active", activated.getStatus());
        assertEquals("A", activated.getAuthStat());
    }

    @Test
    @DisplayName("UAT4 #4: Two-stage (BRMGR -> RISK) underinsured exception keeps RM paused until RISK clears Stage 2, then allows RM authorization")
    void testTwoStageUnderinsuredExceptionBrmgrRiskThenRmSucceeds() {
        Branch br = saveBranch("brn-exc2-" + tag, "BREX2-" + tag, "Exc2 Branch " + tag,
                "Branch", "District East " + tag, "District East " + tag, true);

        User ro = saveUser("ro_exc2_" + tag, "RO", br.getName(), "District East " + tag, "Corporate Banking", "CONVENTIONAL");
        User rm = saveUser("rm_exc2_" + tag, "RM", br.getName(), "District East " + tag, "Corporate Banking", "CONVENTIONAL");
        User brmgr = saveUser("brmgr_exc2_" + tag, "BRMGR", br.getName(), "District East " + tag, "Corporate Banking", "CONVENTIONAL");
        User risk = saveUser("risk_exc2_" + tag, "RISK", "Head Office", "District East " + tag, "All", "ALL");

        ApprovalHierarchyConfig excCfg = approvalHierarchyConfigRepository.findAll().stream()
                .filter(c -> c.isActive()
                        && "EXCEPTION".equalsIgnoreCase(c.getWorkflowKind())
                        && c.getExceptionType() != null
                        && c.getExceptionType().toLowerCase(Locale.ROOT).contains("underinsur"))
                .findFirst()
                .orElseGet(() -> {
                    ApprovalHierarchyConfig c = new ApprovalHierarchyConfig();
                    c.setId("ah-exc-underinsured-2st-" + tag);
                    c.setWorkflowKind("EXCEPTION");
                    c.setTransactionType("EXCEPTION_UNDERINSURED");
                    c.setExceptionType("Underinsured Collateral");
                    c.setWorkflowName("Underinsured Exception 2-Stage");
                    c.setMakerRole("RO");
                    c.setLevel1Role("BRMGR");
                    c.setLevel2Role("RISK");
                    c.setApprovalLevels(2);
                    c.setActive(true);
                    return approvalHierarchyConfigRepository.save(c);
                });
        List<ApprovalWorkflowStage> stages = approvalWorkflowStageRepository.findByWorkflowConfigIdOrderByStageOrderAsc(excCfg.getId());
        if (stages.stream().noneMatch(s -> s.getStageOrder() == 1 && s.isActive())) {
            ApprovalWorkflowStage s1 = new ApprovalWorkflowStage();
            s1.setId("st-exc2-1-" + tag);
            s1.setWorkflowConfigId(excCfg.getId());
            s1.setStageOrder(1);
            s1.setStageName("Branch Manager Exception Approval");
            s1.setApproverRole("BRMGR");
            s1.setOrgLevel("BRANCH");
            s1.setActive(true);
            approvalWorkflowStageRepository.save(s1);
        }
        Optional<ApprovalWorkflowStage> stage2Opt = stages.stream().filter(s -> s.getStageOrder() == 2).findFirst();
        if (stage2Opt.isPresent()) {
            ApprovalWorkflowStage s2 = stage2Opt.get();
            s2.setActive(true);
            s2.setApproverRole("RISK");
            approvalWorkflowStageRepository.save(s2);
        } else {
            ApprovalWorkflowStage s2 = new ApprovalWorkflowStage();
            s2.setId("st-exc2-2-" + tag);
            s2.setWorkflowConfigId(excCfg.getId());
            s2.setStageOrder(2);
            s2.setStageName("Risk Exception Approval");
            s2.setApproverRole("RISK");
            s2.setOrgLevel("HEAD_OFFICE");
            s2.setActive(true);
            approvalWorkflowStageRepository.save(s2);
        }

        Customer cust = saveCustomer("CUST-EX2-" + tag, "Exc2 Borrower " + tag, "CIF-EX2-" + tag, "Corporate Banking", br.getName());
        Collateral col = new Collateral();
        col.setId("COL-EX2-" + tag);
        col.setCode("COL-EX2-" + tag);
        col.setCustomerId(cust.getId());
        col.setCategory("Immovable Properties");
        col.setType("Commercial Building");
        col.setOwningSegment("Corporate Banking");
        col.setBankingType("CONVENTIONAL");
        col.setBranch(br.getName());
        col.setDistrict("District East " + tag);
        col.setValuationAmount(2_000_000.0);
        col.setInsurableValue(2_000_000.0);
        col.setStatus("Active");
        col.setAuthStat("A");
        col.setRecordStat("O");
        collateralRepository.save(col);

        actAs(ro);
        InsurancePolicy draftPol = new InsurancePolicy();
        draftPol.setPolicyNumber("POL-UND-EX2-" + tag);
        draftPol.setCollateralId(col.getId());
        draftPol.setCustomerId(cust.getId());
        draftPol.setInsurerName("Ethiopian Insurance Corporation");
        draftPol.setCoverageType("Fire & Allied Perils");
        draftPol.setInsuredAmount(1_000_000.0);
        draftPol.setPremium(12_000.0);
        draftPol.setEffectiveDate(LocalDate.now().toString());
        draftPol.setExpiryDate(LocalDate.now().plusYears(1).toString());

        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("name", "Schedule.pdf");
        doc.put("type", "Insurance Policy Schedule");
        doc.put("fileName", "schedule.pdf");
        doc.put("fileSize", 102400);
        doc.put("fileContent", "data:application/pdf;base64,JVBERi0xLjQK");

        EntryTimeExceptionRequest req = new EntryTimeExceptionRequest();
        req.setPolicy(draftPol);
        req.setExceptionType("Underinsured Collateral");
        req.setFailedRequirement("Coverage Adequacy Deficit");
        req.setReason("Credit committee temporary coverage waiver.");
        req.setComments("Awaiting BRMGR and RISK sign-off.");
        req.setDocuments(List.of(doc));

        Map<String, Object> subRes = cimsService.submitEntryTimeException(req, ro.getUsername());
        String excTaskId = (String) subRes.get("workflowTaskId");
        String polId = (String) subRes.get("policyId");
        WorkflowTask parentTask = workflowTaskRepository.findByEntityId(polId).stream()
                .filter(t -> "Insurance Policy".equalsIgnoreCase(t.getEntityType()))
                .findFirst().orElseThrow();

        // Stage 1: BRMGR approves -> advances child to RISK, parent stays Pending Exception
        actAs(brmgr);
        WorkflowActionResultDto s1Res = workflowExecutionService.approveWorkflowTask(
                excTaskId, brmgr.getUsername(), "BRMGR", "Stage 1 BRMGR approved");
        assertTrue(s1Res.isSuccess());
        assertEquals("Pending", workflowTaskRepository.findById(excTaskId).orElseThrow().getStatus());
        assertEquals("Pending Exception", workflowTaskRepository.findById(parentTask.getId()).orElseThrow().getStatus());

        // Stage 2: RISK approves -> clears exception and resumes parent to Pending for RM
        actAs(risk);
        WorkflowActionResultDto s2Res = workflowExecutionService.approveWorkflowTask(
                excTaskId, risk.getUsername(), "RISK", "Stage 2 RISK approved");
        assertTrue(s2Res.isSuccess());
        WorkflowTask resumedParent = workflowTaskRepository.findById(parentTask.getId()).orElseThrow();
        assertEquals("Pending", resumedParent.getStatus());

        // RM authorizes resumed parent policy -> succeeds!
        actAs(rm);
        WorkflowActionResultDto rmRes = assertDoesNotThrow(() ->
                workflowExecutionService.approveWorkflowTask(resumedParent.getId(), rm.getUsername(), "RM", "Final RM sign-off"));
        assertTrue(rmRes.isSuccess());
        assertEquals("Active", insurancePolicyRepository.findById(polId).orElseThrow().getStatus());
    }
}
