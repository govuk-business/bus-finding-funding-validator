package uk.gov.business.fundingvalidator.fundingdata;

import org.jspecify.annotations.Nullable;

/**
 * A scheme the funding data API publishes, with only what is needed to look for the same scheme and to
 * read its page again.
 *
 * @param url the scheme's own page
 * @param status whether it is open, as the API gives it
 */
public record PublishedScheme(
        String id,
        String name,
        String provider,
        @Nullable String url,
        @Nullable String status) {}
