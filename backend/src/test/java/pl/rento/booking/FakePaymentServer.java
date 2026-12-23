package pl.rento.booking;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.json.JsonMapper;

final class FakePaymentServer implements AutoCloseable {
    private final HttpServer server;
    private final java.util.concurrent.ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final JsonMapper json = JsonMapper.builder().build();
    private final CountDownLatch captured = new CountDownLatch(1);
    private final CountDownLatch captureResponse = new CountDownLatch(1);
    private final CountDownLatch resumed = new CountDownLatch(1);
    private volatile boolean pauseReads;
    private final CountDownLatch refunded = new CountDownLatch(1);
    private final CountDownLatch refundResponse = new CountDownLatch(1);
    private volatile RefundProvider.Refund refund;
    private final java.util.concurrent.atomic.AtomicInteger refundCalls = new java.util.concurrent.atomic.AtomicInteger();

    boolean awaitRefund() throws InterruptedException { return refunded.await(30, TimeUnit.SECONDS); }
    int refundCount() { return refundCalls.get(); }
    void releaseRefundResponse() { refundResponse.countDown(); }
    final FakePaymentProvider ledger = new FakePaymentProvider();

    FakePaymentServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        server.createContext("/checkout", exchange -> {
            try (exchange) {
                byte[] body = "Test provider checkout".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
    }

    String url() { return "http://127.0.0.1:" + server.getAddress().getPort(); }

    boolean awaitCapture() throws InterruptedException { return captured.await(30, TimeUnit.SECONDS); }

    void pauseReads() { pauseReads = true; }

    void releaseCaptureResponse() { captureResponse.countDown(); }

    void resumeReads() { resumed.countDown(); }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            var command = json.readValue(exchange.getRequestBody(), RemotePaymentProvider.Command.class);
            Object result = switch (command.method()) {
                case "create" -> {
                    var snapshot = ledger.create(new PaymentProvider.CreateRequest(command.key(), command.bookingId(),
                            command.currency(), command.totalGrosz(), "127.0.0.1"));
                    yield new PaymentProvider.Snapshot(snapshot.account(), snapshot.intentId(), snapshot.bookingId(),
                            snapshot.currency(), snapshot.totalGrosz(), snapshot.capturedGrosz(), snapshot.state(), url() + "/checkout");
                }
                case "retrieve" -> {
                    if (pauseReads && !resumed.await(60, TimeUnit.SECONDS)) throw new IllegalStateException("Read paused");
                    yield ledger.retrieve(command.intentId());
                }
                case "capture" -> {
                    var snapshot = ledger.capture(command.key(), command.intentId(), command.totalGrosz());
                    captured.countDown();
                    if (!captureResponse.await(60, TimeUnit.SECONDS)) throw new IllegalStateException("Capture response paused");
                    yield snapshot;
                }
                case "refunds" -> refund == null ? java.util.List.of() : java.util.List.of(refund);
                case "refund" -> {
                    var order = ledger.retrieve(command.intentId());
                    if (order.state() != PaymentProvider.State.CAPTURED || order.capturedGrosz() != command.totalGrosz()) {
                        throw new IllegalStateException("Refund requires a matching capture");
                    }
                    refundCalls.incrementAndGet();
                    refund = new RefundProvider.Refund("refund-1", java.util.UUID.fromString(command.key()),
                            command.currency(), command.totalGrosz(), RefundProvider.RefundState.FINALIZED);
                    refunded.countDown();
                    if (!refundResponse.await(60, TimeUnit.SECONDS)) throw new IllegalStateException("Refund response paused");
                    yield refund;
                }
                case "void" -> ledger.voidAuthorization(command.key(), command.intentId());
                default -> throw new IllegalArgumentException("Unknown test operation");
            };
            byte[] body = json.writeValueAsBytes(result);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        releaseCaptureResponse();
        releaseRefundResponse();
        resumeReads();
        server.stop(0);
        executor.close();
    }
}
