package pl.rento.booking;

import java.security.Principal;

import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile({"local-renter", "private-staging"})
public class RenterSessionController {
    @GetMapping("/api/renter/session")
    Session session(Principal principal, CsrfToken csrf) {
        return new Session(principal.getName(), csrf.getHeaderName(), csrf.getToken());
    }

    record Session(String username, String csrfHeader, String csrfToken) {}
}
