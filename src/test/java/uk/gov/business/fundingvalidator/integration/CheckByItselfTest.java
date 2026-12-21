package uk.gov.business.fundingvalidator.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import uk.gov.business.fundingvalidator.constants.CheckProblem;
import uk.gov.business.fundingvalidator.constants.Roles;
import uk.gov.business.fundingvalidator.dto.Check;
import uk.gov.business.fundingvalidator.dto.NewCheck;
import uk.gov.business.fundingvalidator.jpa.repository.CheckRepository;
import uk.gov.business.fundingvalidator.service.RequestedBy;

/**
 * Leaves the validator to do a check by itself, as it does when it is running. In the other tests it does not, so that
 * they can do each step themselves. It is stopped afterwards, so that it does not do their checks as well.
 */
@TestPropertySource(properties = {"funding-validator.checks.first-looked-for-after=100ms"})
@DirtiesContext
class CheckByItselfTest extends IntegrationTestBase {

    @Autowired
    private CheckRepository repository;

    @BeforeEach
    @AfterEach
    void removeChecks() {
        repository.deleteAllInBatch();
    }

    @Test
    void checksAreDoneOneAfterAnotherWithNothingToStartThem() throws Exception {
        var first = ask("https://funding.example/grant");
        var second = ask("https://funding.example/loan");

        for (var check : new Check[] {first, second}) {
            var giveUpAt = Instant.now().plus(Duration.ofSeconds(30));
            while (read(check).finishedAt() == null && Instant.now().isBefore(giveUpAt)) {
                Thread.sleep(100);
            }
            // No page can be fetched, as there is no contact address.
            assertThat(read(check).reason()).isEqualTo(CheckProblem.FETCHING_NOT_SET_UP);
        }
    }

    private Check ask(String address) {
        return webTestClient
                .post()
                .uri("/v1/checks")
                .headers(setAuthorisation(Roles.WRITE))
                .header(RequestedBy.HEADER, "team-1")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new NewCheck(address))
                .exchange()
                .expectBody(Check.class)
                .returnResult()
                .getResponseBody();
    }

    private Check read(Check check) {
        return get("/v1/checks/" + check.id())
                .expectBody(Check.class)
                .returnResult()
                .getResponseBody();
    }
}
