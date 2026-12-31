package uk.gov.business.fundingvalidator.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import uk.gov.business.fundingvalidator.config.PageProperties;
import uk.gov.business.fundingvalidator.config.PublishedPagesProperties;
import uk.gov.business.fundingvalidator.constants.CheckProblem;
import uk.gov.business.fundingvalidator.constants.CheckState;
import uk.gov.business.fundingvalidator.constants.FetchOutcome;
import uk.gov.business.fundingvalidator.constants.PageResult;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotAvailableException;
import uk.gov.business.fundingvalidator.fundingdata.PublishedScheme;
import uk.gov.business.fundingvalidator.fundingdata.StandInFundingData;
import uk.gov.business.fundingvalidator.fundingdata.StandInFundingData.PageUnchanged;
import uk.gov.business.fundingvalidator.integration.IntegrationTestBase;
import uk.gov.business.fundingvalidator.jpa.ReadingRunEntity;
import uk.gov.business.fundingvalidator.jpa.ReadingRunPageEntity;
import uk.gov.business.fundingvalidator.jpa.repository.CheckRepository;
import uk.gov.business.fundingvalidator.jpa.repository.DraftRepository;
import uk.gov.business.fundingvalidator.jpa.repository.PageFetchRepository;
import uk.gov.business.fundingvalidator.jpa.repository.ReadingRunPageRepository;
import uk.gov.business.fundingvalidator.jpa.repository.ReadingRunRepository;
import uk.gov.business.fundingvalidator.page.PageLimits;
import uk.gov.business.fundingvalidator.page.PageReader;
import uk.gov.business.fundingvalidator.page.SiteClient;
import uk.gov.business.fundingvalidator.page.StandInSite;

@DisplayName("Reading the pages of the published schemes")
@ExtendWith(OutputCaptureExtension.class)
class PublishedPageReaderTest extends IntegrationTestBase {

    private static final String GRANT = "https://funding.example/grant";
    private static final String LOAN = "https://funding.example/loan";
    private static final Period WEEK = Period.ofDays(7);
    private static final String CONTACT = "https://www.example.org/contact";
    // The usual limits, without the waits.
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
    private CheckRepository checks;

    @Autowired
    private DraftRepository drafts;

    @Autowired
    private PublishedPageQueue queue;

    @Autowired
    private PublishedPageReader readerAsItIsSetUp;

    @Autowired
    private PageCopyRemover remover;

    @Autowired
    private CheckQueue checkQueue;

    @Autowired
    private CheckService checkService;

    @Autowired
    private DraftService draftService;

    @Autowired
    private StandInFundingData fundingData;

    @Autowired
    private ChangeProposer proposer;

    @Autowired
    private ClosingDateChecker closingDates;

    @Autowired
    private JdbcClient jdbcClient;

    private StandInSite site;
    private SiteClient client;
    private PageFetchService fetchService;
    private PublishedPageReader reader;

    @BeforeEach
    void start() {
        removeAll();
        site = new StandInSite();
        client = site.client(CONTACT, QUICK);
        fetchService = new PageFetchService(new PageReader(client, QUICK), fetches);
        reader = reader(WEEK, CONTACT);
    }

    // Other tests remove every fetch, which a run would prevent.
    @AfterEach
    void stop() throws Exception {
        removeAll();
        fundingData.reset();
        client.close();
        site.close();
    }

    private void removeAll() {
        pages.deleteAllInBatch();
        runs.deleteAllInBatch();
        checks.deleteAllInBatch();
        drafts.deleteAllInBatch();
        fetches.deleteAllInBatch();
    }

