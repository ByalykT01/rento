package pl.rento.booking;

import java.security.Principal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("local-renter")
@RequestMapping("/api/renter/bookings")
class DemoCheckout {
    private static final ZoneId BOOKING_ZONE = ZoneId.of("Europe/Warsaw");

    private final JdbcClient jdbc;
    private final DemoCheckoutTelemetry telemetry;
    private final ApplicationEventPublisher events;

    DemoCheckout(JdbcClient jdbc, DemoCheckoutTelemetry telemetry, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.telemetry = telemetry;
        this.events = events;
    }

    private static final String SELECT_BOOKING = """
            SELECT h.quote_id AS id, l.title, h.check_in, h.check_out, h.currency,
                   h.nightly_rate_grosz::bigint * (h.check_out - h.check_in) AS total_grosz,
                   h.booking_status AS status
            FROM reservation_holds h JOIN listings l ON l.id = h.unit_id
            WHERE h.renter = ?
            """;

    @GetMapping
    List<Booking> list(Principal renter) {
        return jdbc.sql(SELECT_BOOKING + " AND h.booking_status <> 'HELD' ORDER BY h.check_in, h.quote_id")
                .param(renter.getName()).query(Booking.class).list();
    }

    @GetMapping("/{id}/location")
    ResponseEntity<BookingLocation> location(Principal renter, @PathVariable UUID id) {
        var location = jdbc.sql("""
                SELECT l.private_address AS address, ST_X(l.exact_location) AS longitude,
                       ST_Y(l.exact_location) AS latitude
                FROM reservation_holds h JOIN listings l ON l.id = h.unit_id
                WHERE h.quote_id = ? AND h.renter = ? AND h.booking_status = 'CONFIRMED'
                  AND h.check_out > ? AND l.private_address IS NOT NULL
                """).params(id, renter.getName(), LocalDate.now(BOOKING_ZONE))
                .query(BookingLocation.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Booking location unavailable"));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(location);
    }

    @PutMapping("/{id}")
    @Transactional
    public Booking pay(Principal renter, @PathVariable UUID id, @RequestBody Payment payment) {
        if (payment.outcome() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String username = renter.getName();
        var booking = bookingForUpdate(username, id);
        if (booking.status() != BookingStatus.HELD) return booking;

        // Check the deadline after acquiring the lock, including time spent waiting for another checkout.
        boolean active = jdbc.sql("SELECT expires_at > clock_timestamp() FROM reservation_holds WHERE quote_id = ?")
                .param(id).query(Boolean.class).single();
        if (!active) throw new ResponseStatusException(HttpStatus.GONE, "Hold expired");
        if (payment.outcome() == Outcome.DECLINE) {
            throw new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED, "Demo payment declined");
        }
        jdbc.sql("""
                UPDATE reservation_holds SET booking_status = 'CAPTURE_PENDING',
                    payment_accepted_at = CASE WHEN ? THEN clock_timestamp() END
                WHERE quote_id = ?
                """).params(telemetry.enabled(), id).update();
        return jdbc.sql(SELECT_BOOKING + " AND h.quote_id = ?").params(username, id).query(Booking.class).single();
    }

    @PutMapping("/{id}/cancellation")
    @Transactional
    public Booking cancel(Principal renter, @PathVariable UUID id) {
        String username = renter.getName();
        var booking = bookingForUpdate(username, id);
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
    @Scheduled(fixedDelay = 1000)
    @Transactional
    public void captureAuthorizedPayments() {
        jdbc.sql("""
                WITH pending AS (
                    SELECT quote_id, payment_accepted_at
                    FROM reservation_holds WHERE booking_status = 'CAPTURE_PENDING' FOR UPDATE
                )
                UPDATE reservation_holds h SET booking_status = 'CONFIRMED', payment_accepted_at = NULL
                FROM pending WHERE h.quote_id = pending.quote_id
                RETURNING pending.payment_accepted_at AS accepted_at, clock_timestamp() AS confirmed_at
                """).query(DemoCheckoutTelemetry.Confirmation.class).list().stream()
                .filter(timing -> timing.acceptedAt() != null)
                .forEach(events::publishEvent);
    }

    enum Outcome { APPROVE, DECLINE }
    enum BookingStatus { HELD, CAPTURE_PENDING, CONFIRMED, CANCELLED }
    record Payment(Outcome outcome) {}
    record BookingLocation(String address, double longitude, double latitude) {}
    record Booking(UUID id, String title, LocalDate checkIn, LocalDate checkOut, String currency,
                   long totalGrosz, BookingStatus status) {
        public boolean isCancellable() {
            return status == BookingStatus.CONFIRMED && checkIn.isAfter(LocalDate.now(BOOKING_ZONE));
        }
    }
}
