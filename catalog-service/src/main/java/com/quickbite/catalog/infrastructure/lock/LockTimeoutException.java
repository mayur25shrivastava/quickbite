package com.quickbite.catalog.infrastructure.lock;

import com.quickbite.common.web.ApiException;
import org.springframework.http.HttpStatus;

/** The lock could not be acquired within the wait time: someone else holds it. Reported as 503 so clients retry. */
public class LockTimeoutException extends ApiException {

    public LockTimeoutException(String key) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "The resource is busy, please retry (lock " + key + ")");
    }
}
