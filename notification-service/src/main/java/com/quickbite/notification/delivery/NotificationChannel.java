package com.quickbite.notification.delivery;

import com.quickbite.notification.store.Channel;
import com.quickbite.notification.store.Notification;

/** A way to reach the user. A real implementation would call an email or push provider. */
public interface NotificationChannel {

    Channel channel();

    /** @throws ChannelException when the provider could not take the message (it will be tried again later) */
    void send(Notification notification);
}
