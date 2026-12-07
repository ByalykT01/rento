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
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasEntry;
import static org.hamcrest.Matchers.hasItem;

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
        contract = yaml.readTree(Path.of("..", "docs", "quote-and-hold.openapi.yaml").toFile());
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
        request().when().get("/api/status")
                .then().statusCode(200).body("status", equalTo("ok"));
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

        request().when().get("/api/listings/{id}", listingId)
                .then().statusCode(200).body("title", equalTo("Publication smoke listing"));
    }

    @Test(groups = "smoke")
    public void approvedPaymentConfirmsBooking() {
        var owner = signIn(ownerAccount);
        String listingId = createDraft(owner, "Checkout smoke listing");
        setPublication(owner, listingId, true);
        LocalDate checkIn = LocalDate.now().plusDays(14);
        String checkOut = checkIn.plusDays(2).toString();
        var renter = signIn(renterAccount);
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

        requestAs(renter).contentType(JSON).body(Map.of("outcome", "APPROVE"))
                .when().put("/api/renter/bookings/{id}", quoteId)
                .then().statusCode(200);

        await().atMost(ofSeconds(15)).pollInterval(ofMillis(250)).untilAsserted(() ->
                requestAs(renter).when().get("/api/renter/bookings")
                        .then().statusCode(200).body("$", hasItem(allOf(
                                hasEntry("id", quoteId), hasEntry("status", "CONFIRMED")))));

        List<Map<String, Object>> stays = requestAs(owner)
                .when().get("/api/owner/listings/{id}/bookings", listingId)
                .then().statusCode(200).extract().jsonPath().getList("$");
        assertThat(stays).containsExactly(Map.of(
                "checkIn", checkIn.toString(), "checkOut", checkOut, "currency", "PLN", "totalGrosz", 50_000));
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
        requestAs(owner).contentType(JSON).body(Map.of(
                        "title", "Price change smoke listing", "longitude", 21.013, "latitude", 52.249,
                        "nightlyRatePln", 300))
                .put("/api/owner/listings/{id}", listingId)
                .then().statusCode(200);

        setPublication(owner, listingId, true);

        var rejected = requestAs(renter).put(ACCEPT_QUOTE, quoteId);
        assertContractResponse(rejected, ACCEPT_QUOTE, "put", 412, "application/problem+json");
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
        return requestAs(owner).contentType(JSON).body(Map.of(
                        "title", title, "longitude", 21.013, "latitude", 52.249, "nightlyRatePln", 250))
                .when().post("/api/owner/listings")
                .then().statusCode(201).extract().path("id");
    }

    private void setPublication(Session owner, String listingId, boolean published) {
        requestAs(owner).contentType(JSON).body(Map.of("published", published))
                .when().put("/api/owner/listings/{id}/publication", listingId)
                .then().statusCode(200);
    }

    private Session signIn(DemoAccount account) {
        var cookies = new CookieFilter();
        request().filter(cookies).redirects().follow(false).csrf(baseUrl + "/login")
                .formParam("username", account.username()).formParam("password", account.password())
                .when().post("/login").then().statusCode(302);

        var session = request().filter(cookies).accept(JSON).get(account.sessionEndpoint())
                .then().statusCode(200).body("username", equalTo(account.username())).extract().jsonPath();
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
