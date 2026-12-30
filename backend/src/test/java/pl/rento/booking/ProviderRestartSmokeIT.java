package pl.rento.booking;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.codeborne.selenide.SelenideDriver;
import pl.rento.smoke.framework.BrowserConfiguration;
import pl.rento.smoke.steps.AuthenticationSteps;
import pl.rento.smoke.pages.NavigationHeader;
import pl.rento.smoke.pages.ProviderCheckoutPage;
import pl.rento.smoke.pages.TripsPage;
import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.restassured.filter.cookie.CookieFilter;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.openqa.selenium.WindowType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.testng.annotations.Test;
import pl.rento.inventory.StayAdmission;
import pl.rento.testing.ListingFixture;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.text;
import static io.restassured.RestAssured.given;
import static io.restassured.http.ContentType.JSON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

public class ProviderRestartSmokeIT {
    private static final String ATTEMPT = "/api/renter/bookings/{id}/payment-attempt";
    private static final String PASSWORD = "restart-test-password";
    private static final String RENTER = "renter-first";
    private static final String OWNER = "test-owner";
    private static final String OTHER = "renter-second";
    private static final Duration WAIT = Duration.ofSeconds(30);

    @Test(groups = "smoke")
    public void capturedPaymentSurvivesProcessDeathAndBrowserRefresh() throws Exception {
        try (var environment = RestartEnvironment.create("provider_restart_");
             var provider = new FakePaymentServer()) {
            var jdbc = environment.jdbc();
            Stay stay;
            try (var app = environment.start(provider.url(), "before")) {
                stay = holdStayWithCompetingQuote(app, jdbc);
                interruptCaptureAfterBrowserReturn(app, provider, stay.booking());
            }

            provider.releaseCaptureResponse();
            provider.pauseReads();
            expireCaptureLeaseAndHold(jdbc, stay.booking());
            try (var app = environment.start(provider.url(), "after")) {
                recoverCaptureAndInterruptRefund(app, provider, jdbc, stay);
            }

            provider.releaseRefundResponse();
            expireRefundReviewDeadline(jdbc, stay.booking());
            try (var app = environment.start(provider.url(), "refund-after")) {
                verifyReviewedRefund(app, provider, jdbc, stay);
            }
        }
    }

    private record Stay(UUID listing, UUID booking, String competing, Map<String, String> dates) {}

    private Stay holdStayWithCompetingQuote(App app, JdbcClient jdbc) {
        var arrival = StayAdmission.today().plusDays(7);
        var departure = arrival.plusDays(2);
        var dates = Map.of("checkIn", arrival.toString(), "checkOut", departure.toString());
        UUID listing = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        jdbc.sql("""
                UPDATE listings SET private_address = 'Fictional 9, Warsaw',
                    exact_location = ST_SetSRID(ST_MakePoint(21.013, 52.249), 4326) WHERE id = ?
                """).param(listing).update();
        String competing = quote(app.url(), listing, dates);
        ListingFixture.overrideRate(jdbc, listing, arrival.plusDays(1), departure, 35_000);
        UUID booking = UUID.fromString(quote(app.url(), listing, dates));
        var renter = signIn(app.url(), RENTER, "/api/renter/session");
        renter.request().put("/api/renter/holds/{id}", booking).then().statusCode(200);
        // Restore the competitor's price before checkout. Recovery and refund must use the held terms.
        jdbc.sql("DELETE FROM listing_rates WHERE unit_id = ?").param(listing).update();
        return new Stay(listing, booking, competing, dates);
    }

