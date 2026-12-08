package com.bank.cims;

import com.bank.cims.dto.CollateralCandidateDto;
import com.bank.cims.dto.FacilityCandidateDto;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.CollateralFacilityRelationshipService;
import com.bank.cims.service.DashboardService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest
@Transactional
public class CollateralRelationshipScopeAndCapacityTest {

    @Autowired
    private CollateralFacilityRelationshipService relationshipService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private BranchRepository branchRepository;

    @Autowired
    private OrganizationalUnitRepository organizationalUnitRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private CollateralRepository collateralRepository;

    @Autowired
    private LoanAccountRepository loanAccountRepository;

    @Autowired
    private LoanCollateralLinkRepository linkRepository;

    @Autowired
    private CollateralOwnerRepository collateralOwnerRepository;

    @Autowired
    private com.bank.cims.service.ValidationService validationService;

    @Autowired
    private DashboardService dashboardService;

    private String uid;
    private Customer corpCustA;
    private Customer thirdPartyCustB;
    private Collateral colEastCorp;
    private Collateral colWestCorp;
    private Collateral colEastRetail;
    private LoanAccount facEastCorp;
    private LoanAccount facEast2Corp;
    private LoanAccount facWestCorp;
    private LoanAccount facEastRetail;
    private LoanAccount facEastThirdPartyCorp;

    @BeforeEach
    void setUpFixtures() {
        uid = UUID.randomUUID().toString().substring(0, 6);

        seedDistrict("org-dist-rel-east-" + uid, "DIST-REL-E-" + uid, "Rel East District " + uid);
        seedDistrict("org-dist-rel-west-" + uid, "DIST-REL-W-" + uid, "Rel West District " + uid);

        String brEast1 = "Rel East Branch A " + uid;
        String brEast2 = "Rel East Branch B " + uid;
        String brWest1 = "Rel West Branch C " + uid;

        seedBranch("brn-rel-e1-" + uid, "BR-RE1-" + uid, brEast1, "org-dist-rel-east-" + uid);
        seedBranch("brn-rel-e2-" + uid, "BR-RE2-" + uid, brEast2, "org-dist-rel-east-" + uid);
        seedBranch("brn-rel-w1-" + uid, "BR-RW1-" + uid, brWest1, "org-dist-rel-west-" + uid);
        ReflectionTestUtils.setField(dashboardService, "orgCacheLoadedAtMs", 0L);

        seedUser("usr-rm-" + uid, "RO", brEast1, "Rel East District " + uid, "Corporate Banking", "[\"Corporate Banking\",\"Retail Banking\"]");
        seedUser("usr-srmgmt-" + uid, "SRMGMT", brEast1, "Rel East District " + uid, "Corporate Banking", "[\"Corporate Banking\"]");
        seedUser("usr-hodept-" + uid, "HODEPT", "Head Office", null, "Corporate Banking", "[\"Corporate Banking\"]");
        seedUser("usr-exec-" + uid, "EXEC", "Head Office", null, "Corporate Banking", "[\"Corporate Banking\",\"Retail Banking\"]");

        corpCustA = seedCustomer("cust-rel-a-" + uid, "CIF-RA-" + uid, "Borrower Corp A", "Corporate Banking");
        thirdPartyCustB = seedCustomer("cust-rel-b-" + uid, "CIF-RB-" + uid, "Third Party Corp B", "Corporate Banking");
        Customer retailCustC = seedCustomer("cust-rel-c-" + uid, "CIF-RC-" + uid, "Retail Customer C", "Retail Banking");

        colEastCorp = seedCollateral("col-e-corp-" + uid, "COL-EC-" + uid, corpCustA.getId(), brEast1, "Corporate Banking", 10_000_000.0, 20.0, "Active");
        colWestCorp = seedCollateral("col-w-corp-" + uid, "COL-WC-" + uid, corpCustA.getId(), brWest1, "Corporate Banking", 10_000_000.0, 20.0, "Active");
        colEastRetail = seedCollateral("col-e-ret-" + uid, "COL-ER-" + uid, retailCustC.getId(), brEast1, "Retail Banking", 10_000_000.0, 20.0, "Active");

        facEastCorp = seedFacility("fac-e1-corp-" + uid, "LN-E1C-" + uid, corpCustA.getId(), brEast1, "Corporate Banking", 4_000_000.0);
        facEast2Corp = seedFacility("fac-e2-corp-" + uid, "LN-E2C-" + uid, corpCustA.getId(), brEast2, "Corporate Banking", 3_000_000.0);
        facWestCorp = seedFacility("fac-w1-corp-" + uid, "LN-W1C-" + uid, corpCustA.getId(), brWest1, "Corporate Banking", 3_000_000.0);
        facEastRetail = seedFacility("fac-e1-ret-" + uid, "LN-E1R-" + uid, retailCustC.getId(), brEast1, "Retail Banking", 2_000_000.0);
        facEastThirdPartyCorp = seedFacility("fac-e1-tp-" + uid, "LN-E1TP-" + uid, thirdPartyCustB.getId(), brEast1, "Corporate Banking", 2_500_000.0);
    }

