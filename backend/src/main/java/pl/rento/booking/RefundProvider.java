package pl.rento.booking;

import java.util.List;
import java.util.UUID;

interface RefundProvider extends PaymentProvider {
    List<Refund> refunds(String orderId);
    Refund submitRefund(String orderId, UUID externalId, long totalGrosz, String reason);

    final class SettlementDeferred extends RuntimeException {}

    final class Rejected extends RuntimeException {
        Rejected(String reason) { super(reason); }
    }

    enum RefundState { PENDING, FINALIZED, CANCELED }
    record Refund(String id, UUID externalId, String currency, long totalGrosz, RefundState state) {}
}
