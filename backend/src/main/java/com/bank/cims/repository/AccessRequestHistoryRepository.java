package com.bank.cims.repository;

import com.bank.cims.model.AccessRequestHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AccessRequestHistoryRepository extends JpaRepository<AccessRequestHistory, String> {
    List<AccessRequestHistory> findByAccessRequestIdOrderByCreatedAtAsc(String accessRequestId);
}
