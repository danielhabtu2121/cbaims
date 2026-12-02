package com.bank.cims.service;

import com.bank.cims.model.UserSession;
import com.bank.cims.repository.UserSessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Scheduled secure data deletion service based on configured retention periods.
 * Purges expired/revoked user sessions past retention_days and records an audit trail.
 */
@Service
public class DataRetentionService {

    private static final Logger log = LoggerFactory.getLogger(DataRetentionService.class);

    @Autowired(required = false)
    private UserSessionRepository userSessionRepository;

    @Autowired(required = false)
    private CimsService cimsService;

    @Autowired(required = false)
    private ConfigurationService configurationService;

    @Scheduled(cron = "0 0 2 * * *")
    @Transactional
    public int purgeExpiredSessions() {
        if (userSessionRepository == null) return 0;
        int retentionDays = configurationService != null
                ? configurationService.getInt("session_retention_days", 90)
                : 90;
        LocalDateTime cutoff = LocalDateTime.now().minusDays(retentionDays);

        List<UserSession> expired = userSessionRepository.findAll().stream()
                .filter(s -> (s.isRevoked() || (s.getExpiresAt() != null && s.getExpiresAt().isBefore(cutoff)))
                        && s.getExpiresAt() != null && s.getExpiresAt().isBefore(cutoff))
                .toList();

        if (!expired.isEmpty()) {
            userSessionRepository.deleteAll(expired);
            log.info("Secure Data Retention Purge: Deleted {} expired user sessions older than {} days.", expired.size(), retentionDays);
            if (cimsService != null) {
                cimsService.logAudit(
                        "SYSTEM_RETENTION",
                        "SYSTEM",
                        "SECURE_DATA_RETENTION_PURGE",
                        "UserSession",
                        "BATCH",
                        "RetentionCutoff",
                        expired.size() + " expired records",
                        "Purged (> " + retentionDays + " days)",
                        "Scheduled PCI/retention-policy purge of expired session records."
                );
            }
        }
        return expired.size();
    }
}
