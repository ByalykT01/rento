package pl.rento.booking;

import java.security.Principal;
import java.time.LocalDate;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.testng.AbstractTransactionalTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import pl.rento.inventory.StayDates;
import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@PostgisIntegration
public class QuotesAndHoldsPostgisTest extends AbstractTransactionalTestNGSpringContextTests {
    private static final String RENTER = "test-renter";
    private static final String OTHER_RENTER = "other-renter";
    private static final String HOLD_ENDPOINT = "/api/renter/holds/{quoteId}";
    private static final StayDates STAY = new StayDates(LocalDate.of(2035, 6, 10), LocalDate.of(2035, 6, 12));

    @Autowired JdbcClient jdbc;
    @Autowired StayQuotes quotes;
    @Autowired HoldService holds;
    @Autowired MockMvc mvc;

    private UUID listingId;
    private UUID quoteId;

    @BeforeMethod(alwaysRun = true)
    public void issueQuote() {
        listingId = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        quoteId = quotes.issue(listingId, STAY).id();
    }

    @Test(groups = {"integration", "regression"})
    public void pastArrivalCannotBeQuotedOrHeld() throws Exception {
        mvc.perform(post("/api/listings/{id}/stay-quotes", listingId)
                        .contentType(APPLICATION_JSON).content("""
                                {"checkIn":"2020-01-01","checkOut":"2020-01-03"}
                                """))
                .andExpect(status().isBadRequest());
        jdbc.sql("""
                UPDATE stay_quotes SET check_in = DATE '2020-01-01', check_out = DATE '2020-01-03'
                WHERE id = ?
                """).param(quoteId).update();
        holdAs(RENTER, quoteId)
                .andExpect(status().isGone());
    }

    @Test(groups = {"integration", "regression"})
    public void equalTotalWithDifferentNightlyTermsStillRequiresFreshApproval() throws Exception {
        ListingFixture.overrideRate(jdbc, listingId, STAY.checkIn(), STAY.checkIn().plusDays(1), 20_000);
        ListingFixture.overrideRate(jdbc, listingId, STAY.checkIn().plusDays(1), STAY.checkOut(), 30_000);
        holdAs(RENTER, quoteId).andExpect(status().isPreconditionFailed());
        var current = quotes.issue(listingId, STAY);
        assertThat(current.price().totalGrosz()).isEqualTo(50_000);
        assertThat(current.price().nightlyRateGrosz()).isNull();
        assertThat(current.price().breakdown()).hasSize(2);
        holdAs(RENTER, current.id()).andExpect(status().isOk());
    }

    @Test(groups = {"integration", "regression"})
    public void rateChangeLeavesOriginalQuoteIntactAndRejectsItsHold() throws Exception {
        jdbc.sql("UPDATE listing_units SET nightly_rate_grosz = 30000 WHERE listing_id = ?")
                .param(listingId).update();

        mvc.perform(get("/api/stay-quotes/{id}", quoteId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.price.totalGrosz").value(50_000));
        holdAs(RENTER, quoteId)
                .andExpect(status().isPreconditionFailed())
                .andExpect(content().contentTypeCompatibleWith(APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://github.com/ByalykT01/rento#price-changed"));
        assertThat(holds.active(() -> RENTER)).extracting(HoldService.Hold::quoteId).doesNotContain(quoteId);

        var currentQuote = quotes.issue(listingId, STAY);
        holdAs(RENTER, currentQuote.id())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalGrosz").value(60_000));
    }

    @Test(groups = {"integration", "regression"})
    public void visitorCanRequestQuote() throws Exception {
        mvc.perform(post("/api/listings/{id}/stay-quotes", listingId).contentType(APPLICATION_JSON).content("""
                        {"checkIn":"2035-06-10","checkOut":"2035-06-12"}
                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.listingId").value(listingId.toString()))
                .andExpect(jsonPath("$.price.totalGrosz").value(50_000));
    }

    @Test(groups = {"integration", "regression"})
    public void acceptingHoldRequiresCsrfToken() throws Exception {
        var renterAccount = user(RENTER).roles("RENTER");

        mvc.perform(put(HOLD_ENDPOINT, quoteId).with(renterAccount))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403));
        assertThat(holds.active(() -> RENTER)).extracting(HoldService.Hold::quoteId).doesNotContain(quoteId);

        mvc.perform(put(HOLD_ENDPOINT, quoteId).with(renterAccount).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quoteId").value(quoteId.toString()));
    }

    @Test(groups = {"integration", "regression"})
    public void expiredQuoteCannotBeRetrievedOrHeld() throws Exception {
        jdbc.sql("UPDATE stay_quotes SET expires_at = statement_timestamp() WHERE id = ?").param(quoteId).update();

        mvc.perform(get("/api/stay-quotes/{id}", quoteId)).andExpect(status().isNotFound());
        holdAs(RENTER, quoteId)
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.detail").value("Request a fresh quote"));
    }

    @Test(groups = {"integration", "regression"})
    public void activeHoldPreventsAnotherRenterHoldingSameDates() throws Exception {
        var competingQuote = quotes.issue(listingId, STAY);
        holds.accept(() -> RENTER, quoteId);

        holdAs(OTHER_RENTER, competingQuote.id())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Stay dates are unavailable"));
        assertThat(holds.active(() -> RENTER)).extracting(HoldService.Hold::quoteId).contains(quoteId);
    }

    @Test(groups = {"integration", "regression"})
    public void expiredHoldMakesDatesAvailableAgain() {
        holds.accept(() -> RENTER, quoteId);
        jdbc.sql("UPDATE reservation_holds SET expires_at = statement_timestamp() WHERE quote_id = ?")
                .param(quoteId).update();

        var nextQuote = quotes.issue(listingId, STAY);
        var nextHold = holds.accept(() -> OTHER_RENTER, nextQuote.id());

        assertThat(holds.active(() -> RENTER)).extracting(HoldService.Hold::quoteId).doesNotContain(quoteId);
        assertThat(nextHold.quoteId()).isEqualTo(nextQuote.id());
        assertThat(nextHold.checkIn()).isEqualTo(STAY.checkIn());
        assertThat(nextHold.checkOut()).isEqualTo(STAY.checkOut());
    }

    @Test(groups = {"integration", "regression"})
    public void acceptingSameQuoteAgainReturnsExistingHold() {
        Principal renter = () -> RENTER;
        var firstHold = holds.accept(renter, quoteId);

        var repeatedHold = holds.accept(renter, quoteId);

        assertThat(repeatedHold).isEqualTo(firstHold);
        assertThat(holds.active(renter)).filteredOn(hold -> hold.quoteId().equals(quoteId)).hasSize(1);
    }

    @Test(groups = {"integration", "regression"})
    public void quoteCannotClaimInventoryAfterListingIsUnpublished() throws Exception {
        jdbc.sql("UPDATE listings SET status = 'DRAFT' WHERE id = ?").param(listingId).update();

        holdAs(RENTER, quoteId)
                .andExpect(status().isNotFound());

        assertThat(holds.active(() -> RENTER)).extracting(HoldService.Hold::quoteId).doesNotContain(quoteId);
        assertThat(jdbc.sql("SELECT count(*) FROM unit_calendar WHERE unit_id = ?")
                .param(listingId).query(Long.class).single()).isZero();
    }

    private ResultActions holdAs(String renter, UUID quote) throws Exception {
        return mvc.perform(put(HOLD_ENDPOINT, quote).with(user(renter).roles("RENTER")).with(csrf()));
    }
}
