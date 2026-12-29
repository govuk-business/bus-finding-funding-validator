package uk.gov.business.fundingvalidator.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.ObjectNode;
import uk.gov.business.fundingvalidator.constants.CheckProblem;
import uk.gov.business.fundingvalidator.constants.CheckState;
import uk.gov.business.fundingvalidator.constants.DraftState;
import uk.gov.business.fundingvalidator.constants.Mark;
import uk.gov.business.fundingvalidator.constants.MatchReason;
import uk.gov.business.fundingvalidator.constants.Roles;
import uk.gov.business.fundingvalidator.dto.Check;
import uk.gov.business.fundingvalidator.dto.CheckGroup;
import uk.gov.business.fundingvalidator.dto.CheckGroupList;
import uk.gov.business.fundingvalidator.dto.CheckList;
import uk.gov.business.fundingvalidator.dto.Draft;
import uk.gov.business.fundingvalidator.dto.DraftAnswers;
import uk.gov.business.fundingvalidator.dto.DraftsReadAgain;
import uk.gov.business.fundingvalidator.dto.LikelyMatches;
import uk.gov.business.fundingvalidator.dto.NewCheck;
import uk.gov.business.fundingvalidator.dto.Publishing;
import uk.gov.business.fundingvalidator.dto.RejectedBefore;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotAvailableException;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotSetUpException;
import uk.gov.business.fundingvalidator.fundingdata.PublishedScheme;
import uk.gov.business.fundingvalidator.fundingdata.StandInFundingData;
import uk.gov.business.fundingvalidator.integration.IntegrationTestBase;
import uk.gov.business.fundingvalidator.jpa.CheckEntity;
import uk.gov.business.fundingvalidator.jpa.repository.CheckRepository;
import uk.gov.business.fundingvalidator.jpa.repository.DraftRepository;
import uk.gov.business.fundingvalidator.jpa.repository.PageFetchRepository;
import uk.gov.business.fundingvalidator.page.PageLimits;
import uk.gov.business.fundingvalidator.page.PageReader;
import uk.gov.business.fundingvalidator.page.SiteClient;
import uk.gov.business.fundingvalidator.page.StandInSite;
import uk.gov.business.fundingvalidator.service.CheckQueue;
import uk.gov.business.fundingvalidator.service.CheckService;
import uk.gov.business.fundingvalidator.service.CheckWorker;
import uk.gov.business.fundingvalidator.service.DraftService;
import uk.gov.business.fundingvalidator.service.PageCopyRemover;
import uk.gov.business.fundingvalidator.service.PageFetchService;
import uk.gov.business.fundingvalidator.service.RequestedBy;

// The pages come from a stand-in site, and the funding data from a stand-in for the API with its real specification.
@DisplayName("/v1/drafts")
@ExtendWith(OutputCaptureExtension.class)
class DraftResourceTest extends IntegrationTestBase {

    private static final String PAGE = "https://funding.example/grant";
    private static final String OTHER_PAGE = "https://funding.example/grant/who-can-apply";
    private static final String PERSON = "team-1";
    private static final PageLimits QUICK = new PageLimits(
            Duration.ofMillis(1),
            PageLimits.USUAL.request(),
            Duration.ofMillis(1),
            PageLimits.USUAL.whole(),
            PageLimits.USUAL.bytes());

    @Autowired
    private CheckRepository checks;

    @Autowired
    private DraftRepository drafts;

    @Autowired
    private PageFetchRepository fetches;

    @Autowired
    private CheckQueue queue;

    @Autowired
    private DraftService draftService;

    @Autowired
    private PageCopyRemover copyRemover;

    @Autowired
    private StandInFundingData fundingData;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcClient jdbcClient;

    private StandInSite site;
    private SiteClient client;
    private CheckWorker worker;

    @BeforeEach
    void start() {
        checks.deleteAll();
        drafts.deleteAll();
        jdbcClient.sql("delete from ai_readings").update();
        fetches.deleteAllInBatch();
        fundingData.reset();
        site = new StandInSite()
                .page(
                        PAGE,
                        "<h1>Growth Grant</h1><p>Provided by: Example Council</p><p>Closing date: 31 March 2027</p>")
                .page(OTHER_PAGE, "<h1>Who can apply</h1><p>Closing date: 30 April 2027</p>");
        client = site.client("https://www.example.org/contact", QUICK);
        worker = new CheckWorker(queue, new PageFetchService(new PageReader(client, QUICK), fetches), draftService);
    }

    @AfterEach
    void stop() throws Exception {
        fundingData.reset();
        checks.deleteAll();
        drafts.deleteAll();
        // Other tests delete the fetches, which these point to.
        jdbcClient.sql("delete from ai_readings").update();
        client.close();
        site.close();
    }

    @Nested
    class Security {

        @Test
        void readingNeedsTokenWithTheReadRole() {
            assertSecured("/v1/drafts/" + UUID.randomUUID());
        }

        @Test
        void answeringNeedsTheWriteRole() {
            String path = "/v1/drafts/" + UUID.randomUUID() + "/answers";
            var body = new DraftAnswers(0, Map.of());
            expectProblem(
                    webTestClient
                            .put()
                            .uri(path)
                            .headers(setAuthorisation(Roles.READ))
                            .contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(body)
                            .exchange(),
                    403,
                    "Not allowed");
            expectProblem(
                    webTestClient
                            .put()
                            .uri(path)
                            .contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(body)
                            .exchange(),
                    401,
                    "Token required");
        }

        @ParameterizedTest
        @ValueSource(strings = {"approve", "published", "not-published", "reject"})
        void decidingNeedsTheWriteRole(String decision) {
            String path = "/v1/drafts/" + UUID.randomUUID() + "/" + decision;
            String body = "{\"version\": 0, \"schemeId\": \"a-grant\", \"reason\": \"Not a scheme\"}";
            expectProblem(
                    webTestClient
                            .post()
                            .uri(path)
                            .headers(setAuthorisation(Roles.READ))
                            .contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(body)
                            .exchange(),
                    403,
                    "Not allowed");
            expectProblem(
                    webTestClient
                            .post()
                            .uri(path)
                            .contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(body)
                            .exchange(),
                    401,
                    "Token required");
        }

        @Test
        void readingAgainNeedsTheWriteRole() {
            expectProblem(readAgain(Roles.READ), 403, "Not allowed");
            expectProblem(webTestClient.post().uri("/v1/drafts/read-again").exchange(), 401, "Token required");
        }
    }

    @Nested
    class BuildingDraft {

        @Test
        void pageThatIsReadStartsDraftThatCanBeSeen() {
            var check = askFor(PAGE, null);
            worker.run();

            var checked = read(check);
            assertThat(checked.state()).isEqualTo(CheckState.READY_FOR_REVIEW);
            assertThat(checked.draftId()).isNotNull();
            var draft = draft(checked.draftId());
            assertThat(draft.state()).isEqualTo(DraftState.WAITING_FOR_REVIEW);
            assertThat(draft.pages()).extracting(Draft.Page::checkId).containsExactly(check.id());
            assertThat(draft.items().get("name").mark()).isEqualTo(Mark.CLEAR);
            assertThat(draft.items().get("closesOn").values().getFirst().value())
                    .hasToString("\"2027-03-31\"");
            assertThat(draft.items()
                            .get("closesOn")
                            .values()
                            .getFirst()
                            .evidence()
                            .getFirst()
                            .address())
                    .isEqualTo(PAGE);
            assertThat(draft.suggestedId()).isEqualTo("example-council-growth-grant");
            assertThat(draft.missing()).contains("id", "type", "url", "eligibility");
        }

        @Test
        void furtherPageIsAddedToTheDraftAndTheirValuesAreBroughtTogether() {
            UUID draftId = draftFrom(PAGE);

            var second = askFor(OTHER_PAGE, draftId);
            assertThat(second.draftId()).isEqualTo(draftId);
            worker.run();

            assertThat(read(second).draftId()).isEqualTo(draftId);
            var draft = draft(draftId);
            assertThat(draft.pages()).extracting(Draft.Page::address).containsExactly(PAGE, OTHER_PAGE);
            var closesOn = draft.items().get("closesOn");
            assertThat(closesOn.mark()).isEqualTo(Mark.UNCLEAR);
            assertThat(closesOn.values())
                    .extracting(value -> value.evidence().getFirst().address())
                    .containsExactly(PAGE, OTHER_PAGE);
            assertThat(drafts.count()).isOne();
            assertThat(draft.missing()).contains("id", "type", "url", "eligibility");
        }

