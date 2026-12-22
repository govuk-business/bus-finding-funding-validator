package uk.gov.business.fundingvalidator.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static uk.gov.business.fundingvalidator.constants.DataItem.AMOUNT;
import static uk.gov.business.fundingvalidator.constants.DataItem.APPLICATION_URL;
import static uk.gov.business.fundingvalidator.constants.DataItem.AREAS;
import static uk.gov.business.fundingvalidator.constants.DataItem.BUSINESS_STAGES;
import static uk.gov.business.fundingvalidator.constants.DataItem.CLOSES_ON;
import static uk.gov.business.fundingvalidator.constants.DataItem.ELIGIBILITY;
import static uk.gov.business.fundingvalidator.constants.DataItem.LEGAL_STRUCTURES;
import static uk.gov.business.fundingvalidator.constants.DataItem.NAME;
import static uk.gov.business.fundingvalidator.constants.DataItem.PROVIDER;
import static uk.gov.business.fundingvalidator.constants.DataItem.SECTORS;
import static uk.gov.business.fundingvalidator.constants.DataItem.STATUS;
import static uk.gov.business.fundingvalidator.constants.DataItem.SUMMARY;
import static uk.gov.business.fundingvalidator.constants.DataItem.TYPE;
import static uk.gov.business.fundingvalidator.constants.DataItem.URL;
import static uk.gov.business.fundingvalidator.constants.DataItem.WHO_CAN_APPLY;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import uk.gov.business.fundingvalidator.constants.DataItem;
import uk.gov.business.fundingvalidator.constants.Mark;
import uk.gov.business.fundingvalidator.page.Copies;

// The pages are made up, in the shape each site used in December 2026. None is copied from a real page.
class SiteRulesTest {

    private static final Instant FETCHED_AT = Instant.parse("2026-12-21T10:00:00Z");

    @Nested
    class GovukFinderPage {

        private static final String ADDRESS = "https://www.gov.uk/business-finance-support/made-up-loan";
        private static final String PAGE = """
                <title>Made-up Loan - GOV.UK</title><h1>Made-up Loan</h1>
                <div class="gem-c-metadata"><dl class="gem-c-metadata__list">
                <dt class="gem-c-metadata__term">Type of support:</dt>
                <dd class="gem-c-metadata__definition"><a href="/x">Finance</a> and <a href="/x">Loan</a></dd>
                <dt class="gem-c-metadata__term">Industry:</dt>
                <dd class="gem-c-metadata__definition"><a href="/x">Construction</a> and <a href="/x">Education</a>
                <div class="gem-c-metadata__details-wrapper"><details class="govuk-details">
                <summary class="govuk-details__summary"><span>Show 2 more</span></summary>
                <div class="govuk-details__text"><a href="/x">Health</a> and <a href="/x">Mining</a></div></details></div></dd>
                <dt class="gem-c-metadata__term">Region:</dt>
                <dd class="gem-c-metadata__definition"><a href="/x">North East</a>
                <div class="gem-c-metadata__details-wrapper"><details class="govuk-details">
                <summary class="govuk-details__summary"><span>Show 1 more</span></summary>
                <div class="govuk-details__text"><a href="/x">North West</a></div></details></div></dd>
                <dt class="gem-c-metadata__term">Number of employees:</dt>
                <dd class="gem-c-metadata__definition"><a href="/x">0 to 9 employees</a></dd>
                <dt class="gem-c-metadata__term">From:</dt>
                <dd class="gem-c-metadata__definition"><a href="/x">Department for Made-up Things</a></dd>
                </dl></div>
                <h2 id="organiser">Organiser</h2><p>Made-up Bank runs the scheme for the department.</p>
                <a class="gem-c-button govuk-button govuk-button--start" href="https://bank.example/made-up-loan">
                <span>Find out more</span></a>
                <span class="gem-c-button__info-text">on the Made-up Bank website</span>""";

