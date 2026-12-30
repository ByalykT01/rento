package pl.rento.inventory;

public final class ListingAvailability {
    private ListingAvailability() {}

    public static final String RELEASE_EXPIRED = """
            WITH elapsed AS (
                SELECT quote_id FROM reservation_holds WHERE unit_id = ? AND booking_status = 'HELD'
                  AND expires_at <= statement_timestamp() ORDER BY quote_id FOR UPDATE
            )
            DELETE FROM unit_calendar c USING elapsed WHERE c.hold_id = elapsed.quote_id
            """;

    public static final String BLOCK_EXISTS = """
            EXISTS (
                SELECT 1 FROM unit_calendar calendar
                WHERE calendar.unit_id = listings.id
                  AND (calendar.hold_id IS NULL OR EXISTS (SELECT 1 FROM reservation_holds h
                      WHERE h.quote_id = calendar.hold_id AND (h.booking_status <> 'HELD' OR h.expires_at > statement_timestamp())))
                  AND daterange(calendar.check_in, calendar.check_out, '[)')
                      && daterange(:checkIn, :checkOut, '[)')
            )
            """;
}
