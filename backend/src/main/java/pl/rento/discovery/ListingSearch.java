package pl.rento.discovery;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import pl.rento.inventory.StayAdmission;
import pl.rento.inventory.StayDates;

record ListingSearch(double west, double south, double east, double north, int zoom, StayDates dates,
                     Integer minGuests, Long maxTotalGrosz) {
    private static final long MAX_SAFE_INTEGER = 9_007_199_254_740_991L;

    ListingSearch {
        if (!(west >= -180 && west < east && east <= 180 && south >= -90 && south < north && north <= 90)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid viewport bounds");
        }
        if (zoom < 0 || zoom > 22) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid map zoom");
        }
        if (minGuests != null && minGuests < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Minimum capacity must be positive");
        }
        if (dates != null) StayAdmission.requireBookable(dates);
        if (maxTotalGrosz != null && (dates == null || maxTotalGrosz < 1 || maxTotalGrosz > MAX_SAFE_INTEGER)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A stay budget requires dates and a valid positive amount");
        }
    }

    double cellSize() {
        double size = Math.scalb(360.0, -zoom - 3);
        // Bound the grid even when callers request country bounds at street zoom.
        while (Math.max(east - west, north - south) > 16 * size) size *= 2;
        return size;
    }

    String cursor(UUID last) {
        return cursorPrefix() + last;
    }

    UUID after(String cursor) {
        if (cursor == null) return null;
        String prefix = cursorPrefix();
        if (cursor.startsWith(prefix) && cursor.length() == prefix.length() + 36) {
            try {
                return UUID.fromString(cursor.substring(prefix.length()));
            } catch (IllegalArgumentException ignored) {
                // All invalid cursors receive the same response.
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cursor does not match this search");
    }

    private String cursorPrefix() {
        String stay = dates == null ? "" : dates.checkIn() + "/" + dates.checkOut();
        String scope = west + "," + south + "," + east + "," + north + "," + zoom + "," + stay + ","
                + minGuests + "," + maxTotalGrosz;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(scope.getBytes(StandardCharsets.UTF_8)) + ".";
    }
}
