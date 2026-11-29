package com.attendai.core.auth.dto;

import lombok.Builder;
import lombok.Getter;

/**
 * Response returned on successful login or token refresh.
 *
 * <p>When {@code mustChangePassword} is {@code true} the client must redirect
 * the user to the password-change screen immediately. The access token is valid
 * but all API endpoints except {@code POST /api/v1/core/users/{id}/change-password}
 * and the auth endpoints will return {@code 403 PASSWORD_CHANGE_REQUIRED}.
 */
@Getter
@Builder
public class AuthTokenResponse {

    private final String accessToken;
    private final String refreshToken;

    @Builder.Default
    private final String tokenType = "Bearer";

    /** Access token TTL in seconds. */
    private final long expiresIn;

    /**
     * When {@code true} the user must change their password before accessing
     * any other API. The client should redirect to the password-change screen.
     */
    @Builder.Default
    private final boolean mustChangePassword = false;
}
