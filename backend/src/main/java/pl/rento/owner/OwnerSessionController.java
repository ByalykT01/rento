package pl.rento.owner;

import java.security.Principal;

import org.springframework.context.annotation.Profile;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile({"local-owner", "private-staging"})
class OwnerSessionController {
    @GetMapping("/api/owner/session")
    Session session(Principal principal, CsrfToken csrf) {
        return new Session(principal.getName(), csrf.getHeaderName(), csrf.getToken());
    }

    record Session(String username, String csrfHeader, String csrfToken) {}
}
