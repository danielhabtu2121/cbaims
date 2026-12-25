package com.bank.cims.repository;

import com.bank.cims.dto.OwnershipDocumentSummaryDto;
import com.bank.cims.model.OwnershipDocument;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface OwnershipDocumentRepository extends JpaRepository<OwnershipDocument, String> {
    List<OwnershipDocument> findByCollateralId(String collateralId);
    List<OwnershipDocument> findByCollateralIdIn(Collection<String> collateralIds);
    List<OwnershipDocument> findByEntityTypeAndEntityId(String entityType, String entityId);
    List<OwnershipDocument> findByEntityId(String entityId);
    List<OwnershipDocument> findByEntityIdIn(Collection<String> entityIds);
    List<OwnershipDocument> findByParentDocumentId(String parentDocumentId);
    default List<OwnershipDocument> findByCustomerId(String customerId) {
        return findByEntityId(customerId);
    }

    @Query("SELECT d FROM OwnershipDocument d WHERE d.id = :rootId OR d.parentDocumentId = :rootId OR d.id = :docId")
    List<OwnershipDocument> findVersionLineage(@Param("rootId") String rootId, @Param("docId") String docId);

    @Query("SELECT d FROM OwnershipDocument d WHERE LOWER(d.id) = LOWER(:ref) OR LOWER(COALESCE(d.dmsRef, '')) = LOWER(:ref) OR LOWER(COALESCE(d.fileUrl, '')) = LOWER(:ref) OR LOWER(COALESCE(d.name, '')) = LOWER(:ref)")
    List<OwnershipDocument> findMatchingReferenceRaw(@Param("ref") String ref);

    default List<OwnershipDocument> findMatchingReference(String ref) {
        if (ref == null || ref.isBlank()) return java.util.Collections.emptyList();
        return findMatchingReferenceRaw(ref.trim());
    }

    @Query("SELECT d FROM OwnershipDocument d WHERE UPPER(TRIM(COALESCE(d.collateralId, ''))) IN :keys OR UPPER(TRIM(COALESCE(d.entityId, ''))) IN :keys")
    List<OwnershipDocument> findByAssociatedKeysUpper(@Param("keys") Collection<String> keys);

    default List<OwnershipDocument> findByAssociatedKeysIgnoreCase(Collection<String> rawKeys) {
        if (rawKeys == null || rawKeys.isEmpty()) return java.util.Collections.emptyList();
        java.util.Set<String> keys = new java.util.LinkedHashSet<>();
        for (String k : rawKeys) {
            if (k != null && !k.isBlank()) keys.add(k.trim().toUpperCase(java.util.Locale.ROOT));
        }
        if (keys.isEmpty()) return java.util.Collections.emptyList();
        return findByAssociatedKeysUpper(keys);
    }

    @Query("SELECT new com.bank.cims.dto.OwnershipDocumentSummaryDto(d.id, d.entityType, d.entityId, d.collateralId, d.name, d.type, d.fileName, COALESCE(d.fileSize, 0L), d.contentType, d.uploadDate, d.uploadedAt, d.uploadedBy, d.dmsRef, d.remarks, d.verificationStatus, d.status, d.expiryDate, COALESCE(d.version, 1), COALESCE(d.isLatest, true)) FROM OwnershipDocument d")
    List<OwnershipDocumentSummaryDto> findAllSummaries();

    @Query("SELECT new com.bank.cims.dto.OwnershipDocumentSummaryDto(d.id, d.entityType, d.entityId, d.collateralId, d.name, d.type, d.fileName, COALESCE(d.fileSize, 0L), d.contentType, d.uploadDate, d.uploadedAt, d.uploadedBy, d.dmsRef, d.remarks, d.verificationStatus, d.status, d.expiryDate, COALESCE(d.version, 1), COALESCE(d.isLatest, true)) FROM OwnershipDocument d WHERE d.collateralId IN :collateralIds")
    List<OwnershipDocumentSummaryDto> findSummariesByCollateralIdIn(@Param("collateralIds") Collection<String> collateralIds);

    @Query("SELECT new com.bank.cims.dto.OwnershipDocumentSummaryDto(d.id, d.entityType, d.entityId, d.collateralId, d.name, d.type, d.fileName, COALESCE(d.fileSize, 0L), d.contentType, d.uploadDate, d.uploadedAt, d.uploadedBy, d.dmsRef, d.remarks, d.verificationStatus, d.status, d.expiryDate, COALESCE(d.version, 1), COALESCE(d.isLatest, true)) FROM OwnershipDocument d WHERE d.collateralId IS NOT NULL AND UPPER(TRIM(d.collateralId)) IN :keys")
    List<OwnershipDocumentSummaryDto> findSummariesByCollateralKeysUpper(@Param("keys") Collection<String> keys);

    @Query("SELECT new com.bank.cims.dto.OwnershipDocumentSummaryDto(d.id, d.entityType, d.entityId, d.collateralId, d.name, d.type, d.fileName, COALESCE(d.fileSize, 0L), d.contentType, d.uploadDate, d.uploadedAt, d.uploadedBy, d.dmsRef, d.remarks, d.verificationStatus, d.status, d.expiryDate, COALESCE(d.version, 1), COALESCE(d.isLatest, true)) FROM OwnershipDocument d WHERE d.entityId IS NOT NULL AND UPPER(TRIM(d.entityId)) IN :keys")
    List<OwnershipDocumentSummaryDto> findSummariesByEntityKeysUpper(@Param("keys") Collection<String> keys);

    @Query("SELECT new com.bank.cims.dto.OwnershipDocumentSummaryDto(d.id, d.entityType, d.entityId, d.collateralId, d.name, d.type, d.verificationStatus, d.status, d.expiryDate, COALESCE(d.version, 1), COALESCE(d.isLatest, true), d.dmsRef, d.fileName, CASE WHEN (d.fileContent IS NOT NULL AND d.fileContent <> '') THEN true ELSE false END) FROM OwnershipDocument d")
    List<OwnershipDocumentSummaryDto> findAllScanSummaries();

    @Query("SELECT new com.bank.cims.dto.OwnershipDocumentSummaryDto(d.id, d.entityType, d.entityId, d.collateralId, d.name, d.type, d.verificationStatus, d.status, d.expiryDate, COALESCE(d.version, 1), COALESCE(d.isLatest, true), d.dmsRef, d.fileName, CASE WHEN (d.fileContent IS NOT NULL AND d.fileContent <> '') THEN true ELSE false END) FROM OwnershipDocument d WHERE UPPER(TRIM(COALESCE(d.collateralId, ''))) IN :keys OR UPPER(TRIM(COALESCE(d.entityId, ''))) IN :keys")
    List<OwnershipDocumentSummaryDto> findScanSummariesByAssociatedKeysUpper(@Param("keys") Collection<String> keys);

    default List<OwnershipDocumentSummaryDto> findScanSummariesByKeysIgnoreCase(Collection<String> rawKeys) {
        if (rawKeys == null || rawKeys.isEmpty()) return java.util.Collections.emptyList();
        java.util.Set<String> keys = new java.util.LinkedHashSet<>();
        for (String k : rawKeys) {
            if (k != null && !k.isBlank()) keys.add(k.trim().toUpperCase(java.util.Locale.ROOT));
        }
        if (keys.isEmpty()) return java.util.Collections.emptyList();
        return findScanSummariesByAssociatedKeysUpper(keys);
    }
}
