package pl.rento.inventory;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class StayAdmission {
    private static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");

    private StayAdmission() {}

    public static LocalDate today() {
        return propertyDay(Instant.now());
    }

    public static LocalDate propertyDay(Instant instant) {
        return instant.atZone(WARSAW).toLocalDate();
    }

    public static void requireBookable(StayDates dates) {
        if (!dates.isValid()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid stay dates");
        }
        if (dates.checkIn().isBefore(today())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Check-in must be today or later in Warsaw");
        }
    }
}
