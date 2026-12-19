package pl.rento.booking;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@Profile({"local-renter", "private-staging"})
class PaymentProviders {
    private final Optional<PaymentProvider> active;

    PaymentProviders(List<PaymentProvider> providers, Environment environment) {
        var identities = new HashSet<String>();
        for (var provider : providers) {
            if (!identities.add(identity(provider))) {
                throw new IllegalStateException("Duplicate payment provider account");
            }
        }

        String selected = environment.getProperty("RENTO_CHECKOUT_PROVIDER", "").strip();
        if (selected.equals("demo") || (selected.isEmpty() && providers.isEmpty())) {
            active = Optional.empty();
        } else if (selected.isEmpty() && providers.size() == 1) {
            active = Optional.of(providers.getFirst());
        } else {
            var matches = providers.stream().filter(provider ->
                    selected.equals(provider.name()) || selected.equals(identity(provider))).toList();
            if (matches.size() != 1) throw new IllegalStateException("Set RENTO_CHECKOUT_PROVIDER to one configured provider account");
            active = Optional.of(matches.getFirst());
        }
    }

    Optional<PaymentProvider> active() { return active; }

    private static String identity(PaymentProvider provider) {
        return provider.name() + ":" + provider.account();
    }
}
