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

    // Two tests below go through every endpoint in the specification. This checks that they have some to go through.
    @Test
    void specificationHasEveryEndpoint() {
        assertThat(specification().get("paths").propertyNames())
                .containsExactlyInAnyOrder(
                        "/v1/checks",
                        "/v1/checks/by-draft",
                        "/v1/checks/{id}",
                        "/v1/drafts/{id}",
                        "/v1/drafts/{id}/answers",
                        "/v1/drafts/{id}/approve",
                        "/v1/drafts/{id}/published",
                        "/v1/drafts/{id}/not-published",
                        "/v1/drafts/{id}/reject",
                        "/v1/drafts/read-again",
                        "/v1/proposed-changes",
                        "/v1/proposed-changes/{id}",
                        "/v1/proposed-changes/{id}/approve",
                        "/v1/proposed-changes/{id}/reject");
    }

    @Test
    void specificationGivesTheStatesAndReasonsAsTheyAreSent() {
        var spec = specification();

        assertThat(spec.toString())
                .contains("\"waiting\",\"being-checked\",\"ready-for-review\",\"could-not-be-checked\"")
                .contains(
                        "\"fetching-not-set-up\",\"interrupted\",\"funding-data-not-set-up\",\"funding-data-not-available\","
                                + "\"validator-failed\"")
                .contains("\"waiting-for-review\",\"being-published\",\"approved\",\"rejected\"")
                .contains("\"waiting-for-review\",\"approved\",\"rejected\",\"withdrawn\"")
                .contains("\"clear\",\"unclear\",\"page-does-not-say\",\"for-person-to-decide\"")
                .contains("\"same-address\",\"same-provider-and-similar-name\",\"similar-name\"")
                // What the AI reader says of a page, and of a data item on it.
                .contains("\"read\",\"took-too-long\",\"busy\",\"declined\",\"cut-short\",\"page-too-long\","
                        + "\"monthly-limit-reached\",\"failed\"")
                .contains("\"one-scheme\",\"several-schemes\",\"not-funding\"")
                .contains("\"given\",\"no-limit\",\"not-said\"");
        // It is left out of a draft unless the AI reader was asked to read one of its pages.
        assertThat(spec.at("/components/schemas/Draft/properties/aiReadings/type")
                        .asString())
                .isEqualTo("array");
        assertThat(spec.at("/components/schemas/Draft/required").valueStream().map(JsonNode::asString))
                .contains("items", "missing")
                .doesNotContain("aiReadings");
        assertThat(spec.at("/components/schemas/Check/required").valueStream().map(JsonNode::asString))
                .containsExactlyInAnyOrder("id", "address", "state", "requestedBy", "requestedAt");
        assertThat(spec.at("/components/schemas/Check/properties/draftState/enum")
                        .valueStream()
                        .map(JsonNode::asString))
                .containsExactly("waiting-for-review", "being-published", "approved", "rejected");
        // The address has to be sent, and cannot be null.
        assertThat(spec.at("/components/schemas/NewCheck/required").toString()).isEqualTo("[\"address\"]");
        assertThat(spec.at("/components/schemas/NewCheck/properties/address/type")
                        .toString())
                .isEqualTo("\"string\"");
        // So do the version and the answers. One answer can be null, but not all of them together.
        assertThat(spec.at("/components/schemas/DraftAnswers/required")
                        .valueStream()
                        .map(JsonNode::asString))
                .containsExactlyInAnyOrder("version", "answers");
        assertThat(spec.at("/components/schemas/DraftAnswers/properties/version/type")
                        .toString())
                .isEqualTo("\"integer\"");
        assertThat(spec.at("/components/schemas/DraftAnswers/properties/answers/type")
                        .toString())
                .isEqualTo("\"object\"");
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
