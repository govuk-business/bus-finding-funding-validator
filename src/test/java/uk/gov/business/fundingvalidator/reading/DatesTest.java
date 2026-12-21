package uk.gov.business.fundingvalidator.reading;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DatesTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "1 February 2027",
                "1st February 2027",
                "1st of February, 2027",
                "Monday 1 February 2027",
                "Mon 1 Feb 2027.",
                "1 FEB. 2027",
                "February 1, 2027",
                "17:00pm February 1st 2027",
                "5pm on 1 February 2027",
                "11.59 pm on Monday, 1 February 2027",
                "1 February 2027 (12 noon)",
                "1 February 2027 at midnight GMT",
                "01/02/2027",
                "1/2/27",
                "01.02.2027",
                "2027-02-01",
            })
    void dateIsRead(String words) {
        assertThat(Dates.read(words)).contains(LocalDate.of(2027, 2, 1));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "Ongoing",
                "1 February",
                "February 2027",
                "31 February 2027",
                "02/13/2027",
                "1 January 2027 to 1 February 2027",
                "1 - 3 February 2027",
                "before 1 February 2027",
                "not before 1 February 2027",
                "Round 2: 1 February 2027",
                "1 February 2027 or when the money runs out",
                "1234 1 February 20271",
            })
    void anythingElseIsNot(String words) {
        assertThat(Dates.read(words)).isEmpty();
    }
}
