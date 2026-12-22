package pl.rento.booking;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import pl.rento.inventory.StayAdmission;

@Service
@Profile({"local-renter", "private-staging"})
class PaymentWork {
    // Persisted recovery reason. Existing rows use this value.
    static final String RETRY_WINDOW_ELAPSED = "Provider idempotency window elapsed";
    static final String RETRY_LIMIT = "Provider retry limit reached";
    private static final int MAX_CONSECUTIVE_FAILURES = 20;
    private final JdbcClient jdbc;

    PaymentWork(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Optional<Claim> claim(PaymentProvider provider) {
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

    @Transactional
    public void resolve(Claim claim, PaymentProvider.Snapshot snapshot, boolean hostedCheckout, boolean canRefund) {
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
        if (lease.isEmpty()) return;

        boolean calendar = jdbc.sql("SELECT EXISTS (SELECT 1 FROM unit_calendar WHERE hold_id = ?)")
                .param(id).query(Boolean.class).single();
        // Evaluate both deadlines after any lock wait, including the operation lock.
        var now = jdbc.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single();
        if (!lease.get().isAfter(now)) return;

        if (hold.checkoutMode() != CheckoutMode.PROVIDER || !claim.matches(snapshot)
                || claim.totalGrosz() != hold.totalGrosz() || !claim.currency().equals(hold.currency())
                || (!intent.isEmpty() && !intent.equals(snapshot.intentId()))) {
            review(claim, "Provider result or checkout mode mismatch");
            return;
        }

        if (claim.kind() == Kind.RECONCILE && intent.isEmpty()
                && !notifiedIntents(claim).equals(List.of(snapshot.intentId()))) {
            review(claim, "Reconciliation requires one authenticated order reference");
            return;
        }

        boolean exceptionalCapture = snapshot.state() == PaymentProvider.State.CAPTURED
                && ("HELD".equals(hold.bookingStatus())
                    || ("CAPTURE_PENDING".equals(hold.bookingStatus()) && !calendar)
                    || "PAYMENT_FAILED".equals(hold.bookingStatus()));
        if (exceptionalCapture && canRefund) {
            compensateCapture(claim, snapshot);
            return;
        }

        boolean eligible = hold.bookingStatus().equals("HELD") && calendar && "PUBLISHED".equals(publication)
                && hold.expiresAt().isAfter(now) && !hold.checkIn().isBefore(StayAdmission.propertyDay(now.toInstant()));

        switch (claim.kind()) {
            case CREATE, CHECK -> {
                if (claim.kind() == Kind.CREATE) {
                    jdbc.sql("UPDATE payment_attempts SET provider_intent_id = ?, checkout_url = ?, customer_ip = NULL WHERE booking_id = ?")
                            .params(snapshot.intentId(), snapshot.checkoutUrl(), id).update();
                }
                if (!"HELD".equals(hold.bookingStatus())) {
                    review(claim, "Authorization work has no unpaid hold");
                } else {
                    // An unpaid recovered order without its original hosted URL cannot be resumed.
                    boolean canContinue = eligible && !(claim.kind() == Kind.CREATE && hostedCheckout
                            && snapshot.state() == PaymentProvider.State.AWAITING_AUTHORIZATION && snapshot.checkoutUrl() == null);
                    checkAuthorization(claim, snapshot.state(), canContinue, now);
                }
            }
            case CAPTURE -> resolveCapture(claim, snapshot.state(), hold.bookingStatus(), calendar);
            case VOID -> resolveVoid(claim, snapshot.state(), hold.bookingStatus());
            case RECONCILE -> review(claim, "No verified exceptional capture");
        }
    }

    private void compensateCapture(Claim claim, PaymentProvider.Snapshot snapshot) {
        UUID id = claim.bookingId();
        // Keep verified capture evidence and the refund obligation in the same transaction.
        jdbc.sql("""
                UPDATE payment_attempts SET provider_intent_id = ?, status = 'CAPTURED',
                    checkout_url = NULL, customer_ip = NULL WHERE booking_id = ?
                """).params(snapshot.intentId(), id).update();
        jdbc.sql("""
                INSERT INTO payment_refunds (booking_id, external_id, provider, provider_account,
                    provider_intent_id, currency, total_grosz, purpose, reason)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'FAILED_BOOKING', 'Booking could not be fulfilled')
                """).params(id, UUID.randomUUID(), claim.provider(), claim.providerAccount(),
                snapshot.intentId(), claim.currency(), claim.totalGrosz()).update();
        releaseFailedBooking(id);
        jdbc.sql("""
                UPDATE payment_operations SET completed_at = clock_timestamp(), claim_token = NULL, lease_until = NULL
                WHERE booking_id = ? AND completed_at IS NULL
                """).param(id).update();
    }

    private void checkAuthorization(Claim claim, PaymentProvider.State state, boolean eligible, OffsetDateTime now) {
        UUID id = claim.bookingId();
        switch (state) {
            case CAPTURED -> review(claim, "Capture without accepted authorization");
            case FAILED, VOIDED -> fail(claim, PaymentAttempts.Status.FAILED);
            case AUTHORIZED, AWAITING_AUTHORIZATION -> {
                if (!eligible) {
                    jdbc.sql("UPDATE payment_attempts SET checkout_url = NULL WHERE booking_id = ?").param(id).update();
                    complete(claim);
                    enqueue(id, Kind.VOID);
                } else if (state == PaymentProvider.State.AUTHORIZED) {
                    jdbc.sql("""
                            UPDATE reservation_holds SET booking_status = 'CAPTURE_PENDING', payment_accepted_at = ?
                            WHERE quote_id = ?
                            """).params(now, id).update();
                    setStatus(id, PaymentAttempts.Status.CAPTURE_PENDING);
                    complete(claim);
                    enqueue(id, Kind.CAPTURE);
                } else if (claim.kind() == Kind.CREATE) {
                    setStatus(id, PaymentAttempts.Status.AWAITING_AUTHORIZATION);
                    complete(claim);
                    enqueue(id, Kind.CHECK);
                } else {
                    retry(claim);
                }
            }
        }
    }

    private void resolveCapture(Claim claim, PaymentProvider.State state, String bookingStatus, boolean calendar) {
        if (!"CAPTURE_PENDING".equals(bookingStatus)) {
            review(claim, "Capture work has no accepted booking");
            return;
        }
        switch (state) {
            case CAPTURED -> {
                if (!calendar) {
                    review(claim, "Captured payment has no matching calendar row");
                    return;
                }
                jdbc.sql("UPDATE reservation_holds SET booking_status = 'CONFIRMED' WHERE quote_id = ?")
                        .param(claim.bookingId()).update();
                setStatus(claim.bookingId(), PaymentAttempts.Status.CAPTURED);
                complete(claim);
            }
            case FAILED, VOIDED -> fail(claim, PaymentAttempts.Status.FAILED);
            case AWAITING_AUTHORIZATION, AUTHORIZED -> retry(claim);
        }
    }

    private void resolveVoid(Claim claim, PaymentProvider.State state, String bookingStatus) {
        if (!"HELD".equals(bookingStatus) || state == PaymentProvider.State.CAPTURED) {
            review(claim, "Cannot void a captured or accepted booking");
            return;
        }
        if (state == PaymentProvider.State.VOIDED || state == PaymentProvider.State.FAILED) {
            fail(claim, PaymentAttempts.Status.EXPIRED);
        } else {
            retry(claim);
        }
    }

    private void fail(Claim claim, PaymentAttempts.Status status) {
        UUID id = claim.bookingId();
        releaseFailedBooking(id);
        setStatus(id, status);
        complete(claim);
        enqueueLateCapture(jdbc, id);
    }

    private void releaseFailedBooking(UUID id) {
        jdbc.sql("UPDATE reservation_holds SET booking_status = 'PAYMENT_FAILED' WHERE quote_id = ?").param(id).update();
        jdbc.sql("DELETE FROM unit_calendar WHERE hold_id = ?").param(id).update();
    }

    static void enqueueLateCapture(JdbcClient jdbc, UUID id) {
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

    private void setStatus(UUID id, PaymentAttempts.Status status) {
        jdbc.sql("""
                UPDATE payment_attempts SET status = ?,
                    checkout_url = CASE WHEN ? = 'AWAITING_AUTHORIZATION' THEN checkout_url ELSE NULL END
                WHERE booking_id = ?
                """).params(status.name(), status.name(), id).update();
    }

    private void enqueue(UUID id, Kind kind) {
        jdbc.sql("INSERT INTO payment_operations (booking_id, kind) VALUES (?, ?)")
                .params(id, kind.name()).update();
    }

    private void complete(Claim claim) {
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

    @Transactional
    public void retryProviderFailure(Claim claim, boolean retrievedByNotification) {
        if (claim.kind() == Kind.CREATE && !retrievedByNotification && resumeIfNotified(claim)) return;
        String reason = retrievedByNotification ? "Order retrieval retry limit reached" : RETRY_LIMIT;
        jdbc.sql("""
                UPDATE payment_operations SET claim_token = NULL, lease_until = NULL,
                    consecutive_failures = consecutive_failures + 1,
                    review_reason = CASE WHEN consecutive_failures + 1 >= ?
                        THEN ? ELSE NULL END,
                    next_run_at = least(next_run_at, clock_timestamp() + make_interval(secs => least(30, claim_count)))
                WHERE booking_id = ? AND kind = ? AND claim_token = ? AND lease_until > clock_timestamp()
                """).params(MAX_CONSECUTIVE_FAILURES, reason, claim.bookingId(), claim.kind().name(), claim.claimToken()).update();
    }

    @Transactional
    public void reviewExpiredRetryWindow(Claim claim) {
        if (claim.kind() == Kind.CREATE && resumeIfNotified(claim)) return;
        review(claim, RETRY_WINDOW_ELAPSED);
    }

    private boolean resumeIfNotified(Claim claim) {
        // Serialize with the notification's operation update. Read events in a separate
        // statement so a notification committed during the lock wait is visible.
        var locked = jdbc.sql("""
                SELECT 1 FROM payment_operations
                WHERE booking_id = ? AND kind = ? AND claim_token = ?
                  AND lease_until > clock_timestamp() FOR UPDATE
                """).params(claim.bookingId(), claim.kind().name(), claim.claimToken()).query(Integer.class).optional();
        if (locked.isEmpty()) return true;
        if (notifiedIntents(claim).isEmpty()) return false;
        retry(claim);
        return true;
    }

    void review(Claim claim, String reason) {
        jdbc.sql("""
                UPDATE payment_operations SET review_reason = ?, claim_token = NULL, lease_until = NULL
                WHERE booking_id = ? AND kind = ? AND claim_token = ? AND lease_until > clock_timestamp()
                """).params(reason, claim.bookingId(), claim.kind().name(), claim.claimToken()).update();
    }

    enum Kind { CREATE, CHECK, CAPTURE, VOID, RECONCILE }

    record Claim(UUID bookingId, Kind kind, UUID claimToken, OffsetDateTime firstClaimedAt,
                 String providerAccount, String providerIntentId, String currency,
                 long totalGrosz, String customerIp, String provider) {
        String operationKey() {
            return bookingId + ":" + kind;
        }

        boolean matches(PaymentProvider.Snapshot result) {
            return result != null && providerAccount.equals(result.account())
                    && bookingId.equals(result.bookingId()) && currency.equals(result.currency())
                    && totalGrosz == result.totalGrosz() && result.intentId() != null && !result.intentId().isBlank()
                    && (providerIntentId == null || providerIntentId.equals(result.intentId()))
                    && result.state() != null
                    && result.capturedGrosz() == (result.state() == PaymentProvider.State.CAPTURED ? totalGrosz : 0);
        }
    }

    private record Hold(String bookingStatus, CheckoutMode checkoutMode, LocalDate checkIn, OffsetDateTime expiresAt, String currency, long totalGrosz) {}
}
