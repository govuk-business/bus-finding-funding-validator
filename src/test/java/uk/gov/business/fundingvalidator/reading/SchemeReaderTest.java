package uk.gov.business.fundingvalidator.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static uk.gov.business.fundingvalidator.constants.DataItem.AMOUNT;
import static uk.gov.business.fundingvalidator.constants.DataItem.AREAS;
import static uk.gov.business.fundingvalidator.constants.DataItem.BUSINESS_STAGES;
import static uk.gov.business.fundingvalidator.constants.DataItem.CLOSES_ON;
import static uk.gov.business.fundingvalidator.constants.DataItem.ELIGIBILITY;
import static uk.gov.business.fundingvalidator.constants.DataItem.FEES;
import static uk.gov.business.fundingvalidator.constants.DataItem.INTEREST_RATE;
import static uk.gov.business.fundingvalidator.constants.DataItem.LEGAL_STRUCTURES;
import static uk.gov.business.fundingvalidator.constants.DataItem.NAME;
import static uk.gov.business.fundingvalidator.constants.DataItem.PROVIDER;
import static uk.gov.business.fundingvalidator.constants.DataItem.PURPOSES;
import static uk.gov.business.fundingvalidator.constants.DataItem.SECTORS;
import static uk.gov.business.fundingvalidator.constants.DataItem.SPEND_TYPES;
import static uk.gov.business.fundingvalidator.constants.DataItem.STATUS;
import static uk.gov.business.fundingvalidator.constants.DataItem.SUMMARY;
import static uk.gov.business.fundingvalidator.constants.DataItem.WHO_CAN_APPLY;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import uk.gov.business.fundingvalidator.constants.DataItem;
import uk.gov.business.fundingvalidator.constants.Mark;
import uk.gov.business.fundingvalidator.page.Copies;

class SchemeReaderTest {

    private static final String ADDRESS = "https://funding.example/grants/one";
    private static final Instant FETCHED_AT = Instant.parse("2026-12-21T10:00:00Z");
    private static final Value FEBRUARY = new Value.Day(LocalDate.of(2027, 2, 1));

    @Nested
    class LabelledValues {

        @ParameterizedTest
        @ValueSource(
                strings = {
                    "<p>Closing date: 1 February 2027</p>",
                    "<p><strong>Closing date:</strong> 1 February 2027</p>",
                    "<p><strong>Closing date</strong> 1 February 2027</p>",
                    "<p>Closing date – 1 February 2027</p>",
                    "<p><strong>Closing date</strong><br>1 February 2027</p>",
                    "<p>Closing date:</p><p>1 February 2027</p>",
                    "<h2>Closing date</h2><p>1 February 2027</p><h2>Fees</h2><p>None</p>",
                    "<h2>Closing date</h2><p><strong>1 February 2027</strong></p>",
                    "<p>Closing date:</p><p><strong>1 February 2027</strong></p>",
                    "<p>Closing date: 1 February 2027<br>Opens: 1 January 2027</p>",
                    "<p>Closing date:<br>1 February 2027<br>Grant amount:<br>Up to £500</p>",
                    "<p><b>Closing date</b></p><p>1 February 2027</p><p><b>How to apply</b></p><p>Online</p>",
                    "<ul><li>Closing date: 1 February 2027</li><li>For small businesses</li></ul>",
                    "<p>Closing date:</p><ul><li>1 February 2027</li></ul><p>We help all year.</p>",
                    "<details><summary>Closing date</summary><p>1 February 2027</p></details><p>About us</p>",
                    "<h3>1. Closing date:</h3><p>1 February 2027</p><h3>Fees</h3>",
                    "<div>Closing date</div><div>1 February 2027</div>",
                    "<div><span>Closing date</span> <span>1 February 2027</span></div>",
                    "<dl><dt>Opens</dt><dd>1 January 2027</dd><dt>Closing date</dt><dd>1 February 2027</dd></dl>"
                            + "<p>Next round: 1 March 2028</p>",
                    "<table><tr><th>Closing date</th><td>1 February 2027</td></tr><tr><td>Opens</td><td>1 May 2026</td></tr></table>",
                    "<table><tr><td>Closing date</td><td>1 February 2027</td></tr></table>",
                    "<p>Closing date: <del>1 January 2027</del> 1 February 2027</p>",
                    "<del><p>Closing date: 1 January 2027</p></del><p>Closing date: 1 February 2027</p>",
                    "<table><tr><td><p>Closing date:</p><p>1 February 2027</p></td><td>Apply</td><td>Now</td></tr></table>",
                    "<p>Closing date: <time datetime=\"2027-02-01T17:00:00Z\">1 February</time></p>",
                })
        void labelIsReadHoweverItIsLaidOut(String html) {
            assertClear(read(html), CLOSES_ON, FEBRUARY);
        }

