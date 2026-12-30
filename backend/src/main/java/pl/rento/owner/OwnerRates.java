package pl.rento.owner;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import pl.rento.inventory.StayDates;

@Service
@Profile({"local-owner", "private-staging"})
class OwnerRates {
    private final OwnerListingsService listings;
    private final JdbcClient jdbc;

    OwnerRates(OwnerListingsService listings, JdbcClient jdbc) {
        this.listings = listings;
        this.jdbc = jdbc;
    }

    Rates read(String owner, UUID id) {
        var rows = jdbc.sql("""
                SELECT l.revision, u.nightly_rate_grosz AS base_rate_grosz,
                       r.id, r.starts_on, r.ends_on, r.nightly_rate_grosz
                FROM listings l JOIN listing_units u ON u.listing_id = l.id
                LEFT JOIN listing_rates r ON r.unit_id = l.id
                WHERE l.id = ? AND l.owner_username = ?
                ORDER BY r.starts_on
                """).params(id, owner).query(Row.class).list();
        if (rows.isEmpty()) throw unavailable();
        var listing = rows.getFirst();
        return new Rates(listing.revision(), listing.baseRateGrosz(), rows.stream()
                .filter(row -> row.id() != null)
                .map(row -> new Rate(row.id(), row.startsOn(), row.endsOn(), row.nightlyRateGrosz())).toList());
    }

    @Transactional
    public void set(String owner, UUID id, UUID rateId, Change change) {
        var listing = listings.lockRevision(owner, id, change.expectedRevision());
        if (listing.getUnit().getNightlyRateGrosz() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Set a base nightly rate first");
        }
        if (!new StayDates(change.startsOn(), change.endsOn()).isValid()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an end date after the first night");
        }
        int rate = OwnerListingsService.requireNightlyRate(change.nightlyRatePln());
        try {
            int saved = jdbc.sql("""
                    INSERT INTO listing_rates (id, unit_id, starts_on, ends_on, nightly_rate_grosz)
                    VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT (id) DO UPDATE SET starts_on = excluded.starts_on, ends_on = excluded.ends_on,
                        nightly_rate_grosz = excluded.nightly_rate_grosz
                    WHERE listing_rates.unit_id = excluded.unit_id
                    """).params(rateId, id, change.startsOn(), change.endsOn(), rate).update();
            if (saved == 0) throw unavailable();
        } catch (DataIntegrityViolationException e) {
            if (e.getMostSpecificCause() instanceof java.sql.SQLException sql && "23P01".equals(sql.getSQLState())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "These nights already have a rate", e);
            }
            throw e;
        }
        listing.advanceRevision();
    }

    @Transactional
    public void remove(String owner, UUID id, UUID rateId, Long expectedRevision) {
        var listing = listings.lockRevision(owner, id, expectedRevision);
        if (jdbc.sql("DELETE FROM listing_rates WHERE id = ? AND unit_id = ?").params(rateId, id).update() == 0) {
            throw unavailable();
        }
        listing.advanceRevision();
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Listing or rate unavailable");
    }

    record Change(LocalDate startsOn, LocalDate endsOn, BigDecimal nightlyRatePln, Long expectedRevision) {}
    record Rates(long revision, Integer baseRateGrosz, List<Rate> rates) {}
    record Rate(UUID id, LocalDate startsOn, LocalDate endsOn, int nightlyRateGrosz) {}
    private record Row(long revision, Integer baseRateGrosz, UUID id, LocalDate startsOn, LocalDate endsOn,
                       Integer nightlyRateGrosz) {}
}