        @Test
        void pageThatIsAlreadyOneOfTheDraftsIsNotFetchedAgain() {
            UUID draftId = draftFrom(PAGE);
            int asked = site.asked().size();

            var again = ask(PAGE, draftId)
                    .expectStatus()
                    .isOk()
                    .expectBody(Check.class)
                    .returnResult();
            worker.run();

            assertThat(again.getResponseBody().draftId()).isEqualTo(draftId);
            assertThat(site.asked()).hasSize(asked);
            assertThat(checks.count()).isOne();
        }

        @Test
        void checkForDraftThatHasBeenDecidedSinceStartsNewDraft() {
            UUID draftId = draftFrom(PAGE);
            var second = askFor(OTHER_PAGE, draftId);
            setState(draftId, DraftState.APPROVED);

            worker.run();

            assertThat(read(second).draftId()).isNotNull().isNotEqualTo(draftId);
            assertThat(draft(read(second).draftId()).pages()).hasSize(1);
        }

        @Test
        void checkSaysWhenTheFundingDataApiIsNotSetUp() {
            fundingData.fail(new FundingDataNotSetUpException());
            var check = askFor(PAGE, null);

            worker.run();

            assertThat(read(check).state()).isEqualTo(CheckState.COULD_NOT_BE_CHECKED);
            assertThat(read(check).reason()).isEqualTo(CheckProblem.FUNDING_DATA_NOT_SET_UP);
            assertThat(read(check).draftId()).isNull();
            assertThat(drafts.count()).isZero();
        }

        @Test
        void checkIsTriedAgainWhenTheDraftCannotBeBuilt(CapturedOutput output) {
            fundingData.fail(new IllegalStateException("Broken"));
            var check = askFor(PAGE, null);

            worker.run();

            var waiting = checks.findById(check.id()).orElseThrow();
            assertThat(waiting.getState()).isEqualTo(CheckState.WAITING);
            // Tried again later, as after an error in the validator.
            assertThat(waiting.getStartAfter()).isAfter(Instant.now().plusSeconds(30));
            assertThat(waiting.getPageFetchId()).isNotNull();
            assertThat(output.getAll()).contains("A draft could not be built. Check: " + check.id());
            assertThat(waiting.getDraftId()).isNull();
            assertThat(drafts.count()).isZero();
        }

        @Test
        void checkTakenOverByAnotherRunIsNotAddedByThisOne() {
            var check = askFor(PAGE, null);
            var started = queue.startNext().orElseThrow();
            var fetch = new PageFetchService(new PageReader(client, QUICK), fetches).fetch(PAGE);
            // Another run started it again meanwhile.
            jdbcClient.sql("update checks set version = version + 1").update();

            assertThatThrownBy(() -> draftService.addPage(started, fetch))
                    .isInstanceOf(ObjectOptimisticLockingFailureException.class)
                    .satisfies(e -> assertThat(((ObjectOptimisticLockingFailureException) e).getPersistentClassName())
                            .isEqualTo(CheckEntity.class.getName()));
            assertThat(read(check).state()).isEqualTo(CheckState.BEING_CHECKED);
            assertThat(drafts.count()).isZero();
        }

        @Test
        void checkIsTriedAgainWhenTheFundingDataApiCannotBeRead() {
            fundingData.fail(new FundingDataNotAvailableException("Down"));
            var check = askFor(PAGE, null);

            worker.run();
            assertThat(read(check).state()).isEqualTo(CheckState.WAITING);

            fundingData.reset();
            endWait(check.id());
            worker.run();
            assertThat(read(check).state()).isEqualTo(CheckState.READY_FOR_REVIEW);
            assertThat(drafts.count()).isOne();
        }

        @Test
        void copiesOfDraftsPagesAreKeptWhetherOrNotDecidedAndOthersRemovedAfterNinetyDays() {
            UUID waiting = draftFrom(PAGE);
            site.page(PAGE + "/approved", "<h1>Approved Grant</h1>");
            UUID approved = draftFrom(PAGE + "/approved");
            setState(approved, DraftState.APPROVED);
            var other = new PageFetchService(new PageReader(client, QUICK), fetches).fetch(OTHER_PAGE);
            // Read for a draft, but never added to it, so it is removed like any other copy.
            fundingData.fail(new FundingDataNotSetUpException());
            site.page(PAGE + "/not-added", "<h1>Not added</h1>");
            var notAdded = askFor(PAGE + "/not-added", waiting);
            worker.run();
            UUID notAddedFetch = checks.findById(notAdded.id()).orElseThrow().getPageFetchId();
            assertThat(notAddedFetch).isNotNull();
            ageCopies(89);

            copyRemover.remove();
            assertThat(fetches.findById(other.getId()).orElseThrow().getCopy()).isNotNull();

            ageCopies(366);
            copyRemover.remove();

            assertThat(fetches.findById(other.getId()).orElseThrow().getCopy()).isNull();
            assertThat(fetches.findById(notAddedFetch).orElseThrow().getCopy()).isNull();
            assertThat(copyOfFirstPage(waiting)).contains("Growth Grant");
            assertThat(copyOfFirstPage(approved)).contains("Approved Grant");

            // So the draft can still be built again.
            fundingData.reset();
            var again = readAgain(Roles.WRITE)
                    .expectStatus()
                    .isOk()
                    .expectBody(DraftsReadAgain.class)
                    .returnResult()
                    .getResponseBody();
            assertThat(again).isEqualTo(new DraftsReadAgain(1, 0));
        }
    }

    @Nested
    class AddingPage {

        @Test
        void pageCannotBeAddedToDraftThatHasBeenDecided() {
            UUID draftId = draftFrom(PAGE);
            for (var state : List.of(DraftState.BEING_PUBLISHED, DraftState.APPROVED, DraftState.REJECTED)) {
                setState(draftId, state);

                expectProblem(ask(OTHER_PAGE, draftId), 409, "Page not added")
                        .jsonPath("detail")
                        .isEqualTo("The draft is no longer waiting for review, so no page can be added");
            }
            assertThat(checks.count()).isOne();
        }

        @Test
        void draftThatDoesNotExistIsNotFound() {
            UUID id = UUID.randomUUID();

            expectProblem(ask(PAGE, id), 404, "Draft not found");
            expectProblem(get("/v1/drafts/" + id), 404, "Draft not found");
            assertThat(checks.count()).isZero();
        }

        @Test
        void pageBeingCheckedForAnotherDraftIsNotAdded() {
            UUID draftId = draftFrom(PAGE);
            askFor(OTHER_PAGE, null);

            expectProblem(ask(OTHER_PAGE, draftId), 409, "Page not added");
        }

        @Test
        void pagesStillToBeCheckedCountTowardsTheMost() {
            UUID draftId = draftFrom(PAGE);
            for (int i = 2; i <= DraftService.MOST_PAGES; i++) {
                askFor(PAGE + "/part-" + i, draftId);
            }

            expectProblem(ask(PAGE + "/one-more", draftId), 409, "Page not added");
            // One waiting for the draft is the answer.
            ask(PAGE + "/part-2", draftId).expectStatus().isOk();
        }

        @Test
        void draftHasAtMostTenPages() {
            UUID draftId = draftFrom(PAGE);
            for (int i = 2; i <= DraftService.MOST_PAGES; i++) {
                String page = PAGE + "/part-" + i;
                site.page(page, "<h1>Part " + i + "</h1>");
                askFor(page, draftId);
                worker.run();
            }
            assertThat(draft(draftId).pages()).hasSize(DraftService.MOST_PAGES);

            site.page(PAGE + "/one-more", "<h1>One more</h1>");
            expectProblem(ask(PAGE + "/one-more", draftId), 409, "Page not added");
            // One already in it is still answered.
            ask(PAGE, draftId).expectStatus().isOk();
        }
    }

    @Nested
    class ReadingAgain {