        @Test
        void everyValueHasItsEvidence() {
            var found =
                    read("<p>Closing date: 1 February 2027</p>").item(CLOSES_ON).found();

            assertThat(found)
                    .containsExactly(new ItemReading.Found(
                            FEBRUARY,
                            List.of(new Evidence(
                                    ADDRESS, "Closing date: 1 February 2027", Evidence.ReadBy.CODE, FETCHED_AT))));
        }

        @Test
        void eachKindOfValueIsRead() {
            var reading = read("""
                    <dl><dt>Delivered by</dt><dd>Example Council</dd>
                    <dt>How much you can get</dt><dd>£5,000 to £25,000</dd>
                    <dt>Interest rate</dt><dd>6% a year</dd>
                    <dt>Status</dt><dd>Open</dd>
                    <dt>Areas covered</dt><dd>North East</dd>
                    <dt>Who can apply</dt><dd>Small businesses in the North East</dd></dl>""");

            assertClear(reading, PROVIDER, new Value.Text("Example Council"));
            assertClear(reading, AMOUNT, new Value.Amount(5_000L, 25_000L));
            assertClear(reading, INTEREST_RATE, new Value.Text("6% a year"));
            assertClear(reading, STATUS, new Value.Text("Open"));
            assertClear(reading, AREAS, new Value.Text("North East"));
            assertClear(reading, WHO_CAN_APPLY, new Value.Text("Small businesses in the North East"));
        }

        @Test
        void leastAndMostAreOneAmount() {
            var reading = read("<p>Minimum award: £500</p><p>Maximum award: £10,000</p>");

            assertClear(reading, AMOUNT, new Value.Amount(500L, 10_000L));
            assertThat(texts(reading, AMOUNT)).containsExactly("Minimum award: £500", "Maximum award: £10,000");
        }

        @Test
        void sameValueTwiceIsOneValueWithBothPiecesOfEvidence() {
            var reading = read("<p>Closing date: 1 February 2027</p><p>Deadline: 01/02/2027</p>");

            assertClear(reading, CLOSES_ON, FEBRUARY);
            assertThat(texts(reading, CLOSES_ON))
                    .containsExactly("Closing date: 1 February 2027", "Deadline: 01/02/2027");
        }
    }

    @Nested
    class UnclearValues {

        @Test
        void differentValuesAreBothKept() {
            var reading = read("<p>Grant amount: up to £5,000</p><p>Grant size: up to £10,000</p>");

            assertUnclear(reading, AMOUNT, new Value.Amount(null, 5_000L), new Value.Amount(null, 10_000L));
            assertThat(texts(reading, AMOUNT))
                    .containsExactly("Grant amount: up to £5,000", "Grant size: up to £10,000");
        }

