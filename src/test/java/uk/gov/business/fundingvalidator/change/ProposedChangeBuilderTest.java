package uk.gov.business.fundingvalidator.change;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.constants.Mark;
import uk.gov.business.fundingvalidator.fundingdata.FundingData;
import uk.gov.business.fundingvalidator.fundingdata.PublishedScheme;
import uk.gov.business.fundingvalidator.fundingdata.StandInFundingData;
import uk.gov.business.fundingvalidator.reading.PageComparison;

class ProposedChangeBuilderTest {

    private static final FundingData DATA = StandInFundingData.real();
    private static final String PAGE = "https://funding.example/growth-grant";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final PublishedScheme SCHEME = StandInFundingData.with(
            StandInFundingData.scheme("growth", "Growth Grant", "Example Council", PAGE, "open"),
            "closesOn",
            "\"2027-03-31\"");

    @Test
    void valueThatChangedIsProposedWithWhatIsPublishedAndItsWords() {
        var content = build(SCHEME, "<p>Closing date: 31 March 2027</p>", "<p>Closing date: 30 April 2027</p>")
                .orElseThrow();

        assertThat(content.items()).containsOnlyKeys("closesOn");
        var closes = content.items().get("closesOn");
        assertThat(closes.published()).isEqualTo(JSON.readTree("\"2027-03-31\""));
        assertThat(closes.mark()).isEqualTo(Mark.CLEAR);
        assertThat(closes.values()).singleElement().satisfies(found -> {
            assertThat(found.value()).isEqualTo(JSON.readTree("\"2027-04-30\""));
            assertThat(found.evidence()).singleElement().satisfies(evidence -> {
                assertThat(evidence.text()).contains("30 April 2027");
                assertThat(evidence.address()).isEqualTo(PAGE);
            });
        });
        assertThat(content.linesRemoved()).containsExactly("Closing date: 31 March 2027");
        assertThat(content.linesAdded()).containsExactly("Closing date: 30 April 2027");
        assertThat(content.scheme()).isEqualTo(SCHEME.values());
    }

    @Test
    void wordsThatCodeDoesNotReadAreShownWithNoDataItem() {
        var content = build(SCHEME, "<p>Shops can apply.</p>", "<p>Shops and cafes can apply.</p>")
                .orElseThrow();

        assertThat(content.items()).isEmpty();
        assertThat(content.linesAdded()).containsExactly("Shops and cafes can apply.");
    }

    @Test
    void valueThatIsAlreadyPublishedIsNotProposed() {
        var content = build(SCHEME, "<p>Closing date: 28 February 2027</p>", "<p>Closing date: 31 March 2027</p>")
                .orElseThrow();

        assertThat(content.items()).isEmpty();
        assertThat(content.linesAdded()).containsExactly("Closing date: 31 March 2027");
    }

    @Test
    void differenceFromTheSchemeThatWasThereBeforeIsNotProposed() {
        // A person published another date than the page has.
        var content = build(
                        SCHEME,
                        "<p>Closing date: 1 May 2027</p><p>Shops can apply.</p>",
                        "<p>Closing date: 1 May 2027</p><p>Cafes can apply.</p>")
                .orElseThrow();

        assertThat(content.items()).isEmpty();
    }

    @Test
    void valueThatIsNoLongerOnThePageIsProposedWithNone() {
        var content = build(SCHEME, "<p>Closing date: 31 March 2027</p>", "<p>Apply at any time.</p>")
                .orElseThrow();

        var closes = content.items().get("closesOn");
        assertThat(closes.published()).isNotNull();
        assertThat(closes.values()).isEmpty();
        assertThat(closes.mark()).isEqualTo(Mark.PAGE_DOES_NOT_SAY);

        // Nothing is published for it, so there is nothing to propose.
        var none = StandInFundingData.scheme("growth", "Growth Grant", "Example Council", PAGE, "open");
        assertThat(build(none, "<p>Closing date: 31 March 2027</p>", "<p>Apply at any time.</p>"))
                .hasValueSatisfying(change -> assertThat(change.items()).doesNotContainKey("closesOn"));
    }

    @Test
    void detailsAreCheckedAgainstTheTypeThatIsPublishedAndNotWhatThePageSays() {
        var loan = StandInFundingData.with(SCHEME, "type", "\"loan\"");
        var grant = StandInFundingData.with(SCHEME, "type", "\"grant\"");
        String before = "<p>Interest rate: 5%</p>";
        String now = "<p>Interest rate: 6%</p>";

        assertThat(build(loan, before, now).orElseThrow().items().get("interestRate"))
                .satisfies(rate -> assertThat(rate.problems()).isEmpty());
        assertThat(build(grant, before, now).orElseThrow().items().get("interestRate"))
                .satisfies(rate -> assertThat(rate.problems()).isNotEmpty());
    }

    @Test
    void pageThatSaysTheSameGivesNoProposal() {
        assertThat(build(SCHEME, "<p>Shops can apply.</p>", "<nav>Menu</nav><p>Shops can apply.</p>"))
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "{\"min\": 1000, \"max\": 5000} | {\"max\": 5000.0, \"min\": 1000} | true",
                "{\"max\": 5000} | {\"min\": null, \"max\": 5000} | true",
                "{\"max\": 5000} | {\"max\": 6000} | false",
                "{\"max\": 5000} | {\"min\": 5000} | false",
                "[\"a\", \"b\"] | [\"b\", \"a\"] | true",
                "[\"a\"] | [\"a\", \"b\"] | false",
                "{} | null | true",
                "[] | null | true",
                "false | null | false",
                "true | \"true\" | false",
                "0 | 0.0 | true",
                "[null] | [] | true",
                "0 | null | false",
                "\"open\" | \"closed-cyclical\" | false"
            })
    void valuesAreTheSameIfTheyMeanTheSame(String one, String other, boolean same) {
        assertThat(ProposedChangeBuilder.isSame(JSON.readTree(one), JSON.readTree(other)))
                .isEqualTo(same);
        assertThat(ProposedChangeBuilder.isSame(JSON.readTree(other), JSON.readTree(one)))
                .isEqualTo(same);
    }

    private static Optional<ProposedChangeContent> build(PublishedScheme scheme, String before, String now) {
        return ProposedChangeBuilder.build(
                DATA, scheme, copy(before, "2026-12-21T10:00:00Z"), copy(now, "2026-12-28T10:00:00Z"));
    }

    private static PageComparison.Copy copy(String body, String fetchedAt) {
        return new PageComparison.Copy("<h1>Growth Grant</h1>" + body, PAGE, Instant.parse(fetchedAt));
    }
}
