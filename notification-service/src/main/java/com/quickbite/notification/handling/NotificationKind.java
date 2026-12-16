package com.quickbite.notification.handling;

import com.quickbite.notification.store.Channel;
import java.util.List;

/** Every kind of message the service can send, and on which channels. */
public enum NotificationKind {
    ORDER_PLACED(Channel.PUSH),
    ORDER_CONFIRMED(Channel.EMAIL, Channel.PUSH),
    ORDER_REJECTED(Channel.EMAIL, Channel.PUSH),
    ORDER_CANCELLED(Channel.EMAIL, Channel.PUSH),
    PAYMENT_RECEIVED(Channel.EMAIL),
    PAYMENT_FAILED(Channel.EMAIL, Channel.PUSH),
    PAYMENT_REFUNDED(Channel.EMAIL),
    COURIER_ASSIGNED(Channel.PUSH),
    ORDER_PICKED_UP(Channel.PUSH),
    ORDER_DELIVERED(Channel.EMAIL, Channel.PUSH);

    private final List<Channel> channels;

    NotificationKind(Channel... channels) {
        this.channels = List.of(channels);
    }

    public List<Channel> channels() {
        return channels;
    }
}
