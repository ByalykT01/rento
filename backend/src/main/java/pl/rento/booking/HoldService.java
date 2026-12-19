package pl.rento.booking;

import java.net.URI;
import java.security.Principal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;

import pl.rento.inventory.ListingAvailability;
import pl.rento.inventory.StayAdmission;
import pl.rento.inventory.StayDates;
import pl.rento.inventory.StayPricing;

@Service
@Profile({"local-renter", "private-staging"})
class HoldService {
    private final JdbcClient jdbc;
    private final StayPricing pricing;
    private final StayQuotes quotes;
    private final CheckoutMode checkoutMode;

    HoldService(JdbcClient jdbc, StayPricing pricing, StayQuotes quotes, PaymentProviders providers) {
        this.jdbc = jdbc;
        this.pricing = pricing;
        this.quotes = quotes;
        this.checkoutMode = providers.active().isPresent() ? CheckoutMode.PROVIDER : CheckoutMode.DEMO;
    }

    private static final String SELECT_HOLD = """
            SELECT quote_id, unit_id, check_in, check_out, expires_at, currency, checkout_mode,
                   nightly_rate_grosz::bigint * (check_out - check_in) AS total_grosz
            FROM reservation_holds WHERE renter = ? AND booking_status = 'HELD' AND expires_at > statement_timestamp()
              AND check_in >= (statement_timestamp() AT TIME ZONE 'Europe/Warsaw')::date
            """;

    List<Hold> active(Principal renter) {
        return jdbc.sql(SELECT_HOLD + " ORDER BY expires_at").param(renter.getName()).query(Hold.class).list();
    }

    @Transactional
    public Hold accept(Principal renter, UUID quoteId) {
        String username = renter.getName();
        var existing = activeForQuote(username, quoteId);
        if (existing.isPresent()) return existing.get();

        // Serialize acceptance with rate and publication edits, then recheck after any lock wait.
        jdbc.sql("""
                SELECT l.id FROM stay_quotes q JOIN listings l ON l.id = q.unit_id
                WHERE q.id = ? FOR UPDATE OF l
                """).param(quoteId).query(UUID.class).optional().ifPresent(unitId -> jdbc.sql("""
                SELECT listing_id FROM listing_units WHERE listing_id = ? FOR UPDATE
                """).param(unitId).query(UUID.class).single());
        existing = activeForQuote(username, quoteId);
        if (existing.isPresent()) return existing.get();
        var quote = quotes.findActive(quoteId).orElseThrow(HoldService::expired);
        if (quote.checkIn().isBefore(StayAdmission.today())) throw expired();
        var dates = new StayDates(quote.checkIn(), quote.checkOut());
        var price = pricing.forAvailableStay(quote.listingId(), dates);
        if (!price.equals(quote.price())) {
            var problem = ProblemDetail.forStatusAndDetail(HttpStatus.PRECONDITION_FAILED,
                    "The nightly rate changed. Request a new quote.");
            problem.setType(URI.create("https://github.com/ByalykT01/rento#price-changed"));
            problem.setTitle("Price changed");
            throw new ErrorResponseException(HttpStatus.PRECONDITION_FAILED, problem, null);
        }
        jdbc.sql(ListingAvailability.RELEASE_EXPIRED).param(quote.listingId()).update();
        int saved = jdbc.sql("""
                INSERT INTO reservation_holds
                    (quote_id, renter, unit_id, check_in, check_out, currency, nightly_rate_grosz, expires_at, checkout_mode)
                SELECT id, ?, unit_id, check_in, check_out, currency, nightly_rate_grosz,
                       statement_timestamp() + interval '10 minutes', ?
                FROM stay_quotes WHERE id = ? AND expires_at > statement_timestamp()
                  AND check_in >= (statement_timestamp() AT TIME ZONE 'Europe/Warsaw')::date
                ON CONFLICT (quote_id) DO NOTHING
                """).params(username, checkoutMode.name(), quoteId).update();
        if (saved == 0) throw expired();
        int blocked = jdbc.sql("""
                INSERT INTO unit_calendar (id, unit_id, check_in, check_out, hold_id)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT ON CONSTRAINT unit_calendar_no_overlap DO NOTHING
                """).params(UUID.randomUUID(), quote.listingId(), dates.checkIn(), dates.checkOut(), quoteId).update();
        if (blocked == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Dates unavailable");
        return activeForQuote(username, quoteId).orElseThrow(HoldService::expired);
    }

    private Optional<Hold> activeForQuote(String renter, UUID quoteId) {
        return jdbc.sql(SELECT_HOLD + " AND quote_id = ?").params(renter, quoteId).query(Hold.class).optional();
    }

    private static ResponseStatusException expired() {
        return new ResponseStatusException(HttpStatus.GONE, "Request a fresh quote");
    }

    record Hold(UUID quoteId, UUID unitId, LocalDate checkIn, LocalDate checkOut, OffsetDateTime expiresAt,
                String currency, long totalGrosz, CheckoutMode checkoutMode) {}
}
