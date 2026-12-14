package pl.rento.discovery;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import pl.rento.inventory.ListingAvailability;
import pl.rento.inventory.StayAdmission;
import pl.rento.inventory.StayDates;

@RestController
class ListingSearchController {
    private static final int RESULT_LIMIT = 100;

    private final JdbcTemplate jdbc;

    ListingSearchController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/listings")
    SearchResult search(
            @RequestParam("west") double west,
            @RequestParam("south") double south,
            @RequestParam("east") double east,
            @RequestParam("north") double north,
            @RequestParam(name = "checkIn", required = false) String checkIn,
            @RequestParam(name = "checkOut", required = false) String checkOut) {
        if (!(west >= -180 && west < east && east <= 180
                && south >= -90 && south < north && north <= 90)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid viewport bounds");
        }

        StayDates dates = parseDates(checkIn, checkOut);
        var parameters = new ArrayList<Object>(List.of(west, south, east, north));
        String availability = "";
        if (dates != null) {
            StayAdmission.requireBookable(dates);
            availability = """
                    AND EXISTS (SELECT 1 FROM listing_units u
                        WHERE u.listing_id = listings.id AND u.nightly_rate_grosz IS NOT NULL)
                    AND NOT
                    """ + ListingAvailability.BLOCK_EXISTS;
            parameters.add(dates.checkIn());
            parameters.add(dates.checkOut());
        }
        parameters.add(RESULT_LIMIT + 1);

        List<Listing> listings = jdbc.query("""
                SELECT id, title, ST_X(public_location) AS longitude, ST_Y(public_location) AS latitude
                FROM listings
                WHERE status = 'PUBLISHED'
                  AND ST_Intersects(public_location, ST_MakeEnvelope(?, ?, ?, ?, 4326))
                """ + availability + """
                ORDER BY id
                LIMIT ?
                """,
                (row, index) -> new Listing(
                        row.getObject("id", UUID.class),
                        row.getString("title"),
                        row.getDouble("longitude"),
                        row.getDouble("latitude")),
                parameters.toArray());

        boolean truncated = listings.size() > RESULT_LIMIT;
        return new SearchResult(listings.subList(0, Math.min(listings.size(), RESULT_LIMIT)), truncated);
    }

    private static StayDates parseDates(String checkIn, String checkOut) {
        if (checkIn == null && checkOut == null) {
            return null;
        }
        if (checkIn != null && checkOut != null) {
            try {
                var dates = new StayDates(LocalDate.parse(checkIn), LocalDate.parse(checkOut));
                if (dates.isValid()) {
                    return dates;
                }
            } catch (DateTimeParseException exception) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid stay dates", exception);
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide check-in and checkout in ascending order");
    }

    record Listing(UUID id, String title, double longitude, double latitude) {}
    record SearchResult(List<Listing> listings, boolean truncated) {}
}
