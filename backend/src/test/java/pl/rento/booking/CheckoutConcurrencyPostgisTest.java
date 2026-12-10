package pl.rento.booking;

import java.security.Principal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.testng.AbstractTestNGSpringContextTests;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import pl.rento.inventory.StayDates;
import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;

import static java.time.Duration.ofSeconds;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@PostgisIntegration
public class CheckoutConcurrencyPostgisTest extends AbstractTestNGSpringContextTests {
    private static final DemoCheckout.Payment APPROVE = new DemoCheckout.Payment(DemoCheckout.Outcome.APPROVE);
    private final Principal renter = () -> "checkout-race-renter";

    @Autowired JdbcClient jdbc;
    @Autowired StayQuotes quotes;
    @Autowired ReservationHolds holds;
    @Autowired DemoCheckout checkout;
    @Autowired TransactionTemplate transactions;

    private UUID listingId;
    private UUID quoteId;

    @BeforeMethod(alwaysRun = true)
    public void createActiveHold() {
        listingId = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        LocalDate checkIn = LocalDate.now().plusDays(7);
        quoteId = quotes.issue(listingId, new StayDates(checkIn, checkIn.plusDays(2))).id();
        holds.accept(renter, quoteId);
    }

    @AfterMethod(alwaysRun = true)
    public void deleteListing() {
        jdbc.sql("DELETE FROM reservation_holds WHERE unit_id = ?").param(listingId).update();
        jdbc.sql("DELETE FROM stay_quotes WHERE unit_id = ?").param(listingId).update();
        jdbc.sql("DELETE FROM listing_units WHERE listing_id = ?").param(listingId).update();
        jdbc.sql("DELETE FROM listings WHERE id = ?").param(listingId).update();
    }

    @Test(groups = {"integration", "regression"})
    public void concurrentApprovalsConvergeOnOneBooking() throws Exception {
        var start = new CyclicBarrier(2);
        try (var requests = Executors.newFixedThreadPool(2)) {
            var first = requests.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return checkout.pay(renter, quoteId, APPROVE);
            });
            start.await(5, TimeUnit.SECONDS);
            var second = checkout.pay(renter, quoteId, APPROVE);
            assertThat(first.get(10, TimeUnit.SECONDS).id()).isEqualTo(second.id()).isEqualTo(quoteId);
        }

        checkout.captureAuthorizedPayments();

        assertThat(checkout.list(renter)).singleElement().satisfies(booking -> {
            assertThat(booking.id()).isEqualTo(quoteId);
            assertThat(booking.status()).isEqualTo(DemoCheckout.BookingStatus.CONFIRMED);
        });
        assertThat(jdbc.sql("SELECT count(*) FROM unit_calendar WHERE hold_id = ?")
                .param(quoteId).query(Long.class).single()).isEqualTo(1L);
    }

    @Test(groups = {"integration", "regression"})
    public void approvalChecksExpiryAfterWaitingForHoldLock() throws Exception {
        var paymentSession = new CompletableFuture<Integer>();
        try (var requests = Executors.newSingleThreadExecutor()) {
            // Keep the hold locked until the database confirms that approval is waiting for it.
            var approval = transactions.execute(lock -> {
                jdbc.sql("SELECT quote_id FROM reservation_holds WHERE quote_id = ? FOR UPDATE")
                        .param(quoteId).query(UUID.class).single();
                var pending = requests.submit(() -> approveOnSeparateConnection(paymentSession));
                int backendPid = paymentSession.orTimeout(5, TimeUnit.SECONDS).join();
                await().pollInSameThread().atMost(ofSeconds(5)).until(() -> jdbc.sql("""
                        SELECT pg_backend_pid() = ANY(pg_blocking_pids(?))
                        """).param(backendPid).query(Boolean.class).single());
                jdbc.sql("UPDATE reservation_holds SET expires_at = clock_timestamp() WHERE quote_id = ?")
                        .param(quoteId).update();
                return pending;
            });
            assertThat(approval.get(10, TimeUnit.SECONDS)).isEqualTo(HttpStatus.GONE);
        }

        assertThat(checkout.list(renter)).isEmpty();
        assertThat(jdbc.sql("SELECT payment_accepted_at FROM reservation_holds WHERE quote_id = ?")
                .param(quoteId).query(OffsetDateTime.class).optional()).isEmpty();
    }

    private HttpStatus approveOnSeparateConnection(CompletableFuture<Integer> paymentSession) {
        try {
            transactions.executeWithoutResult(transaction -> {
                paymentSession.complete(jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single());
                checkout.pay(renter, quoteId, APPROVE);
            });
            return HttpStatus.OK;
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode() == HttpStatus.GONE) return HttpStatus.GONE;
            throw exception;
        }
    }
}
