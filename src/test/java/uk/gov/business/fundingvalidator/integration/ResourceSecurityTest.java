package uk.gov.business.fundingvalidator.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import uk.gov.business.fundingvalidator.constants.Roles;

/**
 * Fails if any endpoint has no access rule, so a new endpoint cannot be left open by mistake. An endpoint
 * that is meant to be open has to be named here.
 *
 * <p>Adapted from ResourceSecurityTest in https://github.com/ministryofjustice/hmpps-incident-reporting-api
 * (MIT licence, Copyright (c) Crown Copyright (Ministry of Justice)).
 */
class ResourceSecurityTest extends IntegrationTestBase {

    // Open to anyone. Each is also in ResourceServerConfiguration.OPEN_PATHS.
    private static final Set<String> OPEN_ENDPOINTS =
            Set.of("GET /", "GET /robots.txt", "GET /openapi.json", "GET /openapi.json/swagger-config", "GET /docs");

    // Need a token, but no role. They come with Spring Boot and springdoc, and show nothing that a role
    // protects: the error page, and the specification again as YAML.
    private static final Set<String> TOKEN_ONLY_ENDPOINTS = Set.of("* /error", "GET /openapi.json.yaml");

    @Autowired
    private ApplicationContext context;

    @Test
    void everyEndpointHasAnAccessRuleApartFromTheNamedOnes() {
        var withoutRole = new HashSet<>(OPEN_ENDPOINTS);
        withoutRole.addAll(TOKEN_ONLY_ENDPOINTS);
        var found = new HashSet<String>();

        for (var mapping :
                context.getBeansOfType(RequestMappingHandlerMapping.class).values()) {
            mapping.getHandlerMethods().forEach((mappingInfo, method) -> {
                for (var endpoint : endpoints(mappingInfo)) {
                    found.add(endpoint);
                    if (!hasAccessRule(method)) {
                        assertThat(withoutRole)
                                .withFailMessage("Found %s (%s) with no PreAuthorize annotation", endpoint, method)
                                .contains(endpoint);
                    }
                }
            });
        }

        // Guards against the test passing because it found nothing to check.
        assertThat(found).contains("GET /test-only", "POST /test-only", "GET /v1/checks/by-draft", "POST /v1/checks");
        // A name left here after its endpoint has gone could excuse a new one by mistake.
        assertThat(found).containsAll(withoutRole);
    }

    @Test
    void endpointsWithNoRoleStillNeedToken() {
        for (var endpoint : TOKEN_ONLY_ENDPOINTS) {
            webTestClient.get().uri(path(endpoint)).exchange().expectStatus().isUnauthorized();
        }
    }

    @Test
    void openEndpointsNeedNoToken() {
        for (var endpoint : OPEN_ENDPOINTS) {
            webTestClient
                    .get()
                    .uri(path(endpoint))
                    .exchange()
                    .expectStatus()
                    .value(status -> assertThat(status).isLessThan(400));
        }
    }

    @Test
    void openEndpointsAreOpenOnlyForReading() {
        for (var path : List.of("/", "/health", "/info", "/openapi.json", "/docs")) {
            webTestClient.post().uri(path).exchange().expectStatus().isUnauthorized();
            webTestClient
                    .post()
                    .uri(path)
                    .headers(setAuthorisation(Roles.READ))
                    .exchange()
                    .expectStatus()
                    .isForbidden();
        }
    }

    private static boolean hasAccessRule(HandlerMethod method) {
        return method.getBeanType().isAnnotationPresent(PreAuthorize.class)
                || method.hasMethodAnnotation(PreAuthorize.class);
    }

    // Each endpoint as its method and path, for example "GET /test-only". An endpoint mapped without
    // naming a method answers every method, and is shown as "*".
    private static List<String> endpoints(RequestMappingInfo mappingInfo) {
        var methods = mappingInfo.getMethodsCondition().getMethods().stream()
                .map(RequestMethod::name)
                .toList();
        var patterns = mappingInfo.getPathPatternsCondition();
        var paths = patterns == null ? Set.<String>of() : patterns.getPatternValues();

        return (methods.isEmpty() ? Stream.of("*") : methods.stream())
                .flatMap(method -> paths.stream().map(path -> method + " " + path))
                .toList();
    }

    private static String path(String endpoint) {
        return endpoint.substring(endpoint.indexOf(' ') + 1);
    }
}
