package pl.rento.booking;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.testng.AbstractTransactionalTestNGSpringContextTests;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import pl.rento.inventory.StayDates;
import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@PostgisIntegration
public class BookingCancellationPostgisTest extends AbstractTransactionalTestNGSpringContextTests {
    private static final String RENTER = "test-renter";
    private static final String OTHER_RENTER = "other-renter";
    private static final String CANCELLATION = "/api/renter/bookings/{id}/cancellation";
    private static final String OWNER_BOOKINGS = "/api/owner/listings/{id}/bookings";
    private static final String RENTER_BOOKINGS = "/api/renter/bookings";

    @Autowired JdbcClient jdbc;
    @Autowired StayQuotes quotes;
    @Autowired HoldService holds;
    @Autowired BookingService checkout;
    @Autowired MockMvc mvc;

    private UUID listingId;

    @BeforeMethod(alwaysRun = true)
    public void createListing() {
        listingId = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
    }

    @Test(groups = {"integration", "regression"})
    public void cancelledStayCanBeBookedByAnotherRenter() throws Exception {
        LocalDate checkIn = LocalDate.now().plusDays(7);
        var dates = new StayDates(checkIn, checkIn.plusDays(2));
        UUID bookingId = confirmBooking(RENTER, dates);
        mvc.perform(get(OWNER_BOOKINGS, listingId).with(user("test-owner").roles("OWNER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].checkIn").value(checkIn.toString()));

        mvc.perform(put(CANCELLATION, bookingId).with(user(RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancellable").value(false));

        mvc.perform(get(RENTER_BOOKINGS).with(user(RENTER).roles("RENTER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(bookingId.toString()))
                .andExpect(jsonPath("$[0].status").value("CANCELLED"));
        mvc.perform(get(OWNER_BOOKINGS, listingId).with(user("test-owner").roles("OWNER")))
                .andExpect(status().isOk()).andExpect(content().json("[]"));

        UUID replacement = confirmBooking(OTHER_RENTER, dates);
        assertThat(replacement).isNotEqualTo(bookingId);
        mvc.perform(get(RENTER_BOOKINGS).with(user(OTHER_RENTER).roles("RENTER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(replacement.toString()))
                .andExpect(jsonPath("$[0].status").value("CONFIRMED"));
    }

    @Test(groups = {"integration", "regression"})
    public void cancellationRetryKeepsReplacementBooking() throws Exception {
        LocalDate checkIn = LocalDate.now().plusDays(7);
        var dates = new StayDates(checkIn, checkIn.plusDays(2));
        UUID bookingId = confirmBooking(RENTER, dates);
        var cancel = put(CANCELLATION, bookingId).with(user(RENTER).roles("RENTER")).with(csrf());
        String cancelled = mvc.perform(cancel).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        UUID replacement = confirmBooking(OTHER_RENTER, dates);

        mvc.perform(cancel).andExpect(status().isOk()).andExpect(content().json(cancelled, JsonCompareMode.STRICT));

        mvc.perform(get(RENTER_BOOKINGS).with(user(OTHER_RENTER).roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(replacement.toString()))
                .andExpect(jsonPath("$[0].status").value("CONFIRMED"));
        mvc.perform(get(OWNER_BOOKINGS, listingId).with(user("test-owner").roles("OWNER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].checkIn").value(checkIn.toString()));
        mvc.perform(get("/api/listings/{id}/stay-estimate", listingId)
                        .param("checkIn", dates.checkIn().toString()).param("checkOut", dates.checkOut().toString()))
                .andExpect(status().isConflict());
    }

    @Test(groups = {"integration", "regression"})
    public void anotherRenterCannotCancelConfirmedBooking() throws Exception {
        LocalDate checkIn = LocalDate.now().plusDays(7);
        UUID bookingId = confirmBooking(RENTER, new StayDates(checkIn, checkIn.plusDays(2)));

        mvc.perform(put(CANCELLATION, bookingId).with(user(OTHER_RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isNotFound());

        mvc.perform(get(RENTER_BOOKINGS).with(user(RENTER).roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].status").value("CONFIRMED"))
                .andExpect(jsonPath("$[0].cancellable").value(true));
    }

    @Test(groups = {"integration", "regression"})
    public void cancellationClosesOnCheckInDay() throws Exception {
        LocalDate checkIn = LocalDate.now(ZoneId.of("Europe/Warsaw"));
        UUID bookingId = confirmBooking(RENTER, new StayDates(checkIn, checkIn.plusDays(2)));

        mvc.perform(put(CANCELLATION, bookingId).with(user(RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isConflict());

        mvc.perform(get(RENTER_BOOKINGS).with(user(RENTER).roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].status").value("CONFIRMED"))
                .andExpect(jsonPath("$[0].cancellable").value(false));
    }

    @Test(groups = {"integration", "regression"})
    public void paymentMustBeCapturedBeforeCancellation() throws Exception {
        LocalDate checkIn = LocalDate.now().plusDays(7);
        UUID bookingId = authorizeBooking(RENTER, new StayDates(checkIn, checkIn.plusDays(2)));

        mvc.perform(put(CANCELLATION, bookingId).with(user(RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isConflict());

        mvc.perform(get(RENTER_BOOKINGS).with(user(RENTER).roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].status").value("CAPTURE_PENDING"))
                .andExpect(jsonPath("$[0].cancellable").value(false));
    }

    @Test(groups = {"integration", "regression"})
    public void exactLocationIsHiddenFromUnrelatedRentersAndAfterCheckout() throws Exception {
        jdbc.sql("""
                UPDATE listings SET private_address = 'Fictional 9, Warsaw',
                    exact_location = ST_SetSRID(ST_MakePoint(21.013, 52.249), 4326) WHERE id = ?
                """).param(listingId).update();
        LocalDate today = LocalDate.now(ZoneId.of("Europe/Warsaw"));
        UUID bookingId = confirmBooking(RENTER, new StayDates(today.plusDays(2), today.plusDays(4)));
        String path = "/api/renter/bookings/{id}/location";

        mvc.perform(get(path, bookingId).with(user(OTHER_RENTER).roles("RENTER")))
                .andExpect(status().isNotFound());
        mvc.perform(get(path, bookingId).with(user(RENTER).roles("RENTER")))
                .andExpect(status().isOk());

        UUID completedId = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO reservation_holds (quote_id, renter, unit_id, check_in, check_out, currency,
                    nightly_rate_grosz, expires_at, booking_status, payment_accepted_at, checkout_mode)
                VALUES (?, ?, ?, ?, ?, 'PLN', 25000, now(), 'CONFIRMED', now(), 'DEMO')
                """).params(completedId, RENTER, listingId, today.minusDays(2), today).update();
        jdbc.sql("""
                INSERT INTO unit_calendar (id, unit_id, check_in, check_out, hold_id)
                VALUES (?, ?, ?, ?, ?)
                """).params(UUID.randomUUID(), listingId, today.minusDays(2), today, completedId).update();
        mvc.perform(get(path, completedId).with(user(RENTER).roles("RENTER")))
                .andExpect(status().isNotFound());
    }

    private UUID confirmBooking(String username, StayDates dates) {
        UUID quoteId = authorizeBooking(username, dates);
        checkout.captureAuthorizedPayments();
        return quoteId;
    }

    private UUID authorizeBooking(String username, StayDates dates) {
        UUID quoteId = quotes.issue(listingId, dates).id();
        holds.accept(() -> username, quoteId);
        checkout.pay(() -> username, quoteId, new BookingService.Payment(BookingService.Outcome.APPROVE));
        return quoteId;
    }
}
