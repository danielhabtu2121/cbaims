package com.bank.cims;

import com.bank.cims.dto.DashboardChartDataDto;
import com.bank.cims.dto.DashboardPortfolioRowDto;
import com.bank.cims.dto.DashboardSummaryDto;
import com.bank.cims.model.Branch;
import com.bank.cims.model.Collateral;
import com.bank.cims.model.OrganizationalUnit;
import com.bank.cims.model.User;
import com.bank.cims.repository.BranchRepository;
import com.bank.cims.repository.CollateralRepository;
import com.bank.cims.repository.OrganizationalUnitRepository;
import com.bank.cims.repository.UserRepository;
import com.bank.cims.service.DashboardService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
public class DashboardAuthorizationIntegrationTest {

    @Autowired
    private DashboardService dashboardService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private BranchRepository branchRepository;

    @Autowired
    private OrganizationalUnitRepository organizationalUnitRepository;

    @Autowired
    private CollateralRepository collateralRepository;

    @BeforeEach
    void setupScopeFixtures() {
        OrganizationalUnit eastDist = organizationalUnitRepository.findById("org-dist-aa-east").orElseGet(OrganizationalUnit::new);
        eastDist.setId("org-dist-aa-east");
        eastDist.setCode("DIST-AA-EAST");
        eastDist.setName("Addis Ababa East District");
        eastDist.setUnitType("DISTRICT");
        eastDist.setParentId("org-ho");
        eastDist.setActive(true);
        organizationalUnitRepository.save(eastDist);

        Branch bole = branchRepository.findById("brn-bole").orElseGet(Branch::new);
        bole.setId("brn-bole");
        bole.setCode("BR-BOLE");
        bole.setName("Bole Special Branch");
        bole.setType("Branch");
        bole.setParentDistrictId("org-dist-aa-east");
        bole.setCanonicalDistrictId("org-dist-aa-east");
        bole.setActive(true);
        branchRepository.save(bole);

        seedAuthUser("usr-exec", "exec_user", "EXEC", "Head Office", null, "Corporate Banking",
                "[\"Corporate Banking\",\"Retail Banking\",\"MSME Banking\",\"Interest-Free Banking (IFB)\"]");
        seedAuthUser("usr-hodept", "hodept_user", "HODEPT", "Head Office", null, "Corporate Banking",
                "[\"Corporate Banking\"]");
        seedAuthUser("usr-distdir", "distdir_user", "DISTDIR", "Head Office", "Addis Ababa East District", "Corporate Banking",
                "[\"Corporate Banking\",\"Retail Banking\"]");
        seedAuthUser("usr-brmgr", "brmgr_user", "BRMGR", "Bole Special Branch", "Addis Ababa East District", "Corporate Banking",
                "[\"Corporate Banking\"]");

        Collateral col = new Collateral();
        col.setId("col-dash-auth-1");
        col.setCode("COL-DA-01");
        col.setDescription("Dashboard Scope Collateral");
        col.setBranch("Bole Special Branch");
        col.setDistrict("Addis Ababa East District");
        col.setOwningSegment("Corporate Banking");
        col.setCategory("Immovable Properties");
        col.setType("Commercial Building");
        col.setValuationAmount(5_000_000.0);
        col.setStatus("Active");
        collateralRepository.save(col);
    }

    private void seedAuthUser(String id, String username, String role, String branch, String district, String segment, String segmentIds) {
        User u = userRepository.findById(id).orElseGet(User::new);
        u.setId(id);
        u.setUsername(username);
        u.setPassword("password123");
        u.setFullName(username);
        u.setRole(role);
        u.setBranch(branch);
        u.setDistrict(district);
        if (district != null) u.setDistrictId("org-dist-aa-east");
        u.setSegment(segment);
        u.setSegmentIds(segmentIds);
        u.setActive(true);
        userRepository.save(u);
    }

    @Test
    public void testExecutiveHasBankWideScope() {
        DashboardService.ResolvedScope scope = dashboardService.resolveUserScope("usr-exec", null, null, null);
        assertEquals("BANK_WIDE", scope.scopeLevel);
        assertFalse(scope.lockedSegment);
        assertFalse(scope.lockedDistrict);
        assertFalse(scope.lockedBranch);

        DashboardSummaryDto summary = dashboardService.getSummary("usr-exec", null, null, null, null, null, null);
        assertNotNull(summary);
        assertNotNull(summary.getTotalOutstandingExposure());
        assertNotNull(summary.getTotalInsuranceGap());
        assertTrue(summary.getInsuranceCoveragePct() >= 0);
    }

    @Test
    public void testHeadOfficeDepartmentIsLockedToAssignedSegment() {
        // HODEPT user assigned to Corporate Banking cannot override to Retail Banking
        assertThrows(IllegalArgumentException.class, () ->
                dashboardService.resolveUserScope("usr-hodept", "Retail Banking", null, null)
        );

        DashboardService.ResolvedScope scope = dashboardService.resolveUserScope("usr-hodept", null, null, null);
        assertEquals("SEGMENT", scope.scopeLevel);
        assertTrue(scope.lockedSegment);
        assertEquals("Corporate Banking", scope.effectiveSegment);

        DashboardSummaryDto summary = dashboardService.getSummary("usr-hodept", null, null, null, null, null, null);
        assertEquals("Corporate Banking", summary.getScopeBanner().getSegment());
    }

