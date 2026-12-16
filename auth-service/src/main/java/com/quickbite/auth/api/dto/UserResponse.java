package com.quickbite.auth.api.dto;

import com.quickbite.auth.domain.Role;
import com.quickbite.auth.domain.User;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Public view of a user. Never includes the password hash. */
public record UserResponse(UUID id, String email, List<String> roles, Instant createdAt) {

    public static UserResponse from(User user) {
        List<String> roles = user.getRoles().stream().map(Role::name).sorted().toList();
        return new UserResponse(user.getId(), user.getEmail(), roles, user.getCreatedAt());
    }
}
