package pl.rento.inventory;

import java.time.LocalDate;
import java.util.List;

import org.testng.annotations.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class StayPriceTest {
    @Test(groups = {"unit", "regression"})
    public void chargesForNightsIncludingLeapDay() {
        var dates = new StayDates(LocalDate.of(2032, 2, 28), LocalDate.of(2032, 3, 1));

        var price = StayPrice.flat(dates, 25_001);

        assertThat(price.nights()).isEqualTo(2);
        assertThat(price.totalGrosz()).isEqualTo(50_002);
    }

    @Test(groups = {"unit", "regression"})
    public void totalCanExceedIntegerRange() {
        var dates = new StayDates(LocalDate.of(2030, 4, 1), LocalDate.of(2030, 4, 3));

        var price = StayPrice.flat(dates, 1_500_000_000);

        assertThat(price.totalGrosz()).isEqualTo(3_000_000_000L);
    }

    @Test(groups = {"unit", "regression"})
    public void equalTotalsDoNotMakeDifferentPriceAgreementsInterchangeable() {
        var dates = new StayDates(LocalDate.of(2030, 4, 1), LocalDate.of(2030, 4, 3));
        var terms = List.of(new StayPrice.RatePeriod(1, 25_000), new StayPrice.RatePeriod(1, 35_000));
        var price = StayPrice.checked(dates, "PLN", 60_000, terms);
        assertThat(price.nightlyRateGrosz()).isNull();
        assertThat(price).isNotEqualTo(StayPrice.flat(dates, 30_000));
        assertThatThrownBy(() -> StayPrice.checked(dates, "PLN", 59_999, terms))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> StayPrice.checked(dates, "PLN", 25_000, List.of(terms.getFirst())))
                .isInstanceOf(IllegalStateException.class);
    }
}
