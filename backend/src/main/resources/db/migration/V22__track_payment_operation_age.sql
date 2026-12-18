ALTER TABLE payment_operations ADD COLUMN created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp();
UPDATE payment_operations SET created_at = coalesce(first_claimed_at, next_run_at);
