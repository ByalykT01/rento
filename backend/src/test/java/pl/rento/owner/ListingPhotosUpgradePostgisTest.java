package pl.rento.owner;

import java.sql.SQLException;
import java.util.UUID;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.testng.AbstractTestNGSpringContextTests;
import org.testng.annotations.Test;
import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;

import static org.assertj.core.api.Assertions.assertThat;

@PostgisIntegration
public class ListingPhotosUpgradePostgisTest extends AbstractTestNGSpringContextTests {
    @Autowired DataSource dataSource;

    @Test(groups = {"integration", "regression"})
    public void v17AddsPhotosToExistingListingsAndPreservesBookings() throws SQLException {
        String schema = "photo_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        try {
            var v16 = flywayAt(schema, "16");
            v16.migrate();
            assertThat(v16.info().current().getVersion().getVersion()).isEqualTo("16");

            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                var db = JdbcClient.create(new SingleConnectionDataSource(connection, true));
                String originalSearchPath = db.sql("SELECT current_setting('search_path')").query(String.class).single();
                statement.execute("SET search_path TO " + schema + ", public");
                try {
                    var listing = ListingFixture.warsawStudio(25_000).insert(db, "PUBLISHED");
                    var confirmed = addBooking(db, listing, "confirmed-renter", "CONFIRMED", 2);
                    var pending = addBooking(db, listing, "pending-renter", "CAPTURE_PENDING", 7);
                    var confirmedBefore = bookingSnapshot(db, confirmed);
                    var pendingBefore = bookingSnapshot(db, pending);
                    assertThat(db.sql("SELECT to_regclass(?) IS NULL").param(schema + ".listing_photos")
                            .query(Boolean.class).single()).isTrue();

                    var v17 = flywayAt(schema, "17");
                    assertThat(v17.migrate().migrationsExecuted).isEqualTo(1);
                    assertThat(v17.info().current().getVersion().getVersion()).isEqualTo("17");
                    assertThat(bookingSnapshot(db, confirmed)).isEqualTo(confirmedBefore);
                    assertThat(bookingSnapshot(db, pending)).isEqualTo(pendingBefore);
                    assertThat(db.sql("SELECT count(*) FROM listing_photos").query(Long.class).single()).isZero();

                    UUID photo = UUID.randomUUID();
                    byte[] bytes = {1, 2, 3};
                    db.sql("""
                            INSERT INTO listing_photos (listing_id, id, source_digest, width, height, image_bytes)
                            VALUES (?, ?, sha256(?::bytea), 1, 1, ?)
                            """).params(listing, photo, bytes, bytes).update();
                    assertThat(db.sql("SELECT image_bytes FROM listing_photos WHERE listing_id = ? AND id = ?")
                            .params(listing, photo).query((row, index) -> row.getBytes(1)).single())
                            .containsExactly(bytes);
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

    private Flyway flywayAt(String schema, String version) {
        return Flyway.configure().dataSource(dataSource).schemas(schema).target(version).load();
    }

    private static UUID addBooking(JdbcClient db, UUID listing, String renter, String status, int offset) {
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

    private static String bookingSnapshot(JdbcClient db, UUID booking) {
        return db.sql("""
                SELECT jsonb_build_array(to_jsonb(l), to_jsonb(u), to_jsonb(h), to_jsonb(c))::text
                FROM reservation_holds h
                JOIN listing_units u ON u.listing_id = h.unit_id
                JOIN listings l ON l.id = u.listing_id
                JOIN unit_calendar c ON c.hold_id = h.quote_id
                WHERE h.quote_id = ?
                """).param(booking).query(String.class).single();
    }
}
