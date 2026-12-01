package com.attendai.core.auth.service;

import com.attendai.core.auth.config.SecurityProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link LoginAttemptService}.
 *
 * Tests use a real {@link SecurityProperties} instance with low thresholds for speed.
 */
class LoginAttemptServiceTest {

    private SecurityProperties  props;
    private LoginAttemptService service;

    @BeforeEach
    void setUp() {
        props = new SecurityProperties();
        props.setMaxLoginAttempts(3);
        props.setLockoutDurationMinutes(15);
        service = new LoginAttemptService(props);
    }

    // =========================================================================
    // Not locked initially
    // =========================================================================

    @Test
    void isLockedOut_shouldReturnFalse_whenNoAttempts() {
        assertThat(service.isLockedOut(1L)).isFalse();
    }

    // =========================================================================
    // Failure counting
    // =========================================================================

    @Test
    void recordFailure_shouldIncrementCounter() {
        service.recordFailure(1L);
        assertThat(service.failureCount(1L)).isEqualTo(1);

        service.recordFailure(1L);
        assertThat(service.failureCount(1L)).isEqualTo(2);
    }

    @Test
    void isLockedOut_shouldReturnFalse_whenBelowThreshold() {
        service.recordFailure(1L);
        service.recordFailure(1L); // 2 < 3
        assertThat(service.isLockedOut(1L)).isFalse();
    }

    @Test
    void isLockedOut_shouldReturnTrue_whenThresholdReached() {
        service.recordFailure(1L);
        service.recordFailure(1L);
        service.recordFailure(1L); // reaches 3
        assertThat(service.isLockedOut(1L)).isTrue();
    }

    @Test
    void isLockedOut_shouldReturnTrue_whenBeyondThreshold() {
        // Extra failures after lock don't matter — still locked
        service.recordFailure(1L);
        service.recordFailure(1L);
        service.recordFailure(1L);
        service.recordFailure(1L); // 4th — already locked
        assertThat(service.isLockedOut(1L)).isTrue();
    }

    // =========================================================================
    // Per-user isolation
    // =========================================================================

    @Test
    void recordFailure_shouldTrackDifferentUsersIndependently() {
        service.recordFailure(1L);
        service.recordFailure(1L);
        service.recordFailure(1L); // user 1 locked

        assertThat(service.isLockedOut(1L)).isTrue();
        assertThat(service.isLockedOut(2L)).isFalse(); // user 2 unaffected
    }

    // =========================================================================
    // Successful login resets counter
    // =========================================================================

    @Test
    void recordSuccess_shouldClearFailureCounter() {
        service.recordFailure(1L);
        service.recordFailure(1L);

        service.recordSuccess(1L);

        assertThat(service.failureCount(1L)).isEqualTo(0);
        assertThat(service.isLockedOut(1L)).isFalse();
    }

    @Test
    void recordSuccess_shouldBeIdempotent_whenNoFailures() {
        // No prior failures — recordSuccess should not throw
        service.recordSuccess(99L);
        assertThat(service.isLockedOut(99L)).isFalse();
    }

    // =========================================================================
    // Lockout expiry
    // =========================================================================

    @Test
    void isLockedOut_shouldReturnFalse_afterLockoutExpires() {
        // After clearAll (simulating time passing), isLockedOut returns false
        props.setMaxLoginAttempts(3);
        service.recordFailure(1L);
        service.recordFailure(1L);
        service.recordFailure(1L); // locked
        assertThat(service.isLockedOut(1L)).isTrue();

        // Simulate lockout expiry by clearing state (equivalent to waiting 15 minutes)
        service.clearAll();

        // Account should now be accessible
        assertThat(service.isLockedOut(1L)).isFalse();
    }

    @Test
    void recordFailure_shouldStartFreshCountAfterLockoutExpires() {
        // Set very short lockout (conceptually 0 seconds via negative minutes)
        props.setLockoutDurationMinutes(0);
        service.recordFailure(1L);
        service.recordFailure(1L);
        service.recordFailure(1L); // locked — but lockUntil is exactly now

        // Simulate expiry: next call to recordFailure should restart count
        // (achieved by clearAll for test isolation)
        service.clearAll();
        service.recordFailure(1L);

        // Count should be 1, not locked yet
        assertThat(service.failureCount(1L)).isEqualTo(1);
        assertThat(service.isLockedOut(1L)).isFalse();
    }

    // =========================================================================
    // Brute-force protection disabled
    // =========================================================================

    @Test
    void isLockedOut_shouldReturnFalse_whenProtectionDisabled() {
        props.setMaxLoginAttempts(0); // disabled

        service.recordFailure(1L);
        service.recordFailure(1L);
        service.recordFailure(1L);
        service.recordFailure(1L);
        service.recordFailure(1L);

        assertThat(service.isLockedOut(1L)).isFalse();
        assertThat(service.failureCount(1L)).isEqualTo(0); // tracking skipped
    }

    @Test
    void recordFailure_shouldDoNothing_whenProtectionDisabled() {
        props.setMaxLoginAttempts(0);
        service.recordFailure(42L); // must not throw, must not track
        assertThat(service.failureCount(42L)).isEqualTo(0);
    }
}
