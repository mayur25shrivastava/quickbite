package com.quickbite.common.messaging;

/** Delivers one outbox message to the message broker. Kafka in production; tests plug in their own. */
public interface OutboxSender {

    /** Returns normally only when the broker has confirmed the message. */
    void send(OutboxMessage message) throws OutboxSendException;
}