        @Test
        void draftsWaitingForReviewAreBuiltAgainAndCorrectionsAreKept() {
            UUID waiting = draftFrom(PAGE);
            UUID approved = draftFrom(OTHER_PAGE);
            setState(approved, DraftState.APPROVED);
            jdbcClient
                    .sql(
                            "update drafts set content = jsonb_set(content, '{items,closesOn,correction}', '\"2027-05-31\"')")
                    .update();
            var approvedBefore = draft(approved);
            fundingData.changeSpecification(specification -> {
                ((ObjectNode) specification.at("/components/schemas/Scheme/properties"))
                        .putObject("carbonReduction")
                        .put("type", "boolean");
                return specification;
            });

            var result = readAgain(Roles.WRITE)
                    .expectStatus()
                    .isOk()
                    .expectBody(DraftsReadAgain.class)
                    .returnResult()
                    .getResponseBody();

            assertThat(result).isEqualTo(new DraftsReadAgain(1, 0));
            var built = draft(waiting);
            assertThat(built.items().get("carbonReduction").mark()).isEqualTo(Mark.FOR_PERSON_TO_DECIDE);
            assertThat(built.items().get("closesOn").correction()).hasToString("\"2027-05-31\"");
            assertThat(built.items().get("closesOn").values().getFirst().value())
                    .hasToString("\"2027-03-31\"");
            assertThat(draft(approved).items()).doesNotContainKey("carbonReduction");
            assertThat(draft(approved).builtAt()).isEqualTo(approvedBefore.builtAt());
        }

        @Test
        void nothingIsBuiltAgainWhenTheFundingDataApiCannotBeRead() {
            UUID draftId = draftFrom(PAGE);
            var before = draft(draftId);
            fundingData.fail(new FundingDataNotAvailableException("Down"));

            expectProblem(readAgain(Roles.WRITE), 503, "Funding data not available");

            assertThat(draft(draftId).builtAt()).isEqualTo(before.builtAt());
        }
    }

    @Nested
    class Answering {

        @Test
        void answersAreKeptWithTheDraftIncludingBlanksLeftOnPurpose() {
            UUID draftId = draftFrom(PAGE);
            var before = draft(draftId);

            send(draftId, """
                    {"version": %d, "answers": {"type": "grant", "closesOn": null, "sectors": ["creative"],
                      "amount": {"min": 1000, "max": null}, "matchFundingRequired": false, "matchFundingPercent": 50}}""".formatted(before.version())).expectStatus().isNoContent();

            var after = draft(draftId);
            assertThat(after.version()).isGreaterThan(before.version());
            assertThat(after.items().get("type").correction()).hasToString("\"grant\"");
            assertThat(after.items().get("closesOn").answered()).isTrue();
            assertThat(after.items().get("closesOn").correction()).isNull();
            // No limit is not the same as no answer, so the null is kept.
            var amount = after.items().get("amount").correction();
            assertThat(amount.has("max")).isTrue();
            assertThat(amount.get("max").isNull()).isTrue();
            assertThat(after.items().get("areas").answered()).isFalse();
            assertThat(after.missing()).doesNotContain("type").contains("summary");
        }

        @Test
        void answersAreKeptWhenAPageIsAdded() {
            UUID draftId = draftFrom(PAGE);
            answer(draftId, "{\"closesOn\": null, \"type\": \"grant\"}")
                    .expectStatus()
                    .isNoContent();

            askFor(OTHER_PAGE, draftId);
            worker.run();

            var after = draft(draftId);
            assertThat(after.pages()).hasSize(2);
            assertThat(after.items().get("closesOn").answered()).isTrue();
            assertThat(after.items().get("closesOn").values()).hasSize(2);
            assertThat(after.items().get("type").correction()).hasToString("\"grant\"");
        }

        @Test
        void laterAnswersTakeThePlaceOfEarlierOnes() {
            UUID draftId = draftFrom(PAGE);
            answer(draftId, "{\"type\": \"grant\", \"fees\": null}")
                    .expectStatus()
                    .isNoContent();

            answer(draftId, "{\"type\": \"loan\"}").expectStatus().isNoContent();

            assertThat(draft(draftId).items().get("type").correction()).hasToString("\"loan\"");
            assertThat(draft(draftId).items().get("fees").answered()).isFalse();
        }

        @Test
        void answerIsKeptForADataItemAddedToTheApiSinceTheDraftWasBuilt() {
            UUID draftId = draftFrom(PAGE);
            fundingData.changeSpecification(specification -> {
                ((ObjectNode) specification.at("/components/schemas/Scheme/properties"))
                        .putObject("carbonReduction")
                        .put("type", "boolean");
                return specification;
            });

            answer(draftId, "{\"carbonReduction\": true}").expectStatus().isNoContent();

            assertThat(draft(draftId).items().get("carbonReduction").correction())
                    .hasToString("true");
        }

        // The draft is read before the other change is saved, and written after it.
        @Test
        void answersAreNotKeptIfTheDraftChangesWhileTheyAreBeingSaved() {
            UUID draftId = draftFrom(PAGE);
            String body = "{\"version\": %d, \"answers\": {\"type\": \"loan\"}}"
                    .formatted(draft(draftId).version());

            var answering = Objects.requireNonNull(transaction.execute(_ -> {
                jdbcClient.sql("update drafts set version = version + 1").update();
                var sent = CompletableFuture.supplyAsync(() -> send(draftId, body));
                waitUntilHeldUp();
                return sent;
            }));

            expectProblem(answering.join(), 409, "Draft not changed");
            assertThat(draft(draftId).items().get("type").answered()).isFalse();
        }

        @Test
        void answersForAnEarlierVersionAreNotKept() {
            UUID draftId = draftFrom(PAGE);
            int version = draft(draftId).version();
            answer(draftId, "{\"type\": \"grant\"}").expectStatus().isNoContent();

            expectProblem(
                    send(draftId, "{\"version\": %d, \"answers\": {\"type\": \"loan\"}}".formatted(version)),
                    409,
                    "Draft not changed");
            assertThat(draft(draftId).items().get("type").correction()).hasToString("\"grant\"");
        }

        @Test
        void decidedDraftTakesNoAnswers() {
            UUID draftId = draftFrom(PAGE);
            setState(draftId, DraftState.REJECTED);

            expectProblem(answer(draftId, "{\"type\": \"loan\"}"), 409, "Draft not changed");
        }

        @ParameterizedTest
        @ValueSource(
                strings = {
                    "{\"colour\": \"red\"}",
                    "{\"closesOn\": 2027}",
                    "{\"sectors\": \"creative\"}",
                    "{\"amount\": 1000}",
                    "{\"matchFundingPercent\": 12.5}",
                    "{\"matchFundingRequired\": \"yes\"}",
                    "{\"name\": \" \"}",
                    "{\"sectors\": []}",
                    "{\"areas\": {}}",
                    "{\"amount\": {\"min\": \"1000\"}}"
                })
        void answerThatIsNotADataItemOrNotOfItsKindIsNotKept(String answers) {
            UUID draftId = draftFrom(PAGE);
            var before = draft(draftId);

            expectProblem(answer(draftId, answers), 400, "Answers not accepted");
            assertThat(draft(draftId).version()).isEqualTo(before.version());
        }

        @ParameterizedTest
        @ValueSource(strings = {"{\"answers\": {}}", "{\"version\": 1}", "{\"version\": 1, \"answers\": null}"})
        void versionAndAnswersMustBothBeSent(String body) {
            expectProblem(send(draftFrom(PAGE), body), 400, "Bad request");
        }

        @Test
        void draftThatDoesNotExistIsNotFound() {
            expectProblem(send(UUID.randomUUID(), "{\"version\": 1, \"answers\": {}}"), 404, "Draft not found");
        }

        @Test
        void nothingIsKeptWhenTheFundingDataApiCannotBeRead() {
            UUID draftId = draftFrom(PAGE);
            int version = draft(draftId).version();
            fundingData.fail(new FundingDataNotAvailableException("Down"));

            expectProblem(
                    send(draftId, "{\"version\": %d, \"answers\": {\"type\": \"loan\"}}".formatted(version)),
                    503,
                    "Funding data not available");
            assertThat(draft(draftId).items().get("type").answered()).isFalse();
        }
    }

    @Nested
    class LikelyMatchesOfDraft {

        // The draft from PAGE is "Growth Grant" from "Example Council".

        @Test
        void publishedSchemeAtTheSamePageIsALikelyMatch() {
            fundingData.publish(
                    new PublishedScheme("listed-grant", "Listed Under Another Name", "Someone", PAGE + "/"),
                    new PublishedScheme("energy-grant", "Energy Efficiency Grant", "Example Council", null));
            UUID draftId = draftFrom(PAGE);

            assertThat(draft(draftId).likelyMatches().published())
                    .containsExactly(new LikelyMatches.Published(
                            "listed-grant",
                            "Listed Under Another Name",
                            "Someone",
                            PAGE + "/",
                            MatchReason.SAME_ADDRESS));
        }

