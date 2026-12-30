package pl.rento.owner;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import javax.imageio.ImageIO;

import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.exif.GpsDirectory;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.testng.AbstractTransactionalTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testng.annotations.Test;
import pl.rento.testing.PostgisIntegration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.IMAGE_JPEG;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@PostgisIntegration
public class OwnerListingPhotosPostgisTest extends AbstractTransactionalTestNGSpringContextTests {
    private static final String OWNER = "test-owner";
    private static final String OTHER = "other-owner";
    private static final String OWNER_PHOTOS = "/api/owner/listings/{id}/photos";
    private static final String OWNER_PHOTO = OWNER_PHOTOS + "/{photoId}";
    private static final String PREVIEW = OWNER_PHOTO + "/preview";
    private static final String PUBLIC_PHOTO = "/api/listings/{id}/photos/{photoId}";

    @Autowired MockMvc mvc;
    @Autowired EntityManager entities;

    @Test(groups = {"integration", "regression"})
    public void thumbnailKeepsAspectRatioAndFollowsPublicationAndRemoval() throws Exception {
        UUID listing = createListing();
        UUID photo = UUID.randomUUID();
        var source = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(800, 400, BufferedImage.TYPE_INT_RGB), "png", source);
        upload(listing, photo, source.toByteArray(), OWNER).andExpect(status().isCreated());

        mvc.perform(get(PUBLIC_PHOTO, listing, photo).param("thumbnail", "true")).andExpect(status().isNotFound());
        publish(listing, true);
        byte[] preview = mvc.perform(get(PUBLIC_PHOTO, listing, photo).param("thumbnail", "true"))
                .andExpect(status().isOk()).andExpect(content().contentType(IMAGE_JPEG))
                .andReturn().getResponse().getContentAsByteArray();
        var image = ImageIO.read(new ByteArrayInputStream(preview));
        assertThat(image.getWidth()).isEqualTo(256);
        assertThat(image.getHeight()).isEqualTo(128);

