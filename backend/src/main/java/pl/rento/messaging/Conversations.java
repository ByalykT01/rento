package pl.rento.messaging;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class Conversations {
    private static final String MEMBERSHIP = "(c.owner_username = :username OR c.renter_username = :username)";
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    Conversations(JdbcClient jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    Conversation open(UUID listingId, String renter) {
        return jdbc.sql("""
                WITH conversation AS (
                    INSERT INTO conversations (id, listing_id, owner_username, renter_username)
                    SELECT :id, id, owner_username, :renter FROM listings
                    WHERE id = :listing AND status = 'PUBLISHED' AND owner_username <> :renter
                    ON CONFLICT (listing_id, renter_username) DO UPDATE SET renter_username = EXCLUDED.renter_username
                    RETURNING id, listing_id, owner_username
                )
                SELECT c.id, c.listing_id, l.title AS listing_title, c.owner_username AS contact
                FROM conversation c JOIN listings l ON l.id = c.listing_id
                """)
                .param("id", UUID.randomUUID()).param("listing", listingId).param("renter", renter)
                .query(Conversation.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Listing owner unavailable"));
    }

    List<Conversation> inbox(String username) {
        return jdbc.sql("""
                SELECT c.id, c.listing_id, l.title AS listing_title,
                       CASE WHEN c.owner_username = :username THEN c.renter_username ELSE c.owner_username END AS contact
                FROM conversations c JOIN listings l ON l.id = c.listing_id
                WHERE %s ORDER BY c.updated_at DESC, c.id
                """.formatted(MEMBERSHIP))
                .param("username", username)
                .query(Conversation.class).list();
    }

    List<Message> history(UUID id, String username, Long after, Long before) {
        if (after != null && before != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use only one message cursor");
        }
        if ((after != null && after < 0) || (before != null && before < 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message sequence must be non-negative");
        }
        requireParticipant(id, username);
        if (before != null) {
            String range = before == 0 ? "" : "AND sequence < :before";
            var query = jdbc.sql("""
                    SELECT sequence, body, sent_at, sender_username = :username AS own
                    FROM conversation_messages
                    WHERE conversation_id = :id %s ORDER BY sequence DESC LIMIT 50
                    """.formatted(range))
                    .param("id", id).param("username", username);
            if (before > 0) {
                query.param("before", before);
            }
            return query.query(Message.class).list().reversed();
        }
        return jdbc.sql("""
                SELECT sequence, body, sent_at, sender_username = :username AS own FROM conversation_messages
                WHERE conversation_id = :id AND sequence > :after ORDER BY sequence LIMIT 50
                """)
                .param("id", id).param("username", username).param("after", after == null ? 0L : after)
                .query(Message.class).list();
    }

    @Transactional
    Message send(UUID id, String username, UUID clientMessageId, String body) {
        requireParticipant(id, username, true);
        if (body == null || body.isBlank() || body.indexOf('\0') >= 0 || body.codePointCount(0, body.length()) > 2000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a message of 1 to 2000 characters");
        }

        var previous = jdbc.sql("""
                SELECT sequence, body, sent_at, true AS own FROM conversation_messages
                WHERE conversation_id = :id AND sender_username = :username AND client_message_id = :client
                """)
                .param("id", id).param("username", username).param("client", clientMessageId)
                .query(Message.class).optional();
        if (previous.isPresent()) {
            var message = previous.get();
            if (!message.body().equals(body)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This message ID was used for different text");
            }
            return message;
        }

        Message message = jdbc.sql("""
                WITH allocated AS (
                    UPDATE conversations SET last_sequence = last_sequence + 1, updated_at = clock_timestamp()
                    WHERE id = :id RETURNING last_sequence
                )
                INSERT INTO conversation_messages (conversation_id, sequence, sender_username, client_message_id, body)
                SELECT :id, last_sequence, :username, :client, :body FROM allocated
                RETURNING sequence, body, sent_at, true AS own
                """)
                .param("id", id).param("username", username).param("client", clientMessageId).param("body", body)
                .query(Message.class).single();
        events.publishEvent(new MessageStored(id));
        return message;
    }

    void requireParticipant(UUID id, String username) {
        requireParticipant(id, username, false);
    }

    private void requireParticipant(UUID id, String username, boolean forSend) {
        // Serialize deduplication and sequence allocation for all writers to this conversation.
        String lock = forSend ? " FOR UPDATE" : "";
        jdbc.sql("SELECT c.id FROM conversations c WHERE c.id = :id AND " + MEMBERSHIP + lock)
                .param("id", id).param("username", username)
                .query(UUID.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation unavailable"));
    }

    record Conversation(UUID id, UUID listingId, String listingTitle, String contact) {}

    record Message(long sequence, String body, OffsetDateTime sentAt, boolean own) {}

    record MessageStored(UUID conversationId) {}
}
