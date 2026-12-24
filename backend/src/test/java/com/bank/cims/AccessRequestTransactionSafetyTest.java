package com.bank.cims;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.AccessRequestService;
import com.bank.cims.service.NotificationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

/**
 * Verifies WITHOUT @Transactional test wrapping that AccessRequestService actually COMMITS
 * submit/approve/reject/return transactions even when NotificationService throws a runtime
 * persistence exception that would otherwise poison a shared REQUIRED transaction as rollback-only.
 */
@SpringBootTest
public class AccessRequestTransactionSafetyTest {

    @Autowired private AccessRequestService accessRequestService;
    @Autowired private OnboardingSessionRepository onboardingSessionRepository;
    @Autowired private AccessRequestRepository accessRequestRepository;
    @Autowired private AccessRequestHistoryRepository historyRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private OrganizationalUnitRepository orgUnitRepository;
    @Autowired private BusinessSegmentRepository businessSegmentRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserOrgAssignmentRepository userOrgAssignmentRepository;
    @Autowired private AuditLogRepository auditLogRepository;

    @MockBean
    private NotificationService notificationService;

    private final List<String> createdRequestIds = new ArrayList<>();
    private final List<String> createdSessionIds = new ArrayList<>();
    private final List<String> createdUserIds = new ArrayList<>();
    private String distId;
    private String branchId;
    private String branchName;
    private User brmgr;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        distId = "org-dist-tx-" + suffix;
        branchId = "br-tx-" + suffix;
        branchName = "TX Safety Branch " + suffix;

        OrganizationalUnit dist = new OrganizationalUnit();
        dist.setId(distId);
        dist.setCode("DTX" + suffix);
        dist.setName("TX District " + suffix);
        dist.setUnitType("DISTRICT");
        dist.setActive(true);
        orgUnitRepository.save(dist);

        Branch branch = new Branch();
        branch.setId(branchId);
        branch.setCode("BTX" + suffix);
        branch.setCbsBranchCode("T" + suffix);
        branch.setName(branchName);
        branch.setType("Branch");
        branch.setParentDistrictId(distId);
        branch.setCanonicalDistrictId(distId);
        branch.setActive(true);
        branchRepository.save(branch);

        if (businessSegmentRepository.findByName("Corporate Banking").isEmpty()) {
            BusinessSegment corp = new BusinessSegment();
            corp.setId("seg-corp-tx-" + suffix);
            corp.setName("Corporate Banking");
            corp.setActive(true);
            businessSegmentRepository.save(corp);
        }

