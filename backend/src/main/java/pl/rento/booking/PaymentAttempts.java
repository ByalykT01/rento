package pl.rento.booking;

import java.security.Principal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import pl.rento.inventory.StayAdmission;

@Service
@Profile({"local-renter", "private-staging"})
class PaymentAttempts {
    private final JdbcClient jdbc;
    private final PaymentProviders providers;

    PaymentAttempts(JdbcClient jdbc, PaymentProviders providers) {
        this.jdbc = jdbc;
        this.providers = providers;
    }

    Optional<Attempt> find(Principal renter, UUID id) {
        return jdbc.sql("""
                SELECT p.booking_id, p.currency, p.total_grosz, p.status,
                       CASE WHEN p.status = 'AWAITING_AUTHORIZATION' AND h.booking_status = 'HELD'
                         AND h.expires_at > statement_timestamp()
                         AND h.check_in >= (statement_timestamp() AT TIME ZONE 'Europe/Warsaw')::date
                         AND l.status = 'PUBLISHED'
                         AND EXISTS (SELECT 1 FROM unit_calendar WHERE hold_id = h.quote_id)
                         AND NOT EXISTS (SELECT 1 FROM payment_operations o WHERE o.booking_id = p.booking_id
                                         AND o.completed_at IS NULL AND (o.review_reason IS NOT NULL OR o.kind = 'VOID'))
                         THEN p.checkout_url END AS checkout_url
                FROM payment_attempts p JOIN reservation_holds h ON h.quote_id = p.booking_id
                JOIN listings l ON l.id = h.unit_id
                WHERE p.booking_id = ? AND h.renter = ?
                """).params(id, renter.getName()).query(Attempt.class).optional();
    }

    @Transactional
    public Started start(Principal renter, UUID id, String customerIp) {
        String publication = jdbc.sql("""
                SELECT l.status FROM reservation_holds h JOIN listings l ON l.id = h.unit_id
                WHERE h.quote_id = ? AND h.renter = ? FOR UPDATE OF l
                """).params(id, renter.getName()).query(String.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        var hold = jdbc.sql("""
                SELECT checkout_mode, booking_status, currency, check_in, expires_at,
                       nightly_rate_grosz::bigint * (check_out - check_in) AS total_grosz
                FROM reservation_holds WHERE quote_id = ? AND renter = ? FOR UPDATE
                """).params(id, renter.getName()).query(HeldStay.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (hold.checkoutMode() != CheckoutMode.PROVIDER) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This booking uses demo checkout");
        }
        var previous = find(renter, id);
        if (previous.isPresent()) return new Started(previous.get(), false);

        if (!"PUBLISHED".equals(publication)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The listing is no longer published");
        }
        var now = jdbc.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single();
        if (!hold.bookingStatus().equals("HELD") || !hold.expiresAt().isAfter(now)
                || hold.checkIn().isBefore(StayAdmission.propertyDay(now.toInstant()))) {
            throw new ResponseStatusException(HttpStatus.GONE, "Hold expired");
        }
        if (!jdbc.sql("SELECT EXISTS (SELECT 1 FROM unit_calendar WHERE hold_id = ?)")
                .param(id).query(Boolean.class).single()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Booking inventory could not be verified");
        }
        var adapter = providers.active().orElseThrow(() ->
                new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Payment provider unavailable"));
        jdbc.sql("""
                INSERT INTO payment_attempts (booking_id, provider, provider_account, currency, total_grosz, status, customer_ip)
                VALUES (?, ?, ?, ?, ?, 'CREATING', ?)
                """).params(id, adapter.name(), adapter.account(), hold.currency(), hold.totalGrosz(), customerIp).update();
        jdbc.sql("INSERT INTO payment_operations (booking_id, kind) VALUES (?, 'CREATE')").param(id).update();
        return new Started(find(renter, id).orElseThrow(), true);
    }

    enum Status { CREATING, AWAITING_AUTHORIZATION, CAPTURE_PENDING, CAPTURED, FAILED, EXPIRED }
    record Attempt(UUID bookingId, String currency, long totalGrosz, Status status, String checkoutUrl) {}
    record Started(Attempt attempt, boolean created) {}
    private record HeldStay(CheckoutMode checkoutMode, String bookingStatus, String currency, LocalDate checkIn,
                            OffsetDateTime expiresAt, long totalGrosz) {}
}
