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
public class UatRound3FixesIntegrationTest {

    @Autowired private ValidationService validationService;
    @Autowired private CimsService cimsService;
    @Autowired private WorkflowExecutionService workflowExecutionService;
    @Autowired private ReportExecutionService reportExecutionService;
    @Autowired private DashboardService dashboardService;

    @Autowired private CustomerRepository customerRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private LoanAccountRepository loanAccountRepository;
    @Autowired private LoanCollateralLinkRepository linkRepository;
    @Autowired private InsurancePolicyRepository policyRepository;
    @Autowired private PolicyCollateralLinkRepository policyCollateralLinkRepository;
    @Autowired private OwnershipDocumentRepository documentRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private BusinessSegmentRepository businessSegmentRepository;
    @Autowired private ApprovedInsurerRepository approvedInsurerRepository;
    @Autowired private CimsExceptionRepository cimsExceptionRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;
    @Autowired private MandatoryDocumentRuleRepository mandatoryDocumentRuleRepository;

    private String tag;
    private User makerEast;
    private User rmEast;
    private User distDirEast;
    private User distDirWest;
    private User hoAdmin;
    private Customer custEast;
    private Customer custWest;
    private LoanAccount loanEast1;
    private LoanAccount loanEast2;
    private LoanAccount loanWest;
    private Collateral colEast;
    private Collateral colWest;

