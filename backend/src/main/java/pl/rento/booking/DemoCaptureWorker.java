package pl.rento.booking;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile({"local-renter", "private-staging"})
@ConditionalOnProperty(name = "rento.demo.capture.enabled", havingValue = "true", matchIfMissing = true)
class DemoCaptureWorker {
    private final BookingService checkout;

    DemoCaptureWorker(BookingService checkout) {
        this.checkout = checkout;
    }

    @Scheduled(fixedDelay = 1000)
    void capture() {
        checkout.captureAuthorizedPayments();
    }
}
