package uk.gov.business.fundingvalidator.draft;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import uk.gov.business.fundingvalidator.aireading.AiReply;
import uk.gov.business.fundingvalidator.aireading.AiReply.Amount;
import uk.gov.business.fundingvalidator.aireading.AiReply.Areas;
import uk.gov.business.fundingvalidator.aireading.AiReply.Place;
import uk.gov.business.fundingvalidator.aireading.AiReply.SectorValue;
import uk.gov.business.fundingvalidator.aireading.AiReply.Sectors;
import uk.gov.business.fundingvalidator.aireading.AiReplyCheck;
import uk.gov.business.fundingvalidator.aireading.AiSuggestions;
import uk.gov.business.fundingvalidator.constants.AiOutcome;
import uk.gov.business.fundingvalidator.constants.AiPageKind;
import uk.gov.business.fundingvalidator.constants.AiSaid;
import uk.gov.business.fundingvalidator.constants.DataItem;
import uk.gov.business.fundingvalidator.constants.Mark;
import uk.gov.business.fundingvalidator.draft.DraftContent.AiItem;
import uk.gov.business.fundingvalidator.draft.DraftContent.AiReading;
import uk.gov.business.fundingvalidator.draft.DraftContent.Evidence;
import uk.gov.business.fundingvalidator.draft.DraftContent.FoundValue;
import uk.gov.business.fundingvalidator.draft.DraftContent.Item;
import uk.gov.business.fundingvalidator.fundingdata.FundingData;
import uk.gov.business.fundingvalidator.fundingdata.SchemeFormat;
import uk.gov.business.fundingvalidator.fundingdata.StandInFundingData;
import uk.gov.business.fundingvalidator.page.Copies;
import uk.gov.business.fundingvalidator.reading.ItemReading;
import uk.gov.business.fundingvalidator.reading.PageText;
import uk.gov.business.fundingvalidator.reading.SchemeReader;
import uk.gov.business.fundingvalidator.reading.SchemeReading;
import uk.gov.business.fundingvalidator.reading.Value;

// The funding data is the API's real specification and lists. The pages and the replies are made up: nothing calls a
// model.
@DisplayName("Building a draft from what code read and what the AI reader suggests")
class DraftBuilderWithAiReaderTest {

    private static final FundingData DATA = StandInFundingData.real();
    private static final Instant FETCHED_AT = Instant.parse("2026-12-24T10:00:00Z");
    private static final Instant READ_AT = Instant.parse("2026-12-24T10:00:05Z");
    private static final String PAGE = "https://funding.example/growth-grant";
    private static final String OTHER_PAGE = "https://funding.example/growth-grant/who-can-apply";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Amount NO_AMOUNT = new Amount(AiSaid.NOT_SAID, null, null, null);
    private static final Areas NO_AREAS = new Areas(AiSaid.NOT_SAID, null, List.of());
    private static final Sectors NO_SECTORS = new Sectors(AiSaid.NOT_SAID, null, List.of());

    private static final String WORDS_ONLY = """
            <h1>Growth Grant</h1>
            <p>Grants of up to £25,000 are available.</p>
            <p>Your business must be in Wales.</p>
            <p>It is for manufacturers and builders.</p>""";

    @Test
    void whereCodeFoundNothingTheSuggestionIsAddedAndTheDataItemIsUnclear() {
        var codeAlone = build(page(PAGE, WORDS_ONLY, null));
        assertThat(codeAlone.items().get("amount")).isEqualTo(new Item(Mark.PAGE_DOES_NOT_SAY, List.of(), List.of()));
        assertThat(codeAlone.items().get("areas")).isEqualTo(new Item(Mark.PAGE_DOES_NOT_SAY, List.of(), List.of()));

        var draft = build(page(
                PAGE,
                WORDS_ONLY,
                oneScheme(
                        new Amount(AiSaid.GIVEN, null, 25000L, "Grants of up to £25,000 are available."),
                        new Areas(AiSaid.GIVEN, null, List.of(new Place("Wales", "Your business must be in Wales."))),
                        NO_SECTORS)));

        assertSame(
                draft.items().get("amount"),
                new Item(
                        Mark.UNCLEAR,
                        List.of(new FoundValue(
                                json("{\"max\":25000}"),
                                "Up to £25,000",
                                List.of(ai(PAGE, "Grants of up to £25,000 are available.")))),
                        List.of()));
        assertSame(
                draft.items().get("areas"),
                new Item(
                        Mark.UNCLEAR,
                        List.of(new FoundValue(
                                json("{\"countries\":[\"Wales\"]}"),
                                "Wales",
                                List.of(ai(PAGE, "Your business must be in Wales.")))),
                        List.of()));
    }

