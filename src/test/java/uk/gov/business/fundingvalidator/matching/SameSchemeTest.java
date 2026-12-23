package uk.gov.business.fundingvalidator.matching;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import uk.gov.business.fundingvalidator.constants.MatchReason;
import uk.gov.business.fundingvalidator.matching.SameScheme.Listed;

// Names from the North East spike (FF-121), where the team's list, the sources and the published list were compared,
// and the cases it and TPX's prototype got wrong.
class SameSchemeTest {

    @Nested
    class Addresses {

        @Test
        void areComparedWithoutWwwFinalSlashFragmentOrHttp() {
            assertThat(SameScheme.addressKey("https://www.Example.org/Grants/Shop-Front/#top"))
                    .contains("example.org/grants/shop-front");
            assertThat(SameScheme.addressKey("http://example.org/grants/shop-front"))
                    .isEqualTo(SameScheme.addressKey("https://www.example.org/grants/shop-front/"));
        }

        @Test
        void keepTheQueryAsSomeSitesNameTheSchemeInIt() {
            assertThat(SameScheme.addressKey("https://example.org/grant?id=1"))
                    .isNotEqualTo(SameScheme.addressKey("https://example.org/grant?id=2"));
        }

        // TPX's prototype dropped the port, so a page on another port was taken for the same one.
        @Test
        void keepAPortThatIsNotTheUsualOne() {
            assertThat(SameScheme.addressKey("https://example.org:8443/grant"))
                    .isNotEqualTo(SameScheme.addressKey("https://example.org/grant"));
            assertThat(SameScheme.addressKey("https://example.org:443/grant"))
                    .isEqualTo(SameScheme.addressKey("https://example.org/grant"));
        }

        @Test
        void anEmptyQueryIsNoQuery() {
            assertThat(SameScheme.addressKey("https://example.org/grant?"))
                    .isEqualTo(SameScheme.addressKey("https://example.org/grant"));
        }

        @Test
        void homePagesAndOtherAddressesAreNotUsed() {
            assertThat(SameScheme.addressKey("https://www.example.org/")).isEmpty();
            assertThat(SameScheme.addressKey("https://www.example.org")).isEmpty();
            assertThat(SameScheme.addressKey("https://www.example.org/?back=/grants"))
                    .isEmpty();
            assertThat(SameScheme.addressKey("mailto:help@example.org")).isEmpty();
            assertThat(SameScheme.addressKey("ftp://example.org/grant")).isEmpty();
            assertThat(SameScheme.addressKey("not an address")).isEmpty();
            assertThat(SameScheme.addressKey("")).isEmpty();
        }

        // A home page is not a sign that two schemes are the same, but it can still be compared as a page.
        @Test
        void homePagesHaveAFormOfTheirOwnAsPages() {
            assertThat(SameScheme.pageKey("https://www.example.org/"))
                    .contains("example.org")
                    .isEqualTo(SameScheme.pageKey("http://example.org"));
            assertThat(SameScheme.pageKey("https://example.org/?id=1"))
                    .isEqualTo(SameScheme.pageKey("https://www.example.org?id=1"))
                    .isNotEqualTo(SameScheme.pageKey("https://example.org/"));
            assertThat(SameScheme.pageKey("https://example.org/grant/"))
                    .isEqualTo(SameScheme.addressKey("https://example.org/grant"));
            assertThat(SameScheme.pageKey("not an address")).isEmpty();
        }
    }

    @Nested
    class Names {