        @ParameterizedTest
        @ValueSource(
                strings = {
                    "<p>Closing date: ongoing</p>",
                    "<p>Closing date: 1 February</p>",
                    "<p>Closing date: 1 February 2027 for the first round</p>",
                    "<h2>Closing date</h2><p>1 February 2027</p><p>Round two closes on 1 May 2027</p>",
                    "<h2>Closing date</h2><p>1 February 2027</p><p><b>Round 2 closes on 1 May 2027</b></p>",
                    "<h2>Closing date</h2><h3>Round 1</h3><p>1 February 2027</p>",
                    "<p><b>Closing date</b></p><p>1 February 2027</p><p><b>Round 2 closes on 1 May 2027</b></p>",
                    "<p>Closing date:<br>1 February 2027<br>Round 2: 1 May 2027</p>",
                    "<p>Closing date: 1 February 2027<br>Next round: 1 May 2027</p>",
                    "<p>Closing date:</p><ul><li>1 February 2027</li><li>1 May 2027</li></ul>",
                    "<p>Closing date:</p><ul><li><p>1 February 2027</p></li><li><p>1 May 2027</p></li></ul>",
                    "<p>Closing date: 1 February 2027<br>or 5:00pm on 1 May 2027 in Kent</p>",
                    "<p>Closing date: <time datetime=\"2027-02-01/2027-05-01\">1 February</time></p>",
                    "<h2>Closing date</h2><p>Stage one:</p><p>1 February 2027</p>",
                    // The site marks up the date the page was written.
                    "<p>Closing date: <time datetime=\"2026-05-06\">1 February</time></p>",
                })
        void wordsAreKeptWhereTheValueIsNotCertain(String html) {
            var reading = read(html);

            assertUnclear(reading, CLOSES_ON, (Value) null);
            assertThat(texts(reading, CLOSES_ON).getFirst()).startsWith("Closing date");
        }

        @ParameterizedTest
        @CsvSource({
            "INTEREST_RATE, Interest rate, 6% a year, 12% a year",
            "REPAYMENT_TERM, Repayment term, 3 years, 10 years",
            "DECISION_TIME, Decision time, 5 working days, 30 working days",
            "FEES, Fees, 2%, 5%",
        })
        void valuesThatDifferOnlyInNumberAreDifferent(DataItem item, String label, String one, String other) {
            assertUnclear(
                    read("<p>" + label + ": " + one + "</p><p>" + label + ": " + other + "</p>"),
                    item,
                    new Value.Text(one),
                    new Value.Text(other));
        }

        @Test
        void topRowOfTableIsNotLabelAndValue() {
            String rows = "<tr><td>Provider</td><td>Notes</td></tr></thead><tr><td>One</td><td>Two</td></tr></table>";

            assertThat(read("<table><thead>" + rows).item(PROVIDER).mark()).isEqualTo(Mark.PAGE_DOES_NOT_SAY);
        }

        @Test
        void shortWordsDoNotSettleWhoCanApplyIfThePageSaysMore() {
            assertUnclear(
                    read("<p>Who can apply: Small businesses</p><h2>Eligibility</h2><p>You must trade in Kent.</p>"),
                    WHO_CAN_APPLY,
                    new Value.Text("Small businesses"));
        }

        @Test
        void lineAfterAnAmountCouldChangeIt() {
            assertUnclear(
                    read("<p>Grant amount: Up to £500<br>Please note: per employee</p>"),
                    AMOUNT,
                    new Value.Amount(null, 500L));
            assertUnclear(read("<p>Grant amount:<br>Up to £500<br>per week</p>"), AMOUNT, new Value.Amount(null, 500L));
        }

        @Test
        void sentenceThatEndsWithNameOfCompanyIsNotItsName() {
            assertUnclear(read("<p>Provider: This is run by Example Ltd.</p>"), PROVIDER, (Value) null);
        }

        @Test
        void valueThatTheWordsAroundItCouldChangeIsKeptButUnclear() {
            assertUnclear(
                    read("<h2>Closing date</h2><p>1 February 2027</p><p>You can apply late if you are in Kent.</p>"),
                    CLOSES_ON,
                    FEBRUARY);
            assertUnclear(
                    read("<table><tr><td>Provider</td><td>Notes</td></tr><tr><td>One</td><td>Two</td></tr></table>"),
                    PROVIDER,
                    new Value.Text("Notes"));
            assertUnclear(read("<p><b>Fees</b> may apply</p>"), FEES, new Value.Text("may apply"));
        }

