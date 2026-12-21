package com.bank.cims.model;

import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Entity
@Table(name = "cims_ownership_documents")
public class OwnershipDocument {
    @Id
    private String id;

    @Column(name = "entity_type")
    private String entityType = "Collateral";

    @Column(name = "entity_id")
    private String entityId;

    @Column(name = "collateral_id")
    private String collateralId;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String type;

    @Column(name = "file_name")
    private String fileName;

    @Column(name = "verification_status")
    private String verificationStatus = "Pending Verification";

    @Column(name = "upload_date")
    private String uploadDate = LocalDateTime.now().toString();

    @Column(name = "uploaded_by")
    private String uploadedBy;

    @Column(name = "uploaded_at")
    private String uploadedAt = LocalDateTime.now().toString();

    @Column(name = "expiry_date")
    private String expiryDate;

    @Column(name = "dms_ref")
    private String dmsRef;

    private String status = "Active";

    private Integer version = 1;

    @Column(name = "parent_document_id")
    private String parentDocumentId;

    @Column(name = "version_notes")
    private String versionNotes;

    @Column(name = "is_latest")
    private Boolean isLatest = true;

    @Column(name = "file_size")
    private Long fileSize = 102400L;

    @Column(name = "content_type")
    private String contentType = "application/pdf";

    @Column(name = "file_url")
    private String fileUrl;

    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY)
    @Column(name = "file_content", columnDefinition = "TEXT")
    private String fileContent;

    @Column(columnDefinition = "TEXT")
    private String remarks;

    @Column(name = "retention_policy")
    private String retentionPolicy = "10 Years Post-Settlement";

    @Column(name = "verified_by")
    private String verifiedBy;

    @Column(name = "verified_at")
    private String verifiedAt;

    public OwnershipDocument() {}

    @PrePersist
    public void ensureId() {
        if (this.id == null || this.id.isBlank()) {
            this.id = "doc-" + System.currentTimeMillis() + "-" + (int)(Math.random() * 1000);
        }
    }

    public OwnershipDocument(String id, String name, String type, String verificationStatus, String collateralId, String uploadDate, int version, String fileUrl) {
        this.id = id;
        this.name = name;
        this.type = type;
        this.verificationStatus = verificationStatus;
        this.collateralId = collateralId;
        this.entityId = collateralId;
        this.uploadDate = uploadDate;
        this.version = version;
        this.fileUrl = fileUrl;
        this.isLatest = true;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getEntityType() { return entityType; }
    public void setEntityType(String entityType) { this.entityType = entityType; }
    public String getEntityId() { return entityId; }
    public void setEntityId(String entityId) { this.entityId = entityId; }
    public String getCollateralId() { return collateralId; }
    public void setCollateralId(String collateralId) {
        this.collateralId = collateralId;
        if (this.entityId == null || this.entityId.isBlank()) {
            this.entityId = collateralId;
        }
    }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public String getVerificationStatus() { return verificationStatus; }
    public void setVerificationStatus(String verificationStatus) { this.verificationStatus = verificationStatus; }
    public String getUploadDate() { return uploadDate; }
    public void setUploadDate(String uploadDate) { this.uploadDate = uploadDate; }
    public String getUploadedBy() { return uploadedBy; }
    public void setUploadedBy(String uploadedBy) { this.uploadedBy = uploadedBy; }
    public String getUploadedAt() { return uploadedAt; }
    public void setUploadedAt(String uploadedAt) { this.uploadedAt = uploadedAt; }
    public String getExpiryDate() { return expiryDate; }
    public void setExpiryDate(String expiryDate) { this.expiryDate = expiryDate; }
    public String getDmsRef() { return dmsRef; }
    public void setDmsRef(String dmsRef) { this.dmsRef = dmsRef; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public int getVersion() { return version != null ? version : 1; }
    public void setVersion(int version) { this.version = version; }
    public String getParentDocumentId() { return parentDocumentId; }
    public void setParentDocumentId(String parentDocumentId) { this.parentDocumentId = parentDocumentId; }
    public String getVersionNotes() { return versionNotes; }
    public void setVersionNotes(String versionNotes) { this.versionNotes = versionNotes; }
    public boolean isLatest() { return isLatest == null || isLatest; }
    public void setLatest(boolean latest) { isLatest = latest; }
    public long getFileSize() { return fileSize != null ? fileSize : 0L; }
    public void setFileSize(long fileSize) { this.fileSize = fileSize; }
    public void setFileSize(Long fileSize) { this.fileSize = fileSize; }

    @JsonSetter("fileSize")
    public void setFileSizeFromJson(Object rawSize) {
        this.fileSize = parseFlexibleFileSize(rawSize);
    }

    /**
     * Parses numeric byte counts or human-formatted size labels (e.g. "0.37 MB", "512 KB", "102,400")
     * without failing Jackson deserialization.
     */
    public static long parseFlexibleFileSize(Object raw) {
        if (raw == null) return 0L;
        if (raw instanceof Number n) {
            return Math.max(0L, n.longValue());
        }
        String text = raw.toString().trim();
        if (text.isEmpty()) return 0L;
        String clean = text.replace(",", "");
        Matcher m = Pattern.compile("^(\\d+(?:\\.\\d+)?)\\s*(gb|g|mb|m|kb|k|bytes|byte|b)?$", Pattern.CASE_INSENSITIVE).matcher(clean);
        if (m.find()) {
            try {
                double val = Double.parseDouble(m.group(1));
                String unit = m.group(2) != null ? m.group(2).toLowerCase(Locale.ROOT) : "";
                double bytes = switch (unit) {
                    case "gb", "g" -> val * 1024.0 * 1024.0 * 1024.0;
                    case "mb", "m" -> val * 1024.0 * 1024.0;
                    case "kb", "k" -> val * 1024.0;
                    default -> val;
                };
                return Math.max(0L, Math.round(bytes));
            } catch (NumberFormatException ignored) {
                return 0L;
            }
        }
        try {
            return Math.max(0L, Math.round(Double.parseDouble(clean)));
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }
    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
    public String getFileUrl() { return fileUrl; }
    public void setFileUrl(String fileUrl) { this.fileUrl = fileUrl; }
    public String getFileContent() { return fileContent; }
    public void setFileContent(String fileContent) { this.fileContent = fileContent; }
    public String getRemarks() { return remarks; }
    public void setRemarks(String remarks) { this.remarks = remarks; }
    public String getRetentionPolicy() { return retentionPolicy; }
    public void setRetentionPolicy(String retentionPolicy) { this.retentionPolicy = retentionPolicy; }
    public String getDocumentType() { return type; }
    public void setDocumentType(String documentType) { this.type = documentType; }
    public String getDocumentNumber() { return dmsRef != null ? dmsRef : id; }
    public void setDocumentNumber(String documentNumber) { this.dmsRef = documentNumber; }
    public String getVerifiedBy() { return verifiedBy; }
    public void setVerifiedBy(String verifiedBy) { this.verifiedBy = verifiedBy; }
    public String getVerifiedAt() { return verifiedAt; }
    public void setVerifiedAt(String verifiedAt) { this.verifiedAt = verifiedAt; }
    public String getStoragePath() { return fileUrl != null ? fileUrl : (dmsRef != null ? dmsRef : fileName); }
    public void setStoragePath(String storagePath) { this.fileUrl = storagePath; }
}
