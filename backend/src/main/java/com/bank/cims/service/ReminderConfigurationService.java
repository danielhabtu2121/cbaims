package com.bank.cims.service;

import com.bank.cims.model.NotificationTemplate;
import com.bank.cims.model.ReminderSchedule;
import com.bank.cims.repository.NotificationTemplateRepository;
import com.bank.cims.repository.ReminderScheduleRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.PostConstruct;
import java.time.*;
import java.util.*;

@Service
@Transactional
public class ReminderConfigurationService {
    @Autowired private ReminderScheduleRepository repository;
    @Autowired private NotificationTemplateRepository templateRepository;
    @Autowired(required = false) private BusinessCalendarService businessCalendarService;
    @Autowired @Lazy private CimsService cimsService;

    public List<ReminderSchedule> getAll() {
        return repository.findAllByOrderByDaysBeforeExpiryDesc();
    }

    public ReminderSchedule save(ReminderSchedule incoming, String userId) {
        if (incoming == null) {
            throw new IllegalArgumentException("Reminder schedule payload is required.");
        }
        String offsetUnit = incoming.getOffsetUnit() != null ? incoming.getOffsetUnit().trim().toUpperCase(Locale.ROOT) : "DAYS";
        if (!"DAYS".equals(offsetUnit) && !"MINUTES".equals(offsetUnit)) {
            throw new IllegalArgumentException("Offset unit must be DAYS or MINUTES.");
        }
        incoming.setOffsetUnit(offsetUnit);

        int offset = incoming.getOffsetCount();
        if ("MINUTES".equals(offsetUnit)) {
            if (offset < 1 || offset > 525600) {
                throw new IllegalArgumentException("Reminder offset in minutes must be between 1 and 525600.");
            }
        } else {
            if (offset < 0 || offset > 3650) {
                throw new IllegalArgumentException("Reminder offset days must be between 0 and 3650.");
            }
        }
        incoming.setOffsetDays(offset);
        incoming.setDaysBeforeExpiry(offset);

        validateChannels(incoming.getChannelsJson());
        if (incoming.getAudience() == null || incoming.getAudience().isBlank()) {
            incoming.setAudience("Both");
        }
        if (!"Customer".equalsIgnoreCase(incoming.getAudience()) && !"Insurer".equalsIgnoreCase(incoming.getAudience())) {
            validateRoles(incoming.getRecipientRolesJson());
        } else if (incoming.getRecipientRolesJson() == null || incoming.getRecipientRolesJson().isBlank()) {
            incoming.setRecipientRolesJson("[\"RM\",\"RO\"]");
        }

        if (incoming.getDayType() == null || incoming.getDayType().isBlank()) {
            incoming.setDayType("Working Day");
        }
        if (incoming.getTriggerBasis() == null || incoming.getTriggerBasis().isBlank()) {
            incoming.setTriggerBasis("Before Expiry");
        }
        if (incoming.getTimezone() == null || incoming.getTimezone().isBlank()) {
            incoming.setTimezone("Africa/Addis_Ababa");
        } else {
            try {
                ZoneId.of(incoming.getTimezone().trim());
            } catch (Exception e) {
                throw new IllegalArgumentException("Invalid timezone: " + incoming.getTimezone());
            }
        }
        if (incoming.getExpiryReferenceTime() == null || incoming.getExpiryReferenceTime().isBlank()) {
            incoming.setExpiryReferenceTime("17:00");
        } else {
            try {
                LocalTime.parse(incoming.getExpiryReferenceTime().trim());
            } catch (Exception e) {
                throw new IllegalArgumentException("Invalid expiry reference time (expected HH:mm): " + incoming.getExpiryReferenceTime());
            }
        }

        // Validate recurrence mode, interval, and unit
        String unit = incoming.getRecurrenceUnit() != null ? incoming.getRecurrenceUnit().trim().toUpperCase(Locale.ROOT) : "ONE_TIME";
        int interval = incoming.getRecurrenceInterval() > 0 ? incoming.getRecurrenceInterval() : 1;
        boolean explicitOneTime = "ONE_TIME".equals(unit)
                || ("One-time".equalsIgnoreCase(incoming.getRecurrence()) && !"MINUTES".equals(unit));
        if (explicitOneTime) {
            incoming.setRecurrence("One-time");
            incoming.setRecurrenceInterval(1);
            incoming.setRecurrenceUnit("ONE_TIME");
        } else if ("MINUTES".equals(unit)) {
            incoming.setRecurrenceInterval(interval);
            incoming.setRecurrenceUnit("MINUTES");
            incoming.setRecurrence("Every " + interval + " Minute(s)");
        } else if ("CALENDAR_DAYS".equals(unit)) {
            incoming.setRecurrenceInterval(interval);
            incoming.setRecurrenceUnit("CALENDAR_DAYS");
            incoming.setRecurrence("Every " + interval + " Calendar Day(s)");
        } else {
            incoming.setRecurrenceInterval(interval);
            incoming.setRecurrenceUnit("DAYS");
            String dLabel = "Calendar Day".equalsIgnoreCase(incoming.getDayType()) ? "Calendar Day(s)" : "Working Day(s)";
            incoming.setRecurrence("Every " + interval + " " + dLabel);
        }

        // Reminder Name is mandatory and must be unique: it is how a schedule is
        // identified in the listing and when linking message templates.
        if (incoming.getName() == null || incoming.getName().trim().isBlank()) {
            throw new IllegalArgumentException("Reminder name is mandatory.");
        }
        incoming.setName(incoming.getName().trim());

        String id = incoming.getId();
        Optional<ReminderSchedule> existing = (id == null || id.isBlank()) ? Optional.empty() : repository.findById(id);

        boolean duplicateName = repository.findAll().stream()
                .anyMatch(r -> r.getName() != null
                        && r.getName().trim().equalsIgnoreCase(incoming.getName())
                        && (id == null || id.isBlank() || !r.getId().equals(id)));
        if (duplicateName) {
            throw new IllegalArgumentException("A reminder schedule named '" + incoming.getName() + "' already exists. Reminder names must be unique.");
        }

        // Check for duplicate with identical trigger basis, offset, offsetUnit, dayType, recurrence, interval, unit
        Optional<ReminderSchedule> duplicate = repository.findAll().stream()
                .filter(r -> r.getOffsetCount() == offset &&
                        Objects.equals(r.getOffsetUnit(), incoming.getOffsetUnit()) &&
                        Objects.equals(r.getTriggerBasis(), incoming.getTriggerBasis()) &&
                        Objects.equals(r.getDayType(), incoming.getDayType()) &&
                        Objects.equals(r.getRecurrenceUnit(), incoming.getRecurrenceUnit()) &&
                        r.getRecurrenceInterval() == incoming.getRecurrenceInterval())
                .findFirst();

        if (duplicate.isPresent() && (id == null || !duplicate.get().getId().equals(id))) {
            throw new IllegalArgumentException("A reminder schedule with the same trigger basis ("
                    + incoming.getTriggerBasis() + "), offset (" + offset + " " + incoming.getOffsetUnit()
                    + ") and recurrence already exists.");
        }

        if (id == null || id.isBlank()) {
            String unitSuffix = "MINUTES".equalsIgnoreCase(offsetUnit) ? "m"
                    : ("Working Day".equalsIgnoreCase(incoming.getDayType()) ? "w" : "c");
            String candidateId = "rem-" + (incoming.getTriggerBasis().toLowerCase().contains("after") ? "post-" : "")
                    + offset + unitSuffix + ("ONE_TIME".equals(incoming.getRecurrenceUnit()) ? "" : "-rep");
            if (repository.findById(candidateId).isPresent()) {
                candidateId = candidateId + "-" + UUID.randomUUID().toString().substring(0, 4);
            }
            incoming.setId(candidateId);
            incoming.setScheduleVersion(1);
        } else if (existing.isPresent()) {
            ReminderSchedule prev = existing.get();
            boolean triggerChanged = prev.getOffsetCount() != incoming.getOffsetCount()
                    || !Objects.equals(prev.getOffsetUnit(), incoming.getOffsetUnit())
                    || !Objects.equals(prev.getTriggerBasis(), incoming.getTriggerBasis())
                    || !Objects.equals(prev.getDayType(), incoming.getDayType())
                    || !Objects.equals(prev.getRecurrenceUnit(), incoming.getRecurrenceUnit())
                    || prev.getRecurrenceInterval() != incoming.getRecurrenceInterval()
                    || !Objects.equals(prev.getExpiryReferenceTime(), incoming.getExpiryReferenceTime())
                    || !Objects.equals(prev.getTimezone(), incoming.getTimezone());
            incoming.setScheduleVersion(triggerChanged ? prev.getScheduleVersion() + 1 : prev.getScheduleVersion());
        }

        // Validate that all required audience-specific templates are configured before activating
        if (incoming.isActive()) {
            validateRequiredAudienceTemplates(incoming);
        }

        String old = existing.map(this::state).orElse("<not configured>");
        ReminderSchedule saved = repository.save(incoming);
        cimsService.logAudit(
                userId == null ? "SYSADMIN" : userId,
                "SYSADMIN",
                "SAVE_REMINDER_SCHEDULE",
                "ReminderSchedule",
                saved.getId(),
                "Configuration",
                old,
                state(saved),
                "Reminder schedule updated; runtime scheduler will use it immediately."
        );
        return saved;
    }

