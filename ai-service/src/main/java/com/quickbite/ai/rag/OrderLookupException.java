package com.quickbite.ai.rag;

/** The order service could not be asked (down, slow, or an unexpected answer). Not the same as "no such order". */
public class OrderLookupException extends RuntimeException {

    public OrderLookupException(String message, Throwable cause) {
        super(message, cause);
    }
}
