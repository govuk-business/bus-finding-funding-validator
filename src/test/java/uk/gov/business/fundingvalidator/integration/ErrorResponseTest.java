package uk.gov.business.fundingvalidator.integration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import uk.gov.business.fundingvalidator.constants.Roles;

@DisplayName("Errors that every endpoint can have")
@ExtendWith(OutputCaptureExtension.class)
class ErrorResponseTest extends IntegrationTestBase {

    @Test
    void failureIsLoggedAndItsReasonIsNotSent(CapturedOutput output) {
        String body = new String(
                expectProblem(get(TestOnlyResource.FAILS), 500, "Sorry, there is a problem with the funding validator")
                        .jsonPath("detail")
                        .doesNotExist()
                        .returnResult()
                        .getResponseBodyContent());

        assertThat(body).doesNotContain(TestOnlyResource.REASON_FOR_FAILURE, "IllegalStateException");
        assertThat(output.getAll()).contains(TestOnlyResource.REASON_FOR_FAILURE);
    }

    @Test
    void pathThatDoesNotExistIsNotFoundWithTokenAndRefusedWithoutOne() {
        expectProblem(get("/v1/no-such-path"), 404, "Not found");
        expectProblem(webTestClient.get().uri("/v1/no-such-path").exchange(), 401, "Token required");
    }

    @Test
    void methodTheEndpointDoesNotHaveIsNotAllowed() {
        var response = webTestClient
                .delete()
                .uri(TestOnlyResource.PATH)
                .headers(setAuthorisation(Roles.WRITE))
                .exchange()
                .expectHeader()
                .exists("Allow");
        expectProblem(response, 405, "Method not allowed");
    }

    @Test
    void formatTheEndpointCannotSendIsNotAcceptable() {
        var response = webTestClient
                .get()
                .uri(TestOnlyResource.PATH)
                .accept(MediaType.TEXT_HTML)
                .headers(setAuthorisation())
                .exchange();
        expectProblem(response, 406, "Not acceptable");
    }

    @Test
    void bodyThatCannotBeReadIsBadRequest() {
        expectProblem(post(MediaType.APPLICATION_JSON, "{\"text\": "), 400, "Bad request");
        expectProblem(post(MediaType.TEXT_PLAIN, "text"), 415, "Unsupported media type");
    }

    private WebTestClient.ResponseSpec post(MediaType type, String body) {
        return webTestClient
                .post()
                .uri(TestOnlyResource.PATH)
                .headers(setAuthorisation(Roles.WRITE))
                .contentType(type)
                .bodyValue(body)
                .exchange();
    }
}
