package uk.gov.business.fundingvalidator.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.Period;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.config.PageProperties;
import uk.gov.business.fundingvalidator.config.PublishedPagesProperties;
import uk.gov.business.fundingvalidator.constants.ProposedChangeState;
import uk.gov.business.fundingvalidator.constants.Roles;
import uk.gov.business.fundingvalidator.dto.ProposedChange;
import uk.gov.business.fundingvalidator.dto.ProposedChangeList;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotAvailableException;
import uk.gov.business.fundingvalidator.fundingdata.PublishedScheme;
import uk.gov.business.fundingvalidator.fundingdata.StandInFundingData;
import uk.gov.business.fundingvalidator.integration.IntegrationTestBase;
import uk.gov.business.fundingvalidator.jpa.ProposedChangeEntity;
import uk.gov.business.fundingvalidator.jpa.repository.PageFetchRepository;
import uk.gov.business.fundingvalidator.jpa.repository.ProposedChangeRepository;
import uk.gov.business.fundingvalidator.jpa.repository.ReadingRunPageRepository;
import uk.gov.business.fundingvalidator.jpa.repository.ReadingRunRepository;
import uk.gov.business.fundingvalidator.page.PageLimits;
import uk.gov.business.fundingvalidator.page.PageReader;
import uk.gov.business.fundingvalidator.page.SiteClient;
import uk.gov.business.fundingvalidator.page.StandInSite;
import uk.gov.business.fundingvalidator.service.ChangeProposer;
import uk.gov.business.fundingvalidator.service.PageCopyRemover;
import uk.gov.business.fundingvalidator.service.PageFetchService;
import uk.gov.business.fundingvalidator.service.PublishedPageQueue;
import uk.gov.business.fundingvalidator.service.PublishedPageReader;
import uk.gov.business.fundingvalidator.service.RequestedBy;

// The pages come from a stand-in site, read by the real reader of published pages, and the funding data from a stand-in
// for the API with its real specification.
@DisplayName("/v1/proposed-changes")
@ExtendWith(OutputCaptureExtension.class)
class ProposedChangeResourceTest extends IntegrationTestBase {

    private static final String GRANT = "https://funding.example/grant";
    private static final String LOAN = "https://funding.example/loan";
    private static final String PERSON = "team-1";
    private static final PageLimits QUICK = new PageLimits(
            Duration.ofMillis(1),
            PageLimits.USUAL.request(),
            Duration.ofMillis(1),
            PageLimits.USUAL.whole(),
            PageLimits.USUAL.bytes());

    @Autowired
    private ReadingRunRepository runs;

    @Autowired
    private ReadingRunPageRepository pages;

    @Autowired
    private PageFetchRepository fetches;

    @Autowired
    private ProposedChangeRepository changes;

    @Autowired
    private PublishedPageQueue queue;

    @Autowired
    private PageCopyRemover remover;

    @Autowired
    private StandInFundingData fundingData;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private JdbcClient jdbcClient;

    private StandInSite site;
    private SiteClient client;
    private PageFetchService fetchService;
    private ChangeProposer proposer;

    @BeforeEach
    void start() {
        removeAll();
        site = new StandInSite();
        client = site.client("https://www.example.org/contact", QUICK);
        fetchService = new PageFetchService(new PageReader(client, QUICK), fetches);
        proposer = newProposer();
    }

    // Other tests remove every fetch, which these would prevent.
    @AfterEach
    void stop() throws Exception {
        removeAll();
        fundingData.reset();
        client.close();
        site.close();
    }

    private void removeAll() {
        changes.deleteAllInBatch();
        pages.deleteAllInBatch();
        runs.deleteAllInBatch();
        fetches.deleteAllInBatch();
    }

    @Test
    void needsToken() {
        assertSecured("/v1/proposed-changes");
        assertSecured("/v1/proposed-changes/" + UUID.randomUUID());
    }

