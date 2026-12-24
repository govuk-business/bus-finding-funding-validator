package uk.gov.business.fundingvalidator.aireading;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import uk.gov.business.fundingvalidator.aireading.AiReply.Amount;
import uk.gov.business.fundingvalidator.aireading.AiReply.Areas;
import uk.gov.business.fundingvalidator.aireading.AiReply.Place;
import uk.gov.business.fundingvalidator.aireading.AiReply.SectorValue;
import uk.gov.business.fundingvalidator.aireading.AiReply.Sectors;
import uk.gov.business.fundingvalidator.constants.AiPageKind;
import uk.gov.business.fundingvalidator.constants.AiSaid;
import uk.gov.business.fundingvalidator.fundingdata.Sector;
import uk.gov.business.fundingvalidator.reading.Evidence;
import uk.gov.business.fundingvalidator.reading.ItemReading.Found;
import uk.gov.business.fundingvalidator.reading.Value;

// The replies are written here, as a model could give them. Nothing calls a model.
@DisplayName("Checking what the AI reader said against the page")
class AiReplyCheckTest {

    private static final String ADDRESS = "https://funding.example/growth-grant";
    private static final Instant FETCHED_AT = Instant.parse("2026-12-24T10:00:00Z");
    private static final List<Sector> SECTORS =
            List.of(new Sector("manufacturing", "Manufacturing"), new Sector("construction", "Construction"));
    private static final String PAGE = """
            Growth Grant
            Grants of £5,000 to £25,000 are available.
            The fund is worth £3 million in total.
            Businesses must be based in Swansea or Neath Port Talbot.
            It is for manufacturers and construction firms.
            Applicants in the county’s “enterprise zone” get priority \u2013 see below.
            Open to businesses anywhere in the UK.
            Open to businesses in any sector.""";

    private static final Amount NO_AMOUNT = new Amount(AiSaid.NOT_SAID, null, null, null);
    private static final Areas NO_AREAS = new Areas(AiSaid.NOT_SAID, null, List.of());
    private static final Sectors NO_SECTORS = new Sectors(AiSaid.NOT_SAID, null, List.of());

    @Test
    void valueWhoseSentenceIsOnThePageStandsWithItsEvidence() {
        var checked = check(reply(
                new Amount(AiSaid.GIVEN, 5000L, 25000L, "Grants of £5,000 to £25,000 are available."),
                new Areas(
                        AiSaid.GIVEN,
                        null,
                        List.of(
                                new Place("Swansea", "Businesses must be based in Swansea or Neath Port Talbot."),
                                new Place(
                                        "Neath Port Talbot",
                                        "Businesses must be based in Swansea or Neath Port Talbot."))),
                new Sectors(
                        AiSaid.GIVEN,
                        null,
                        List.of(new SectorValue("manufacturing", "It is for manufacturers and construction firms.")))));

        assertThat(checked.pageKind()).isEqualTo(AiPageKind.ONE_SCHEME);
        assertThat(checked.pageKindWords()).isEqualTo("Growth Grant");
        assertThat(checked.amount().said()).isEqualTo(AiSaid.GIVEN);
        assertThat(checked.amount().found())
                .containsExactly(found(new Value.Amount(5000L, 25000L), "Grants of £5,000 to £25,000 are available."));
        assertThat(checked.areas().said()).isEqualTo(AiSaid.GIVEN);
        assertThat(checked.areas().found())
                .containsExactly(
                        found(new Value.Text("Swansea"), "Businesses must be based in Swansea or Neath Port Talbot."),
                        found(
                                new Value.Text("Neath Port Talbot"),
                                "Businesses must be based in Swansea or Neath Port Talbot."));
        assertThat(checked.sectors().said()).isEqualTo(AiSaid.GIVEN);
        assertThat(checked.sectors().found())
                .containsExactly(
                        found(new Value.Text("manufacturing"), "It is for manufacturers and construction firms."));
        assertThat(checked.notOnPage()).isZero();
        assertThat(checked.notOnList()).isZero();
    }

    @Test
    void everythingThatStandsIsMarkedAsReadByAi() {
        var checked = check(reply(
                new Amount(AiSaid.GIVEN, null, 25000L, "Grants of £5,000 to £25,000 are available."),
                NO_AREAS,
                NO_SECTORS));

        assertThat(checked.amount().found().getFirst().evidence())
                .containsExactly(new Evidence(
                        ADDRESS, "Grants of £5,000 to £25,000 are available.", Evidence.ReadBy.AI, FETCHED_AT));
    }

