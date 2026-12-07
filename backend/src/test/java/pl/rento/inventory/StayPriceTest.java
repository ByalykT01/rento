package pl.rento.inventory;

import java.time.LocalDate;

import org.testng.annotations.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class StayPriceTest {
    @Test(groups = {"unit", "regression"})
    public void chargesForNightsIncludingLeapDay() {
        var dates = new StayDates(LocalDate.of(2032, 2, 28), LocalDate.of(2032, 3, 1));

        var price = StayPricing.Price.from(dates, "PLN", 25_001);

        assertThat(price).isEqualTo(new StayPricing.Price("PLN", 2, 25_001, 50_002));
    }

    @Test(groups = {"unit", "regression"})
    public void totalCanExceedIntegerRange() {
        var dates = new StayDates(LocalDate.of(2030, 4, 1), LocalDate.of(2030, 4, 3));

        var price = StayPricing.Price.from(dates, "PLN", 1_500_000_000);

        assertThat(price.totalGrosz()).isEqualTo(3_000_000_000L);
    }
}
