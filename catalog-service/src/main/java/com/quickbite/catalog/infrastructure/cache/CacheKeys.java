package com.quickbite.catalog.infrastructure.cache;

import java.util.UUID;

/** All Redis key names used for caching, in one place. */
public final class CacheKeys {

    private CacheKeys() {
    }

    public static String restaurant(UUID restaurantId) {
        return "catalog:restaurant:" + restaurantId;
    }

    public static String menu(UUID restaurantId) {
        return "catalog:menu:" + restaurantId;
    }
}
