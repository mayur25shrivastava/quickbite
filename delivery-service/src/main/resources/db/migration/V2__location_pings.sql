-- Where a courier was while working on an order (Phase 6b). Written by the location simulator, one row per ping.
-- Not a history to keep: rows older than app.tracking.retention are deleted by a scheduled cleanup.
CREATE TABLE location_pings (
    id          BIGINT           GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id    UUID             NOT NULL,
    courier_id  UUID             NOT NULL,
    stage       VARCHAR(20)      NOT NULL CHECK (stage IN ('TO_RESTAURANT', 'TO_CUSTOMER')),
    lat         DOUBLE PRECISION NOT NULL,
    lng         DOUBLE PRECISION NOT NULL,
    progress    DOUBLE PRECISION NOT NULL CHECK (progress >= 0 AND progress <= 1),
    recorded_at TIMESTAMPTZ      NOT NULL
);

-- "Last position of an order" and "how many pings did this stage already have"
CREATE INDEX idx_location_pings_order ON location_pings (order_id, id DESC);
-- Cleanup by age
CREATE INDEX idx_location_pings_recorded ON location_pings (recorded_at);
