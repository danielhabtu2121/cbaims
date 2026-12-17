package com.bank.cims;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
public class RoleAndStateAccessVerificationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private ObjectMapper objectMapper;

    @Autowired private UserRepository userRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private OrganizationalUnitRepository organizationalUnitRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private LoanAccountRepository loanAccountRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private DelegationRepository delegationRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private CimsService cimsService;
    @Autowired private WorkflowAuthorizationService workflowAuthorizationService;
    @Autowired private AuthorizationScopeService authorizationScopeService;
    @Autowired private DashboardService dashboardService;
    @Autowired private ValidationService validationService;
    @Autowired private MandatoryDocumentRuleRepository mandatoryDocumentRuleRepository;
    @Autowired private OwnershipDocumentRepository ownershipDocumentRepository;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    private String tag;
    private Branch adamaBranch;
    private Branch anwarIfbBranch;
    private Customer convCust;
    private Customer ifbCust;
    private LoanAccount convLoan;
    private LoanAccount ifbLoan;

    @BeforeEach
    void setUp() {
        tag = UUID.randomUUID().toString().substring(0, 6);

        OrganizationalUnit distWest = new OrganizationalUnit();
        distWest.setId("dist-west-" + tag);
        distWest.setCode("DIST-W-" + tag);
        distWest.setName("Addis Ababa West " + tag);
        distWest.setUnitType("DISTRICT");
        distWest.setActive(true);
        organizationalUnitRepository.save(distWest);

        OrganizationalUnit distAdama = new OrganizationalUnit();
        distAdama.setId("dist-adama-" + tag);
        distAdama.setCode("DIST-AD-" + tag);
        distAdama.setName("Adama District " + tag);
        distAdama.setUnitType("DISTRICT");
        distAdama.setActive(true);
        organizationalUnitRepository.save(distAdama);

        adamaBranch = new Branch();
        adamaBranch.setId("br-adama-" + tag);
        adamaBranch.setCode("BR0201-" + tag);
        adamaBranch.setCbsBranchCode("201" + tag);
        adamaBranch.setName("Adama Branch " + tag);
        adamaBranch.setType("Conventional");
        adamaBranch.setBankingMode("CONVENTIONAL");
        adamaBranch.setCanonicalDistrictId(distAdama.getId());
        adamaBranch.setActive(true);
        branchRepository.save(adamaBranch);

        anwarIfbBranch = new Branch();
        anwarIfbBranch.setId("br-anwar-" + tag);
        anwarIfbBranch.setCode("CBS-A04-" + tag);
        anwarIfbBranch.setCbsBranchCode("A04" + tag);
        anwarIfbBranch.setName("FIFB - Anwar " + tag);
        anwarIfbBranch.setType("IFB");
        anwarIfbBranch.setBankingMode("IFB_DEDICATED");
        anwarIfbBranch.setCanonicalDistrictId(distWest.getId());
        anwarIfbBranch.setActive(true);
        branchRepository.save(anwarIfbBranch);

        for (String role : List.of("RO", "RM", "BRMGR", "COLLDOCOFF", "MGRCOLLDOC", "DISTDIR", "SRMGMT", "HODEPT", "RISK", "COMPLIANCE", "AUDITOR", "EXEC", "SYSADMIN")) {
            if (rolePermissionRepository.findByRoleCodeIgnoreCaseAndScreenNameIgnoreCase(role, "Approvals").isEmpty()) {
                RolePermission perm = new RolePermission();
                perm.setId("perm-" + role + "-" + tag);
                perm.setRoleCode(role);
                perm.setScreenName("Approvals");
                perm.setCanView(true);
                perm.setCanCreate(true);
                perm.setCanEdit(true);
                perm.setCanApprove(!"AUDITOR".equals(role) && !"RO".equals(role));
                perm.setActive(true);
                rolePermissionRepository.save(perm);
            }
        }

        convCust = new Customer();
        convCust.setId("CUST-CONV-" + tag);
        convCust.setCif("00199" + tag);
        convCust.setName("Sheger Manufacturing PLC " + tag);
        convCust.setSegment("Corporate Banking");
        convCust.setBranch(adamaBranch.getName());
        convCust.setBankingType("CONVENTIONAL");
        convCust.setStatus("Approved");
        customerRepository.save(convCust);

        convLoan = new LoanAccount();
        convLoan.setId("LN-CONV-" + tag);
        convLoan.setLoanReference("LNREF-CONV-" + tag);
        convLoan.setCustomerId(convCust.getId());
        convLoan.setFacilityType("Term Loan");
        convLoan.setSegment("Corporate Banking");
        convLoan.setBranch(adamaBranch.getName());
        convLoan.setBankingType("CONVENTIONAL");
        convLoan.setApprovedLimit(2_000_000);
        convLoan.setOutstandingBalance(1_500_000);
        convLoan.setStatus("Active");
        loanAccountRepository.save(convLoan);

        ifbCust = new Customer();
        ifbCust.setId("CUST-IFB-" + tag);
        ifbCust.setCif("F0099" + tag);
        ifbCust.setName("Baraka Trading SC " + tag);
        ifbCust.setSegment("Corporate Banking");
        ifbCust.setBranch(anwarIfbBranch.getName());
        ifbCust.setBankingType("IFB");
        ifbCust.setStatus("Approved");
        customerRepository.save(ifbCust);

        ifbLoan = new LoanAccount();
        ifbLoan.setId("LN-IFB-" + tag);
        ifbLoan.setLoanReference("LNREF-IFB-" + tag);
        ifbLoan.setCustomerId(ifbCust.getId());
        ifbLoan.setFacilityType("Murabaha");
        ifbLoan.setSegment("Corporate Banking");
        ifbLoan.setBranch(anwarIfbBranch.getName());
        ifbLoan.setBankingType("IFB");
        ifbLoan.setApprovedLimit(3_000_000);
        ifbLoan.setOutstandingBalance(2_100_000);
        ifbLoan.setStatus("Active");
        loanAccountRepository.save(ifbLoan);

        Notification notif = new Notification();
        notif.setId("notif-role-test-" + tag);
        notif.setChannel("In-App");
        notif.setRecipient("all");
        notif.setSubject("Role Sweep Notice");
        notif.setMessageBody("Sweep check");
        notif.setTargetRole("RM,BRMGR");
        notif.setTargetBranch(adamaBranch.getName());
        notif.setTargetSegment("Corporate Banking");
        notif.setStatus("Sent");
        notif.setReadStatus("UNREAD");
        notificationRepository.save(notif);

        WorkflowTask task = new WorkflowTask();
        task.setId("task-sweep-" + tag);
        task.setEntityType("Collateral");
        task.setEntityId("COL-NONE-" + tag);
        task.setActionType("COLLATERAL_REGISTRATION");
        task.setMakerId("ro_conv_" + tag);
        task.setCandidateRole("RM,BRMGR");
        task.setStatus("Pending");
        task.setOriginBranch(adamaBranch.getName());
        task.setOriginDistrict(distAdama.getName());
        task.setOriginSegment("Corporate Banking");
        workflowTaskRepository.save(task);
    }

    private User seedUser(String username, String role, String branch, String districtId, String district, String segIds, String bankingType) {
        User u = new User();
        u.setId("usr-" + username);
        u.setUsername(username);
        u.setPassword(passwordEncoder.encode("Password@123"));
        u.setFullName("Test " + username);
        u.setEmail(null); // intentionally test null email like UAT Selman
        u.setRole(role);
        u.setBranch(branch);
        u.setDistrictId(districtId);
        u.setDistrict(district);
        u.setSegment("Corporate Banking");
        u.setSegmentIds(segIds);
        u.setBankingType(bankingType);
        u.setActive(true);
        return userRepository.save(u);
    }

    private String loginAndValidateAllEndpoints(User user, String clientIp) throws Exception {
        String loginBody = objectMapper.writeValueAsString(Map.of(
                "identifier", user.getUsername(),
                "password", "Password@123"
        ));
        MvcResult loginRes = mockMvc.perform(post("/api/auth/login")
                        .header("X-Forwarded-For", clientIp)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginJson = objectMapper.readTree(loginRes.getResponse().getContentAsString());
        assertTrue(loginJson.path("success").asBoolean(), "Login failed for " + user.getUsername());
        String token = loginJson.path("token").asText();
        assertFalse(token.isBlank(), "Token blank for " + user.getUsername());
        String authHeader = "Bearer " + token;

        mockMvc.perform(get("/api/auth/session/validate").header("X-Forwarded-For", clientIp).header("Authorization", authHeader))
                .andExpect(status().isOk());

        MvcResult stateRes = mockMvc.perform(get("/api/state").header("X-Forwarded-For", clientIp).header("Authorization", authHeader))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode stateJson = objectMapper.readTree(stateRes.getResponse().getContentAsString());
        assertTrue(stateJson.has("customers"), "Missing customers in /api/state for " + user.getUsername());
        assertTrue(stateJson.has("facilities"), "Missing facilities in /api/state for " + user.getUsername());
        assertTrue(stateJson.has("collaterals"), "Missing collaterals in /api/state for " + user.getUsername());
        assertTrue(stateJson.has("workflowTasks"), "Missing workflowTasks in /api/state for " + user.getUsername());
        assertTrue(stateJson.has("notifications"), "Missing notifications in /api/state for " + user.getUsername());

        mockMvc.perform(get("/api/workflow/tasks").header("X-Forwarded-For", clientIp).header("Authorization", authHeader))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/workflow/my-submissions").header("X-Forwarded-For", clientIp).header("Authorization", authHeader))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/workflow/drafts").header("X-Forwarded-For", clientIp).header("Authorization", authHeader))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/customers/paged").param("page", "0").param("size", "20").header("X-Forwarded-For", clientIp).header("Authorization", authHeader))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/facilities/paged").param("page", "0").param("size", "20").header("X-Forwarded-For", clientIp).header("Authorization", authHeader))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/collaterals/paged").param("page", "0").param("size", "20").header("X-Forwarded-For", clientIp).header("Authorization", authHeader))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/dashboard/summary").header("X-Forwarded-For", clientIp).header("Authorization", authHeader))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/dashboard/charts").header("X-Forwarded-For", clientIp).header("Authorization", authHeader))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/dashboard/portfolio").header("X-Forwarded-For", clientIp).header("Authorization", authHeader))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/dashboard/work-queue").header("X-Forwarded-For", clientIp).header("Authorization", authHeader))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/notifications").header("X-Forwarded-For", clientIp).header("Authorization", authHeader))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/collateral/document-matrix").header("X-Forwarded-For", clientIp).header("Authorization", authHeader))
                .andExpect(status().isOk());

        return authHeader;
    }

    @Test
    @DisplayName("All UAT roles (branch codes, IFB, multi-segment HODEPT, district governance, multi-role CSV) succeed across login/state/workflow/dashboard without 403/500")
    void allRolesAndUserVariantsLoadCleanly() throws Exception {
        String allSegs = "Corporate Banking,MSME Banking,Retail Banking";
        List<User> users = List.of(
                seedUser("sysadmin_" + tag, "SYSADMIN", "Head Office", null, null, allSegs, "ALL"),
                seedUser("exec_" + tag, "EXEC", "Head Office", null, null, allSegs, "ALL"),
                seedUser("hodept_multi_" + tag, "HODEPT", "Head Office", null, null, allSegs, "ALL"),
                seedUser("hodept_single_" + tag, "HODEPT", "Head Office", null, null, "Corporate Banking", "ALL"),
                seedUser("distdir_" + tag, "DISTDIR", "Head Office", "dist-adama-" + tag, "Adama District " + tag, allSegs, "ALL"),
                seedUser("srmgmt_" + tag, "SRMGMT", "Head Office", "dist-west-" + tag, "Addis Ababa West " + tag, allSegs, "ALL"),
                seedUser("brmgr_code_" + tag, "BRMGR", adamaBranch.getCode(), "dist-adama-" + tag, "Adama District " + tag, allSegs, "ALL"),
                seedUser("rm_" + tag, "RM", adamaBranch.getName(), "dist-adama-" + tag, "Adama District " + tag, allSegs, "ALL"),
                seedUser("ro_conv_" + tag, "RO", adamaBranch.getCode(), "dist-adama-" + tag, "Adama District " + tag, allSegs, "CONVENTIONAL"),
                seedUser("ro_ifb_" + tag, "RO", anwarIfbBranch.getCode(), "dist-west-" + tag, "Addis Ababa West " + tag, allSegs, "IFB"),
                seedUser("colldocoff_" + tag, "COLLDOCOFF", adamaBranch.getCode(), "dist-adama-" + tag, "Adama District " + tag, allSegs, "ALL"),
                seedUser("mgrcolldoc_" + tag, "MGRCOLLDOC", adamaBranch.getName(), "dist-adama-" + tag, "Adama District " + tag, allSegs, "ALL"),
                seedUser("risk_ho_" + tag, "RISK", "Head Office", null, null, allSegs, "ALL"),
                seedUser("risk_dist_" + tag, "RISK", "Head Office", "dist-adama-" + tag, "Adama District " + tag, allSegs, "ALL"),
                seedUser("comp_dist_" + tag, "COMPLIANCE", "Head Office", "dist-adama-" + tag, "Adama District " + tag, allSegs, "ALL"),
                seedUser("auditor_ho_" + tag, "AUDITOR", "Head Office", null, null, allSegs, "ALL"),
                seedUser("auditor_dist_" + tag, "AUDITOR", "Head Office", "dist-adama-" + tag, "Adama District " + tag, allSegs, "ALL"),
                seedUser("multi_role_" + tag, "RM,BRMGR", adamaBranch.getCode(), "dist-adama-" + tag, "Adama District " + tag, allSegs, "ALL")
        );

        for (int idx = 0; idx < users.size(); idx++) {
            User u = users.get(idx);
            String clientIp = "10.10.0." + (idx + 1);
            String auth = loginAndValidateAllEndpoints(u, clientIp);
            if ("AUDITOR".equals(u.getRole())) {
                mockMvc.perform(post("/api/collateral/pre-validate")
                                .header("X-Forwarded-For", clientIp)
                                .header("Authorization", auth)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                        .andExpect(status().isForbidden());
            }
        }

        DashboardService.ResolvedScope hoAll = dashboardService.resolveUserScope("hodept_multi_" + tag, "ALL", "ALL", "ALL");
        assertNull(hoAll.effectiveSegment, "Multi-segment HODEPT requesting ALL should not be locked into segment #1");
        assertFalse(hoAll.lockedSegment);

        DashboardService.ResolvedScope riskDistScope = dashboardService.resolveUserScope("risk_dist_" + tag, "ALL", "ALL", "ALL");
        assertFalse(riskDistScope.isBankWide(), "District-assigned RISK user must respect district scope");
        assertEquals("Adama District " + tag, riskDistScope.effectiveDistrict);

        AuthorizationScopeService.Scope multiScope = authorizationScopeService.resolve(
                userRepository.findByUsername("multi_role_" + tag).orElseThrow());
        assertFalse(multiScope.getAllowedBranches().isEmpty(), "Multi-role CSV branch user must resolve allowed branches");
    }

    @Test
    @DisplayName("Repository findPaged & findScopedSlice safely handle null parameters and empty branch sets without SQL errors")
    void repositoryQueriesSafeWithNullAndEmptyParams() {
        var page10 = PageRequest.of(0, 10);

        Page<LoanAccount> facNoQuery = loanAccountRepository.findPaged(null, null, null, false, List.of("_NONE_"), page10);
        assertTrue(facNoQuery.getTotalElements() >= 2);
        Slice<LoanAccount> facSlice = loanAccountRepository.findScopedSlice(null, "IFB", true, List.of(anwarIfbBranch.getName().toUpperCase(Locale.ROOT)), page10);
        assertEquals(1, facSlice.getNumberOfElements());
        assertTrue(loanAccountRepository.findPaged(null, null, null, true, List.of(), page10).isEmpty());

        Page<Customer> custNoQuery = customerRepository.findPaged(null, null, null, false, List.of("_NONE_"), page10);
        assertTrue(custNoQuery.getTotalElements() >= 2);
        Slice<Customer> custSlice = customerRepository.findScopedSlice(null, "CONVENTIONAL", true, List.of(adamaBranch.getName().toUpperCase(Locale.ROOT)), page10);
        assertEquals(1, custSlice.getNumberOfElements());
        assertTrue(customerRepository.findPaged(null, null, null, true, List.of(), page10).isEmpty());

        Page<Collateral> colNoQuery = collateralRepository.findPaged(null, null, null, null, false, List.of("_NONE_"), false, false, page10);
        assertNotNull(colNoQuery);
        Slice<Collateral> colSlice = collateralRepository.findScopedSlice(null, null, null, true, List.of(adamaBranch.getName().toUpperCase(Locale.ROOT)), page10);
        assertNotNull(colSlice);
        assertTrue(collateralRepository.findPaged(null, null, null, null, true, List.of(), false, false, page10).isEmpty());
    }

    @Test
    @DisplayName("Collateral registration with preset owner IDs and immutable attached documents does not trigger BatchUpdateException or UnsupportedOperationException")
    void collateralRegistrationAvoidsBatchUpdateAndImmutableListErrors() {
        User ro = seedUser("col_maker_" + tag, "RO", adamaBranch.getName(), "dist-adama-" + tag, "Adama District " + tag, "Corporate Banking", "CONVENTIONAL");

        Collateral col = new Collateral();
        col.setId("COL-PRE-" + tag);
        col.setCode("CIMS-PRE-" + tag);
        col.setCustomerId(convCust.getId());
        col.setCategory("Immovable Properties");
        col.setType("Commercial Building");
        col.setOwningSegment("Corporate Banking");
        col.setBranch(adamaBranch.getName());
        col.setBankingType("CONVENTIONAL");
        col.setOwnerType("Third-party-owned");
        col.setValuationAmount(2_500_000);
        col.setLandValue(500_000.0);
        col.setInsurableValue(2_000_000.0);
        col.setHaircut(10.0);
        col.setCollateralRank("1st degree");
        col.setLhcNumber("LHC-" + tag);
        col.setPropertyCertNumber("CERT-" + tag);
        col.setLocationAddress("Adama");
        col.setLocationCity("Adama");

        CollateralOwner presetOwner = new CollateralOwner();
        presetOwner.setId("own-preset-" + tag);
        presetOwner.setName("Preset Pledgor " + tag);
        presetOwner.setPhone("+251911223344");
        presetOwner.setPercentage(100.0);
        presetOwner.setRelationshipToBorrower("Guarantor");
        col.setOwners(List.of(presetOwner));

        OwnershipDocument doc = new OwnershipDocument();
        doc.setName("LHC Document");
        doc.setType("Title Deed / Ownership Certificate");
        doc.setFileName("lhc.pdf");
        doc.setStatus("Active");
        col.setDocuments(List.of(doc));

        Map<String, Object> res = cimsService.registerCollateralWithAllocations(col, List.of(), List.of(), List.of(), true, ro.getUsername());
        assertEquals(true, res.get("success"));
        assertNotNull(collateralRepository.findById(col.getId()).orElse(null));
    }

    @Test
    @DisplayName("Preloaded active delegation helper resolves delegate authority cleanly without per-task full scans")
    void preloadedDelegationResolutionWorks() {
        User delegator = seedUser("del_rm_" + tag, "RM", adamaBranch.getName(), "dist-adama-" + tag, "Adama District " + tag, "Corporate Banking", "ALL");
        User delegate = seedUser("del_brmgr_" + tag, "COLLDOCOFF", adamaBranch.getName(), "dist-adama-" + tag, "Adama District " + tag, "Corporate Banking", "ALL");

        Delegation d = new Delegation();
        d.setId("del-" + tag);
        d.setDelegatorId(delegator.getUsername());
        d.setDelegateId(delegate.getUsername());
        d.setStartDate(LocalDate.now().minusDays(1).toString());
        d.setEndDate(LocalDate.now().plusDays(1).toString());
        d.setReason("Annual Leave");
        d.setStatus("Active");
        delegationRepository.save(d);

        WorkflowTask task = workflowTaskRepository.findById("task-sweep-" + tag).orElseThrow();
        List<Delegation> active = workflowAuthorizationService.findActiveDelegationsForDelegate(delegate);
        assertEquals(1, active.size());

        User resolved = workflowAuthorizationService.resolveEffectiveDelegatorForTask(
                delegate, task, active, Map.of(delegator.getUsername().toLowerCase(Locale.ROOT), delegator), new HashMap<>());
        assertNotNull(resolved);
        assertEquals(delegator.getUsername(), resolved.getUsername());
    }

    @Test
    @DisplayName("Admin-configured mandatory document rules resolve across explicit Movable/Financial categories, All Sub-Types, and stem plurals")
    void adminConfiguredDocumentRulesResolveCleanly() {
        MandatoryDocumentRule explicitMovableTitle = new MandatoryDocumentRule(
                "rule-mov-title-" + tag, "Movable Properties", "Movable Ownership Title Certificate", true);
        explicitMovableTitle.setCollateralType("All Sub-Types");
        explicitMovableTitle.setSegment("All Segments");
        explicitMovableTitle.setOwnershipCondition("Any");
        explicitMovableTitle.setApplicabilityCondition("Standard");

        MandatoryDocumentRule vehicleRule = new MandatoryDocumentRule(
                "rule-veh-com-" + tag, "Movable Properties", "Commercial Vehicle Permit", true);
        vehicleRule.setCollateralType("Commercial Vehicle");
        vehicleRule.setSegment("All Segments");

        MandatoryDocumentRule financialRule = new MandatoryDocumentRule(
                "rule-fin-share-" + tag, "Financial Assets", "Share Pledge Certificate", true);
        financialRule.setCollateralType("All Sub-Types");
        financialRule.setSegment("Corporate Banking");
        financialRule.setApplicabilityCondition("Standard");

        List<MandatoryDocumentRule> rules = List.of(explicitMovableTitle, vehicleRule, financialRule);

        Collateral vehicleCol = new Collateral();
        vehicleCol.setCategory("Movable Properties");
        vehicleCol.setType("Vehicles");
        vehicleCol.setOwningSegment("Corporate Banking");
        vehicleCol.setOwnerType("Borrower-owned");

        List<MandatoryDocumentRule> resolvedVehicle = validationService.resolveApplicableDocumentRules(vehicleCol, rules);
        assertTrue(resolvedVehicle.stream().anyMatch(r -> r.getId().equals(explicitMovableTitle.getId())),
                "Explicit Movable Properties rule with 'Title' in name should not be dropped");
        assertTrue(resolvedVehicle.stream().anyMatch(r -> r.getId().equals(vehicleRule.getId())),
                "Singular/plural subtype 'Commercial Vehicle' should match 'Vehicles'");
        assertFalse(resolvedVehicle.stream().anyMatch(r -> r.getId().equals(financialRule.getId())),
                "Financial Assets rule should not appear under Movable Properties");

        Collateral financialCol = new Collateral();
        financialCol.setCategory("Financial Assets");
        financialCol.setType("Marketable Shares - Banks");
        financialCol.setOwningSegment("Corporate Banking");
        financialCol.setOwnerType("Borrower-owned");

        List<MandatoryDocumentRule> resolvedFin = validationService.resolveApplicableDocumentRules(financialCol, rules);
        assertTrue(resolvedFin.stream().anyMatch(r -> r.getId().equals(financialRule.getId())),
                "Financial Assets rule with 'All Sub-Types' and 'Standard' must resolve cleanly");
    }

    @Test
    @DisplayName("Null file_size, version, or is_latest on cims_ownership_documents never breaks /api/state or findAllSummaries")
    void nullDocumentColumnsDoNotBreakStateLoading() throws Exception {
        String colId = "col-null-doc-" + tag;
        Collateral col = new Collateral();
        col.setId(colId);
        col.setCode("COL-NULL-" + tag);
        col.setDescription("Null Doc Safe Collateral");
        col.setCategory("Immovable Properties");
        col.setType("Buildings - Commercial");
        col.setCurrency("ETB");
        col.setOwningSegment("Corporate Banking");
        col.setBankingType("CONVENTIONAL");
        col.setBranch(adamaBranch.getName());
        col.setCustomerId(convCust.getId());
        col.setStatus("Approved");
        collateralRepository.saveAndFlush(col);

        String docId = "doc-null-" + tag;
        jdbcTemplate.update(
                "INSERT INTO cims_ownership_documents (id, name, type, verification_status, collateral_id, upload_date, file_size, version, is_latest) " +
                        "VALUES (?, ?, ?, ?, ?, ?, NULL, 1, NULL)",
                docId, "Legacy Null Doc", "Title Deed", "Verified", colId, LocalDate.now().toString()
        );

        var summaries = ownershipDocumentRepository.findAllSummaries();
        assertTrue(summaries.stream().anyMatch(s -> docId.equals(s.getId())),
                "findAllSummaries should load rows even when file_size/version/is_latest are NULL");
        assertEquals(1, ownershipDocumentRepository.findByCollateralId(colId).size(),
                "Entity hydration should handle NULL file_size/is_latest safely");

        Map<String, Object> fullState = cimsService.getFullState();
        assertNotNull(fullState.get("documents"));

        User hoUser = seedUser("state_ho_" + tag, "SYSADMIN", "Head Office", null, null, "Corporate Banking", "ALL");
        loginAndValidateAllEndpoints(hoUser, "10.88.1.98");
        User roUser = seedUser("state_ro_" + tag, "RO", adamaBranch.getName(), "dist-adama-" + tag, "Adama District " + tag, "Corporate Banking", "CONVENTIONAL");
        loginAndValidateAllEndpoints(roUser, "10.88.1.99");
    }
}
