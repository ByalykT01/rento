package pl.rento.booking;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.testng.AbstractTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import pl.rento.inventory.StayAdmission;
import pl.rento.inventory.StayDates;
import pl.rento.testing.ListingFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pl.rento.booking.PayuFixture.signature;

@TestPropertySource(properties = {
        "rento.payu.enabled=true", "rento.provider.cancellation.enabled=true", "rento.provider.worker.enabled=false",
        "RENTO_PAYU_MANUAL_COLLECTION_CONFIRMED=true",
        "RENTO_PAYU_POS_ID=fixture-pos", "RENTO_PAYU_CLIENT_ID=fixture-client",
        "RENTO_PAYU_CLIENT_SECRET=fixture-secret", "RENTO_PAYU_SECOND_KEY=fixture-key",
        "RENTO_PAYU_RETURN_URL=http://localhost:8080/",
        "RENTO_PAYU_NOTIFY_URL=https://example.test/api/payments/payu/notifications"
})
abstract class PayuScenario extends AbstractTestNGSpringContextTests {
    static final String ATTEMPT = "/api/renter/bookings/{id}/payment-attempt";
    private static final String WEBHOOK = "/api/payments/payu/notifications";
    @Autowired JdbcClient jdbc;
    @Autowired StayQuotes quotes;
    @Autowired HoldService holds;
    @Autowired PaymentWork work;
    @Autowired MockMvc mvc;
    @Autowired RefundWork refundWork;

    StayDates dates;
    UUID listing;
    UUID booking;
    PayuFixture fixture;
    PaymentWorker worker;
    RefundWorker refundWorker;
    PayuPaymentProvider provider;

    @BeforeMethod(alwaysRun = true)
    public void setup() throws IOException {
        listing = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        dates = new StayDates(StayAdmission.today().plusDays(7), StayAdmission.today().plusDays(9));
        booking = quotes.issue(listing, dates).id();
        holds.accept(() -> "test-renter", booking);
        fixture = new PayuFixture(booking);
        provider = new PayuPaymentProvider(fixture.uri(), "fixture-pos", "fixture-client", "fixture-secret",
                URI.create("http://localhost:8080/"), URI.create("https://example.test" + WEBHOOK));
        worker = new PaymentWorker(work, List.of(provider));
        refundWorker = new RefundWorker(refundWork, List.of(provider));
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
        ListingFixture.remove(jdbc, listing);
    }

    void startCheckout() throws Exception {
        mvc.perform(put(ATTEMPT, booking).with(user("test-renter").roles("RENTER")).with(csrf()))
                .andExpect(status().isCreated());
    }

    void createOrder() throws Exception {
        startCheckout();
        processPayment();
    }

    void loseOrderCreationResponse() throws Exception {
        fixture.loseCreate = true;
        createOrder();
    }

    void authorizeBooking() throws Exception {
        createOrder();
        receiveOrderState("WAITING_FOR_CONFIRMATION");
        processPayment();
    }

    void receiveOrderState(String state) throws Exception {
        fixture.state = state;
        sendNotification(fixture.notification(state));
    }

    ResultActions postNotification(String body, String header) throws Exception {
        return mvc.perform(post(WEBHOOK).contentType(APPLICATION_JSON).content(body)
                .header("OpenPayu-Signature", header));
    }

    void sendNotification(String body) throws Exception {
        postNotification(body, signature(body)).andExpect(status().isOk());
    }

    void processPayment() {
        assertThat(worker.processOne(provider)).as("Due payment operation").isTrue();
    }

    void processRefund() {
        assertThat(refundWorker.processOne(provider))
                .as("Due refund for %s", booking).isTrue();
    }

    String reviewReason(String kind) {
        return jdbc.sql("SELECT review_reason FROM payment_operations WHERE booking_id = ? AND kind = ?")
                .params(booking, kind).query(String.class).single();
    }

    String bookingStatus() {
        return jdbc.sql("SELECT booking_status FROM reservation_holds WHERE quote_id = ?")
                .param(booking).query(String.class).single();
    }

    String paymentStatus() {
        return jdbc.sql("SELECT status FROM payment_attempts WHERE booking_id = ?")
                .param(booking).query(String.class).single();
    }

    String refundStatus() {
        return jdbc.sql("SELECT status FROM payment_refunds WHERE booking_id = ?").param(booking).query(String.class).single();
    }

    void makeRefundDue() {
        jdbc.sql("UPDATE payment_refunds SET next_run_at = clock_timestamp() WHERE booking_id = ?").param(booking).update();
    }
}
