package uk.gov.business.fundingvalidator.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import uk.gov.business.fundingvalidator.constants.CheckProblem;
import uk.gov.business.fundingvalidator.constants.CheckState;
import uk.gov.business.fundingvalidator.constants.FetchOutcome;
import uk.gov.business.fundingvalidator.integration.IntegrationTestBase;
import uk.gov.business.fundingvalidator.jpa.CheckEntity;
import uk.gov.business.fundingvalidator.jpa.PageFetchEntity;
import uk.gov.business.fundingvalidator.jpa.repository.CheckRepository;
import uk.gov.business.fundingvalidator.jpa.repository.PageFetchRepository;
import uk.gov.business.fundingvalidator.page.PageLimits;
import uk.gov.business.fundingvalidator.page.PageReader;
import uk.gov.business.fundingvalidator.page.SiteClient;
import uk.gov.business.fundingvalidator.page.StandInSite;

@DisplayName("Doing the checks that were asked for")
@ExtendWith(OutputCaptureExtension.class)
class CheckWorkerTest extends IntegrationTestBase {

    private static final String PAGE = "https://funding.example/grant";
    private static final String OTHER_PAGE = "https://funding.example/loan";
    // The usual limits, without the waits.
    private static final PageLimits QUICK = new PageLimits(
            Duration.ofMillis(1),
            PageLimits.USUAL.request(),
            Duration.ofMillis(1),
            PageLimits.USUAL.whole(),
            PageLimits.USUAL.bytes());
    private static final RequestedBy PERSON = new RequestedBy("funding-admin", "token-1", "team-1");

    @Autowired
    private CheckRepository repository;

    @Autowired
    private PageFetchRepository fetches;

    @Autowired
    private CheckService service;

    @Autowired
    private CheckQueue queue;

    @Autowired
    private DraftService draftService;

    @Autowired
    private CheckWorker workerAsItIsSetUp;

    @Autowired
    private ScheduledTaskHolder scheduledTasks;

    @Autowired
    private JdbcClient jdbcClient;

    private StandInSite site;
    private SiteClient client;
    private CheckWorker worker;

    @BeforeEach
    void start() {
        repository.deleteAll();
        fetches.deleteAllInBatch();
        site = new StandInSite();
        client = site.client("https://www.example.org/contact", QUICK);
        worker = new CheckWorker(queue, new PageFetchService(new PageReader(client, QUICK), fetches), draftService);
    }

    // Other tests remove every fetch, which a check would prevent.
    @AfterEach
    void stop() throws Exception {
        repository.deleteAll();
        client.close();
        site.close();
    }

    @Test
    void pageIsFetchedAndTheCheckIsReadyWithItsCopy(CapturedOutput output) {
        site.page(PAGE, "<h1>Growth Grant</h1>");
        var id = ask(PAGE);

        worker.run();

        var check = check(id);
        assertThat(check.getState()).isEqualTo(CheckState.READY_FOR_REVIEW);
        assertThat(check.getProblem()).isNull();
        assertThat(check.getFinishedAt()).isBetween(check.getRequestedAt(), Instant.now());
        assertThat(fetch(check).getCopy()).contains("Growth Grant");
        assertThat(output.getAll()).contains("Check: " + id).doesNotContain(PAGE);

        // There is nothing more to do.
        worker.run();
        assertThat(fetches.count()).isOne();
    }

    @Test
    void checksAreDoneOneAtTimeInTheOrderTheyWereAskedFor() {
        site.page(PAGE, "<p>One</p>").page(OTHER_PAGE, "<p>Two</p>");
        var first = ask(PAGE);
        var second = ask(OTHER_PAGE);

        worker.run();
        assertThat(check(first).getState()).isEqualTo(CheckState.READY_FOR_REVIEW);
        assertThat(check(second).getState()).isEqualTo(CheckState.WAITING);

        worker.run();
        assertThat(check(second).getState()).isEqualTo(CheckState.READY_FOR_REVIEW);
    }

