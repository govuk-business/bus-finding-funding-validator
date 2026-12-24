package uk.gov.business.fundingvalidator.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import uk.gov.business.fundingvalidator.aireading.MadeUpAiReader;
import uk.gov.business.fundingvalidator.aireading.SwitchedOffAiReader;

class AiReaderPropertiesTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "none", textBlock = """
                    none      | off
                    ''        | off
                    '  '      | off
                    off       | off
                    OFF       | off
                    made-up   | made-up
                    ' Made-Up'| made-up
                    """)
    void readerIsSwitchedOffUnlessSettingSaysOtherwise(@Nullable String setting, String kind) {
        assertThat(new AiReaderProperties(setting).kind()).isEqualTo(kind);
    }

    @ParameterizedTest
    @ValueSource(strings = {"on", "true", "madeup", "model"})
    void validatorDoesNotStartWithSettingItDoesNotKnow(String setting) {
        assertThatThrownBy(() -> new AiReaderProperties(setting))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("AI_READER must be off or made-up");
    }

    @Test
    void settingChoosesTheReader() {
        var configuration = new AiReaderConfiguration();

        assertThat(configuration.aiReader(new AiReaderProperties(null))).isInstanceOf(SwitchedOffAiReader.class);
        assertThat(configuration.aiReader(new AiReaderProperties("off"))).isInstanceOf(SwitchedOffAiReader.class);
        assertThat(configuration.aiReader(new AiReaderProperties("made-up"))).isInstanceOf(MadeUpAiReader.class);
    }
}
