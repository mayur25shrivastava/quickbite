package com.quickbite.catalog.infrastructure.cache;

/** Where a cached read got its value. Returned to clients in the X-Cache header (handy for debugging and tests). */
public enum CacheOutcome {
    /** Served from the cache. */
    HIT,
    /** Not in the cache; loaded from the database (and stored). */
    MISS,
    /** The cache was unreachable; loaded from the database without it. */
    BYPASS
}
