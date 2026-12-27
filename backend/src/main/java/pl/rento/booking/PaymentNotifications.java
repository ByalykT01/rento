package pl.rento.booking;

import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile({"local-renter", "private-staging"})
class PaymentNotifications {
    private final JdbcClient jdbc;
    private final PaymentWorkRepository operations;

    PaymentNotifications(JdbcClient jdbc, PaymentWorkRepository operations) {
        this.operations = operations;
        this.jdbc = jdbc;
    }

    // Only call after authenticating the provider notification.
    @Transactional
    public void receive(String provider, String account, String eventId, String intentId) {
        receive(new OrderNotification(provider, account, eventId, intentId, null, false));
    }

    @Transactional
    public void receiveOrder(PayuWebhookVerifier.Notice notice) {
        receive(new OrderNotification("payu", notice.account(), notice.eventId(), notice.intentId(),
                notice.bookingId(), notice.captureHint()));
    }

    private void receive(OrderNotification notice) {
        if (notice.bookingId() != null) {
            // Serialize notification evidence with payment resolution and operator reconciliation.
            jdbc.sql("SELECT quote_id FROM reservation_holds WHERE quote_id = ? FOR UPDATE")
                    .param(notice.bookingId()).query(UUID.class).optional();
        }
        int changed = jdbc.sql("""
                INSERT INTO payment_events (provider, provider_account, event_id, provider_intent_id, booking_id, capture_hint)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (provider, provider_account, event_id) DO UPDATE
                SET capture_hint = TRUE, booking_id = EXCLUDED.booking_id
                WHERE EXCLUDED.capture_hint AND NOT payment_events.capture_hint
                  AND payment_events.provider_intent_id = EXCLUDED.provider_intent_id
                  AND (payment_events.booking_id IS NULL OR payment_events.booking_id = EXCLUDED.booking_id)
                """).params(notice.provider(), notice.account(), notice.eventId(), notice.intentId(),
                        notice.bookingId(), notice.captureHint()).update();
        if (changed == 0) return;
        // An event is a hint to retrieve current provider state, including delayed and reordered events.
        jdbc.sql("""
                UPDATE payment_operations o SET next_run_at = clock_timestamp(), review_reason = NULL,
                    consecutive_failures = CASE WHEN o.review_reason IS NULL THEN o.consecutive_failures ELSE 0 END
                FROM payment_attempts p
                WHERE p.booking_id = o.booking_id AND p.provider = ? AND p.provider_account = ?
                  AND (p.provider_intent_id = ? OR (p.provider_intent_id IS NULL AND p.booking_id = ?))
                  AND o.completed_at IS NULL AND (o.review_reason IS NULL OR
                      (o.kind = 'CREATE' AND o.review_reason IN (?, ?)))
                """).params(notice.provider(), notice.account(), notice.intentId(), notice.bookingId(),
                        PaymentWork.RETRY_WINDOW_ELAPSED, PaymentWork.RETRY_LIMIT).update();
        if (notice.captureHint() && notice.bookingId() != null) {
            operations.enqueueLateCapture(notice.bookingId());
        }
    }
    @Transactional
    public void receiveRefund(PayuWebhookVerifier.Notice notice) {
        int inserted = jdbc.sql("""
                INSERT INTO payment_events (provider, provider_account, event_id, provider_intent_id, booking_id)
                SELECT provider, provider_account, ?, provider_intent_id, booking_id FROM payment_refunds
                WHERE provider = 'payu' AND provider_account = ? AND provider_intent_id = ?
                  AND booking_id = ? AND external_id = ? ON CONFLICT DO NOTHING
                """).params(notice.eventId(), notice.account(), notice.intentId(), notice.bookingId(), notice.refundId()).update();
        if (inserted == 0) return;
        jdbc.sql("""
                UPDATE payment_refunds SET next_run_at = clock_timestamp()
                WHERE booking_id = ? AND external_id = ? AND status = 'PENDING'
                """).params(notice.bookingId(), notice.refundId()).update();
    }

    private record OrderNotification(String provider, String account, String eventId, String intentId,
                                     UUID bookingId, boolean captureHint) {}
}
