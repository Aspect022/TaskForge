-- Lets a retry wait for its backoff delay before it is published.
ALTER TABLE outbox ADD COLUMN available_at TIMESTAMP WITH TIME ZONE;

CREATE INDEX idx_outbox_available ON outbox(published_at, available_at);
