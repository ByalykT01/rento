package pl.rento.owner;

import java.security.Principal;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile({"local-owner", "private-staging"})
@RequestMapping("/api/owner/listings/{id}/rates")
class OwnerRatesController {
    private final OwnerRates rates;

    OwnerRatesController(OwnerRates rates) {
        this.rates = rates;
    }

    @GetMapping
    ResponseEntity<OwnerRates.Rates> read(Principal owner, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(rates.read(owner.getName(), id));
    }

    @PutMapping("/{rateId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void set(Principal owner, @PathVariable UUID id, @PathVariable UUID rateId, @RequestBody OwnerRates.Change change) {
        rates.set(owner.getName(), id, rateId, change);
    }

    @DeleteMapping("/{rateId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(Principal owner, @PathVariable UUID id, @PathVariable UUID rateId, @RequestParam long expectedRevision) {
        rates.remove(owner.getName(), id, rateId, expectedRevision);
    }
}