    private void interruptCaptureAfterBrowserReturn(App app, FakePaymentServer provider, UUID booking) throws Exception {
        var renter = signIn(app.url(), RENTER, "/api/renter/session");
        var browser = browser(app.url());
        var trips = new TripsPage(browser);
        try {
            signIn(browser);
            trips.startCheckout();
            await().atMost(WAIT).until(() -> provider.ledger.intentId(booking) != null);
            trips.continueToPaymentLink().shouldBe(com.codeborne.selenide.Condition.visible);
            browser.refresh();
            trips.continueToPayment();
            new ProviderCheckoutPage(browser).content().shouldHave(text("Test provider checkout"));
            browser.open("/");
            trips.heading().shouldHave(exactText("Trips"));
            assertThat(browser.getWebDriver().getCurrentUrl()).contains("hold=" + booking);
            trips.continueToPaymentLink().shouldBe(com.codeborne.selenide.Condition.visible);
            provider.ledger.setState(provider.ledger.intentId(booking), PaymentProvider.State.AUTHORIZED);
            assertThat(provider.awaitCapture()).isTrue();
            trips.booking("Warsaw test studio").root()
                    .shouldHave(text("Payment pending"));
            assertContract(renter.request().get(ATTEMPT, booking), "CAPTURE_PENDING");
            assertThat(provider.ledger.captureCount()).isEqualTo(1);
            app.kill();
        } finally {
            browser.close();
        }
    }

    private void expireCaptureLeaseAndHold(JdbcClient jdbc, UUID booking) {
        jdbc.sql("UPDATE reservation_holds SET expires_at = clock_timestamp() - interval '1 minute' WHERE quote_id = ?")
                .param(booking).update();
        jdbc.sql("""
                UPDATE payment_operations SET lease_until = clock_timestamp(), next_run_at = clock_timestamp()
                WHERE booking_id = ? AND kind = 'CAPTURE'
                """).param(booking).update();
    }

    private void recoverCaptureAndInterruptRefund(App app, FakePaymentServer provider, JdbcClient jdbc, Stay stay) throws Exception {
        UUID booking = stay.booking();
        var browser = browser(app.url());
        var trips = new TripsPage(browser);
        try {
            signIn(browser);
            var card = trips.booking("Warsaw test studio");
            card.root().shouldHave(text("Payment pending"));
            browser.open("/trips?hold=" + booking + "&status=SUCCESS");
            card.root().shouldHave(text("Payment pending"));
            card.showAddressButton().shouldNot(com.codeborne.selenide.Condition.exist);
            var other = signIn(app.url(), OTHER, "/api/renter/session");
            var owner = signIn(app.url(), OWNER, "/api/owner/session");
            var renter = signIn(app.url(), RENTER, "/api/renter/session");
            assertPendingInventory(stay, other, owner, renter);

            provider.resumeReads();
            assertRecoveredBooking(stay, jdbc, card, other, owner, renter);
            assertThat(provider.ledger.captureCount()).isOne();

            cancelAcrossTabs(browser, trips, card, renter, booking, provider);
            other.request().put("/api/renter/holds/{id}", stay.competing()).then().statusCode(200);
            renter.request().get("/api/renter/bookings/{id}/location", booking).then().statusCode(404);
            app.kill();
        } finally {
            browser.close();
        }
    }

    private void assertPendingInventory(Stay stay, Session other, Session owner, Session renter) {
        other.request().put("/api/renter/holds/{id}", stay.competing()).then().statusCode(409);
        other.request().get(ATTEMPT, stay.booking()).then().statusCode(404);
        owner.request().contentType(JSON).body(stay.dates())
                .post("/api/owner/listings/{id}/blocks", stay.listing()).then().statusCode(409);
        renter.request().get("/api/renter/bookings/{id}/location", stay.booking()).then().statusCode(404);
    }

    private void assertRecoveredBooking(Stay stay, JdbcClient jdbc, TripsPage.BookingCard card,
                                        Session other, Session owner, Session renter) {
        UUID booking = stay.booking();
        UUID listing = stay.listing();
        card.root().shouldHave(text("Confirmed"));
        card.showAddress();
        card.root().shouldHave(text("Fictional 9, Warsaw"));
        other.request().get("/api/renter/bookings/{id}/location", booking).then().statusCode(404);
        assertContract(renter.request().get(ATTEMPT, booking), "CAPTURED");
        assertThat(owner.request().get("/api/owner/listings/{id}/bookings", listing)
                .then().statusCode(200).extract().jsonPath().getList("$")).hasSize(1);
        assertThat(jdbc.sql("SELECT hold_id FROM unit_calendar WHERE unit_id = ?")
                .param(listing).query(UUID.class).list()).containsExactly(booking);
    }

