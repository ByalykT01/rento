package pl.rento.booking;

import java.sql.SQLException;
import java.util.List;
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
public class CheckoutModeUpgradePostgisTest extends AbstractTestNGSpringContextTests {
    @Autowired DataSource dataSource;

    @Test(groups = {"integration", "regression"})
    public void v18BackfillsExistingBookingsAndPreservesCalendarAndPhotos() throws SQLException {
        String schema = "checkout_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        try {
            var v17 = flywayAt(schema, "17");
            v17.migrate();
            assertThat(v17.info().current().getVersion().getVersion()).isEqualTo("17");

            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                var db = JdbcClient.create(new SingleConnectionDataSource(connection, true));
                String originalSearchPath = db.sql("SELECT current_setting('search_path')").query(String.class).single();
                statement.execute("SET search_path TO " + schema + ", public");
                try {
                    var listing = ListingFixture.warsawStudio(25_000).insert(db, "PUBLISHED");
                    var confirmed = addBooking(db, listing, "confirmed-renter", "CONFIRMED", 2);
                    var pending = addBooking(db, listing, "pending-renter", "CAPTURE_PENDING", 7);
                    var held = addBooking(db, listing, "held-renter", "HELD", 12);
                    var cancelled = addBooking(db, listing, "cancelled-renter", "CANCELLED", 17);
                    db.sql("DELETE FROM unit_calendar WHERE hold_id = ?").param(cancelled).update();
                    var ids = List.of(confirmed, pending, held, cancelled);
                    var before = ids.stream().map(id -> bookingSnapshot(db, id)).toList();
                    UUID photo = UUID.randomUUID();
                    byte[] bytes = {1, 2, 3};
                    db.sql("""
                            INSERT INTO listing_photos (listing_id, id, source_digest, width, height, image_bytes)
                            VALUES (?, ?, sha256(?::bytea), 1, 1, ?)
                            """).params(listing, photo, bytes, bytes).update();

                    var v18 = flywayAt(schema, "18");
                    assertThat(v18.migrate().migrationsExecuted).isEqualTo(1);
                    assertThat(v18.info().current().getVersion().getVersion()).isEqualTo("18");
                    assertThat(ids.stream().map(id -> bookingSnapshot(db, id)).toList()).isEqualTo(before);
                    assertThat(db.sql("SELECT checkout_mode FROM reservation_holds")
                            .query(String.class).list()).containsOnly("DEMO").hasSize(4);
                    var latest = flywayAt(schema, "25");
                    assertThat(latest.migrate().migrationsExecuted).isEqualTo(7);
                    db.sql("""
                            INSERT INTO payment_attempts (booking_id, provider, provider_account, currency, total_grosz, status, checkout_url)
                            VALUES (?, 'payu', 'pos', 'PLN', 50000, 'CREATING', NULL),
                                   (?, 'payu', 'pos', 'PLN', 50000, 'AWAITING_AUTHORIZATION', 'https://secure.snd.payu.com/pay/old')
                            """).params(held, pending).update();
                    db.sql("""
                            INSERT INTO payment_operations (booking_id, kind, review_reason)
                            VALUES (?, 'CREATE', 'Provider idempotency window elapsed'), (?, 'VOID', NULL)
                            """).params(held, pending).update();
                    db.sql("""
                            INSERT INTO payment_events (provider, provider_account, event_id, provider_intent_id, booking_id)
                            VALUES ('payu', 'pos', 'notice', 'order', ?)
                            """).param(held).update();
                    db.sql("""
                            INSERT INTO payment_attempts (booking_id, provider, provider_account, provider_intent_id,
                                currency, total_grosz, status)
                            VALUES (?, 'payu', 'pos', 'captured-order', 'PLN', 50000, 'CAPTURED')
                            """).param(confirmed).update();
                    db.sql("UPDATE reservation_holds SET checkout_mode = 'PROVIDER' WHERE quote_id = ?").param(confirmed).update();
                    var repaired = flywayAt(schema, "26");
                    assertThat(repaired.migrate().migrationsExecuted).isEqualTo(1);
                    assertThat(db.sql("SELECT review_reason IS NULL FROM payment_operations WHERE booking_id = ?")
                            .param(held).query(Boolean.class).single()).isTrue();
                    db.sql("UPDATE payment_operations SET review_reason = 'Provider retry limit reached', consecutive_failures = 20 WHERE booking_id = ?")
                            .param(held).update();
                    assertThat(flywayAt(schema, "27").migrate().migrationsExecuted).isEqualTo(1);
                    assertThat(db.sql("SELECT review_reason IS NULL AND consecutive_failures = 0 FROM payment_operations WHERE booking_id = ?")
                            .param(held).query(Boolean.class).single()).isTrue();
                    assertThat(db.sql("SELECT checkout_url IS NULL FROM payment_attempts WHERE booking_id = ?")
                            .param(pending).query(Boolean.class).single()).isTrue();
                    assertThat(flywayAt(schema, "29").migrate().migrationsExecuted).isEqualTo(2);
                    assertThat(db.sql("SELECT count(*) FROM payment_refunds").query(Long.class).single()).isZero();
                    assertThat(ids.stream().map(id -> bookingSnapshot(db, id)).toList()).isEqualTo(before);
                    db.sql("""
                            INSERT INTO payment_refunds (booking_id, external_id, provider, provider_account, provider_intent_id,
                                currency, total_grosz, provider_refund_id, failures)
                            VALUES (?, ?, 'payu', 'pos', 'captured-order', 'PLN', 50000, 'existing-refund', 2)
                            """).params(confirmed, UUID.randomUUID()).update();
                    assertThat(flywayAt(schema, "30").migrate().migrationsExecuted).isEqualTo(1);
                    assertThat(flywayAt(schema, "31").migrate().migrationsExecuted).isEqualTo(1);
                    assertThat(db.sql("SELECT capture_hint FROM payment_events WHERE booking_id = ?")
                            .param(held).query(Boolean.class).single()).isFalse();
                    assertThat(db.sql("""
                            SELECT submitted_at IS NOT NULL AND reconciliation_started_at = created_at
                                AND attempts = 2 AND reason = 'Booking cancellation' AND purpose = 'CANCELLATION'
                            FROM payment_refunds WHERE booking_id = ?
                            """).param(confirmed).query(Boolean.class).single()).isTrue();
                    assertThat(db.sql("SELECT status FROM payment_attempts WHERE booking_id = ?")
                            .param(confirmed).query(String.class).single()).isEqualTo("CAPTURED");
                    assertThat(db.sql("""
                            SELECT column_default IS NULL FROM information_schema.columns
                            WHERE table_schema = ? AND table_name = 'reservation_holds' AND column_name = 'checkout_mode'
                            """).param(schema).query(Boolean.class).single()).isTrue();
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
                SELECT jsonb_build_array(to_jsonb(l), to_jsonb(u), to_jsonb(h) - 'checkout_mode', to_jsonb(c))::text
                FROM reservation_holds h
                JOIN listing_units u ON u.listing_id = h.unit_id
                JOIN listings l ON l.id = u.listing_id
                LEFT JOIN unit_calendar c ON c.hold_id = h.quote_id
                WHERE h.quote_id = ?
                """).param(booking).query(String.class).single();
    }
}