    @Test
    void changedPageIsOnTheReviewListWithWhatIsPublishedAndWhatThePageSays() {
        fundingData.publish(grant());
        read(GRANT, "<p>Closing date: 31 March 2027</p>");
        assertThat(waiting()).isEmpty();
        read(GRANT, "<p>Closing date: 31 March 2027</p>");
        // A run in which nothing has changed adds nothing.
        assertThat(waiting()).isEmpty();

        read(GRANT, "<p>Closing date: 30 April 2027</p>");

        var listed = onlyOne();
        assertThat(listed.schemeId()).isEqualTo("grant");
        assertThat(listed.schemeName()).isEqualTo("Growth Grant");
        assertThat(listed.address()).isEqualTo(GRANT);
        assertThat(listed.items()).containsExactly("closesOn");
        assertThat(listed.outOfDate()).isFalse();
        var change = change(listed.id());
        assertThat(change.state()).isEqualTo(ProposedChangeState.WAITING_FOR_REVIEW);
        assertThat(change.outOfDate()).isFalse();
        assertThat(change.decision()).isNull();
        assertThat(change.linesRemoved()).containsExactly("Closing date: 31 March 2027");
        assertThat(change.linesAdded()).containsExactly("Closing date: 30 April 2027");
        var closes = Objects.requireNonNull(change.items()).get("closesOn");
        assertThat(Objects.requireNonNull(closes.published()).asString()).isEqualTo("2027-03-31");
        assertThat(Objects.requireNonNull(closes.values().getFirst().value()).asString())
                .isEqualTo("2027-04-30");
        // It only proposes. The API is told nothing more than that the page had not changed the time before.
        assertThat(fundingData.unchanged()).hasSize(1);
    }

    @Test
    void changeInWordsAloneIsOnTheListToo() {
        fundingData.publish(grant());
        read(GRANT, "<p>Shops can apply.</p>");
        read(GRANT, "<p>Shops and cafes can apply.</p>");

        assertThat(onlyOne().items()).isEmpty();
        assertThat(change(onlyOne().id()).linesAdded()).containsExactly("Shops and cafes can apply.");
    }

    @Test
    void schemeHasOneOpenProposalWithEverythingSinceThePageFirstChanged(CapturedOutput output) {
        fundingData.publish(grant());
        read(GRANT, "<p>Closing date: 31 March 2027</p><p>Shops can apply.</p>");
        read(GRANT, "<p>Closing date: 30 April 2027</p><p>Shops can apply.</p>");
        var first = change(onlyOne().id());

        read(GRANT, "<p>Closing date: 30 April 2027</p><p>Cafes can apply.</p>");

        var updated = change(onlyOne().id());
        assertThat(updated.id()).isEqualTo(first.id());
        assertThat(updated.version()).isGreaterThan(first.version());
        assertThat(updated.foundAt()).isEqualTo(first.foundAt());
        assertThat(updated.updatedAt()).isAfterOrEqualTo(first.updatedAt());
        // The first change is still there, though the second reading did not differ in it.
        assertThat(updated.items()).containsOnlyKeys("closesOn");
        assertThat(updated.linesAdded()).containsExactly("Closing date: 30 April 2027", "Cafes can apply.");
        assertThat(output.getAll()).contains("Updated a proposed change");
    }

    @Test
    void proposalIsWithdrawnIfThePageGoesBackToWhatItSaid() {
        fundingData.publish(grant());
        read(GRANT, "<p>Closing date: 31 March 2027</p>");
        read(GRANT, "<p>Closing date: 30 April 2027</p>");
        UUID id = onlyOne().id();

        read(GRANT, "<p>Closing date: 31 March 2027</p>");

        assertThat(waiting()).isEmpty();
        assertThat(change(id).state()).isEqualTo(ProposedChangeState.WITHDRAWN);
        assertThat(change(id).decision()).isNull();
        expectProblem(reject(id, change(id).version(), "No", PERSON), 409, "Proposed change not decided");
    }

