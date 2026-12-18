package pl.rento.booking;

import java.security.Principal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import pl.rento.inventory.StayAdmission;

@Service
@Profile({"local-renter", "private-staging"})
class BookingService {
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    BookingService(JdbcClient jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    private static final String SELECT_BOOKING = """
            SELECT h.quote_id AS id, l.title, h.check_in, h.check_out, h.currency,
                   h.nightly_rate_grosz::bigint * (h.check_out - h.check_in) AS total_grosz,
                   h.booking_status AS status, h.checkout_mode
            FROM reservation_holds h JOIN listings l ON l.id = h.unit_id
            WHERE h.renter = ?
            """;

    List<Booking> list(Principal renter) {
        return jdbc.sql(SELECT_BOOKING + " AND h.booking_status <> 'HELD' ORDER BY h.check_in, h.quote_id")
                .param(renter.getName()).query(Booking.class).list();
    }

    BookingLocation location(Principal renter, UUID id) {
        return jdbc.sql("""
                SELECT l.private_address AS address, ST_X(l.exact_location) AS longitude,
                       ST_Y(l.exact_location) AS latitude
                FROM reservation_holds h JOIN listings l ON l.id = h.unit_id
                WHERE h.quote_id = ? AND h.renter = ? AND h.booking_status = 'CONFIRMED'
                  AND h.check_out > ? AND l.private_address IS NOT NULL
                """).params(id, renter.getName(), StayAdmission.today())
                .query(BookingLocation.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Booking location unavailable"));
    }

    @Transactional
    public Booking pay(Principal renter, UUID id, Payment payment) {
        if (payment.outcome() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String username = renter.getName();
        var booking = jdbc.sql(SELECT_BOOKING + " AND h.quote_id = ?").params(username, id)
                .query(Booking.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        requireDemo(booking);
        if (booking.status() != BookingStatus.HELD) return booking;

        // Listing edits and new approvals take the listing lock before the hold lock.
        String publication = jdbc.sql("""
                SELECT l.status FROM reservation_holds h JOIN listings l ON l.id = h.unit_id
                WHERE h.quote_id = ? AND h.renter = ? FOR UPDATE OF l
                """).params(id, username).query(String.class).optional().orElse(null);
        booking = bookingForUpdate(username, id);
        requireDemo(booking);
        if (booking.status() != BookingStatus.HELD) return booking;
        if (!"PUBLISHED".equals(publication)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The listing is no longer published");
        }

        var eligibility = jdbc.sql("""
                SELECT expires_at, clock_timestamp() AS checked_at,
                       EXISTS (SELECT 1 FROM unit_calendar WHERE hold_id = ?) AS has_calendar
                FROM reservation_holds WHERE quote_id = ?
                """).params(id, id).query(Eligibility.class).single();
        if (!eligibility.expiresAt().isAfter(eligibility.checkedAt())
                || booking.checkIn().isBefore(StayAdmission.propertyDay(eligibility.checkedAt().toInstant()))) {
            throw new ResponseStatusException(HttpStatus.GONE, "Hold expired");
        }
        if (!eligibility.hasCalendar()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Booking inventory could not be verified");
        }
        if (payment.outcome() == Outcome.DECLINE) {
            throw new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED, "Demo payment declined");
        }
        jdbc.sql("""
                UPDATE reservation_holds SET booking_status = 'CAPTURE_PENDING', payment_accepted_at = ?
                WHERE quote_id = ?
                """).params(eligibility.checkedAt(), id).update();
        return jdbc.sql(SELECT_BOOKING + " AND h.quote_id = ?").params(username, id).query(Booking.class).single();
    }

    @Transactional
    public Booking cancel(Principal renter, UUID id) {
        String username = renter.getName();
        var booking = bookingForUpdate(username, id);
        requireDemo(booking);
        if (booking.status() == BookingStatus.CANCELLED) return booking;
        if (!booking.isCancellable()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only confirmed bookings before check-in day can be cancelled");
        }

        jdbc.sql("UPDATE reservation_holds SET booking_status = 'CANCELLED' WHERE quote_id = ?").param(id).update();
        jdbc.sql("DELETE FROM unit_calendar WHERE hold_id = ?").param(id).update();
        return bookingForUpdate(username, id);
    }

    private Booking bookingForUpdate(String username, UUID id) {
        return jdbc.sql(SELECT_BOOKING + " AND h.quote_id = ? FOR UPDATE OF h")
                .params(username, id).query(Booking.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    // Local simulator: each authorized payment captures successfully, including after an app restart.
    @Transactional
    public void captureAuthorizedPayments() {
        jdbc.sql("""
                WITH batch AS (
                    SELECT h.quote_id FROM reservation_holds h
                    WHERE h.booking_status = 'CAPTURE_PENDING' AND h.checkout_mode = 'DEMO'
                      AND EXISTS (SELECT 1 FROM unit_calendar c WHERE c.hold_id = h.quote_id)
                    ORDER BY h.payment_accepted_at NULLS FIRST, h.quote_id
                    LIMIT 25 FOR UPDATE SKIP LOCKED
                )
                UPDATE reservation_holds h SET booking_status = 'CONFIRMED'
                FROM batch WHERE h.quote_id = batch.quote_id
                RETURNING h.payment_accepted_at AS accepted_at, clock_timestamp() AS confirmed_at
                """).query(DemoCheckoutTelemetry.Confirmation.class).list().stream()
                .filter(timing -> timing.acceptedAt() != null)
                .forEach(events::publishEvent);
    }

    private static void requireDemo(Booking booking) {
        if (booking.checkoutMode() != CheckoutMode.DEMO) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This booking requires provider checkout");
        }
    }

    enum Outcome { APPROVE, DECLINE }
    private record Eligibility(OffsetDateTime expiresAt, OffsetDateTime checkedAt, boolean hasCalendar) {}
    enum BookingStatus { HELD, CAPTURE_PENDING, CONFIRMED, CANCELLED, PAYMENT_FAILED }
    record Payment(Outcome outcome) {}
    record BookingLocation(String address, double longitude, double latitude) {}
    record Booking(UUID id, String title, LocalDate checkIn, LocalDate checkOut, String currency,
                   long totalGrosz, BookingStatus status, CheckoutMode checkoutMode) {
        public boolean isCancellable() {
            return checkoutMode == CheckoutMode.DEMO && status == BookingStatus.CONFIRMED && checkIn.isAfter(StayAdmission.today());
        }
    }
}
