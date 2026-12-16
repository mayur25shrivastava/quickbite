package com.quickbite.notification.delivery;

import com.quickbite.notification.store.Channel;
import com.quickbite.notification.store.Notification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Pretends to send a push message to the user's devices: writes it to the log. */
@Component
public class SimulatedPushChannel implements NotificationChannel {

    private static final Logger log = LoggerFactory.getLogger(SimulatedPushChannel.class);

    @Override
    public Channel channel() {
        return Channel.PUSH;
    }

    @Override
    public void send(Notification n) {
        log.info("[PUSH] to user {} | {} | {}", n.userId(), n.title(), n.body());
    }
}
