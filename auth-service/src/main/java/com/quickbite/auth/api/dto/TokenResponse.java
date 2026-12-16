package com.quickbite.auth.api.dto;

/**
 * @param expiresInSeconds lifetime of the access token
 */
public record TokenResponse(
        String accessToken,
        String refreshToken,
        String tokenType,
        long expiresInSeconds) {

    /** Keeps the tokens out of logs. */
    @Override
    public String toString() {
        return "TokenResponse[tokenType=" + tokenType + ", expiresInSeconds=" + expiresInSeconds + "]";
    }
}
