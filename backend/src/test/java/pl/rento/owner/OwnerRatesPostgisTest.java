package pl.rento.owner;

import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.testng.AbstractTransactionalTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@PostgisIntegration
public class OwnerRatesPostgisTest extends AbstractTransactionalTestNGSpringContextTests {
    private static final String RATES = "/api/owner/listings/{id}/rates";
    private static final String RATE = RATES + "/{rateId}";
    @Autowired MockMvc mvc;
    @Autowired EntityManager entities;
    @Autowired JdbcClient jdbc;
    private UUID listing;
    private UUID rate;

    @BeforeMethod(alwaysRun = true)
    public void listing() {
        listing = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        rate = UUID.randomUUID();
    }

    @Test(groups = {"integration", "regression"})
    public void replacesOneRateWithoutLeavingABasePriceGapAndAllowsAdjacentNights() throws Exception {
        save(rate, 10, 12, "350", 0);
        save(rate, 10, 13, "325.01", 1);
        save(UUID.randomUUID(), 13, 14, "300", 2);
        read().andExpect(jsonPath("$.revision").value(3))
                .andExpect(jsonPath("$.rates.length()").value(2))
                .andExpect(jsonPath("$.rates[0].nightlyRateGrosz").value(32_501));
        remove(3).andExpect(status().isNoContent());
        entities.flush();
        read().andExpect(jsonPath("$.revision").value(4))
                .andExpect(jsonPath("$.rates.length()").value(1));
    }

    @Test(groups = {"integration", "regression"})
    public void rejectsOverlapAtTheDatabaseBoundary() throws Exception {
        save(rate, 10, 12, "350", 0);
        mvc.perform(change(UUID.randomUUID(), 11, 14, "300", 1).with(csrf()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.detail").value("These nights already have a rate"));
    }

    @Test(groups = {"integration", "regression"})
    public void rejectsRemovalFromAnOlderPriceList() throws Exception {
        save(rate, 10, 12, "350", 0);
        remove(0).andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://github.com/ByalykT01/rento#listing-changed"));
        read().andExpect(jsonPath("$.rates.length()").value(1));
    }

    @Test(groups = {"integration", "regression"})
    public void aRateIdCannotMoveBetweenListings() throws Exception {
        save(rate, 10, 12, "350", 0);
        listing = ListingFixture.warsawStudio(20_000).insert(jdbc, "PUBLISHED");

        mvc.perform(change(rate, 10, 12, "275", 0).with(csrf())).andExpect(status().isNotFound());
        read().andExpect(jsonPath("$.rates").isEmpty());
    }

    @Test(groups = {"integration", "regression"})
    public void anOverrideCannotEnableAnUnpricedListing() throws Exception {
        jdbc.sql("UPDATE listing_units SET nightly_rate_grosz = NULL WHERE listing_id = ?")
                .param(listing).update();
        mvc.perform(change(rate, 10, 12, "275", 0).with(csrf())).andExpect(status().isConflict());
    }

    @Test(groups = {"integration", "regression"})
    public void protectsChangesAndRejectsFractionalGrosz() throws Exception {
        mvc.perform(get(RATES, listing).with(user("other").roles("OWNER"))).andExpect(status().isNotFound());
        mvc.perform(change(rate, 10, 12, "350", 0)).andExpect(status().isForbidden());
        mvc.perform(change(rate, 10, 12, "350", 0).with(user("other").roles("OWNER")).with(csrf()))
                .andExpect(status().isNotFound());
        mvc.perform(change(rate, 10, 12, "350.001", 0).with(csrf())).andExpect(status().isBadRequest());
        mvc.perform(change(rate, 10, 10, "350", 0).with(csrf())).andExpect(status().isBadRequest());
    }

    private ResultActions read() throws Exception {
        return mvc.perform(get(RATES, listing).with(user("test-owner").roles("OWNER"))).andExpect(status().isOk());
    }

    private ResultActions remove(long revision) throws Exception {
        return mvc.perform(delete(RATE, listing, rate).param("expectedRevision", String.valueOf(revision))
                .with(user("test-owner").roles("OWNER")).with(csrf()));
    }

    private void save(UUID id, int start, int end, String amount, long revision) throws Exception {
        mvc.perform(change(id, start, end, amount, revision).with(csrf())).andExpect(status().isNoContent());
        entities.flush();
    }

    private MockHttpServletRequestBuilder change(UUID id, int start, int end, String amount, long revision) {
        return put(RATE, listing, id).with(user("test-owner").roles("OWNER")).contentType(APPLICATION_JSON).content("""
                {"startsOn":"2035-06-%d","endsOn":"2035-06-%d","nightlyRatePln":%s,"expectedRevision":%d}
                """.formatted(start, end, amount, revision));
    }
}
