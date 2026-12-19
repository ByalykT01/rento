package pl.rento.booking;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class FakePaymentProvider implements PaymentProvider {
    private final Map<String, Snapshot> intents = new HashMap<>();
    private final Map<String, String> operations = new HashMap<>();
    private int captures;
    private boolean loseCaptureResponse;
    private boolean loseCreateResponse;

    @Override public String name() { return "test-provider"; }
    @Override public String account() { return "test-account"; }
    @Override public Duration safeRetryWindow() { return Duration.ofHours(1); }

    @Override
    public synchronized Snapshot create(String key, UUID bookingId, String currency, long totalGrosz, String customerIp) {
        String id = operations.computeIfAbsent(key, ignored -> UUID.randomUUID().toString());
        var result = intents.computeIfAbsent(id,
                ignored -> new Snapshot(account(), id, bookingId, currency, totalGrosz, 0, State.AWAITING_AUTHORIZATION));
        if (loseCreateResponse) {
            loseCreateResponse = false;
            throw new IllegalStateException("Simulated lost create response");
        }
        return result;
    }

    @Override
    public synchronized Snapshot retrieve(String intentId) {
        return intents.get(intentId);
    }

    @Override
    public synchronized Snapshot capture(String key, String intentId, long totalGrosz) {
        if (!operations.containsKey(key)) {
            var intent = intents.get(intentId);
            if (intent.state() != State.AUTHORIZED || intent.totalGrosz() != totalGrosz) {
                throw new IllegalStateException("Capture of an unauthorized amount");
            }
            operations.put(key, intentId);
            setState(intentId, State.CAPTURED);
            captures++;
        }
        if (loseCaptureResponse) {
            loseCaptureResponse = false;
            throw new IllegalStateException("Simulated lost capture response");
        }
        return intents.get(intentId);
    }

    @Override
    public synchronized Snapshot voidAuthorization(String key, String intentId) {
        if (!operations.containsKey(key)) {
            if (intents.get(intentId).state() == State.CAPTURED) {
                throw new IllegalStateException("Captured intent cannot be voided");
            }
            operations.put(key, intentId);
            setState(intentId, State.VOIDED);
        }
        return intents.get(intentId);
    }

    synchronized void setState(String id, State state) {
        var old = intents.get(id);
        intents.put(id, new Snapshot(old.account(), id, old.bookingId(), old.currency(), old.totalGrosz(),
                state == State.CAPTURED ? old.totalGrosz() : 0, state));
    }

    synchronized void setCapturedAmount(String id, long amount) {
        var old = intents.get(id);
        intents.put(id, new Snapshot(old.account(), id, old.bookingId(), old.currency(), old.totalGrosz(),
                amount, State.CAPTURED));
    }

    synchronized String intentId(UUID booking) {
        return intents.values().stream().filter(intent -> intent.bookingId().equals(booking))
                .map(Snapshot::intentId).findFirst().orElse(null);
    }

    synchronized int captureCount() { return captures; }
    synchronized int intentCount() { return intents.size(); }
    synchronized void loseCaptureResponse() { loseCaptureResponse = true; }
    synchronized void loseCreateResponse() { loseCreateResponse = true; }
}
