CREATE INDEX idx_outbox_events_created_at
    ON outbox_events (created_at);
