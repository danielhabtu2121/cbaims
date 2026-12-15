package com.bank.cims.repository;

import com.bank.cims.model.Notification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface NotificationRepository extends JpaRepository<Notification, String> {
    Optional<Notification> findByDedupeKey(String dedupeKey);
    List<Notification> findByStatusInOrderBySentAtAsc(Collection<String> statuses);
    List<Notification> findByRecipientOrderBySentAtDesc(String recipient);
    List<Notification> findByRecipientUserIdOrderBySentAtDesc(String recipientUserId);
    List<Notification> findByTargetRoleOrderBySentAtDesc(String targetRole);
    List<Notification> findByBankWideTrueOrderBySentAtDesc();
    List<Notification> findAllByOrderBySentAtDesc();
    List<Notification> findTop500ByOrderBySentAtDesc();
    List<Notification> findTop500ByChannelIgnoreCaseOrderBySentAtDesc(String channel);
    List<Notification> findByChannelOrderBySentAtDesc(String channel);
    List<Notification> findByStatusOrderBySentAtDesc(String status);
    List<Notification> findByReadStatusOrderBySentAtDesc(String readStatus);
    long countByReadStatus(String readStatus);
    long countByStatus(String status);
    long countByChannel(String channel);
}