        @Test
        void publishedSchemesWithSimilarNamesAreLikelyMatchesTheSameProviderFirst() {
            UUID draftId = draftFrom(PAGE);
            fundingData.publish(
                    new PublishedScheme(
                            "growth-grant-hub", "Growth Grants", "Growth Hub", "https://hub.example/growth"),
                    new PublishedScheme(
                            "example-growth-grant",
                            "Growth Grant (2027)",
                            "Example City Council",
                            "https://example.org/growth"));

            assertThat(draft(draftId).likelyMatches().published())
                    .extracting(LikelyMatches.Published::id, LikelyMatches.Published::reason)
                    .containsExactly(
                            tuple("example-growth-grant", MatchReason.SAME_PROVIDER_AND_SIMILAR_NAME),
                            tuple("growth-grant-hub", MatchReason.SIMILAR_NAME));
        }

        @Test
        void otherDraftsWaitingForReviewAreLikelyMatchesButNotDecidedOnes() {
            UUID first = draftFrom(PAGE);
            UUID second = draftFrom(PAGE);
            UUID decided = draftFrom(PAGE);
            setState(decided, DraftState.REJECTED);

            var matches = draft(first).likelyMatches();
            assertThat(matches.published()).isEmpty();
            assertThat(matches.waitingForReview())
                    .containsExactly(new LikelyMatches.WaitingForReview(
                            second, "Growth Grant", "Example Council", List.of(PAGE), MatchReason.SAME_ADDRESS));

            // It may not be on the published list yet.
            setState(second, DraftState.BEING_PUBLISHED);
            assertThat(draft(first).likelyMatches().waitingForReview())
                    .extracting(LikelyMatches.WaitingForReview::draftId)
                    .containsExactly(second);
        }

        @Test
        void draftWithNoLikelyMatchSaysSo() {
            fundingData.publish(new PublishedScheme(
                    "energy-grant", "Energy Efficiency Grant", "Example Council", "https://example.org/energy"));
            UUID draftId = draftFrom(OTHER_PAGE);
            draftFrom(PAGE);

            var matches = draft(draftId).likelyMatches();
            assertThat(matches.published()).isEmpty();
            assertThat(matches.waitingForReview()).isEmpty();
        }

        @Test
        void draftIsStillShownWhenThePublishedListCannotBeRead(CapturedOutput output) {
            UUID first = draftFrom(PAGE);
            UUID second = draftFrom(PAGE);

            fundingData.fail(new FundingDataNotAvailableException("Down"));
            var matches = draft(first).likelyMatches();
            assertThat(matches.published()).isNull();
            assertThat(matches.waitingForReview())
                    .extracting(LikelyMatches.WaitingForReview::draftId)
                    .containsExactly(second);
            assertThat(output)
                    .contains("The published list could not be read, so a draft is shown without it. Draft: " + first
                            + ", reason: Down");

            fundingData.fail(new FundingDataNotSetUpException());
            assertThat(draft(first).likelyMatches().published()).isNull();
        }

        @Test
        void aPersonsCorrectionIsWhatIsCompared() {
            UUID draftId = draftFrom(PAGE);
            jdbcClient
                    .sql(
                            "update drafts set content = jsonb_set(content, '{items,name,correction}', '\"Shop Front Grant\"')"
                                    + " where id = :id")
                    .param("id", draftId)
                    .update();
            fundingData.publish(
                    new PublishedScheme("growth", "Growth Grant", "Someone", null),
                    new PublishedScheme("shop-front", "Shop Front Grant", "Someone", null));

            assertThat(draft(draftId).likelyMatches().published())
                    .extracting(LikelyMatches.Published::id)
                    .containsExactly("shop-front");
        }

        @Test
        void correctedPageOrProviderIsWhatIsCompared() {
            UUID draftId = draftFrom(PAGE);
            correct(draftId, "url", "https://example.org/the-grant");
            correct(draftId, "provider", "Other Body");
            fundingData.publish(
                    new PublishedScheme("at-the-page", "Something Else", "Someone", "https://example.org/the-grant"),
                    new PublishedScheme("other-body", "Growth Grant", "Other Body", null),
                    new PublishedScheme("example", "Growth Grant", "Example Council", null));

            assertThat(draft(draftId).likelyMatches().published())
                    .extracting(LikelyMatches.Published::id, LikelyMatches.Published::reason)
                    .containsExactly(
                            tuple("at-the-page", MatchReason.SAME_ADDRESS),
                            tuple("other-body", MatchReason.SAME_PROVIDER_AND_SIMILAR_NAME),
                            tuple("example", MatchReason.SIMILAR_NAME));
        }

        @Test
        void atMostTenAreGivenMostAlikeFirst() {
            UUID draftId = draftFrom(PAGE);
            var published = new ArrayList<PublishedScheme>();
            for (int i = 10; i < 22; i++) {
                published.add(new PublishedScheme("grant-" + i, "Growth Grant Scheme", "Someone", null));
            }
            published.add(new PublishedScheme("exact", "Growth Grant", "Someone", null));
            fundingData.publish(published.toArray(PublishedScheme[]::new));

            assertThat(draft(draftId).likelyMatches().published())
                    .extracting(LikelyMatches.Published::id)
                    .hasSize(LikelyMatches.MOST)
                    .startsWith("exact", "grant-10", "grant-11");
        }

        @Test
        void decidedDraftHasNoneAndTheApiIsNotAsked() {
            UUID draftId = draftFrom(PAGE);
            setState(draftId, DraftState.APPROVED);
            fundingData.fail(new IllegalStateException("Should not be asked"));

            assertThat(draft(draftId).likelyMatches()).isNull();
        }

        @Test
        void theApiIsNotAskedForADraftThatDoesNotExist() {
            fundingData.fail(new IllegalStateException("Should not be asked"));

            expectProblem(get("/v1/drafts/" + UUID.randomUUID()), 404, "Draft not found");
        }
    }

    @Nested
    class Deciding {

        @Test
        void approvedDraftIsBeingPublishedUntilTheSchemeIsKnownToBe() {
            UUID draftId = draftFrom(PAGE);

            approve(draftId, "growth-grant").expectStatus().isOk();

            var draft = draft(draftId);
            assertThat(draft.state()).isEqualTo(DraftState.BEING_PUBLISHED);
            var decision = Objects.requireNonNull(draft.decision());
            assertThat(decision.decidedBy()).isEqualTo(PERSON);
            assertThat(decision.decidedAt()).isBetween(Instant.now().minusSeconds(60), Instant.now());
            assertThat(decision.schemeId()).isEqualTo("growth-grant");
            assertThat(decision.reason()).isNull();
            assertThat(draft.likelyMatches()).isNull();
            assertThat(draft.rejectedBefore()).isNull();
            assertThat(jdbcClient
                            .sql("select decided_by_service from drafts")
                            .query(String.class)
                            .single())
                    .isEqualTo("funding-admin");

            say(draftId, "published").expectStatus().isNoContent();

            assertThat(draft(draftId).state()).isEqualTo(DraftState.APPROVED);
            assertThat(draft(draftId).decision()).isEqualTo(decision);
            // The copy it was made from is still there.
            assertThat(copyOfFirstPage(draftId)).contains("Growth Grant");
        }

        @Test
        void sayingTwiceThatItIsPublishedChangesNothing() {
            UUID draftId = draftFrom(PAGE);
            approve(draftId, "growth-grant").expectStatus().isOk();
            say(draftId, "published").expectStatus().isNoContent();
            var before = draft(draftId);

            say(draftId, "published").expectStatus().isNoContent();

            assertThat(draft(draftId)).isEqualTo(before);
            expectProblem(say(draftId, "not-published"), 409, "Draft not changed");
        }

        @Test
        void draftWhoseSchemeWasRefusedCanBeChangedAndApprovedAgain() {
            UUID draftId = draftFrom(PAGE);
            answer(draftId, "{\"type\": \"grant\"}").expectStatus().isNoContent();
            approve(draftId, "growth-grant").expectStatus().isOk();

            say(draftId, "not-published").expectStatus().isNoContent();

            var draft = draft(draftId);
            assertThat(draft.state()).isEqualTo(DraftState.WAITING_FOR_REVIEW);
            assertThat(draft.decision()).isNull();
            assertThat(draft.items().get("type").correction()).hasToString("\"grant\"");
            answer(draftId, "{\"type\": \"loan\"}").expectStatus().isNoContent();
            approve(draftId, "growth-loan").expectStatus().isOk();
            assertThat(Objects.requireNonNull(draft(draftId).decision()).schemeId())
                    .isEqualTo("growth-loan");
        }

