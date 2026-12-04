package pl.rento.discovery;

final class ListingAvailability {
    private ListingAvailability() {}

    static final String BLOCK_EXISTS = """
            EXISTS (
                SELECT 1 FROM unit_calendar calendar
                WHERE calendar.unit_id = listings.id
                  AND daterange(calendar.check_in, calendar.check_out, '[)')
                      && daterange(?, ?, '[)')
            )
            """;
}
