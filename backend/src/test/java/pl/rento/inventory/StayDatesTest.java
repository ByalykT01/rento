package pl.rento.inventory;

import java.time.LocalDate;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class StayDatesTest {
    private static final LocalDate CHECK_IN = LocalDate.of(2030, 12, 31);
    private static final LocalDate CHECK_OUT = LocalDate.of(2031, 1, 1);

    @Test(groups = {"unit", "regression"})
    public void acceptsOneNightAcrossCalendarYears() {
        assertThat(new StayDates(CHECK_IN, CHECK_OUT).isValid()).isTrue();
    }

    @DataProvider
    public StayDates[] invalidStays() {
        return new StayDates[]{
                new StayDates(null, CHECK_OUT),
                new StayDates(CHECK_IN, null),
                new StayDates(CHECK_IN, CHECK_IN),
                new StayDates(CHECK_OUT, CHECK_IN),
                new StayDates(LocalDate.of(0, 12, 31), LocalDate.of(1, 1, 1)),
                new StayDates(LocalDate.of(9999, 12, 31), LocalDate.of(10_000, 1, 1))
        };
    }

    @Test(groups = {"unit", "regression"}, dataProvider = "invalidStays")
    public void rejectsInvalidDateRanges(StayDates dates) {
        assertThat(dates.isValid()).as("Validity of %s", dates).isFalse();
    }
}
