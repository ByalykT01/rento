package pl.rento.smoke;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.http.ContentType.JSON;
import static pl.rento.smoke.SmokeDeployment.requestAs;

final class BrowserFixtures implements AutoCloseable {
    private final SmokeDeployment deployment;
    private final List<String> listings = new ArrayList<>();
    private final Map<String, String> calendarBlocks = new LinkedHashMap<>();
    private SmokeDeployment.Session owner;

    BrowserFixtures(SmokeDeployment deployment) {
        this.deployment = deployment;
    }

    SmokeDeployment.Session owner() {
        if (owner == null) owner = deployment.signIn(deployment.owner);
        return owner;
    }

    String draft(String title, String address) {
        String id = deployment.createPrivateDraft(owner(), title, address)
                .then().statusCode(201).extract().path("id");
        listings.add(id);
        return id;
    }

    String publishedListing(String title, String address) {
        String id = draft(title, address);
        deployment.setPublication(owner(), id, true).then().statusCode(200);
        return id;
    }

    String publishedMapPin(String title) {
        return publishedMapPin(title, 2, 250);
    }

    String publishedMapPin(String title, int maxGuests, int nightlyRatePln) {
        String id = requestAs(owner()).contentType(JSON).body(Map.of(
                "title", title, "longitude", 21.071, "latitude", 52.211,
                "maxGuests", maxGuests, "nightlyRatePln", nightlyRatePln))
                .post("/api/owner/listings").then().statusCode(201).extract().path("id");
        listings.add(id);
        deployment.setPublication(owner(), id, true).then().statusCode(200);
        return id;
    }

    void unpublish(String listing) {
        deployment.setPublication(owner(), listing, false).then().statusCode(200);
    }

    void changePublishedNightlyRate(String listing, String title, String address, int nightlyRatePln) {
        unpublish(listing);
        requestAs(owner()).contentType(JSON).body(Map.of("title", title, "nightlyRatePln", nightlyRatePln,
                        "expectedRevision", deployment.listingRevision(owner(), listing),
                        "privateLocation", Map.of("address", address, "longitude", 21.013, "latitude", 52.249)))
                .put("/api/owner/listings/{id}", listing).then().statusCode(200);
        deployment.setPublication(owner(), listing, true).then().statusCode(200);
    }

    String blockDates(String listing, LocalDate checkIn, LocalDate checkOut) {
        String block = requestAs(owner()).contentType(JSON)
                .body(Map.of("checkIn", checkIn.toString(), "checkOut", checkOut.toString()))
                .post("/api/owner/listings/{id}/blocks", listing).then().statusCode(201).extract().path("id");
        calendarBlocks.put(block, listing);
        return block;
    }

    void removeBlock(String listing, String block) {
        requestAs(owner()).delete("/api/owner/listings/{id}/blocks/{blockId}", listing, block).then().statusCode(204);
        calendarBlocks.remove(block);
    }

    void holdStay(SmokeDeployment.Session renter, String listing, LocalDate checkIn, LocalDate checkOut) {
        String quote = requestAs(renter).contentType(JSON)
                .body(Map.of("checkIn", checkIn.toString(), "checkOut", checkOut.toString()))
                .post("/api/listings/{id}/stay-quotes", listing).then().statusCode(201).extract().path("id");
        requestAs(renter).put("/api/renter/holds/{quoteId}", quote).then().statusCode(200);
    }

    List<String> heldListingIds(SmokeDeployment.Session renter) {
        return requestAs(renter).get("/api/renter/holds").then().statusCode(200)
                .extract().jsonPath().getList("unitId", String.class);
    }

    String conversation(SmokeDeployment.Session renter, String listing) {
        return requestAs(renter).put("/api/renter/conversations/{id}", listing)
                .then().statusCode(200).extract().path("id");
    }

    void sendMessage(SmokeDeployment.Session sender, String conversation, String body) {
        sendMessage(sender, conversation, body, UUID.randomUUID());
    }

    void sendMessage(SmokeDeployment.Session sender, String conversation, String body, UUID clientId) {
        requestAs(sender).contentType(JSON).body(Map.of("body", body))
                .put("/api/conversations/{id}/messages/{clientMessageId}", conversation, clientId)
                .then().statusCode(200);
    }

    @Override
    public void close() {
        // Attempt every cleanup even if one request fails.
        var failures = new ArrayList<Throwable>();
        for (var entry : new LinkedHashMap<>(calendarBlocks).entrySet()) {
            try {
                removeBlock(entry.getValue(), entry.getKey());
            } catch (RuntimeException | AssertionError failure) {
                failures.add(failure);
            }
        }
        for (String id : listings) {
            try {
                unpublish(id);
            } catch (RuntimeException | AssertionError failure) {
                failures.add(failure);
            }
        }
        if (!failures.isEmpty()) {
            var failure = new AssertionError("Browser fixture cleanup failed");
            failures.forEach(failure::addSuppressed);
            throw failure;
        }
    }
}
