package uk.gov.business.fundingvalidator.resource;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import uk.gov.business.fundingvalidator.constants.CheckProblem;
import uk.gov.business.fundingvalidator.constants.CheckState;
import uk.gov.business.fundingvalidator.constants.Roles;
import uk.gov.business.fundingvalidator.dto.Check;
import uk.gov.business.fundingvalidator.dto.CheckGroupList;
import uk.gov.business.fundingvalidator.dto.NewCheck;
import uk.gov.business.fundingvalidator.integration.IntegrationTestBase;
import uk.gov.business.fundingvalidator.jpa.repository.CheckRepository;
import uk.gov.business.fundingvalidator.service.CheckQueue;
import uk.gov.business.fundingvalidator.service.CheckService;
import uk.gov.business.fundingvalidator.service.RequestedBy;

@DisplayName("/v1/checks")
@ExtendWith(OutputCaptureExtension.class)
class CheckResourceTest extends IntegrationTestBase {

    private static final String PATH = "/v1/checks";
    private static final String PAGE = "https://funding.example/grant";
    private static final String PERSON = "team-1";

    @Autowired
    private CheckRepository repository;

    @Autowired
    private CheckQueue queue;

    @Autowired
    private JdbcClient jdbcClient;

    @BeforeEach
    void start() {
        repository.deleteAll();
    }

    @Nested
    class Security {

        @Test
        void readingNeedsTokenWithTheReadRole() {
            assertSecured(PATH + "/" + UUID.randomUUID());
            assertSecured(PATH + "/by-draft");
        }

        @Test
        void askingNeedsTheWriteRole() {
            expectProblem(
                    webTestClient
                            .post()
                            .uri(PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(new NewCheck(PAGE))
                            .exchange(),
                    401,
                    "Token required");
            expectProblem(ask(PAGE, PERSON, Roles.READ), 403, "Not allowed");
            assertThat(repository.count()).isZero();
        }
    }

    @Nested
    class Validation {

        @ParameterizedTest
        @CsvSource(
                delimiter = '|',
                value = {
                    "http://funding.example/grant | The address is not a secure web address",
                    "funding.example/grant        | The address is not a secure web address",
                    "file:///etc/passwd           | The address is not a secure web address",
                    "https:///grant               | The address has no site name, or has a user name in it",
                    "https://sam@funding.example/ | The address has no site name, or has a user name in it",
                    "https://funding.example:8443 | The address has a port number in it",
                    "https://funding.example/%zz  | The address is not written as an address should be",
                    "'  '                         | Give the address of the page to check"
                })
        void addressThatIsNotSecureWebAddressIsRefusedWithTheReason(String address, String reason) {
            expectProblem(ask(address, PERSON), 400, "Address not accepted")
                    .jsonPath("detail")
                    .isEqualTo(reason);
            assertThat(repository.count()).isZero();
        }

        // Each takes three bytes, or three characters once it is written as an address is.
        @ParameterizedTest
        @ValueSource(strings = {"a", "€", " "})
        void addressThatIsTooLongIsRefused(String character) {
            int number = character.equals("a") ? 2048 : 700;

            expectProblem(ask(PAGE + character.repeat(number) + "a", PERSON), 400, "Address not accepted")
                    .jsonPath("detail")
                    .isEqualTo("The address is too long");
            assertThat(repository.count()).isZero();
        }

        @ParameterizedTest
        @ValueSource(
                strings = {
                    "sam.jones@example.gov.uk",
                    "Sam Jones",
                    "Team-1",
                    "-team",
                    "a-reference-that-is-much-too-long-to-be-one"
                })
        void personIsRefusedUnlessGivenAsShortReference(String person, CapturedOutput output) {
            ask(PAGE, person)
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(String.class)
                    .value(body -> assertThat(body).contains("Person not given").doesNotContain(person));
            assertThat(output.getAll()).doesNotContain(person);
            assertThat(repository.count()).isZero();
        }

        @Test
        void personMustBeGiven() {
            expectProblem(ask(PAGE, null), 400, "Person not given");
        }

        @Test
        void requestThatCannotBeReadIsRefused() {
            for (var body : List.of("not json", "[]", "null")) {
                webTestClient
                        .post()
                        .uri(PATH)
                        .headers(setAuthorisation(Roles.WRITE))
                        .header(RequestedBy.HEADER, PERSON)
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(body)
                        .exchange()
                        .expectStatus()
                        .isBadRequest();
            }
        }

