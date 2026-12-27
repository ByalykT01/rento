package pl.rento.booking;

import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.testng.annotations.Test;
import pl.rento.testing.PostgisIntegration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pl.rento.booking.PayuFixture.ORDER_ID;

@PostgisIntegration
public class PayuRefundPostgisTest extends PayuScenario {
    private static final String CANCEL = "/api/renter/bookings/{id}/cancellation";
    @Autowired DataSource dataSource;

    @Test(groups = {"integration", "regression"})
    public void anotherRenterCannotTriggerARefund() throws Exception {
        captureBooking();

        cancelAs("other").andExpect(status().isNotFound());

        assertThat(bookingStatus()).isEqualTo("CONFIRMED");
        assertThat(jdbc.sql("SELECT count(*) FROM payment_refunds WHERE booking_id = ?")
                .param(booking).query(Long.class).single()).isZero();
    }

    @Test(groups = {"integration", "regression"})
    public void concurrentCancellationsShareOnePendingRefund() throws Exception {
        captureBooking();

        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CyclicBarrier(2);
            Callable<Void> cancellation = () -> {
                start.await(5, TimeUnit.SECONDS);
                cancelAs("test-renter")
                        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"))
                        .andExpect(jsonPath("$.refund.status").value("PENDING"))
                        .andExpect(jsonPath("$.refund.totalGrosz").value(50000));
                return null;
            };
            var first = executor.submit(cancellation);
            var second = executor.submit(cancellation);
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        assertThat(jdbc.sql("SELECT count(*) FROM unit_calendar WHERE hold_id = ?")
                .param(booking).query(Long.class).single()).isZero();
        assertThat(refundStatus()).isEqualTo("PENDING");
    }

    @Test(groups = {"integration", "regression"})
    public void cancellationRefundRecoversLostResponseWithoutSubmittingTwice() throws Exception {
        cancelCapturedBooking();
        fixture.loseRefund = true;
        processRefund();
        assertThat(fixture.refundSubmissions).isOne();

        fixture.refundState = "FINALIZED";
        String notice = fixture.refundNotification();
        sendNotification(notice);
        sendNotification(notice);
        processRefund();

        cancelAs("test-renter")
                .andExpect(status().isOk()).andExpect(jsonPath("$.refund.status").value("REFUNDED"));
        assertThat(fixture.refundSubmissions).isOne();
        assertThat(paymentStatus()).isEqualTo("CAPTURED");
    }

