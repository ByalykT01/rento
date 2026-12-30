package pl.rento.smoke;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;

import io.restassured.filter.cookie.CookieFilter;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;

import static io.restassured.RestAssured.given;
import static io.restassured.config.HttpClientConfig.httpClientConfig;
import static io.restassured.config.RestAssuredConfig.config;
import static io.restassured.http.ContentType.JSON;
import static java.time.Duration.ofSeconds;
import static org.assertj.core.api.Assertions.assertThat;

final class SmokeDeployment {
    static final String BASE_URL = "http://127.0.0.1:" + System.getenv().getOrDefault("RENTO_PORT", "8080");

    final DemoAccount owner;
    final DemoAccount renter;

    SmokeDeployment() throws IOException {
        var settings = new Properties();
        try (var reader = Files.newBufferedReader(Path.of("..", ".env.example"))) {
            settings.load(reader);
        }
        owner = new DemoAccount(settings.getProperty("RENTO_OWNER_USERNAME"),
                settings.getProperty("RENTO_OWNER_PASSWORD"), "/api/owner/session");
        renter = new DemoAccount(settings.getProperty("RENTO_RENTER_USERNAME"),
                settings.getProperty("RENTO_RENTER_PASSWORD"), "/api/renter/session");
    }

    Response createPrivateDraft(Session ownerSession, String title, String address) {
        return requestAs(ownerSession).contentType(JSON).body(Map.of(
                "title", title, "nightlyRatePln", 250, "privateLocation",
                Map.of("address", address, "longitude", 21.013, "latitude", 52.249)))
                .post("/api/owner/listings");
    }

    Response setPublication(Session ownerSession, String listingId, boolean published) {
        return requestAs(ownerSession).contentType(JSON).body(Map.of(
                        "published", published, "expectedRevision", listingRevision(ownerSession, listingId)))
                .put("/api/owner/listings/{id}/publication", listingId);
    }

    long listingRevision(Session ownerSession, String listingId) {
        return requestAs(ownerSession).get("/api/owner/listings").then().statusCode(200)
                .extract().jsonPath().param("listingId", listingId).getLong("find { it.id == listingId }.revision");
    }

    Session signIn(DemoAccount account) {
        var cookies = new CookieFilter();
        request().filter(cookies).redirects().follow(false).csrf(BASE_URL + "/login")
                .formParam("username", account.username()).formParam("password", account.password())
                .when().post("/login").then().statusCode(302);

        var response = request().filter(cookies).accept(JSON).get(account.sessionEndpoint());
        response.then().statusCode(200);
        var session = response.jsonPath();
        assertThat(session.getString("username")).isEqualTo(account.username());
        return new Session(cookies, session.getString("csrfHeader"), session.getString("csrfToken"), response);
    }

    static RequestSpecification requestAs(Session session) {
        return request().filter(session.cookies()).header(session.csrfHeader(), session.csrfToken());
    }

    static RequestSpecification request() {
        return given().baseUri(BASE_URL).config(config().httpClient(httpClientConfig()
                .connectTimeout(ofSeconds(10)).readTimeout(ofSeconds(10))));
    }

    record DemoAccount(String username, String password, String sessionEndpoint) {}

    record Session(CookieFilter cookies, String csrfHeader, String csrfToken, Response response) {}
}
