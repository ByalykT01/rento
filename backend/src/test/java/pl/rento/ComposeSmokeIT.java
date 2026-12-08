package pl.rento;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.restassured.filter.cookie.CookieFilter;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import static io.restassured.RestAssured.given;
import static io.restassured.config.HttpClientConfig.httpClientConfig;
import static io.restassured.config.RestAssuredConfig.config;
import static io.restassured.http.ContentType.HTML;
import static io.restassured.http.ContentType.JSON;
import static java.time.Duration.ofMillis;
import static java.time.Duration.ofSeconds;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;

public class ComposeSmokeIT {
    private static final Pattern FRONTEND_BUNDLE = Pattern.compile("<script[^>]+src=\"(/assets/[^\"]+\\.js)\"");
    private static final String ISSUE_QUOTE = "/api/listings/{id}/stay-quotes";
    private static final String READ_QUOTE = "/api/stay-quotes/{id}";
    private static final String ACCEPT_QUOTE = "/api/renter/holds/{quoteId}";

    private final String baseUrl = "http://127.0.0.1:" + System.getenv().getOrDefault("RENTO_PORT", "8080");
    private final YAMLMapper yaml = new YAMLMapper();
    private final SchemaRegistry schemas = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private JsonNode contract;
    private DemoAccount ownerAccount;
    private DemoAccount renterAccount;

    @BeforeClass(alwaysRun = true)
    public void loadDemoSettings() throws IOException {
        contract = yaml.readTree(Path.of("..", "docs", "rento.openapi.yaml").toFile());
        var demoSettings = new Properties();
        try (var settings = Files.newBufferedReader(Path.of("..", ".env.example"))) {
            demoSettings.load(settings);
        }
        ownerAccount = new DemoAccount(demoSettings.getProperty("RENTO_OWNER_USERNAME"),
                demoSettings.getProperty("RENTO_OWNER_PASSWORD"), "/api/owner/session");
        renterAccount = new DemoAccount(demoSettings.getProperty("RENTO_RENTER_USERNAME"),
                demoSettings.getProperty("RENTO_RENTER_PASSWORD"), "/api/renter/session");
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
        var owner = signIn(ownerAccount);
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
    public void approvedPaymentConfirmsBooking() {
        var owner = signIn(ownerAccount);
        var draft = requestAs(owner).contentType(JSON).body(Map.of(
                        "title", "Checkout smoke listing", "nightlyRatePln", 250, "privateLocation",
                        Map.of("address", "Fictional 9, Warsaw", "longitude", 21.013, "latitude", 52.249)))
                .post("/api/owner/listings");
        assertJsonResponse(draft, "/api/owner/listings", "post", 201);
        assertThat(draft.jsonPath().getString("privateLocation.address")).isEqualTo("Fictional 9, Warsaw");
        String listingId = draft.path("id");
        setPublication(owner, listingId, true);
        var publicResults = request().queryParams(Map.of("west", 21.01, "south", 52.245, "east", 21.02, "north", 52.25))
                .get("/api/listings").then().statusCode(200).extract().response();
        var publicPin = publicResults.jsonPath().<Map<String, Object>>getList("listings").stream()
                .filter(row -> listingId.equals(row.get("id"))).findFirst().orElseThrow();
        assertThat(publicPin).containsOnlyKeys("id", "title", "longitude", "latitude");
        assertThat(((Number) publicPin.get("longitude")).doubleValue()).isCloseTo(21.0125, within(0.000002));
        assertThat(request().get("/api/listings/{id}", listingId).asString())
                .doesNotContain("privateLocation", "Fictional 9, Warsaw");
        LocalDate checkIn = LocalDate.now().plusDays(14);
        String checkOut = checkIn.plusDays(2).toString();
        var renter = signIn(renterAccount);
        var estimate = request().queryParam("checkIn", checkIn.toString()).queryParam("checkOut", checkOut)
                .get("/api/listings/{id}/stay-estimate", listingId);
        assertJsonResponse(estimate, "/api/listings/{id}/stay-estimate", "get", 200);
        var issued = request().contentType(JSON)
                .body(Map.of("checkIn", checkIn.toString(), "checkOut", checkOut))
                .post(ISSUE_QUOTE, listingId);
        assertContractResponse(issued, ISSUE_QUOTE, "post", 201, "application/json");
        String quoteId = issued.path("id");

        String quoteLocation = issued.getHeader("Location");
        assertThat(quoteLocation).isEqualTo("/api/stay-quotes/" + quoteId);
        var retrieved = request().get(quoteLocation);
        assertContractResponse(retrieved, READ_QUOTE, "get", 200, "application/json");
        assertThat(retrieved.jsonPath().getMap("$")).isEqualTo(issued.jsonPath().getMap("$"));

        var held = requestAs(renter).put(ACCEPT_QUOTE, quoteId);
        assertContractResponse(held, ACCEPT_QUOTE, "put", 200, "application/json");
        assertThat(held.jsonPath().getLong("totalGrosz")).isEqualTo(issued.jsonPath().getLong("price.totalGrosz"));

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
    }

    @Test(groups = "smoke")
    public void changedPriceRequiresFreshQuote() {
        var owner = signIn(ownerAccount);
        var renter = signIn(renterAccount);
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
    public void ownerCanAddAndRemoveCalendarBlock() {
        var owner = signIn(ownerAccount);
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
        var responseSchema = contract.path("paths").path(path).path(method).path("responses")
                .path(Integer.toString(status)).path("content").path(mediaType).path("schema");
        assertThat(responseSchema.isObject()).as("Response schema for %s %s (%s)", method, path, status).isTrue();

        var schema = yaml.createObjectNode();
        schema.setAll((ObjectNode) responseSchema);
        schema.set("components", contract.required("components"));
        var errors = schemas.getSchema(schema).validate(response.asString(), InputFormat.JSON,
                context -> context.executionConfig(config -> config.formatAssertionsEnabled(true)));
        assertThat(errors).as("Response for %s %s (%s)", method, path, status).isEmpty();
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
        var response = requestAs(owner).contentType(JSON).body(Map.of("published", published)).put(path, listingId);
        assertJsonResponse(response, path, "put", 200);
    }

    private Session signIn(DemoAccount account) {
        var cookies = new CookieFilter();
        request().filter(cookies).redirects().follow(false).csrf(baseUrl + "/login")
                .formParam("username", account.username()).formParam("password", account.password())
                .when().post("/login").then().statusCode(302);

        var response = request().filter(cookies).accept(JSON).get(account.sessionEndpoint());
        assertJsonResponse(response, account.sessionEndpoint(), "get", 200);
        var session = response.jsonPath();
        assertThat(session.getString("username")).isEqualTo(account.username());
        return new Session(cookies, session.getString("csrfHeader"), session.getString("csrfToken"));
    }

    private RequestSpecification requestAs(Session session) {
        return request().filter(session.cookies()).header(session.csrfHeader(), session.csrfToken());
    }

    private RequestSpecification request() {
        return given().baseUri(baseUrl).config(config().httpClient(httpClientConfig()
                .connectTimeout(ofSeconds(10)).readTimeout(ofSeconds(10))));
    }

    private record DemoAccount(String username, String password, String sessionEndpoint) {}

    private record Session(CookieFilter cookies, String csrfHeader, String csrfToken) {}
}
