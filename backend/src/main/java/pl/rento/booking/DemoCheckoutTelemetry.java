package pl.rento.booking;

import java.time.OffsetDateTime;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import jakarta.annotation.PreDestroy;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@Profile({"local-renter", "private-staging"})
class DemoCheckoutTelemetry {
    private final SdkTracerProvider provider;

    DemoCheckoutTelemetry(@Value("${OTEL_EXPORTER_OTLP_TRACES_ENDPOINT:}") String endpoint) {
        provider = endpoint.isBlank() ? null : SdkTracerProvider.builder()
                .setResource(Resource.create(Attributes.builder().put("service.name", "rento").build()))
                .addSpanProcessor(BatchSpanProcessor.builder(OtlpHttpSpanExporter.builder()
                        .setEndpoint(endpoint.strip())
                        .build()).build())
                .build();
    }

    private boolean enabled() {
        return provider != null;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void bookingConfirmed(Confirmation timing) {
        if (!enabled() || timing.acceptedAt() == null || timing.confirmedAt().isBefore(timing.acceptedAt())) return;
        var accepted = timing.acceptedAt().toInstant();
        var confirmed = timing.confirmedAt().toInstant();
        var span = provider.get("pl.rento.booking")
                .spanBuilder("booking.confirmation")
                .setNoParent()
                .setStartTimestamp(accepted)
                .startSpan();
        span.addEvent("demo_payment.accepted", accepted);
        span.addEvent("booking.confirmed", confirmed);
        span.end(confirmed);
    }

    @PreDestroy
    void close() {
        if (enabled()) provider.close();
    }

    record Confirmation(OffsetDateTime acceptedAt, OffsetDateTime confirmedAt) {}
}
