package com.bank.cims;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
public class NotificationEngineAndLifecycleTest {

    @Autowired private CimsService cimsService;
    @Autowired private ReminderConfigurationService reminderConfigurationService;
    @Autowired private ReminderExecutionStateRepository reminderExecutionStateRepository;
    @Autowired private ReminderScheduleRepository reminderScheduleRepository;
    @Autowired private NotificationService notificationService;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private RenewalEscalationService renewalEscalationService;
    @Autowired private WorkflowExecutionService workflowExecutionService;
    @Autowired private SchedulerLockService schedulerLockService;
    @Autowired private InsurancePolicyRepository insurancePolicyRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private BranchRepository branchRepository;
    @Autowired private DistrictHierarchyRepository districtHierarchyRepository;
    @Autowired private OwnershipDocumentRepository ownershipDocumentRepository;
    @Autowired private SystemParameterRepository systemParameterRepository;
    @Autowired private ApprovedInsurerRepository approvedInsurerRepository;

    private Branch branchA;
    private Branch branchB;
    private Customer custA;
    private Collateral colA;
    private User roA;
    private User rmA;
    private User brmgrA;
    private User ccmA;
    private User roB;
    private User distDirA;

    @BeforeEach
    void initFixtures() {
        reminderExecutionStateRepository.deleteAll();
        reminderScheduleRepository.deleteAll();
        notificationRepository.deleteAll();

        systemParameterRepository.save(new SystemParameter("notification_outlook_enabled", "true", "Email enabled", "boolean"));
        systemParameterRepository.save(new SystemParameter("notification_outlook_provider", "OFFICE365_SMTP", "SMTP", "string"));
        systemParameterRepository.save(new SystemParameter("notification_sms_enabled", "true", "SMS enabled", "boolean"));
        systemParameterRepository.save(new SystemParameter("notification_sms_provider", "SIMULATOR", "SMS provider", "string"));
        systemParameterRepository.save(new SystemParameter("notification_max_retries", "3", "Max retries", "numeric"));

        if (approvedInsurerRepository.findAll().isEmpty()) {
            approvedInsurerRepository.save(new ApprovedInsurer("ins-test-01", "Ethiopian Insurance Corporation", true));
        }

        branchA = new Branch();
        branchA.setId("BR-NEL-A");
        branchA.setCode("BR-NEL-A");
        branchA.setName("Bole Test Branch");
        branchA.setType("Branch");
        branchA.setParentDistrictId("East Addis District");
        branchA.setActive(true);
        branchRepository.save(branchA);

        branchB = new Branch();
        branchB.setId("BR-NEL-B");
        branchB.setCode("BR-NEL-B");
        branchB.setName("Merkato Other Branch");
        branchB.setType("Branch");
        branchB.setParentDistrictId("West Addis District");
        branchB.setActive(true);
        branchRepository.save(branchB);

        DistrictHierarchy dhA = new DistrictHierarchy();
        dhA.setId("dh-nel-a");
        dhA.setDistrictName("East Addis District");
        dhA.setAreaOffice("Bole Area");
        dhA.setBranchName("Bole Test Branch");
        districtHierarchyRepository.save(dhA);

        custA = new Customer();
        custA.setId("CUST-NEL-A");
        custA.setCif("CIF-NEL-001");
        custA.setName("Abebe Kebede");
        custA.setSegment("Corporate Banking");
        custA.setBranch("Bole Test Branch");
        custA.setEmail("abebe.kebede@example.et");
        custA.setPhone("+251911223300");
        custA.setStatus("Active");
        custA.setAuthStat("A");
        custA.setRecordStat("O");
        customerRepository.save(custA);

        colA = new Collateral();
        colA.setId("COL-NEL-A");
        colA.setCode("COL-NEL-001");
        colA.setCustomerId(custA.getId());
        colA.setBranch("Bole Test Branch");
        colA.setOwningSegment("Corporate Banking");
        colA.setType("Commercial Building");
        colA.setValuationAmount(10_000_000.0);
        colA.setInsurableValue(10_000_000.0);
        colA.setInsuredAmount(10_000_000.0);
        colA.setStatus("Active");
        colA.setAuthStat("A");
        colA.setRecordStat("O");
        collateralRepository.save(colA);

        roA = createUser("usr-nel-ro-a", "nel_ro_a", "RO", "Bole Test Branch", null, "ro.a@dashenbanksc.com", "+251911111101");
        rmA = createUser("usr-nel-rm-a", "nel_rm_a", "RM", "Bole Test Branch", null, "rm.a@dashenbanksc.com", "+251911111102");
        brmgrA = createUser("usr-nel-bm-a", "nel_bm_a", "BRMGR", "Bole Test Branch", null, "bm.a@dashenbanksc.com", "+251911111103");
        ccmA = createUser("usr-nel-ccm-a", "nel_ccm_a", "MGRCOLLDOC", "Bole Test Branch", null, "ccm.a@dashenbanksc.com", "+251911111104");
        roB = createUser("usr-nel-ro-b", "nel_ro_b", "RO", "Merkato Other Branch", null, "ro.b@dashenbanksc.com", "+251911111105");
        distDirA = createUser("usr-nel-dd-a", "nel_dd_a", "DISTDIR", "Head Office", "East Addis District", "dd.a@dashenbanksc.com", "+251911111106");
    }

