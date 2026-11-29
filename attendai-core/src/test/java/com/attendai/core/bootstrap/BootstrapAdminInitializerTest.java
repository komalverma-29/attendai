package com.attendai.core.bootstrap;

import com.attendai.core.person.dto.CreatePersonRequest;
import com.attendai.core.person.dto.PersonResponse;
import com.attendai.core.person.service.PersonService;
import com.attendai.core.role.dto.AssignRoleRequest;
import com.attendai.core.role.dto.RoleResponse;
import com.attendai.core.role.service.RoleService;
import com.attendai.core.user.dto.CreateUserRequest;
import com.attendai.core.user.dto.UserResponse;
import com.attendai.core.user.entity.UserStatus;
import com.attendai.core.user.repository.UserRepository;
import com.attendai.core.user.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.ApplicationArguments;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link BootstrapAdminInitializer}.
 *
 * <p>These tests run with {@code @Profile("!test")} excluded by running the class
 * directly (not via Spring context), so the profile guard does not apply here.
 * The profile guard only applies when Spring starts the component automatically.
 */
@ExtendWith(MockitoExtension.class)
class BootstrapAdminInitializerTest {

    @Mock UserRepository      userRepository;
    @Mock PersonService       personService;
    @Mock UserService         userService;
    @Mock RoleService         roleService;
    @Mock ApplicationArguments appArgs;

    private BootstrapProperties    props;
    private BootstrapAdminInitializer initializer;

    @BeforeEach
    void setUp() {
        props = new BootstrapProperties();
        initializer = new BootstrapAdminInitializer(
                props, userRepository, personService, userService, roleService);
    }

    // =========================================================================
    // Bootstrap disabled
    // =========================================================================

    @Test
    void run_shouldDoNothing_whenBootstrapDisabled() throws Exception {
        props.setEnabled(false);

        initializer.run(appArgs);

        verify(userRepository, never()).count();
        verify(personService,  never()).createPerson(any());
        verify(userService,    never()).createUser(any());
        verify(roleService,    never()).assignRoleToUser(anyLong(), any());
    }

    // =========================================================================
    // Bootstrap enabled but misconfigured
    // =========================================================================

    @Test
    void run_shouldLogWarningAndSkip_whenEnabledButEmailMissing() throws Exception {
        props.setEnabled(true);
        props.setAdminPassword("Password1!");
        // adminEmail not set — null/blank

        initializer.run(appArgs);

        verify(userRepository, never()).count();
        verify(personService,  never()).createPerson(any());
    }

    @Test
    void run_shouldLogWarningAndSkip_whenEnabledButPasswordMissing() throws Exception {
        props.setEnabled(true);
        props.setAdminEmail("admin@example.com");
        // adminPassword not set

        initializer.run(appArgs);

        verify(userRepository, never()).count();
        verify(personService,  never()).createPerson(any());
    }

    @Test
    void run_shouldLogWarningAndSkip_whenEnabledButBothCredentialsMissing() throws Exception {
        props.setEnabled(true);
        // Neither email nor password set

        initializer.run(appArgs);

        verify(userRepository, never()).count();
    }

    // =========================================================================
    // Users already exist — idempotency
    // =========================================================================

    @Test
    void run_shouldDoNothing_whenUsersAlreadyExist() throws Exception {
        configureFullyEnabled();
        when(userRepository.count()).thenReturn(1L);

        initializer.run(appArgs);

        verify(personService, never()).createPerson(any());
        verify(userService,   never()).createUser(any());
        verify(roleService,   never()).assignRoleToUser(anyLong(), any());
    }

    @Test
    void run_shouldDoNothing_whenMultipleUsersExist() throws Exception {
        configureFullyEnabled();
        when(userRepository.count()).thenReturn(42L);

        initializer.run(appArgs);

        verify(personService, never()).createPerson(any());
    }

    // =========================================================================
    // Successful bootstrap
    // =========================================================================

    @Test
    void run_shouldCreatePersonUserAndAssignRole_whenNoUsersExist() throws Exception {
        configureFullyEnabled();
        when(userRepository.count()).thenReturn(0L);

        PersonResponse person = buildPersonResponse(1L);
        when(personService.createPerson(any())).thenReturn(person);

        UserResponse user = buildUserResponse(10L);
        when(userService.createUser(any())).thenReturn(user);

        RoleResponse role = buildRoleResponse(99L, "SYSTEM_ADMIN");
        when(roleService.findByCode("SYSTEM_ADMIN")).thenReturn(Optional.of(role));

        initializer.run(appArgs);

        verify(personService).createPerson(any());
        verify(userService).createUser(any());
        verify(roleService).assignRoleToUser(anyLong(), any());
    }

