package pl.rento.discovery;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import pl.rento.inventory.ListingAvailability;
import pl.rento.inventory.StayPrice;
import tools.jackson.databind.json.JsonMapper;

@Repository
class ListingSearchQuery {
    private static final int RESULT_LIMIT = 100;
    private static final String DATED_PRICES = """
            CROSS JOIN LATERAL listing_stay_price(listings.id, :checkIn::date, :checkOut::date, u.nightly_rate_grosz) price
            """;
    private static final String AVAILABLE_STAY = """
            AND u.nightly_rate_grosz IS NOT NULL
            AND (:maxTotalGrosz::bigint IS NULL OR price.total_grosz <= :maxTotalGrosz)
            AND NOT %s
            """.formatted(ListingAvailability.BLOCK_EXISTS);

    // One snapshot for the whole viewport. Only look up photos for the bounded card page.
    private static final String SEARCH = """
            WITH grid AS (SELECT :step::double precision AS step),
            matched AS (
                SELECT listings.id, title, max_guests AS "maxGuests", %s
                       ST_X(public_location) AS longitude, ST_Y(public_location) AS latitude
                FROM listings LEFT JOIN listing_units u ON u.listing_id = listings.id
                %s
                WHERE status = 'PUBLISHED'
                  AND ST_Intersects(public_location, ST_MakeEnvelope(:west, :south, :east, :north, 4326))
                  AND (:minGuests::integer IS NULL OR max_guests >= :minGuests)
                  %s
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
            ), page AS (
                SELECT * FROM matched WHERE (:after::uuid IS NULL OR id > :after) ORDER BY id LIMIT :limit
            ), cards AS (
                SELECT page.*, (
                    SELECT json_build_object('id', p.id, 'width', p.width, 'height', p.height)
                    FROM listing_photos p
                    WHERE p.listing_id = page.id AND p.image_bytes IS NOT NULL
                    ORDER BY p.upload_order LIMIT 1
                ) AS "coverPhoto"
                FROM page
            )
            SELECT json_build_object(
                'total', (SELECT count(*) FROM matched),
                'cards', coalesce((SELECT json_agg(cards ORDER BY id) FROM cards), '[]'::json),
                'features', coalesce((SELECT json_agg(features ORDER BY id) FROM features), '[]'::json)
            )::text
            """;

    private final JdbcClient jdbc;

    ListingSearchQuery(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    SearchResult find(ListingSearch search, String cursor) {
        var dates = search.dates();
        var sql = dates == null ? SEARCH.formatted("", "", "")
                : SEARCH.formatted("price.total_grosz AS \"totalGrosz\", price.breakdown,", DATED_PRICES, AVAILABLE_STAY);
        var query = jdbc.sql(sql)
                .param("step", search.cellSize())
                .param("west", search.west()).param("south", search.south())
                .param("east", search.east()).param("north", search.north())
                .param("minGuests", search.minGuests())
                .param("after", search.after(cursor)).param("limit", RESULT_LIMIT + 1);
        if (dates != null) {
            query.param("checkIn", dates.checkIn()).param("checkOut", dates.checkOut())
                    .param("maxTotalGrosz", search.maxTotalGrosz());
        }

        var snapshot = JsonMapper.shared().readValue(query.query(String.class).single(), Snapshot.class);
        boolean truncated = snapshot.cards().size() > RESULT_LIMIT;
        var cards = snapshot.cards().stream().limit(RESULT_LIMIT)
                .map(card -> new Listing(card.id(), card.title(), card.longitude(), card.latitude(),
                        card.maxGuests(), card.coverPhoto(), dates == null ? null :
                                StayPrice.checked(dates, "PLN", card.totalGrosz(), card.breakdown())))
                .toList();
        return new SearchResult(cards, truncated, snapshot.total(), snapshot.features(),
                truncated ? search.cursor(cards.getLast().id()) : null);
    }

    record SearchResult(List<Listing> listings, boolean truncated, long total, List<MapFeature> features,
                        String nextCursor) {}
    record Listing(UUID id, String title, double longitude, double latitude, Integer maxGuests,
                   ListingPhoto coverPhoto, StayPrice price) {}
    record MapFeature(String id, String kind, double longitude, double latitude, long count, String title) {}
    private record Snapshot(List<Card> cards, List<MapFeature> features, long total) {}
    private record Card(UUID id, String title, double longitude, double latitude, Integer maxGuests,
                        ListingPhoto coverPhoto, Long totalGrosz, List<StayPrice.RatePeriod> breakdown) {}
}
