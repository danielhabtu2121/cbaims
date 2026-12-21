package com.bank.cims.dto;

import com.bank.cims.model.OwnershipDocument;
import com.fasterxml.jackson.annotation.JsonSetter;

public class OwnershipDocumentSummaryDto {
    private String id;
    private String entityType;
    private String entityId;
    private String collateralId;
    private String name;
    private String type;
    private String fileName;
    private long fileSize;
    private String contentType;
    private String uploadDate;
    private String uploadedAt;
    private String uploadedBy;
    private String dmsRef;
    private String remarks;
    private String verificationStatus;
    private String status;
    private String expiryDate;
    private int version;
    private boolean isLatest;
    private boolean hasFileContent;

    public OwnershipDocumentSummaryDto() {}

    public OwnershipDocumentSummaryDto(String id, String entityType, String entityId, String collateralId,
                                      String name, String type, String verificationStatus, String status,
                                      String expiryDate, Integer version, Boolean isLatest) {
        this(id, entityType, entityId, collateralId, name, type, null, 0L, null,
                null, null, null, null, null, verificationStatus, status, expiryDate, version, isLatest);
    }

    public OwnershipDocumentSummaryDto(String id, String entityType, String entityId, String collateralId,
                                      String name, String type, String fileName, Long fileSize, String contentType,
                                      String uploadDate, String uploadedAt, String uploadedBy, String dmsRef, String remarks,
                                      String verificationStatus, String status,
                                      String expiryDate, Integer version, Boolean isLatest) {
        this.id = id;
        this.entityType = entityType;
        this.entityId = entityId;
        this.collateralId = collateralId;
        this.name = name;
        this.type = type;
        this.fileName = fileName;
        this.fileSize = fileSize != null ? fileSize : 0L;
        this.contentType = contentType;
        this.uploadDate = uploadDate;
        this.uploadedAt = uploadedAt;
        this.uploadedBy = uploadedBy;
        this.dmsRef = dmsRef;
        this.remarks = remarks;
        this.verificationStatus = verificationStatus;
        this.status = status;
        this.expiryDate = expiryDate;
        this.version = version != null ? version : 1;
        this.isLatest = isLatest != null ? isLatest : true;
    }

    public OwnershipDocumentSummaryDto(String id, String entityType, String entityId, String collateralId,
                                      String name, String type, String verificationStatus, String status,
                                      String expiryDate, Integer version, Boolean isLatest,
                                      String dmsRef, String fileName, Boolean hasFileContent) {
        this(id, entityType, entityId, collateralId, name, type, verificationStatus, status, expiryDate, version, isLatest);
        this.dmsRef = dmsRef;
        this.fileName = fileName;
        this.hasFileContent = hasFileContent != null && hasFileContent;
    }

    public static OwnershipDocumentSummaryDto fromEntity(com.bank.cims.model.OwnershipDocument d) {
        boolean hasContent = d.getFileContent() != null && !d.getFileContent().isBlank();
        return new OwnershipDocumentSummaryDto(
                d.getId(), d.getEntityType(), d.getEntityId(), d.getCollateralId(),
                d.getName(), d.getType(), d.getVerificationStatus(), d.getStatus(),
                d.getExpiryDate(), d.getVersion(), d.isLatest(),
                d.getDmsRef(), d.getFileName(), hasContent
        );
    }

    public boolean hasAuthenticReference(boolean includeFileName) {
        return hasFileContent
                || (dmsRef != null && !dmsRef.isBlank())
                || (includeFileName && fileName != null && !fileName.isBlank());
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getEntityType() { return entityType; }
    public void setEntityType(String entityType) { this.entityType = entityType; }

    public String getEntityId() { return entityId; }
    public void setEntityId(String entityId) { this.entityId = entityId; }

    public String getCollateralId() { return collateralId; }
    public void setCollateralId(String collateralId) { this.collateralId = collateralId; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }

    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }

    public long getFileSize() { return fileSize; }
    public void setFileSize(long fileSize) { this.fileSize = fileSize; }

    @JsonSetter("fileSize")
    public void setFileSizeFromJson(Object rawSize) {
        this.fileSize = OwnershipDocument.parseFlexibleFileSize(rawSize);
    }

    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }

    public String getUploadDate() { return uploadDate; }
    public void setUploadDate(String uploadDate) { this.uploadDate = uploadDate; }

    public String getUploadedAt() { return uploadedAt; }
    public void setUploadedAt(String uploadedAt) { this.uploadedAt = uploadedAt; }

    public String getUploadedBy() { return uploadedBy; }
    public void setUploadedBy(String uploadedBy) { this.uploadedBy = uploadedBy; }

    public String getDmsRef() { return dmsRef; }
    public void setDmsRef(String dmsRef) { this.dmsRef = dmsRef; }

    public String getRemarks() { return remarks; }
    public void setRemarks(String remarks) { this.remarks = remarks; }

    public String getVerificationStatus() { return verificationStatus; }
    public void setVerificationStatus(String verificationStatus) { this.verificationStatus = verificationStatus; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getExpiryDate() { return expiryDate; }
    public void setExpiryDate(String expiryDate) { this.expiryDate = expiryDate; }

    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }

    public boolean isLatest() { return isLatest; }
    public void setLatest(boolean latest) { isLatest = latest; }

    public boolean isHasFileContent() { return hasFileContent; }
    public void setHasFileContent(boolean hasFileContent) { this.hasFileContent = hasFileContent; }
}
