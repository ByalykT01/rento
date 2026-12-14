package pl.rento.owner;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import pl.rento.inventory.StayDates;

import pl.rento.owner.OwnerCalendar.Block;
import pl.rento.owner.OwnerCalendar.ConfirmedStay;

@RestController
@Profile({"local-owner", "private-staging"})
@RequestMapping("/api/owner/listings/{id}")
class OwnerCalendarController {
    private final OwnerCalendar service;

    OwnerCalendarController(OwnerCalendar service) {
        this.service = service;
    }

    @GetMapping("/bookings")
    List<ConfirmedStay> confirmedStays(Principal owner, @PathVariable UUID id) {
        return service.confirmedStays(owner, id);
    }

    @GetMapping("/blocks")
    List<Block> list(Principal owner, @PathVariable UUID id) {
        return service.list(owner, id);
    }

    @PostMapping("/blocks")
    @ResponseStatus(HttpStatus.CREATED)
    Block add(Principal owner, @PathVariable UUID id, @RequestBody StayDates dates) {
        return service.add(owner, id, dates);
    }

    @DeleteMapping("/blocks/{blockId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(Principal owner, @PathVariable UUID id, @PathVariable UUID blockId) {
        service.remove(owner, id, blockId);
    }
}
