package pl.rento.owner;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.testng.AbstractTransactionalTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testng.annotations.Test;

import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@PostgisIntegration
public class PortfolioCalendarPostgisTest extends AbstractTransactionalTestNGSpringContextTests {
    private static final String PATH = "/api/owner/calendar";
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;

    @Test(groups = {"integration", "regression"})
    public void showsDeparturesAndAdjacentRangesWithoutClippingAgreedTerms() throws Exception {
        UUID id = home("A", "PUBLISHED");
        home("B", "DRAFT");
        ListingFixture.warsawStudio(200).insert(jdbc, "PUBLISHED");
        stay(id, "2035-05-30", "2035-06-01", "CONFIRMED");
        UUID block = block(id, "2035-06-01", "2035-06-02");
        stay(id, "2035-06-30", "2035-07-02", "CONFIRMED");
        block(id, "2035-07-02", "2035-07-04");

        june().andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].entries.length()").value(3))
                .andExpect(jsonPath("$[0].entries[0].checkOut").value("2035-06-01"))
                .andExpect(jsonPath("$[0].entries[1].blockId").value(block.toString()))
                .andExpect(jsonPath("$[0].entries[2].checkOut").value("2035-07-02"))
                .andExpect(jsonPath("$[0].entries[2].totalGrosz").value(50_000))
                .andExpect(jsonPath("$[1].entries").isEmpty());
    }

    @Test(groups = {"integration", "regression"})
    public void hidesExpiredClaimsButProtectsPendingCaptureWithoutDisclosingRenterData() throws Exception {
        UUID id = home("C", "DRAFT");
        UUID held = stay(id, "2035-05-31", "2035-06-03", "HELD");
        UUID pending = stay(id, "2035-06-03", "2035-06-04", "CAPTURE_PENDING");
        expire(pending);
        june().andExpect(content().string(not(containsString("private-renter"))))
                .andExpect(content().string(not(containsString(held.toString()))))
                .andExpect(content().string(not(containsString(pending.toString()))))
                .andExpect(jsonPath("$[0].entries.length()").value(2))
                .andExpect(jsonPath("$[0].entries[0].kind").value("TEMPORARY"))
                .andExpect(jsonPath("$[0].entries[0].totalGrosz").doesNotHaveJsonPath());
        expire(held);
        june().andExpect(jsonPath("$[0].entries.length()").value(1))
                .andExpect(jsonPath("$[0].entries[0].checkIn").value("2035-06-03"))
                .andExpect(jsonPath("$[0].entries[0].kind").value("TEMPORARY"));
    }

    @Test(groups = {"integration", "regression"})
    public void requiresAnOwnerAndARealMonth() throws Exception {
        mvc.perform(get(PATH).param("month", "2035-06")).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH).param("month", "2035-06").with(user("renter").roles("RENTER")))
                .andExpect(status().isForbidden());
        for (String invalid : new String[]{"0000-01", "2035-13", "2035-6", "2035-06-01"}) {
            mvc.perform(get(PATH).param("month", invalid).with(user("owner").roles("OWNER")))
                    .andExpect(status().isBadRequest());
        }
    }

    private ResultActions june() throws Exception {
        return mvc.perform(get(PATH).param("month", "2035-06").with(user("portfolio").roles("OWNER")))
                .andExpect(status().isOk());
    }

    private UUID home(String title, String status) {
        UUID id = new ListingFixture(title, 21, 52, 30_000).insert(jdbc, status);
        jdbc.sql("UPDATE listings SET owner_username = 'portfolio' WHERE id = ?").param(id).update();
        return id;
    }

    private UUID stay(UUID unit, String start, String end, String status) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO reservation_holds (quote_id, renter, unit_id, check_in, check_out, currency,
                                               nightly_rate_grosz, expires_at, booking_status, checkout_mode)
                VALUES (?, 'private-renter', ?, ?, ?, 'PLN', 25000, now() + interval '10 minutes', ?, 'DEMO')
                """).params(id, unit, LocalDate.parse(start), LocalDate.parse(end), status).update();
        jdbc.sql("UPDATE unit_calendar SET hold_id = ? WHERE id = ?").params(id, block(unit, start, end)).update();
        return id;
    }

    private UUID block(UUID unit, String start, String end) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO unit_calendar (id, unit_id, check_in, check_out) VALUES (?, ?, ?, ?)")
                .params(id, unit, LocalDate.parse(start), LocalDate.parse(end)).update();
        return id;
    }

    private void expire(UUID claim) {
        jdbc.sql("UPDATE reservation_holds SET expires_at = now() - interval '1 minute' WHERE quote_id = ?")
                .param(claim).update();
    }
}
