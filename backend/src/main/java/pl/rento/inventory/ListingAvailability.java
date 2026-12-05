package pl.rento.inventory;

public final class ListingAvailability {
    private ListingAvailability() {}

    public static final String RELEASE_EXPIRED = """
            DELETE FROM unit_calendar c USING reservation_holds h
            WHERE c.hold_id = h.quote_id AND c.unit_id = ? AND h.expires_at <= statement_timestamp()
            """;

    public static final String BLOCK_EXISTS = """
            EXISTS (
                SELECT 1 FROM unit_calendar calendar
                WHERE calendar.unit_id = listings.id
                  AND (calendar.hold_id IS NULL OR EXISTS (SELECT 1 FROM reservation_holds h
                      WHERE h.quote_id = calendar.hold_id AND h.expires_at > statement_timestamp()))
                  AND daterange(calendar.check_in, calendar.check_out, '[)')
                      && daterange(?, ?, '[)')
            )
            """;
}
