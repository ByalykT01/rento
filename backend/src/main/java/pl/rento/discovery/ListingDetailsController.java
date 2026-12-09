package pl.rento.discovery;

import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ListingDetailsController {
    private final JdbcClient jdbc;

    ListingDetailsController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/listings/{id}")
    ResponseEntity<?> get(@PathVariable UUID id) {
        var details = jdbc.sql("""
                SELECT id, title, description, max_guests, owner_username IS NOT NULL AS owner_contact_available
                FROM listings WHERE id = :id AND status = 'PUBLISHED'
                """)
                .param("id", id)
                .query(Details.class)
                .optional();
        if (details.isEmpty()) {
            return ResponseEntity.of(ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Listing unavailable"))
                    .cacheControl(CacheControl.noStore())
                    .build();
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(details.get());
    }

    record Details(UUID id, String title, String description, Integer maxGuests, boolean ownerContactAvailable) {}
}
