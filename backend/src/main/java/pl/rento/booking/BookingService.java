package pl.rento.booking;

import java.security.Principal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.dao.DataAccessException;
import org.springframework.web.server.ResponseStatusException;

import pl.rento.inventory.StayAdmission;

@Service
@Profile({"local-renter", "private-staging"})
class BookingService {
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    private final List<RefundProvider> refundProviders;
    private final boolean providerCancellationEnabled;
    private final TransactionTemplate transactions;

    BookingService(JdbcClient jdbc, ApplicationEventPublisher events, List<RefundProvider> refundProviders,
                   PlatformTransactionManager transactionManager, @Value("${rento.provider.cancellation.enabled:false}") boolean providerCancellationEnabled) {
        this.jdbc = jdbc;
        this.events = events;
        this.refundProviders = refundProviders;
        this.providerCancellationEnabled = providerCancellationEnabled;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    private static final String SELECT_BOOKING = """
            SELECT h.quote_id AS id, l.title, h.check_in, h.check_out, h.currency,
                   h.nightly_rate_grosz::bigint * (h.check_out - h.check_in) AS total_grosz,
                   h.booking_status AS status, h.checkout_mode,
                   p.provider, p.provider_account, p.status AS payment_status,
                   r.status AS refund_status, r.total_grosz AS refund_total, r.purpose AS refund_purpose

            FROM reservation_holds h JOIN listings l ON l.id = h.unit_id
            LEFT JOIN payment_attempts p ON p.booking_id = h.quote_id
            LEFT JOIN payment_refunds r ON r.booking_id = h.quote_id
            WHERE h.renter = ?
            """;

    List<Booking> list(Principal renter) {
        return jdbc.sql(SELECT_BOOKING + " AND h.booking_status <> 'HELD' ORDER BY h.check_in, h.quote_id")
                .param(renter.getName()).query(this::bookingRow).list();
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
                .query(this::bookingRow).optional()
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
        return jdbc.sql(SELECT_BOOKING + " AND h.quote_id = ?").params(username, id).query(this::bookingRow).single();
    }

    public Booking cancel(Principal renter, UUID id) {
        boolean nested = TransactionSynchronizationManager.isActualTransactionActive();
        for (int attempt = 1; ; attempt++) {
            try {
                return transactions.execute(transaction -> cancelOnce(renter, id));
            } catch (DataAccessException failure) {
                if (!(failure.getMostSpecificCause() instanceof SQLException sql)) throw failure;
                String state = sql.getSQLState();
                if (!"40P01".equals(state) && !"40001".equals(state) && !"55P03".equals(state)) throw failure;
                if (nested || attempt == 3) {
                    throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Cancellation temporarily unavailable", failure);
                }
                try {
                    Thread.sleep(ThreadLocalRandom.current().nextLong(20, 100));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Cancellation interrupted", interrupted);
                }
            }
        }
    }

    private Booking cancelOnce(Principal renter, UUID id) {
        jdbc.sql("SET LOCAL lock_timeout = '2s'").update();
        String username = renter.getName();
        jdbc.sql("""
                SELECT l.id FROM reservation_holds h JOIN listings l ON l.id = h.unit_id
                WHERE h.quote_id = ? AND h.renter = ? FOR UPDATE OF l
                """).params(id, username).query(UUID.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        var booking = bookingForUpdate(username, id);
        if (booking.status() == BookingStatus.CANCELLED) return booking;
        if (booking.checkoutMode() == CheckoutMode.PROVIDER) {
            jdbc.sql("SELECT booking_id FROM payment_attempts WHERE booking_id = ? FOR UPDATE")
                    .param(id).query(UUID.class).optional();
            booking = bookingForUpdate(username, id);
        }
        if (!booking.isCancellable()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only confirmed bookings before check-in day can be cancelled");
        }

        if (booking.checkoutMode() == CheckoutMode.PROVIDER) createRefund(booking);
        jdbc.sql("UPDATE reservation_holds SET booking_status = 'CANCELLED' WHERE quote_id = ?").param(id).update();
        // V15 enforces the composite foreign key for the hold's unit and dates.
        int released = jdbc.sql("DELETE FROM unit_calendar WHERE hold_id = ?").param(id).update();
        if (released != 1) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Booking inventory could not be verified");
        }
        return bookingForUpdate(username, id);
    }

    private void createRefund(Booking booking) {
        int inserted = jdbc.sql("""
                INSERT INTO payment_refunds (booking_id, external_id, provider, provider_account,
                    provider_intent_id, currency, total_grosz)
                SELECT booking_id, ?, provider, provider_account, provider_intent_id, currency, total_grosz
                FROM payment_attempts p WHERE booking_id = ? AND status = 'CAPTURED'
                  AND provider_intent_id IS NOT NULL AND total_grosz = ? AND currency = ?
                  AND EXISTS (SELECT 1 FROM unit_calendar WHERE hold_id = p.booking_id)
                  AND EXISTS (SELECT 1 FROM payment_operations WHERE booking_id = p.booking_id
                      AND kind = 'CAPTURE' AND completed_at IS NOT NULL)
                """).params(UUID.randomUUID(), booking.id(), booking.totalGrosz(), booking.currency()).update();
        if (inserted != 1) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Capture evidence unavailable");
    }

    private Booking bookingRow(ResultSet row, int index) throws SQLException {
        var mode = CheckoutMode.valueOf(row.getString("checkout_mode"));
        var status = BookingStatus.valueOf(row.getString("status"));
        var checkIn = row.getObject("check_in", LocalDate.class);
        String providerName = row.getString("provider");
        String providerAccount = row.getString("provider_account");
        boolean supported = mode == CheckoutMode.DEMO || (providerCancellationEnabled
                && "CAPTURED".equals(row.getString("payment_status"))
                && refundProviders.stream().anyMatch(provider -> provider.name().equals(providerName)
                    && provider.account().equals(providerAccount)));
        boolean cancellable = supported && status == BookingStatus.CONFIRMED && checkIn.isAfter(StayAdmission.today());
        String refundStatus = row.getString("refund_status");
        var refund = refundStatus == null ? null : new RefundSummary(refundStatus, row.getString("currency"), row.getLong("refund_total"), row.getString("refund_purpose"));
        return new Booking(row.getObject("id", UUID.class), row.getString("title"), checkIn,
                row.getObject("check_out", LocalDate.class), row.getString("currency"), row.getLong("total_grosz"),
                status, mode, cancellable, refund);
    }

    private Booking bookingForUpdate(String username, UUID id) {
        return jdbc.sql(SELECT_BOOKING + " AND h.quote_id = ? FOR UPDATE OF h")
                .params(username, id).query(this::bookingRow).optional()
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
                   long totalGrosz, BookingStatus status, CheckoutMode checkoutMode, boolean cancellable,
                   @JsonInclude(JsonInclude.Include.NON_NULL) RefundSummary refund) {
        public boolean isCancellable() { return cancellable; }
    }
    record RefundSummary(String status, String currency, long totalGrosz, String purpose) {}
}