        @Test
        void amountThatCouldBeTheWholeFundIsUnclear() {
            assertUnclear(
                    read("<p>Funding available: up to £2 million</p>"), AMOUNT, new Value.Amount(null, 2_000_000L));
        }

        @Test
        void betterLabelIsUsedInPlaceOfOneThatIsOftenSomethingElse() {
            assertClear(
                    read("<p>Funding available: up to £2 million</p><p>Grant amount: up to £5,000</p>"),
                    AMOUNT,
                    new Value.Amount(null, 5_000L));
        }

        @Test
        void personalDetailIsNotPickedOut() {
            var reading = read("<h2>Organiser</h2><p>Sam Okafor, sam@funding.example, 01632 960123</p>"
                    + "<p>Contact: Mei Chen</p>");

            assertUnclear(reading, PROVIDER, (Value) null);
            assertThat(reading.toString()).doesNotContain("Okafor", "sam@", "960123", "Chen");
        }

        @Test
        void sentenceAboutTheProviderIsNotItsName() {
            assertUnclear(
                    read("<h2>Organiser</h2><p>Delivered by One and funded by Another.</p>"), PROVIDER, (Value) null);
            assertClear(
                    read("<p>Provider: Example Finance Ltd.</p>"), PROVIDER, new Value.Text("Example Finance Ltd."));
        }

        @Test
        void howToGetInTouchDoesNotHideTheProvider() {
            assertClear(
                    read("<h2>Organiser</h2><p>Example Council</p><p>Email: grants@funding.example</p>"),
                    PROVIDER,
                    new Value.Text("Example Council"));
        }
    }

    @Nested
    class PagesThatDoNotSay {

        @ParameterizedTest
        @ValueSource(
                strings = {
                    "",
                    "<p>We help businesses to grow. Grants of up to £5,000 closed on 1 February 2027.</p>",
                    // Labels in a menu, at the top of a wide table, and as part of a sentence.
                    "<nav><p>Closing date: 1 February 2027</p></nav>",
                    "<table><tr><th>Fund</th><th>Closing date</th><th>Amount</th></tr>"
                            + "<tr><td>One</td><td>1 February 2027</td><td>£5,000</td></tr></table>",
                    "<p><a href=\"/x\">Deadline</a> dates are on our news page</p>",
                    "<div>Fees</div><div>Contact us</div>",
                    "<p><strong>Fee</strong>s are 5%</p>",
                    "<p>Closing date:</p>",
                    "<details><summary>Closing date</summary></details><p>1 February 2027</p>",
                    "<p>Closing date: <s>1 February 2027</s></p>",
                    "<table><tr><th>Status</th><th>Notes</th></tr><tr><td>Open</td><td>Two</td></tr></table>",
                    "<script type=\"application/ld+json\">{\"@type\": \"WebPage\", \"name\": \"Page\"}</script>",
                })
        void nothingIsGuessed(String html) {
            var reading = read(html);

            assertThat(reading.items()).containsOnlyKeys(DataItem.values());
            assertThat(reading.items()).allSatisfy((item, read) -> {
                assertThat(read.found()).isEmpty();
                assertThat(read.mark())
                        .isEqualTo(item.needsJudgement() ? Mark.FOR_PERSON_TO_DECIDE : Mark.PAGE_DOES_NOT_SAY);
            });
            assertThat(reading.parts()).isEmpty();
        }

        @ParameterizedTest
        @EnumSource(
                value = DataItem.class,
                names = {"SECTORS", "PURPOSES", "BUSINESS_STAGES", "LEGAL_STRUCTURES", "SPEND_TYPES", "ELIGIBILITY"})
        void whatNeedsJudgementIsNeverGivenValue(DataItem item) {
            var reading = read("<p>Sectors: manufacturing</p><p>Purpose: equipment</p><p>Business stage: trading</p>"
                    + "<p>Legal structure: limited company</p><p>Spend type: capital</p><p>Eligibility: anyone</p>");

            assertThat(reading.item(item)).isEqualTo(new ItemReading(Mark.FOR_PERSON_TO_DECIDE, List.of()));
        }
    }

