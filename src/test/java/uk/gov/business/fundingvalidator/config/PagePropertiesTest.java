package uk.gov.business.fundingvalidator.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Period;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class PagePropertiesTest {

    private static final Period USUAL = Period.ofDays(90);

    @ParameterizedTest
    @ValueSource(strings = {"https://www.example.org/contact", "funding.team@example.org", ""})
    void contactIsWebAddressOrEmailAddressOrNotSet(String contact) {
        assertThat(new PageProperties(" " + contact + " ", USUAL, USUAL).contact())
                .isEqualTo(contact);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"http://www.example.org", "the funding team", "a@example.org\r\nX-Other: 1", "a@example.org)"})
    void contactThatIsNeitherStopsTheValidatorStarting(String contact) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new PageProperties(contact, USUAL, USUAL))
                .withMessageContaining("SITE_CONTACT");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"P0D", "P-90D"})
    void timeThatIsMissingOrTooShortStopsTheValidatorStarting(@Nullable String keptFor) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new PageProperties("", keptFor == null ? null : Period.parse(keptFor), USUAL))
                .withMessage("PAGE_COPIES_KEPT_FOR must be a day or more, for example P90D for 90 days");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new PageProperties("", USUAL, keptFor == null ? null : Period.parse(keptFor)))
                .withMessage("DRAFT_PAGE_COPIES_KEPT_FOR must be a day or more, for example P30D for 30 days");
    }

    @Test
    void timeCanBeGivenInDaysOrMonths() {
        assertThat(new PageProperties("", Period.ofDays(1), USUAL).copiesKeptFor())
                .isEqualTo(Period.ofDays(1));
        assertThat(new PageProperties("", USUAL, Period.ofMonths(3)).draftCopiesKeptFor())
                .isEqualTo(Period.ofMonths(3));
    }
}
