package pl.rento;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

import io.restassured.filter.cookie.CookieFilter;
import io.restassured.specification.RequestSpecification;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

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
    private final String baseUrl = "http://127.0.0.1:" + System.getenv().getOrDefault("RENTO_PORT", "8080");
    private DemoAccount ownerAccount;
    private DemoAccount renterAccount;

    @BeforeClass(alwaysRun = true)
    public void loadDemoSettings() throws IOException {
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
        publish(owner, listingId);

        request().when().get("/api/listings/{id}", listingId)
                .then().statusCode(200).body("title", equalTo("Publication smoke listing"));
    }

    @Test(groups = "smoke")
    public void approvedPaymentConfirmsBooking() {
        var owner = signIn(ownerAccount);
        String listingId = createDraft(owner, "Checkout smoke listing");
        publish(owner, listingId);
        LocalDate checkIn = LocalDate.now().plusDays(14);
        String checkOut = checkIn.plusDays(2).toString();
        var renter = signIn(renterAccount);
        String quoteId = request().filter(renter.cookies()).contentType(JSON)
                .body(Map.of("checkIn", checkIn.toString(), "checkOut", checkOut))
                .when().post("/api/listings/{id}/stay-quotes", listingId)
                .then().statusCode(201).extract().path("id");
        requestAs(renter).when().put("/api/renter/holds/{id}", quoteId)
                .then().statusCode(200);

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

    private String createDraft(Session owner, String title) {
        return requestAs(owner).contentType(JSON).body(Map.of(
                        "title", title, "longitude", 21.013, "latitude", 52.249, "nightlyRatePln", 250))
                .when().post("/api/owner/listings")
                .then().statusCode(201).extract().path("id");
    }

    private void publish(Session owner, String listingId) {
        requestAs(owner).contentType(JSON).body(Map.of("published", true))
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
                .setParam("http.connection.timeout", 10_000).setParam("http.socket.timeout", 10_000)));
    }

    private record DemoAccount(String username, String password, String sessionEndpoint) {}

    private record Session(CookieFilter cookies, String csrfHeader, String csrfToken) {}
}
