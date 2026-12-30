package uk.gov.business.fundingvalidator.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.aireading.AiAnswer;
import uk.gov.business.fundingvalidator.aireading.AiNotReadException;
import uk.gov.business.fundingvalidator.aireading.AiReader;
import uk.gov.business.fundingvalidator.aireading.AiReply;
import uk.gov.business.fundingvalidator.aireading.AiReply.Amount;
import uk.gov.business.fundingvalidator.aireading.AiReply.Areas;
import uk.gov.business.fundingvalidator.aireading.AiReply.Place;
import uk.gov.business.fundingvalidator.aireading.AiReply.Sectors;
import uk.gov.business.fundingvalidator.aireading.AiRequest;
import uk.gov.business.fundingvalidator.config.AiReaderProperties;
import uk.gov.business.fundingvalidator.constants.AiOutcome;
import uk.gov.business.fundingvalidator.constants.AiPageKind;
import uk.gov.business.fundingvalidator.constants.AiSaid;
import uk.gov.business.fundingvalidator.constants.CheckState;
import uk.gov.business.fundingvalidator.constants.Mark;
import uk.gov.business.fundingvalidator.draft.DraftContent.AiItem;
import uk.gov.business.fundingvalidator.draft.DraftContent.Item;
import uk.gov.business.fundingvalidator.dto.Draft;
import uk.gov.business.fundingvalidator.fundingdata.FundingDataNotAvailableException;
import uk.gov.business.fundingvalidator.fundingdata.StandInFundingData;
import uk.gov.business.fundingvalidator.integration.IntegrationTestBase;
import uk.gov.business.fundingvalidator.jpa.AiCallEntity;
import uk.gov.business.fundingvalidator.jpa.AiReadingEntity;
import uk.gov.business.fundingvalidator.jpa.CheckEntity;
import uk.gov.business.fundingvalidator.jpa.PageFetchEntity;
import uk.gov.business.fundingvalidator.jpa.repository.AiCallRepository;
import uk.gov.business.fundingvalidator.jpa.repository.AiReadingRepository;
import uk.gov.business.fundingvalidator.jpa.repository.CheckRepository;
import uk.gov.business.fundingvalidator.jpa.repository.DraftRepository;
import uk.gov.business.fundingvalidator.jpa.repository.PageFetchRepository;
import uk.gov.business.fundingvalidator.page.PageLimits;
import uk.gov.business.fundingvalidator.page.PageReader;
import uk.gov.business.fundingvalidator.page.SiteClient;
import uk.gov.business.fundingvalidator.page.StandInSite;
import uk.gov.business.fundingvalidator.reading.PageText;

// The pages come from a stand-in site, and the replies are written here as a model could give them. Nothing calls a
// model. The validator is started with the AI reader switched off, as it is unless a setting says otherwise.
@DisplayName("Asking the AI reader to read a page, and keeping what it said")
@ExtendWith(OutputCaptureExtension.class)
class AiReadingServiceTest extends IntegrationTestBase {

    private static final String PAGE = "https://funding.example/grant";
    private static final String OTHER_PAGE = "https://funding.example/grant/who-can-apply";
    private static final String HTML = """
            <h1>Growth Grant</h1>
            <p>Grants of up to £25,000 are available.</p>
            <p>Your business must be in Wales.</p>""";
    private static final RequestedBy PERSON = new RequestedBy("funding-admin", "token-1", "team-1");
    private static final PageLimits QUICK = new PageLimits(
            Duration.ofMillis(1),
            PageLimits.USUAL.request(),
            Duration.ofMillis(1),
            PageLimits.USUAL.whole(),
            PageLimits.USUAL.bytes());
    private static final AiReply REPLY = new AiReply(
            AiPageKind.ONE_SCHEME,
            "Growth Grant",
            new Amount(AiSaid.GIVEN, null, 25000L, "Grants of up to £25,000 are available."),
            new Areas(AiSaid.GIVEN, null, List.of(new Place("Wales", "Your business must be in Wales."))),
            new Sectors(AiSaid.NOT_SAID, null, List.of()));

