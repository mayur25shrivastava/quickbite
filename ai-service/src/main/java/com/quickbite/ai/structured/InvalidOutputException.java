package com.quickbite.ai.structured;

/** The model answered, but not with what was asked for (not JSON, wrong shape, value outside the allowed set). */
public class InvalidOutputException extends RuntimeException {

    public InvalidOutputException(String message) {
        super(message);
    }

    public InvalidOutputException(String message, Throwable cause) {
        super(message, cause);
    }
}
