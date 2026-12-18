CREATE TABLE payment_events (
    provider TEXT NOT NULL,
    provider_account TEXT NOT NULL,
    event_id TEXT NOT NULL,
    provider_intent_id TEXT NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (provider, provider_account, event_id)
);
