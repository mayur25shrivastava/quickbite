-- search_db: one searchable document per menu item, with a full-text vector (tsv) and an embedding (pgvector).

CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE search_documents (
    id                 UUID           PRIMARY KEY DEFAULT gen_random_uuid(),
    doc_type           VARCHAR(20)    NOT NULL DEFAULT 'DISH',
    ref_id             UUID           NOT NULL,            -- the menu item id (same as catalog)
    restaurant_id      UUID           NOT NULL,
    restaurant_name    VARCHAR(200)   NOT NULL,
    cuisine            VARCHAR(100),
    title              VARCHAR(200)   NOT NULL,            -- dish name
    body               TEXT           NOT NULL DEFAULT '',  -- dish description
    category           VARCHAR(100),
    price              NUMERIC(10, 2),
    available          BOOLEAN        NOT NULL,
    -- Full-text document, kept up to date by PostgreSQL itself. Weights: dish name A, restaurant and cuisine B, description C.
    tsv                tsvector GENERATED ALWAYS AS (
                           setweight(to_tsvector('english', coalesce(title, '')), 'A') ||
                           setweight(to_tsvector('english', coalesce(restaurant_name, '') || ' ' || coalesce(cuisine, '') || ' ' || coalesce(category, '')), 'B') ||
                           setweight(to_tsvector('english', coalesce(body, '')), 'C')
                       ) STORED,
    embedding          vector(256)    NOT NULL,
    embedding_model    VARCHAR(100)   NOT NULL,            -- vectors of different models must never be compared
    source_version_at  TIMESTAMPTZ    NOT NULL,            -- occurredAt of the event: an older event never overwrites a newer one
    updated_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT uq_search_doc UNIQUE (doc_type, ref_id)
);

CREATE INDEX idx_search_documents_tsv ON search_documents USING gin (tsv);
CREATE INDEX idx_search_documents_embedding ON search_documents USING hnsw (embedding vector_cosine_ops);
CREATE INDEX idx_search_documents_restaurant ON search_documents (restaurant_id);

-- consumer de-duplication (same shape as the other services)
CREATE TABLE processed_events (
    consumer     VARCHAR(100) NOT NULL,
    event_id     UUID         NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (consumer, event_id)
);