        publish(listing, false);
        mvc.perform(delete(OWNER_PHOTO, listing, photo).with(user(OWNER).roles("OWNER")).with(csrf()))
                .andExpect(status().isNoContent());
        publish(listing, true);
        mvc.perform(get(PUBLIC_PHOTO, listing, photo).param("thumbnail", "true")).andExpect(status().isNotFound());
    }

    @Test(groups = {"integration", "regression"})
    public void previewAppliesOrientationAndStripsLocationMetadata() throws Exception {
        UUID listing = createListing();
        UUID photo = UUID.randomUUID();
        byte[] source = orientedJpeg();
        var gps = ImageMetadataReader.readMetadata(new ByteArrayInputStream(source))
                .getFirstDirectoryOfType(GpsDirectory.class);
        assertThat(gps.getGeoLocation()).isNotNull();
        upload(listing, photo, source, OWNER).andExpect(status().isCreated())
                .andExpect(jsonPath("$.width").value(12)).andExpect(jsonPath("$.height").value(24));

        byte[] processed = mvc.perform(get(PREVIEW, listing, photo).with(user(OWNER).roles("OWNER")))
                .andExpect(status().isOk()).andExpect(content().contentType(IMAGE_JPEG))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(processed, StandardCharsets.ISO_8859_1)).doesNotContain("Exif");
        var image = ImageIO.read(new ByteArrayInputStream(processed));
        assertThat(new Color(image.getRGB(6, 4)).getRed()).isGreaterThan(200);
        assertThat(new Color(image.getRGB(6, 20)).getBlue()).isGreaterThan(200);
    }

    @Test(groups = {"integration", "regression"})
    public void replayedUploadRequiresIdenticalContent() throws Exception {
        UUID listing = createListing();
        UUID photo = UUID.randomUUID();
        byte[] source = orientedJpeg();
        upload(listing, photo, source, OWNER).andExpect(status().isCreated());

        upload(listing, photo, source, OWNER).andExpect(status().isOk());
        upload(listing, photo, png(), OWNER).andExpect(status().isConflict());
        mvc.perform(get(OWNER_PHOTOS, listing).with(user(OWNER).roles("OWNER")))
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test(groups = {"integration", "regression"})
    public void otherOwnersCannotAccessOrDeleteDraftPhotos() throws Exception {
        UUID listing = createListing();
        UUID photo = UUID.randomUUID();
        upload(listing, photo, png(), OWNER).andExpect(status().isCreated());

        mvc.perform(get(OWNER_PHOTOS, listing).with(user(OTHER).roles("OWNER"))).andExpect(status().isNotFound());
        mvc.perform(get(PREVIEW, listing, photo).with(user(OTHER).roles("OWNER"))).andExpect(status().isNotFound());
        mvc.perform(delete(OWNER_PHOTO, listing, photo).with(user(OTHER).roles("OWNER")).with(csrf()))
                .andExpect(status().isNotFound());
        mvc.perform(get(OWNER_PHOTOS, listing).with(user(OWNER).roles("OWNER")))
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test(groups = {"integration", "regression"})
    public void deletingADraftPhotoRequiresCsrf() throws Exception {
        UUID listing = createListing();
        UUID photo = UUID.randomUUID();
        upload(listing, photo, png(), OWNER).andExpect(status().isCreated());

        mvc.perform(delete(OWNER_PHOTO, listing, photo).with(user(OWNER).roles("OWNER")))
                .andExpect(status().isForbidden());
        mvc.perform(delete(OWNER_PHOTO, listing, photo).with(user(OWNER).roles("OWNER")).with(csrf()))
                .andExpect(status().isNoContent());
    }

    @Test(groups = {"integration", "regression"})
    public void onlyPublishedPhotosArePublicAndReadOnly() throws Exception {
        UUID listing = createListing();
        UUID photo = UUID.randomUUID();
        upload(listing, photo, png(), OWNER).andExpect(status().isCreated());

        mvc.perform(get(PUBLIC_PHOTO, listing, photo)).andExpect(status().isNotFound());
        byte[] processed = mvc.perform(get(PREVIEW, listing, photo).with(user(OWNER).roles("OWNER")))
                .andExpect(status().isOk()).andExpect(content().contentType(IMAGE_JPEG))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray();
        publish(listing, true);
        mvc.perform(get("/api/listings/{id}", listing)).andExpect(status().isOk())
                .andExpect(jsonPath("$.photos[0].id").value(photo.toString()));
        mvc.perform(get(PUBLIC_PHOTO, listing, photo))
                .andExpect(status().isOk()).andExpect(content().bytes(processed))
                .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get(PUBLIC_PHOTO, createListing(), photo)).andExpect(status().isNotFound());
        upload(listing, UUID.randomUUID(), png(), OWNER).andExpect(status().isConflict());
        mvc.perform(delete(OWNER_PHOTO, listing, photo).with(user(OWNER).roles("OWNER")).with(csrf()))
                .andExpect(status().isConflict());

        publish(listing, false);
        mvc.perform(get(PUBLIC_PHOTO, listing, photo)).andExpect(status().isNotFound());
    }

    @Test(groups = {"integration", "regression"})
    public void publicationRequiresTheCurrentPhotoSetAndReplaysKeepItsRevision() throws Exception {
        UUID listing = createListing();
        UUID photo = UUID.randomUUID();
        byte[] source = png();
        upload(listing, photo, source, OWNER).andExpect(status().isCreated());
        upload(listing, photo, source, OWNER).andExpect(status().isOk());
        publication(listing, true, 0).andExpect(status().isConflict());
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(delete(OWNER_PHOTO, listing, photo).with(user(OWNER).roles("OWNER")).with(csrf()))
                    .andExpect(status().isNoContent());
        }
        publication(listing, true, 1).andExpect(status().isConflict());
        publication(listing, true, 2).andExpect(status().isOk());
    }

    @Test(groups = {"integration", "regression"})
    public void removedPhotoCannotBeRestoredByReplayingUpload() throws Exception {
        UUID listing = createListing();
        UUID photo = UUID.randomUUID();
        byte[] source = orientedJpeg();
        upload(listing, photo, source, OWNER).andExpect(status().isCreated());
        publish(listing, true);
        publish(listing, false);

        mvc.perform(delete(OWNER_PHOTO, listing, photo).with(user(OWNER).roles("OWNER")).with(csrf()))
                .andExpect(status().isNoContent());
        upload(listing, photo, source, OWNER).andExpect(status().isConflict());
        publish(listing, true);
        mvc.perform(get(PUBLIC_PHOTO, listing, photo)).andExpect(status().isNotFound());
        mvc.perform(get("/api/listings/{id}", listing)).andExpect(jsonPath("$.photos").isEmpty());
    }

    @Test(groups = {"integration", "regression"})
    public void invalidOrUnauthorizedUploadsAreRejected() throws Exception {
        UUID listing = createListing();
        byte[] source = png();
        upload(listing, UUID.randomUUID(), source, OTHER).andExpect(status().isNotFound());
        upload(listing, UUID.randomUUID(), "<svg/>".getBytes(StandardCharsets.UTF_8), OWNER)
                .andExpect(status().isUnsupportedMediaType());
        upload(listing, UUID.randomUUID(), new byte[8 * 1024 * 1024 + 1], OWNER)
                .andExpect(status().is(413));
    }

    @Test(groups = {"integration", "regression"})
    public void replaysAndRemovalRespectThePhotoLimit() throws Exception {
        UUID listing = createListing();
        byte[] source = png();
        UUID first = UUID.randomUUID();
        upload(listing, first, source, OWNER).andExpect(status().isCreated());
        for (int count = 1; count < 12; count++) {
            upload(listing, UUID.randomUUID(), source, OWNER).andExpect(status().isCreated());
        }
        upload(listing, UUID.randomUUID(), source, OWNER).andExpect(status().isConflict());
        upload(listing, first, source, OWNER).andExpect(status().isOk());
        mvc.perform(delete(OWNER_PHOTO, listing, first).with(user(OWNER).roles("OWNER")).with(csrf()))
                .andExpect(status().isNoContent());
        upload(listing, UUID.randomUUID(), source, OWNER).andExpect(status().isCreated());
    }

    private UUID createListing() throws Exception {
        String json = mvc.perform(post("/api/owner/listings").with(user(OWNER).roles("OWNER")).with(csrf())
                        .contentType(APPLICATION_JSON).content("""
                                {"title":"Photo test studio","longitude":21.013,"latitude":52.249}
                                """)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        entities.flush();
        return UUID.fromString(JsonPath.read(json, "$.id"));
    }

    private void publish(UUID listing, boolean published) throws Exception {
        publication(listing, published, entities.find(OwnerListing.class, listing).getRevision()).andExpect(status().isOk());
        entities.flush();
    }

    private ResultActions publication(UUID listing, boolean published, long revision) throws Exception {
        return mvc.perform(put("/api/owner/listings/{id}/publication", listing).with(user(OWNER).roles("OWNER")).with(csrf())
                .contentType(APPLICATION_JSON).content("""
                        {"published":%s,"expectedRevision":%d}
                        """.formatted(published, revision)));
    }

    private ResultActions upload(UUID listing, UUID photo, byte[] source, String owner) throws Exception {
        var file = new MockMultipartFile("file", "test.png", "image/png", source);
        return mvc.perform(multipart(HttpMethod.PUT, OWNER_PHOTO, listing, photo)
                .file(file).with(user(owner).roles("OWNER")).with(csrf()));
    }

    private static byte[] png() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(24, 12, BufferedImage.TYPE_INT_RGB), "png", bytes);
        return bytes.toByteArray();
    }

    private static byte[] orientedJpeg() throws Exception {
        var image = new BufferedImage(24, 12, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        graphics.setColor(Color.RED);
        graphics.fillRect(0, 0, 12, 12);
        graphics.setColor(Color.BLUE);
        graphics.fillRect(12, 0, 12, 12);
        graphics.dispose();
        var original = new ByteArrayOutputStream();
        ImageIO.write(image, "jpeg", original);
        // A big-endian EXIF record with orientation 6 and a GPS directory at TIFF offset 38.
        byte[] exif = ByteBuffer.allocate(146).put(new byte[]{'E', 'x', 'i', 'f', 0, 0})
                .putShort((short) 0x4d4d).putShort((short) 42).putInt(8).putShort((short) 2)
                .putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) 6).putShort((short) 0)
                .putShort((short) 0x8825).putShort((short) 4).putInt(1).putInt(38).putInt(0)
                .putShort((short) 4)
                .putShort((short) 1).putShort((short) 2).putInt(2).putInt(0x4e000000) // N
                .putShort((short) 2).putShort((short) 5).putInt(3).putInt(92)
                .putShort((short) 3).putShort((short) 2).putInt(2).putInt(0x45000000) // E
                .putShort((short) 4).putShort((short) 5).putInt(3).putInt(116).putInt(0)
                .putInt(52).putInt(1).putInt(15).putInt(1).putInt(0).putInt(1)
                .putInt(21).putInt(1).putInt(0).putInt(1).putInt(0).putInt(1).array();
        byte[] jpeg = original.toByteArray();
        return ByteBuffer.allocate(jpeg.length + 4 + exif.length).put(jpeg, 0, 2)
                .putShort((short) 0xffe1).putShort((short) (exif.length + 2))
                .put(exif).put(jpeg, 2, jpeg.length - 2).array();
    }
}
