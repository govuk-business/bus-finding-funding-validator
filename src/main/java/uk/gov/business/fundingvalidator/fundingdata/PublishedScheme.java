package uk.gov.business.fundingvalidator.fundingdata;

import org.jspecify.annotations.Nullable;

/**
 * A scheme the funding data API publishes, with only what is needed to look for the same scheme.
 *
 * @param url the scheme's own page
 */
public record PublishedScheme(
        String id, String name, String provider, @Nullable String url) {}
