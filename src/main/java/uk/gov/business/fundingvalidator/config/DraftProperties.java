package uk.gov.business.fundingvalidator.config;

import static java.util.Objects.requireNonNull;

import java.time.Period;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How drafts are kept.
 *
 * @param textKeptFor how long the text from a draft's pages is kept in the draft, from when the draft was started,
 *     whether or not it has been decided: the evidence for each value and the parts to read. What is removed cannot be
 *     put back, so the validator does not start if this is missing or is less than a day
 */
@ConfigurationProperties("funding-validator.drafts")
public record DraftProperties(@Nullable Period textKeptFor) {

    public DraftProperties {
        if (textKeptFor == null
                || textKeptFor.isNegative()
                || (textKeptFor.toTotalMonths() < 1 && textKeptFor.getDays() < 1)) {
            throw new IllegalArgumentException(
                    "DRAFT_TEXT_KEPT_FOR must be a day or more, for example P30D for 30 days");
        }
    }

    // Spring can give no value, and the validator does not start without one.
    @Override
    public Period textKeptFor() {
        return requireNonNull(textKeptFor);
    }
}