    private void cancelAcrossTabs(SelenideDriver browser, TripsPage trips, TripsPage.BookingCard card,
                                  Session renter, UUID booking, FakePaymentServer provider) throws Exception {
        String firstTab = browser.getWebDriver().getWindowHandle();
        browser.getWebDriver().switchTo().newWindow(WindowType.TAB);
        browser.open("/trips");
        card.root().shouldHave(text("Confirmed"));
        var cancellation = renter.request().put("/api/renter/bookings/{id}/cancellation", booking);
        assertBookingContract(cancellation);
        var cancelled = cancellation.jsonPath();
        assertThat(cancelled.getString("refund.status")).isEqualTo("PENDING");
        assertThat(cancelled.getLong("refund.totalGrosz")).isEqualTo(60_000);
        assertThat(provider.awaitRefund()).isTrue();
        browser.refresh();
        card.root().shouldHave(text("Refund"), text("Pending"));
        browser.getWebDriver().close();
        browser.getWebDriver().switchTo().window(firstTab);
        trips.refreshTrips();
        card.root().shouldHave(text("Refund"), text("Pending"));
        card.root().shouldNotHave(text("Fictional 9, Warsaw"));
        card.showAddressButton().shouldNot(com.codeborne.selenide.Condition.exist);
    }

    private void expireRefundReviewDeadline(JdbcClient jdbc, UUID booking) {
        jdbc.sql("""
                UPDATE payment_refunds SET lease_until = clock_timestamp(), next_run_at = clock_timestamp(),
                    reconciliation_started_at = clock_timestamp() - interval '2 days' WHERE booking_id = ?
                """)
                .param(booking).update();
    }

    private void verifyReviewedRefund(App app, FakePaymentServer provider, JdbcClient jdbc, Stay stay) throws Exception {
        UUID booking = stay.booking();
        var browser = browser(app.url());
        var trips = new TripsPage(browser);
        try {
            signIn(browser);
            var card = trips.booking("Warsaw test studio");
            card.root().shouldHave(text("Cancelled"), text("Under review"));
            assertThat(RefundReviewFixture.resume(jdbc, booking, "retrieve")).isOne();
            await().atMost(WAIT).until(() -> "REFUNDED".equals(jdbc.sql(
                    "SELECT status FROM payment_refunds WHERE booking_id = ?").param(booking).query(String.class).single()));
            trips.refreshTrips();
            card.root().shouldHave(text("Cancelled"), text("Refunded"));
            var renter = signIn(app.url(), RENTER, "/api/renter/session");
            var replayResponse = renter.request().put("/api/renter/bookings/{id}/cancellation", booking);
            assertBookingContract(replayResponse);
            var replay = replayResponse.jsonPath();
            assertThat(replay.getString("refund.status")).isEqualTo("REFUNDED");
            assertThat(provider.refundCount()).isOne();
            assertThat(jdbc.sql("SELECT hold_id FROM unit_calendar WHERE unit_id = ?")
                    .param(stay.listing()).query(UUID.class).list()).containsExactly(UUID.fromString(stay.competing()));
        } finally {
            browser.close();
        }
    }

    @Test(groups = "smoke")
    public void exceptionalCaptureRefundSurvivesProcessDeath() throws Exception {
        try (var environment = RestartEnvironment.create("exception_restart_");
             var provider = new FakePaymentServer()) {
            var jdbc = environment.jdbc();
            UUID booking;
            try (var app = environment.start(provider.url(), "exception-before")) {
                UUID listing = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
                var dates = Map.of("checkIn", StayAdmission.today().plusDays(7).toString(),
                        "checkOut", StayAdmission.today().plusDays(9).toString());
                booking = UUID.fromString(quote(app.url(), listing, dates));
                var renter = signIn(app.url(), RENTER, "/api/renter/session");
                renter.request().put("/api/renter/holds/{id}", booking).then().statusCode(200);
                interruptRefundAfterExpiry(app, provider, jdbc, booking, renter);
            }
            provider.releaseRefundResponse();
            jdbc.sql("UPDATE payment_refunds SET lease_until = clock_timestamp(), next_run_at = clock_timestamp() WHERE booking_id = ?")
                    .param(booking).update();
            try (var app = environment.start(provider.url(), "exception-after")) {
                var browser = browser(app.url());
                var trips = new TripsPage(browser);
                try {
                    signIn(browser);
                    trips.booking("Warsaw test studio").root()
                            .shouldHave(text("Booking could not be fulfilled"), text("Refunded"))
                            .shouldNotHave(text("A full refund is owed"));
                    assertThat(provider.refundCount()).isOne();
                } finally {
                    browser.close();
                }
            }
        }
    }

