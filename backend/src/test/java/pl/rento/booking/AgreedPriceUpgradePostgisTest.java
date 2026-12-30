package pl.rento.booking;

import java.sql.SQLException;
import java.util.UUID;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.testng.AbstractTestNGSpringContextTests;
import org.testng.annotations.Test;

import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;
import pl.rento.testing.UpgradeDatabase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@PostgisIntegration
public class AgreedPriceUpgradePostgisTest extends AbstractTestNGSpringContextTests {
    @Autowired DataSource dataSource;

    @Test(groups = {"integration", "regression"})
    public void backfillsEachAgreementAtItsOwnRateAndAcceptsOldWriters() throws SQLException {
        var upgrade = new UpgradeDatabase(dataSource);
        upgrade.startingAt("33", db -> {
            var listing = ListingFixture.warsawStudio(90_000).insert(db, "PUBLISHED");
            legacyQuote(db, listing);
            db.sql("""
                    INSERT INTO reservation_holds (quote_id, renter, unit_id, check_in, check_out, currency,
                        nightly_rate_grosz, expires_at, booking_status, checkout_mode)
                    VALUES (?, 'guest', ?, current_date + 1, current_date + 3, 'PLN',
                            25000, now(), 'CONFIRMED', 'DEMO')
                    """).params(UUID.randomUUID(), listing).update();

            upgrade.migrateTo("34");
            assertThat(db.sql("SELECT total_grosz FROM reservation_holds").query(Long.class).single()).isEqualTo(50_000);
            legacyQuote(db, listing);
            assertThat(db.sql("SELECT total_grosz FROM stay_quotes").query(Long.class).list())
                    .containsExactly(3_000_000_000L, 3_000_000_000L);
            assertThatThrownBy(() -> db.sql("""
                    UPDATE reservation_holds SET nightly_rate_grosz = 1, price_breakdown = flat_stay_price(2, 1)
                    """).update()).isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> db.sql("UPDATE stay_quotes SET check_out = check_out + 1").update())
                    .isInstanceOf(DataIntegrityViolationException.class);
        });
    }

    private void legacyQuote(JdbcClient db, UUID listing) {
        db.sql("""
                INSERT INTO stay_quotes (id, unit_id, check_in, check_out, currency, nightly_rate_grosz)
                VALUES (?, ?, current_date + 1, current_date + 3, 'PLN', 1500000000)
                """).params(UUID.randomUUID(), listing).update();
    }
}
