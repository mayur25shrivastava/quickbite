package com.quickbite.auth.infrastructure.security;

import java.util.UUID;

/** The principal placed in the Spring Security context after a valid access token is presented. */
public record AuthenticatedUser(UUID id, String email) {
}
