package com.bank.cims.repository;

import com.bank.cims.model.WorkflowTask;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface WorkflowTaskRepository extends JpaRepository<WorkflowTask, String> {
    List<WorkflowTask> findByStatus(String status);
    List<WorkflowTask> findByCandidateRoleAndStatus(String candidateRole, String status);
    List<WorkflowTask> findByCandidateRoleIgnoreCaseAndStatus(String candidateRole, String status);
    List<WorkflowTask> findByMakerIdIgnoreCase(String makerId);
    List<WorkflowTask> findByMakerId(String makerId);
    List<WorkflowTask> findByEntityTypeAndEntityId(String entityType, String entityId);
    List<WorkflowTask> findByEntityId(String entityId);
    List<WorkflowTask> findByParentTaskId(String parentTaskId);
    List<WorkflowTask> findByStatusIgnoreCase(String status);

    @Query("SELECT t FROM WorkflowTask t WHERE UPPER(TRIM(t.status)) = 'PENDING' AND t.entityId IS NOT NULL AND UPPER(TRIM(t.entityId)) IN :entityKeys")
    List<WorkflowTask> findPendingByEntityKeysUpper(@Param("entityKeys") Collection<String> entityKeys);
}
