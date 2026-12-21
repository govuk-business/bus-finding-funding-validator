package uk.gov.business.fundingvalidator.integration;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import uk.gov.business.fundingvalidator.constants.Roles;
import uk.gov.business.fundingvalidator.helper.JwtAuthorisationHelper;

@DisplayName("The token check")
class TokenSecurityTest extends IntegrationTestBase {

    @Test
    void readingNeedsValidTokenWithTheRole() {
        assertSecured(TestOnlyResource.PATH);
    }

    @Test
    void changingNeedsValidToken() {
        expectProblem(write(new HttpHeaders()), 401, "Token required");

        var write = List.of(
                JwtAuthorisationHelper.token().roles(Roles.WRITE).expiresIn(Duration.ofMinutes(-5)),
                JwtAuthorisationHelper.token().roles(Roles.WRITE).withoutExpiry(),
                JwtAuthorisationHelper.token().roles(Roles.WRITE).issuer("someone-else"),
                JwtAuthorisationHelper.token().roles(Roles.WRITE).audience("another-api"),
                JwtAuthorisationHelper.token().roles(Roles.WRITE).signedWith(JwtAuthorisationHelper.unknownKey()));
        for (var token : write) {
            var headers = new HttpHeaders();
            headers.setBearerAuth(token.sign());
            expectProblem(write(headers), 401, "Token not recognised");
        }
    }

    private WebTestClient.ResponseSpec write(HttpHeaders authorisation) {
        return webTestClient
                .post()
                .uri(TestOnlyResource.PATH)
                .headers(headers -> headers.addAll(authorisation))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"text\": \"written\"}")
                .exchange();
    }
}
