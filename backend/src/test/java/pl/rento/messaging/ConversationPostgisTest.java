package pl.rento.messaging;

import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.testng.AbstractTransactionalTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testng.annotations.Test;
import pl.rento.testing.ListingFixture;
import pl.rento.testing.PostgisIntegration;
import tools.jackson.databind.json.JsonMapper;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.TEXT_EVENT_STREAM;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@PostgisIntegration
public class ConversationPostgisTest extends AbstractTransactionalTestNGSpringContextTests {
    private static final String OPEN = "/api/renter/conversations/{id}";
    private static final String INBOX = "/api/conversations";
    private static final String HISTORY = "/api/conversations/{id}/messages";
    private static final String SEND = HISTORY + "/{clientMessageId}";
    private static final String RENTER = "test-renter";
    private static final String OWNER = "test-owner";

    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;
    @Autowired EntityManager entities;

    @Test(groups = {"integration", "regression"})
    public void reopeningListingReturnsExistingConversation() throws Exception {
        UUID listing = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        String conversation = open(listing);
        mvc.perform(put(OPEN, listing).with(user(RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(conversation));
    }

    @Test(groups = {"integration", "regression"})
    public void messageRetriesReturnOriginalAcknowledgementAndRejectChangedText() throws Exception {
        String conversation = openConversation();
        UUID sendId = UUID.randomUUID();

        String acknowledgement = mvc.perform(message(conversation, sendId, "Is parking available?")
                        .with(user(RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sequence").value(1))
                .andExpect(jsonPath("$.own").value(true)).andReturn().getResponse().getContentAsString();
        mvc.perform(message(conversation, sendId, "Is parking available?")
                        .with(user(RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isOk()).andExpect(content().json(acknowledgement));
        mvc.perform(message(conversation, sendId, "Changed text")
                        .with(user(RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isConflict());

        mvc.perform(get(HISTORY, conversation).with(user(OWNER).roles("OWNER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].body").value("Is parking available?"))
                .andExpect(jsonPath("$[0].own").value(false));
    }

    @Test(groups = {"integration", "regression"})
    public void reconnectingRenterReadsOnlyTheOwnerReply() throws Exception {
        String conversation = openConversation();
        UUID sendId = UUID.randomUUID();

        mvc.perform(message(conversation, sendId, "Is parking available?")
                        .with(user(RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(get(INBOX).with(user(OWNER).roles("OWNER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.conversations[0].id").value(conversation))
                .andExpect(jsonPath("$.session.csrfToken").isNotEmpty());
        mvc.perform(message(conversation, sendId, "Yes, on site.").with(user(OWNER).roles("OWNER")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sequence").value(2));

        mvc.perform(get(HISTORY, conversation).param("after", "1").with(user(RENTER).roles("RENTER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].sequence").value(2))
                .andExpect(jsonPath("$[0].body").value("Yes, on site."));
    }

    @Test(groups = {"integration", "regression"})
    public void historyPagesBackwardAndCatchesUpForward() throws Exception {
        String conversation = openConversation();
        UUID id = UUID.fromString(conversation);
        seedMessages(id, 53);

        mvc.perform(get(HISTORY, id).param("before", "0").with(user(OWNER).roles("OWNER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(50))
                .andExpect(jsonPath("$[0].sequence").value(4))
                .andExpect(jsonPath("$[49].sequence").value(53));
        mvc.perform(get(HISTORY, id).with(user(OWNER).roles("OWNER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].sequence").value(1));
        mvc.perform(message(conversation, UUID.randomUUID(), "New message").with(user(RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sequence").value(54));
        mvc.perform(get(HISTORY, id).param("before", "4").with(user(OWNER).roles("OWNER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].sequence").value(1))
                .andExpect(jsonPath("$[2].sequence").value(3));
        mvc.perform(get(HISTORY, id).param("after", "53").with(user(OWNER).roles("OWNER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].sequence").value(54));
    }

    @Test(groups = {"integration", "regression"})
    public void historyRejectsConflictingOrNegativeCursors() throws Exception {
        String conversation = openConversation();
        mvc.perform(get(HISTORY, conversation).param("after", "0").param("before", "0").with(user(OWNER).roles("OWNER")))
                .andExpect(status().isBadRequest());
        mvc.perform(get(HISTORY, conversation).param("before", "-1").with(user(OWNER).roles("OWNER")))
                .andExpect(status().isBadRequest());
    }

    @Test(groups = {"integration", "regression"})
    public void nonParticipantsCannotReadOrReply() throws Exception {
        String conversation = openConversation();
        UUID messageId = UUID.randomUUID();

        mvc.perform(get(INBOX)).andExpect(status().isUnauthorized());
        mvc.perform(get(HISTORY, conversation)).andExpect(status().isUnauthorized());
        mvc.perform(get(INBOX).with(user("other-owner").roles("OWNER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.conversations").isEmpty());
        mvc.perform(get(HISTORY, conversation).with(user("other-renter").roles("RENTER")))
                .andExpect(status().isNotFound());
        mvc.perform(get(HISTORY, conversation).param("before", "0").with(user("other-renter").roles("RENTER")))
                .andExpect(status().isNotFound());
        mvc.perform(message(conversation, messageId, "Hello").with(user("other-owner").roles("OWNER")).with(csrf()))
                .andExpect(status().isNotFound());

        mvc.perform(get(HISTORY, conversation).with(user(OWNER).roles("OWNER")))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
    }

    @Test(groups = {"integration", "regression"})
    public void sendingRequiresCsrf() throws Exception {
        String conversation = openConversation();
        UUID messageId = UUID.randomUUID();

        mvc.perform(message(conversation, messageId, "Hello").with(user(RENTER).roles("RENTER")))
                .andExpect(status().isForbidden());

        mvc.perform(get(HISTORY, conversation).with(user(OWNER).roles("OWNER")))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(message(conversation, messageId, "Hello").with(user(RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sequence").value(1));
    }

    @Test(groups = {"integration", "regression"})
    public void onlyParticipantsCanSubscribeToConversationEvents() throws Exception {
        String conversation = openConversation();
        String events = "/api/conversations/{id}/events";

        mvc.perform(get(events, conversation).accept(TEXT_EVENT_STREAM))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(events, conversation).accept(TEXT_EVENT_STREAM).session(new MockHttpSession())
                        .with(user("other-renter").roles("RENTER")))
                .andExpect(status().isNotFound());
    }

    @Test(groups = {"integration", "regression"})
    public void onlyPublishedListingsAcceptNewConversations() throws Exception {
        UUID listing = ListingFixture.warsawStudio(25_000).insert(jdbc, "DRAFT");
        mvc.perform(put(OPEN, listing).with(user(RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isNotFound());
        mvc.perform(put(OPEN, listing).with(user(OWNER).roles("OWNER")).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test(groups = {"integration", "regression"})
    public void participantsCanReadTheirMessagesAfterUnpublication() throws Exception {
        UUID listing = ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED");
        String conversation = open(listing);
        mvc.perform(message(conversation, UUID.randomUUID(), "Hello").with(user(RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isOk());

        mvc.perform(put("/api/owner/listings/{id}/publication", listing)
                        .with(user(OWNER).roles("OWNER")).with(csrf())
                        .contentType(APPLICATION_JSON).content("{\"published\":false,\"expectedRevision\":0}"))
                .andExpect(status().isOk());
        entities.flush();

        mvc.perform(get(HISTORY, conversation).with(user(OWNER).roles("OWNER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].body").value("Hello"));
        mvc.perform(put(OPEN, listing).with(user("other-renter").roles("RENTER")).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test(groups = {"integration", "regression"})
    public void messageLengthUsesUnicodeCodePointsAndRejectsOversizeWithoutConsumingSequence() throws Exception {
        String conversation = openConversation();
        String symbol = Character.toString(0x1F3E0);
        String maximum = symbol.repeat(2000);
        UUID messageId = UUID.randomUUID();

        mvc.perform(message(conversation, messageId, maximum + symbol).with(user(RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isBadRequest());
        mvc.perform(message(conversation, messageId, maximum).with(user(RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sequence").value(1));
        mvc.perform(get(HISTORY, conversation).with(user(OWNER).roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].body").value(maximum));
    }

    @Test(groups = {"integration", "regression"})
    public void readPositionIsPrivateMonotonicAndIndependentOfSending() throws Exception {
        String conversation = openConversation();
        UUID firstSend = UUID.randomUUID();
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(message(conversation, firstSend, "First").with(user(RENTER).roles("RENTER")).with(csrf()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.sequence").value(1));
        }
        assertUnread(OWNER, "OWNER", true, 0);
        assertUnread(RENTER, "RENTER", false, 0);

        mvc.perform(message(conversation, UUID.randomUUID(), "Second").with(user(RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isOk());
        ownerReadsThrough(conversation, 1);
        assertUnread(OWNER, "OWNER", true, 1);
        ownerReadsThrough(conversation, 2);
        ownerReadsThrough(conversation, 1);
        assertUnread(OWNER, "OWNER", false, 2);

        mvc.perform(message(conversation, UUID.randomUUID(), "Reply").with(user(OWNER).roles("OWNER")).with(csrf()))
                .andExpect(status().isOk());
        assertUnread(OWNER, "OWNER", false, 2);
        assertUnread(RENTER, "RENTER", true, 0);
    }

    @Test(groups = {"integration", "regression"})
    public void readPositionRequiresAuthorizationAndAValidSequence() throws Exception {
        String conversation = openConversation();
        mvc.perform(read(conversation, 0).with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(read(conversation, 0).with(user(OWNER).roles("OWNER"))).andExpect(status().isForbidden());
        mvc.perform(read(conversation, 0).with(user("other").roles("RENTER")).with(csrf()))
                .andExpect(status().isNotFound());
        for (long invalid : new long[]{-1, 1}) {
            mvc.perform(read(conversation, invalid).with(user(OWNER).roles("OWNER")).with(csrf()))
                    .andExpect(status().isBadRequest());
        }
    }

    private void seedMessages(UUID id, int count) {
        jdbc.sql("""
                INSERT INTO conversation_messages (conversation_id, sequence, sender_username, client_message_id, body)
                SELECT ?, sequence, ?, gen_random_uuid(), 'Message ' || sequence
                FROM generate_series(1, ?) AS sequence
                """).params(id, RENTER, count).update();
        jdbc.sql("UPDATE conversations SET last_sequence = ? WHERE id = ?").params(count, id).update();
    }

    private void ownerReadsThrough(String conversation, long sequence) throws Exception {
        mvc.perform(read(conversation, sequence).with(user(OWNER).roles("OWNER")).with(csrf()))
                .andExpect(status().isNoContent());
    }

    private void assertUnread(String username, String role, boolean unread, long readThrough) throws Exception {
        mvc.perform(get(INBOX).with(user(username).roles(role))).andExpect(status().isOk())
                .andExpect(jsonPath("$.conversations[0].hasUnread").value(unread))
                .andExpect(jsonPath("$.conversations[0].readThrough").value(readThrough));
    }

    private MockHttpServletRequestBuilder read(String conversation, long sequence) {
        return put("/api/conversations/{id}/read", conversation).contentType(APPLICATION_JSON)
                .content(JsonMapper.shared().createObjectNode().put("throughSequence", sequence).toString());
    }

    private String openConversation() throws Exception {
        return open(ListingFixture.warsawStudio(25_000).insert(jdbc, "PUBLISHED"));
    }

    private String open(UUID listing) throws Exception {
        String response = mvc.perform(put(OPEN, listing).with(user(RENTER).roles("RENTER")).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonMapper.shared().readTree(response).required("id").asString();
    }

    private MockHttpServletRequestBuilder message(String conversation, UUID clientMessageId, String text) {
        return put(SEND, conversation, clientMessageId).contentType(APPLICATION_JSON)
                .content(JsonMapper.shared().createObjectNode().put("body", text).toString());
    }
}