    @Nested
    class NameProviderAndSummary {

        @Test
        void nameIsTheMainHeading() {
            assertClear(
                    read("<title>Growth Grant | Example Council</title><h1>Growth Grant</h1>"),
                    NAME,
                    new Value.Text("Growth Grant"));
        }

        @Test
        void nameIsTheTitleWhereThereIsNoHeading() {
            assertClear(read("<title>Growth Grant</title>"), NAME, new Value.Text("Growth Grant"));
            assertUnclear(
                    read("<title>Growth Grant - Example Council</title>"),
                    NAME,
                    new Value.Text("Growth Grant - Example Council"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"Who can apply", "Funding for you", "What you can use the grant for"})
        void headingThatIsNotTheNameIsUnclear(String heading) {
            String title = "Growth Grant | " + (heading.startsWith("Funding") ? "Example Council" : heading);

            assertUnclear(
                    read("<title>" + title + "</title><h1>" + heading + "</h1>"),
                    NAME,
                    new Value.Text(heading),
                    new Value.Text(title));
        }

        @Test
        void nameOfTheSiteIsNotTheNameOfTheScheme() {
            for (String title : List.of("Growth Grant | Example Council", "| Growth Grant")) {
                assertUnclear(
                        read("<title>" + title + "</title><h1>Example Council</h1><h2>Growth Grant</h2>"),
                        NAME,
                        new Value.Text("Example Council"),
                        new Value.Text(title));
            }
            assertUnclear(
                    read("<meta property=\"og:site_name\" content=\"Example Council\"><h1>Example Council</h1>"),
                    NAME,
                    new Value.Text("Example Council"));
        }

        @Test
        void summaryIsTheDescription() {
            assertClear(
                    read("<meta name=\"description\" content=\"A grant for growth.\">"),
                    SUMMARY,
                    new Value.Text("A grant for growth."));
            assertUnclear(
                    read("<meta property=\"og:description\" content=\"A grant for…\">"),
                    SUMMARY,
                    new Value.Text("A grant for…"));
        }

        @Test
        void nameOfTheSiteMayNotBeTheProvider() {
            String site = "<meta property=\"og:site_name\" content=\"Example Growth Hub\">";

            assertUnclear(read(site), PROVIDER, new Value.Text("Example Growth Hub"));
            assertClear(read(site + "<p>Provider: Example Bank</p>"), PROVIDER, new Value.Text("Example Bank"));
        }

        @Test
        void dataForMachinesIsRead() {
            var reading = read("""
                    <script type="application/ld+json">{"@context": "https://schema.org", "@graph": [
                    {"@type": "WebPage", "name": "Not this"},
                    {"@type": ["Thing", "https://schema.org/LoanOrCredit"], "name": "Growth Loan",
                     "description": "<p>A loan &amp; advice.</p>",
                     "provider": {"@type": "Organization", "name": "Example Bank"},
                     "amount": {"@type": "MonetaryAmount", "currency": "GBP", "minValue": 500, "maxValue": "25000"}}]}
                    </script><script type="application/ld+json">{not data</script>""");

            assertClear(reading, NAME, new Value.Text("Growth Loan"));
            assertClear(reading, SUMMARY, new Value.Text("A loan & advice."));
            assertClear(reading, PROVIDER, new Value.Text("Example Bank"));
            assertClear(reading, AMOUNT, new Value.Amount(500L, 25_000L));
        }

        @Test
        void largeAmountForMachinesIsRead() {
            assertClear(
                    read("<script type=\" application/ld+json\">{\"@type\": \"Grant\", \"amount\":"
                            + " {\"currency\": \"GBP\", \"maxValue\": 20000000.00}}</script>"),
                    AMOUNT,
                    new Value.Amount(null, 20_000_000L));
        }

        @ParameterizedTest
        @ValueSource(
                strings = {
                    "{\"minValue\": 500, \"maxValue\": 900}",
                    "{\"currency\": \"EUR\", \"maxValue\": 900}",
                    "{\"currency\": \"GBP\", \"value\": 900}",
                    "{\"currency\": \"GBP\", \"minValue\": 900, \"maxValue\": 500}",
                    "{\"currency\": \"GBP\", \"minValue\": 1, \"maxValue\": 1e999999999}",
                    "{\"currency\": \"GBP\", \"minValue\": 0, \"maxValue\": 0}",
                    "900",
                })
        void amountForMachinesThatIsNotCertainIsUnclear(String amount) {
            assertUnclear(
                    read("<script type=\"application/ld+json\">{\"@type\": \"Grant\", \"amount\": " + amount
                            + "}</script>"),
                    AMOUNT,
                    (Value) null);
        }
    }

