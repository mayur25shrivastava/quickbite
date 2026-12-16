package com.quickbite.orders.infrastructure.idempotency;

import java.util.UUID;

/**
 * What is remembered about an Idempotency-Key.
 *
 * @param requestHash    fingerprint of the request that first used the key
 * @param orderId        the order that request created
 * @param responseStatus HTTP status that was returned
 * @param responseBody   JSON body that was returned (replayed as is)
 */
public record StoredKey(String requestHash, UUID orderId, Integer responseStatus, String responseBody) {

    /** False only if another request is still in the middle of creating its order (never visible to readers in practice). */
    public boolean isComplete() {
        return responseBody != null;
    }
}
