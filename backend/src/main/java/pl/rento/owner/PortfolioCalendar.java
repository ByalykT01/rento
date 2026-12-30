package pl.rento.owner;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile({"local-owner", "private-staging"})
class PortfolioCalendar {
    private final JdbcClient jdbc;

    PortfolioCalendar(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<ListingMonth> read(String owner, YearMonth month) {
        // Keep expiry in the join so listings with only expired holds still appear.
        // On the first day a departure is useful even though it occupies no night.
        return jdbc.sql("""
                SELECT l.id, l.title, l.status, c.check_in, c.check_out,
                       CASE WHEN c.hold_id IS NULL THEN c.id END AS block_id,
                       CASE WHEN h.booking_status = 'CONFIRMED' THEN h.currency END AS currency,
                       CASE WHEN h.booking_status = 'CONFIRMED'
                            THEN h.nightly_rate_grosz::bigint * (h.check_out - h.check_in) END AS total_grosz
                FROM listings l
                LEFT JOIN (unit_calendar c LEFT JOIN reservation_holds h ON h.quote_id = c.hold_id)
                  ON c.unit_id = l.id AND c.check_in < :until
                 AND (c.check_out > :start OR (c.check_out = :start AND h.booking_status = 'CONFIRMED'))
                 AND (c.hold_id IS NULL OR h.booking_status IN ('CAPTURE_PENDING', 'CONFIRMED')
                      OR (h.booking_status = 'HELD' AND h.expires_at > statement_timestamp()))
                WHERE l.owner_username = :owner
                ORDER BY l.title, l.id, c.check_in
                """)
                .param("owner", owner).param("start", month.atDay(1)).param("until", month.plusMonths(1).atDay(1))
                .query(rows -> {
                    var listings = new ArrayList<ListingMonth>();
                    while (rows.next()) {
                        UUID id = rows.getObject("id", UUID.class);
                        if (listings.isEmpty() || !listings.getLast().listingId().equals(id)) {
                            listings.add(new ListingMonth(id, rows.getString("title"), rows.getString("status"),
                                    new ArrayList<>()));
                        }
                        LocalDate start = rows.getObject("check_in", LocalDate.class);
                        if (start == null) continue;
                        UUID block = rows.getObject("block_id", UUID.class);
                        Long total = rows.getObject("total_grosz", Long.class);
                        Kind kind = block != null ? Kind.BLOCK : total != null ? Kind.CONFIRMED : Kind.TEMPORARY;
                        listings.getLast().entries().add(new Entry(start, rows.getObject("check_out", LocalDate.class),
                                kind, block, rows.getString("currency"), total));
                    }
                    return listings;
                });
    }

    record ListingMonth(UUID listingId, String title, String status, List<Entry> entries) {}
    enum Kind { BLOCK, CONFIRMED, TEMPORARY }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Entry(LocalDate checkIn, LocalDate checkOut, Kind kind, UUID blockId, String currency, Long totalGrosz) {}
}