    @Test
    void everyPublishedSchemeHasItsPageReadOnceInRun(CapturedOutput output) {
        site.page(GRANT, "<h1>Growth Grant</h1>").page(LOAN, "<h1>Growth Loan</h1>");
        fundingData.publish(
                scheme("grant", GRANT, "open"),
                scheme("loan", LOAN, "closed-cyclical"),
                scheme("over", "https://funding.example/over", "closed-permanent"),
                scheme("no-page", null, "open"));

        runUntilFinished();

        var run = latestRun();
        assertThat(pagesOf(run))
                .extracting(
                        ReadingRunPageEntity::getAddress,
                        ReadingRunPageEntity::getSchemeIds,
                        ReadingRunPageEntity::getProblem)
                .containsExactly(tuple(GRANT, List.of("grant"), null), tuple(LOAN, List.of("loan"), null));
        assertThat(pagesOf(run)).allSatisfy(page -> {
            assertThat(page.getStarts()).isOne();
            assertThat(page.getFinishedAt()).isNotNull();
        });
        assertThat(fetches.findById(pagesOf(run).getFirst().getPageFetchId()))
                .hasValueSatisfying(fetch -> assertThat(fetch.getCopy()).contains("Growth Grant"));
        assertThat(output.getAll())
                .contains("Run: " + run.getId() + ", first reading: 2, no change: 0, changed: 0, could not be read: 0");
        // It only reads. Nothing is asked of a person.
        assertThat(checks.count()).isZero();
        assertThat(drafts.count()).isZero();
    }

    @Test
    void pageThatSeveralSchemesShareIsReadOnce() {
        site.page(GRANT, "<h1>Growth Grant</h1>");
        fundingData.publish(
                scheme("grant", GRANT, "open"), scheme("same", "https://FUNDING.example/grant#apply", "open"));

        runUntilFinished();

        assertThat(pagesOf(latestRun()))
                .singleElement()
                .satisfies(page -> assertThat(page.getSchemeIds()).containsExactly("grant", "same"));
        assertThat(fetches.count()).isOne();
    }

    @Test
    void eachPageIsComparedWithTheLastTimeItWasRead(CapturedOutput output) {
        site.page(GRANT, "<h1>Growth Grant</h1><p>Up to £5,000</p>").page(LOAN, "<h1>Growth Loan</h1>");
        fundingData.publish(scheme("grant", GRANT, "open"), scheme("loan", LOAN, "open"));
        runUntilFinished();
        var first = latestRun();
        assertThat(pagesOf(first))
                .extracting(ReadingRunPageEntity::getResult, ReadingRunPageEntity::getComparedWithId)
                .containsOnly(tuple(PageResult.FIRST_READING, null));

        // The grant's page cannot be read the second time.
        site.on(GRANT, StandInSite.answer(403, "text/html", "No"));
        site.page(LOAN, "<nav>New menu</nav><h1>Growth Loan</h1>");
        runAgain();
        assertThat(page(GRANT).getResult()).isEqualTo(PageResult.COULD_NOT_BE_READ);
        assertThat(page(LOAN).getResult()).isEqualTo(PageResult.NO_CHANGE);
        assertThat(page(LOAN).getChangedItems()).isNull();
        assertThat(page(LOAN).getLinesAdded()).isNull();

        // So the third time, it is compared with the first.
        site.page(GRANT, "<h1>Growth Grant</h1><p>Up to £9,000</p>");
        runAgain();
        var grant = page(GRANT);
        assertThat(grant.getResult()).isEqualTo(PageResult.CHANGED);
        assertThat(grant.getComparedWithId())
                .isEqualTo(pagesOf(first).getFirst().getPageFetchId());
        assertThat(grant.getLinesRemoved()).containsExactly("Up to £5,000");
        assertThat(grant.getLinesAdded()).containsExactly("Up to £9,000");
        assertThat(output.getAll()).contains("first reading: 0, no change: 1, changed: 1, could not be read: 0");

        // The lines are words of the two copies, so each goes when the copy it is from does.
        removeCopy(grant.getComparedWithId());
        remover.remove();
        assertThat(page(GRANT).getLinesRemoved()).isNull();
        assertThat(page(GRANT).getLinesAdded()).containsExactly("Up to £9,000");
        removeCopy(grant.getPageFetchId());
        remover.remove();
        assertThat(page(GRANT).getLinesAdded()).isNull();
        assertThat(page(GRANT).getResult()).isEqualTo(PageResult.CHANGED);

        // There is then nothing to compare the next one with.
        runAgain();
        assertThat(page(GRANT).getResult()).isEqualTo(PageResult.FIRST_READING);
    }

