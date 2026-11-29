package com.attendai.core.auth.filter;

import com.attendai.core.common.response.ApiResponse;
import com.attendai.core.common.response.ErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Enforces the {@code mustChangePassword} restriction.
 *
 * <p>Runs after {@link JwtAuthenticationFilter}. If the authenticated user holds the
 * {@link JwtAuthenticationFilter#MUST_CHANGE_PASSWORD_AUTHORITY} sentinel authority,
 * this filter blocks all requests except the explicitly allowed paths, returning
 * {@code 403 PASSWORD_CHANGE_REQUIRED}.
 *
 * <p>Allowed paths while mustChangePassword is active:
 * <ul>
 *   <li>All public auth endpoints (login, refresh, logout, password-reset) —
 *       already permitted by security config, so this filter never sees them
 *       with authentication set.</li>
 *   <li>{@code POST /api/v1/core/users/{id}/change-password} — the one operation
 *       the user must perform to clear the flag.</li>
 * </ul>
 *
 * <p>Once the user changes their password, {@code UserServiceImpl.changePassword()}
 * sets {@code mustChangePassword = false}. The next token refresh will issue a new
 * access token without the flag, restoring full access.
 */
@Slf4j
@RequiredArgsConstructor
public class MustChangePasswordFilter extends OncePerRequestFilter {

    /** Path prefix allowed for all users regardless of mustChangePassword flag. */
    private static final List<String> ALLOWED_PATH_PREFIXES = List.of(
            // The change-password action itself — the only write the user needs
            "/api/v1/core/users/"
            // Note: auth paths (/api/v1/auth/**) are already public and never reach this
            // filter with a mustChangePassword authentication context.
    );

    private static final String ALLOWED_METHOD_CHANGE_PW = "POST";
    private static final String CHANGE_PW_PATH_SUFFIX    = "/change-password";

    private final ObjectMapper objectMapper;

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain)
            throws ServletException, IOException {

        var auth = SecurityContextHolder.getContext().getAuthentication();

        // Only intercept authenticated users with the sentinel authority
        if (auth == null || !hasMustChangePasswordAuthority(auth)) {
            filterChain.doFilter(request, response);
            return;
        }

        // Check if the request is the allowed change-password endpoint
        if (isChangePasswordRequest(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        // Block everything else
        log.warn("Request blocked — mustChangePassword | userId={} path={}",
                auth.getPrincipal(), request.getRequestURI());
        writeBlockedResponse(response, request.getRequestURI());
    }

    private boolean hasMustChangePasswordAuthority(
            org.springframework.security.core.Authentication auth) {
        return auth.getAuthorities().stream()
                .anyMatch(a -> JwtAuthenticationFilter.MUST_CHANGE_PASSWORD_AUTHORITY
                        .equals(a.getAuthority()));
    }

    /**
     * Returns true only for {@code POST /api/v1/core/users/{id}/change-password}.
     * The path pattern is: starts with {@code /api/v1/core/users/} and ends with
     * {@code /change-password}.
     */
    private boolean isChangePasswordRequest(HttpServletRequest request) {
        String method = request.getMethod();
        String path   = request.getRequestURI();
        return ALLOWED_METHOD_CHANGE_PW.equalsIgnoreCase(method)
                && path.startsWith("/api/v1/core/users/")
                && path.endsWith("/change-password");
    }

    private void writeBlockedResponse(HttpServletResponse response, String path)
            throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());

        ErrorResponse error = ErrorResponse.builder()
                .code("PASSWORD_CHANGE_REQUIRED")
                .message("You must change your password before accessing this resource. "
                        + "Use POST /api/v1/core/users/{id}/change-password.")
                .path(path)
                .build();
        response.getWriter().write(
                objectMapper.writeValueAsString(ApiResponse.error(error)));
    }
}