    /**
     * Validates that all audiences configured on this schedule have corresponding audience templates.
     * If templates are missing for a new schedule, starter templates are automatically provisioned.
     */
    public void validateRequiredAudienceTemplates(ReminderSchedule schedule) {
        if (schedule == null || schedule.getId() == null) return;
        List<NotificationTemplate> existingTemplates = templateRepository.findByScheduleId(schedule.getId());
        Set<String> audiencesNeeded = parseAudiences(schedule.getAudience());

        for (String aud : audiencesNeeded) {
            boolean hasAudTemplate = existingTemplates.stream()
                    .anyMatch(t -> t.isActive() && aud.equalsIgnoreCase(t.getAudience()));
            if (!hasAudTemplate) {
                // Auto-provision initial starter template so activation succeeds and templates remain linked
                createStarterTemplateForAudience(schedule, aud);
            }
        }
    }

    public Set<String> parseAudiences(String audienceStr) {
        Set<String> set = new LinkedHashSet<>();
        if (audienceStr == null || audienceStr.isBlank()) {
            set.add("Staff");
            return set;
        }
        String lower = audienceStr.toLowerCase(Locale.ROOT);
        if (lower.contains("both") || (lower.contains("staff") && lower.contains("customer"))) {
            set.add("Staff");
            set.add("Customer");
        } else if (lower.contains("customer")) {
            set.add("Customer");
        } else if (lower.contains("insurer") || lower.contains("insurance")) {
            set.add("Insurer");
        } else {
            set.add("Staff");
        }
        if (lower.contains("insurer") || lower.contains("insurance")) {
            set.add("Insurer");
        }
        return set;
    }

