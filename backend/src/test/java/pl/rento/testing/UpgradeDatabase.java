package pl.rento.testing;

import java.sql.SQLException;
import java.util.UUID;
import java.util.function.Consumer;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import static org.assertj.core.api.Assertions.assertThat;

public final class UpgradeDatabase {
    private final DataSource dataSource;
    private final String schema = "upgrade_" + UUID.randomUUID().toString().replace("-", "");

    public UpgradeDatabase(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public void startingAt(String version, Consumer<JdbcClient> scenario) throws SQLException {
        try {
            var initial = flywayAt(version);
            initial.migrate();
            assertThat(initial.info().current().getVersion().getVersion()).isEqualTo(version);

            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                var db = JdbcClient.create(new SingleConnectionDataSource(connection, true));
                String originalSearchPath = db.sql("SELECT current_setting('search_path')").query(String.class).single();
                statement.execute("SET search_path TO " + schema + ", public");
                try {
                    scenario.accept(db);
                } finally {
                    db.sql("SELECT set_config('search_path', ?, false)").param(originalSearchPath).query(String.class).single();
                }
            }
        } finally {
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            }
        }
    }

    public void migrateTo(String version) {
        var target = flywayAt(version);
        target.migrate();
        assertThat(target.info().current().getVersion().getVersion()).isEqualTo(version);
    }

    public void migrateToLatest() {
        Flyway.configure().dataSource(dataSource).schemas(schema).load().migrate();
    }

    public String schema() {
        return schema;
    }

    private Flyway flywayAt(String version) {
        return Flyway.configure().dataSource(dataSource).schemas(schema).target(version).load();
    }

    public static UUID addPhoto(JdbcClient db, UUID listing, byte[] bytes) {
        UUID photo = UUID.randomUUID();
        db.sql("""
                INSERT INTO listing_photos (listing_id, id, source_digest, width, height, image_bytes)
                VALUES (?, ?, sha256(?::bytea), 1, 1, ?)
                """).params(listing, photo, bytes, bytes).update();
        return photo;
    }

    public static byte[] photoBytes(JdbcClient db, UUID listing, UUID photo) {
        return db.sql("SELECT image_bytes FROM listing_photos WHERE listing_id = ? AND id = ?")
                .params(listing, photo).query((row, index) -> row.getBytes(1)).single();
    }

    public static UUID addBooking(JdbcClient db, UUID listing, String renter, String status, int offset) {
        UUID quote = UUID.randomUUID();
        db.sql("""
                INSERT INTO reservation_holds (quote_id, renter, unit_id, check_in, check_out, currency,
                    nightly_rate_grosz, expires_at, booking_status, payment_accepted_at)
                VALUES (?, ?, ?, current_date + ?, current_date + ?, 'PLN', 25000,
                    statement_timestamp(), ?, statement_timestamp())
                """).params(quote, renter, listing, offset, offset + 2, status).update();
        db.sql("""
                INSERT INTO unit_calendar (id, unit_id, check_in, check_out, hold_id)
                SELECT ?, unit_id, check_in, check_out, quote_id FROM reservation_holds WHERE quote_id = ?
                """).params(UUID.randomUUID(), quote).update();
        return quote;
    }

    public static String bookingSnapshot(JdbcClient db, UUID booking) {
        return db.sql("""
                SELECT jsonb_build_array(to_jsonb(l), to_jsonb(u), to_jsonb(h) - 'checkout_mode', to_jsonb(c))::text
                FROM reservation_holds h
                JOIN listing_units u ON u.listing_id = h.unit_id
                JOIN listings l ON l.id = u.listing_id
                LEFT JOIN unit_calendar c ON c.hold_id = h.quote_id
                WHERE h.quote_id = ?
                """).param(booking).query(String.class).single();
    }
}
