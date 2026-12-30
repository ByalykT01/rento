package pl.rento.discovery;

import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ListingDetailsController {
    private final JdbcClient jdbc;

    ListingDetailsController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/listings/{id}")
    ResponseEntity<?> get(@PathVariable UUID id) {
        var rows = jdbc.sql("""
                SELECT l.id, l.title, l.description, l.max_guests, l.owner_username IS NOT NULL AS owner_contact_available,
                       p.id AS photo_id, p.width, p.height
                FROM listings l LEFT JOIN listing_photos p ON p.listing_id = l.id AND p.image_bytes IS NOT NULL
                WHERE l.id = :id AND l.status = 'PUBLISHED'
                ORDER BY p.upload_order
                """).param("id", id).query(ListingRow.class).list();
        if (rows.isEmpty()) {
            return unavailable("Listing unavailable");
        }
        var listing = rows.getFirst();
        List<ListingPhoto> photos = rows.stream().filter(row -> row.photoId() != null)
                .map(row -> new ListingPhoto(row.photoId(), row.width(), row.height())).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Details(listing.id(), listing.title(), listing.description(), listing.maxGuests(),
                        listing.ownerContactAvailable(), photos));
    }

    @GetMapping("/api/listings/{id}/photos/{photoId}")
    ResponseEntity<?> photo(@PathVariable UUID id, @PathVariable UUID photoId,
                            @RequestParam(defaultValue = "false") boolean thumbnail) {
        var bytes = jdbc.sql("""
                SELECT CASE WHEN ? THEN coalesce(p.thumbnail_bytes, p.image_bytes) ELSE p.image_bytes END
                FROM listing_photos p JOIN listings l ON l.id = p.listing_id
                WHERE l.id = ? AND l.status = 'PUBLISHED' AND p.id = ? AND p.image_bytes IS NOT NULL
                """).params(thumbnail, id, photoId).query((row, index) -> row.getBytes(1)).optional();
        return bytes.<ResponseEntity<?>>map(image -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .contentType(MediaType.IMAGE_JPEG).body(image))
                .orElseGet(() -> unavailable("Photo unavailable"));
    }

    private static ResponseEntity<?> unavailable(String detail) {
        return ResponseEntity.of(ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, detail))
                .cacheControl(CacheControl.noStore()).build();
    }

    record ListingRow(UUID id, String title, String description, Integer maxGuests, boolean ownerContactAvailable,
                      UUID photoId, Integer width, Integer height) {}
    record Details(UUID id, String title, String description, Integer maxGuests, boolean ownerContactAvailable,
                   List<ListingPhoto> photos) {}
}
