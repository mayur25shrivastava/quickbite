package com.quickbite.catalog.infrastructure.lock;

import com.quickbite.common.web.ApiException;
import org.springframework.http.HttpStatus;

/**
 * The lock service (Redis) itself could not be reached. Different from a timeout: nobody holds the lock, we just
 * cannot ask. Callers decide: the cache falls back to the database, stock reservation fails with 503.
 */
public class LockUnavailableException extends ApiException {

    public LockUnavailableException(Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "Lock service is unavailable, please retry");
        initCause(cause);
    }
}