    @BeforeEach
    void setupFixtures() {
        tag = UUID.randomUUID().toString().substring(0, 6);

        saveBranchIfMissing("BR-EAST-" + tag, "Bole Branch " + tag, "Addis Ababa East");
        saveBranchIfMissing("BR-WEST-" + tag, "Kirkos Branch " + tag, "Addis Ababa West");
        saveSegmentIfMissing("SEG-CORP-" + tag, "Corporate Banking", true);

        if (approvedInsurerRepository.findByNameIgnoreCase("Ethiopian Insurance Corporation").isEmpty()) {
            approvedInsurerRepository.save(new ApprovedInsurer("INS-" + tag, "Ethiopian Insurance Corporation", true));
        }
        if (approvedInsurerRepository.findByNameIgnoreCase("Awash Insurance Company").isEmpty()) {
            approvedInsurerRepository.save(new ApprovedInsurer("INS-AW-" + tag, "Awash Insurance Company", true));
        }
        boolean hasTitleDeedRule = mandatoryDocumentRuleRepository.findAll().stream()
                .anyMatch(r -> r.getDocumentType() != null && r.getDocumentType().toLowerCase().contains("title deed"));
        if (!hasTitleDeedRule) {
            MandatoryDocumentRule rule = new MandatoryDocumentRule();
            rule.setId("MDR-TD-" + tag);
            rule.setCollateralCategory("Immovable Properties");
            rule.setCollateralType("Commercial Building");
            rule.setDocumentType("Title Deed / Property Ownership Certificate");
            rule.setMandatory(true);
            rule.setActive(true);
            mandatoryDocumentRuleRepository.save(rule);
        }

        makerEast = createUser("ro_r3_" + tag, "RO", "Bole Branch " + tag, "Addis Ababa East", "Corporate Banking");
        rmEast = createUser("rm_r3_" + tag, "RM", "Bole Branch " + tag, "Addis Ababa East", "Corporate Banking");
        distDirEast = createUser("dist_e_r3_" + tag, "DISTDIR", "Addis Ababa East District", "Addis Ababa East", "All");
        distDirWest = createUser("dist_w_r3_" + tag, "DISTDIR", "Addis Ababa West District", "Addis Ababa West", "All");
        hoAdmin = createUser("ho_r3_" + tag, "SYSADMIN", "Head Office", "Head Office", "All");

        custEast = saveCustomer("CUST-R3E-" + tag, "CIF-R3E-" + tag, "Dashen Corp East " + tag, "Bole Branch " + tag);
        custWest = saveCustomer("CUST-R3W-" + tag, "CIF-R3W-" + tag, "Dashen Corp West " + tag, "Kirkos Branch " + tag);

        loanEast1 = saveLoan("LN-R3E1-" + tag, custEast.getId(), "Bole Branch " + tag, "Addis Ababa East", rmEast.getUsername(), 3_000_000.0, 2_000_000.0);
        loanEast2 = saveLoan("LN-R3E2-" + tag, custEast.getId(), "Bole Branch " + tag, "Addis Ababa East", rmEast.getUsername(), 2_500_000.0, 1_500_000.0);
        loanWest = saveLoan("LN-R3W1-" + tag, custWest.getId(), "Kirkos Branch " + tag, "Addis Ababa West", "rm_west_" + tag, 2_000_000.0, 1_000_000.0);

        colEast = new Collateral();
        colEast.setId("COL-R3E-" + tag);
        colEast.setCode("CIMS-R3E-" + tag);
        colEast.setCustomerId(custEast.getId());
        colEast.setCategory("Immovable Properties");
        colEast.setType("Commercial Building");
        colEast.setOwningSegment("Corporate Banking");
        colEast.setBankingType("CONVENTIONAL");
        colEast.setBranch("Bole Branch " + tag);
        colEast.setDistrict("Addis Ababa East");
        colEast.setStatus("Active");
        colEast.setAuthStat("A");
        colEast.setRecordStat("O");
        colEast.setValuationAmount(8_000_000.0);
        colEast.setEstimatedValue(8_000_000.0);
        colEast.setLandValue(2_000_000.0);
        colEast.setInsurableValue(6_000_000.0);
        colEast.setHaircut(20.0);
        colEast.setNsv(6_400_000.0);
        colEast.setCollateralRank("1st");
        colEast.setValuationDate(LocalDate.now().minusDays(10).toString());
        colEast.setMakerId(makerEast.getUsername());
        colEast.setMakerDtStamp(LocalDateTime.now().minusDays(10).toString());
        colEast.setTitleDeedNumber("TD-R3E-" + tag);
        colEast.setLhcNumber("LHC-R3E-" + tag);
        colEast.setLocationAddress("Bole Sub-City, Woreda 03, Addis Ababa");
        colEast.setLocationCity("Addis Ababa");
        colEast.setLocationRegion("Addis Ababa");
        collateralRepository.save(colEast);

        colWest = new Collateral();
        colWest.setId("COL-R3W-" + tag);
        colWest.setCode("CIMS-R3W-" + tag);
        colWest.setCustomerId(custWest.getId());
        colWest.setCategory("Immovable Properties");
        colWest.setType("Commercial Building");
        colWest.setOwningSegment("Corporate Banking");
        colWest.setBankingType("CONVENTIONAL");
        colWest.setBranch("Kirkos Branch " + tag);
        colWest.setDistrict("Addis Ababa West");
        colWest.setStatus("Active");
        colWest.setAuthStat("A");
        colWest.setRecordStat("O");
        colWest.setValuationAmount(5_000_000.0);
        colWest.setEstimatedValue(5_000_000.0);
        colWest.setInsurableValue(4_000_000.0);
        colWest.setHaircut(20.0);
        colWest.setNsv(4_000_000.0);
        colWest.setCollateralRank("1st");
        colWest.setValuationDate(LocalDate.now().minusDays(5).toString());
        colWest.setMakerId("ro_west_" + tag);
        colWest.setMakerDtStamp(LocalDateTime.now().minusDays(5).toString());
        colWest.setLhcNumber("LHC-R3W-" + tag);
        colWest.setLocationAddress("Kirkos Sub-City, Woreda 02, Addis Ababa");
        colWest.setLocationCity("Addis Ababa");
        colWest.setLocationRegion("Addis Ababa");
        collateralRepository.save(colWest);

        saveDoc("DOC-R3E-TD-" + tag, "Collateral", colEast.getId(), colEast.getId(),
                "Title Deed Certificate", "Title Deed / Property Ownership Certificate", "deed-east.pdf", null);
        saveDoc("DOC-R3E-BP-" + tag, "Collateral", colEast.getId(), colEast.getId(),
                "Building Plan", "Approved Building Plan", "plan-east.pdf", null);
        saveDoc("DOC-R3W-TD-" + tag, "Collateral", colWest.getId(), colWest.getId(),
                "Title Deed Certificate", "Title Deed / Property Ownership Certificate", "deed-west.pdf", null);

        SecurityContextHolder.clearContext();
    }

