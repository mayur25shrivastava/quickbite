package com.quickbite.catalog.infrastructure.cache;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Evicts cache entries after the data they mirror has changed.
 *
 * <p>When called inside a transaction, the eviction runs <b>after the commit</b>. Evicting before the commit leaves a
 * gap: a reader could miss, load the still-old row from the database, and put the old value back into the cache right
 * after the eviction, and it would then stay stale until the TTL. (A small window remains even after commit if a read
 * that started before the commit finishes after the eviction; the TTL bounds that staleness.)
 *
 * <p>If Redis is unreachable the eviction is skipped with a warning; entries expire by TTL anyway.
 */
@Component
public class CacheInvalidator {

    private static final Logger log = LoggerFactory.getLogger(CacheInvalidator.class);

    private final CacheStore store;

    public CacheInvalidator(CacheStore store) {
        this.store = store;
    }

    public void evictAfterCommit(String... keys) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evictNow(keys);
                }
            });
        } else {
            evictNow(keys);
        }
    }

    private void evictNow(String... keys) {
        try {
            store.delete(keys);
        } catch (CacheStoreException e) {
            log.warn("Could not evict cache keys {}: {}", String.join(",", keys), e.getMessage());
        }
    }
}
