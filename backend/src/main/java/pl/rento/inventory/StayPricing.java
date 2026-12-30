package pl.rento.inventory;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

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
                SELECT price.total_grosz, price.breakdown::text, %s AS blocked
                FROM listings
                JOIN listing_units unit ON unit.listing_id = listings.id
                LEFT JOIN LATERAL listing_stay_price(listings.id, :checkIn, :checkOut, unit.nightly_rate_grosz) price ON true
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
        if (stay.totalGrosz() == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Nightly rate unavailable");
        }

        var periods = JsonMapper.shared().readValue(stay.breakdown(), StayPrice.RatePeriod[].class);
        return StayPrice.checked(dates, "PLN", stay.totalGrosz(), List.of(periods));
    }

    private record Availability(Long totalGrosz, String breakdown, boolean blocked) {}
}