    @Test
    void apiIsToldOnlyOfPagesThatHaveNotChanged() {
        String gone = "https://funding.example/gone";
        site.page(GRANT, "<h1>Growth Grant</h1>")
                .page(LOAN, "<h1>Growth Loan</h1>")
                .page(gone, "<h1>Gone</h1>");
        String written = "https://FUNDING.example/grant#apply";
        fundingData.publish(
                scheme("grant", GRANT, "open"),
                scheme("same", written, "open"),
                scheme("over", GRANT, "closed-permanent"),
                scheme("loan", LOAN, "open"),
                scheme("gone", gone, "open"));
        runUntilFinished();
        // Read for the first time, so there is nothing to say yet
        assertThat(fundingData.unchanged()).isEmpty();

        site.page(LOAN, "<h1>Growth Loan</h1><p>Closed</p>");
        site.on(gone, StandInSite.answer(403, "text/html", "No"));
        runAgain();

        var today = LocalDate.now(ZoneId.of("Europe/London"));
        // Each with the address as the API publishes it
        assertThat(fundingData.unchanged())
                .containsExactly(new PageUnchanged("grant", GRANT, today), new PageUnchanged("same", written, today));
    }

    @Test
    void schemeThatIsMovedClosedRemovedOrAddedDuringTheRunIsLeftOut() {
        site.page(GRANT, "<h1>Growth Grant</h1>");
        fundingData.publish(
                scheme("grant", GRANT, "open"),
                scheme("moved", GRANT, "open"),
                scheme("closed", GRANT, "open"),
                scheme("removed", GRANT, "open"));
        runUntilFinished();
        startedAgo(Duration.ofDays(7));
        reader = reader(WEEK, CONTACT);
        reader.run();
        fundingData.publish(
                scheme("grant", GRANT, "open"),
                scheme("moved", LOAN, "open"),
                scheme("closed", GRANT, "closed-permanent"),
                scheme("added", GRANT, "open"));

        runUntilFinished();

        assertThat(fundingData.unchanged()).extracting(PageUnchanged::schemeId).containsExactly("grant");
    }

    @Test
    void refusalByTheApiDoesNotStopTheRunOrTheOtherSchemes(CapturedOutput output) {
        site.page(GRANT, "<h1>Growth Grant</h1>").page(LOAN, "<h1>Growth Loan</h1>");
        fundingData.publish(
                scheme("grant", GRANT, "open"), scheme("same", GRANT, "open"), scheme("loan", LOAN, "open"));
        runUntilFinished();
        fundingData.refuseUnchangedFor("grant");

        runAgain();

        assertThat(fundingData.unchanged()).extracting(PageUnchanged::schemeId).containsExactly("same", "loan");
        assertThat(pagesOf(latestRun()))
                .extracting(ReadingRunPageEntity::getResult)
                .containsOnly(PageResult.NO_CHANGE);
        assertThat(output.getAll()).contains("a scheme's page has not changed. Scheme: grant");
    }

    @Test
    void resultIsKeptIfTheApiCannotBeReached() {
        site.page(GRANT, "<h1>Growth Grant</h1>");
        fundingData.publish(scheme("grant", GRANT, "open"));
        runUntilFinished();
        startedAgo(Duration.ofDays(7));
        reader = reader(WEEK, CONTACT);
        reader.run();
        fundingData.fail(new FundingDataNotAvailableException("Not there"));

        runUntilFinished();

        assertThat(page(GRANT).getResult()).isEqualTo(PageResult.NO_CHANGE);
        assertThat(page(GRANT).getStarts()).isOne();
        assertThat(fundingData.unchanged()).isEmpty();
    }

    @Test
    void onlySoManyLinesAreKept() {
        site.page(GRANT, "<h1>Growth Grant</h1>");
        fundingData.publish(scheme("grant", GRANT, "open"));
        runUntilFinished();
        var lines = new StringBuilder("<p>").append("a".repeat(2_000)).append("</p>");
        for (int i = 0; i < 250; i++) {
            lines.append("<p>Line ").append(i).append("</p>");
        }
        site.page(GRANT, "<h1>Growth Grant</h1>" + lines);

        runAgain();

        assertThat(page(GRANT).getLinesAdded())
                .hasSize(201)
                .startsWith("a".repeat(1_000) + "…", "Line 0")
                .endsWith("… and more lines: 51");
    }

