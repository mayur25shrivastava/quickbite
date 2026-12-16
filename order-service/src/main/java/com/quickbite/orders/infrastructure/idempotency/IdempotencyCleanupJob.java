package com.quickbite.orders.infrastructure.idempotency;

import com.quickbite.orders.config.IdempotencyProperties;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Forgets old Idempotency-Keys so the table does not grow forever. Clients only retry for minutes, not days. */
@Component
public class IdempotencyCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyCleanupJob.class);

    private final IdempotencyStore store;
    private final IdempotencyProperties properties;

    public IdempotencyCleanupJob(IdempotencyStore store, IdempotencyProperties properties) {
        this.store = store;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT5M")
    public void purge() {
        int removed = store.deleteOlderThan(Instant.now(Clock.systemUTC()).minus(properties.retention()));
        if (removed > 0) {
            log.info("Removed {} expired idempotency keys", removed);
        }
    }
}
