-- Phase 4: the catalog now takes part in the order saga. It publishes StockReserved / StockRejected / StockReleased
-- through a transactional outbox and de-duplicates the order events it consumes.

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
