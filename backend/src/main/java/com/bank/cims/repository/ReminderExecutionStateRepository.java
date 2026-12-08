package com.bank.cims.repository;

import com.bank.cims.model.ReminderExecutionState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ReminderExecutionStateRepository extends JpaRepository<ReminderExecutionState, String> {
    Optional<ReminderExecutionState> findByPolicyIdAndScheduleId(String policyId, String scheduleId);
    List<ReminderExecutionState> findByPolicyId(String policyId);
    List<ReminderExecutionState> findByScheduleId(String scheduleId);
}
