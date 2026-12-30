package pl.rento.owner;

import java.security.Principal;
import java.time.YearMonth;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile({"local-owner", "private-staging"})
class PortfolioCalendarController {
    private final PortfolioCalendar calendar;

    PortfolioCalendarController(PortfolioCalendar calendar) {
        this.calendar = calendar;
    }

    @GetMapping("/api/owner/calendar")
    ResponseEntity<List<PortfolioCalendar.ListingMonth>> month(Principal owner, @RequestParam String month) {
        if (!month.matches("(?!0000)[0-9]{4}-(0[1-9]|1[0-2])")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a month in YYYY-MM format");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(calendar.read(owner.getName(), YearMonth.parse(month)));
    }
}
