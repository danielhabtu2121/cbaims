package com.bank.cims.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

@Service
@ConditionalOnProperty(name = "cims.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class CimsSchedulerService {
    @Autowired private ConfigurationService configurationService;
    @Autowired private CimsService cimsService;
    @Autowired private RenewalEscalationService renewalEscalationService;
    @Autowired private FirstDegreeSecondDegreeService firstDegreeSecondDegreeService;
    @Autowired private ReminderConfigurationService reminderConfigurationService;

    private final AtomicLong lastReminderRun = new AtomicLong(0);
    private final AtomicLong lastExceptionRun = new AtomicLong(0);
    private final AtomicLong lastCbsRun = new AtomicLong(0);
    private final AtomicLong lastReportRun = new AtomicLong(0);

    /**
     * Runs frequently but uses Admin-configured intervals to decide whether work is due.
     * This means configuration changes take effect without changing application code or restart.
     */
    @Scheduled(fixedDelay = 60_000L, initialDelay = 300_000L)
    public void scheduledProcessing() {
        long now=Instant.now().toEpochMilli();
        if(configurationService.isReminderSchedulerEnabled()){
            boolean hasMinuteSchedule = reminderConfigurationService != null && reminderConfigurationService.getAll().stream()
                    .anyMatch(s -> s.isActive() && "MINUTES".equalsIgnoreCase(s.getRecurrenceUnit()));
            long interval = hasMinuteSchedule
                    ? 60_000L
                    : configurationService.getReminderSchedulerIntervalMinutes()*60_000L;
            if(now-lastReminderRun.get()>=interval){
                lastReminderRun.set(now);
                try{ cimsService.runPolicyExpiryReminders(); }
                catch(Exception e){ cimsService.logAudit("SYSTEM","SYSADMIN","SCHEDULER_REMINDER_ERROR","Scheduler","REMINDERS","Error","",e.getMessage(),"Scheduled expiry reminder run failed"); }
                try{ renewalEscalationService.run(); }
                catch(Exception e){ cimsService.logAudit("SYSTEM","SYSADMIN","SCHEDULER_REMINDER_ERROR","Scheduler","REMINDERS","Error","",e.getMessage(),"Scheduled renewal escalation run failed"); }
            }
        }
        if(configurationService.isExceptionScanEnabled()){
            long interval=configurationService.getExceptionScanIntervalMinutes()*60_000L;
            if(now-lastExceptionRun.get()>=interval){
                lastExceptionRun.set(now);
                try{
                    cimsService.scanAndGenerateExceptions();
                    cimsService.runAutomaticExceptionEscalation();
                    firstDegreeSecondDegreeService.runPeriodicFirstDegreeBalanceReview("SCHEDULER");
                }
                catch(Exception e){ cimsService.logAudit("SYSTEM","SYSADMIN","SCHEDULER_EXCEPTION_ERROR","Scheduler","EXCEPTIONS","Error","",e.getMessage(),"Scheduled exception scan and escalation failed"); }
            }
        }
        if("Scheduled".equalsIgnoreCase(configurationService.getCbsSyncMode())){
            long interval=configurationService.getCbsSyncIntervalMinutes()*60_000L;
            if(now-lastCbsRun.get()>=interval){
                lastCbsRun.set(now);
                try{ cimsService.syncAllPendingCbs("SYSTEM"); }
                catch(Exception e){ cimsService.logAudit("SYSTEM","SYSADMIN","SCHEDULER_CBS_SYNC_ERROR","Scheduler","CBS","Error","",e.getMessage(),"Scheduled CBS simulator synchronization failed"); }
            }
        }

        // Scheduled report execution lifecycle (Finding 75)
        if (now - lastReportRun.get() >= 300_000L) { // Every 5 minutes
            lastReportRun.set(now);
            try {
                cimsService.executeScheduledReports();
            } catch (Exception e) {
                cimsService.logAudit("SYSTEM", "SYSADMIN", "SCHEDULER_REPORT_ERROR", "Scheduler", "REPORTS", "Error", "", e.getMessage(), "Scheduled report execution failed");
            }
        }
    }
}
