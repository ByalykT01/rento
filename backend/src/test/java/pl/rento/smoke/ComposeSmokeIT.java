package pl.rento.smoke;

import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.restassured.response.Response;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;
import pl.rento.smoke.SmokeDeployment.DemoAccount;
import pl.rento.smoke.SmokeDeployment.Session;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import static io.restassured.http.ContentType.HTML;
import static io.restassured.http.ContentType.JSON;
import static java.time.Duration.ofMillis;
import static java.time.Duration.ofSeconds;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static pl.rento.smoke.SmokeDeployment.BASE_URL;
import static pl.rento.smoke.SmokeDeployment.request;
import static pl.rento.smoke.SmokeDeployment.requestAs;

public class ComposeSmokeIT {
    private static final Pattern FRONTEND_BUNDLE = Pattern.compile("<script[^>]+src=\"(/assets/[^\"]+\\.js)\"");
    private static final String ISSUE_QUOTE = "/api/listings/{id}/stay-quotes";
    private static final String READ_QUOTE = "/api/stay-quotes/{id}";
    private static final String ACCEPT_QUOTE = "/api/renter/holds/{quoteId}";
    private static final String OWNER_PHOTOS = "/api/owner/listings/{id}/photos";
    private static final String OWNER_PHOTO = OWNER_PHOTOS + "/{photoId}";
    private static final String PHOTO_PREVIEW = OWNER_PHOTO + "/preview";
    private static final String PUBLIC_PHOTO = "/api/listings/{id}/photos/{photoId}";

    private final YAMLMapper yaml = new YAMLMapper();
    private final SchemaRegistry schemas = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private JsonNode contract;
    private SmokeDeployment deployment;

    @BeforeClass(alwaysRun = true)
    public void loadDemoSettings() throws IOException {
        contract = yaml.readTree(Path.of("..", "docs", "rento.openapi.yaml").toFile());
        deployment = new SmokeDeployment();
    }

    @Test(groups = "smoke")
    public void statusReportsHealthy() {
        assertJsonResponse(request().get("/api/status"), "/api/status", "get", 200);
    }

    @Test(groups = "smoke")
    public void homePageServesFrontendBundle() {
        String page = request().get("/").then().statusCode(200).contentType(HTML).extract().asString();
        var bundle = FRONTEND_BUNDLE.matcher(page);
        assertThat(bundle.find()).as("Home page references the frontend bundle").isTrue();

        byte[] script = request().get(bundle.group(1)).then().statusCode(200).extract().asByteArray();
        assertThat(script).isNotEmpty();
    }

    @Test(groups = "smoke")
    public void listingDeepLinkServesApplicationShell() {
        request().get("/listings/3f65dc9a-0a35-4f02-adbd-708b2faab001")
                .then().statusCode(200).contentType(HTML).body(containsString("id=\"root\""));
    }

    @Test(groups = "smoke")
    public void publishedListingIsPubliclyVisible() {
        var owner = signIn(deployment.owner);
        String listingId = createDraft(owner, "Publication smoke listing");
        setPublication(owner, listingId, true);

        var listing = request().get("/api/listings/{id}", listingId);
        assertJsonResponse(listing, "/api/listings/{id}", "get", 200);
        assertThat(listing.jsonPath().getString("title")).isEqualTo("Publication smoke listing");

        var matches = request().queryParams(Map.of("west", 20, "south", 52, "east", 22, "north", 53))
                .get("/api/listings");
        assertJsonResponse(matches, "/api/listings", "get", 200);
        assertThat(matches.jsonPath().getList("listings.id", String.class)).contains(listingId);

        var owned = requestAs(owner).get("/api/owner/listings");
        assertJsonResponse(owned, "/api/owner/listings", "get", 200);
        assertThat(owned.jsonPath().getList("id", String.class)).contains(listingId);
    }

