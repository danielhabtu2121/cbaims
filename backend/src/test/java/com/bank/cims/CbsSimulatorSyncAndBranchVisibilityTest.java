package com.bank.cims;

import com.bank.cims.controller.CbsSimController;
import com.bank.cims.controller.CimsController;
import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.CbsSyncService;
import com.bank.cims.service.cbs.CbsGateway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
public class CbsSimulatorSyncAndBranchVisibilityTest {

    @Autowired private CbsSimController cbsSimController;
    @Autowired private CimsController cimsController;
    @Autowired private CbsSyncService cbsSyncService;
    @Autowired private CbsGateway cbsGateway;

    @Autowired private OrganizationalUnitRepository organizationalUnitRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserOrgAssignmentRepository userOrgAssignmentRepository;
    @Autowired private CbsCustomerRepository cbsCustomerRepository;
    @Autowired private CbsFacilityRepository cbsFacilityRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private LoanAccountRepository loanAccountRepository;
    @Autowired private CbsSyncLogRepository cbsSyncLogRepository;

    private static final String TEST_DIST_ADAMA_ID = "org-dist-test-adama";
    private static final String TEST_DIST_AA_ID = "org-dist-test-aa";
    private static final String TEST_BRN_ADAMA_ID = "brn-test-adama";
    private static final String TEST_BRN_ADAMA_DUP_ID = "brn-test-adama-dup";
    private static final String TEST_BRN_BOLE_ID = "brn-test-bole";
    private static final String TEST_BRN_DIST_OFFICE_ID = "brn-test-dist-office";

    private static final String TEST_SYSADMIN_USER = "test_sysadmin_cbs";
    private static final String TEST_ADAMA_USER = "test_ro_adama_cbs";
    private static final String TEST_BOLE_USER = "test_cro_bole_cbs";

    private static final String TEST_ADAMA_CIF = "CIF-TEST-ADAMA-901";
    private static final String TEST_STANDALONE_CIF = "CIF-TEST-STANDALONE-902";
    private static final String TEST_BOLE_CIF = "CIF-TEST-BOLE-903";
    private static final String TEST_ADAMA_LOAN = "LN-TEST-ADAMA-901";
    private static final String TEST_ADAMA_LINE = "FAC-TEST-ADAMA-901";

    @BeforeEach
    void setupFixtures() {
        OrganizationalUnit adamaDist = new OrganizationalUnit();
        adamaDist.setId(TEST_DIST_ADAMA_ID);
        adamaDist.setCode("DIST-TEST-ADAMA");
        adamaDist.setName("Adama District");
        adamaDist.setUnitType("DISTRICT");
        adamaDist.setActive(true);
        organizationalUnitRepository.save(adamaDist);

        OrganizationalUnit aaDist = new OrganizationalUnit();
        aaDist.setId(TEST_DIST_AA_ID);
        aaDist.setCode("DIST-TEST-AA");
        aaDist.setName("Addis Ababa East District");
        aaDist.setUnitType("DISTRICT");
        aaDist.setActive(true);
        organizationalUnitRepository.save(aaDist);

        saveBranch(TEST_BRN_ADAMA_ID, "BR-TEST-ADAMA", "Adama Branch", "Branch", TEST_DIST_ADAMA_ID);
        saveBranch(TEST_BRN_ADAMA_DUP_ID, "CBS-TEST-ADAMA", "Adama Branch", "Branch", TEST_DIST_ADAMA_ID);
        saveBranch(TEST_BRN_BOLE_ID, "BR-TEST-BOLE", "Bole Special Branch", "Branch", TEST_DIST_AA_ID);
        saveBranch(TEST_BRN_DIST_OFFICE_ID, "DO-TEST-ADAMA", "Adama District Office", "DistrictOffice", TEST_DIST_ADAMA_ID);

        saveUserWithAssignment("usr-test-sysadmin", TEST_SYSADMIN_USER, "SYSADMIN", "Head Office", null, null, null);
        saveUserWithAssignment("usr-test-adama", TEST_ADAMA_USER, "RO", "Adama Branch", "Adama District", TEST_BRN_ADAMA_ID, TEST_DIST_ADAMA_ID);
        saveUserWithAssignment("usr-test-bole", TEST_BOLE_USER, "RO", "Bole Special Branch", "Addis Ababa East District", TEST_BRN_BOLE_ID, TEST_DIST_AA_ID);
    }

