package uk.gov.business.fundingvalidator.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.aireading.AiReader;
import uk.gov.business.fundingvalidator.aireading.AnthropicAiReader;
import uk.gov.business.fundingvalidator.aireading.GeminiAiReader;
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
                    anthropic | anthropic
                    Gemini    | gemini
                    """)
    void readerIsSwitchedOffUnlessSettingSaysOtherwise(@Nullable String setting, String kind) {
        assertThat(of(setting).kind()).isEqualTo(kind);
    }

    @ParameterizedTest
    @ValueSource(strings = {"on", "true", "madeup", "model"})
    void validatorDoesNotStartWithSettingItDoesNotKnow(String setting) {
        assertThatThrownBy(() -> of(setting))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("AI_READER must be off, made-up, anthropic or gemini");
    }

    @Test
    void settingChoosesTheReader() {
        assertThat(reader(of(null))).isInstanceOf(SwitchedOffAiReader.class);
        assertThat(reader(of("off"))).isInstanceOf(SwitchedOffAiReader.class);
        assertThat(reader(of("made-up"))).isInstanceOf(MadeUpAiReader.class);
        AiReader anthropic = reader(anthropic("a-key", "claude-sonnet-5-5"));
        assertThat(anthropic).isInstanceOf(AnthropicAiReader.class);
        assertThat(anthropic.name()).isEqualTo("claude-sonnet-5-5");
        ((AnthropicAiReader) anthropic).close();
        AiReader gemini = reader(gemini("a-key", "gemini-4-neon"));
        assertThat(gemini).isInstanceOf(GeminiAiReader.class);
        assertThat(gemini.name()).isEqualTo("gemini-4-neon");
        ((GeminiAiReader) gemini).close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void readerThatAsksModelIsOffWithoutKey(String key) {
        assertThat(reader(anthropic(key, null))).isInstanceOf(SwitchedOffAiReader.class);
        assertThat(reader(gemini(key, null))).isInstanceOf(SwitchedOffAiReader.class);
    }

    // Pages go only to the supplier that is chosen.
    @Test
    void keyForOneSupplierDoesNotSwitchTheOtherOn() {
        assertThat(reader(new AiReaderProperties("gemini", null, null, null, "a-key", null, null, null)))
                .isInstanceOf(SwitchedOffAiReader.class);
        assertThat(reader(new AiReaderProperties("anthropic", null, null, null, null, null, "a-key", null)))
                .isInstanceOf(SwitchedOffAiReader.class);
    }

    // A key that is set for something else must not send pages to a model.
    @Test
    void keyAloneDoesNotSwitchTheReaderOn() {
        assertThat(reader(new AiReaderProperties(null, null, null, null, "a-key", null, "a-key", null)))
                .isInstanceOf(SwitchedOffAiReader.class);
    }

    @Test
    void limitsHaveUsualValues() {
        var properties = of("anthropic");

        assertThat(properties.timeLimit()).isEqualTo(Duration.ofSeconds(40));
        assertThat(properties.longestPage()).isEqualTo(100_000);
        assertThat(properties.monthlyLimitMicrodollars()).isEqualTo(10_000_000);
        assertThat(properties.anthropicModel()).isEqualTo("claude-opus-5-5");
        assertThat(properties.geminiModel()).isEqualTo("gemini-4-carbon");
    }

    @Test
    void validatorDoesNotStartWithLimitThatIsOutOfRange() {
        for (Duration limit : List.of(Duration.ZERO, Duration.ofSeconds(46))) {
            assertThatThrownBy(() -> new AiReaderProperties(null, limit, null, null, null, null, null, null))
                    .hasMessageStartingWith("AI_READER_TIME_LIMIT must be");
        }
        for (int longest : List.of(0, 150_001)) {
            assertThatThrownBy(() -> new AiReaderProperties(null, null, longest, null, null, null, null, null))
                    .hasMessageStartingWith("AI_READER_LONGEST_PAGE must be");
        }
        for (String limit : List.of("-1", "1000.01")) {
            assertThatThrownBy(() ->
                            new AiReaderProperties(null, null, null, new BigDecimal(limit), null, null, null, null))
                    .hasMessageStartingWith("AI_READER_MONTHLY_LIMIT must be");
        }
        assertThatThrownBy(() -> anthropic("a-key", "a-model-with-no-price"))
                .hasMessageStartingWith("ANTHROPIC_MODEL must be one of claude-haiku-5-5, claude-opus-5-5");
        assertThatThrownBy(() -> gemini("a-key", "claude-opus-5-5"))
                .hasMessageStartingWith("GEMINI_MODEL must be one of gemini-3.5-flash-lite, gemini-3.8-flash");
    }

    @Test
    void keyIsNeverShown() {
        assertThat(anthropic("secret-key", null).toString()).doesNotContain("secret-key");
        assertThatThrownBy(() -> anthropic("secret-key and more", null))
                .hasMessage("ANTHROPIC_API_KEY must be one key, with no spaces or line breaks in it");
        assertThat(gemini("secret-key", null).toString()).doesNotContain("secret-key");
        assertThatThrownBy(() -> gemini("secret-key and more", null))
                .hasMessage("GEMINI_API_KEY must be one key, with no spaces or line breaks in it");
    }

    private static AiReader reader(AiReaderProperties properties) {
        return new AiReaderConfiguration()
                .aiReader(properties, JsonMapper.builder().build());
    }

    private static AiReaderProperties of(@Nullable String kind) {
        return new AiReaderProperties(kind, null, null, null, null, null, null, null);
    }

    private static AiReaderProperties anthropic(String key, @Nullable String model) {
        return new AiReaderProperties("anthropic", null, null, null, key, model, null, null);
    }

    private static AiReaderProperties gemini(String key, @Nullable String model) {
        return new AiReaderProperties("gemini", null, null, null, null, null, key, model);
    }
}
