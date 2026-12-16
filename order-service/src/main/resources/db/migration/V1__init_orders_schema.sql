-- order-service schema, version 1

-- ---------------------------------------------------------------- write model
CREATE TABLE orders (
    id               UUID           PRIMARY KEY,
    customer_id      UUID           NOT NULL,       -- id of a user in auth-service (no cross-database foreign key)
    restaurant_id    UUID           NOT NULL,
    restaurant_name  VARCHAR(100)   NOT NULL,       -- snapshot at order time
    status           VARCHAR(20)    NOT NULL,
    total_amount     NUMERIC(12, 2) NOT NULL CHECK (total_amount >= 0),
    currency         VARCHAR(3)     NOT NULL,
    delivery_address VARCHAR(255)   NOT NULL,
    version          BIGINT         NOT NULL DEFAULT 0,   -- optimistic locking
    created_at       TIMESTAMPTZ    NOT NULL,
    updated_at       TIMESTAMPTZ    NOT NULL
);

CREATE INDEX idx_orders_customer ON orders (customer_id, created_at DESC);

-- Price and name are copied from the catalog when the order is placed: later menu changes must not alter old orders.
CREATE TABLE order_items (
    order_id      UUID           NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    item_id       UUID           NOT NULL,
    name_snapshot VARCHAR(100)   NOT NULL,
    qty           INTEGER        NOT NULL CHECK (qty > 0),
    unit_price    NUMERIC(10, 2) NOT NULL CHECK (unit_price >= 0),
    PRIMARY KEY (order_id, item_id)
);

CREATE TABLE order_status_history (
    order_id   UUID         NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    status     VARCHAR(20)  NOT NULL,
    reason     VARCHAR(255),
    changed_at TIMESTAMPTZ  NOT NULL
);

CREATE INDEX idx_order_status_history_order ON order_status_history (order_id);

-- ---------------------------------------------------------------- idempotency
-- One row per (customer, Idempotency-Key). It is inserted in the same transaction that creates the order, so
-- "key seen" and "order exists" can never disagree. The unique primary key serialises concurrent duplicates.
CREATE TABLE idempotency_keys (
    customer_id     UUID         NOT NULL,
    idempotency_key VARCHAR(100) NOT NULL,
    request_hash    VARCHAR(64)  NOT NULL,   -- SHA-256 of the canonical request: detects the same key with another body
    order_id        UUID,
    response_status INTEGER,
    response_body   TEXT,                    -- the response is replayed from here
    created_at      TIMESTAMPTZ  NOT NULL,
    PRIMARY KEY (customer_id, idempotency_key)
);

CREATE INDEX idx_idempotency_created ON idempotency_keys (created_at);

-- ---------------------------------------------------------------- transactional outbox
-- Written in the same transaction as the business change; a poller publishes the rows to Kafka afterwards.
-- "seq" gives a total order, so events are published in the order they were written.
CREATE TABLE outbox_events (
    seq            BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id       UUID         NOT NULL UNIQUE,
    topic          VARCHAR(200) NOT NULL,
    partition_key  VARCHAR(100) NOT NULL,      -- aggregate id: keeps all events of one order in one partition, in order
    event_type     VARCHAR(100) NOT NULL,
    correlation_id VARCHAR(64),
    payload        TEXT         NOT NULL,      -- the complete JSON envelope
    created_at     TIMESTAMPTZ  NOT NULL,
    published_at   TIMESTAMPTZ,                -- null = not yet delivered to Kafka
    attempts       INTEGER      NOT NULL DEFAULT 0,
    last_error     VARCHAR(500)
);

-- The poller only looks at unpublished rows, so it reads this tiny partial index, however big the table gets.
CREATE INDEX idx_outbox_unpublished ON outbox_events (seq) WHERE published_at IS NULL;

-- ---------------------------------------------------------------- consumer de-duplication
-- A consumer records the id of every event it has applied; seeing the same id again means "already done, skip".
CREATE TABLE processed_events (
    consumer     VARCHAR(100) NOT NULL,
    event_id     UUID         NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (consumer, event_id)
);

-- ---------------------------------------------------------------- read model (CQRS query side)
-- Built only by projecting events from Kafka. Never written by the command side.
CREATE TABLE order_view (
    order_id         UUID           PRIMARY KEY,
    customer_id      UUID           NOT NULL,
    restaurant_id    UUID           NOT NULL,
    restaurant_name  VARCHAR(100)   NOT NULL,
    status           VARCHAR(20)    NOT NULL,
    total_amount     NUMERIC(12, 2) NOT NULL,
    currency         VARCHAR(3)     NOT NULL,
    delivery_address VARCHAR(255)   NOT NULL,
    items            TEXT           NOT NULL,   -- JSON array, ready to return as is
    timeline         TEXT           NOT NULL,   -- JSON array of {status, at, reason}
    eta              TIMESTAMPTZ,
    created_at       TIMESTAMPTZ    NOT NULL,
    updated_at       TIMESTAMPTZ    NOT NULL
);

CREATE INDEX idx_order_view_customer ON order_view (customer_id, created_at DESC);
