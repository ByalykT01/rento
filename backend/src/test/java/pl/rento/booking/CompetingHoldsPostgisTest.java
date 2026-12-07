package pl.rento.booking;

import java.time.LocalDate;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.testng.AbstractTestNGSpringContextTests;
import org.springframework.web.server.ResponseStatusException;
import org.testng.annotations.Test;

import pl.rento.inventory.StayDates;
import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;

import static org.assertj.core.api.Assertions.assertThat;

@PostgisIntegration
public class CompetingHoldsPostgisTest extends AbstractTestNGSpringContextTests {
    @Autowired JdbcClient jdbc;
    @Autowired StayQuotes quotes;
    @Autowired ReservationHolds holds;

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
            jdbc.sql("DELETE FROM reservation_holds WHERE unit_id = ?").param(listing).update();
            jdbc.sql("DELETE FROM stay_quotes WHERE unit_id = ?").param(listing).update();
            jdbc.sql("DELETE FROM listing_units WHERE listing_id = ?").param(listing).update();
            jdbc.sql("DELETE FROM listings WHERE id = ?").param(listing).update();
        }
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
