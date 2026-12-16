package com.quickbite.notification.delivery;

import com.quickbite.notification.config.NotificationProperties;
import com.quickbite.notification.store.Channel;
import com.quickbite.notification.store.Notification;
import com.quickbite.notification.store.NotificationStore;
import java.time.Clock;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Hands PENDING notifications to their channel. Receiving an event only STORES the notifications (in the same
 * transaction as the "event handled" mark); sending happens here, afterwards. So a slow or failing email provider never
 * blocks or repeats event processing, and a crash between storing and sending loses nothing: the row is still PENDING.
 *
 * <p>A channel failure keeps the row PENDING (tried again on the next run) until {@code max-attempts}, then FAILED.
 * Delivery is at-least-once: a crash right after a successful send but before the row is marked SENT sends it again.
 * (The simulated channels only log, so this is invisible; a real provider would need an idempotency key.)
 */
@Component
public class NotificationDispatcher {

    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);

    private final NotificationStore store;
    private final Map<Channel, NotificationChannel> channels = new EnumMap<>(Channel.class);
    private final TransactionTemplate tx;
    private final NotificationProperties properties;
    private final Clock clock;

    @Autowired
    public NotificationDispatcher(NotificationStore store, List<NotificationChannel> channelBeans,
                                  TransactionTemplate tx, NotificationProperties properties) {
        this(store, channelBeans, tx, properties, Clock.systemUTC());
    }

    NotificationDispatcher(NotificationStore store, List<NotificationChannel> channelBeans, TransactionTemplate tx,
                           NotificationProperties properties, Clock clock) {
        this.store = store;
        channelBeans.forEach(c -> channels.put(c.channel(), c));
        this.tx = tx;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.notification.dispatch-interval-ms:1000}")
    public void run() {
        dispatchPending();
    }

    /** One pass over the oldest pending notifications. @return how many were sent successfully */
    public int dispatchPending() {
        Integer sent = tx.execute(status -> {
            int ok = 0;
            for (Notification n : store.lockPending(properties.batchSize())) {
                if (deliver(n)) {
                    ok++;
                }
            }
            return ok;
        });
        return sent == null ? 0 : sent;
    }

    private boolean deliver(Notification n) {
        NotificationChannel channel = channels.get(n.channel());
        try {
            if (channel == null) {
                throw new ChannelException("No channel configured for " + n.channel());
            }
            channel.send(n);
            store.markSent(n.id(), clock.instant());
            return true;
        } catch (RuntimeException e) {
            boolean giveUp = n.attempts() + 1 >= properties.maxAttempts();
            log.warn("Could not send {} notification {} (attempt {}): {}{}", n.channel(), n.id(), n.attempts() + 1,
                    e.getMessage(), giveUp ? " - giving up" : "");
            store.markAttemptFailed(n.id(), e.getMessage(), giveUp);
            return false;
        }
    }
}
