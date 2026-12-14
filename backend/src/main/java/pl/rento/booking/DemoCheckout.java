package pl.rento.booking;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import pl.rento.booking.BookingService.Booking;
import pl.rento.booking.BookingService.BookingLocation;
import pl.rento.booking.BookingService.Payment;

@RestController
@Profile({"local-renter", "private-staging"})
@RequestMapping("/api/renter/bookings")
class DemoCheckout {
    private final BookingService service;

    DemoCheckout(BookingService service) {
        this.service = service;
    }

    @GetMapping
    List<Booking> list(Principal renter) {
        return service.list(renter);
    }

    @GetMapping("/{id}/location")
    ResponseEntity<BookingLocation> location(Principal renter, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.location(renter, id));
    }

    @PutMapping("/{id}")
    Booking pay(Principal renter, @PathVariable UUID id, @RequestBody Payment payment) {
        return service.pay(renter, id, payment);
    }

    @PutMapping("/{id}/cancellation")
    Booking cancel(Principal renter, @PathVariable UUID id) {
        return service.cancel(renter, id);
    }
}
