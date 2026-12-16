package com.quickbite.gateway.ratelimit;

import reactor.core.publisher.Mono;

/** Decides whether a client may make one more request right now. An interface so the filter can be tested with a stub. */
public interface RateLimiter {

    Mono<Decision> tryAcquire(String key, int capacity, double refillPerSecond);

    /**
     * @param allowed           the request may go on
     * @param remaining         whole tokens left in the bucket
     * @param retryAfterSeconds when denied: seconds until a token is available (at least 1); 0 when allowed
     */
    record Decision(boolean allowed, long remaining, long retryAfterSeconds) {

        public static Decision allow(long remaining) {
            return new Decision(true, remaining, 0);
        }

        public static Decision deny(long retryAfterSeconds) {
            return new Decision(false, 0, Math.max(1, retryAfterSeconds));
        }
    }
}
