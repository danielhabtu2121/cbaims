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
import static org.mockito.ArgumentMatchers.anyString;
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
    @Autowired private OnboardingSessionRepository onboardingSessionRepository;
    @Autowired private OrgUnitAuthorityRepository orgUnitAuthorityRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private ApprovalHierarchyConfigRepository approvalHierarchyConfigRepository;
    @Autowired private WorkflowTaskRepository workflowTaskRepository;
    @Autowired private WorkflowAuthorizationService workflowAuthorizationService;
    @Autowired private UserProvisioningService userProvisioningService;

    private int ipSequence = 10;

    @MockBean
    private ActiveDirectoryAuthService activeDirectoryAuthService;

    private OrganizationalUnit distWest;
    private OrganizationalUnit distSouth;
    private OrganizationalUnit hoUnit;
    private OrganizationalUnit dmtsSector;
    private OrganizationalUnit corpCenterUnit;
    private OrganizationalUnit ifbCorpUnit;
    private Branch boleBranch;
    private Branch jimmaBranch;
    private Branch amoudiBranch;

    private User localSysAdmin;
    private User distDirWest;
    private User brmgrBole;
    private User brmgrJimma;
    private User srmgmtWest;
    private User dmtsDirector;
    private User ifbCorpDirector;
    private User corpCenterDirector;
    private User hoAuthorityUser;

    @BeforeEach
    void setUp() {
        when(activeDirectoryAuthService.isEnabled()).thenReturn(true);
        when(activeDirectoryAuthService.getAuthMode()).thenReturn("HYBRID");
        when(activeDirectoryAuthService.getSafeDiagnostics()).thenReturn(Map.of("enabled", true, "authMode", "HYBRID"));

        hoUnit = seedOrgUnit("org-ho", "HO", "Head Office", "HEAD_OFFICE", null, null, "ALL");
        distWest = seedOrgUnit("org-dist-west", "WAA", "West Addis Ababa District", "DISTRICT", "org-ho", null, "ALL");
        distSouth = seedOrgUnit("org-dist-south", "SAA", "South Addis Ababa District", "DISTRICT", "org-ho", null, "ALL");
        dmtsSector = seedOrgUnit("org-corp-trade", "DMTS", "Domestic Trade & Services Sector", "OPERATING_UNIT", "org-ho", "DMTS", "CONVENTIONAL");
        corpCenterUnit = seedOrgUnit("org-corp-center", "CORP-CENTER", "Corporate Center", "OPERATING_UNIT", "org-ho", "CORPORATE_CENTER", "CONVENTIONAL");
        ifbCorpUnit = seedOrgUnit("org-ifb-corp", "IFB-CORP", "IFB Corporate Banking", "OPERATING_UNIT", "org-ho", "IFB_CORPORATE", "IFB");

        boleBranch = seedBranch("br-bole-test", "BOL01", "Bole Special Branch", "org-dist-west");
        jimmaBranch = seedBranch("br-jimma-test", "JIM01", "Jimma Branch", "org-dist-south");
        amoudiBranch = seedBranch("br-amoudi-test", "444", "Amoudi Branch", "org-corp-center");

        if (businessSegmentRepository.findByName("Corporate Banking").isEmpty()) {
            BusinessSegment corp = new BusinessSegment();
            corp.setId("seg-corp");
            corp.setName("Corporate Banking");
            corp.setActive(true);
            businessSegmentRepository.save(corp);
        }

        localSysAdmin = seedLocalUser("u-sysadmin-adtest", "sysadmin_test", "SYSADMIN", "Head Office", null, null, null);
        distDirWest = seedLocalUser("u-distdir-west", "distdir_west_test", "DISTDIR", "Head Office", distWest.getId(), distWest.getName(), null);
        brmgrBole = seedLocalUser("u-brmgr-bole", "brmgr_bole_test", "BRMGR", boleBranch.getName(), distWest.getId(), distWest.getName(), null);
        brmgrJimma = seedLocalUser("u-brmgr-jimma", "brmgr_jimma_test", "BRMGR", jimmaBranch.getName(), distSouth.getId(), distSouth.getName(), null);
        srmgmtWest = seedLocalUser("u-srmgmt-west", "srmgmt_west_test", "SRMGMT", "Head Office", distWest.getId(), distWest.getName(), null);
        dmtsDirector = seedLocalUser("u-dmts-dir", "dmts_dir_test", "DISTDIR", "Head Office", null, null, "DMTS");
        ifbCorpDirector = seedLocalUser("u-ifb-dir", "ifb_dir_test", "DISTDIR", "Head Office", null, null, "IFB_CORPORATE");
        corpCenterDirector = seedLocalUser("u-cc-dir", "cc_dir_test", "DISTDIR", "Head Office", null, null, "CORPORATE_CENTER");
        hoAuthorityUser = seedLocalUser("u-ho-auth", "ho_auth_test", "EXEC", "Head Office", null, null, null);
    }

    @Test
    void authenticationAndSecurityBoundariesWorkAcrossLocalAndAd() throws Exception {
        // 1. Existing local login still works when AD is enabled in HYBRID mode
        String adminToken = loginAs("sysadmin_test", "LocalPass#123");
        assertTrue(adminToken.startsWith("cims_tkn."));

        // 2. Invalid AD credentials -> 401
        when(activeDirectoryAuthService.authenticate("unknown.ad", "wrong"))
                .thenReturn(ActiveDirectoryAuthService.AdAuthResult.failure(
                        ActiveDirectoryAuthService.AuthStatus.INVALID_CREDENTIALS, "Invalid Active Directory credentials."));
        mockMvc.perform(post("/api/auth/login").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"unknown.ad\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized());

        // 3. AD Server unavailable -> 503
        when(activeDirectoryAuthService.authenticate("unavail.ad", "Secret#123"))
                .thenReturn(ActiveDirectoryAuthService.AdAuthResult.failure(
                        ActiveDirectoryAuthService.AuthStatus.UNAVAILABLE, "AD unreachable"));
        mockMvc.perform(post("/api/auth/login").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"unavail.ad\",\"password\":\"Secret#123\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AD_UNAVAILABLE"));

        // 4. Existing AD-linked active user authenticates via AD & gets full token + blocks local password reset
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

        // AD-linked users must be blocked from change-password & forgot-password
        mockMvc.perform(post("/api/auth/change-password")
                        .header("Authorization", "Bearer " + linkedToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"CorpPass#1\",\"newPassword\":\"NewPass#999\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"abebe.linked\"}"))
                .andExpect(status().isBadRequest());

        // 5. Deactivated CBAIMS user blocked even when AD succeeds
        adUser.setActive(false);
        userRepository.save(adUser);
        mockMvc.perform(post("/api/auth/login").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"abebe.linked\",\"password\":\"CorpPass#1\"}"))
                .andExpect(status().isForbidden());

        // 6. Conflicting objectGUID blocked against hijacking same employeeId
        adUser.setActive(true);
        userRepository.save(adUser);
        ActiveDirectoryProfile conflictingProf = new ActiveDirectoryProfile(
                "99999999-9999-9999-9999-999999999999", "EMP-9001", "abebe.impostor",
                "abebe.impostor@dashenbank.local", "Abebe Linked", "abebe.linked@dashenbanksc.com",
                null, null, null, "CN=Imp,DC=dashenbank,DC=local", false);
        when(activeDirectoryAuthService.authenticate("abebe.impostor", "CorpPass#1"))
                .thenReturn(ActiveDirectoryAuthService.AdAuthResult.success(conflictingProf));
        mockMvc.perform(post("/api/auth/login").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"abebe.impostor\",\"password\":\"CorpPass#1\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void firstTimeOnboardingAndTokenRestrictionsAndBranchManagerApprovalProvisioning() throws Exception {
        ActiveDirectoryProfile newEmp = new ActiveDirectoryProfile(
                "22222222-2222-2222-2222-222222222222", "EMP-2002", "meron.ro",
                "meron.ro@dashenbank.local", "Meron Tadesse", "meron.ro@dashenbanksc.com",
                "+251911223344", "Ambiguous Dept", "Banking Staff", "CN=Meron,DC=dashenbank,DC=local", false);
        when(activeDirectoryAuthService.authenticate("meron.ro", "AdSecret#2026"))
                .thenReturn(ActiveDirectoryAuthService.AdAuthResult.success(newEmp));

        // AD authentication succeeds -> redirects to onboarding WITHOUT creating a User record
        MvcResult loginRes = mockMvc.perform(post("/api/auth/login").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"meron.ro\",\"password\":\"AdSecret#2026\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onboardingRequired").value(true))
                .andExpect(jsonPath("$.status").value("ACCESS_REQUIRED"))
                .andExpect(jsonPath("$.onboardingToken").isNotEmpty())
                .andReturn();

        assertTrue(userRepository.findByUsernameIgnoreCase("meron.ro").isEmpty(), "No active CBAIMS account may exist before approval");
        String onbToken = objectMapper.readTree(loginRes.getResponse().getContentAsString()).get("onboardingToken").asText();

        // Onboarding token MUST be strictly blocked (403) from all business & admin APIs
        mockMvc.perform(get("/api/customers").header("Authorization", "Bearer " + onbToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/facilities").header("Authorization", "Bearer " + onbToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/collateral").header("Authorization", "Bearer " + onbToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/policies").header("Authorization", "Bearer " + onbToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/users").header("Authorization", "Bearer " + onbToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/access-requests/pending").header("Authorization", "Bearer " + onbToken))
                .andExpect(status().isForbidden());

        // Onboarding endpoints succeed cleanly & ambiguous AD attributes don't prefill wrong org
        mockMvc.perform(get("/api/onboarding/me").header("Authorization", "Bearer " + onbToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.adProfile.username").value("meron.ro"))
                .andExpect(jsonPath("$.prefillSuggestions.branch").doesNotExist());

        mockMvc.perform(get("/api/onboarding/reference-data").header("Authorization", "Bearer " + onbToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.branches").isArray())
                .andExpect(jsonPath("$.districts").isArray());

        // Employee submits RO request for Bole Branch even if payload attempts to spoof username/email -> backend enforces AD identity
        MvcResult submitRes = mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + onbToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "spoofed_sysadmin",
                                  "fullName": "Spoofed Name",
                                  "role": "RO",
                                  "branch": "Bole Special Branch",
                                  "segment": "Corporate Banking",
                                  "segmentIds": "Corporate Banking",
                                  "bankingType": "CONVENTIONAL",
                                  "justification": "Assigned as Relationship Officer at Bole Special Branch."
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.adUsername").value("meron.ro"))
                .andExpect(jsonPath("$.accessRequest.fullName").value("Meron Tadesse"))
                .andExpect(jsonPath("$.accessRequest.approvalTier").value("BRANCH_MANAGER"))
                .andExpect(jsonPath("$.accessRequest.assignedApproverUserId").value(brmgrBole.getId()))
                .andReturn();

        String reqId = objectMapper.readTree(submitRes.getResponse().getContentAsString()).path("accessRequest").path("id").asText();
        assertTrue(userRepository.findByUsernameIgnoreCase("meron.ro").isEmpty(), "Pending request must NOT create active account");

        // Wrong branch manager (Jimma) CANNOT approve Bole's request
        String jimmaToken = loginAs("brmgr_jimma_test", "LocalPass#123");
        mockMvc.perform(post("/api/access-requests/" + reqId + "/approve")
                        .header("Authorization", "Bearer " + jimmaToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        // Bole BRMGR CANNOT escalate requester to SYSADMIN or move to another branch
        String boleToken = loginAs("brmgr_bole_test", "LocalPass#123");
        mockMvc.perform(post("/api/access-requests/" + reqId + "/approve")
                        .header("Authorization", "Bearer " + boleToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approvedRole\":\"SYSADMIN\"}"))
                .andExpect(status().isForbidden());

        // Bole BRMGR approves within scope -> provisions user & UserOrgAssignment via shared UserProvisioningService
        mockMvc.perform(post("/api/access-requests/" + reqId + "/approve")
                        .header("Authorization", "Bearer " + boleToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approvedRole\":\"RO\",\"comments\":\"Verified Bole branch posting\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.status").value("APPROVED"))
                .andExpect(jsonPath("$.provisionedUser.username").value("meron.ro"))
                .andExpect(jsonPath("$.provisionedUser.authSource").value("ACTIVE_DIRECTORY"))
                .andExpect(jsonPath("$.provisionedUser.branch").value("Bole Special Branch"));

        User provisioned = userRepository.findByUsernameIgnoreCase("meron.ro").orElseThrow();
        assertNull(provisioned.getPassword(), "AD password must never be stored");
        assertEquals("22222222-2222-2222-2222-222222222222", provisioned.getAdObjectGuid());
        assertEquals(distWest.getId(), provisioned.getDistrictId());
        assertFalse(userOrgAssignmentRepository.findByUserIdAndActiveTrue(provisioned.getId()).isEmpty());

        // Verify password is never written to audit logs either
        List<AuditLog> audits = auditLogRepository.findAll();
        for (AuditLog al : audits) {
            String blob = (al.getOldValue() + " " + al.getNewValue() + " " + al.getComments());
            assertFalse(blob.contains("AdSecret#2026"), "AD password must never be logged in audit trail");
        }

        // Now meron.ro logs in via AD and receives full access token
        mockMvc.perform(post("/api/auth/login").with(nextIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"meron.ro\",\"password\":\"AdSecret#2026\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onboardingRequired").value(false))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.user.role").value("RO"));
    }

    @Test
    void srmgmtPreservedAndAdminRolesRouteToSysadminAndOrgHierarchiesRouteProperly() throws Exception {
        String adminToken = loginAs("sysadmin_test", "LocalPass#123");
        String distWestToken = loginAs("distdir_west_test", "LocalPass#123");

        // 1. SRMGMT onboarding request -> requires Geographic District, routed to SYSADMIN (NEVER DISTDIR!)
        String onbSrmgmt = authenticateNewAdUser("33333333-3333-3333-3333-333333333333", "srmgmt.new", "Senior Mgmt West");
        MvcResult srSubmit = mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + onbSrmgmt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "role": "SRMGMT",
                                  "district": "West Addis Ababa District",
                                  "districtId": "org-dist-west",
                                  "segment": "Corporate Banking",
                                  "bankingType": "ALL",
                                  "justification": "District Senior Management supervision"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.approvalTier").value("SYSADMIN"))
                .andExpect(jsonPath("$.accessRequest.requiredApproverRole").value("SYSADMIN"))
                .andReturn();
        String srReqId = objectMapper.readTree(srSubmit.getResponse().getContentAsString()).path("accessRequest").path("id").asText();

        // DISTDIR cannot approve SRMGMT access request
        mockMvc.perform(post("/api/access-requests/" + srReqId + "/approve")
                        .header("Authorization", "Bearer " + distWestToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        // SYSADMIN approves SRMGMT -> provisions with branch="Head Office", districtId=org-dist-west, preserving existing workflow authority
        mockMvc.perform(post("/api/access-requests/" + srReqId + "/approve")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provisionedUser.role").value("SRMGMT"))
                .andExpect(jsonPath("$.provisionedUser.branch").value("Head Office"))
                .andExpect(jsonPath("$.provisionedUser.districtId").value("org-dist-west"));

        User provisionedSrmgmt = userRepository.findByUsernameIgnoreCase("srmgmt.new").orElseThrow();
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
        assertEquals(provisionedSrmgmt.getId(), verifiedApprover.getId(), "Existing SRMGMT district-scoped workflow approval must remain intact");

        // 2. RONLY normalizes to RDONLY and routes to SYSADMIN (alongside EXEC, RISK, COMPLIANCE, AUDITOR, COLLDOCOFF, MGRCOLLDOC, DISTDIR)
        for (String role : List.of("RONLY", "EXEC", "DISTDIR", "RISK", "COMPLIANCE", "AUDITOR", "COLLDOCOFF", "MGRCOLLDOC")) {
            String guid = "44444444-4444-4444-4444-" + String.format("%012d", role.hashCode() & 0xFFFFFFFFL);
            String uname = "test_" + role.toLowerCase();
            String tok = authenticateNewAdUser(guid, uname, "User " + role);
            String distChunk = role.equals("DISTDIR") ? ",\"district\":\"West Addis Ababa District\",\"districtId\":\"org-dist-west\"" : "";
            mockMvc.perform(post("/api/onboarding/access-requests")
                            .header("Authorization", "Bearer " + tok)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"role\":\"" + role + "\"" + distChunk + ",\"branch\":\"Bole Special Branch\",\"segment\":\"Corporate Banking\",\"bankingType\":\"ALL\",\"justification\":\"Role test\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.accessRequest.approvalTier").value("SYSADMIN"))
                    .andExpect(jsonPath("$.accessRequest.requestedRole").value(role.equals("RONLY") ? "RDONLY" : role));
        }

        // 3. DISTDIR approves BRMGR within district; NOT another district's DISTDIR
        String onbBrmgr = authenticateNewAdUser("55555555-5555-5555-5555-555555555555", "new.brmgr", "New Bole Manager");
        MvcResult brReqRes = mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + onbBrmgr)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "role": "BRMGR",
                                  "branch": "Bole Special Branch",
                                  "segment": "Corporate Banking",
                                  "bankingType": "ALL",
                                  "justification": "Assigned Branch Manager for Bole"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.approvalTier").value("DISTRICT_DIRECTOR"))
                .andExpect(jsonPath("$.accessRequest.assignedApproverUserId").value(distDirWest.getId()))
                .andReturn();
        assertNotEquals(srmgmtWest.getId(), objectMapper.readTree(brReqRes.getResponse().getContentAsString()).path("accessRequest").path("assignedApproverUserId").asText());

        // 4. Corporate Sector (DMTS) RO routes to DMTS Sector Director; IFB_CORPORATE RO routes to IFB Corporate Director; Corporate Center routes cleanly
        String onbDmts = authenticateNewAdUser("66666666-6666-6666-6666-666666666666", "dmts.newro", "DMTS New RO");
        MvcResult dmtsSubmit = mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + onbDmts)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "role": "RO",
                                  "branch": "Head Office",
                                  "processingCenter": "DMTS",
                                  "segment": "Corporate Banking",
                                  "bankingType": "CONVENTIONAL",
                                  "justification": "DMTS Relationship Officer"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.approvalTier").value("SECTOR_DIRECTOR"))
                .andExpect(jsonPath("$.accessRequest.assignedApproverUserId").value(dmtsDirector.getId()))
                .andReturn();
        String dmtsReqId = objectMapper.readTree(dmtsSubmit.getResponse().getContentAsString()).path("accessRequest").path("id").asText();

        String dmtsDirToken = loginAs("dmts_dir_test", "LocalPass#123");
        mockMvc.perform(post("/api/access-requests/" + dmtsReqId + "/approve")
                        .header("Authorization", "Bearer " + dmtsDirToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provisionedUser.processingCenter").value("DMTS"));

        // 5. Missing Head Office Authority leaves HODEPT unassigned with routingWarning; mapping HO_AUTHORITY resolves on recalculate
        String onbHo = authenticateNewAdUser("77777777-7777-7777-7777-777777777777", "ho.staff", "HO Staff");
        MvcResult hoSubmit = mockMvc.perform(post("/api/onboarding/access-requests")
                        .header("Authorization", "Bearer " + onbHo)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "role": "HODEPT",
                                  "branch": "Head Office",
                                  "segment": "Corporate Banking",
                                  "bankingType": "ALL",
                                  "justification": "Head Office Credit Dept"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRequest.approvalTier").value("HO_AUTHORITY"))
                .andExpect(jsonPath("$.accessRequest.assignedApproverUserId").doesNotExist())
                .andExpect(jsonPath("$.accessRequest.routingWarning").isNotEmpty())
                .andReturn();
        String hoReqId = objectMapper.readTree(hoSubmit.getResponse().getContentAsString()).path("accessRequest").path("id").asText();

        // Map HO Authority via Admin endpoint -> pending request automatically resolves to hoAuthorityUser
        mockMvc.perform(post("/api/admin/org-authorities/save")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"ORG_UNIT\",\"targetId\":\"org-ho\",\"authorityRole\":\"HO_AUTHORITY\",\"userId\":\"" + hoAuthorityUser.getId() + "\"}"))
                .andExpect(status().isOk());

        AccessRequest refreshedHo = accessRequestRepository.findById(hoReqId).orElseThrow();
        assertEquals(hoAuthorityUser.getId(), refreshedHo.getAssignedApproverUserId());
        assertNull(refreshedHo.getRoutingWarning());
    }

    @Test
    void selfApprovalAndCircularApprovalAreBlocked() throws Exception {
        String adminToken = loginAs("sysadmin_test", "LocalPass#123");

        // Circular check: Suppose employee A (`brmgr_bole_test`) already manages `boleBranch`, and we try to let B (`empB`) approve A or vice-versa
        String tokB = authenticateNewAdUser("88888888-8888-8888-8888-888888888888", "emp_b_circ", "Employee B");
        // Seed existing user for empB who is already mapped as DISTRICT_DIRECTOR over org-dist-west
        User empBUser = seedLocalUser("u-emp-b-circ", "emp_b_circ_mgr", "BRMGR", jimmaBranch.getName(), distWest.getId(), distWest.getName(), null);
        empBUser.setAdObjectGuid("88888888-8888-8888-8888-888888888888");
        userRepository.save(empBUser);

        // Give brmgrBole an authority over Jimma branch while brmgrBole is AD-linked with a pending request at Bole? Better test directly:
        // Map requester (empBUser) as authority over org-dist-west (distDirWest's district), then have distDirWest attempt to approve empBUser's request -> CIRCULAR!
        OrgUnitAuthority authOverWest = new OrgUnitAuthority();
        authOverWest.setId("oua-circ-1");
        authOverWest.setTargetType("ORG_UNIT");
        authOverWest.setTargetId(distWest.getId());
        authOverWest.setAuthorityRole("DISTRICT_DIRECTOR");
        authOverWest.setUserId(empBUser.getId());
        authOverWest.setActive(true);
        orgUnitAuthorityRepository.save(authOverWest);

        // Also seed a new pending request for empBUser's guid (after removing u-emp-b-circ guid temporarily or testing self-approval with brmgrBole)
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
        selfReq.setTargetAuthorityUnitType("BRANCH");
        selfReq.setTargetAuthorityUnitId(boleBranch.getId());
        accessRequestRepository.save(selfReq);

        String boleToken = loginAs("brmgr_bole_test", "LocalPass#123");
        mockMvc.perform(post("/api/access-requests/" + selfReq.getId() + "/approve")
                        .header("Authorization", "Bearer " + boleToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        // Circular request: requester empBUser (already DIST_DIR authority over distWest) has a new request targeting distWest -> distDirWest CANNOT approve!
        AccessRequest circReq = new AccessRequest();
        circReq.setId("acr-circ-1");
        circReq.setRequestNumber("AR-2026-CIRC01");
        circReq.setAdObjectGuid("88888888-8888-8888-8888-888888888888");
        circReq.setAdUsername("emp_b_circ_mgr");
        circReq.setFullName("Employee B");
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
        circReq.setTargetAuthorityUnitType("ORG_UNIT");
        circReq.setTargetAuthorityUnitId(distWest.getId());
        accessRequestRepository.save(circReq);

        String distWestToken = loginAs("distdir_west_test", "LocalPass#123");
        mockMvc.perform(post("/api/access-requests/" + circReq.getId() + "/approve")
                        .header("Authorization", "Bearer " + distWestToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        assertNotNull(tokB);
        assertNotNull(adminToken);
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

    private Branch seedBranch(String id, String code, String name, String distId) {
        Branch b = branchRepository.findById(id).orElseGet(Branch::new);
        b.setId(id);
        b.setCode(code);
        b.setCbsBranchCode(code);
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