    @Test
    void siteThatFailsIsTriedThreeTimesWithWaitBetween() {
        site.on(PAGE, StandInSite.answer(503, "text/html", "Busy"));
        var id = ask(PAGE);

        for (var wait : new Duration[] {Duration.ofMinutes(1), Duration.ofMinutes(5)}) {
            worker.run();
            var check = check(id);
            assertThat(check.getState()).isEqualTo(CheckState.WAITING);
            assertThat(check.getProblem()).isNull();
            assertThat(check.getStartAfter())
                    .isBetween(
                            Instant.now().plus(wait).minusSeconds(30),
                            Instant.now().plus(wait));

            // It is not tried before then, and does not keep others waiting.
            int asked = site.asked().size();
            worker.run();
            assertThat(site.asked()).hasSize(asked);
            endWait(id);
        }
        worker.run();

        var check = check(id);
        assertThat(check.getState()).isEqualTo(CheckState.COULD_NOT_BE_CHECKED);
        assertThat(check.getProblem()).isEqualTo(CheckProblem.SITE_FAILED);
        assertThat(check.getFinishedAt()).isNotNull();
        assertThat(fetch(check).getStatusCode()).isEqualTo(503);
        assertThat(fetches.count()).isEqualTo(3);
    }

    @Test
    void siteThatRecoversIsRead() {
        site.on(PAGE, StandInSite.answer(503, "text/html", "Busy"));
        var id = ask(PAGE);
        worker.run();
        site.page(PAGE, "<h1>Growth Grant</h1>");
        endWait(id);

        worker.run();

        assertThat(check(id).getState()).isEqualTo(CheckState.READY_FOR_REVIEW);
    }

    // Asking again would give the same answer, and a site that says no should not be asked again.
    @Test
    void pageThatWillNotBeReadHoweverOftenItIsAskedForIsTriedOnce() {
        var notFound = ask(PAGE);
        var inside = ask("https://inside.example/");

        worker.run();
        worker.run();

        assertThat(check(notFound).getProblem()).isEqualTo(CheckProblem.NOT_FOUND);
        assertThat(check(inside).getProblem()).isEqualTo(CheckProblem.ADDRESS_NOT_ALLOWED);
        assertThat(fetches.count()).isEqualTo(2);
    }

    @Test
    void checkLeftPartWayThroughIsStartedAgainAfterFourMinutes() {
        site.page(PAGE, "<p>One</p>").page(OTHER_PAGE, "<p>Two</p>");
        var first = ask(PAGE);
        var second = ask(OTHER_PAGE);
        // The validator stops here, before anything is recorded.
        queue.startNext().orElseThrow();
        var started = check(first);
        assertThat(started.getState()).isEqualTo(CheckState.BEING_CHECKED);
        assertThat(started.getStartAfter())
                .isBetween(Instant.now().plusSeconds(210), Instant.now().plusSeconds(240));

        // Another copy of the validator could still be doing it, so it is left alone until then.
        worker.run();
        worker.run();
        assertThat(check(first).getState()).isEqualTo(CheckState.BEING_CHECKED);
        assertThat(check(second).getState()).isEqualTo(CheckState.READY_FOR_REVIEW);

        endWait(first);
        worker.run();
        assertThat(check(first).getState()).isEqualTo(CheckState.READY_FOR_REVIEW);
        assertThat(check(first).getStarts()).isEqualTo(2);
    }