    @Test
    public void testDistrictDirectorIsLockedToDistrict() {
        OrganizationalUnit westDist = organizationalUnitRepository.findById("org-dist-aa-west").orElseGet(OrganizationalUnit::new);
        westDist.setId("org-dist-aa-west");
        westDist.setCode("DIST-AA-WEST");
        westDist.setName("Addis Ababa – West");
        westDist.setUnitType("DISTRICT");
        westDist.setParentId("org-ho");
        westDist.setActive(true);
        organizationalUnitRepository.save(westDist);
        dashboardService.invalidateCache();

        // Requesting another district by display name or canonical ID must still be rejected.
        assertThrows(IllegalArgumentException.class, () ->
                dashboardService.resolveUserScope("usr-distdir", null, "Hawassa District", null)
        );
        assertThrows(IllegalArgumentException.class, () ->
                dashboardService.resolveUserScope("usr-distdir", null, "org-dist-aa-west", null)
        );

        // Requesting assigned district by canonical ID or en-dash/hyphen variant must succeed.
        DashboardService.ResolvedScope byId = dashboardService.resolveUserScope("usr-distdir", null, "org-dist-aa-east", null);
        assertEquals("DISTRICT", byId.scopeLevel);
        assertTrue(byId.lockedDistrict);
        assertEquals("Addis Ababa East District", byId.effectiveDistrict);

        DashboardService.ResolvedScope scope = dashboardService.resolveUserScope("usr-distdir", null, null, null);
        assertEquals("DISTRICT", scope.scopeLevel);
        assertTrue(scope.lockedDistrict);
        assertEquals("Addis Ababa East District", scope.effectiveDistrict);

        // En-dash display name matching (e.g. 'Addis Ababa – East' vs 'org-dist-aa-east').
        OrganizationalUnit east = organizationalUnitRepository.findById("org-dist-aa-east").orElseThrow();
        east.setName("Addis Ababa – East");
        organizationalUnitRepository.save(east);
        User distDir = userRepository.findById("usr-distdir").orElseThrow();
        distDir.setDistrict("Addis Ababa – East");
        userRepository.save(distDir);
        dashboardService.invalidateCache();
        DashboardService.ResolvedScope byDisplay = dashboardService.resolveUserScope("usr-distdir", null, "org-dist-aa-east", null);
        assertEquals("DISTRICT", byDisplay.scopeLevel);
        assertTrue(byDisplay.lockedDistrict);
        assertEquals("Addis Ababa – East", byDisplay.effectiveDistrict);
    }

    @Test
    public void testBranchManagerIsLockedToBranch() {
        assertThrows(IllegalArgumentException.class, () ->
                dashboardService.resolveUserScope("usr-brmgr", null, null, "Merkato Branch")
        );

        DashboardService.ResolvedScope scope = dashboardService.resolveUserScope("usr-brmgr", null, null, null);
        assertEquals("BRANCH", scope.scopeLevel);
        assertTrue(scope.lockedBranch);
        assertEquals("Bole Special Branch", scope.effectiveBranch);
    }

    @Test
    public void testInsuranceGapCalculationIntegrity() {
        DashboardSummaryDto summary = dashboardService.getSummary("usr-exec", null, null, null, null, null, null);
        assertNotNull(summary);
        // Required Insurance >= Net Security or Market Value
        assertTrue(summary.getTotalInsuranceRequired().compareTo(BigDecimal.ZERO) >= 0);
        // Insurance Gap = Required - Valid Active (floored at 0)
        assertTrue(summary.getTotalInsuranceGap().compareTo(BigDecimal.ZERO) >= 0);
    }

    @Test
    public void testZeroFabricatedHistoricalData() {
        DashboardChartDataDto charts = dashboardService.getCharts("usr-exec", null, null, null, null, null, null);
        assertNotNull(charts);
        assertTrue(charts.getHistoricalSnapshots().isEmpty());
        assertNotNull(charts.getHistoricalDataMessage());
        assertTrue(charts.getHistoricalDataMessage().contains("Historical data not yet available"));
    }

    @Test
    public void testUniversalPortfolioRows() {
        List<DashboardPortfolioRowDto> portfolio = dashboardService.getPortfolio("usr-exec", null, null, null, null, null, null);
        assertNotNull(portfolio);
        assertFalse(portfolio.isEmpty());
        for (DashboardPortfolioRowDto row : portfolio) {
            assertNotNull(row.getCollateralCode());
            assertNotNull(row.getInsuranceRequired());
            assertNotNull(row.getInsuranceGap());
            assertTrue(row.getCoveragePct() >= 0.0);
        }
    }
}
