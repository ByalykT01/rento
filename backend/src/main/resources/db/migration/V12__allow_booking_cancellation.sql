ALTER TABLE reservation_holds
    DROP CONSTRAINT reservation_holds_booking_status_check,
    ADD CONSTRAINT reservation_holds_booking_status_check
        CHECK (booking_status IN ('HELD', 'CAPTURE_PENDING', 'CONFIRMED', 'CANCELLED'));