        @Test
        void approvalAnswersWithTheVersionItIsKnownBy() {
            UUID draftId = draftFrom(PAGE);

            int version = approve(draftId, "growth-grant")
                    .expectStatus()
                    .isOk()
                    .expectBody(Publishing.class)
                    .returnResult()
                    .getResponseBody()
                    .version();

            assertThat(version).isEqualTo(draft(draftId).version());
            expectProblem(decide(draftId, "published", "{}", null), 400, "Bad request");
        }

        // Otherwise the draft would be open while its scheme is published, and could be published again with another
        // ID.
        @ParameterizedTest
        @ValueSource(strings = {"published", "not-published"})
        void lateMessageAboutAnEarlierApprovalDoesNotChangeALaterOne(String outcome) {
            UUID draftId = draftFrom(PAGE);
            approve(draftId, "growth-grant").expectStatus().isOk();
            int first = draft(draftId).version();
            say(draftId, "not-published").expectStatus().isNoContent();
            approve(draftId, "growth-grant").expectStatus().isOk();
            var before = draft(draftId);

            expectProblem(say(draftId, outcome, first), 409, "Draft not changed")
                    .jsonPath("detail")
                    .isEqualTo("The draft has been approved again since");

            assertThat(draft(draftId)).isEqualTo(before);
        }

        // Each reads the draft before the other has saved.
        @Test
        void twoPeopleCanFinishPublishingAtOnce(CapturedOutput output) {
            UUID draftId = draftFrom(PAGE);
            approve(draftId, "growth-grant").expectStatus().isOk();
            int version = draft(draftId).version();

            var finishing = Objects.requireNonNull(transaction.execute(_ -> {
                jdbcClient
                        .sql("update drafts set state = 'approved', version = version + 1")
                        .update();
                var sent = CompletableFuture.supplyAsync(() -> say(draftId, "published", version));
                waitUntilHeldUp();
                return sent;
            }));

            finishing.join().expectStatus().isNoContent();
            assertThat(draft(draftId).state()).isEqualTo(DraftState.APPROVED);
            assertThat(output).doesNotContain("A draft was published");
        }

        @Test
        void nothingAboutADraftChangesWhileItIsBeingPublished() {
            UUID draftId = draftFrom(PAGE);
            approve(draftId, "growth-grant").expectStatus().isOk();
            var before = draft(draftId);

            expectProblem(answer(draftId, "{\"type\": \"loan\"}"), 409, "Draft not changed");
            expectProblem(approve(draftId, "another-id"), 409, "Draft not changed");
            expectProblem(reject(draftId, "Changed my mind"), 409, "Draft not changed");
            expectProblem(ask(OTHER_PAGE, draftId), 409, "Page not added");
            readAgain(Roles.WRITE).expectStatus().isOk();

            assertThat(draft(draftId)).isEqualTo(before);
        }

        @Test
        void twoDraftsCannotBePublishedAsTheSameScheme() {
            UUID first = draftFrom(PAGE);
            UUID second = draftFrom(OTHER_PAGE);
            approve(first, "growth-grant").expectStatus().isOk();

            expectProblem(approve(second, "growth-grant"), 400, "Decision not accepted")
                    .jsonPath("detail")
                    .isEqualTo("Another draft has been approved with this ID. Choose another ID");

            assertThat(draft(second).state()).isEqualTo(DraftState.WAITING_FOR_REVIEW);
            // Once the first is refused, its ID can be used again.
            say(first, "not-published").expectStatus().isNoContent();
            approve(second, "growth-grant").expectStatus().isOk();
        }

        // Neither sees the other's ID when it looks, so the database has to refuse the second.
        @Test
        void twoDraftsApprovedWithTheSameIdAtOnceAreNotBothApproved() {
            UUID first = draftFrom(PAGE);
            UUID second = draftFrom(OTHER_PAGE);

            var approving = Objects.requireNonNull(transaction.execute(_ -> {
                jdbcClient.sql("""
                                update drafts set state = 'being-published', decided_by = 'team-2',
                                    decided_by_service = 'funding-admin', decided_with_token = 'token-2',
                                    decided_at = now(), scheme_id = 'growth-grant'
                                where id = :id""").param("id", first).update();
                var sent = CompletableFuture.supplyAsync(() -> approve(second, "growth-grant"));
                waitUntilHeldUp();
                return sent;
            }));

            expectProblem(approving.join(), 400, "Decision not accepted");
            assertThat(draft(second).state()).isEqualTo(DraftState.WAITING_FOR_REVIEW);
        }

        @Test
        void rejectedDraftSaysWhoWhenAndWhy() {
            UUID draftId = draftFrom(PAGE);

            reject(draftId, "  It is for lenders,\nnot businesses ")
                    .expectStatus()
                    .isNoContent();

            var draft = draft(draftId);
            assertThat(draft.state()).isEqualTo(DraftState.REJECTED);
            var decision = Objects.requireNonNull(draft.decision());
            assertThat(decision.decidedBy()).isEqualTo(PERSON);
            assertThat(decision.reason()).isEqualTo("It is for lenders,\nnot businesses");
            assertThat(decision.schemeId()).isNull();
            expectProblem(say(draftId, "published"), 409, "Draft not changed");
            expectProblem(say(draftId, "not-published"), 409, "Draft not changed");
        }

        @Test
        void draftCannotBeRejectedWithoutAReasonOrWithOneThatIsTooLong() {
            UUID draftId = draftFrom(PAGE);

            for (String reason : List.of("", " \n ", "a".repeat(501))) {
                expectProblem(reject(draftId, reason), 400, "Decision not accepted");
            }
            expectProblem(
                    decide(
                            draftId,
                            "reject",
                            "{\"version\": %d}".formatted(draft(draftId).version()),
                            PERSON),
                    400,
                    "Bad request");
            assertThat(draft(draftId).state()).isEqualTo(DraftState.WAITING_FOR_REVIEW);
            reject(draftId, "a".repeat(500)).expectStatus().isNoContent();
        }

        @Test
        void draftCannotBeApprovedWithoutAnId() {
            UUID draftId = draftFrom(PAGE);

            expectProblem(approve(draftId, " "), 400, "Decision not accepted");
            expectProblem(approve(draftId, "a".repeat(501)), 400, "Decision not accepted");
            expectProblem(decide(draftId, "approve", "{\"schemeId\": \"growth-grant\"}", PERSON), 400, "Bad request");
            assertThat(draft(draftId).state()).isEqualTo(DraftState.WAITING_FOR_REVIEW);
        }

        @ParameterizedTest
        @ValueSource(strings = {"approve", "reject"})
        void decisionIsForTheVersionThePersonSaw(String decision) {
            UUID draftId = draftFrom(PAGE);
            int version = draft(draftId).version();
            answer(draftId, "{\"type\": \"grant\"}").expectStatus().isNoContent();

            expectProblem(decide(draftId, decision, decisionBody(version), PERSON), 409, "Draft not changed")
                    .jsonPath("detail")
                    .isEqualTo("The draft has changed since it was read");
            assertThat(draft(draftId).state()).isEqualTo(DraftState.WAITING_FOR_REVIEW);
        }

        @ParameterizedTest
        @ValueSource(strings = {"approve", "reject"})
        void decisionIsNotRecordedIfTheDraftChangesMeanwhile(String decision) {
            UUID draftId = draftFrom(PAGE);
            String body = decisionBody(draft(draftId).version());

            var deciding = Objects.requireNonNull(transaction.execute(_ -> {
                jdbcClient.sql("update drafts set version = version + 1").update();
                var sent = CompletableFuture.supplyAsync(() -> decide(draftId, decision, body, PERSON));
                waitUntilHeldUp();
                return sent;
            }));

            expectProblem(deciding.join(), 409, "Draft not changed");
            assertThat(draft(draftId).state()).isEqualTo(DraftState.WAITING_FOR_REVIEW);
        }

