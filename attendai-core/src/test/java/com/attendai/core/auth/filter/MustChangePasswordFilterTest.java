package com.attendai.core.auth.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link MustChangePasswordFilter}.
 *
 * Tests verify that:
 * - Users with MUST_CHANGE_PASSWORD authority are blocked on normal endpoints.
 * - The change-password endpoint is always allowed through.
 * - Users without the sentinel authority are unaffected.
 * - Unauthenticated requests pass through unchanged.
 */
@ExtendWith(MockitoExtension.class)
class MustChangePasswordFilterTest {

    @Mock HttpServletRequest  request;
    @Mock HttpServletResponse response;
    @Mock FilterChain         filterChain;

    private final ObjectMapper           objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule());
    private       MustChangePasswordFilter filter;

    @BeforeEach
    void setUp() {
        filter = new MustChangePasswordFilter(objectMapper);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // =========================================================================
    // Unauthenticated / normal user — always pass through
    // =========================================================================

    @Test
    void filter_shouldPassThrough_whenNoAuthentication() throws Exception {
        // No SecurityContext authentication set — filter must not call request methods
        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        verify(response, never()).setStatus(anyInt());
    }

    @Test
    void filter_shouldPassThrough_whenNormalUserWithPermissions() throws Exception {
        setAuthentication(1L, List.of("SCHOOL_ATTENDANCE_READ"), false);

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        verify(response, never()).setStatus(anyInt());
    }

    // =========================================================================
    // mustChangePassword user — blocked on normal endpoints
    // =========================================================================

    @Test
    void filter_shouldBlock_whenMustChangePwAndAccessingNormalEndpoint() throws Exception {
        setMustChangePwAuthentication(5L);
        when(request.getRequestURI()).thenReturn("/api/v1/school/schools");
        when(request.getMethod()).thenReturn("GET");

        StringWriter sw = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(sw));

        filter.doFilterInternal(request, response, filterChain);

        // Filter chain must NOT continue
        verify(filterChain, never()).doFilter(any(), any());
        // Response status must be 403
        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
        // Response body must contain our error code
        assertThat(sw.toString()).contains("PASSWORD_CHANGE_REQUIRED");
    }

    @Test
    void filter_shouldBlock_whenMustChangePwAndAccessingSchoolEndpoint() throws Exception {
        setMustChangePwAuthentication(5L);
        when(request.getRequestURI()).thenReturn("/api/v1/school/schools/1/attendance");
        when(request.getMethod()).thenReturn("GET");

        StringWriter sw = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(sw));

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain, never()).doFilter(any(), any());
        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
    }

    @Test
    void filter_shouldBlock_whenMustChangePwAndAccessingCoreEndpoint() throws Exception {
        setMustChangePwAuthentication(5L);
        when(request.getRequestURI()).thenReturn("/api/v1/core/users");
        when(request.getMethod()).thenReturn("GET");

        StringWriter sw = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(sw));

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain, never()).doFilter(any(), any());
        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
    }

    // =========================================================================
    // mustChangePassword user — allowed on change-password endpoint
    // =========================================================================

    @Test
    void filter_shouldAllow_whenMustChangePwAndAccessingChangePasswordEndpoint() throws Exception {
        setMustChangePwAuthentication(5L);
        when(request.getRequestURI()).thenReturn("/api/v1/core/users/5/change-password");
        when(request.getMethod()).thenReturn("POST");

        filter.doFilterInternal(request, response, filterChain);

        // Must pass through
        verify(filterChain).doFilter(request, response);
        verify(response, never()).setStatus(anyInt());
    }

    @Test
    void filter_shouldBlock_whenMustChangePwAndChangePasswordEndpointCalledWithGET() throws Exception {
        // GET on change-password is not the change operation — block it
        setMustChangePwAuthentication(5L);
        when(request.getRequestURI()).thenReturn("/api/v1/core/users/5/change-password");
        when(request.getMethod()).thenReturn("GET");

        StringWriter sw = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(sw));

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain, never()).doFilter(any(), any());
        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
    }

    @Test
    void filter_shouldAllow_whenMustChangePwAndDifferentUserChangePasswordEndpoint() throws Exception {
        // The filter doesn't check userId ownership — that's handled by UserController.
        // As long as the path pattern matches, let it through for the downstream check.
        setMustChangePwAuthentication(5L);
        when(request.getRequestURI()).thenReturn("/api/v1/core/users/99/change-password");
        when(request.getMethod()).thenReturn("POST");

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }

    // =========================================================================
    // Response content inspection
    // =========================================================================

    @Test
    void filter_blockedResponse_shouldContainCorrectErrorCode() throws Exception {
        setMustChangePwAuthentication(7L);
        when(request.getRequestURI()).thenReturn("/api/v1/school/dashboard/overview");
        when(request.getMethod()).thenReturn("GET");

        StringWriter sw = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(sw));

        filter.doFilterInternal(request, response, filterChain);

        String body = sw.toString();
        assertThat(body).contains("PASSWORD_CHANGE_REQUIRED");
        assertThat(body).contains("change your password");
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void setMustChangePwAuthentication(Long userId) {
        var auth = new UsernamePasswordAuthenticationToken(
                userId, null,
                List.of(new SimpleGrantedAuthority(
                        JwtAuthenticationFilter.MUST_CHANGE_PASSWORD_AUTHORITY)));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private void setAuthentication(Long userId, List<String> permissions, boolean mustChangePw) {
        var authorities = permissions.stream()
                .map(SimpleGrantedAuthority::new)
                .toList();
        var auth = new UsernamePasswordAuthenticationToken(userId, null, authorities);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