    private static final AiReply NOTHING_SAID = new AiReply(
            AiPageKind.ONE_SCHEME,
            "Growth Grant",
            new Amount(AiSaid.NOT_SAID, null, null, null),
            new Areas(AiSaid.NOT_SAID, null, List.of()),
            new Sectors(AiSaid.NOT_SAID, null, List.of()));

    @Autowired
    private CheckRepository checks;

    @Autowired
    private DraftRepository drafts;

    @Autowired
    private PageFetchRepository fetches;

    @Autowired
    private AiReadingRepository aiReadings;

    @Autowired
    private AiCallRepository calls;

    @Autowired
    private CheckService checkService;

    @Autowired
    private CheckQueue queue;

    @Autowired
    private DraftService draftServiceAsItIsSetUp;

    @Autowired
    private PageCopyRemover copyRemover;

    @Autowired
    private StandInFundingData fundingData;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcClient jdbcClient;

    private final List<AiRequest> sent = new ArrayList<>();
    private StandInSite site;
    private SiteClient client;
    private PageFetchService fetchService;

    @BeforeEach
    void start() {
        removeEverything();
        fundingData.reset();
        site = new StandInSite()
                .page(PAGE, HTML)
                .page(OTHER_PAGE, "<h1>Who can apply</h1><p>Only firms in Wales can apply.</p>");
        client = site.client("https://www.example.org/contact", QUICK);
        fetchService = new PageFetchService(new PageReader(client, QUICK), fetches);
    }

    // Other tests remove every fetch, which what is kept here would prevent.
    @AfterEach
    void stop() throws Exception {
        fundingData.reset();
        removeEverything();
        client.close();
        site.close();
    }

    @Test
    void whileTheReaderIsSwitchedOffNothingIsSentOrKeptAndTheDraftIsAsItWas() {
        var worker = new CheckWorker(queue, fetchService, draftServiceAsItIsSetUp);
        var id = ask(PAGE, null);

        worker.run();

        var check = check(id);
        assertThat(check.getState()).isEqualTo(CheckState.READY_FOR_REVIEW);
        assertThat(aiReadings.count()).isZero();
        String sentToTheAdmin = draftAsSent(check.getDraftId());
        assertThat(sentToTheAdmin).doesNotContain("aiReadings").doesNotContain("\"ai\"");
        assertThat(draftAsKept(check.getDraftId())).doesNotContain("aiReadings").doesNotContain("\"ai\"");
        assertThat(draft(check.getDraftId()).items().get("amount").mark()).isEqualTo(Mark.PAGE_DOES_NOT_SAY);
    }

    @Test
    void pageIsSentOnceAndTheReplyIsKeptWithWhatIsRecordedAboutIt(CapturedOutput output) {
        var id = ask(PAGE, null);

        worker(answering(REPLY)).run();

        var check = check(id);
        assertThat(check.getState()).isEqualTo(CheckState.READY_FOR_REVIEW);
        // The words of the page as code reads them, and the API's list of sectors. Not the list of areas.
        assertThat(sent)
                .containsExactly(new AiRequest(
                        "Growth Grant\nGrants of up to £25,000 are available.\nYour business must be in Wales.",
                        StandInFundingData.real().sectors()));
        assertThat(aiReadings.findAll()).singleElement().satisfies(kept -> {
            assertThat(kept.getPageFetchId()).isEqualTo(check.getPageFetchId());
            assertThat(kept.getOutcome()).isEqualTo(AiOutcome.READ);
            assertThat(kept.getModel()).isEqualTo("stand-in-model");
            assertThat(kept.getInstructionsVersion()).isEqualTo("instructions-7");
            assertThat(kept.getRequestSize()).isEqualTo(1200);
            assertThat(kept.getReplySize()).isEqualTo(85);
            assertThat(kept.getTookMs()).isNotNegative();
            assertThat(kept.getReadAt()).isBetween(check.getRequestedAt(), check.getFinishedAt());
            assertThat(jsonMapper.readValue(kept.getReply(), AiReply.class)).isEqualTo(REPLY);
            assertThat(kept.getReplyRemovedAt()).isNull();
        });
        // The log says that a page was read and how, and nothing of the page or the reply.
        assertThat(output.getAll())
                .contains("The AI reader read a page")
                .contains("model: stand-in-model")
                .doesNotContain("Your business must be in Wales");
    }