    @Test(groups = {"integration", "regression"})
    public void canceledRefundRequiresReviewAndStaleLeaseCannotFinalize() throws Exception {
        cancelCapturedBooking();
        var stale = refundWork.claim(provider).orElseThrow();
        assertThat(refundWork.markSubmitted(stale)).isTrue();
        fixture.loseRefund = true;
        assertThatThrownBy(() ->
                provider.submitRefund(stale.providerIntentId(), stale.externalId(), stale.totalGrosz(), stale.reason()))
                .isInstanceOf(IllegalStateException.class);
        jdbc.sql("UPDATE payment_refunds SET lease_until = clock_timestamp() - interval '1 second' WHERE booking_id = ?")
                .param(booking).update();
        fixture.refundState = "CANCELED";
        processRefund();

        refundWork.resolve(stale, new RefundProvider.Refund("refund-1", stale.externalId(), "PLN", 50000,
                RefundProvider.RefundState.FINALIZED));
        mvc.perform(get("/api/renter/bookings").with(user("test-renter").roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].refund.status").value("REVIEW"));
        assertThat(fixture.refundSubmissions).isOne();
    }

    @Test(groups = {"integration", "regression"})
    public void permanentRefundRejectionEscalatesImmediately() throws Exception {
        cancelCapturedBooking();
        fixture.refundError = "9112";
        processRefund();
        assertThat(jdbc.sql("SELECT review_reason FROM payment_refunds WHERE booking_id = ?")
                .param(booking).query(String.class).single()).contains("9112");
    }

    @Test(groups = {"integration", "regression"})
    public void successfulSubmissionAfterOutageStartsFreshFailureBudget() throws Exception {
        cancelCapturedBooking();
        jdbc.sql("UPDATE payment_refunds SET failures = 19 WHERE booking_id = ?").param(booking).update();
        processRefund();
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
        provider.submitRefund(ORDER_ID, externalId, 50000, "Booking cancellation");
        processRefund();
        fixture.hideRefund = true;
        makeRefundDue();
        processRefund();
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
        fixture.loseRefund = true;
        processRefund();
        assertThat(fixture.refundSubmissions).isOne();

        makeRefundDue();
        claim = refundWork.claim(provider).orElseThrow();
        refundWork.review(claim, "Operator required");

        assertThat(RefundReviewFixture.resume(jdbc, booking, "submit_unsent")).isZero();
        assertThat(RefundReviewFixture.resume(jdbc, booking, "retrieve")).isOne();
        fixture.refundState = "FINALIZED";
        processRefund();
        assertThat(refundStatus()).isEqualTo("REFUNDED");
        assertThat(fixture.refundSubmissions).isOne();
        assertThat(jdbc.sql("SELECT action FROM refund_review_actions WHERE booking_id = ? ORDER BY id")
                .param(booking).query(String.class).list()).containsExactly("submit_unsent", "retrieve");
    }

    @Test(groups = {"integration", "regression"})
    public void pendingRefundEscalatesAtDeadlineEvenAfterWorkerDeath() throws Exception {
        cancelCapturedBooking();
        processRefund();
        makeRefundDue();
        processRefund();
        assertThat(refundStatus()).isEqualTo("PENDING");
        makeRefundDue();
        refundWork.claim(provider).orElseThrow();
        jdbc.sql("""
                UPDATE payment_refunds SET reconciliation_started_at = clock_timestamp() - interval '2 days',
                    lease_until = clock_timestamp() - interval '1 second' WHERE booking_id = ?
                """).param(booking).update();
        assertThat(refundWorker.processOne(provider)).isFalse();
        assertThat(refundStatus()).isEqualTo("REVIEW");
        assertThat(fixture.refundSubmissions).isOne();
    }

    @Test(groups = {"integration", "regression"})
    public void definitiveSettlementRejectionCanRetryWithSameParameters() throws Exception {
        cancelCapturedBooking();
        fixture.refundError = "9113";
        processRefund();
        assertThat(refundStatus()).isEqualTo("PENDING");
        assertThat(jdbc.sql("SELECT submitted_at IS NULL FROM payment_refunds WHERE booking_id = ?")
                .param(booking).query(Boolean.class).single()).isTrue();
        fixture.refundError = null;
        makeRefundDue();
        processRefund();
        assertThat(fixture.refundSubmissions).isEqualTo(2);
        assertThat(refundStatus()).isEqualTo("PENDING");
    }

    @Test(groups = {"integration", "regression"})
    public void mismatchedOrderTotalPreventsRefund() throws Exception {
        cancelCapturedBooking();
        fixture.totalAmount = "60000";
        processRefund();
        assertThat(refundStatus()).isEqualTo("REVIEW");
        assertThat(fixture.refundSubmissions).isZero();
    }

    @Test(groups = {"integration", "regression"})
    public void mismatchedProviderRefundIdRequiresReview() throws Exception {
        cancelCapturedBooking();
        processRefund();
        fixture.refundId = "another-refund";
        fixture.refundState = "FINALIZED";
        makeRefundDue();
        processRefund();
        assertThat(refundStatus()).isEqualTo("REVIEW");
        assertThat(fixture.refundSubmissions).isOne();
    }

    @Test(groups = {"integration", "regression"})
    public void missingCalendarRollsBackCancellation() throws Exception {
        captureBooking();
        jdbc.sql("DELETE FROM unit_calendar WHERE hold_id = ?").param(booking).update();
        cancelAs("test-renter")
                .andExpect(status().isServiceUnavailable());
        assertThat(bookingStatus()).isEqualTo("CONFIRMED");
        assertThat(jdbc.sql("SELECT count(*) FROM payment_refunds WHERE booking_id = ?")
                .param(booking).query(Long.class).single()).isZero();
    }

    @Test(groups = {"integration", "regression"})
    public void cancellationRetriesAfterListingLockTimeout() throws Exception {
        captureBooking();
        try (var connection = dataSource.getConnection();
             var executor = Executors.newSingleThreadExecutor()) {
            connection.setAutoCommit(false);
            try (var lock = connection.prepareStatement("SELECT id FROM listings WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, listing);
                try (var rows = lock.executeQuery()) {
                    assertThat(rows.next()).isTrue();
                }
            }
            var started = new CountDownLatch(1);
            var cancel = executor.submit(() -> {
                started.countDown();
                cancelAs("test-renter")
                        .andExpect(status().isOk());
                return null;
            });
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            try {
                // Hold the listing past one lock_timeout, but release within the retry budget.
                Thread.sleep(2300);
            } finally {
                connection.commit();
            }
            cancel.get(10, TimeUnit.SECONDS);
        }
        assertThat(refundStatus()).isEqualTo("PENDING");
    }

    private void captureBooking() throws Exception {
        authorizeBooking();
        processPayment();
    }

    private void cancelCapturedBooking() throws Exception {
        captureBooking();
        cancelAs("test-renter").andExpect(status().isOk());
    }

    private ResultActions cancelAs(String renter) throws Exception {
        return mvc.perform(put(CANCEL, booking).with(user(renter).roles("RENTER")).with(csrf()));
    }
}
