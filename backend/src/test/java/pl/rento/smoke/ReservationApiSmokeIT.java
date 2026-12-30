package pl.rento.smoke;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import io.restassured.response.Response;
import org.testng.annotations.Test;
import pl.rento.smoke.SmokeDeployment.Session;

import static io.restassured.http.ContentType.JSON;
import static java.time.Duration.ofMillis;
import static java.time.Duration.ofSeconds;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;
import static pl.rento.smoke.SmokeDeployment.request;
import static pl.rento.smoke.SmokeDeployment.requestAs;

public class ReservationApiSmokeIT extends ApiSmokeScenario {
    private static final String LOCATION = "/api/renter/bookings/{id}/location";
    private static final String ISSUE_QUOTE = "/api/listings/{id}/stay-quotes";
    private static final String READ_QUOTE = "/api/stay-quotes/{id}";
    private static final String ACCEPT_QUOTE = "/api/renter/holds/{quoteId}";

    @Test(groups = "smoke")
    public void publicSearchHidesTheExactAddress() {
        String listingId = publishPrivateListing(signIn(deployment.owner));

        var publicResults = request().queryParams(Map.of("west", 21.01, "south", 52.245, "east", 21.02, "north", 52.25))
                .get("/api/listings").then().statusCode(200).extract().response();
        var publicPin = publicResults.jsonPath().<Map<String, Object>>getList("listings").stream()
                .filter(row -> listingId.equals(row.get("id"))).findFirst().orElseThrow();
        assertThat(publicPin).containsOnlyKeys("id", "title", "longitude", "latitude", "price");
        assertThat(publicPin.get("price")).isNull();
        assertThat(((Number) publicPin.get("longitude")).doubleValue()).isCloseTo(21.0125, within(0.000002));
        assertThat(request().get("/api/listings/{id}", listingId).asString())
                .doesNotContain("privateLocation", "Fictional 9, Warsaw");
    }

    @Test(groups = "smoke")
    public void datedSearchAndRetrievedQuoteAgreeOnPrice() {
        String listingId = publishPrivateListing(signIn(deployment.owner));
        LocalDate checkIn = LocalDate.now().plusDays(14);
        String checkOut = checkIn.plusDays(2).toString();
        var estimate = request().queryParam("checkIn", checkIn.toString()).queryParam("checkOut", checkOut)
                .get("/api/listings/{id}/stay-estimate", listingId);
        assertJsonResponse(estimate, "/api/listings/{id}/stay-estimate", "get", 200);
        var issued = issueQuote(listingId, checkIn, checkOut);
        String quoteId = issued.path("id");
        var dated = request().queryParams(Map.of("west", 21.01, "south", 52.245, "east", 21.02, "north", 52.25,
                "checkIn", checkIn.toString(), "checkOut", checkOut)).get("/api/listings");
        assertJsonResponse(dated, "/api/listings", "get", 200);
        var pricedCard = dated.jsonPath().<Map<String, Object>>getList("listings").stream()
                .filter(row -> listingId.equals(row.get("id"))).findFirst().orElseThrow();
        assertThat(pricedCard.get("price")).isEqualTo(issued.jsonPath().getMap("price"));
        String quoteLocation = issued.getHeader("Location");
        assertThat(quoteLocation).isEqualTo("/api/stay-quotes/" + quoteId);
        var retrieved = request().get(quoteLocation);
        assertContractResponse(retrieved, READ_QUOTE, "get", 200, "application/json");
        assertThat(retrieved.jsonPath().getMap("$")).isEqualTo(issued.jsonPath().getMap("$"));
    }

    @Test(groups = "smoke")
    public void approvedPaymentConfirmsBooking() {
        var owner = signIn(deployment.owner);
        String listingId = publishPrivateListing(owner);
        LocalDate checkIn = LocalDate.now().plusDays(14);
        String checkOut = checkIn.plusDays(2).toString();
        var renter = signIn(deployment.renter);
        var issued = issueQuote(listingId, checkIn, checkOut);
        String quoteId = issued.path("id");
        String overlappingQuote = request().contentType(JSON).body(Map.of(
                "checkIn", checkIn.plusDays(1).toString(), "checkOut", checkIn.plusDays(3).toString()))
                .post(ISSUE_QUOTE, listingId).then().statusCode(201).extract().path("id");

        var held = requestAs(renter).put(ACCEPT_QUOTE, quoteId);
        assertContractResponse(held, ACCEPT_QUOTE, "put", 200, "application/json");
        assertThat(held.jsonPath().getLong("totalGrosz")).isEqualTo(issued.jsonPath().getLong("price.totalGrosz"));

        var overlap = requestAs(renter).put(ACCEPT_QUOTE, overlappingQuote);
        assertContractResponse(overlap, ACCEPT_QUOTE, "put", 409, "application/problem+json");

        var activeHolds = requestAs(renter).get("/api/renter/holds");
        assertJsonResponse(activeHolds, "/api/renter/holds", "get", 200);
        assertThat(activeHolds.jsonPath().getList("quoteId", String.class)).contains(quoteId);

        requestAs(renter).get(LOCATION, quoteId).then().statusCode(404);

        approveAndAwaitConfirmation(renter, quoteId);
        assertApprovalReplay(renter, quoteId);
        assertOwnerStay(owner, listingId, checkIn, checkOut);
        assertPrivateAddress(renter, quoteId);

        var cancelled = requestAs(renter).put("/api/renter/bookings/{id}/cancellation", quoteId);
        assertJsonResponse(cancelled, "/api/renter/bookings/{id}/cancellation", "put", 200);
        assertThat(cancelled.jsonPath().getString("status")).isEqualTo("CANCELLED");
        requestAs(renter).get(LOCATION, quoteId).then().statusCode(404);
        assertContractResponse(requestAs(renter).put(ACCEPT_QUOTE, overlappingQuote),
                ACCEPT_QUOTE, "put", 200, "application/json");
        setPublication(owner, listingId, false);
    }

