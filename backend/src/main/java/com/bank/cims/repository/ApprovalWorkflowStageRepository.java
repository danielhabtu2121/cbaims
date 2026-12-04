package com.bank.cims.repository;

import com.bank.cims.model.ApprovalWorkflowStage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ApprovalWorkflowStageRepository extends JpaRepository<ApprovalWorkflowStage, String> {
    List<ApprovalWorkflowStage> findByWorkflowConfigIdOrderByStageOrderAsc(String workflowConfigId);
    void deleteByWorkflowConfigId(String workflowConfigId);
}
