package uk.gov.business.fundingvalidator.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Every person here is made up. */
class PersonNamesTest {

    // It must work as well for one person's name as for another's.
    @ParameterizedTest
    @ValueSource(
            strings = {
                "Jane Smith",
                "Oluwaseun Adebayo",
                "Priya Raghunathan",
                "Siân Llewellyn-Jones",
                "Seán Ó Briain",
                "Li Wei",
                "Fatima al Zahra",
                "Ludwig van der Berg",
                "J. R. Okafor",
                "Zoë O’Neill",
                "Muhammad Iqbal Khan",
                "María José García López",
                "JANE SMITH",
                "Mairéad NicDhòmhnaill",
                "Fatima al-Zahra",
                "Ahmed el-Sayed",
                "Ngozi Al-Amin"
            })
    void nameIsRemovedWhereTheTextShowsItIsPersons(String name) {
        for (String text : List.of(
                "Key contact: %s",
                "Contact name %s",
                "Contact: %s, Grants Manager",
                "Programme manager: %s",
                "For help, email %s on [email address removed].",
                "Call %s, Senior Grants Officer, on [telephone number removed]",
                "%s (Head of Lending) - [email address removed]",
                "[telephone number removed] (%s)",
                "Speak to Dr %s about it",
                "%s Grants Manager [email address removed]",
                "%s Business Adviser, [telephone number removed]",
                "Key contact: %s. Funding closes on Friday")) {
            String removed = PersonNames.remove(text.formatted(name));
            assertThat(removed).contains("[name removed]").doesNotContain(name);
            assertThat(removed.replace("Dr ", "").replace("[name removed]", "%s"))
                    .describedAs(text)
                    .isEqualTo(text.replace("Dr ", ""));
        }
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "Contact: Jane Smith and Tom Brown | Contact: [name removed] and [name removed]",
                "Email Jane Smith or Tom Brown at [email address removed] | Email [name removed] or [name removed] at [email address removed]",
                "Key contact: Jane | Key contact: [name removed]",
                "Ask Mrs Smith. Then apply | Ask [name removed]. Then apply",
                "Cllr Jane Smith opened it | [name removed] opened it",
                "Ask Dr. J. Smith. Grants are available | Ask [name removed]. Grants are available",
                "Contact. Mr Li Wei. Mrs Jane Smith. Apply | Contact. [name removed]. [name removed]. Apply",
                "Contact Jane Smith on [telephone number removed] | Contact [name removed] on [telephone number removed]"
            })
    void onlyTheNameIsRemoved(String text, String left) {
        assertThat(PersonNames.remove(text)).isEqualTo(left);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Contact: Business Gateway on [telephone number removed]",
                "Contact: Tees Valley Combined Authority, [email address removed]",
                "Contact the British Business Bank on [telephone number removed]",
                "The Sir John Fisher Foundation gives grants",
                "Contact: Sir John Fisher Foundation Office, [email address removed]",
                "Lady Allen Memorial Trust: [email address removed]",
                "Contact us: Monday to Friday, [telephone number removed]",
                "Email Us [email address removed]",
                "Who Can Apply: Small Businesses In England",
                "Growth Grant [telephone number removed]",
                "Contact: NHS England",
                "Don't Miss Out",
                "Grants Manager: Apply Online",
                "Contact Details: Opening Hours"
            })
    void organisationsHeadingsAndJobsAreKept(String text) {
        assertThat(PersonNames.remove(text)).isEqualTo(text);
    }

    // It cannot tell this from the name of a scheme, so it is left. The README says so.
    @Test
    void nameInOrdinarySentenceIsLeft() {
        assertThat(PersonNames.remove("Jane Smith used her loan to buy an oven"))
                .isEqualTo("Jane Smith used her loan to buy an oven");
    }

    @Test
    void textMadeToBeSlowIsNot() {
        int size = PageLimits.USUAL.bytes();
        for (String part : List.of(
                "A", "Aa ", "Aa-", "A.", "Mr ", "Jane Smith and ", "contact ", "Contact: Jo Hall, ", "A van der ")) {
            String text = part.repeat(size / part.length());
            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> PersonNames.remove(text), part);
        }
    }
}
