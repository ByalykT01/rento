package pl.rento.booking;

import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile({"local-renter", "private-staging"})
@ConditionalOnProperty(name = "rento.provider.worker.enabled", havingValue = "true", matchIfMissing = true)
class PaymentWorker {
    private final PaymentWork work;
    private final Optional<PaymentProvider> provider;

    PaymentWorker(PaymentWork work, Optional<PaymentProvider> provider) {
        this.work = work;
        this.provider = provider;
    }

    @Scheduled(fixedDelay = 1000)
    void process() {
        if (provider.isEmpty()) return;
        for (int i = 0; i < 10; i++) {
            if (!processOne(provider.get())) return;
        }
    }

    boolean processOne(PaymentProvider adapter) {
        var next = work.claim(adapter);
        if (next.isEmpty()) return false;
        var claim = next.get();
        PaymentProvider.Snapshot result;
        try {
            result = providerResult(adapter, claim);
        } catch (RuntimeException unavailable) {
            // The provider may have completed the operation. Retry with its original key.
            work.retry(claim);
            return true;
        }
        if (result != null) work.resolve(claim, result);
        return true;
    }

    private PaymentProvider.Snapshot providerResult(PaymentProvider adapter, PaymentWork.Claim claim) {
        if (claim.kind() == PaymentWork.Kind.CREATE) {
            if (!safeToRetry(adapter, claim)) return null;
            return adapter.create(claim.operationKey(), claim.bookingId(), claim.currency(), claim.totalGrosz());
        }
        var state = adapter.retrieve(claim.providerIntentId());
        if (!claim.matches(state)) {
            work.review(claim, "Provider result mismatch");
            return null;
        }
        if (claim.kind() == PaymentWork.Kind.CAPTURE && state.state() == PaymentProvider.State.AUTHORIZED) {
            if (!safeToRetry(adapter, claim)) return null;
            if (!work.captureAllowed(claim)) {
                work.review(claim, "Capture work has no protected inventory");
                return null;
            }
            return adapter.capture(claim.operationKey(), claim.providerIntentId(), claim.totalGrosz());
        }
        if (claim.kind() == PaymentWork.Kind.VOID && (state.state() == PaymentProvider.State.AUTHORIZED
                || state.state() == PaymentProvider.State.AWAITING_AUTHORIZATION)) {
            if (!safeToRetry(adapter, claim)) return null;
            return adapter.voidAuthorization(claim.operationKey(), claim.providerIntentId());
        }
        return state;
    }

    private boolean safeToRetry(PaymentProvider adapter, PaymentWork.Claim claim) {
        if (claim.checkedAt().isBefore(claim.firstClaimedAt().plus(adapter.safeRetryWindow()))) return true;
        work.review(claim, "Provider idempotency window elapsed");
        return false;
    }
}
