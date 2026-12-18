package pl.rento.booking;

import java.security.Principal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.testng.AbstractTransactionalTestNGSpringContextTests;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import pl.rento.inventory.ListingAvailability;
import pl.rento.inventory.StayDates;
import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@PostgisIntegration
public class DemoCheckoutPostgisTest extends AbstractTransactionalTestNGSpringContextTests {
    private static final String RENTER_USERNAME = "test-renter";
    private static final BookingService.Payment APPROVE = new BookingService.Payment(BookingService.Outcome.APPROVE);
    private final Principal renter = () -> RENTER_USERNAME;

    @Autowired JdbcClient jdbc;
    @Autowired StayQuotes quotes;
    @Autowired HoldService holds;
    @Autowired BookingService checkout;
    @Autowired MockMvc mvc;
    @Autowired PrometheusMeterRegistry metrics;

    private UUID listingId;
    private UUID quoteId;
    private LocalDate checkIn;

    @BeforeMethod(alwaysRun = true)
    public void issueStayQuote() {
        listingId = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        checkIn = LocalDate.now().plusDays(7);
        quoteId = quotes.issue(listingId, new StayDates(checkIn, checkIn.plusDays(2))).id();
    }

    @Test(groups = {"integration", "regression"})
    public void declinedPaymentLeavesHoldAvailableForRetry() throws Exception {
        holds.accept(renter, quoteId);
        var renterAccount = user(RENTER_USERNAME).roles("RENTER");
        String endpoint = "/api/renter/bookings/{id}";

        mvc.perform(put(endpoint, quoteId).with(renterAccount).with(csrf()).contentType(APPLICATION_JSON)
                        .content("""
                                {"outcome":"DECLINE"}
                                """))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.detail").value("Demo payment declined"));
        assertThat(holds.active(renter)).extracting(HoldService.Hold::quoteId).contains(quoteId);
        assertThat(checkout.list(renter)).extracting(BookingService.Booking::id).doesNotContain(quoteId);

        mvc.perform(put(endpoint, quoteId).with(renterAccount).with(csrf()).contentType(APPLICATION_JSON)
                        .content("""
                                {"outcome":"APPROVE"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CAPTURE_PENDING"));
    }

    @Test(groups = {"integration", "regression"})
    public void expiredUnpaidHoldCannotBeCharged() throws Exception {
        holds.accept(renter, quoteId);
        jdbc.sql("UPDATE reservation_holds SET expires_at = now() WHERE quote_id = ?").param(quoteId).update();

        mvc.perform(put("/api/renter/bookings/{id}", quoteId).with(user(RENTER_USERNAME).roles("RENTER"))
                        .with(csrf()).contentType(APPLICATION_JSON).content("""
                                {"outcome":"APPROVE"}
                                """))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.detail").value("Hold expired"));
        assertThat(checkout.list(renter)).extracting(BookingService.Booking::id).doesNotContain(quoteId);
    }

    @Test(groups = {"integration", "regression"})
    public void anotherRenterCannotPayForHold() throws Exception {
        holds.accept(renter, quoteId);

        mvc.perform(put("/api/renter/bookings/{id}", quoteId).with(user("other-renter").roles("RENTER"))
                        .with(csrf()).contentType(APPLICATION_JSON).content("""
                                {"outcome":"APPROVE"}
                                """))
                .andExpect(status().isNotFound());

        assertThat(holds.active(renter)).extracting(HoldService.Hold::quoteId).contains(quoteId);
    }

    @Test(groups = {"integration", "regression"})
    public void authorizedPaymentSurvivesHoldAndQuoteExpiry() {
        var pending = authorizePayment();
        String acceptanceTime = "SELECT payment_accepted_at FROM reservation_holds WHERE quote_id = ?";
        var acceptedAt = jdbc.sql(acceptanceTime).param(quoteId).query(OffsetDateTime.class).optional();
        assertThat(acceptedAt).isPresent();
        assertThat(checkout.pay(renter, quoteId, APPROVE)).isEqualTo(pending);
        assertThat(jdbc.sql(acceptanceTime).param(quoteId).query(OffsetDateTime.class).optional()).isEqualTo(acceptedAt);

        jdbc.sql("UPDATE reservation_holds SET expires_at = now() WHERE quote_id = ?").param(quoteId).update();
        jdbc.sql("DELETE FROM stay_quotes WHERE id = ?").param(quoteId).update();
        assertThat(jdbc.sql(ListingAvailability.RELEASE_EXPIRED).param(listingId).update()).isZero();
        quotes.removeExpired();

        checkout.captureAuthorizedPayments();

        var booking = checkout.list(renter).getFirst();
        assertThat(booking.status()).isEqualTo(BookingService.BookingStatus.CONFIRMED);
        assertThat(booking.totalGrosz()).isEqualTo(50_000);
        assertThat(checkout.pay(renter, quoteId, APPROVE)).isEqualTo(booking);
        assertThat(jdbc.sql(acceptanceTime).param(quoteId).query(OffsetDateTime.class).optional()).isEqualTo(acceptedAt);
    }

    @Test(groups = {"integration", "regression"})
    public void repeatedCaptureAndPaymentKeepOneBooking() {
        authorizePayment();
        checkout.captureAuthorizedPayments();
        var booking = checkout.list(renter).getFirst();

        checkout.captureAuthorizedPayments();

        assertThat(booking.status()).isEqualTo(BookingService.BookingStatus.CONFIRMED);
        assertThat(checkout.pay(renter, quoteId, APPROVE)).isEqualTo(booking);
        assertThat(jdbc.sql("SELECT count(*) FROM unit_calendar WHERE hold_id = ?")
                .param(quoteId).query(Integer.class).single()).isEqualTo(1);
    }

    @Test(groups = {"integration", "regression"})
    public void pendingPaymentMetricsReportStalledAndLegacyPaymentsUntilCapture() {
        var oldest = metrics.get("rento.payment.pending.oldest").gauge();
        var missing = metrics.get("rento.payment.pending.missing.timestamps").gauge();
        assertThat(oldest.value()).isZero();
        assertThat(missing.value()).isZero();

        authorizePayment();
        var newer = quotes.issue(listingId, new StayDates(checkIn.plusDays(2), checkIn.plusDays(4)));
        holds.accept(renter, newer.id());
        checkout.pay(renter, newer.id(), APPROVE);
        jdbc.sql("""
                UPDATE reservation_holds SET payment_accepted_at = statement_timestamp() - interval '90 seconds'
                WHERE quote_id = ?
                """).param(quoteId).update();
        assertThat(oldest.value()).isGreaterThanOrEqualTo(90);
        assertThat(metrics.scrape()).contains("rento_payment_pending_oldest_seconds ");

        jdbc.sql("UPDATE reservation_holds SET payment_accepted_at = NULL WHERE quote_id = ?")
                .param(newer.id()).update();
        assertThat(missing.value()).isEqualTo(1);
        assertThat(metrics.scrape()).contains("rento_payment_pending_missing_timestamps 1.0");

        checkout.captureAuthorizedPayments();
        assertThat(oldest.value()).isZero();
        assertThat(missing.value()).isZero();
    }

    @Test(groups = {"integration", "regression"})
    public void acceptedHoldKeepsItsPriceAfterListingRateChanges() {
        var hold = holds.accept(renter, quoteId);
        jdbc.sql("UPDATE listing_units SET nightly_rate_grosz = 30001 WHERE listing_id = ?")
                .param(listingId).update();

        var pending = checkout.pay(renter, quoteId, APPROVE);
        assertThat(pending.status()).isEqualTo(BookingService.BookingStatus.CAPTURE_PENDING);
        assertThat(pending.totalGrosz()).isEqualTo(hold.totalGrosz()).isEqualTo(50_000);
        assertThat(pending.currency()).isEqualTo(hold.currency()).isEqualTo("PLN");

        checkout.captureAuthorizedPayments();

        var confirmed = checkout.list(renter).getFirst();
        assertThat(confirmed.status()).isEqualTo(BookingService.BookingStatus.CONFIRMED);
        assertThat(confirmed.totalGrosz()).isEqualTo(pending.totalGrosz());
        assertThat(confirmed.currency()).isEqualTo(pending.currency());
    }

    @Test(groups = {"integration", "regression"})
    public void approvalRetryDoesNotReviveCancelledBooking() {
        authorizePayment();
        checkout.captureAuthorizedPayments();
        var cancelled = checkout.cancel(renter, quoteId);
        assertThat(cancelled.status()).isEqualTo(BookingService.BookingStatus.CANCELLED);

        assertThat(checkout.pay(renter, quoteId, APPROVE)).isEqualTo(cancelled);
        checkout.captureAuthorizedPayments();

        assertThat(checkout.list(renter)).containsExactly(cancelled);
        assertThat(jdbc.sql("SELECT count(*) FROM unit_calendar WHERE hold_id = ?")
                .param(quoteId).query(Integer.class).single()).isZero();
    }

    @Test(groups = {"integration", "regression"})
    public void ownerSeesBookingOnlyAfterCapture() throws Exception {
        assertThat(authorizePayment().status()).isEqualTo(BookingService.BookingStatus.CAPTURE_PENDING);
        ownerBookings("test-owner").andExpect(status().isOk()).andExpect(content().json("[]"));

        checkout.captureAuthorizedPayments();

        ownerBookings("test-owner")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        [{"checkIn":"%s","checkOut":"%s","currency":"PLN","totalGrosz":50000}]
                        """.formatted(checkIn, checkIn.plusDays(2)), JsonCompareMode.STRICT));
    }

