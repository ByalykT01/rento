package pl.rento.owner;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class ListingPhotos {
    private static final int MAX_PHOTOS = 12;

    private final JdbcClient jdbc;
    private final OwnerListingRepository listings;

    ListingPhotos(JdbcClient jdbc, OwnerListingRepository listings) {
        this.jdbc = jdbc;
        this.listings = listings;
    }

    List<Photo> list(UUID listing, String owner) {
        if (!listings.existsByIdAndOwnerUsername(listing, owner)) throw unavailable();
        return jdbc.sql("""
                SELECT p.id, p.width, p.height
                FROM listing_photos p JOIN listings l ON l.id = p.listing_id
                WHERE p.listing_id = ? AND l.owner_username = ? AND p.image_bytes IS NOT NULL
                ORDER BY p.upload_order
                """).params(listing, owner).query(Photo.class).list();
    }

    byte[] preview(UUID listing, UUID photo, String owner) {
        return jdbc.sql("""
                SELECT p.image_bytes FROM listing_photos p JOIN listings l ON l.id = p.listing_id
                WHERE p.listing_id = ? AND p.id = ? AND l.owner_username = ? AND p.image_bytes IS NOT NULL
                """).params(listing, photo, owner).query((row, index) -> row.getBytes(1)).optional()
                .orElseThrow(ListingPhotos::unavailable);
    }

    void checkUploadPermission(UUID listing, String owner) {
        // Check ownership before decoding. The write rechecks it under the publication lock.
        var status = jdbc.sql("SELECT status FROM listings WHERE id = ? AND owner_username = ?")
                .params(listing, owner).query(String.class).optional().orElseThrow(ListingPhotos::unavailable);
        if (!"DRAFT".equals(status)) throw editConflict();
    }

    @Transactional
    public Upload save(UUID listing, UUID photo, String owner, PhotoProcessor.Processed image) {
        var draft = lockDraft(listing, owner);
        var existing = jdbc.sql("""
                SELECT width, height, source_digest AS digest, image_bytes IS NOT NULL AS active
                FROM listing_photos WHERE listing_id = ? AND id = ?
                """).params(listing, photo).query(ExistingPhoto.class).optional();
        if (existing.isPresent()) {
            var stored = existing.get();
            if (!stored.active() || !Arrays.equals(stored.digest(), image.digest())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This photo ID cannot be reused");
            }
            return new Upload(new Photo(photo, stored.width(), stored.height()), false);
        }
        long count = jdbc.sql("SELECT count(*) FROM listing_photos WHERE listing_id = ? AND image_bytes IS NOT NULL")
                .param(listing).query(Long.class).single();
        if (count >= MAX_PHOTOS) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This listing already has 12 photos");
        }
        jdbc.sql("""
                INSERT INTO listing_photos (listing_id, id, source_digest, width, height, image_bytes, thumbnail_bytes)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """).params(listing, photo, image.digest(), image.width(), image.height(), image.jpeg(),
                        image.thumbnail()).update();
        draft.advanceRevision();
        return new Upload(new Photo(photo, image.width(), image.height()), true);
    }

    @Transactional
    public void remove(UUID listing, UUID photo, String owner) {
        var draft = lockDraft(listing, owner);
        // Keep the ID so a delayed upload retry cannot restore a removed photo.
        int updated = jdbc.sql("""
                UPDATE listing_photos SET image_bytes = NULL, thumbnail_bytes = NULL
                WHERE listing_id = ? AND id = ? AND image_bytes IS NOT NULL
                """)
                .params(listing, photo).update();
        if (updated == 1) {
            draft.advanceRevision();
        } else if (!jdbc.sql("SELECT EXISTS (SELECT 1 FROM listing_photos WHERE listing_id = ? AND id = ?)")
                .params(listing, photo).query(Boolean.class).single()) {
            throw unavailable();
        }
    }

    private OwnerListing lockDraft(UUID listing, String owner) {
        var owned = listings.findByIdAndOwnerUsername(listing, owner).orElseThrow(ListingPhotos::unavailable);
        if (owned.getStatus() != OwnerListing.Status.DRAFT) throw editConflict();
        return owned;
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Listing or photo unavailable");
    }

    private static ResponseStatusException editConflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Unpublish the listing before editing photos");
    }

    record Photo(UUID id, int width, int height) {}
    record Upload(Photo photo, boolean created) {}
    private record ExistingPhoto(int width, int height, byte[] digest, boolean active) {}
}
