package com.bank.cims.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "cims_notifications")
public class Notification {
    @Id
    private String id;
    
    @Column(nullable = false)
    private String channel = "Email";
    
    @Column(name = "template_code")
    private String templateCode;
    
    @Column(nullable = false)
    private String recipient;
    
    @Column(name = "recipient_name")
    private String recipientName;
    
    private String subject;
    
    @Column(name = "message_body", columnDefinition = "TEXT", nullable = false)
    private String messageBody;
    
    @Column(name = "entity_type")
    private String entityType;
    
    @Column(name = "entity_id")
    private String entityId;
    
    @Column(nullable = false)
    private String status = "Sent";
    
    @Column(name = "sent_at")
    private String sentAt = LocalDateTime.now().toString();
    
    @Column(name = "error_message")
    private String errorMessage;
    
    @Column(name = "retry_count")
    private int retryCount = 0;

    @Column(name = "channel_provider")
    private String channelProvider = "OFFICE365_SMTP";

    @Column(name = "delivery_reference")
    private String deliveryReference;

    @Column(name = "read_status")
    private String readStatus = "UNREAD";

    @Column(name = "read_at")
    private String readAt;

    @Column(name = "recipient_user_id")
    private String recipientUserId;

    @Column(name = "target_role")
    private String targetRole;

    @Column(name = "target_branch")
    private String targetBranch;

    @Column(name = "target_segment")
    private String targetSegment;

    @Column(name = "target_banking_type")
    private String targetBankingType;

    @Column(name = "is_bank_wide")
    private boolean bankWide = false;

    @Column(name = "dedupe_key", unique = true, length = 255)
    private String dedupeKey;

    @Column(name = "schedule_id", length = 100)
    private String scheduleId;

    @Column(name = "schedule_version")
    private Integer scheduleVersion;

    @Column(name = "occurrence_at", length = 50)
    private String occurrenceAt;

    @Column(name = "policy_id", length = 100)
    private String policyId;

    @Column(name = "renewal_case_id", length = 100)
    private String renewalCaseId;

    @Column(name = "max_attempts")
    private int maxAttempts = 3;

    @Column(name = "next_retry_at", length = 50)
    private String nextRetryAt;

    @Column(name = "last_attempt_at", length = 50)
    private String lastAttemptAt;

    @Column(name = "processed_at", length = 50)
    private String processedAt;

    public Notification() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getChannel() { return channel; }
    public void setChannel(String channel) { this.channel = channel; }
    public String getTemplateCode() { return templateCode; }
    public void setTemplateCode(String templateCode) { this.templateCode = templateCode; }
    public String getRecipient() { return recipient; }
    public void setRecipient(String recipient) { this.recipient = recipient; }
    public String getRecipientName() { return recipientName; }
    public void setRecipientName(String recipientName) { this.recipientName = recipientName; }
    public String getSubject() { return subject; }
    public void setSubject(String subject) { this.subject = subject; }
    public String getMessageBody() { return messageBody; }
    public void setMessageBody(String messageBody) { this.messageBody = messageBody; }
    public String getEntityType() { return entityType; }
    public void setEntityType(String entityType) { this.entityType = entityType; }
    public String getEntityId() { return entityId; }
    public void setEntityId(String entityId) { this.entityId = entityId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getSentAt() { return sentAt; }
    public void setSentAt(String sentAt) { this.sentAt = sentAt; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) {
        if (errorMessage != null && errorMessage.length() > 255) {
            this.errorMessage = errorMessage.substring(0, 252) + "...";
        } else {
            this.errorMessage = errorMessage;
        }
    }
    public int getRetryCount() { return retryCount; }
    public void setRetryCount(int retryCount) { this.retryCount = retryCount; }
    public String getChannelProvider() { return channelProvider; }
    public void setChannelProvider(String channelProvider) { this.channelProvider = channelProvider; }
    public String getDeliveryReference() { return deliveryReference; }
    public void setDeliveryReference(String deliveryReference) { this.deliveryReference = deliveryReference; }
    public String getReadStatus() { return readStatus; }
    public void setReadStatus(String readStatus) { this.readStatus = readStatus; }
    public String getReadAt() { return readAt; }
    public void setReadAt(String readAt) { this.readAt = readAt; }

    public String getRecipientUserId() { return recipientUserId; }
    public void setRecipientUserId(String recipientUserId) { this.recipientUserId = recipientUserId; }
    public String getTargetRole() { return targetRole; }
    public void setTargetRole(String targetRole) { this.targetRole = targetRole; }
    public String getTargetBranch() { return targetBranch; }
    public void setTargetBranch(String targetBranch) { this.targetBranch = targetBranch; }
    public String getTargetSegment() { return targetSegment; }
    public void setTargetSegment(String targetSegment) { this.targetSegment = targetSegment; }
    public String getTargetBankingType() { return targetBankingType; }
    public void setTargetBankingType(String targetBankingType) { this.targetBankingType = targetBankingType; }
    public boolean isBankWide() { return bankWide; }
    public void setBankWide(boolean bankWide) { this.bankWide = bankWide; }

    public String getDedupeKey() { return dedupeKey; }
    public void setDedupeKey(String dedupeKey) { this.dedupeKey = dedupeKey; }
    public String getScheduleId() { return scheduleId; }
    public void setScheduleId(String scheduleId) { this.scheduleId = scheduleId; }
    public Integer getScheduleVersion() { return scheduleVersion; }
    public void setScheduleVersion(Integer scheduleVersion) { this.scheduleVersion = scheduleVersion; }
    public String getOccurrenceAt() { return occurrenceAt; }
    public void setOccurrenceAt(String occurrenceAt) { this.occurrenceAt = occurrenceAt; }
    public String getPolicyId() { return policyId; }
    public void setPolicyId(String policyId) { this.policyId = policyId; }
    public String getRenewalCaseId() { return renewalCaseId; }
    public void setRenewalCaseId(String renewalCaseId) { this.renewalCaseId = renewalCaseId; }
    public int getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
    public String getNextRetryAt() { return nextRetryAt; }
    public void setNextRetryAt(String nextRetryAt) { this.nextRetryAt = nextRetryAt; }
    public String getLastAttemptAt() { return lastAttemptAt; }
    public void setLastAttemptAt(String lastAttemptAt) { this.lastAttemptAt = lastAttemptAt; }
    public String getProcessedAt() { return processedAt; }
    public void setProcessedAt(String processedAt) { this.processedAt = processedAt; }
}
