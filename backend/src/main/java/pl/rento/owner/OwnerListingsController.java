package pl.rento.owner;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import pl.rento.owner.OwnerListingsService.Draft;
import pl.rento.owner.OwnerListingsService.Listing;

@RestController
@Profile({"local-owner", "private-staging"})
@RequestMapping("/api/owner/listings")
class OwnerListingsController {
    private final OwnerListingsService service;

    OwnerListingsController(OwnerListingsService service) {
        this.service = service;
    }

    @GetMapping
    List<Listing> list(Principal owner) {
        return service.list(owner.getName());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Listing create(Principal owner, @RequestBody Draft draft) {
        return service.create(owner.getName(), draft);
    }

    @PutMapping("/{id}")
    Listing edit(Principal owner, @PathVariable UUID id, @RequestBody Edit request) {
        return service.edit(owner.getName(), id, request.draft(), request.expectedRevision());
    }

    @PutMapping("/{id}/publication")
    Listing setPublication(Principal owner, @PathVariable UUID id, @RequestBody Publication request) {
        if (request.published() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Publication state is required");
        }
        return service.setPublication(owner.getName(), id, request.published(), request.expectedRevision());
    }

    record Edit(@JsonUnwrapped Draft draft, Long expectedRevision) {}
    record Publication(Boolean published, Long expectedRevision) {}
}
