package pl.rento.booking;

import java.net.URI;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@Profile({"local-renter", "private-staging"})
@ConditionalOnProperty(name = "rento.payu.enabled", havingValue = "true")
class PayuConfiguration {
    @Bean
    PayuPaymentProvider payuProvider(Environment env) {
        if (!env.getProperty("RENTO_PAYU_MANUAL_COLLECTION_CONFIRMED", Boolean.class, false)) {
            throw new IllegalStateException("Configure the sandbox POS for manual collection before enabling PayU");
        }
        return new PayuPaymentProvider(PayuPaymentProvider.SANDBOX,
                required(env, "RENTO_PAYU_POS_ID"), required(env, "RENTO_PAYU_CLIENT_ID"),
                required(env, "RENTO_PAYU_CLIENT_SECRET"), url(env, "RENTO_PAYU_RETURN_URL"),
                url(env, "RENTO_PAYU_NOTIFY_URL"));
    }

    @Bean
    PayuWebhookVerifier payuWebhookVerifier(Environment env) {
        return new PayuWebhookVerifier(required(env, "RENTO_PAYU_POS_ID"), required(env, "RENTO_PAYU_SECOND_KEY"));
    }

    private static String required(Environment env, String name) {
        String value = env.getRequiredProperty(name);
        if (value.isBlank()) throw new IllegalArgumentException("Missing " + name);
        return value;
    }

    static URI url(Environment env, String name) {
        URI url = URI.create(required(env, name));
        boolean localHttp = !env.matchesProfiles("private-staging") && "http".equals(url.getScheme())
                && ("localhost".equals(url.getHost()) || "127.0.0.1".equals(url.getHost()) || "[::1]".equals(url.getHost()));
        if (url.getHost() == null || url.getUserInfo() != null || url.getFragment() != null
                || !("https".equals(url.getScheme()) || localHttp)) {
            throw new IllegalArgumentException("Invalid URL for " + name);
        }
        return url;
    }
}
