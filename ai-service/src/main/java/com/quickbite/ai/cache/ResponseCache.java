package com.quickbite.ai.cache;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Caches model answers in Redis. The key contains everything that can change the answer: the prompt NAME AND VERSION
 * (a new prompt must not be answered from the old prompt's cache), the normalised question, and a fingerprint of the exact
 * facts put in the prompt (when a menu item changes, the facts change, so the old answer is not served).
 * Redis problems are never fatal: a failed read is a miss, a failed write is ignored.
 */
@Component
public class ResponseCache {

    private static final Logger log = LoggerFactory.getLogger(ResponseCache.class);
    private static final String PREFIX = "ai:answer:";

    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    public ResponseCache(StringRedisTemplate redis, ObjectMapper json) {
        this.redis = redis;
        this.json = json;
    }

    /** Lower case, single spaces, no trailing punctuation: "Is it vegan?" and "is it  vegan" share one entry. */
    static String normalise(String question) {
        return question.toLowerCase(Locale.ROOT).replaceAll("[\\s]+", " ").replaceAll("[?!.\\s]+$", "").strip();
    }

    public static String key(String promptName, int promptVersion, String question, List<String> factFingerprints) {
        String material = normalise(question) + "\n" + String.join("\n", factFingerprints);
        return PREFIX + promptName + ":v" + promptVersion + ":" + sha256(material);
    }

    public Optional<CachedAnswer> get(String key) {
        try {
            String value = redis.opsForValue().get(key);
            return value == null ? Optional.empty() : Optional.of(json.readValue(value, CachedAnswer.class));
        } catch (RuntimeException | JsonProcessingException e) {
            log.warn("Answer cache read failed, treating as a miss: {}", e.getMessage());
            return Optional.empty();
        }
    }

    public void put(String key, CachedAnswer answer, Duration ttl) {
        try {
            redis.opsForValue().set(key, json.writeValueAsString(answer), ttl);
        } catch (RuntimeException | JsonProcessingException e) {
            log.warn("Answer cache write failed, ignoring: {}", e.getMessage());
        }
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
