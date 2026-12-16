package com.quickbite.auth.api.dto;

import jakarta.validation.constraints.NotBlank;

public record RefreshRequest(@NotBlank String refreshToken) {

    /** The refresh token is a credential: keep it out of logs. */
    @Override
    public String toString() {
        return "RefreshRequest[refreshToken=****]";
    }
}
