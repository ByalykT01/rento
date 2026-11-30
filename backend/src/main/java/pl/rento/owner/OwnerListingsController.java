package pl.rento.owner;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("local-owner")
@RequestMapping("/api/owner/listings")
class OwnerListingsController {
    private static final String LISTING_FIELDS = """
            id, title, description, max_guests, status,
            ST_X(public_location) AS longitude, ST_Y(public_location) AS latitude
            """;

    private final JdbcClient jdbc;

    OwnerListingsController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    List<Listing> list(Principal owner) {
        return jdbc.sql("SELECT " + LISTING_FIELDS + """
                FROM listings WHERE owner_username = :owner ORDER BY title, id
                """)
                .param("owner", owner.getName())
                .query(Listing.class)
                .list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Listing create(Principal owner, @RequestBody Draft draft) {
        return draftParameters("""
                INSERT INTO listings (id, owner_username, status, title, description, max_guests, public_location)
                VALUES (:id, :owner, 'DRAFT', :title, :description, :maxGuests,
                        ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326))
                RETURNING
                """ + LISTING_FIELDS, owner, UUID.randomUUID(), draft)
                .query(Listing.class)
                .single();
    }

    @PutMapping("/{id}")
    Listing edit(Principal owner, @PathVariable UUID id, @RequestBody Draft draft) {
        return draftParameters("""
                UPDATE listings SET title = :title, description = :description, max_guests = :maxGuests,
                    public_location = ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)
                WHERE id = :id AND owner_username = :owner AND status = 'DRAFT'
                RETURNING
                """ + LISTING_FIELDS, owner, id, draft)
                .query(Listing.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft unavailable"));
    }

    @PutMapping("/{id}/publication")
    Listing setPublication(Principal owner, @PathVariable UUID id, @RequestBody Publication request) {
        if (request.published() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Publication state is required");
        }
        Listing listing = jdbc.sql("""
                UPDATE listings SET status = CASE
                    WHEN :publish AND public_location IS NOT NULL THEN 'PUBLISHED'
                    ELSE 'DRAFT'
                END
                WHERE id = :id AND owner_username = :owner
                RETURNING
                """ + LISTING_FIELDS)
                .param("id", id)
                .param("owner", owner.getName())
                .param("publish", request.published())
                .query(Listing.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Listing unavailable"));
        if (request.published() && !listing.status().equals("PUBLISHED")) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A public location is required to publish");
        }
        return listing;
    }

    private JdbcClient.StatementSpec draftParameters(String sql, Principal owner, UUID id, Draft draft) {
        String title = draft.title() == null ? "" : draft.title().strip();
        String description = draft.description() == null ? null : draft.description().strip();
        if (title.isEmpty() || title.length() > 120 || (description != null && description.length() > 4000)
                || (draft.maxGuests() != null && draft.maxGuests() < 1)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid listing details");
        }
        Double longitude = draft.longitude();
        Double latitude = draft.latitude();
        if ((longitude != null || latitude != null)
                && !(longitude != null && latitude != null && longitude >= -180 && longitude <= 180
                     && latitude >= -90 && latitude <= 90)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid public location");
        }

        return jdbc.sql(sql)
                .param("id", id)
                .param("owner", owner.getName())
                .param("title", title)
                .param("description", description)
                .param("maxGuests", draft.maxGuests())
                .param("longitude", longitude)
                .param("latitude", latitude);
    }

    record Draft(String title, String description, Integer maxGuests, Double longitude, Double latitude) {}
    record Publication(Boolean published) {}
    record Listing(UUID id, String title, String description, Integer maxGuests, String status,
                   Double longitude, Double latitude) {}
}
