package pl.rento.booking;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

import org.testng.annotations.Test;
import pl.rento.testing.PostgisIntegration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pl.rento.booking.PayuFixture.ORDER_ID;

@PostgisIntegration
public class PayuReconciliationPostgisTest extends PayuScenario {
    @Test(groups = {"integration", "regression"})
    public void prematureCaptureCreatesDurableCompensation() throws Exception {
        createOrder();
        receiveOrderState("COMPLETED");
        processPayment();

        assertFailedBookingRefund();

        fixture.loseRefund = true;
        processRefund();
        fixture.refundState = "FINALIZED";
        makeRefundDue();
        processRefund();
        assertThat(refundStatus()).isEqualTo("REFUNDED");
        assertThat(fixture.refundSubmissions).isOne();
        sendNotification(fixture.notification(fixture.state));
        assertThat(worker.processOne(provider)).isFalse();
    }

    @Test(groups = {"integration", "regression"})
    public void verifiedCaptureWithoutInventoryRefundsWithoutDeletingReplacement() throws Exception {
        authorizeBooking();
        jdbc.sql("DELETE FROM unit_calendar WHERE hold_id = ?").param(booking).update();
        var replacement = quotes.issue(listing, dates).id();
        holds.accept(() -> "replacement-renter", replacement);
        fixture.state = "COMPLETED";
        processPayment();

        assertFailedBookingRefund();
        assertThat(jdbc.sql("SELECT hold_id FROM unit_calendar WHERE unit_id = ?")
                .param(listing).query(UUID.class).list()).containsExactly(replacement);
    }

    @Test(groups = {"integration", "regression"})
    public void completedNoticeAfterFailedCheckoutTriggersRetrievalOnly() throws Exception {
        failCheckout();
        receiveOrderState("COMPLETED");
        sendNotification(fixture.notification(fixture.state));
        assertThat(jdbc.sql("SELECT kind FROM payment_operations WHERE booking_id = ? AND completed_at IS NULL")
                .param(booking).query(String.class).list()).containsExactly("RECONCILE");
        processPayment();

        assertFailedBookingRefund();
        assertThat(worker.processOne(provider)).isFalse();
    }

    @Test(groups = {"integration", "regression"})
    public void lateCaptureHintWithoutMatchingCaptureDoesNotRefund() throws Exception {
        failCheckout();
        sendNotification(fixture.notification("COMPLETED"));
        processPayment();
        assertThat(paymentStatus()).isEqualTo("FAILED");
        assertThat(jdbc.sql("SELECT count(*) FROM payment_refunds WHERE booking_id = ?")
                .param(booking).query(Long.class).single()).isZero();
        assertThat(reviewReason("RECONCILE")).isEqualTo("No verified exceptional capture");
    }

    @Test(groups = {"integration", "regression"})
    public void operatorCanReconcilePreviouslyReviewedCapture() throws Exception {
        createOrder();
        fixture.state = "COMPLETED";
        fixture.capturedAmount = "49999";
        processPayment();
        assertThat(reviewReason("CHECK")).contains("mismatch");
        fixture.capturedAmount = "50000";
        enqueueOperatorReconciliation();
        processPayment();

        assertFailedBookingRefund();
        assertThat(jdbc.sql("SELECT count(*) FROM payment_exception_actions WHERE booking_id = ?")
                .param(booking).query(Long.class).single()).isOne();
    }

    @Test(groups = {"integration", "regression"})
    public void operatorCanRecoverUnnotifiedCaptureAfterFailure() throws Exception {
        failCheckout();
        fixture.state = "COMPLETED";
        enqueueOperatorReconciliation();
        processPayment();

        assertFailedBookingRefund();
    }

    @Test(groups = {"integration", "regression"})
    public void mismatchedCaptureAfterLostCreationLeavesOrderUnlinked() throws Exception {
        receiveMismatchedCaptureAfterLostCreation();

        assertThat(reviewReason("CREATE")).contains("mismatch");
        assertThat(jdbc.sql("SELECT provider_intent_id IS NULL FROM payment_attempts WHERE booking_id = ?")
                .param(booking).query(Boolean.class).single()).isTrue();
    }

    @Test(groups = {"integration", "regression"})
    public void operatorRecoversCaptureAfterLostCreationResponse() throws Exception {
        receiveMismatchedCaptureAfterLostCreation();
        fixture.capturedAmount = "50000";

        enqueueOperatorReconciliation();
        processPayment();

        assertFailedBookingRefund();
        assertThat(fixture.creates).isOne();
        assertThat(fixture.cancels).isZero();
        assertThat(jdbc.sql("SELECT provider_intent_id FROM payment_attempts WHERE booking_id = ?")
                .param(booking).query(String.class).single()).isEqualTo(ORDER_ID);
    }

    @Test(groups = {"integration", "regression"})
    public void ambiguousOrderReferencesPreventOperatorReconciliation() throws Exception {
        receiveMismatchedCaptureAfterLostCreation();
        fixture.capturedAmount = "50000";

        sendNotification(fixture.notification("COMPLETED").replace(ORDER_ID, "another-order"));
        assertThat(queueOperatorReconciliation()).isZero();
        assertThat(worker.processOne(provider)).isFalse();
        assertThat(paymentStatus()).isEqualTo("CREATING");
    }

    @Test(groups = {"integration", "regression"})
    public void orderConflictAfterLeasePreventsCompensation() throws Exception {
        receiveMismatchedCaptureAfterLostCreation();
        fixture.capturedAmount = "50000";

        enqueueOperatorReconciliation();
        var claim = work.claim(provider).orElseThrow();
        var snapshot = provider.retrieve(ORDER_ID);
        sendNotification(fixture.notification("COMPLETED").replace(ORDER_ID, "another-order"));
        work.resolve(claim, snapshot, true, true);
        assertThat(paymentStatus()).isEqualTo("CREATING");
        assertThat(reviewReason("RECONCILE")).contains("authenticated order reference");
        assertThat(jdbc.sql("SELECT count(*) FROM payment_refunds WHERE booking_id = ?")
                .param(booking).query(Long.class).single()).isZero();
    }

    @Test(groups = {"integration", "regression"})
    public void redeliveredHistoricalCaptureNotificationSchedulesOneRefund() throws Exception {
        failCheckout();
        fixture.state = "COMPLETED";
        String body = fixture.notification(fixture.state);
        String eventId = recordEventWithoutCaptureHint(body);

        sendNotification(body);
        sendNotification(body);

        assertThat(jdbc.sql("SELECT capture_hint FROM payment_events WHERE event_id = ?")
                .param(eventId).query(Boolean.class).single()).isTrue();
        processPayment();
        assertFailedBookingRefund();
        sendNotification(body);
        assertThat(worker.processOne(provider)).isFalse();
    }

    private String recordEventWithoutCaptureHint(String body) throws Exception {
        String eventId = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(body.getBytes(StandardCharsets.UTF_8)));
        jdbc.sql("""
                INSERT INTO payment_events (provider, provider_account, event_id, provider_intent_id, booking_id)
                VALUES ('payu', 'fixture-pos', ?, ?, ?)
                """).params(eventId, ORDER_ID, booking).update();
        return eventId;
    }

    private void receiveMismatchedCaptureAfterLostCreation() throws Exception {
        loseOrderCreationResponse();
        fixture.capturedAmount = "49999";
        receiveOrderState("COMPLETED");
        processPayment();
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

    private void failCheckout() throws Exception {
        createOrder();
        receiveOrderState("CANCELED");
        processPayment();
    }
}
