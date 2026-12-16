package com.quickbite.delivery.tracking;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Keeps the open SSE streams of this instance, grouped by order, and pushes events to them.
 *
 * <p>It only knows about connections on THIS instance. Every instance listens to Kafka on its own (see
 * {@link TrackingEventListener}), so every instance feeds its own clients. An {@link SseEmitter} does not hold a
 * thread while idle, so many open streams are cheap.
 */
@Component
public class TrackingHub {

    private static final Logger log = LoggerFactory.getLogger(TrackingHub.class);

    private final Map<UUID, Set<SseEmitter>> streams = new ConcurrentHashMap<>();

    /** Creates a stream for the order. It is removed from the hub when the client goes away or the stream times out. */
    public SseEmitter register(UUID orderId, Duration timeout) {
        SseEmitter emitter = new SseEmitter(timeout.toMillis());
        streams.computeIfAbsent(orderId, id -> ConcurrentHashMap.newKeySet()).add(emitter);
        Runnable remove = () -> unregister(orderId, emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(error -> remove.run());
        return emitter;
    }

    /** Sends one named event to every stream of the order. Streams that cannot be written to are dropped. */
    public void send(UUID orderId, String name, Object data) {
        Set<SseEmitter> emitters = streams.get(orderId);
        if (emitters == null) {
            return;
        }
        for (SseEmitter emitter : emitters) {
            sendTo(orderId, emitter, name, data);
        }
    }

    /** Sends one named event to a single stream (used for the first "snapshot" event). */
    public void sendTo(UUID orderId, SseEmitter emitter, String name, Object data) {
        try {
            emitter.send(SseEmitter.event().name(name).data(data));
        } catch (IOException | IllegalStateException e) {
            // The client is gone (or the stream already finished): forget it.
            unregister(orderId, emitter);
        }
    }

    /** Ends every stream of the order normally (the order was delivered). */
    public void complete(UUID orderId) {
        Set<SseEmitter> emitters = streams.remove(orderId);
        if (emitters == null) {
            return;
        }
        for (SseEmitter emitter : emitters) {
            emitter.complete();
        }
    }

    public int subscriberCount(UUID orderId) {
        Set<SseEmitter> emitters = streams.get(orderId);
        return emitters == null ? 0 : emitters.size();
    }

    /** A comment line (ignored by clients) keeps idle streams alive through proxies and finds dead connections. */
    @Scheduled(fixedDelayString = "${app.tracking.heartbeat-ms:15000}")
    public void heartbeat() {
        for (Map.Entry<UUID, Set<SseEmitter>> entry : streams.entrySet()) {
            for (SseEmitter emitter : entry.getValue()) {
                try {
                    emitter.send(SseEmitter.event().comment("keepalive"));
                } catch (IOException | IllegalStateException e) {
                    log.debug("Dropping a dead stream of order {}", entry.getKey());
                    unregister(entry.getKey(), emitter);
                }
            }
        }
    }

    private void unregister(UUID orderId, SseEmitter emitter) {
        // computeIfPresent makes "remove, and drop the set if it became empty" one atomic step.
        streams.computeIfPresent(orderId, (id, set) -> {
            set.remove(emitter);
            return set.isEmpty() ? null : set;
        });
    }
}
