package pl.rento.booking;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.testng.AbstractTestNGSpringContextTests;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import pl.rento.inventory.StayAdmission;
import pl.rento.inventory.StayDates;
import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@PostgisIntegration
@Import(ProviderCheckoutPostgisTest.ProviderConfiguration.class)
@TestPropertySource(properties = "rento.provider.worker.enabled=false")
public class PaymentRecoveryPostgisTest extends AbstractTestNGSpringContextTests {
    @Autowired JdbcClient jdbc;
    @Autowired StayQuotes quotes;
    @Autowired HoldService holds;
    @Autowired PaymentAttempts attempts;
    @Autowired PaymentWork work;
    @Autowired PaymentNotifications notifications;
    @Autowired BookingService bookings;
    @Autowired FakePaymentProvider provider;
    @Autowired MockMvc mvc;
    @Autowired TransactionTemplate transactions;
    @Autowired PrometheusMeterRegistry metrics;

    private UUID listing;
    private UUID booking;
    private UUID competingQuote;
    private StayDates dates;

    @BeforeMethod(alwaysRun = true)
    public void createHold() {
        listing = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        jdbc.sql("""
                UPDATE listings SET private_address = 'Fictional 9, Warsaw',
                    exact_location = ST_SetSRID(ST_MakePoint(21.013, 52.249), 4326) WHERE id = ?
                """).param(listing).update();
        dates = new StayDates(StayAdmission.today().plusDays(7), StayAdmission.today().plusDays(9));
        booking = quotes.issue(listing, dates).id();
        competingQuote = quotes.issue(listing, dates).id();
        holds.accept(() -> "first", booking);
    }

    @AfterMethod(alwaysRun = true)
    public void cleanUp() {
        jdbc.sql("DELETE FROM payment_events WHERE provider_intent_id = ?").param(provider.intentId(booking)).update();
        jdbc.sql("DELETE FROM payment_operations WHERE booking_id = ?").param(booking).update();
        jdbc.sql("DELETE FROM payment_attempts WHERE booking_id = ?").param(booking).update();
        ListingFixture.remove(jdbc, listing);
    }

