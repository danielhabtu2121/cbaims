package com.bank.cims.repository;

import com.bank.cims.model.SchedulerLock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

@Repository
public interface SchedulerLockRepository extends JpaRepository<SchedulerLock, String> {

    @Modifying
    @Query("UPDATE SchedulerLock l SET l.lockedUntil = :newUntil, l.lockedBy = :owner, l.acquiredAt = :now " +
           "WHERE l.lockName = :name AND (l.lockedUntil IS NULL OR l.lockedUntil < :now)")
    int tryAcquireExisting(@Param("name") String lockName,
                           @Param("owner") String owner,
                           @Param("now") LocalDateTime now,
                           @Param("newUntil") LocalDateTime newUntil);

    @Modifying
    @Query("UPDATE SchedulerLock l SET l.lockedUntil = null, l.lockedBy = null WHERE l.lockName = :name AND l.lockedBy = :owner")
    int releaseLock(@Param("name") String lockName, @Param("owner") String owner);
}
