package com.quickbite.auth.api.dto;

import com.quickbite.auth.domain.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * @param role optional; defaults to CUSTOMER. ADMIN is rejected by the service.
 */
public record RegisterRequest(
        @NotBlank @Email @Size(max = 254) String email,
        // 72 is BCrypt's maximum input length in bytes; longer passwords would be silently truncated.
        @NotBlank @Size(min = 8, max = 72) String password,
        Role role) {

    /** Never print the password, even if a request object ends up in a log line. */
    @Override
    public String toString() {
        return "RegisterRequest[email=" + email + ", password=****, role=" + role + "]";
    }
}
