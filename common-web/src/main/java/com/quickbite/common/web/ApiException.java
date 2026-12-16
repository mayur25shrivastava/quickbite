package com.quickbite.common.web;

import org.springframework.http.HttpStatus;

/**
 * Exception that carries the HTTP status it should be reported with.
 * {@link GlobalExceptionHandler} turns it into an RFC 7807 problem response.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
