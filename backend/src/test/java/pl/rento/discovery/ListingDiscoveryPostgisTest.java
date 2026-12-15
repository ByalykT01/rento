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
    public void datedSearchNeedsAPriceAndRejectsPastArrivals() throws Exception {
        UUID unpriced = ListingFixture.warsawStudio(null).insert(jdbc, "PUBLISHED");
        var today = StayAdmission.today();

        mvc.perform(warsawSearch()).andExpect(status().isOk())
                .andExpect(jsonPath("$.listings[*].id", hasItem(unpriced.toString())));
        mvc.perform(warsawSearch().param("checkIn", today.toString()).param("checkOut", today.plusDays(2).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.listings[*].id", not(hasItem(unpriced.toString()))));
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
    public void denseViewportSignalsTruncationOnlyAboveTheResultLimit() throws Exception {
        var fixture = new ListingFixture("Dense viewport studio", 21.05, 52.26, 25_000);
        // Keep the viewport clear of the demo listings seeded before CI runs.
        var search = get("/api/listings").param("west", "21.049").param("east", "21.051")
                .param("south", "52.259").param("north", "52.261");
        for (int i = 0; i < 100; i++) {
            fixture.insert(jdbc, "PUBLISHED");
        }

        mvc.perform(search)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.listings.length()").value(100))
                .andExpect(jsonPath("$.truncated").value(false));

        fixture.insert(jdbc, "PUBLISHED");
        mvc.perform(search)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.listings.length()").value(100))
                .andExpect(jsonPath("$.truncated").value(true));
    }

    @Test(groups = {"integration", "regression"})
    public void datedClustersCoverEveryEligibleListingAcrossPages() throws Exception {
        var studio = new ListingFixture("Dense dated studio", 21.301, 52.22, 25_001);
        assertThat(readSearch(denseDatedSearch()).path("total").asLong()).isZero();

        var expected = new HashSet<String>();
        for (int i = 0; i < 101; i++) {
            expected.add(studio.insert(jdbc, "PUBLISHED").toString());
        }
        studio.insert(jdbc, "DRAFT");
        new ListingFixture("No rate", 21.301, 52.22, null).insert(jdbc, "PUBLISHED");
        UUID blocked = studio.insert(jdbc, "PUBLISHED");
        jdbc.sql("""
                INSERT INTO unit_calendar (id, unit_id, check_in, check_out)
                VALUES (?, ?, '2035-06-10', '2035-06-12')
                """).params(UUID.randomUUID(), blocked).update();

        var first = readSearch(denseDatedSearch());
        assertThat(first.path("total").asLong()).isEqualTo(101);
        assertThat(first.path("features").size()).isEqualTo(1);
        assertThat(first.at("/features/0/count").asLong()).isEqualTo(101);
        assertThat(first.at("/listings/0/price/totalGrosz").asLong()).isEqualTo(50_002);
        assertThat(first.path("listings").size()).isEqualTo(100);

        String cursor = first.path("nextCursor").asString();
        var last = readSearch(denseDatedSearch().param("cursor", cursor));
        assertThat(last.path("listings").size()).isEqualTo(1);
        assertThat(last.path("nextCursor").isNull()).isTrue();
        Set<String> seen = new HashSet<>();
        first.path("listings").forEach(card -> assertThat(seen.add(card.path("id").asString())).isTrue());
        last.path("listings").forEach(card -> assertThat(seen.add(card.path("id").asString())).isTrue());
        assertThat(seen).containsExactlyInAnyOrderElementsOf(expected);

        mvc.perform(denseDatedSearch().param("cursor", cursor).param("zoom", "10"))
                .andExpect(status().isBadRequest());
    }

    private JsonNode readSearch(MockHttpServletRequestBuilder request) throws Exception {
        var json = mvc.perform(request).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString();
        return JsonMapper.shared().readTree(json);
    }

    private MockHttpServletRequestBuilder denseDatedSearch() {
        return get("/api/listings").param("west", "21.30").param("east", "21.31")
                .param("south", "52.21").param("north", "52.23")
                .param("checkIn", "2035-06-10").param("checkOut", "2035-06-12");
    }

    private MockHttpServletRequestBuilder warsawSearch() {
        return get("/api/listings").param("west", "20.9").param("east", "21.2")
                .param("south", "52.1").param("north", "52.4");
    }
}
