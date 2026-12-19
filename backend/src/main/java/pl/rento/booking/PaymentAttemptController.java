package pl.rento.booking;

import java.net.URI;
import java.security.Principal;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile({"local-renter", "private-staging"})
@RequestMapping("/api/renter/bookings/{id}/payment-attempt")
class PaymentAttemptController {
    private final PaymentAttempts attempts;

    PaymentAttemptController(PaymentAttempts attempts) {
        this.attempts = attempts;
    }

    @PutMapping
    ResponseEntity<PaymentAttempts.Attempt> start(Principal renter, @PathVariable UUID id, HttpServletRequest request) {
        var started = attempts.start(renter, id, request.getRemoteAddr());
        var response = started.created()
                ? ResponseEntity.created(URI.create("/api/renter/bookings/" + id + "/payment-attempt"))
                : ResponseEntity.ok();
        return response.cacheControl(CacheControl.noStore()).body(started.attempt());
    }

    @GetMapping
    ResponseEntity<PaymentAttempts.Attempt> get(Principal renter, @PathVariable UUID id) {
        var attempt = attempts.find(renter, id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(attempt);
    }
}
