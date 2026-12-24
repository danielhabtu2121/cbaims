package com.bank.cims;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.*;
import com.bank.cims.service.ad.ActiveDirectoryAuthService;
import com.bank.cims.service.ad.ActiveDirectoryProfile;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
public class AdAuthenticationAndOnboardingIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PasswordEncoder passwordEncoder;

    @Autowired private UserRepository userRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private OrganizationalUnitRepository organizationalUnitRepository;
    @Autowired private BusinessSegmentRepository businessSegmentRepository;
    @Autowired private UserOrgAssignmentRepository userOrgAssignmentRepository;
    @Autowired private AccessRequestRepository accessRequestRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private ApprovalHierarchyConfigRepository approvalHierarchyConfigRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;
    @Autowired private WorkflowAuthorizationService workflowAuthorizationService;

    private int ipSequence = 10;

    @MockBean
    private ActiveDirectoryAuthService activeDirectoryAuthService;

    private OrganizationalUnit hoUnit;
    private OrganizationalUnit distWest;
    private OrganizationalUnit distSouth;
    private OrganizationalUnit distEast;
    private OrganizationalUnit distEmpty;
    private OrganizationalUnit dmtsSector;
    private OrganizationalUnit mfgAgrSector;
    private OrganizationalUnit intlTradeSector;
    private OrganizationalUnit instSector;
    private OrganizationalUnit corpCenterUnit;
    private OrganizationalUnit ifbCorpUnit;

    private Branch boleBranch;
    private Branch jimmaBranch;
    private Branch lonelyBranch;
    private Branch welloChinaRoad;
    private Branch amoudiBranch;
    private Branch welloPremierBranch;
    private Branch ghionBranch;
    private Branch bekloBetBranch;

    private User localSysAdmin;
    private User distDirWest;
    private User distDirSouth;
    private User brmgrBole;
    private User brmgrJimma;
    private User brmgrAmoudi;
    private User srmgmtWest;
    private User dmtsDirector;
    private User mfgAgrDirector;
    private User ifbCorpDirector;
    private User corpCenterDirector;

    @BeforeEach
    void setUp() {
        when(activeDirectoryAuthService.isEnabled()).thenReturn(true);
        when(activeDirectoryAuthService.getAuthMode()).thenReturn("HYBRID");
        when(activeDirectoryAuthService.getSafeDiagnostics()).thenReturn(Map.of("enabled", true, "authMode", "HYBRID"));

        hoUnit = seedOrgUnit("org-ho", "HO", "Head Office", "HEAD_OFFICE", null, null, "ALL");
        distWest = seedOrgUnit("org-dist-west", "WAA", "West Addis Ababa District", "DISTRICT", "org-ho", null, "ALL");
        distSouth = seedOrgUnit("org-dist-south", "SAA", "South Addis Ababa District", "DISTRICT", "org-ho", null, "ALL");
        distEast = seedOrgUnit("org-dist-aa-east", "EAA", "East Addis Ababa District", "DISTRICT", "org-ho", null, "ALL");
        distEmpty = seedOrgUnit("org-dist-empty", "EMP", "Empty Test District", "DISTRICT", "org-ho", null, "ALL");

        dmtsSector = seedOrgUnit("org-corp-trade", "DMTS", "Domestic Trade & Services Sector", "OPERATING_UNIT", "org-ho", "DMTS", "CONVENTIONAL");
        mfgAgrSector = seedOrgUnit("org-corp-agrimfg", "MFG_AGR", "Manufacturing & Agriculture Sector", "OPERATING_UNIT", "org-ho", "MFG_AGR", "CONVENTIONAL");
        intlTradeSector = seedOrgUnit("org-corp-impexp", "INTL_TRADE", "Import & Export Sector", "OPERATING_UNIT", "org-ho", "INTL_TRADE", "CONVENTIONAL");
        instSector = seedOrgUnit("org-corp-inst", "INSTITUTIONAL", "Institutional Banking Sector", "OPERATING_UNIT", "org-ho", "INSTITUTIONAL", "CONVENTIONAL");
        corpCenterUnit = seedOrgUnit("org-corp-center", "CORP-CENTER", "Corporate Center", "OPERATING_UNIT", "org-ho", "CORPORATE_CENTER", "CONVENTIONAL");
        ifbCorpUnit = seedOrgUnit("org-ifb-corp", "IFB-CORP", "IFB Corporate Banking", "OPERATING_UNIT", "org-ho", "IFB_CORPORATE", "IFB");

        boleBranch = seedBranch("br-bole-test", "BOL01", "BOL01", "Bole Special Branch", "org-dist-west");
        jimmaBranch = seedBranch("br-jimma-test", "JIM01", "JIM01", "Jimma Branch", "org-dist-south");
        lonelyBranch = seedBranch("br-lonely-test", "LON01", "LON01", "Lonely Branch", "org-dist-empty");
        welloChinaRoad = seedBranch("br-wello-china", "CBS-770", "770", "Wello Sefer china Road", "org-dist-aa-east");

        amoudiBranch = seedBranch("br-amoudi-test", "CBS-444", "444", "Amoudi Branch", "org-corp-center");
        welloPremierBranch = seedBranch("br-wello-prem", "CBS-237", "237", "Wello Sefer Premier Branch", "org-corp-center");
        ghionBranch = seedBranch("br-ghion-test", "CBS-439", "439", "Ghion Branch", "org-corp-center");
        bekloBetBranch = seedBranch("br-beklo-test", "CBS-001", "001", "Beklo Bet Branch", "org-corp-center");

        seedSegment("seg-corp", "Corporate Banking");
        seedSegment("seg-retail", "Retail Banking");
        seedSegment("seg-msme", "MSME Banking");

        localSysAdmin = seedLocalUser("u-sysadmin-adtest", "sysadmin_test", "SYSADMIN", "Head Office", null, null, null);
        distDirWest = seedLocalUser("u-distdir-west", "distdir_west_test", "DISTDIR", "Head Office", distWest.getId(), distWest.getName(), null);
        distDirSouth = seedLocalUser("u-distdir-south", "distdir_south_test", "DISTDIR", "Head Office", distSouth.getId(), distSouth.getName(), null);
        brmgrBole = seedLocalUser("u-brmgr-bole", "brmgr_bole_test", "BRMGR", boleBranch.getName(), distWest.getId(), distWest.getName(), null);
        brmgrJimma = seedLocalUser("u-brmgr-jimma", "brmgr_jimma_test", "BRMGR", jimmaBranch.getName(), distSouth.getId(), distSouth.getName(), null);
        brmgrAmoudi = seedLocalUser("u-brmgr-amoudi", "brmgr_amoudi_test", "BRMGR", amoudiBranch.getName(), corpCenterUnit.getId(), "Corporate Center", null);
        srmgmtWest = seedLocalUser("u-srmgmt-west", "srmgmt_west_test", "SRMGMT", "Head Office", distWest.getId(), distWest.getName(), null);
        dmtsDirector = seedLocalUser("u-dmts-dir", "dmts_dir_test", "DISTDIR", "Head Office", null, null, "DMTS");
        mfgAgrDirector = seedLocalUser("u-mfg-dir", "mfg_dir_test", "DISTDIR", "Head Office", null, null, "MFG_AGR");
        ifbCorpDirector = seedLocalUser("u-ifb-dir", "ifb_dir_test", "DISTDIR", "Head Office", null, null, "IFB_CORPORATE");
        corpCenterDirector = seedLocalUser("u-cc-dir", "cc_dir_test", "DISTDIR", "Head Office", null, null, "CORPORATE_CENTER");
    }

    @Test
    void authenticationAndSecurityBoundariesWorkAcrossLocalAndAd() throws Exception {
        String adminToken = loginAs("sysadmin_test", "LocalPass#123");
        assertTrue(adminToken.startsWith("cims_tkn."));

        // Invalid AD credentials -> 401
        when(activeDirectoryAuthService.authenticate("unknown.ad", "wrong"))
                .thenReturn(ActiveDirectoryAuthService.AdAuthResult.failure(
                        ActiveDirectoryAuthService.AuthStatus.INVALID_CREDENTIALS, "Invalid Active Directory credentials."));
        mockMvc.perform(post("/api/auth/login").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"unknown.ad\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized());

        // AD Server unavailable -> 503
        when(activeDirectoryAuthService.authenticate("unavail.ad", "Secret#123"))
                .thenReturn(ActiveDirectoryAuthService.AdAuthResult.failure(
                        ActiveDirectoryAuthService.AuthStatus.UNAVAILABLE, "AD unreachable"));
        mockMvc.perform(post("/api/auth/login").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"unavail.ad\",\"password\":\"Secret#123\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AD_UNAVAILABLE"));

        // Existing AD-linked active user authenticates via AD & blocks local password reset
        User adUser = new User();
        adUser.setId("u-ad-linked");
        adUser.setUsername("abebe.linked");
        adUser.setFullName("Abebe Linked");
        adUser.setEmail("abebe.linked@dashenbanksc.com");
        adUser.setRole("RO");
        adUser.setBranch(boleBranch.getName());
        adUser.setDistrict(distWest.getName());
        adUser.setDistrictId(distWest.getId());
        adUser.setSegment("Corporate Banking");
        adUser.setSegmentIds("Corporate Banking");
        adUser.setBankingType("CONVENTIONAL");
        adUser.setActive(true);
        adUser.setAuthSource("ACTIVE_DIRECTORY");
        adUser.setAdObjectGuid("11111111-1111-1111-1111-111111111111");
        adUser.setEmployeeId("EMP-9001");
        adUser.setAdUsername("abebe.linked");
        userRepository.save(adUser);

        ActiveDirectoryProfile linkedProf = new ActiveDirectoryProfile(
                "11111111-1111-1111-1111-111111111111", "EMP-9001", "abebe.linked",
                "abebe.linked@dashenbank.local", "Abebe Linked", "abebe.linked@dashenbanksc.com",
                "+251911000111", "Bole Special Branch", "Relationship Officer", "CN=Abebe,DC=dashenbank,DC=local", false);
        when(activeDirectoryAuthService.authenticate("abebe.linked", "CorpPass#1"))
                .thenReturn(ActiveDirectoryAuthService.AdAuthResult.success(linkedProf));

        MvcResult linkedLogin = mockMvc.perform(post("/api/auth/login").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"abebe.linked\",\"password\":\"CorpPass#1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onboardingRequired").value(false))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.user.authSource").value("ACTIVE_DIRECTORY"))
                .andReturn();

        String linkedToken = objectMapper.readTree(linkedLogin.getResponse().getContentAsString()).get("token").asText();

        mockMvc.perform(post("/api/auth/change-password")
                        .header("Authorization", "Bearer " + linkedToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"CorpPass#1\",\"newPassword\":\"NewPass#999\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"abebe.linked\"}"))
                .andExpect(status().isBadRequest());

        // Deactivated user blocked even when AD succeeds
        adUser.setActive(false);
        userRepository.save(adUser);
        mockMvc.perform(post("/api/auth/login").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"abebe.linked\",\"password\":\"CorpPass#1\"}"))
                .andExpect(status().isForbidden());

        // Manual Approval Authorities admin endpoints must be removed
        mockMvc.perform(get("/api/admin/org-authorities")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/admin/org-authorities/save")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void firstTimeOnboardingPreviewAndBranchManagerApprovalAndCrossBranchIsolation() throws Exception {
        ActiveDirectoryProfile newEmp = new ActiveDirectoryProfile(
                "22222222-2222-2222-2222-222222222222", "EMP-2002", "meron.ro",
                "meron.ro@dashenbank.local", "Meron Tadesse", "meron.ro@dashenbanksc.com",
                "+251911223344", "Ambiguous Dept", "Banking Staff", "CN=Meron,DC=dashenbank,DC=local", false);
        when(activeDirectoryAuthService.authenticate("meron.ro", "AdSecret#2026"))
                .thenReturn(ActiveDirectoryAuthService.AdAuthResult.success(newEmp));

        MvcResult loginRes = mockMvc.perform(post("/api/auth/login").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"meron.ro\",\"password\":\"AdSecret#2026\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onboardingRequired").value(true))
                .andExpect(jsonPath("$.onboardingToken").isNotEmpty())
                .andReturn();

        String onbToken = objectMapper.readTree(loginRes.getResponse().getContentAsString()).get("onboardingToken").asText();

        // Onboarding token strictly blocked from business/admin APIs
        mockMvc.perform(get("/api/customers").header("Authorization", "Bearer " + onbToken)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/users").header("Authorization", "Bearer " + onbToken)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/access-requests/pending").header("Authorization", "Bearer " + onbToken)).andExpect(status().isForbidden());

        // Live approver preview works before submitting and displays Bole Branch Manager
        mockMvc.perform(post("/api/onboarding/preview-approver")
                        .header("Authorization", "Bearer " + onbToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"RO\",\"branch\":\"Bole Special Branch\",\"segment\":\"Retail Banking\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasApprover").value(true))
                .andExpect(jsonPath("$.approvalTier").value("BRANCH_MANAGER"))
                .andExpect(jsonPath("$.requiredApproverRole").value("BRMGR"))
                .andExpect(jsonPath("$.assignedApproverUserId").value(brmgrBole.getId()))
                .andExpect(jsonPath("$.assignedApproverName").value(brmgrBole.getFullName() + " (" + brmgrBole.getUsername() + ")"));

        // Submit RO request for Bole Special Branch
        MvcResult submitRes = mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + onbToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "spoofed_sysadmin",
                                  "role": "RO",
                                  "branch": "Bole Special Branch",
                                  "segment": "Corporate Banking",
                                  "bankingType": "CONVENTIONAL",
                                  "justification": "Assigned as Relationship Officer at Bole Special Branch."
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.adUsername").value("meron.ro"))
                .andExpect(jsonPath("$.accessRequest.approvalTier").value("BRANCH_MANAGER"))
                .andExpect(jsonPath("$.accessRequest.assignedApproverUserId").value(brmgrBole.getId()))
                .andReturn();

        String reqId = objectMapper.readTree(submitRes.getResponse().getContentAsString()).path("accessRequest").path("id").asText();

        // Cross-branch BRMGR (Jimma), Geographic DISTDIR (West), Corp Center DISTDIR, and DMTS DISTDIR CANNOT approve Bole RO
        for (String unauthorizedUser : List.of("brmgr_jimma_test", "distdir_west_test", "cc_dir_test", "dmts_dir_test")) {
            String tok = loginAs(unauthorizedUser, "LocalPass#123");
            mockMvc.perform(post("/api/access-requests/" + reqId + "/approve")
                            .header("Authorization", "Bearer " + tok)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isForbidden());
        }

        // Bole BRMGR CANNOT escalate role or move user to another branch or assign a sector
        String boleToken = loginAs("brmgr_bole_test", "LocalPass#123");
        mockMvc.perform(post("/api/access-requests/" + reqId + "/approve")
                        .header("Authorization", "Bearer " + boleToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approvedRole\":\"BRMGR\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/access-requests/" + reqId + "/approve")
                        .header("Authorization", "Bearer " + boleToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approvedBranch\":\"Jimma Branch\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/access-requests/" + reqId + "/approve")
                        .header("Authorization", "Bearer " + boleToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approvedProcessingCenter\":\"DMTS\"}"))
                .andExpect(status().isForbidden());

        // Bole BRMGR approves within scope -> provisions user cleanly
        mockMvc.perform(post("/api/access-requests/" + reqId + "/approve")
                        .header("Authorization", "Bearer " + boleToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approvedRole\":\"RO\",\"comments\":\"Verified Bole branch posting\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.status").value("APPROVED"))
                .andExpect(jsonPath("$.provisionedUser.branch").value("Bole Special Branch"));

        User provisioned = userRepository.findByUsernameIgnoreCase("meron.ro").orElseThrow();
        assertNull(provisioned.getPassword());
        assertEquals(distWest.getId(), provisioned.getDistrictId());
        assertFalse(userOrgAssignmentRepository.findByUserIdAndActiveTrue(provisioned.getId()).isEmpty());

        for (AuditLog al : auditLogRepository.findAll()) {
            String blob = al.getOldValue() + " " + al.getNewValue() + " " + al.getComments();
            assertFalse(blob.contains("AdSecret#2026"));
        }
    }

    @Test
    void allSysadminRolesIncludingHodeptAndMixedRolesRouteStrictlyToSysadmin() throws Exception {
        String adminToken = loginAs("sysadmin_test", "LocalPass#123");
        String distWestToken = loginAs("distdir_west_test", "LocalPass#123");
        String boleToken = loginAs("brmgr_bole_test", "LocalPass#123");

        List<String> sysadminRoles = List.of(
                "EXEC", "SYSADMIN", "SRMGMT", "HODEPT", "DISTDIR",
                "MGRCOLLDOC", "COLLDOCOFF", "COMPLIANCE", "RISK", "AUDITOR", "RDONLY", "RONLY"
        );
        for (int i = 0; i < sysadminRoles.size(); i++) {
            String role = sysadminRoles.get(i);
            String guid = String.format("44444444-4444-4444-4444-%012d", i + 1);
            String uname = "sys_role_" + role.toLowerCase();
            String tok = authenticateNewAdUser(guid, uname, "User " + role);
            String extra = (role.equals("DISTDIR") || role.equals("SRMGMT"))
                    ? ",\"district\":\"West Addis Ababa District\",\"districtId\":\"org-dist-west\""
                    : "";
            MvcResult res = mockMvc.perform(post("/api/onboarding/access-requests")
                            .header("Authorization", "Bearer " + tok)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"role\":\"" + role + "\"" + extra + ",\"branch\":\"Bole Special Branch\",\"segment\":\"Corporate Banking\",\"bankingType\":\"ALL\",\"justification\":\"Role test\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.accessRequest.approvalTier").value("SYSADMIN"))
                    .andExpect(jsonPath("$.accessRequest.requiredApproverRole").value("SYSADMIN"))
                    .andExpect(jsonPath("$.accessRequest.assignedApproverUserId").value(localSysAdmin.getId()))
                    .andExpect(jsonPath("$.accessRequest.requestedRole").value(role.equals("RONLY") ? "RDONLY" : role))
                    .andReturn();
            String reqId = objectMapper.readTree(res.getResponse().getContentAsString()).path("accessRequest").path("id").asText();

            // Non-SYSADMINs cannot approve
            mockMvc.perform(post("/api/access-requests/" + reqId + "/approve")
                            .header("Authorization", "Bearer " + distWestToken)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/access-requests/" + reqId + "/approve")
                            .header("Authorization", "Bearer " + boleToken)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden());

            if (role.equals("HODEPT") || role.equals("SRMGMT")) {
                mockMvc.perform(post("/api/access-requests/" + reqId + "/approve")
                                .header("Authorization", "Bearer " + adminToken)
                                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.accessRequest.status").value("APPROVED"));
            }
        }

        // Mixed role RO,SYSADMIN must still route to SYSADMIN
        String mixedTok = authenticateNewAdUser("44444444-4444-4444-9999-000000000001", "mixed.role", "Mixed User");
        mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + mixedTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"RO,SYSADMIN\",\"branch\":\"Bole Special Branch\",\"segment\":\"Corporate Banking\",\"justification\":\"Mixed\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.approvalTier").value("SYSADMIN"));

        // Verify provisioned SRMGMT preserves existing district-scoped workflow approval capability
        User provisionedSrmgmt = userRepository.findByUsernameIgnoreCase("sys_role_srmgmt").orElseThrow();
        ApprovalHierarchyConfig srmgmtCfg = new ApprovalHierarchyConfig();
        srmgmtCfg.setId("ahc-srmgmt-verify");
        srmgmtCfg.setWorkflowName("SRMGMT Release Verification");
        srmgmtCfg.setWorkflowKind("NORMAL");
        srmgmtCfg.setTransactionType("Collateral");
        srmgmtCfg.setRequestTypeScope("Release");
        srmgmtCfg.setHierarchyLevel("District");
        srmgmtCfg.setLevel1Role("SRMGMT");
        srmgmtCfg.setApprovalLevels(1);
        srmgmtCfg.setActive(true);
        approvalHierarchyConfigRepository.save(srmgmtCfg);

        Collateral srmgmtCol = new Collateral();
        srmgmtCol.setId("col-srmgmt-verify");
        srmgmtCol.setCode("COL-SRMGMT-001");
        srmgmtCol.setValuationAmount(1_000_000.0);
        srmgmtCol.setBranch(boleBranch.getName());
        srmgmtCol.setBankingType("CONVENTIONAL");
        collateralRepository.save(srmgmtCol);

        WorkflowTask srmgmtTask = new WorkflowTask();
        srmgmtTask.setId("wt-srmgmt-verify");
        srmgmtTask.setWorkflowConfigId(srmgmtCfg.getId());
        srmgmtTask.setEntityType("Collateral");
        srmgmtTask.setEntityId("col-srmgmt-verify");
        srmgmtTask.setActionType("Release");
        srmgmtTask.setCandidateRole("SRMGMT");
        srmgmtTask.setOriginBranch(boleBranch.getName());
        srmgmtTask.setOriginDistrict(distWest.getName());
        srmgmtTask.setMakerId("other_ro");
        srmgmtTask.setStatus("Pending");
        workflowTaskRepository.save(srmgmtTask);

        User verifiedApprover = workflowAuthorizationService.assertCanApprove(provisionedSrmgmt.getUsername(), srmgmtTask.getId());
        assertEquals(provisionedSrmgmt.getId(), verifiedApprover.getId());
    }

    @Test
    void allFourCorporateCenterBranchesRouteStrictlyToCorporateCenterDirector() throws Exception {
        String ccDirToken = loginAs("cc_dir_test", "LocalPass#123");
        String brmgrAmoudiToken = loginAs("brmgr_amoudi_test", "LocalPass#123");
        String distWestToken = loginAs("distdir_west_test", "LocalPass#123");
        String dmtsDirToken = loginAs("dmts_dir_test", "LocalPass#123");

        List<Branch> ccBranches = List.of(amoudiBranch, welloPremierBranch, ghionBranch, bekloBetBranch);
        for (int i = 0; i < ccBranches.size(); i++) {
            Branch b = ccBranches.get(i);
            String role = (i % 2 == 0) ? "RO" : "RM";
            // Alternate Corporate and Retail to verify Retail staff at CC branches STILL route to CC DISTDIR while keeping processingCenter=null
            String seg = (i == 1) ? "Retail Banking" : "Corporate Banking";
            String tok = authenticateNewAdUser(
                    String.format("55555555-0000-0000-0000-%012d", i + 1),
                    "cc_user_" + i,
                    "CC User " + i);

            // Preview shows Corporate Center Director
            mockMvc.perform(post("/api/onboarding/preview-approver")
                            .header("Authorization", "Bearer " + tok)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"role\":\"" + role + "\",\"branch\":\"" + b.getName() + "\",\"segment\":\"" + seg + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.hasApprover").value(true))
                    .andExpect(jsonPath("$.approvalTier").value("CORPORATE_CENTER_DIRECTOR"))
                    .andExpect(jsonPath("$.requiredApproverRole").value("DISTDIR"))
                    .andExpect(jsonPath("$.assignedApproverUserId").value(corpCenterDirector.getId()));

            MvcResult submit = mockMvc.perform(post("/api/onboarding/access-requests")
                            .header("Authorization", "Bearer " + tok)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"role\":\"" + role + "\",\"branch\":\"" + b.getName() + "\",\"segment\":\"" + seg + "\",\"justification\":\"CC test\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.accessRequest.approvalTier").value("CORPORATE_CENTER_DIRECTOR"))
                    .andExpect(jsonPath("$.accessRequest.assignedApproverUserId").value(corpCenterDirector.getId()))
                    .andReturn();
            String reqId = objectMapper.readTree(submit.getResponse().getContentAsString()).path("accessRequest").path("id").asText();

            // Amoudi BRMGR, Geographic DISTDIR, and DMTS Sector DISTDIR CANNOT approve Corporate Center requests
            mockMvc.perform(post("/api/access-requests/" + reqId + "/approve")
                            .header("Authorization", "Bearer " + brmgrAmoudiToken)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/access-requests/" + reqId + "/approve")
                            .header("Authorization", "Bearer " + distWestToken)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/access-requests/" + reqId + "/approve")
                            .header("Authorization", "Bearer " + dmtsDirToken)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden());

            // CC Director CANNOT move user out of Corporate Center branches
            mockMvc.perform(post("/api/access-requests/" + reqId + "/approve")
                            .header("Authorization", "Bearer " + ccDirToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"approvedBranch\":\"Bole Special Branch\"}"))
                    .andExpect(status().isForbidden());

            // CC Director approves cleanly
            MvcResult approved = mockMvc.perform(post("/api/access-requests/" + reqId + "/approve")
                            .header("Authorization", "Bearer " + ccDirToken)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.provisionedUser.branch").value(b.getName()))
                    .andReturn();
            JsonNode provUser = objectMapper.readTree(approved.getResponse().getContentAsString()).path("provisionedUser");
            if ("Retail Banking".equals(seg)) {
                assertTrue(provUser.path("processingCenter").isNull() || provUser.path("processingCenter").asText().isBlank(),
                        "Retail user at Corporate Center branch must keep processingCenter=null for data scope");
            } else {
                assertEquals("CORPORATE_CENTER", provUser.path("processingCenter").asText());
            }
        }

        // "Wello Sefer china Road" (770, East Addis) MUST NOT match Corporate Centers
        String chinaTok = authenticateNewAdUser("55555555-0000-0000-0000-000000000099", "wello.china.ro", "China Road RO");
        mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + chinaTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"RO\",\"branch\":\"Wello Sefer china Road\",\"segment\":\"Corporate Banking\",\"justification\":\"Branch test\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.approvalTier").value("BRANCH_MANAGER"));
    }

    @Test
    void corporateSectorsAndDistrictsEnforceStrictIsolationAndMissingApproverStaysPending() throws Exception {
        String dmtsDirToken = loginAs("dmts_dir_test", "LocalPass#123");
        String mfgDirToken = loginAs("mfg_dir_test", "LocalPass#123");
        String ifbDirToken = loginAs("ifb_dir_test", "LocalPass#123");
        String ccDirToken = loginAs("cc_dir_test", "LocalPass#123");
        String distWestToken = loginAs("distdir_west_test", "LocalPass#123");
        String distSouthToken = loginAs("distdir_south_test", "LocalPass#123");

        // 1. DMTS RO routes strictly to DMTS Director; MFG_AGR, IFB, CC, and Geographic DISTDIR get 403
        String dmtsTok = authenticateNewAdUser("66666666-0000-0000-0000-000000000001", "dmts.ro.1", "DMTS RO");
        MvcResult dmtsRes = mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + dmtsTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"RO\",\"branch\":\"Head Office\",\"processingCenter\":\"DMTS\",\"segment\":\"Corporate Banking\",\"bankingType\":\"CONVENTIONAL\",\"justification\":\"DMTS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.approvalTier").value("SECTOR_DIRECTOR"))
                .andExpect(jsonPath("$.accessRequest.assignedApproverUserId").value(dmtsDirector.getId()))
                .andReturn();
        String dmtsReqId = objectMapper.readTree(dmtsRes.getResponse().getContentAsString()).path("accessRequest").path("id").asText();

        for (String otherTok : List.of(mfgDirToken, ifbDirToken, ccDirToken, distWestToken)) {
            mockMvc.perform(post("/api/access-requests/" + dmtsReqId + "/approve")
                            .header("Authorization", "Bearer " + otherTok)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden());
        }
        // DMTS Director cannot move request to MFG_AGR or an operating branch
        mockMvc.perform(post("/api/access-requests/" + dmtsReqId + "/approve")
                        .header("Authorization", "Bearer " + dmtsDirToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approvedProcessingCenter\":\"MFG_AGR\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/access-requests/" + dmtsReqId + "/approve")
                        .header("Authorization", "Bearer " + dmtsDirToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approvedBranch\":\"Bole Special Branch\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/access-requests/" + dmtsReqId + "/approve")
                        .header("Authorization", "Bearer " + dmtsDirToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provisionedUser.processingCenter").value("DMTS"));

        // 2. IFB_CORPORATE RM routes strictly to IFB Corporate Director
        String ifbTok = authenticateNewAdUser("66666666-0000-0000-0000-000000000002", "ifb.rm.1", "IFB RM");
        MvcResult ifbRes = mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + ifbTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"RM\",\"branch\":\"Head Office\",\"processingCenter\":\"IFB_CORPORATE\",\"segment\":\"Corporate Banking\",\"bankingType\":\"IFB\",\"justification\":\"IFB Corp\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.approvalTier").value("IFB_CORPORATE_DIRECTOR"))
                .andExpect(jsonPath("$.accessRequest.assignedApproverUserId").value(ifbCorpDirector.getId()))
                .andReturn();
        String ifbReqId = objectMapper.readTree(ifbRes.getResponse().getContentAsString()).path("accessRequest").path("id").asText();
        mockMvc.perform(post("/api/access-requests/" + ifbReqId + "/approve")
                        .header("Authorization", "Bearer " + dmtsDirToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/access-requests/" + ifbReqId + "/approve")
                        .header("Authorization", "Bearer " + ifbDirToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provisionedUser.processingCenter").value("IFB_CORPORATE"));

        // 3. Missing Sector Director (INTL_TRADE has no DISTDIR) -> stays PENDING_APPROVAL with warning; other directors blocked
        String intlTok = authenticateNewAdUser("66666666-0000-0000-0000-000000000003", "intl.ro.1", "INTL RO");
        MvcResult intlRes = mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + intlTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"RO\",\"branch\":\"Head Office\",\"processingCenter\":\"INTL_TRADE\",\"segment\":\"Corporate Banking\",\"bankingType\":\"CONVENTIONAL\",\"justification\":\"INTL\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.accessRequest.assignedApproverUserId").doesNotExist())
                .andExpect(jsonPath("$.accessRequest.routingWarning").isNotEmpty())
                .andReturn();
        String intlReqId = objectMapper.readTree(intlRes.getResponse().getContentAsString()).path("accessRequest").path("id").asText();
        mockMvc.perform(post("/api/access-requests/" + intlReqId + "/approve")
                        .header("Authorization", "Bearer " + dmtsDirToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());

        // 4. Head Office RO without sector -> 400; BRMGR with sector -> 400
        String badHoTok = authenticateNewAdUser("66666666-0000-0000-0000-000000000004", "bad.ho.ro", "Bad HO");
        mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + badHoTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"RO\",\"branch\":\"Head Office\",\"segment\":\"Corporate Banking\",\"justification\":\"Missing sector\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + badHoTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"BRMGR\",\"branch\":\"Head Office\",\"processingCenter\":\"DMTS\",\"segment\":\"Corporate Banking\",\"justification\":\"Invalid BRMGR\"}"))
                .andExpect(status().isBadRequest());

        // 5. Geographical District BRMGR -> same district DISTDIR only (never SRMGMT, never other district)
        String brTok = authenticateNewAdUser("77777777-0000-0000-0000-000000000001", "new.bole.brmgr", "New Bole BRMGR");
        MvcResult brRes = mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + brTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"BRMGR\",\"branch\":\"Bole Special Branch\",\"segment\":\"Corporate Banking\",\"justification\":\"Bole Mgr\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.approvalTier").value("DISTRICT_DIRECTOR"))
                .andExpect(jsonPath("$.accessRequest.assignedApproverUserId").value(distDirWest.getId()))
                .andReturn();
        String brReqId = objectMapper.readTree(brRes.getResponse().getContentAsString()).path("accessRequest").path("id").asText();
        assertNotEquals(srmgmtWest.getId(), objectMapper.readTree(brRes.getResponse().getContentAsString()).path("accessRequest").path("assignedApproverUserId").asText());

        // Cross-district South DISTDIR and Sector DISTDIR get 403
        for (String badTok : List.of(distSouthToken, dmtsDirToken, ccDirToken)) {
            mockMvc.perform(post("/api/access-requests/" + brReqId + "/approve")
                            .header("Authorization", "Bearer " + badTok)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden());
        }
        // West DISTDIR cannot move Bole BRMGR to Jimma (South District)
        mockMvc.perform(post("/api/access-requests/" + brReqId + "/approve")
                        .header("Authorization", "Bearer " + distWestToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approvedBranch\":\"Jimma Branch\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/access-requests/" + brReqId + "/approve")
                        .header("Authorization", "Bearer " + distWestToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provisionedUser.branch").value("Bole Special Branch"));

        // 6. Missing BRMGR & missing Geographic DISTDIR remain pending with clear warning
        String lonelyRoTok = authenticateNewAdUser("77777777-0000-0000-0000-000000000002", "lonely.ro", "Lonely RO");
        mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + lonelyRoTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"RO\",\"branch\":\"Lonely Branch\",\"segment\":\"Retail Banking\",\"justification\":\"No BRMGR\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.accessRequest.assignedApproverUserId").doesNotExist())
                .andExpect(jsonPath("$.accessRequest.routingWarning").isNotEmpty());

        String lonelyMgrTok = authenticateNewAdUser("77777777-0000-0000-0000-000000000003", "lonely.brmgr", "Lonely BRMGR");
        mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + lonelyMgrTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"BRMGR\",\"branch\":\"Lonely Branch\",\"segment\":\"Retail Banking\",\"justification\":\"No DISTDIR\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.accessRequest.assignedApproverUserId").doesNotExist())
                .andExpect(jsonPath("$.accessRequest.routingWarning").isNotEmpty());

        // 7. Reassigning a formerly assigned approver immediately revokes approval authority (no stale ID bypass)
        String transferTok = authenticateNewAdUser("77777777-0000-0000-0000-000000000004", "stale.check.ro", "Stale Check RO");
        MvcResult staleRes = mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + transferTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"RO\",\"branch\":\"Bole Special Branch\",\"segment\":\"Retail Banking\",\"justification\":\"Stale test\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.assignedApproverUserId").value(brmgrBole.getId()))
                .andReturn();
        String staleReqId = objectMapper.readTree(staleRes.getResponse().getContentAsString()).path("accessRequest").path("id").asText();

        brmgrBole.setBranch(jimmaBranch.getName());
        brmgrBole.setDistrictId(distSouth.getId());
        brmgrBole.setDistrict(distSouth.getName());
        userRepository.save(brmgrBole);

        String transferredBrmgrToken = loginAs("brmgr_bole_test", "LocalPass#123");
        mockMvc.perform(post("/api/access-requests/" + staleReqId + "/approve")
                        .header("Authorization", "Bearer " + transferredBrmgrToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void selfApprovalAndBuiltInHierarchyCircularApprovalAreBlocked() throws Exception {
        // Self-approval blocked
        AccessRequest selfReq = new AccessRequest();
        selfReq.setId("acr-self-1");
        selfReq.setRequestNumber("AR-2026-SELF01");
        selfReq.setAdObjectGuid("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        selfReq.setAdUsername(brmgrBole.getUsername());
        selfReq.setFullName(brmgrBole.getFullName());
        selfReq.setRequestedRole("RO");
        selfReq.setRequestedBranch(boleBranch.getName());
        selfReq.setRequestedBranchId(boleBranch.getId());
        selfReq.setRequestedSegment("Corporate Banking");
        selfReq.setRequestedBankingType("ALL");
        selfReq.setJustification("Self test");
        selfReq.setStatus("PENDING_APPROVAL");
        selfReq.setApprovalTier("BRANCH_MANAGER");
        selfReq.setRequiredApproverRole("BRMGR");
        accessRequestRepository.save(selfReq);

        String boleToken = loginAs("brmgr_bole_test", "LocalPass#123");
        mockMvc.perform(post("/api/access-requests/" + selfReq.getId() + "/approve")
                        .header("Authorization", "Bearer " + boleToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());

        // Circular check via built-in hierarchy: requester is already active DISTDIR of West Addis -> another West DISTDIR cannot approve
        User secondDistWest = seedLocalUser("u-distdir-west-2", "distdir_west_2", "DISTDIR", "Head Office", distWest.getId(), distWest.getName(), null);
        AccessRequest circReq = new AccessRequest();
        circReq.setId("acr-circ-1");
        circReq.setRequestNumber("AR-2026-CIRC01");
        circReq.setAdObjectGuid("88888888-8888-8888-8888-888888888888");
        circReq.setAdUsername(distDirWest.getUsername());
        circReq.setFullName(distDirWest.getFullName());
        circReq.setRequestedRole("BRMGR");
        circReq.setRequestedBranch(boleBranch.getName());
        circReq.setRequestedBranchId(boleBranch.getId());
        circReq.setRequestedDistrict(distWest.getName());
        circReq.setRequestedDistrictId(distWest.getId());
        circReq.setRequestedSegment("Corporate Banking");
        circReq.setRequestedBankingType("ALL");
        circReq.setJustification("Circular check");
        circReq.setStatus("PENDING_APPROVAL");
        circReq.setApprovalTier("DISTRICT_DIRECTOR");
        circReq.setRequiredApproverRole("DISTDIR");
        accessRequestRepository.save(circReq);

        String secondWestTok = loginAs(secondDistWest.getUsername(), "LocalPass#123");
        mockMvc.perform(post("/api/access-requests/" + circReq.getId() + "/approve")
                        .header("Authorization", "Bearer " + secondWestTok)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor nextIp() {
        final String ip = "10.10." + (ipSequence / 200) + "." + ((ipSequence++ % 200) + 1);
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private String loginAs(String username, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/auth/login").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
        return json.get("token").asText();
    }

    private String authenticateNewAdUser(String guid, String username, String fullName) throws Exception {
        ActiveDirectoryProfile prof = new ActiveDirectoryProfile(
                guid, "EMP-" + Math.abs(guid.hashCode() % 9999), username,
                username + "@dashenbank.local", fullName, username + "@dashenbanksc.com",
                "+251911000000", null, null, "CN=" + username + ",DC=dashenbank,DC=local", false);
        when(activeDirectoryAuthService.authenticate(username, "AdPass#123"))
                .thenReturn(ActiveDirectoryAuthService.AdAuthResult.success(prof));
        MvcResult res = mockMvc.perform(post("/api/auth/login").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"" + username + "\",\"password\":\"AdPass#123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onboardingRequired").value(true))
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("onboardingToken").asText();
    }

    private void seedSegment(String id, String name) {
        if (businessSegmentRepository.findByName(name).isEmpty()) {
            BusinessSegment seg = new BusinessSegment();
            seg.setId(id);
            seg.setName(name);
            seg.setActive(true);
            businessSegmentRepository.save(seg);
        }
    }

    private OrganizationalUnit seedOrgUnit(String id, String code, String name, String type, String parentId, String cpc, String bt) {
        OrganizationalUnit ou = organizationalUnitRepository.findById(id).orElseGet(OrganizationalUnit::new);
        ou.setId(id);
        ou.setCode(code);
        ou.setName(name);
        ou.setUnitType(type);
        ou.setParentId(parentId);
        ou.setProcessingCenterCode(cpc);
        ou.setDefaultBankingType(bt);
        ou.setActive(true);
        return organizationalUnitRepository.save(ou);
    }

    private Branch seedBranch(String id, String code, String cbsCode, String name, String distId) {
        Branch b = branchRepository.findById(id).orElseGet(Branch::new);
        b.setId(id);
        b.setCode(code);
        b.setCbsBranchCode(cbsCode);
        b.setName(name);
        b.setType("Branch");
        b.setParentDistrictId(distId);
        b.setCanonicalDistrictId(distId);
        b.setActive(true);
        return branchRepository.save(b);
    }

    private User seedLocalUser(String id, String username, String role, String branch, String distId, String distName, String cpc) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        u.setFullName(username + " Full");
        u.setEmail(username + "@dashenbanksc.com");
        u.setPassword(passwordEncoder.encode("LocalPass#123"));
        u.setRole(role);
        u.setBranch(branch);
        u.setDistrictId(distId);
        u.setDistrict(distName);
        u.setProcessingCenter(cpc);
        u.setSegment("Corporate Banking");
        u.setSegmentIds("Corporate Banking");
        u.setBankingType("ALL");
        u.setActive(true);
        u.setAuthSource("LOCAL");
        return userRepository.save(u);
    }
}
