package pl.rento.booking;

import org.testng.annotations.Test;
import pl.rento.testing.PostgisIntegration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pl.rento.booking.PayuFixture.CHECKOUT;
import static pl.rento.booking.PayuFixture.ORDER_ID;
import static pl.rento.booking.PayuFixture.signature;

@PostgisIntegration
public class PayuCheckoutPostgisTest extends PayuScenario {
    @Test(groups = {"integration", "regression"})
    public void hostedOrderUsesTheHeldPriceAndCardMethod() throws Exception {
        createOrder();

        assertThat(fixture.order.path("extOrderId").asString()).isEqualTo(booking + ":CREATE");
        assertThat(fixture.order.path("totalAmount").asString()).isEqualTo("50000");
        assertThat(fixture.order.path("customerIp").asString()).isEqualTo("127.0.0.1");
        assertThat(fixture.order.at("/payMethods/payMethod/value").asString()).isEqualTo("c");
    }

    @Test(groups = {"integration", "regression"})
    public void onlyTheBookingRenterCanResumeHostedCheckout() throws Exception {
        createOrder();

        mvc.perform(get(ATTEMPT, booking).with(user("test-renter").roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.checkoutUrl").value(CHECKOUT));
        mvc.perform(get(ATTEMPT, booking).with(user("other").roles("RENTER")))
                .andExpect(status().isNotFound());
    }

    @Test(groups = {"integration", "regression"})
    public void webhookRejectsInvalidSignaturesAndTamperedBodies() throws Exception {
        createOrder();
        String body = fixture.notification("COMPLETED");
        String signed = signature(body);

        postNotification(body, signed + "0").andExpect(status().isForbidden());
        postNotification(body.replace("COMPLETED", "PENDING"), signed).andExpect(status().isForbidden());
        assertThat(recordedEvents()).isZero();
    }

    @Test(groups = {"integration", "regression"})
    public void webhookRejectsSignedOrdersFromAnotherMerchant() throws Exception {
        createOrder();
        String foreign = fixture.notification("COMPLETED").replace("fixture-pos", "other-pos");

        postNotification(foreign, signature(foreign)).andExpect(status().isBadRequest());
        assertThat(recordedEvents()).isZero();
    }

    @Test(groups = {"integration", "regression"})
    public void signedCompletionAloneCannotConfirmAPendingOrder() throws Exception {
        createOrder();

        sendNotification(fixture.notification("COMPLETED"));
        processPayment();

        assertThat(paymentStatus()).isEqualTo("AWAITING_AUTHORIZATION");
        assertThat(bookingStatus()).isEqualTo("HELD");
        assertThat(fixture.captures).isZero();
    }

    @Test(groups = {"integration", "regression"})
    public void hostedCheckoutConfirmsOnlyAfterVerifiedFullCapture() throws Exception {
        authorizeBooking();
        assertThat(paymentStatus()).isEqualTo("CAPTURE_PENDING");
        mvc.perform(get(ATTEMPT, booking).with(user("test-renter").roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.checkoutUrl").doesNotExist());

        processPayment();

        assertThat(paymentStatus()).isEqualTo("CAPTURED");
        assertThat(fixture.captures).isEqualTo(1);
        assertThat(fixture.tokenRequests).isEqualTo(1);
        assertThat(bookingStatus()).isEqualTo("CONFIRMED");
    }

    @Test(groups = {"integration", "regression"})
    public void lostCreationResponseRecoversOrderViaSignedNotification() throws Exception {
        loseOrderCreationResponse();
        assertThat(paymentStatus()).isEqualTo("CREATING");

        fixture.state = "WAITING_FOR_CONFIRMATION";
        String notice = fixture.notification(fixture.state);
        sendNotification(notice);
        sendNotification(notice);
        processPayment();
        processPayment();

        assertThat(paymentStatus()).isEqualTo("CAPTURED");
        assertThat(fixture.creates).isEqualTo(1);
        assertThat(fixture.captures).isEqualTo(1);
        assertThat(recordedEvents()).isOne();
    }

    @Test(groups = {"integration", "regression"})
    public void duplicateUnpaidOrderWithoutCheckoutUrlIsVoided() throws Exception {
        loseOrderCreationResponse();
        makePaymentDue();

        resolveAndVoidOrder();

        assertThat(paymentStatus()).isEqualTo("EXPIRED");
        assertThat(fixture.creates).isEqualTo(2);
        assertThat(fixture.captures).isZero();
        assertThat(fixture.cancels).isEqualTo(1);
    }

    @Test(groups = {"integration", "regression"})
    public void authorizationAfterExpiryIsCancelledWithoutCapture() throws Exception {
        createOrder();
        jdbc.sql("UPDATE reservation_holds SET expires_at = clock_timestamp() WHERE quote_id = ?").param(booking).update();
        receiveOrderState("WAITING_FOR_CONFIRMATION");
        resolveAndVoidOrder();

        assertThat(paymentStatus()).isEqualTo("EXPIRED");
        assertThat(fixture.captures).isZero();
        assertThat(fixture.cancels).isEqualTo(1);
    }

    @Test(groups = {"integration", "regression"})
    public void lostCaptureResponseIsRecoveredByRetrievalWithoutAnotherCapture() throws Exception {
        authorizeBooking();
        fixture.loseCapture = true;
        processPayment();
        assertThat(paymentStatus()).isEqualTo("CAPTURE_PENDING");

        sendNotification(fixture.notification("COMPLETED"));
        processPayment();
        assertThat(paymentStatus()).isEqualTo("CAPTURED");
        assertThat(fixture.captures).isEqualTo(1);
    }

    @Test(groups = {"integration", "regression"})
    public void wrongCapturedAmountCannotConfirmBooking() throws Exception {
        authorizeBooking();
        fixture.capturedAmount = "49999";

        processPayment();

        assertThat(paymentStatus()).isEqualTo("CAPTURE_PENDING");
        assertThat(bookingStatus()).isEqualTo("CAPTURE_PENDING");
        assertThat(reviewReason("CAPTURE")).contains("mismatch");
    }

    @Test(groups = {"integration", "regression"})
    public void reviewBlocksTheHostedCheckoutLink() throws Exception {
        createOrder();
        fixture.totalAmount = "49999";

        processPayment();

        assertThat(paymentStatus()).isEqualTo("AWAITING_AUTHORIZATION");
        assertThat(fixture.captures).isZero();
        mvc.perform(get(ATTEMPT, booking).with(user("test-renter").roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.checkoutUrl").doesNotExist());
        assertThat(reviewReason("CHECK")).contains("mismatch");
    }

    @Test(groups = {"integration", "regression"})
    public void republishingDoesNotReopenVoidingCheckout() throws Exception {
        createOrder();
        jdbc.sql("UPDATE listings SET status = 'DRAFT' WHERE id = ?").param(listing).update();
        processPayment();
        jdbc.sql("UPDATE listings SET status = 'PUBLISHED' WHERE id = ?").param(listing).update();
        assertThat(jdbc.sql("SELECT kind FROM payment_operations WHERE booking_id = ? AND completed_at IS NULL")
                .param(booking).query(String.class).single()).isEqualTo("VOID");
        mvc.perform(get(ATTEMPT, booking).with(user("test-renter").roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.checkoutUrl").doesNotExist());
    }

    @Test(groups = {"integration", "regression"})
    public void notificationDuringRetryWindowReviewResumesRetrieval() throws Exception {
        loseOrderCreationResponse();
        jdbc.sql("""
                UPDATE payment_operations SET first_claimed_at = clock_timestamp() - interval '2 hours',
                    next_run_at = clock_timestamp() WHERE booking_id = ?
                """).param(booking).update();
        var claim = work.claim(provider).orElseThrow();
        assertThat(work.notifiedIntents(claim)).isEmpty();
        String body = fixture.notification("PENDING");
        sendNotification(body);
        assertThat(work.withinRetryWindow(claim, provider.safeRetryWindow())).isFalse();
        work.reviewExpiredRetryWindow(claim);
        sendNotification(body);
        assertThat(work.notifiedIntents(claim)).containsExactly(ORDER_ID);
        resolveAndVoidOrder();

        assertThat(paymentStatus()).isEqualTo("EXPIRED");
        assertThat(fixture.creates).isEqualTo(1);
    }

    @Test(groups = {"integration", "regression"})
    public void repeatedProviderFailuresRequireReviewAndPreserveInventory() throws Exception {
        authorizeBooking();
        fixture.failRetrieve = true;

        for (int i = 0; i < 20; i++) {
            makePaymentDue();
            processPayment();
        }

        assertThat(work.claim(provider)).isEmpty();
        assertThat(paymentStatus()).isEqualTo("CAPTURE_PENDING");
        assertThat(reviewReason("CAPTURE")).isEqualTo("Provider retry limit reached");
        assertThat(jdbc.sql("SELECT count(*) FROM unit_calendar WHERE hold_id = ?")
                .param(booking).query(Integer.class).single()).isEqualTo(1);
        assertThat(fixture.captures).isZero();
    }

    @Test(groups = {"integration", "regression"})
    public void firstSignedOrderReferenceRecoversExhaustedCreation() throws Exception {
        fixture.loseCreate = true;
        startCheckout();
        scheduleLastRetry();
        processPayment();
        assertThat(work.claim(provider)).isEmpty();
        sendNotification(fixture.notification("PENDING"));
        resolveAndVoidOrder();

        assertThat(paymentStatus()).isEqualTo("EXPIRED");
        assertThat(fixture.creates).isOne();
        assertThat(fixture.cancels).isOne();
    }

    @Test(groups = {"integration", "regression"})
    public void notificationDuringLastCreateFailureGetsOneBoundedRetrievalBudget() throws Exception {
        loseOrderCreationResponse();
        scheduleLastRetry();
        var claim = work.claim(provider).orElseThrow();
        assertThat(work.notifiedIntents(claim)).isEmpty();

        sendNotification(fixture.notification("PENDING"));
        work.retryProviderFailure(claim, false);
        fixture.failRetrieve = true;
        processPayment();
        assertThat(jdbc.sql("SELECT consecutive_failures FROM payment_operations WHERE booking_id = ?")
                .param(booking).query(Integer.class).single()).isOne();

        scheduleLastRetry();
        processPayment();
        sendNotification(fixture.notification("WAITING_FOR_CONFIRMATION"));
        assertThat(work.claim(provider)).isEmpty();
        assertThat(fixture.creates).isOne();
    }

    private void resolveAndVoidOrder() {
        processPayment();
        processPayment();
    }

    private void scheduleLastRetry() {
        jdbc.sql("UPDATE payment_operations SET consecutive_failures = 19, next_run_at = now() WHERE booking_id = ?")
                .param(booking).update();
    }

    private void makePaymentDue() {
        jdbc.sql("UPDATE payment_operations SET next_run_at = clock_timestamp() WHERE booking_id = ?")
                .param(booking).update();
    }

    private int recordedEvents() {
        return jdbc.sql("SELECT count(*) FROM payment_events WHERE booking_id = ?")
                .param(booking).query(Integer.class).single();
    }
}
