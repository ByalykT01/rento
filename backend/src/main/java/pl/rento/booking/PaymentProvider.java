package pl.rento.booking;

import java.time.Duration;
import java.util.UUID;

/**
 * An adapter must use the supplied operation key for retries and return the current
 * provider state. A transport failure leaves the outcome unknown.
 */
interface PaymentProvider {
    String name();
    String account();
    Duration safeRetryWindow();

    Snapshot create(String operationKey, UUID bookingId, String currency, long totalGrosz);

    Snapshot retrieve(String intentId);

    Snapshot capture(String operationKey, String intentId, long totalGrosz);

    Snapshot voidAuthorization(String operationKey, String intentId);

    enum State { AWAITING_AUTHORIZATION, AUTHORIZED, CAPTURED, FAILED, VOIDED }

    record Snapshot(String account, String intentId, UUID bookingId, String currency, long totalGrosz,
                    long capturedGrosz, State state) {}
}
