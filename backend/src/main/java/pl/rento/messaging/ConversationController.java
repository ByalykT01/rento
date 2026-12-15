package pl.rento.messaging;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import pl.rento.messaging.Conversations.Conversation;
import pl.rento.messaging.Conversations.InboxConversation;
import pl.rento.messaging.Conversations.Message;

@RestController
class ConversationController {
    private final Conversations conversations;
    private final ConversationEvents events;

    ConversationController(Conversations conversations, ConversationEvents events) {
        this.conversations = conversations;
        this.events = events;
    }

    @PutMapping("/api/renter/conversations/{id}")
    Conversation open(@PathVariable UUID id, Principal principal) {
        return conversations.open(id, principal.getName());
    }

    @GetMapping("/api/conversations")
    Inbox inbox(Principal principal, CsrfToken csrf) {
        return new Inbox(new Session(principal.getName(), csrf.getHeaderName(), csrf.getToken()),
                conversations.inbox(principal.getName()));
    }

    @GetMapping(path = "/api/conversations/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<SseEmitter> events(@PathVariable UUID id, Principal principal, HttpServletRequest request) {
        var session = request.getSession(false);
        if (session == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        conversations.requireParticipant(id, principal.getName());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Accel-Buffering", "no")
                .body(events.subscribe(id, session));
    }

    @GetMapping("/api/conversations/{id}/messages")
    List<Message> history(@PathVariable UUID id, @RequestParam(required = false) Long after,
                          @RequestParam(required = false) Long before, Principal principal) {
        return conversations.history(id, principal.getName(), after, before);
    }

    @PutMapping(path = "/api/conversations/{id}/messages/{clientMessageId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    Message send(@PathVariable UUID id, @PathVariable UUID clientMessageId,
                 @RequestBody SendMessage body, Principal principal) {
        return conversations.send(id, principal.getName(), clientMessageId, body.body());
    }

    @PutMapping(path = "/api/conversations/{id}/read", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> markRead(@PathVariable UUID id, @RequestBody ReadPosition body, Principal principal) {
        conversations.markRead(id, principal.getName(), body.throughSequence());
        return ResponseEntity.noContent().build();
    }

    record Inbox(Session session, List<InboxConversation> conversations) {}

    record ReadPosition(Long throughSequence) {}

    record Session(String username, String csrfHeader, String csrfToken) {}

    record SendMessage(String body) {}
}
