-- What the payment service knows about an order, taken from the OrderCreated event. The charge happens later, when
-- the stock is reserved (StockReserved), so the amount has to be remembered until then.
CREATE TABLE payment_requests (
    order_id    UUID           PRIMARY KEY,
    customer_id UUID           NOT NULL,
    amount      NUMERIC(12, 2) NOT NULL,
    currency    VARCHAR(3)     NOT NULL,
    method      VARCHAR(40)    NOT NULL,   -- a payment token such as tok_success, never a card number
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT now()
);

-- One payment per order (UNIQUE): a second charge for the same order is impossible by construction.
CREATE TABLE payments (
    id             UUID           PRIMARY KEY,
    order_id       UUID           NOT NULL UNIQUE,
    amount         NUMERIC(12, 2) NOT NULL,
    currency       VARCHAR(3)     NOT NULL,
    method         VARCHAR(40)    NOT NULL,
    status         VARCHAR(20)    NOT NULL CHECK (status IN ('COMPLETED', 'FAILED', 'REFUNDED')),
    failure_reason VARCHAR(200),
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ    NOT NULL DEFAULT now()
);

-- Orders cancelled before any payment existed: when their stock reservation arrives later, do NOT charge.
CREATE TABLE cancelled_orders (
    order_id     UUID        PRIMARY KEY,
    cancelled_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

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