        @Test
        void thatTheSpikeFoundToBeTheSameScheme() {
            assertSimilar("Growth Guarantee Scheme (GGS)", "Growth Guarantee Scheme");
            assertSimilar("Finance Durham Fund", "Finance Durham");
            assertSimilar(
                    "Woodland Creation Planning Grant (WCPG)",
                    "Trees, woodlands and forestry - Woodland Creation Planning Grant");
            assertSimilar(
                    "Transferable AV Equipment for Rail Replacement Coaches",
                    "Transferable Audio-Visual Equipment on Rail Replacement Coaches");
            assertSimilar("Local Women, Local Enterprise", "Local Women Local Enterprise");
            assertSimilar("Enterprise Investment Scheme (EIS)", "EIS - Enterprise Investment Scheme");
            assertSimilar("North Tyneside Business Forum", "Business Forum - North Tyneside");
            assertSimilar("Gigabit Voucher Scheme", "Gigabit Broadband Voucher Scheme (GBVS) - UK");
            assertSimilar(
                    "North East Culture & Creative Investment Programme",
                    "North East Culture and Creative Investment - Loans");
            assertSimilar("Help to Grow: Management Essentials", "Help to Grow Management");
        }

        // The spike's rule missed these: one is published twice in the funding data API.
        @Test
        void thatDifferOnlyInAPlural() {
            assertSimilar("Start Up Loans", "Start Up Loan");
            assertSimilar("Knowledge Transfer Partnership", "Knowledge Transfer Partnerships (KTP)");
        }

        @Test
        void thatDifferInAPossessiveAPluralEndingInIesOrAYear() {
            assertSimilar("Founder's Fund", "Founders Fund");
            assertSimilar("Women’s Enterprise Grant", "Womens Enterprise Grant");
            assertSimilar("Creative Industries Fund", "Creative Industry Fund");
            assertSimilar("Growth Grant", "Growth Grant 2027");
            assertSimilar("Rural Business Grant", "Rural Business Grants 2026 to 2027");
        }

        // The same mistake as the spike's, in other parts of the country.
        @Test
        void thatShareOnlyAPartOfTheCountryAreNotTheSame() {
            assertNotSimilar("South West Commercial Property Investment Fund", "South West Property Fund");
            assertNotSimilar("North West Commercial Property Investment Fund", "North West Property Fund");
            assertNotSimilar("South West Elevate Fund", "The South West Fund");
            assertNotSimilar("Midlands Engine Investment Fund", "Midlands Property Fund");
            assertNotSimilar("South Wales Commercial Property Investment Fund", "South Wales Property Fund");
            assertThat(SameScheme.compare(
                            new Listed(List.of(), List.of("The Wales Fund"), List.of("One Body")),
                            new Listed(List.of(), List.of("The Wales Fund"), List.of("Another Body"))))
                    .isEmpty();
        }

        // The spike matched these on their shared generic words.
        @Test
        void thatShareMostlyGenericWordsAreNotTheSame() {
            assertNotSimilar("North East Commercial Property Investment Fund", "North East Property Fund");
            assertNotSimilar("North East Elevate Fund", "The North East Fund");
            assertNotSimilar("North East Business Grant", "North East Business Loans");
            assertNotSimilar("Sunderland Business Grant", "Sunderland Business Loan");
            assertNotSimilar("Shop Front Grant", "Energy Efficiency Grant");
            assertNotSimilar("Business Support Fund", "Business Support Fund");
        }

        @Test
        void theCloserNameScoresHigher() {
            assertThat(SameScheme.nameScore("ATI SME Programme", "ATI SME Programme"))
                    .isGreaterThan(SameScheme.nameScore("ATI SME Programme", "ATI SME Programme for Aerospace Firms"));
            assertThat(SameScheme.nameScore("Regional Growth Grant", "Regional Growth Grant"))
                    .isGreaterThan(SameScheme.nameScore("Regional Growth Grant", "North East Regional Growth Grant"));
        }

        private static void assertSimilar(String one, String other) {
            assertThat(SameScheme.nameScore(one, other)).as(one + " / " + other).isPositive();
            assertThat(SameScheme.nameScore(other, one)).as(other + " / " + one).isPositive();
        }

        private static void assertNotSimilar(String one, String other) {
            assertThat(SameScheme.nameScore(one, other)).as(one + " / " + other).isZero();
        }
    }

    @Nested
    class Providers {

        @Test
        void areTheSameWhenTheWordsOfOneAreAllInTheOther() {
            assertThat(SameScheme.sameProvider("Example Council", "Example City Council"))
                    .isTrue();
            assertThat(SameScheme.sameProvider("British Business Bank plc", "British Business Bank"))
                    .isTrue();
            assertThat(SameScheme.sameProvider("Innovate UK", "Innovate UK / UKRI"))
                    .isTrue();
        }

