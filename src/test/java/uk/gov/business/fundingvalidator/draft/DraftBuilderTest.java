package uk.gov.business.fundingvalidator.draft;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import uk.gov.business.fundingvalidator.constants.DataItem;
import uk.gov.business.fundingvalidator.constants.Mark;
import uk.gov.business.fundingvalidator.draft.DraftContent.Item;
import uk.gov.business.fundingvalidator.fundingdata.AreaList;
import uk.gov.business.fundingvalidator.fundingdata.FundingData;
import uk.gov.business.fundingvalidator.fundingdata.SchemeFormat;
import uk.gov.business.fundingvalidator.fundingdata.StandInFundingData;
import uk.gov.business.fundingvalidator.page.Copies;
import uk.gov.business.fundingvalidator.reading.Evidence;
import uk.gov.business.fundingvalidator.reading.ItemReading;
import uk.gov.business.fundingvalidator.reading.SchemeReader;
import uk.gov.business.fundingvalidator.reading.SchemeReading;
import uk.gov.business.fundingvalidator.reading.Value;

// The funding data is the API's real specification and list of areas. The pages are made up.
class DraftBuilderTest {

    private static final FundingData DATA = StandInFundingData.real();
    private static final Instant FETCHED_AT = Instant.parse("2026-12-21T10:00:00Z");
    private static final String PAGE = "https://funding.example/growth-grant";
    private static final String OTHER_PAGE = "https://funding.example/growth-grant/eligibility";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    @Test
    void everyDataItemTheApiHasIsInTheDraftWithItsMark() {
        var draft = build(page(PAGE, "<h1>Growth Grant</h1><p>Closing date: 31 March 2027</p>"));

        assertThat(draft.items().keySet())
                .containsExactlyElementsOf(DATA.format().properties().keySet());
        assertThat(draft.items().get("name").mark()).isEqualTo(Mark.CLEAR);
        assertThat(draft.items().get("closesOn").mark()).isEqualTo(Mark.CLEAR);
        assertThat(draft.items().get("summary").mark()).isEqualTo(Mark.PAGE_DOES_NOT_SAY);
        // No reading rule deals with these, and these need judgement.
        for (String name : List.of("checkedOn", "matchFundingRequired", "premisesTenure", "eligibility", "sectors")) {
            assertThat(draft.items().get(name).mark()).describedAs(name).isEqualTo(Mark.FOR_PERSON_TO_DECIDE);
        }
    }

    @Test
    void dataItemAddedToTheApiIsInNewDraftsForPersonToDecide() {
        var specification = (ObjectNode) StandInFundingData.specification();
        ((ObjectNode) specification.at("/components/schemas/Scheme/properties"))
                .putObject("carbonReduction")
                .put("type", "boolean");
        var data = new FundingData(SchemeFormat.of(specification), DATA.areas(), DATA.sectors());

        var draft = DraftBuilder.build(data, List.of(page(PAGE, "<h1>Growth Grant</h1>")), Map.of());

        assertThat(draft.items().get("carbonReduction"))
                .isEqualTo(new Item(Mark.FOR_PERSON_TO_DECIDE, List.of(), List.of()));
    }

    @Test
    void valuesAreInTheApiFormatWithTheirEvidence() {
        var draft = build(page(PAGE, """
                <h1>Growth Grant</h1>
                <dl><dt>Closing date</dt><dd>31 March 2027</dd>
                <dt>Grant size</dt><dd>£5,000 to £25,000</dd>
                <dt>Area</dt><dd>North East</dd></dl>"""));

        assertClear(draft, "closesOn", "\"2027-03-31\"", "31 March 2027");
        assertClear(draft, "amount", "{\"min\":5000,\"max\":25000}", "£5,000 to £25,000");
        assertClear(draft, "areas", "{\"regions\":[\"North East\"]}", "North East");
        assertThat(draft.items().get("amount").values().getFirst().evidence())
                .containsExactly(new DraftContent.Evidence(PAGE, "Grant size: £5,000 to £25,000", "code", FETCHED_AT));
    }