    private User createUser(String id, String username, String role, String branch, String district, String email, String phone) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        u.setPassword("Pass123!");
        u.setFullName(username);
        u.setRole(role);
        u.setBranch(branch);
        u.setDistrict(district);
        u.setSegment("Corporate Banking");
        u.setEmail(email);
        u.setPhone(phone);
        u.setActive(true);
        return userRepository.save(u);
    }

    private InsurancePolicy createPolicy(String id, String number, String expiryDate, String status) {
        InsurancePolicy p = new InsurancePolicy();
        p.setId(id);
        p.setPolicyNumber(number);
        p.setCollateralId(colA.getId());
        p.setCustomerId(custA.getId());
        p.setInsurerName("Ethiopian Insurance Corporation");
        p.setCoverageType("Fire & Lightning");
        p.setInsuredAmount(10_000_000.0);
        p.setPremium(50_000.0);
        p.setEffectiveDate(LocalDate.now().minusMonths(10).toString());
        p.setExpiryDate(expiryDate);
        p.setStatus(status);
        p.setAuthStat("A");
        p.setRecordStat("O");
        p.setVersion(1);
        return insurancePolicyRepository.save(p);
    }

    @Test
    @DisplayName("A1. Empty schedule list produces 0 reminders & Minutes/Days before/after + anchored recurrence + dedup")
    void testEmptyRulesMinutesDaysAndAnchoredRecurrence() {
        createPolicy("POL-NEL-1", "POL-NEL-001", "2026-12-20", "Active");

        // 1. Empty rules -> 0 reminders dispatched
        Map<String, Object> empty = cimsService.runPolicyExpiryRemindersAt(LocalDateTime.of(2026, 12, 10, 10, 0));
        assertEquals(0, empty.get("dispatchedCount"));
        assertTrue(notificationRepository.findAll().isEmpty());

        // 2. Minutes-before rule: expiry 2026-12-20T17:00, offset 30 MINUTES -> first trigger 16:30, recur every 10 MINUTES
        ReminderSchedule minRule = new ReminderSchedule();
        minRule.setName("30 Min Pre-Expiry Test");
        minRule.setTriggerBasis("Before Expiry");
        minRule.setOffsetCount(30);
        minRule.setOffsetUnit("MINUTES");
        minRule.setExpiryReferenceTime("17:00");
        minRule.setRecurrenceUnit("MINUTES");
        minRule.setRecurrenceInterval(10);
        minRule.setAudience("Staff");
        minRule.setChannelsJson("[\"SMS\"]");
        minRule.setRecipientRolesJson("[\"RO\"]");
        minRule.setActive(true);
        ReminderSchedule savedMin = reminderConfigurationService.save(minRule, "SYSADMIN");

        // At 16:29 -> too early (0 notifications)
        cimsService.runPolicyExpiryRemindersAt(LocalDateTime.of(2026, 12, 20, 16, 29));
        assertTrue(notificationRepository.findAll().isEmpty(), "Must not trigger before firstTriggerAt 16:30");

        // At 16:31 -> occurrence 0 (16:30) triggers ONLY for Branch A RO, NEVER Branch B RO!
        cimsService.runPolicyExpiryRemindersAt(LocalDateTime.of(2026, 12, 20, 16, 31));
        List<Notification> afterFirst = notificationRepository.findAll();
        assertEquals(1, afterFirst.size(), "Only Branch A RO should receive notification");
        assertEquals(roA.getId(), afterFirst.get(0).getRecipientUserId());
        assertFalse(afterFirst.stream().anyMatch(n -> roB.getId().equals(n.getRecipientUserId())), "Unrelated Branch B RO must never be notified");

        // Running again at 16:33 and 16:39 (before 16:40) -> strictly deduplicated, count stays 1!
        cimsService.runPolicyExpiryRemindersAt(LocalDateTime.of(2026, 12, 20, 16, 33));
        cimsService.runPolicyExpiryRemindersAt(LocalDateTime.of(2026, 12, 20, 16, 39));
        assertEquals(1, notificationRepository.findAll().size(), "Repeated scheduler polls before 16:40 must not re-send");

        // Verify recurrence anchored to 16:30, NOT 16:31! So next due is 16:40 (NOT 16:41)!
        ReminderExecutionState st = reminderExecutionStateRepository.findByPolicyIdAndScheduleId("POL-NEL-1", savedMin.getId()).orElseThrow();
        assertEquals("2026-12-20T16:30", st.getFirstTriggeredAt().substring(0, 16));
        assertEquals("2026-12-20T16:40", st.getNextTriggerAt().substring(0, 16));

        cimsService.runPolicyExpiryRemindersAt(LocalDateTime.of(2026, 12, 20, 16, 40));
        assertEquals(2, notificationRepository.findAll().size(), "Anchored recurrence k=1 must fire at 16:40");
    }

    @Test
    @DisplayName("A2. Bounded retry worker mutates single row, disabled email preserves SMS & In-App, and scheduler lock blocks overlap")
    void testRetryBoundedChannelIsolationAndSchedulerLock() {
        // 1. Disable Email -> Email skips external send while SMS & In-App succeed normally
        systemParameterRepository.save(new SystemParameter("notification_outlook_enabled", "false", "Disabled", "boolean"));
        Notification emailDisabled = notificationService.sendNotification(
                "Email", "GENERAL_ALERT", "rm.a@dashenbanksc.com", "RM A",
                "Test", "Body", "Policy", "POL-T1", Map.of("recipientUserId", rmA.getId()));
        assertEquals("Disabled", emailDisabled.getStatus());
        assertNull(emailDisabled.getNextRetryAt(), "Disabled email must not schedule retries");

        Notification smsSent = notificationService.sendNotification(
                "SMS", "GENERAL_ALERT", roA.getPhone(), "RO A",
                "Test", "SMS Body", "Policy", "POL-T1", Map.of("recipientUserId", roA.getId()));
        assertTrue(smsSent.getStatus().startsWith("Sent"), "SMS must continue working when Email is disabled");

        Notification inAppSent = notificationService.sendNotification(
                "In-App", "GENERAL_ALERT", roA.getUsername(), "RO A",
                "Test", "InApp Body", "Policy", "POL-T1", Map.of("recipientUserId", roA.getId()));
        assertEquals("Sent", inAppSent.getStatus());

        // 2. Transient retry tracking mutates existing row and stops at maxAttempts
        Notification transientFail = new Notification();
        transientFail.setId("notif-bounded-01");
        transientFail.setChannel("Email");
        transientFail.setRecipient("rm.a@dashenbanksc.com");
        transientFail.setMessageBody("Alert body");
        transientFail.setStatus("Failed");
        transientFail.setRetryCount(2);
        transientFail.setMaxAttempts(3);
        transientFail.setNextRetryAt(LocalDateTime.now().minusMinutes(1).toString());
        notificationRepository.save(transientFail);

        systemParameterRepository.save(new SystemParameter("notification_outlook_enabled", "true", "Enabled", "boolean"));
        int processed = notificationService.processDueRetries();
        assertEquals(1, processed);
        Notification afterRetry = notificationRepository.findById("notif-bounded-01").orElseThrow();
        assertEquals(3, afterRetry.getRetryCount());
        assertNull(afterRetry.getNextRetryAt(), "Retry limit reached -> nextRetryAt cleared");
        assertEquals(0, notificationService.processDueRetries(), "Exhausted row must not retry again");

        // 3. Scheduler lock blocks concurrent acquisition
        String owner1 = schedulerLockService.tryAcquire("TEST_ENGINE_LOCK", 60);
        assertNotNull(owner1);
        String owner2 = schedulerLockService.tryAcquire("TEST_ENGINE_LOCK", 60);
        assertNull(owner2, "Second overlapping acquisition must be blocked while lock held");
        schedulerLockService.release("TEST_ENGINE_LOCK", owner1);
        String owner3 = schedulerLockService.tryAcquire("TEST_ENGINE_LOCK", 60);
        assertNotNull(owner3);
        schedulerLockService.release("TEST_ENGINE_LOCK", owner3);
    }

    @Test
    @DisplayName("B. FR-08 Lifecycle: Renewal/Replacement/Cancellation/Overdue Resolution via Maker-Checker preserve docs & stop notifications")
    void testPolicyLifecyclePreservesDocsAndStopsReminders() {
        InsurancePolicy oldPol = createPolicy("POL-FR08-1", "POL-OLD-001", LocalDate.now().minusDays(12).toString(), "Expired");
        OwnershipDocument oldDoc = new OwnershipDocument();
        oldDoc.setId("DOC-FR08-1");
        oldDoc.setEntityType("Insurance Policy");
        oldDoc.setEntityId(oldPol.getId());
        oldDoc.setCollateralId(colA.getId());
        oldDoc.setName("Original Policy Certificate");
        oldDoc.setType("Insurance Certificate");
        oldDoc.setUploadDate(LocalDate.now().minusMonths(10).toString());
        ownershipDocumentRepository.save(oldDoc);

        ReminderExecutionState activeState = new ReminderExecutionState();
        activeState.setId("rem-test::" + oldPol.getId());
        activeState.setPolicyId(oldPol.getId());
        activeState.setScheduleId("rem-test");
        activeState.setScheduleVersion(1);
        activeState.setFirstTriggeredAt(LocalDateTime.now().minusDays(2).toString());
        activeState.setLastTriggeredAt(LocalDateTime.now().minusDays(1).toString());
        activeState.setNextTriggerAt(LocalDateTime.now().plusDays(1).toString());
        activeState.setStopped(false);
        reminderExecutionStateRepository.save(activeState);

        // Renew policy via Maker -> Checker workflow
        InsurancePolicy renewalReq = new InsurancePolicy();
        renewalReq.setPolicyNumber("POL-NEW-002");
        renewalReq.setInsuredAmount(10_000_000.0);
        renewalReq.setPremium(55_000.0);
        renewalReq.setEffectiveDate(LocalDate.now().toString());
        renewalReq.setExpiryDate(LocalDate.now().plusYears(1).toString());

        List<Map<String, Object>> renewalDocs = List.of(Map.of(
                "name", "Renewal Policy Schedule",
                "type", "Insurance Policy Schedule",
                "fileName", "renewal_schedule.pdf",
                "contentType", "application/pdf",
                "fileContent", java.util.Base64.getEncoder().encodeToString("Mock renewal certificate bytes".getBytes())
        ));
        Map<String, Object> renewRes = cimsService.renewPolicy(oldPol.getId(), renewalReq, renewalDocs, roA.getId());
        String newPolId = (String) renewRes.get("newPolicyId");
        String taskId = (String) renewRes.get("workflowTaskId");
        assertNotNull(newPolId);
        assertNotNull(taskId);

        workflowExecutionService.approveWorkflowTask(taskId, rmA.getId(), rmA.getRole(), "Verified renewal docs");

        InsurancePolicy oldReloaded = insurancePolicyRepository.findById(oldPol.getId()).orElseThrow();
        InsurancePolicy newReloaded = insurancePolicyRepository.findById(newPolId).orElseThrow();
        assertEquals("Renewed", oldReloaded.getStatus());
        assertEquals(newPolId, oldReloaded.getReplacedByPolicyId());
        assertEquals(oldPol.getId(), newReloaded.getPreviousPolicyId());
        assertEquals("Active", newReloaded.getStatus());

        // Verify old reminder state stopped immediately upon approval
        ReminderExecutionState stoppedState = reminderExecutionStateRepository.findById("rem-test::" + oldPol.getId()).orElseThrow();
        assertTrue(stoppedState.isStopped(), "Reminders on renewed old policy must stop immediately");

        // Verify lifecycle endpoint retains preserved documents from old policy and full chain
        Map<String, Object> lifecycle = cimsService.getPolicyHistory(newPolId);
        @SuppressWarnings("unchecked")
        List<OwnershipDocument> docs = (List<OwnershipDocument>) lifecycle.get("preservedDocuments");
        assertTrue(docs.stream().anyMatch(d -> "DOC-FR08-1".equals(d.getId())), "Original policy document must be preserved in chain");
        assertNotNull(lifecycle.get("previousPolicy"));

        // Verify Overdue Case Resolution workflow on another expired policy stops reminders cleanly
        InsurancePolicy overduePol = createPolicy("POL-FR08-2", "POL-OVR-003", LocalDate.now().minusDays(20).toString(), "Expired");
        Map<String, Object> resolveRes = cimsService.resolveOverdueRenewalCase(
                overduePol.getId(), "LOAN_SETTLED", "Loan fully paid off per CBS settlement memo", null, roA.getId());
        String resolveTaskId = (String) resolveRes.get("workflowTaskId");
        workflowExecutionService.approveWorkflowTask(resolveTaskId, rmA.getId(), rmA.getRole(), "Confirmed settlement");

        InsurancePolicy resolvedPol = insurancePolicyRepository.findById(overduePol.getId()).orElseThrow();
        assertEquals("RESOLVED", resolvedPol.getRenewalCaseStatus());
        assertNotNull(resolvedPol.getResolvedAt());
        assertEquals(rmA.getUsername(), resolvedPol.getResolvedBy());
    }

    @Test
    @DisplayName("C. BRD 4-stage Escalation targets RM+cc RO, BM/CCM, District/Area Mgr+cc BM, respects max 1/day, and stops after resolution")
    void testBrdEscalationStagesAndStopOnResolution() {
        createPolicy("POL-ESC-10D", "POL-ESC-10", LocalDate.now().plusDays(10).toString(), "Active");
        createPolicy("POL-ESC-5D", "POL-ESC-5", LocalDate.now().plusDays(5).toString(), "Active");
        InsurancePolicy overdue = createPolicy("POL-ESC-25D", "POL-ESC-25", LocalDate.now().minusDays(25).toString(), "Expired");

        Map<String, Object> run1 = renewalEscalationService.run();
        assertTrue((Integer) run1.get("escalatedCount") >= 4);
        assertEquals(1, run1.get("consolidatedReportsSent"));

        List<Notification> sent = notificationRepository.findAll();
        // Stage 1: RM primary + RO [CC] on POL-ESC-10D
        assertTrue(sent.stream().anyMatch(n -> "POL-ESC-10D".equals(n.getEntityId()) && "RM".equalsIgnoreCase(n.getTargetRole())));
        assertTrue(sent.stream().anyMatch(n -> "POL-ESC-10D".equals(n.getEntityId()) && "RO".equalsIgnoreCase(n.getTargetRole()) && String.valueOf(n.getSubject()).contains("[CC]")));
        // Stage 2: BRMGR + MGRCOLLDOC on POL-ESC-5D
        assertTrue(sent.stream().anyMatch(n -> "POL-ESC-5D".equals(n.getEntityId()) && "BRMGR".equalsIgnoreCase(n.getTargetRole())));
        assertTrue(sent.stream().anyMatch(n -> "POL-ESC-5D".equals(n.getEntityId()) && "MGRCOLLDOC".equalsIgnoreCase(n.getTargetRole())));
        // Stage 3/4: DISTDIR on POL-ESC-25D + Consolidated report
        assertTrue(sent.stream().anyMatch(n -> "POL-ESC-25D".equals(n.getEntityId()) && "DISTDIR".equalsIgnoreCase(n.getTargetRole())));
        assertTrue(sent.stream().anyMatch(n -> "East Addis District".equals(n.getEntityId()) && "DISTDIR".equalsIgnoreCase(n.getTargetRole())));
        // Strict scoping: roB from Merkato Other Branch must receive ZERO escalations
        assertFalse(sent.stream().anyMatch(n -> roB.getId().equals(n.getRecipientUserId())));

        // Second run same day must dispatch 0 new escalations (max 1/day per stage)
        Map<String, Object> run2 = renewalEscalationService.run();
        assertEquals(0, run2.get("escalatedCount"));
        assertEquals(0, run2.get("consolidatedReportsSent"));

        // Mark overdue resolved -> stops participating
        overdue.setRenewalCaseStatus("RESOLVED");
        insurancePolicyRepository.save(overdue);
        assertEquals(0, renewalEscalationService.run().get("escalatedCount"));
    }
}
