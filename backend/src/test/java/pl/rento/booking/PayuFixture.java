package pl.rento.booking;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class PayuFixture implements AutoCloseable {
    static final String ORDER_ID = "PAYU-order-1";
    static final String CHECKOUT = "https://secure.snd.payu.com/pay/fixture";
    private final UUID booking;
    private final HttpServer server;
    volatile String state = "PENDING";
    volatile JsonNode order;
    volatile boolean loseCreate;
    volatile boolean loseCapture;
    volatile boolean failRetrieve;
    volatile String capturedAmount = "50000";
    volatile String totalAmount = "50000";
    volatile int creates;
    volatile int captures;
    volatile int cancels;
    volatile int tokenRequests;
    volatile int refundSubmissions;
    volatile boolean loseRefund;
    volatile boolean hideRefund;
    volatile String refundError;
    volatile String refundId = "refund-1";
    private volatile JsonNode refundRequest;
    volatile String refundState = "PENDING";

    PayuFixture(UUID booking) throws IOException {
        this.booking = booking;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    URI uri() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort()); }

    String refundNotification() {
        return """
                {"orderId":"%s","extOrderId":"%s:CREATE","refund":%s}
                """.formatted(ORDER_ID, booking, refundDetails());
    }

    private String refundDetails() {
        return """
                {"refundId":"%s","extRefundId":"%s","amount":"%s","currencyCode":"PLN","status":"%s"}
                """.formatted(refundId, refundRequest.path("extRefundId").asString(), refundRequest.path("amount").asString(), refundState);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if (path.equals("/pl/standard/user/oauth/authorize")) {
                tokenRequests++;
                respond(exchange, 200, "{\"access_token\":\"fixture-token\",\"expires_in\":3600}");
                return;
            }
            if (!"Bearer fixture-token".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                respond(exchange, 401, "{}");
                return;
            }
            if (method.equals("POST") && path.equals("/api/v2_1/orders")) {
                creates++;
                if (order != null) {
                    respond(exchange, 400, """
                            {"status":{"statusCode":"ERROR_ORDER_NOT_UNIQUE"},"orderId":"%s","extOrderId":"%s:CREATE"}
                            """.formatted(ORDER_ID, booking));
                    return;
                }
                order = JsonMapper.shared().readTree(exchange.getRequestBody());
                if (loseCreate) {
                    respond(exchange, 503, "{}");
                    return;
                }
                exchange.getResponseHeaders().set("Location", CHECKOUT);
                respond(exchange, 302, """
                        {"status":{"statusCode":"SUCCESS"},"orderId":"%s","redirectUri":"%s"}
                        """.formatted(ORDER_ID, CHECKOUT));
            } else if (method.equals("GET") && path.equals("/api/v2_1/orders/" + ORDER_ID)) {
                respond(exchange, failRetrieve ? 503 : 200, "{\"orders\":[" + orderDetails(state) + "]}");
            } else if (method.equals("POST") && path.equals("/api/v2_1/orders/" + ORDER_ID + "/captures")) {
                captures++;
                state = "COMPLETED";
                respond(exchange, loseCapture ? 503 : 200, "{\"status\":{\"statusCode\":\"SUCCESS\"}}");
            } else if (path.equals("/api/v2_1/orders/" + ORDER_ID + "/refunds")) {
                if (method.equals("GET")) {
                    respond(exchange, 200, refundRequest == null || hideRefund ? "[]" : "[" + refundDetails() + "]");
                } else {
                    refundSubmissions++;
                    if (refundError != null) {
                        respond(exchange, 400, "{\"status\":{\"statusCode\":\"OPENPAYU_BUSINESS_ERROR\",\"code\":\"" + refundError + "\"}}");
                        return;
                    }
                    refundRequest = JsonMapper.shared().readTree(exchange.getRequestBody()).path("refund");
                    respond(exchange, loseRefund ? 503 : 200, loseRefund ? "{}" : """
                            {"orderId":"%s","refund":%s,"status":{"statusCode":"SUCCESS"}}
                            """.formatted(ORDER_ID, refundDetails()));
                }
            } else if (method.equals("DELETE") && path.equals("/api/v2_1/orders/" + ORDER_ID)) {
                cancels++;
                state = "CANCELED";
                respond(exchange, 200, "{\"status\":{\"statusCode\":\"SUCCESS\"}}");
            } else {
                respond(exchange, 404, "{}");
            }
        }
    }

    String notification(String status) { return "{\"order\":" + orderDetails(status) + "}"; }

    private String orderDetails(String status) {
        return """
                {"orderId":"%s","extOrderId":"%s:CREATE","merchantPosId":"fixture-pos",
                "status":"%s","currencyCode":"PLN","totalAmount":"%s","capturedAmount":"%s"}
                """.formatted(ORDER_ID, booking, status, totalAmount, status.equals("COMPLETED") ? capturedAmount : "0");
    }

    private void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    static String signature(String body) throws Exception {
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("MD5")
                .digest((body + "fixture-key").getBytes(StandardCharsets.UTF_8)));
        return "sender=checkout;signature=" + digest + ";algorithm=MD5;content=DOCUMENT";
    }

    @Override public void close() { server.stop(0); }
}