        @ParameterizedTest
        @ValueSource(strings = {"approve", "reject"})
        void decisionNeedsAPersonAndNeverTheirEmailAddress(String decision) {
            UUID draftId = draftFrom(PAGE);
            String body = decisionBody(draft(draftId).version());

            expectProblem(decide(draftId, decision, body, null), 400, "Person not given");
            expectProblem(decide(draftId, decision, body, "someone@example.org"), 400, "Person not given");
            assertThat(draft(draftId).state()).isEqualTo(DraftState.WAITING_FOR_REVIEW);
        }

        @ParameterizedTest
        @ValueSource(strings = {"approve", "published", "not-published", "reject"})
        void draftThatDoesNotExistIsNotFound(String decision) {
            expectProblem(decide(UUID.randomUUID(), decision, decisionBody(0), PERSON), 404, "Draft not found");
        }

        @Test
        void draftNotApprovedCannotBePublished() {
            UUID draftId = draftFrom(PAGE);

            expectProblem(say(draftId, "published"), 409, "Draft not changed");
            expectProblem(say(draftId, "not-published"), 409, "Draft not changed");
            assertThat(draft(draftId).state()).isEqualTo(DraftState.WAITING_FOR_REVIEW);
        }

        @Test
        void draftFromAPageThatWasRejectedBeforeSaysSo() {
            UUID rejected = draftFrom(PAGE);
            ask(OTHER_PAGE, rejected).expectStatus().isAccepted();
            worker.run();
            reject(rejected, "It is for lenders").expectStatus().isNoContent();
            UUID approved = draftFrom(OTHER_PAGE);
            setState(approved, DraftState.APPROVED);

            UUID again = draftFrom(OTHER_PAGE);

            var before = Objects.requireNonNull(draft(again).rejectedBefore());
            var decision = Objects.requireNonNull(draft(rejected).decision());
            assertThat(before)
                    .containsExactly(new RejectedBefore(
                            rejected, OTHER_PAGE, PERSON, decision.decidedAt(), "It is for lenders"));
        }

        @Test
        void homePageThatWasRejectedIsKnownToo() {
            site.page("https://funding.example/", "<h1>Growth Grant</h1>");
            reject(draftFrom("https://funding.example/"), "It is a home page")
                    .expectStatus()
                    .isNoContent();

            assertThat(draft(draftFrom("https://funding.example/")).rejectedBefore())
                    .extracting(RejectedBefore::reason)
                    .containsExactly("It is a home page");
        }

        @Test
        void eachRejectedDraftIsGivenOnceTheLatestFirst() {
            UUID first = draftFrom(PAGE);
            ask(OTHER_PAGE, first).expectStatus().isAccepted();
            worker.run();
            reject(first, "First").expectStatus().isNoContent();
            UUID second = draftFrom(PAGE);
            reject(second, "Second").expectStatus().isNoContent();
            UUID again = draftFrom(PAGE);
            ask(OTHER_PAGE, again).expectStatus().isAccepted();
            worker.run();

            assertThat(draft(again).rejectedBefore())
                    .extracting(RejectedBefore::draftId)
                    .containsExactly(second, first);
        }

        @Test
        void draftFromAnotherPageSaysNothingOfIt() {
            reject(draftFrom(PAGE), "It is for lenders").expectStatus().isNoContent();

            assertThat(draft(draftFrom(OTHER_PAGE)).rejectedBefore()).isEmpty();
        }

        @Test
        void checksSayWhatWasDecidedAboutTheirDraft() {
            UUID rejected = draftFrom(PAGE);
            ask(OTHER_PAGE, rejected).expectStatus().isAccepted();
            worker.run();
            reject(rejected, "It is for lenders").expectStatus().isNoContent();
            UUID approved = draftFrom(PAGE);
            approve(approved, "growth-grant").expectStatus().isOk();

            assertThat(checks())
                    .extracting(Check::state, Check::draftId, Check::draftState)
                    .containsExactly(
                            tuple(CheckState.READY_FOR_REVIEW, approved, DraftState.BEING_PUBLISHED),
                            tuple(CheckState.READY_FOR_REVIEW, rejected, DraftState.REJECTED),
                            tuple(CheckState.READY_FOR_REVIEW, rejected, DraftState.REJECTED));

            say(approved, "published").expectStatus().isNoContent();
            UUID waiting = draftFrom(OTHER_PAGE);
            askFor(PAGE, null);

            assertThat(checks())
                    .extracting(Check::draftState)
                    .containsExactly(
                            null,
                            DraftState.WAITING_FOR_REVIEW,
                            DraftState.APPROVED,
                            DraftState.REJECTED,
                            DraftState.REJECTED);
            var one = checks().get(1);
            assertThat(one.draftId()).isEqualTo(waiting);
            assertThat(read(one)).isEqualTo(one);
        }

        @Test
        void pageAddedToADraftSaysThatTheDraftIsWaiting() {
            UUID draftId = draftFrom(PAGE);

            // A new page, the same page again while it waits, and a page the draft already has
            for (String page : List.of(OTHER_PAGE, OTHER_PAGE, PAGE)) {
                ask(page, draftId)
                        .expectStatus()
                        .is2xxSuccessful()
                        .expectBody()
                        .jsonPath("draftId")
                        .isEqualTo(draftId.toString())
                        .jsonPath("draftState")
                        .isEqualTo("waiting-for-review");
            }

            assertThat(checks())
                    .extracting(Check::state, Check::draftState)
                    .containsExactly(
                            tuple(CheckState.WAITING, DraftState.WAITING_FOR_REVIEW),
                            tuple(CheckState.READY_FOR_REVIEW, DraftState.WAITING_FOR_REVIEW));
        }

        @Test
        void checksAreFoundByTheNameOfTheirDraftsScheme() {
            UUID draftId = draftFrom(PAGE);
            ask(OTHER_PAGE, draftId).expectStatus().isAccepted();
            UUID other = draftFrom("https://other.example/unnamed");
            assertThat(other).isNull();

            // Both pages of the draft, whether or not they have been read.
            assertThat(checks("GROWTH gra"))
                    .extracting(Check::address, Check::schemeName)
                    .containsExactly(tuple(OTHER_PAGE, "Growth Grant"), tuple(PAGE, "Growth Grant"));
            assertThat(checks("unnamed")).extracting(Check::schemeName).containsOnlyNulls();

            // A page after the last, so that the database has to count those with the name.
            get("/v1/checks?search=growth&page=2")
                    .expectBody()
                    .jsonPath("total")
                    .isEqualTo(2)
                    .jsonPath("checks")
                    .isEmpty();

            // Left blank by a person, the name that was read stays.
            answer(draftId, "{\"name\": null}").expectStatus().is2xxSuccessful();
            assertThat(checks("growth")).hasSize(2);

            // What a person gives takes the place of what was read, and is kept when the page is read again.
            answer(draftId, "{\"name\": \"Expansion Fund\"}").expectStatus().is2xxSuccessful();
            worker.run();
            assertThat(checks("Growth Grant")).isEmpty();
            assertThat(checks("expansion"))
                    .extracting(Check::schemeName)
                    .containsExactly("Expansion Fund", "Expansion Fund");
        }

        @Test
        void checksForOneDraftAreOneGroupInTheOrderTheyWereAskedFor() {
            UUID draftId = draftFrom(PAGE);
            Check alone = askLater("https://funding.example/not-there", null);
            worker.run();
            Check added = askLater(OTHER_PAGE, draftId);
            worker.run();
            Check failed = askLater("https://funding.example/not-there-either", draftId);
            worker.run();
            askLater(PAGE, null);
            worker.run();
            Check waiting = askLater("https://funding.example/waiting", draftId);

            CheckGroupList list = groups("", 1);

            assertThat(list.total()).isEqualTo(3);
            assertThat(list.pages()).isEqualTo(1);
            // The first draft was asked to have a page added after the other was started.
            assertThat(list.groups())
                    .extracting(CheckGroup::draftState, CheckGroup::schemeName)
                    .containsExactly(
                            tuple(DraftState.WAITING_FOR_REVIEW, "Growth Grant"),
                            tuple(DraftState.WAITING_FOR_REVIEW, "Growth Grant"),
                            tuple(null, null));
            assertThat(list.groups().getFirst().draftId()).isEqualTo(draftId);
            assertThat(list.groups().getFirst().checks())
                    .extracting(Check::address, Check::state)
                    .containsExactly(
                            tuple(PAGE, CheckState.READY_FOR_REVIEW),
                            tuple(added.address(), CheckState.READY_FOR_REVIEW),
                            tuple(failed.address(), CheckState.COULD_NOT_BE_CHECKED),
                            tuple(waiting.address(), CheckState.WAITING));
            assertThat(list.groups().getLast().draftId()).isNull();
            assertThat(list.groups().getLast().checks()).extracting(Check::id).containsExactly(alone.id());
        }

