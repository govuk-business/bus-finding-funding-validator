package uk.gov.business.fundingvalidator.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Period;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class DraftPropertiesTest {

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"P0D", "P-30D"})
    void timeThatIsMissingOrTooShortStopsTheValidatorStarting(@Nullable String keptFor) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new DraftProperties(keptFor == null ? null : Period.parse(keptFor)))
                .withMessage("DRAFT_TEXT_KEPT_FOR must be a day or more, for example P30D for 30 days");
    }

    @Test
    void timeCanBeGivenInDaysOrMonths() {
        assertThat(new DraftProperties(Period.ofDays(1)).textKeptFor()).isEqualTo(Period.ofDays(1));
        assertThat(new DraftProperties(Period.ofMonths(1)).textKeptFor()).isEqualTo(Period.ofMonths(1));
    }
}
