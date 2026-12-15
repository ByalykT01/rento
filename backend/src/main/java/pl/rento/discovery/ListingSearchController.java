package pl.rento.discovery;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import pl.rento.inventory.ListingAvailability;
import pl.rento.inventory.StayAdmission;
import pl.rento.inventory.StayDates;
import pl.rento.inventory.StayPricing;
import tools.jackson.databind.json.JsonMapper;

@RestController
class ListingSearchController {
    private static final int RESULT_LIMIT = 100;

    private final JdbcTemplate jdbc;

    ListingSearchController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/listings")
    ResponseEntity<SearchResult> search(
            @RequestParam("west") double west,
            @RequestParam("south") double south,
            @RequestParam("east") double east,
            @RequestParam("north") double north,
            @RequestParam(name = "zoom", defaultValue = "12") int zoom,
            @RequestParam(name = "checkIn", required = false) String checkIn,
            @RequestParam(name = "checkOut", required = false) String checkOut,
            @RequestParam(name = "cursor", required = false) String cursor) {
        if (!(west >= -180 && west < east && east <= 180
                && south >= -90 && south < north && north <= 90)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid viewport bounds");
        }
        if (zoom < 0 || zoom > 22) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid map zoom");
        }

        StayDates dates = parseDates(checkIn, checkOut);
        String scope = Base64.getUrlEncoder().withoutPadding().encodeToString(
                (west + "," + south + "," + east + "," + north + "," + zoom + "," + dates)
                        .getBytes(StandardCharsets.UTF_8));
        UUID after = decodeCursor(cursor, scope);
        double cellSize = Math.scalb(360.0, -zoom - 3);
        // Keep the number of grid cells bounded even when callers request country bounds at street zoom.
        while (Math.max(east - west, north - south) > 16 * cellSize) {
            cellSize *= 2;
        }
        var parameters = new ArrayList<Object>(List.of(cellSize, west, south, east, north));
        String availability = "";
        if (dates != null) {
            StayAdmission.requireBookable(dates);
            availability = " AND u.nightly_rate_grosz IS NOT NULL AND NOT " + ListingAvailability.BLOCK_EXISTS;
            parameters.add(dates.checkIn());
            parameters.add(dates.checkOut());
        }
        parameters.add(after);
        parameters.add(after);
        parameters.add(RESULT_LIMIT + 1);

        String json = jdbc.queryForObject("""
                WITH grid AS (SELECT ?::double precision AS step),
                matched AS (
                    SELECT listings.id, title, nightly_rate_grosz AS rate,
                           ST_X(public_location) AS longitude, ST_Y(public_location) AS latitude
                    FROM listings LEFT JOIN listing_units u ON u.listing_id = listings.id
                    WHERE status = 'PUBLISHED'
                      AND ST_Intersects(public_location, ST_MakeEnvelope(?, ?, ?, ?, 4326))
                """ + availability + """
                ), points AS (
                    SELECT matched.*, floor(longitude / step)::int AS x, floor(latitude / step)::int AS y
                    FROM matched CROSS JOIN grid
                ), cells AS (
                    SELECT x, y, count(*) AS count, avg(longitude) AS longitude, avg(latitude) AS latitude
                    FROM points GROUP BY x, y
                ), features AS (
                    SELECT points.id::text AS id, 'point' AS kind, points.longitude, points.latitude, 1::bigint AS count, points.title
                    FROM points JOIN cells USING (x, y) WHERE cells.count <= 4
                    UNION ALL
                    SELECT concat(x, ':', y) AS id, 'cluster', longitude, latitude, count, NULL::text
                    FROM cells WHERE count > 4
                ), cards AS (
                    SELECT * FROM matched WHERE (?::uuid IS NULL OR id > ?::uuid) ORDER BY id LIMIT ?
                )
                SELECT json_build_object(
                    'total', (SELECT count(*) FROM matched),
                    'cards', coalesce((SELECT json_agg(cards ORDER BY id) FROM cards), '[]'::json),
                    'features', coalesce((SELECT json_agg(features ORDER BY id) FROM features), '[]'::json)
                )::text
                """, String.class, parameters.toArray());
        var snapshot = JsonMapper.shared().readValue(json, Snapshot.class);
        boolean truncated = snapshot.cards().size() > RESULT_LIMIT;
        var cards = snapshot.cards().stream().limit(RESULT_LIMIT)
                .map(card -> new Listing(card.id(), card.title(), card.longitude(), card.latitude(),
                        dates == null ? null : StayPricing.Price.from(dates, "PLN", card.rate())))
                .toList();
        String nextCursor = truncated ? scope + "." + cards.getLast().id() : null;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new SearchResult(cards, truncated, snapshot.total(), snapshot.features(), nextCursor));
    }

    private static UUID decodeCursor(String cursor, String scope) {
        if (cursor == null) {
            return null;
        }
        String prefix = scope + ".";
        if (cursor.startsWith(prefix) && cursor.length() == prefix.length() + 36) {
            try {
                return UUID.fromString(cursor.substring(prefix.length()));
            } catch (IllegalArgumentException ignored) {
                // All invalid cursors receive the same response.
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cursor does not match this search");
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

    record SearchResult(List<Listing> listings, boolean truncated, long total, List<MapFeature> features,
                        String nextCursor) {}
    record Listing(UUID id, String title, double longitude, double latitude, StayPricing.Price price) {}
    record MapFeature(String id, String kind, double longitude, double latitude, long count, String title) {}
    record Snapshot(List<Card> cards, List<MapFeature> features, long total) {}
    record Card(UUID id, String title, double longitude, double latitude, Integer rate) {}
}
