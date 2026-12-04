package pl.rento.booking;

import java.security.Principal;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("local-renter")
public class RenterSessionController {
    @GetMapping("/api/renter/session")
    Session session(Principal principal) {
        return new Session(principal.getName());
    }

    record Session(String username) {}
}
