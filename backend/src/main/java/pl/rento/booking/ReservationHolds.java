package pl.rento.booking;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;


import pl.rento.booking.HoldService.Hold;

@RestController
@Profile({"local-renter", "private-staging"})
@RequestMapping("/api/renter/holds")
class ReservationHolds {
    private final HoldService service;

    ReservationHolds(HoldService service) {
        this.service = service;
    }

    @GetMapping
    List<Hold> active(Principal renter) {
        return service.active(renter);
    }

    @PutMapping("/{quoteId}")
    Hold accept(Principal renter, @PathVariable UUID quoteId) {
        return service.accept(renter, quoteId);
    }
}
