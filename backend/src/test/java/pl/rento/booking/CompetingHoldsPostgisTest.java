package pl.rento.booking;

import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.testng.AbstractTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import org.testng.annotations.Test;

import pl.rento.inventory.StayDates;
import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@PostgisIntegration
public class CompetingHoldsPostgisTest extends AbstractTestNGSpringContextTests {
    @Autowired JdbcClient jdbc;
    @Autowired StayQuotes quotes;
    @Autowired HoldService holds;
    @Autowired MockMvc mvc;

    @Test(groups = {"integration", "regression"})
    public void competingRentersCanClaimTheSameDatesOnlyOnce() throws Exception {
        var listing = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        var stay = new StayDates(LocalDate.of(2035, 6, 10), LocalDate.of(2035, 6, 12));
        try {
            var firstQuote = quotes.issue(listing, stay);
            var secondQuote = quotes.issue(listing, stay);
            var start = new CyclicBarrier(2);
            try (var renters = Executors.newFixedThreadPool(2)) {
                var first = renters.submit(claim(start, "first-renter", firstQuote));
                var second = renters.submit(claim(start, "second-renter", secondQuote));
                assertThat(new HttpStatus[]{first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)})
                        .containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT);
            }

            var adjacent = new StayDates(stay.checkOut(), stay.checkOut().plusDays(2));
            var adjacentQuote = quotes.issue(listing, adjacent);
            assertThat(holds.accept(() -> "third-renter", adjacentQuote.id()).checkIn())
                    .isEqualTo(stay.checkOut());
            assertThat(jdbc.sql("SELECT count(*) FROM unit_calendar WHERE unit_id = ?")
                    .param(listing).query(Long.class).single()).isEqualTo(2L);
        } finally {
            deleteListing(listing);
        }
    }

    @Test(groups = {"integration", "regression"})
    public void ownerBlockAndRenterHoldsCompeteForTheSameInventory() throws Exception {
        var listing = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        var stay = new StayDates(LocalDate.of(2035, 6, 10), LocalDate.of(2035, 6, 12));
        try {
            var firstQuote = quotes.issue(listing, stay);
            var secondQuote = quotes.issue(listing, stay);
            var start = new CyclicBarrier(3);
            try (var contenders = Executors.newFixedThreadPool(3)) {
                var first = contenders.submit(claim(start, "first-renter", firstQuote));
                var second = contenders.submit(claim(start, "second-renter", secondQuote));
                var owner = contenders.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return mvc.perform(post("/api/owner/listings/{id}/blocks", listing)
                                    .with(user("test-owner").roles("OWNER")).with(csrf())
                                    .contentType(APPLICATION_JSON).content("""
                                            {"checkIn":"2035-06-10","checkOut":"2035-06-12"}
                                            """))
                            .andReturn().getResponse().getStatus();
                });
                var ownerStatus = HttpStatus.valueOf(owner.get(10, TimeUnit.SECONDS));
                assertThat(ownerStatus).isIn(HttpStatus.CREATED, HttpStatus.CONFLICT);
                assertThat(new HttpStatus[]{first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS),
                        ownerStatus}).containsExactlyInAnyOrder(
                        ownerStatus == HttpStatus.CREATED ? HttpStatus.CREATED : HttpStatus.OK,
                        HttpStatus.CONFLICT, HttpStatus.CONFLICT);
                assertThat(jdbc.sql("SELECT count(*) FROM reservation_holds WHERE unit_id = ?")
                        .param(listing).query(Long.class).single())
                        .isEqualTo(ownerStatus == HttpStatus.CREATED ? 0L : 1L);
            }
            assertThat(jdbc.sql("SELECT count(*) FROM unit_calendar WHERE unit_id = ?")
                    .param(listing).query(Long.class).single()).isEqualTo(1L);
            var adjacent = new StayDates(stay.checkOut(), stay.checkOut().plusDays(2));
            assertThat(holds.accept(() -> "third-renter", quotes.issue(listing, adjacent).id()).checkIn())
                    .isEqualTo(stay.checkOut());
        } finally {
            deleteListing(listing);
        }
    }

    @Test(groups = {"integration", "regression"})
    public void skippedCalendarInsertRollsBackHold() {
        var listing = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        try {
            LocalDate arrival = LocalDate.now().plusDays(7);
            var quote = quotes.issue(listing, new StayDates(arrival, arrival.plusDays(2)));
            jdbc.sql("""
                    CREATE FUNCTION skip_test_calendar_insert() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN
                        IF NEW.hold_id = '%s'::uuid THEN RETURN NULL; END IF;
                        RETURN NEW;
                    END
                    $$
                    """.formatted(quote.id())).update();
            jdbc.sql("""
                    CREATE TRIGGER skip_test_calendar_insert BEFORE INSERT ON unit_calendar
                    FOR EACH ROW EXECUTE FUNCTION skip_test_calendar_insert()
                    """).update();
            assertThatThrownBy(() -> holds.accept(() -> "rollback-renter", quote.id()))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
            assertThat(jdbc.sql("SELECT count(*) FROM reservation_holds WHERE quote_id = ?")
                    .param(quote.id()).query(Long.class).single()).isZero();
        } finally {
            jdbc.sql("DROP TRIGGER IF EXISTS skip_test_calendar_insert ON unit_calendar").update();
            jdbc.sql("DROP FUNCTION IF EXISTS skip_test_calendar_insert()").update();
            deleteListing(listing);
        }
    }

    private void deleteListing(UUID listing) {
        jdbc.sql("DELETE FROM unit_calendar WHERE unit_id = ?").param(listing).update();
        jdbc.sql("DELETE FROM reservation_holds WHERE unit_id = ?").param(listing).update();
        jdbc.sql("DELETE FROM stay_quotes WHERE unit_id = ?").param(listing).update();
        jdbc.sql("DELETE FROM listing_units WHERE listing_id = ?").param(listing).update();
        jdbc.sql("DELETE FROM listings WHERE id = ?").param(listing).update();
    }

    private Callable<HttpStatus> claim(CyclicBarrier start, String renter, StayQuotes.Quote quote) {
        return () -> {
            start.await(5, TimeUnit.SECONDS);
            try {
                holds.accept(() -> renter, quote.id());
                return HttpStatus.OK;
            } catch (ResponseStatusException exception) {
                if (exception.getStatusCode() == HttpStatus.CONFLICT) return HttpStatus.CONFLICT;
                throw exception;
            }
        };
    }
}
