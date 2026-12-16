package com.quickbite.gateway.security;

import java.util.List;
import java.util.UUID;

/** Identity extracted from a verified access token. */
public record VerifiedToken(UUID userId, List<String> roles) {
}
