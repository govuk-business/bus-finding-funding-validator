package uk.gov.business.fundingvalidator.config;

import java.time.Period;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Whether the validator reads the pages of the published schemes by itself.
 *
 * @param readEvery how long after one run starts the next one does, for example {@code P7D} for every week. Null if
 *     they are not read, so that a developer's computer does not read outside sites by accident
 */
@ConfigurationProperties("funding-validator.published-pages")
public record PublishedPagesProperties(@Nullable Period readEvery) {

    public PublishedPagesProperties {
        if (readEvery != null
                && (readEvery.isNegative() || (readEvery.toTotalMonths() < 1 && readEvery.getDays() < 1))) {
            throw new IllegalArgumentException(
                    "PUBLISHED_PAGES_READ_EVERY must be a day or more, for example P7D for every week");
        }
    }
}
