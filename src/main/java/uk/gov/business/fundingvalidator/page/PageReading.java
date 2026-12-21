package uk.gov.business.fundingvalidator.page;

import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.FetchOutcome;

/**
 * What came of trying to read a page.
 *
 * @param statusCode the status of the answer that led to this, or null if it did not come from an answer: the site
 *     did not give one, or the address was never asked for
 * @param page the page, if it was read
 */
public record PageReading(
        FetchOutcome outcome,
        @Nullable Integer statusCode,
        @Nullable Page page) {

    /**
     * A page that was read.
     *
     * @param address where it came from, after any redirects
     * @param copy what is kept of it. See {@link PageCopy}
     * @param fingerprint the SHA-256 of its text, which changes if the text does
     */
    public record Page(String address, String copy, String fingerprint) {}
}
