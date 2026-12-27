package pl.rento.owner;

import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.testng.AbstractTransactionalTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.testng.annotations.Test;

import pl.rento.testing.ListingFixture;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=${RENTO_TEST_DB_URL}")
@ActiveProfiles("private-staging")
@AutoConfigureMockMvc
public class StagingAccountsPostgisTest extends AbstractTransactionalTestNGSpringContextTests {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    @DynamicPropertySource
    static void stagingRoster(DynamicPropertyRegistry registry) throws IOException {
        var roster = Files.createTempFile("rento-test-accounts-", ".txt");
        roster.toFile().deleteOnExit();
        var encoder = new BCryptPasswordEncoder();
        Files.writeString(roster, """
                OWNER owner-alice {bcrypt}%s
                OWNER owner-bob {bcrypt}%s
                RENTER renter-carol {bcrypt}%s
                RENTER renter-dave {bcrypt}%s
                """.formatted(encoder.encode("alice-test"), encoder.encode("bob-test"),
                encoder.encode("carol-test"), encoder.encode("dave-test")));
        registry.add("RENTO_STAGING_ACCOUNTS_FILE", roster::toString);
    }

    @Test(groups = {"integration", "regression"})
    public void onlyTheListingOwnerCanReadCalendarBlocks() throws Exception {
        var alice = signIn("owner-alice", "alice-test");
        var bob = signIn("owner-bob", "bob-test");
        UUID listing = aliceListing();

        mvc.perform(get("/api/owner/listings/{id}/blocks", listing).session(alice)).andExpect(status().isOk());
        mvc.perform(get("/api/owner/listings/{id}/blocks", listing).session(bob)).andExpect(status().isNotFound());
        mvc.perform(get("/api/listings/{id}", listing)).andExpect(status().isOk());
    }

    @Test(groups = {"integration", "regression"})
    public void onlyParticipantsCanReadOrSubscribeToMessages() throws Exception {
        var carol = signIn("renter-carol", "carol-test");
        var dave = signIn("renter-dave", "dave-test");

        UUID conversation = carolConversation(aliceListing());

        mvc.perform(get("/api/conversations/{id}/messages", conversation).session(carol)).andExpect(status().isOk());
        mvc.perform(get("/api/conversations/{id}/messages", conversation).session(dave)).andExpect(status().isNotFound());
        mvc.perform(get("/api/conversations/{id}/events", conversation).session(dave)).andExpect(status().isNotFound());
        mvc.perform(get("/api/conversations/{id}/messages", conversation)).andExpect(status().isUnauthorized());
    }

    @Test(groups = {"integration", "regression"})
    public void anotherRenterCannotRevealOrCancelTheBooking() throws Exception {
        var carol = signIn("renter-carol", "carol-test");
        var dave = signIn("renter-dave", "dave-test");

        UUID booking = carolBooking(aliceListing());

        mvc.perform(get("/api/renter/bookings/{id}/location", booking).session(carol)).andExpect(status().isOk());
        mvc.perform(get("/api/renter/bookings/{id}/location", booking).session(dave)).andExpect(status().isNotFound());
        mvc.perform(put("/api/renter/bookings/{id}/cancellation", booking).session(dave).with(csrf()))
                .andExpect(status().isNotFound());
    }

    private UUID aliceListing() {
        UUID listing = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        jdbc.sql("UPDATE listings SET owner_username = 'owner-alice' WHERE id = ?").param(listing).update();
        return listing;
    }

    private UUID carolConversation(UUID listing) {
        UUID conversation = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO conversations (id, listing_id, owner_username, renter_username)
                VALUES (?, ?, 'owner-alice', 'renter-carol')
                """).params(conversation, listing).update();
        return conversation;
    }

    private UUID carolBooking(UUID listing) {
        UUID booking = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO reservation_holds (quote_id, renter, unit_id, check_in, check_out, currency,
                    nightly_rate_grosz, expires_at, booking_status, payment_accepted_at, checkout_mode)
                VALUES (?, 'renter-carol', ?, current_date + 7, current_date + 9, 'PLN',
                    25000, now(), 'CONFIRMED', now(), 'DEMO')
                """).params(booking, listing).update();
        jdbc.sql("""
                INSERT INTO unit_calendar (id, unit_id, check_in, check_out, hold_id)
                SELECT ?, unit_id, check_in, check_out, quote_id FROM reservation_holds WHERE quote_id = ?
                """).params(UUID.randomUUID(), booking).update();
        jdbc.sql("""
                UPDATE listings SET private_address = 'Fictional 9, Warsaw',
                    exact_location = ST_SetSRID(ST_MakePoint(21.013, 52.249), 4326) WHERE id = ?
                """).param(listing).update();
        return booking;
    }

    private MockHttpSession signIn(String username, String password) throws Exception {
        return (MockHttpSession) mvc.perform(formLogin().user(username).password(password))
                .andExpect(status().is3xxRedirection()).andReturn().getRequest().getSession(false);
    }
}