    @Test(groups = "smoke")
    public void photoResponsesMatchOpenApiAcrossPublicationAndRemoval() throws IOException {
        var owner = signIn(deployment.owner);
        String listing = createDraft(owner, "Photo contract " + UUID.randomUUID());
        UUID photo = UUID.randomUUID();
        var png = new ByteArrayOutputStream();
        assertThat(ImageIO.write(new BufferedImage(48, 32, BufferedImage.TYPE_INT_RGB), "png", png)).isTrue();
        byte[] source = png.toByteArray();

        assertContractResponse(request().get(OWNER_PHOTOS, listing), OWNER_PHOTOS, "get", 401,
                "application/problem+json");
        var unsupported = requestAs(owner).multiPart("file", "other.txt", new byte[]{1, 2, 3}, "text/plain")
                .put(OWNER_PHOTO, listing, UUID.randomUUID());
        assertContractResponse(unsupported, OWNER_PHOTO, "put", 415, "application/problem+json");

        var uploaded = requestAs(owner).multiPart("file", "photo.png", source, "image/png")
                .put(OWNER_PHOTO, listing, photo);
        assertJsonResponse(uploaded, OWNER_PHOTO, "put", 201);
        var replay = requestAs(owner).multiPart("file", "photo.png", source, "image/png")
                .put(OWNER_PHOTO, listing, photo);
        assertJsonResponse(replay, OWNER_PHOTO, "put", 200);
        assertThat(replay.jsonPath().getMap("$")).isEqualTo(uploaded.jsonPath().getMap("$"));

        var photos = requestAs(owner).get(OWNER_PHOTOS, listing);
        assertJsonResponse(photos, OWNER_PHOTOS, "get", 200);
        assertThat(photos.jsonPath().getList("id", String.class)).containsExactly(photo.toString());
        byte[] preview = assertPhotoResponse(requestAs(owner).get(PHOTO_PREVIEW, listing, photo), PHOTO_PREVIEW);
        assertContractResponse(request().get(PUBLIC_PHOTO, listing, photo), PUBLIC_PHOTO, "get", 404,
                "application/problem+json");

        setPublication(owner, listing, true);
        try {
            var detail = request().get("/api/listings/{id}", listing);
            assertJsonResponse(detail, "/api/listings/{id}", "get", 200);
            assertThat(detail.jsonPath().getList("photos.id", String.class)).containsExactly(photo.toString());
            byte[] published = assertPhotoResponse(request().get(PUBLIC_PHOTO, listing, photo), PUBLIC_PHOTO);
            assertThat(published).containsExactly(preview);
            var image = ImageIO.read(new ByteArrayInputStream(published));
            assertThat(image).isNotNull();
            assertThat(image.getWidth()).isEqualTo(uploaded.jsonPath().getInt("width"));
            assertThat(image.getHeight()).isEqualTo(uploaded.jsonPath().getInt("height"));
        } finally {
            setPublication(owner, listing, false);
        }

        assertThat(responseDefinition(OWNER_PHOTO, "delete", 204).path("content").isMissingNode()).isTrue();
        var removed = requestAs(owner).delete(OWNER_PHOTO, listing, photo);
        removed.then().statusCode(204);
        assertThat(removed.asByteArray()).isEmpty();
        assertContractResponse(requestAs(owner).get(PHOTO_PREVIEW, listing, photo), PHOTO_PREVIEW, "get", 404,
                "application/problem+json");
        setPublication(owner, listing, true);
        try {
            assertContractResponse(request().get(PUBLIC_PHOTO, listing, photo), PUBLIC_PHOTO, "get", 404,
                    "application/problem+json");
        } finally {
            setPublication(owner, listing, false);
        }
    }

