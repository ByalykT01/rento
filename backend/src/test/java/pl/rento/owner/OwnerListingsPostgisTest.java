package pl.rento.owner;

import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.testng.AbstractTransactionalTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testng.annotations.Test;

import pl.rento.testing.PostgisIntegration;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@PostgisIntegration
public class OwnerListingsPostgisTest extends AbstractTransactionalTestNGSpringContextTests {
    private static final String OWNER = "test-owner";
    private static final String DRAFT = """
            {"title":"Old Town studio","description":"Near the square","maxGuests":2,
             "longitude":21.013,"latitude":52.249,"nightlyRatePln":250.25}
            """;

    @Autowired MockMvc mvc;
    @Autowired EntityManager entities;
    @Autowired JdbcClient jdbc;

    @Test(groups = {"integration", "regression"})
    public void draftCannotChangePrivateLocationWhileHeld() throws Exception {
        UUID listingId = createDraft(DRAFT);
        UUID hold = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO reservation_holds (quote_id, renter, unit_id, check_in, check_out, currency,
                    nightly_rate_grosz, expires_at, checkout_mode)
                VALUES (?, 'test-renter', ?, current_date + 7, current_date + 9, 'PLN',
                    25000, statement_timestamp() + interval '10 minutes', 'DEMO')
                """).params(hold, listingId).update();
        jdbc.sql("""
                INSERT INTO unit_calendar (id, unit_id, check_in, check_out, hold_id)
                SELECT ?, unit_id, check_in, check_out, quote_id FROM reservation_holds WHERE quote_id = ?
                """).params(UUID.randomUUID(), hold).update();

        mvc.perform(put("/api/owner/listings/{id}", listingId).with(user(OWNER).roles("OWNER")).with(csrf())
                        .contentType(APPLICATION_JSON).content("""
                                {"title":"Studio","privateLocation":{"address":"Fictional 2","longitude":21,"latitude":52}}
                                """))
                .andExpect(status().isConflict());
    }

    @Test(groups = {"integration", "regression"})
    public void publicDetailsFollowPublicationState() throws Exception {
        UUID listingId = createDraft(DRAFT);
        mvc.perform(get("/api/listings/{id}", listingId)).andExpect(status().isNotFound());

        changePublication(listingId, true).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));
        entities.flush();
        mvc.perform(get("/api/listings/{id}", listingId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Old Town studio"))
                .andExpect(jsonPath("$.description").value("Near the square"))
                .andExpect(jsonPath("$.maxGuests").value(2));

        changePublication(listingId, false).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"));
        entities.flush();
        mvc.perform(get("/api/listings/{id}", listingId)).andExpect(status().isNotFound());
    }

    @Test(groups = {"integration", "regression"})
    public void publicationRequiresPublicLocation() throws Exception {
        UUID listingId = createDraft("""
                {"title":"Studio without a location"}
                """);

        changePublication(listingId, true)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("A public location is required to publish"));
    }

    @Test(groups = {"integration", "regression"})
    public void ownerCanEditDraftButCannotEditPublishedListing() throws Exception {
        UUID listingId = createDraft(DRAFT);
        String updatedDraft = """
                {"title":"Renamed studio","longitude":21.013,"latitude":52.249,"nightlyRatePln":275.75}
                """;

        mvc.perform(put("/api/owner/listings/{id}", listingId).with(user(OWNER).roles("OWNER")).with(csrf())
                        .contentType(APPLICATION_JSON).content(updatedDraft))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Renamed studio"))
                .andExpect(jsonPath("$.nightlyRatePln").value(275.75));
        changePublication(listingId, true).andExpect(status().isOk());
        entities.flush();

        mvc.perform(put("/api/owner/listings/{id}", listingId).with(user(OWNER).roles("OWNER")).with(csrf())
                        .contentType(APPLICATION_JSON).content(DRAFT))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/listings/{id}", listingId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Renamed studio"));
    }

    @Test(groups = {"integration", "regression"})
    public void ownerListingIndexIsScopedToCurrentOwner() throws Exception {
        UUID listingId = createDraft(DRAFT);

        mvc.perform(get("/api/owner/listings").with(user(OWNER).roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem(listingId.toString())));
        mvc.perform(get("/api/owner/listings").with(user("other-owner").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", not(hasItem(listingId.toString()))));
    }

    @Test(groups = {"integration", "regression"})
    public void unrelatedOwnerCannotChangePublication() throws Exception {
        UUID listingId = createDraft(DRAFT);

        mvc.perform(put("/api/owner/listings/{id}/publication", listingId)
                        .with(user("other-owner").roles("OWNER")).with(csrf())
                        .contentType(APPLICATION_JSON).content("""
                                {"published":true}
                                """))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/listings/{id}", listingId)).andExpect(status().isNotFound());

        changePublication(listingId, true).andExpect(status().isOk());
        entities.flush();
        mvc.perform(put("/api/owner/listings/{id}/publication", listingId)
                        .with(user("other-owner").roles("OWNER")).with(csrf())
                        .contentType(APPLICATION_JSON).content("""
                                {"published":false}
                                """))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/listings/{id}", listingId)).andExpect(status().isOk());
    }

    private UUID createDraft(String payload) throws Exception {
        String response = mvc.perform(post("/api/owner/listings").with(user(OWNER).roles("OWNER")).with(csrf())
                        .contentType(APPLICATION_JSON).content(payload))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn().getResponse().getContentAsString();
        entities.flush();
        return UUID.fromString(JsonPath.read(response, "$.id"));
    }

    private ResultActions changePublication(UUID listingId, boolean published) throws Exception {
        return mvc.perform(put("/api/owner/listings/{id}/publication", listingId)
                .with(user(OWNER).roles("OWNER")).with(csrf()).contentType(APPLICATION_JSON)
                .content("""
                        {"published":%s}
                        """.formatted(published)));
    }
}
