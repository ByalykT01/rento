package pl.rento.smoke;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.testng.annotations.Test;
import pl.rento.smoke.SmokeDeployment.Session;

import static io.restassured.http.ContentType.JSON;
import static java.time.Duration.ofSeconds;
import static org.assertj.core.api.Assertions.assertThat;
import static pl.rento.smoke.SmokeDeployment.BASE_URL;
import static pl.rento.smoke.SmokeDeployment.request;
import static pl.rento.smoke.SmokeDeployment.requestAs;

public class MessagingApiSmokeIT extends ApiSmokeScenario {
    @Test(groups = "smoke")
    public void concurrentMessageRetriesAcknowledgeOneStoredMessage() throws Exception {
        var owner = signIn(deployment.owner);
        var renter = signIn(deployment.renter);
        var retryingRenter = signIn(deployment.renter);
        String conversationId = openConversation(owner, renter);
        UUID clientMessageId = UUID.randomUUID();
        var sendPath = "/api/conversations/{id}/messages/{clientMessageId}";
        var message = Map.of("body", "Is parking available?");
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> requestAs(renter).contentType(JSON).body(message)
                    .put(sendPath, conversationId, clientMessageId));
            var retry = executor.submit(() -> requestAs(retryingRenter).contentType(JSON).body(message)
                    .put(sendPath, conversationId, clientMessageId));
            var acknowledged = first.get(15, TimeUnit.SECONDS);
            var replayed = retry.get(15, TimeUnit.SECONDS);
            assertJsonResponse(acknowledged, sendPath, "put", 200);
            assertJsonResponse(replayed, sendPath, "put", 200);
            assertThat(replayed.jsonPath().getMap("$")).isEqualTo(acknowledged.jsonPath().getMap("$"));
        }

        var historyPath = "/api/conversations/{id}/messages";
        var history = requestAs(owner).get(historyPath, conversationId);
        assertJsonResponse(history, historyPath, "get", 200);
        assertThat(history.jsonPath().getList("body", String.class)).containsExactly("Is parking available?");
    }

    @Test(groups = "smoke")
    public void readAcknowledgementRacingWithNewMessageKeepsItUnread() throws Exception {
        var owner = signIn(deployment.owner);
        var renter = signIn(deployment.renter);
        String conversation = openConversation(owner, renter);
        String send = "/api/conversations/{id}/messages/{clientMessageId}";
        requestAs(renter).contentType(JSON).body(Map.of("body", "First"))
                .put(send, conversation, UUID.randomUUID()).then().statusCode(200);
        String read = "/api/conversations/{id}/read";
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var acknowledgement = executor.submit(() -> requestAs(owner).contentType(JSON)
                    .body(Map.of("throughSequence", 1)).put(read, conversation));
            var newMessage = executor.submit(() -> requestAs(renter).contentType(JSON)
                    .body(Map.of("body", "Second")).put(send, conversation, UUID.randomUUID()));
            acknowledgement.get(15, TimeUnit.SECONDS).then().statusCode(204);
            newMessage.get(15, TimeUnit.SECONDS).then().statusCode(200);
        }
        var inbox = requestAs(owner).get("/api/conversations");
        assertJsonResponse(inbox, "/api/conversations", "get", 200);
        var entry = inbox.jsonPath().<Map<String, Object>>getList("conversations").stream()
                .filter(row -> conversation.equals(row.get("id"))).findFirst().orElseThrow();
        assertThat(entry).containsEntry("hasUnread", true).containsEntry("readThrough", 1);
    }

    @Test(groups = "smoke")
    public void conversationStreamWakesOwnerToReadCommittedMessage() throws Exception {
        var owner = signIn(deployment.owner);
        var renter = signIn(deployment.renter);
        String conversation = openConversation(owner, renter);
        String body = "Is parking available on site?";

        try (var client = HttpClient.newHttpClient();
             var executor = Executors.newVirtualThreadPerTaskExecutor();
             var stream = openStream(client, executor, subscribe(owner, conversation))) {
            var send = executor.submit(() -> requestAs(renter).contentType(JSON).body(Map.of("body", body))
                    .put("/api/conversations/{id}/messages/{clientMessageId}", conversation, UUID.randomUUID()));
            assertMessageHint(executor, stream);
            var history = requestAs(owner).queryParam("after", 0).get("/api/conversations/{id}/messages", conversation);
            history.then().statusCode(200);
            assertThat(history.jsonPath().getList("body", String.class)).containsExactly(body);
            send.get(10, TimeUnit.SECONDS).then().statusCode(200);
        }
    }

    @Test(groups = "smoke")
    public void logoutClosesAnEstablishedConversationStream() throws Exception {
        var owner = signIn(deployment.owner);
        var renter = signIn(deployment.renter);
        String conversation = openConversation(owner, renter);
        var subscription = subscribe(owner, conversation);

        try (var client = HttpClient.newHttpClient();
             var executor = Executors.newVirtualThreadPerTaskExecutor();
             var stream = openStream(client, executor, subscription)) {
            logout(owner);
            // An idle stream must finish without waiting for a message or the 15-second heartbeat.
            assertCleanEnd(executor, stream);

            request().header("Cookie", subscription.headers().firstValue("Cookie").orElseThrow())
                    .get("/api/conversations/{id}/messages", conversation).then().statusCode(401);
            assertThat(client.send(subscription, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(401);
        }
    }

    @Test(groups = "smoke")
    public void loggingOutOnOneDeviceKeepsTheOtherDeviceSubscribed() throws Exception {
        var owner = signIn(deployment.owner);
        var otherDevice = signIn(deployment.owner);
        var renter = signIn(deployment.renter);
        String conversation = openConversation(owner, renter);

        try (var client = HttpClient.newHttpClient();
             var executor = Executors.newVirtualThreadPerTaskExecutor();
             var first = openStream(client, executor, subscribe(owner, conversation));
             var second = openStream(client, executor, subscribe(otherDevice, conversation))) {
            logout(owner);
            requestAs(renter).contentType(JSON).body(Map.of("body", "Sent after sign-out"))
                    .put("/api/conversations/{id}/messages/{clientMessageId}", conversation, UUID.randomUUID())
                    .then().statusCode(200);
            assertCleanEnd(executor, first);
            assertMessageHint(executor, second);
        }
    }

    private void logout(Session session) {
        requestAs(session).redirects().follow(false).post("/logout").then().statusCode(302);
    }

    private BufferedReader openStream(HttpClient client, ExecutorService executor, HttpRequest subscription) throws Exception {
        var stream = client.send(subscription, HttpResponse.BodyHandlers.ofInputStream());
        var reader = new BufferedReader(new InputStreamReader(stream.body(), StandardCharsets.UTF_8));
        try {
            assertThat(stream.statusCode()).isEqualTo(200);
            assertThat(stream.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/event-stream");
            assertThat(executor.submit(reader::readLine).get(5, TimeUnit.SECONDS)).startsWith(":");
            return reader;
        } catch (Exception | AssertionError failure) {
            stream.body().close();
            throw failure;
        }
    }

    private void assertCleanEnd(ExecutorService executor, BufferedReader stream) throws Exception {
        var remaining = executor.submit(() -> stream.lines().toList()).get(5, TimeUnit.SECONDS);
        assertThat(remaining).allMatch(line -> line.isEmpty() || line.startsWith(":"),
                "only heartbeat comments and blank lines before clean EOF");
    }

    private void assertMessageHint(ExecutorService executor, BufferedReader stream) throws Exception {
        var hint = executor.submit(() -> nextMessageHint(stream)).get(5, TimeUnit.SECONDS);
        assertThat(hint).matches("data: ?1");
    }

    private HttpRequest subscribe(Session owner, String conversation) {
        return HttpRequest.newBuilder(URI.create(BASE_URL + "/api/conversations/" + conversation + "/events"))
                .header("Accept", "text/event-stream")
                .header("Cookie", "JSESSIONID=" + owner.cookies().getCookies().getValue("JSESSIONID"))
                .timeout(ofSeconds(10)).build();
    }

    private String openConversation(Session owner, Session renter) {
        String listingId = createDraft(owner, "Messaging smoke listing");
        setPublication(owner, listingId, true);

        var openPath = "/api/renter/conversations/{id}";
        var opened = requestAs(renter).put(openPath, listingId);
        assertJsonResponse(opened, openPath, "put", 200);
        return opened.path("id");
    }

    private String nextMessageHint(BufferedReader reader) throws IOException {
        for (String line; (line = reader.readLine()) != null;) {
            if (line.matches("event: ?messages-changed")) {
                return reader.readLine();
            }
        }
        return "";
    }
}