    @Test(groups = {"integration", "regression"})
    public void concurrentAttemptsStartOnePayment() throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return startAttempt(booking);
            });
            var second = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return startAttempt(booking);
            });
            var firstResult = first.get(5, TimeUnit.SECONDS);
            var secondResult = second.get(5, TimeUnit.SECONDS);
            assertThat(firstResult.attempt()).isEqualTo(secondResult.attempt());
            assertThat(firstResult.created()).isNotEqualTo(secondResult.created());
        }
    }

    @Test(groups = {"integration", "regression"})
    public void lostCreationResponseRetriesTheSameIntent() {
        int intentsBefore = provider.intentCount();
        startAttempt(booking);
        provider.loseCreateResponse();
        runNext();
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.CREATING);
        dueNow();
        runNext();
        assertThat(provider.intentCount()).isEqualTo(intentsBefore + 1);
    }

    @Test(groups = {"integration", "regression"})
    public void lostCaptureResponseSurvivesExpiryAndWorkerReplacement() throws Exception {
        int capturesBefore = provider.captureCount();
        authorizeAfterLostCreationResponse();

        provider.loseCaptureResponse();
        runNext();
        assertThat(provider.captureCount()).isEqualTo(capturesBefore + 1);
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.CAPTURE_PENDING);
        expireHold();
        quotes.removeExpired();
        bookings.captureAuthorizedPayments();

        assertPendingPaymentProtectsInventory();

        dueNow();
        runNext();
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.CAPTURED);
        assertThat(provider.captureCount()).isEqualTo(capturesBefore + 1);
        assertThat(bookings.list(() -> "first")).singleElement().satisfies(stay -> {
            assertThat(stay.status()).isEqualTo(BookingService.BookingStatus.CONFIRMED);
            assertThat(stay.totalGrosz()).isEqualTo(50000);
        });
        mvc.perform(get("/api/renter/bookings/{id}/location", booking).with(user("first").roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.address").value("Fictional 9, Warsaw"));
        mvc.perform(get("/api/owner/listings/{id}/bookings", listing).with(user("test-owner").roles("OWNER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        assertThat(jdbc.sql("SELECT hold_id FROM unit_calendar WHERE unit_id = ?")
                .param(listing).query(UUID.class).list()).containsExactly(booking);
    }

    private void authorizeAfterLostCreationResponse() {
        startAttempt(booking);
        provider.loseCreateResponse();
        runNext();
        dueNow();
        runNext();
        provider.setState(provider.intentId(booking), PaymentProvider.State.AUTHORIZED);
        runNext();
    }

    private void assertPendingPaymentProtectsInventory() throws Exception {
        assertThatThrownBy(() -> holds.accept(() -> "second", competingQuote))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        mvc.perform(post("/api/owner/listings/{id}/blocks", listing).with(user("test-owner").roles("OWNER"))
                        .with(csrf()).contentType(APPLICATION_JSON).content("""
                        {"checkIn":"%s","checkOut":"%s"}
                        """.formatted(dates.checkIn(), dates.checkOut())))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/renter/bookings/{id}/location", booking).with(user("first").roles("RENTER")))
                .andExpect(status().isNotFound());
    }

    @Test(groups = {"integration", "regression"})
    public void lateAuthorizationIsVoidedWithoutTouchingReplacementHold() {
        startAttempt(booking);
        runNext();
        expireHold();
        quotes.removeExpired();
        UUID replacement = quotes.issue(listing, dates).id();
        holds.accept(() -> "second", replacement);
        provider.setState(provider.intentId(booking), PaymentProvider.State.AUTHORIZED);
        runNext();
        runNext();
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.EXPIRED);
        assertThat(provider.retrieve(provider.intentId(booking)).state()).isEqualTo(PaymentProvider.State.VOIDED);
        assertThat(holds.active(() -> "second")).extracting(HoldService.Hold::quoteId).containsExactly(replacement);
    }

    @Test(groups = {"integration", "regression"})
    public void terminalUncapturedFailureReleasesTheDates() {
        startAttempt(booking);
        runNext();
        provider.setState(provider.intentId(booking), PaymentProvider.State.AUTHORIZED);
        runNext();
        provider.setState(provider.intentId(booking), PaymentProvider.State.FAILED);
        runNext();
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.FAILED);
        assertThat(bookings.list(() -> "first")).extracting(BookingService.Booking::status)
                .containsExactly(BookingService.BookingStatus.PAYMENT_FAILED);
        assertThat(holds.accept(() -> "second", quotes.issue(listing, dates).id())).isNotNull();
    }

    @Test(groups = {"integration", "regression"})
    public void staleWorkerCannotFinalizeAfterAnotherClaim() {
        startAttempt(booking);
        var old = work.claim(provider).orElseThrow();
        var snapshot = provider.create(new PaymentProvider.CreateRequest(old.operationKey(), booking, "PLN", 50000, "127.0.0.1"));
        jdbc.sql("UPDATE payment_operations SET lease_until = clock_timestamp() WHERE booking_id = ?")
                .param(booking).update();
        work.resolve(old, snapshot, provider.hostedCheckout(), false);
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.CREATING);
        var replacement = work.claim(provider).orElseThrow();
        work.resolve(old, snapshot, provider.hostedCheckout(), false);
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.CREATING);
        work.resolve(replacement, snapshot, provider.hostedCheckout(), false);
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.AWAITING_AUTHORIZATION);
    }

    @Test(groups = {"integration", "regression"})
    public void duplicateAndOldEventsOnlyWakeUnfinishedOperations() {
        startAttempt(booking);
        runNext();
        runNext();
        provider.setState(provider.intentId(booking), PaymentProvider.State.AUTHORIZED);
        notifications.receive(provider.name(), provider.account(), "authorization-" + booking, provider.intentId(booking));
        notifications.receive(provider.name(), provider.account(), "authorization-" + booking, provider.intentId(booking));
        runNext();
        runNext();
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.CAPTURED);

        notifications.receive(provider.name(), provider.account(), "old-authorization-" + booking, provider.intentId(booking));
        assertThat(new PaymentWorker(work, List.of(provider)).processOne(provider)).isFalse();
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.CAPTURED);
        assertThat(jdbc.sql("SELECT count(*) FROM payment_events WHERE provider_intent_id = ?")
                .param(provider.intentId(booking)).query(Integer.class).single()).isEqualTo(2);
    }

    @Test(groups = {"integration", "regression"})
    public void stalledProviderWorkIsVisibleUntilReconciled() {
        startAttempt(booking);
        runNext();
        var oldest = metrics.get("rento.provider.work.oldest").gauge();
        var outstanding = metrics.get("rento.provider.work.outstanding").gauge();
        assertThat(oldest.value()).isZero();
        assertThat(outstanding.value()).isEqualTo(1);
        provider.setState(provider.intentId(booking), PaymentProvider.State.AUTHORIZED);
        runNext();
        jdbc.sql("""
                UPDATE payment_operations SET created_at = clock_timestamp() - interval '90 seconds'
                WHERE booking_id = ? AND kind = 'CAPTURE'
                """).param(booking).update();
        assertThat(oldest.value()).isGreaterThanOrEqualTo(90);
        runNext();
        assertThat(oldest.value()).isZero();
        assertThat(outstanding.value()).isZero();
    }

    @Test(groups = {"integration", "regression"})
    public void authorizationChecksDeadlineAfterWaitingForInventoryLock() throws Exception {
        startAttempt(booking);
        runNext();
        provider.setState(provider.intentId(booking), PaymentProvider.State.AUTHORIZED);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var pending = transactions.execute(transaction -> {
                int pid = jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single();
                jdbc.sql("SELECT quote_id FROM reservation_holds WHERE quote_id = ? FOR UPDATE")
                        .param(booking).query(UUID.class).single();
                var result = executor.submit(this::runNext);
                await().pollInSameThread().atMost(java.time.Duration.ofSeconds(5)).until(() -> jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))
                        """).param(pid).query(Boolean.class).single());
                expireHold();
                return result;
            });
            pending.get(10, TimeUnit.SECONDS);
        }
        runNext();
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.EXPIRED);
        assertThat(provider.retrieve(provider.intentId(booking)).state()).isEqualTo(PaymentProvider.State.VOIDED);
    }

    @Test(groups = {"integration", "regression"})
    public void mismatchedCaptureRequiresReviewAndRetainsInventory() {
        startAttempt(booking);
        runNext();
        provider.setState(provider.intentId(booking), PaymentProvider.State.AUTHORIZED);
        runNext();
        provider.setCapturedAmount(provider.intentId(booking), 49_999);
        runNext();
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.CAPTURE_PENDING);
        assertThat(metrics.get("rento.provider.work.review").gauge().value()).isEqualTo(1);
        assertThatThrownBy(() -> holds.accept(() -> "second", competingQuote))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test(groups = {"integration", "regression"})
    public void awaitingAuthorizationCanResumeOnTheSameIntent() {
        int count = provider.intentCount();
        startAttempt(booking);
        runNext();
        runNext();
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.AWAITING_AUTHORIZATION);
        assertThat(holds.active(() -> "first")).extracting(HoldService.Hold::quoteId).containsExactly(booking);
        assertThat(startAttempt(booking).created()).isFalse();
        provider.setState(provider.intentId(booking), PaymentProvider.State.AUTHORIZED);
        dueNow();
        runNext();
        runNext();
        assertThat(provider.intentCount()).isEqualTo(count + 1);
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.CAPTURED);
    }

    @Test(groups = {"integration", "regression"})
    public void uncertainCreationIsNotRetriedAfterProviderIdempotencyExpires() {
        int initial = provider.intentCount();
        startAttempt(booking);
        provider.loseCreateResponse();
        runNext();
        jdbc.sql("""
                UPDATE payment_operations SET first_claimed_at = clock_timestamp() - interval '2 hours'
                WHERE booking_id = ?
                """).param(booking).update();
        dueNow();
        runNext();
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.CREATING);
        assertThat(provider.intentCount()).isEqualTo(initial + 1);
        assertThat(metrics.get("rento.provider.work.review").gauge().value()).isEqualTo(1);
    }

    @Test(groups = {"integration", "regression"})
    public void notificationDuringAnInFlightCheckSurvivesItsStaleResponse() {
        startAttempt(booking);
        runNext();
        var claim = work.claim(provider).orElseThrow();
        var waiting = provider.retrieve(claim.providerIntentId());
        provider.setState(claim.providerIntentId(), PaymentProvider.State.AUTHORIZED);
        notifications.receive(provider.name(), provider.account(), "approved-" + booking, claim.providerIntentId());
        work.resolve(claim, waiting, provider.hostedCheckout(), false);
        runNext();
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.CAPTURE_PENDING);
    }

    @Test(groups = {"integration", "regression"})
    public void recoveredCreateAcceptsKnownAuthorizationBeforeTheHoldDeadline() {
        startAttempt(booking);
        provider.loseCreateResponse();
        runNext();
        provider.setState(provider.intentId(booking), PaymentProvider.State.AUTHORIZED);
        dueNow();
        runNext();
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.CAPTURE_PENDING);
        expireHold();
        jdbc.sql("UPDATE listings SET status = 'DRAFT' WHERE id = ?").param(listing).update();
        quotes.removeExpired();
        runNext();
        assertThat(readStatus()).isEqualTo(PaymentAttempts.Status.CAPTURED);
    }

    private PaymentAttempts.Status readStatus() {
        return attempts.find(() -> "first", booking).orElseThrow().status();
    }

    private void runNext() {
        assertThat(new PaymentWorker(work, List.of(provider)).processOne(provider)).isTrue();
    }

    private void expireHold() {
        jdbc.sql("UPDATE reservation_holds SET expires_at = clock_timestamp() WHERE quote_id = ?")
                .param(booking).update();
    }

    private void dueNow() {
        jdbc.sql("UPDATE payment_operations SET next_run_at = clock_timestamp() WHERE booking_id = ?")
                .param(booking).update();
    }
    private PaymentAttempts.Started startAttempt(UUID booking) {
        return attempts.start(() -> "first", booking, "127.0.0.1");
    }
}
