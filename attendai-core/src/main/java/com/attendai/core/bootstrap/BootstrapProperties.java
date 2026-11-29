package com.attendai.core.bootstrap;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuration properties for the first-administrator bootstrap mechanism.
 *
 * <p>Bound from the {@code attendai.bootstrap} prefix in application configuration.
 *
 * <p>Bootstrap is triggered ONLY when ALL of the following are true:
 * <ol>
 *   <li>{@code enabled = true}</li>
 *   <li>{@code admin-email} is non-blank</li>
 *   <li>{@code admin-password} meets the application's password policy</li>
 *   <li>The {@code users} table currently contains zero records</li>
 * </ol>
 *
 * <p>Configuration via environment variables (recommended for production):
 * <pre>
 *   ATTENDAI_BOOTSTRAP_ENABLED=true
 *   ATTENDAI_BOOTSTRAP_ADMIN_EMAIL=admin@yourschool.com
 *   ATTENDAI_BOOTSTRAP_ADMIN_PASSWORD=ChangeMe1!
 *   ATTENDAI_BOOTSTRAP_ADMIN_FIRST_NAME=System
 *   ATTENDAI_BOOTSTRAP_ADMIN_LAST_NAME=Administrator
 * </pre>
 *
 * <p><strong>Security notes:</strong>
 * <ul>
 *   <li>Never commit real credentials in application.yml or application-dev.yml.</li>
 *   <li>The bootstrap admin is created with {@code mustChangePassword = true}, forcing
 *       a password change on the first login.</li>
 *   <li>Disable bootstrap ({@code enabled = false}) after the first successful deployment
 *       to prevent accidental re-triggering.</li>
 * </ul>
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "attendai.bootstrap")
public class BootstrapProperties {

    /**
     * Master on/off switch. Bootstrap never runs when {@code false}.
     * Default: {@code false} — bootstrap is opt-in.
     */
    private boolean enabled = false;

    /**
     * Email address of the initial system administrator.
     * Must be a valid email address.
     */
    private String adminEmail;

    /**
     * Plaintext password for the initial system administrator.
     * Will be BCrypt-hashed by {@code UserService.createUser()} — never stored plain.
     * Must satisfy the application password policy:
     * 8+ characters, ≥1 uppercase, ≥1 lowercase, ≥1 digit.
     */
    private String adminPassword;

    /** First name for the administrator's Person record. Default: "System". */
    private String adminFirstName = "System";

    /** Last name for the administrator's Person record. Default: "Administrator". */
    private String adminLastName = "Administrator";

    /**
     * Username for the initial administrator account.
     * Derived from email if not provided (characters before the @).
     */
    private String adminUsername;

    /**
     * Returns true when bootstrap is fully configured and can run.
     * Does not check whether users already exist — that check is done in the initializer.
     */
    public boolean isFullyConfigured() {
        return enabled
                && adminEmail != null && !adminEmail.isBlank()
                && adminPassword != null && !adminPassword.isBlank();
    }

    /**
     * Returns the effective username: explicit value, or the local part of the email.
     */
    public String resolveUsername() {
        if (adminUsername != null && !adminUsername.isBlank()) {
            return adminUsername;
        }
        if (adminEmail != null && adminEmail.contains("@")) {
            // e.g. "admin@example.com" → "admin"
            return adminEmail.substring(0, adminEmail.indexOf('@'))
                    .replaceAll("[^a-zA-Z0-9._\\-]", "_");
        }
        return "admin";
    }
}