    @Test
    @DisplayName("RO/RM is branch-locked for both candidate facilities and candidate collaterals while preserving same-branch third-party pledge")
    void roRmBranchScopeAndThirdPartyPreserved() {
        List<FacilityCandidateDto> facCandidates = relationshipService.getCandidateFacilitiesForCollateral(
                colEastCorp.getId(), null, "usr-rm-" + uid);
        List<String> facIds = facCandidates.stream().map(FacilityCandidateDto::getId).toList();

        assertTrue(facIds.contains(facEastCorp.getId()), "Same-branch borrower loan must be visible to RO/RM");
        assertTrue(facIds.contains(facEastThirdPartyCorp.getId()), "Same-branch third-party loan must remain visible");
        assertFalse(facIds.contains(facEast2Corp.getId()), "Other branch in same district must NOT be visible to RO/RM");
        assertFalse(facIds.contains(facWestCorp.getId()), "Other district branch must NOT be visible to RO/RM");

        FacilityCandidateDto tpDto = facCandidates.stream()
                .filter(f -> f.getId().equals(facEastThirdPartyCorp.getId()))
                .findFirst().orElseThrow();
        assertTrue(tpDto.isThirdParty());
        assertEquals("REQUIRES_THIRD_PARTY_INFO", tpDto.getCandidateStatus());

        List<CollateralCandidateDto> colCandidates = relationshipService.getEligibleCollateralsForFacility(
                facEastCorp.getId(), "usr-rm-" + uid);
        List<String> colIds = colCandidates.stream().map(CollateralCandidateDto::getId).toList();
        assertTrue(colIds.contains(colEastCorp.getId()));
        assertFalse(colIds.contains(colWestCorp.getId()), "Cross-branch collateral must NOT be exposed to RO/RM");
    }

    @Test
    @DisplayName("SRMGMT enforces district-level branch set and single-segment restriction")
    void srmgmtDistrictAndSegmentRestrictionsEnforced() {
        List<FacilityCandidateDto> facCandidates = relationshipService.getCandidateFacilitiesForCollateral(
                colEastCorp.getId(), null, "usr-srmgmt-" + uid);
        List<String> facIds = facCandidates.stream().map(FacilityCandidateDto::getId).toList();

        assertTrue(facIds.contains(facEastCorp.getId()));
        assertTrue(facIds.contains(facEast2Corp.getId()), "SRMGMT should see sibling branch in authorized district");
        assertFalse(facIds.contains(facWestCorp.getId()), "SRMGMT must NOT see facilities outside authorized district");
        assertFalse(facIds.contains(facEastRetail.getId()), "Single-segment SRMGMT must NOT see Retail facility");

        List<CollateralCandidateDto> colCandidates = relationshipService.getEligibleCollateralsForFacility(
                facEastCorp.getId(), "usr-srmgmt-" + uid);
        List<String> colIds = colCandidates.stream().map(CollateralCandidateDto::getId).toList();
        assertTrue(colIds.contains(colEastCorp.getId()));
        assertFalse(colIds.contains(colWestCorp.getId()));
        assertFalse(colIds.contains(colEastRetail.getId()));
    }

    @Test
    @DisplayName("HODEPT segment restriction enforces segment isolation across branches")
    void hodeptSegmentIsolationEnforced() {
        List<FacilityCandidateDto> facCandidates = relationshipService.getCandidateFacilitiesForCollateral(
                colEastCorp.getId(), null, "usr-hodept-" + uid);
        List<String> facIds = facCandidates.stream().map(FacilityCandidateDto::getId).toList();

        assertTrue(facIds.contains(facEastCorp.getId()));
        assertTrue(facIds.contains(facWestCorp.getId()), "HODEPT sees authorized Corporate segment across branches");
        assertFalse(facIds.contains(facEastRetail.getId()), "HODEPT must NOT see Retail Banking loans");

        List<CollateralCandidateDto> colCandidates = relationshipService.getEligibleCollateralsForFacility(
                facWestCorp.getId(), "usr-hodept-" + uid);
        List<String> colIds = colCandidates.stream().map(CollateralCandidateDto::getId).toList();
        assertTrue(colIds.contains(colEastCorp.getId()));
        assertTrue(colIds.contains(colWestCorp.getId()));
        assertFalse(colIds.contains(colEastRetail.getId()), "HODEPT must NOT see Retail Banking collaterals");
    }

