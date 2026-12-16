package com.quickbite.orders.infrastructure.catalog;

import com.quickbite.common.web.ApiException;
import org.springframework.http.HttpStatus;

/** The catalog-service did not answer in time, or answered with an error. Reported as 503 so clients retry. */
public class CatalogUnavailableException extends ApiException {

    public CatalogUnavailableException(Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "The catalog is temporarily unavailable, please retry");
        initCause(cause);
    }
}
