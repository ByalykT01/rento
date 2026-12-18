package pl.rento.booking;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
@Profile({"local-renter", "private-staging"})
class PendingPaymentMetrics implements MeterBinder {
    private final JdbcClient jdbc;

    PendingPaymentMetrics(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("rento.payment.pending.oldest", this, PendingPaymentMetrics::oldestAgeSeconds)
                .baseUnit("seconds")
                .description("Age of the oldest accepted demo payment awaiting confirmation")
                .register(registry);
        Gauge.builder("rento.payment.pending.missing.timestamps", this, PendingPaymentMetrics::missingTimestamps)
                .description("Pending demo payments without an acceptance timestamp")
                .register(registry);
    }

    private double oldestAgeSeconds() {
        return jdbc.sql("""
                SELECT greatest(0, extract(epoch FROM statement_timestamp() - min(payment_accepted_at)))
                FROM reservation_holds WHERE checkout_mode = 'DEMO' AND booking_status = 'CAPTURE_PENDING'
                """).query(Double.class).single();
    }

    private long missingTimestamps() {
        return jdbc.sql("""
                SELECT count(*) FROM reservation_holds
                WHERE checkout_mode = 'DEMO' AND booking_status = 'CAPTURE_PENDING' AND payment_accepted_at IS NULL
                """).query(Long.class).single();
    }
}
