package uk.gov.business.fundingvalidator.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;

class ResponseHeadersTest extends IntegrationTestBase {

    @Test
    void searchEnginesAreAskedNotToListTheValidator() {
        webTestClient
                .get()
                .uri("/robots.txt")
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("X-Robots-Tag", "noindex, nofollow")
                .expectBody(String.class)
                .isEqualTo("User-agent: *\nDisallow: /\n");
    }

    @Test
    void rootGoesToTheDocumentation() {
        webTestClient
                .get()
                .uri("/")
                .exchange()
                .expectStatus()
                .isFound()
                .expectHeader()
                .valueEquals("Location", "/docs");
    }

    @Test
    void responseCannotBeReadByWebsiteOrListed() {
        get(TestOnlyResource.PATH)
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("X-Robots-Tag", "noindex, nofollow")
                .expectHeader()
                .valueEquals("X-Content-Type-Options", "nosniff")
                .expectHeader()
                .valueEquals("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'")
                .expectHeader()
                .doesNotExist("Access-Control-Allow-Origin");
    }

    // An endpoint that does not say how long its response can be kept gets Spring Security's answer: not at all.
    @Test
    void responseIsNotKeptByAnyCacheUnlessTheEndpointSaysSo() {
        get(TestOnlyResource.PATH)
                .expectHeader()
                .value("Cache-Control", value -> assertThat(value).contains("no-store"));
    }

    @Test
    void documentationPageCanLoadItsOwnScriptsAndStylesAndNothingElse() {
        webTestClient
                .get()
                .uri("/swagger-ui/index.html")
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .value(
                        "Content-Security-Policy",
                        policy -> assertThat(policy)
                                .contains("script-src 'self'", "connect-src 'self'", "frame-ancestors 'none'"));
    }

    // CSRF protection is switched off, which is only right while the validator keeps nothing in the browser. See
    // ResourceServerConfiguration. If this fails, a cookie or a session has been added, and that decision
    // must be looked at again.
    @Test
    void noResponseSetsCookie() {
        List<WebTestClient.RequestHeadersSpec<?>> requests = List.of(
                webTestClient.get().uri(TestOnlyResource.PATH).headers(setAuthorisation()),
                webTestClient.get().uri(TestOnlyResource.PATH),
                webTestClient.get().uri(TestOnlyResource.PATH).header("Authorization", "Bearer not-a-token"),
                webTestClient.post().uri(TestOnlyResource.PATH),
                webTestClient.post().uri(TestOnlyResource.PATH).headers(setAuthorisation()),
                webTestClient.delete().uri(TestOnlyResource.PATH),
                webTestClient.get().uri("/docs"),
                webTestClient.get().uri("/swagger-ui/index.html"),
                webTestClient.get().uri("/openapi.json"),
                webTestClient.get().uri("/health"));

        for (var request : requests) {
            request.exchange().expectHeader().doesNotExist("Set-Cookie");
        }
    }

    @Test
    void plainHttpRequestsAreAnsweredWhenHttpsOnlyIsOff() {
        webTestClient
                .get()
                .uri("/health")
                .header("X-Forwarded-Proto", "http")
                .exchange()
                .expectStatus()
                .isOk();
    }
}
