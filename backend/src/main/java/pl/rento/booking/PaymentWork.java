package pl.rento.booking;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import pl.rento.inventory.StayAdmission;

@Service
@Profile({"local-renter", "private-staging"})
class PaymentWork {
    // Notification recovery matches these persisted reasons exactly.
    static final String RETRY_WINDOW_ELAPSED = "Provider idempotency window elapsed";
    static final String RETRY_LIMIT = "Provider retry limit reached";
    private static final int MAX_CONSECUTIVE_FAILURES = 20;
    private final PaymentWorkRepository repository;

    PaymentWork(PaymentWorkRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public Optional<Claim> claim(PaymentProvider provider) {
        return repository.claim(provider);
    }

    @Transactional
    public void resolve(Claim claim, PaymentProvider.Snapshot snapshot, boolean hostedCheckout, boolean canRefund) {
        var locked = repository.lockForResolution(claim);
        if (locked.isEmpty()) return;
        var payment = locked.get();
        var hold = payment.hold();
        String intent = payment.intent();

        if (hold.checkoutMode() != CheckoutMode.PROVIDER || !claim.matches(snapshot)
                || claim.totalGrosz() != hold.totalGrosz() || !claim.currency().equals(hold.currency())
                || (!intent.isEmpty() && !intent.equals(snapshot.intentId()))) {
            review(claim, "Provider result or checkout mode mismatch");
            return;
        }

        if (claim.kind() == Kind.RECONCILE && intent.isEmpty()
                && !notifiedIntents(claim).equals(List.of(snapshot.intentId()))) {
            review(claim, "Reconciliation requires one authenticated order reference");
            return;
        }

        if (canRefund && snapshot.state() == PaymentProvider.State.CAPTURED && payment.requiresRefund()) {
            repository.recordCaptureAndRefund(claim, snapshot.intentId());
            repository.releaseFailedBooking(claim.bookingId());
            repository.completeAll(claim.bookingId());
            return;
        }

        switch (claim.kind()) {
            case CREATE, CHECK -> {
                if (claim.kind() == Kind.CREATE) {
                    repository.recordCreatedOrder(claim.bookingId(), snapshot);
                }
                if (!"HELD".equals(hold.bookingStatus())) {
                    review(claim, "Authorization work has no unpaid hold");
                } else {
                    // An unpaid recovered order without its original hosted URL cannot be resumed.
                    boolean canContinue = payment.eligibleForAuthorization() && !(claim.kind() == Kind.CREATE && hostedCheckout
                            && snapshot.state() == PaymentProvider.State.AWAITING_AUTHORIZATION && snapshot.checkoutUrl() == null);
                    checkAuthorization(claim, snapshot.state(), canContinue, payment.now());
                }
            }
            case CAPTURE -> resolveCapture(claim, snapshot.state(), hold.bookingStatus(), payment.calendarReserved());
            case VOID -> resolveVoid(claim, snapshot.state(), hold.bookingStatus());
            case RECONCILE -> review(claim, "No verified exceptional capture");
        }
    }

    private void checkAuthorization(Claim claim, PaymentProvider.State state, boolean eligible, OffsetDateTime now) {
        UUID id = claim.bookingId();
        switch (state) {
            case CAPTURED -> review(claim, "Capture without accepted authorization");
            case FAILED, VOIDED -> fail(claim, PaymentAttempts.Status.FAILED);
            case AUTHORIZED, AWAITING_AUTHORIZATION -> {
                if (!eligible) {
                    repository.clearCheckoutUrl(id);
                    repository.advance(claim, Kind.VOID);
                } else if (state == PaymentProvider.State.AUTHORIZED) {
                    repository.acceptAuthorization(id, now);
                    repository.advance(claim, Kind.CAPTURE);
                } else if (claim.kind() == Kind.CREATE) {
                    repository.setStatus(id, PaymentAttempts.Status.AWAITING_AUTHORIZATION);
                    repository.advance(claim, Kind.CHECK);
                } else {
                    repository.retry(claim);
                }
            }
        }
    }

    private void resolveCapture(Claim claim, PaymentProvider.State state, String bookingStatus, boolean calendar) {
        if (!"CAPTURE_PENDING".equals(bookingStatus)) {
            review(claim, "Capture work has no accepted booking");
            return;
        }
        switch (state) {
            case CAPTURED -> {
                if (!calendar) {
                    review(claim, "Captured payment has no matching calendar row");
                    return;
                }
                repository.confirmBooking(claim.bookingId());
                repository.complete(claim);
            }
            case FAILED, VOIDED -> fail(claim, PaymentAttempts.Status.FAILED);
            case AWAITING_AUTHORIZATION, AUTHORIZED -> repository.retry(claim);
        }
    }

    private void resolveVoid(Claim claim, PaymentProvider.State state, String bookingStatus) {
        if (!"HELD".equals(bookingStatus) || state == PaymentProvider.State.CAPTURED) {
            review(claim, "Cannot void a captured or accepted booking");
            return;
        }
        if (state == PaymentProvider.State.VOIDED || state == PaymentProvider.State.FAILED) {
            fail(claim, PaymentAttempts.Status.EXPIRED);
        } else {
            repository.retry(claim);
        }
    }

    private void fail(Claim claim, PaymentAttempts.Status status) {
        UUID id = claim.bookingId();
        repository.releaseFailedBooking(id);
        repository.setStatus(id, status);
        repository.complete(claim);
        repository.enqueueLateCapture(id);
    }

    List<String> notifiedIntents(Claim claim) {
        return repository.notifiedIntents(claim);
    }

    boolean withinRetryWindow(Claim claim, Duration safeWindow) {
        return repository.withinRetryWindow(claim, safeWindow);
    }

    boolean captureAllowed(Claim claim) {
        return repository.captureAllowed(claim);
    }

    @Transactional
    public void retryProviderFailure(Claim claim, boolean retrievedByNotification) {
        if (claim.kind() == Kind.CREATE && !retrievedByNotification && resumeIfNotified(claim)) return;
        String reason = retrievedByNotification ? "Order retrieval retry limit reached" : RETRY_LIMIT;
        repository.recordProviderFailure(claim, MAX_CONSECUTIVE_FAILURES, reason);
    }

    @Transactional
    public void reviewExpiredRetryWindow(Claim claim) {
        if (claim.kind() == Kind.CREATE && resumeIfNotified(claim)) return;
        review(claim, RETRY_WINDOW_ELAPSED);
    }

    private boolean resumeIfNotified(Claim claim) {
        // Serialize with the notification's operation update. Read events in a separate
        // statement so a notification committed during the lock wait is visible.
        if (!repository.lockActiveClaim(claim)) return true;
        if (notifiedIntents(claim).isEmpty()) return false;
        repository.retry(claim);
        return true;
    }

    void review(Claim claim, String reason) {
        repository.review(claim, reason);
    }

    enum Kind { CREATE, CHECK, CAPTURE, VOID, RECONCILE }

    record Claim(UUID bookingId, Kind kind, UUID claimToken, OffsetDateTime firstClaimedAt,
                 String providerAccount, String providerIntentId, String currency,
                 long totalGrosz, String customerIp, String provider) {
        String operationKey() {
            return bookingId + ":" + kind;
        }

        boolean matches(PaymentProvider.Snapshot result) {
            return result != null && providerAccount.equals(result.account())
                    && bookingId.equals(result.bookingId()) && currency.equals(result.currency())
                    && totalGrosz == result.totalGrosz() && result.intentId() != null && !result.intentId().isBlank()
                    && (providerIntentId == null || providerIntentId.equals(result.intentId()))
                    && result.state() != null
                    && result.capturedGrosz() == (result.state() == PaymentProvider.State.CAPTURED ? totalGrosz : 0);
        }
    }

    record Hold(String bookingStatus, CheckoutMode checkoutMode, LocalDate checkIn, OffsetDateTime expiresAt,
                String currency, long totalGrosz) {}

    record LockedPayment(Hold hold, String publication, String intent, boolean calendarReserved, OffsetDateTime now) {
        boolean requiresRefund() {
            return "HELD".equals(hold.bookingStatus())
                    || ("CAPTURE_PENDING".equals(hold.bookingStatus()) && !calendarReserved)
                    || "PAYMENT_FAILED".equals(hold.bookingStatus());
        }

        boolean eligibleForAuthorization() {
            return "HELD".equals(hold.bookingStatus()) && calendarReserved && "PUBLISHED".equals(publication)
                    && hold.expiresAt().isAfter(now) && !hold.checkIn().isBefore(StayAdmission.propertyDay(now.toInstant()));
        }
    }
}
