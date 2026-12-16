-- catalog-service schema, version 1

CREATE TABLE restaurants (
    id           UUID             PRIMARY KEY,
    owner_id     UUID             NOT NULL,      -- id of a user in auth-service (no cross-database foreign key)
    name         VARCHAR(100)     NOT NULL,
    cuisine      VARCHAR(50),
    address      VARCHAR(255)     NOT NULL,
    latitude     DOUBLE PRECISION,
    longitude    DOUBLE PRECISION,
    is_open      BOOLEAN          NOT NULL DEFAULT TRUE,
    rating_avg   NUMERIC(3, 2)    NOT NULL DEFAULT 0,
    rating_count INTEGER          NOT NULL DEFAULT 0,
    version      BIGINT           NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ      NOT NULL,
    updated_at   TIMESTAMPTZ      NOT NULL
);

CREATE INDEX idx_restaurants_owner ON restaurants (owner_id);
CREATE INDEX idx_restaurants_cuisine ON restaurants (lower(cuisine));

CREATE TABLE menu_items (
    id            UUID           PRIMARY KEY,
    restaurant_id UUID           NOT NULL REFERENCES restaurants (id) ON DELETE CASCADE,
    name          VARCHAR(100)   NOT NULL,
    description   VARCHAR(500),
    price         NUMERIC(10, 2) NOT NULL CHECK (price >= 0),
    category      VARCHAR(50),
    is_available  BOOLEAN        NOT NULL DEFAULT TRUE,
    version       BIGINT         NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ    NOT NULL,
    updated_at    TIMESTAMPTZ    NOT NULL
);

CREATE INDEX idx_menu_items_restaurant ON menu_items (restaurant_id);

-- Stock per menu item. available_qty is what can still be reserved; reserved_qty is held by open orders.
-- The CHECK constraints are the last line of defence: even if the application logic and both locks failed,
-- the database would refuse to store negative stock.
-- "version" is the optimistic-locking counter: an UPDATE only succeeds if the row still has the version that was read.
CREATE TABLE inventory (
    item_id       UUID        PRIMARY KEY REFERENCES menu_items (id) ON DELETE CASCADE,
    available_qty INTEGER     NOT NULL CHECK (available_qty >= 0),
    reserved_qty  INTEGER     NOT NULL CHECK (reserved_qty >= 0),
    version       BIGINT      NOT NULL DEFAULT 0,
    updated_at    TIMESTAMPTZ NOT NULL
);

-- One row per (order, item). The unique constraint makes reservation requests idempotent.
CREATE TABLE stock_reservations (
    id         UUID        PRIMARY KEY,
    order_id   UUID        NOT NULL,
    item_id    UUID        NOT NULL REFERENCES menu_items (id),
    qty        INTEGER     NOT NULL CHECK (qty > 0),
    status     VARCHAR(20) NOT NULL,             -- RESERVED, RELEASED, COMMITTED
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_reservation_order_item UNIQUE (order_id, item_id)
);

CREATE INDEX idx_reservations_order ON stock_reservations (order_id);
