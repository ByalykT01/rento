package pl.rento.booking;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import pl.rento.booking.StayQuotes.Quote;
import pl.rento.inventory.StayDates;

@RestController
class StayQuoteController {
    private final StayQuotes quotes;

    StayQuoteController(StayQuotes quotes) {
        this.quotes = quotes;
    }

    @PostMapping(path = "/api/listings/{id}/stay-quotes", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Quote> issue(@PathVariable UUID id, @RequestBody StayDates dates) {
        Quote quote = quotes.issue(id, dates);
        return ResponseEntity.created(URI.create("/api/stay-quotes/" + quote.id()))
                .cacheControl(CacheControl.noStore())
                .body(quote);
    }

    @GetMapping("/api/stay-quotes/{id}")
    ResponseEntity<?> get(@PathVariable UUID id) {
        var quote = quotes.findActive(id);
        if (quote.isEmpty()) {
            return ResponseEntity.of(ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Quote unavailable"))
                    .cacheControl(CacheControl.noStore())
                    .build();
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(quote.get());
    }
}
