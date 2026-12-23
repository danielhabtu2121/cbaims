package com.bank.cims.repository;

import com.bank.cims.model.AccessRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface AccessRequestRepository extends JpaRepository<AccessRequest, String> {
    Optional<AccessRequest> findByRequestNumber(String requestNumber);
    List<AccessRequest> findByAdObjectGuidAndStatusInOrderByCreatedAtDesc(String adObjectGuid, Collection<String> statuses);
    List<AccessRequest> findByAdObjectGuidOrderByCreatedAtDesc(String adObjectGuid);
    List<AccessRequest> findByAdUsernameIgnoreCaseOrderByCreatedAtDesc(String adUsername);
    List<AccessRequest> findByStatusInOrderByCreatedAtDesc(Collection<String> statuses);
    List<AccessRequest> findByStatusOrderByCreatedAtDesc(String status);
    List<AccessRequest> findAllByOrderByCreatedAtDesc();
}
