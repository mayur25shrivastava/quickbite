-- One row per order while the saga ORCHESTRATOR drives it (app.saga.mode=orchestration). Unused in choreography mode.
-- The row is the saga's memory: which step it waits for, until when, and what it needs to send the next command.
CREATE TABLE saga_instances (
    order_id       UUID           PRIMARY KEY,
    state          VARCHAR(30)    NOT NULL,
    customer_id    UUID           NOT NULL,
    total_amount   NUMERIC(12, 2) NOT NULL,
    currency       VARCHAR(3)     NOT NULL,
    payment_method VARCHAR(100),
    correlation_id VARCHAR(64),
    attempts       INTEGER        NOT NULL DEFAULT 0,   -- timeouts of the current step so far
    deadline       TIMESTAMPTZ,                         -- null once the saga is finished
    created_at     TIMESTAMPTZ    NOT NULL,
    updated_at     TIMESTAMPTZ    NOT NULL
);

-- The timeout scanner only looks at sagas that are still waiting.
CREATE INDEX idx_saga_deadline ON saga_instances (deadline) WHERE deadline IS NOT NULL;
