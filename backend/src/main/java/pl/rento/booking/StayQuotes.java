package pl.rento.booking;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import pl.rento.inventory.StayDates;
import pl.rento.inventory.StayAdmission;
import pl.rento.inventory.StayPricing;
import pl.rento.inventory.StayPrice;
import tools.jackson.databind.json.JsonMapper;

@Service
class StayQuotes {
    private final JdbcClient jdbc;
    private final StayPricing pricing;

    StayQuotes(JdbcClient jdbc, StayPricing pricing) {
        this.jdbc = jdbc;
        this.pricing = pricing;
    }

    Quote issue(UUID listingId, StayDates dates) {
        StayAdmission.requireBookable(dates);
        StayPrice price = pricing.forAvailableStay(listingId, dates);
        return jdbc.sql("""
                INSERT INTO stay_quotes (id, unit_id, check_in, check_out, currency, nightly_rate_grosz, price_breakdown)
                VALUES (?, ?, ?, ?, ?, ?, ?::jsonb)
                RETURNING id, unit_id, check_in, check_out, currency, total_grosz, price_breakdown::text, expires_at
                """)
                .params(UUID.randomUUID(), listingId, dates.checkIn(), dates.checkOut(),
                        price.currency(), price.nightlyRateGrosz(), JsonMapper.shared().writeValueAsString(price.breakdown()))
                .query(StoredQuote.class)
                .single()
                .toQuote();
    }

    Optional<Quote> findActive(UUID id) {
        return jdbc.sql("""
                SELECT id, unit_id, check_in, check_out, currency, total_grosz, price_breakdown::text, expires_at
                FROM stay_quotes WHERE id = ? AND expires_at > statement_timestamp()
                """)
                .param(id)
                .query(StoredQuote.class)
                .optional()
                .map(StoredQuote::toQuote);
    }

    @Scheduled(fixedDelay = 60_000)
    @Transactional
    public void removeExpired() {
        jdbc.sql("""
                WITH elapsed AS (
                    SELECT quote_id FROM reservation_holds WHERE booking_status = 'HELD'
                      AND expires_at <= transaction_timestamp() ORDER BY quote_id FOR UPDATE
                )
                DELETE FROM unit_calendar c USING elapsed WHERE c.hold_id = elapsed.quote_id
                """).update();
        // Keep a consumed quote ID until both its quote and its hold have expired.
        jdbc.sql("""
                DELETE FROM reservation_holds h WHERE booking_status = 'HELD' AND expires_at <= transaction_timestamp()
                  AND NOT EXISTS (SELECT 1 FROM payment_attempts p WHERE p.booking_id = h.quote_id)
                  AND NOT EXISTS (SELECT 1 FROM stay_quotes q WHERE q.id = h.quote_id
                                  AND q.expires_at > transaction_timestamp())
                """).update();
        jdbc.sql("DELETE FROM stay_quotes WHERE expires_at <= transaction_timestamp()").update();
    }

    private record StoredQuote(UUID id, UUID unitId, LocalDate checkIn, LocalDate checkOut,
                               String currency, long totalGrosz, String priceBreakdown, OffsetDateTime expiresAt) {
        Quote toQuote() {
            var periods = JsonMapper.shared().readValue(priceBreakdown, StayPrice.RatePeriod[].class);
            var price = StayPrice.checked(new StayDates(checkIn, checkOut), currency, totalGrosz, List.of(periods));
            return new Quote(id, unitId, checkIn, checkOut, price, expiresAt);
        }
    }

    record Quote(UUID id, UUID listingId, LocalDate checkIn, LocalDate checkOut, StayPrice price, OffsetDateTime expiresAt) {}
}
