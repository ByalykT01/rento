package pl.rento.inventory;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class StayPricing {
    private final JdbcClient jdbc;

    StayPricing(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public StayPrice forAvailableStay(UUID listingId, StayDates dates) {
        if (!dates.isValid()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid stay dates");
        }

        var stay = jdbc.sql("""
                SELECT unit.nightly_rate_grosz, %s AS blocked
                FROM listings
                JOIN listing_units unit ON unit.listing_id = listings.id
                WHERE listings.id = :listingId AND listings.status = 'PUBLISHED'
                """.formatted(ListingAvailability.BLOCK_EXISTS))
                .param("checkIn", dates.checkIn()).param("checkOut", dates.checkOut())
                .param("listingId", listingId)
                .query(Availability.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Listing unavailable"));

        if (stay.blocked()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Stay dates are unavailable");
        }
        if (stay.nightlyRateGrosz() == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Nightly rate unavailable");
        }

        return StayPrice.flat(dates, stay.nightlyRateGrosz());
    }

    private record Availability(Integer nightlyRateGrosz, boolean blocked) {}
}
