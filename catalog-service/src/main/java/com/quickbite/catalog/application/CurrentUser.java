package com.quickbite.catalog.application;

import java.util.UUID;

/** The caller, as the services need to know them: who they are and whether they are an administrator. */
public record CurrentUser(UUID id, boolean admin) {
}
