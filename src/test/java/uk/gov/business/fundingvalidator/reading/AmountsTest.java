package uk.gov.business.fundingvalidator.reading;

import static org.assertj.core.api.Assertions.assertThat;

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
}
