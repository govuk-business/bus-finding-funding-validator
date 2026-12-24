package uk.gov.business.fundingvalidator.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import uk.gov.business.fundingvalidator.aireading.AiReader;
import uk.gov.business.fundingvalidator.aireading.MadeUpAiReader;
import uk.gov.business.fundingvalidator.constants.AiOutcome;
import uk.gov.business.fundingvalidator.constants.AiPageKind;
import uk.gov.business.fundingvalidator.constants.CheckState;
import uk.gov.business.fundingvalidator.constants.Mark;
import uk.gov.business.fundingvalidator.dto.Draft;
import uk.gov.business.fundingvalidator.jpa.repository.AiReadingRepository;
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
import uk.gov.business.fundingvalidator.service.PageFetchService;
import uk.gov.business.fundingvalidator.service.RequestedBy;

// The validator is started with the setting that chooses the made-up reader, which calls nothing.
@DisplayName("The validator with the made-up AI reader switched on")
@TestPropertySource(properties = "funding-validator.ai-reader.kind=made-up")
class AiReaderSwitchedOnTest extends IntegrationTestBase {

    private static final String PAGE = "https://funding.example/grant";
    private static final PageLimits QUICK = new PageLimits(
            Duration.ofMillis(1),
            PageLimits.USUAL.request(),
            Duration.ofMillis(1),
            PageLimits.USUAL.whole(),
            PageLimits.USUAL.bytes());

    @Autowired
    private AiReader reader;

    @Autowired
    private CheckRepository checks;

    @Autowired
    private DraftRepository drafts;

    @Autowired
    private PageFetchRepository fetches;

    @Autowired
    private AiReadingRepository aiReadings;

    @Autowired
    private CheckService checkService;

    @Autowired
    private CheckQueue queue;

    @Autowired
    private DraftService draftService;

    private StandInSite site;
    private SiteClient client;

    @BeforeEach
    void start() {
        removeEverything();
        site = new StandInSite().page(PAGE, """
                <h1>Growth Grant</h1>
                <dl><dt>Closing date</dt><dd>31 March 2027</dd></dl>
                <p>Grants of £5,000 to £25,000 for manufacturing firms in Wales.</p>""");
        client = site.client("https://www.example.org/contact", QUICK);
    }

    @AfterEach
    void stop() throws Exception {
        removeEverything();
        client.close();
        site.close();
    }

    @Test
    void pageThatIsCheckedGetsSuggestionsThatAreNeverClear() {
        assertThat(reader).isInstanceOf(MadeUpAiReader.class);
        var worker = new CheckWorker(queue, new PageFetchService(new PageReader(client, QUICK), fetches), draftService);
        var id = checkService
                .request(PAGE, new RequestedBy("funding-admin", "token-1", "team-1"), null)
                .check()
                .id();

        worker.run();

        var check = checks.findById(id).orElseThrow();
        assertThat(check.getState()).isEqualTo(CheckState.READY_FOR_REVIEW);
        Draft draft = get("/v1/drafts/" + check.getDraftId())
                .expectStatus()
                .isOk()
                .expectBody(Draft.class)
                .returnResult()
                .getResponseBody();
        // What code read is as it was.
        assertThat(draft.items().get("name").mark()).isEqualTo(Mark.CLEAR);
        assertThat(draft.items().get("closesOn").mark()).isEqualTo(Mark.CLEAR);
        // What the reader suggests is for a person to check.
        assertThat(draft.items().get("amount").mark()).isEqualTo(Mark.UNCLEAR);
        // The database keeps the two ends in an order of its own.
        var amount = draft.items().get("amount").values().getFirst().value();
        assertThat(amount.path("min").asLong()).isEqualTo(5000);
        assertThat(amount.path("max").asLong()).isEqualTo(25000);
        assertThat(draft.items().get("areas").mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(draft.items().get("areas").values().getFirst().value()).hasToString("{\"countries\":[\"Wales\"]}");
        assertThat(draft.items().get("sectors").mark()).isEqualTo(Mark.FOR_PERSON_TO_DECIDE);
        assertThat(draft.items().get("sectors").values().getLast().value()).hasToString("[\"manufacturing\"]");
        assertThat(draft.items().values())
                .filteredOn(item -> item.values().stream()
                        .flatMap(value -> value.evidence().stream())
                        .anyMatch(evidence -> evidence.readBy().equals("ai")))
                .hasSize(3)
                .noneMatch(item -> item.mark() == Mark.CLEAR);
        assertThat(draft.aiReadings()).singleElement().satisfies(reading -> {
            assertThat(reading.outcome()).isEqualTo(AiOutcome.READ);
            assertThat(reading.model()).isEqualTo("made-up");
            assertThat(reading.pageKind()).isEqualTo(AiPageKind.ONE_SCHEME);
        });
        assertThat(aiReadings.count()).isOne();
    }

    private void removeEverything() {
        aiReadings.deleteAllInBatch();
        checks.deleteAll();
        drafts.deleteAll();
        fetches.deleteAllInBatch();
    }
}
