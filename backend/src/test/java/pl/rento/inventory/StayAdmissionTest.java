package pl.rento.inventory;

import java.time.Instant;
import java.time.LocalDate;

import org.testng.annotations.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class StayAdmissionTest {
    @Test
    public void propertyDayChangesAtWarsawMidnightInWinterAndSummer() {
        assertThat(StayAdmission.propertyDay(Instant.parse("2026-12-14T22:59:59Z")))
                .isEqualTo(LocalDate.of(2026, 12, 14));
        assertThat(StayAdmission.propertyDay(Instant.parse("2026-12-14T23:00:00Z")))
                .isEqualTo(LocalDate.of(2026, 12, 15));
        assertThat(StayAdmission.propertyDay(Instant.parse("2026-06-14T22:00:00Z")))
                .isEqualTo(LocalDate.of(2026, 6, 15));
    }
}
