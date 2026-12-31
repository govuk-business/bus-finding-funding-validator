package uk.gov.business.fundingvalidator.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
import uk.gov.business.fundingvalidator.constants.ProposedChangeReason;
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
import uk.gov.business.fundingvalidator.service.ClosingDateChecker;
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
    private ClosingDateChecker checker;

    @BeforeEach
    void start() {
        removeAll();
        site = new StandInSite();
        client = site.client("https://www.example.org/contact", QUICK);
        fetchService = new PageFetchService(new PageReader(client, QUICK), fetches);
        proposer = newProposer();
        checker = closingDates();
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
        expectProblem(approve(id, change(id).version(), PERSON), 409, "Proposed change not decided");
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
    void approvedChangeLeavesTheListAndComesBackOnlyIfThePageChangesAgain(CapturedOutput output) {
        fundingData.publish(grant());
        read(GRANT, "<p>Closing date: 31 March 2027</p>");
        read(GRANT, "<p>Closing date: 30 April 2027</p>");
        UUID id = onlyOne().id();
        // As the Funding admin does first.
        fundingData.publish(StandInFundingData.with(grant(), "closesOn", "\"2027-04-30\""));

        approve(id, change(id).version(), PERSON).expectStatus().isNoContent();

        assertThat(waiting()).isEmpty();
        var approved = change(id);
        assertThat(approved.state()).isEqualTo(ProposedChangeState.APPROVED);
        assertThat(approved.outOfDate()).isNull();
        assertThat(approved.items()).containsOnlyKeys("closesOn");
        var decision = Objects.requireNonNull(approved.decision());
        assertThat(decision.decidedBy()).isEqualTo(PERSON);
        assertThat(decision.reason()).isNull();
        assertThat(output.getAll()).contains("A proposed change was approved. Proposed change: " + id);

        // The page is as it was approved, so the API is told again that it has not changed.
        int before = fundingData.unchanged().size();
        read(GRANT, "<p>Closing date: 30 April 2027</p>");
        assertThat(waiting()).isEmpty();
        assertThat(fundingData.unchanged()).hasSize(before + 1);
        read(GRANT, "<p>Closing date: 31 May 2027</p>");
        assertThat(onlyOne().id()).isNotEqualTo(id);
    }

    @Test
    void approvalNeedsTheVersionThatWasReadAndAPerson() {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        read(GRANT, "<p>Two</p>");
        UUID id = onlyOne().id();
        int version = change(id).version();

        expectProblem(approve(id, version, null), 400, "Person not given");
        expectProblem(approve(id, version, "someone@example.org"), 400, "Person not given");
        expectProblem(approve(UUID.randomUUID(), 0, PERSON), 404, "Proposed change not found");
        expectProblem(send("approve", id, "{}", PERSON), 400, "Bad request");
        read(GRANT, "<p>Three</p>");
        expectProblem(approve(id, version, PERSON), 409, "Proposed change not decided");
        assertThat(onlyOne().id()).isEqualTo(id);
    }

    @Test
    void approvingAgainChangesNothingAndADecisionIsFinal(CapturedOutput output) {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        read(GRANT, "<p>Two</p>");
        UUID id = onlyOne().id();
        int version = change(id).version();
        approve(id, version, PERSON).expectStatus().isNoContent();
        var approved = change(id);

        approve(id, version, "team-2").expectStatus().isNoContent();

        assertThat(change(id)).isEqualTo(approved);
        assertThat(output.getOut().split("A proposed change was approved", -1)).hasSize(2);
        expectProblem(reject(id, approved.version(), "No", PERSON), 409, "Proposed change not decided");

        read(GRANT, "<p>Three</p>");
        UUID rejected = onlyOne().id();
        reject(rejected, change(rejected).version(), "No", PERSON)
                .expectStatus()
                .isNoContent();
        expectProblem(approve(rejected, change(rejected).version(), PERSON), 409, "Proposed change not decided");
    }

    // The other decision is made, and not yet saved, when the approval is sent.
    @ParameterizedTest
    @ValueSource(strings = {"approved", "rejected"})
    void approvalAtTheSameMomentAsAnotherDecisionLeavesThatOneAsItIs(String other, CapturedOutput output) {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        read(GRANT, "<p>Two</p>");
        UUID id = onlyOne().id();
        int version = change(id).version();

        var approving = Objects.requireNonNull(transaction.execute(_ -> {
            jdbcClient.sql("""
                            update proposed_changes set state = :state, version = version + 1, decided_by = 'team-2',
                              decided_by_service = 'admin', decided_with_token = 'token', decided_at = now(),
                              rejection_reason = case when :state = 'rejected' then 'No' end
                            """).param("state", other).update();
            var sent = CompletableFuture.supplyAsync(() -> approve(id, version, PERSON));
            waitUntilHeldUp();
            return sent;
        }));

        if (other.equals("approved")) {
            approving.join().expectStatus().isNoContent();
        } else {
            expectProblem(approving.join(), 409, "Proposed change not decided");
        }
        assertThat(Objects.requireNonNull(change(id).decision()).decidedBy()).isEqualTo("team-2");
        assertThat(output).doesNotContain("A proposed change was approved");
    }

    @ParameterizedTest
    @ValueSource(strings = {"approve", "reject"})
    void decisionNeedsTheWriteRole(String decision) {
        var response = webTestClient
                .post()
                .uri("/v1/proposed-changes/" + UUID.randomUUID() + "/" + decision)
                .headers(setAuthorisation(Roles.READ))
                .header(RequestedBy.HEADER, PERSON)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"version\": 0, \"reason\": \"No\"}")
                .exchange();
        expectProblem(response, 403, "Not allowed");

        var noToken = webTestClient
                .post()
                .uri("/v1/proposed-changes/" + UUID.randomUUID() + "/" + decision)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"version\": 0, \"reason\": \"No\"}")
                .exchange();
        expectProblem(noToken, 401, "Token required");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"version\": 0}", "{\"reason\": \"No\"}", "not json"})
    void rejectionThatCannotBeReadIsRefused(String body) {
        expectProblem(send("reject", UUID.randomUUID(), body, PERSON), 400, "Bad request");
    }

    @ParameterizedTest
    @EnumSource(names = {"APPROVED", "REJECTED"})
    void decisionAtTheSameMomentAsAnUpdateIsKeptAndTheNewChangeIsProposedAfterwards(ProposedChangeState decision) {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        read(GRANT, "<p>Two</p>");
        UUID id = onlyOne().id();
        readWithoutProposing(GRANT, "<p>Three</p>");
        proposer = newProposer(justBefore(() -> {
            int version = change(id).version();
            var decided = decision == ProposedChangeState.APPROVED
                    ? approve(id, version, PERSON)
                    : reject(id, version, "No", PERSON);
            decided.expectStatus().isNoContent();
        }));

        proposer.run();
        assertThat(change(id).state()).isEqualTo(decision);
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
        var broken = pages.findByResultInAndProposedAtIsNullOrderByFinishedAtAscIdAsc(List.of("changed"))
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

    @Test
    void schemeIsOnTheListTheDayAfterItsClosingDate(CapturedOutput output) {
        var today = LocalDate.now(ZoneId.of("Europe/London"));
        fundingData.publish(
                closing("yesterday", today.minusDays(1), "open"),
                closing("today", today, "open"),
                closing("later", today.plusDays(1), "open"),
                closing("next-round", today.minusDays(1), "closed-cyclical"),
                closing("over", today.minusDays(1), "closed-permanent"),
                scheme("no-date", LOAN, "open"));

        lookAtClosingDates();

        var listed = onlyOne();
        assertThat(listed.schemeId()).isEqualTo("yesterday");
        assertThat(listed.reasons()).containsExactly(ProposedChangeReason.CLOSING_DATE_PASSED);
        assertThat(listed.closingDatePassed()).isEqualTo(today.minusDays(1));
        assertThat(listed.items()).isEmpty();
        assertThat(listed.outOfDate()).isFalse();
        var change = change(listed.id());
        assertThat(change.reasons()).containsExactly(ProposedChangeReason.CLOSING_DATE_PASSED);
        assertThat(change.pageGone()).isNull();
        assertThat(change.updatedAt()).isEqualTo(change.foundAt());
        // No page is read for it.
        assertThat(change.lastRead()).isNull();
        assertThat(site.requests()).isEmpty();
        assertThat(output.getAll()).contains("Proposed closing a scheme, as its closing date has passed");

        // Looking again, as after a restart, changes nothing.
        lookAtClosingDates();
        assertThat(change(listed.id())).isEqualTo(change);
    }

    @Test
    void closingDatesAreLookedAtOnceADayAndOnlyIfThePagesAreRead() {
        fundingData.publish(closing("grant", LocalDate.of(2026, 1, 31), "open"));
        new ClosingDateChecker(changes, pages, fundingData, jsonMapper, new PublishedPagesProperties(null)).run();
        assertThat(waiting()).isEmpty();

        var checker = closingDates();
        checker.run();
        changes.deleteAllInBatch();
        checker.run();

        assertThat(waiting()).isEmpty();
    }

    @Test
    void closingDatesAreLookedAtLaterIfTheApiCannotBeRead(CapturedOutput output) {
        fundingData.fail(new FundingDataNotAvailableException("Not there"));
        var checker = closingDates();
        checker.run();
        assertThat(output.getAll()).contains("Closing dates are not looked at yet");
        fundingData.reset();
        fundingData.publish(closing("grant", LocalDate.of(2026, 1, 31), "open"));
        // It waits before it asks again.
        checker.run();
        assertThat(waiting()).isEmpty();

        lookAtClosingDates();
        assertThat(waiting()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"approve", "reject"})
    void closingDateThatWasDecidedAboutDoesNotComeBackButALaterOneDoes(String decision) {
        fundingData.publish(closing("grant", LocalDate.of(2026, 1, 31), "open"));
        lookAtClosingDates();
        UUID id = onlyOne().id();
        send(decision, id, "{\"version\": 0, \"reason\": \"Still open\"}", PERSON)
                .expectStatus()
                .isNoContent();

        lookAtClosingDates();
        assertThat(waiting()).isEmpty();
        assertThat(change(id).reasons()).containsExactly(ProposedChangeReason.CLOSING_DATE_PASSED);
        // What was published is not the words of a page, so it stays.
        remover.remove();
        assertThat(change(id).items()).isEmpty();

        fundingData.publish(closing("grant", LocalDate.of(2026, 2, 28), "open"));
        lookAtClosingDates();
        assertThat(onlyOne().closingDatePassed()).isEqualTo(LocalDate.of(2026, 2, 28));
    }

    @Test
    void proposalToCloseIsWithdrawnOnceTheSchemeIsClosedOrHasALaterDate(CapturedOutput output) {
        fundingData.publish(
                closing("one", LocalDate.of(2026, 1, 31), "open"), closing("two", LocalDate.of(2026, 1, 31), "open"));
        lookAtClosingDates();
        var ids = waiting().stream().map(ProposedChangeList.Summary::id).toList();
        assertThat(ids).hasSize(2);
        fundingData.publish(
                closing("one", LocalDate.of(2026, 1, 31), "closed-cyclical"),
                closing("two", LocalDate.of(2099, 1, 31), "open"));

        lookAtClosingDates();

        assertThat(waiting()).isEmpty();
        assertThat(ids).allSatisfy(id -> {
            assertThat(change(id).state()).isEqualTo(ProposedChangeState.WITHDRAWN);
            // Why it was there stays on the record.
            assertThat(change(id).closingDatePassed()).isEqualTo(LocalDate.of(2026, 1, 31));
        });
        assertThat(output.getAll()).contains("Withdrew a proposal to close a scheme");
    }

    @Test
    void pageThatHasGoneIsOnTheListWithWhatItLastSaid(CapturedOutput output) {
        fundingData.publish(scheme("grant", GRANT, "open"), scheme("next-round", GRANT, "closed-cyclical"));
        read(GRANT, "<p>Shops can apply.</p>");

        gone(GRANT);

        var change = change(onlyOne().id());
        assertThat(change.schemeId()).isEqualTo("grant");
        assertThat(change.updatedAt()).isEqualTo(change.foundAt());
        assertThat(change.reasons()).containsExactly(ProposedChangeReason.PAGE_GONE);
        assertThat(Objects.requireNonNull(change.pageGone()).sentToHomePage()).isFalse();
        var lastRead = Objects.requireNonNull(change.lastRead());
        assertThat(lastRead.lines()).containsExactly("Growth Grant", "Shops can apply.");
        assertThat(lastRead.readAt()).isBefore(change.pageGone().foundAt());
        assertThat(output.getAll()).contains("Proposed closing a scheme, as its page has gone");

        // Another week changes nothing.
        gone(GRANT);
        lookAtClosingDates();
        assertThat(change(onlyOne().id())).isEqualTo(change);
    }

    @Test
    void pageThatLeadsToTheHomePageSaysSo() {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        site.page("https://funding.example/", "<h1>Welcome</h1>").redirect(GRANT, "https://funding.example/");
        run();
        proposeAll();

        var change = change(onlyOne().id());
        assertThat(change.reasons()).containsExactly(ProposedChangeReason.PAGE_GONE);
        assertThat(Objects.requireNonNull(change.pageGone()).sentToHomePage()).isTrue();
        assertThat(Objects.requireNonNull(
                        Objects.requireNonNull(change.lastRead()).lines()))
                .contains("One");
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 429, 500, 503})
    void siteThatRefusesOrIsNotWorkingNeverLeadsToAProposal(int status) {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        site.on(GRANT, StandInSite.answer(status, "text/html", "No"));

        run();
        run();
        proposeAll();
        lookAtClosingDates();

        assertThat(changes.count()).isZero();
    }

    @Test
    void pageThatComesBackTakesTheProposalOffTheList() {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        gone(GRANT);
        UUID id = onlyOne().id();

        // The schemes have been looked at today, which does not hold it up.
        checker.run();
        read(GRANT, "<p>One</p>");
        // It is as it was, so the API is told so.
        assertThat(fundingData.unchanged()).hasSize(1);
        checker.run();

        assertThat(waiting()).isEmpty();
        assertThat(change(id).state()).isEqualTo(ProposedChangeState.WITHDRAWN);
        assertThat(change(id).reasons()).containsExactly(ProposedChangeReason.PAGE_GONE);
    }

    @Test
    void pageThatCameBackBeforeItWasProposedIsNotProposed() {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        site.on(GRANT, StandInSite.answer(404, "text/html", "Not here"));
        run();

        read(GRANT, "<p>One</p>");

        assertThat(changes.count()).isZero();
        assertThat(proposer.run()).isFalse();
    }

    @Test
    void schemeThatIsGivenAnotherPageIsNoLongerThereForTheOldOne() {
        fundingData.publish(closing("grant", LocalDate.of(2026, 1, 31), "open"));
        read(GRANT, "<p>One</p>");
        gone(GRANT);
        lookAtClosingDates();
        assertThat(onlyOne().reasons())
                .containsExactly(ProposedChangeReason.PAGE_GONE, ProposedChangeReason.CLOSING_DATE_PASSED);
        fundingData.publish(StandInFundingData.with(scheme("grant", LOAN, "open"), "closesOn", "\"2026-01-31\""));

        lookAtClosingDates();

        assertThat(onlyOne().reasons()).containsExactly(ProposedChangeReason.CLOSING_DATE_PASSED);
        assertThat(onlyOne().address()).isEqualTo(LOAN);
        assertThat(change(onlyOne().id()).lastRead()).isNull();
    }

    @Test
    void anotherCopyOfTheValidatorCanAddAProposalAtTheSameMoment(CapturedOutput output) {
        fundingData.publish(closing("grant", LocalDate.of(2026, 1, 31), "open"));
        read(GRANT, "<p>One</p>");
        readWithoutProposing(GRANT, "<p>Two</p>");
        var held = new boolean[] {false};
        var proposerInTheWay = newProposer(justBefore(() -> {
            if (!held[0]) {
                held[0] = true;
                lookAtClosingDates();
            }
        }));

        assertThat(proposerInTheWay.run()).isTrue();
        assertThat(output.getAll())
                .contains("Another proposed change was added at the same moment")
                .doesNotContain("No change could be proposed");
        // It is not left for an hour.
        assertThat(proposerInTheWay.run()).isTrue();

        assertThat(onlyOne().reasons())
                .containsExactly(ProposedChangeReason.PAGE_CHANGED, ProposedChangeReason.CLOSING_DATE_PASSED);
    }

    @Test
    void pageThatComesBackWithAChangeHasChangedAndHasNotGone() {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        gone(GRANT);
        UUID id = onlyOne().id();

        read(GRANT, "<p>Two</p>");

        var change = change(onlyOne().id());
        assertThat(change.id()).isEqualTo(id);
        assertThat(change.reasons()).containsExactly(ProposedChangeReason.PAGE_CHANGED);
        assertThat(change.pageGone()).isNull();
        assertThat(change.linesAdded()).containsExactly("Two");
    }

    @Test
    void goneThatWasDecidedAboutComesBackOnlyIfThePageIsReadAndGoesAgain() {
        fundingData.publish(grant());
        read(GRANT, "<p>One</p>");
        gone(GRANT);
        UUID id = onlyOne().id();
        reject(id, change(id).version(), "It is being rebuilt", PERSON)
                .expectStatus()
                .isNoContent();

        gone(GRANT);
        assertThat(waiting()).isEmpty();

        read(GRANT, "<p>One</p>");
        gone(GRANT);
        assertThat(onlyOne().id()).isNotEqualTo(id);
    }

    @Test
    void schemeIsOnTheListOnceWithEveryReason() {
        fundingData.publish(closing("grant", LocalDate.of(2026, 1, 31), "open"));
        read(GRANT, "<p>One</p>");
        lookAtClosingDates();
        UUID id = onlyOne().id();
        read(GRANT, "<p>Two</p>");
        gone(GRANT);

        var change = change(onlyOne().id());

        assertThat(change.id()).isEqualTo(id);
        assertThat(change.reasons())
                .containsExactly(
                        ProposedChangeReason.PAGE_CHANGED,
                        ProposedChangeReason.PAGE_GONE,
                        ProposedChangeReason.CLOSING_DATE_PASSED);
        assertThat(change.linesAdded()).containsExactly("Two");

        // The change goes when the page is as it was, and the date stays.
        read(GRANT, "<p>One</p>");
        assertThat(change(id).reasons()).containsExactly(ProposedChangeReason.CLOSING_DATE_PASSED);
        assertThat(change(id).linesAdded()).isEmpty();
        // The date goes when it is changed, and nothing is left.
        fundingData.publish(closing("grant", LocalDate.of(2099, 1, 31), "open"));
        lookAtClosingDates();
        assertThat(change(id).state()).isEqualTo(ProposedChangeState.WITHDRAWN);
    }

    @Test
    void changeToThePageStaysWhenTheDateNoLongerApplies() {
        fundingData.publish(closing("grant", LocalDate.of(2026, 1, 31), "open"));
        read(GRANT, "<p>One</p>");
        read(GRANT, "<p>Two</p>");
        lookAtClosingDates();
        assertThat(onlyOne().reasons())
                .containsExactly(ProposedChangeReason.PAGE_CHANGED, ProposedChangeReason.CLOSING_DATE_PASSED);
        fundingData.publish(closing("grant", LocalDate.of(2099, 1, 31), "open"));

        lookAtClosingDates();

        assertThat(onlyOne().reasons()).containsExactly(ProposedChangeReason.PAGE_CHANGED);
        assertThat(change(onlyOne().id()).linesAdded()).containsExactly("Two");
    }

    @Test
    void unchangedPageIsStillRecordedWhileOnlyTheDateIsWaiting() {
        fundingData.publish(closing("grant", LocalDate.of(2026, 1, 31), "open"));
        read(GRANT, "<p>One</p>");
        lookAtClosingDates();

        read(GRANT, "<p>One</p>");

        assertThat(fundingData.unchanged()).hasSize(1);
    }

    private static PublishedScheme closing(String id, LocalDate closesOn, String status) {
        return StandInFundingData.with(scheme(id, GRANT, status), "closesOn", "\"" + closesOn + "\"");
    }

    private ClosingDateChecker closingDates() {
        return new ClosingDateChecker(
                changes, pages, fundingData, jsonMapper, new PublishedPagesProperties(Period.ofDays(7)));
    }

    // As on another day, or after a restart.
    private void lookAtClosingDates() {
        closingDates().run();
    }

    private void gone(String address) {
        site.on(address, StandInSite.answer(404, "text/html", "Not here"));
        run();
        proposeAll();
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
        run();
    }

    // A run a week after the one before, in which each page that has gone is read again a day later.
    private void run() {
        jdbcClient
                .sql("update reading_runs set started_at = started_at - interval '7 days'")
                .update();
        long before = runs.count();
        var reader = new PublishedPageReader(
                queue,
                fetchService,
                fundingData,
                checker,
                new PublishedPagesProperties(Period.ofDays(7)),
                new PageProperties("https://www.example.org/contact", Period.ofDays(90)));
        for (int i = 0; i < 20 && (runs.count() == before || isUnderWay()); i++) {
            reader.run();
            jdbcClient.sql("update reading_run_pages set start_after = now()").update();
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

    // Waits until a statement is held up by the test's own change, which is not yet saved.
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

    private WebTestClient.ResponseSpec reject(UUID id, int version, String reason, @Nullable String person) {
        return send("reject", id, jsonMapper.writeValueAsString(Map.of("version", version, "reason", reason)), person);
    }

    private WebTestClient.ResponseSpec approve(UUID id, int version, @Nullable String person) {
        return send("approve", id, jsonMapper.writeValueAsString(Map.of("version", version)), person);
    }

    private WebTestClient.ResponseSpec send(String decision, UUID id, String body, @Nullable String person) {
        return webTestClient
                .post()
                .uri("/v1/proposed-changes/" + id + "/" + decision)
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
