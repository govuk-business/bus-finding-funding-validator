package uk.gov.business.fundingvalidator.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.aireading.AiReader;
import uk.gov.business.fundingvalidator.aireading.AnthropicAiReader;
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
                    log.warn("The AI reader is off, as AI_READER is anthropic and ANTHROPIC_API_KEY is not set");
                    yield new SwitchedOffAiReader();
                }
                log.info(
                        "The AI reader is on. The words of each page that is checked are sent to Anthropic. Model: {}, "
                                + "monthly limit: {} US dollars",
                        properties.anthropicModel(),
                        properties.monthlyLimit());
                yield new AnthropicAiReader(
                        properties.anthropicKey(), properties.anthropicModel(), properties.timeLimit(), jsonMapper);
            }
            default -> new SwitchedOffAiReader();
        };
    }
}
