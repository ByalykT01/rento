package pl.rento.booking;

import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile({"local-renter", "private-staging"})
@ConditionalOnProperty(name = "rento.provider.worker.enabled", havingValue = "true", matchIfMissing = true)
class RefundWorker {
    private final RefundWork work;
    private final List<RefundProvider> providers;

    RefundWorker(RefundWork work, List<RefundProvider> providers) {
        this.work = work;
        this.providers = providers;
    }

    @Scheduled(fixedDelay = 1000)
    void process() {
        for (var provider : providers) processOne(provider);
    }

    boolean processOne(RefundProvider provider) {
        var next = work.claim(provider);
        if (next.isEmpty()) return false;
        var claim = next.get();
        try {
            var order = provider.retrieve(claim.providerIntentId());
            if (!provider.account().equals(order.account()) || !claim.providerIntentId().equals(order.intentId())
                    || !claim.bookingId().equals(order.bookingId()) || !claim.currency().equals(order.currency())
                    || order.totalGrosz() != claim.totalGrosz() || order.state() != PaymentProvider.State.CAPTURED || order.capturedGrosz() != claim.totalGrosz()) {
                work.review(claim, "Captured order mismatch");
                return true;
            }
            var refunds = provider.refunds(claim.providerIntentId());
            if (refunds.size() > 1 || (!refunds.isEmpty() && !claim.externalId().equals(refunds.getFirst().externalId()))) {
                work.review(claim, "Unexpected provider refunds");
            } else if (!refunds.isEmpty()) {
                work.resolve(claim, refunds.getFirst());
            } else if (claim.submittedAt() == null && claim.providerRefundId() == null && work.markSubmitted(claim)) {
                var receipt = provider.submitRefund(claim.providerIntentId(), claim.externalId(), claim.totalGrosz(), claim.reason());
                work.submitted(claim, receipt);
            } else {
                work.retry(claim);
            }
        } catch (RefundProvider.SettlementDeferred deferred) {
            work.settlementDeferred(claim);
        } catch (RefundProvider.Rejected rejection) {
            work.review(claim, rejection.getMessage());
        } catch (RuntimeException unavailable) {
            work.retry(claim);
        }
        return true;
    }
}