    private byte[] assertPhotoResponse(Response response, String path) {
        var definition = responseDefinition(path, "get", 200);
        var schema = definition.path("content").path("image/jpeg").path("schema");
        assertThat(schema.path("type").asString()).isEqualTo("string");
        assertThat(schema.path("format").asString()).isEqualTo("binary");
        var cacheControl = definition.path("headers").path("Cache-Control");
        assertThat(cacheControl.path("required").asBoolean()).isTrue();
        String cachePolicy = cacheControl.path("schema").required("const").asString();
        response.then().statusCode(200).contentType("image/jpeg").header("Cache-Control", cachePolicy);
        byte[] bytes = response.asByteArray();
        assertThat(bytes).startsWith((byte) 0xff, (byte) 0xd8);
        return bytes;
    }

    @Test(groups = "smoke")
    public void warmOverviewFollowsPublicationAcrossTiles() {
        var owner = signIn(deployment.owner);
        int zoom = 12;
        int westTile = 1900;
        int eastTile = westTile + 1;
        int y = 2000;
        double longitude = eastTile * 360.0 / (1 << zoom) - 180;
        double latitude = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * (y + 0.5) / (1 << zoom)))));
        String path = "/api/overview/{z}/{x}/{y}.mvt";
        double westPoint = longitude - 0.004;
        double eastPoint = longitude + 0.020;
        var draft = requestAs(owner).contentType(JSON).body(Map.of("title", "Overview tile listing",
                "longitude", westPoint, "latitude", latitude)).post("/api/owner/listings");
        assertJsonResponse(draft, "/api/owner/listings", "post", 201);
        String id = draft.path("id");
        assertThat(tile(path, zoom, westTile, y)).isEmpty();
        assertThat(tile(path, zoom, eastTile, y)).isEmpty();
        setPublication(owner, id, true);

        byte[] warm = tile(path, zoom, westTile, y);
        assertThat(warm).isNotEmpty().containsExactly(tile(path, zoom, westTile, y));
        // The west point sits within the east tile's buffer.
        assertThat(tile(path, zoom, eastTile, y)).isNotEmpty();
        setPublication(owner, id, false);
        assertThat(tile(path, zoom, westTile, y)).isEmpty();
        assertThat(tile(path, zoom, eastTile, y)).isEmpty();
        request().get("/api/listings/{id}", id).then().statusCode(404);

        var moved = requestAs(owner).contentType(JSON).body(Map.of("title", "Moved overview listing",
                "longitude", eastPoint, "latitude", latitude)).put("/api/owner/listings/{id}", id);
        assertJsonResponse(moved, "/api/owner/listings/{id}", "put", 200);
        setPublication(owner, id, true);
        assertThat(tile(path, zoom, westTile, y)).isEmpty();
        assertThat(tile(path, zoom, eastTile, y)).isNotEmpty();
        assertThat(tile(path, zoom - 1, eastTile / 2, y / 2)).isNotEmpty();
        setPublication(owner, id, false);
        assertContractResponse(request().get(path, 5, 0, 0), path, "get", 400, "application/problem+json");
        assertContractResponse(request().get(path, 12, 4096, 0), path, "get", 400, "application/problem+json");
    }

    private byte[] tile(String path, int zoom, int x, int y) {
        return request().get(path, zoom, x, y).then().statusCode(200)
                .contentType("application/vnd.mapbox-vector-tile")
                .header("Cache-Control", containsString("no-store")).extract().asByteArray();
    }

    @Test(groups = "smoke")
    public void approvedPaymentConfirmsBooking() {
        var owner = signIn(deployment.owner);
        var draft = deployment.createPrivateDraft(owner, "Checkout smoke listing", "Fictional 9, Warsaw");
        assertJsonResponse(draft, "/api/owner/listings", "post", 201);
        assertThat(draft.jsonPath().getString("privateLocation.address")).isEqualTo("Fictional 9, Warsaw");
        String listingId = draft.path("id");
        setPublication(owner, listingId, true);
        var publicResults = request().queryParams(Map.of("west", 21.01, "south", 52.245, "east", 21.02, "north", 52.25))
                .get("/api/listings").then().statusCode(200).extract().response();
        var publicPin = publicResults.jsonPath().<Map<String, Object>>getList("listings").stream()
                .filter(row -> listingId.equals(row.get("id"))).findFirst().orElseThrow();
        assertThat(publicPin).containsOnlyKeys("id", "title", "longitude", "latitude", "price");
        assertThat(publicPin.get("price")).isNull();
        assertThat(((Number) publicPin.get("longitude")).doubleValue()).isCloseTo(21.0125, within(0.000002));
        assertThat(request().get("/api/listings/{id}", listingId).asString())
                .doesNotContain("privateLocation", "Fictional 9, Warsaw");
        LocalDate checkIn = LocalDate.now().plusDays(14);
        String checkOut = checkIn.plusDays(2).toString();
        var renter = signIn(deployment.renter);
        var estimate = request().queryParam("checkIn", checkIn.toString()).queryParam("checkOut", checkOut)
                .get("/api/listings/{id}/stay-estimate", listingId);
        assertJsonResponse(estimate, "/api/listings/{id}/stay-estimate", "get", 200);
        var issued = request().contentType(JSON)
                .body(Map.of("checkIn", checkIn.toString(), "checkOut", checkOut))
                .post(ISSUE_QUOTE, listingId);
        assertContractResponse(issued, ISSUE_QUOTE, "post", 201, "application/json");
        String quoteId = issued.path("id");
        var dated = request().queryParams(Map.of("west", 21.01, "south", 52.245, "east", 21.02, "north", 52.25,
                "checkIn", checkIn.toString(), "checkOut", checkOut)).get("/api/listings");
        assertJsonResponse(dated, "/api/listings", "get", 200);
        var pricedCard = dated.jsonPath().<Map<String, Object>>getList("listings").stream()
                .filter(row -> listingId.equals(row.get("id"))).findFirst().orElseThrow();
        assertThat(pricedCard.get("price")).isEqualTo(issued.jsonPath().getMap("price"));
        String overlappingQuote = request().contentType(JSON).body(Map.of(
                "checkIn", checkIn.plusDays(1).toString(), "checkOut", checkIn.plusDays(3).toString()))
                .post(ISSUE_QUOTE, listingId).then().statusCode(201).extract().path("id");

        String quoteLocation = issued.getHeader("Location");
        assertThat(quoteLocation).isEqualTo("/api/stay-quotes/" + quoteId);
        var retrieved = request().get(quoteLocation);
        assertContractResponse(retrieved, READ_QUOTE, "get", 200, "application/json");
        assertThat(retrieved.jsonPath().getMap("$")).isEqualTo(issued.jsonPath().getMap("$"));

        var held = requestAs(renter).put(ACCEPT_QUOTE, quoteId);
        assertContractResponse(held, ACCEPT_QUOTE, "put", 200, "application/json");
        assertThat(held.jsonPath().getLong("totalGrosz")).isEqualTo(issued.jsonPath().getLong("price.totalGrosz"));

        var overlap = requestAs(renter).put(ACCEPT_QUOTE, overlappingQuote);
        assertContractResponse(overlap, ACCEPT_QUOTE, "put", 409, "application/problem+json");

        var activeHolds = requestAs(renter).get("/api/renter/holds");
        assertJsonResponse(activeHolds, "/api/renter/holds", "get", 200);
        assertThat(activeHolds.jsonPath().getList("quoteId", String.class)).contains(quoteId);

        var locationPath = "/api/renter/bookings/{id}/location";
        requestAs(renter).get(locationPath, quoteId).then().statusCode(404);

        var payment = requestAs(renter).contentType(JSON).body(Map.of("outcome", "APPROVE"))
                .put("/api/renter/bookings/{id}", quoteId);
        assertJsonResponse(payment, "/api/renter/bookings/{id}", "put", 200);

        var bookings = await().atMost(ofSeconds(15)).pollInterval(ofMillis(250)).until(
                () -> requestAs(renter).get("/api/renter/bookings"),
                response -> response.statusCode() == 200
                        && response.jsonPath().<Map<String, Object>>getList("$").stream()
                                .anyMatch(row -> quoteId.equals(row.get("id")) && "CONFIRMED".equals(row.get("status"))));
        assertJsonResponse(bookings, "/api/renter/bookings", "get", 200);

        var replay = requestAs(renter).contentType(JSON).body(Map.of("outcome", "APPROVE"))
                .put("/api/renter/bookings/{id}", quoteId);
        assertJsonResponse(replay, "/api/renter/bookings/{id}", "put", 200);
        assertThat(replay.jsonPath().getString("id")).isEqualTo(quoteId);
        assertThat(replay.jsonPath().getString("status")).isEqualTo("CONFIRMED");

        var confirmed = requestAs(owner).get("/api/owner/listings/{id}/bookings", listingId);
        assertJsonResponse(confirmed, "/api/owner/listings/{id}/bookings", "get", 200);
        List<Map<String, Object>> stays = confirmed.jsonPath().getList("$");
        assertThat(stays).containsExactly(Map.of(
                "checkIn", checkIn.toString(), "checkOut", checkOut, "currency", "PLN", "totalGrosz", 50_000));

        var location = requestAs(renter).get(locationPath, quoteId);
        assertJsonResponse(location, locationPath, "get", 200);
        assertThat(location.getHeader("Cache-Control")).contains("no-store");
        assertThat(location.jsonPath().getString("address")).isEqualTo("Fictional 9, Warsaw");
        assertThat(location.jsonPath().getDouble("longitude")).isCloseTo(21.013, within(0.000002));

        var cancelled = requestAs(renter).put("/api/renter/bookings/{id}/cancellation", quoteId);
        assertJsonResponse(cancelled, "/api/renter/bookings/{id}/cancellation", "put", 200);
        assertThat(cancelled.jsonPath().getString("status")).isEqualTo("CANCELLED");
        requestAs(renter).get(locationPath, quoteId).then().statusCode(404);
        assertContractResponse(requestAs(renter).put(ACCEPT_QUOTE, overlappingQuote),
                ACCEPT_QUOTE, "put", 200, "application/json");
        setPublication(owner, listingId, false);
    }

    @Test(groups = "smoke")
    public void changedPriceRequiresFreshQuote() {
        var owner = signIn(deployment.owner);
        var renter = signIn(deployment.renter);
        String listingId = createDraft(owner, "Price change smoke listing");
        setPublication(owner, listingId, true);
        var checkIn = LocalDate.now().plusDays(14);
        String quoteId = request().contentType(JSON)
                .body(Map.of("checkIn", checkIn.toString(), "checkOut", checkIn.plusDays(2).toString()))
                .post(ISSUE_QUOTE, listingId)
                .then().statusCode(201).extract().path("id");
        setPublication(owner, listingId, false);
        var updated = requestAs(owner).contentType(JSON).body(Map.of(
                        "title", "Price change smoke listing", "longitude", 21.013, "latitude", 52.249,
                        "nightlyRatePln", 300))
                .put("/api/owner/listings/{id}", listingId);
        assertJsonResponse(updated, "/api/owner/listings/{id}", "put", 200);

        setPublication(owner, listingId, true);

        var rejected = requestAs(renter).put(ACCEPT_QUOTE, quoteId);
        assertContractResponse(rejected, ACCEPT_QUOTE, "put", 412, "application/problem+json");
    }

    @Test(groups = "smoke")
    public void concurrentMessageRetriesAcknowledgeOneStoredMessage() throws Exception {
        var owner = signIn(deployment.owner);
        var renter = signIn(deployment.renter);
        var retryingRenter = signIn(deployment.renter);
        String listingId = createDraft(owner, "Messaging smoke listing");
        setPublication(owner, listingId, true);

        var openPath = "/api/renter/conversations/{id}";
        var opened = requestAs(renter).put(openPath, listingId);
        assertJsonResponse(opened, openPath, "put", 200);
        String conversationId = opened.path("id");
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
        String listing = createDraft(owner, "Read position smoke listing");
        setPublication(owner, listing, true);
        String conversation = requestAs(renter).put("/api/renter/conversations/{id}", listing)
                .then().statusCode(200).extract().path("id");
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
        setPublication(owner, listing, false);
    }

    @Test(groups = "smoke")
    public void conversationStreamWakesOwnerToReadCommittedMessage() throws Exception {
        var owner = signIn(deployment.owner);
        var renter = signIn(deployment.renter);
        String listing = createDraft(owner, "Live messaging smoke listing");
        setPublication(owner, listing, true);
        String conversation = requestAs(renter).put("/api/renter/conversations/{id}", listing)
                .then().statusCode(200).extract().path("id");
        var subscribe = subscribe(owner, conversation);

        try (var client = HttpClient.newHttpClient(); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var stream = client.send(subscribe, HttpResponse.BodyHandlers.ofInputStream());
            try (var reader = new BufferedReader(new InputStreamReader(stream.body(), StandardCharsets.UTF_8))) {
                assertThat(stream.statusCode()).isEqualTo(200);
                assertThat(stream.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/event-stream");
                assertThat(executor.submit(reader::readLine).get(5, TimeUnit.SECONDS)).startsWith(":");

                String body = "Is parking available on site?";
                var send = executor.submit(() -> requestAs(renter).contentType(JSON).body(Map.of("body", body))
                        .put("/api/conversations/{id}/messages/{clientMessageId}", conversation, UUID.randomUUID()));
                String hint = executor.submit(() -> {
                    for (String line; (line = reader.readLine()) != null;) {
                        if (line.matches("event: ?messages-changed")) {
                            return reader.readLine();
                        }
                    }
                    return "";
                }).get(5, TimeUnit.SECONDS);
                assertThat(hint).startsWith("data:");
                assertThat(hint.substring("data:".length()).stripLeading()).isEqualTo("1");
                var history = requestAs(owner).queryParam("after", 0).get("/api/conversations/{id}/messages", conversation);
                history.then().statusCode(200);
                assertThat(history.jsonPath().getList("body", String.class)).containsExactly(body);
                send.get(10, TimeUnit.SECONDS).then().statusCode(200);
            }
        }
    }

    @Test(groups = "smoke")
    public void logoutClosesAnEstablishedConversationStream() throws Exception {
        var owner = signIn(deployment.owner);
        var renter = signIn(deployment.renter);
        String listing = createDraft(owner, "Signed-out messaging smoke listing");
        setPublication(owner, listing, true);
        String conversation = requestAs(renter).put("/api/renter/conversations/{id}", listing)
                .then().statusCode(200).extract().path("id");
        var subscription = subscribe(owner, conversation);

        try (var client = HttpClient.newHttpClient(); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var stream = client.send(subscription, HttpResponse.BodyHandlers.ofInputStream());
            try (var reader = new BufferedReader(new InputStreamReader(stream.body(), StandardCharsets.UTF_8))) {
                assertThat(stream.statusCode()).isEqualTo(200);
                assertThat(executor.submit(reader::readLine).get(5, TimeUnit.SECONDS)).startsWith(":");

                requestAs(owner).redirects().follow(false).post("/logout").then().statusCode(302);
                requestAs(renter).contentType(JSON).body(Map.of("body", "Sent after sign-out"))
                        .put("/api/conversations/{id}/messages/{clientMessageId}", conversation, UUID.randomUUID())
                        .then().statusCode(200);
                boolean endedWithoutEvents = executor.submit(() -> {
                    try {
                        return reader.lines().noneMatch(line -> line.startsWith("event:"));
                    } catch (UncheckedIOException closed) {
                        // The client can report abrupt EOF when logout invalidates an open stream.
                        assertThat(closed).hasRootCauseInstanceOf(EOFException.class);
                        return true;
                    }
                }).get(10, TimeUnit.SECONDS);
                assertThat(endedWithoutEvents).isTrue();
                request().header("Cookie", subscription.headers().firstValue("Cookie").orElseThrow())
                        .get("/api/conversations/{id}/messages", conversation).then().statusCode(401);
                assertThat(client.send(subscription, HttpResponse.BodyHandlers.discarding()).statusCode())
                        .isEqualTo(401);
            }
        }
    }

    private HttpRequest subscribe(Session owner, String conversation) {
        return HttpRequest.newBuilder(URI.create(BASE_URL + "/api/conversations/" + conversation + "/events"))
                .header("Accept", "text/event-stream")
                .header("Cookie", "JSESSIONID=" + owner.cookies().getCookies().getValue("JSESSIONID"))
                .timeout(ofSeconds(10)).build();
    }

    @Test(groups = "smoke")
    public void ownerCanAddAndRemoveCalendarBlock() {
        var owner = signIn(deployment.owner);
        var listingId = createDraft(owner, "Calendar smoke listing");
        var path = "/api/owner/listings/{id}/blocks";
        var checkIn = LocalDate.now().plusDays(14);
        var created = requestAs(owner).contentType(JSON)
                .body(Map.of("checkIn", checkIn.toString(), "checkOut", checkIn.plusDays(2).toString()))
                .post(path, listingId);
        assertJsonResponse(created, path, "post", 201);
        String blockId = created.path("id");

        var blocks = requestAs(owner).get(path, listingId);
        assertJsonResponse(blocks, path, "get", 200);
        assertThat(blocks.jsonPath().getList("id", String.class)).containsExactly(blockId);

        var deletePath = path + "/{blockId}";
        var deleted = requestAs(owner).delete(deletePath, listingId, blockId);
        assertThat(contract.path("paths").path(deletePath).path("delete").path("responses").has("204")).isTrue();
        deleted.then().statusCode(204);
        assertThat(deleted.asString()).isEmpty();
    }

    private void assertJsonResponse(Response response, String path, String method, int status) {
        assertContractResponse(response, path, method, status, "application/json");
    }

    private void assertContractResponse(Response response, String path, String method, int status, String mediaType) {
        response.then().statusCode(status).contentType(mediaType);
        var responseSchema = responseDefinition(path, method, status).path("content").path(mediaType).path("schema");
        assertThat(responseSchema.isObject()).as("Response schema for %s %s (%s)", method, path, status).isTrue();

        var schema = yaml.createObjectNode();
        schema.setAll((ObjectNode) responseSchema);
        schema.set("components", contract.required("components"));
        var errors = schemas.getSchema(schema).validate(response.asString(), InputFormat.JSON,
                context -> context.executionConfig(config -> config.formatAssertionsEnabled(true)));
        assertThat(errors).as("Response for %s %s (%s)", method, path, status).isEmpty();
    }

    private JsonNode responseDefinition(String path, String method, int status) {
        var response = contract.path("paths").path(path).path(method).path("responses").path(Integer.toString(status));
        if (response.has("$ref")) {
            response = contract.at(response.path("$ref").asString().substring(1));
        }
        assertThat(response.isObject()).as("Response for %s %s (%s) is documented", method, path, status).isTrue();
        return response;
    }

    private String createDraft(Session owner, String title) {
        var created = requestAs(owner).contentType(JSON).body(Map.of(
                        "title", title, "longitude", 21.013, "latitude", 52.249, "nightlyRatePln", 250))
                .post("/api/owner/listings");
        assertJsonResponse(created, "/api/owner/listings", "post", 201);
        return created.path("id");
    }

    private void setPublication(Session owner, String listingId, boolean published) {
        var path = "/api/owner/listings/{id}/publication";
        var response = deployment.setPublication(owner, listingId, published);
        assertJsonResponse(response, path, "put", 200);
    }

    private Session signIn(DemoAccount account) {
        var session = deployment.signIn(account);
        assertJsonResponse(session.response(), account.sessionEndpoint(), "get", 200);
        return session;
    }
}
