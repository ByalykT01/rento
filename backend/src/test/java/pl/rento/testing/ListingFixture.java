package pl.rento.testing;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;

public record ListingFixture(String title, double longitude, double latitude, Integer nightlyRateGrosz) {
    public static ListingFixture warsawStudio(Integer nightlyRateGrosz) {
        return new ListingFixture("Warsaw test studio", 21.013, 52.249, nightlyRateGrosz);
    }

    public UUID insert(JdbcClient jdbc, String status) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO listings (id, title, status, public_location, owner_username)
                VALUES (?, ?, ?, ST_SetSRID(ST_MakePoint(?, ?), 4326), 'test-owner')
                """).params(id, title, status, longitude, latitude).update();
        jdbc.sql("INSERT INTO listing_units (listing_id, nightly_rate_grosz) VALUES (?, ?)")
                .param(id).param(nightlyRateGrosz).update();
        return id;
    }

    public static void overrideRate(JdbcClient jdbc, UUID listing, LocalDate start, LocalDate end, int grosz) {
        jdbc.sql("""
                INSERT INTO listing_rates (id, unit_id, starts_on, ends_on, nightly_rate_grosz)
                VALUES (?, ?, ?, ?, ?)
                """).params(UUID.randomUUID(), listing, start, end, grosz).update();
    }

    public static void remove(JdbcClient jdbc, UUID listing) {
        jdbc.sql("DELETE FROM reservation_holds WHERE unit_id = ?").param(listing).update();
        jdbc.sql("DELETE FROM stay_quotes WHERE unit_id = ?").param(listing).update();
        jdbc.sql("DELETE FROM listing_units WHERE listing_id = ?").param(listing).update();
        jdbc.sql("DELETE FROM listings WHERE id = ?").param(listing).update();
    }
}