    @Test
    void sameValueOnTwoPagesIsOneValueWithEvidenceFromBoth() {
        var draft = build(
                page(PAGE, "<h1>Growth Grant</h1><p>Closing date: 31 March 2027</p>"),
                page(OTHER_PAGE, "<h1>Who can apply</h1><p>Closing date: 31 March 2027</p>"));

        var closesOn = draft.items().get("closesOn");
        assertThat(closesOn.mark()).isEqualTo(Mark.CLEAR);
        assertThat(closesOn.values()).hasSize(1);
        assertThat(closesOn.values().getFirst().evidence())
                .extracting(DraftContent.Evidence::address)
                .containsExactly(PAGE, OTHER_PAGE);
    }

    @Test
    void differentValuesOnTwoPagesAreBothKeptAndUnclear() {
        var draft = build(
                page(PAGE, "<h1>Growth Grant</h1><p>Closing date: 31 March 2027</p>"),
                page(OTHER_PAGE, "<h1>Who can apply</h1><p>Closing date: 30 April 2027</p>"));

        var closesOn = draft.items().get("closesOn");
        assertThat(closesOn.mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(closesOn.values())
                .extracting(value -> value.evidence().getFirst().address())
                .containsExactly(PAGE, OTHER_PAGE);
    }

    @Test
    void valueThatIsClearOnOnePageAndNotGivenOnAnotherIsClear() {
        var draft = build(
                page(PAGE, "<h1>Growth Grant</h1><p>Closing date: 31 March 2027</p>"),
                page(OTHER_PAGE, "<h1>Who can apply</h1>"));

        assertThat(draft.items().get("closesOn").mark()).isEqualTo(Mark.CLEAR);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    status | Open                  | "open"
                    status | Accepting applications |
                    type   | GRANT                 | "grant"
                    type   | Bursary               |
                    """)
    void valueIsClearOnlyWhereItIsExactlyOneTheApiAllows(String name, String words, @Nullable String code) {
        var draft = build(reading(Map.of(DataItem.named(name).orElseThrow(), clear(new Value.Text(words)))));

        var item = draft.items().get(name);
        if (code == null) {
            assertThat(item.mark()).isEqualTo(Mark.UNCLEAR);
            assertThat(item.values().getFirst().value()).isNull();
            assertThat(item.values().getFirst().asRead()).isEqualTo(words);
            assertThat(item.problems().getFirst())
                    .startsWith("It is not one of the values the funding data API allows");
        } else {
            assertThat(item.mark()).isEqualTo(Mark.CLEAR);
            assertThat(item.values().getFirst().value()).hasToString(code);
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Darlington, Hartlepool, Redcar and Cleveland | {"localAuthorities":["E06000005","E06000001","E06000003"]}
                    East Midlands, London, North East and North West, and Yorkshire and the Humber | {"regions":["East Midlands","London","North East","North West","Yorkshire and The Humber"]}
                    England                                     | {"countries":["England"]}
                    Cambridgeshire                              | {"localAuthorities":["E07000008","E07000009","E07000010","E07000011","E07000012"]}
                    North East England                          |
                    Northumberland and Hampshire Fields         |
                    """)
    void areasAreReadOnlyWhereEveryOneIsOnTheApiList(String words, @Nullable String areas) {
        var draft = build(reading(Map.of(DataItem.AREAS, clear(new Value.Text(words)))));

        var item = draft.items().get("areas");
        if (areas == null) {
            assertThat(item.mark()).isEqualTo(Mark.UNCLEAR);
            assertThat(item.values().getFirst().value()).isNull();
            assertThat(item.problems())
                    .containsExactly("Not every area here is on the funding data API's list of areas");
        } else {
            assertThat(item.mark()).isEqualTo(Mark.CLEAR);
            assertThat(item.values().getFirst().value())
                    .hasToString(JSON.readTree(areas).toString());
        }
    }

    @Test
    void addressThatIsNotSecureIsUnclear() {
        var draft = build(reading(Map.of(DataItem.URL, clear(new Value.Text("http://funding.example/grant")))));

        assertThat(draft.items().get("url").mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(draft.items().get("url").problems())
                .containsExactly("It must be a secure web address, which starts with https://");
    }

    @Test
    void amountWithTheLowestAboveTheHighestIsUnclear() {
        var draft = build(reading(Map.of(DataItem.AMOUNT, clear(new Value.Amount(5_000L, 100L)))));

        assertThat(draft.items().get("amount").mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(draft.items().get("amount").problems())
                .containsExactly("The lowest amount is more than the highest");
    }

    @Test
    void detailForAnotherTypeOfFundingIsUnclear() {
        var draft = build(reading(Map.of(
                DataItem.TYPE, clear(new Value.Text("grant")),
                DataItem.INTEREST_RATE, clear(new Value.Text("6% a year")))));

        var interestRate = draft.items().get("interestRate");
        assertThat(interestRate.mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(interestRate.problems())
                .containsExactly("It is only for a scheme of type loan, and this one is grant");
        assertThat(draft.items().get("type").mark()).isEqualTo(Mark.CLEAR);
    }

    @Test
    void detailForTheSchemesOwnTypeIsClear() {
        var draft = build(reading(Map.of(
                DataItem.TYPE, clear(new Value.Text("loan")),
                DataItem.INTEREST_RATE, clear(new Value.Text("6% a year")))));

        assertThat(draft.items().get("interestRate").mark()).isEqualTo(Mark.CLEAR);
        assertThat(draft.items().get("interestRate").problems()).isEmpty();
    }

    @Test
    void detailIsNotCheckedAgainstTypeThatIsNotClear() {
        var draft = build(reading(Map.of(
                DataItem.TYPE,
                new ItemReading(Mark.UNCLEAR, List.of(found(new Value.Text("grant")))),
                DataItem.INTEREST_RATE,
                clear(new Value.Text("6% a year")))));

        assertThat(draft.items().get("interestRate").mark()).isEqualTo(Mark.CLEAR);
    }

    @Test
    void correctionIsKeptAndWhatIsNewlyReadIsShownBesideIt() {
        var first = DraftBuilder.build(
                DATA,
                List.of(page(PAGE, "<h1>Growth Grant</h1><p>Closing date: 31 March 2027</p>")),
                Map.of("closesOn", NODES.stringNode("2027-04-30")));

        var again = DraftBuilder.build(
                DATA, List.of(page(PAGE, "<h1>Growth Grant</h1><p>Closing date: 30 June 2027</p>")), first.answers());

        assertThat(again.items().get("closesOn").correction()).hasToString("\"2027-04-30\"");
        assertThat(again.items().get("closesOn").values().getFirst().value()).hasToString("\"2027-06-30\"");
        assertThat(again.items().get("name").correction()).isNull();
    }

    @Test
    void draftSaysWhichRequiredValuesAreMissing() {
        var draft = build(page(PAGE, "<h1>Growth Grant</h1><p>Provided by: Example Council</p>"));

        assertThat(draft.missing())
                .containsExactlyInAnyOrder("id", "type", "summary", "url", "status", "checkedOn", "eligibility");
    }

    @Test
    void requiredValueThatPersonHasGivenIsNotMissing() {
        var first = build(page(PAGE, "<h1>Growth Grant</h1>"));
        var again = DraftBuilder.build(
                DATA, List.of(page(PAGE, "<h1>Growth Grant</h1>")), Map.of("type", NODES.stringNode("grant")));

        assertThat(first.missing()).contains("type");
        assertThat(again.missing()).doesNotContain("type").contains("summary");
    }

    @Test
    void blankLeftOnPurposeIsKeptAndIsNotTheSameAsNoAnswer() {
        var html = "<h1>Growth Grant</h1><p>Provided by: Example Council</p><p>Closing date: 31 March 2027</p>";
        var answered = DraftBuilder.build(
                DATA, List.of(page(PAGE, html)), Map.of("closesOn", NODES.nullNode(), "provider", NODES.nullNode()));

        var again = DraftBuilder.build(DATA, List.of(page(PAGE, html)), answered.answers());

        assertThat(again.items().get("closesOn").answered()).isTrue();
        assertThat(again.items().get("closesOn").correction()).isNull();
        assertThat(again.items().get("closesOn").values()).hasSize(1);
        assertThat(again.items().get("areas").answered()).isFalse();
        // A scheme must have a provider, whatever the page says, and the person has taken it away.
        assertThat(again.missing()).contains("provider").doesNotContain("closesOn", "name");
        assertThat(again.suggestedId()).isEqualTo("growth-grant");
    }

    // Before answers were recorded, a draft held only what a person had corrected.
    @Test
    void draftSavedBeforeAnswersWereRecordedIsStillRead() {
        var read = JSON.readValue("""
                {"items": {
                  "type": {"mark": "clear", "values": [], "problems": [], "correction": "grant"},
                  "closesOn": {"mark": "clear", "values": [], "problems": [], "correction": null}},
                 "parts": [], "suggestedId": null, "missing": []}""", DraftContent.class);

        assertThat(read.items().get("type").answered()).isTrue();
        assertThat(read.items().get("closesOn").answered()).isFalse();
        assertThat(read.answers()).containsOnlyKeys("type");
    }

    @Test
    void detailIsCheckedAgainstTheTypeThatPersonHasGiven() {
        var read = reading(Map.of(
                DataItem.TYPE,
                clear(new Value.Text("grant")),
                DataItem.INTEREST_RATE,
                clear(new Value.Text("6% a year"))));
        var first = build(read);

        var again = DraftBuilder.build(DATA, List.of(read), Map.of("type", NODES.stringNode("loan")));

        assertThat(first.items().get("interestRate").mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(again.items().get("interestRate").mark()).isEqualTo(Mark.CLEAR);
        assertThat(again.items().get("interestRate").problems()).isEmpty();
    }

    @Test
    void valueThatCouldNotBeReadStillCountsAsMissing() {
        var draft = build(reading(Map.of(DataItem.TYPE, new ItemReading(Mark.UNCLEAR, List.of(found(null))))));

        assertThat(draft.missing()).contains("type");
        assertThat(draft.items().get("type").values()).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Growth Grant                     | Example Council       | example-council-growth-grant
                    Growth Grant                     |                       | growth-grant
                    Café & Shop Fund                 | Région Bank           | region-bank-cafe-and-shop-fund
                    The Very Long Name Of A Fund That Goes On For A While | Department for Things Done Well | department-for-things-done-well-the-very-long-name-of-a-fund
                    """)
    void identifierIsSuggestedFromTheProviderAndTheName(String name, @Nullable String provider, String id) {
        var items = new EnumMap<DataItem, ItemReading>(DataItem.class);
        items.put(DataItem.NAME, clear(new Value.Text(name)));
        if (provider != null) {
            items.put(DataItem.PROVIDER, clear(new Value.Text(provider)));
        }

        var draft = build(reading(items));

        assertThat(draft.suggestedId()).isEqualTo(id).hasSizeLessThanOrEqualTo(60);
    }

    @Test
    void noIdentifierIsSuggestedWithoutName() {
        assertThat(build(reading(Map.of())).suggestedId()).isNull();
    }

    @Test
    void siteWordsForDataItemsThatNeedJudgementAreKeptForThePerson() {
        var draft = build(page("https://www.gov.uk/business-finance-support/made-up-loan", """
                <h1>Made-up Loan</h1><dl class="gem-c-metadata__list">
                <dt class="gem-c-metadata__term">Industry:</dt><dd class="gem-c-metadata__definition">Construction and Education</dd>
                </dl>"""));

        var sectors = draft.items().get("sectors");
        assertThat(sectors.mark()).isEqualTo(Mark.FOR_PERSON_TO_DECIDE);
        assertThat(sectors.values()).singleElement().satisfies(value -> {
            assertThat(value.value()).isNull();
            assertThat(value.asRead()).isEqualTo("Construction and Education");
            assertThat(value.evidence().getFirst().text()).isEqualTo("Industry: Construction and Education");
        });
    }

    @Test
    void partsOfThePagesAreKeptWithTheDataItemsTheyMayAnswer() {
        var draft =
                build(page(PAGE, "<h1>Growth Grant</h1><h2>Who can apply</h2><p>Small firms in the North East.</p>"));

        assertThat(draft.parts()).singleElement().satisfies(part -> {
            assertThat(part.heading()).isEqualTo("Who can apply");
            assertThat(part.mayAnswer())
                    .contains("whoCanApply", "eligibility")
                    .allMatch(DATA.format().properties()::containsKey);
            assertThat(part.evidence().text()).contains("Small firms in the North East.");
        });
    }

    @Test
    void draftReadBackFromItsJsonIsBuiltAgainTheSameWay() {
        var draft = build(page(PAGE, "<h1>Growth Grant</h1><p>Provided by: Example Council</p>"));

        var readBack = JSON.readValue(JSON.writeValueAsString(draft), DraftContent.class);
        var again = DraftBuilder.build(
                DATA,
                List.of(page(PAGE, "<h1>Growth Grant</h1><p>Provided by: Example Council</p>")),
                readBack.answers());

        assertThat(readBack.items().get("name").correction()).isNull();
        assertThat(readBack.items().get("summary").values()).isEmpty();
        assertThat(again.missing()).containsExactlyElementsOf(draft.missing()).contains("id", "type");
    }

    @Test
    void valueThatCouldNotBeMatchedIsNullWhenReadBack() {
        var draft = build(reading(Map.of(DataItem.TYPE, clear(new Value.Text("Bursary")))));

        var readBack = JSON.readValue(JSON.writeValueAsString(draft), DraftContent.class);

        assertThat(readBack.items().get("type").values().getFirst().value()).isNull();
    }

    @Test
    void shortValueIsUnclearWhereAnotherPageHasPartAboutItForPersonToRead() {
        var shortValue = reading(Map.of(DataItem.WHO_CAN_APPLY, clear(new Value.Text("Small businesses"))));
        var items = new EnumMap<DataItem, ItemReading>(DataItem.class);
        for (DataItem item : DataItem.values()) {
            items.put(item, new ItemReading(Mark.PAGE_DOES_NOT_SAY, List.of()));
        }
        items.put(DataItem.WHO_CAN_APPLY, new ItemReading(Mark.FOR_PERSON_TO_DECIDE, List.of()));
        var longer = new DraftBuilder.Page(OTHER_PAGE, new SchemeReading(items, List.of()));

        assertThat(build(shortValue).items().get("whoCanApply").mark()).isEqualTo(Mark.CLEAR);
        assertThat(build(shortValue, longer).items().get("whoCanApply").mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(build(longer).items().get("whoCanApply").mark()).isEqualTo(Mark.FOR_PERSON_TO_DECIDE);
    }

    @Test
    void draftIsKeptAndReadBackUnchanged() {
        var draft = build(page(PAGE, "<h1>Growth Grant</h1><dl><dt>Grant size</dt><dd>Up to £25,000</dd></dl>"));

        String kept = JSON.writeValueAsString(draft);

        assertThat(JSON.writeValueAsString(JSON.readValue(kept, DraftContent.class)))
                .isEqualTo(kept);
    }

    @Test
    void areasCanBeGivenAsList() {
        var areas = AreaList.of(List.of(new AreaList.Area("E12000001", "North East", "region", List.of())));

        assertThat(areas.match("north east")).isPresent();
        assertThat(areas.match("North West")).isEmpty();
    }

    private static DraftContent build(DraftBuilder.Page... pages) {
        return DraftBuilder.build(DATA, List.of(pages), Map.of());
    }

    private static DraftBuilder.Page page(String address, String html) {
        return new DraftBuilder.Page(address, SchemeReader.read(Copies.of(html, address), address, FETCHED_AT));
    }

    // A page that gives these, and nothing else.
    private static DraftBuilder.Page reading(Map<DataItem, ItemReading> given) {
        var items = new EnumMap<DataItem, ItemReading>(DataItem.class);
        for (DataItem item : DataItem.values()) {
            items.put(item, given.getOrDefault(item, new ItemReading(Mark.PAGE_DOES_NOT_SAY, List.of())));
        }
        return new DraftBuilder.Page(PAGE, new SchemeReading(items, List.of()));
    }

    private static ItemReading clear(Value value) {
        return new ItemReading(Mark.CLEAR, List.of(found(value)));
    }

    private static ItemReading.Found found(@Nullable Value value) {
        return new ItemReading.Found(
                value, List.of(new Evidence(PAGE, "Label: " + value, Evidence.ReadBy.CODE, FETCHED_AT)));
    }

    private static void assertClear(DraftContent draft, String name, String value, String asRead) {
        Item item = draft.items().get(name);
        assertThat(item.mark()).describedAs(name).isEqualTo(Mark.CLEAR);
        assertThat(item.values()).singleElement().satisfies(found -> {
            // As JSON, as a whole number can be held in more than one way.
            assertThat(found.value()).hasToString(JSON.readTree(value).toString());
            assertThat(found.asRead()).isEqualTo(asRead);
            assertThat(found.evidence()).isNotEmpty();
        });
        assertThat(item.problems()).isEmpty();
    }
}