    @Test
    void validatorThatIsStoppedWhileItWaitsForSiteLeavesTheCheckToBeStartedAgain() throws Exception {
        // The page cannot be asked for until 20 seconds after the rules.
        site.on(
                        "https://funding.example/robots.txt",
                        StandInSite.answer(200, "text/plain", "User-agent: *\nCrawl-delay: 20"))
                .page(PAGE, "<h1>Growth Grant</h1>");
        var id = ask(PAGE);
        var ended = new CountDownLatch(1);
        var thread = Thread.ofPlatform().start(() -> {
            worker.run();
            ended.countDown();
        });
        while (site.asked().isEmpty()) {
            Thread.sleep(10);
        }
        Thread.sleep(200);

        thread.interrupt();

        assertThat(ended.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(check(id).getState()).isEqualTo(CheckState.BEING_CHECKED);
        assertThat(fetches.count()).isZero();
    }

    @Test
    void validatorThatIsStoppedDuringRequestDoesNotBlameTheSite() throws Exception {
        var asked = new CountDownLatch(1);
        var stopped = new CountDownLatch(1);
        site.on(PAGE, exchange -> {
            asked.countDown();
            // The answer never comes.
            try (exchange) {
                stopped.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        var id = ask(PAGE);
        var thread = Thread.ofPlatform().start(worker::run);
        assertThat(asked.await(10, TimeUnit.SECONDS)).isTrue();

        client.close();
        thread.join(Duration.ofSeconds(10));
        stopped.countDown();

        assertThat(thread.isAlive()).isFalse();
        assertThat(check(id).getState()).isEqualTo(CheckState.BEING_CHECKED);
        assertThat(fetches.count()).isZero();
    }

    @Test
    void checkThatIsNeverFinishedIsGivenUpInTheEnd() {
        var id = ask(PAGE);
        for (int i = 0; i < 5; i++) {
            assertThat(queue.startNext()).isPresent();
            endWait(id);
        }

        assertThat(queue.startNext()).isEmpty();

        assertThat(check(id).getState()).isEqualTo(CheckState.COULD_NOT_BE_CHECKED);
        assertThat(check(id).getProblem()).isEqualTo(CheckProblem.INTERRUPTED);
    }

    // As when a new version starts before the old one has quite stopped.
    @Test
    void resultIsNotRecordedIfTheCheckHasBeenStartedAgainSince() {
        var id = ask(PAGE);
        var old = queue.startNext().orElseThrow();
        endWait(id);
        queue.startNext().orElseThrow();

        assertThatThrownBy(() -> queue.fail(old, CheckProblem.NOT_FOUND, null))
                .isInstanceOf(OptimisticLockingFailureException.class);

        assertThat(check(id).getState()).isEqualTo(CheckState.BEING_CHECKED);
    }

    @Test
    void errorInTheValidatorIsLoggedAndTheCheckIsTriedAgain(CapturedOutput output) throws Exception {
        var id = ask(PAGE);
        var broken = new CheckWorker(queue, new PageFetchService(null, fetches), draftService);

        for (int i = 0; i < 3; i++) {
            broken.run();
            endWait(id);
        }

        assertThat(check(id).getProblem()).isEqualTo(CheckProblem.VALIDATOR_FAILED);
        assertThat(output.getAll()).contains("Unexpected error in a check. Check: " + id);
    }

    // No contact address is agreed yet, so none is set.
    @Test
    void checkSaysThatFetchingIsNotSetUpUntilThereIsContactAddress() {
        var id = ask(PAGE);

        workerAsItIsSetUp.run();

        assertThat(check(id).getState()).isEqualTo(CheckState.COULD_NOT_BE_CHECKED);
        assertThat(check(id).getProblem()).isEqualTo(CheckProblem.FETCHING_NOT_SET_UP);
    }

    // The database has its own list of them.
    @Test
    void everyProblemCanBeRecordedAndEveryOutcomeButReadIsOne() {
        for (var problem : CheckProblem.values()) {
            var check = new CheckEntity(PAGE, "team-1", "funding-admin", "token-1", Instant.now());
            check.giveUp(problem, null, Instant.now());
            assertThat(check(repository.save(check).getId()).getProblem()).isEqualTo(problem);
        }
        assertThat(Arrays.stream(CheckProblem.values()).map(CheckProblem::code))
                .containsAll(Arrays.stream(FetchOutcome.values())
                        .filter(outcome -> outcome != FetchOutcome.READ)
                        .map(FetchOutcome::code)
                        .toList());
    }

    @Test
    void databaseRefusesAnEmailAddressForThePerson() {
        var check = new CheckEntity(PAGE, "sam@example.gov.uk", "funding-admin", "token-1", Instant.now());

        assertThatThrownBy(() -> repository.save(check)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void checksAreDoneByThemselves() {
        assertThat(scheduledTasks.getScheduledTasks())
                .anySatisfy(task -> assertThat(task.toString()).contains("BackgroundWorker.run"));
    }

    private UUID ask(String address) {
        return service.request(address, PERSON, null).check().id();
    }

    private CheckEntity check(UUID id) {
        return repository.findById(id).orElseThrow();
    }

    private PageFetchEntity fetch(CheckEntity check) {
        return fetches.findById(check.getPageFetchId()).orElseThrow();
    }

    private void endWait(UUID id) {
        jdbcClient
                .sql("update checks set start_after = requested_at where id = :id")
                .param("id", id)
                .update();
    }
}