    public void ensureAudienceTemplates(ReminderSchedule schedule) {
        Set<String> auds = parseAudiences(schedule.getAudience());
        for (String a : auds) {
            createStarterTemplateForAudience(schedule, a);
        }
    }

    private void createStarterTemplateForAudience(ReminderSchedule schedule, String audience) {
        String id = "tmpl-" + schedule.getId() + "-" + audience.toLowerCase();
        if (templateRepository.findById(id).isPresent()) return;

        boolean isAfter = schedule.getTriggerBasis() != null && schedule.getTriggerBasis().toLowerCase().contains("after");
        String subject;
        String body;

        if ("Staff".equalsIgnoreCase(audience)) {
            subject = "Staff Alert: Insurance Expiry " + (isAfter ? "Overdue" : "Due") + " - {Policy Number}";
            body = "Dear {Staff Name},\n\nPolicy {Policy Number} for collateral {Collateral ID} (Customer: {Customer Name}) " +
                    (isAfter ? "expired on {Expiry Date} and is currently overdue." : "is expiring on {Expiry Date}.") +
                    "\nPlease review and initiate required renewal actions.\n\nBranch: {Branch Name}";
        } else if ("Customer".equalsIgnoreCase(audience)) {
            subject = "Dashen Bank Notice: Insurance Policy Renewal - {Policy Number}";
            body = "Dear {Customer Name},\n\nYour insurance policy {Policy Number} securing your loan at Dashen Bank " +
                    (isAfter ? "expired on {Expiry Date}." : "expires on {Expiry Date}.") +
                    "\nPlease submit your renewal policy certificate to avoid loan irregularity.";
        } else {
            subject = "Underwriter Notice: Insurance Expiry Reminder - {Policy Number}";
            body = "Dear Partner Underwriter {Insurer Name},\n\nPlease be advised that policy {Policy Number} for collateral {Collateral ID} " +
                    (isAfter ? "expired on {Expiry Date}." : "will expire on {Expiry Date}.") +
                    "\nPlease coordinate renewal with Dashen Bank.";
        }

        NotificationTemplate t = new NotificationTemplate(
                id,
                schedule.getName() + " (" + audience + ")",
                "Email",
                schedule.getOffsetDays(),
                schedule.getId(),
                audience,
                subject,
                body,
                true
        );
        templateRepository.save(t);
    }

