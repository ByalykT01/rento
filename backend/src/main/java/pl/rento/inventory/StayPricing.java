package pl.rento.inventory;

import java.time.temporal.ChronoUnit;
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

    public Price forAvailableStay(UUID listingId, StayDates dates) {
        if (!dates.isValid()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid stay dates");
        }

        var stay = jdbc.sql("""
                SELECT unit.nightly_rate_grosz, %s AS blocked
                FROM listings
                JOIN listing_units unit ON unit.listing_id = listings.id
                WHERE listings.id = ? AND listings.status = 'PUBLISHED'
                """.formatted(ListingAvailability.BLOCK_EXISTS))
                .params(dates.checkIn(), dates.checkOut(), listingId)
                .query(Availability.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Listing unavailable"));

        if (stay.blocked()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Stay dates are unavailable");
        }
        if (stay.nightlyRateGrosz() == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Nightly rate unavailable");
        }

        return Price.from(dates, "PLN", stay.nightlyRateGrosz());
    }

    private record Availability(Integer nightlyRateGrosz, boolean blocked) {}

    public record Price(String currency, long nights, int nightlyRateGrosz, long totalGrosz) {
        public static Price from(StayDates dates, String currency, int nightlyRateGrosz) {
            long nights = ChronoUnit.DAYS.between(dates.checkIn(), dates.checkOut());
            return new Price(currency, nights, nightlyRateGrosz, nights * nightlyRateGrosz);
        }
    }
}
