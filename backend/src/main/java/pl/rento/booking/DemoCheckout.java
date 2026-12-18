package pl.rento.booking;

import java.security.Principal;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import pl.rento.booking.BookingService.Booking;
import pl.rento.booking.BookingService.Payment;

@RestController
@Profile({"local-renter", "private-staging"})
@RequestMapping("/api/renter/bookings")
class DemoCheckout {
    private final BookingService service;

    DemoCheckout(BookingService service) {
        this.service = service;
    }

    @PutMapping("/{id}")
    Booking pay(Principal renter, @PathVariable UUID id, @RequestBody Payment payment) {
        return service.pay(renter, id, payment);
    }

}
