package uk.gov.business.fundingvalidator.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Every person, address and number here is made up. The numbers are ones Ofcom keeps for use in drama. */
class ContactDetailsTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "sam.jones@funding.example", "Sam.O'Neil+grants@funding.example.org", "grants_team@a-b.example",
                "sam.jones [at] funding.example", "sam.jones(at)funding(dot)example", "zoë@funding.example"
            })
    void emailAddressIsRemoved(String email) {
        assertThat(ContactDetails.remove("Write to " + email + ", or call in"))
                .isEqualTo("Write to [email address removed], or call in");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "01632 960123",
                "01632960123",
                "(01632) 960 123",
                "01632-960-123",
                "01632.960.123",
                "020 7946 0123",
                "07700 900123",
                "07700\u00a0900\u00a0123",
                "07700\u2011900\u2011123",
                "0800 123 456",
                "0300 123 1234",
                "+44 1632 960123",
                "+44 (0)1632 960123",
                "+441632960123",
                "0044 1632 960123",
                "+353 1 234 5678",
                "+1 (202) 555-0123"
            })
    void telephoneNumberIsRemoved(String number) {
        assertThat(ContactDetails.remove("Call " + number + " from 9am"))
                .isEqualTo("Call [telephone number removed] from 9am");
        assertThat(ContactDetails.remove("Tel:" + number)).isEqualTo("Tel:[telephone number removed]");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Grants of £10,000 to £1,250,000",
                "Loans from 25000 to 2000000 pounds, over 1 to 5 years",
                "Closes on 01/02/2027 at 12:00, and opens 01-02-2027 10:30 or 01.02.2027 10.30",
                "Closes 2027-02-01T09:00:00",
                "A rate of 0.0123456789 or 1,012,345,678.90",
                "Up to 50% of costs, for 10 to 249 staff, in 2026 2027 2028",
                "Company number 12345678 and charity 1234567",
                "Follow us @funding, or see example.org/grants"
            })
    void amountsDatesAndOtherNumbersAreKept(String text) {
        assertThat(ContactDetails.remove(text)).isEqualTo(text);
    }

    @Test
    void everyDetailInTheTextIsRemoved() {
        assertThat(ContactDetails.remove("a@b.example or 01632 960123, c@d.example 01632 960124"))
                .isEqualTo("[email address removed] or [telephone number removed], [email address removed]"
                        + " [telephone number removed]");
    }

    // A page can be made to be slow to search. Each of these is as large as a page can be.
    @Test
    void textMadeToBeSlowIsNot() {
        int size = PageLimits.USUAL.bytes();
        for (String part : List.of("a", "0", "01", "0 ", "+1 ", "a.", "a@", "a@b.", "a(at)", "-.")) {
            String text = part.repeat(size / part.length());
            assertTimeoutPreemptively(Duration.ofSeconds(30), () -> ContactDetails.remove(text), part);
        }
    }
}
