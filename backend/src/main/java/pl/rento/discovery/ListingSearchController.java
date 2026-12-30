package pl.rento.discovery;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import pl.rento.discovery.ListingSearchQuery.SearchResult;
import pl.rento.inventory.StayDates;

@RestController
class ListingSearchController {
    private final ListingSearchQuery query;

    ListingSearchController(ListingSearchQuery query) {
        this.query = query;
    }

    @GetMapping("/api/listings")
    ResponseEntity<SearchResult> search(
            @RequestParam("west") double west,
            @RequestParam("south") double south,
            @RequestParam("east") double east,
            @RequestParam("north") double north,
            @RequestParam(name = "zoom", defaultValue = "12") int zoom,
            @RequestParam(name = "checkIn", required = false) String checkIn,
            @RequestParam(name = "checkOut", required = false) String checkOut,
            @RequestParam(name = "minGuests", required = false) Integer minGuests,
            @RequestParam(name = "maxTotalGrosz", required = false) Long maxTotalGrosz,
            @RequestParam(name = "cursor", required = false) String cursor) {
        var search = new ListingSearch(west, south, east, north, zoom, parseDates(checkIn, checkOut),
                minGuests, maxTotalGrosz);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(query.find(search, cursor));
    }

    private static StayDates parseDates(String checkIn, String checkOut) {
        if (checkIn == null && checkOut == null) {
            return null;
        }
        if (checkIn != null && checkOut != null) {
            try {
                var dates = new StayDates(LocalDate.parse(checkIn), LocalDate.parse(checkOut));
                if (dates.isValid()) {
                    return dates;
                }
            } catch (DateTimeParseException exception) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid stay dates", exception);
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide check-in and checkout in ascending order");
    }
}