    @Test
    void valueReadByAiIsNeverMarkedClear() {
        var draft = build(page(
                PAGE,
                WORDS_ONLY,
                oneScheme(
                        new Amount(AiSaid.GIVEN, null, 25000L, "Grants of up to £25,000 are available."),
                        new Areas(AiSaid.GIVEN, null, List.of(new Place("Wales", "Your business must be in Wales."))),
                        new Sectors(
                                AiSaid.GIVEN,
                                null,
                                List.of(new SectorValue("manufacturing", "It is for manufacturers and builders."))))));

        assertThat(draft.items().values())
                .filteredOn(DraftBuilderWithAiReaderTest::hasValueReadByAi)
                .hasSize(3)
                .allSatisfy(item -> assertThat(item.mark()).isNotEqualTo(Mark.CLEAR));
        // What code read by itself is as clear as it was.
        assertThat(draft.items().get("name").mark()).isEqualTo(Mark.CLEAR);
    }

    @Test
    void clearValueStandsAndTheSuggestionIsNotShown() {
        String html = """
                <h1>Growth Grant</h1>
                <dl><dt>Grant size</dt><dd>£5,000 to £25,000</dd><dt>Area</dt><dd>North East</dd></dl>
                <p>Some firms in Wales can get up to £30,000.</p>""";
        var reply = oneScheme(
                new Amount(AiSaid.GIVEN, null, 30000L, "Some firms in Wales can get up to £30,000."),
                new Areas(
                        AiSaid.GIVEN, null, List.of(new Place("Wales", "Some firms in Wales can get up to £30,000."))),
                NO_SECTORS);

        var codeAlone = build(page(PAGE, html, null));
        var draft = build(page(PAGE, html, reply));

        assertThat(codeAlone.items().get("amount").mark()).isEqualTo(Mark.CLEAR);
        assertThat(draft.items().get("amount")).isEqualTo(codeAlone.items().get("amount"));
        assertThat(draft.items().get("areas")).isEqualTo(codeAlone.items().get("areas"));
        assertThat(draft.items().values()).noneMatch(DraftBuilderWithAiReaderTest::hasValueReadByAi);
        // The draft still says that the page was read, and what was said of each.
        assertThat(draft.aiReadings())
                .singleElement()
                .satisfies(reading -> assertThat(reading.amount()).isEqualTo(new AiItem(AiSaid.GIVEN, null)));
    }

