package pl.rento.testing;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {
        "spring.datasource.url=${RENTO_TEST_DB_URL}",
        "RENTO_OWNER_USERNAME=test-owner",
        "RENTO_OWNER_PASSWORD=demo-owner",
        "RENTO_RENTER_USERNAME=test-renter",
        "RENTO_RENTER_PASSWORD=demo-renter",
        "OTEL_EXPORTER_OTLP_TRACES_ENDPOINT="
})
@ActiveProfiles({"local-owner", "local-renter"})
@AutoConfigureMockMvc
public @interface PostgisIntegration {}
