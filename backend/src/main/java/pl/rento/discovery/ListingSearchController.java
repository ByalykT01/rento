package pl.rento.discovery;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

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
            @RequestParam("north") double north) {
        if (!(west >= -180 && west < east && east <= 180
                && south >= -90 && south < north && north <= 90)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid viewport bounds");
        }

        List<Listing> listings = jdbc.query("""
                SELECT id, title, ST_X(public_location) AS longitude, ST_Y(public_location) AS latitude
                FROM listings
                WHERE status = 'PUBLISHED'
                  AND ST_Intersects(public_location, ST_MakeEnvelope(?, ?, ?, ?, 4326))
                ORDER BY id
                LIMIT ?
                """,
                (row, index) -> new Listing(
                        row.getObject("id", UUID.class),
                        row.getString("title"),
                        row.getDouble("longitude"),
                        row.getDouble("latitude")),
                west, south, east, north, RESULT_LIMIT + 1);

        boolean truncated = listings.size() > RESULT_LIMIT;
        return new SearchResult(listings.subList(0, Math.min(listings.size(), RESULT_LIMIT)), truncated);
    }

    record Listing(UUID id, String title, double longitude, double latitude) {}
    record SearchResult(List<Listing> listings, boolean truncated) {}
}