    @Test
    void whereCodeFoundSomethingUnclearBothAreKeptWithTheAiOneMarked() {
        String html = """
                <h1>Growth Grant</h1>
                <dl><dt>Area</dt><dd>North East England</dd></dl>
                <p>Open to firms in the North East.</p>""";
        var reply = oneScheme(
                NO_AMOUNT,
                new Areas(AiSaid.GIVEN, null, List.of(new Place("North East", "Open to firms in the North East."))),
                NO_SECTORS);

        var codeAlone = build(page(PAGE, html, null)).items().get("areas");
        var areas = build(page(PAGE, html, reply)).items().get("areas");

        assertThat(codeAlone.mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(codeAlone.values()).singleElement();
        assertThat(areas.mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(areas.problems()).isEqualTo(codeAlone.problems());
        assertThat(areas.values())
                .containsExactly(
                        codeAlone.values().getFirst(),
                        new FoundValue(
                                json("{\"regions\":[\"North East\"]}"),
                                "North East",
                                List.of(ai(PAGE, "Open to firms in the North East."))));
        assertThat(areas.values().getFirst().evidence())
                .allMatch(evidence -> evidence.readBy().equals("code"));
    }

    @Test
    void suggestionThatIsTheSameAsWhatCodeReadIsStillKeptApart() {
        String html = """
                <h1>Growth Grant</h1>
                <dl><dt>Grant size</dt><dd>£5,000 to £25,000</dd></dl>
                <p>You can get £5,000 to £25,000.</p>""";
        String otherHtml = "<h1>Growth Grant</h1><dl><dt>Grant size</dt><dd>£1,000 to £2,000</dd></dl>";
        var reply = oneScheme(
                new Amount(AiSaid.GIVEN, 5000L, 25000L, "You can get £5,000 to £25,000."), NO_AREAS, NO_SECTORS);

        // The two pages give different amounts, so what code read is unclear.
        var codeAlone = build(page(PAGE, html, null), page(OTHER_PAGE, otherHtml, null))
                .items()
                .get("amount");
        var amount = build(page(PAGE, html, reply), page(OTHER_PAGE, otherHtml, null))
                .items()
                .get("amount");

        assertThat(codeAlone.mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(codeAlone.values()).hasSize(2);
        assertThat(amount.mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(amount.values()).hasSize(3).startsWith(codeAlone.values().toArray(FoundValue[]::new));
        assertSame(
                amount.values().getLast(),
                new FoundValue(
                        json("{\"min\":5000,\"max\":25000}"),
                        "£5,000 to £25,000",
                        List.of(ai(PAGE, "You can get £5,000 to £25,000."))));
    }

    @Test
    void placeThatIsNotOnTheListOfAreasIsShownAsWords() {
        String html = "<h1>Growth Grant</h1><p>Firms on the Gower peninsula can apply.</p>";
        var reply = oneScheme(
                NO_AMOUNT,
                new Areas(
                        AiSaid.GIVEN,
                        null,
                        List.of(new Place("Gower peninsula", "Firms on the Gower peninsula can apply."))),
                NO_SECTORS);

        var areas = build(page(PAGE, html, reply)).items().get("areas");

        assertThat(areas)
                .isEqualTo(new Item(
                        Mark.UNCLEAR,
                        List.of(new FoundValue(
                                null, "Gower peninsula", List.of(ai(PAGE, "Firms on the Gower peninsula can apply.")))),
                        List.of()));
    }

    @Test
    void amountWhoseFiguresAreNotInItsSentenceGivesTheSentenceWithNoFigure() {
        var reply = oneScheme(
                new Amount(AiSaid.GIVEN, null, 250000L, "Grants of up to £25,000 are available."),
                NO_AREAS,
                NO_SECTORS);

        var amount = build(page(PAGE, WORDS_ONLY, reply)).items().get("amount");

        assertThat(amount)
                .isEqualTo(new Item(
                        Mark.UNCLEAR,
                        List.of(new FoundValue(
                                null, null, List.of(ai(PAGE, "Grants of up to £25,000 are available.")))),
                        List.of()));
    }

    @Test
    void valueWhoseWordsAreNotOnThePageIsNotInTheDraftAndIsCounted() {
        var reply = oneScheme(
                new Amount(AiSaid.GIVEN, null, 50000L, "Grants of up to £50,000 are available."),
                NO_AREAS,
                new Sectors(
                        AiSaid.GIVEN,
                        null,
                        List.of(
                                new SectorValue("manufacturing", "It is for manufacturers and builders."),
                                new SectorValue("construction", "Builders are welcome."),
                                new SectorValue("building", "It is for manufacturers and builders."))));

        var draft = build(page(PAGE, WORDS_ONLY, reply));

        assertThat(draft.items().get("amount")).isEqualTo(new Item(Mark.PAGE_DOES_NOT_SAY, List.of(), List.of()));
        // A sector that is not on the API's list is not in the draft either.
        assertThat(draft.items().get("sectors").values())
                .containsExactly(new FoundValue(
                        json("[\"manufacturing\"]"), null, List.of(ai(PAGE, "It is for manufacturers and builders."))));
        assertThat(draft.aiReadings()).singleElement().satisfies(reading -> {
            assertThat(reading.amount()).isEqualTo(new AiItem(AiSaid.NOT_SAID, null));
            assertThat(reading.sectors()).isEqualTo(new AiItem(AiSaid.GIVEN, null));
            assertThat(reading.notOnPage()).isEqualTo(2);
            assertThat(reading.notOnList()).isOne();
        });
    }

    @Test
    void suggestionsForDataItemThatPersonDecidesAreKeptBesideWhatTheSiteSays() {
        var siteWords = new ItemReading.Found(
                new Value.Text("Makers and builders"),
                List.of(new uk.gov.business.fundingvalidator.reading.Evidence(
                        PAGE,
                        "Sectors: Makers and builders",
                        uk.gov.business.fundingvalidator.reading.Evidence.ReadBy.CODE,
                        FETCHED_AT)));
        var reading = reading(Map.of(DataItem.SECTORS, new ItemReading(Mark.FOR_PERSON_TO_DECIDE, List.of(siteWords))));
        var suggestions = AiReplyCheck.check(
                oneScheme(
                        NO_AMOUNT,
                        NO_AREAS,
                        new Sectors(
                                AiSaid.GIVEN,
                                null,
                                List.of(
                                        new SectorValue("manufacturing", "Sectors: Makers and builders"),
                                        new SectorValue("construction", "Sectors: Makers and builders")))),
                "Growth Grant\nSectors: Makers and builders",
                PAGE,
                FETCHED_AT,
                DATA.sectors());

        var sectors = build(new DraftBuilder.Page(PAGE, reading, read(suggestions)))
                .items()
                .get("sectors");

        assertThat(sectors)
                .isEqualTo(new Item(
                        Mark.FOR_PERSON_TO_DECIDE,
                        List.of(
                                new FoundValue(
                                        null,
                                        "Makers and builders",
                                        List.of(new Evidence(
                                                PAGE, "Sectors: Makers and builders", "code", FETCHED_AT))),
                                new FoundValue(
                                        json("[\"manufacturing\"]"),
                                        null,
                                        List.of(ai(PAGE, "Sectors: Makers and builders"))),
                                new FoundValue(
                                        json("[\"construction\"]"),
                                        null,
                                        List.of(ai(PAGE, "Sectors: Makers and builders")))),
                        List.of()));
    }

    @Test
    void noLimitAndNotSaidAreKeptApart() {
        String html = """
                <h1>Growth Grant</h1>
                <p>Open to businesses anywhere in the UK.</p>
                <p>Open to businesses in any sector.</p>""";
        var noLimit = build(page(
                PAGE,
                html,
                oneScheme(
                        NO_AMOUNT,
                        new Areas(AiSaid.NO_LIMIT, "Open to businesses anywhere in the UK.", List.of()),
                        new Sectors(AiSaid.NO_LIMIT, "Open to businesses in any sector.", List.of()))));
        var notSaid = build(page(PAGE, html, oneScheme(NO_AMOUNT, NO_AREAS, NO_SECTORS)));

        assertThat(noLimit.aiReadings()).singleElement().satisfies(reading -> {
            assertThat(reading.amount()).isEqualTo(new AiItem(AiSaid.NOT_SAID, null));
            assertThat(reading.areas())
                    .isEqualTo(new AiItem(AiSaid.NO_LIMIT, "Open to businesses anywhere in the UK."));
            assertThat(reading.sectors()).isEqualTo(new AiItem(AiSaid.NO_LIMIT, "Open to businesses in any sector."));
        });
        assertThat(notSaid.aiReadings()).singleElement().satisfies(reading -> {
            assertThat(reading.areas()).isEqualTo(new AiItem(AiSaid.NOT_SAID, null));
            assertThat(reading.sectors()).isEqualTo(new AiItem(AiSaid.NOT_SAID, null));
        });
        // Neither fills anything in. The person answers, or confirms the blank.
        assertThat(noLimit.items()).isEqualTo(notSaid.items());
        assertThat(noLimit.items().get("areas")).isEqualTo(new Item(Mark.PAGE_DOES_NOT_SAY, List.of(), List.of()));
        assertThat(JSON.writeValueAsString(noLimit))
                .contains("\"areas\":{\"said\":\"no-limit\",\"words\":\"Open to businesses anywhere in the UK.\"}")
                .contains("\"amount\":{\"said\":\"not-said\",\"words\":null}");
    }

    @Test
    void pageThatListsSeveralSchemesGivesNoValuesAndTheDraftSaysSo() {
        String html = """
                <h1>Grants for businesses</h1>
                <p>Growth Grant: up to £25,000 for firms in Wales.</p>
                <p>Start-up Grant: up to £2,000.</p>""";
        var reply = new AiReply(
                AiPageKind.SEVERAL_SCHEMES,
                "Grants for businesses",
                new Amount(AiSaid.GIVEN, null, 25000L, "Growth Grant: up to £25,000 for firms in Wales."),
                new Areas(
                        AiSaid.GIVEN,
                        null,
                        List.of(new Place("Wales", "Growth Grant: up to £25,000 for firms in Wales."))),
                NO_SECTORS);

        var codeAlone = build(page(PAGE, html, null));
        var draft = build(page(PAGE, html, reply));

        assertThat(draft.items()).isEqualTo(codeAlone.items());
        assertThat(draft.items().values()).noneMatch(DraftBuilderWithAiReaderTest::hasValueReadByAi);
        assertThat(draft.aiReadings())
                .containsExactly(new AiReading(
                        PAGE,
                        FETCHED_AT,
                        AiOutcome.READ,
                        READ_AT,
                        "made-up",
                        AiPageKind.SEVERAL_SCHEMES,
                        "Grants for businesses",
                        new AiItem(AiSaid.NOT_SAID, null),
                        new AiItem(AiSaid.NOT_SAID, null),
                        new AiItem(AiSaid.NOT_SAID, null),
                        0,
                        0));
        assertThat(JSON.writeValueAsString(draft)).contains("\"pageKind\":\"several-schemes\"");
    }

    @Test
    void readingThatDidNotHappenIsSaidAndTheDraftIsBuiltFromWhatCodeRead() {
        String copy = Copies.of(WORDS_ONLY, PAGE);
        var failed = new DraftBuilder.Page(
                PAGE,
                SchemeReader.read(copy, PAGE, FETCHED_AT),
                new DraftBuilder.AiRead(AiOutcome.FAILED, FETCHED_AT, READ_AT, null, null));

        var draft = build(failed);

        assertThat(draft.items()).isEqualTo(build(page(PAGE, WORDS_ONLY, null)).items());
        assertThat(draft.aiReadings())
                .containsExactly(new AiReading(
                        PAGE, FETCHED_AT, AiOutcome.FAILED, READ_AT, null, null, null, null, null, null, 0, 0));
        assertThat(JSON.writeValueAsString(draft)).contains("\"outcome\":\"failed\"");
    }

    @Test
    void draftSaysWhichOfItsPagesTheAiReaderRead() {
        var first = page(PAGE, WORDS_ONLY, null);
        var second = page(
                OTHER_PAGE,
                "<h1>Who can apply</h1><p>Your business must be in Wales.</p>",
                oneScheme(
                        NO_AMOUNT,
                        new Areas(AiSaid.GIVEN, null, List.of(new Place("Wales", "Your business must be in Wales."))),
                        NO_SECTORS));

        var draft = build(first, second);

        assertThat(draft.aiReadings()).extracting(AiReading::address).containsExactly(OTHER_PAGE);
        assertThat(draft.items().get("areas").values())
                .singleElement()
                .satisfies(value -> assertThat(value.evidence())
                        .containsExactly(ai(OTHER_PAGE, "Your business must be in Wales.")));
    }

    @Test
    void sameSuggestionFromTwoPagesIsOneValueWithTheWordsOfBoth() {
        var reply = oneScheme(
                NO_AMOUNT,
                new Areas(AiSaid.GIVEN, null, List.of(new Place("Wales", "Your business must be in Wales."))),
                NO_SECTORS);
        var otherReply = oneScheme(
                NO_AMOUNT,
                new Areas(AiSaid.GIVEN, null, List.of(new Place("wales", "Only firms in wales can apply."))),
                NO_SECTORS);

        var areas = build(
                        page(PAGE, WORDS_ONLY, reply),
                        page(OTHER_PAGE, "<h1>Who can apply</h1><p>Only firms in wales can apply.</p>", otherReply))
                .items()
                .get("areas");

        assertThat(areas.mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(areas.values())
                .containsExactly(new FoundValue(
                        json("{\"countries\":[\"Wales\"]}"),
                        "Wales",
                        List.of(
                                ai(PAGE, "Your business must be in Wales."),
                                ai(OTHER_PAGE, "Only firms in wales can apply."))));
    }

    @Test
    void personsAnswerIsKeptBesideTheSuggestion() {
        var reply = oneScheme(
                new Amount(AiSaid.GIVEN, null, 25000L, "Grants of up to £25,000 are available."), NO_AREAS, NO_SECTORS);
        JsonNode answer = json("{\"max\":20000}");

        var amount = DraftBuilder.build(DATA, List.of(page(PAGE, WORDS_ONLY, reply)), Map.of("amount", answer))
                .items()
                .get("amount");

        assertThat(amount.answered()).isTrue();
        assertThat(amount.correction()).isEqualTo(answer);
        assertThat(amount.mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(amount.values())
                .singleElement()
                .satisfies(value -> assertThat(value.value()).hasToString("{\"max\":25000}"));
    }

    @Test
    void suggestionDoesNotStandInForDataItemThatSchemeMustHave() {
        // The API does not require an amount today. Here it does, as it could for any data item the AI reader reads.
        var specification = (ObjectNode) StandInFundingData.specification();
        ((ArrayNode) specification.at("/components/schemas/Scheme/required")).add("amount");
        var data = new FundingData(SchemeFormat.of(specification), DATA.areas(), DATA.sectors());
        var suggested = page(
                PAGE,
                "<p>Grants of up to £25,000 are available.</p>",
                oneScheme(
                        new Amount(AiSaid.GIVEN, null, 25000L, "Grants of up to £25,000 are available."),
                        NO_AREAS,
                        NO_SECTORS));
        var readByCode = page(PAGE, "<dl><dt>Grant size</dt><dd>£5,000 to £25,000</dd></dl>", null);

        var withSuggestion = DraftBuilder.build(data, List.of(suggested), Map.of());
        var withValue = DraftBuilder.build(data, List.of(readByCode), Map.of());

        assertThat(withSuggestion.items().get("amount").values())
                .singleElement()
                .satisfies(value -> assertThat(value.value()).hasToString("{\"max\":25000}"));
        assertThat(withSuggestion.missing()).contains("amount");
        assertThat(withValue.missing()).doesNotContain("amount");
    }

    @Test
    void draftWithNoAiReadingIsKeptAsItWasBeforeThereWasAnAiReader() {
        var draft = build(page(PAGE, WORDS_ONLY, null));

        String kept = JSON.writeValueAsString(draft);

        assertThat(draft.aiReadings()).isEmpty();
        assertThat(kept).doesNotContain("aiReadings").doesNotContain("\"ai\"");
        // One kept before there was an AI reader is read back with none.
        assertThat(JSON.readValue(kept, DraftContent.class)).isEqualTo(draft);
    }

    @Test
    void draftWithAiReadingIsKeptAndReadBackUnchanged() {
        var draft = build(page(
                PAGE,
                WORDS_ONLY,
                oneScheme(
                        new Amount(AiSaid.GIVEN, null, 25000L, "Grants of up to £25,000 are available."),
                        new Areas(AiSaid.NO_LIMIT, "Your business must be in Wales.", List.of()),
                        new Sectors(
                                AiSaid.GIVEN,
                                null,
                                List.of(new SectorValue("manufacturing", "It is for manufacturers and builders."))))));

        String kept = JSON.writeValueAsString(draft);

        assertThat(kept).contains("\"readBy\":\"ai\"").contains("\"aiReadings\":[{");
        assertThat(JSON.writeValueAsString(JSON.readValue(kept, DraftContent.class)))
                .isEqualTo(kept);
    }

    private static boolean hasValueReadByAi(Item item) {
        return item.values().stream()
                .flatMap(value -> value.evidence().stream())
                .anyMatch(evidence -> evidence.readBy().equals("ai"));
    }

    private static DraftContent build(DraftBuilder.Page... pages) {
        return DraftBuilder.build(DATA, List.of(pages), Map.of());
    }

    // A page as the validator reads it: by code, and by the AI reader if there is a reply, checked against the copy.
    private static DraftBuilder.Page page(String address, String html, @Nullable AiReply reply) {
        String copy = Copies.of(html, address);
        SchemeReading reading = SchemeReader.read(copy, address, FETCHED_AT);
        if (reply == null) {
            return new DraftBuilder.Page(address, reading);
        }
        return new DraftBuilder.Page(
                address,
                reading,
                read(AiReplyCheck.check(reply, PageText.of(copy), address, FETCHED_AT, DATA.sectors())));
    }

    private static DraftBuilder.AiRead read(AiSuggestions suggestions) {
        return new DraftBuilder.AiRead(AiOutcome.READ, FETCHED_AT, READ_AT, "made-up", suggestions);
    }

    // A page on which code read these, and nothing else.
    private static SchemeReading reading(Map<DataItem, ItemReading> given) {
        var items = new EnumMap<DataItem, ItemReading>(DataItem.class);
        for (DataItem item : DataItem.values()) {
            items.put(item, given.getOrDefault(item, new ItemReading(Mark.PAGE_DOES_NOT_SAY, List.of())));
        }
        return new SchemeReading(items, List.of());
    }

    private static AiReply oneScheme(Amount amount, Areas areas, Sectors sectors) {
        return new AiReply(AiPageKind.ONE_SCHEME, null, amount, areas, sectors);
    }

    // As JSON, as a whole number can be held in more than one way.
    private static void assertSame(Object actual, Object expected) {
        assertThat(JSON.writeValueAsString(actual)).isEqualTo(JSON.writeValueAsString(expected));
    }

    private static Evidence ai(String address, String sentence) {
        return new Evidence(address, sentence, "ai", FETCHED_AT);
    }

    private static JsonNode json(String value) {
        return JSON.readTree(value);
    }
}
