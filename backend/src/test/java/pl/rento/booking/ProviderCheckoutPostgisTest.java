package pl.rento.booking;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.testng.AbstractTransactionalTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import pl.rento.inventory.StayAdmission;
import pl.rento.inventory.StayDates;
import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@PostgisIntegration
@TestPropertySource(properties = "rento.provider.worker.enabled=false")
@Import(ProviderCheckoutPostgisTest.ProviderConfiguration.class)
public class ProviderCheckoutPostgisTest extends AbstractTransactionalTestNGSpringContextTests {
    private static final String ENDPOINT = "/api/renter/bookings/{id}/payment-attempt";

    @TestConfiguration
    static class ProviderConfiguration {
        @Bean FakePaymentProvider paymentProvider() { return new FakePaymentProvider(); }
    }

    @Autowired JdbcClient jdbc;
    @Autowired HoldService holds;
    @Autowired StayQuotes quotes;
    @Autowired MockMvc mvc;

    private UUID listing;
    private UUID booking;

    @BeforeMethod(alwaysRun = true)
    public void issueQuote() {
        listing = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        var dates = new StayDates(StayAdmission.today().plusDays(7), StayAdmission.today().plusDays(9));
        booking = quotes.issue(listing, dates).id();
    }

    @Test(groups = {"integration", "regression"})
    public void startingPaymentRequiresCsrf() throws Exception {
        holds.accept(() -> "test-renter", booking);
        var renter = user("test-renter").roles("RENTER");

        mvc.perform(get(ENDPOINT, booking).with(renter)).andExpect(status().isNotFound());
        mvc.perform(put(ENDPOINT, booking).with(renter)).andExpect(status().isForbidden());
        mvc.perform(put(ENDPOINT, booking).with(renter).with(csrf()))
                .andExpect(status().isCreated());
    }

    @Test(groups = {"integration", "regression"})
    public void anotherRenterCannotReadOrResumePayment() throws Exception {
        holds.accept(() -> "test-renter", booking);
        var renter = user("test-renter").roles("RENTER");
        mvc.perform(put(ENDPOINT, booking).with(renter).with(csrf()))
                .andExpect(status().isCreated());

        mvc.perform(get(ENDPOINT, booking).with(user("other").roles("RENTER")))
                .andExpect(status().isNotFound());
        mvc.perform(put(ENDPOINT, booking).with(user("other").roles("RENTER")).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test(groups = {"integration", "regression"})
    public void providerAttemptUsesTheAgreedMixedTotalAfterTheOverrideIsRemoved() throws Exception {
        var start = StayAdmission.today().plusDays(3);
        ListingFixture.overrideRate(jdbc, listing, start.plusDays(1), start.plusDays(2), 35_000);
        var mixed = quotes.issue(listing, new StayDates(start, start.plusDays(2)));
        holds.accept(() -> "test-renter", mixed.id());
        jdbc.sql("DELETE FROM listing_rates WHERE unit_id = ?").param(listing).update();
        mvc.perform(put(ENDPOINT, mixed.id()).with(user("test-renter").roles("RENTER")).with(csrf()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.totalGrosz").value(60_000));
    }

    @Test(groups = {"integration", "regression"})
    public void startAndResumeAnOwnedPaymentUsingTheHeldPrice() throws Exception {
        var hold = holds.accept(() -> "test-renter", booking);
        assertThat(hold.checkoutMode()).isEqualTo(CheckoutMode.PROVIDER);
        jdbc.sql("UPDATE listing_units SET nightly_rate_grosz = 30000 WHERE listing_id = ?").param(listing).update();
        var renter = user("test-renter").roles("RENTER");

        mvc.perform(put(ENDPOINT, booking).with(renter).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/renter/bookings/" + booking + "/payment-attempt"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.bookingId").value(booking.toString()))
                .andExpect(jsonPath("$.status").value("CREATING"))
                .andExpect(jsonPath("$.totalGrosz").value(50000));

        jdbc.sql("UPDATE reservation_holds SET expires_at = now() WHERE quote_id = ?").param(booking).update();
        mvc.perform(put(ENDPOINT, booking).with(renter).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalGrosz").value(50000));
        mvc.perform(get(ENDPOINT, booking).with(renter)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));
        assertThat(jdbc.sql("SELECT kind FROM payment_operations WHERE booking_id = ?")
                .param(booking).query(String.class).list()).containsExactly("CREATE");
    }
}
