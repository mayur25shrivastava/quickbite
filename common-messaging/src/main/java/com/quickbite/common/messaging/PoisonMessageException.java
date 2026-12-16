package com.quickbite.common.messaging;

/**
 * The message itself is broken (not JSON, wrong shape). Retrying cannot help, so listeners exclude this exception from
 * retries and the message goes straight to the dead-letter topic.
 */
public class PoisonMessageException extends RuntimeException {

    public PoisonMessageException(String message, Throwable cause) {
        super(message, cause);
    }
}