    @Test
    void nextRunStartsWhenItIsDueAndNotBefore() {
        site.page(GRANT, "<h1>Growth Grant</h1>");
        fundingData.publish(scheme("grant", GRANT, "open"));
        runUntilFinished();

        startedAgo(Duration.ofDays(7).minusMinutes(1));
        reader(WEEK, CONTACT).run();
        assertThat(runs.count()).isOne();

        startedAgo(Duration.ofDays(7));
        reader(WEEK, CONTACT).run();
        assertThat(runs.count()).isEqualTo(2);
    }

    @Test
    void runThatIsOverdueIsFinishedBeforeAnotherStarts() {
        site.page(GRANT, "<p>One</p>").page(LOAN, "<p>Two</p>");
        fundingData.publish(scheme("grant", GRANT, "open"), scheme("loan", LOAN, "open"));
        reader.run();
        reader.run();
        startedAgo(Duration.ofDays(30));

        // As after a restart: the page that was read is not read again.
        reader = reader(WEEK, CONTACT);
        reader.run();
        assertThat(runs.count()).isOne();
        assertThat(fetches.count()).isEqualTo(2);
        assertThat(pagesOf(latestRun()))
                .extracting(ReadingRunPageEntity::getStarts)
                .containsOnly(1);

        var first = latestRun();
        reader.run();
        assertThat(runs.count()).isEqualTo(2);
        assertThat(runs.findById(first.getId()))
                .hasValueSatisfying(run -> assertThat(run.getFinishedAt()).isNotNull());
    }

    @Test
    void databaseAllowsOnlyOneRunAtOnce() {
        queue.startRun(Map.of(GRANT, List.of("grant")));

        assertThat(queue.isRunDue(WEEK)).isFalse();
        assertThatThrownBy(() -> queue.startRun(Map.of(LOAN, List.of("loan"))))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(pages.count()).isOne();
    }

    @Test
    void siteThatFailsIsTriedThreeTimesAndTheRunThenEnds() {
        site.on(GRANT, StandInSite.answer(503, "text/html", "Busy")).page(LOAN, "<p>Two</p>");
        fundingData.publish(scheme("grant", GRANT, "open"), scheme("loan", LOAN, "open"));
        reader.run();

        for (var wait : new Duration[] {Duration.ofMinutes(1), Duration.ofMinutes(5)}) {
            reader.run();
            var page = page(GRANT);
            assertThat(page.getFinishedAt()).isNull();
            assertThat(page.getStartAfter())
                    .isBetween(
                            Instant.now().plus(wait).minusSeconds(20),
                            Instant.now().plus(wait));
            // The others are read in the meantime, and the run does not end without it.
            reader.run();
            reader.run();
            assertThat(page(LOAN).getFinishedAt()).isNotNull();
            assertThat(latestRun().getFinishedAt()).isNull();
            endWaits();
        }
        reader.run();
        reader.run();

        assertThat(page(GRANT).getProblem()).isEqualTo(CheckProblem.SITE_FAILED);
        assertThat(page(GRANT).getStarts()).isEqualTo(3);
        assertThat(latestRun().getFinishedAt()).isNotNull();
    }

    @Test
    void pageThatIsRefusedOrCannotBeAskedForIsRecordedAndNotTriedAgain(CapturedOutput output) {
        site.on(GRANT, StandInSite.answer(403, "text/html", "No"));
        fundingData.publish(scheme("grant", GRANT, "open"), scheme("old", "http://funding.example/old", "open"));

        runUntilFinished();

        assertThat(page(GRANT).getProblem()).isEqualTo(CheckProblem.REFUSED);
        assertThat(page("http://funding.example/old").getProblem()).isEqualTo(CheckProblem.ADDRESS_NOT_ALLOWED);
        assertThat(pagesOf(latestRun()))
                .extracting(ReadingRunPageEntity::getStarts)
                .containsOnly(1);
        assertThat(output.getAll())
                .contains("first reading: 0, no change: 0, changed: 0, could not be read: 2")
                .doesNotContain("funding.example/old");
    }

