package pl.rento.booking;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import pl.rento.booking.PaymentWork.Claim;
import pl.rento.booking.PaymentWork.Hold;
import pl.rento.booking.PaymentWork.Kind;
import pl.rento.booking.PaymentWork.LockedPayment;

@Repository
@Profile({"local-renter", "private-staging"})
class PaymentWorkRepository {
    private final JdbcClient jdbc;

    PaymentWorkRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Claim> claim(PaymentProvider provider) {
        return jdbc.sql("""
                WITH due AS (
                    SELECT o.booking_id, o.kind
                    FROM payment_operations o JOIN payment_attempts p USING (booking_id)
                    WHERE o.completed_at IS NULL AND o.review_reason IS NULL
                      AND coalesce(o.lease_until, o.next_run_at) <= statement_timestamp()
                      AND p.provider = ? AND p.provider_account = ?
                    ORDER BY coalesce(o.lease_until, o.next_run_at), o.booking_id, o.kind
                    LIMIT 1 FOR UPDATE OF o SKIP LOCKED
                )
                UPDATE payment_operations o SET claim_token = ?, lease_until = clock_timestamp() + interval '30 seconds',
                    -- While leased, next_run_at records any notification arriving during the call.
                    next_run_at = clock_timestamp() + interval '30 seconds',
                    first_claimed_at = coalesce(o.first_claimed_at, clock_timestamp()), claim_count = o.claim_count + 1
                FROM due, payment_attempts p
                WHERE o.booking_id = due.booking_id AND o.kind = due.kind AND p.booking_id = o.booking_id
                RETURNING o.booking_id, o.kind, o.claim_token, o.first_claimed_at,
                    p.provider_account, p.provider_intent_id, p.currency, p.total_grosz, p.customer_ip, p.provider
                """).params(provider.name(), provider.account(), UUID.randomUUID()).query(Claim.class).optional();
    }

    Optional<LockedPayment> lockForResolution(Claim claim) {
        // Lock in order: listing, hold, attempt, operation. Keep the locks through resolution.
        UUID id = claim.bookingId();
        String publication = jdbc.sql("""
                SELECT l.status FROM reservation_holds h JOIN listings l ON l.id = h.unit_id
                WHERE h.quote_id = ? FOR UPDATE OF l
                """).param(id).query(String.class).single();
        var hold = jdbc.sql("""
                SELECT booking_status, checkout_mode, check_in, expires_at, currency,
                       nightly_rate_grosz::bigint * (check_out - check_in) AS total_grosz
                FROM reservation_holds WHERE quote_id = ? FOR UPDATE
                """).param(id).query(Hold.class).single();
        String intent = jdbc.sql("SELECT coalesce(provider_intent_id, '') FROM payment_attempts WHERE booking_id = ? FOR UPDATE")
                .param(id).query(String.class).single();
        var lease = jdbc.sql("""
                SELECT lease_until FROM payment_operations
                WHERE booking_id = ? AND kind = ? AND claim_token = ?
                  AND completed_at IS NULL AND review_reason IS NULL FOR UPDATE
                """).params(id, claim.kind().name(), claim.claimToken()).query(OffsetDateTime.class).optional();
        if (lease.isEmpty()) return Optional.empty();

        boolean calendar = jdbc.sql("SELECT EXISTS (SELECT 1 FROM unit_calendar WHERE hold_id = ?)")
                .param(id).query(Boolean.class).single();
        // Evaluate both deadlines after any lock wait, including the operation lock.
        var now = jdbc.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single();
        if (!lease.get().isAfter(now)) return Optional.empty();
        return Optional.of(new LockedPayment(hold, publication, intent, calendar, now));
    }

    void recordCreatedOrder(UUID id, PaymentProvider.Snapshot snapshot) {
        jdbc.sql("UPDATE payment_attempts SET provider_intent_id = ?, checkout_url = ?, customer_ip = NULL WHERE booking_id = ?")
                .params(snapshot.intentId(), snapshot.checkoutUrl(), id).update();
    }

    void clearCheckoutUrl(UUID id) {
        jdbc.sql("UPDATE payment_attempts SET checkout_url = NULL WHERE booking_id = ?").param(id).update();
    }

