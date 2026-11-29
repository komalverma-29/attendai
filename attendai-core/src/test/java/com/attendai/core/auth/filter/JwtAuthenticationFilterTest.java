package com.attendai.core.auth.filter;

import com.attendai.core.auth.service.JwtService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.impl.DefaultClaims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JwtAuthenticationFilterTest {

    @Mock JwtService         jwtService;
    @Mock HttpServletRequest  request;
    @Mock HttpServletResponse response;
    @Mock FilterChain         filterChain;

    private JwtAuthenticationFilter filter;

    @BeforeEach
    void setUp() {
        filter = new JwtAuthenticationFilter(jwtService);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void doFilterInternal_shouldSetAuthentication_whenValidToken() throws Exception {
        Claims claims = new DefaultClaims(Map.of(
                "sub", "5",
                "email", "a@b.com",
                "permissions", List.of("SCHOOL_STUDENT_READ")));

        when(request.getHeader("Authorization")).thenReturn("Bearer valid-token");
        when(jwtService.validateToken("valid-token")).thenReturn(Optional.of(claims));
        when(jwtService.extractUserId(claims)).thenReturn(5L);
        when(jwtService.extractPermissions(claims)).thenReturn(List.of("SCHOOL_STUDENT_READ"));

        filter.doFilterInternal(request, response, filterChain);

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(5L);
        assertThat(auth.getAuthorities()).extracting("authority")
                .containsExactly("SCHOOL_STUDENT_READ");

        verify(filterChain).doFilter(request, response);
    }

    @Test
    void doFilterInternal_shouldNotSetAuthentication_whenNoHeader() throws Exception {
        when(request.getHeader("Authorization")).thenReturn(null);

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(filterChain).doFilter(request, response);
    }

    @Test
    void doFilterInternal_shouldNotSetAuthentication_whenTokenInvalid() throws Exception {
        when(request.getHeader("Authorization")).thenReturn("Bearer bad-token");
        when(jwtService.validateToken("bad-token")).thenReturn(Optional.empty());

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(filterChain).doFilter(request, response);
    }

    @Test
    void doFilterInternal_shouldContinueChain_evenOnTokenValidationError() throws Exception {
        when(request.getHeader("Authorization")).thenReturn("Bearer some-token");
        when(jwtService.validateToken("some-token")).thenThrow(new RuntimeException("unexpected"));

        // Must not throw — filter chain must continue
        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }

    // =========================================================================
    // mustChangePassword claim handling
    // =========================================================================

    @Test
    void doFilterInternal_shouldSetMustChangePasswordAuthority_whenFlagTrueInToken() throws Exception {
        Claims claims = new DefaultClaims(Map.of(
                "sub", "10",
                "email", "newuser@example.com",
                "permissions", List.of("SCHOOL_ADMIN_READ"),
                "mustChangePw", true));

        when(request.getHeader("Authorization")).thenReturn("Bearer must-change-token");
        when(jwtService.validateToken("must-change-token")).thenReturn(Optional.of(claims));
        when(jwtService.extractUserId(claims)).thenReturn(10L);
        when(jwtService.extractMustChangePassword(claims)).thenReturn(true);
        // extractPermissions should NOT be called for mustChangePassword users

        filter.doFilterInternal(request, response, filterChain);

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(10L);
        // Authority list must contain ONLY the sentinel
        assertThat(auth.getAuthorities())
                .extracting("authority")
                .containsExactly(JwtAuthenticationFilter.MUST_CHANGE_PASSWORD_AUTHORITY);
        // Normal permissions must NOT be present
        assertThat(auth.getAuthorities())
                .extracting("authority")
                .doesNotContain("SCHOOL_ADMIN_READ");
    }

    @Test
    void doFilterInternal_shouldSetNormalAuthorities_whenFlagFalseInToken() throws Exception {
        Claims claims = new DefaultClaims(Map.of(
                "sub", "5",
                "email", "a@b.com",
                "permissions", List.of("SCHOOL_STUDENT_READ"),
                "mustChangePw", false));

        when(request.getHeader("Authorization")).thenReturn("Bearer normal-token");
        when(jwtService.validateToken("normal-token")).thenReturn(Optional.of(claims));
        when(jwtService.extractUserId(claims)).thenReturn(5L);
        when(jwtService.extractMustChangePassword(claims)).thenReturn(false);
        when(jwtService.extractPermissions(claims)).thenReturn(List.of("SCHOOL_STUDENT_READ"));

        filter.doFilterInternal(request, response, filterChain);

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getAuthorities())
                .extracting("authority")
                .containsExactly("SCHOOL_STUDENT_READ")
                .doesNotContain(JwtAuthenticationFilter.MUST_CHANGE_PASSWORD_AUTHORITY);
    }

    @Test
    void doFilterInternal_shouldNotSetMustChangePwAuthority_whenClaimAbsent() throws Exception {
        // Token without the mustChangePw claim (old token format)
        Claims claims = new DefaultClaims(Map.of(
                "sub", "5",
                "email", "a@b.com",
                "permissions", List.of("SCHOOL_STUDENT_READ")));

        when(request.getHeader("Authorization")).thenReturn("Bearer old-token");
        when(jwtService.validateToken("old-token")).thenReturn(Optional.of(claims));
        when(jwtService.extractUserId(claims)).thenReturn(5L);
        when(jwtService.extractMustChangePassword(claims)).thenReturn(false); // default
        when(jwtService.extractPermissions(claims)).thenReturn(List.of("SCHOOL_STUDENT_READ"));

        filter.doFilterInternal(request, response, filterChain);

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth.getAuthorities())
                .extracting("authority")
                .doesNotContain(JwtAuthenticationFilter.MUST_CHANGE_PASSWORD_AUTHORITY);
    }
}
