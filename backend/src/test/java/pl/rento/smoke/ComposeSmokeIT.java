package pl.rento.smoke;

import java.time.LocalDate;
import java.util.Map;
import java.util.regex.Pattern;

import org.testng.annotations.Test;

import static io.restassured.http.ContentType.HTML;
import static io.restassured.http.ContentType.JSON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static pl.rento.smoke.SmokeDeployment.request;
import static pl.rento.smoke.SmokeDeployment.requestAs;

public class ComposeSmokeIT extends ApiSmokeScenario {
    private static final Pattern FRONTEND_BUNDLE = Pattern.compile("<script[^>]+src=\"(/assets/[^\"]+\\.js)\"");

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
                "expectedRevision", deployment.listingRevision(owner, id),
                "longitude", eastPoint, "latitude", latitude)).put("/api/owner/listings/{id}", id);
        assertJsonResponse(moved, "/api/owner/listings/{id}", "put", 200);
        setPublication(owner, id, true);
        assertThat(tile(path, zoom, westTile, y)).isEmpty();
        assertThat(tile(path, zoom, eastTile, y)).isNotEmpty();
        assertThat(tile(path, zoom - 1, eastTile / 2, y / 2)).isNotEmpty();
        setPublication(owner, id, false);
    }

    @Test(groups = "smoke")
    public void overviewRejectsOutOfRangeTiles() {
        String path = "/api/overview/{z}/{x}/{y}.mvt";
        assertContractResponse(request().get(path, 5, 0, 0), path, "get", 400, "application/problem+json");
        assertContractResponse(request().get(path, 12, 4096, 0), path, "get", 400, "application/problem+json");
    }

    private byte[] tile(String path, int zoom, int x, int y) {
        return request().get(path, zoom, x, y).then().statusCode(200)
                .contentType("application/vnd.mapbox-vector-tile")
                .header("Cache-Control", containsString("no-store")).extract().asByteArray();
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
        responseDefinition(deletePath, "delete", 204);
        deleted.then().statusCode(204);
        assertThat(deleted.asString()).isEmpty();
    }
}