    @Test
    void rejectedChangeComesBackOnlyIfThePageChangesAgain() {
        fundingData.publish(grant());
        read(GRANT, "<p>Closing date: 31 March 2027</p>");
        read(GRANT, "<p>Closing date: 30 April 2027</p>");
        UUID rejected = onlyOne().id();

        reject(rejected, change(rejected).version(), "  Only a mistake ", PERSON)
                .expectStatus()
                .isNoContent();

        assertThat(waiting()).isEmpty();
        var decided = change(rejected);
        assertThat(decided.state()).isEqualTo(ProposedChangeState.REJECTED);
        assertThat(decided.outOfDate()).isNull();
        var decision = Objects.requireNonNull(decided.decision());
        assertThat(decision.decidedBy()).isEqualTo(PERSON);
        assertThat(decision.reason()).isEqualTo("Only a mistake");
        read(GRANT, "<p>Closing date: 30 April 2027</p>");
        assertThat(waiting()).isEmpty();

        read(GRANT, "<p>Closing date: 31 May 2027</p>");
        assertThat(onlyOne().id()).isNotEqualTo(rejected);
        // Compared with the time before, as the earlier change has been decided.
        assertThat(change(onlyOne().id()).linesRemoved()).containsExactly("Closing date: 30 April 2027");
    }

    @Test
    void rejectionNeedsTheVersionThatWasReadAReasonAndAPerson() {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        read(GRANT, "<p>Two</p>");
        UUID id = onlyOne().id();
        int version = change(id).version();

        expectProblem(reject(id, version, " ", PERSON), 400, "Decision not accepted");
        expectProblem(reject(id, version, "a".repeat(501), PERSON), 400, "Decision not accepted");
        expectProblem(reject(id, version, "No", null), 400, "Person not given");
        expectProblem(reject(id, version, "No", "someone@example.org"), 400, "Person not given");
        expectProblem(reject(UUID.randomUUID(), 0, "No", PERSON), 404, "Proposed change not found");
        read(GRANT, "<p>Three</p>");
        expectProblem(reject(id, version, "No", PERSON), 409, "Proposed change not decided");
        assertThat(onlyOne().id()).isEqualTo(id);

        reject(id, change(id).version(), "a".repeat(500), PERSON).expectStatus().isNoContent();
        expectProblem(reject(id, change(id).version(), "No", PERSON), 409, "Proposed change not decided");
        expectProblem(get("/v1/proposed-changes/" + UUID.randomUUID()), 404, "Proposed change not found");
    }

    @Test
    void rejectionNeedsTheWriteRole() {
        var response = webTestClient
                .post()
                .uri("/v1/proposed-changes/" + UUID.randomUUID() + "/reject")
                .headers(setAuthorisation(Roles.READ))
                .header(RequestedBy.HEADER, PERSON)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"version\": 0, \"reason\": \"No\"}")
                .exchange();
        expectProblem(response, 403, "Not allowed");