    private void validateChannels(String json) {
        List<String> a = parse(json);
        if (a.isEmpty()) throw new IllegalArgumentException("At least one notification channel is required.");
        for (String x : a) {
            if (!x.equalsIgnoreCase("Email") && !x.equalsIgnoreCase("SMS")) {
                throw new IllegalArgumentException("Unsupported reminder channel: " + x);
            }
        }
    }

    private void validateRoles(String json) {
        if (parse(json).isEmpty()) throw new IllegalArgumentException("At least one recipient role is required.");
    }

    private List<String> parse(String json) {
        if (json == null) return List.of();
        String n = json.trim();
        if (n.startsWith("[") && n.endsWith("]")) n = n.substring(1, n.length() - 1);
        if (n.isBlank()) return List.of();
        List<String> r = new ArrayList<>();
        for (String s : n.split(",")) {
            String v = s.trim().replaceAll("^\"|\"$", "");
            if (!v.isBlank()) r.add(v);
        }
        return r;
    }

    private String state(ReminderSchedule s) {
        return "name=" + s.getName() + ", v=" + s.getScheduleVersion() + ", offset=" + s.getOffsetCount() + " " + s.getOffsetUnit()
                + ", basis=" + s.getTriggerBasis() + ", dayType=" + s.getDayType()
                + ", recurrence=" + s.getRecurrence() + ", interval=" + s.getRecurrenceInterval() + ", unit=" + s.getRecurrenceUnit()
                + ", tz=" + s.getTimezone() + ", refTime=" + s.getExpiryReferenceTime()
                + ", channels=" + s.getChannelsJson() + ", active=" + s.isActive();
    }

    public ZoneId resolveZone(ReminderSchedule s) {
        try {
            return ZoneId.of(s != null && s.getTimezone() != null && !s.getTimezone().isBlank() ? s.getTimezone() : "Africa/Addis_Ababa");
        } catch (Exception e) {
            return ZoneId.of("Africa/Addis_Ababa");
        }
    }

