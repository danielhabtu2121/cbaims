package com.bank.cims.repository;

import com.bank.cims.model.OnboardingSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface OnboardingSessionRepository extends JpaRepository<OnboardingSession, String> {
    Optional<OnboardingSession> findByIdAndRevokedFalse(String id);
    List<OnboardingSession> findByAdObjectGuidAndRevokedFalse(String adObjectGuid);
    List<OnboardingSession> findByAdUsernameIgnoreCaseAndRevokedFalse(String adUsername);
}