    private void saveBranchIfMissing(String code, String name, String district) {
        if (branchRepository.findByNameIgnoreCase(name).isEmpty()) {
            Branch b = new Branch();
            b.setId("br-" + UUID.randomUUID().toString().substring(0, 8));
            b.setCode(code);
            b.setName(name);
            b.setParentDistrictId(district);
            b.setCanonicalDistrictId(district);
            b.setActive(true);
            b.setBankingMode("HYBRID");
            branchRepository.save(b);
        }
    }

    private void saveSegmentIfMissing(String id, String name, boolean active) {
        boolean exists = businessSegmentRepository.findAll().stream()
                .anyMatch(s -> s.getName() != null && s.getName().equalsIgnoreCase(name));
        if (!exists) {
            businessSegmentRepository.save(new BusinessSegment(id, name, name, "Corporate", active));
        }
    }

    private Customer saveCustomer(String id, String cif, String name, String branch) {
        Customer c = new Customer();
        c.setId(id);
        c.setCif(cif);
        c.setName(name);
        c.setCustomerType("Corporate");
        c.setSegment("Corporate Banking");
        c.setBranch(branch);
        c.setBankingType("CONVENTIONAL");
        c.setStatus("Active");
        c.setAuthStat("A");
        c.setRecordStat("O");
        return customerRepository.save(c);
    }

