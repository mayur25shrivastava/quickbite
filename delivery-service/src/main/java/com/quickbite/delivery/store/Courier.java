package com.quickbite.delivery.store;

import java.util.UUID;

public record Courier(UUID id, String name, boolean available) {
}
