package pl.rento.booking;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import pl.rento.inventory.StayDates;
import pl.rento.inventory.StayPricing;
import pl.rento.inventory.StayPricing.Price;

@Service
class StayQuotes {
    private final JdbcClient jdbc;
    private final StayPricing pricing;

    StayQuotes(JdbcClient jdbc, StayPricing pricing) {
        this.jdbc = jdbc;
        this.pricing = pricing;
    }

    Quote issue(UUID listingId, StayDates dates) {
        Price price = pricing.forAvailableStay(listingId, dates);
        return jdbc.sql("""
                INSERT INTO stay_quotes (id, unit_id, check_in, check_out, currency, nightly_rate_grosz)
                VALUES (?, ?, ?, ?, ?, ?)
                RETURNING id, unit_id, check_in, check_out, currency, nightly_rate_grosz, expires_at
                """)
                .params(UUID.randomUUID(), listingId, dates.checkIn(), dates.checkOut(),
                        price.currency(), price.nightlyRateGrosz())
                .query(StoredQuote.class)
                .single()
                .toQuote();
    }

    Optional<Quote> findActive(UUID id) {
        return jdbc.sql("""
                SELECT id, unit_id, check_in, check_out, currency, nightly_rate_grosz, expires_at
                FROM stay_quotes WHERE id = ? AND expires_at > statement_timestamp()
                """)
                .param(id)
                .query(StoredQuote.class)
                .optional()
                .map(StoredQuote::toQuote);
    }

    @Scheduled(fixedDelay = 60_000)
    void removeExpired() {
        jdbc.sql("DELETE FROM stay_quotes WHERE expires_at <= statement_timestamp()").update();
    }

    private record StoredQuote(UUID id, UUID unitId, LocalDate checkIn, LocalDate checkOut,
                               String currency, int nightlyRateGrosz, OffsetDateTime expiresAt) {
        Quote toQuote() {
            return new Quote(id, unitId, checkIn, checkOut,
                    Price.from(new StayDates(checkIn, checkOut), currency, nightlyRateGrosz), expiresAt);
        }
    }

    record Quote(UUID id, UUID listingId, LocalDate checkIn, LocalDate checkOut, Price price, OffsetDateTime expiresAt) {}
}
