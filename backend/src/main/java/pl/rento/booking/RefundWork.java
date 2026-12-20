package pl.rento.booking;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile({"local-renter", "private-staging"})
class RefundWork {
    private static final String CURRENT_CLAIM = """
            WHERE booking_id = ? AND claim_token = ? AND lease_until > clock_timestamp() AND status = 'PENDING'
            """;
    private final JdbcClient jdbc;
    private final long deadlineSeconds;

    RefundWork(JdbcClient jdbc, @Value("${rento.provider.refund.deadline-seconds:86400}") long deadlineSeconds) {
        if (deadlineSeconds <= 0) throw new IllegalArgumentException("Positive refund deadline required");
        this.jdbc = jdbc;
        this.deadlineSeconds = deadlineSeconds;
    }

    @Transactional
    public Optional<Claim> claim(RefundProvider provider) {
        // Expired reconciliation must escalate even when workers repeatedly die holding leases.
        jdbc.sql("""
                WITH expired AS (
                    SELECT booking_id FROM payment_refunds
                    WHERE provider = ? AND provider_account = ? AND status = 'PENDING'
                      AND (lease_until IS NULL OR lease_until <= clock_timestamp())
                      AND reconciliation_started_at + make_interval(secs => ?) <= clock_timestamp()
                    ORDER BY reconciliation_started_at LIMIT 25 FOR UPDATE SKIP LOCKED
                )
                UPDATE payment_refunds r SET status = 'REVIEW', review_reason = 'Refund reconciliation deadline elapsed',
                    claim_token = NULL, lease_until = NULL
                FROM expired WHERE r.booking_id = expired.booking_id
                """).params(provider.name(), provider.account(), deadlineSeconds).update();
        return jdbc.sql("""
                WITH due AS (
                    SELECT booking_id FROM payment_refunds
                    WHERE provider = ? AND provider_account = ? AND status = 'PENDING'
                      AND coalesce(lease_until, next_run_at) <= clock_timestamp()
                      AND reconciliation_started_at + make_interval(secs => ?) > clock_timestamp()
                    ORDER BY coalesce(lease_until, next_run_at) LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE payment_refunds r SET claim_token = ?, lease_until = clock_timestamp() + interval '30 seconds',
                    next_run_at = clock_timestamp() + interval '60 seconds', attempts = attempts + 1
                FROM due WHERE r.booking_id = due.booking_id
                RETURNING r.booking_id, r.external_id, r.provider_intent_id, r.currency, r.total_grosz,
                    r.provider_refund_id, r.claim_token, r.submitted_at, r.reason
                """).params(provider.name(), provider.account(), deadlineSeconds, UUID.randomUUID()).query(Claim.class).optional();
    }

    // Commit before the external write, and start a fresh reconciliation failure budget.
    boolean markSubmitted(Claim claim) {
        return jdbc.sql("""
                UPDATE payment_refunds SET submitted_at = clock_timestamp(), failures = 0
                """ + CURRENT_CLAIM + """
                  AND submitted_at IS NULL AND provider_refund_id IS NULL
                  AND reconciliation_started_at + make_interval(secs => ?) > clock_timestamp()
                """).params(claim.bookingId(), claim.claimToken(), deadlineSeconds).update() == 1;
    }

    private boolean matches(Claim claim, RefundProvider.Refund refund) {
        return claim.externalId().equals(refund.externalId()) && claim.currency().equals(refund.currency())
                && claim.totalGrosz() == refund.totalGrosz() && refund.id() != null && !refund.id().isBlank()
                && (claim.providerRefundId() == null || claim.providerRefundId().equals(refund.id()));
    }

    void submitted(Claim claim, RefundProvider.Refund refund) {
        if (!matches(claim, refund)) {
            review(claim, "Refund submission identity or amount mismatch");
            return;
        }
        // The POST acknowledgment establishes identity. Only authenticated retrieval settles the obligation.
        recordObservation(claim, refund, false);
    }

    void resolve(Claim claim, RefundProvider.Refund refund) {
        if (!matches(claim, refund)) {
            review(claim, "Refund identity or amount mismatch");
            return;
        }
        recordObservation(claim, refund, refund.state() == RefundProvider.RefundState.FINALIZED);
    }

    private void recordObservation(Claim claim, RefundProvider.Refund refund, boolean finalized) {
        boolean canceled = refund.state() == RefundProvider.RefundState.CANCELED;
        String status = finalized ? "REFUNDED" : canceled ? "REVIEW" : "PENDING";
        jdbc.sql("""
                UPDATE payment_refunds SET provider_refund_id = ?, status = ?,
                    submitted_at = coalesce(submitted_at, clock_timestamp()),
                    finalized_at = CASE WHEN ? THEN clock_timestamp() END,
                    review_reason = ?, next_run_at = least(next_run_at, clock_timestamp() + interval '30 seconds'),
                    failures = 0, claim_token = NULL, lease_until = NULL
                """ + CURRENT_CLAIM).params(refund.id(), status, finalized, canceled ? "Provider canceled refund" : null,
                claim.bookingId(), claim.claimToken()).update();
    }

    void retry(Claim claim) {
        jdbc.sql("""
                UPDATE payment_refunds SET failures = failures + 1,
                    status = CASE WHEN failures >= 19 THEN 'REVIEW' ELSE 'PENDING' END,
                    review_reason = CASE WHEN failures >= 19 THEN 'Refund retrieval limit reached' END,
                    next_run_at = least(next_run_at, clock_timestamp() + make_interval(secs => least(60, 10 * (failures + 1)))),
                    claim_token = NULL, lease_until = NULL
                """ + CURRENT_CLAIM).params(claim.bookingId(), claim.claimToken()).update();
    }

    void settlementDeferred(Claim claim) {
        // An explicit settlement rejection confirms this request was not accepted.
        // Keep the durable marker on every ambiguous outcome.
        jdbc.sql("""
                UPDATE payment_refunds SET submitted_at = NULL,
                    next_run_at = least(next_run_at, clock_timestamp() + interval '60 seconds'),
                    claim_token = NULL, lease_until = NULL
                """ + CURRENT_CLAIM + " AND provider_refund_id IS NULL"
                ).params(claim.bookingId(), claim.claimToken()).update();
    }

    void review(Claim claim, String reason) {
        jdbc.sql("""
                UPDATE payment_refunds SET status = 'REVIEW', review_reason = ?, claim_token = NULL, lease_until = NULL
                """ + CURRENT_CLAIM).params(reason, claim.bookingId(), claim.claimToken()).update();
    }

    record Claim(UUID bookingId, UUID externalId, String providerIntentId, String currency, long totalGrosz,
                 String providerRefundId, UUID claimToken, OffsetDateTime submittedAt, String reason) {}
}
