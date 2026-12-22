package pl.rento.booking;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.testng.AbstractTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import pl.rento.inventory.StayAdmission;
import pl.rento.inventory.StayDates;
import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@PostgisIntegration
@TestPropertySource(properties = {
        "rento.payu.enabled=true", "rento.provider.cancellation.enabled=true", "rento.provider.worker.enabled=false",
        "RENTO_PAYU_MANUAL_COLLECTION_CONFIRMED=true",
        "RENTO_PAYU_POS_ID=fixture-pos", "RENTO_PAYU_CLIENT_ID=fixture-client",
        "RENTO_PAYU_CLIENT_SECRET=fixture-secret", "RENTO_PAYU_SECOND_KEY=fixture-key",
        "RENTO_PAYU_RETURN_URL=http://localhost:8080/",
        "RENTO_PAYU_NOTIFY_URL=https://example.test/api/payments/payu/notifications"
})
public class PayuCheckoutPostgisTest extends AbstractTestNGSpringContextTests {
    private static final String ATTEMPT = "/api/renter/bookings/{id}/payment-attempt";
    private static final String WEBHOOK = "/api/payments/payu/notifications";
    private static final String ORDER_ID = "PAYU-order-1";
    private static final String CHECKOUT = "https://secure.snd.payu.com/pay/fixture";
    @Autowired JdbcClient jdbc;
    @Autowired StayQuotes quotes;
    @Autowired HoldService holds;
    @Autowired PaymentWork work;
    @Autowired MockMvc mvc;
    @Autowired RefundWork refundWork;
    @Autowired DataSource dataSource;

    private UUID listing;
    private UUID booking;
    private PayuFixture fixture;
    private PaymentWorker worker;
    private PayuPaymentProvider provider;

    @BeforeMethod(alwaysRun = true)
    public void setup() throws IOException {
        listing = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        var dates = new StayDates(StayAdmission.today().plusDays(7), StayAdmission.today().plusDays(9));
        booking = quotes.issue(listing, dates).id();
        assertThat(holds.accept(() -> "test-renter", booking).checkoutMode()).isEqualTo(CheckoutMode.PROVIDER);
        fixture = new PayuFixture();
        provider = new PayuPaymentProvider(fixture.uri(), "fixture-pos", "fixture-client", "fixture-secret",
                URI.create("http://localhost:8080/"), URI.create("https://example.test" + WEBHOOK));
        worker = new PaymentWorker(work, List.of(provider));
    }

    @AfterMethod(alwaysRun = true)
    public void cleanup() {
        if (fixture != null) fixture.close();
        jdbc.sql("DELETE FROM payment_events WHERE booking_id = ?").param(booking).update();
        jdbc.sql("DELETE FROM payment_exception_actions WHERE booking_id = ?").param(booking).update();
        jdbc.sql("DELETE FROM payment_operations WHERE booking_id = ?").param(booking).update();
        jdbc.sql("DELETE FROM refund_review_actions WHERE booking_id = ?").param(booking).update();
        jdbc.sql("DELETE FROM payment_refunds WHERE booking_id = ?").param(booking).update();
        jdbc.sql("DELETE FROM payment_attempts WHERE booking_id = ?").param(booking).update();
        jdbc.sql("DELETE FROM reservation_holds WHERE unit_id = ?").param(listing).update();
        jdbc.sql("DELETE FROM stay_quotes WHERE unit_id = ?").param(listing).update();
        jdbc.sql("DELETE FROM listing_units WHERE listing_id = ?").param(listing).update();
        jdbc.sql("DELETE FROM listings WHERE id = ?").param(listing).update();
    }

