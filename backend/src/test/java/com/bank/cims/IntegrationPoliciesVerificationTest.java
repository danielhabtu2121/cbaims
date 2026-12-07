package com.bank.cims;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.*;
import com.bank.cims.service.cbs.CbsGateway;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Integration tests covering the binding policy decisions from the integrated CBAIMS build:
 *  - SRMGMT district-only audit & state scope
 *  - SYSADMIN-only DB-persisted CBS mode switching (REAL default <-> SIMULATOR)
 *  - 12-char password policy on new/changed passwords while preserving legacy user login
 *  - Custom-user preservation guard in ConfigurationService.ensureDefaults()
 *  - Canonical RolePermission deduplication in AdminConfigController
 *  - Secondary-collateral InsurancePolicy allocation visibility in CimsService
 *  - Retired internal 2nd-degree promotion + RO external balance refresh
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
public class IntegrationPoliciesVerificationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PasswordEncoder passwordEncoder;

    @Autowired private UserRepository userRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private OrganizationalUnitRepository organizationalUnitRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private SystemParameterRepository systemParameterRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private InsurancePolicyRepository insurancePolicyRepository;
    @Autowired private PolicyCollateralLinkRepository policyCollateralLinkRepository;

    @Autowired private AuthService authService;
    @Autowired private ConfigurationService configurationService;
    @Autowired private CimsService cimsService;
    @Autowired private FirstDegreeSecondDegreeService degreeService;
    @Autowired private CbsGateway cbsGateway;

    private static final String STRONG_PWD = "PolTestPass!2026";

    @AfterEach
    void cleanupRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    private User ensureUser(String id, String username, String role, String branch, String district, String districtId, String rawPwd) {
        User u = userRepository.findByUsernameIgnoreCase(username).orElseGet(User::new);
        if (u.getId() == null) u.setId(id);
        u.setUsername(username);
        u.setFullName(username.toUpperCase());
        u.setPassword(passwordEncoder.encode(rawPwd));
        u.setRole(role);
        u.setBranch(branch);
        u.setDistrict(district);
        u.setDistrictId(districtId);
        u.setSegment("Corporate Banking");
        u.setSegmentIds("Corporate Banking");
        u.setActive(true);
        return userRepository.saveAndFlush(u);
    }

    private OrganizationalUnit ensureDistrict(String id, String code, String name) {
        OrganizationalUnit ou = organizationalUnitRepository.findById(id).orElseGet(OrganizationalUnit::new);
        ou.setId(id);
        ou.setCode(code);
        ou.setName(name);
        ou.setUnitType("DISTRICT");
        ou.setActive(true);
        return organizationalUnitRepository.saveAndFlush(ou);
    }

    private Branch ensureBranch(String id, String code, String name, String districtId) {
        Branch b = branchRepository.findById(id).orElseGet(Branch::new);
        b.setId(id);
        b.setCode(code);
        b.setName(name);
        b.setType("Branch");
        b.setParentDistrictId(districtId);
        b.setCanonicalDistrictId(districtId);
        b.setActive(true);
        return branchRepository.saveAndFlush(b);
    }

    private String login(String username, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "identifier", username,
                                "password", password
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    @Test
    @DisplayName("SRMGMT Audit Trail and Scope: strictly restricted to assigned district")
    void testSrmgmtDistrictRestrictedAuditTrail() throws Exception {
        ensureDistrict("dist-east-t", "DIST-E", "East District");
        ensureDistrict("dist-west-t", "DIST-W", "West District");
        ensureBranch("brn-east-1", "BR-E1", "East Branch One", "dist-east-t");
        ensureBranch("brn-west-1", "BR-W1", "West Branch One", "dist-west-t");

        User srmgmtEast = ensureUser("usr-srm-east", "srmgmt_east", "SRMGMT", "Head Office", "East District", "dist-east-t", STRONG_PWD);
        User roEast = ensureUser("usr-ro-east", "ro_east", "RO", "East Branch One", "East District", "dist-east-t", STRONG_PWD);
        User roWest = ensureUser("usr-ro-west", "ro_west", "RO", "West Branch One", "West District", "dist-west-t", STRONG_PWD);

        AuditLog eastLog = new AuditLog();
        eastLog.setId("aud-east-1");
        eastLog.setTimestamp("2026-12-04T10:00:00");
        eastLog.setUserId(roEast.getUsername());
        eastLog.setUserName(roEast.getUsername());
        eastLog.setRoleCode("RO");
        eastLog.setActionType("EAST_ACTION");
        eastLog.setEntityType("Collateral");
        eastLog.setEntityId("col-east-1");
        eastLog.setComments("East District Audit Entry");
        auditLogRepository.saveAndFlush(eastLog);

        AuditLog westLog = new AuditLog();
        westLog.setId("aud-west-1");
        westLog.setTimestamp("2026-12-04T10:01:00");
        westLog.setUserId(roWest.getUsername());
        westLog.setUserName(roWest.getUsername());
        westLog.setRoleCode("RO");
        westLog.setActionType("WEST_ACTION");
        westLog.setEntityType("Collateral");
        westLog.setEntityId("col-west-1");
        westLog.setComments("West District Audit Entry");
        auditLogRepository.saveAndFlush(westLog);

        String token = login(srmgmtEast.getUsername(), STRONG_PWD);
        MvcResult auditRes = mockMvc.perform(get("/api/audit")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        String body = auditRes.getResponse().getContentAsString();
        assertTrue(body.contains("EAST_ACTION"), "SRMGMT must view audit logs from own district");
        assertFalse(body.contains("WEST_ACTION"), "SRMGMT must NOT view audit logs from another district");
    }

    @Test
    @DisplayName("CBS Mode Switching: Only SYSADMIN can switch and persist mode in DB")
    void testSysAdminOnlyCbsModeSwitchingPersisted() throws Exception {
        ensureUser("usr-pol-sys", "pol_sysadmin", "SYSADMIN", "Head Office", null, null, STRONG_PWD);
        ensureUser("usr-pol-exec", "pol_exec", "EXEC", "Head Office", null, null, STRONG_PWD);
        ensureUser("usr-pol-ro", "pol_ro", "RO", "Bole Special Branch", null, null, STRONG_PWD);

        String sysToken = login("pol_sysadmin", STRONG_PWD);
        String execToken = login("pol_exec", STRONG_PWD);
        String roToken = login("pol_ro", STRONG_PWD);

        String originalMode = cbsGateway.getMode();
        try {
            // Non-SYSADMIN blocked with 403
            mockMvc.perform(post("/api/cbs/mode")
                            .header("Authorization", "Bearer " + execToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"mode\":\"REAL\"}"))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/cbs/mode")
                            .header("Authorization", "Bearer " + roToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"mode\":\"SIMULATOR\"}"))
                    .andExpect(status().isForbidden());

            // SYSADMIN switches to REAL -> persisted
            mockMvc.perform(post("/api/cbs/mode")
                            .header("Authorization", "Bearer " + sysToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"mode\":\"REAL\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.mode").value("REAL"));
            assertEquals("REAL", systemParameterRepository.findById("cbs_integration_mode").orElseThrow().getParamValue());

            // SYSADMIN switches back to SIMULATOR -> persisted
            mockMvc.perform(post("/api/cbs/mode")
                            .header("Authorization", "Bearer " + sysToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"mode\":\"SIMULATOR\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.mode").value("SIMULATOR"));
            assertEquals("SIMULATOR", systemParameterRepository.findById("cbs_integration_mode").orElseThrow().getParamValue());
        } finally {
            cbsGateway.setMode(originalMode);
        }
    }

    @Test
    @DisplayName("Password Policy & Custom User Guard: 12-char min for new/changed passwords; legacy passwords login; no user re-seed")
    void testPasswordPolicyAndUserSeedGuard() throws Exception {
        ensureUser("usr-pol-sys2", "pol_sysadmin2", "SYSADMIN", "Head Office", null, null, STRONG_PWD);
        ensureUser("usr-legacy-8ch", "legacy_user", "RO", "Bole Special Branch", null, null, "pass1234");

        // Guard: when users exist, ensureDefaults must NOT insert rm_user or brmgr_user if absent
        long beforeCount = userRepository.count();
        assertTrue(beforeCount >= 2);
        configurationService.ensureDefaults();
        assertEquals(beforeCount, userRepository.count(), "Existing custom users must never be overwritten or supplemented");

        // Legacy 8-char password continues to authenticate
        String legacyToken = login("legacy_user", "pass1234");
        assertNotNull(legacyToken);

        // New user creation enforces 12-char password policy
        String sysToken = login("pol_sysadmin2", STRONG_PWD);
        mockMvc.perform(post("/api/admin/users/save")
                        .header("Authorization", "Bearer " + sysToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "short_pwd_user",
                                "fullName", "Short Pwd",
                                "password", "Short1!",
                                "role", "RO",
                                "branch", "Bole Special Branch",
                                "active", true
                        ))))
                .andExpect(status().is4xxClientError());

        // Password change enforces 12-char minimum
        assertThrows(IllegalArgumentException.class, () ->
                authService.changePassword("usr-legacy-8ch", "pass1234", "Weak123!", "127.0.0.1"));
    }

    @Test
    @DisplayName("Role-Permission Matrix: Canonical dedup updates in place without duplicates")
    void testRolePermissionDeduplication() throws Exception {
        ensureUser("usr-pol-sys3", "pol_sysadmin3", "SYSADMIN", "Head Office", null, null, STRONG_PWD);
        String sysToken = login("pol_sysadmin3", STRONG_PWD);

        RolePermission perm = new RolePermission();
        perm.setRoleCode("CRO");
        perm.setScreenName("Collateral");
        perm.setCanView(true);
        perm.setCanCreate(true);

        mockMvc.perform(post("/api/admin/permissions/save")
                        .header("Authorization", "Bearer " + sysToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(perm)))
                .andExpect(status().isOk());

        RolePermission perm2 = new RolePermission();
        perm2.setRoleCode("RO");
        perm2.setScreenName("Collateral");
        perm2.setCanView(true);
        perm2.setCanCreate(true);
        perm2.setCanEdit(true);

        mockMvc.perform(post("/api/admin/permissions/save")
                        .header("Authorization", "Bearer " + sysToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(perm2)))
                .andExpect(status().isOk());

        List<RolePermission> matches = rolePermissionRepository.findAll().stream()
                .filter(p -> "RO".equalsIgnoreCase(p.getRoleCode()) && "Collateral".equalsIgnoreCase(p.getScreenName()))
                .toList();
        assertEquals(1, matches.size(), "Must deduplicate CRO/RO permission row on canonical role + screenName");
        assertTrue(matches.get(0).isCanEdit());
    }

    @Test
    @DisplayName("Secondary Collateral Policy Visibility & Retired Internal 2nd-Degree Promotion")
    void testSecondaryCollateralPolicyVisibilityAndRetiredPromotion() throws Exception {
        ensureDistrict("dist-pol-1", "DIST-P1", "Policy Test District");
        ensureBranch("brn-pol-a", "BR-PA", "Branch Alpha", "dist-pol-1");
        ensureBranch("brn-pol-b", "BR-PB", "Branch Beta", "dist-pol-1");

        User roBeta = ensureUser("usr-ro-beta", "ro_beta", "RO", "Branch Beta", "Policy Test District", "dist-pol-1", STRONG_PWD);

        Customer custA = new Customer();
        custA.setId("cst-multi-a");
        custA.setCif("CIF-MULTI-A");
        custA.setName("Alpha Corp");
        custA.setBranch("Branch Alpha");
        custA.setSegment("Corporate Banking");
        customerRepository.saveAndFlush(custA);

        Customer custB = new Customer();
        custB.setId("cst-multi-b");
        custB.setCif("CIF-MULTI-B");
        custB.setName("Beta Corp");
        custB.setBranch("Branch Beta");
        custB.setSegment("Corporate Banking");
        customerRepository.saveAndFlush(custB);

        Collateral colA = new Collateral();
        colA.setId("col-multi-a");
        colA.setCode("COL-MA");
        colA.setCustomerId(custA.getId());
        colA.setBranch("Branch Alpha");
        colA.setOwningSegment("Corporate Banking");
        colA.setValuationAmount(20_000_000.0);
        colA.setCollateralRank("1st");
        colA.setStatus("Active");
        colA.setAuthStat("A");
        collateralRepository.saveAndFlush(colA);

        Collateral colB = new Collateral();
        colB.setId("col-multi-b");
        colB.setCode("COL-MB");
        colB.setCustomerId(custB.getId());
        colB.setBranch("Branch Beta");
        colB.setOwningSegment("Corporate Banking");
        colB.setValuationAmount(15_000_000.0);
        colB.setCollateralRank("2nd");
        colB.setFirstDegreeInternal(false);
        colB.setFirstDegreeHolderName("Awash Bank S.C.");
        colB.setFirstDegreeOutstandingBalance(4_000_000.0);
        colB.setStatus("Active");
        colB.setAuthStat("A");
        collateralRepository.saveAndFlush(colB);

        InsurancePolicy sharedPol = new InsurancePolicy();
        sharedPol.setId("pol-shared-1");
        sharedPol.setPolicyNumber("POL-SHARED-001");
        sharedPol.setCollateralId(colA.getId());
        sharedPol.setCustomerId(custA.getId());
        sharedPol.setInsuredAmount(25_000_000.0);
        sharedPol.setStatus("Active");
        sharedPol.setAuthStat("A");
        insurancePolicyRepository.saveAndFlush(sharedPol);

        PolicyCollateralLink link = new PolicyCollateralLink();
        link.setId("pcl-shared-b");
        link.setPolicyId(sharedPol.getId());
        link.setCollateralId(colB.getId());
        link.setAllocatedInsuredAmount(12_000_000.0);
        link.setAllocationPct(48.0);
        link.setStatus("Active");
        policyCollateralLinkRepository.saveAndFlush(link);

        String roBetaToken = login(roBeta.getUsername(), STRONG_PWD);
        MvcResult policiesRes = mockMvc.perform(get("/api/policies")
                        .header("Authorization", "Bearer " + roBetaToken))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(policiesRes.getResponse().getContentAsString().contains("POL-SHARED-001"),
                "Branch Beta RO must see approved multi-collateral policy linked to secondary collateral COL-MB");

        // Retired internal promotion: unauthorized roles receive 403, authorized MGRCOLLDOC receives 400 Bad Request
        assertEquals(0, degreeService.checkAndFlagSecondDegreePromotion(colA.getId(), "Released", roBeta.getUsername()));
        mockMvc.perform(post("/api/collaterals/" + colB.getId() + "/promote")
                        .header("Authorization", "Bearer " + roBetaToken))
                .andExpect(status().isForbidden());

        User mgrBeta = ensureUser("usr-mgr-beta", "mgr_beta", "MGRCOLLDOC", "Branch Beta", "Policy Test District", "dist-pol-1", STRONG_PWD);
        String mgrBetaToken = login(mgrBeta.getUsername(), STRONG_PWD);
        mockMvc.perform(post("/api/collaterals/" + colB.getId() + "/promote")
                        .header("Authorization", "Bearer " + mgrBetaToken))
                .andExpect(status().isBadRequest());

        // External 2nd-degree balance refresh remains available to RO
        mockMvc.perform(post("/api/collaterals/" + colB.getId() + "/refresh-first-degree-balance")
                        .header("Authorization", "Bearer " + roBetaToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outstandingBalance\":3500000,\"asOfDate\":\"2026-12-01\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }
}
