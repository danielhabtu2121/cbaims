package com.bank.cims;

import com.bank.cims.model.*;
import com.bank.cims.repository.*;
import com.bank.cims.service.NotificationService;
import com.bank.cims.service.RenewalEscalationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies that consolidated 15-day district overdue escalations and caught template
 * resolution failures commit cleanly instead of throwing UnexpectedRollbackException
 * ("Transaction silently rolled back because it has been marked as rollback-only").
 */
@SpringBootTest
public class RenewalEscalationRollbackRegressionTest {

    @Autowired private RenewalEscalationService renewalEscalationService;
    @Autowired private NotificationService notificationService;
    @Autowired private TransactionTemplate transactionTemplate;

    @Autowired private InsurancePolicyRepository insurancePolicyRepository;
    @Autowired private CollateralRepository collateralRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private NotificationTemplateRepository notificationTemplateRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private AuditLogRepository auditLogRepository;

    private static final String TEST_COL_ID = "col-reg-40d-01";
    private static final String TEST_POL_ID = "pol-reg-40d-01";
    private static final String TEST_DIR_ID = "usr-reg-distdir-01";
    private static final String TEST_TPL_ID = "tmpl-reg-consolidated";
    private static final String TEST_BAD_TPL_ID = "tmpl-reg-bad-placeholder";

    @AfterEach
    void cleanup() {
        notificationRepository.findAll().stream()
                .filter(n -> TEST_COL_ID.equals(n.getEntityId())
                        || "Central District".equals(n.getEntityId())
                        || "REG-BAD-ENTITY".equals(n.getEntityId()))
                .forEach(n -> notificationRepository.deleteById(n.getId()));
        auditLogRepository.findByActionTypeAndEntityId("DISTRICT_CONSOLIDATED_OVERDUE_REPORT", "Central District")
                .forEach(a -> auditLogRepository.deleteById(a.getId()));
        if (insurancePolicyRepository.existsById(TEST_POL_ID)) insurancePolicyRepository.deleteById(TEST_POL_ID);
        if (collateralRepository.existsById(TEST_COL_ID)) collateralRepository.deleteById(TEST_COL_ID);
        if (userRepository.existsById(TEST_DIR_ID)) userRepository.deleteById(TEST_DIR_ID);
        if (notificationTemplateRepository.existsById(TEST_TPL_ID)) notificationTemplateRepository.deleteById(TEST_TPL_ID);
        if (notificationTemplateRepository.existsById(TEST_BAD_TPL_ID)) notificationTemplateRepository.deleteById(TEST_BAD_TPL_ID);
    }

    @Test
    @DisplayName("Consolidated 15-day overdue escalation dispatches template context and commits without rollback-only failure")
    void testConsolidatedOverdueEscalationCommitsCleanly() {
        Collateral col = new Collateral();
        col.setId(TEST_COL_ID);
        col.setCode("COL-REG-40D");
        col.setCustomerId("cust-reg-01");
        col.setBranch("Unmapped Regression Branch");
        col.setStatus("Active");
        collateralRepository.save(col);

        InsurancePolicy pol = new InsurancePolicy();
        pol.setId(TEST_POL_ID);
        pol.setPolicyNumber("POL-REG-40D-001");
        pol.setCollateralId(TEST_COL_ID);
        pol.setCustomerId("cust-reg-01");
        pol.setInsurerName("Awash Insurance Company");
        pol.setCoverageType("Fire & Allied Perils");
        pol.setInsuredAmount(10_000_000.0);
        pol.setPremium(50_000.0);
        pol.setEffectiveDate(LocalDate.now().minusYears(1).toString());
        pol.setExpiryDate(LocalDate.now().minusDays(40).toString());
        pol.setStatus("Expired");
        insurancePolicyRepository.save(pol);

        User distDir = new User();
        distDir.setId(TEST_DIR_ID);
        distDir.setUsername("reg_distdir_user");
        distDir.setPassword("$2a$10$dummyregressionhashvalue000000000000000000000000000000");
        distDir.setFullName("Regression District Director");
        distDir.setRole("DISTDIR");
        distDir.setBranch("Head Office");
        distDir.setSegment("Corporate Banking");
        distDir.setDistrict("Central District");
        distDir.setEmail("reg.distdir@dashenbanksc.com");
        distDir.setActive(true);
        userRepository.save(distDir);

        NotificationTemplate tpl = new NotificationTemplate();
        tpl.setId(TEST_TPL_ID);
        tpl.setName("POST_EXPIRY_ESCALATION_15_CONSOLIDATED");
        tpl.setType("Email");
        tpl.setAudience("Staff");
        tpl.setSubject("CIMS 15-Day Consolidated Overdue Insurance Report: {district name}");
        tpl.setBody("District: {district name}\nReport Date: {report date}\nOverdue: {overdue count}\nExposure: {total exposure}\n{remarks}");
        tpl.setActive(true);
        notificationTemplateRepository.save(tpl);

        Map<String, Object> result = assertDoesNotThrow(() -> renewalEscalationService.run());
        assertEquals(Boolean.TRUE, result.get("success"));
        assertTrue(((Number) result.get("consolidatedReportsSent")).intValue() >= 1);

        List<Notification> sent = notificationRepository.findAll().stream()
                .filter(n -> TEST_DIR_ID.equals(n.getRecipientUserId())
                        && "POST_EXPIRY_ESCALATION_15_CONSOLIDATED".equals(n.getTemplateCode()))
                .toList();
        assertFalse(sent.isEmpty(), "Consolidated report notification should persist on commit");
        assertFalse(String.valueOf(sent.get(0).getErrorMessage()).contains("Template resolution error"),
                "Template context placeholders must resolve cleanly without template error");
        assertTrue(sent.get(0).getMessageBody().contains("Central District"));
    }

    @Test
    @DisplayName("Caught template resolution error inside outer transaction persists Failed notification without rollback-only poisoning")
    void testTemplateErrorDoesNotPoisonOuterTransaction() {
        NotificationTemplate badTpl = new NotificationTemplate();
        badTpl.setId(TEST_BAD_TPL_ID);
        badTpl.setName("REG_BAD_PLACEHOLDER_TEMPLATE");
        badTpl.setType("Email");
        badTpl.setAudience("Staff");
        badTpl.setSubject("Bad Template");
        badTpl.setBody("Missing variable: {non existent placeholder}");
        badTpl.setActive(true);
        notificationTemplateRepository.save(badTpl);

        Notification persisted = assertDoesNotThrow(() -> transactionTemplate.execute(status ->
                notificationService.sendNotification(
                        "Email",
                        TEST_BAD_TPL_ID,
                        "reg.target@dashenbanksc.com",
                        "Regression Target",
                        "Fallback Subject",
                        "Fallback Body",
                        "RegressionTest",
                        "REG-BAD-ENTITY",
                        Map.of()
                )
        ));

        assertNotNull(persisted);
        assertEquals("Failed", persisted.getStatus());
        assertTrue(notificationRepository.findById(persisted.getId()).isPresent(),
                "Failed notification row must commit without UnexpectedRollbackException");
    }
}
