package com.attendai.core.auth.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Security configuration properties.
 *
 * Bound from {@code application.yml} under the prefix {@code attendai.security}.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "attendai.security")
public class SecurityProperties {

    /** BCrypt work factor. Minimum enforced value: 10. Default: 12. */
    private int bcryptStrength = 12;

    /** Maximum concurrent active refresh tokens per user. Default: 5. */
    private int maxSessions = 5;

    /** Password reset token TTL in seconds. Default: 3600 (1 hour). */
    private long resetTokenExpiry = 3_600L;

    /**
     * CORS allowed origins. Must be explicitly configured — wildcard (*) is
     * not permitted in production.
     */
    private List<String> allowedOrigins = List.of("http://localhost:3000");

    /**
     * Maximum consecutive failed login attempts before an account is temporarily locked.
     * Default: 5. Set to 0 to disable brute-force protection.
     */
    private int maxLoginAttempts = 5;

    /**
     * Duration in minutes for which an account is locked after reaching
     * {@link #maxLoginAttempts} consecutive failures. Default: 15 minutes.
     */
    private int lockoutDurationMinutes = 15;
}
