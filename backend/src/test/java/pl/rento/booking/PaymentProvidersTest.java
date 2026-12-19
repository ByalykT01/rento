package pl.rento.booking;

import java.net.URI;
import java.util.List;

import org.springframework.mock.env.MockEnvironment;
import org.testng.annotations.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class PaymentProvidersTest {
    private final PaymentProvider fake = new FakePaymentProvider();
    private final PaymentProvider payu = new PayuPaymentProvider(PayuPaymentProvider.SANDBOX,
            "test-pos", "test-client", "test-secret", URI.create("http://localhost:8080/"),
            URI.create("https://example.test/notify"));

    @Test(groups = "regression")
    public void defaultDemoAndSingleProviderRemainAvailable() {
        var env = new MockEnvironment();
        assertThat(new PaymentProviders(List.of(), env).active()).isEmpty();
        assertThat(new PaymentProviders(List.of(payu), env).active()).contains(payu);
    }

    @Test(groups = "regression")
    public void configureOneProviderForNewAttempts() {
        var env = new MockEnvironment().withProperty("RENTO_CHECKOUT_PROVIDER", "payu");
        assertThat(new PaymentProviders(List.of(fake, payu), env).active()).contains(payu);
        env.setProperty("RENTO_CHECKOUT_PROVIDER", "test-provider:test-account");
        assertThat(new PaymentProviders(List.of(fake, payu), env).active()).contains(fake);
        env.setProperty("RENTO_CHECKOUT_PROVIDER", "demo");
        assertThat(new PaymentProviders(List.of(fake, payu), env).active()).isEmpty();
    }

    @Test(groups = "regression")
    public void ambiguousOrUnknownSelectionFailsAtStartup() {
        assertThatThrownBy(() -> new PaymentProviders(List.of(fake, payu), new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new PaymentProviders(List.of(fake, payu),
                new MockEnvironment().withProperty("RENTO_CHECKOUT_PROVIDER", "missing")))
                .isInstanceOf(IllegalStateException.class);
    }
    @Test(groups = "regression")
    public void payuUrlsRequireHttpsExceptLocalLoopback() {
        var env = new MockEnvironment().withProperty("URL", "http://localhost:8080/");
        assertThat(PayuConfiguration.url(env, "URL")).isEqualTo(URI.create("http://localhost:8080/"));
        env.setProperty("URL", "http://example.test/notify");
        assertThatThrownBy(() -> PayuConfiguration.url(env, "URL")).isInstanceOf(IllegalArgumentException.class);
        env.setActiveProfiles("private-staging");
        env.setProperty("URL", "http://localhost:8080/");
        assertThatThrownBy(() -> PayuConfiguration.url(env, "URL")).isInstanceOf(IllegalArgumentException.class);
        env.setProperty("URL", "https://example.test/notify");
        assertThat(PayuConfiguration.url(env, "URL")).isEqualTo(URI.create("https://example.test/notify"));
    }
}
