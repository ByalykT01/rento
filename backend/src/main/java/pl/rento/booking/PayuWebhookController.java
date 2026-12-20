package pl.rento.booking;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile({"local-renter", "private-staging"})
@ConditionalOnProperty(name = "rento.payu.enabled", havingValue = "true")
class PayuWebhookController {
    private final PayuWebhookVerifier verifier;
    private final PaymentNotifications notifications;

    PayuWebhookController(PayuWebhookVerifier verifier, PaymentNotifications notifications) {
        this.verifier = verifier;
        this.notifications = notifications;
    }

    @PostMapping("/api/payments/payu/notifications")
    void receive(@RequestBody byte[] body, @RequestHeader(value = "OpenPayu-Signature", required = false) String signature) {
        if (!verifier.authentic(body, signature)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        PayuWebhookVerifier.Notice notice;
        try {
            notice = verifier.notice(body);
        } catch (RuntimeException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid PayU notification");
        }
        if (notice.refundId() != null) {
            notifications.receiveRefund(notice.account(), notice.eventId(), notice.intentId(), notice.bookingId(), notice.refundId());
        } else {
            notifications.receive("payu", notice.account(), notice.eventId(), notice.intentId(), notice.bookingId());
        }
    }
}