    @Test
    void draftHasWhatTheReaderSuggestedForPersonToCheck() {
        var id = ask(PAGE, null);

        worker(answering(REPLY)).run();

        Draft draft = draft(check(id).getDraftId());
        var amount = draft.items().get("amount");
        assertThat(amount.mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(amount.values()).singleElement().satisfies(value -> {
            assertThat(value.value()).hasToString("{\"max\":25000}");
            assertThat(value.evidence()).singleElement().satisfies(evidence -> {
                assertThat(evidence.address()).isEqualTo(PAGE);
                assertThat(evidence.text()).isEqualTo("Grants of up to £25,000 are available.");
                assertThat(evidence.readBy()).isEqualTo("ai");
            });
        });
        assertThat(draft.items().get("areas").mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(draft.items().get("areas").values().getFirst().value()).hasToString("{\"countries\":[\"Wales\"]}");
        assertThat(draft.aiReadings()).singleElement().satisfies(reading -> {
            assertThat(reading.address()).isEqualTo(PAGE);
            assertThat(reading.outcome()).isEqualTo(AiOutcome.READ);
            assertThat(reading.model()).isEqualTo("stand-in-model");
            assertThat(reading.pageKind()).isEqualTo(AiPageKind.ONE_SCHEME);
            assertThat(reading.pageKindWords()).isEqualTo("Growth Grant");
            assertThat(reading.amount()).isEqualTo(new AiItem(AiSaid.GIVEN, null));
            assertThat(reading.areas()).isEqualTo(new AiItem(AiSaid.GIVEN, null));
            assertThat(reading.sectors()).isEqualTo(new AiItem(AiSaid.NOT_SAID, null));
            assertThat(reading.notOnPage()).isZero();
        });
        JsonNode sentToTheAdmin = jsonMapper.readTree(draftAsSent(draft.id()));
        assertThat(sentToTheAdmin.at("/aiReadings/0/outcome").asString()).isEqualTo("read");
        assertThat(sentToTheAdmin.at("/aiReadings/0/pageKind").asString()).isEqualTo("one-scheme");
        assertThat(sentToTheAdmin.at("/aiReadings/0/areas/said").asString()).isEqualTo("given");
        assertThat(sentToTheAdmin.at("/items/amount/values/0/evidence/0/readBy").asString())
                .isEqualTo("ai");
    }

    @Test
    void buildingTheDraftAgainUsesTheReplyThatWasKeptAndDoesNotAskTheReaderAgain() {
        var id = ask(PAGE, null);
        AiReader reader = answering(REPLY);
        worker(reader).run();
        UUID draftId = check(id).getDraftId();
        Draft first = draft(draftId);

        // Read again by a developer, and answered by a person. Each builds the draft again.
        draftService(reader).readAgain();
        draftService(reader)
                .answer(draftId, draft(draftId).version(), Map.of("name", jsonMapper.readTree("\"Grant\"")));

        assertThat(sent).hasSize(1);
        assertThat(aiReadings.count()).isOne();
        Draft again = draft(draftId);
        assertThat(again.version()).isGreaterThan(first.version());
        assertThat(again.items().get("amount")).isEqualTo(first.items().get("amount"));
        assertThat(again.aiReadings()).isEqualTo(first.aiReadings());

        // Another page is read once too, and the first is not sent again.
        ask(OTHER_PAGE, draftId);
        worker(reader).run();

        assertThat(sent).hasSize(2);
        assertThat(sent.getLast().text()).isEqualTo("Who can apply\nOnly firms in Wales can apply.");
        assertThat(draft(draftId).aiReadings()).extracting("address").containsExactly(PAGE, OTHER_PAGE);
    }

    @Test
    void switchingTheReaderOffTakesWhatItSuggestedOutOfDraftsUntilItIsSwitchedBackOn() {
        var id = ask(PAGE, null);
        AiReader reader = answering(REPLY);
        worker(reader).run();
        UUID draftId = check(id).getDraftId();
        Draft suggested = draft(draftId);
        assertThat(suggested.items().get("amount").mark()).isEqualTo(Mark.UNCLEAR);

        // The validator is set up with the reader switched off, and builds each draft again.
        draftServiceAsItIsSetUp.readAgain();

        assertThat(draft(draftId).items().get("amount"))
                .isEqualTo(new Item(Mark.PAGE_DOES_NOT_SAY, List.of(), List.of()));
        assertThat(draft(draftId).aiReadings()).isEmpty();
        assertThat(draftAsSent(draftId)).doesNotContain("aiReadings").doesNotContain("\"ai\"");
        assertThat(draftAsKept(draftId)).doesNotContain("aiReadings").doesNotContain("\"ai\"");
        // What was saved is kept, so that switching it back on asks nothing again.
        assertThat(aiReadings.count()).isOne();

        draftService(reader).readAgain();

        assertThat(draft(draftId).items().get("amount"))
                .isEqualTo(suggested.items().get("amount"));
        assertThat(draft(draftId).aiReadings()).isEqualTo(suggested.aiReadings());
        assertThat(sent).hasSize(1);
    }

    @Test
    void replyKeptInFormatFromBeforeChangeIsNotUsedAndNoneOfItIsLogged(CapturedOutput output) {
        var id = ask(PAGE, null);
        AiReader reader = answering(REPLY);
        worker(reader).run();
        UUID draftId = check(id).getDraftId();
        jdbcClient
                .sql("update ai_readings set reply = '{\"pageKind\": \"Words that a reply could hold\"}'::jsonb")
                .update();

        draftService(reader).readAgain();

        Draft draft = draft(draftId);
        assertThat(draft.items().get("amount").mark()).isEqualTo(Mark.PAGE_DOES_NOT_SAY);
        assertThat(draft.aiReadings()).singleElement().satisfies(reading -> {
            assertThat(reading.outcome()).isEqualTo(AiOutcome.FAILED);
            assertThat(reading.model()).isNull();
            assertThat(reading.pageKind()).isNull();
        });
        assertThat(output.getAll())
                .contains("A reply the AI reader gave could not be read back")
                .doesNotContain("Words that a reply could hold");
        assertThat(sent).hasSize(1);
    }

    @Test
    void pageWithNoWordsOfItsOwnIsNotSent() {
        // Only a menu and a footer, which are not among the words of a page.
        site.page(OTHER_PAGE, "<nav><a href=\"/\">Home</a></nav><footer>About this site</footer>");
        PageFetchEntity fetch = fetchService.fetch(OTHER_PAGE);
        assertThat(fetch.getCopy()).isNotNull();
        assertThat(PageText.of(fetch.getCopy())).isBlank();

        service(answering(REPLY)).read(fetch, fundingData.read());

        assertThat(sent).isEmpty();
        assertThat(aiReadings.count()).isZero();
    }

    @Test
    void readerThatFailsDoesNotStopTheCheckAndTheDraftSaysTheReadingDidNotHappen(CapturedOutput output) {
        var id = ask(PAGE, null);
        AiReader failing = failing(new IllegalStateException("Words that a reply could hold"));

        worker(failing).run();

        var check = check(id);
        assertThat(check.getState()).isEqualTo(CheckState.READY_FOR_REVIEW);
        assertThat(aiReadings.findAll()).singleElement().satisfies(kept -> {
            assertThat(kept.getOutcome()).isEqualTo(AiOutcome.FAILED);
            assertThat(kept.getReply()).isNull();
            assertThat(kept.getModel()).isNull();
        });
        Draft draft = draft(check.getDraftId());
        assertThat(draft.items().get("amount").mark()).isEqualTo(Mark.PAGE_DOES_NOT_SAY);
        assertThat(draft.items().get("name").mark()).isEqualTo(Mark.CLEAR);
        assertThat(draft.aiReadings()).singleElement().satisfies(reading -> {
            assertThat(reading.outcome()).isEqualTo(AiOutcome.FAILED);
            assertThat(reading.pageKind()).isNull();
            assertThat(reading.amount()).isNull();
        });
        assertThat(output.getAll())
                .contains("The AI reader could not read a page")
                .contains("IllegalStateException")
                .doesNotContain("Words that a reply could hold");

        // It is not asked again about the same copy.
        draftService(failing).readAgain();
        assertThat(sent).hasSize(1);
    }

    @Test
    void replyThatDoesNotPassTheChecksIsKeptForMeasuringButIsNotInTheDraft() {
        var madeUp = new AiReply(
                AiPageKind.ONE_SCHEME,
                null,
                new Amount(AiSaid.GIVEN, null, 50000L, "Grants of up to £50,000 are available."),
                new Areas(AiSaid.NOT_SAID, null, List.of()),
                new Sectors(AiSaid.NOT_SAID, null, List.of()));
        var id = ask(PAGE, null);

        worker(answering(madeUp)).run();

        Draft draft = draft(check(id).getDraftId());
        assertThat(draft.items().get("amount").mark()).isEqualTo(Mark.PAGE_DOES_NOT_SAY);
        assertThat(draft.items().get("amount").values()).isEmpty();
        assertThat(draft.aiReadings()).singleElement().satisfies(reading -> {
            assertThat(reading.amount()).isEqualTo(new AiItem(AiSaid.NOT_SAID, null));
            assertThat(reading.notOnPage()).isOne();
        });
        assertThat(jsonMapper.readValue(aiReadings.findAll().getFirst().getReply(), AiReply.class))
                .isEqualTo(madeUp);
    }

    @Test
    void readerIsNotAskedAboutPageWhoseDraftCannotBeBuilt() {
        fundingData.fail(new FundingDataNotAvailableException("The funding data API is not answering"));
        var id = ask(PAGE, null);

        worker(answering(REPLY)).run();

        assertThat(check(id).getDraftId()).isNull();
        assertThat(sent).isEmpty();
        assertThat(aiReadings.count()).isZero();
    }

    @Test
    void copyIsReadOnlyOnceHoweverOftenItIsAsked() {
        PageFetchEntity fetch = fetchService.fetch(PAGE);
        var service = service(answering(REPLY));

        service.read(fetch, fundingData.read());
        service.read(fetch, fundingData.read());

        assertThat(sent).hasSize(1);
        assertThat(aiReadings.count()).isOne();
    }

    @ParameterizedTest
    @EnumSource(names = {"TOOK_TOO_LONG", "BUSY", "DECLINED", "CUT_SHORT", "FAILED"})
    void draftSaysWhyThePageWasNotReadAndTheCostIsCounted(AiOutcome why, CapturedOutput output) {
        var id = ask(PAGE, null);

        worker(failing(new AiNotReadException(why, "A reason for the log", 1500)))
                .run();

        assertThat(check(id).getState()).isEqualTo(CheckState.READY_FOR_REVIEW);
        assertThat(draft(check(id).getDraftId()).aiReadings())
                .singleElement()
                .satisfies(reading -> assertThat(reading.outcome()).isEqualTo(why));
        assertThat(draftAsSent(check(id).getDraftId())).contains("\"outcome\":\"" + why.code() + "\"");
        assertThat(calls.costSince(Instant.EPOCH)).isEqualTo(1500);
        assertThat(output.getAll()).contains("A reason for the log");
    }

    @Test
    void pageThatIsTooLongIsNotSent() {
        PageFetchEntity fetch = fetchService.fetch(PAGE);
        int length = PageText.of(fetch.getCopy()).length();

        service(answering(REPLY), length - 1, "10").read(fetch, fundingData.read());

        assertThat(sent).isEmpty();
        assertThat(outcomeOf(fetch)).isEqualTo(AiOutcome.PAGE_TOO_LONG);

        PageFetchEntity again = fetchService.fetch(PAGE);
        service(answering(REPLY), length, "10").read(again, fundingData.read());
        assertThat(outcomeOf(again)).isEqualTo(AiOutcome.READ);
    }

    @Test
    void noMoreIsSentOnceTheMonthlyLimitIsReachedEvenIfWhatWasReadIsDeleted() {
        PageFetchEntity first = fetchService.fetch(PAGE);
        PageFetchEntity second = fetchService.fetch(OTHER_PAGE);
        // Each call costs 6,500 millionths of a dollar.
        var service = service(answering(REPLY), 100_000, "0.0065");
        service.read(first, fundingData.read());
        assertThat(outcomeOf(first)).isEqualTo(AiOutcome.READ);
        aiReadings.deleteAllInBatch();

        service.read(second, fundingData.read());

        assertThat(sent).hasSize(1);
        assertThat(outcomeOf(second)).isEqualTo(AiOutcome.MONTHLY_LIMIT_REACHED);
    }

    @Test
    void whatWasSpentInAnEarlierMonthDoesNotCount() {
        calls.save(new AiCallEntity(Instant.now().minus(Duration.ofDays(32)), "stand-in", 50_000_000));
        PageFetchEntity fetch = fetchService.fetch(PAGE);

        service(answering(REPLY)).read(fetch, fundingData.read());

        assertThat(outcomeOf(fetch)).isEqualTo(AiOutcome.READ);
    }

    @Test
    void limitOfNothingSendsNothing() {
        PageFetchEntity fetch = fetchService.fetch(PAGE);

        service(answering(REPLY), 100_000, "0").read(fetch, fundingData.read());

        assertThat(sent).isEmpty();
    }

    @Test
    void whatOneReaderSuggestedIsNeverUsedAsAnothers() {
        var id = ask(PAGE, null);
        AiReader one = answering(REPLY);
        worker(one).run();
        UUID draftId = check(id).getDraftId();
        AiReader another = new StandInReader(
                "another", request -> new AiAnswer(NOTHING_SAID, "another-model", "instructions-7", 1, 1, 1));

        draftService(another).readAgain();

        assertThat(draft(draftId).aiReadings()).isEmpty();
        assertThat(draft(draftId).items().get("amount").values()).isEmpty();

        // The same copy can be read by both, and each is kept.
        PageFetchEntity fetch = fetches.findById(check(id).getPageFetchId()).orElseThrow();
        service(another).read(fetch, fundingData.read());
        assertThat(aiReadings.count()).isEqualTo(2);

        // Each draft has only what the reader that is set made of the page, though both are saved.
        draftService(another).readAgain();
        assertThat(draft(draftId).aiReadings())
                .singleElement()
                .satisfies(reading -> assertThat(reading.model()).isEqualTo("another-model"));
        assertThat(draft(draftId).items().get("amount").values()).isEmpty();

        draftService(one).readAgain();
        assertThat(draft(draftId).aiReadings())
                .singleElement()
                .satisfies(reading -> assertThat(reading.model()).isEqualTo("stand-in-model"));
        assertThat(draft(draftId).items().get("amount").values()).isNotEmpty();
    }

    @Test
    void replyThatCannotBeSavedStopsNothingAndNoneOfItIsLogged(CapturedOutput output) {
        PageFetchEntity fetch = fetchService.fetch(PAGE);
        var reply = new AiReply(
                AiPageKind.ONE_SCHEME, "Words of a reply\u0000", REPLY.amount(), REPLY.areas(), REPLY.sectors());

        service(answering(reply)).read(fetch, fundingData.read());

        assertThat(aiReadings.count()).isZero();
        // The call was still paid for.
        assertThat(calls.costSince(Instant.EPOCH)).isEqualTo(6500);
        assertThat(output.getAll()).contains("could not be kept").doesNotContain("Words of a reply");
    }

    @Test
    void replyIsRemovedWhenTheCopyOfItsPageIsAndTheRestOfTheRecordIsKept() {
        // One page that is not part of a draft, and one that is. A draft's copies are kept.
        PageFetchEntity alone = fetchService.fetch(OTHER_PAGE);
        service(answering(REPLY)).read(alone, fundingData.read());
        var id = ask(PAGE, null);
        worker(answering(REPLY)).run();
        UUID inDraft = check(id).getPageFetchId();
        jdbcClient
                .sql("update page_fetches set fetched_at = now() - interval '366 days'")
                .update();

        copyRemover.remove();

        assertThat(fetches.findById(alone.getId()).orElseThrow().getCopy()).isNull();
        AiReadingEntity removed = readingOf(alone.getId());
        assertThat(removed.getReply()).isNull();
        assertThat(removed.getReplyRemovedAt()).isNotNull();
        assertThat(removed.getModel()).isEqualTo("stand-in-model");
        assertThat(removed.getRequestSize()).isEqualTo(1200);
        AiReadingEntity kept = readingOf(inDraft);
        assertThat(kept.getReply()).isNotNull();
        assertThat(kept.getReplyRemovedAt()).isNull();
        assertThat(draft(check(id).getDraftId()).aiReadings()).hasSize(1);
    }

    private AiReader answering(AiReply reply) {
        return new StandInReader("stand-in", request -> {
            sent.add(request);
            return new AiAnswer(reply, "stand-in-model", "instructions-7", 1200, 85, 6500);
        });
    }

    private AiReader failing(RuntimeException e) {
        return new StandInReader("stand-in", request -> {
            sent.add(request);
            throw e;
        });
    }

    private record StandInReader(String name, Function<AiRequest, AiAnswer> reads) implements AiReader {

        @Override
        public AiAnswer read(AiRequest request) {
            return reads.apply(request);
        }
    }

    private AiReadingService service(AiReader reader) {
        return service(reader, 100_000, "10");
    }

    private AiReadingService service(AiReader reader, int longestPage, String monthlyLimit) {
        var properties = new AiReaderProperties(
                AiReaderProperties.MADE_UP, null, longestPage, new BigDecimal(monthlyLimit), null, null, null, null);
        return new AiReadingService(reader, properties, aiReadings, calls, jsonMapper);
    }

    private AiOutcome outcomeOf(PageFetchEntity fetch) {
        return readingOf(fetch.getId()).getOutcome();
    }

    // The worker as the validator makes it, but with this reader and the stand-in site.
    private CheckWorker worker(AiReader reader) {
        return new CheckWorker(queue, fetchService, draftService(reader));
    }

    private DraftService draftService(AiReader reader) {
        return new DraftService(fundingData, drafts, checks, fetches, queue, service(reader), jsonMapper, transaction);
    }

    private UUID ask(String address, UUID draftId) {
        return checkService.request(address, PERSON, draftId).check().id();
    }

    private CheckEntity check(UUID id) {
        return checks.findById(id).orElseThrow();
    }

    private AiReadingEntity readingOf(UUID pageFetchId) {
        return aiReadings.findAll().stream()
                .filter(reading -> reading.getPageFetchId().equals(pageFetchId))
                .findFirst()
                .orElseThrow();
    }

    private Draft draft(UUID id) {
        return get("/v1/drafts/" + id)
                .expectStatus()
                .isOk()
                .expectBody(Draft.class)
                .returnResult()
                .getResponseBody();
    }

    private String draftAsSent(UUID id) {
        return get("/v1/drafts/" + id)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
    }

    private String draftAsKept(UUID id) {
        return jdbcClient
                .sql("select content::text from drafts where id = :id")
                .param("id", id)
                .query(String.class)
                .single();
    }

    private void removeEverything() {
        calls.deleteAllInBatch();
        aiReadings.deleteAllInBatch();
        checks.deleteAll();
        drafts.deleteAll();
        fetches.deleteAllInBatch();
    }
}