    @Test(groups = {"integration", "regression"})
    public void hostedCheckoutConfirmsOnlyAfterVerifiedFullCapture() throws Exception {
        startCheckout();
        runNext();
        assertThat(fixture.order.path("extOrderId").asString()).isEqualTo(booking + ":CREATE");
        assertThat(fixture.order.path("totalAmount").asString()).isEqualTo("50000");
        assertThat(fixture.order.path("customerIp").asString()).isEqualTo("127.0.0.1");
        assertThat(fixture.order.at("/payMethods/payMethod/value").asString()).isEqualTo("c");
        mvc.perform(get(ATTEMPT, booking).with(user("test-renter").roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.checkoutUrl").value(CHECKOUT));
        mvc.perform(get(ATTEMPT, booking).with(user("other").roles("RENTER")))
                .andExpect(status().isNotFound());

        // A notification alone cannot authorize inventory or confirm a booking.
        String body = fixture.notification("COMPLETED");
        mvc.perform(post(WEBHOOK).contentType(APPLICATION_JSON).content(body)
                        .header("OpenPayu-Signature", signature(body) + "0"))
                .andExpect(status().isForbidden());
        mvc.perform(post(WEBHOOK).contentType(APPLICATION_JSON).content(body.replace("COMPLETED", "PENDING"))
                        .header("OpenPayu-Signature", signature(body)))
                .andExpect(status().isForbidden());
        String wrongAccount = body.replace("fixture-pos", "other-pos");
        mvc.perform(post(WEBHOOK).contentType(APPLICATION_JSON).content(wrongAccount)
                        .header("OpenPayu-Signature", signature(wrongAccount)))
                .andExpect(status().isBadRequest());
        notify(body);
        runNext();
        assertThat(paymentStatus()).isEqualTo("AWAITING_AUTHORIZATION");

        fixture.state = "WAITING_FOR_CONFIRMATION";
        notify(fixture.notification(fixture.state));
        runNext();
        assertThat(paymentStatus()).isEqualTo("CAPTURE_PENDING");
        mvc.perform(get(ATTEMPT, booking).with(user("test-renter").roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.checkoutUrl").doesNotExist());
        runNext();
        assertThat(paymentStatus()).isEqualTo("CAPTURED");
        assertThat(fixture.captures).isEqualTo(1);
        assertThat(fixture.tokenRequests).isEqualTo(1);
        assertThat(jdbc.sql("SELECT booking_status FROM reservation_holds WHERE quote_id = ?")
                .param(booking).query(String.class).single()).isEqualTo("CONFIRMED");
    }

    @Test(groups = {"integration", "regression"})
    public void lostCreationResponseRecoversOrderViaSignedNotification() throws Exception {
        fixture.loseCreate = true;
        startCheckout();
        runNext();
        assertThat(paymentStatus()).isEqualTo("CREATING");
        fixture.state = "WAITING_FOR_CONFIRMATION";
        String notice = fixture.notification(fixture.state);
        notify(notice);
        notify(notice);
        runNext();
        assertThat(paymentStatus()).isEqualTo("CAPTURE_PENDING");
        runNext();
        assertThat(paymentStatus()).isEqualTo("CAPTURED");
        assertThat(fixture.creates).isEqualTo(1);
        assertThat(fixture.captures).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM payment_events WHERE booking_id = ?")
                .param(booking).query(Integer.class).single()).isEqualTo(1);
    }

    @Test(groups = {"integration", "regression"})
    public void duplicateUnpaidOrderWithoutCheckoutUrlIsVoided() throws Exception {
        fixture.loseCreate = true;
        startCheckout();
        runNext();
        assertThat(paymentStatus()).isEqualTo("CREATING");
        jdbc.sql("UPDATE payment_operations SET next_run_at = clock_timestamp() WHERE booking_id = ?")
                .param(booking).update();
        runNext();
        runNext();
        assertThat(paymentStatus()).isEqualTo("EXPIRED");
        assertThat(fixture.creates).isEqualTo(2);
        assertThat(fixture.captures).isZero();
        assertThat(fixture.cancels).isEqualTo(1);
    }

    @Test(groups = {"integration", "regression"})
    public void authorizationAfterExpiryIsCancelledWithoutCapture() throws Exception {
        startCheckout();
        runNext();
        jdbc.sql("UPDATE reservation_holds SET expires_at = clock_timestamp() WHERE quote_id = ?").param(booking).update();
        fixture.state = "WAITING_FOR_CONFIRMATION";
        notify(fixture.notification(fixture.state));
        runNext();
        runNext();
        assertThat(paymentStatus()).isEqualTo("EXPIRED");
        assertThat(fixture.captures).isZero();
        assertThat(fixture.cancels).isEqualTo(1);
    }

    @Test(groups = {"integration", "regression"})
    public void lostCaptureResponseIsRecoveredByRetrievalWithoutAnotherCapture() throws Exception {
        startCheckout();
        runNext();
        fixture.state = "WAITING_FOR_CONFIRMATION";
        notify(fixture.notification(fixture.state));
        runNext();
        fixture.loseCapture = true;
        runNext();
        assertThat(paymentStatus()).isEqualTo("CAPTURE_PENDING");
        notify(fixture.notification("COMPLETED"));
        runNext();
        assertThat(paymentStatus()).isEqualTo("CAPTURED");
        assertThat(fixture.captures).isEqualTo(1);
    }

    @Test(groups = {"integration", "regression"})
    public void wrongCapturedAmountCannotConfirmBooking() throws Exception {
        startCheckout();
        runNext();
        fixture.state = "WAITING_FOR_CONFIRMATION";
        notify(fixture.notification(fixture.state));
        runNext();
        fixture.capturedAmount = "49999";
        runNext();
        assertThat(paymentStatus()).isEqualTo("CAPTURE_PENDING");
        assertThat(jdbc.sql("SELECT review_reason FROM payment_operations WHERE booking_id = ? AND kind = 'CAPTURE'")
                .param(booking).query(String.class).single()).contains("mismatch");
    }

    @Test(groups = {"integration", "regression"})
    public void reviewBlocksTheHostedCheckoutLink() throws Exception {
        startCheckout();
        runNext();
        fixture.totalAmount = "49999";
        runNext();
        assertThat(paymentStatus()).isEqualTo("AWAITING_AUTHORIZATION");
        assertThat(fixture.captures).isZero();
        mvc.perform(get(ATTEMPT, booking).with(user("test-renter").roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.checkoutUrl").doesNotExist());
        assertThat(jdbc.sql("SELECT review_reason FROM payment_operations WHERE booking_id = ? AND kind = 'CHECK'")
                .param(booking).query(String.class).single()).contains("mismatch");
    }

    @Test(groups = {"integration", "regression"})
    public void republishWhileVoiding() throws Exception {
        startCheckout();
        runNext();
        jdbc.sql("UPDATE listings SET status = 'DRAFT' WHERE id = ?").param(listing).update();
        runNext();
        jdbc.sql("UPDATE listings SET status = 'PUBLISHED' WHERE id = ?").param(listing).update();
        assertThat(jdbc.sql("SELECT kind FROM payment_operations WHERE booking_id = ? AND completed_at IS NULL")
                .param(booking).query(String.class).single()).isEqualTo("VOID");
        mvc.perform(get(ATTEMPT, booking).with(user("test-renter").roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.checkoutUrl").doesNotExist());
    }

    @Test(groups = {"integration", "regression"})
    public void eventDuringReview() throws Exception {
        fixture.loseCreate = true;
        startCheckout();
        runNext();
        jdbc.sql("UPDATE payment_operations SET first_claimed_at = clock_timestamp() - interval '2 hours', next_run_at = clock_timestamp() WHERE booking_id = ?").param(booking).update();
        var claim = work.claim(provider).orElseThrow();
        assertThat(work.notifiedIntents(claim)).isEmpty();
        String body = fixture.notification("PENDING");
        notify(body);
        assertThat(work.withinRetryWindow(claim, provider.safeRetryWindow())).isFalse();
        work.reviewExpiredRetryWindow(claim);
        notify(body);
        assertThat(work.notifiedIntents(claim)).containsExactly(ORDER_ID);
        runNext();
        runNext();
        assertThat(paymentStatus()).isEqualTo("EXPIRED");
        assertThat(fixture.creates).isEqualTo(1);
    }

    @Test(groups = {"integration", "regression"})
    public void repeatedProviderFailuresRequireReviewAndPreserveInventory() throws Exception {
        startCheckout();
        runNext();
        fixture.state = "WAITING_FOR_CONFIRMATION";
        notify(fixture.notification(fixture.state));
        runNext();
        fixture.failRetrieve = true;
        for (int i = 0; i < 20; i++) {
            jdbc.sql("UPDATE payment_operations SET next_run_at = clock_timestamp() WHERE booking_id = ?")
                    .param(booking).update();
            runNext();
        }
        assertThat(work.claim(provider)).isEmpty();
        assertThat(paymentStatus()).isEqualTo("CAPTURE_PENDING");
        assertThat(jdbc.sql("SELECT review_reason FROM payment_operations WHERE booking_id = ? AND kind = 'CAPTURE'")
                .param(booking).query(String.class).single()).isEqualTo("Provider retry limit reached");
        assertThat(jdbc.sql("SELECT count(*) FROM unit_calendar WHERE hold_id = ?")
                .param(booking).query(Integer.class).single()).isEqualTo(1);
        assertThat(fixture.captures).isZero();
    }

    @Test(groups = {"integration", "regression"})
    public void firstSignedOrderReferenceRecoversExhaustedCreation() throws Exception {
        fixture.loseCreate = true;
        startCheckout();
        jdbc.sql("UPDATE payment_operations SET consecutive_failures = 19 WHERE booking_id = ?").param(booking).update();
        runNext();
        assertThat(work.claim(provider)).isEmpty();
        notify(fixture.notification("PENDING"));
        runNext();
        runNext();
        assertThat(paymentStatus()).isEqualTo("EXPIRED");
        assertThat(fixture.creates).isOne();
        assertThat(fixture.cancels).isOne();
    }

    @Test(groups = {"integration", "regression"})
    public void notificationDuringLastCreateFailureGetsOneBoundedRetrievalBudget() throws Exception {
        fixture.loseCreate = true;
        startCheckout();
        runNext();
        jdbc.sql("UPDATE payment_operations SET consecutive_failures = 19, next_run_at = now() WHERE booking_id = ?")
                .param(booking).update();
        var claim = work.claim(provider).orElseThrow();
        assertThat(work.notifiedIntents(claim)).isEmpty();
        notify(fixture.notification("PENDING"));
        work.retryProviderFailure(claim, false);
        fixture.failRetrieve = true;
        runNext();
        assertThat(jdbc.sql("SELECT consecutive_failures FROM payment_operations WHERE booking_id = ?")
                .param(booking).query(Integer.class).single()).isOne();
        jdbc.sql("UPDATE payment_operations SET consecutive_failures = 19, next_run_at = now() WHERE booking_id = ?")
                .param(booking).update();
        runNext();
        notify(fixture.notification("WAITING_FOR_CONFIRMATION"));
        assertThat(work.claim(provider)).isEmpty();
        assertThat(fixture.creates).isOne();
    }

    @Test(groups = {"integration", "regression"})
    public void cancellationRefundRecoversLostResponseWithoutSubmittingTwice() throws Exception {
        startCheckout();
        runNext();
        fixture.state = "WAITING_FOR_CONFIRMATION";
        notify(fixture.notification(fixture.state));
        runNext();
        runNext();
        String cancel = "/api/renter/bookings/{id}/cancellation";
        mvc.perform(put(cancel, booking).with(user("other").roles("RENTER")).with(csrf()))
                .andExpect(status().isNotFound());
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var start = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.Callable<Void> cancellation = () -> {
                start.await();
                mvc.perform(put(cancel, booking).with(user("test-renter").roles("RENTER")).with(csrf()))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"))
                        .andExpect(jsonPath("$.refund.status").value("PENDING"))
                        .andExpect(jsonPath("$.refund.totalGrosz").value(50000));
                return null;
            };
            var first = executor.submit(cancellation);
            var second = executor.submit(cancellation);
            start.countDown();
            first.get();
            second.get();
        }
        assertThat(jdbc.sql("SELECT count(*) FROM unit_calendar WHERE hold_id = ?").param(booking).query(Long.class).single()).isZero();
        var refunds = new RefundWorker(refundWork, List.of(provider));
        assertThat(refunds.processOne(provider)).isTrue();
        assertThat(fixture.refundSubmissions).isOne();
        fixture.refundState = "FINALIZED";
        String notice = """
                {"orderId":"%s","extOrderId":"%s:CREATE","refund":%s}
                """.formatted(ORDER_ID, booking, fixture.refundDetails());
        notify(notice);
        notify(notice);
        assertThat(new RefundWorker(refundWork, List.of(provider)).processOne(provider)).isTrue();
        mvc.perform(put(cancel, booking).with(user("test-renter").roles("RENTER")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.refund.status").value("REFUNDED"));
        assertThat(fixture.refundSubmissions).isOne();
        assertThat(paymentStatus()).isEqualTo("CAPTURED");
    }

    @Test(groups = {"integration", "regression"})
    public void canceledRefundRequiresReviewAndStaleLeaseCannotFinalize() throws Exception {
        startCheckout();
        runNext();
        fixture.state = "WAITING_FOR_CONFIRMATION";
        notify(fixture.notification(fixture.state));
        runNext();
        runNext();
        mvc.perform(put("/api/renter/bookings/{id}/cancellation", booking)
                        .with(user("test-renter").roles("RENTER")).with(csrf()))
                .andExpect(status().isOk());
        var stale = refundWork.claim(provider).orElseThrow();
        assertThat(refundWork.markSubmitted(stale)).isTrue();
        // The fixture accepts the refund but returns a transport failure.
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                provider.submitRefund(stale.providerIntentId(), stale.externalId(), stale.totalGrosz(), stale.reason()))
                .isInstanceOf(IllegalStateException.class);
        jdbc.sql("UPDATE payment_refunds SET lease_until = clock_timestamp() - interval '1 second' WHERE booking_id = ?")
                .param(booking).update();
        fixture.refundState = "CANCELED";
        assertThat(new RefundWorker(refundWork, List.of(provider)).processOne(provider)).isTrue();
        refundWork.resolve(stale, new RefundProvider.Refund("refund-1", stale.externalId(), "PLN", 50000,
                RefundProvider.RefundState.FINALIZED));
        mvc.perform(get("/api/renter/bookings").with(user("test-renter").roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].refund.status").value("REVIEW"));
        assertThat(fixture.refundSubmissions).isOne();
    }

    @Test(groups = {"integration", "regression"})
    public void permanentRefundRejectionEscalatesImmediately() throws Exception {
        startCheckout();
        runNext();
        fixture.state = "WAITING_FOR_CONFIRMATION";
        notify(fixture.notification(fixture.state));
        runNext();
        runNext();
        mvc.perform(put("/api/renter/bookings/{id}/cancellation", booking)
                        .with(user("test-renter").roles("RENTER")).with(csrf()))
                .andExpect(status().isOk());
        fixture.rejectRefund = true;
        assertThat(new RefundWorker(refundWork, List.of(provider)).processOne(provider)).isTrue();
        assertThat(jdbc.sql("SELECT review_reason FROM payment_refunds WHERE booking_id = ?")
                .param(booking).query(String.class).single()).contains("9112");
    }

    @Test(groups = {"integration", "regression"})
    public void successfulSubmissionAfterOutageStartsFreshFailureBudget() throws Exception {
        cancelCapturedBooking();
        jdbc.sql("UPDATE payment_refunds SET failures = 19 WHERE booking_id = ?").param(booking).update();
        fixture.loseRefund = false;
        assertThat(processRefund()).isTrue();
        assertThat(fixture.refundSubmissions).isOne();
        assertThat(refundStatus()).isEqualTo("PENDING");
        assertThat(jdbc.sql("SELECT failures FROM payment_refunds WHERE booking_id = ?")
                .param(booking).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT provider_refund_id FROM payment_refunds WHERE booking_id = ?")
                .param(booking).query(String.class).single()).isEqualTo("refund-1");
    }

    @Test(groups = {"integration", "regression"})
    public void observedRefundCannotBeSubmittedAgainAfterEmptyRetrieval() throws Exception {
        cancelCapturedBooking();
        var externalId = jdbc.sql("SELECT external_id FROM payment_refunds WHERE booking_id = ?")
                .param(booking).query(UUID.class).single();
        fixture.loseRefund = false;
        provider.submitRefund(ORDER_ID, externalId, 50000, "Booking cancellation");
        assertThat(processRefund()).isTrue();
        fixture.hideRefund = true;
        makeRefundDue();
        assertThat(processRefund()).isTrue();
        assertThat(fixture.refundSubmissions).isOne();
        assertThat(refundStatus()).isEqualTo("PENDING");
    }

    @Test(groups = {"integration", "regression"})
    public void auditedUnsentRecoveryAllowsFirstSubmissionButRefusesUncertainRetry() throws Exception {
        cancelCapturedBooking();
        var claim = refundWork.claim(provider).orElseThrow();
        jdbc.sql("UPDATE payment_refunds SET failures = 19 WHERE booking_id = ?").param(booking).update();
        refundWork.retry(claim);
        assertThat(refundStatus()).isEqualTo("REVIEW");
        assertThat(RefundReviewFixture.resume(jdbc, booking, "submit_unsent")).isOne();
        assertThat(processRefund()).isTrue();
        assertThat(fixture.refundSubmissions).isOne();
        makeRefundDue();
        claim = refundWork.claim(provider).orElseThrow();
        refundWork.review(claim, "Operator required");
        assertThat(RefundReviewFixture.resume(jdbc, booking, "submit_unsent")).isZero();
        assertThat(RefundReviewFixture.resume(jdbc, booking, "retrieve")).isOne();
        fixture.refundState = "FINALIZED";
        assertThat(processRefund()).isTrue();
        assertThat(refundStatus()).isEqualTo("REFUNDED");
        assertThat(fixture.refundSubmissions).isOne();
        assertThat(jdbc.sql("SELECT action FROM refund_review_actions WHERE booking_id = ? ORDER BY id")
                .param(booking).query(String.class).list()).containsExactly("submit_unsent", "retrieve");
    }

    @Test(groups = {"integration", "regression"})
    public void pendingRefundEscalatesAtDeadlineEvenAfterWorkerDeath() throws Exception {
        cancelCapturedBooking();
        fixture.loseRefund = false;
        assertThat(processRefund()).isTrue();
        makeRefundDue();
        assertThat(processRefund()).isTrue();
        assertThat(refundStatus()).isEqualTo("PENDING");
        makeRefundDue();
        refundWork.claim(provider).orElseThrow();
        jdbc.sql("""
                UPDATE payment_refunds SET reconciliation_started_at = clock_timestamp() - interval '2 days',
                    lease_until = clock_timestamp() - interval '1 second' WHERE booking_id = ?
                """).param(booking).update();
        assertThat(processRefund()).isFalse();
        assertThat(refundStatus()).isEqualTo("REVIEW");
        assertThat(fixture.refundSubmissions).isOne();
    }

    @Test(groups = {"integration", "regression"})
    public void definitiveSettlementRejectionCanRetryWithSameParameters() throws Exception {
        cancelCapturedBooking();
        fixture.refundError = "9113";
        assertThat(processRefund()).isTrue();
        assertThat(refundStatus()).isEqualTo("PENDING");
        assertThat(jdbc.sql("SELECT submitted_at IS NULL FROM payment_refunds WHERE booking_id = ?")
                .param(booking).query(Boolean.class).single()).isTrue();
        fixture.refundError = null;
        fixture.loseRefund = false;
        makeRefundDue();
        assertThat(processRefund()).isTrue();
        assertThat(fixture.refundSubmissions).isEqualTo(2);
        assertThat(refundStatus()).isEqualTo("PENDING");
    }

    @Test(groups = {"integration", "regression"})
    public void mismatchedOrderTotalPreventsRefund() throws Exception {
        cancelCapturedBooking();
        fixture.totalAmount = "60000";
        assertThat(processRefund()).isTrue();
        assertThat(refundStatus()).isEqualTo("REVIEW");
        assertThat(fixture.refundSubmissions).isZero();
    }

    @Test(groups = {"integration", "regression"})
    public void mismatchedProviderRefundIdRequiresReview() throws Exception {
        cancelCapturedBooking();
        fixture.loseRefund = false;
        assertThat(processRefund()).isTrue();
        fixture.refundId = "another-refund";
        fixture.refundState = "FINALIZED";
        makeRefundDue();
        assertThat(processRefund()).isTrue();
        assertThat(refundStatus()).isEqualTo("REVIEW");
        assertThat(fixture.refundSubmissions).isOne();
    }

    @Test(groups = {"integration", "regression"})
    public void missingCalendarRollsBackCancellation() throws Exception {
        captureBooking();
        jdbc.sql("DELETE FROM unit_calendar WHERE hold_id = ?").param(booking).update();
        mvc.perform(put("/api/renter/bookings/{id}/cancellation", booking)
                        .with(user("test-renter").roles("RENTER")).with(csrf()))
                .andExpect(status().isServiceUnavailable());
        assertThat(jdbc.sql("SELECT booking_status FROM reservation_holds WHERE quote_id = ?")
                .param(booking).query(String.class).single()).isEqualTo("CONFIRMED");
        assertThat(jdbc.sql("SELECT count(*) FROM payment_refunds WHERE booking_id = ?")
                .param(booking).query(Long.class).single()).isZero();
    }

    @Test(groups = {"integration", "regression"})
    public void cancellationRetriesAfterListingLockTimeout() throws Exception {
        captureBooking();
        try (var connection = dataSource.getConnection();
             var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            connection.setAutoCommit(false);
            try (var lock = connection.prepareStatement("SELECT id FROM listings WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, listing);
                try (var rows = lock.executeQuery()) {
                    assertThat(rows.next()).isTrue();
                }
            }
            var started = new java.util.concurrent.CountDownLatch(1);
            var cancel = executor.submit(() -> {
                started.countDown();
                mvc.perform(put("/api/renter/bookings/{id}/cancellation", booking)
                                .with(user("test-renter").roles("RENTER")).with(csrf()))
                        .andExpect(status().isOk());
                return null;
            });
            assertThat(started.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            try {
                // Hold the listing past one lock_timeout, but release within the retry budget.
                Thread.sleep(2300);
            } finally {
                connection.commit();
            }
            cancel.get(10, java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(refundStatus()).isEqualTo("PENDING");
    }

    @Test(groups = {"integration", "regression"})
    public void prematureCaptureCreatesDurableCompensation() throws Exception {
        startCheckout();
        runNext();
        fixture.state = "COMPLETED";
        notify(fixture.notification(fixture.state));
        runNext();
        assertFailedBookingRefund();
        assertThat(processRefund()).isTrue();
        fixture.refundState = "FINALIZED";
        makeRefundDue();
        assertThat(processRefund()).isTrue();
        assertThat(refundStatus()).isEqualTo("REFUNDED");
        assertThat(fixture.refundSubmissions).isOne();
        notify(fixture.notification(fixture.state));
        assertThat(worker.processOne(provider)).isFalse();
    }

    @Test(groups = {"integration", "regression"})
    public void verifiedCaptureWithoutInventoryRefundsWithoutDeletingReplacement() throws Exception {
        startCheckout();
        runNext();
        fixture.state = "WAITING_FOR_CONFIRMATION";
        notify(fixture.notification(fixture.state));
        runNext();
        jdbc.sql("DELETE FROM unit_calendar WHERE hold_id = ?").param(booking).update();
        var replacement = quotes.issue(listing, new StayDates(StayAdmission.today().plusDays(7),
                StayAdmission.today().plusDays(9))).id();
        holds.accept(() -> "replacement-renter", replacement);
        fixture.state = "COMPLETED";
        runNext();
        assertFailedBookingRefund();
        assertThat(jdbc.sql("SELECT hold_id FROM unit_calendar WHERE unit_id = ?")
                .param(listing).query(UUID.class).list()).containsExactly(replacement);
    }

    @Test(groups = {"integration", "regression"})
    public void completedNoticeAfterFailedCheckoutTriggersRetrievalOnly() throws Exception {
        startCheckout();
        runNext();
        fixture.state = "CANCELED";
        notify(fixture.notification(fixture.state));
        runNext();
        assertThat(paymentStatus()).isEqualTo("FAILED");
        fixture.state = "COMPLETED";
        notify(fixture.notification(fixture.state));
        notify(fixture.notification(fixture.state));
        assertThat(jdbc.sql("SELECT kind FROM payment_operations WHERE booking_id = ? AND completed_at IS NULL")
                .param(booking).query(String.class).list()).containsExactly("RECONCILE");
        runNext();
        assertFailedBookingRefund();
        assertThat(worker.processOne(provider)).isFalse();
    }

    @Test(groups = {"integration", "regression"})
    public void lateCaptureHintWithoutMatchingCaptureDoesNotRefund() throws Exception {
        startCheckout();
        runNext();
        fixture.state = "CANCELED";
        notify(fixture.notification(fixture.state));
        runNext();
        notify(fixture.notification("COMPLETED"));
        runNext();
        assertThat(paymentStatus()).isEqualTo("FAILED");
        assertThat(jdbc.sql("SELECT count(*) FROM payment_refunds WHERE booking_id = ?")
                .param(booking).query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT review_reason FROM payment_operations WHERE booking_id = ? AND kind = 'RECONCILE'")
                .param(booking).query(String.class).single()).isEqualTo("No verified exceptional capture");
    }

    @Test(groups = {"integration", "regression"})
    public void operatorCanReconcilePreviouslyReviewedCapture() throws Exception {
        startCheckout();
        runNext();
        fixture.state = "COMPLETED";
        fixture.capturedAmount = "49999";
        runNext();
        assertThat(jdbc.sql("SELECT review_reason FROM payment_operations WHERE booking_id = ? AND kind = 'CHECK'")
                .param(booking).query(String.class).single()).contains("mismatch");
        fixture.capturedAmount = "50000";
        enqueueOperatorReconciliation();
        runNext();
        assertFailedBookingRefund();
        assertThat(jdbc.sql("SELECT count(*) FROM payment_exception_actions WHERE booking_id = ?")
                .param(booking).query(Long.class).single()).isOne();
    }

    @Test(groups = {"integration", "regression"})
    public void operatorCanRecoverUnnotifiedCaptureAfterFailure() throws Exception {
        startCheckout();
        runNext();
        fixture.state = "CANCELED";
        notify(fixture.notification(fixture.state));
        runNext();
        assertThat(paymentStatus()).isEqualTo("FAILED");
        fixture.state = "COMPLETED";
        enqueueOperatorReconciliation();
        runNext();
        assertFailedBookingRefund();
    }

    @Test(groups = {"integration", "regression"})
    public void operatorRecoversCaptureAfterLostCreationResponse() throws Exception {
        reviewCreationWithoutStoredOrder();
        enqueueOperatorReconciliation();
        runNext();
        assertFailedBookingRefund();
        assertThat(fixture.creates).isOne();
        assertThat(fixture.cancels).isZero();
        assertThat(jdbc.sql("SELECT provider_intent_id FROM payment_attempts WHERE booking_id = ?")
                .param(booking).query(String.class).single()).isEqualTo(ORDER_ID);
    }

    @Test(groups = {"integration", "regression"})
    public void ambiguousOrderReferencesPreventOperatorReconciliation() throws Exception {
        reviewCreationWithoutStoredOrder();
        notify(fixture.notification("COMPLETED").replace(ORDER_ID, "another-order"));
        assertThat(queueOperatorReconciliation()).isZero();
        assertThat(worker.processOne(provider)).isFalse();
        assertThat(paymentStatus()).isEqualTo("CREATING");
    }

    @Test(groups = {"integration", "regression"})
    public void orderConflictAfterLeasePreventsCompensation() throws Exception {
        reviewCreationWithoutStoredOrder();
        enqueueOperatorReconciliation();
        var claim = work.claim(provider).orElseThrow();
        var snapshot = provider.retrieve(ORDER_ID);
        notify(fixture.notification("COMPLETED").replace(ORDER_ID, "another-order"));
        work.resolve(claim, snapshot, true, true);
        assertThat(paymentStatus()).isEqualTo("CREATING");
        assertThat(jdbc.sql("SELECT review_reason FROM payment_operations WHERE booking_id = ? AND kind = 'RECONCILE'")
                .param(booking).query(String.class).single()).contains("authenticated order reference");
        assertThat(jdbc.sql("SELECT count(*) FROM payment_refunds WHERE booking_id = ?")
                .param(booking).query(Long.class).single()).isZero();
    }

    @Test(groups = {"integration", "regression"})
    public void redeliveredHistoricalCaptureNotificationSchedulesOneRefund() throws Exception {
        startCheckout();
        runNext();
        fixture.state = "CANCELED";
        notify(fixture.notification(fixture.state));
        runNext();
        fixture.state = "COMPLETED";
        String body = fixture.notification(fixture.state);
        String eventId = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(body.getBytes(StandardCharsets.UTF_8)));
        // A pre-V31 event has no capture hint.
        jdbc.sql("""
                INSERT INTO payment_events (provider, provider_account, event_id, provider_intent_id, booking_id)
                VALUES ('payu', 'fixture-pos', ?, ?, ?)
                """).params(eventId, ORDER_ID, booking).update();
        notify(body);
        notify(body);
        assertThat(jdbc.sql("SELECT capture_hint FROM payment_events WHERE event_id = ?")
                .param(eventId).query(Boolean.class).single()).isTrue();
        runNext();
        assertFailedBookingRefund();
        notify(body);
        assertThat(worker.processOne(provider)).isFalse();
    }

    private void reviewCreationWithoutStoredOrder() throws Exception {
        fixture.loseCreate = true;
        startCheckout();
        runNext();
        fixture.state = "COMPLETED";
        fixture.capturedAmount = "49999";
        notify(fixture.notification(fixture.state));
        runNext();
        assertThat(jdbc.sql("SELECT review_reason FROM payment_operations WHERE booking_id = ? AND kind = 'CREATE'")
                .param(booking).query(String.class).single()).contains("mismatch");
        assertThat(jdbc.sql("SELECT provider_intent_id IS NULL FROM payment_attempts WHERE booking_id = ?")
                .param(booking).query(Boolean.class).single()).isTrue();
        fixture.capturedAmount = "50000";
    }

    private void enqueueOperatorReconciliation() throws Exception {
        assertThat(queueOperatorReconciliation()).isOne();
    }

    private int queueOperatorReconciliation() throws Exception {
        String script = java.nio.file.Files.readString(java.nio.file.Path.of("..", "ops", "payment-exception-reconcile.sql"));
        String sql = script.substring(script.indexOf("WITH eligible"), script.indexOf("RETURNING id"));
        sql = sql.replace(":'booking_id'::uuid", "CAST(:bookingId AS uuid)")
                .replace(":'operator_name'", ":operator").replace(":'evidence'", ":evidence");
        return jdbc.sql(sql).param("bookingId", booking).param("operator", "test-operator")
                .param("evidence", "Provider capture inspected").update();
    }

    private void assertFailedBookingRefund() throws Exception {
        assertThat(paymentStatus()).isEqualTo("CAPTURED");
        mvc.perform(get("/api/renter/bookings").with(user("test-renter").roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].status").value("PAYMENT_FAILED"))
                .andExpect(jsonPath("$[0].refund.status").value("PENDING"))
                .andExpect(jsonPath("$[0].refund.purpose").value("FAILED_BOOKING"))
                .andExpect(jsonPath("$[0].refund.totalGrosz").value(50000));
        assertThat(jdbc.sql("SELECT count(*) FROM unit_calendar WHERE hold_id = ?").param(booking)
                .query(Long.class).single()).isZero();
        assertThat(fixture.captures).isZero();
        String audit = java.nio.file.Files.readString(java.nio.file.Path.of("..", "ops", "refund-audit.sql")).strip();
        assertThat(jdbc.sql("SELECT quote_id FROM (" + audit.substring(0, audit.length() - 1) + ") audit WHERE quote_id = ?")
                .param(booking).query(UUID.class).list()).isEmpty();
    }

    private void captureBooking() throws Exception {
        startCheckout();
        runNext();
        fixture.state = "WAITING_FOR_CONFIRMATION";
        notify(fixture.notification(fixture.state));
        runNext();
        runNext();
    }

    private void cancelCapturedBooking() throws Exception {
        captureBooking();
        mvc.perform(put("/api/renter/bookings/{id}/cancellation", booking)
                        .with(user("test-renter").roles("RENTER")).with(csrf()))
                .andExpect(status().isOk());
    }

    private String refundStatus() {
        return jdbc.sql("SELECT status FROM payment_refunds WHERE booking_id = ?").param(booking).query(String.class).single();
    }

    private boolean processRefund() {
        return new RefundWorker(refundWork, List.of(provider)).processOne(provider);
    }

    private void makeRefundDue() {
        jdbc.sql("UPDATE payment_refunds SET next_run_at = clock_timestamp() WHERE booking_id = ?").param(booking).update();
    }

    private void startCheckout() throws Exception {
        mvc.perform(put(ATTEMPT, booking).with(user("test-renter").roles("RENTER")).with(csrf()))
                .andExpect(status().isCreated());
    }

    private void notify(String body) throws Exception {
        mvc.perform(post(WEBHOOK).contentType(APPLICATION_JSON).content(body)
                .header("OpenPayu-Signature", signature(body))).andExpect(status().isOk());
    }

    private static String signature(String body) throws Exception {
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("MD5")
                .digest((body + "fixture-key").getBytes(StandardCharsets.UTF_8)));
        return "sender=checkout;signature=" + digest + ";algorithm=MD5;content=DOCUMENT";
    }

    private void runNext() { assertThat(worker.processOne(provider)).isTrue(); }

    private String paymentStatus() {
        return jdbc.sql("SELECT status FROM payment_attempts WHERE booking_id = ?")
                .param(booking).query(String.class).single();
    }

    private final class PayuFixture implements AutoCloseable {
        private final HttpServer server;
        private volatile String state = "PENDING";
        private volatile JsonNode order;
        private volatile boolean loseCreate;
        private volatile boolean loseCapture;
        private volatile boolean failRetrieve;
        private volatile String capturedAmount = "50000";
        private volatile String totalAmount = "50000";
        private volatile int creates;
        private volatile int captures;
        private volatile int cancels;
        private volatile int tokenRequests;
        private volatile int refundSubmissions;
        private volatile boolean rejectRefund;
        private volatile boolean loseRefund = true;
        private volatile boolean hideRefund;
        private volatile String refundError;
        private volatile String refundId = "refund-1";
        private volatile JsonNode refundRequest;
        private volatile String refundState = "PENDING";

        String refundDetails() {
            return """
                    {"refundId":"%s","extRefundId":"%s","amount":"%s","currencyCode":"PLN","status":"%s"}
                    """.formatted(refundId, refundRequest.path("extRefundId").asString(), refundRequest.path("amount").asString(), refundState);
        }

        PayuFixture() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", this::handle);
            server.start();
        }

        URI uri() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort()); }

        private void handle(HttpExchange exchange) throws IOException {
            try (exchange) {
                String path = exchange.getRequestURI().getPath();
                String method = exchange.getRequestMethod();
                if (path.equals("/pl/standard/user/oauth/authorize")) {
                    tokenRequests++;
                    respond(exchange, 200, "{\"access_token\":\"fixture-token\",\"expires_in\":3600}");
                    return;
                }
                if (!"Bearer fixture-token".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    respond(exchange, 401, "{}");
                    return;
                }
                if (method.equals("POST") && path.equals("/api/v2_1/orders")) {
                    creates++;
                    if (order != null) {
                        respond(exchange, 400, """
                                {"status":{"statusCode":"ERROR_ORDER_NOT_UNIQUE"},"orderId":"%s","extOrderId":"%s:CREATE"}
                                """.formatted(ORDER_ID, booking));
                        return;
                    }
                    order = JsonMapper.shared().readTree(exchange.getRequestBody());
                    if (loseCreate) {
                        respond(exchange, 503, "{}");
                        return;
                    }
                    exchange.getResponseHeaders().set("Location", CHECKOUT);
                    respond(exchange, 302, """
                            {"status":{"statusCode":"SUCCESS"},"orderId":"%s","redirectUri":"%s"}
                            """.formatted(ORDER_ID, CHECKOUT));
                } else if (method.equals("GET") && path.equals("/api/v2_1/orders/" + ORDER_ID)) {
                    respond(exchange, failRetrieve ? 503 : 200, "{\"orders\":[" + orderDetails(state) + "]}");
                } else if (method.equals("POST") && path.equals("/api/v2_1/orders/" + ORDER_ID + "/captures")) {
                    captures++;
                    state = "COMPLETED";
                    respond(exchange, loseCapture ? 503 : 200, "{\"status\":{\"statusCode\":\"SUCCESS\"}}");
                } else if (path.equals("/api/v2_1/orders/" + ORDER_ID + "/refunds")) {
                    if (method.equals("GET")) {
                        respond(exchange, 200, refundRequest == null || hideRefund ? "[]" : "[" + refundDetails() + "]");
                    } else {
                        refundSubmissions++;
                        if (rejectRefund) {
                            respond(exchange, 400, "{\"status\":{\"statusCode\":\"OPENPAYU_BUSINESS_ERROR\",\"code\":\"9112\"}}");
                            return;
                        }
                        if (refundError != null) {
                            respond(exchange, 400, "{\"status\":{\"statusCode\":\"OPENPAYU_BUSINESS_ERROR\",\"code\":\"" + refundError + "\"}}");
                            return;
                        }
                        refundRequest = JsonMapper.shared().readTree(exchange.getRequestBody()).path("refund");
                        respond(exchange, loseRefund ? 503 : 200, loseRefund ? "{}" : """
                                {"orderId":"%s","refund":%s,"status":{"statusCode":"SUCCESS"}}
                                """.formatted(ORDER_ID, refundDetails()));
                    }
                } else if (method.equals("DELETE") && path.equals("/api/v2_1/orders/" + ORDER_ID)) {
                    cancels++;
                    state = "CANCELED";
                    respond(exchange, 200, "{\"status\":{\"statusCode\":\"SUCCESS\"}}");
                } else {
                    respond(exchange, 404, "{}");
                }
            }
        }

        String notification(String status) { return "{\"order\":" + orderDetails(status) + "}"; }

        private String orderDetails(String status) {
            return """
                    {"orderId":"%s","extOrderId":"%s:CREATE","merchantPosId":"fixture-pos",
                    "status":"%s","currencyCode":"PLN","totalAmount":"%s","capturedAmount":"%s"}
                    """.formatted(ORDER_ID, booking, status, totalAmount, status.equals("COMPLETED") ? capturedAmount : "0");
        }

        private void respond(HttpExchange exchange, int status, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }

        @Override public void close() { server.stop(0); }
    }
}