    @ParameterizedTest
    @ValueSource(ints = {404, 410})
    void pageThatIsNotThereIsReadAgainADayLaterBeforeItIsSaidToHaveGone(int status, CapturedOutput output) {
        site.page(GRANT, "<h1>Growth Grant</h1>");
        fundingData.publish(scheme("grant", GRANT, "open"));
        runUntilFinished();
        var first = latestRun();
        site.on(GRANT, StandInSite.answer(status, "text/html", "Not here"));

        startNextRun();

        assertThat(page(GRANT).getResult()).isNull();
        assertThat(page(GRANT).getFirstGoneAt()).isNotNull();
        assertThat(Duration.between(Instant.now(), page(GRANT).getStartAfter())).isGreaterThan(Duration.ofHours(23));
        reader.run();
        assertThat(latestRun().getFinishedAt()).isNull();
        endWaits();
        runUntilFinished();
        assertThat(page(GRANT).getResult()).isEqualTo(PageResult.GONE);
        assertThat(page(GRANT).getProblem()).isNull();
        assertThat(output.getAll()).contains("changed: 0, could not be read: 0, gone: 1");

        // The next time there is no need to wait, as it had gone the last time.
        runAgain();
        assertThat(page(GRANT).getResult()).isEqualTo(PageResult.GONE);

        // Once it is back, it is compared with the last time it was read. After that, it would have to go twice again.
        site.page(GRANT, "<h1>Growth Grant</h1>");
        runAgain();
        assertThat(page(GRANT).getResult()).isEqualTo(PageResult.NO_CHANGE);
        assertThat(page(GRANT).getComparedWithId())
                .isEqualTo(pagesOf(first).getFirst().getPageFetchId());
        site.on(GRANT, StandInSite.answer(status, "text/html", "Not here"));
        startNextRun();
        assertThat(page(GRANT).getResult()).isNull();
    }

    @Test
    void pageThatIsMissingOnceAndComesBackHasNotGone() {
        site.page(GRANT, "<h1>Growth Grant</h1>");
        fundingData.publish(scheme("grant", GRANT, "open"));
        runUntilFinished();
        site.on(GRANT, StandInSite.answer(404, "text/html", "Not here"));
        startNextRun();
        site.page(GRANT, "<h1>Growth Grant</h1>");
        endWaits();

        runUntilFinished();

        assertThat(page(GRANT).getResult()).isEqualTo(PageResult.NO_CHANGE);
        assertThat(fundingData.unchanged()).hasSize(1);
    }

    @Test
    void siteThatRefusesOrFailsTheSecondTimeHasNotSaidThePageHasGone() {
        site.page(GRANT, "<h1>Growth Grant</h1>");
        fundingData.publish(scheme("grant", GRANT, "open"));
        runUntilFinished();
        site.on(GRANT, StandInSite.answer(404, "text/html", "Not here"));
        startNextRun();
        site.on(GRANT, StandInSite.answer(500, "text/html", "Broken"));
        for (int i = 0; i < 3; i++) {
            endWaits();
            reader.run();
        }

        assertThat(page(GRANT).getResult()).isEqualTo(PageResult.COULD_NOT_BE_READ);
    }

    @Test
    void siteThatCannotBeFoundAtAllHasNotSaidThePageHasGone() {
        String nowhere = "https://nowhere.example/grant";
        fundingData.publish(scheme("grant", nowhere, "open"));

        runUntilFinished();

        assertThat(page(nowhere).getProblem()).isEqualTo(CheckProblem.NOT_FOUND);
        assertThat(page(nowhere).getResult()).isEqualTo(PageResult.COULD_NOT_BE_READ);
    }

    @ParameterizedTest
    @CsvSource({
        // Its own home page
        "https://funding.example/, GONE",
        "https://www.funding.example/, GONE",
        // Another page, or the front of another site, which a scheme can move to
        "https://funding.example/grants, CHANGED",
        "https://funding.example/?p=12, CHANGED",
        "https://other.example/, CHANGED"
    })
    void pageThatLeadsToItsSitesHomePageHasGone(String to, PageResult result) {
        site.page(GRANT, "<h1>Growth Grant</h1>").page(to, "<h1>Welcome</h1>");
        fundingData.publish(scheme("grant", GRANT, "open"));
        runUntilFinished();
        site.redirect(GRANT, to);

        startNextRun();
        endWaits();
        runUntilFinished();

        assertThat(page(GRANT).getResult()).isEqualTo(result);
    }

