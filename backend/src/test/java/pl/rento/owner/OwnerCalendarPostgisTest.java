package pl.rento.owner;

import java.util.UUID;

import com.jayway.jsonpath.JsonPath;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.testng.AbstractTransactionalTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testng.annotations.Test;

import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@PostgisIntegration
public class OwnerCalendarPostgisTest extends AbstractTransactionalTestNGSpringContextTests {
    private static final String OWNER = "test-owner";
    private static final String BLOCKS = "/api/owner/listings/{id}/blocks";

    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;

    @Test(groups = {"integration", "regression"})
    public void removingBlockMakesStayAvailableAgain() throws Exception {
        UUID listingId = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        String created = addBlock(listingId, "2035-06-10", "2035-06-13")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String blockId = JsonPath.read(created, "$.id");

        mvc.perform(get(BLOCKS, listingId).with(user(OWNER).roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(blockId))
                .andExpect(jsonPath("$[0].checkOut").value("2035-06-13"));
        var estimate = get("/api/listings/{id}/stay-estimate", listingId)
                .param("checkIn", "2035-06-11").param("checkOut", "2035-06-12");
        mvc.perform(estimate).andExpect(status().isConflict());

        mvc.perform(delete(BLOCKS + "/{blockId}", listingId, blockId).with(user(OWNER).roles("OWNER")).with(csrf()))
                .andExpect(status().isNoContent());

        mvc.perform(get(BLOCKS, listingId).with(user(OWNER).roles("OWNER")))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(estimate).andExpect(status().isOk()).andExpect(jsonPath("$.totalGrosz").value(25_000));
    }

    @Test(groups = {"integration", "regression"})
    public void ownerCanBlockAdjacentDatesButCannotBlockOverlappingDates() throws Exception {
        UUID listingId = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        addBlock(listingId, "2035-06-10", "2035-06-13").andExpect(status().isCreated());

        addBlock(listingId, "2035-06-12", "2035-06-15")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Dates overlap an existing block"));

        addBlock(listingId, "2035-06-13", "2035-06-15").andExpect(status().isCreated());
    }

    @Test(groups = {"integration", "regression"})
    public void anotherOwnerCannotRemoveCalendarBlock() throws Exception {
        UUID listingId = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        String created = addBlock(listingId, "2035-06-10", "2035-06-13")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String blockId = JsonPath.read(created, "$.id");

        mvc.perform(delete(BLOCKS + "/{blockId}", listingId, blockId)
                        .with(user("other-owner").roles("OWNER")).with(csrf()))
                .andExpect(status().isNotFound());

        mvc.perform(get(BLOCKS, listingId).with(user(OWNER).roles("OWNER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(blockId));
    }

    private ResultActions addBlock(UUID listingId, String checkIn, String checkOut) throws Exception {
        return mvc.perform(post(BLOCKS, listingId).with(user(OWNER).roles("OWNER")).with(csrf())
                .contentType(APPLICATION_JSON).content("""
                        {"checkIn":"%s","checkOut":"%s"}
                        """.formatted(checkIn, checkOut)));
    }
}
