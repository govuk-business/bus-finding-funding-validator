package uk.gov.business.fundingvalidator.reading;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import uk.gov.business.fundingvalidator.reading.Phrases.End;

class AmountsTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    £5,000 to £25,000                     | 5000   | 25000
                    £25,001 to £250,000                   | 25001  | 250000
                    £5000-£25000                          | 5000   | 25000
                    Between £5,000 and £25,000            | 5000   | 25000
                    Grants of £5k-£15k.                   | 5000   | 15000
                    Loans from £250,000 to £1 million     | 250000 | 1000000
                    £20,000 to £4 million                 | 20000  | 4000000
                    £1m – £1.5m                           | 1000000 | 1500000
                    Up to £10,000                         |        | 10000
                    Grants of up to £2.5 million          |        | 2500000
                    A maximum of £500                     |        | 500
                    From £500                             | 500    |
                    At least £1,000                       | 1000   |
                    """)
    void amountIsRead(String words, @Nullable Long min, @Nullable Long max) {
        assertThat(Amounts.read(words, End.EITHER)).contains(new Value.Amount(min, max));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "It varies",
                "£5,000",
                "40% of costs",
                "Up to 50% of £10,000",
                "Up to £500 per week",
                "Up to £10,000 or £20,000",
                "£1 to £5 million",
                "£5,000 and £25,000",
                "Grants of £5,000 and £25,000",
                "£25,000 to £5,000",
                "£100,000 to £5000,000",
                "Up to £99.50",
                "$5,000 to $10,000",
                "Up to £999999999999999999",
            })
    void anythingElseIsNot(String words) {
        assertThat(Amounts.read(words, End.EITHER)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    MIN | £500        | 500 |
                    MIN | From £500   | 500 |
                    MAX | £500        |     | 500
                    MAX | Up to £500  |     | 500
                    """)
    void labelCanSayWhichEndItIs(End end, String words, @Nullable Long min, @Nullable Long max) {
        assertThat(Amounts.read(words, end)).contains(new Value.Amount(min, max));
    }

    @ParameterizedTest
    @CsvSource({"MIN, Up to £500", "MAX, From £500", "MAX, £500 to £900"})
    void amountThatDoesNotFitItsLabelIsNotRead(End end, String words) {
        assertThat(Amounts.read(words, end)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Grants of £5,000 to £25,000 are available.      | 5000, 25000
                    Between £5,000 and £25,000                      | 5000, 25000
                    Up to 50% of costs, to a maximum of £10,000.    | 10000
                    Loans of £25k, or £1.5m for larger firms        | 25000, 1500000
                    The fund is worth £3 million in total.          | 3000000
                    From £1 to £5 million                           | 1, 5000000, 1000000
                    £500-900 a month                                | 500, 900
                    It costs £4.50 to apply, and pays £2,000.       | 2000
                    Awards of £5000,000 or £1.555                   | ''
                    Half of the 200 firms got 5,000 pounds          | ''
                    Grants of £5,000 to 25,000                      | 5000, 25000
                    Between £500 and 900                            | 500, 900
                    From £1 to 5 million                            | 1, 5000000, 1000000
                    Awards of £500 and £900                         | 500, 900
                    Between £1 and £5 million                       | 1, 5000000, 1000000
                    """)
    void everyAmountInPoundsThatWordsGiveIsFound(String words, String pounds) {
        var expected = pounds.isEmpty()
                ? List.<Long>of()
                : Arrays.stream(pounds.split(", ")).map(Long::valueOf).toList();

        assertThat(Amounts.poundsIn(words)).containsExactlyElementsOf(expected);
    }

    // A number with no pound sign is an amount only as the other end of a range, and a scale is not carried back to an
    // amount that is surely in pounds.
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Grants of £500,000 to £2 million                | 500000, 2000000
                    Grants of £10,000 to £100k                      | 10000, 100000
                    Grants of £10,000 and 50% match funding         | 10000
                    Grants of £10,000 - 50% of project costs        | 10000
                    Grants of £10,000 to 50 % of the cost           | 10000
                    Grants of £5,000 and 12 hours of advice         | 5000
                    Loans of £25,000 to 500 businesses              | 25000
                    Grants of £25,000 to 2027                       | 25000
                    £3 million and 40 new jobs                      | 3000000
                    Grants of £500 to £2 million                    | 500, 2000000
                    Grants of £500 to £10k                          | 500, 10000
                    Grants of £250 to 50k                           | 250, 50000
                    Awards of £1 and £5 million                     | 1, 5000000
                    """)
    void numberThatMayNotBePoundsIsNotTakenAsAnAmount(String words, String pounds) {
        var expected = Arrays.stream(pounds.split(", ")).map(Long::valueOf).toList();

        assertThat(Amounts.poundsIn(words)).containsExactlyElementsOf(expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    ',000 are available' | true
                    '.50 to apply'       | true
                    ' million'           | true
                    ' m'                 | true
                    'k'                  | true
                    ' bn in total'       | true
                    ' minimum'           | false
                    ' are available'     | false
                    '. Apply now'        | false
                    ', and more'         | false
                    ''                   | false
                    """)
    void whatFollowsNumberCanBePartOfIt(String after, boolean carriesOn) {
        assertThat(Amounts.carriesOn(after)).isEqualTo(carriesOn);
    }
}