    private void interruptRefundAfterExpiry(App app, FakePaymentServer provider, JdbcClient jdbc,
                                            UUID booking, Session renter) throws Exception {
        var browser = browser(app.url());
        var trips = new TripsPage(browser);
        try {
            provider.pauseReads();
            signIn(browser);
            trips.startCheckout();
            await().atMost(WAIT).until(() -> provider.ledger.intentId(booking) != null);
            trips.continueToPaymentLink().shouldBe(com.codeborne.selenide.Condition.visible);
            jdbc.sql("UPDATE reservation_holds SET expires_at = clock_timestamp() - interval '1 minute' WHERE quote_id = ?")
                    .param(booking).update();
            browser.open("/trips?hold=" + booking);
            trips.content().shouldHave(text("Awaiting authorization"));
            trips.continueToPaymentLink().shouldNot(com.codeborne.selenide.Condition.exist);
            provider.ledger.setState(provider.ledger.intentId(booking), PaymentProvider.State.CAPTURED);
            provider.resumeReads();
            assertThat(provider.awaitRefund()).isTrue();
            trips.booking("Warsaw test studio").root()
                    .shouldHave(text("Booking could not be fulfilled"), text("Refund"), text("Pending"));
            renter.request().get("/api/renter/bookings/{id}/location", booking).then().statusCode(404);
            assertThat(provider.ledger.captureCount()).isZero();
            app.kill();
        } finally {
            browser.close();
        }
    }

    private record RestartEnvironment(String dbUrl, String scopedUrl, String schema, Path roster, Path web)
            implements AutoCloseable {
        static RestartEnvironment create(String schemaPrefix) throws IOException {
            String schema = schemaPrefix + UUID.randomUUID().toString().replace("-", "");
            String dbUrl = System.getenv("RENTO_TEST_DB_URL");
            assertThat(dbUrl).isNotBlank();
            String scopedUrl = dbUrl + (dbUrl.contains("?") ? "&" : "?") + "currentSchema=" + schema + ",public";
            Path web = Path.of(System.getProperty("rento.provider.smoke.web", "../web/dist")).toAbsolutePath();
            assertThat(web.resolve("index.html")).exists();
            String hash = new BCryptPasswordEncoder().encode(PASSWORD);
            Path roster = Files.createTempFile("rento-provider-test-accounts-", ".txt");
            try {
                Files.writeString(roster, "OWNER " + OWNER + " {bcrypt}" + hash + "\nRENTER " + RENTER
                        + " {bcrypt}" + hash + "\nRENTER " + OTHER + " {bcrypt}" + hash + "\n");
                return new RestartEnvironment(dbUrl, scopedUrl, schema, roster, web);
            } catch (IOException failure) {
                Files.deleteIfExists(roster);
                throw failure;
            }
        }

        JdbcClient jdbc() {
            return database(scopedUrl);
        }

        App start(String provider, String phase) throws IOException {
            return ProviderRestartSmokeIT.start(scopedUrl, schema, roster, web, provider, phase);
        }

        @Override
        public void close() throws IOException {
            try {
                database(dbUrl).sql("DROP SCHEMA IF EXISTS " + schema + " CASCADE").update();
            } finally {
                Files.deleteIfExists(roster);
            }
        }
    }

    private static JdbcClient database(String url) {
        return JdbcClient.create(new DriverManagerDataSource(url,
                System.getenv().getOrDefault("DB_USER", "rento"), System.getenv().getOrDefault("DB_PASSWORD", "rento")));
    }

    private static String quote(String base, UUID listing, Map<String, String> dates) {
        return given().baseUri(base).contentType(JSON).body(dates).post("/api/listings/{id}/stay-quotes", listing)
                .then().statusCode(201).extract().path("id");
    }

