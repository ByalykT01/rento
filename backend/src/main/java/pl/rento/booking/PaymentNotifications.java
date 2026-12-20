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

    PaymentNotifications(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // Only call after authenticating the provider notification.
    @Transactional
    public void receive(String provider, String account, String eventId, String intentId) {
        receive(provider, account, eventId, intentId, null);
    }

    @Transactional
    public void receive(String provider, String account, String eventId, String intentId, UUID bookingId) {
        int inserted = jdbc.sql("""
                INSERT INTO payment_events (provider, provider_account, event_id, provider_intent_id, booking_id)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """).params(provider, account, eventId, intentId, bookingId).update();
        if (inserted == 0) return;
        // An event is a hint to retrieve current provider state, including delayed and reordered events.
        jdbc.sql("""
                UPDATE payment_operations o SET next_run_at = clock_timestamp(), review_reason = NULL,
                    consecutive_failures = CASE WHEN o.review_reason IS NULL THEN o.consecutive_failures ELSE 0 END
                FROM payment_attempts p
                WHERE p.booking_id = o.booking_id AND p.provider = ? AND p.provider_account = ?
                  AND (p.provider_intent_id = ? OR (p.provider_intent_id IS NULL AND p.booking_id = ?))
                  AND o.completed_at IS NULL AND (o.review_reason IS NULL OR
                      (o.kind = 'CREATE' AND o.review_reason IN (?, ?)))
                """).params(provider, account, intentId, bookingId, PaymentWork.RETRY_WINDOW_ELAPSED, PaymentWork.RETRY_LIMIT).update();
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
}
