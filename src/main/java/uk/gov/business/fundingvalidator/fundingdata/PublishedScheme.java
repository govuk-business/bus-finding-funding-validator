package uk.gov.business.fundingvalidator.fundingdata;

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * A scheme the funding data API publishes, with what is needed to look for the same scheme and to
 * read its page again.
 *
 * @param url the scheme's own page
 * @param status whether it is open, as the API gives it
 * @param values every data item it has, as the API gives them. The day its page was last read and had not changed is left
 *     out, as the validator records that itself and it says nothing about the scheme
 */
public record PublishedScheme(
        String id,
        String name,
        String provider,
        @Nullable String url,
        @Nullable String status,
        JsonNode values) {}
