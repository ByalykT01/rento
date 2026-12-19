package pl.rento.booking;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import tools.jackson.databind.json.JsonMapper;

final class RemotePaymentProvider implements PaymentProvider {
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
    public Snapshot create(String key, UUID bookingId, String currency, long totalGrosz, String customerIp) {
        return request(new Command("create", key, bookingId, null, currency, totalGrosz));
    }

    @Override
    public Snapshot retrieve(String intentId) {
        return request(new Command("retrieve", null, null, intentId, null, 0));
    }

    @Override
    public Snapshot capture(String key, String intentId, long totalGrosz) {
        return request(new Command("capture", key, null, intentId, null, totalGrosz));
    }

    @Override
    public Snapshot voidAuthorization(String key, String intentId) {
        return request(new Command("void", key, null, intentId, null, 0));
    }

    private Snapshot request(Command command) {
        try {
            var response = client.send(HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(60))
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(command))).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw new IllegalStateException("Test provider failed");
            return json.readValue(response.body(), Snapshot.class);
        } catch (IOException failure) {
            throw new IllegalStateException("Test provider unavailable", failure);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Test provider interrupted", interrupted);
        }
    }

    record Command(String method, String key, UUID bookingId, String intentId, String currency, long totalGrosz) {}
}
