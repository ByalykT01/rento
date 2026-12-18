SELECT h.quote_id, h.booking_status, c.id AS calendar_id
FROM reservation_holds h
LEFT JOIN unit_calendar c ON c.hold_id = h.quote_id
WHERE (c.id IS NULL AND
       (h.booking_status IN ('CAPTURE_PENDING', 'CONFIRMED')
        OR (h.booking_status = 'HELD' AND h.expires_at > statement_timestamp())))
   OR (c.id IS NOT NULL AND
       (h.booking_status IN ('CANCELLED', 'PAYMENT_FAILED')
        OR (c.unit_id, c.check_in, c.check_out)
           IS DISTINCT FROM (h.unit_id, h.check_in, h.check_out)));
