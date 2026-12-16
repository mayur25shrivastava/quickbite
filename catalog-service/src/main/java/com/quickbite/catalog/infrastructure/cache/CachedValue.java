package com.quickbite.catalog.infrastructure.cache;

/**
 * Result of a cached read.
 *
 * @param value   the value, or null if the thing does not exist (a remembered "not found")
 * @param outcome where the value came from
 */
public record CachedValue<T>(T value, CacheOutcome outcome) {
}