    void acceptAuthorization(UUID id, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE reservation_holds SET booking_status = 'CAPTURE_PENDING', payment_accepted_at = ?
                WHERE quote_id = ?
                """).params(now, id).update();
        setStatus(id, PaymentAttempts.Status.CAPTURE_PENDING);
    }

    void confirmBooking(UUID id) {
        jdbc.sql("UPDATE reservation_holds SET booking_status = 'CONFIRMED' WHERE quote_id = ?")
                .param(id).update();
        setStatus(id, PaymentAttempts.Status.CAPTURED);
    }

    void recordCaptureAndRefund(Claim claim, String intentId) {
        UUID id = claim.bookingId();
        // Keep verified capture evidence and the refund obligation in the same transaction.
        jdbc.sql("""
                UPDATE payment_attempts SET provider_intent_id = ?, status = 'CAPTURED',
                    checkout_url = NULL, customer_ip = NULL WHERE booking_id = ?
                """).params(intentId, id).update();
        jdbc.sql("""
                INSERT INTO payment_refunds (booking_id, external_id, provider, provider_account,
                    provider_intent_id, currency, total_grosz, purpose, reason)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'FAILED_BOOKING', 'Booking could not be fulfilled')
                """).params(id, UUID.randomUUID(), claim.provider(), claim.providerAccount(),
                intentId, claim.currency(), claim.totalGrosz()).update();
    }

    void completeAll(UUID id) {
        jdbc.sql("""
                UPDATE payment_operations SET completed_at = clock_timestamp(), claim_token = NULL, lease_until = NULL
                WHERE booking_id = ? AND completed_at IS NULL
                """).param(id).update();
    }

    void releaseFailedBooking(UUID id) {
        jdbc.sql("UPDATE reservation_holds SET booking_status = 'PAYMENT_FAILED' WHERE quote_id = ?").param(id).update();
        jdbc.sql("DELETE FROM unit_calendar WHERE hold_id = ?").param(id).update();
    }

    void enqueueLateCapture(UUID id) {
        jdbc.sql("""
                INSERT INTO payment_operations (booking_id, kind)
                SELECT p.booking_id, 'RECONCILE' FROM payment_attempts p JOIN reservation_holds h ON h.quote_id = p.booking_id
                WHERE p.booking_id = ? AND h.checkout_mode = 'PROVIDER' AND h.booking_status = 'PAYMENT_FAILED'
                  AND p.provider_intent_id IS NOT NULL AND p.status <> 'CAPTURED'
                  AND EXISTS (SELECT 1 FROM payment_events e WHERE e.booking_id = p.booking_id
                      AND e.provider = p.provider AND e.provider_account = p.provider_account
                      AND e.provider_intent_id = p.provider_intent_id AND e.capture_hint)
                  AND NOT EXISTS (SELECT 1 FROM payment_refunds WHERE booking_id = p.booking_id)
                ON CONFLICT DO NOTHING
                """).param(id).update();
    }

    void setStatus(UUID id, PaymentAttempts.Status status) {
        jdbc.sql("""
                UPDATE payment_attempts SET status = ?,
                    checkout_url = CASE WHEN ? = 'AWAITING_AUTHORIZATION' THEN checkout_url ELSE NULL END
                WHERE booking_id = ?
                """).params(status.name(), status.name(), id).update();
    }

    void advance(Claim claim, Kind next) {
        complete(claim);
        jdbc.sql("INSERT INTO payment_operations (booking_id, kind) VALUES (?, ?)")
                .params(claim.bookingId(), next.name()).update();
    }

    void complete(Claim claim) {
        jdbc.sql("""
                UPDATE payment_operations SET completed_at = clock_timestamp(), claim_token = NULL, lease_until = NULL
                WHERE booking_id = ? AND kind = ? AND claim_token = ?
                """).params(claim.bookingId(), claim.kind().name(), claim.claimToken()).update();
    }

    List<String> notifiedIntents(Claim claim) {
        return jdbc.sql("""
                SELECT DISTINCT provider_intent_id FROM payment_events
                WHERE provider = ? AND provider_account = ? AND booking_id = ?
                """).params(claim.provider(), claim.providerAccount(), claim.bookingId()).query(String.class).list();
    }

    boolean withinRetryWindow(Claim claim, Duration safeWindow) {
        return jdbc.sql("SELECT clock_timestamp() < ?")
                .param(claim.firstClaimedAt().plus(safeWindow)).query(Boolean.class).single();
    }

    boolean captureAllowed(Claim claim) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM reservation_holds h
                    JOIN unit_calendar c ON c.hold_id = h.quote_id
                    JOIN payment_operations o ON o.booking_id = h.quote_id
                    WHERE h.quote_id = ? AND h.checkout_mode = 'PROVIDER'
                      AND h.booking_status = 'CAPTURE_PENDING' AND o.kind = 'CAPTURE'
                      AND o.claim_token = ? AND o.lease_until > clock_timestamp()
                )
                """).params(claim.bookingId(), claim.claimToken()).query(Boolean.class).single();
    }

    void retry(Claim claim) {
        jdbc.sql("""
                UPDATE payment_operations SET claim_token = NULL, lease_until = NULL, consecutive_failures = 0,
                    next_run_at = least(next_run_at, clock_timestamp() + make_interval(secs => least(30, claim_count)))
                WHERE booking_id = ? AND kind = ? AND claim_token = ? AND lease_until > clock_timestamp()
                """).params(claim.bookingId(), claim.kind().name(), claim.claimToken()).update();
    }

    void recordProviderFailure(Claim claim, int maxFailures, String reason) {
        jdbc.sql("""
                UPDATE payment_operations SET claim_token = NULL, lease_until = NULL,
                    consecutive_failures = consecutive_failures + 1,
                    review_reason = CASE WHEN consecutive_failures + 1 >= ?
                        THEN ? ELSE NULL END,
                    next_run_at = least(next_run_at, clock_timestamp() + make_interval(secs => least(30, claim_count)))
                WHERE booking_id = ? AND kind = ? AND claim_token = ? AND lease_until > clock_timestamp()
                """).params(maxFailures, reason, claim.bookingId(), claim.kind().name(), claim.claimToken()).update();
    }

    boolean lockActiveClaim(Claim claim) {
        return jdbc.sql("""
                SELECT 1 FROM payment_operations
                WHERE booking_id = ? AND kind = ? AND claim_token = ?
                  AND lease_until > clock_timestamp() FOR UPDATE
                """).params(claim.bookingId(), claim.kind().name(), claim.claimToken()).query(Integer.class).optional().isPresent();
    }

    void review(Claim claim, String reason) {
        jdbc.sql("""
                UPDATE payment_operations SET review_reason = ?, claim_token = NULL, lease_until = NULL
                WHERE booking_id = ? AND kind = ? AND claim_token = ? AND lease_until > clock_timestamp()
                """).params(reason, claim.bookingId(), claim.kind().name(), claim.claimToken()).update();
    }

}