    private LoanAccount saveLoan(String id, String customerId, String branch, String district, String rmUserId, double limit, double outBal) {
        LoanAccount l = new LoanAccount();
        l.setId(id);
        l.setLineCode("LC-" + id);
        l.setLoanReference("REF-" + id);
        l.setCustomerId(customerId);
        l.setFacilityType("Term Loan");
        l.setSegment("Corporate Banking");
        l.setBankingType("CONVENTIONAL");
        l.setBranch(branch);
        l.setDistrict(district);
        l.setRmUserId(rmUserId);
        l.setApprovedLimit(limit);
        l.setOutstandingBalance(outBal);
        l.setAvailableAmount(Math.max(0, limit - outBal));
        l.setStatus("Active");
        l.setLineExpiryDate(LocalDate.now().plusYears(2).toString());
        return loanAccountRepository.save(l);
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

    private OwnershipDocument saveDoc(String id, String entityType, String entityId, String collateralId,
                                      String name, String type, String fileName, String expiryDate) {
        OwnershipDocument d = new OwnershipDocument();
        d.setId(id);
        d.setEntityType(entityType);
        d.setEntityId(entityId);
        d.setCollateralId(collateralId);
        d.setName(name);
        d.setType(type);
        d.setFileName(fileName);
        d.setFileSize(20480L);
        d.setContentType("application/pdf");
        d.setFileContent("data:application/pdf;base64,JVBERi0xLjQK");
        d.setStatus("Active");
        d.setVerificationStatus("Verified");
        d.setUploadDate(LocalDateTime.now().toString());
        d.setUploadedAt(LocalDateTime.now().toString());
        d.setExpiryDate(expiryDate);
        d.setLatest(true);
        return documentRepository.save(d);
    }

    private void actAs(User u) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        u.getUsername(), null, List.of(new SimpleGrantedAuthority("ROLE_" + u.getRole()))));
    }

    @Test
    @DisplayName("#1 & #2: Portfolio filtered/sorted export & immediate dashboard chart visibility after policy approval")
    void testPortfolioSearchExportAndImmediateDashboardRefreshAfterApproval() {
        dashboardService.invalidateCache();
        actAs(makerEast);

        // Warm cache BEFORE policy approval
        DashboardChartDataDto beforeCharts = dashboardService.getCharts(
                makerEast.getUsername(), "Corporate Banking", null, "Bole Branch " + tag, "All", "All", "All");
        double eicBefore = beforeCharts.getInsurerExposure().stream()
                .filter(m -> "Ethiopian Insurance Corporation".equalsIgnoreCase(String.valueOf(m.get("insurer"))))
                .mapToDouble(m -> ((Number) m.get("activeInsurance")).doubleValue())
                .sum();

        // Register & submit new policy
        InsurancePolicy pol = new InsurancePolicy();
        pol.setId("POL-DASH-" + tag);
        pol.setPolicyNumber("POL-NUM-DASH-" + tag);
        pol.setCollateralId(colEast.getId());
        pol.setCustomerId(custEast.getId());
        pol.setInsurerName("Ethiopian Insurance Corporation");
        pol.setCoverageType("Fire & Allied Perils");
        pol.setInsuredAmount(6_000_000.0);
        pol.setPremium(25_000.0);
        pol.setEffectiveDate(LocalDate.now().toString());
        pol.setExpiryDate(LocalDate.now().plusYears(1).toString());
        pol.setStatus("Pending Approval");
        cimsService.addPolicy(pol, makerEast.getUsername());

        // Approve pending workflow task as RM (triggers DashboardService.invalidateCache())
        List<WorkflowTask> tasks = workflowTaskRepository.findByEntityId(pol.getId());
        assertFalse(tasks.isEmpty());
        for (WorkflowTask wt : tasks) {
            if ("Pending".equalsIgnoreCase(wt.getStatus())) {
                actAs(rmEast);
                workflowExecutionService.approveWorkflowTask(wt.getId(), rmEast.getUsername(), "RM", "Policy approved");
            }
        }

        // Query charts IMMEDIATELY without sleeping or relogging in
        DashboardChartDataDto afterCharts = dashboardService.getCharts(
                makerEast.getUsername(), "Corporate Banking", null, "Bole Branch " + tag, "All", "All", "All");
        double eicAfter = afterCharts.getInsurerExposure().stream()
                .filter(m -> "Ethiopian Insurance Corporation".equalsIgnoreCase(String.valueOf(m.get("insurer"))))
                .mapToDouble(m -> ((Number) m.get("activeInsurance")).doubleValue())
                .sum();
        assertTrue(eicAfter >= eicBefore + 6_000_000.0 - 0.01,
                "Newly approved policy insured amount must reflect immediately in dashboard insurerExposure charts");

        // Portfolio export/grid filter reflects search query for collateral code
        List<DashboardPortfolioRowDto> filtered = dashboardService.getFilteredSortedPortfolio(
                makerEast.getUsername(), "All", "All", "All", "All", "All", "All", colEast.getCode(), "marketValue", "desc");
        assertTrue(filtered.stream().anyMatch(r -> colEast.getCode().equals(r.getCollateralCode())),
                "Filtered portfolio rows for export must match search term");
    }

    @Test
    @DisplayName("#3 & #6: Future valuation date and out-of-range haircut (<0 or >100) rejected on registration & maintenance")
    void testFutureValuationDateAndInvalidHaircutRejected() {
        Collateral badDateCol = new Collateral();
        badDateCol.setId("COL-BD-" + tag);
        badDateCol.setCode("CIMS-BD-" + tag);
        badDateCol.setCategory("Immovable Properties");
        badDateCol.setType("Commercial Building");
        badDateCol.setOwningSegment("Corporate Banking");
        badDateCol.setBankingType("CONVENTIONAL");
        badDateCol.setCurrency("ETB");
        badDateCol.setValuationAmount(1_000_000.0);
        badDateCol.setHaircut(20.0);
        badDateCol.setValuationDate(LocalDate.now().plusDays(1).toString());
        assertThrows(IllegalArgumentException.class, () -> validationService.validateCollateralBasicData(badDateCol));

        Collateral overHaircutCol = new Collateral();
        overHaircutCol.setId("COL-HC1-" + tag);
        overHaircutCol.setCode("CIMS-HC1-" + tag);
        overHaircutCol.setCategory("Immovable Properties");
        overHaircutCol.setType("Commercial Building");
        overHaircutCol.setOwningSegment("Corporate Banking");
        overHaircutCol.setBankingType("CONVENTIONAL");
        overHaircutCol.setCurrency("ETB");
        overHaircutCol.setValuationAmount(1_000_000.0);
        overHaircutCol.setHaircut(105.0);
        overHaircutCol.setValuationDate(LocalDate.now().toString());
        assertThrows(IllegalArgumentException.class, () -> validationService.validateCollateralBasicData(overHaircutCol));

        overHaircutCol.setHaircut(-2.0);
        assertThrows(IllegalArgumentException.class, () -> validationService.validateCollateralBasicData(overHaircutCol));

        // Maintenance endpoint also blocks >100% haircut and future valuation date
        actAs(makerEast);
        assertThrows(IllegalArgumentException.class, () ->
                cimsService.requestCollateralMaintenance(colEast.getId(), Map.of("haircut", 110.0), makerEast.getUsername()));
        assertThrows(IllegalArgumentException.class, () ->
                cimsService.requestCollateralMaintenance(colEast.getId(), Map.of("valuationDate", LocalDate.now().plusDays(3).toString()), makerEast.getUsername()));
    }

    @Test
    @DisplayName("#4: Joint ownership supports custom percentage splits (70/30, 60/20/20) and rejects invalid/over-100% allocations")
    void testJointOwnershipCustomPercentages() {
        List<CollateralOwner> split7030 = List.of(
                makeOwner("Owner Alpha", 70.0),
                makeOwner("Owner Beta", 30.0)
        );
        assertDoesNotThrow(() -> validationService.validateJointOwnership(split7030));

        List<CollateralOwner> split602020 = List.of(
                makeOwner("Owner A", 60.0),
                makeOwner("Owner B", 20.0),
                makeOwner("Owner C", 20.0)
        );
        assertDoesNotThrow(() -> validationService.validateJointOwnership(split602020));

        List<CollateralOwner> over100 = List.of(
                makeOwner("Owner X", 70.0),
                makeOwner("Owner Y", 40.0)
        );
        assertThrows(IllegalArgumentException.class, () -> validationService.validateJointOwnership(over100));

        List<CollateralOwner> under100 = List.of(
                makeOwner("Owner X", 40.0),
                makeOwner("Owner Y", 40.0)
        );
        assertThrows(IllegalArgumentException.class, () -> validationService.validateJointOwnership(under100));

        List<CollateralOwner> zeroShare = List.of(
                makeOwner("Owner X", 100.0),
                makeOwner("Owner Y", 0.0)
        );
        assertThrows(IllegalArgumentException.class, () -> validationService.validateJointOwnership(zeroShare));
    }

    @Test
    @DisplayName("#5: Cross-Collateral Report (RPT-11) identifies multi-facility collateral with organizational scoping")
    void testCrossCollateralReportAndScoping() {
        LoanCollateralLink l1 = new LoanCollateralLink();
        l1.setId("LNK-1-" + tag);
        l1.setCollateralId(colEast.getId());
        l1.setLoanAccountId(loanEast1.getId());
        l1.setFacilityId(loanEast1.getId());
        l1.setLinkageType("Primary");
        l1.setAllocatedAmount(2_000_000.0);
        l1.setStatus("Authorized");
        linkRepository.save(l1);

        LoanCollateralLink l2 = new LoanCollateralLink();
        l2.setId("LNK-2-" + tag);
        l2.setCollateralId(colEast.getId());
        l2.setLoanAccountId(loanEast2.getId());
        l2.setFacilityId(loanEast2.getId());
        l2.setLinkageType("Secondary");
        l2.setAllocatedAmount(1_500_000.0);
        l2.setStatus("Authorized");
        linkRepository.save(l2);

        actAs(distDirEast);
        List<Map<String, Object>> eastCross = reportExecutionService.generateReportData("RPT-11", "All", "All");
        List<Map<String, Object>> colEastRows = eastCross.stream()
                .filter(r -> colEast.getCode().equals(r.get("CollateralCode")))
                .toList();
        assertEquals(2, colEastRows.size(), "Cross-collateral report must include both facility links for shared collateral");
        assertTrue(colEastRows.stream().allMatch(r -> "Collateral Securing Multiple Facilities".equals(r.get("RelationshipPattern"))));

        // West district director cannot see East district cross-collateral rows
        actAs(distDirWest);
        List<Map<String, Object>> westCross = reportExecutionService.generateReportData("RPT-11", "All", "All");
        assertTrue(westCross.stream().noneMatch(r -> colEast.getCode().equals(r.get("CollateralCode"))));
    }

    @Test
    @DisplayName("#7: Multiple distinct insurance policies allowed for the same CIF while blocking duplicate policy numbers")
    void testMultiplePoliciesAllowedPerCif() {
        Collateral secondEastCol = new Collateral();
        secondEastCol.setId("COL-R3E2-" + tag);
        secondEastCol.setCode("CIMS-R3E2-" + tag);
        secondEastCol.setCustomerId(custEast.getId());
        secondEastCol.setCategory("Immovable Properties");
        secondEastCol.setType("Commercial Building");
        secondEastCol.setOwningSegment("Corporate Banking");
        secondEastCol.setBankingType("CONVENTIONAL");
        secondEastCol.setBranch("Bole Branch " + tag);
        secondEastCol.setDistrict("Addis Ababa East");
        secondEastCol.setStatus("Active");
        secondEastCol.setAuthStat("A");
        secondEastCol.setRecordStat("O");
        secondEastCol.setValuationAmount(4_000_000.0);
        secondEastCol.setInsurableValue(4_000_000.0);
        collateralRepository.save(secondEastCol);

        InsurancePolicy p1 = new InsurancePolicy();
        p1.setId("POL-CIF1-" + tag);
        p1.setPolicyNumber("POL-NUM-CIF1-" + tag);
        p1.setCollateralId(colEast.getId());
        p1.setCustomerId(custEast.getId());
        p1.setInsurerName("Ethiopian Insurance Corporation");
        p1.setCoverageType("Fire & Allied Perils");
        p1.setInsuredAmount(3_000_000.0);
        p1.setPremium(12_000.0);
        p1.setEffectiveDate(LocalDate.now().toString());
        p1.setExpiryDate(LocalDate.now().plusYears(1).toString());
        p1.setStatus("Active");
        p1.setAuthStat("A");
        policyRepository.save(p1);

        // Second policy for SAME CIF covering second asset succeeds
        InsurancePolicy p2 = new InsurancePolicy();
        p2.setId("POL-CIF2-" + tag);
        p2.setPolicyNumber("POL-NUM-CIF2-" + tag);
        p2.setCollateralId(secondEastCol.getId());
        p2.setCustomerId(custEast.getId());
        p2.setInsurerName("Awash Insurance Company");
        p2.setCoverageType("Fire & Allied Perils");
        p2.setInsuredAmount(4_000_000.0);
        p2.setPremium(14_000.0);
        p2.setEffectiveDate(LocalDate.now().toString());
        p2.setExpiryDate(LocalDate.now().plusYears(1).toString());
        p2.setStatus("Pending Approval");
        assertDoesNotThrow(() -> validationService.validatePolicy(p2));

        // Duplicate policy number is still blocked
        InsurancePolicy dupNum = new InsurancePolicy();
        dupNum.setId("POL-DUP-" + tag);
        dupNum.setPolicyNumber(p1.getPolicyNumber());
        dupNum.setCollateralId(secondEastCol.getId());
        dupNum.setCustomerId(custEast.getId());
        dupNum.setInsurerName("Awash Insurance Company");
        dupNum.setCoverageType("Fire & Allied Perils");
        dupNum.setInsuredAmount(4_000_000.0);
        dupNum.setPremium(14_000.0);
        dupNum.setEffectiveDate(LocalDate.now().toString());
        dupNum.setExpiryDate(LocalDate.now().plusYears(1).toString());
        assertThrows(IllegalArgumentException.class, () -> validationService.validatePolicy(dupNum));
    }

    @Test
    @DisplayName("#9: Renewal Report (RPT-02) shows Completion Date and Turnaround Time only for completed renewals")
    void testRenewalReportCompletionDateAndTurnaroundTime() {
        // Completed renewal chain
        InsurancePolicy oldApproved = new InsurancePolicy();
        oldApproved.setId("POL-OLD-COMP-" + tag);
        oldApproved.setPolicyNumber("POL-NUM-OLD-C-" + tag);
        oldApproved.setCollateralId(colEast.getId());
        oldApproved.setCustomerId(custEast.getId());
        oldApproved.setInsurerName("Ethiopian Insurance Corporation");
        oldApproved.setCoverageType("Fire & Allied Perils");
        oldApproved.setInsuredAmount(6_000_000.0);
        oldApproved.setPremium(20_000.0);
        oldApproved.setEffectiveDate(LocalDate.now().minusYears(1).toString());
        oldApproved.setExpiryDate(LocalDate.now().minusDays(2).toString());
        oldApproved.setStatus("Renewed");
        oldApproved.setAuthStat("A");
        policyRepository.save(oldApproved);

        InsurancePolicy newApproved = new InsurancePolicy();
        newApproved.setId("POL-NEW-COMP-" + tag);
        newApproved.setPolicyNumber("POL-NUM-NEW-C-" + tag);
        newApproved.setCollateralId(colEast.getId());
        newApproved.setCustomerId(custEast.getId());
        newApproved.setInsurerName("Ethiopian Insurance Corporation");
        newApproved.setCoverageType("Fire & Allied Perils");
        newApproved.setInsuredAmount(6_000_000.0);
        newApproved.setPremium(22_000.0);
        newApproved.setEffectiveDate(LocalDate.now().toString());
        newApproved.setExpiryDate(LocalDate.now().plusYears(1).toString());
        newApproved.setRenewedFromPolicyId(oldApproved.getId());
        newApproved.setStatus("Active");
        newApproved.setAuthStat("A");
        newApproved.setMakerDtStamp(LocalDateTime.now().minusDays(2).toString());
        newApproved.setCheckerDtStamp(LocalDateTime.now().toString());
        policyRepository.save(newApproved);

        // Incomplete / Pending renewal
        InsurancePolicy pendingRenewal = new InsurancePolicy();
        pendingRenewal.setId("POL-NEW-PEND-" + tag);
        pendingRenewal.setPolicyNumber("POL-NUM-NEW-P-" + tag);
        pendingRenewal.setCollateralId(colEast.getId());
        pendingRenewal.setCustomerId(custEast.getId());
        pendingRenewal.setInsurerName("Ethiopian Insurance Corporation");
        pendingRenewal.setCoverageType("Fire & Allied Perils");
        pendingRenewal.setInsuredAmount(6_000_000.0);
        pendingRenewal.setPremium(22_000.0);
        pendingRenewal.setEffectiveDate(LocalDate.now().toString());
        pendingRenewal.setExpiryDate(LocalDate.now().plusYears(1).toString());
        pendingRenewal.setRenewedFromPolicyId("POL-SOME-OLD-" + tag);
        pendingRenewal.setStatus("Pending Approval");
        pendingRenewal.setAuthStat("U");
        pendingRenewal.setMakerDtStamp(LocalDateTime.now().minusHours(5).toString());
        policyRepository.save(pendingRenewal);

        actAs(hoAdmin);
        List<Map<String, Object>> rpt02 = reportExecutionService.generateReportData("RPT-02", "All", "All");

        Map<String, Object> compRow = rpt02.stream()
                .filter(r -> newApproved.getPolicyNumber().equals(r.get("PolicyNumber")))
                .findFirst().orElseThrow();
        assertFalse(String.valueOf(compRow.get("RenewalStartDate")).isBlank());
        assertFalse(String.valueOf(compRow.get("RenewalCompletionDate")).isBlank());
        assertNotNull(compRow.get("TurnaroundDays"));
        assertTrue(((Number) compRow.get("TurnaroundDays")).doubleValue() >= 1.9);

        Map<String, Object> pendRow = rpt02.stream()
                .filter(r -> pendingRenewal.getPolicyNumber().equals(r.get("PolicyNumber")))
                .findFirst().orElseThrow();
        assertEquals("", pendRow.get("RenewalCompletionDate"));
        assertEquals("Pending", pendRow.get("TurnaroundTime"));
    }

    @Test
    @DisplayName("#10: Multi-exception submission retains collateralId across policy and all created CimsException records")
    void testMultiExceptionSubmissionRetainsCollateralId() {
        actAs(makerEast);

        InsurancePolicy excPol = new InsurancePolicy();
        excPol.setPolicyNumber("POL-EXC-" + tag);
        excPol.setInsurerName("Ethiopian Insurance Corporation");
        excPol.setCoverageType("Fire & Allied Perils");
        excPol.setInsuredAmount(2_000_000.0); // underinsured
        excPol.setPremium(8_000.0);
        excPol.setEffectiveDate(LocalDate.now().toString());
        excPol.setExpiryDate(LocalDate.now().plusYears(1).toString());
        excPol.setCustomerId(custEast.getId());

        EntryTimeExceptionRequest req = new EntryTimeExceptionRequest();
        req.setCollateralId(colEast.getId());
        req.setPolicy(excPol);
        req.setExceptionType("Missing Mandatory Document");
        req.setFailedRequirement("Policy Schedule Document");
        req.setReason("Insurer issuing formal policy schedule within 48 hours");
        req.setComments("Dual exception test");
        req.setExceptions(List.of(
                Map.of("exceptionType", "Missing Mandatory Document", "failedRequirement", "Policy Schedule Document", "collateralId", colEast.getId()),
                Map.of("exceptionType", "Underinsured Collateral", "failedRequirement", "Insurable Value Coverage Adequacy", "collateralId", colEast.getId())
        ));

        Map<String, Object> resp = cimsService.submitEntryTimeException(req, makerEast.getUsername());
        assertEquals(Boolean.TRUE, resp.get("success"));
        assertEquals(colEast.getId(), resp.get("collateralId"));
        assertEquals(2, ((Number) resp.get("exceptionCount")).intValue());

        @SuppressWarnings("unchecked")
        List<String> exceptionIds = (List<String>) resp.get("exceptionIds");
        assertEquals(2, exceptionIds.size());
        for (String excId : exceptionIds) {
            CimsException saved = cimsExceptionRepository.findById(excId).orElseThrow();
            assertEquals(colEast.getId(), saved.getCollateralId(), "Each created exception must retain the selected collateralId");
        }
    }

    @Test
    @DisplayName("#11: Branch-Wise (RPT-12) & RM-Wise (RPT-13) compliance reports attribute correctly and enforce scope")
    void testBranchAndRmComplianceReports() {
        LoanCollateralLink link = new LoanCollateralLink();
        link.setId("LNK-RM-" + tag);
        link.setCollateralId(colEast.getId());
        link.setLoanAccountId(loanEast1.getId());
        link.setFacilityId(loanEast1.getId());
        link.setLinkageType("Primary");
        link.setAllocatedAmount(2_000_000.0);
        link.setStatus("Authorized");
        linkRepository.save(link);

        // HO view sees Bole Branch and Kirkos Branch
        actAs(hoAdmin);
        List<Map<String, Object>> rpt12Ho = reportExecutionService.generateReportData("RPT-12", "All", "All");
        assertTrue(rpt12Ho.stream().anyMatch(r -> ("Bole Branch " + tag).equals(r.get("Branch"))));

        // RM view attributes colEast specifically to rmEast.getUsername() and excludes Kirkos Branch
        actAs(rmEast);
        List<Map<String, Object>> rpt13Branch = reportExecutionService.generateReportData("RPT-13", "All", "All", rmEast.getUsername(), null, null, "All");
        assertTrue(rpt13Branch.stream().anyMatch(r -> rmEast.getUsername().equals(r.get("RmUsername"))));
        assertTrue(rpt13Branch.stream().noneMatch(r -> String.valueOf(r.get("Branch")).contains("Kirkos Branch " + tag)));
    }

    @Test
    @DisplayName("#12: Security ranking supports 1st-degree and 2nd-degree collateral maintenance with validation")
    void testSecurityRankFirstAndSecondDegreeMaintenance() {
        actAs(makerEast);

        // Changing to 2nd-degree without first-degree prior charge info must fail
        Map<String, Object> invalidSecondDegree = Map.of("collateralRank", "2nd");
        assertThrows(IllegalArgumentException.class, () ->
                cimsService.requestCollateralMaintenance(colEast.getId(), invalidSecondDegree, makerEast.getUsername()));

        // Providing complete 1st-degree prior charge details succeeds and applies after checker approval
        Map<String, Object> validSecondDegree = Map.of(
                "collateralRank", "2nd",
                "firstDegreeHolderName", "Commercial Bank of Ethiopia",
                "firstDegreeFacilityRef", "CBE-1ST-009",
                "firstDegreeOutstandingBalance", 2_500_000.0
        );
        WorkflowTask task = cimsService.requestCollateralMaintenance(colEast.getId(), validSecondDegree, makerEast.getUsername());
        actAs(rmEast);
        workflowExecutionService.approveWorkflowTask(task.getId(), rmEast.getUsername(), "RM", "Approved 2nd-degree charge");

        Collateral updated = collateralRepository.findById(colEast.getId()).orElseThrow();
        assertEquals("2nd", updated.getCollateralRank());
        assertEquals("Commercial Bank of Ethiopia", updated.getFirstDegreeHolderName());

        // West collateral remains unaffected as 1st-degree
        Collateral untouched = collateralRepository.findById(colWest.getId()).orElseThrow();
        assertEquals("1st", untouched.getCollateralRank());
    }

    private CollateralOwner makeOwner(String name, double percentage) {
        CollateralOwner o = new CollateralOwner();
        o.setId("own-" + UUID.randomUUID().toString().substring(0, 8));
        o.setName(name);
        o.setOwnerType("Individual");
        o.setPercentage(percentage);
        o.setStatus("Active");
        return o;
    }
}