        @Test
        void addressThatIsLeftOutIsRefused() {
            for (var body : List.of("{}", "{\"address\": null}")) {
                expectProblem(
                                webTestClient
                                        .post()
                                        .uri(PATH)
                                        .headers(setAuthorisation(Roles.WRITE))
                                        .header(RequestedBy.HEADER, PERSON)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .bodyValue(body)
                                        .exchange(),
                                400,
                                "Address not accepted")
                        .jsonPath("detail")
                        .isEqualTo("Give the address of the page to check");
            }
        }

        @Test
        void checkThatDoesNotExistIsNotFound() {
            var id = UUID.randomUUID();
            expectProblem(get(PATH + "/" + id), 404, "Check not found")
                    .jsonPath("detail")
                    .isEqualTo("There is no check with the ID " + id);
            expectProblem(get(PATH + "/not-an-id"), 400, "Bad request");
        }

        @Test
        void onePersonCanAskForThirtyInAnHour() {
            for (int i = 0; i < CheckService.MOST_IN_AN_HOUR; i++) {
                ask(PAGE + i, PERSON).expectStatus().isAccepted();
            }
            makeOlder(PAGE + 0, Duration.ofMinutes(50));

            expectProblem(
                            ask(PAGE, PERSON)
                                    .expectHeader()
                                    .value(
                                            "Retry-After",
                                            seconds -> assertThat(Integer.parseInt(seconds))
                                                    .isBetween(9 * 60, 10 * 60)),
                            429,
                            "Too many checks")
                    .jsonPath("detail")
                    .isEqualTo("One person can ask for 30 checks in an hour. Try again later");
            // Nothing new is started for an address that is already waiting.
            ask(PAGE + 1, PERSON).expectStatus().isOk();
            ask(PAGE, "team-2").expectStatus().isAccepted();

            makeOlder(PAGE + 0, Duration.ofMinutes(11));
            ask(PAGE + "/last", PERSON).expectStatus().isAccepted();
            ask(PAGE + "/one-more", PERSON).expectStatus().isEqualTo(429);
        }
    }

    @Nested
    class HappyPath {

        @Test
        void requestIsAcceptedAtOnceAndItsStateCanBeAskedFor(CapturedOutput output) {
            var before = Instant.now().minusMillis(1);

            var response = ask("  HTTPS://Funding.example/grant?person=sam#apply ", PERSON);

            var asked =
                    response.expectStatus().isAccepted().expectBody(Check.class).returnResult();
            var check = asked.getResponseBody();
            assertThat(check).isNotNull();
            assertThat(asked.getResponseHeaders().getLocation()).hasToString(PATH + "/" + check.id());
            assertThat(check.address()).isEqualTo("https://funding.example/grant?person=sam");
            assertThat(check.state()).isEqualTo(CheckState.WAITING);
            assertThat(check.requestedBy()).isEqualTo(PERSON);
            assertThat(check.requestedAt()).isBetween(before, Instant.now());
            assertThat(read(check.id())).isEqualTo(check);
            // The service and its token are held as well, but not shown.
            var saved = repository.findById(check.id()).orElseThrow();
            assertThat(saved.getRequestedByService()).isEqualTo("funding-admin");
            assertThat(saved.getRequestedWithToken()).isNotBlank();
            assertThat(output.getAll()).doesNotContain("person=sam");
        }

        @Test
        void valuesThatAreMissingAreLeftOut() {
            var id = askFor(PAGE).id();

            get(PATH + "/" + id)
                    .expectBody()
                    .json("""
                    {"id": "%s", "address": "%s", "state": "waiting", "requestedBy": "team-1"}""".formatted(id, PAGE))
                    .jsonPath("reason")
                    .doesNotExist()
                    .jsonPath("finishedAt")
                    .doesNotExist()
                    .jsonPath("draftId")
                    .doesNotExist()
                    .jsonPath("draftState")
                    .doesNotExist();
        }

        @Test
        void askingAgainForAnAddressThatIsWaitingOrBeingCheckedGivesTheSameCheck() {
            var first = askFor(PAGE);

            assertThat(askAgain(PAGE + "#who-can-apply", "team-2")).isEqualTo(first);

            queue.startNext().orElseThrow();
            var second = askAgain(PAGE, PERSON);
            assertThat(second.id()).isEqualTo(first.id());
            assertThat(second.state()).isEqualTo(CheckState.BEING_CHECKED);
            assertThat(repository.count()).isOne();
        }

