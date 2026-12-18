package pl.rento.booking;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

import pl.rento.RentoApplication;

/** Test-classpath launcher used by the process restart smoke test. */
public final class PaymentTestApplication {
    private PaymentTestApplication() {}

    public static void main(String[] args) throws Exception {
        var application = (ServletWebServerApplicationContext) new SpringApplicationBuilder(
                RentoApplication.class, ProviderConfiguration.class).run(args);
        Files.writeString(Path.of(application.getEnvironment().getRequiredProperty("test.port-file")),
                Integer.toString(application.getWebServer().getPort()));
    }

    @TestConfiguration
    static class ProviderConfiguration {
        @Bean PaymentProvider remoteProvider(Environment environment) {
            return new RemotePaymentProvider(URI.create(environment.getRequiredProperty("test.provider-url")));
        }
    }
}