    @Test
    void pageThatLeadsToTheHomePageWithoutTheWwwHasGone() {
        String page = "https://www.funding.example/grant";
        site.page(page, "<h1>Growth Grant</h1>").page("https://funding.example/", "<h1>Welcome</h1>");
        fundingData.publish(scheme("grant", page, "open"));
        runUntilFinished();
        site.redirect(page, "https://funding.example/");

        startNextRun();
        endWaits();
        runUntilFinished();

        assertThat(page(page).getResult()).isEqualTo(PageResult.GONE);
    }

    @Test
    void pageThatHasAlwaysLedToTheHomePageHasNotGone() {
        site.page("https://funding.example/", "<h1>Welcome</h1>").redirect(GRANT, "https://funding.example/");
        fundingData.publish(scheme("grant", GRANT, "open"));
        runUntilFinished();
        assertThat(page(GRANT).getResult()).isEqualTo(PageResult.FIRST_READING);

        runAgain();

        assertThat(page(GRANT).getResult()).isEqualTo(PageResult.NO_CHANGE);
    }

    @Test
    void lastCopyOfPageThatHasGoneIsKept() {
        site.page(GRANT, "<h1>Growth Grant</h1>").page("https://funding.example/", "<h1>Welcome</h1>");
        fundingData.publish(scheme("grant", GRANT, "open"));
        runUntilFinished();
        var first = latestRun();
        site.redirect(GRANT, "https://funding.example/");
        startNextRun();
        endWaits();
        runUntilFinished();
        jdbcClient
                .sql("update page_fetches set fetched_at = fetched_at - interval '200 days'")
                .update();

        remover.remove();

        assertThat(hasCopy(first, GRANT)).isTrue();
        assertThat(hasCopy(latestRun(), GRANT)).isFalse();
    }

    @Test
    void pageLeftPartWayThroughIsStartedAgainLaterButNotForEver() {
        queue.startRun(Map.of(GRANT, List.of("grant")));
        for (int i = 0; i < CheckQueue.MOST_STARTS; i++) {
            assertThat(queue.startNext()).isPresent();
            // Another copy of the validator could still be reading it, so it is left alone until then.
            assertThat(queue.startNext()).isEmpty();
            assertThat(latestRun().getFinishedAt()).isNull();
            endWaits();
        }

        assertThat(queue.startNext()).isEmpty();
        assertThat(page(GRANT).getProblem()).isEqualTo(CheckProblem.INTERRUPTED);
        queue.startNext();
        assertThat(latestRun().getFinishedAt()).isNotNull();
    }

    @Test
    void onlyTheLatestToStartPageCanRecordWhatCameOfIt() {
        queue.startRun(Map.of(GRANT, List.of("grant")));
        var first = queue.startNext().orElseThrow();
        endWaits();
        queue.startNext().orElseThrow();

        assertThatThrownBy(() -> queue.fail(first, CheckProblem.NOT_FOUND, null))
                .isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(page(GRANT).getProblem()).isNull();
    }

    @Test
    void errorInTheValidatorDoesNotStopTheRun() {
        fundingData.publish(scheme("grant", GRANT, "open"));
        fetchService = new PageFetchService(null, fetches);
        reader = reader(WEEK, CONTACT);
        reader.run();
        for (int i = 0; i < 3; i++) {
            reader.run();
            endWaits();
        }
        reader.run();

        assertThat(page(GRANT).getProblem()).isEqualTo(CheckProblem.VALIDATOR_FAILED);
        assertThat(latestRun().getFinishedAt()).isNotNull();
    }

