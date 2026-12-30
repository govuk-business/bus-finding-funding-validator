package uk.gov.business.fundingvalidator.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Period;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PublishedPagesPropertiesTest {

    @Test
    void pagesAreReadEverySoManyDaysOrMonthsOrNotAtAll() {
        assertThat(new PublishedPagesProperties(null).readEvery()).isNull();
        assertThat(new PublishedPagesProperties(Period.ofDays(1)).readEvery()).isEqualTo(Period.ofDays(1));
        assertThat(new PublishedPagesProperties(Period.ofMonths(1)).readEvery()).isEqualTo(Period.ofMonths(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"P0D", "P-7D"})
    void timeThatIsTooShortStopsTheValidatorStarting(String every) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new PublishedPagesProperties(Period.parse(every)))
                .withMessageContaining("PUBLISHED_PAGES_READ_EVERY");
    }
}