    private void saveBranch(String id, String code, String name, String type, String districtId) {
        Branch b = new Branch();
        b.setId(id);
        b.setCode(code);
        b.setName(name);
        b.setType(type);
        b.setParentDistrictId(districtId);
        b.setCanonicalDistrictId(districtId);
        b.setActive(true);
        branchRepository.save(b);
    }

    private void saveUserWithAssignment(
            String userId,
            String username,
            String role,
            String branchName,
            String districtName,
            String branchId,
            String unitId) {
        User u = new User();
        u.setId(userId);
        u.setUsername(username);
        u.setPassword("unused");
        u.setFullName(username);
        u.setEmail(username + "@dashen.test");
        u.setRole(role);
        u.setBranch(branchName);
        u.setDistrict(districtName);
        u.setDistrictId(unitId);
        u.setSegment("Corporate Banking");
        u.setActive(true);
        userRepository.save(u);

        if (branchId != null) {
            UserOrgAssignment a = new UserOrgAssignment();
            a.setId("uoa-" + userId);
            a.setUserId(userId);
            a.setBranchId(branchId);
            a.setUnitId(unitId);
            a.setSegmentId("seg-corp");
            a.setPrimary(true);
            a.setActive(true);
            userOrgAssignmentRepository.save(a);
        }
    }

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
        loanAccountRepository.findByLoanReference(TEST_ADAMA_LOAN).ifPresent(la -> loanAccountRepository.deleteById(la.getId()));
        customerRepository.findFirstByCifIgnoreCase(TEST_ADAMA_CIF).ifPresent(c -> customerRepository.deleteById(c.getId()));
        customerRepository.findFirstByCifIgnoreCase(TEST_STANDALONE_CIF).ifPresent(c -> customerRepository.deleteById(c.getId()));
        customerRepository.findFirstByCifIgnoreCase(TEST_BOLE_CIF).ifPresent(c -> customerRepository.deleteById(c.getId()));

        cbsFacilityRepository.findByLoanRefNo(TEST_ADAMA_LOAN).ifPresent(f -> cbsFacilityRepository.deleteById(f.getId()));
        cbsCustomerRepository.findByCifIgnoreCase(TEST_ADAMA_CIF).ifPresent(c -> cbsCustomerRepository.deleteById(c.getId()));
        cbsCustomerRepository.findByCifIgnoreCase(TEST_STANDALONE_CIF).ifPresent(c -> cbsCustomerRepository.deleteById(c.getId()));
        cbsCustomerRepository.findByCifIgnoreCase(TEST_BOLE_CIF).ifPresent(c -> cbsCustomerRepository.deleteById(c.getId()));

        cbsSyncLogRepository.findAll().stream()
                .filter(l -> TEST_ADAMA_CIF.equals(l.getEntityId()) || TEST_ADAMA_LOAN.equals(l.getEntityId()))
                .forEach(l -> cbsSyncLogRepository.deleteById(l.getId()));