    @Test
    void checkThatPersonAsksForComesBeforeTheRestOfRun() {
        site.page(GRANT, "<p>One</p>").page(LOAN, "<p>Two</p>").page("https://funding.example/new", "<h1>New</h1>");
        fundingData.publish(scheme("grant", GRANT, "open"), scheme("loan", LOAN, "open"));
        var worker = new BackgroundWorker(
                new CheckWorker(checkQueue, fetchService, draftService), proposer, closingDates, reader);
        worker.run();
        worker.run();
        var check = checkService
                .request("https://funding.example/new", new RequestedBy("funding-admin", "token-1", "team-1"), null)
                .check();

        worker.run();
        assertThat(checks.findById(check.id()))
                .hasValueSatisfying(done -> assertThat(done.getState()).isEqualTo(CheckState.READY_FOR_REVIEW));
        assertThat(page(LOAN).getFinishedAt()).isNull();

        worker.run();
        assertThat(page(LOAN).getFinishedAt()).isNotNull();
    }

    @Test
    void schemesAreAskedForAgainOnlyAfterWaitWhenTheyCannotBeHad(CapturedOutput output) {
        site.page(GRANT, "<p>One</p>");
        fundingData.fail(new FundingDataNotAvailableException("The funding data API could not be read"));
        reader.run();
        assertThat(output.getAll()).contains("not read yet, as there is no list of them");

        fundingData.reset();
        fundingData.publish(scheme("grant", GRANT, "open"));
        reader.run();
        assertThat(runs.count()).isZero();

        // As after the wait.
        reader(WEEK, CONTACT).run();
        assertThat(runs.count()).isOne();
    }

    @Test
    void noRunStartsWhenNothingIsPublished() {
        reader.run();
        assertThat(runs.count()).isZero();

        // Work is looked for every few seconds, so the schemes are not asked for again until later.
        fundingData.publish(scheme("grant", GRANT, "open"));
        reader.run();
        assertThat(runs.count()).isZero();
    }

    @Test
    void everyProblemWithPageCanBeRecorded() {
        queue.startRun(Map.of(GRANT, List.of("grant")));
        var run = latestRun();
        var problems = new ArrayList<>(List.of(CheckProblem.INTERRUPTED, CheckProblem.VALIDATOR_FAILED));
        Arrays.stream(FetchOutcome.values())
                .filter(outcome -> outcome != FetchOutcome.READ)
                .forEach(outcome -> problems.add(CheckProblem.of(outcome.code())));

        for (var problem : problems) {
            var page = new ReadingRunPageEntity(run.getId(), LOAN, List.of("loan"), Instant.now());
            page.giveUp(problem, null, Instant.now());
            assertThat(pages.findById(pages.save(page).getId()))
                    .hasValueSatisfying(saved -> assertThat(saved.getProblem()).isEqualTo(problem));
        }
    }

    @Test
    void validatorThatIsStoppedWhileItWaitsForSiteLeavesThePageToBeStartedAgain() throws Exception {
        // The page cannot be asked for until 20 seconds after the rules.
        site.on(
                        "https://funding.example/robots.txt",
                        StandInSite.answer(200, "text/plain", "User-agent: *\nCrawl-delay: 20"))
                .page(GRANT, "<h1>Growth Grant</h1>");
        fundingData.publish(scheme("grant", GRANT, "open"));
        reader.run();
        var thread = Thread.ofPlatform().start(reader::run);
        while (site.asked().isEmpty()) {
            Thread.sleep(10);
        }
        Thread.sleep(200);

        thread.interrupt();

        assertThat(thread.join(Duration.ofSeconds(5))).isTrue();
        assertThat(page(GRANT).getProblem()).isNull();
        assertThat(page(GRANT).getFinishedAt()).isNull();
        assertThat(fetches.count()).isZero();
    }

