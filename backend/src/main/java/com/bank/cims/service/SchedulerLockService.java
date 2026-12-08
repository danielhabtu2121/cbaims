package com.bank.cims.service;

import com.bank.cims.model.SchedulerLock;
import com.bank.cims.repository.SchedulerLockRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Coordinates mutually exclusive execution across concurrent scheduler threads and instances.
 */
@Service
public class SchedulerLockService {
    private static final Logger log = LoggerFactory.getLogger(SchedulerLockService.class);

    @Autowired
    private SchedulerLockRepository schedulerLockRepository;

    private final ConcurrentHashMap<String, ReentrantLock> jvmLocks = new ConcurrentHashMap<>();
    private final String instancePrefix = UUID.randomUUID().toString().substring(0, 8);

    public String tryAcquire(String lockName, int leaseSeconds) {
        ReentrantLock local = jvmLocks.computeIfAbsent(lockName, k -> new ReentrantLock());
        if (!local.tryLock()) {
            return null;
        }
        String owner = instancePrefix + "-" + UUID.randomUUID().toString().substring(0, 8);
        try {
            boolean acquired = tryAcquireDbLease(lockName, owner, leaseSeconds);
            if (!acquired) {
                local.unlock();
                return null;
            }
            return owner;
        } catch (Exception e) {
            log.warn("Could not acquire DB scheduler lease {}: {}", lockName, e.getMessage());
            local.unlock();
            return null;
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    protected boolean tryAcquireDbLease(String lockName, String owner, int leaseSeconds) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime until = now.plusSeconds(Math.max(30, leaseSeconds));
        int updated = schedulerLockRepository.tryAcquireExisting(lockName, owner, now, until);
        if (updated > 0) {
            return true;
        }
        if (schedulerLockRepository.findById(lockName).isEmpty()) {
            try {
                schedulerLockRepository.saveAndFlush(new SchedulerLock(lockName, until, owner, now));
                return true;
            } catch (DataIntegrityViolationException ex) {
                return schedulerLockRepository.tryAcquireExisting(lockName, owner, now, until) > 0;
            }
        }
        return false;
    }

    public void release(String lockName, String owner) {
        if (owner == null) return;
        try {
            releaseDbLease(lockName, owner);
        } catch (Exception e) {
            log.debug("Release scheduler lease {} error: {}", lockName, e.getMessage());
        } finally {
            ReentrantLock local = jvmLocks.get(lockName);
            if (local != null && local.isHeldByCurrentThread()) {
                local.unlock();
            }
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    protected void releaseDbLease(String lockName, String owner) {
        schedulerLockRepository.releaseLock(lockName, owner);
    }
}
