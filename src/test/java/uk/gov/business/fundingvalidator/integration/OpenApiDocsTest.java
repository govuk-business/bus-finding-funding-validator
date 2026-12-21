package uk.gov.business.fundingvalidator.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class OpenApiDocsTest extends IntegrationTestBase {

    // A part of a path in braces, such as {id}.
    private static final Pattern PATH_PARAMETER = Pattern.compile("\\{([^}]+)}");

    @Autowired
    private JsonMapper jsonMapper;

    @Test
    void specificationIsPublishedWithoutTokenInOpenApi31() {
        assertThat(specification().get("openapi").asString()).startsWith("3.1");
    }

    // Two tests below go through every endpoint in the specification, and there are none yet. This fails when the
    // first is added. Change it then to check that the endpoint is there, so that those tests can never pass
    // because they found nothing to check.
    @Test
    void specificationHasNoEndpointsYet() {
        assertThat(specification().get("paths").propertyNames()).isEmpty();
    }

    // The HMPPS services check their specification with the swagger-parser library. It cannot be used here
    // yet: it needs an older version of the library that springdoc builds the specification with, and the
    // two cannot be loaded together. These checks cover the mistakes that are most likely.
    @Test
    void specificationIsWellFormed() {
        var spec = specification();

        assertThat(spec.at("/info/title").asString()).isNotBlank();
        assertThat(spec.at("/info/version").asString()).isNotBlank();

        // Every reference points to something in the document.
        assertThat(references(spec).toList()).allSatisfy(reference -> {
            assertThat(reference).startsWith("#/");
            assertThat(spec.at(reference.substring(1)).isMissingNode())
                    .describedAs(reference)
                    .isFalse();
        });

        var operationIds = new ArrayList<String>();
        for (Map.Entry<String, JsonNode> path : spec.get("paths").properties()) {
            for (Map.Entry<String, JsonNode> method : path.getValue().properties()) {
                var operation = method.getValue();
                var name = method.getKey() + " " + path.getKey();

                operationIds.add(operation.get("operationId").asString());
                assertThat(operation.get("responses").propertyNames())
                        .describedAs(name + " responses")
                        .isNotEmpty();

                // Every part of the path in braces is described as a required parameter.
                var declared = operation
                        .path("parameters")
                        .valueStream()
                        .filter(parameter -> parameter.get("in").asString().equals("path")
                                && parameter.get("required").asBoolean())
                        .map(parameter -> parameter.get("name").asString())
                        .toList();
                var inPath = PATH_PARAMETER
                        .matcher(path.getKey())
                        .results()
                        .map(match -> match.group(1))
                        .toList();
                assertThat(declared).describedAs(name + " path parameters").containsExactlyInAnyOrderElementsOf(inPath);
            }
        }
        assertThat(operationIds).doesNotHaveDuplicates();
    }

    @Test
    void documentationPageIsPublishedWithoutToken() {
        webTestClient
                .get()
                .uri("/docs")
                .exchange()
                .expectStatus()
                .is3xxRedirection()
                .expectHeader()
                .value("Location", location -> assertThat(location).contains("/swagger-ui/index.html"));

        webTestClient
                .get()
                .uri("/swagger-ui/index.html")
                .exchange()
                .expectStatus()
                .isOk();
    }

    @Test
    void specificationSaysHowToSendTokenAndThatEveryEndpointNeedsOne() {
        var spec = specification();
        var scheme = spec.at("/components/securitySchemes/token");

        assertThat(scheme.get("type").asString()).isEqualTo("http");
        assertThat(scheme.get("scheme").asString()).isEqualTo("bearer");
        for (Map.Entry<String, JsonNode> path : spec.get("paths").properties()) {
            for (Map.Entry<String, JsonNode> method : path.getValue().properties()) {
                var name = method.getKey() + " " + path.getKey();

                assertThat(method.getValue().path("security").toString())
                        .describedAs(name)
                        .isEqualTo("""
                                [{"token":[]}]""");
                assertThat(method.getValue().get("responses").propertyNames())
                        .describedAs(name)
                        .contains("401", "403");
            }
        }
    }

    private JsonNode specification() {
        var body = webTestClient
                .get()
                .uri("/openapi.json")
                .accept(MediaType.APPLICATION_JSON)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        return jsonMapper.readTree(body);
    }

    // Every "$ref" in the document, at any depth.
    private static Stream<String> references(JsonNode node) {
        return switch (node) {
            case ObjectNode object ->
                object.properties().stream()
                        .flatMap(property -> property.getKey().equals("$ref")
                                ? Stream.of(property.getValue().asString())
                                : references(property.getValue()));
            case ArrayNode array -> array.valueStream().flatMap(OpenApiDocsTest::references);
            default -> Stream.empty();
        };
    }
}
