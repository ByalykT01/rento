package pl.rento.owner;

import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import pl.rento.inventory.ListingAvailability;
import pl.rento.inventory.StayDates;

@RestController
@Profile("local-owner")
@RequestMapping("/api/owner/listings/{id}")
class OwnerCalendarController {
    private final OwnerListingRepository listings;
    private final JdbcTemplate jdbc;

    OwnerCalendarController(OwnerListingRepository listings, JdbcTemplate jdbc) {
        this.listings = listings;
        this.jdbc = jdbc;
    }

    @GetMapping("/bookings")
    List<ConfirmedStay> confirmedStays(Principal owner, @PathVariable UUID id) {
        requireOwnership(owner, id);
        return jdbc.query("""
                SELECT check_in, check_out, currency,
                       nightly_rate_grosz::bigint * (check_out - check_in) AS total_grosz
                FROM reservation_holds
                WHERE unit_id = ? AND booking_status = 'CONFIRMED'
                ORDER BY check_in
                """, new DataClassRowMapper<>(ConfirmedStay.class), id);
    }

    @GetMapping("/blocks")
    List<Block> list(Principal owner, @PathVariable UUID id) {
        requireOwnership(owner, id);
        return jdbc.query("""
                SELECT id, check_in, check_out
                FROM unit_calendar
                WHERE unit_id = ? AND hold_id IS NULL
                ORDER BY check_in
                """, (row, index) -> new Block(row.getObject("id", UUID.class),
                        row.getObject("check_in", LocalDate.class), row.getObject("check_out", LocalDate.class)), id);
    }

    @PostMapping("/blocks")
    @ResponseStatus(HttpStatus.CREATED)
    Block add(Principal owner, @PathVariable UUID id, @RequestBody StayDates dates) {
        requireOwnership(owner, id);
        if (!dates.isValid()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid stay dates");
        }
        var block = new Block(UUID.randomUUID(), dates.checkIn(), dates.checkOut());
        jdbc.update(ListingAvailability.RELEASE_EXPIRED, id);
        int inserted = jdbc.update("""
                INSERT INTO unit_calendar (id, unit_id, check_in, check_out)
                VALUES (?, ?, ?, ?)
                ON CONFLICT ON CONSTRAINT unit_calendar_no_overlap DO NOTHING
                """, block.id(), id, block.checkIn(), block.checkOut());
        if (inserted == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Dates overlap an existing block");
        }
        return block;
    }

    @DeleteMapping("/blocks/{blockId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(Principal owner, @PathVariable UUID id, @PathVariable UUID blockId) {
        requireOwnership(owner, id);
        if (jdbc.update("DELETE FROM unit_calendar WHERE id = ? AND unit_id = ? AND hold_id IS NULL", blockId, id) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Block unavailable");
        }
    }

    private void requireOwnership(Principal owner, UUID id) {
        if (!listings.existsByIdAndOwnerUsername(id, owner.getName())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Listing unavailable");
        }
    }

    record Block(UUID id, LocalDate checkIn, LocalDate checkOut) {}
    record ConfirmedStay(LocalDate checkIn, LocalDate checkOut, String currency, long totalGrosz) {}
}
