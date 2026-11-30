package pl.rento.discovery;

import java.util.UUID;

import org.springframework.http.CacheControl;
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
    ResponseEntity<Details> get(@PathVariable UUID id) {
        var details = jdbc.sql("""
                SELECT id, title, description, max_guests
                FROM listings WHERE id = :id AND status = 'PUBLISHED'
                """)
                .param("id", id)
                .query(Details.class)
                .optional();
        return ResponseEntity.status(details.isPresent() ? 200 : 404)
                .cacheControl(CacheControl.noStore())
                .body(details.orElse(null));
    }

    record Details(UUID id, String title, String description, Integer maxGuests) {}
}
