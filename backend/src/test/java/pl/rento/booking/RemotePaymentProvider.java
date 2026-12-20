package pl.rento.booking;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.List;
import java.util.ArrayList;
import tools.jackson.databind.JsonNode;

import tools.jackson.databind.json.JsonMapper;

final class RemotePaymentProvider implements RefundProvider {
    private final URI endpoint;
    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    RemotePaymentProvider(URI endpoint) {
        this.endpoint = endpoint;
    }

    @Override public String name() { return "test-provider"; }
    @Override public String account() { return "test-account"; }
    @Override public Duration safeRetryWindow() { return Duration.ofHours(1); }

    @Override
    public Snapshot create(CreateRequest creation) {
        return snapshot(new Command("create", creation.operationKey(), creation.bookingId(), null, creation.currency(), creation.totalGrosz()));
    }

    @Override
    public Snapshot retrieve(String intentId) {
        return snapshot(new Command("retrieve", null, null, intentId, null, 0));
    }

    @Override
    public Snapshot capture(String key, String intentId, long totalGrosz) {
        return snapshot(new Command("capture", key, null, intentId, null, totalGrosz));
    }

    @Override
    public Snapshot voidAuthorization(String key, String intentId) {
        return snapshot(new Command("void", key, null, intentId, null, 0));
    }

    @Override
    public List<Refund> refunds(String orderId) {
        var result = new ArrayList<Refund>();
        for (var item : request(new Command("refunds", null, null, orderId, null, 0))) {
            result.add(json.treeToValue(item, Refund.class));
        }
        return result;
    }

    @Override
    public Refund submitRefund(String orderId, UUID externalId, long totalGrosz, String reason) {
        return json.treeToValue(request(new Command("refund", externalId.toString(), null, orderId, "PLN", totalGrosz)), Refund.class);
    }

    private Snapshot snapshot(Command command) {
        return json.treeToValue(request(command), Snapshot.class);
    }

    private JsonNode request(Command command) {
        try {
            var response = client.send(HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(60))
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(command))).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw new IllegalStateException("Test provider failed");
            return json.readTree(response.body());
        } catch (IOException failure) {
            throw new IllegalStateException("Test provider unavailable", failure);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Test provider interrupted", interrupted);
        }
    }

    record Command(String method, String key, UUID bookingId, String intentId, String currency, long totalGrosz) {}
}
