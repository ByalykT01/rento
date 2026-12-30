package pl.rento.inventory;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

public record StayDates(LocalDate checkIn, LocalDate checkOut) {
    public long nights() {
        return ChronoUnit.DAYS.between(checkIn, checkOut);
    }

    public boolean isValid() {
        return checkIn != null && checkOut != null && checkIn.isBefore(checkOut)
                && checkIn.getYear() >= 1 && checkOut.getYear() <= 9999;
    }
}
