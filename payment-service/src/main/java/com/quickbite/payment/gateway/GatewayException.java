package com.quickbite.payment.gateway;

/** The provider is unreachable or timed out. Temporary by nature, so the message goes to the retry topics. */
public class GatewayException extends RuntimeException {

    public GatewayException(String message) {
        super(message);
    }
}
