-- A courier is a user with the COURIER role; the id is the user id from the access token.
CREATE TABLE couriers (
    id               UUID         PRIMARY KEY,
    name             VARCHAR(100) NOT NULL,
    available        BOOLEAN      NOT NULL DEFAULT FALSE,
    -- "Nearest available" needs locations, which arrive with live tracking. Until then the courier who has been
    -- idle the longest gets the next order (fair and simple).
    last_assigned_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_couriers_available ON couriers (last_assigned_at) WHERE available;

-- One delivery per order (PRIMARY KEY): a duplicate OrderConfirmed cannot create a second one.
CREATE TABLE deliveries (
    order_id      UUID        PRIMARY KEY,
    restaurant_id UUID        NOT NULL,
    customer_id   UUID        NOT NULL,
    courier_id    UUID REFERENCES couriers (id),
    status        VARCHAR(20) NOT NULL CHECK (status IN ('UNASSIGNED', 'ASSIGNED', 'PICKED_UP', 'DELIVERED')),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_deliveries_unassigned ON deliveries (created_at) WHERE status = 'UNASSIGNED';
CREATE INDEX idx_deliveries_courier ON deliveries (courier_id);

CREATE TABLE outbox_events (
    seq            BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id       UUID         NOT NULL UNIQUE,
    topic          VARCHAR(200) NOT NULL,
    partition_key  VARCHAR(100) NOT NULL,
    event_type     VARCHAR(100) NOT NULL,
    correlation_id VARCHAR(64),
    payload        TEXT         NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL,
    published_at   TIMESTAMPTZ,
    attempts       INTEGER      NOT NULL DEFAULT 0,
    last_error     VARCHAR(500)
);

CREATE INDEX idx_outbox_unpublished ON outbox_events (seq) WHERE published_at IS NULL;

CREATE TABLE processed_events (
    consumer     VARCHAR(100) NOT NULL,
    event_id     UUID         NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (consumer, event_id)
);
