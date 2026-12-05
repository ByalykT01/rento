ALTER TABLE reservation_holds ADD COLUMN booking_status TEXT NOT NULL DEFAULT 'HELD'
    CHECK (booking_status IN ('HELD', 'CAPTURE_PENDING', 'CONFIRMED'));

CREATE INDEX reservation_holds_pending_capture ON reservation_holds (quote_id)
    WHERE booking_status = 'CAPTURE_PENDING';