        brmgr = new User();
        brmgr.setId("u-brmgr-tx-" + suffix);
        brmgr.setUsername("brmgr_tx_" + suffix);
        brmgr.setFullName("TX Branch Manager");
        brmgr.setEmail("brmgr.tx." + suffix + "@dashenbanksc.com");
        brmgr.setPassword("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyhash");
        brmgr.setRole("BRMGR");
        brmgr.setBranch(branchName);
        brmgr.setDistrictId(distId);
        brmgr.setDistrict(dist.getName());
        brmgr.setSegment("Corporate Banking");
        brmgr.setSegmentIds("Corporate Banking");
        brmgr.setBankingType("ALL");
        brmgr.setActive(true);
        brmgr.setAuthSource("LOCAL");
        brmgr = userRepository.save(brmgr);
        createdUserIds.add(brmgr.getId());
    }

    @AfterEach
    void tearDown() {
        for (String reqId : createdRequestIds) {
            historyRepository.findByAccessRequestIdOrderByCreatedAtAsc(reqId).forEach(historyRepository::delete);
            accessRequestRepository.findById(reqId).ifPresent(accessRequestRepository::delete);
        }
        for (String sid : createdSessionIds) {
            onboardingSessionRepository.findById(sid).ifPresent(onboardingSessionRepository::delete);
        }
        for (String uid : createdUserIds) {
            userOrgAssignmentRepository.findByUserIdAndActiveTrue(uid).forEach(userOrgAssignmentRepository::delete);
            userRepository.findById(uid).ifPresent(userRepository::delete);
        }
        branchRepository.findById(branchId).ifPresent(branchRepository::delete);
        orgUnitRepository.findById(distId).ifPresent(orgUnitRepository::delete);
        auditLogRepository.findAll().stream()
                .filter(a -> "AccessRequest".equals(a.getEntityType()) && createdRequestIds.contains(a.getEntityId()))
                .forEach(auditLogRepository::delete);
        createdRequestIds.clear();
        createdSessionIds.clear();
        createdUserIds.clear();
    }

    @Test
    void submitReturnResubmitAndApproveCommitWhenNotificationThrowsDataIntegrityViolation() throws Exception {
        CountDownLatch notifyCalled = new CountDownLatch(4);
        when(notificationService.sendNotification(
                anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(), anyMap()))
                .thenAnswer(inv -> {
                    notifyCalled.countDown();
                    throw new DataIntegrityViolationException("Simulated notification DB constraint failure");
                });

        String suffix = UUID.randomUUID().toString().substring(0, 6);
        OnboardingSession session = new OnboardingSession();
        session.setId("onb-tx-" + suffix);
        session.setAdObjectGuid("guid-tx-" + suffix);
        session.setEmployeeId("EMP-TX-" + suffix);
        session.setAdUsername("emp.tx." + suffix);
        session.setFullName("TX Test Employee");
        session.setEmail("emp.tx." + suffix + "@dashenbanksc.com");
        session.setPhone("+251911000001");
        session.setCreatedAt(LocalDateTime.now());
        session.setExpiresAt(LocalDateTime.now().plusHours(1));
        session.setRevoked(false);
        onboardingSessionRepository.save(session);
        createdSessionIds.add(session.getId());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("role", "RO");
        payload.put("branch", branchName);
        payload.put("branchId", branchId);
        payload.put("segment", "Corporate Banking");
        payload.put("segmentIds", List.of("Corporate Banking"));
        payload.put("bankingType", "CONVENTIONAL");
        payload.put("justification", "Testing rollback-only isolation on access request submit.");

        // 1. Submit must commit even though async notification throws DataIntegrityViolationException
        Map<String, Object> submitOut = accessRequestService.submitOrResubmitRequest(session.getId(), payload);
        AccessRequest submitted = (AccessRequest) submitOut.get("accessRequest");
        createdRequestIds.add(submitted.getId());
        assertEquals("PENDING_APPROVAL", accessRequestRepository.findById(submitted.getId()).orElseThrow().getStatus());

        // 2. Return must commit cleanly
        AccessRequest returned = accessRequestService.returnRequest(submitted.getId(), brmgr, "Need clearer justification");
        assertEquals("RETURNED", accessRequestRepository.findById(returned.getId()).orElseThrow().getStatus());

        // 3. Resubmit must commit cleanly
        payload.put("justification", "Updated justification for TX safety verification.");
        Map<String, Object> resubOut = accessRequestService.submitOrResubmitRequest(session.getId(), payload);
        AccessRequest resubmitted = (AccessRequest) resubOut.get("accessRequest");
        assertEquals("PENDING_APPROVAL", accessRequestRepository.findById(resubmitted.getId()).orElseThrow().getStatus());

        // 4. Approve must commit cleanly and provision user
        Map<String, Object> approveOut = accessRequestService.approveRequest(resubmitted.getId(), brmgr, Map.of("comments", "Approved"));
        assertEquals("APPROVED", accessRequestRepository.findById(resubmitted.getId()).orElseThrow().getStatus());
        User provisioned = userRepository.findByAdObjectGuid(session.getAdObjectGuid()).orElseThrow();
        createdUserIds.add(provisioned.getId());
        assertEquals(branchName, provisioned.getBranch());
        assertTrue(Boolean.TRUE.equals(approveOut.get("success")));

        // Verify all 4 post-commit async notifications actually fired (and failed harmlessly outside the DB transactions)
        assertTrue(notifyCalled.await(5, TimeUnit.SECONDS), "Expected all 4 after-commit async notifications to fire");
    }

    @Test
    void rejectCommitsWhenNotificationThrowsDataIntegrityViolation() throws Exception {
        CountDownLatch notifyCalled = new CountDownLatch(2);
        when(notificationService.sendNotification(
                anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(), anyMap()))
                .thenAnswer(inv -> {
                    notifyCalled.countDown();
                    throw new DataIntegrityViolationException("Simulated notification DB failure");
                });

        String suffix = UUID.randomUUID().toString().substring(0, 6);
        OnboardingSession session = new OnboardingSession();
        session.setId("onb-tx-rej-" + suffix);
        session.setAdObjectGuid("guid-tx-rej-" + suffix);
        session.setEmployeeId("EMP-TXR-" + suffix);
        session.setAdUsername("emp.txr." + suffix);
        session.setFullName("TX Reject Employee");
        session.setEmail("emp.txr." + suffix + "@dashenbanksc.com");
        session.setCreatedAt(LocalDateTime.now());
        session.setExpiresAt(LocalDateTime.now().plusHours(1));
        session.setRevoked(false);
        onboardingSessionRepository.save(session);
        createdSessionIds.add(session.getId());

        Map<String, Object> submitOut = accessRequestService.submitOrResubmitRequest(session.getId(), Map.of(
                "role", "RO",
                "branch", branchName,
                "branchId", branchId,
                "segment", "Corporate Banking",
                "bankingType", "CONVENTIONAL",
                "justification", "Testing rollback-only isolation on reject."
        ));
        AccessRequest submitted = (AccessRequest) submitOut.get("accessRequest");
        createdRequestIds.add(submitted.getId());

        AccessRequest rejected = accessRequestService.rejectRequest(submitted.getId(), brmgr, "Incorrect branch");
        assertEquals("REJECTED", accessRequestRepository.findById(rejected.getId()).orElseThrow().getStatus());
        assertTrue(notifyCalled.await(5, TimeUnit.SECONDS), "Expected both after-commit async notifications to fire");
    }
}
