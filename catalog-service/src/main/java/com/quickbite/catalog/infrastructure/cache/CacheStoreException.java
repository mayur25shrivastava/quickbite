package com.quickbite.catalog.infrastructure.cache;

/** The cache store could not be reached or answered with an error. */
public class CacheStoreException extends RuntimeException {

    public CacheStoreException(String message, Throwable cause) {
        super(message, cause);
    }
}
