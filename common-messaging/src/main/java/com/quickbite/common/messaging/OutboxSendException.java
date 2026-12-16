package com.quickbite.common.messaging;

/**
 * The broker could not take a message right now (down, slow, refused). This is an EXPECTED failure: the message stays in
 * the outbox and is retried. Any other exception type is treated as a bug and rolls the batch back.
 */
public class OutboxSendException extends Exception {

    public OutboxSendException(String message, Throwable cause) {
        super(message, cause);
    }
}