        @Test
        void tagsAreRead() {
            var reading = read(ADDRESS, PAGE);

            assertUnclear(reading, TYPE, text("Finance and Loan"));
            assertClear(reading, URL, text("https://bank.example/made-up-loan"));
            assertThat(evidence(reading, SECTORS))
                    .containsExactly("Industry: Construction and Education, Health and Mining");
            assertThat(evidence(reading, ELIGIBILITY)).containsExactly("Number of employees: 0 to 9 employees");
        }

        @Test
        void addressIsTidiedBeforeTheSiteIsChosen() {
            var reading = read("https://www.gov.uk/government/../business-finance-support/made-up-loan", PAGE);

            assertUnclear(reading, TYPE, text("Finance and Loan"));
        }

        @Test
        void areaAndProviderAreChecked() {
            var reading = read(ADDRESS, PAGE);

            // Its regions are sometimes wrong, and the provider comes from words about a link.
            // The general rules also read the list, but not the part behind "Show 1 more", so only the site's rule
            // gives it all.
            assertUnclear(reading, AREAS, text("North East, North West"), null);
            assertThat(reading.item(PROVIDER).mark()).isEqualTo(Mark.UNCLEAR);
            assertThat(reading.item(PROVIDER).found())
                    .extracting(ItemReading.Found::value)
                    .contains(text("Made-up Bank"));
            // The organisation that published the page is not the provider.
            assertThat(reading.toString()).doesNotContain("Department for Made-up Things");
        }
    }

    @Test
    void knownFaultIsUnclearWhicheverRuleReadsIt() {
        var finder = read(
                "https://www.gov.uk/business-finance-support/made-up-loan",
                "<h1>Made-up Loan</h1><p>Region: North East</p>");
        var hub = read(
                "https://growthhub.northeast-ca.gov.uk/resource/made-up-grant",
                "<h1>Made-up Grant</h1><p>Status: Open</p>");

        assertUnclear(finder, AREAS, text("North East"));
        assertUnclear(hub, STATUS, text("Open"));
    }

    @Test
    void placeholderOfOneSiteIsClearOnAnother() {
        var teesValley = read(
                "https://teesvalley-ca.gov.uk/business/business-support/made-up-fund/",
                "<h1>Made-up Fund</h1><p>Closing date: 31 March 2030</p>");
        var other = read(
                "https://www.example.gov.uk/made-up-fund", "<h1>Made-up Fund</h1><p>Closing date: 31 March 2030</p>");

        assertClear(teesValley, CLOSES_ON, new Value.Day(LocalDate.of(2030, 3, 31)));
        assertClear(other, CLOSES_ON, new Value.Day(LocalDate.of(2030, 3, 31)));
    }

    @Test
    void detailThatIsBlankIsNotAValue() {
        var hub = read(
                "https://growthhub.northeast-ca.gov.uk/resource/made-up-grant",
                "<h1>Made-up Grant</h1><p class=\"resource-view__detail-item\"><strong>Business stage:</strong>"
                        + "<span class=\"resource-view__detail-item-value\"> </span></p>");
        var teesValley = read(
                "https://teesvalley-ca.gov.uk/business/business-support/made-up-fund/",
                "<h1>Made-up Fund</h1><div class=\"business-support-details\"><ul>"
                        + "<li><strong>Location:</strong></li></ul></div>");

        assertThat(hub.item(BUSINESS_STAGES).found()).isEmpty();
        assertThat(teesValley.item(AREAS).mark()).isEqualTo(Mark.PAGE_DOES_NOT_SAY);
    }

    @Nested
    class FindAGrantPage {

        private static final String ADDRESS = "https://www.find-government-grants.service.gov.uk/grants/made-up-fund-1";

        private static String page(String fields) {
            return page(fields, "31 March 2027");
        }

        private static String page(String fields, String closes) {
            return "<title>Made-up Fund</title><h1>Made-up Fund</h1>"
                    + "<p>Closing date: " + closes + ", 11:59pm</p>"
                    + "<script id=\"__NEXT_DATA__\" type=\"application/json\">"
                    + "{\"props\": {\"pageProps\": {\"grantDetail\": {\"fields\": {" + fields + "}}}}}</script>";
        }