    @Test
    @DisplayName("Empty or null allowedBranches without explicit authorization fails closed and is never unrestricted")
    void emptyOrNullAllowedBranchesFailsClosed() {
        DashboardService mockDashboard = mock(DashboardService.class);
        DashboardService.ResolvedScope restrictedEmpty = new DashboardService.ResolvedScope();
        restrictedEmpty.isBankWide = false;
        restrictedEmpty.scopeLevel = "CUSTOM_RESTRICTED";
        restrictedEmpty.lockedBranch = false;
        restrictedEmpty.lockedDistrict = false;
        restrictedEmpty.lockedSegment = false;
        restrictedEmpty.allowedBranches = Collections.emptyList();

        when(mockDashboard.resolveUserScope(eq("EMPTY_BRANCH_USER"), any(), any(), any()))
                .thenReturn(restrictedEmpty);

        CollateralFacilityRelationshipService isolatedService = new CollateralFacilityRelationshipService();
        ReflectionTestUtils.setField(isolatedService, "loanAccountRepository", loanAccountRepository);
        ReflectionTestUtils.setField(isolatedService, "collateralRepository", collateralRepository);
        ReflectionTestUtils.setField(isolatedService, "loanCollateralLinkRepository", linkRepository);
        ReflectionTestUtils.setField(isolatedService, "customerRepository", customerRepository);
        ReflectionTestUtils.setField(isolatedService, "collateralOwnerRepository", collateralOwnerRepository);
        ReflectionTestUtils.setField(isolatedService, "validationService", validationService);
        ReflectionTestUtils.setField(isolatedService, "dashboardService", mockDashboard);

        List<FacilityCandidateDto> facs = isolatedService.getCandidateFacilitiesForCollateral(
                colEastCorp.getId(), null, "EMPTY_BRANCH_USER");
        assertTrue(facs.isEmpty(), "Non-bank-wide scope with empty allowedBranches must fail closed");

        List<CollateralCandidateDto> cols = isolatedService.getEligibleCollateralsForFacility(
                facEastCorp.getId(), "EMPTY_BRANCH_USER");
        // colEastCorp belongs to borrower so findByCustomerIdIn returns it, but scope check marks it INELIGIBLE_STATUS / skips?
        // In getEligibleCollateralsForFacility, out-of-scope collaterals are marked eligible=false (INELIGIBLE_STATUS)
        assertTrue(cols.stream().noneMatch(CollateralCandidateDto::isEligible),
                "Non-bank-wide scope with empty allowedBranches must not expose eligible collaterals");
    }

    @Test
    @DisplayName("Live remaining-capacity sums active + pending links, ignores ended links, and flags Capacity Reached")
    void liveRemainingCapacityWithActivePendingAndFullyAllocatedCollateral() {
        // colEastCorp has MV 10M, haircut 20% -> NSV = 8,000,000. Keep entity currentAllocation stale at 0.
        linkRepository.save(createLink("lnk-act-" + uid, facEast2Corp.getId(), colEastCorp.getId(), 3_000_000.0, "Active"));
        linkRepository.save(createLink("lnk-pnd-" + uid, facWestCorp.getId(), colEastCorp.getId(), 2_000_000.0, "Pending Approval"));
        linkRepository.save(createLink("lnk-end-" + uid, facEastRetail.getId(), colEastCorp.getId(), 5_000_000.0, "Ended"));

        List<CollateralCandidateDto> partialCandidates = relationshipService.getEligibleCollateralsForFacility(
                facEastCorp.getId(), "usr-exec-" + uid);
        CollateralCandidateDto partialDto = partialCandidates.stream()
                .filter(c -> c.getId().equals(colEastCorp.getId()))
                .findFirst().orElseThrow();

        assertEquals(5_000_000.0, partialDto.getCurrentAllocation(), 0.01);
        assertEquals(3_000_000.0, partialDto.getAvailableCapacity(), 0.01);
        assertEquals(62.5, partialDto.getUtilizationPct(), 0.01);
        assertEquals(2, partialDto.getLinkedFacilityCount());
        assertTrue(partialDto.isEligible());

        // Allocate remaining 3M to saturate 100% NSV (8M total)
        linkRepository.save(createLink("lnk-full-" + uid, facEastThirdPartyCorp.getId(), colEastCorp.getId(), 3_000_000.0, "Pending Approval"));

        List<CollateralCandidateDto> fullCandidates = relationshipService.getEligibleCollateralsForFacility(
                facEastCorp.getId(), "usr-exec-" + uid);
        CollateralCandidateDto fullDto = fullCandidates.stream()
                .filter(c -> c.getId().equals(colEastCorp.getId()))
                .findFirst().orElseThrow();

        assertEquals(8_000_000.0, fullDto.getCurrentAllocation(), 0.01);
        assertEquals(0.0, fullDto.getAvailableCapacity(), 0.01);
        assertFalse(fullDto.isEligible());
        assertEquals("CAPACITY_EXCEEDED", fullDto.getCandidateStatus());

        List<FacilityCandidateDto> fullColFacCandidates = relationshipService.getCandidateFacilitiesForCollateral(
                colEastCorp.getId(), null, "usr-exec-" + uid);
        FacilityCandidateDto facDto = fullColFacCandidates.stream()
                .filter(f -> f.getId().equals(facEastCorp.getId()))
                .findFirst().orElseThrow();
        assertFalse(facDto.isEligible());
        assertEquals("CAPACITY_EXCEEDED", facDto.getCandidateStatus());
    }

