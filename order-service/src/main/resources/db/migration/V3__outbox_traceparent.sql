-- Phase 7b: remember which trace an event belongs to.
-- The outbox poller publishes in another thread and later than the request that created the event. Without the stored
-- W3C trace context ("00-<trace id>-<span id>-<flags>") the trace would end at the database and a new one would start at Kafka.
ALTER TABLE outbox_events ADD COLUMN traceparent VARCHAR(64);