    @Test
    void latestCopyIsKeptHoweverOldWhileTheSchemeIsPublished() {
        site.page(GRANT, "<p>One</p>").page(LOAN, "<p>Two</p>");
        fundingData.publish(scheme("grant", GRANT, "open"), scheme("loan", LOAN, "open"));
        runUntilFinished();
        var first = latestRun();
        startedAgo(Duration.ofDays(14));
        reader = reader(WEEK, CONTACT);
        reader.run();
        runUntilFinished();
        var second = latestRun();

        // The grant's page then fails, and the loan closes for good.
        site.on(GRANT, StandInSite.answer(403, "text/html", "No"));
        fundingData.publish(scheme("grant", GRANT, "open"), scheme("loan", LOAN, "closed-permanent"));
        startedAgo(Duration.ofDays(7), second);
        reader = reader(WEEK, CONTACT);
        reader.run();
        runUntilFinished();
        assertThat(runs.count()).isEqualTo(3);
        jdbcClient
                .sql("update page_fetches set fetched_at = fetched_at - interval '200 days'")
                .update();

        remover.remove();

        assertThat(hasCopy(first, GRANT)).isFalse();
        assertThat(hasCopy(second, GRANT)).isTrue();
        assertThat(hasCopy(first, LOAN)).isFalse();
        assertThat(hasCopy(second, LOAN)).isFalse();
    }

    private boolean hasCopy(ReadingRunEntity run, String address) {
        var page = pagesOf(run).stream()
                .filter(one -> one.getAddress().equals(address))
                .findFirst()
                .orElseThrow();
        return fetches.findById(page.getPageFetchId()).orElseThrow().getCopy() != null;
    }

    @Test
    void nothingIsReadUnlessTheSettingsAreGiven(CapturedOutput output) {
        site.page(GRANT, "<p>One</p>");
        fundingData.publish(scheme("grant", GRANT, "open"));

        // The tests set neither, as on a developer's computer.
        readerAsItIsSetUp.run();
        reader(null, CONTACT).run();
        assertThat(output.getAll()).doesNotContain("SITE_CONTACT is not set");
        reader(WEEK, "").run();
        assertThat(output.getAll()).contains("SITE_CONTACT is not set");

        assertThat(runs.count()).isZero();
        assertThat(site.asked()).isEmpty();
    }

    private PublishedPageReader reader(@Nullable Period every, String contact) {
        return new PublishedPageReader(
                queue,
                fetchService,
                fundingData,
                closingDates,
                new PublishedPagesProperties(every),
                new PageProperties(contact, Period.ofDays(90)));
    }

    private static PublishedScheme scheme(String id, @Nullable String url, String status) {
        return StandInFundingData.scheme(id, "Scheme " + id, "Example Council", url, status);
    }

    private void runUntilFinished() {
        for (int i = 0; i < 20 && (runs.count() == 0 || latestRun().getFinishedAt() == null); i++) {
            reader.run();
        }
        assertThat(latestRun().getFinishedAt()).isNotNull();
    }

    private void removeCopy(UUID fetchId) {
        jdbcClient
                .sql("update page_fetches set copy = null, copy_removed_at = now() where id = ?")
                .param(fetchId)
                .update();
    }

    // As a week later.
    private void runAgain() {
        startNextRun();
        runUntilFinished();
    }

    // Starts it, and reads its first page.
    private void startNextRun() {
        jdbcClient
                .sql("update reading_runs set started_at = started_at - interval '7 days'")
                .update();
        reader = reader(WEEK, CONTACT);
        reader.run();
        reader.run();
    }

    private ReadingRunEntity latestRun() {
        return runs.findFirstByOrderByStartedAtDesc().orElseThrow();
    }

    private List<ReadingRunPageEntity> pagesOf(ReadingRunEntity run) {
        return pages.findByRunIdOrderByAddress(run.getId());
    }

    private ReadingRunPageEntity page(String address) {
        return pagesOf(latestRun()).stream()
                .filter(page -> page.getAddress().equals(address))
                .findFirst()
                .orElseThrow();
    }

    private void startedAgo(Duration time) {
        jdbcClient
                .sql("update reading_runs set started_at = ?")
                .param(java.sql.Timestamp.from(Instant.now().minus(time)))
                .update();
    }

    private void startedAgo(Duration time, ReadingRunEntity run) {
        jdbcClient
                .sql("update reading_runs set started_at = ? where id = ?")
                .param(java.sql.Timestamp.from(Instant.now().minus(time)))
                .param(run.getId())
                .update();
    }

    private void endWaits() {
        jdbcClient.sql("update reading_run_pages set start_after = now()").update();
    }
}
