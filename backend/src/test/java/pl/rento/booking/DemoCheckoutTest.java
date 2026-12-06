package pl.rento.booking;

import java.security.Principal;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import pl.rento.inventory.ListingAvailability;
import pl.rento.inventory.StayDates;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=${RENTO_TEST_DB_URL}",
        "RENTO_RENTER_USERNAME=test-renter",
        "RENTO_RENTER_PASSWORD=demo-renter",
        "RENTO_OWNER_USERNAME=test-owner",
        "RENTO_OWNER_PASSWORD=demo-owner",
        "OTEL_EXPORTER_OTLP_TRACES_ENDPOINT="
})
@ActiveProfiles({"local-owner", "local-renter"})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "RENTO_TEST_DB_URL", matches = ".+")
@Transactional
class DemoCheckoutTest {
    @Autowired JdbcClient jdbc;
    @Autowired StayQuotes quotes;
    @Autowired ReservationHolds holds;
    @Autowired DemoCheckout checkout;
    @Autowired MockMvc mvc;

    @Test
    void authorizedPaymentSurvivesExpiryAndDuplicateCapture() throws Exception {
        UUID unit = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO listings (id, title, status, public_location, owner_username)
                VALUES (?, 'Checkout test', 'PUBLISHED', ST_SetSRID(ST_MakePoint(21, 52), 4326), 'test-owner')
                """).param(unit).update();
        jdbc.sql("INSERT INTO listing_units (listing_id, nightly_rate_grosz) VALUES (?, 25000)").param(unit).update();
        Principal renter = () -> "checkout-" + unit;
        LocalDate start = LocalDate.now().plusDays(7);
        UUID id = quotes.issue(unit, new StayDates(start, start.plusDays(2))).id();
        holds.accept(renter, id);
        var payment = new DemoCheckout.Payment(DemoCheckout.Outcome.APPROVE);
        assertEquals("CAPTURE_PENDING", checkout.pay(renter, id, payment).status());
        var ownerBookings = "/api/owner/listings/" + unit + "/bookings";
        mvc.perform(get(ownerBookings).session(ownerSession("test-owner")))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        jdbc.sql("""
                UPDATE reservation_holds SET expires_at = now(), payment_accepted_at = now()
                WHERE quote_id = ?
                """).param(id).update();
        jdbc.sql("DELETE FROM stay_quotes WHERE id = ?").param(id).update();
        assertEquals(0, jdbc.sql(ListingAvailability.RELEASE_EXPIRED).param(unit).update());
        quotes.removeExpired();
        checkout.captureAuthorizedPayments();
        checkout.captureAuthorizedPayments();

        var booking = checkout.list(renter).getFirst();
        assertEquals("CONFIRMED", booking.status());
        assertEquals(50000, booking.totalGrosz());
        assertEquals(booking, checkout.pay(renter, id, payment));
        assertTrue(jdbc.sql("SELECT payment_accepted_at IS NULL FROM reservation_holds WHERE quote_id = ?")
                .param(id).query(Boolean.class).single());
        assertEquals(1, jdbc.sql("SELECT count(*) FROM unit_calendar WHERE hold_id = ?").param(id).query(Integer.class).single());
        mvc.perform(get(ownerBookings).session(ownerSession("test-owner")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        [{"checkIn":"%s","checkOut":"%s","currency":"PLN","totalGrosz":50000}]
                        """.formatted(start, start.plusDays(2)), JsonCompareMode.STRICT));
        mvc.perform(get(ownerBookings).session(ownerSession("other-owner"))).andExpect(status().isNotFound());
    }

    private MockHttpSession ownerSession(String username) {
        var authentication = UsernamePasswordAuthenticationToken.authenticated(username, null,
                AuthorityUtils.createAuthorityList("ROLE_OWNER"));
        var session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(authentication));
        return session;
    }
}