        @Test
        void areNotTheSameOtherwise() {
            assertThat(SameScheme.sameProvider("Gateshead Council", "Sunderland City Council"))
                    .isFalse();
            assertThat(SameScheme.sameProvider("Council", "Example Council")).isFalse();
            assertThat(SameScheme.sameProvider("", "")).isFalse();
        }
    }

    @Nested
    class Comparing {

        @Test
        void sameAddressComesFirstWhateverTheNames() {
            var draft = listed("https://example.org/grant", "Shop Front Grant", "Example Council");
            var other = listed("https://www.example.org/grant/", "Something Else", "Someone Else");

            assertThat(SameScheme.compare(draft, other)).contains(new SameScheme.Likeness(MatchReason.SAME_ADDRESS, 1));
        }

        @Test
        void similarNameFromTheSameProvider() {
            var draft = listed("https://example.org/grant", "Shop Front Grant (2027)", "Example Council");
            var other = listed("https://example.org/shop-front", "Shop Front Grant", "Example City Council");

            assertThat(SameScheme.compare(draft, other))
                    .map(SameScheme.Likeness::reason)
                    .contains(MatchReason.SAME_PROVIDER_AND_SIMILAR_NAME);
        }

        @Test
        void similarNameFromAnotherOrNoProvider() {
            var draft = listed("https://growthhub.example/grant", "Shop Front Grant", "Growth Hub");
            var other = listed("https://example.org/shop-front", "Shop Front Grant", "Example Council");

            assertThat(SameScheme.compare(draft, other))
                    .map(SameScheme.Likeness::reason)
                    .contains(MatchReason.SIMILAR_NAME);
            assertThat(SameScheme.compare(new Listed(List.of(), List.of("Shop Front Grant"), List.of()), other))
                    .map(SameScheme.Likeness::reason)
                    .contains(MatchReason.SIMILAR_NAME);
        }

        @Test
        void anyOfTheNamesOrAddressesADraftsPagesGive() {
            var draft = new Listed(
                    List.of("https://example.org/news", "https://example.org/grant"),
                    List.of("Latest news", "Shop Front Grant"),
                    List.of());

            assertThat(SameScheme.compare(draft, listed("https://example.org/grant", "Other", "Other")))
                    .map(SameScheme.Likeness::reason)
                    .contains(MatchReason.SAME_ADDRESS);
            assertThat(SameScheme.compare(draft, listed("https://example.org/other", "Shop Front Grant", "Other")))
                    .map(SameScheme.Likeness::reason)
                    .contains(MatchReason.SIMILAR_NAME);
        }

        // "The North East Fund" says nothing about which fund it is, except from its provider.
        @Test
        void nameOfOnlyGenericWordsIsTheSameOnlyFromTheSameProvider() {
            var draft = listed("https://example.org/fund", "The North East Fund", "Example Partnership Ltd");

            assertThat(SameScheme.compare(
                            draft, listed("https://other.example/fund", "North East Fund", "Example Partnership")))
                    .contains(new SameScheme.Likeness(MatchReason.SAME_PROVIDER_AND_SIMILAR_NAME, 1));
            assertThat(SameScheme.compare(
                            draft, listed("https://other.example/fund", "North East Fund", "Someone Else")))
                    .isEmpty();
            assertThat(SameScheme.compare(
                            draft,
                            listed("https://other.example/fund", "North East Business Fund", "Example Partnership")))
                    .isEmpty();
        }

        @Test
        void nothingAlike() {
            var draft = listed("https://example.org/grant", "Shop Front Grant", "Example Council");
            var other = listed("https://example.org/", "Energy Efficiency Grant", "Example Council");

            assertThat(SameScheme.compare(draft, other)).isEmpty();
        }

        private static Listed listed(String address, String name, String provider) {
            return new Listed(List.of(address), List.of(name), List.of(provider));
        }
    }
}
