package pl.rento.messaging;

import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import pl.rento.messaging.Conversations.MessageStored;

@Component
class ConversationEvents implements HttpSessionListener {
    private final Set<Subscription> subscriptions = ConcurrentHashMap.newKeySet();
    private final TaskExecutor executor;

    ConversationEvents(@Qualifier("applicationTaskExecutor") TaskExecutor executor) {
        this.executor = executor;
    }

    SseEmitter subscribe(UUID conversationId, HttpSession session) {
        var emitter = new SseEmitter(120_000L);
        var subscription = new Subscription(conversationId, session, emitter);
        emitter.onCompletion(() -> subscriptions.remove(subscription));
        emitter.onError(error -> subscriptions.remove(subscription));
        emitter.onTimeout(() -> close(subscription));
        subscriptions.add(subscription);
        send(subscription, SseEmitter.event().comment("connected"));
        return emitter;
    }

    @Override
    public void sessionDestroyed(HttpSessionEvent event) {
        for (var subscription : subscriptions) {
            if (subscription.session().equals(event.getSession())) {
                close(subscription);
            }
        }
    }

    @TransactionalEventListener
    void messageStored(MessageStored event) {
        executor.execute(() -> {
            for (var subscription : subscriptions) {
                if (subscription.conversationId().equals(event.conversationId())) {
                    send(subscription, SseEmitter.event().name("messages-changed").data("1"));
                }
            }
        });
    }

    @Scheduled(fixedDelay = 15_000)
    void heartbeat() {
        if (!subscriptions.isEmpty()) {
            executor.execute(() -> {
                for (var subscription : subscriptions) {
                    send(subscription, SseEmitter.event().comment("keepalive"));
                }
            });
        }
    }

    private void send(Subscription subscription, SseEmitter.SseEventBuilder event) {
        try {
            subscription.session().getLastAccessedTime();
        } catch (IllegalStateException expiredSession) {
            close(subscription);
            return;
        }

        try {
            subscription.emitter().send(event);
        } catch (IOException | IllegalStateException disconnected) {
            subscriptions.remove(subscription);
        }
    }

    private void close(Subscription subscription) {
        if (subscriptions.remove(subscription)) {
            subscription.emitter().complete();
        }
    }

    private record Subscription(UUID conversationId, HttpSession session, SseEmitter emitter) {}
}