    @Test(groups = {"integration", "regression"})
    public void anotherOwnerCannotSeeBooking() throws Exception {
        authorizePayment();
        checkout.captureAuthorizedPayments();

        ownerBookings("other-owner").andExpect(status().isNotFound());
    }

    @Test(groups = {"integration", "regression"})
    public void demoWorkerAndCommandsCannotMutateProviderBookings() throws Exception {
        authorizePayment();
        var provider = quotes.issue(listingId, new StayDates(checkIn.plusDays(2), checkIn.plusDays(4)));
        holds.accept(renter, provider.id());
        jdbc.sql("""
                UPDATE reservation_holds SET checkout_mode = 'PROVIDER', booking_status = 'CAPTURE_PENDING',
                    payment_accepted_at = clock_timestamp() - interval '90 seconds'
                WHERE quote_id = ?
                """).param(provider.id()).update();

        checkout.captureAuthorizedPayments();

        assertThat(checkout.list(renter)).extracting(BookingService.Booking::status)
                .containsExactly(BookingService.BookingStatus.CONFIRMED, BookingService.BookingStatus.CAPTURE_PENDING);
        assertThat(metrics.get("rento.payment.pending.oldest").gauge().value()).isZero();
        var account = user(RENTER_USERNAME).roles("RENTER");
        mvc.perform(put("/api/renter/bookings/{id}", provider.id()).with(account).with(csrf())
                        .contentType(APPLICATION_JSON).content("{\"outcome\":\"APPROVE\"}"))
                .andExpect(status().isConflict());

        jdbc.sql("UPDATE reservation_holds SET booking_status = 'CONFIRMED' WHERE quote_id = ?")
                .param(provider.id()).update();
        mvc.perform(put("/api/renter/bookings/{id}/cancellation", provider.id()).with(account).with(csrf()))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/renter/bookings").with(account))
                .andExpect(jsonPath("$[1].cancellable").value(false));
    }

    private BookingService.Booking authorizePayment() {
        holds.accept(renter, quoteId);
        return checkout.pay(renter, quoteId, APPROVE);
    }

    private ResultActions ownerBookings(String username) throws Exception {
        return mvc.perform(get("/api/owner/listings/{id}/bookings", listingId).with(user(username).roles("OWNER")));
    }
}
