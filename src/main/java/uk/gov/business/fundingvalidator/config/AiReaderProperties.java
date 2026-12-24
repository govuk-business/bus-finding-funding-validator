package uk.gov.business.fundingvalidator.config;

import static java.util.Objects.requireNonNullElse;

import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Whether an AI reader reads each page as well as code, and which one.
 *
 * @param kind {@code off}, which it is unless a setting says otherwise, or {@code made-up} for the reader that calls
 *     nothing. The validator does not start with anything else, so a mistake is not taken for switched off
 */
@ConfigurationProperties("funding-validator.ai-reader")
public record AiReaderProperties(@Nullable String kind) {

    public static final String OFF = "off";
    public static final String MADE_UP = "made-up";

    public AiReaderProperties {
        kind = requireNonNullElse(kind, "").strip().toLowerCase(Locale.ROOT);
        if (kind.isEmpty()) {
            kind = OFF;
        }
        if (!kind.equals(OFF) && !kind.equals(MADE_UP)) {
            throw new IllegalArgumentException("AI_READER must be off or made-up");
        }
    }

    // Spring can give no value, and that is switched off.
    @Override
    public String kind() {
        return requireNonNullElse(kind, OFF);
    }
}
