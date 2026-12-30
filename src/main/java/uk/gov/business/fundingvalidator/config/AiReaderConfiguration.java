package uk.gov.business.fundingvalidator.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.aireading.AiReader;
import uk.gov.business.fundingvalidator.aireading.AnthropicAiReader;
import uk.gov.business.fundingvalidator.aireading.GeminiAiReader;
import uk.gov.business.fundingvalidator.aireading.MadeUpAiReader;
import uk.gov.business.fundingvalidator.aireading.SwitchedOffAiReader;

/** Chooses the AI reader from the settings. It is switched off unless a setting says otherwise. */
@Configuration
public class AiReaderConfiguration {

    private static final Logger log = LoggerFactory.getLogger(AiReaderConfiguration.class);

    @Bean
    public AiReader aiReader(AiReaderProperties properties, JsonMapper jsonMapper) {
        return switch (properties.kind()) {
            case AiReaderProperties.MADE_UP -> {
                log.warn("The AI reader is the made-up one. What it suggests does not come from a model");
                yield new MadeUpAiReader();
            }
            case AiReaderProperties.ANTHROPIC -> {
                if (properties.anthropicKey().isEmpty()) {
                    yield offWithoutKey(properties, "ANTHROPIC_API_KEY");
                }
                sayItIsOn("Anthropic", properties.anthropicModel(), properties);
                yield new AnthropicAiReader(
                        properties.anthropicKey(), properties.anthropicModel(), properties.timeLimit(), jsonMapper);
            }
            case AiReaderProperties.GEMINI -> {
                if (properties.geminiKey().isEmpty()) {
                    yield offWithoutKey(properties, "GEMINI_API_KEY");
                }
                sayItIsOn("Google", properties.geminiModel(), properties);
                yield new GeminiAiReader(
                        properties.geminiKey(), properties.geminiModel(), properties.timeLimit(), jsonMapper);
            }
            default -> new SwitchedOffAiReader();
        };
    }

    private static AiReader offWithoutKey(AiReaderProperties properties, String key) {
        log.warn("The AI reader is off, as AI_READER is {} and {} is not set", properties.kind(), key);
        return new SwitchedOffAiReader();
    }

    private static void sayItIsOn(String supplier, String model, AiReaderProperties properties) {
        log.info(
                "The AI reader is on. The words of each page that is checked are sent to {}. Model: {}, monthly limit: "
                        + "{} US dollars",
                supplier,
                model,
                properties.monthlyLimit());
    }
}
