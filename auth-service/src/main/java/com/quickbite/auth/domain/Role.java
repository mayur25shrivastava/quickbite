package com.quickbite.auth.domain;

public enum Role {
    CUSTOMER,
    RESTAURANT_OWNER,
    COURIER,
    ADMIN;

    /** ADMIN can never be chosen at registration; it is only created by the bootstrap setting. */
    public boolean selfRegistrable() {
        return this != ADMIN;
    }
}
