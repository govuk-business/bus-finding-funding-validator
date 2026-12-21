package uk.gov.business.fundingvalidator.integration;

import java.util.List;
import org.junit.jupiter.api.Test;

class HealthAndInfoTest extends IntegrationTestBase {

    @Test
    void healthCheckNeedsNoTokenAndReportsThatTheApiAndItsDatabaseAreUp() {
        webTestClient
                .get()
                .uri("/health")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("status")
                .isEqualTo("UP");
    }

    @Test
    void healthCheckDoesNotShowDetailsOfTheDatabase() {
        webTestClient
                .get()
                .uri("/health")
                .exchange()
                .expectBody()
                .jsonPath("components")
                .doesNotExist();
    }

    @Test
    void livenessAndReadinessChecksNeedNoToken() {
        for (var path : List.of("/health/liveness", "/health/readiness")) {
            webTestClient
                    .get()
                    .uri(path)
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("status")
                    .isEqualTo("UP");
        }
    }

    @Test
    void infoPageNeedsNoTokenAndShowsWhatTheApiWasBuiltFrom() {
        webTestClient
                .get()
                .uri("/info")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("app.name")
                .isEqualTo("Funding validator")
                .jsonPath("app.build-number")
                .isEqualTo("local")
                .jsonPath("app.git-ref")
                .isEqualTo("local");
    }
}