    private void seedDistrict(String id, String code, String name) {
        OrganizationalUnit dist = organizationalUnitRepository.findById(id).orElseGet(OrganizationalUnit::new);
        dist.setId(id);
        dist.setCode(code);
        dist.setName(name);
        dist.setUnitType("DISTRICT");
        dist.setActive(true);
        organizationalUnitRepository.save(dist);
    }

    private void seedBranch(String id, String code, String name, String districtId) {
        Branch b = branchRepository.findById(id).orElseGet(Branch::new);
        b.setId(id);
        b.setCode(code);
        b.setName(name);
        b.setType("Branch");
        b.setParentDistrictId(districtId);
        b.setCanonicalDistrictId(districtId);
        b.setActive(true);
        branchRepository.save(b);
    }

    private void seedUser(String username, String role, String branch, String district, String segment, String segmentIds) {
        User u = new User();
        u.setId(username);
        u.setUsername(username);
        u.setPassword("pass123");
        u.setFullName(username);
        u.setRole(role);
        u.setBranch(branch);
        u.setDistrict(district);
        u.setSegment(segment);
        u.setSegmentIds(segmentIds);
        u.setActive(true);
        userRepository.save(u);
    }

    private Customer seedCustomer(String id, String cif, String name, String segment) {
        Customer c = new Customer();
        c.setId(id);
        c.setCif(cif);
        c.setName(name);
        c.setSegment(segment);
        c.setCustomerType("Corporate");
        c.setStatus("Active");
        return customerRepository.save(c);
    }

    private Collateral seedCollateral(String id, String code, String customerId, String branch, String segment,
                                      double val, double haircut, String status) {
        Collateral c = new Collateral();
        c.setId(id);
        c.setCode(code);
        c.setCustomerId(customerId);
        c.setBranch(branch);
        c.setOwningSegment(segment);
        c.setCategory("Immovable Properties");
        c.setType("Commercial Building");
        c.setValuationAmount(val);
        c.setHaircut(haircut);
        c.setNsv(val * (1.0 - haircut / 100.0));
        c.setCurrentAllocation(0.0);
        c.setStatus(status);
        return collateralRepository.save(c);
    }

    private LoanAccount seedFacility(String id, String ref, String customerId, String branch, String segment, double outstanding) {
        LoanAccount f = new LoanAccount();
        f.setId(id);
        f.setLoanReference(ref);
        f.setLineCode("FAC-" + ref);
        f.setCustomerId(customerId);
        f.setBranch(branch);
        f.setSegment(segment);
        f.setFacilityType("Term Loan");
        f.setApprovedLimit(outstanding * 1.2);
        f.setOutstandingBalance(outstanding);
        f.setStatus("Active");
        return loanAccountRepository.save(f);
    }

    private LoanCollateralLink createLink(String id, String loanId, String colId, double amount, String status) {
        LoanCollateralLink link = new LoanCollateralLink();
        link.setId(id);
        link.setLoanAccountId(loanId);
        link.setFacilityId(loanId);
        link.setCollateralId(colId);
        link.setAllocatedAmount(amount);
        link.setStatus(status);
        link.setRelationshipStatus(status);
        return link;
    }
}