        private static final String GRANT = """
                "grantName": "Made-up Fund", "grantFunder": "Department for Made-up Things",
                "grantShortDescription": "Grants for made-up projects.",
                "grantLocation": ["North East England", "Midlands"],
                "grantApplicantType": ["Private Sector", "Non-profit"],
                "grantMinimumAward": 1500, "grantMaximumAward": 30500, "grantTotalAwardAmount": 900000,
                "grantApplicationOpenDate": "2026-11-02T00:01", "grantApplicationCloseDate": "2027-04-01T00:00",
                "grantWebpageUrl": "https://apply.example/made-up-fund\"""";

        @Test
        void grantIsReadFromThePageData() {
            var reading = read(ADDRESS, page(GRANT));

            assertClear(reading, NAME, text("Made-up Fund"));
            assertClear(reading, TYPE, text("grant"));
            assertClear(reading, PROVIDER, text("Department for Made-up Things"));
            assertClear(reading, SUMMARY, text("Grants for made-up projects."));
            assertClear(reading, AREAS, text("North East England, Midlands"));
            assertClear(reading, AMOUNT, new Value.Amount(1_500L, 30_500L));
            assertClear(reading, APPLICATION_URL, text("https://apply.example/made-up-fund"));
            assertClear(reading, STATUS, text("open"));
            assertThat(evidence(reading, LEGAL_STRUCTURES))
                    .containsExactly("Who can apply: Private Sector, Non-profit");
            assertThat(reading.item(LEGAL_STRUCTURES).mark()).isEqualTo(Mark.FOR_PERSON_TO_DECIDE);
        }

        @Test
        void closingDateIsTheOneThePageShows() {
            assertClear(read(ADDRESS, page(GRANT)), CLOSES_ON, new Value.Day(LocalDate.of(2027, 3, 31)));
        }

