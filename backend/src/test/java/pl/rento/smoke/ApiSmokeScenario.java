package pl.rento.smoke;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.restassured.response.Response;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeClass;
import pl.rento.smoke.SmokeDeployment.DemoAccount;
import pl.rento.smoke.SmokeDeployment.Session;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import static io.restassured.http.ContentType.JSON;
import static org.assertj.core.api.Assertions.assertThat;
import static pl.rento.smoke.SmokeDeployment.requestAs;

abstract class ApiSmokeScenario {
    private final YAMLMapper yaml = new YAMLMapper();
    private final SchemaRegistry schemas = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private JsonNode contract;
    SmokeDeployment deployment;
    private final Set<String> publishedListings = new LinkedHashSet<>();

    @BeforeClass(alwaysRun = true)
    public void loadDemoSettings() throws IOException {
        contract = yaml.readTree(Path.of("..", "docs", "rento.openapi.yaml").toFile());
        deployment = new SmokeDeployment();
    }

    @AfterMethod(alwaysRun = true)
    public void withdrawPublishedListings() {
        if (publishedListings.isEmpty()) return;
        // A scenario can log out its owner before cleanup.
        try {
            var owner = deployment.signIn(deployment.owner);
            for (String id : publishedListings) {
                deployment.setPublication(owner, id, false).then().statusCode(200);
            }
        } finally {
            publishedListings.clear();
        }
    }

    void assertJsonResponse(Response response, String path, String method, int status) {
        assertContractResponse(response, path, method, status, "application/json");
    }

    void assertContractResponse(Response response, String path, String method, int status, String mediaType) {
        response.then().statusCode(status).contentType(mediaType);
        var responseSchema = responseDefinition(path, method, status).path("content").path(mediaType).path("schema");
        assertThat(responseSchema.isObject()).as("Response schema for %s %s (%s)", method, path, status).isTrue();

        var schema = yaml.createObjectNode();
        schema.setAll((ObjectNode) responseSchema);
        schema.set("components", contract.required("components"));
        var errors = schemas.getSchema(schema).validate(response.asString(), InputFormat.JSON,
                context -> context.executionConfig(config -> config.formatAssertionsEnabled(true)));
        assertThat(errors).as("Response for %s %s (%s)", method, path, status).isEmpty();
    }

    JsonNode responseDefinition(String path, String method, int status) {
        var response = contract.path("paths").path(path).path(method).path("responses").path(Integer.toString(status));
        if (response.has("$ref")) {
            response = contract.at(response.path("$ref").asString().substring(1));
        }
        assertThat(response.isObject()).as("Response for %s %s (%s) is documented", method, path, status).isTrue();
        return response;
    }

    String createDraft(Session owner, String title) {
        var created = requestAs(owner).contentType(JSON).body(Map.of(
                        "title", title, "longitude", 21.013, "latitude", 52.249, "nightlyRatePln", 250))
                .post("/api/owner/listings");
        assertJsonResponse(created, "/api/owner/listings", "post", 201);
        return created.path("id");
    }

    void setPublication(Session owner, String listingId, boolean published) {
        var path = "/api/owner/listings/{id}/publication";
        var response = deployment.setPublication(owner, listingId, published);
        if (published) publishedListings.add(listingId);
        else publishedListings.remove(listingId);
        assertJsonResponse(response, path, "put", 200);
    }

    Session signIn(DemoAccount account) {
        var session = deployment.signIn(account);
        assertJsonResponse(session.response(), account.sessionEndpoint(), "get", 200);
        return session;
    }
}
