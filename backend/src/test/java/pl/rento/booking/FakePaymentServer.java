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
    final FakePaymentProvider ledger = new FakePaymentProvider();

    FakePaymentServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(executor);
        server.createContext("/", this::handle);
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
            var result = switch (command.method()) {
                case "create" -> ledger.create(new PaymentProvider.CreateRequest(command.key(), command.bookingId(),
                        command.currency(), command.totalGrosz(), "127.0.0.1"));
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
        resumeReads();
        server.stop(0);
        executor.close();
    }
}
