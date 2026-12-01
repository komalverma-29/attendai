package com.attendai.core.auth.service;

import com.attendai.core.auth.config.SecurityProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory brute-force protection for the login endpoint.
 *
 * <h2>Mechanism</h2>
 * <p>Tracks consecutive failed login attempts per user ID in a
 * {@link ConcurrentHashMap}. When the configured threshold
 * ({@code attendai.security.max-login-attempts}) is reached, the account
 * is considered <em>temporarily locked</em> for
 * {@code attendai.security.lockout-duration-minutes} minutes.
 * After the lockout period the entry is naturally cleared on the next
 * failed attempt, allowing login to resume.
 *
 * <h2>Thread safety</h2>
 * <p>All reads and writes use atomic operations on {@link ConcurrentHashMap}.
 * Concurrent failed logins may occasionally not all count (CAS semantics),
 * but the threshold is a "best effort" defence, not a hard guarantee —
 * this is acceptable for the operational use case.
 *
 * <h2>No DB changes</h2>
 * <p>State is in-process only. A server restart resets all counters, which is
 * acceptable for a temporary lockout. If sticky persistence across restarts
 * is required in future, replace this with a Redis-backed implementation
 * behind the same interface.
 *
 * <h2>Enumeration safety</h2>
 * <p>Callers must return the same generic "Invalid credentials" error whether
 * the account is locked OR the credentials are wrong — this service does
 * not leak lock state to the caller's response.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginAttemptService {

    private final SecurityProperties securityProperties;

    /** Stores per-user attempt state. Key = userId. */
    private final ConcurrentHashMap<Long, AttemptRecord> attempts = new ConcurrentHashMap<>();

    // -------------------------------------------------------------------------
    // Public API consumed by AuthServiceImpl
    // -------------------------------------------------------------------------

    /**
     * Returns {@code true} when the account is currently within the lockout
     * window and must not be allowed to authenticate.
     *
     * <p>Returns {@code false} if brute-force protection is disabled
     * ({@code maxLoginAttempts == 0}).
     */
    public boolean isLockedOut(Long userId) {
        if (!isEnabled()) return false;
        AttemptRecord record = attempts.get(userId);
        if (record == null) return false;
        if (record.lockedUntil != null && Instant.now().isBefore(record.lockedUntil)) {
            return true;
        }
        // Lockout has expired — remove stale record so the next failure starts fresh
        if (record.lockedUntil != null) {
            attempts.remove(userId, record);
        }
        return false;
    }

    /**
     * Records one failed login attempt for the given user.
     * Applies the lockout when the configured threshold is reached.
     */
    public void recordFailure(Long userId) {
        if (!isEnabled()) return;
        int max = securityProperties.getMaxLoginAttempts();

        attempts.compute(userId, (id, existing) -> {
            // Start fresh if no record or the previous lockout has expired
            if (existing == null
                    || (existing.lockedUntil != null
                        && !Instant.now().isBefore(existing.lockedUntil))) {
                existing = new AttemptRecord(0, null);
            }
            // Skip incrementing if already locked (avoid counter overflow)
            if (existing.lockedUntil != null) return existing;

            int newCount = existing.failureCount + 1;
            Instant lockUntil = null;
            if (newCount >= max) {
                lockUntil = Instant.now().plusSeconds(
                        (long) securityProperties.getLockoutDurationMinutes() * 60);
                log.warn("Account temporarily locked after {} failed attempts | userId={}",
                        newCount, userId);
            }
            return new AttemptRecord(newCount, lockUntil);
        });
    }

    /**
     * Resets the failure counter after a successful login.
     * Called by {@code AuthServiceImpl} once tokens have been issued.
     */
    public void recordSuccess(Long userId) {
        attempts.remove(userId);
    }

    /**
     * Returns the current failure count for a user (for testing / monitoring only).
     * Returns 0 if no record exists.
     */
    int failureCount(Long userId) {
        AttemptRecord r = attempts.get(userId);
        return r == null ? 0 : r.failureCount;
    }

    /** Clears all attempt records (for testing). */
    void clearAll() {
        attempts.clear();
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private boolean isEnabled() {
        return securityProperties.getMaxLoginAttempts() > 0;
    }

    /**
     * Immutable value object representing one user's attempt state.
     */
    private record AttemptRecord(int failureCount, Instant lockedUntil) {}
}
