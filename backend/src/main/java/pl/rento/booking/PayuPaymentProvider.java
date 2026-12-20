package pl.rento.booking;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** PayU sandbox's full-order, manually collected payment flow. */
final class PayuPaymentProvider implements RefundProvider {
    static final URI SANDBOX = URI.create("https://secure.snd.payu.com");
    private static final String ORDERS = "/api/v2_1/orders";
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final JsonMapper json = JsonMapper.shared();
    private final URI endpoint;
    private final String posId;
    private final String clientId;
    private final String clientSecret;
    private final URI returnUrl;
    private final URI notifyUrl;
    private String accessToken;
    private Instant tokenExpires = Instant.EPOCH;

    PayuPaymentProvider(URI endpoint, String posId, String clientId, String clientSecret,
                        URI returnUrl, URI notifyUrl) {
        this.endpoint = endpoint;
        this.posId = posId;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.returnUrl = returnUrl;
        this.notifyUrl = notifyUrl;
    }

    @Override public String name() { return "payu"; }
    @Override public String account() { return posId; }
    @Override public boolean hostedCheckout() { return true; }
    @Override public Duration safeRetryWindow() { return Duration.ofHours(1); }

    @Override
    public Snapshot create(CreateRequest creation) {
        String amount = Long.toString(creation.totalGrosz());
        var order = new LinkedHashMap<String, Object>();
        order.put("extOrderId", creation.operationKey());
        order.put("customerIp", creation.customerIp());
        order.put("merchantPosId", posId);
        order.put("description", "Rento reservation " + creation.bookingId());
        order.put("currencyCode", creation.currency());
        order.put("totalAmount", amount);
        order.put("continueUrl", returnUrl.toString());
        order.put("notifyUrl", notifyUrl.toString());
        order.put("validityTime", "600");
        order.put("products", List.of(Map.of("name", "Accommodation", "unitPrice", amount, "quantity", "1")));
        order.put("payMethods", Map.of("payMethod", Map.of("type", "PBL", "value", "c")));

        var request = authorized(ORDERS).POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(order))).build();
        var result = send(request, 201, 302, 400);
        String code = result.path("status").path("statusCode").asString();
        if ("ERROR_ORDER_NOT_UNIQUE".equals(code)) {
            if (!creation.operationKey().equals(required(result, "extOrderId"))) {
                throw new IllegalStateException("PayU duplicate order reference mismatch");
            }
            return retrieve(orderId(required(result, "orderId")));
        }
        requireSuccess(result);
        if (result.hasNonNull("extOrderId") && !creation.operationKey().equals(required(result, "extOrderId"))) {
            throw new IllegalStateException("PayU order reference mismatch");
        }
        String intentId = orderId(required(result, "orderId"));
        String checkoutUrl = hostedUrl(required(result, "redirectUri"));
        // The creation response reports request success. The order status is retrieved separately.
        return new Snapshot(posId, intentId, creation.bookingId(), creation.currency(), creation.totalGrosz(), 0,
                State.AWAITING_AUTHORIZATION, checkoutUrl);
    }

    @Override
    public Snapshot retrieve(String intentId) {
        var result = send(authorized(ORDERS + "/" + orderId(intentId) + "?with=capture").GET().build(), 200);
        var orders = result.path("orders");
        if (!orders.isArray() || orders.size() != 1) throw new IllegalStateException("PayU returned an ambiguous order");
        var order = orders.get(0);
        if (!intentId.equals(required(order, "orderId"))) throw new IllegalStateException("PayU order ID mismatch");
        String account = required(order, "merchantPosId");
        UUID booking = bookingId(required(order, "extOrderId"));
        long total = Long.parseLong(required(order, "totalAmount"));
        State state = switch (required(order, "status")) {
            case "NEW", "PENDING" -> State.AWAITING_AUTHORIZATION;
            case "WAITING_FOR_CONFIRMATION" -> State.AUTHORIZED;
            case "COMPLETED" -> State.CAPTURED;
            case "CANCELED" -> State.VOIDED;
            default -> throw new IllegalStateException("Unknown PayU order status");
        };
        long captured = state == State.CAPTURED ? Long.parseLong(required(order, "capturedAmount")) : 0;
        return new Snapshot(account, intentId, booking, required(order, "currencyCode"), total, captured, state);
    }

    @Override
    public Snapshot capture(String operationKey, String intentId, long totalGrosz) {
        // PayU captures an existing order as a whole. A retry addresses the same order ID.
        requireSuccess(send(authorized(ORDERS + "/" + orderId(intentId) + "/captures")
                .POST(HttpRequest.BodyPublishers.noBody()).build(), 200, 201, 202));
        return retrieve(intentId);
    }

    @Override
    public Snapshot voidAuthorization(String operationKey, String intentId) {
        requireSuccess(send(authorized(ORDERS + "/" + orderId(intentId)).DELETE().build(), 200));
        return retrieve(intentId);
    }

    @Override
    public List<Refund> refunds(String intentId) {
        var result = send(authorized(ORDERS + "/" + orderId(intentId) + "/refunds").GET().build(), 200);
        var rows = result.isArray() ? result : result.path("refunds");
        if (!rows.isArray()) throw new IllegalStateException("Invalid refund list");
        var refunds = new ArrayList<Refund>();
        for (var row : rows) {
            refunds.add(refund(row));
        }
        return List.copyOf(refunds);
    }

    @Override
    public Refund submitRefund(String intentId, UUID externalId, long totalGrosz, String reason) {
        var body = Map.of("refund", Map.of("description", reason,
                "amount", Long.toString(totalGrosz), "extRefundId", externalId.toString(), "currencyCode", "PLN"));
        var response = send(authorized(ORDERS + "/" + orderId(intentId) + "/refunds")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(), 200, 400);
        String code = response.path("status").path("code").asString();
        switch (code) {
            case "9101", "9113" -> {
                if ("OPENPAYU_BUSINESS_ERROR".equals(response.path("status").path("statusCode").asString())) {
                    throw new RefundProvider.SettlementDeferred();
                }
                throw new IllegalStateException("Ambiguous PayU settlement response");
            }
            case "8300", "9103", "9104", "9105", "9112", "9114", "9115" ->
                    throw new RefundProvider.Rejected("PayU refund rejected with code " + code);
            default -> requireSuccess(response);
        }
        if (!intentId.equals(required(response, "orderId"))) {
            throw new RefundProvider.Rejected("PayU refund order mismatch");
        }
        return refund(response.path("refund"));
    }

    private static Refund refund(JsonNode row) {
        return new Refund(required(row, "refundId"), UUID.fromString(required(row, "extRefundId")),
                required(row, "currencyCode"), Long.parseLong(required(row, "amount")),
                RefundState.valueOf(required(row, "status")));
    }

    private HttpRequest.Builder authorized(String path) {
        return request(path).header("Authorization", "Bearer " + token())
                .header("Content-Type", "application/json");
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(endpoint.resolve(path)).timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json");
    }

    private synchronized String token() {
        if (Instant.now().isBefore(tokenExpires)) return accessToken;
        String body = "grant_type=client_credentials&client_id=" + encode(clientId)
                + "&client_secret=" + encode(clientSecret);
        var result = send(request("/pl/standard/user/oauth/authorize")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), 200);
        accessToken = required(result, "access_token");
        tokenExpires = Instant.now().plusSeconds(Math.max(0, result.path("expires_in").asLong() - 60));
        return accessToken;
    }

    private JsonNode send(HttpRequest request, int... accepted) {
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            for (int status : accepted) {
                if (response.statusCode() == status) return json.readTree(response.body());
            }
            if (response.statusCode() == 401) {
                synchronized (this) { tokenExpires = Instant.EPOCH; }
            }
            // Duplicate external references remain unresolved until a verified notification or operator review.
            throw new IllegalStateException("PayU request failed with HTTP " + response.statusCode());
        } catch (IOException failure) {
            throw new IllegalStateException("PayU outcome unknown", failure);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("PayU request interrupted", interrupted);
        }
    }

    private static void requireSuccess(JsonNode response) {
        if (!"SUCCESS".equals(response.path("status").path("statusCode").asString())) {
            throw new IllegalStateException("PayU did not acknowledge the request");
        }
    }

    static String required(JsonNode object, String field) {
        var value = object.path(field);
        if (value.isMissingNode() || value.isNull() || value.asString().isBlank()) {
            throw new IllegalStateException("Missing PayU field " + field);
        }
        return value.asString();
    }

    static UUID bookingId(String reference) {
        if (!reference.endsWith(":CREATE")) throw new IllegalArgumentException("Invalid order reference");
        UUID id = UUID.fromString(reference.substring(0, reference.length() - 7));
        if (!reference.equals(id + ":CREATE")) throw new IllegalArgumentException("Invalid order reference");
        return id;
    }

    static String orderId(String id) {
        if (!id.matches("[A-Za-z0-9_-]{1,128}")) throw new IllegalArgumentException("Invalid PayU order ID");
        return id;
    }

    private static String hostedUrl(String value) {
        URI url = URI.create(value);
        String host = url.getHost();
        if (!"https".equals(url.getScheme()) || host == null || !host.endsWith(".payu.com")
                || url.getUserInfo() != null || (url.getPort() != -1 && url.getPort() != 443)) {
            throw new IllegalStateException("Unexpected PayU checkout URL");
        }
        return url.toString();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
