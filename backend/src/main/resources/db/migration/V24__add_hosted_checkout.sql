ALTER TABLE payment_attempts ADD COLUMN customer_ip TEXT;
ALTER TABLE payment_attempts ADD COLUMN checkout_url TEXT;
ALTER TABLE payment_events ADD COLUMN booking_id UUID;
CREATE INDEX payment_events_booking ON payment_events (provider, provider_account, booking_id)
    WHERE booking_id IS NOT NULL;