        @Test
        void addressCanBeCheckedAgainOnceItsCheckHasEnded() {
            var first = askFor(PAGE);
            queue.fail(queue.startNext().orElseThrow(), CheckProblem.NOT_FOUND, null);

            var second = askFor(PAGE);

            assertThat(second.id()).isNotEqualTo(first.id());
            var ended = read(first.id());
            assertThat(ended.state()).isEqualTo(CheckState.COULD_NOT_BE_CHECKED);
            assertThat(ended.reason()).isEqualTo(CheckProblem.NOT_FOUND);
            assertThat(ended.finishedAt()).isNotNull();
        }

        @Test
        void addressAskedForManyTimesAtOnceIsCheckedOnce() throws Exception {
            var ids = new HashSet<UUID>();
            Callable<Check> ask = () -> ask(PAGE, PERSON)
                    .expectStatus()
                    .is2xxSuccessful()
                    .expectBody(Check.class)
                    .returnResult()
                    .getResponseBody();
            try (var threads = Executors.newFixedThreadPool(8)) {
                for (var answer : threads.invokeAll(Collections.nCopies(24, ask))) {
                    ids.add(answer.get().id());
                }
            }

            assertThat(ids).hasSize(1);
            assertThat(repository.count()).isOne();
        }
    }

    @Nested
    class Listing {

        // None of these has a draft, so each is a group of its own. DraftResourceTest has those with a draft.

        @Test
        void everyCheckIsOnOnePageOfTheListNewestFirst() {
            int number = CheckService.PAGE_SIZE + 2;
            for (int i = 0; i < number; i++) {
                askFor(PAGE + i, "team-" + i % 5);
                makeOlder(PAGE + i, Duration.ofMinutes(200 - i));
            }

            CheckGroupList first = list("");
            CheckGroupList second = list("?page=2");

            assertThat(first.groups()).hasSize(CheckService.PAGE_SIZE);
            assertThat(addresses(first).getFirst()).isEqualTo(PAGE + (number - 1));
            assertThat(second.groups()).hasSize(2);
            assertThat(addresses(second)).containsExactly(PAGE + 1, PAGE + 0);
            assertThat(List.of(first, second)).allSatisfy(page -> {
                assertThat(page.total()).isEqualTo(number);
                assertThat(page.pages()).isEqualTo(2);
            });
            assertThat(list("?page=3")).isEqualTo(new CheckGroupList(List.of(), number, 2));
        }

        @Test
        void searchFindsPartOfAnAddressWhateverTheCapitals() {
            askFor("https://funding.example/Growth-Grant");
            askFor("https://funding.example/loan_100%25");
            askFor("https://other.example/loan");

            assertThat(addresses("?search=GROWTH")).containsExactly("https://funding.example/Growth-Grant");
            assertThat(addresses("?search= other.example ")).containsExactly("https://other.example/loan");
            // These are looked for as they are, and do not stand for other characters.
            assertThat(addresses("?search={search}", "_")).containsExactly("https://funding.example/loan_100%25");
            assertThat(addresses("?search={search}", "%")).containsExactly("https://funding.example/loan_100%25");
            assertThat(list("?search=nothing")).isEqualTo(new CheckGroupList(List.of(), 0, 0));
            assertThat(list("?search= ").total()).isEqualTo(3);
        }

        @Test
        void searchKeepsToWhatItFindsOnEveryPage() {
            for (int i = 0; i <= CheckService.PAGE_SIZE; i++) {
                askFor(PAGE + i, "team-" + i % 5);
            }
            askFor("https://other.example/");

            assertThat(list("?search=grant").total()).isEqualTo(CheckService.PAGE_SIZE + 1);
            assertThat(list("?search=grant").pages()).isEqualTo(2);
            assertThat(list("?search=grant&page=2").groups()).hasSize(1);
            assertThat(list("?search=grant&page=2").total()).isEqualTo(CheckService.PAGE_SIZE + 1);
        }

