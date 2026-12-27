package pl.rento.smoke;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.UUID;

import javax.imageio.ImageIO;

import io.restassured.response.Response;
import org.testng.annotations.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.rento.smoke.SmokeDeployment.request;
import static pl.rento.smoke.SmokeDeployment.requestAs;

public class PhotoApiSmokeIT extends ApiSmokeScenario {
    private static final String OWNER_PHOTOS = "/api/owner/listings/{id}/photos";
    private static final String OWNER_PHOTO = OWNER_PHOTOS + "/{photoId}";
    private static final String PHOTO_PREVIEW = OWNER_PHOTO + "/preview";
    private static final String PUBLIC_PHOTO = "/api/listings/{id}/photos/{photoId}";

    @Test(groups = "smoke")
    public void photoRequestsReportAuthenticationAndFormatErrors() {
        var owner = signIn(deployment.owner);
        String listing = createDraft(owner, "Photo contract " + UUID.randomUUID());
        assertContractResponse(request().get(OWNER_PHOTOS, listing), OWNER_PHOTOS, "get", 401,
                "application/problem+json");
        var unsupported = requestAs(owner).multiPart("file", "other.txt", new byte[]{1, 2, 3}, "text/plain")
                .put(OWNER_PHOTO, listing, UUID.randomUUID());
        assertContractResponse(unsupported, OWNER_PHOTO, "put", 415, "application/problem+json");
    }

    @Test(groups = "smoke")
    public void replayingAnUploadKeepsOnePhoto() throws IOException {
        var owner = signIn(deployment.owner);
        String listing = createDraft(owner, "Photo contract " + UUID.randomUUID());
        UUID photo = UUID.randomUUID();
        byte[] source = photoSource();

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
    }

    @Test(groups = "smoke")
    public void photoResponsesMatchOpenApiAcrossPublicationAndRemoval() throws IOException {
        var owner = signIn(deployment.owner);
        String listing = createDraft(owner, "Photo contract " + UUID.randomUUID());
        UUID photo = UUID.randomUUID();
        byte[] source = photoSource();

        var uploaded = requestAs(owner).multiPart("file", "photo.png", source, "image/png")
                .put(OWNER_PHOTO, listing, photo);
        assertJsonResponse(uploaded, OWNER_PHOTO, "put", 201);
        byte[] preview = assertPhotoResponse(requestAs(owner).get(PHOTO_PREVIEW, listing, photo), PHOTO_PREVIEW);
        assertContractResponse(request().get(PUBLIC_PHOTO, listing, photo), PUBLIC_PHOTO, "get", 404,
                "application/problem+json");

        setPublication(owner, listing, true);
        assertPublishedPhoto(listing, photo, preview, uploaded);
        setPublication(owner, listing, false);

        assertThat(responseDefinition(OWNER_PHOTO, "delete", 204).path("content").isMissingNode()).isTrue();
        var removed = requestAs(owner).delete(OWNER_PHOTO, listing, photo);
        removed.then().statusCode(204);
        assertThat(removed.asByteArray()).isEmpty();
        assertContractResponse(requestAs(owner).get(PHOTO_PREVIEW, listing, photo), PHOTO_PREVIEW, "get", 404,
                "application/problem+json");
        setPublication(owner, listing, true);
        assertContractResponse(request().get(PUBLIC_PHOTO, listing, photo), PUBLIC_PHOTO, "get", 404,
                "application/problem+json");
    }

    private byte[] photoSource() throws IOException {
        var png = new ByteArrayOutputStream();
        assertThat(ImageIO.write(new BufferedImage(48, 32, BufferedImage.TYPE_INT_RGB), "png", png)).isTrue();
        return png.toByteArray();
    }

    private void assertPublishedPhoto(String listing, UUID photo, byte[] preview, Response uploaded) throws IOException {
        var detail = request().get("/api/listings/{id}", listing);
        assertJsonResponse(detail, "/api/listings/{id}", "get", 200);
        assertThat(detail.jsonPath().getList("photos.id", String.class)).containsExactly(photo.toString());
        byte[] published = assertPhotoResponse(request().get(PUBLIC_PHOTO, listing, photo), PUBLIC_PHOTO);
        assertThat(published).containsExactly(preview);
        var image = ImageIO.read(new ByteArrayInputStream(published));
        assertThat(image).isNotNull();
        assertThat(image.getWidth()).isEqualTo(uploaded.jsonPath().getInt("width"));
        assertThat(image.getHeight()).isEqualTo(uploaded.jsonPath().getInt("height"));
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
}