    private String publishPrivateListing(Session owner) {
        var draft = deployment.createPrivateDraft(owner, "Checkout smoke listing", "Fictional 9, Warsaw");
        assertJsonResponse(draft, "/api/owner/listings", "post", 201);
        assertThat(draft.jsonPath().getString("privateLocation.address")).isEqualTo("Fictional 9, Warsaw");
        String listingId = draft.path("id");
        setPublication(owner, listingId, true);
        return listingId;
    }

    private void approveAndAwaitConfirmation(Session renter, String quoteId) {
        var payment = requestAs(renter).contentType(JSON).body(Map.of("outcome", "APPROVE"))
                .put("/api/renter/bookings/{id}", quoteId);
        assertJsonResponse(payment, "/api/renter/bookings/{id}", "put", 200);

        var bookings = await().atMost(ofSeconds(15)).pollInterval(ofMillis(250)).until(
                () -> requestAs(renter).get("/api/renter/bookings"),
                response -> response.statusCode() == 200
                        && response.jsonPath().<Map<String, Object>>getList("$").stream()
                                .anyMatch(row -> quoteId.equals(row.get("id")) && "CONFIRMED".equals(row.get("status"))));
        assertJsonResponse(bookings, "/api/renter/bookings", "get", 200);
    }

    private void assertApprovalReplay(Session renter, String quoteId) {
        var replay = requestAs(renter).contentType(JSON).body(Map.of("outcome", "APPROVE"))
                .put("/api/renter/bookings/{id}", quoteId);
        assertJsonResponse(replay, "/api/renter/bookings/{id}", "put", 200);
        assertThat(replay.jsonPath().getString("id")).isEqualTo(quoteId);
        assertThat(replay.jsonPath().getString("status")).isEqualTo("CONFIRMED");
    }

    private void assertOwnerStay(Session owner, String listingId, LocalDate checkIn, String checkOut) {
        var confirmed = requestAs(owner).get("/api/owner/listings/{id}/bookings", listingId);
        assertJsonResponse(confirmed, "/api/owner/listings/{id}/bookings", "get", 200);
        List<Map<String, Object>> stays = confirmed.jsonPath().getList("$");
        assertThat(stays).containsExactly(Map.of(
                "checkIn", checkIn.toString(), "checkOut", checkOut, "currency", "PLN", "totalGrosz", 50_000));
    }

    private void assertPrivateAddress(Session renter, String quoteId) {
        var location = requestAs(renter).get(LOCATION, quoteId);
        assertJsonResponse(location, LOCATION, "get", 200);
        assertThat(location.getHeader("Cache-Control")).contains("no-store");
        assertThat(location.jsonPath().getString("address")).isEqualTo("Fictional 9, Warsaw");
        assertThat(location.jsonPath().getDouble("longitude")).isCloseTo(21.013, within(0.000002));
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
                        "nightlyRatePln", 300, "expectedRevision", deployment.listingRevision(owner, listingId)))
                .put("/api/owner/listings/{id}", listingId);
        assertJsonResponse(updated, "/api/owner/listings/{id}", "put", 200);

        setPublication(owner, listingId, true);

        var rejected = requestAs(renter).put(ACCEPT_QUOTE, quoteId);
        assertContractResponse(rejected, ACCEPT_QUOTE, "put", 412, "application/problem+json");
    }

    private Response issueQuote(String listingId, LocalDate checkIn, String checkOut) {
        var issued = request().contentType(JSON)
                .body(Map.of("checkIn", checkIn.toString(), "checkOut", checkOut))
                .post(ISSUE_QUOTE, listingId);
        assertContractResponse(issued, ISSUE_QUOTE, "post", 201, "application/json");
        return issued;
    }
}
