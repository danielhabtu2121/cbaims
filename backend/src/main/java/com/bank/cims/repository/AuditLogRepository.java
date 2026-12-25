package com.bank.cims.repository;

import com.bank.cims.model.AuditLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface AuditLogRepository extends JpaRepository<AuditLog, String> {
    List<AuditLog> findByUserId(String userId);
    List<AuditLog> findByEntityId(String entityId);
    List<AuditLog> findByEntityIdOrderByTimestampDesc(String entityId);
    List<AuditLog> findByActionTypeAndEntityId(String actionType, String entityId);
    List<AuditLog> findTop500ByOrderByTimestampDesc();

    @Query("SELECT a FROM AuditLog a WHERE a.entityId IS NOT NULL AND UPPER(TRIM(a.entityId)) IN :entityKeys ORDER BY a.timestamp DESC")
    List<AuditLog> findRecentByEntityKeysUpper(@Param("entityKeys") Collection<String> entityKeys, Pageable pageable);
}
