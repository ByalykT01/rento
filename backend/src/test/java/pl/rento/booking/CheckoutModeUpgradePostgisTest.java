package pl.rento.booking;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.testng.AbstractTestNGSpringContextTests;
import org.testng.annotations.Test;
import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;
import pl.rento.testing.UpgradeDatabase;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.rento.testing.UpgradeDatabase.addBooking;
import static pl.rento.testing.UpgradeDatabase.bookingSnapshot;

@PostgisIntegration
public class CheckoutModeUpgradePostgisTest extends AbstractTestNGSpringContextTests {
    @Autowired DataSource dataSource;

    @Test(groups = {"integration", "regression"})
    public void upgradesPreserveBookingsPhotosAndPaymentRecovery() throws SQLException {
        var upgrade = new UpgradeDatabase(dataSource);
        upgrade.startingAt("16", db -> {
            var listing = ListingFixture.warsawStudio(25_000).insert(db, "PUBLISHED");
            var confirmed = addBooking(db, listing, "confirmed-renter", "CONFIRMED", 2);
            var pending = addBooking(db, listing, "pending-renter", "CAPTURE_PENDING", 7);
            var held = addBooking(db, listing, "held-renter", "HELD", 12);
            var cancelled = addBooking(db, listing, "cancelled-renter", "CANCELLED", 17);
            db.sql("DELETE FROM unit_calendar WHERE hold_id = ?").param(cancelled).update();
            var ids = List.of(confirmed, pending, held, cancelled);
            var before = ids.stream().map(id -> bookingSnapshot(db, id)).toList();

            upgrade.migrateTo("17");
            assertThat(ids.stream().map(id -> bookingSnapshot(db, id)).toList()).isEqualTo(before);
            assertThat(db.sql("SELECT count(*) FROM listing_photos").query(Long.class).single()).isZero();
            byte[] bytes = {1, 2, 3};
            UUID photo = UpgradeDatabase.addPhoto(db, listing, bytes);

            upgrade.migrateTo("25");
            assertThat(ids.stream().map(id -> bookingSnapshot(db, id)).toList()).isEqualTo(before);
            assertThat(db.sql("SELECT checkout_mode FROM reservation_holds")
                    .query(String.class).list()).containsOnly("DEMO").hasSize(4);

            seedLegacyPayments(db, held, pending, confirmed);
            verifyPaymentRepairs(upgrade, db, held, pending);

            upgrade.migrateTo("29");
            assertThat(db.sql("SELECT count(*) FROM payment_refunds").query(Long.class).single()).isZero();
            assertThat(ids.stream().map(id -> bookingSnapshot(db, id)).toList()).isEqualTo(before);
            verifyRefundUpgrade(upgrade, db, confirmed, held);

            assertThat(db.sql("""
                    SELECT column_default IS NULL FROM information_schema.columns
                    WHERE table_schema = ? AND table_name = 'reservation_holds' AND column_name = 'checkout_mode'
                    """).param(upgrade.schema()).query(Boolean.class).single()).isTrue();
            assertThat(UpgradeDatabase.photoBytes(db, listing, photo)).containsExactly(bytes);
        });
    }

    private void seedLegacyPayments(JdbcClient db, UUID held, UUID pending, UUID confirmed) {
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
    }

    private void verifyPaymentRepairs(UpgradeDatabase upgrade, JdbcClient db, UUID held, UUID pending) {
        upgrade.migrateTo("26");
        assertThat(db.sql("SELECT review_reason IS NULL FROM payment_operations WHERE booking_id = ?")
                .param(held).query(Boolean.class).single()).isTrue();
        db.sql("UPDATE payment_operations SET review_reason = 'Provider retry limit reached', consecutive_failures = 20 WHERE booking_id = ?")
                .param(held).update();
        upgrade.migrateTo("27");
        assertThat(db.sql("SELECT review_reason IS NULL AND consecutive_failures = 0 FROM payment_operations WHERE booking_id = ?")
                .param(held).query(Boolean.class).single()).isTrue();
        assertThat(db.sql("SELECT checkout_url IS NULL FROM payment_attempts WHERE booking_id = ?")
                .param(pending).query(Boolean.class).single()).isTrue();
    }

    private void verifyRefundUpgrade(UpgradeDatabase upgrade, JdbcClient db, UUID confirmed, UUID held) {
        db.sql("""
                INSERT INTO payment_refunds (booking_id, external_id, provider, provider_account, provider_intent_id,
                    currency, total_grosz, provider_refund_id, failures)
                VALUES (?, ?, 'payu', 'pos', 'captured-order', 'PLN', 50000, 'existing-refund', 2)
                """).params(confirmed, UUID.randomUUID()).update();
        upgrade.migrateToLatest();
        assertThat(db.sql("SELECT capture_hint FROM payment_events WHERE booking_id = ?")
                .param(held).query(Boolean.class).single()).isFalse();
        assertThat(db.sql("""
                SELECT submitted_at IS NOT NULL AND reconciliation_started_at = created_at
                    AND attempts = 2 AND reason = 'Booking cancellation' AND purpose = 'CANCELLATION'
                FROM payment_refunds WHERE booking_id = ?
                """).param(confirmed).query(Boolean.class).single()).isTrue();
        assertThat(db.sql("SELECT status FROM payment_attempts WHERE booking_id = ?")
                .param(confirmed).query(String.class).single()).isEqualTo("CAPTURED");
    }

}
