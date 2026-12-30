package uk.gov.business.fundingvalidator.reading;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import uk.gov.business.fundingvalidator.constants.DataItem;

@DisplayName("Telling whether a page has changed in a way that matters")
class PageComparisonTest {

    private static final String PAGE = """
            <html><head><title>Growth Grant</title></head><body>
            <header><a href="https://funding.example/">Example Council</a></header>
            <nav><ul><li>Home</li><li>Bins</li></ul></nav>
            <main><h1>Growth Grant</h1>
            <p>A grant to help a small business grow.</p>
            <h2>Closing date</h2><p>31 March 2027</p>
            <h2>Amount</h2><p>Up to £5,000</p>
            <h2>Who can apply</h2><ul><li>Businesses in Example</li><li>Fewer than 50 staff</li></ul>
            </main><footer>Copyright 2026</footer></body></html>""";

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            <li>Bins</li>              | <li>Bins and recycling</li>
            Copyright 2026             | Copyright 2027
            >Example Council</a>       | >Example Council</a> Christmas opening hours
            <h2>Amount</h2>            | <p><b>Amount</b></p>
            <p>Up to £5,000</p>        | <div><span>Up to</span> £5,000</div>
            A grant to help a small    | A grant to help<br>a small
            <main>                     | <main class="new">
            </main>                    | <p>Last updated: 28 December 2026 at 3:15pm</p></main>
            </main>                    | <p>Page last reviewed</p><p>2 days ago</p></main>
            </main>                    | <p>TrustScore: 4.8 &#124; 1,207 Reviews</p></main>
            """)
    void menusFootersLayoutAndDatesOfUpdatesAreNoChange(String was, String is) {
        assertThat(PAGE).contains(was);

        assertThat(compare(PAGE, PAGE.replace(was, is)).hasChanged()).isFalse();
        assertThat(compare(PAGE.replace(was, is), PAGE).hasChanged()).isFalse();
    }

    @Test
    void differentClosingDateIsChangeWithTheLinesThatDiffer() {
        var comparison = compare(PAGE, PAGE.replace("31 March 2027", "30 April 2027"));

        assertThat(comparison.hasChanged()).isTrue();
        assertThat(comparison.items()).containsExactly(DataItem.CLOSES_ON);
        assertThat(comparison.removed()).containsExactly("31 March 2027");
        assertThat(comparison.added()).containsExactly("30 April 2027");
    }

    @Test
    void differentAmountIsChangeWithTheLinesThatDiffer() {
        var comparison = compare(PAGE, PAGE.replace("£5,000", "£10,000"));

        assertThat(comparison.items()).containsExactly(DataItem.AMOUNT);
        assertThat(comparison.removed()).containsExactly("Up to £5,000");
        assertThat(comparison.added()).containsExactly("Up to £10,000");
    }

    @Test
    void eligibilityStatementThatIsAddedOrTakenAwayIsChange() {
        var comparison = compare(PAGE, PAGE.replace("<li>Fewer than 50 staff</li>", "<li>Trading for a year</li>"));

        assertThat(comparison.removed()).containsExactly("Fewer than 50 staff");
        assertThat(comparison.added()).containsExactly("Trading for a year");
        assertThat(compare(PAGE, PAGE.replace("<li>Fewer than 50 staff</li>", ""))
                        .removed())
                .containsExactly("Fewer than 50 staff");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "<p>Last updated: 28 December 2026. This scheme is now closed.</p>",
                "<p>This scheme has closed.</p>",
                "<p>Last updated</p><p>Applications have closed</p>",
                "<p>31 December 2026</p>",
                "<header><h2>Now closed</h2></header>",
                "<header><p>Now closed</p></header>"
            })
    void anythingElseThatIsAddedIsChange(String added) {
        assertThat(compare(PAGE, PAGE.replace("</main>", added + "</main>")).hasChanged())
                .isTrue();
    }

    @Test
    void headerThatHasTheNameOfThePageIsPartOfIt() {
        String page = PAGE.replace("<main><h1>Growth Grant</h1>", "<header><h1>Growth Grant</h1></header><main>");

        assertThat(compare(page, page.replace("<h1>Growth Grant</h1>", "<h1>Growth Grant</h1><p>Now closed</p>"))
                        .added())
                .containsExactly("Now closed");
    }

    @Test
    void headerOfPartOfPageWithNoMainTagIsPartOfIt() {
        String page = "<div><h1>Fund</h1><section><header><p>%s</p></header></section></div>";

        assertThat(compare(page.formatted("Now open"), page.formatted("Now closed"))
                        .added())
                .containsExactly("Now closed");
    }

    @Test
    void dateInTheRowBelowLastUpdatedIsNotWhenItWasUpdated() {
        String page = """
                <main><h1>Fund</h1><table><tr><th>Closing date</th><th>Amount</th><th>Last updated</th></tr>
                <tr><td>%s</td><td>£5,000</td><td>24 December 2026</td></tr></table></main>""";

        assertThat(compare(page.formatted("31 March 2027"), page.formatted("30 April 2027"))
                        .added())
                .containsExactly("30 April 2027");
    }

    @Test
    void numbersInCellsAreNotRunTogether() {
        String page = "<main><h1>Fund</h1><table><tr><td>%s</td><td>%s</td></tr></table></main>";

        assertThat(compare(page.formatted("1", "50"), page.formatted("15", "0")).hasChanged())
                .isTrue();
    }

    @Test
    void valueThatOnlyTheDataForMachinesHasCanComeOrGo() {
        String data = "<script type=\"application/ld+json\">"
                + "{\"@type\": \"Grant\", \"amount\": {\"currency\": \"GBP\", \"maxValue\": 7000}}</script></main>";
        String page = PAGE.replace("<h2>Amount</h2><p>Up to £5,000</p>", "");

        assertThat(compare(page, page.replace("</main>", data)).items()).containsExactly(DataItem.AMOUNT);
        assertThat(compare(page.replace("</main>", data), page).items()).containsExactly(DataItem.AMOUNT);
    }

    // The page is the same, but the day it closes has passed since the time before.
    @Test
    void grantThatClosesBetweenTwoReadingsIsChange() {
        String page = """
                <main><h1>Made-up Fund</h1></main><script id="__NEXT_DATA__" type="application/json">
                {"props": {"pageProps": {"grantDetail": {"fields": {"grantName": "Made-up Fund",
                "grantApplicationOpenDate": "2026-11-02T00:01", "grantApplicationCloseDate": "2026-12-24T00:00"}}}}}
                </script>""";
        String address = "https://www.find-government-grants.service.gov.uk/grants/made-up-fund-1";

        var comparison = PageComparison.between(
                new PageComparison.Copy(page, address, Instant.parse("2026-12-21T10:00:00Z")),
                new PageComparison.Copy(page, address, Instant.parse("2026-12-28T10:00:00Z")));

        assertThat(comparison.items()).containsExactly(DataItem.STATUS);
        assertThat(comparison.removed()).singleElement().asString().contains("close date: 2026-12-24");
    }

    // Every line is still there, but the page now says something else.
    @Test
    void linesThatChangePlacesAreChange() {
        String page = "<main><h1>Funds</h1><h2>Grants</h2><p>£5,000</p><h2>Loans</h2><p>£9,000</p></main>";
        String swapped = "<main><h1>Funds</h1><h2>Grants</h2><p>£9,000</p><h2>Loans</h2><p>£5,000</p></main>";

        assertThat(compare(page, swapped).hasChanged()).isTrue();
    }

    @Test
    void differentValueThatTheWordsDoNotShowIsChange() {
        String data = """
                <script type="application/ld+json">{"@type": "Grant", "name": "Growth Grant",
                "amount": {"currency": "GBP", "maxValue": %d}}</script></main>""";
        String page = PAGE.replace("<h2>Amount</h2><p>Up to £5,000</p>", "");

        var comparison =
                compare(page.replace("</main>", data.formatted(5000)), page.replace("</main>", data.formatted(7000)));

        assertThat(comparison.items()).containsExactly(DataItem.AMOUNT);
        assertThat(comparison.removed()).singleElement().asString().contains("5000");
        assertThat(comparison.added()).singleElement().asString().contains("7000");
    }

    @Test
    void pageWithVeryManyLinesIsStillCompared() {
        var one = new StringBuilder("<main>");
        var other = new StringBuilder("<main>");
        for (int i = 0; i < 5_000; i++) {
            one.append("<p>One ").append(i).append("</p>");
            other.append("<p>Other ").append(i).append("</p>");
        }

        var comparison = compare(one.toString(), other.toString());

        assertThat(comparison.removed()).hasSize(5_000);
        assertThat(comparison.added()).hasSize(5_000);
    }

    @Test
    void smallChangeAtEachEndOfVeryLongPageIsStillFound() {
        var page = new StringBuilder("<main><p>First</p>");
        for (int i = 0; i < 3_000; i++) {
            page.append("<p>Line ").append(i).append("</p>");
        }
        page.append("<p>Last</p>");

        var comparison = compare(
                page.toString(), page.toString().replace("First", "New first").replace("Last", "New last"));

        assertThat(comparison.removed()).containsExactly("First", "Last");
        assertThat(comparison.added()).containsExactly("New first", "New last");
    }

    private static PageComparison compare(String before, String now) {
        return PageComparison.between(copy(before, "2026-12-21T10:00:00Z"), copy(now, "2026-12-28T10:00:00Z"));
    }

    private static PageComparison.Copy copy(String markup, String time) {
        return new PageComparison.Copy(markup, "https://funding.example/grant", Instant.parse(time));
    }
}
