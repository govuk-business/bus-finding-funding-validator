package uk.gov.business.fundingvalidator.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import uk.gov.business.fundingvalidator.aireading.AiReader;
import uk.gov.business.fundingvalidator.aireading.MadeUpAiReader;
import uk.gov.business.fundingvalidator.aireading.SwitchedOffAiReader;

/** Chooses the AI reader from the settings. It is switched off unless a setting says otherwise. */
@Configuration
public class AiReaderConfiguration {

    private static final Logger log = LoggerFactory.getLogger(AiReaderConfiguration.class);

    @Bean
    public AiReader aiReader(AiReaderProperties properties) {
        if (properties.kind().equals(AiReaderProperties.MADE_UP)) {
            log.warn("The AI reader is the made-up one. What it suggests does not come from a model");
            return new MadeUpAiReader();
        }
        return new SwitchedOffAiReader();
    }
}
