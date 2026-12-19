package pl.rento.booking;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.UUID;

import tools.jackson.databind.json.JsonMapper;

final class PayuWebhookVerifier {
    private final String account;
    private final byte[] secondKey;

    PayuWebhookVerifier(String account, String secondKey) {
        this.account = account;
        this.secondKey = secondKey.getBytes(StandardCharsets.UTF_8);
    }

    boolean authentic(byte[] body, String header) {
        if (header == null) return false;
        var fields = new HashMap<String, String>();
        for (String part : header.split(";")) {
            String[] pair = part.trim().split("=", 2);
            if (pair.length != 2 || fields.putIfAbsent(pair[0], pair[1]) != null) return false;
        }
        if (!"MD5".equals(fields.get("algorithm")) || !"DOCUMENT".equals(fields.get("content"))) return false;
        String signature = fields.get("signature");
        if (signature == null || !signature.matches("[0-9a-fA-F]{32}")) return false;
        // PayU specifies MD5(raw JSON bytes + second key) for this signature.
        var digest = digest("MD5");
        digest.update(body);
        digest.update(secondKey);
        return MessageDigest.isEqual(digest.digest(), HexFormat.of().parseHex(signature));
    }

    Notice notice(byte[] body) {
        var order = JsonMapper.shared().readTree(body).path("order");
        if (!account.equals(PayuPaymentProvider.required(order, "merchantPosId"))) {
            throw new IllegalArgumentException("PayU account mismatch");
        }
        PayuPaymentProvider.required(order, "status");
        String id = PayuPaymentProvider.orderId(PayuPaymentProvider.required(order, "orderId"));
        UUID booking = PayuPaymentProvider.bookingId(PayuPaymentProvider.required(order, "extOrderId"));
        String eventId = HexFormat.of().formatHex(digest("SHA-256").digest(body));
        return new Notice(account, eventId, id, booking);
    }

    private static MessageDigest digest(String algorithm) {
        try {
            return MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    record Notice(String account, String eventId, String intentId, UUID bookingId) {}
}