    @Test
    void run_shouldPassCorrectEmailAndNameToPerson() throws Exception {
        configureFullyEnabled();
        props.setAdminFirstName("Alice");
        props.setAdminLastName("Smith");

        when(userRepository.count()).thenReturn(0L);
        PersonResponse person = buildPersonResponse(1L);
        when(personService.createPerson(any())).thenReturn(person);
        when(userService.createUser(any())).thenReturn(buildUserResponse(10L));
        when(roleService.findByCode("SYSTEM_ADMIN"))
                .thenReturn(Optional.of(buildRoleResponse(99L, "SYSTEM_ADMIN")));

        initializer.run(appArgs);

        ArgumentCaptor<CreatePersonRequest> captor =
                ArgumentCaptor.forClass(CreatePersonRequest.class);
        verify(personService).createPerson(captor.capture());

        assertThat(captor.getValue().getFirstName()).isEqualTo("Alice");
        assertThat(captor.getValue().getLastName()).isEqualTo("Smith");
        assertThat(captor.getValue().getEmail()).isEqualTo("bootstrap@example.com");
    }

    @Test
    void run_shouldSetMustChangePasswordTrue() throws Exception {
        configureFullyEnabled();
        when(userRepository.count()).thenReturn(0L);
        when(personService.createPerson(any())).thenReturn(buildPersonResponse(1L));
        when(userService.createUser(any())).thenReturn(buildUserResponse(10L));
        when(roleService.findByCode("SYSTEM_ADMIN"))
                .thenReturn(Optional.of(buildRoleResponse(99L, "SYSTEM_ADMIN")));

        initializer.run(appArgs);

        ArgumentCaptor<CreateUserRequest> captor = ArgumentCaptor.forClass(CreateUserRequest.class);
        verify(userService).createUser(captor.capture());

        // Must force a password change on first login — critical security requirement
        assertThat(captor.getValue().isMustChangePassword()).isTrue();
    }

    @Test
    void run_shouldPassCorrectEmailToUserCreation() throws Exception {
        configureFullyEnabled();
        when(userRepository.count()).thenReturn(0L);
        when(personService.createPerson(any())).thenReturn(buildPersonResponse(1L));
        when(userService.createUser(any())).thenReturn(buildUserResponse(10L));
        when(roleService.findByCode("SYSTEM_ADMIN"))
                .thenReturn(Optional.of(buildRoleResponse(99L, "SYSTEM_ADMIN")));

        initializer.run(appArgs);

        ArgumentCaptor<CreateUserRequest> captor = ArgumentCaptor.forClass(CreateUserRequest.class);
        verify(userService).createUser(captor.capture());

        assertThat(captor.getValue().getEmail()).isEqualTo("bootstrap@example.com");
        assertThat(captor.getValue().getTemporaryPassword()).isEqualTo("Bootstrap1!");
    }

    @Test
    void run_shouldPassPersonIdToUserCreation() throws Exception {
        configureFullyEnabled();
        when(userRepository.count()).thenReturn(0L);
        PersonResponse person = buildPersonResponse(77L); // specific person id
        when(personService.createPerson(any())).thenReturn(person);
        when(userService.createUser(any())).thenReturn(buildUserResponse(10L));
        when(roleService.findByCode("SYSTEM_ADMIN"))
                .thenReturn(Optional.of(buildRoleResponse(99L, "SYSTEM_ADMIN")));

        initializer.run(appArgs);

        ArgumentCaptor<CreateUserRequest> captor = ArgumentCaptor.forClass(CreateUserRequest.class);
        verify(userService).createUser(captor.capture());

        assertThat(captor.getValue().getPersonId()).isEqualTo(77L);
    }

    @Test
    void run_shouldAssignSystemAdminRoleToCreatedUser() throws Exception {
        configureFullyEnabled();
        when(userRepository.count()).thenReturn(0L);
        when(personService.createPerson(any())).thenReturn(buildPersonResponse(1L));
        when(userService.createUser(any())).thenReturn(buildUserResponse(55L));

        RoleResponse role = buildRoleResponse(99L, "SYSTEM_ADMIN");
        when(roleService.findByCode("SYSTEM_ADMIN")).thenReturn(Optional.of(role));

        initializer.run(appArgs);

        ArgumentCaptor<AssignRoleRequest> roleCaptor = ArgumentCaptor.forClass(AssignRoleRequest.class);
        ArgumentCaptor<Long> userIdCaptor = ArgumentCaptor.forClass(Long.class);
        verify(roleService).assignRoleToUser(userIdCaptor.capture(), roleCaptor.capture());

        assertThat(userIdCaptor.getValue()).isEqualTo(55L);
        assertThat(roleCaptor.getValue().getRoleId()).isEqualTo(99L);
    }

