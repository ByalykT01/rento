ALTER TABLE reservation_holds ADD COLUMN checkout_mode TEXT NOT NULL DEFAULT 'DEMO'
    CHECK (checkout_mode IN ('DEMO', 'PROVIDER'));
