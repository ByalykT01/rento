package pl.rento.booking;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
@Profile({"local-renter", "private-staging"})
class ProviderPaymentMetrics implements MeterBinder {
    private final JdbcClient jdbc;

    ProviderPaymentMetrics(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("rento.provider.work.outstanding", this, ProviderPaymentMetrics::outstanding)
                .description("Unfinished provider payment operations")
                .register(registry);
        Gauge.builder("rento.provider.work.oldest", this, ProviderPaymentMetrics::oldestAge)
                .baseUnit("seconds").description("Age of the oldest provider operation requiring processing")
                .register(registry);
        Gauge.builder("rento.provider.work.review", this, ProviderPaymentMetrics::review)
                .description("Provider operations awaiting manual reconciliation")
                .register(registry);
        Gauge.builder("rento.refund.pending", this, m -> m.refundCount("PENDING")).register(registry);
        Gauge.builder("rento.refund.review", this, m -> m.refundCount("REVIEW")).register(registry);
        Gauge.builder("rento.refund.oldest", this, ProviderPaymentMetrics::oldestRefund)
                .baseUnit("seconds").register(registry);
    }

    private long refundCount(String status) {
        return jdbc.sql("SELECT count(*) FROM payment_refunds WHERE status = ?").param(status).query(Long.class).single();
    }

    private double oldestRefund() {
        return jdbc.sql("""
                SELECT coalesce(extract(epoch FROM clock_timestamp() - min(created_at)), 0)
                FROM payment_refunds WHERE status = 'PENDING'
                """).query(Double.class).single();
    }

    private long outstanding() {
        return jdbc.sql("SELECT count(*) FROM payment_operations WHERE completed_at IS NULL").query(Long.class).single();
    }

    private double oldestAge() {
        // Waiting for a renter to authorize within the hold deadline is normal.
        return jdbc.sql("""
                SELECT greatest(0, extract(epoch FROM clock_timestamp() - min(
                    CASE WHEN o.kind = 'CHECK' THEN greatest(o.created_at, h.expires_at) ELSE o.created_at END)))
                FROM payment_operations o JOIN reservation_holds h ON h.quote_id = o.booking_id
                WHERE o.completed_at IS NULL AND (o.kind <> 'CHECK' OR h.expires_at <= clock_timestamp())
                """).query(Double.class).single();
    }

    private long review() {
        return jdbc.sql("""
                SELECT count(*) FROM payment_operations WHERE completed_at IS NULL AND review_reason IS NOT NULL
                """).query(Long.class).single();
    }
}
