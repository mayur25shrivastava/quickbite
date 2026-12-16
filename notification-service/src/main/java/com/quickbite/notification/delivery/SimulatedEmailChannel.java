package com.quickbite.notification.delivery;

import com.quickbite.notification.store.Channel;
import com.quickbite.notification.store.Notification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Pretends to send an email: writes it to the log. (There is no email address in the system yet, only a user id.) */
@Component
public class SimulatedEmailChannel implements NotificationChannel {

    private static final Logger log = LoggerFactory.getLogger(SimulatedEmailChannel.class);

    @Override
    public Channel channel() {
        return Channel.EMAIL;
    }

    @Override
    public void send(Notification n) {
        log.info("[EMAIL] to user {} | {} | {}", n.userId(), n.title(), n.body());
    }
}
