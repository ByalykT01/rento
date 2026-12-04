package pl.rento.discovery;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import pl.rento.inventory.StayDates;

@RestController
class ListingStayEstimateController {
    private final JdbcClient jdbc;

    ListingStayEstimateController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/listings/{id}/stay-estimate")
    ResponseEntity<Estimate> estimate(
            @PathVariable UUID id,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkIn,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkOut) {
        if (!new StayDates(checkIn, checkOut).isValid()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid stay dates");
        }

        var stay = jdbc.sql("""
                SELECT unit.nightly_rate_grosz, %s AS blocked
                FROM listings
                JOIN listing_units unit ON unit.listing_id = listings.id
                WHERE listings.id = ? AND listings.status = 'PUBLISHED'
                """.formatted(ListingAvailability.BLOCK_EXISTS))
                .params(checkIn, checkOut, id)
                .query(Availability.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Listing unavailable"));

        if (stay.blocked()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Stay dates are unavailable");
        }
        if (stay.nightlyRateGrosz() == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Nightly rate unavailable");
        }

        long nights = ChronoUnit.DAYS.between(checkIn, checkOut);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Estimate("PLN", nights, stay.nightlyRateGrosz(), nights * stay.nightlyRateGrosz()));
    }

    private record Availability(Integer nightlyRateGrosz, boolean blocked) {}

    record Estimate(String currency, long nights, int nightlyRateGrosz, long totalGrosz) {}
}