    @Nested
    class PartsToRead {

        @Test
        void partIsKeptWithWhatItMayAnswer() {
            var reading = read("""
                    <h1>Growth Grant</h1><h2>Who can apply</h2><p>You must:</p>
                    <ul><li>be a small business</li><li>trade in Kent</li></ul>
                    <h3>Exclusions</h3><p>No charities.</p>
                    <h2>What you can use it for</h2><p>Equipment.</p><h2>How to apply</h2><p>Online.</p>""");

            assertThat(reading.parts())
                    .extracting(PagePart::heading)
                    .containsExactly("Who can apply", "Exclusions", "What you can use it for");
            var who = reading.parts().getFirst();
            assertThat(who.mayAnswer())
                    .containsExactlyInAnyOrder(WHO_CAN_APPLY, ELIGIBILITY, SECTORS, BUSINESS_STAGES, LEGAL_STRUCTURES);
            assertThat(who.evidence())
                    .isEqualTo(new Evidence(
                            ADDRESS,
                            "You must:\nbe a small business\ntrade in Kent\nExclusions\nNo charities.",
                            Evidence.ReadBy.CODE,
                            FETCHED_AT));
            assertThat(reading.parts().getLast().mayAnswer()).containsExactlyInAnyOrder(PURPOSES, SPEND_TYPES);
            // The page does say who can apply, but not in words that can be used as they are.
            assertThat(reading.item(WHO_CAN_APPLY).mark()).isEqualTo(Mark.FOR_PERSON_TO_DECIDE);
        }

        @ParameterizedTest
        @ValueSource(
                strings = {
                    "<p><strong>Eligibility</strong></p><p>Small businesses</p><p><strong>Apply</strong></p><p>Now</p>",
                    "<p>Eligibility: Small businesses</p><p>Now</p>",
                    "<p><strong>Eligibility: Small businesses</strong></p><p>Now</p>",
                    "<dl><dt>Eligibility</dt><dd>Small businesses</dd><dt>Apply</dt><dd>Now</dd></dl>",
                    "<table><tr><th>Eligibility</th><td>Small businesses</td></tr><tr><th>Apply</th><td>Now</td></tr></table>",
                    "<details><summary>Eligibility</summary><p>Small businesses</p></details><p>About us</p>",
                })
        void partIsFoundHoweverItIsLaidOut(String html) {
            assertThat(read(html).parts()).singleElement().satisfies(part -> {
                assertThat(part.heading()).isEqualTo("Eligibility");
                assertThat(part.evidence().text()).isEqualTo("Small businesses");
            });
        }

        @Test
        void headingCanBeAboutTwoThings() {
            var parts = read("<h2>Who can apply and what you can use it for</h2><p>Any.</p>"
                            + "<h2>Eligible costs</h2><p>Machines.</p>")
                    .parts();

            assertThat(parts.getFirst().mayAnswer()).contains(WHO_CAN_APPLY, ELIGIBILITY, PURPOSES, SPEND_TYPES);
            assertThat(parts.getLast().mayAnswer()).containsExactlyInAnyOrder(PURPOSES, SPEND_TYPES);
        }

