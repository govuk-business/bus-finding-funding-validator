package uk.gov.business.fundingvalidator.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.node.ObjectNode;
import uk.gov.business.fundingvalidator.constants.CheckProblem;
import uk.gov.business.fundingvalidator.constants.CheckState;
import uk.gov.business.fundingvalidator.constants.DraftState;
import uk.gov.business.fundingvalidator.constants.Mark;
import uk.gov.business.fundingvalidator.constants.Roles;
import uk.gov.business.fundingvalidator.draft.DraftContent;
import uk.gov.business.fundingvalidator.dto.Check;
import uk.gov.business.fundingvalidator.dto.Draft;
import uk.gov.business.fundingvalidator.dto.DraftsReadAgain;
import uk.gov.business.fundingvalidator.dto.NewCheck;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotAvailableException;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotSetUpException;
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
import uk.gov.business.fundingvalidator.service.CheckWorker;
import uk.gov.business.fundingvalidator.service.DraftService;
import uk.gov.business.fundingvalidator.service.DraftTextRemover;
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
    private JdbcClient jdbcClient;

    @Autowired
    private DraftTextRemover textRemover;

    @Autowired
    private ScheduledTaskHolder scheduledTasks;

    private StandInSite site;
    private SiteClient client;
    private CheckWorker worker;

    @BeforeEach
    void start() {
        checks.deleteAll();
        drafts.deleteAll();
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
        void copiesOfDraftsPagesAreRemovedAfterThirtyDaysAndOthersAfterNinety() {
            UUID waiting = draftFrom(PAGE);
            site.page(PAGE + "/approved", "<h1>Approved Grant</h1>");
            UUID approved = draftFrom(PAGE + "/approved");
            setState(approved, DraftState.APPROVED);
            var other = new PageFetchService(new PageReader(client, QUICK), fetches).fetch(OTHER_PAGE);
            // Read for a draft, but never added to it, so the usual time applies.
            fundingData.fail(new FundingDataNotSetUpException());
            site.page(PAGE + "/not-added", "<h1>Not added</h1>");
            var notAdded = askFor(PAGE + "/not-added", waiting);
            worker.run();
            UUID notAddedFetch = checks.findById(notAdded.id()).orElseThrow().getPageFetchId();
            assertThat(notAddedFetch).isNotNull();
            ageCopies(29);

            copyRemover.remove();
            assertThat(copyOfFirstPage(waiting)).isNotNull();

            ageCopies(31);
            copyRemover.remove();

            assertThat(copyOfFirstPage(waiting)).isNull();
            assertThat(copyOfFirstPage(approved)).isNull();
            assertThat(fetches.findById(other.getId()).orElseThrow().getCopy()).isNotNull();
            assertThat(fetches.findById(notAddedFetch).orElseThrow().getCopy()).isNotNull();

            ageCopies(90);
            copyRemover.remove();

            assertThat(fetches.findById(other.getId()).orElseThrow().getCopy()).isNull();
            assertThat(fetches.findById(notAddedFetch).orElseThrow().getCopy()).isNull();
        }

        @Test
        void draftWhoseCopiesHaveBeenRemovedIsLeftAsItIs() {
            UUID draftId = draftFrom(PAGE);
            var before = draft(draftId);
            ageCopies(31);
            copyRemover.remove();

            expectProblem(ask(OTHER_PAGE, draftId), 409, "Page not added")
                    .jsonPath("detail")
                    .isEqualTo("The copies of the draft's pages have been removed, so it cannot be built again. "
                            + "Start a new draft");
            var result = readAgain(Roles.WRITE)
                    .expectStatus()
                    .isOk()
                    .expectBody(DraftsReadAgain.class)
                    .returnResult()
                    .getResponseBody();

            assertThat(result).isEqualTo(new DraftsReadAgain(0, 1));
            var after = draft(draftId);
            assertThat(after.builtAt()).isEqualTo(before.builtAt());
            assertThat(after.items()).isEqualTo(before.items());
        }

        @Test
        void pageForDraftWhoseCopiesAreRemovedMeanwhileStartsNewDraft() {
            UUID draftId = draftFrom(PAGE);
            var second = askFor(OTHER_PAGE, draftId);
            ageCopies(31);
            copyRemover.remove();

            worker.run();

            UUID newDraft = read(second).draftId();
            assertThat(newDraft).isNotNull().isNotEqualTo(draftId);
            assertThat(draft(newDraft).pages()).extracting(Draft.Page::address).containsExactly(OTHER_PAGE);
            assertThat(draft(draftId).pages()).hasSize(1);
        }
    }

    @Nested
    class AddingPage {

        @Test
        void pageCannotBeAddedToDraftThatHasBeenDecided() {
            UUID draftId = draftFrom(PAGE);
            for (var state : List.of(DraftState.APPROVED, DraftState.REJECTED)) {
                setState(draftId, state);

                expectProblem(ask(OTHER_PAGE, draftId), 409, "Page not added")
                        .jsonPath("detail")
                        .isEqualTo("The draft has been " + state.code() + ", so no page can be added");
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
    class RemovingText {

        private static final String WITH_PART = PAGE + "/with-part";

        @Test
        void textIsRemovedFromDraftsStartedThirtyDaysAgoWhetherOrNotDecided() {
            site.page(
                    WITH_PART,
                    "<h1>Growth Grant</h1><h2>Who can apply</h2><p>Small firms near Sam Smith.</p>"
                            + "<p>Closing date: 31 March 2027</p>");
            UUID waiting = draftFrom(WITH_PART);
            UUID approved = draftFrom(PAGE);
            setState(approved, DraftState.APPROVED);
            UUID recent = draftFrom(OTHER_PAGE);
            ageDraft(waiting, 30);
            ageDraft(approved, 31);
            ageDraft(recent, 29);
            var before = draft(waiting);
            assertThat(before.parts()).isNotEmpty();

            textRemover.remove();

            var after = draft(waiting);
            assertThat(after.textRemovedAt()).isNotNull();
            assertThat(draft(approved).textRemovedAt()).isNotNull();
            assertThat(draft(recent).textRemovedAt()).isNull();
            assertThat(evidenceTexts(after)).isNotEmpty().containsOnlyNulls();
            assertThat(evidenceTexts(draft(approved))).isNotEmpty().containsOnlyNulls();
            assertThat(evidenceTexts(draft(recent))).isNotEmpty().doesNotContainNull();
            assertThat(after.parts()).extracting(DraftContent.Part::heading).containsExactly("Who can apply");
            // What was read from the pages is kept.
            assertThat(after.items().get("closesOn").values().getFirst().value())
                    .hasToString("\"2027-03-31\"");
            assertThat(after.items().values())
                    .flatExtracting(DraftContent.Item::values)
                    .isNotEmpty()
                    .extracting(DraftContent.FoundValue::asRead)
                    .containsOnlyNulls();
            assertThat(after.items()
                            .get("closesOn")
                            .values()
                            .getFirst()
                            .evidence()
                            .getFirst()
                            .address())
                    .isEqualTo(WITH_PART);
            assertThat(after.missing()).isEqualTo(before.missing());
            assertThat(jdbcClient
                            .sql("select count(*) from drafts where content::text like '%Sam Smith%'")
                            .query(Integer.class)
                            .single())
                    .isZero();

            var removedAt = after.textRemovedAt();
            textRemover.remove();
            assertThat(draft(waiting).textRemovedAt()).isEqualTo(removedAt);
        }

        @Test
        void correctionsAreKept() {
            UUID draftId = draftFrom(PAGE);
            jdbcClient
                    .sql(
                            "update drafts set content = jsonb_set(content, '{items,closesOn,correction}', '\"2027-05-31\"')")
                    .update();
            ageDraft(draftId, 31);

            textRemover.remove();

            assertThat(draft(draftId).items().get("closesOn").correction()).hasToString("\"2027-05-31\"");
        }

        @Test
        void draftWithoutItsTextIsLeftAsItIs() {
            UUID draftId = draftFrom(PAGE);
            ageDraft(draftId, 31);
            textRemover.remove();
            var before = draft(draftId);

            expectProblem(ask(OTHER_PAGE, draftId), 409, "Page not added")
                    .jsonPath("detail")
                    .isEqualTo("The text from the draft's pages has been removed, so it cannot be built again. "
                            + "Start a new draft");
            var result = readAgain(Roles.WRITE)
                    .expectStatus()
                    .isOk()
                    .expectBody(DraftsReadAgain.class)
                    .returnResult()
                    .getResponseBody();

            assertThat(result).isEqualTo(new DraftsReadAgain(0, 1));
            assertThat(draft(draftId)).isEqualTo(before);
        }

        @Test
        void pageForDraftWhoseTextIsRemovedMeanwhileStartsNewDraft() {
            UUID draftId = draftFrom(PAGE);
            var second = askFor(OTHER_PAGE, draftId);
            ageDraft(draftId, 31);
            textRemover.remove();

            worker.run();

            assertThat(read(second).draftId()).isNotNull().isNotEqualTo(draftId);
            assertThat(draft(draftId).pages()).hasSize(1);
        }

        @Test
        void removalRunsByItself() {
            assertThat(scheduledTasks.getScheduledTasks())
                    .anySatisfy(task -> assertThat(task.toString()).contains("DraftTextRemover.remove"));
        }

        private void ageDraft(UUID draftId, int days) {
            jdbcClient
                    .sql("update drafts set created_at = now() - make_interval(days => :days) where id = :id")
                    .param("days", days)
                    .param("id", draftId)
                    .update();
        }

        private List<@Nullable String> evidenceTexts(Draft draft) {
            var texts = new java.util.ArrayList<@Nullable String>();
            draft.items()
                    .values()
                    .forEach(item -> item.values()
                            .forEach(value -> value.evidence().forEach(evidence -> texts.add(evidence.text()))));
            draft.parts().forEach(part -> texts.add(part.evidence().text()));
            return texts;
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
        jdbcClient
                .sql("update drafts set state = :state where id = :id")
                .param("state", state.code())
                .param("id", draftId)
                .update();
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