    @Test
    void valueWhoseSentenceIsNotOnThePageIsLeftOutAndCounted() {
        var checked = check(reply(
                new Amount(AiSaid.GIVEN, null, 50000L, "Grants of up to £50,000 are available."),
                new Areas(AiSaid.GIVEN, null, List.of(new Place("Cardiff", "Businesses must be based in Cardiff."))),
                new Sectors(
                        AiSaid.GIVEN,
                        null,
                        List.of(
                                new SectorValue("manufacturing", "Only manufacturers can apply."),
                                new SectorValue("construction", "It is for manufacturers and construction firms.")))));

        assertThat(checked.amount()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(checked.areas()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(checked.sectors().found())
                .containsExactly(
                        found(new Value.Text("construction"), "It is for manufacturers and construction firms."));
        assertThat(checked.notOnPage()).isEqualTo(3);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "none", textBlock = """
                    none
                    ''
                    '   '
                    """)
    void valueWithNoSentenceIsLeftOutAndCounted(@Nullable String sentence) {
        var checked = check(reply(
                new Amount(AiSaid.GIVEN, 5000L, 25000L, sentence),
                new Areas(AiSaid.GIVEN, null, List.of(new Place("Swansea", sentence))),
                new Sectors(AiSaid.GIVEN, null, List.of(new SectorValue("manufacturing", sentence)))));

        assertThat(checked.amount()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(checked.areas()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(checked.sectors()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(checked.notOnPage()).isEqualTo(3);
    }

    @Test
    void kindsOfSpaceQuotationMarkAndHyphenAreIgnoredInTheComparison() {
        var sentence = "Applicants  in the county's \"enterprise zone\"\nget priority - see below.";

        var checked = check(reply(
                NO_AMOUNT,
                NO_AREAS,
                new Sectors(AiSaid.GIVEN, null, List.of(new SectorValue("construction", sentence)))));

        assertThat(checked.sectors().found())
                .containsExactly(found(
                        new Value.Text("construction"),
                        "Applicants in the county's \"enterprise zone\" get priority - see below."));
        assertThat(checked.notOnPage()).isZero();
    }

    @Test
    void wordsThatDifferInAnyOtherWayAreNotOnThePage() {
        var checked = check(reply(
                NO_AMOUNT,
                NO_AREAS,
                new Sectors(
                        AiSaid.GIVEN,
                        null,
                        List.of(new SectorValue("manufacturing", "It is for Manufacturers and construction firms.")))));

        assertThat(checked.sectors()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(checked.notOnPage()).isOne();
    }

    @Test
    void sentenceThatCouldBeMostOfThePageIsNotTakenAsTheWordsForValue() {
        String line = "Manufacturers can apply. ".repeat(21).strip();
        assertThat(line.length()).isGreaterThan(AiReplyCheck.LONGEST_SENTENCE);

        var checked = AiReplyCheck.check(
                new AiReply(
                        AiPageKind.ONE_SCHEME,
                        null,
                        NO_AMOUNT,
                        NO_AREAS,
                        new Sectors(AiSaid.GIVEN, null, List.of(new SectorValue("manufacturing", line)))),
                line,
                ADDRESS,
                FETCHED_AT,
                SECTORS);

        assertThat(checked.sectors()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(checked.notOnPage()).isOne();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "none", textBlock = """
                    5000    | 50000 | Grants of £5,000 to £25,000 are available.
                    500     | 25000 | Grants of £5,000 to £25,000 are available.
                    none    | 30000 | The fund is worth £3 million in total.
                    25000   | 5000  | Grants of £5,000 to £25,000 are available.
                    -5000   | 25000 | Grants of £5,000 to £25,000 are available.
                    none    | none  | Grants of £5,000 to £25,000 are available.
                    """)
    void amountWhoseFiguresAreNotInItsSentenceGivesTheSentenceWithNoFigure(
            @Nullable Long min, @Nullable Long max, String sentence) {
        var checked = check(reply(new Amount(AiSaid.GIVEN, min, max, sentence), NO_AREAS, NO_SECTORS));

        assertThat(checked.amount().said()).isEqualTo(AiSaid.GIVEN);
        assertThat(checked.amount().found()).containsExactly(found(null, sentence));
        assertThat(checked.notOnPage()).isZero();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "none", textBlock = """
                    none    | 25000   | Grants of £5,000 to £25,000 are available.
                    5000    | none    | Grants of £5,000 to £25,000 are available.
                    none    | 3000000 | The fund is worth £3 million in total.
                    """)
    void amountNeedsOnlyTheFiguresItGives(@Nullable Long min, @Nullable Long max, String sentence) {
        var checked = check(reply(new Amount(AiSaid.GIVEN, min, max, sentence), NO_AREAS, NO_SECTORS));

        assertThat(checked.amount().found()).containsExactly(found(new Value.Amount(min, max), sentence));
    }

    @Test
    void amountHasNoNoLimit() {
        var checked = check(reply(
                new Amount(AiSaid.NO_LIMIT, null, null, "Open to businesses anywhere in the UK."),
                NO_AREAS,
                NO_SECTORS));

        assertThat(checked.amount()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(checked.notOnPage()).isZero();
    }

    @Test
    void placeMustBeNamedInItsSentence() {
        var checked = check(reply(
                NO_AMOUNT,
                new Areas(
                        AiSaid.GIVEN,
                        null,
                        List.of(
                                new Place("Cardiff", "Businesses must be based in Swansea or Neath Port Talbot."),
                                new Place("swansea", "Businesses must be based in Swansea or Neath Port Talbot."))),
                NO_SECTORS));

        assertThat(checked.areas().found())
                .containsExactly(
                        found(new Value.Text("swansea"), "Businesses must be based in Swansea or Neath Port Talbot."));
        assertThat(checked.notOnPage()).isOne();
    }

    // Part of a word or of a number can say something else, so it is not the page's words.
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Grants of £5                             | 5
                    Grants of £5,000 to £25                  | 25
                    The fund is worth £3                     | 3
                    rants of £5,000 to £25,000 are available. | 25000
                    Grants of £5,000 to £25,000 are avail    | 25000
                    000 to £25,000 are available.            | 25000
                    ,000 to £25,000 are available.           | 25000
                    Grants of £5,                            | 5
                    Grants of £5,000 to £25,                 | 25
                    Grants of £                              | 5
                    """)
    void sentenceThatStartsOrEndsPartOfTheWayThroughWordOrNumberIsNotOnThePage(String sentence, long max) {
        var checked = check(reply(new Amount(AiSaid.GIVEN, null, max, sentence), NO_AREAS, NO_SECTORS));

        assertThat(checked.amount()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(checked.notOnPage()).isOne();
    }

    // The comma or the point within a number is part of it, and one that ends a sentence is not.
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Grants of £1.             | 1 | false
                    It costs £4.              | 4 | false
                    apply. Loans of £2,       | 2 | false
                    Loans of £2,000.          | 2000 | true
                    It costs £4.50 to apply.  | 2000 | true
                    """)
    void numberIsNotCutAtItsCommaOrPoint(String sentence, long figure, boolean onPage) {
        var checked = AiReplyCheck.check(
                reply(new Amount(AiSaid.GIVEN, null, figure, sentence), NO_AREAS, NO_SECTORS),
                "Growth Grant\nGrants of £1.5 million are available. It costs £4.50 to apply. Loans of £2,000.",
                ADDRESS,
                FETCHED_AT,
                SECTORS);

        assertThat(checked.amount().found()).hasSize(onPage ? 1 : 0);
        assertThat(checked.notOnPage()).isEqualTo(onPage ? 0 : 1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Grants of £5,000 to £25,000            | 25000
                    £5,000 to £25,000 are available        | 5000
                    The fund is worth £3 million           | 3000000
                    worth £3 million in total.             | 3000000
                    """)
    void sentenceCanBePartOfLineIfItIsWholeWords(String sentence, long max) {
        var checked = check(reply(new Amount(AiSaid.GIVEN, null, max, sentence), NO_AREAS, NO_SECTORS));

        assertThat(checked.amount().found()).containsExactly(found(new Value.Amount(null, max), sentence));
        assertThat(checked.notOnPage()).isZero();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    .
                    ' , '
                    £
                    ’
                    """)
    void punctuationAloneIsNotSentence(String sentence) {
        var checked = check(reply(
                NO_AMOUNT,
                new Areas(AiSaid.NO_LIMIT, sentence, List.of()),
                new Sectors(AiSaid.GIVEN, null, List.of(new SectorValue("manufacturing", sentence)))));

        assertThat(checked.areas()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(checked.sectors()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(checked.notOnPage()).isEqualTo(2);
    }

    // Each is the name of a local authority, and is part of another place's name or of an ordinary word.
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Bury   | Open to firms in Shrewsbury, Yorkshire and Rotherham.
                    York   | Open to firms in Shrewsbury, Yorkshire and Rotherham.
                    Rother | Open to firms in Shrewsbury, Yorkshire and Rotherham.
                    Hart   | See the chart for the areas covered.
                    """)
    void placeMustBeNamedInItsSentenceAsWholeWords(String place, String sentence) {
        var checked = AiReplyCheck.check(
                reply(NO_AMOUNT, new Areas(AiSaid.GIVEN, null, List.of(new Place(place, sentence))), NO_SECTORS),
                "Growth Grant\n" + sentence,
                ADDRESS,
                FETCHED_AT,
                SECTORS);

        assertThat(checked.areas()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(checked.notOnPage()).isOne();
    }

    @Test
    void placeIsNamedWhereItsNameIsFollowedByPunctuation() {
        var sentence = "Open to firms in York, Bury's town centre and (Rother).";

        var checked = AiReplyCheck.check(
                reply(
                        NO_AMOUNT,
                        new Areas(
                                AiSaid.GIVEN,
                                null,
                                List.of(
                                        new Place("York", sentence),
                                        new Place("Bury", sentence),
                                        new Place("Rother", sentence))),
                        NO_SECTORS),
                "Growth Grant\n" + sentence,
                ADDRESS,
                FETCHED_AT,
                SECTORS);

        assertThat(checked.areas().found())
                .extracting(Found::value)
                .containsExactly(new Value.Text("York"), new Value.Text("Bury"), new Value.Text("Rother"));
        assertThat(checked.notOnPage()).isZero();
    }

    @Test
    void placeOrSectorGivenAgainWithWordsThatStandIsNotLostToAnEarlierOneThatDidNot() {
        var sentence = "Businesses must be based in Swansea or Neath Port Talbot.";
        var sectorSentence = "It is for manufacturers and construction firms.";

        var checked = check(reply(
                NO_AMOUNT,
                new Areas(
                        AiSaid.GIVEN,
                        null,
                        List.of(new Place("Swansea", "Swansea firms only."), new Place("Swansea", sentence))),
                new Sectors(
                        AiSaid.GIVEN,
                        null,
                        List.of(
                                new SectorValue("construction", "Builders can apply."),
                                new SectorValue("construction", sectorSentence),
                                new SectorValue("construction", sectorSentence)))));

        assertThat(checked.areas().found()).containsExactly(found(new Value.Text("Swansea"), sentence));
        assertThat(checked.sectors().found()).containsExactly(found(new Value.Text("construction"), sectorSentence));
        assertThat(checked.notOnPage()).isEqualTo(2);
    }

    @Test
    void placeGivenTwiceOrWithNoNameIsTakenOnce() {
        var sentence = "Businesses must be based in Swansea or Neath Port Talbot.";

        var checked = check(reply(
                NO_AMOUNT,
                new Areas(
                        AiSaid.GIVEN,
                        null,
                        List.of(
                                new Place("Swansea", sentence),
                                new Place("SWANSEA", sentence),
                                new Place(" ", sentence),
                                new Place(null, sentence))),
                NO_SECTORS));

        assertThat(checked.areas().found()).containsExactly(found(new Value.Text("Swansea"), sentence));
        assertThat(checked.notOnPage()).isZero();
    }

    @Test
    void sectorNotOnTheListIsLeftOutAndCounted() {
        var sentence = "It is for manufacturers and construction firms.";

        var checked = check(reply(
                NO_AMOUNT,
                NO_AREAS,
                new Sectors(
                        AiSaid.GIVEN,
                        null,
                        List.of(
                                new SectorValue("making-things", sentence),
                                new SectorValue("Manufacturing", sentence),
                                new SectorValue(null, sentence),
                                new SectorValue("construction", sentence),
                                new SectorValue("construction", sentence)))));

        assertThat(checked.sectors().found()).containsExactly(found(new Value.Text("construction"), sentence));
        assertThat(checked.notOnList()).isEqualTo(3);
        assertThat(checked.notOnPage()).isZero();
    }

    @Test
    void noLimitStandsOnlyWithTheSentenceThatSaysSo() {
        var checked = check(reply(
                NO_AMOUNT,
                new Areas(AiSaid.NO_LIMIT, "Open to businesses anywhere in the UK.", List.of()),
                new Sectors(AiSaid.NO_LIMIT, "Open to businesses in any sector.", List.of())));
        var notThere = check(reply(
                NO_AMOUNT,
                new Areas(AiSaid.NO_LIMIT, "Available across the whole of the UK.", List.of()),
                new Sectors(AiSaid.NO_LIMIT, null, List.of())));

        assertThat(checked.areas())
                .isEqualTo(
                        new AiSuggestions.Item(AiSaid.NO_LIMIT, "Open to businesses anywhere in the UK.", List.of()));
        assertThat(checked.sectors())
                .isEqualTo(new AiSuggestions.Item(AiSaid.NO_LIMIT, "Open to businesses in any sector.", List.of()));
        assertThat(checked.notOnPage()).isZero();
        // No limit and not said are never the same, so one that does not stand is not said.
        assertThat(notThere.areas()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(notThere.sectors()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(notThere.notOnPage()).isEqualTo(2);
    }

    @Test
    void noLimitGivesNoValuesEvenIfTheReplyHasSome() {
        var checked = check(reply(
                NO_AMOUNT,
                new Areas(
                        AiSaid.NO_LIMIT,
                        "Open to businesses anywhere in the UK.",
                        List.of(new Place("Swansea", "Businesses must be based in Swansea or Neath Port Talbot."))),
                NO_SECTORS));

        assertThat(checked.areas().found()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = AiPageKind.class,
            names = {"SEVERAL_SCHEMES", "NOT_FUNDING"})
    void pageThatIsNotAboutOneSchemeGivesNoValues(AiPageKind kind) {
        var checked = check(new AiReply(
                kind,
                "Growth Grant",
                new Amount(AiSaid.GIVEN, 5000L, 25000L, "Grants of £5,000 to £25,000 are available."),
                new Areas(AiSaid.NO_LIMIT, "Open to businesses anywhere in the UK.", List.of()),
                new Sectors(
                        AiSaid.GIVEN,
                        null,
                        List.of(new SectorValue("manufacturing", "It is for manufacturers and construction firms.")))));

        assertThat(checked.pageKind()).isEqualTo(kind);
        assertThat(checked.pageKindWords()).isEqualTo("Growth Grant");
        assertThat(checked.amount()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(checked.areas()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(checked.sectors()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(checked.notOnPage()).isZero();
    }

    @Test
    void wordsForTheKindOfPageAreKeptOnlyIfTheyAreOnThePage() {
        var notThere =
                check(new AiReply(AiPageKind.SEVERAL_SCHEMES, "A list of our grants", NO_AMOUNT, NO_AREAS, NO_SECTORS));
        var none = check(new AiReply(AiPageKind.ONE_SCHEME, null, NO_AMOUNT, NO_AREAS, NO_SECTORS));
        var blank = check(new AiReply(AiPageKind.ONE_SCHEME, "  ", NO_AMOUNT, NO_AREAS, NO_SECTORS));

        assertThat(notThere.pageKind()).isEqualTo(AiPageKind.SEVERAL_SCHEMES);
        assertThat(notThere.pageKindWords()).isNull();
        assertThat(notThere.notOnPage()).isOne();
        assertThat(none.pageKindWords()).isNull();
        assertThat(none.notOnPage()).isZero();
        assertThat(blank.pageKindWords()).isNull();
        assertThat(blank.notOnPage()).isZero();
    }

    @Test
    void noMoreOfListThanTheLimitIsLookedAt() {
        var sentence = "Businesses must be based in Swansea or Neath Port Talbot.";
        var places = IntStream.rangeClosed(1, AiReplyCheck.MOST_VALUES)
                .mapToObj(number -> new Place("Place " + number, sentence))
                .collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
        places.add(new Place("Swansea", sentence));

        var checked = check(reply(NO_AMOUNT, new Areas(AiSaid.GIVEN, null, places), NO_SECTORS));

        // None of the first are named in the sentence, and the one that is comes after the limit.
        assertThat(checked.areas()).isEqualTo(AiSuggestions.Item.NOT_SAID);
        assertThat(checked.notOnPage()).isEqualTo(AiReplyCheck.MOST_VALUES);
    }

    private static AiSuggestions check(AiReply reply) {
        return AiReplyCheck.check(reply, PAGE, ADDRESS, FETCHED_AT, SECTORS);
    }

    private static AiReply reply(Amount amount, Areas areas, Sectors sectors) {
        return new AiReply(AiPageKind.ONE_SCHEME, "Growth Grant", amount, areas, sectors);
    }

    private static Found found(@Nullable Value value, String sentence) {
        return new Found(value, List.of(new Evidence(ADDRESS, sentence, Evidence.ReadBy.AI, FETCHED_AT)));
    }
}