        @ParameterizedTest
        @CsvSource({"page, 0", "page, -1", "page, two", "page, 99999999999", "page, 2147483647", "search, '\0'"})
        void requestThatMakesNoSenseIsRefused(String name, String value) {
            expectProblem(ask(PATH + "/by-draft?" + name + "={value}", value), 400, "Bad request");
        }

        @Test
        void lastPageThatCanBeAskedForIsEmpty() {
            askFor(PAGE);

            assertThat(list("?page=" + CheckService.LAST_PAGE)).isEqualTo(new CheckGroupList(List.of(), 1, 1));
        }

        private WebTestClient.ResponseSpec ask(String address, Object... values) {
            return webTestClient
                    .get()
                    .uri(address, values)
                    .headers(setAuthorisation(Roles.READ))
                    .exchange();
        }

        private CheckGroupList list(String query, Object... values) {
            return ask(PATH + "/by-draft" + query, values)
                    .expectStatus()
                    .isOk()
                    .expectBody(CheckGroupList.class)
                    .returnResult()
                    .getResponseBody();
        }

        private List<String> addresses(String query, Object... values) {
            return addresses(list(query, values));
        }

        private static List<String> addresses(CheckGroupList list) {
            return list.groups().stream()
                    .flatMap(group -> group.checks().stream())
                    .map(Check::address)
                    .toList();
        }
    }

    @Nested
    class Deleting {

        @Test
        void needsTheWriteRole() {
            Check check = askFor(PAGE);
            queue.fail(queue.startNext().orElseThrow(), CheckProblem.NOT_FOUND, null);

            expectProblem(delete(check.id(), Roles.READ), 403, "Not allowed");

            assertThat(repository.count()).isOne();
        }

        @Test
        void checkWhosePageCouldNotBeReadIsDeleted(CapturedOutput output) {
            Check check = askFor(PAGE);
            Check other = askFor("https://funding.example/other");
            queue.fail(queue.startNext().orElseThrow(), CheckProblem.NOT_FOUND, null);

            delete(check.id(), Roles.WRITE).expectStatus().isNoContent();

            assertThat(repository.findAll()).extracting("id").containsExactly(other.id());
            assertThat(output.getAll()).contains("A check was deleted. Check: " + check.id());
            expectProblem(delete(check.id(), Roles.WRITE), 404, "Check not found");
        }

        @Test
        void checkThatHasNotEndedIsNot() {
            Check check = askFor(PAGE);

            expectProblem(delete(check.id(), Roles.WRITE), 409, "Not deleted");
            queue.startNext().orElseThrow();
            expectProblem(delete(check.id(), Roles.WRITE), 409, "Not deleted");

            assertThat(read(check.id()).state()).isEqualTo(CheckState.BEING_CHECKED);
        }

        private WebTestClient.ResponseSpec delete(UUID id, String role) {
            return webTestClient
                    .delete()
                    .uri(PATH + "/" + id)
                    .headers(setAuthorisation(role))
                    .exchange();
        }
    }

    private WebTestClient.ResponseSpec ask(@Nullable String address, @Nullable String person) {
        return ask(address, person, Roles.WRITE);
    }

    private WebTestClient.ResponseSpec ask(@Nullable String address, @Nullable String person, String role) {
        return webTestClient
                .post()
                .uri(PATH)
                .headers(setAuthorisation(role))
                .headers(headers -> {
                    if (person != null) {
                        headers.set(RequestedBy.HEADER, person);
                    }
                })
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new NewCheck(address))
                .exchange();
    }

    private Check askFor(String address) {
        return askFor(address, PERSON);
    }

    private Check askFor(String address, String person) {
        return ask(address, person)
                .expectStatus()
                .isAccepted()
                .expectBody(Check.class)
                .returnResult()
                .getResponseBody();
    }

    private Check askAgain(String address, String person) {
        return ask(address, person)
                .expectStatus()
                .isOk()
                .expectBody(Check.class)
                .returnResult()
                .getResponseBody();
    }

    private Check read(UUID id) {
        return get(PATH + "/" + id)
                .expectStatus()
                .isOk()
                .expectBody(Check.class)
                .returnResult()
                .getResponseBody();
    }

    private void makeOlder(String address, Duration by) {
        jdbcClient
                .sql(
                        "update checks set requested_at = requested_at - make_interval(secs => :seconds) where address = :address")
                .param("seconds", by.toSeconds())
                .param("address", address)
                .update();
    }
}
