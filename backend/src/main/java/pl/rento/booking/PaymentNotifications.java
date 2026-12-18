package pl.rento.booking;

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
        int inserted = jdbc.sql("""
                INSERT INTO payment_events (provider, provider_account, event_id, provider_intent_id)
                VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING
                """).params(provider, account, eventId, intentId).update();
        if (inserted == 0) return;
        // An event is a hint to retrieve current provider state, including delayed and reordered events.
        jdbc.sql("""
                UPDATE payment_operations o SET next_run_at = clock_timestamp()
                FROM payment_attempts p
                WHERE p.booking_id = o.booking_id AND p.provider = ? AND p.provider_account = ?
                  AND p.provider_intent_id = ? AND o.completed_at IS NULL AND o.review_reason IS NULL
                """).params(provider, account, intentId).update();
    }
}
