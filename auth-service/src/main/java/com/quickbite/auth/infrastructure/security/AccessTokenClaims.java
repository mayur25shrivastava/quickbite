package com.quickbite.auth.infrastructure.security;

import java.util.List;
import java.util.UUID;

/** What the service reads out of a verified access token. */
public record AccessTokenClaims(UUID userId, String email, List<String> roles) {
}
