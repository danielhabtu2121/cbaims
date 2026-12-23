package com.bank.cims;

import com.bank.cims.controller.CimsController;
import com.bank.cims.dto.DashboardSummaryDto;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.AuthorizationScopeService;
import com.bank.cims.service.CimsService;
import com.bank.cims.service.DashboardService;
import com.bank.cims.service.WorkflowAuthorizationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
public class ProcessingCenterScopingIntegrationTest {

    @Autowired private CimsController cimsController;
    @Autowired private CimsService cimsService;
    @Autowired private DashboardService dashboardService;
    @Autowired private AuthorizationScopeService authorizationScopeService;
    @Autowired private WorkflowAuthorizationService workflowAuthorizationService;

    @Autowired private UserRepository userRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private OrganizationalUnitRepository organizationalUnitRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private LoanAccountRepository loanAccountRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private LoanCollateralLinkRepository loanCollateralLinkRepository;

    private User dmtsRo;
    private User dmtsRm;
    private User dmtsDir;
    private User mfgRm;
    private User corpCenterRo;
    private User ifbCorpRo;
    private User ifbCorpDir;
    private User amoudiRetailBrmgr;
    private User execUser;

    @BeforeEach
    void setUp() {
        dashboardService.invalidateCache();

        OrganizationalUnit corpCenterUnit = organizationalUnitRepository.findById("org-corp-center").orElseGet(OrganizationalUnit::new);
        corpCenterUnit.setId("org-corp-center");
        corpCenterUnit.setCode("CORP-CENTER");
        corpCenterUnit.setName("Corporate Center");
        corpCenterUnit.setUnitType("DISTRICT");
        corpCenterUnit.setParentId("org-ho");
        corpCenterUnit.setActive(true);
        organizationalUnitRepository.save(corpCenterUnit);

        Branch amoudi = branchRepository.findById("CBS-444").orElseGet(Branch::new);
        amoudi.setId("CBS-444");
        amoudi.setCode("CBS-444");
        amoudi.setCbsBranchCode("444");
        amoudi.setName("Amoudi Branch");
        amoudi.setType("Branch");
        amoudi.setParentDistrictId("org-corp-center");
        amoudi.setCanonicalDistrictId("org-corp-center");
        amoudi.setActive(true);
        branchRepository.save(amoudi);

        // Users
        dmtsRo = seedUser("pc-dmts-ro", "pc_dmts_ro", "RO", "Head Office", null, "Corporate Banking", "CONVENTIONAL", "DMTS");
        dmtsRm = seedUser("pc-dmts-rm", "pc_dmts_rm", "RM", "Head Office", null, "Corporate Banking", "CONVENTIONAL", "DMTS");
        dmtsDir = seedUser("pc-dmts-dir", "pc_dmts_dir", "DISTDIR", "Head Office", null, "Corporate Banking", "CONVENTIONAL", "DMTS");
        mfgRm = seedUser("pc-mfg-rm", "pc_mfg_rm", "RM", "Head Office", null, "Corporate Banking", "CONVENTIONAL", "MFG_AGR");
        corpCenterRo = seedUser("pc-cc-ro", "pc_cc_ro", "RO", "Amoudi Branch", null, "Corporate Banking", "CONVENTIONAL", "CORPORATE_CENTER");
        ifbCorpRo = seedUser("pc-ifbc-ro", "pc_ifbc_ro", "RO", "Head Office", null, "Corporate Banking", "IFB", "IFB_CORPORATE");
        ifbCorpDir = seedUser("pc-ifbc-dir", "pc_ifbc_dir", "DISTDIR", "Head Office", null, "Corporate Banking", "IFB", "IFB_CORPORATE");
        amoudiRetailBrmgr = seedUser("pc-amoudi-brmgr", "pc_amoudi_brmgr", "BRMGR", "Amoudi Branch", "Corporate Center", "Retail Banking", "CONVENTIONAL", null);
        execUser = seedUser("pc-exec", "pc_exec", "EXEC", "Head Office", null, "Corporate Banking", "ALL", null);

        // Customers
        seedCustomer("PC-CUST-DMTS", "PC-CIF-DMTS", "DMTS Trading PLC", "Corporate Banking", "Head Office", "CONVENTIONAL");
        seedCustomer("PC-CUST-MULTI", "PC-CIF-MULTI", "Multi-Sector Conglomerate", "Corporate Banking", "Head Office", "CONVENTIONAL");
        seedCustomer("PC-CUST-MFG", "PC-CIF-MFG", "MFG Factory PLC", "Corporate Banking", "Head Office", "CONVENTIONAL");
        seedCustomer("PC-CUST-CC", "PC-CIF-CC", "Corp Center Client", "Corporate Banking", "Amoudi Branch", "CONVENTIONAL");
        seedCustomer("PC-CUST-RETAIL", "PC-CIF-RETAIL", "Amoudi Retail Client", "Retail Banking", "Amoudi Branch", "CONVENTIONAL");
        seedCustomer("PC-CUST-IFBC", "PC-CIF-IFBC", "IFB Corporate Client", "Corporate Banking", "Head Office", "IFB");
        seedCustomer("PC-CUST-IFBR", "PC-CIF-IFBR", "IFB Retail Client", "Retail Banking", "Amoudi Branch", "IFB");
        seedCustomer("PC-CUST-NOLOAN", "PC-CIF-NOLOAN", "No Loan Corporate Prospect", "Corporate Banking", "Head Office", "CONVENTIONAL");

        // Loans
        seedLoan("PC-LOAN-DMTS", "PC-CUST-DMTS", "Corporate Banking", "Head Office", "CONVENTIONAL", "DMTS");
        seedLoan("PC-LOAN-MULTI-DMTS", "PC-CUST-MULTI", "Corporate Banking", "Head Office", "CONVENTIONAL", "DMTS");
        seedLoan("PC-LOAN-MULTI-MFG", "PC-CUST-MULTI", "Corporate Banking", "Head Office", "CONVENTIONAL", "MFG_AGR");
        seedLoan("PC-LOAN-MFG", "PC-CUST-MFG", "Corporate Banking", "Head Office", "CONVENTIONAL", "MFG_AGR");
        seedLoan("PC-LOAN-CC", "PC-CUST-CC", "Corporate Banking", "Amoudi Branch", "CONVENTIONAL", "CORPORATE_CENTER");
        seedLoan("PC-LOAN-RETAIL", "PC-CUST-RETAIL", "Retail Banking", "Amoudi Branch", "CONVENTIONAL", null);
        seedLoan("PC-LOAN-IFBC", "PC-CUST-IFBC", "Corporate Banking", "Head Office", "IFB", "IFB_CORPORATE");
        seedLoan("PC-LOAN-IFBR", "PC-CUST-IFBR", "Retail Banking", "Amoudi Branch", "IFB", null);

        // Collaterals (including one untagged collateral linked to a DMTS loan)
        seedCollateral("PC-COL-DMTS", "PC-COL-DMTS", "PC-CUST-DMTS", "Corporate Banking", "Head Office", "CONVENTIONAL", "DMTS");
        seedCollateral("PC-COL-DMTS-LINKED", "PC-COL-DMTS-LINKED", "PC-CUST-MULTI", "Corporate Banking", "Head Office", "CONVENTIONAL", null);
        seedCollateral("PC-COL-MFG", "PC-COL-MFG", "PC-CUST-MFG", "Corporate Banking", "Head Office", "CONVENTIONAL", "MFG_AGR");
        seedCollateral("PC-COL-CC", "PC-COL-CC", "PC-CUST-CC", "Corporate Banking", "Amoudi Branch", "CONVENTIONAL", "CORPORATE_CENTER");
        seedCollateral("PC-COL-RETAIL", "PC-COL-RETAIL", "PC-CUST-RETAIL", "Retail Banking", "Amoudi Branch", "CONVENTIONAL", null);
        seedCollateral("PC-COL-IFBC", "PC-COL-IFBC", "PC-CUST-IFBC", "Corporate Banking", "Head Office", "IFB", "IFB_CORPORATE");

        // Links
        seedLink("PC-LNK-DMTS", "PC-LOAN-DMTS", "PC-COL-DMTS");
        seedLink("PC-LNK-DMTS-UNTAGGED", "PC-LOAN-MULTI-DMTS", "PC-COL-DMTS-LINKED");
        seedLink("PC-LNK-MFG", "PC-LOAN-MFG", "PC-COL-MFG");
        seedLink("PC-LNK-CC", "PC-LOAN-CC", "PC-COL-CC");
        seedLink("PC-LNK-RETAIL", "PC-LOAN-RETAIL", "PC-COL-RETAIL");
        seedLink("PC-LNK-IFBC", "PC-LOAN-IFBC", "PC-COL-IFBC");
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    private MockHttpServletRequest bindRequest(User user) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute("authenticatedUser", user);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
        var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                user.getUsername(), null, List.of());
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
        return req;
    }

    private User seedUser(String id, String username, String role, String branch, String district,
                          String segment, String bankingType, String processingCenter) {
        User u = userRepository.findById(id).orElseGet(User::new);
        u.setId(id);
        u.setUsername(username);
        u.setPassword("password123");
        u.setFullName(username);
        u.setRole(role);
        u.setBranch(branch);
        u.setDistrict(district);
        u.setSegment(segment);
        u.setSegmentIds("[\"" + segment + "\"]");
        u.setBankingType(bankingType);
        u.setProcessingCenter(processingCenter);
        u.setActive(true);
        return userRepository.save(u);
    }

    private void seedCustomer(String id, String cif, String name, String segment, String branch, String bt) {
        Customer c = new Customer();
        c.setId(id);
        c.setCif(cif);
        c.setName(name);
        c.setSegment(segment);
        c.setBranch(branch);
        c.setBankingType(bt);
        customerRepository.save(c);
    }

    private void seedLoan(String id, String custId, String segment, String branch, String bt, String pc) {
        LoanAccount l = new LoanAccount();
        l.setId(id);
        l.setLoanReference(id);
        l.setCustomerId(custId);
        l.setFacilityType("Term Loan");
        l.setSegment(segment);
        l.setBranch(branch);
        l.setBankingType(bt);
        l.setProcessingCenter(pc);
        l.setOutstandingBalance(1_000_000.0);
        l.setApprovedLimit(1_200_000.0);
        l.setStatus("Active");
        loanAccountRepository.save(l);
    }

    private void seedCollateral(String id, String code, String custId, String segment, String branch, String bt, String pc) {
        Collateral c = new Collateral();
        c.setId(id);
        c.setCode(code);
        c.setCustomerId(custId);
        c.setDescription("Test collateral " + id);
        c.setOwningSegment(segment);
        c.setBranch(branch);
        c.setBankingType(bt);
        c.setProcessingCenter(pc);
        c.setCategory("Immovable Properties");
        c.setType("Commercial Building");
        c.setValuationAmount(2_000_000.0);
        c.setStatus("Active");
        c.setAuthStat("A");
        collateralRepository.save(c);
    }

    private void seedLink(String id, String loanId, String colId) {
        LoanCollateralLink link = new LoanCollateralLink();
        link.setId(id);
        link.setLoanAccountId(loanId);
        link.setFacilityId(loanId);
        link.setCollateralId(colId);
        link.setStatus("Active");
        loanCollateralLinkRepository.save(link);
    }

    @Test
    void dmtsRoRmAndDirectorSeeOnlyDmtsDataAcrossAllEndpoints() {
        for (User actor : List.of(dmtsRo, dmtsRm, dmtsDir)) {
            MockHttpServletRequest req = bindRequest(actor);

            // Paged facilities
            Page<LoanAccount> facPage = cimsController.getPagedFacilities(0, 100, null, "Corporate Banking", req).getBody();
            assertNotNull(facPage);
            Set<String> facIds = facPage.getContent().stream().map(LoanAccount::getId).collect(Collectors.toSet());
            assertTrue(facIds.contains("PC-LOAN-DMTS"), actor.getUsername() + " should see PC-LOAN-DMTS");
            assertTrue(facIds.contains("PC-LOAN-MULTI-DMTS"), actor.getUsername() + " should see PC-LOAN-MULTI-DMTS");
            assertFalse(facIds.contains("PC-LOAN-MFG"), actor.getUsername() + " must not see MFG_AGR loan");
            assertFalse(facIds.contains("PC-LOAN-CC"), actor.getUsername() + " must not see CORPORATE_CENTER loan");
            assertFalse(facIds.contains("PC-LOAN-RETAIL"), actor.getUsername() + " must not see retail loan");
            assertFalse(facIds.contains("PC-LOAN-IFBC"), actor.getUsername() + " must not see IFB Corporate loan");

            // Paged customers (only those with loans in DMTS, including multi-sector)
            Page<Customer> custPage = cimsController.getPagedCustomers(0, 100, null, "Corporate Banking", req).getBody();
            assertNotNull(custPage);
            Set<String> custIds = custPage.getContent().stream().map(Customer::getId).collect(Collectors.toSet());
            assertTrue(custIds.contains("PC-CUST-DMTS"), actor.getUsername() + " should see PC-CUST-DMTS");
            assertTrue(custIds.contains("PC-CUST-MULTI"), actor.getUsername() + " should see multi-sector customer PC-CUST-MULTI");
            assertFalse(custIds.contains("PC-CUST-MFG"), actor.getUsername() + " must not see PC-CUST-MFG");
            assertFalse(custIds.contains("PC-CUST-CC"), actor.getUsername() + " must not see PC-CUST-CC");
            assertFalse(custIds.contains("PC-CUST-RETAIL"), actor.getUsername() + " must not see PC-CUST-RETAIL");
            assertFalse(custIds.contains("PC-CUST-NOLOAN"), actor.getUsername() + " must not see customer without loans");

            // Paged collaterals (both tagged DMTS and untagged linked to DMTS loan)
            Page<Collateral> colPage = cimsController.getPagedCollaterals(0, 100, null, "Corporate Banking", null, false, req).getBody();
            assertNotNull(colPage);
            Set<String> colIds = colPage.getContent().stream().map(Collateral::getId).collect(Collectors.toSet());
            assertTrue(colIds.contains("PC-COL-DMTS"), actor.getUsername() + " should see PC-COL-DMTS");
            assertTrue(colIds.contains("PC-COL-DMTS-LINKED"), actor.getUsername() + " should see untagged collateral linked to DMTS loan");
            assertFalse(colIds.contains("PC-COL-MFG"), actor.getUsername() + " must not see PC-COL-MFG");
            assertFalse(colIds.contains("PC-COL-CC"), actor.getUsername() + " must not see PC-COL-CC");
            assertFalse(colIds.contains("PC-COL-RETAIL"), actor.getUsername() + " must not see PC-COL-RETAIL");
            assertFalse(colIds.contains("PC-COL-IFBC"), actor.getUsername() + " must not see PC-COL-IFBC");

            // /api/state
            Map<String, Object> state = cimsService.getAuthorizedState();
            @SuppressWarnings("unchecked")
            List<LoanAccount> stateFacs = (List<LoanAccount>) state.get("facilities");
            @SuppressWarnings("unchecked")
            List<Customer> stateCusts = (List<Customer>) state.get("customers");
            @SuppressWarnings("unchecked")
            List<Collateral> stateCols = (List<Collateral>) state.get("collaterals");
            assertTrue(stateFacs.stream().anyMatch(f -> "PC-LOAN-DMTS".equals(f.getId())));
            assertTrue(stateFacs.stream().noneMatch(f -> "PC-LOAN-MFG".equals(f.getId())));
            assertTrue(stateCusts.stream().anyMatch(c -> "PC-CUST-DMTS".equals(c.getId())));
            assertTrue(stateCusts.stream().noneMatch(c -> "PC-CUST-NOLOAN".equals(c.getId())));
            assertTrue(stateCols.stream().anyMatch(c -> "PC-COL-DMTS".equals(c.getId())));
            assertTrue(stateCols.stream().anyMatch(c -> "PC-COL-DMTS-LINKED".equals(c.getId())));
            assertTrue(stateCols.stream().noneMatch(c -> "PC-COL-MFG".equals(c.getId())));

            // Dashboard scope & summary (must not throw for DISTDIR without geographic district!)
            DashboardService.ResolvedScope dashScope = dashboardService.resolveUserScope(actor.getId(), null, null, null);
            assertEquals("PROCESSING_CENTER", dashScope.scopeLevel);
            assertEquals("DMTS", dashScope.effectiveProcessingCenter);
            DashboardSummaryDto summary = dashboardService.getSummary(actor.getId(), null, null, null, null, null, null);
            assertEquals(2L, summary.getTotalFacilitiesCount(), actor.getUsername() + " dashboard loan count");
            assertEquals(2L, summary.getTotalCustomersCount(), actor.getUsername() + " dashboard customer count");
            assertEquals(2L, summary.getActiveCollateralsCount(), actor.getUsername() + " dashboard collateral count");
            assertEquals("Domestic Trade & Services Sector", summary.getScopeBanner().getSegment());
        }
    }

    @Test
    void corporateCenterAndIfbCorporateAndBranchScopesStayIsolated() {
        // Corporate Center RO posted at Amoudi Branch preserves real branch and sees only CORPORATE_CENTER data
        MockHttpServletRequest ccReq = bindRequest(corpCenterRo);
        assertEquals("Amoudi Branch", corpCenterRo.getBranch());
        Set<String> ccLoans = cimsController.getPagedFacilities(0, 100, null, null, ccReq).getBody()
                .getContent().stream().map(LoanAccount::getId).collect(Collectors.toSet());
        assertEquals(Set.of("PC-LOAN-CC"), ccLoans);
        Set<String> ccCols = cimsController.getPagedCollaterals(0, 100, null, null, null, false, ccReq).getBody()
                .getContent().stream().map(Collateral::getId).collect(Collectors.toSet());
        assertEquals(Set.of("PC-COL-CC"), ccCols);

        // IFB Corporate RO & Director see only IFB_CORPORATE data
        for (User actor : List.of(ifbCorpRo, ifbCorpDir)) {
            MockHttpServletRequest ifbReq = bindRequest(actor);
            Set<String> ifbLoans = cimsController.getPagedFacilities(0, 100, null, null, ifbReq).getBody()
                    .getContent().stream().map(LoanAccount::getId).collect(Collectors.toSet());
            assertEquals(Set.of("PC-LOAN-IFBC"), ifbLoans);
            Set<String> ifbCusts = cimsController.getPagedCustomers(0, 100, null, null, ifbReq).getBody()
                    .getContent().stream().map(Customer::getId).collect(Collectors.toSet());
            assertEquals(Set.of("PC-CUST-IFBC"), ifbCusts);
            DashboardSummaryDto ifbSummary = dashboardService.getSummary(actor.getId(), null, null, null, null, null, null);
            assertEquals(1L, ifbSummary.getTotalFacilitiesCount());
            assertEquals("IFB Corporate Banking", ifbSummary.getScopeBanner().getSegment());
        }

        // Regular Amoudi Branch BRMGR (no processingCenter) stays strictly branch-scoped (zero regression)
        MockHttpServletRequest retailReq = bindRequest(amoudiRetailBrmgr);
        Set<String> retailLoans = cimsController.getPagedFacilities(0, 100, null, null, retailReq).getBody()
                .getContent().stream().map(LoanAccount::getId).collect(Collectors.toSet());
        assertTrue(retailLoans.contains("PC-LOAN-RETAIL"));
        assertFalse(retailLoans.contains("PC-LOAN-DMTS"));
        assertFalse(retailLoans.contains("PC-LOAN-IFBC"));

        // EXEC sees all bank-wide loans
        MockHttpServletRequest execReq = bindRequest(execUser);
        Set<String> execLoans = cimsController.getPagedFacilities(0, 200, null, null, execReq).getBody()
                .getContent().stream().map(LoanAccount::getId).collect(Collectors.toSet());
        assertTrue(execLoans.containsAll(Set.of("PC-LOAN-DMTS", "PC-LOAN-MFG", "PC-LOAN-CC", "PC-LOAN-RETAIL", "PC-LOAN-IFBC", "PC-LOAN-IFBR")));
    }

    @Test
    void authorizationScopeGuardsAndWorkflowCheckersEnforceProcessingCenter() {
        AuthorizationScopeService.Scope dmtsScope = authorizationScopeService.resolve(dmtsRm);
        assertTrue(dmtsScope.isProcessingCenterScoped());
        assertEquals("DMTS", dmtsScope.getProcessingCenter());

        // Standalone allowsCustomer must fail closed for processingCenterScoped (visibility is loan-derived)
        Customer mfgCust = customerRepository.findById("PC-CUST-MFG").orElseThrow();
        assertFalse(dmtsScope.allowsCustomer(mfgCust));

        // Standalone allowsException must fail closed if entity is not in scoped IDs
        CimsException foreignEx = new CimsException();
        foreignEx.setId("PC-EX-MFG");
        foreignEx.setEntityId("PC-COL-MFG");
        foreignEx.setBusinessSegment("Corporate Banking");
        assertFalse(dmtsScope.allowsException(foreignEx, Set.of("PC-CUST-DMTS"), Set.of("PC-COL-DMTS")));

        // Workflow: any RM in same sector can approve any RO in same sector; cross-sector RM is denied
        WorkflowTask dmtsTask = new WorkflowTask();
        dmtsTask.setId("PC-TASK-DMTS");
        dmtsTask.setMakerId(dmtsRo.getUsername());
        dmtsTask.setCandidateRole("RM");
        dmtsTask.setEntityType("Collateral");
        dmtsTask.setEntityId("PC-COL-DMTS");
        assertDoesNotThrow(() -> workflowAuthorizationService.assertOrganizationalScope(dmtsRm, dmtsTask));
        assertThrows(IllegalStateException.class, () -> workflowAuthorizationService.assertOrganizationalScope(mfgRm, dmtsTask));
    }
}