        @Test
        void wholePageAboutWhoCanApplyIsPart() {
            assertThat(read("<h1>Who can apply?</h1><p>Anyone.</p>").parts())
                    .extracting(part -> part.evidence().text())
                    .containsExactly("Anyone.");
        }

        @Test
        void nameOfSchemeIsNotHeadingForPart() {
            assertThat(read("<h1>Creative Industries Fund</h1><p>About us.</p>").parts())
                    .isEmpty();
        }
    }

    @Test
    void sameCopyGivesTheSameResult() {
        String copy = Copies.of("""
                <title>Growth Grant</title><h1>Growth Grant</h1><p>Closing date: 1 February 2027</p>
                <p>Grant size: £5k</p><h2>Who can apply</h2><p>Anyone</p>""", ADDRESS);

        assertThat(SchemeReader.read(copy, ADDRESS, FETCHED_AT))
                .isEqualTo(SchemeReader.read(copy, ADDRESS, FETCHED_AT));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "<p>Closing date: 1 February 2027</p>",
                "<h2>Who can apply</h2>",
                "<b>Eligibility</b><br>",
                "<td>Amount</td>",
                "<dt>Amount<dd>£5<br>",
                "<div><b>Amount</b> ",
                "::::",
                "1 February ",
                "<h1>Growth</h1>",
                "£1 to ",
            })
    void hugePageIsNotSlow(String repeated) {
        String copy = "<title>Grant</title><table><tr>" + repeated.repeat(2_000_000 / repeated.length());

        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> SchemeReader.read(copy, ADDRESS, FETCHED_AT));
    }

    @Test
    void hugePageGivesNoMoreThanCanBeStored() {
        var many = new StringBuilder();
        for (int i = 0; i < 20_000; i++) {
            many.append("<p>Fees: ").append(i).append("%</p><h2>Who can apply</h2><p>Anyone</p>");
        }
        String nested = "<h1>Who can apply</h1><h2>Eligibility</h2><h3>Eligibility</h3><h4>Eligibility</h4>"
                + "<p>Words</p>".repeat(100_000);

        var reading = read(many.toString());
        assertThat(reading.item(FEES).found()).hasSize(10);
        assertThat(reading.parts()).hasSize(50);
        assertThat(read(nested).parts())
                .isNotEmpty()
                .allSatisfy(part -> assertThat(part.evidence().text())
                        .hasSizeLessThan(20_100)
                        .endsWith("…"));
    }

    @Test
    void hugeDataForMachinesDoesNotFillTheMemory() {
        int deep = 200;
        String data = "{\"@type\":\"Grant\",\"amount\":".repeat(deep) + "\"" + "x".repeat(2_500_000) + "\""
                + "}".repeat(deep);

        var reading = read("<script type=\"application/ld+json\">" + data + "</script>");

        assertThat(reading.item(AMOUNT).mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(texts(reading, AMOUNT)).allSatisfy(text -> assertThat(text).hasSizeLessThan(600));
    }

    private static SchemeReading read(String html) {
        return SchemeReader.read(Copies.of(html, ADDRESS), ADDRESS, FETCHED_AT);
    }

    private static List<String> texts(SchemeReading reading, DataItem item) {
        return reading.item(item).found().stream()
                .flatMap(found -> found.evidence().stream())
                .map(Evidence::text)
                .toList();
    }

    private static void assertClear(SchemeReading reading, DataItem item, Value value) {
        assertThat(reading.item(item).mark()).isEqualTo(Mark.CLEAR);
        assertThat(reading.item(item).found())
                .extracting(ItemReading.Found::value)
                .containsExactly(value);
    }

    private static void assertUnclear(SchemeReading reading, DataItem item, @Nullable Value... values) {
        assertThat(reading.item(item).mark()).isEqualTo(Mark.UNCLEAR);
        assertThat(reading.item(item).found())
                .extracting(ItemReading.Found::value)
                .isEqualTo(Arrays.asList(values));
    }
}