        @Test
        void closingDateGivenToGrantsOpenAllYearIsUnclear() {
            var reading = read(ADDRESS, page(GRANT.replace("2027-04-01T00:00", "2030-04-01T00:00"), "31 March 2030"));

            assertUnclear(reading, CLOSES_ON, new Value.Day(LocalDate.of(2030, 3, 31)));
            // The data agrees, so the grant is still open.
            assertClear(reading, STATUS, text("open"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"30 March 2030", "1 April 2030", "31 March 2029"})
        void closingDateNearThePlaceholderIsClear(String closes) {
            assertThat(read(ADDRESS, page(GRANT, closes)).item(CLOSES_ON).mark())
                    .isEqualTo(Mark.CLEAR);
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', textBlock = """
                        2027-01-05T00:00 | 2027-04-01T00:00 | pre-launch
                        2026-11-02T00:00 | 2026-12-01T00:00 |
                        """)
        void statusIsWorkedOutFromTheDates(String opens, String closes, @Nullable String status) {
            var reading = read(
                    ADDRESS,
                    page("\"grantApplicationOpenDate\": \"" + opens + "\", \"grantApplicationCloseDate\": \"" + closes
                            + "\""));

            if (status == null) {
                assertThat(reading.item(STATUS).found()).isEmpty();
            } else {
                assertClear(reading, STATUS, text(status));
            }
        }

        @Test
        void amountThatCannotBeReadIsKeptAsWords() {
            var reading = read(ADDRESS, page("\"grantMinimumAward\": 50000, \"grantMaximumAward\": 1500"));

            assertUnclear(reading, AMOUNT, (Value) null);
        }

        @Test
        void awardThatIsNotGivenIsLeftOut() {
            var mostOnly = read(ADDRESS, page("\"grantMinimumAward\": null, \"grantMaximumAward\": 30000"));
            var neither = read(ADDRESS, page("\"grantMinimumAward\": null, \"grantMaximumAward\": null"));

            assertClear(mostOnly, AMOUNT, new Value.Amount(null, 30_000L));
            assertThat(neither.item(AMOUNT).mark()).isEqualTo(Mark.PAGE_DOES_NOT_SAY);
        }

        @ParameterizedTest
        @CsvSource({"javascript:alert(1)", "https://t.me/made-up-person", "mailto:grants@example.org", "' '"})
        void linkThatIsNotToAWebPageIsNotKept(String link) {
            var reading = read(ADDRESS, page("\"grantWebpageUrl\": \"" + link + "\""));

            assertThat(reading.item(APPLICATION_URL).mark()).isEqualTo(Mark.PAGE_DOES_NOT_SAY);
            assertThat(reading.toString()).doesNotContain("made-up-person").doesNotContain("grants@");
        }

        @Test
        void dataInTheWrongShapeIsLeftOut() {
            var reading = read(
                    ADDRESS,
                    page("\"grantLocation\": {\"area\": \"North East England\"}, \"grantApplicantType\": [\"\", \" \"],"
                            + "\"grantApplicationOpenDate\": \"2027-04-01garbage\","
                            + "\"grantApplicationCloseDate\": \"2027-05-01T00:00\""));

            assertThat(reading.item(AREAS).mark()).isEqualTo(Mark.PAGE_DOES_NOT_SAY);
            assertThat(reading.item(LEGAL_STRUCTURES).found()).isEmpty();
            assertThat(reading.item(STATUS).found()).isEmpty();
        }

        @Test
        void grantThatOpensAfterItClosesHasNoStatus() {
            var reading = read(
                    ADDRESS,
                    page("\"grantApplicationOpenDate\": \"2028-01-01T00:00\", "
                            + "\"grantApplicationCloseDate\": \"2027-01-01T00:00\""));

            assertThat(reading.item(STATUS).found()).isEmpty();
        }

        @Test
        void pageWithoutItsDataIsReadByTheGeneralRules() {
            var reading = read(
                    ADDRESS, "<h1>Made-up Fund</h1><script id=\"__NEXT_DATA__\" type=\"application/json\">{x</script>");

            assertClear(reading, NAME, text("Made-up Fund"));
            assertThat(reading.item(TYPE).mark()).isEqualTo(Mark.PAGE_DOES_NOT_SAY);
        }
    }

    @Nested
    class NorthEastGrowthHubPage {

        private static final String ADDRESS = "https://growthhub.northeast-ca.gov.uk/resource/made-up-grant";
        private static final String PAGE = """
                <meta property="og:site_name" content="North East Growth Hub">
                <h1 class="resource-view__name">Made-up Grant</h1>
                <p>Provided by: <a href="https://council.example/">Made-up Council</a></p>
                <a class="button resource-view__open-status-chip" href="#r">Open</a>
                <h3>Scheme details</h3>
                <p class="resource-view__detail-item"><strong>Area:</strong>
                <span class="resource-view__detail-item-value">Gateshead, Sunderland</span></p>
                <p class="resource-view__detail-item"><strong>Business stage:</strong>
                <span class="resource-view__detail-item-value">Start-up, Trading business</span></p>
                <p class="resource-view__detail-item"><strong>Open to:</strong>
                <span class="resource-view__detail-item-value">Businesses in Gateshead</span></p>
                <p class="resource-view__detail-item"><strong>Categories:</strong>
                <span class="resource-view__detail-item-value">Finance &amp; funding, Grant</span></p>
                <p class="resource-view__detail-item"><strong>Contact email:</strong>
                <span class="resource-view__detail-item-value"><a href="mailto:s.okafor@council.example">s.okafor@council.example</a></span></p>
                <p class="resource-view__detail-item"><strong>Telephone:</strong>
                <span class="resource-view__detail-item-value">01234 567890</span></p>
                <p class="resource-view__detail-item"><strong>Key contact:</strong>
                <span class="resource-view__detail-item-value">Sam Okafor, Officer</span></p>
                <div class="key-info-panel"><h2>Key information</h2>
                <p><strong>Grant Size</strong>: £5,000 – £35,000</p><p><strong>Deadline</strong>: Rolling</p></div>""";

        @Test
        void detailsAreRead() {
            var reading = read(ADDRESS, PAGE);

            assertClear(reading, PROVIDER, text("Made-up Council"));
            assertClear(reading, AREAS, text("Gateshead, Sunderland"));
            assertClear(reading, WHO_CAN_APPLY, text("Businesses in Gateshead"));
            assertClear(reading, AMOUNT, new Value.Amount(5_000L, 35_000L));
            assertUnclear(reading, CLOSES_ON, (Value) null);
            assertThat(evidence(reading, BUSINESS_STAGES))
                    .containsExactly("Business stage: Start-up, Trading business");
            assertUnclear(reading, TYPE, text("Finance & funding, Grant"));
            assertThat(reading.toString())
                    .doesNotContain("Okafor")
                    .doesNotContain("okafor")
                    .doesNotContain("01234");
        }

        @Test
        void statusAndLinkAreChecked() {
            var reading = read(ADDRESS, PAGE);

            // Every scheme on the site says "Open", and the link is usually to the provider's home page.
            assertUnclear(reading, STATUS, text("Open"));
            assertUnclear(reading, URL, text("https://council.example/"));
        }
    }

    @Nested
    class TeesValleyPage {

        private static final String ADDRESS = "https://teesvalley-ca.gov.uk/business/business-support/made-up-fund/";
        private static final String PAGE = """
                <meta property="og:site_name" content="Business"><h1>Made-up Fund</h1>
                <div class="business-support-details"><h2>Support Details</h2><ul>
                <li><strong>Location:</strong> Darlington, Hartlepool</li>
                <li><strong>Business Stage:</strong> Start-Up, Social Enterprise</li>
                <li><strong>Sector:</strong> Retail , Tourism &amp; Leisure</li>
                <li><strong>Help Categories:</strong> Accessing Finance &amp; Funding</li></ul></div>
                <div class="intro-content"><p>Loans from £1,000.</p></div>
                <a href="https://fund.example/" class="button">Visit Website</a>
                <a href="https://fund.example/apply" class="button">Apply here <span>→</span></a>""";

        @Test
        void detailsAreRead() {
            var reading = read(ADDRESS, PAGE);

            assertClear(reading, AREAS, text("Darlington, Hartlepool"));
            assertClear(reading, APPLICATION_URL, text("https://fund.example/apply"));
            assertUnclear(reading, URL, text("https://fund.example/"));
            assertThat(evidence(reading, SECTORS)).containsExactly("Sector: Retail , Tourism & Leisure");
            assertThat(evidence(reading, BUSINESS_STAGES))
                    .containsExactly("Business Stage: Start-Up, Social Enterprise");
        }

        @Test
        void nameOfTheSiteIsNotTakenForTheProvider() {
            assertThat(read(ADDRESS, PAGE).item(PROVIDER).mark()).isEqualTo(Mark.PAGE_DOES_NOT_SAY);
        }
    }

    @ParameterizedTest
    @CsvSource({
        "https://www.gov.uk/business-finance-support",
        "https://www.gov.uk/business-finance-support/",
        "https://www.gov.uk/business-finance-support/made-up-loan/../../government/made-up",
        "https://growthhub.northeast-ca.gov.uk/resource/",
        "https://www.gov.uk/government/publications/made-up",
        "https://gov.uk.example/business-finance-support/made-up",
        "https://www.find-government-grants.service.gov.uk/grants",
        "https://teesvalley-ca.gov.uk/business/business-support/",
        "https://funding.example/resource/made-up",
    })
    void pageThatIsNotOneOfTheSitesSchemePagesIsReadByTheGeneralRules(String address) {
        String page = "<meta property=\"og:site_name\" content=\"Example Hub\"><dl class=\"gem-c-metadata__list\">"
                + "<dt>Industry:</dt><dd>Construction</dd></dl>";

        var reading = read(address, page);

        assertThat(reading.item(SECTORS)).isEqualTo(new ItemReading(Mark.FOR_PERSON_TO_DECIDE, List.of()));
        assertUnclear(reading, PROVIDER, text("Example Hub"));
    }

    private static SchemeReading read(String address, String html) {
        return SchemeReader.read(Copies.of(html, address), address, FETCHED_AT);
    }

    private static Value text(String words) {
        return new Value.Text(words);
    }

    private static List<String> evidence(SchemeReading reading, DataItem item) {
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
                .containsExactly(values);
    }
}
