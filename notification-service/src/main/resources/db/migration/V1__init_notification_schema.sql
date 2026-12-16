-- Who each order belongs to, learned from OrderCreated. The other events only carry an order id, and a pure consumer
-- must not call other services to find out who to notify.
CREATE TABLE order_recipients (
    order_id        UUID           PRIMARY KEY,
    customer_id     UUID           NOT NULL,
    restaurant_name VARCHAR(200)   NOT NULL,
    total_amount    NUMERIC(12, 2) NOT NULL,
    currency        VARCHAR(3)     NOT NULL,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now()
);

-- One row per notification per channel. PENDING until the dispatcher has handed it to the channel.
CREATE TABLE notifications (
    id          UUID          PRIMARY KEY,
    user_id     UUID          NOT NULL,
    order_id    UUID          NOT NULL,
    type        VARCHAR(40)   NOT NULL,
    channel     VARCHAR(10)   NOT NULL,
    title       VARCHAR(200)  NOT NULL,
    body        VARCHAR(1000) NOT NULL,
    status      VARCHAR(10)   NOT NULL,
    attempts    INTEGER       NOT NULL DEFAULT 0,
    last_error  VARCHAR(500),
    created_at  TIMESTAMPTZ   NOT NULL,
    sent_at     TIMESTAMPTZ,
    -- "This customer gets this kind of message about this order once per channel", whatever the events do.
    dedupe_key  VARCHAR(100)  NOT NULL,
    CONSTRAINT uq_notification_once UNIQUE (dedupe_key, channel)
);

CREATE INDEX idx_notifications_user ON notifications (user_id, created_at DESC);
CREATE INDEX idx_notifications_pending ON notifications (created_at) WHERE status = 'PENDING';

CREATE TABLE processed_events (
    consumer     VARCHAR(100) NOT NULL,
    event_id     UUID         NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (consumer, event_id)
);