        @Test
        void searchFindsTheWholeGroupByAnyOfItsAddressesOrItsName() {
            UUID draftId = draftFrom(PAGE);
            askLater(OTHER_PAGE, draftId);
            worker.run();
            Check alone = askLater("https://funding.example/loan", null);
            askLater("https://funding.example/news", null);

            for (String search : List.of("WHO-can", "growth GRANT", " who-can ")) {
                assertThat(groups(search, 1).groups()).singleElement().satisfies(group -> {
                    assertThat(group.draftId()).isEqualTo(draftId);
                    assertThat(group.checks()).hasSize(2);
                });
                assertThat(groups(search, 2)).isEqualTo(new CheckGroupList(List.of(), 1, 1));
            }
            // One check with no draft is not taken for part of another's group.
            assertThat(groups("loan", 1).groups())
                    .singleElement()
                    .satisfies(group ->
                            assertThat(group.checks()).extracting(Check::id).containsExactly(alone.id()));
            // All match, and the draft with two pages that match is counted once. For a page after the last, the
            // database has to count them.
            assertThat(groups("funding.example", 1).total()).isEqualTo(3);
            assertThat(groups("funding.example", 2)).isEqualTo(new CheckGroupList(List.of(), 3, 1));
            assertThat(groups("nothing", 1)).isEqualTo(new CheckGroupList(List.of(), 0, 0));
        }

        @Test
        void searchKeepsTheOrder() {
            UUID draftId = draftFrom(PAGE);
            askLater("https://funding.example/growth-grant-news", null);
            // "example/g" is in the address of the draft's first page and not its last, nor in its name.
            askLater("https://funding.example/eligibility", draftId);

            for (String search : List.of("", "example/g", "growth")) {
                assertThat(groups(search, 1).groups().getFirst().draftId())
                        .describedAs(search)
                        .isEqualTo(draftId);
            }
            assertThat(groups("example/g", 1).groups()).hasSize(2);
        }

        // The draft's two checks are the first and the last asked for, with a whole page of others between them.
        @Test
        void groupIsNeverSplitBetweenPages() {
            UUID draftId = draftFrom(PAGE);
            jdbcClient.sql("""
                            insert into checks (id, version, address, state, starts, start_after, requested_by,
                                requested_by_service, requested_with_token, requested_at)
                            select gen_random_uuid(), 0, 'https://funding.example/' || number, 'waiting', 0, now(),
                                'team-2', 'funding-admin', 'token-1', now()
                            from generate_series(1, :number) as number""").param("number", CheckService.PAGE_SIZE).update();
            askLater(OTHER_PAGE, draftId);

            for (String search : List.of("", "funding.example")) {
                CheckGroupList first = groups(search, 1);
                CheckGroupList second = groups(search, 2);

                assertThat(first.groups()).hasSize(CheckService.PAGE_SIZE);
                assertThat(first.groups().getFirst().draftId()).isEqualTo(draftId);
                assertThat(first.groups().getFirst().checks()).hasSize(2);
                assertThat(second.groups())
                        .singleElement()
                        .satisfies(group -> assertThat(group.draftId()).isNull());
                assertThat(List.of(first, second)).allSatisfy(page -> {
                    assertThat(page.total()).isEqualTo(CheckService.PAGE_SIZE + 1);
                    assertThat(page.pages()).isEqualTo(2);
                });
            }
            assertThat(groups("", 3)).isEqualTo(new CheckGroupList(List.of(), CheckService.PAGE_SIZE + 1, 2));
        }

        // Asks for a check a minute after every other, so that the order does not depend on how fast the test runs.
        private Check askLater(String address, @Nullable UUID draftId) {
            jdbcClient
                    .sql("update checks set requested_at = requested_at - interval '1 minute'")
                    .update();
            return askFor(address, draftId);
        }

        private CheckGroupList groups(String search, int page) {
            return Objects.requireNonNull(webTestClient
                    .get()
                    .uri("/v1/checks/by-draft?search={search}&page={page}", search, page)
                    .headers(setAuthorisation(Roles.READ))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(CheckGroupList.class)
                    .returnResult()
                    .getResponseBody());
        }

        private List<Check> checks() {
            return checks("");
        }

        private List<Check> checks(String search) {
            return Objects.requireNonNull(webTestClient
                            .get()
                            .uri("/v1/checks?search={search}", search)
                            .headers(setAuthorisation(Roles.READ))
                            .exchange()
                            .expectStatus()
                            .isOk()
                            .expectBody(CheckList.class)
                            .returnResult()
                            .getResponseBody())
                    .checks();
        }

        private WebTestClient.ResponseSpec approve(UUID draftId, String schemeId) {
            return decide(
                    draftId,
                    "approve",
                    "{\"version\": %d, \"schemeId\": \"%s\"}"
                            .formatted(draft(draftId).version(), schemeId),
                    PERSON);
        }

        private WebTestClient.ResponseSpec reject(UUID draftId, String reason) {
            return decide(
                    draftId,
                    "reject",
                    "{\"version\": %d, \"reason\": \"%s\"}"
                            .formatted(draft(draftId).version(), reason.replace("\n", "\\n")),
                    PERSON);
        }

        // What came of the approval the draft has now.
        private WebTestClient.ResponseSpec say(UUID draftId, String outcome) {
            return say(draftId, outcome, draft(draftId).version());
        }

        private WebTestClient.ResponseSpec say(UUID draftId, String outcome, int version) {
            return decide(draftId, outcome, "{\"version\": %d}".formatted(version), null);
        }

        // Has what both decisions need.
        private String decisionBody(int version) {
            return "{\"version\": %d, \"schemeId\": \"growth-grant\", \"reason\": \"Not a scheme\"}".formatted(version);
        }

        private WebTestClient.ResponseSpec decide(UUID draftId, String decision, String body, @Nullable String person) {
            return webTestClient
                    .post()
                    .uri("/v1/drafts/" + draftId + "/" + decision)
                    .headers(setAuthorisation(Roles.WRITE))
                    .headers(headers -> {
                        if (person != null) {
                            headers.set(RequestedBy.HEADER, person);
                        }
                    })
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .exchange();
        }
    }

    private void correct(UUID draftId, String item, String value) {
        jdbcClient
                .sql(
                        "update drafts set content = jsonb_set(content, cast(:path as text[]), to_jsonb(cast(:value as text)))"
                                + " where id = :id")
                .param("path", "{items," + item + ",correction}")
                .param("value", value)
                .param("id", draftId)
                .update();
    }

    @Nested
    class Deleting {

        @Test
        void needsTheWriteRole() {
            UUID draftId = draftFrom(PAGE);

            expectProblem(delete("/v1/drafts/" + draftId, Roles.READ), 403, "Not allowed");

            assertThat(drafts.existsById(draftId)).isTrue();
        }

        @ParameterizedTest
        @EnumSource(names = {"WAITING_FOR_REVIEW", "REJECTED"})
        void draftGoesWithEverythingItWasBuiltFromAndNothingElse(DraftState state, CapturedOutput output) {
            UUID draftId = draftFrom(PAGE);
            askFor(OTHER_PAGE, draftId);
            worker.run();
            askFor("https://funding.example/not-there", draftId);
            worker.run();
            UUID other = draftFrom(PAGE);
            jdbcClient.sql("""
                            insert into ai_readings (id, page_fetch_id, reader, outcome, read_at, took_ms)
                            select gen_random_uuid(), id, 'made-up', 'failed', now(), 1 from page_fetches where copy is not null""").update();
            if (state != DraftState.WAITING_FOR_REVIEW) {
                setState(draftId, state);
            }

            delete("/v1/drafts/" + draftId, Roles.WRITE).expectStatus().isNoContent();

            assertThat(drafts.findAll()).extracting("id").containsExactly(other);
            assertThat(checks.findAll()).extracting("draftId").containsExactly(other);
            assertThat(fetches.count()).isOne();
            assertThat(copyOfFirstPage(other)).contains("Growth Grant");
            // The other draft's only fetch, as the one before says.
            assertThat(jdbcClient
                            .sql("select page_fetch_id from ai_readings")
                            .query(UUID.class)
                            .list())
                    .containsExactly(fetches.findAll().getFirst().getId());
            assertThat(output.getAll()).contains("A draft was deleted. Draft: " + draftId);
            expectProblem(delete("/v1/drafts/" + draftId, Roles.WRITE), 404, "Draft not found");
        }

