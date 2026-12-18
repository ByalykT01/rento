ALTER TABLE reservation_holds
    DROP CONSTRAINT reservation_holds_booking_status_check,
    ADD CONSTRAINT reservation_holds_booking_status_check
        CHECK (booking_status IN ('HELD', 'CAPTURE_PENDING', 'CONFIRMED', 'CANCELLED', 'PAYMENT_FAILED'));

ALTER TABLE payment_operations ADD COLUMN claim_count INTEGER NOT NULL DEFAULT 0 CHECK (claim_count >= 0);
