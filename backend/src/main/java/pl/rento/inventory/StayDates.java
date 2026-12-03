package pl.rento.inventory;

import java.time.LocalDate;

public record StayDates(LocalDate checkIn, LocalDate checkOut) {
    public boolean isValid() {
        return checkIn != null && checkOut != null && checkIn.isBefore(checkOut)
                && checkIn.getYear() >= 1 && checkOut.getYear() <= 9999;
    }
}
