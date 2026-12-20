package pl.rento.booking;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile({"local-renter", "private-staging"})
class RefundWork {
    private final JdbcClient jdbc;

    RefundWork(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Transactional
    public Optional<Claim> claim(RefundProvider provider) {
        return jdbc.sql("""
                WITH due AS (
                    SELECT booking_id FROM payment_refunds
                    WHERE provider = ? AND provider_account = ? AND status = 'PENDING'
                      AND coalesce(lease_until, next_run_at) <= clock_timestamp()
                    ORDER BY next_run_at LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE payment_refunds r SET claim_token = ?, lease_until = clock_timestamp() + interval '30 seconds', next_run_at = clock_timestamp() + interval '30 seconds'
                FROM due WHERE r.booking_id = due.booking_id
                RETURNING r.booking_id, r.external_id, r.provider_intent_id, r.currency, r.total_grosz,
                    r.provider_refund_id, r.claim_token, r.submitted_at
                """).params(provider.name(), provider.account(), UUID.randomUUID()).query(Claim.class).optional();
    }

    // Commit before the external write. A subsequent worker may only retrieve.
    boolean markSubmitted(Claim claim) {
        return jdbc.sql("""
                UPDATE payment_refunds SET submitted_at = clock_timestamp()
                WHERE booking_id = ? AND claim_token = ? AND lease_until > clock_timestamp()
                  AND status = 'PENDING' AND submitted_at IS NULL
                """).params(claim.bookingId(), claim.claimToken()).update() == 1;
    }

    void resolve(Claim claim, RefundProvider.Refund refund) {
        if (!claim.externalId().equals(refund.externalId()) || !claim.currency().equals(refund.currency())
                || claim.totalGrosz() != refund.totalGrosz() || refund.id() == null || refund.id().isBlank()
                || (claim.providerRefundId() != null && !claim.providerRefundId().equals(refund.id()))) {
            review(claim, "Refund identity or amount mismatch");
            return;
        }
        if (refund.state() == RefundProvider.RefundState.CANCELED) {
            review(claim, "Provider canceled refund");
            return;
        }
        boolean finalised = refund.state() == RefundProvider.RefundState.FINALIZED;
        jdbc.sql("""
                UPDATE payment_refunds SET provider_refund_id = ?, status = ?,
                    finalized_at = CASE WHEN ? THEN clock_timestamp() END,
                    next_run_at = least(next_run_at, clock_timestamp() + interval '10 seconds'), failures = 0,
                    claim_token = NULL, lease_until = NULL
                WHERE booking_id = ? AND claim_token = ? AND lease_until > clock_timestamp() AND status = 'PENDING'
                """).params(refund.id(), finalised ? "REFUNDED" : "PENDING", finalised,
                claim.bookingId(), claim.claimToken()).update();
    }

    void retry(Claim claim) {
        jdbc.sql("""
                UPDATE payment_refunds SET failures = failures + 1,
                    status = CASE WHEN failures >= 19 THEN 'REVIEW' ELSE 'PENDING' END,
                    review_reason = CASE WHEN failures >= 19 THEN 'Refund retrieval limit reached' END,
                    next_run_at = least(next_run_at, clock_timestamp() + interval '10 seconds'),
                    claim_token = NULL, lease_until = NULL
                WHERE booking_id = ? AND claim_token = ? AND lease_until > clock_timestamp() AND status = 'PENDING'
                """).params(claim.bookingId(), claim.claimToken()).update();
    }

    void review(Claim claim, String reason) {
        jdbc.sql("""
                UPDATE payment_refunds SET status = 'REVIEW', review_reason = ?, claim_token = NULL, lease_until = NULL
                WHERE booking_id = ? AND claim_token = ? AND lease_until > clock_timestamp() AND status = 'PENDING'
                """).params(reason, claim.bookingId(), claim.claimToken()).update();
    }

    record Claim(UUID bookingId, UUID externalId, String providerIntentId, String currency, long totalGrosz,
                 String providerRefundId, UUID claimToken, OffsetDateTime submittedAt) {}
}
