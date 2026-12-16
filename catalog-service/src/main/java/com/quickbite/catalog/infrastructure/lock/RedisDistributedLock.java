package com.quickbite.catalog.infrastructure.lock;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis lock: {@code SET key token NX PX lease} to acquire, a Lua script to release.
 *
 * <ul>
 *   <li><b>NX</b>: only set if the key does not exist, so exactly one caller wins. <b>PX</b>: the key expires by itself.</li>
 *   <li>The value is a random <b>token</b> unique to the holder. Release deletes the key only if it still holds
 *       <i>our</i> token. Without that check, a holder whose lock already expired could delete the lock of the
 *       next holder.</li>
 *   <li>The compare-and-delete runs as a Lua script because Redis runs a script atomically; a separate GET then DEL
 *       could interleave with another client.</li>
 * </ul>
 *
 * <p>This is a single-node Redis lock. It is not safe against Redis failover (the Redlock debate); that is acceptable
 * here because correctness never depends on it alone (see {@link DistributedLock}).
 */
@Component
public class RedisDistributedLock implements DistributedLock {

    private static final Logger log = LoggerFactory.getLogger(RedisDistributedLock.class);

    private static final String KEY_PREFIX = "lock:";

    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redis;

    public RedisDistributedLock(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Optional<LockHandle> tryLock(String key, Duration lease) {
        String redisKey = KEY_PREFIX + key;
        String token = UUID.randomUUID().toString();
        try {
            Boolean acquired = redis.opsForValue().setIfAbsent(redisKey, token, lease);
            if (!Boolean.TRUE.equals(acquired)) {
                return Optional.empty();
            }
        } catch (DataAccessException e) {
            throw new LockUnavailableException(e);
        }
        LockHandle handle = () -> release(redisKey, token);
        return Optional.of(handle);
    }

    private void release(String redisKey, String token) {
        try {
            Long deleted = redis.execute(RELEASE_SCRIPT, List.of(redisKey), token);
            if (deleted == null || deleted == 0L) {
                // The lease ran out before we finished (or someone else holds it now). Nothing to release.
                log.warn("Lock {} had already expired or changed owner before it was released", redisKey);
            }
        } catch (DataAccessException e) {
            // The lease will expire on its own; releasing must never break the caller.
            log.warn("Could not release lock {}: {}", redisKey, e.getMessage());
        }
    }
}
