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
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import pl.rento.inventory.StayDates;
import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;

import static org.assertj.core.api.Assertions.assertThat;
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

    private UUID listing;
    private final StayDates stay = new StayDates(LocalDate.of(2035, 6, 10), LocalDate.of(2035, 6, 12));

    @BeforeMethod(alwaysRun = true)
    public void publishListing() {
        listing = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
    }

    @AfterMethod(alwaysRun = true)
    public void deleteListing() {
        jdbc.sql("DELETE FROM unit_calendar WHERE unit_id = ?").param(listing).update();
        ListingFixture.remove(jdbc, listing);
    }

    @Test(groups = {"integration", "regression"})
    public void competingRentersCanClaimTheSameDatesOnlyOnce() throws Exception {
        var firstQuote = quotes.issue(listing, stay);
        var secondQuote = quotes.issue(listing, stay);
        var start = new CyclicBarrier(2);
        try (var renters = Executors.newFixedThreadPool(2)) {
            var first = renters.submit(claim(start, "first-renter", firstQuote));
            var second = renters.submit(claim(start, "second-renter", secondQuote));
            assertThat(new HttpStatus[]{first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT);
        }

        assertThat(jdbc.sql("SELECT count(*) FROM reservation_holds WHERE unit_id = ?")
                .param(listing).query(Long.class).single()).isEqualTo(1L);
        assertAdjacentStayAvailable();
    }

    @Test(groups = {"integration", "regression"})
    public void ownerBlockAndRenterHoldsCompeteForTheSameInventory() throws Exception {
        var firstQuote = quotes.issue(listing, stay);
        var secondQuote = quotes.issue(listing, stay);
        var start = new CyclicBarrier(3);
        try (var contenders = Executors.newFixedThreadPool(3)) {
            var first = contenders.submit(claim(start, "first-renter", firstQuote));
            var second = contenders.submit(claim(start, "second-renter", secondQuote));
            var owner = contenders.submit(() -> blockDates(start));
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
        assertAdjacentStayAvailable();
    }

    private int blockDates(CyclicBarrier start) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        return mvc.perform(post("/api/owner/listings/{id}/blocks", listing)
                        .with(user("test-owner").roles("OWNER")).with(csrf())
                        .contentType(APPLICATION_JSON).content("""
                                {"checkIn":"%s","checkOut":"%s"}
                                """.formatted(stay.checkIn(), stay.checkOut())))
                .andReturn().getResponse().getStatus();
    }

    private void assertAdjacentStayAvailable() {
        assertThat(jdbc.sql("SELECT count(*) FROM unit_calendar WHERE unit_id = ?")
                .param(listing).query(Long.class).single()).isEqualTo(1L);
        var adjacent = new StayDates(stay.checkOut(), stay.checkOut().plusDays(2));
        var adjacentQuote = quotes.issue(listing, adjacent);
        assertThat(holds.accept(() -> "third-renter", adjacentQuote.id()).checkIn())
                .isEqualTo(stay.checkOut());
        assertThat(jdbc.sql("SELECT count(*) FROM unit_calendar WHERE unit_id = ?")
                .param(listing).query(Long.class).single()).isEqualTo(2L);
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