    // =========================================================================
    // Username resolution
    // =========================================================================

    @Test
    void resolveUsername_shouldUseExplicitUsername_whenProvided() {
        props.setEnabled(true);
        props.setAdminEmail("admin@example.com");
        props.setAdminPassword("Password1!");
        props.setAdminUsername("sysadmin");

        assertThat(props.resolveUsername()).isEqualTo("sysadmin");
    }

    @Test
    void resolveUsername_shouldDeriveFromEmail_whenUsernameNotProvided() {
        props.setEnabled(true);
        props.setAdminEmail("alice.smith@example.com");
        props.setAdminPassword("Password1!");

        assertThat(props.resolveUsername()).isEqualTo("alice.smith");
    }

    @Test
    void resolveUsername_shouldSanitiseSpecialCharsFromEmail() {
        props.setEnabled(true);
        props.setAdminEmail("alice+tag@example.com");
        props.setAdminPassword("Password1!");

        // '+' is replaced with '_' by the sanitiser
        assertThat(props.resolveUsername()).isEqualTo("alice_tag");
    }

    @Test
    void resolveUsername_shouldReturnAdmin_whenEmailIsNull() {
        props.setEnabled(true);
        // email is null

        assertThat(props.resolveUsername()).isEqualTo("admin");
    }

    // =========================================================================
    // SYSTEM_ADMIN role not found (Flyway not run)
    // =========================================================================

    @Test
    void run_shouldThrowIllegalState_whenSystemAdminRoleNotFound() throws Exception {
        configureFullyEnabled();
        when(userRepository.count()).thenReturn(0L);
        when(personService.createPerson(any())).thenReturn(buildPersonResponse(1L));
        when(userService.createUser(any())).thenReturn(buildUserResponse(10L));
        when(roleService.findByCode("SYSTEM_ADMIN")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> initializer.run(appArgs))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SYSTEM_ADMIN role not found");
    }

    // =========================================================================
    // Service failure — application fails fast
    // =========================================================================

    @Test
    void run_shouldThrowIllegalState_whenPersonCreationFails() throws Exception {
        configureFullyEnabled();
        when(userRepository.count()).thenReturn(0L);
        when(personService.createPerson(any()))
                .thenThrow(new RuntimeException("DB connection failed"));

        assertThatThrownBy(() -> initializer.run(appArgs))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Bootstrap admin creation failed");

        verify(userService, never()).createUser(any());
        verify(roleService, never()).assignRoleToUser(anyLong(), any());
    }

    // =========================================================================
    // BootstrapProperties.isFullyConfigured
    // =========================================================================

    @Test
    void isFullyConfigured_shouldBeFalse_whenDisabled() {
        props.setEnabled(false);
        props.setAdminEmail("admin@example.com");
        props.setAdminPassword("Password1!");
        assertThat(props.isFullyConfigured()).isFalse();
    }

    @Test
    void isFullyConfigured_shouldBeFalse_whenEmailBlank() {
        props.setEnabled(true);
        props.setAdminEmail("   ");
        props.setAdminPassword("Password1!");
        assertThat(props.isFullyConfigured()).isFalse();
    }

    @Test
    void isFullyConfigured_shouldBeFalse_whenPasswordBlank() {
        props.setEnabled(true);
        props.setAdminEmail("admin@example.com");
        props.setAdminPassword("");
        assertThat(props.isFullyConfigured()).isFalse();
    }

    @Test
    void isFullyConfigured_shouldBeTrue_whenAllPresent() {
        props.setEnabled(true);
        props.setAdminEmail("admin@example.com");
        props.setAdminPassword("Password1!");
        assertThat(props.isFullyConfigured()).isTrue();
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void configureFullyEnabled() {
        props.setEnabled(true);
        props.setAdminEmail("bootstrap@example.com");
        props.setAdminPassword("Bootstrap1!");
        props.setAdminFirstName("Bootstrap");
        props.setAdminLastName("Admin");
    }

    private PersonResponse buildPersonResponse(Long id) {
        return PersonResponse.builder()
                .id(id).firstName("Bootstrap").lastName("Admin")
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
    }

    private UserResponse buildUserResponse(Long id) {
        return UserResponse.builder()
                .id(id).email("bootstrap@example.com").username("bootstrap")
                .personId(1L).status(UserStatus.ACTIVE).mustChangePassword(true)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
    }

    private RoleResponse buildRoleResponse(Long id, String code) {
        return RoleResponse.builder()
                .id(id).code(code).name("System Administrator")
                .isSystem(true)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
    }
}
