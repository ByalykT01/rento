package pl.rento.messaging;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import pl.rento.messaging.Conversations.Conversation;
import pl.rento.messaging.Conversations.Message;

@RestController
class ConversationController {
    private final Conversations conversations;

    ConversationController(Conversations conversations) {
        this.conversations = conversations;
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

    record Inbox(Session session, List<Conversation> conversations) {}

    record Session(String username, String csrfHeader, String csrfToken) {}

    record SendMessage(String body) {}
}
