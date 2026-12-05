package com.basarsy.skyline.user.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * @param deviceToken login only (absent from a refresh): this browser's token for the account, to send with its
 *     next login. Not a credential: it only skips the login delay, and replaces the one sent with this login
 */
public record AuthResponse(String accessToken, String refreshToken, String tokenType, long expiresIn,
        @JsonInclude(JsonInclude.Include.NON_NULL) String deviceToken) {}
