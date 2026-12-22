package pl.rento.booking;

import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile({"local-renter", "private-staging"})
@ConditionalOnProperty(name = "rento.provider.worker.enabled", havingValue = "true", matchIfMissing = true)
class PaymentWorker {
    private final PaymentWork work;
    private final List<PaymentProvider> providers;

    PaymentWorker(PaymentWork work, List<PaymentProvider> providers) {
        this.work = work;
        this.providers = providers;
    }

    @Scheduled(fixedDelay = 1000)
    void process() {
        for (var provider : providers) {
            for (int i = 0; i < 10; i++) {
                if (!processOne(provider)) break;
            }
        }
    }

    boolean processOne(PaymentProvider adapter) {
        var next = work.claim(adapter);
        if (next.isEmpty()) return false;
        var claim = next.get();
        boolean needsOrderReference = claim.kind() == PaymentWork.Kind.CREATE
                || (claim.kind() == PaymentWork.Kind.RECONCILE && claim.providerIntentId() == null);
        var known = needsOrderReference ? work.notifiedIntents(claim) : List.<String>of();
        PaymentProvider.Snapshot result;
        try {
            result = providerResult(adapter, claim, known);
        } catch (RuntimeException unavailable) {
            // The provider may have completed the operation. Retry with its original key.
            work.retryProviderFailure(claim, !known.isEmpty());
            return true;
        }
        if (result != null) work.resolve(claim, result, adapter.hostedCheckout(), adapter instanceof RefundProvider);
        return true;
    }

    private PaymentProvider.Snapshot providerResult(PaymentProvider adapter, PaymentWork.Claim claim, List<String> known) {
        if (claim.kind() == PaymentWork.Kind.CREATE) {
            if (known.size() > 1) {
                work.review(claim, "Conflicting provider order references");
                return null;
            }
            if (!known.isEmpty()) return adapter.retrieve(known.getFirst());
            if (!safeToRetry(adapter, claim)) return null;
            return adapter.create(new PaymentProvider.CreateRequest(claim.operationKey(), claim.bookingId(),
                    claim.currency(), claim.totalGrosz(), claim.customerIp()));
        }
        if (claim.kind() == PaymentWork.Kind.RECONCILE && claim.providerIntentId() == null) {
            if (known.size() != 1) {
                work.review(claim, "Reconciliation requires one authenticated order reference");
                return null;
            }
            return adapter.retrieve(known.getFirst());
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
        if (work.withinRetryWindow(claim, adapter.safeRetryWindow())) return true;
        work.reviewExpiredRetryWindow(claim);
        return false;
    }
}
