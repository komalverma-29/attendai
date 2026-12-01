package com.attendai.core.auth.service;

import com.attendai.core.audit.service.AuditService;
import com.attendai.core.auth.config.SecurityProperties;
import com.attendai.core.auth.dto.LoginRequest;
import com.attendai.core.auth.dto.LogoutRequest;
import com.attendai.core.auth.dto.RefreshRequest;
import com.attendai.core.auth.entity.RefreshToken;
import com.attendai.core.auth.repository.PasswordResetTokenRepository;
import com.attendai.core.auth.repository.RefreshTokenRepository;
import com.attendai.core.common.exception.UnauthorizedException;
import com.attendai.core.notification.service.NotificationService;
import com.attendai.core.permission.service.PermissionService;
import com.attendai.core.role.service.RoleService;
import com.attendai.core.user.dto.UserAuthProjection;
import com.attendai.core.user.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceImplTest {

    @Mock UserService           userService;
    @Mock RoleService           roleService;
    @Mock PermissionService     permissionService;
    @Mock JwtService            jwtService;
    @Mock RefreshTokenRepository       refreshTokenRepository;
    @Mock PasswordResetTokenRepository resetTokenRepository;
    @Mock NotificationService   notificationService;
    @Mock AuditService          auditService;

    private final PasswordEncoder    passwordEncoder    = new BCryptPasswordEncoder(4);
    private final SecurityProperties securityProperties = new SecurityProperties();
    // Real LoginAttemptService — tests exercise actual tracking logic
    private final LoginAttemptService loginAttemptService = new LoginAttemptService(securityProperties);

    private AuthServiceImpl authService;

    @BeforeEach
    void setUp() {
        loginAttemptService.clearAll(); // reset between tests
        authService = new AuthServiceImpl(
                userService, roleService, permissionService,
                jwtService, passwordEncoder,
                refreshTokenRepository, resetTokenRepository,
                notificationService, auditService, securityProperties,
                loginAttemptService);
    }

    // -------------------------------------------------------------------------
    // Login
    // -------------------------------------------------------------------------

    @Test
    void login_shouldReturnTokens_whenValidCredentials() {
        String rawPassword = "Password1";
        String hash = passwordEncoder.encode(rawPassword);
        var user = new UserAuthProjection(1L, "a@b.com", hash, "ACTIVE", false);

        when(userService.findByEmailForAuth("a@b.com")).thenReturn(Optional.of(user));
        when(roleService.findRolesByUserId(1L)).thenReturn(List.of());
        when(permissionService.findPermissionCodesByUserId(1L)).thenReturn(List.of());
        when(jwtService.generateAccessToken(anyLong(), anyString(), any(), any(), anyBoolean())).thenReturn("access-token");
        when(jwtService.generateRefreshToken(anyLong())).thenReturn("refresh-token");
        when(jwtService.getAccessTokenExpirySeconds()).thenReturn(900L);
        when(refreshTokenRepository.countActiveByUserId(anyLong(), any())).thenReturn(0L);

        LoginRequest req = new LoginRequest();
        req.setEmail("a@b.com");
        req.setPassword(rawPassword);

        var result = authService.login(req, "127.0.0.1");

        assertThat(result.getAccessToken()).isEqualTo("access-token");
        assertThat(result.getRefreshToken()).isEqualTo("refresh-token");
        assertThat(result.getExpiresIn()).isEqualTo(900L);
        verify(userService).updateLastLoginAt(1L);
    }

    @Test
    void login_shouldThrow401_whenPasswordIncorrect() {
        String hash = passwordEncoder.encode("CorrectPassword1");
        var user = new UserAuthProjection(1L, "a@b.com", hash, "ACTIVE", false);

        when(userService.findByEmailForAuth("a@b.com")).thenReturn(Optional.of(user));

        LoginRequest req = new LoginRequest();
        req.setEmail("a@b.com");
        req.setPassword("WrongPassword1");

        assertThatThrownBy(() -> authService.login(req, "127.0.0.1"))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid credentials");

        verify(userService, never()).updateLastLoginAt(anyLong());
    }

    @Test
    void login_shouldThrow401_whenEmailNotFound() {
        when(userService.findByEmailForAuth("unknown@b.com")).thenReturn(Optional.empty());

        LoginRequest req = new LoginRequest();
        req.setEmail("unknown@b.com");
        req.setPassword("AnyPass1");

        assertThatThrownBy(() -> authService.login(req, "127.0.0.1"))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid credentials");
    }

    @Test
    void login_shouldThrow401_whenAccountInactive() {
        String hash = passwordEncoder.encode("Password1");
        var user = new UserAuthProjection(1L, "a@b.com", hash, "INACTIVE", false);

        when(userService.findByEmailForAuth("a@b.com")).thenReturn(Optional.of(user));

        LoginRequest req = new LoginRequest();
        req.setEmail("a@b.com");
        req.setPassword("Password1");

        assertThatThrownBy(() -> authService.login(req, "127.0.0.1"))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid credentials");
    }

    // -------------------------------------------------------------------------
    // Refresh
    // -------------------------------------------------------------------------

    @Test
    void refresh_shouldRevokeOldTokenAndIssueNew_whenValid() {
        String rawToken = "raw-refresh-token";
        String hash = AuthServiceImpl.sha256Hex(rawToken);

        var stored = RefreshToken.builder()
                .userId(1L)
                .tokenHash(hash)
                .expiresAt(LocalDateTime.now().plusDays(7))
                .build();

        var user = new UserAuthProjection(1L, "a@b.com", "hash", "ACTIVE", false);

        when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.of(stored));
        when(userService.findByIdForAuth(1L)).thenReturn(Optional.of(user));
        when(roleService.findRolesByUserId(1L)).thenReturn(List.of());
        when(permissionService.findPermissionCodesByUserId(1L)).thenReturn(List.of());
        when(jwtService.generateAccessToken(anyLong(), anyString(), any(), any(), anyBoolean())).thenReturn("new-access");
        when(jwtService.generateRefreshToken(anyLong())).thenReturn("new-refresh");
        when(jwtService.getAccessTokenExpirySeconds()).thenReturn(900L);
        when(refreshTokenRepository.countActiveByUserId(anyLong(), any())).thenReturn(0L);

        RefreshRequest req = new RefreshRequest();
        req.setRefreshToken(rawToken);
        var result = authService.refresh(req);

        assertThat(result.getAccessToken()).isEqualTo("new-access");
        assertThat(stored.isRevoked()).isTrue();
        verify(refreshTokenRepository).save(stored);
    }

    @Test
    void refresh_shouldThrow401_whenTokenNotFound() {
        String rawToken = "nonexistent-token";
        when(refreshTokenRepository.findByTokenHash(anyString())).thenReturn(Optional.empty());

        RefreshRequest req = new RefreshRequest();
        req.setRefreshToken(rawToken);

        assertThatThrownBy(() -> authService.refresh(req))
                .isInstanceOf(UnauthorizedException.class);
    }

    // -------------------------------------------------------------------------
    // Logout
    // -------------------------------------------------------------------------

    @Test
    void logout_shouldRevokeToken_whenFound() {
        String rawToken = "my-refresh-token";
        String hash = AuthServiceImpl.sha256Hex(rawToken);

        var stored = RefreshToken.builder()
                .userId(1L)
                .tokenHash(hash)
                .expiresAt(LocalDateTime.now().plusDays(1))
                .build();

        when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.of(stored));

        LogoutRequest req = new LogoutRequest();
        req.setRefreshToken(rawToken);
        authService.logout(req);

        assertThat(stored.isRevoked()).isTrue();
        verify(refreshTokenRepository).save(stored);
    }

    @Test
    void logout_shouldSucceedSilently_whenTokenNotFound() {
        when(refreshTokenRepository.findByTokenHash(anyString())).thenReturn(Optional.empty());

        LogoutRequest req = new LogoutRequest();
        req.setRefreshToken("unknown-token");

        // Must not throw
        authService.logout(req);
    }

    // -------------------------------------------------------------------------
    // SHA-256 helper
    // -------------------------------------------------------------------------

    @Test
    void sha256Hex_shouldProduceDeterministicHash() {
        String h1 = AuthServiceImpl.sha256Hex("test");
        String h2 = AuthServiceImpl.sha256Hex("test");
        assertThat(h1).isEqualTo(h2).hasSize(64);
    }

    @Test
    void sha256Hex_shouldProduceDifferentHashesForDifferentInputs() {
        assertThat(AuthServiceImpl.sha256Hex("a")).isNotEqualTo(AuthServiceImpl.sha256Hex("b"));
    }

    // -------------------------------------------------------------------------
    // Password reset — notification variable correctness
    // -------------------------------------------------------------------------

    @Test
    void requestPasswordReset_shouldSendResetLinkVariable_notResetToken() {
        // Arrange: user exists
        var user = new UserAuthProjection(1L, "user@example.com", "hash", "ACTIVE", false);
        when(userService.findByEmailForAuth("user@example.com")).thenReturn(Optional.of(user));
        when(resetTokenRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        com.attendai.core.auth.dto.PasswordResetRequest req =
                new com.attendai.core.auth.dto.PasswordResetRequest();
        req.setEmail("user@example.com");

        // Act
        authService.requestPasswordReset(req);

        // Assert: notification is sent with 'resetLink' key (matches {{resetLink}} template)
        org.mockito.ArgumentCaptor<com.attendai.core.notification.dto.SendNotificationRequest>
                captor = org.mockito.ArgumentCaptor.forClass(
                        com.attendai.core.notification.dto.SendNotificationRequest.class);
        verify(notificationService).send(captor.capture());

        var sent = captor.getValue();
        assertThat(sent.getVariables()).containsKey("resetLink");
        assertThat(sent.getVariables()).doesNotContainKey("resetToken");
    }

    @Test
    void requestPasswordReset_shouldBuildResetLinkWithToken() {
        var user = new UserAuthProjection(2L, "admin@example.com", "hash", "ACTIVE", false);
        when(userService.findByEmailForAuth("admin@example.com")).thenReturn(Optional.of(user));
        when(resetTokenRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        com.attendai.core.auth.dto.PasswordResetRequest req =
                new com.attendai.core.auth.dto.PasswordResetRequest();
        req.setEmail("admin@example.com");
        authService.requestPasswordReset(req);

        org.mockito.ArgumentCaptor<com.attendai.core.notification.dto.SendNotificationRequest>
                captor = org.mockito.ArgumentCaptor.forClass(
                        com.attendai.core.notification.dto.SendNotificationRequest.class);
        verify(notificationService).send(captor.capture());

        String resetLink = captor.getValue().getVariables().get("resetLink");
        // Link must include the frontend base URL and a non-blank token
        assertThat(resetLink).startsWith("http://localhost:3000/auth/password-reset/confirm?token=");
        // Token query param must be non-blank
        String token = resetLink.substring(resetLink.indexOf("?token=") + 7);
        assertThat(token).isNotBlank();
    }

    @Test
    void requestPasswordReset_shouldUseFirstAllowedOriginAsBaseUrl() {
        // Override allowed origins to verify URL construction
        securityProperties.setAllowedOrigins(List.of("https://app.myschool.com"));

        var user = new UserAuthProjection(3L, "test@example.com", "hash", "ACTIVE", false);
        when(userService.findByEmailForAuth("test@example.com")).thenReturn(Optional.of(user));
        when(resetTokenRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        com.attendai.core.auth.dto.PasswordResetRequest req =
                new com.attendai.core.auth.dto.PasswordResetRequest();
        req.setEmail("test@example.com");
        authService.requestPasswordReset(req);

        org.mockito.ArgumentCaptor<com.attendai.core.notification.dto.SendNotificationRequest>
                captor = org.mockito.ArgumentCaptor.forClass(
                        com.attendai.core.notification.dto.SendNotificationRequest.class);
        verify(notificationService).send(captor.capture());

        String resetLink = captor.getValue().getVariables().get("resetLink");
        assertThat(resetLink).startsWith("https://app.myschool.com/auth/password-reset/confirm?token=");
    }

    @Test
    void requestPasswordReset_shouldSendToCorrectTypeCodeAndChannel() {
        var user = new UserAuthProjection(4L, "u@example.com", "hash", "ACTIVE", false);
        when(userService.findByEmailForAuth("u@example.com")).thenReturn(Optional.of(user));
        when(resetTokenRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        com.attendai.core.auth.dto.PasswordResetRequest req =
                new com.attendai.core.auth.dto.PasswordResetRequest();
        req.setEmail("u@example.com");
        authService.requestPasswordReset(req);

        org.mockito.ArgumentCaptor<com.attendai.core.notification.dto.SendNotificationRequest>
                captor = org.mockito.ArgumentCaptor.forClass(
                        com.attendai.core.notification.dto.SendNotificationRequest.class);
        verify(notificationService).send(captor.capture());

        assertThat(captor.getValue().getTypeCode()).isEqualTo("AUTH_PASSWORD_RESET");
        assertThat(captor.getValue().getChannels()).containsExactly("EMAIL");
        assertThat(captor.getValue().getRecipientUserId()).isEqualTo(4L);
    }

    @Test
    void requestPasswordReset_shouldDoNothing_whenEmailUnknown() {
        when(userService.findByEmailForAuth("nobody@example.com")).thenReturn(Optional.empty());

        com.attendai.core.auth.dto.PasswordResetRequest req =
                new com.attendai.core.auth.dto.PasswordResetRequest();
        req.setEmail("nobody@example.com");

        // Must not throw — always returns 200 to prevent email enumeration
        authService.requestPasswordReset(req);

        verify(notificationService, never()).send(any());
    }

    // -------------------------------------------------------------------------
    // mustChangePassword flag in login / refresh responses
    // -------------------------------------------------------------------------

    @Test
    void login_shouldReturnMustChangePasswordTrue_whenUserMustChangePw() {
        String rawPassword = "Password1";
        String hash = passwordEncoder.encode(rawPassword);
        // mustChangePassword = true
        var user = new UserAuthProjection(1L, "new@example.com", hash, "ACTIVE", true);

        when(userService.findByEmailForAuth("new@example.com")).thenReturn(Optional.of(user));
        when(roleService.findRolesByUserId(1L)).thenReturn(List.of());
        when(permissionService.findPermissionCodesByUserId(1L)).thenReturn(List.of());
        when(jwtService.generateAccessToken(anyLong(), anyString(), any(), any(), eq(true)))
                .thenReturn("access-mcp");
        when(jwtService.generateRefreshToken(anyLong())).thenReturn("refresh-mcp");
        when(jwtService.getAccessTokenExpirySeconds()).thenReturn(900L);
        when(refreshTokenRepository.countActiveByUserId(anyLong(), any())).thenReturn(0L);

        LoginRequest req = new LoginRequest();
        req.setEmail("new@example.com");
        req.setPassword(rawPassword);

        var result = authService.login(req, "127.0.0.1");

        assertThat(result.isMustChangePassword()).isTrue();
    }

    @Test
    void login_shouldReturnMustChangePasswordFalse_whenRegularUser() {
        String rawPassword = "Password1";
        String hash = passwordEncoder.encode(rawPassword);
        // mustChangePassword = false
        var user = new UserAuthProjection(2L, "regular@example.com", hash, "ACTIVE", false);

        when(userService.findByEmailForAuth("regular@example.com")).thenReturn(Optional.of(user));
        when(roleService.findRolesByUserId(2L)).thenReturn(List.of());
        when(permissionService.findPermissionCodesByUserId(2L)).thenReturn(List.of());
        when(jwtService.generateAccessToken(anyLong(), anyString(), any(), any(), eq(false)))
                .thenReturn("access-normal");
        when(jwtService.generateRefreshToken(anyLong())).thenReturn("refresh-normal");
        when(jwtService.getAccessTokenExpirySeconds()).thenReturn(900L);
        when(refreshTokenRepository.countActiveByUserId(anyLong(), any())).thenReturn(0L);

        LoginRequest req = new LoginRequest();
        req.setEmail("regular@example.com");
        req.setPassword(rawPassword);

        var result = authService.login(req, "127.0.0.1");

        assertThat(result.isMustChangePassword()).isFalse();
    }

    @Test
    void refresh_shouldReturnMustChangePasswordTrue_whenUserStillMustChange() {
        String rawToken = "refresh-mcp";
        String hash = AuthServiceImpl.sha256Hex(rawToken);

        var stored = RefreshToken.builder()
                .userId(3L)
                .tokenHash(hash)
                .expiresAt(LocalDateTime.now().plusDays(7))
                .build();

        // mustChangePassword = true (password not yet changed)
        var user = new UserAuthProjection(3L, "mcp@example.com", "hash", "ACTIVE", true);

        when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.of(stored));
        when(userService.findByIdForAuth(3L)).thenReturn(Optional.of(user));
        when(roleService.findRolesByUserId(3L)).thenReturn(List.of());
        when(permissionService.findPermissionCodesByUserId(3L)).thenReturn(List.of());
        when(jwtService.generateAccessToken(anyLong(), anyString(), any(), any(), eq(true)))
                .thenReturn("new-access-mcp");
        when(jwtService.generateRefreshToken(anyLong())).thenReturn("new-refresh-mcp");
        when(jwtService.getAccessTokenExpirySeconds()).thenReturn(900L);
        when(refreshTokenRepository.countActiveByUserId(anyLong(), any())).thenReturn(0L);

        RefreshRequest req = new RefreshRequest();
        req.setRefreshToken(rawToken);
        var result = authService.refresh(req);

        assertThat(result.isMustChangePassword()).isTrue();
    }

    @Test
    void refresh_shouldReturnMustChangePasswordFalse_afterPasswordChanged() {
        String rawToken = "refresh-after-change";
        String hash = AuthServiceImpl.sha256Hex(rawToken);

        var stored = RefreshToken.builder()
                .userId(4L)
                .tokenHash(hash)
                .expiresAt(LocalDateTime.now().plusDays(7))
                .build();

        // mustChangePassword = false (password was changed, DB reflects it)
        var user = new UserAuthProjection(4L, "changed@example.com", "hash", "ACTIVE", false);

        when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.of(stored));
        when(userService.findByIdForAuth(4L)).thenReturn(Optional.of(user));
        when(roleService.findRolesByUserId(4L)).thenReturn(List.of());
        when(permissionService.findPermissionCodesByUserId(4L)).thenReturn(List.of());
        when(jwtService.generateAccessToken(anyLong(), anyString(), any(), any(), eq(false)))
                .thenReturn("new-access-normal");
        when(jwtService.generateRefreshToken(anyLong())).thenReturn("new-refresh-normal");
        when(jwtService.getAccessTokenExpirySeconds()).thenReturn(900L);
        when(refreshTokenRepository.countActiveByUserId(anyLong(), any())).thenReturn(0L);

        RefreshRequest req = new RefreshRequest();
        req.setRefreshToken(rawToken);
        var result = authService.refresh(req);

        // After password change and token refresh, flag clears
        assertThat(result.isMustChangePassword()).isFalse();
    }

    // -------------------------------------------------------------------------
    // Brute-force / lockout integration tests
    // -------------------------------------------------------------------------

    @Test
    void login_shouldIncrementFailureCounter_whenPasswordWrong() {
        String hash = passwordEncoder.encode("CorrectPass1");
        var user = new UserAuthProjection(10L, "b@example.com", hash, "ACTIVE", false);
        when(userService.findByEmailForAuth("b@example.com")).thenReturn(Optional.of(user));

        LoginRequest req = new LoginRequest();
        req.setEmail("b@example.com");
        req.setPassword("WrongPass1");

        assertThatThrownBy(() -> authService.login(req, "1.2.3.4"))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid credentials");

        assertThat(loginAttemptService.failureCount(10L)).isEqualTo(1);
    }

    @Test
    void login_shouldLockOut_afterThresholdFailures() {
        securityProperties.setMaxLoginAttempts(3);

        String hash = passwordEncoder.encode("RealPass1");
        var user = new UserAuthProjection(11L, "c@example.com", hash, "ACTIVE", false);
        when(userService.findByEmailForAuth("c@example.com")).thenReturn(Optional.of(user));

        LoginRequest req = new LoginRequest();
        req.setEmail("c@example.com");
        req.setPassword("WrongPass1");

        // 3 failures — reaches threshold
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> authService.login(req, "1.2.3.4"))
                    .isInstanceOf(UnauthorizedException.class)
                    .hasMessage("Invalid credentials");
        }

        assertThat(loginAttemptService.isLockedOut(11L)).isTrue();
    }

    @Test
    void login_shouldReturn401SameMessage_whenAccountTemporarilyLocked() {
        // Pre-lock the account
        securityProperties.setMaxLoginAttempts(2);
        loginAttemptService.recordFailure(12L);
        loginAttemptService.recordFailure(12L); // now locked

        String hash = passwordEncoder.encode("RealPass1");
        // Provide CORRECT credentials — should still be blocked and return same 401
        var user = new UserAuthProjection(12L, "d@example.com", hash, "ACTIVE", false);
        when(userService.findByEmailForAuth("d@example.com")).thenReturn(Optional.of(user));

        LoginRequest req = new LoginRequest();
        req.setEmail("d@example.com");
        req.setPassword("RealPass1"); // correct password

        assertThatThrownBy(() -> authService.login(req, "1.2.3.4"))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid credentials"); // same message — no enumeration leak
    }

    @Test
    void login_shouldResetCounter_afterSuccessfulLogin() {
        securityProperties.setMaxLoginAttempts(5);

        String hash = passwordEncoder.encode("RealPass1");
        var user = new UserAuthProjection(13L, "e@example.com", hash, "ACTIVE", false);
        when(userService.findByEmailForAuth("e@example.com")).thenReturn(Optional.of(user));

        // 2 failures
        LoginRequest badReq = new LoginRequest();
        badReq.setEmail("e@example.com");
        badReq.setPassword("WrongPass1");
        assertThatThrownBy(() -> authService.login(badReq, "ip")).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> authService.login(badReq, "ip")).isInstanceOf(UnauthorizedException.class);
        assertThat(loginAttemptService.failureCount(13L)).isEqualTo(2);

        // Now succeed
        when(roleService.findRolesByUserId(13L)).thenReturn(List.of());
        when(permissionService.findPermissionCodesByUserId(13L)).thenReturn(List.of());
        when(jwtService.generateAccessToken(anyLong(), anyString(), any(), any(), anyBoolean())).thenReturn("tok");
        when(jwtService.generateRefreshToken(anyLong())).thenReturn("ref");
        when(jwtService.getAccessTokenExpirySeconds()).thenReturn(900L);
        when(refreshTokenRepository.countActiveByUserId(anyLong(), any())).thenReturn(0L);

        LoginRequest goodReq = new LoginRequest();
        goodReq.setEmail("e@example.com");
        goodReq.setPassword("RealPass1");
        authService.login(goodReq, "ip");

        // Counter must be cleared
        assertThat(loginAttemptService.failureCount(13L)).isEqualTo(0);
        assertThat(loginAttemptService.isLockedOut(13L)).isFalse();
    }

    @Test
    void login_shouldNotTrackFailures_whenEmailDoesNotExist() {
        // Unknown email — no user to track, no NPE
        when(userService.findByEmailForAuth("nobody@example.com")).thenReturn(Optional.empty());

        LoginRequest req = new LoginRequest();
        req.setEmail("nobody@example.com");
        req.setPassword("Pass1");

        assertThatThrownBy(() -> authService.login(req, "ip"))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid credentials");
        // No counter should have been incremented (no userId to track)
        // This just verifies no exception is thrown — counter is 0 for any userId
    }

    @Test
    void login_shouldNotApplyLockout_whenProtectionDisabled() {
        securityProperties.setMaxLoginAttempts(0); // disabled

        String hash = passwordEncoder.encode("RealPass1");
        var user = new UserAuthProjection(14L, "f@example.com", hash, "ACTIVE", false);
        when(userService.findByEmailForAuth("f@example.com")).thenReturn(Optional.of(user));

        LoginRequest req = new LoginRequest();
        req.setEmail("f@example.com");
        req.setPassword("WrongPass1");

        // 10 failures — no lockout should ever trigger
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> authService.login(req, "ip"))
                    .isInstanceOf(UnauthorizedException.class);
        }
        assertThat(loginAttemptService.isLockedOut(14L)).isFalse();
    }
}