    public LocalDateTime resolveExpiryReference(String expiryDateStr, ReminderSchedule s) {
        if (expiryDateStr == null || expiryDateStr.isBlank()) return null;
        String trimmed = expiryDateStr.trim();
        LocalTime refTime;
        try {
            refTime = LocalTime.parse(s != null && s.getExpiryReferenceTime() != null ? s.getExpiryReferenceTime() : "17:00");
        } catch (Exception e) {
            refTime = LocalTime.of(17, 0);
        }
        try {
            if (trimmed.contains("T")) {
                return LocalDateTime.parse(trimmed.length() > 19 ? trimmed.substring(0, 19) : trimmed);
            }
            return LocalDateTime.of(LocalDate.parse(trimmed.substring(0, 10)), refTime);
        } catch (Exception e) {
            return null;
        }
    }

    public LocalDateTime computeFirstTriggerAt(ReminderSchedule s, String expiryDateStr) {
        LocalDateTime expiryRef = resolveExpiryReference(expiryDateStr, s);
        if (expiryRef == null || s == null) return null;
        boolean afterExpiry = s.getTriggerBasis() != null && s.getTriggerBasis().toLowerCase(Locale.ROOT).contains("after");
        int offset = Math.max(0, s.getOffsetCount());

        if ("MINUTES".equalsIgnoreCase(s.getOffsetUnit())) {
            return afterExpiry ? expiryRef.plusMinutes(offset) : expiryRef.minusMinutes(offset);
        }

        LocalDate expiryDate = expiryRef.toLocalDate();
        LocalDate triggerDate;
        boolean workingDay = s.getDayType() == null || s.getDayType().toLowerCase(Locale.ROOT).contains("working");
        if (workingDay && businessCalendarService != null) {
            triggerDate = afterExpiry
                    ? businessCalendarService.addWorkingDays(expiryDate, offset)
                    : businessCalendarService.subtractWorkingDays(expiryDate, offset);
        } else {
            triggerDate = afterExpiry ? expiryDate.plusDays(offset) : expiryDate.minusDays(offset);
        }
        return LocalDateTime.of(triggerDate, expiryRef.toLocalTime());
    }

    public boolean isRecurringSchedule(ReminderSchedule s) {
        if (s == null) return false;
        String unit = s.getRecurrenceUnit() != null ? s.getRecurrenceUnit().toUpperCase(Locale.ROOT) : "DAYS";
        if ("ONE_TIME".equals(unit)) return false;
        if ("One-time".equalsIgnoreCase(s.getRecurrence()) && !"MINUTES".equals(unit)) return false;
        return s.getRecurrenceInterval() > 0;
    }

    /**
     * Strictly anchored recurrence from the first scheduled trigger timestamp.
     * Step 0 = firstTriggerAt; Step k >= 1 = firstTriggerAt + k * interval (never shifted by polling time).
     */
    public LocalDateTime computeNthTriggerAt(ReminderSchedule s, LocalDateTime firstTriggerAt, int occurrenceIndex) {
        if (firstTriggerAt == null || occurrenceIndex <= 0) return firstTriggerAt;
        if (!isRecurringSchedule(s)) return null;
        int interval = Math.max(1, s.getRecurrenceInterval());
        String unit = s.getRecurrenceUnit() != null ? s.getRecurrenceUnit().toUpperCase(Locale.ROOT) : "DAYS";

        if ("MINUTES".equals(unit)) {
            return firstTriggerAt.plusMinutes((long) occurrenceIndex * interval);
        }
        if ("CALENDAR_DAYS".equals(unit) || (s.getDayType() != null && s.getDayType().toLowerCase(Locale.ROOT).contains("calendar"))) {
            return firstTriggerAt.plusDays((long) occurrenceIndex * interval);
        }
        LocalDate d = firstTriggerAt.toLocalDate();
        LocalDate nextD = businessCalendarService != null
                ? businessCalendarService.addWorkingDays(d, occurrenceIndex * interval)
                : d.plusDays((long) occurrenceIndex * interval);
        return LocalDateTime.of(nextD, firstTriggerAt.toLocalTime());
    }
}