        @ParameterizedTest
        @EnumSource(names = {"BEING_PUBLISHED", "APPROVED"})
        void approvedDraftIsNot(DraftState state) {
            UUID draftId = draftFrom(PAGE);
            setState(draftId, state);

            expectProblem(delete("/v1/drafts/" + draftId, Roles.WRITE), 409, "Not deleted")
                    .jsonPath("detail")
                    .isEqualTo("A draft that has been approved cannot be deleted");

            assertThat(draft(draftId).pages()).hasSize(1);
        }

        @Test
        void draftWithPageStillToBeCheckedIsNot() {
            UUID draftId = draftFrom(PAGE);
            Check adding = askFor(OTHER_PAGE, draftId);

            expectProblem(delete("/v1/drafts/" + draftId, Roles.WRITE), 409, "Not deleted")
                    .jsonPath("detail")
                    .isEqualTo("A page is still being checked for the draft");

            worker.run();
            assertThat(read(adding).draftId()).isEqualTo(draftId);
        }

        @Test
        void draftApprovedAtTheSameMomentIsNot() throws Exception {
            UUID draftId = draftFrom(PAGE);

            try (var executor = Executors.newSingleThreadExecutor()) {
                var deleting = transaction.execute(_ -> {
                    jdbcClient
                            .sql("update drafts set version = version + 1 where id = :id")
                            .param("id", draftId)
                            .update();
                    var started = executor.submit(() -> delete("/v1/drafts/" + draftId, Roles.WRITE));
                    waitUntilHeldUp();
                    return started;
                });

                expectProblem(deleting.get(), 409, "Not deleted")
                        .jsonPath("detail")
                        .isEqualTo("The draft changed as it was being deleted");
            }

            assertThat(draft(draftId).pages()).hasSize(1);
            assertThat(copyOfFirstPage(draftId)).contains("Growth Grant");
        }

        @Test
        void answersToDraftDeletedMeanwhileAreRefused() throws Exception {
            UUID draftId = draftFrom(PAGE);
            int version = draft(draftId).version();

            var answered = whileDeleting(
                    draftId, () -> send(draftId, "{\"version\": %d, \"answers\": {}}".formatted(version)));

            expectProblem(answered, 409, "Draft not changed");
            assertThat(drafts.count()).isZero();
        }

        @Test
        void draftDeletedWhileDraftsAreReadAgainDoesNotStopTheRest() throws Exception {
            UUID draftId = draftFrom(PAGE);
            UUID other = draftFrom(PAGE);

            var again = whileDeleting(draftId, () -> readAgain(Roles.WRITE));

            again.expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("drafts")
                    .isEqualTo(1)
                    .jsonPath("leftAsTheyWere")
                    .isEqualTo(0);
            assertThat(drafts.findAll()).extracting("id").containsExactly(other);
        }

        // Deletes the draft once the request has read its checks and is waiting to read their pages.
        private WebTestClient.ResponseSpec whileDeleting(UUID draftId, Callable<WebTestClient.ResponseSpec> request)
                throws Exception {
            try (var executor = Executors.newSingleThreadExecutor()) {
                var started = transaction.execute(_ -> {
                    jdbcClient
                            .sql("lock table page_fetches in access exclusive mode")
                            .update();
                    var waiting = executor.submit(request);
                    waitUntilHeldUp();
                    UUID fetchId = jdbcClient
                            .sql("delete from checks where draft_id = :id returning page_fetch_id")
                            .param("id", draftId)
                            .query(UUID.class)
                            .single();
                    jdbcClient
                            .sql("delete from page_fetches where id = :id")
                            .param("id", fetchId)
                            .update();
                    jdbcClient
                            .sql("delete from drafts where id = :id")
                            .param("id", draftId)
                            .update();
                    return waiting;
                });
                return started.get();
            }
        }

        @Test
        void checkOfPageThatWasReadGoesOnlyWithItsDraft() {
            Check check = askFor(PAGE, null);
            worker.run();

            expectProblem(delete("/v1/checks/" + check.id(), Roles.WRITE), 409, "Not deleted");

            assertThat(read(check).draftId()).isNotNull();
        }

        @Test
        void pageThatCouldNotBeAddedIsDeletedWithoutItsDraft() {
            UUID draftId = draftFrom(PAGE);
            Check failed = askFor("https://funding.example/not-there", draftId);
            worker.run();

            delete("/v1/checks/" + failed.id(), Roles.WRITE).expectStatus().isNoContent();

            assertThat(draft(draftId).pages()).hasSize(1);
            assertThat(fetches.count()).isOne();
        }

        private WebTestClient.ResponseSpec delete(String path, String role) {
            return webTestClient
                    .delete()
                    .uri(path)
                    .headers(setAuthorisation(role))
                    .exchange();
        }
    }

    // Until another transaction is waiting for this one.
    private void waitUntilHeldUp() {
        long giveUpAt = System.nanoTime() + Duration.ofSeconds(4).toNanos();
        while (jdbcClient
                        .sql("select count(*) from pg_locks where not granted")
                        .query(Long.class)
                        .single()
                == 0) {
            assertThat(System.nanoTime()).as("Nothing was held up").isLessThan(giveUpAt);
            Thread.onSpinWait();
        }
    }

    // Sends the answers for the draft as it is now.
    private WebTestClient.ResponseSpec answer(UUID draftId, String answers) {
        return send(
                draftId,
                "{\"version\": %d, \"answers\": %s}".formatted(draft(draftId).version(), answers));
    }

    private WebTestClient.ResponseSpec send(UUID draftId, String body) {
        return webTestClient
                .put()
                .uri("/v1/drafts/" + draftId + "/answers")
                .headers(setAuthorisation(Roles.WRITE))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    // A draft from one page, read by the worker.
    private UUID draftFrom(String page) {
        var check = askFor(page, null);
        worker.run();
        return read(check).draftId();
    }

    private WebTestClient.ResponseSpec ask(String address, @Nullable UUID draftId) {
        return webTestClient
                .post()
                .uri("/v1/checks")
                .headers(setAuthorisation(Roles.WRITE))
                .header(RequestedBy.HEADER, PERSON)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new NewCheck(address, draftId))
                .exchange();
    }

    private Check askFor(String address, @Nullable UUID draftId) {
        return ask(address, draftId)
                .expectStatus()
                .isAccepted()
                .expectBody(Check.class)
                .returnResult()
                .getResponseBody();
    }

    private Check read(Check check) {
        return get("/v1/checks/" + check.id())
                .expectStatus()
                .isOk()
                .expectBody(Check.class)
                .returnResult()
                .getResponseBody();
    }

    private Draft draft(UUID id) {
        return get("/v1/drafts/" + id)
                .expectStatus()
                .isOk()
                .expectBody(Draft.class)
                .returnResult()
                .getResponseBody();
    }

    private WebTestClient.ResponseSpec readAgain(String role) {
        return webTestClient
                .post()
                .uri("/v1/drafts/read-again")
                .headers(setAuthorisation(role))
                .exchange();
    }

    private void setState(UUID draftId, DraftState state) {
        jdbcClient.sql("""
                        update drafts set state = :state, decided_by = 'team-1', decided_by_service = 'funding-admin',
                            decided_with_token = 'token-1', decided_at = now(),
                            scheme_id = case when :state = 'rejected' then null else 'scheme-' || id end,
                            rejection_reason = case when :state = 'rejected' then 'Not a scheme' end
                        where id = :id""").param("state", state.code()).param("id", draftId).update();
    }

    // Makes every copy kept so far look this many days old.
    private void ageCopies(int days) {
        jdbcClient
                .sql("update page_fetches set fetched_at = now() - make_interval(days => :days) where copy is not null")
                .param("days", days)
                .update();
    }

    private @Nullable String copyOfFirstPage(UUID draftId) {
        var page = checks.findById(draft(draftId).pages().getFirst().checkId()).orElseThrow();
        return fetches.findById(page.getPageFetchId()).orElseThrow().getCopy();
    }

    private void endWait(UUID id) {
        jdbcClient
                .sql("update checks set start_after = requested_at where id = :id")
                .param("id", id)
                .update();
    }
}
