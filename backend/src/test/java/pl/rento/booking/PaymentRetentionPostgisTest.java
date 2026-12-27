package pl.rento.booking;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.testng.AbstractTransactionalTestNGSpringContextTests;
import org.springframework.web.server.ResponseStatusException;
import org.testng.annotations.Test;

import pl.rento.inventory.StayAdmission;
import pl.rento.inventory.StayDates;
import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@PostgisIntegration
public class PaymentRetentionPostgisTest extends AbstractTransactionalTestNGSpringContextTests {
    @Autowired JdbcClient jdbc;
    @Autowired StayQuotes quotes;
    @Autowired HoldService holds;

    @Test(groups = {"integration", "regression"})
    public void expiryReleasesInventoryButKeepsThePaymentAndConsumedQuote() {
        UUID listing = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        var dates = new StayDates(StayAdmission.today().plusDays(7), StayAdmission.today().plusDays(9));
        UUID booking = expireHoldWithPendingPayment(listing, dates);

        quotes.removeExpired();
        assertThat(holds.active(() -> "first")).isEmpty();
        assertThatThrownBy(() -> holds.accept(() -> "first", booking))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.GONE));

        UUID replacement = quotes.issue(listing, dates).id();
        holds.accept(() -> "second", replacement);
        jdbc.sql("UPDATE stay_quotes SET expires_at = now() WHERE id = ?").param(booking).update();
        quotes.removeExpired();

        assertThat(jdbc.sql("SELECT booking_id FROM payment_attempts WHERE booking_id = ?")
                .param(booking).query(UUID.class).single()).isEqualTo(booking);
        assertThat(holds.active(() -> "second")).extracting(HoldService.Hold::quoteId).containsExactly(replacement);
        assertThat(jdbc.sql("SELECT hold_id FROM unit_calendar WHERE unit_id = ?")
                .param(listing).query(UUID.class).list()).containsExactly(replacement);
    }

    private UUID expireHoldWithPendingPayment(UUID listing, StayDates dates) {
        UUID booking = quotes.issue(listing, dates).id();
        holds.accept(() -> "first", booking);
        jdbc.sql("UPDATE reservation_holds SET checkout_mode = 'PROVIDER', expires_at = now() WHERE quote_id = ?")
                .param(booking).update();
        jdbc.sql("""
                INSERT INTO payment_attempts (booking_id, provider, provider_account, currency, total_grosz, status)
                VALUES (?, 'test', 'test-account', 'PLN', 50000, 'CREATING')
                """).param(booking).update();
        return booking;
    }

}
