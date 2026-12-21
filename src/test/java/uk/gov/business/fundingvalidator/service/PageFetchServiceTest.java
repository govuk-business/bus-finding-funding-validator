package uk.gov.business.fundingvalidator.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import uk.gov.business.fundingvalidator.constants.FetchOutcome;
import uk.gov.business.fundingvalidator.integration.IntegrationTestBase;
import uk.gov.business.fundingvalidator.jpa.PageFetchEntity;
import uk.gov.business.fundingvalidator.jpa.repository.PageFetchRepository;
import uk.gov.business.fundingvalidator.page.PageLimits;
import uk.gov.business.fundingvalidator.page.PageReader;
import uk.gov.business.fundingvalidator.page.PageReading;
import uk.gov.business.fundingvalidator.page.SiteClient;
import uk.gov.business.fundingvalidator.page.StandInSite;

@DisplayName("Fetching a page and keeping a copy")
@ExtendWith(OutputCaptureExtension.class)
class PageFetchServiceTest extends IntegrationTestBase {

    private static final String PAGE = "https://funding.example/grant";

    @Autowired
    private PageFetchRepository repository;

    @Autowired
    private PageFetchService serviceAsItIsSetUp;

    @Autowired
    private PageCopyRemover remover;

    @Autowired
    private ScheduledTaskHolder scheduledTasks;

    @Autowired
    private JdbcClient jdbcClient;

    private StandInSite site;
    private SiteClient client;
    private PageFetchService service;

    @BeforeEach
    void start() {
        repository.deleteAllInBatch();
        site = new StandInSite();
        client = site.client("https://www.example.org/contact", PageLimits.USUAL);
        service = new PageFetchService(new PageReader(client, PageLimits.USUAL), repository);
    }

    @AfterEach
    void stop() throws Exception {
        client.close();
        site.close();
    }

    @Test
    void copyOfPageIsKeptWithItsAddressAndTheTimeAndNoContactDetails(CapturedOutput output) {
        site.redirect("https://funding.example/old?person=sam", PAGE)
                .page(PAGE, "<h1>Growth Grant &#0;&#xD800;</h1><p>£5,000. Ask sam@funding.example, 01632 960123</p>\0");
        var before = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        var id = service.fetch("https://funding.example/old?person=sam").getId();

        var saved = repository.findById(id).orElseThrow();
        assertThat(saved.getOutcome()).isEqualTo(FetchOutcome.READ);
        assertThat(saved.getRequestedAddress()).isEqualTo("https://funding.example/old?person=sam");
        assertThat(saved.getFinalAddress()).isEqualTo(PAGE);
        assertThat(saved.getStatusCode()).isEqualTo(200);
        assertThat(saved.getFetchedAt()).isBetween(before, Instant.now().plusMillis(1));
        assertThat(saved.getFingerprint()).hasSize(64);
        assertThat(saved.getCopy())
                .contains("<h1>Growth Grant", "£5,000. Ask [email address removed], [telephone number removed]")
                .doesNotContain("sam@", "960123");
        assertThat(output.getAll())
                .contains("Record: " + id + ", outcome: read, status: 200")
                .doesNotContain("person=sam");
    }

    @Test
    void pageThatCannotBeReadIsRecordedWithTheReason() {
        var id = service.fetch(PAGE).getId();
        var inside = service.fetch("https://inside.example/\0").getId();

        var saved = repository.findById(id).orElseThrow();
        assertThat(saved.getOutcome()).isEqualTo(FetchOutcome.NOT_FOUND);
        assertThat(saved.getStatusCode()).isEqualTo(404);
        assertThat(saved.getCopy()).isNull();
        assertThat(saved.getFinalAddress()).isNull();
        assertThat(repository.findById(inside).orElseThrow().getOutcome()).isEqualTo(FetchOutcome.ADDRESS_NOT_ALLOWED);
    }

    // The database has its own list of them.
    @Test
    void everyOutcomeCanBeRecorded() {
        for (FetchOutcome outcome : Arrays.stream(FetchOutcome.values())
                .filter(outcome -> outcome != FetchOutcome.READ)
                .toList()) {
            var saved = repository.save(new PageFetchEntity(PAGE, new PageReading(outcome, null, null), Instant.now()));

            assertThat(repository.findById(saved.getId()).orElseThrow().getOutcome())
                    .isEqualTo(outcome);
        }
    }

    // No contact address is agreed yet, so none is set.
    @Test
    void nothingIsFetchedOrRecordedUntilThereIsContactAddress() {
        assertThatIllegalStateException().isThrownBy(() -> serviceAsItIsSetUp.fetch(PAGE));
        assertThat(repository.count()).isZero();
    }

    @Test
    void copyIsRemovedAfterNinetyDaysAndTheRestIsKept() {
        var old = save(Duration.ofDays(90));
        var newer = save(Duration.ofDays(90).minusMinutes(1));
        var failed = repository
                .save(new PageFetchEntity(PAGE, new PageReading(FetchOutcome.TIMED_OUT, null, null), Instant.now()))
                .getId();
        makeOlder(failed, Duration.ofDays(100));

        remover.remove();

        var removed = repository.findById(old).orElseThrow();
        assertThat(removed.getCopy()).isNull();
        assertThat(removed.getCopyRemovedAt()).isNotNull();
        assertThat(removed.getFinalAddress()).isEqualTo(PAGE);
        assertThat(removed.getFingerprint()).isEqualTo("a".repeat(64));
        assertThat(repository.findById(newer).orElseThrow().getCopy()).isEqualTo("<p>Copy</p>");
        assertThat(repository.findById(failed).orElseThrow().getCopyRemovedAt()).isNull();

        var removedAt = removed.getCopyRemovedAt();
        remover.remove();
        assertThat(repository.findById(old).orElseThrow().getCopyRemovedAt()).isEqualTo(removedAt);
    }

    @Test
    void removalRunsByItself() {
        assertThat(scheduledTasks.getScheduledTasks())
                .anySatisfy(task -> assertThat(task.toString()).contains("PageCopyRemover.remove"));
    }

    private UUID save(Duration age) {
        var page = new PageReading.Page(PAGE, "<p>Copy</p>", "a".repeat(64));
        var id = repository
                .save(new PageFetchEntity(PAGE, new PageReading(FetchOutcome.READ, 200, page), Instant.now()))
                .getId();
        makeOlder(id, age);
        return id;
    }

    private void makeOlder(UUID id, Duration age) {
        jdbcClient
                .sql("update page_fetches set fetched_at = :time where id = :id")
                .param("time", Instant.now().minus(age).atOffset(ZoneOffset.UTC))
                .param("id", id)
                .update();
    }
}