        var noToken = webTestClient
                .post()
                .uri("/v1/proposed-changes/" + UUID.randomUUID() + "/reject")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"version\": 0, \"reason\": \"No\"}")
                .exchange();
        expectProblem(noToken, 401, "Token required");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"version\": 0}", "{\"reason\": \"No\"}", "not json"})
    void rejectionThatCannotBeReadIsRefused(String body) {
        expectProblem(send(UUID.randomUUID(), body, PERSON), 400, "Bad request");
    }

    @Test
    void rejectionAtTheSameMomentAsAnUpdateIsKeptAndTheNewChangeIsProposedAfterwards() {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        read(GRANT, "<p>Two</p>");
        UUID id = onlyOne().id();
        readWithoutProposing(GRANT, "<p>Three</p>");
        proposer = newProposer(justBefore(() ->
                reject(id, change(id).version(), "No", PERSON).expectStatus().isNoContent()));

        proposer.run();
        assertThat(change(id).state()).isEqualTo(ProposedChangeState.REJECTED);
        assertThat(waiting()).isEmpty();

        proposer = newProposer();
        proposeAll();
        assertThat(onlyOne().id()).isNotEqualTo(id);
        assertThat(change(onlyOne().id()).linesRemoved()).containsExactly("Two");
    }

    @Test
    void twoCopiesOfTheValidatorMakeOneProposal() {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        readWithoutProposing(GRANT, "<p>Two</p>");
        var other = newProposer();
        proposer = newProposer(justBefore(() -> assertThat(other.run()).isTrue()));

        assertThat(proposer.run()).isTrue();

        assertThat(changes.count()).isOne();
        assertThat(proposer.run()).isFalse();
    }

    @Test
    void laterChangeWaitsForAnEarlierOneToTheSamePageThatFailed() {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        readWithoutProposing(GRANT, "<p>Two</p>");
        readWithoutProposing(GRANT, "<p>Three</p>");
        failOnce();

        assertThat(proposer.run()).isTrue();
        assertThat(proposer.run()).isFalse();
        assertThat(changes.count()).isZero();

        proposer = newProposer();
        proposeAll();
        assertThat(change(onlyOne().id()).linesRemoved()).containsExactly("One");
        assertThat(change(onlyOne().id()).linesAdded()).containsExactly("Three");
    }

    @Test
    void earlierReadingNeverUndoesALaterOne() {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        read(GRANT, "<p>Two</p>");
        read(GRANT, "<p>Three</p>");
        // As if another copy of the validator had done the later one first.
        jdbcClient
                .sql(
                        "update reading_run_pages set proposed_at = null where result = 'changed'"
                                + " and finished_at = (select min(finished_at) from reading_run_pages where result = 'changed')")
                .update();

        proposeAll();

        assertThat(change(onlyOne().id()).linesAdded()).containsExactly("Three");
    }

    @Test
    void proposalIsOutOfDateOnceTheSchemeIsChangedOrRemoved() {
        fundingData.publish(grant());
        read(GRANT, "<p>Closing date: 31 March 2027</p>");
        read(GRANT, "<p>Closing date: 30 April 2027</p>");
        UUID id = onlyOne().id();

        fundingData.publish(StandInFundingData.with(grant(), "summary", "\"New words\""));
        assertThat(onlyOne().outOfDate()).isTrue();
        assertThat(change(id).outOfDate()).isTrue();

        fundingData.publish();
        assertThat(onlyOne().outOfDate()).isTrue();

        // Not known, which is not the same as no.
        fundingData.fail(new FundingDataNotAvailableException("Not there"));
        assertThat(onlyOne().outOfDate()).isNull();
        assertThat(change(id).outOfDate()).isNull();
    }

    @Test
    void proposalThatIsUpdatedIsNoLongerOutOfDate() {
        fundingData.publish(grant());
        read(GRANT, "<p>Closing date: 31 March 2027</p>");
        read(GRANT, "<p>Closing date: 30 April 2027</p>");

        // A person has published the new date by hand.
        fundingData.publish(StandInFundingData.with(grant(), "closesOn", "\"2027-04-30\""));
        read(GRANT, "<p>Closing date: 30 April 2027</p><p>Cafes can apply.</p>");

        assertThat(onlyOne().outOfDate()).isFalse();
        assertThat(onlyOne().items()).isEmpty();
    }

    @Test
    void eachSchemeThatStillHasThePageGetsAProposalOfItsOwn() {
        fundingData.publish(
                grant(),
                scheme("same", GRANT, "open"),
                scheme("moved", GRANT, "open"),
                scheme("closed", GRANT, "open"),
                scheme("removed", GRANT, "open"));
        read(GRANT, "<p>One</p>");
        readWithoutProposing(GRANT, "<p>Two</p>");
        fundingData.publish(
                grant(),
                scheme("same", GRANT, "open"),
                scheme("moved", LOAN, "open"),
                scheme("closed", GRANT, "closed-permanent"));

        proposeAll();

        assertThat(waiting())
                .extracting(ProposedChangeList.Summary::schemeId)
                .containsExactlyInAnyOrder("grant", "same");
    }

    @Test
    void changeIsNotLostIfTheApiCannotBeRead(CapturedOutput output) {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        readWithoutProposing(GRANT, "<p>Two</p>");
        fundingData.fail(new FundingDataNotAvailableException("Not there"));

        assertThat(proposer.run()).isTrue();
        // It waits before it asks again.
        assertThat(proposer.run()).isFalse();
        assertThat(changes.count()).isZero();
        assertThat(output.getAll()).contains("No change is proposed yet");

        // As after a restart.
        fundingData.reset();
        fundingData.publish(grant());
        proposer = newProposer();
        proposeAll();
        assertThat(onlyOne().schemeId()).isEqualTo("grant");
    }

    @Test
    void errorWithOnePageDoesNotHoldUpTheOthers(CapturedOutput output) {
        fundingData.publish(grant(), scheme("loan", LOAN, "open"));
        site.page(LOAN, "<p>One</p>");
        read(GRANT, "<p>One</p>");
        site.page(LOAN, "<p>Two</p>");
        readWithoutProposing(GRANT, "<p>Two</p>");
        var broken = pages.findByResultAndProposedAtIsNullOrderByFinishedAtAscIdAsc("changed")
                .getFirst();
        failOnce();

        proposeAll();

        assertThat(output.getAll())
                .contains("No change could be proposed for a page that has changed. Page: " + broken.getId());
        assertThat(waiting()).hasSize(1);
        assertThat(pages.findById(broken.getId()).orElseThrow().getProposedAt()).isNull();
    }

    @Test
    void copiesAreKeptWhileAProposalIsOpenAndItsWordsGoWithThemAfterwards() {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        read(GRANT, "<p>Two</p>");
        read(GRANT, "<p>Three</p>");
        UUID id = onlyOne().id();
        ageCopies();

        remover.remove();

        // The first and the last are kept. The one between is not needed.
        assertThat(copies()).isEqualTo(2);
        read(GRANT, "<p>Four</p>");
        assertThat(change(id).linesRemoved()).containsExactly("One");

        reject(id, change(id).version(), "No", PERSON).expectStatus().isNoContent();
        assertThat(change(id).items()).isNotNull();
        ageCopies();
        remover.remove();

        var ended = change(id);
        assertThat(ended.items()).isNull();
        assertThat(ended.linesRemoved()).isNull();
        assertThat(ended.linesAdded()).isNull();
        assertThat(Objects.requireNonNull(ended.decision()).reason()).isEqualTo("No");
    }

    @Test
    void copiesOfAChangedPageAreKeptUntilItHasBeenLookedAt() {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        readWithoutProposing(GRANT, "<p>Two</p>");
        ageCopies();

        remover.remove();
        proposeAll();

        assertThat(change(onlyOne().id()).linesRemoved()).containsExactly("One");
    }

    @Test
    void apiIsNotToldThatThePageIsUnchangedWhileAChangeIsWaiting() {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        // Not yet proposed, as when the API was down
        readWithoutProposing(GRANT, "<p>Two</p>");
        readWithoutProposing(GRANT, "<p>Two</p>");
        assertThat(fundingData.unchanged()).isEmpty();
        // Proposed, and not yet decided
        proposeAll();
        read(GRANT, "<p>Two</p>");
        assertThat(fundingData.unchanged()).isEmpty();

        UUID id = onlyOne().id();
        reject(id, change(id).version(), "No", PERSON).expectStatus().isNoContent();
        read(GRANT, "<p>Two</p>");
        assertThat(fundingData.unchanged())
                .singleElement()
                .satisfies(unchanged -> assertThat(unchanged.schemeId()).isEqualTo("grant"));
    }

    @Test
    void databaseAllowsOnlyOneOpenProposalForAScheme() {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        read(GRANT, "<p>Two</p>");
        var open = changes.findById(onlyOne().id()).orElseThrow();
        var second = new ProposedChangeEntity("grant", Instant.now());
        second.found("Growth Grant", GRANT, "{}", open.getPageFetchId(), open.getComparedWithId(), Instant.now());

        assertThatThrownBy(() -> changes.saveAndFlush(second)).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static PublishedScheme grant() {
        return StandInFundingData.with(
                StandInFundingData.scheme("grant", "Growth Grant", "Example Council", GRANT, "open"),
                "closesOn",
                "\"2027-03-31\"");
    }

    private static PublishedScheme scheme(String id, String url, String status) {
        return StandInFundingData.scheme(id, "Scheme " + id, "Example Council", url, status);
    }

    private ChangeProposer newProposer() {
        return newProposer(transaction);
    }

    private ChangeProposer newProposer(TransactionTemplate transaction) {
        return new ChangeProposer(pages, fetches, changes, fundingData, transaction, jsonMapper);
    }

    // Does this once everything has been read and worked out, and before any of it is saved.
    private TransactionTemplate justBefore(Runnable work) {
        return new TransactionTemplate(Objects.requireNonNull(transaction.getTransactionManager())) {
            @Override
            public <T extends @Nullable Object> T execute(TransactionCallback<T> action) {
                work.run();
                return super.execute(action);
            }
        };
    }

    private void failOnce() {
        fundingData.changeSpecification(specification -> {
            fundingData.changeSpecification(same -> same);
            throw new IllegalStateException("Broken");
        });
    }

    // A run a week after the one before, with the page as it is by then.
    private void read(String address, String body) {
        readWithoutProposing(address, body);
        proposeAll();
    }

    private void readWithoutProposing(String address, String body) {
        site.page(address, "<h1>Growth Grant</h1>" + body);
        jdbcClient
                .sql("update reading_runs set started_at = started_at - interval '7 days'")
                .update();
        long before = runs.count();
        var reader = new PublishedPageReader(
                queue,
                fetchService,
                fundingData,
                new PublishedPagesProperties(Period.ofDays(7)),
                new PageProperties("https://www.example.org/contact", Period.ofDays(90)));
        for (int i = 0; i < 20 && (runs.count() == before || isUnderWay()); i++) {
            reader.run();
        }
        assertThat(runs.count()).isEqualTo(before + 1);
        assertThat(isUnderWay()).isFalse();
    }

    private boolean isUnderWay() {
        return runs.findFirstByOrderByStartedAtDesc().orElseThrow().getFinishedAt() == null;
    }

    private void proposeAll() {
        for (int i = 0; i < 20 && proposer.run(); i++) {}
    }

    private void ageCopies() {
        jdbcClient
                .sql("update page_fetches set fetched_at = fetched_at - interval '200 days'")
                .update();
    }

    private long copies() {
        return fetches.findAll().stream()
                .filter(fetch -> fetch.getCopy() != null)
                .count();
    }

    private List<ProposedChangeList.Summary> waiting() {
        return Objects.requireNonNull(get("/v1/proposed-changes")
                        .expectStatus()
                        .isOk()
                        .expectBody(ProposedChangeList.class)
                        .returnResult()
                        .getResponseBody())
                .changes();
    }

    private ProposedChangeList.Summary onlyOne() {
        assertThat(waiting()).hasSize(1);
        return waiting().getFirst();
    }

    private ProposedChange change(UUID id) {
        return Objects.requireNonNull(get("/v1/proposed-changes/" + id)
                .expectStatus()
                .isOk()
                .expectBody(ProposedChange.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec reject(UUID id, int version, String reason, @Nullable String person) {
        return send(id, jsonMapper.writeValueAsString(Map.of("version", version, "reason", reason)), person);
    }

    private WebTestClient.ResponseSpec send(UUID id, String body, @Nullable String person) {
        return webTestClient
                .post()
                .uri("/v1/proposed-changes/" + id + "/reject")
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
