package uk.gov.business.fundingvalidator.integration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "funding-validator.https-only=true")
class HttpsOnlyTest extends IntegrationTestBase {

    @Test
    void plainHttpRequestIsRefusedNotRedirectedEvenWithValidToken() {
        webTestClient
                .get()
                .uri(TestOnlyResource.PATH)
                .header("X-Forwarded-Proto", "http")
                .headers(setAuthorisation())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectHeader()
                .contentType("application/problem+json")
                .expectHeader()
                .valueEquals("Cache-Control", "no-store")
                .expectHeader()
                .valueEquals("X-Robots-Tag", "noindex, nofollow")
                .expectHeader()
                .valueEquals("X-Content-Type-Options", "nosniff")
                .expectHeader()
                .valueEquals("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'")
                .expectHeader()
                .doesNotExist("Location")
                .expectBody()
                .jsonPath("$.title")
                .isEqualTo("HTTPS required")
                .jsonPath("$.status")
                .isEqualTo(403)
                .jsonPath("$.detail")
                .value(detail -> assertThat(detail.toString()).startsWith("Call the validator with https://"));
    }

    @Test
    void responseUsesNothingFromTheRequest() {
        webTestClient
                .get()
                .uri(TestOnlyResource.PATH + "?next=https://example.com")
                .header("X-Forwarded-Proto", "http")
                .header("X-Forwarded-Host", "example.com")
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectHeader()
                .doesNotExist("Location")
                .expectBody(String.class)
                .value(body -> assertThat(body).doesNotContain("example.com"));
    }

    @Test
    void openPathsAreRefusedOverPlainHttpToo() {
        webTestClient
                .get()
                .uri("/health")
                .header("X-Forwarded-Proto", "HTTP")
                .exchange()
                .expectStatus()
                .isForbidden();
    }

    @Test
    void httpsRequestsAreAnswered() {
        webTestClient
                .get()
                .uri("/health")
                .header("X-Forwarded-Proto", "https")
                .exchange()
                .expectStatus()
                .isOk();
    }

    // A load balancer checks the health without saying how its request arrived.
    @Test
    void requestThatDoesNotSayHowItArrivedIsAnswered() {
        webTestClient.get().uri("/health").exchange().expectStatus().isOk();
    }
}