        for (String uoaId : List.of("uoa-usr-test-adama", "uoa-usr-test-bole")) {
            if (userOrgAssignmentRepository.existsById(uoaId)) userOrgAssignmentRepository.deleteById(uoaId);
        }
        for (String userId : List.of("usr-test-sysadmin", "usr-test-adama", "usr-test-bole")) {
            if (userRepository.existsById(userId)) userRepository.deleteById(userId);
        }
        for (String brId : List.of(TEST_BRN_ADAMA_ID, TEST_BRN_ADAMA_DUP_ID, TEST_BRN_BOLE_ID, TEST_BRN_DIST_OFFICE_ID)) {
            if (branchRepository.existsById(brId)) branchRepository.deleteById(brId);
        }
        for (String ouId : List.of(TEST_DIST_ADAMA_ID, TEST_DIST_AA_ID)) {
            if (organizationalUnitRepository.existsById(ouId)) organizationalUnitRepository.deleteById(ouId);
        }
    }

    private void authenticateAs(String username) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(username, null, List.of()));
    }

    @Test
    @DisplayName("GET /cbs-sim/branches returns all deduplicated operational branches excluding DistrictOffices")
    void simulatorBranchesDropdownReturnsAllActiveOperationalBranches() {
        List<Branch> branches = cbsSimController.getSimulatorBranches();
        assertTrue(branches.size() >= 2, "Expected active operational branches, got " + branches.size());
        assertTrue(branches.stream().noneMatch(b -> "DistrictOffice".equalsIgnoreCase(b.getType())),
                "DistrictOffice entries must not appear as customer branches");
        assertTrue(branches.stream().anyMatch(b -> "Adama Branch".equalsIgnoreCase(b.getName())),
                "Adama Branch should be available in simulator dropdown");
        assertTrue(branches.stream().anyMatch(b -> "Bole Special Branch".equalsIgnoreCase(b.getName())),
                "Bole Special Branch should be available in simulator dropdown");

        long distinctNames = branches.stream().map(b -> b.getName().trim().toLowerCase()).distinct().count();
        assertEquals(branches.size(), distinctNames, "Branch dropdown options must be deduplicated by name");
    }

    @Test
    @DisplayName("Simulator customer and facility sync to CBAIMS even in REAL mode and respect branch visibility")
    void simulatorAutoSyncAndBranchScopedVisibilityWorkEndToEnd() {
        String previousMode = cbsGateway.getMode();
        cbsGateway.setMode("REAL");
        try {
            authenticateAs(TEST_SYSADMIN_USER);

            // 1. Register & auto-sync customer under Adama Branch
            CbsCustomer adamaCust = new CbsCustomer();
            adamaCust.setCif(TEST_ADAMA_CIF);
            adamaCust.setFullName("Abebe Tadesse Adama Test");
            adamaCust.setCustomerType("Corporate");
            adamaCust.setBusinessSegment("Corporate Banking");
            adamaCust.setBranch("Adama Branch");
            adamaCust.setPhone("+251911000111");
            adamaCust.setRiskRating("Low");

            ResponseEntity<?> custResp = cbsSimController.saveCbsCustomer(adamaCust, true);
            assertEquals(200, custResp.getStatusCode().value());
            CbsCustomer savedSimCust = cbsCustomerRepository.findByCifIgnoreCase(TEST_ADAMA_CIF).orElseThrow();
            assertEquals("Synced", savedSimCust.getSyncStatus());

            Customer syncedCust = customerRepository.findFirstByCifIgnoreCase(TEST_ADAMA_CIF).orElseThrow();
            assertEquals("Adama Branch", syncedCust.getBranch());
            assertEquals("Adama District", syncedCust.getDistrict());

            // 2. Register & auto-sync facility leaving branch/segment blank to verify inheritance from customer
            CbsFacility adamaFac = new CbsFacility();
            adamaFac.setLineCode(TEST_ADAMA_LINE);
            adamaFac.setLoanRefNo(TEST_ADAMA_LOAN);
            adamaFac.setCustomerCif(TEST_ADAMA_CIF);
            adamaFac.setFacilityType("Term Loan");
            adamaFac.setLineCurrency("ETB");
            adamaFac.setApprovedLimit(5_000_000.0);
            adamaFac.setOutstandingAmount(3_200_000.0);

            ResponseEntity<?> facResp = cbsSimController.saveCbsFacility(adamaFac, true);
            assertEquals(200, facResp.getStatusCode().value());
            CbsFacility savedSimFac = cbsFacilityRepository.findByLoanRefNo(TEST_ADAMA_LOAN).orElseThrow();
            assertEquals("Adama Branch", savedSimFac.getBranch());
            assertEquals("Corporate Banking", savedSimFac.getBusinessSegment());
            assertEquals("Synced", savedSimFac.getSyncStatus());

            LoanAccount syncedLoan = loanAccountRepository.findByLoanReference(TEST_ADAMA_LOAN).orElseThrow();
            assertEquals("Adama Branch", syncedLoan.getBranch());
            assertEquals(syncedCust.getId(), syncedLoan.getCustomerId());
            assertEquals("Adama District", syncedLoan.getDistrict());

            // 3. Also register a Bole Special Branch customer and verify branch isolation in paged lists
            CbsCustomer boleCust = new CbsCustomer();
            boleCust.setCif(TEST_BOLE_CIF);
            boleCust.setFullName("Bole Corporate Client Test");
            boleCust.setCustomerType("Corporate");
            boleCust.setBusinessSegment("Corporate Banking");
            boleCust.setBranch("Bole Special Branch");
            boleCust.setPhone("+251911000222");
            cbsSimController.saveCbsCustomer(boleCust, true);

            // Adama officer sees Adama customer + facility, not Bole customer
            authenticateAs(TEST_ADAMA_USER);
            MockHttpServletRequest req = new MockHttpServletRequest();
            Page<Customer> adamaCustomers = cimsController.getPagedCustomers(0, 25, TEST_ADAMA_CIF, null, req).getBody();
            assertNotNull(adamaCustomers);
            assertEquals(1, adamaCustomers.getTotalElements());
            assertEquals(TEST_ADAMA_CIF, adamaCustomers.getContent().get(0).getCif());

            Page<LoanAccount> adamaFacilities = cimsController.getPagedFacilities(0, 25, TEST_ADAMA_LOAN, null, req).getBody();
            assertNotNull(adamaFacilities);
            assertEquals(1, adamaFacilities.getTotalElements());
            assertEquals(TEST_ADAMA_LOAN, adamaFacilities.getContent().get(0).getLoanReference());

            Page<Customer> adamaQueryBole = cimsController.getPagedCustomers(0, 25, TEST_BOLE_CIF, null, req).getBody();
            assertNotNull(adamaQueryBole);
            assertEquals(0, adamaQueryBole.getTotalElements(), "Adama officer must not see Bole Branch customer");

            // Bole officer sees Bole customer, not Adama customer or Adama facility
            authenticateAs(TEST_BOLE_USER);
            Page<Customer> boleQueryAdama = cimsController.getPagedCustomers(0, 25, TEST_ADAMA_CIF, null, req).getBody();
            assertNotNull(boleQueryAdama);
            assertEquals(0, boleQueryAdama.getTotalElements(), "Bole officer must not see Adama Branch customer");

            Page<LoanAccount> boleQueryAdamaFac = cimsController.getPagedFacilities(0, 25, TEST_ADAMA_LOAN, null, req).getBody();
            assertNotNull(boleQueryAdamaFac);
            assertEquals(0, boleQueryAdamaFac.getTotalElements(), "Bole officer must not see Adama Branch facility");

            Page<Customer> boleOwn = cimsController.getPagedCustomers(0, 25, TEST_BOLE_CIF, null, req).getBody();
            assertNotNull(boleOwn);
            assertEquals(1, boleOwn.getTotalElements());

            // 4. Batch sync in simulator mode also syncs standalone customers with no facilities yet
            CbsCustomer standaloneCust = new CbsCustomer();
            standaloneCust.setCif(TEST_STANDALONE_CIF);
            standaloneCust.setFullName("Standalone Simulator Customer");
            standaloneCust.setCustomerType("Individual");
            standaloneCust.setBusinessSegment("Retail Banking");
            standaloneCust.setBranch("Adama Branch");
            standaloneCust.setPhone("+251911000333");
            standaloneCust.setSyncStatus("Not Synced");
            cbsSimController.saveCbsCustomer(standaloneCust, false);

            Map<String, Object> batchResult = cbsSyncService.syncAllFromCbs(TEST_SYSADMIN_USER, true);
            assertEquals("SUCCESS", batchResult.get("status"));
            assertTrue(customerRepository.findFirstByCifIgnoreCase(TEST_STANDALONE_CIF).isPresent(),
                    "Standalone simulator customer without facilities must still be synced by syncAllFromCbs");
            assertEquals("Synced", cbsCustomerRepository.findByCifIgnoreCase(TEST_STANDALONE_CIF).orElseThrow().getSyncStatus());
        } finally {
            cbsGateway.setMode(previousMode);
        }
    }
}
