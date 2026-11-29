package com.attendai.core.bootstrap;

import com.attendai.core.person.dto.CreatePersonRequest;
import com.attendai.core.person.service.PersonService;
import com.attendai.core.role.dto.AssignRoleRequest;
import com.attendai.core.role.service.RoleService;
import com.attendai.core.user.dto.CreateUserRequest;
import com.attendai.core.user.repository.UserRepository;
import com.attendai.core.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Conditionally creates the first system administrator on application startup.
 *
 * <h2>When it runs</h2>
 * <p>This runner executes after Flyway migrations and Spring context startup.
 * It only performs work when ALL of the following are true:
 * <ol>
 *   <li>{@code attendai.bootstrap.enabled = true}</li>
 *   <li>{@code attendai.bootstrap.admin-email} and {@code admin-password} are configured</li>
 *   <li>The {@code users} table currently has <strong>zero</strong> records</li>
 * </ol>
 *
 * <h2>What it creates</h2>
 * <ol>
 *   <li>A {@code Person} record (minimal identity — first/last name and email)</li>
 *   <li>A {@code User} record linked to that person, with {@code mustChangePassword = true}</li>
 *   <li>Assigns the {@code SYSTEM_ADMIN} role to the new user</li>
 * </ol>
 *
 * <h2>Idempotency</h2>
 * <p>The runner checks {@code userRepository.count() == 0} before acting.
 * If any user already exists (including soft-deleted users if they were hard-counted),
 * the entire bootstrap block is skipped. Running the application more than once
 * against a non-empty database is safe.
 *
 * <h2>Security</h2>
 * <ul>
 *   <li>Password is passed to {@code UserService.createUser()} which applies BCrypt hashing
 *       — the plaintext password never touches the database.</li>
 *   <li>{@code mustChangePassword = true} is set on the created account, forcing a
 *       password change on the first login.</li>
 *   <li>This class is excluded from the {@code test} Spring profile
 *       ({@code @Profile("!test")}) to prevent accidental interference with unit tests.</li>
 *   <li>No public HTTP endpoint is created or exposed.</li>
 * </ul>
 */
@Slf4j
@Component
@Profile("!test")
@RequiredArgsConstructor
public class BootstrapAdminInitializer implements ApplicationRunner {

    private static final String SYSTEM_ADMIN_ROLE = "SYSTEM_ADMIN";

    private final BootstrapProperties bootstrapProperties;
    private final UserRepository      userRepository;
    private final PersonService       personService;
    private final UserService         userService;
    private final RoleService         roleService;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!bootstrapProperties.isEnabled()) {
            log.debug("BootstrapAdminInitializer: bootstrap is disabled — skipping");
            return;
        }

        if (!bootstrapProperties.isFullyConfigured()) {
            log.warn("""
                    BootstrapAdminInitializer: bootstrap is ENABLED but not fully configured.
                    Set attendai.bootstrap.admin-email and attendai.bootstrap.admin-password
                    (or ATTENDAI_BOOTSTRAP_ADMIN_EMAIL / ATTENDAI_BOOTSTRAP_ADMIN_PASSWORD env vars).
                    Bootstrap skipped — the users table may still be empty!
                    """);
            return;
        }

        // Idempotency guard — count() uses COUNT(*) ignoring soft-delete filter
        // so even a deleted user would prevent a duplicate bootstrap.
        long userCount = userRepository.count();
        if (userCount > 0) {
            log.debug("BootstrapAdminInitializer: {} user(s) already exist — skipping bootstrap",
                    userCount);
            return;
        }

        log.warn("""
                ======================================================================
                BOOTSTRAP: No users found. Creating the initial system administrator.
                Email   : {}
                IMPORTANT: This account is created with mustChangePassword=true.
                           Change the password immediately after the first login.
                ======================================================================
                """, bootstrapProperties.getAdminEmail());

        try {
            // Step 1: Create the Person record
            CreatePersonRequest personReq = new CreatePersonRequest();
            personReq.setFirstName(bootstrapProperties.getAdminFirstName());
            personReq.setLastName(bootstrapProperties.getAdminLastName());
            personReq.setEmail(bootstrapProperties.getAdminEmail());
            var person = personService.createPerson(personReq);
            log.debug("BootstrapAdminInitializer: Person created with id={}", person.getId());

            // Step 2: Create the User linked to the Person
            // Password is BCrypt-hashed by UserService — plaintext never hits the DB.
            // mustChangePassword = true so the operator must change it on first login.
            CreateUserRequest userReq = new CreateUserRequest();
            userReq.setPersonId(person.getId());
            userReq.setEmail(bootstrapProperties.getAdminEmail());
            userReq.setUsername(bootstrapProperties.resolveUsername());
            userReq.setTemporaryPassword(bootstrapProperties.getAdminPassword());
            userReq.setMustChangePassword(true);
            var user = userService.createUser(userReq);
            log.debug("BootstrapAdminInitializer: User created with id={}", user.getId());

            // Step 3: Assign SYSTEM_ADMIN role
            var systemAdminRole = roleService.findByCode(SYSTEM_ADMIN_ROLE)
                    .orElseThrow(() -> new IllegalStateException(
                            "SYSTEM_ADMIN role not found — Flyway V6 migration may not have run"));
            AssignRoleRequest assignReq = new AssignRoleRequest();
            assignReq.setRoleId(systemAdminRole.getId());
            roleService.assignRoleToUser(user.getId(), assignReq);

            log.warn("""
                    ======================================================================
                    BOOTSTRAP COMPLETE: System administrator created successfully.
                    Email   : {}
                    Username: {}
                    Role    : SYSTEM_ADMIN
                    ACTION REQUIRED: Log in and change the password immediately.
                    ======================================================================
                    """, user.getEmail(), user.getUsername());

        } catch (Exception ex) {
            log.error("BootstrapAdminInitializer: Failed to create bootstrap admin — {}",
                    ex.getMessage(), ex);
            // Re-throw so the application fails fast if bootstrap is configured but broken.
            // An operator should see this error and fix the configuration.
            throw new IllegalStateException(
                    "Bootstrap admin creation failed: " + ex.getMessage(), ex);
        }
    }
}