    private static Session signIn(String base, String user, String endpoint) {
        var cookies = new CookieFilter();
        given().baseUri(base).filter(cookies).redirects().follow(false).csrf(base + "/login")
                .formParam("username", user).formParam("password", PASSWORD).post("/login").then().statusCode(302);
        var session = given().baseUri(base).filter(cookies).get(endpoint)
                .then().statusCode(200).extract().jsonPath();
        return new Session(base, cookies, session.getString("csrfHeader"), session.getString("csrfToken"));
    }

    private static void signIn(SelenideDriver browser) {
        new AuthenticationSteps(browser).signIn(RENTER, PASSWORD);
        new NavigationHeader(browser).openTrips();
    }

    private static SelenideDriver browser(String url) {
        return new SelenideDriver(BrowserConfiguration.chrome(url, "1440x1000", WAIT.toMillis()));
    }

    private static void assertBookingContract(Response response) {
        response.then().statusCode(200).contentType(JSON);
        var contract = new YAMLMapper().readTree(Path.of("..", "docs", "rento.openapi.yaml").toFile());
        var schema = (ObjectNode) contract.at("/components/schemas/Booking").deepCopy();
        schema.set("components", contract.required("components"));
        var registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        assertThat(registry.getSchema(schema).validate(response.asString(), InputFormat.JSON)).isEmpty();
    }

    private static void assertContract(Response response, String state) {
        response.then().statusCode(200).header("Cache-Control", "no-store").contentType(JSON);
        var yaml = new YAMLMapper();
        var contract = yaml.readTree(Path.of("..", "docs", "rento.openapi.yaml").toFile());
        var schema = (ObjectNode) contract.at("/components/responses/PaymentAttempt/content/application~1json/schema").deepCopy();
        schema.set("components", contract.required("components"));
        var registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        assertThat(registry.getSchema(schema).validate(response.asString(), InputFormat.JSON)).isEmpty();
        assertThat(response.jsonPath().getString("status")).isEqualTo(state);
        assertThat(response.jsonPath().getLong("totalGrosz")).isEqualTo(60_000);
    }

    private static App start(String dbUrl, String schema, Path roster, Path web, String provider, String phase) throws IOException {
        Path port = Files.createTempFile("rento-provider-port-", ".txt");
        Path log = Path.of("target", "provider-restart-" + phase + ".log");
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                PaymentTestApplication.class.getName(), "--spring.profiles.active=private-staging",
                "--server.port=0", "--spring.datasource.url=" + dbUrl, "--spring.flyway.default-schema=" + schema,
                "--spring.jpa.properties.hibernate.default_schema=" + schema,
                "--RENTO_STAGING_ACCOUNTS_FILE=" + roster, "--spring.web.resources.static-locations=" + web.toUri(),
                "--test.port-file=" + port, "--test.provider-url=" + provider,
                "--rento.demo.capture.enabled=false", "--rento.provider.cancellation.enabled=true");
        for (String key : java.util.List.of("RENTO_OWNER_USERNAME", "RENTO_OWNER_PASSWORD", "RENTO_RENTER_USERNAME", "RENTO_RENTER_PASSWORD")) {
            builder.environment().remove(key);
        }
        var process = builder.redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            await().atMost(WAIT).until(() -> {
                if (!process.isAlive()) throw new IllegalStateException("Test application exited. See " + log);
                return Files.size(port) > 0;
            });
            return new App(process, "http://127.0.0.1:" + Files.readString(port), port);
        } catch (RuntimeException failure) {
            process.destroyForcibly();
            Files.deleteIfExists(port);
            throw failure;
        }
    }

    private record Session(String base, CookieFilter cookies, String csrfHeader, String csrfToken) {
        RequestSpecification request() {
            return given().baseUri(base).filter(cookies).header(csrfHeader, csrfToken);
        }
    }

    private record App(Process process, String url, Path port) implements AutoCloseable {
        void kill() throws InterruptedException {
            process.destroyForcibly();
            assertThat(process.waitFor(10, TimeUnit.SECONDS)).isTrue();
        }

        @Override public void close() throws Exception {
            if (process.isAlive()) kill();
            Files.deleteIfExists(port);
        }
    }
}
