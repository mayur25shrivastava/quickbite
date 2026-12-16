package com.quickbite.gateway.filter;

/** Header names the gateway reads or writes. */
public final class GatewayHeaders {

    public static final String CORRELATION_ID = "X-Correlation-Id";

    /** Set by the gateway from the verified token. Any value sent by a client is removed first. */
    public static final String USER_ID = "X-User-Id";

    /** Comma-separated role names, set by the gateway from the verified token. */
    public static final String USER_ROLES = "X-User-Roles";

    private GatewayHeaders() {
    }
}
