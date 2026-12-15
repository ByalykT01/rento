package pl.rento.discovery;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.server.ResponseStatusException;

import pl.rento.owner.ListingPublicationChanged;

@Service
class OverviewTiles {
    // The map replaces the visible source every 20 seconds, leaving ten seconds of headroom.
    private static final long ORIGIN_LIFETIME = Duration.ofSeconds(30).toNanos();
    private static final int SCHEMA_VERSION = 1;

    private final JdbcTemplate jdbc;
    private final AtomicLong generation = new AtomicLong();
    private final Cache<Key, Tile> tiles = Caffeine.newBuilder()
            .maximumWeight(4L * 1024 * 1024)
            .weigher((Key key, Tile tile) -> tile.bytes().length + 128)
            .expireAfter(Expiry.creating((Key key, Tile tile) ->
                    Duration.ofNanos(Math.max(0, tile.expiresAt() - System.nanoTime()))))
            .build();

    OverviewTiles(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    byte[] read(int z, int x, int y) {
        for (int attempt = 0; attempt < 2; attempt++) {
            var key = new Key(SCHEMA_VERSION, generation.get(), z, x, y);
            var tile = tiles.get(key, this::render);
            if (key.generation() == generation.get() && tile.expiresAt() - System.nanoTime() > 0) {
                return tile.bytes();
            }
            tiles.asMap().remove(key, tile);
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Overview tile changed during rendering");
    }

    @TransactionalEventListener
    void publicationChanged(ListingPublicationChanged event) {
        generation.incrementAndGet();
        // Old generations age out within 30 seconds. New reads can only see the current generation.
    }

    private Tile render(Key key) {
        long expiresAt = System.nanoTime() + ORIGIN_LIFETIME;
        // A 512-unit buffer covers one entire cell beyond each tile edge. Both neighboring
        // tiles therefore aggregate the same complete cells before clipping their geometry.
        byte[] bytes = jdbc.queryForObject("""
                WITH args AS (SELECT ?::int AS z, ?::int AS x, ?::int AS y),
                bounds AS (
                    SELECT z, ST_TileEnvelope(z, x, y) AS tile,
                           ST_Transform(ST_Intersection(ST_TileEnvelope(z, x, y, margin => 0.125),
                               ST_TileEnvelope(0, 0, 0)), 4326) AS candidate_bounds,
                           ST_XMin(ST_TileEnvelope(0, 0, 0)) AS origin,
                           (ST_XMax(ST_TileEnvelope(0, 0, 0)) - ST_XMin(ST_TileEnvelope(0, 0, 0)))
                               / (8 * power(2, z)) AS step
                    FROM args
                ), candidates AS (
                    SELECT ST_Transform(public_location, 3857) AS geom, origin, step
                    FROM listings CROSS JOIN bounds
                    WHERE status = 'PUBLISHED' AND ST_Intersects(public_location, candidate_bounds)
                ), points AS (
                    SELECT ST_X(geom) AS x, ST_Y(geom) AS y,
                           floor((ST_X(geom) - origin) / step)::int AS cell_x,
                           floor((ST_Y(geom) - origin) / step)::int AS cell_y
                    FROM candidates
                ), cells AS (
                    SELECT cell_x, cell_y, count(*) AS count,
                           ST_SetSRID(ST_MakePoint(avg(x), avg(y)), 3857) AS center
                    FROM points GROUP BY cell_x, cell_y
                ), encoded AS (
                    SELECT concat(z, ':', cell_x, ':', cell_y) AS cell_id, count,
                           ST_AsMVTGeom(center, tile, 4096, 512) AS geom
                    FROM cells CROSS JOIN bounds ORDER BY cell_x, cell_y
                )
                SELECT ST_AsMVT(encoded, 'rentals') FROM encoded
                """, byte[].class, key.z(), key.x(), key.y());
        return new Tile(bytes, expiresAt);
    }

    private record Key(int version, long generation, int z, int x, int y) {}
    private record Tile(byte[] bytes, long expiresAt) {}
}
