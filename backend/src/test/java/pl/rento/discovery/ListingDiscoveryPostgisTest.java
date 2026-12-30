package pl.rento.discovery;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.testng.AbstractTransactionalTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testng.annotations.Test;

import pl.rento.testing.ListingFixture;
import pl.rento.inventory.StayAdmission;
import pl.rento.testing.PostgisIntegration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@PostgisIntegration
public class ListingDiscoveryPostgisTest extends AbstractTransactionalTestNGSpringContextTests {
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;

    @Test(groups = {"integration", "regression"})
    public void searchReturnsOnlyPublishedListingsInViewport() throws Exception {
        UUID studio = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        UUID draft = new ListingFixture("Warsaw draft", 21.02, 52.22, 25_000).insert(jdbc, "DRAFT");
        UUID outside = new ListingFixture("Krakow apartment", 19.94, 50.06, 25_000).insert(jdbc, "PUBLISHED");

        mvc.perform(warsawSearch())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.listings[*].id", hasItem(studio.toString())))
                .andExpect(jsonPath("$.listings[*].id", not(hasItem(draft.toString()))))
                .andExpect(jsonPath("$.listings[*].id", not(hasItem(outside.toString()))));
    }

    @Test(groups = {"integration", "regression"})
    public void dateSearchExcludesOverlapAndAllowsCheckInAtCheckout() throws Exception {
        UUID studio = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        LocalDate blockedFrom = LocalDate.of(2035, 6, 10);
        LocalDate blockedUntil = LocalDate.of(2035, 6, 13);
        jdbc.sql("INSERT INTO unit_calendar (id, unit_id, check_in, check_out) VALUES (?, ?, ?, ?)")
                .params(UUID.randomUUID(), studio, blockedFrom, blockedUntil).update();

        mvc.perform(warsawSearch().param("checkIn", "2035-06-12").param("checkOut", "2035-06-14"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.listings[*].id", not(hasItem(studio.toString()))));

        mvc.perform(warsawSearch().param("checkIn", "2035-06-13").param("checkOut", "2035-06-14"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.listings[*].id", hasItem(studio.toString())));
    }

    @Test(groups = {"integration", "regression"})
    public void searchRejectsReversedViewport() throws Exception {
        mvc.perform(get("/api/listings").param("west", "22").param("east", "20")
                        .param("south", "52").param("north", "53"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid viewport bounds"));
    }

    @Test(groups = {"integration", "regression"})
    public void dateSearchRequiresBothDates() throws Exception {
        mvc.perform(warsawSearch().param("checkIn", "2035-06-12"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Provide check-in and checkout in ascending order"));
    }

    @Test(groups = {"integration", "regression"})
    public void datedSearchExcludesUnpricedListings() throws Exception {
        UUID unpriced = ListingFixture.warsawStudio(null).insert(jdbc, "PUBLISHED");
        var today = StayAdmission.today();

        mvc.perform(warsawSearch()).andExpect(status().isOk())
                .andExpect(jsonPath("$.listings[*].id", hasItem(unpriced.toString())));
        mvc.perform(warsawSearch().param("checkIn", today.toString()).param("checkOut", today.plusDays(2).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.listings[*].id", not(hasItem(unpriced.toString()))));
    }

    @Test(groups = {"integration", "regression"})
    public void datedSearchRejectsPastArrivals() throws Exception {
        var today = StayAdmission.today();
        mvc.perform(warsawSearch().param("checkIn", today.minusDays(1).toString()).param("checkOut", today.plusDays(2).toString()))
                .andExpect(status().isBadRequest());
    }

    @Test(groups = {"integration", "regression"})
    public void stayEstimateReturnsNightsAndTotalInGrosz() throws Exception {
        UUID studio = ListingFixture.warsawStudio(25_001).insert(jdbc, "PUBLISHED");

        mvc.perform(get("/api/listings/{id}/stay-estimate", studio)
                        .param("checkIn", "2035-06-10").param("checkOut", "2035-06-13"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.currency").value("PLN"))
                .andExpect(jsonPath("$.nights").value(3))
                .andExpect(jsonPath("$.nightlyRateGrosz").value(25_001))
                .andExpect(jsonPath("$.totalGrosz").value(75_003));
    }

    @Test(groups = {"integration", "regression"})
    public void publishedListingWithoutRateHasNoEstimate() throws Exception {
        UUID studio = ListingFixture.warsawStudio(null).insert(jdbc, "PUBLISHED");

        mvc.perform(get("/api/listings/{id}", studio)).andExpect(status().isOk());
        mvc.perform(get("/api/listings/{id}/stay-estimate", studio)
                        .param("checkIn", "2035-06-10").param("checkOut", "2035-06-13"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value("Nightly rate unavailable"));
    }

    @Test(groups = {"integration", "regression"})
    public void searchIncludesViewportEdgeAndExcludesPointsJustOutside() throws Exception {
        UUID inside = new ListingFixture("Inside", 21.199999, 52.249, 25_000).insert(jdbc, "PUBLISHED");
        UUID edge = new ListingFixture("On the edge", 21.2, 52.249, 25_000).insert(jdbc, "PUBLISHED");
        UUID outside = new ListingFixture("Outside", 21.200001, 52.249, 25_000).insert(jdbc, "PUBLISHED");

        mvc.perform(warsawSearch())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.listings[*].id", hasItem(inside.toString())))
                .andExpect(jsonPath("$.listings[*].id", hasItem(edge.toString())))
                .andExpect(jsonPath("$.listings[*].id", not(hasItem(outside.toString()))));
    }

    @Test(groups = {"integration", "regression"})
    public void datedClustersCoverEveryEligibleListingAcrossPages() throws Exception {
        var studio = new ListingFixture("Dense dated studio", 21.301, 52.22, 25_001);
        Set<String> expected = seedDatedViewport(studio);
        var fullPage = readSearch(denseDatedSearch());
        assertThat(fullPage.path("listings").size()).isEqualTo(100);
        assertThat(fullPage.path("truncated").asBoolean()).isFalse();
        assertThat(fullPage.path("nextCursor").isNull()).isTrue();

        expected.add(studio.insert(jdbc, "PUBLISHED").toString());

        var first = readSearch(denseDatedSearch());
        assertThat(first.path("truncated").asBoolean()).isTrue();
        assertThat(first.path("total").asLong()).isEqualTo(101);
        assertThat(first.path("features").size()).isEqualTo(1);
        assertThat(first.at("/features/0/count").asLong()).isEqualTo(101);
        assertThat(first.at("/listings/0/price/totalGrosz").asLong()).isEqualTo(50_002);
        assertThat(first.path("listings").size()).isEqualTo(100);

        String cursor = first.path("nextCursor").asString();
        var last = readSearch(denseDatedSearch().param("cursor", cursor));
        assertThat(last.path("listings").size()).isEqualTo(1);
        assertThat(last.path("truncated").asBoolean()).isFalse();
        assertThat(last.path("nextCursor").isNull()).isTrue();
        Set<String> seen = new HashSet<>();
        first.path("listings").forEach(card -> assertThat(seen.add(card.path("id").asString())).isTrue());
        last.path("listings").forEach(card -> assertThat(seen.add(card.path("id").asString())).isTrue());
        assertThat(seen).containsExactlyInAnyOrderElementsOf(expected);

        mvc.perform(denseDatedSearch().param("cursor", cursor).param("zoom", "10"))
                .andExpect(status().isBadRequest());
    }

    @Test(groups = {"integration", "regression"})
    public void minimumCapacityExcludesSmallAndUnknownHomesOnlyWhenRequested() throws Exception {
        new ListingFixture("Unknown capacity", 21.301, 52.22, null).insert(jdbc, "PUBLISHED");
        home(3, 20_000);
        UUID match = home(4, 30_000);

        assertThat(readSearch(denseSearch()).path("total").asLong()).isEqualTo(3);
        var result = readSearch(denseSearch().param("minGuests", "4"));
        assertThat(result.at("/listings/0/maxGuests").asInt()).isEqualTo(4);
        assertThat(result.path("features").size()).isOne();
        assertThat(result.at("/features/0/id").asString()).isEqualTo(match.toString());
    }

    @Test(groups = {"integration", "regression"})
    public void datedSearchMatchesTheEstimateAndFiltersTheMixedStayTotal() throws Exception {
        var start = LocalDate.of(2035, 6, 10);
        UUID id = home(4, 25_000);
        ListingFixture.overrideRate(jdbc, id, start.plusDays(1), start.plusDays(4), 35_000);
        var card = readSearch(filteredStay("4", "60000")).at("/listings/0/price");
        var estimate = mvc.perform(get("/api/listings/{id}/stay-estimate", id)
                        .param("checkIn", "2035-06-10").param("checkOut", "2035-06-12"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(card).isEqualTo(JsonMapper.shared().readTree(estimate));
        assertThat(card.path("totalGrosz").asLong()).isEqualTo(60_000);
        assertThat(card.path("nightlyRateGrosz").isNull()).isTrue();
        assertThat(readSearch(filteredStay("4", "59999")).path("total").asLong()).isZero();
    }

    @Test(groups = {"integration", "regression"})
    public void mergesAdjacentEqualRatesAndRestoresBaseDuringGaps() throws Exception {
        var start = LocalDate.of(2035, 6, 10);
        UUID id = home(4, 25_000);
        ListingFixture.overrideRate(jdbc, id, start.minusDays(1), start.plusDays(1), 30_000);
        ListingFixture.overrideRate(jdbc, id, start.plusDays(1), start.plusDays(2), 30_000);
        ListingFixture.overrideRate(jdbc, id, start.plusDays(3), start.plusDays(4), 31_000);
        mvc.perform(get("/api/listings/{id}/stay-estimate", id)
                        .param("checkIn", "2035-06-10").param("checkOut", "2035-06-15"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalGrosz").value(141_000))
                .andExpect(jsonPath("$.breakdown.length()").value(4))
                .andExpect(jsonPath("$.breakdown[0].nights").value(2))
                .andExpect(jsonPath("$.breakdown[1].nightlyRateGrosz").value(25_000));
    }

    @Test(groups = {"integration", "regression"})
    public void budgetAndCapacityApplyBeforeClusteringAndPagination() throws Exception {
        for (int i = 0; i < 101; i++) home(4, 30_000);
        home(3, 25_000);
        home(5, 30_001);
        var first = readSearch(filteredStay("4", "60000"));
        assertThat(first.path("total").asLong()).isEqualTo(101);
        assertThat(first.at("/features/0/count").asLong()).isEqualTo(101);
        assertThat(first.at("/listings/0/price/totalGrosz").asLong()).isEqualTo(60_000);
        String cursor = first.path("nextCursor").asString();
        var last = readSearch(filteredStay("4", "60000").param("cursor", cursor));
        assertThat(last.path("listings").size()).isOne();
        assertThat(last.at("/listings/0/maxGuests").asInt()).isEqualTo(4);
        assertThat(readSearch(filteredStay("4", "59999")).path("total").asLong()).isZero();
        mvc.perform(filteredStay("3", "60000").param("cursor", cursor)).andExpect(status().isBadRequest());
        mvc.perform(filteredStay("4", "60001").param("cursor", cursor)).andExpect(status().isBadRequest());
    }

    @Test(groups = {"integration", "regression"})
    public void rejectsInvalidCriteriaAndUndatedBudgets() throws Exception {
        mvc.perform(denseSearch().param("minGuests", "0")).andExpect(status().isBadRequest());
        mvc.perform(denseSearch().param("maxTotalGrosz", "60000")).andExpect(status().isBadRequest());
        mvc.perform(filteredStay("4", "-1")).andExpect(status().isBadRequest());
        mvc.perform(filteredStay("4", "9007199254740992")).andExpect(status().isBadRequest());
    }

    @Test(groups = {"integration", "regression"})
    public void coverIsTheFirstActivePhotoOfTheMatchingListing() throws Exception {
        UUID listing = home(4, 30_000);
        UUID first = photo(listing);
        UUID next = photo(listing);
        assertThat(readSearch(denseSearch()).at("/listings/0/coverPhoto/id").asString()).isEqualTo(first.toString());
        jdbc.sql("UPDATE listing_photos SET image_bytes = NULL WHERE id = ?").param(first).update();
        var cover = readSearch(denseSearch()).at("/listings/0/coverPhoto");
        assertThat(cover.path("id").asString()).isEqualTo(next.toString());
        assertThat(cover.propertyNames()).containsExactlyInAnyOrder("id", "width", "height");
    }

    private UUID home(int guests, int rate) {
        UUID id = new ListingFixture("Group stay", 21.301, 52.22, rate).insert(jdbc, "PUBLISHED");
        jdbc.sql("UPDATE listings SET max_guests = ? WHERE id = ?").params(guests, id).update();
        return id;
    }

    private UUID photo(UUID listing) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO listing_photos (listing_id, id, source_digest, width, height, image_bytes)
                VALUES (?, ?, ?, 640, 480, ?)
                """).params(listing, id, new byte[32], new byte[]{1}).update();
        return id;
    }

    private MockHttpServletRequestBuilder filteredStay(String guests, String total) {
        return denseDatedSearch().param("minGuests", guests).param("maxTotalGrosz", total);
    }

    private Set<String> seedDatedViewport(ListingFixture studio) throws Exception {
        assertThat(readSearch(denseDatedSearch()).path("total").asLong()).isZero();

        var expected = new HashSet<String>();
        for (int i = 0; i < 100; i++) {
            expected.add(studio.insert(jdbc, "PUBLISHED").toString());
        }
        studio.insert(jdbc, "DRAFT");
        new ListingFixture("No rate", 21.301, 52.22, null).insert(jdbc, "PUBLISHED");
        UUID blocked = studio.insert(jdbc, "PUBLISHED");
        jdbc.sql("""
                INSERT INTO unit_calendar (id, unit_id, check_in, check_out)
                VALUES (?, ?, '2035-06-10', '2035-06-12')
                """).params(UUID.randomUUID(), blocked).update();
        return expected;
    }

    private JsonNode readSearch(MockHttpServletRequestBuilder request) throws Exception {
        var json = mvc.perform(request).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString();
        return JsonMapper.shared().readTree(json);
    }

    private MockHttpServletRequestBuilder denseSearch() {
        return get("/api/listings").param("west", "21.30").param("east", "21.31")
                .param("south", "52.21").param("north", "52.23");
    }

    private MockHttpServletRequestBuilder denseDatedSearch() {
        return denseSearch().param("checkIn", "2035-06-10").param("checkOut", "2035-06-12");
    }

    private MockHttpServletRequestBuilder warsawSearch() {
        return get("/api/listings").param("west", "20.9").param("east", "21.2")
                .param("south", "52.1").param("north", "52.4");
    }
}
